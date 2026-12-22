package local.teamsnote;

import java.io.*;
import java.nio.*;
import java.nio.file.Files;
import org.json.JSONObject;

/** Synthetic stereo audio only. No network, accounts, recordings or app data. */
public final class TurnCheck extends Jobs {
    File dir;
    int calls,failAt=2;
    public File getCacheDir(){return dir;}
    void notifyReady(File d){}
    static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    boolean longCase;
    String submitTurn(File f,String model,String language)throws Exception{
        check("hi-en".equals(language),"Language persisted");
        byte[] b=Files.readAllBytes(f.toPath());
        ByteBuffer wav=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        check(wav.getInt(4)==b.length-8&&wav.getInt(40)==b.length-44&&wav.getShort(22)==1&&b.length>=32044,"Mono WAV lengths");
        if(calls==failAt){failAt=-1;throw new IOException("Test interruption");}
        int peak=0;
        for(int i=44;i+1<b.length;i+=2)peak=Math.max(peak,Math.abs(wav.getShort(i)));
        check(peak>400,"Empty upload");
        calls++;
        if(longCase){
            int crossings=0;
            for(int i=46;i+1<b.length;i+=2)if(wav.getShort(i-2)<0&&wav.getShort(i)>=0&&Math.abs(wav.getShort(i-2))+wav.getShort(i)>100)crossings++;
            // Identify markers by acoustic content, never by order of submission.
            int code=(int)Math.round(crossings/200.0);
            return "marker"+code;
        }
        return (peak>5000?"दूर":"मैं")+calls;
    }
    static void tone(ByteBuffer b,int side,int start,int end,int volume){
        for(int i=start*16;i<end*16;i++)b.putShort(i*4+side*2,(short)(Math.sin(i*.16)*volume));
    }
    void run(boolean live)throws Exception{
        ByteBuffer b=ByteBuffer.allocate(32000*64).order(ByteOrder.LITTLE_ENDIAN);
        tone(b,1,500,1000,11000);
        tone(b,0,1080,1260,2000);
        tone(b,1,1300,2100,11000);
        tone(b,0,1850,2430,2000);
        tone(b,0,2800,3100,2000);
        tone(b,1,31700,32000,11000);
        Files.write(new File(dir,"0000000.pcm").toPath(),b.array());
        Store.compress(new File(dir,"0000000.pcm"));
        ByteBuffer tail=ByteBuffer.allocate(64*1800).order(ByteOrder.LITTLE_ENDIAN);
        tone(tail,0,400,1100,2000);
        Files.write(new File(dir,"0000001.pcm").toPath(),tail.array());
        JSONObject task=new JSONObject().put("action",live?"live":"transcribe").put("speech","stub")
            .put("timeline",2).put("language","hi-en").put("timed",true).put("separate",true).put("provider","api").put("effort","default")
            .put("model","stub").put("auto",false).put("translate",false).put("id","qa");
        Store.put(dir,"task",task.toString());
        if(live)Store.put(dir,"open","1");
        else{
            Store.put(dir,"transcript","original");
            // Exercise the real saved-file split path.
            Store.compress(new File(dir,"0000001.pcm"));
            Store.join(dir);
            Store.cleanChunks(dir);
        }
        try{process(dir,task);throw new AssertionError("No interruption");}
        catch(IOException e){if(!"Test interruption".equals(e.getMessage()))throw e;}
        check(!new File(dir,"turn.wav").exists(),"Temporary clip removed");
        if(!live)check(Store.read(dir,"transcript").equals("original"),"Existing transcript preserved");
        process(dir,task);
        if(live){
            check(calls==5,"First live section");
            Store.compress(new File(dir,"0000001.pcm"));
            new File(dir,"open").delete();
            process(dir,task);
        }
        if(!live)check(Store.read(dir,"previous-transcript").equals("original"),"Previous transcript retained");
        String tx=Store.read(dir,"transcript");
        System.out.println((live?"Live":"Saved")+"\n"+tx);
        check(calls==6,"Checkpoint and pause handling");
        String[] parts=tx.trim().split("\n\n");
        String[] wanted={"Remote • दूर1","Me • मैं2","Remote • दूर3","Me (overlap) • मैं4","Remote • दूर5","Me • मैं6"};
        int[] times={500,1080,1300,1850,31700,32400};
        check(parts.length==wanted.length,"Line count");
        for(int i=0;i<parts.length;i++){
            check(parts[i].endsWith(wanted[i]),"Speaker order "+i);
            int ms=Math.round(1000*Float.parseFloat(parts[i].substring(4,8)));
            check(Math.abs(ms-times[i])<=120,"Offset "+i);
        }
        check(Store.list(dir,".wav").length==0&&!new File(dir,"task").exists(),"Cleanup");
    }
    void checkLong()throws Exception{
        longCase=true;failAt=-1;
        for(int i=0;i<4;i++){
            int length=i==3?13000:32000;
            ByteBuffer b=ByteBuffer.allocate(length*64).order(ByteOrder.LITTLE_ENDIAN);
            int start=i==3?11000:1000;
            for(int j=0;j<16000;j++)
                b.putShort(4*(start*16+j),(short)(Math.sin(2*Math.PI*(i+1)*200*j/16000)*6500));
            File pcm=new File(dir,"000000"+i+".pcm");
            Files.write(pcm.toPath(),b.array());Store.compress(pcm);
        }
        Store.join(dir);
        // Leave only the last fragment to simulate incomplete cleanup.
        for(int i=0;i<3;i++)check(new File(dir,"000000"+i+".m4a").delete(),"Remove early fixture");
        JSONObject job=new JSONObject().put("action","transcribe").put("speech","stub")
            .put("timeline",2).put("language","hi-en").put("timed",true).put("separate",true)
            .put("provider","api").put("effort","default").put("model","stub").put("auto",false).put("id","markers");
        Store.put(dir,"task",job.toString());
        process(dir,job);
        String result=Store.read(dir,"transcript");
        System.out.println(result);
        String[] lines=result.trim().split("\n\n");
        check(lines.length==4,"All four sections");
        String[] stamps={"00:01","00:33","01:05","01:47"};
        for(int i=0;i<4;i++)check(lines[i].startsWith("["+stamps[i])&&lines[i].endsWith("marker"+(i+1)),"Marker content and time");
    }
    int wordRequests;
    JSONObject submitWords(File track,String language)throws Exception{
        check("hi".equals(language),"Hindi word timing");
        wordRequests++;
        if(track.getName().equals("mic.wav"))
            return new JSONObject("{words:[{word:'start',start:0.3,end:0.8},{word:'last',start:3,end:3.6}]}");
        return new JSONObject("{words:[{word:'reply',start:1.8,end:2.6}]}");
    }
    void checkWords()throws Exception{
        ByteBuffer b=ByteBuffer.allocate(64000*4).order(ByteOrder.LITTLE_ENDIAN);
        tone(b,0,300,800,3000);tone(b,1,1800,2600,9000);tone(b,0,3000,3600,3000);
        File file=new File(dir,"0000000.pcm");
        Files.write(file.toPath(),b.array());Store.compress(file);Store.join(dir);
        JSONObject job=new JSONObject().put("action","transcribe").put("speech","whisper-1")
            .put("timeline",2).put("language","hi").put("timed",true).put("separate",true)
            .put("provider","api").put("effort","default").put("model","stub").put("auto",false).put("id","words");
        Store.put(dir,"task",job.toString());process(dir,job);
        String text=Store.read(dir,"transcript").trim();
        check(wordRequests==2&&text.equals("[00:00.3]  Me • start\n\n[00:01.8]  Remote • reply\n\n[00:03.0]  Me • last"),"Full channel merge");
        System.out.println("Word timing PASS");
    }
    static void formats()throws Exception{
        String fields=Accounts.speechFields("test","gpt-transcribe","hi-en",false);
        check(fields.contains("languages[]\"\r\n\r\nhi")&&fields.contains("languages[]\"\r\n\r\nen")&&
            !fields.contains("\"language\"")&&!fields.contains("verbose_json"),"Bilingual request");
        fields=Accounts.speechFields("test","whisper-1","hi",true);
        check(fields.contains("verbose_json")&&fields.contains("timestamp_granularities[]")&&
            fields.contains("\"language\"")&&!fields.contains("languages[]"),"Timing request");
        try{verifySequence(new File[]{new File("0000003.m4a")});throw new AssertionError("Misnumbered");}
        catch(IOException expected){}
        WordTimeline time=new WordTimeline();
        time.add(0,new JSONObject("{words:[{word:'पहले',start:0.5,end:1.3},{word:'अंत',start:10,end:11}]}"),12000);
        time.add(1,new JSONObject("{words:[{word:'yes',start:1,end:2}]}"),12000);
        check(time.render(96000,0).equals("[01:36.5]  Me • पहले\n\n[01:37.0]  Remote (overlap) • yes\n\n[01:46.0]  Me • अंत"),"Chronological words");
        try{time.add(0,new JSONObject("{words:[{word:'outside',start:80,end:81}]}"),32000);throw new AssertionError("Range");}
        catch(IOException expected){}
        byte[][] tracks=new byte[2][44+32000*32];
        for(int i=45;i<tracks[0].length;i+=2)tracks[0][i]=10;
        int end=0;
        for(Turns.Turn t:Turns.timeline(tracks)){
            check(t.start==end&&t.end-t.start<=400,"Bounded continuous turns");end=t.end;
        }
        check(end==1600,"No missing samples");
    }
    public static void main(String[] args)throws Exception{
        byte[][] tracks=new byte[2][44+32000];
        tracks[0][99]=100;
        check(Turns.timeline(tracks).isEmpty(),"Silence and click");
        for(int i=44;i<tracks[0].length;i+=2)tracks[0][i]=100;
        check(Turns.timeline(tracks).isEmpty(),"Background floor");
        for(boolean live:new boolean[]{true,false}){
            TurnCheck test=new TurnCheck();
            test.dir=Files.createTempDirectory(new File(args[0]).toPath(),"test").toFile();
            try{test.run(live);}finally{Store.remove(test.dir);}
        }
        formats();
        TurnCheck test=new TurnCheck();
        test.dir=Files.createTempDirectory(new File(args[0]).toPath(),"markers").toFile();
        try{test.checkLong();}finally{Store.remove(test.dir);}
        test.dir=Files.createTempDirectory(new File(args[0]).toPath(),"words").toFile();
        try{test.checkWords();}finally{Store.remove(test.dir);}
        System.out.println("Turn checks PASS");
    }
}
