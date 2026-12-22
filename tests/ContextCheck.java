package local.teamsnote;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

public class ContextCheck extends Jobs {
    File dir;
    String test;
    int sent,reviewed;
    boolean interrupt;
    public File getCacheDir(){return dir;}
    void notifyReady(File d){}
    static void check(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    String submitTurn(File track,String model,String lang)throws Exception{
        check(lang.equals("hi-en"),"language");
        boolean mic=track.getName().startsWith("cb-left");
        if(!mic&&interrupt){interrupt=false;throw new IOException("simulated outage");}
        sent++;
        if(test.equals("long")){
            check(mic,"silent channel");
            if(sent==1){check(track.length()==180096*32+44,"window length "+track.length());return "first statement. common boundary words.";}
            return "Common boundary words. last statement.";
        }
        if(test.equals("short"))check(track.length()>109000*32,"full track");
        return mic?"पहले बात। आखिरी जवाब।":"ठीक है।";
    }
    String reviewText(boolean plan,String model,String effort,String input){
        check(plan&&model.equals("example")&&effort.equals("medium")&&input.contains("पहले बात"),"review config");
        reviewed++;
        return "[{line:1,before:'पहले बात',after:'पहली बात'}]";
    }
    JSONObject task(String action,String id)throws Exception{
        JSONObject result=new JSONObject().put("action",action).put("id",id).put("provider","plan").put("model","example")
            .put("effort","medium").put("language","hi-en").put("separate",true).put("timed",true).put("speech","gpt-transcribe")
            .put("timeline",3).put("auto",false).put("translate",false);
        return result;
    }
    void feed(int count)throws Exception{
        for(int part=0;part<count;part++){
            int size=test.equals("short")?(part==3?13000:32000):test.equals("long")?32000:5000;
            ByteBuffer pcm=ByteBuffer.allocate(64*size).order(ByteOrder.LITTLE_ENDIAN);
            if(test.equals("long")){
                if(part==0)TurnCheck.tone(pcm,0,1000,2000,8000);
                if(part==5){
                    TurnCheck.tone(pcm,0,17000,18600,8500);
                    TurnCheck.tone(pcm,0,27000,28200,8500);
                }
            }else{
                if(part==0){TurnCheck.tone(pcm,0,400,1500,6000);TurnCheck.tone(pcm,1,1800,2700,8000);}
                if(part==count-1)TurnCheck.tone(pcm,0,size-1700,size-500,8500);
            }
            File raw=new File(dir,String.format(Locale.US,"%07d.pcm",part));
            Files.write(raw.toPath(),pcm.array());Store.compress(raw);
        }
    }
    void cases()throws Exception{
        boolean live=test.equals("live")||test.equals("manual");
        feed(live?1:test.equals("short")?4:6);
        JSONObject t=task(live?"live":"transcribe","new");
        t.put("finalPass",test.equals("live")).put("review",test.equals("live"));
        Store.put(dir,"task",t.toString());
        if(live){
            Store.put(dir,"open","1");
            process(dir,t);process(dir,t);
            check(sent==2&&reviewed==0&&Store.read(dir,"edition").equals("Live draft"),"draft cache");
            check(new File(dir,"open").delete(),"closed");
        }
        Store.join(dir);
        if(!live)Store.cleanChunks(dir);
        if(test.equals("short")){
            Store.put(dir,"transcript","keep this");
            interrupt=true;
            try{process(dir,t);throw new AssertionError("interrupt");}catch(IOException e){check(e.getMessage().equals("simulated outage"),"unexpected: "+e);}
            check(Store.read(dir,"transcript").equals("keep this"),"previous preserved");
        }
        process(dir,t);
        String tx=Store.read(dir,"transcript");
        System.out.println(test+" "+tx);
        if(test.equals("long")){
            check(sent==2&&tx.contains("first statement")&&tx.contains("last statement")&&tx.contains("[03:07.")&&
                tx.indexOf("boundary")==tx.lastIndexOf("boundary"),"long seam");
        }else{
            check(sent==(test.equals("live")?4:2),"extra request "+sent);
            check(tx.indexOf("पहले")>=0&&tx.indexOf("ठीक")>tx.indexOf("पहले")&&tx.indexOf("आखिरी")>tx.indexOf("ठीक"),"interleave");
            if(test.equals("short"))check(tx.contains("[01:47.")&&Store.read(dir,"previous-transcript").equals("keep this"),"end anchored");
            if(test.equals("live"))check(reviewed==1&&Store.read(dir,"suggested").contains("पहली बात")&&
                !Store.read(dir,"draft").isEmpty()&&tx.contains("पहले बात"),"review separate");
        }
        check(Store.list(dir,".wav").length==0,"temporary files");
        check(Store.read(dir,"edition").equals(test.equals("manual")?"Live draft":"Final"),"version");
        if(!test.equals("manual"))check(!Store.read(dir,"raw-tracks").isEmpty(),"raw backup");
    }
    public static void main(String[] args)throws Exception{
        try{
            String source="[00:00.5]  Me ~ • price ₹500\n\n[00:03.2]  Remote • hello";
            check(Review.candidate(source,"[{line:1,before:'Me',after:'you'},{line:1,before:'500',after:'600'},{line:3,before:'hello',after:'a\\nb'}]").equals(source),"protected fields");
            String prior="[00:01.0]  Me • one two three\n\n[00:06.0]  Me • bridge\n\n[00:11.0]  Me • five six seven";
            Conversation aligned=new Conversation(prior);
            aligned.add(0,0,0,Arrays.asList(new Turns.Turn(0,50,120),new Turns.Turn(0,300,320),new Turns.Turn(0,550,615)),"one two three changed five six seven");
            check(aligned.render().contains("[00:06.0]  Me ~ • changed"),"unverified substitutions");
            for(String mode:new String[]{"live","manual","short","long"}){
                ContextCheck c=new ContextCheck();c.test=mode;
                c.dir=Files.createTempDirectory(new File(args[0]).toPath(),"context").toFile();
                try{c.cases();}finally{Store.remove(c.dir);}
            }
            System.out.println("Context checks PASS");
        }catch(Throwable e){e.printStackTrace(System.out);System.exit(1);}
    }
}
