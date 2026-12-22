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
    String submitTurn(File f,String model)throws Exception{
        byte[] b=Files.readAllBytes(f.toPath());
        ByteBuffer wav=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        check(wav.getInt(4)==b.length-8&&wav.getInt(40)==b.length-44&&wav.getShort(22)==1&&b.length>=32044,"Mono WAV lengths");
        if(calls==failAt){failAt=-1;throw new IOException("Test interruption");}
        int peak=0;
        for(int i=44;i+1<b.length;i+=2)peak=Math.max(peak,Math.abs(wav.getShort(i)));
        check(peak>400,"Empty upload");
        calls++;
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
            .put("timed",true).put("separate",true).put("provider","api").put("effort","default")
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
        System.out.println("Turn checks PASS");
    }
}
