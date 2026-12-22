package local.teamsnote;
import android.app.job.*;
import android.content.*;
import android.media.*;
import java.nio.*;
import java.io.*;
import java.util.*;
import org.json.*;

public class Jobs extends JobService {
    static final int ID=701;
    static volatile File active;
    static volatile boolean busy,again;
    volatile boolean cancel;
    static synchronized void schedule(Context c){
        if(busy){again=true;return;}
        JobScheduler s=c.getSystemService(JobScheduler.class);
        if(s.getPendingJob(ID)==null)
            s.schedule(new JobInfo.Builder(ID,new ComponentName(c,Jobs.class)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
              .setPersisted(true).setMinimumLatency(0).setBackoffCriteria(20000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
    }
    static void configure(Context c,File dir,String action,String question)throws Exception{
        configure(c,dir,action,question,Watch.prefs(c).getString("speechLanguage","auto"));
    }
    static void configure(Context c,File dir,String action,String question,String language)throws Exception{
        SharedPreferences p=Watch.prefs(c);
        String provider=p.getString("provider","plan");
        String model=p.getString("model"+provider,"");
        if(!action.equals("live")&&!action.equals("transcribe")&&(model.isEmpty()||!p.contains(provider)))throw new IOException("Choose a connected analysis model in Settings");
        if((action.equals("live")||action.equals("transcribe"))&&!p.contains("api"))throw new IOException("Connect an API key for transcription");
        if(action.equals("transcribe")&&new File(dir,"open").exists())throw new IOException("Wait for the recording to finish saving");
        if(!Store.read(dir,"task").isEmpty())throw new IOException("This call already has a queued task");
        JSONObject t=new JSONObject().put("provider",provider).put("model",model).put("effort",p.getString("effort"+provider,"default"))
          .put("speech",p.getString("speech","gpt-transcribe")).put("action",action).put("question",question)
          .put("auto",p.getBoolean("auto",false)&&p.contains(provider)&&!model.isEmpty())
          .put("translate",p.getBoolean("translate",false)&&p.contains(provider)&&!model.isEmpty())
          .put("language",language).put("timeline",3)
          .put("finalPass",p.getBoolean("finalPass",false)&&p.getBoolean("separate",true))
          .put("review",p.getBoolean("review",false)&&p.contains(provider)&&!model.isEmpty())
          .put("timed",true).put("separate",p.getBoolean("separate",true)).put("id",UUID.randomUUID().toString());
        Store.put(dir,"task",t.toString());Store.put(dir,"state","Queued • waiting for network");
        schedule(c);
    }
    public boolean onStartJob(JobParameters params){
        synchronized(Jobs.class){busy=true;again=false;}
        cancel=false;
        new Thread(()->{
            boolean retry=false;
            try{
                for(File dir:Store.list(Store.root(this),"")){
                    if(cancel)break;
                    String job=Store.read(dir,"task");if(job.isEmpty())continue;
                    active=dir;
                    try{process(dir,new JSONObject(job));}
                    catch(Exception ex){
                        if(!Store.read(dir,"task").equals(job))continue;
                        String message=ex instanceof IOException?ex.getMessage():"Could not process this call";
                        if(message==null||message.length()>140)message="Could not process this call";
                        try{
                            if(cancel||ex instanceof java.net.SocketTimeoutException||ex instanceof java.net.UnknownHostException||ex instanceof java.net.ConnectException){
                                Store.put(dir,"state","Waiting to retry • "+message);retry=true;
                            }else{
                                Store.put(dir,"state","Paused • "+message);
                                new File(dir,"task").renameTo(new File(dir,"retry"));
                            }
                        }catch(Exception ignored){}
                    }finally{active=null;}
                }
            }finally{
                synchronized(Jobs.class){busy=false;retry|=again;}
                if(!cancel)jobFinished(params,retry);
            }
        },"CallbookCloud").start();
        return true;
    }
    public boolean onStopJob(JobParameters p){cancel=true;return true;}
    void require(File dir,JSONObject t)throws Exception{
        if(cancel||!Store.read(dir,"task").contains(t.getString("id")))throw new IOException("Cancelled");
    }
    void process(File d,JSONObject t)throws Exception{
        String act=t.getString("action"),tx=Store.read(d,"transcript"),speech=t.getString("speech");
        boolean live=act.equals("live"),plan=t.getString("provider").equals("plan");
        String model=t.getString("model"),effort=t.getString("effort");
        boolean modern=t.optInt("timeline")>=3;
        boolean continuous=modern&&t.getBoolean("separate")&&!speech.equals("whisper-1");
        boolean finishing=live&&continuous&&t.optBoolean("finalPass");
        boolean generate=act.equals("transcribe")||live;
        if(continuous&&act.equals("transcribe")){
            tx=finishTranscript(d,t);
            act=t.getBoolean("auto")?"notes":"done";
        }else if(generate){
            boolean timed=t.optBoolean("timed")&&t.getBoolean("separate");
            StringBuilder lines=new StringBuilder();
            StringBuilder english=new StringBuilder();
            int n=0;
            File saved=new File(d,"call.m4a");
            if(!live&&t.optInt("timeline")>=2){
                require(d,t);
                if(!saved.isFile())throw new IOException("Recording unavailable");
                // A cancelled split or a partial live job can leave stale fragments.
                // Rebuild from playback audio on every attempt. Keep text checkpoints.
                Store.cleanChunks(d);
                if(Store.list(d,".m4a").length!=1)throw new IOException("Cannot reset old audio fragments");
                for(File stale:Store.list(d,".split"))if(!stale.delete())throw new IOException("Cannot reset split");
                if(saved.length()>24000000||t.getBoolean("separate"))split(saved);
            }
            File[] available=Store.list(d,".m4a");
            verifySequence(available);
            for(File f:available){
                if(f.getName().equals("call.m4a"))continue;
                require(d,t);
                int section=Integer.parseInt(f.getName().substring(0,7));
                String key="clip-"+t.getString("id")+"-"+section;
                String line=Store.read(d,key);
                if(line.isEmpty()){
                    Store.put(d,"state","Transcribing • "+Store.time(n*32L));
                    line=continuous?draftSection(d,f,t,key,section*32000L):timed?timedSection(d,f,t,key,speech,section*32000L):transcribe(d,f,t,key,speech);
                    require(d,t);
                    if(!modern&&live&&t.getBoolean("translate")&&!line.equals("[Quiet]")){
                        require(d,t);
                        line+="\n"+Accounts.text(this,plan,model,effort,"Translate into English. Keep timestamps, speaker labels, order and overlap markers. Return only the translation.",line);
                    }
                    Store.put(d,key,line);
                }
                require(d,t);
                if(!timed)lines.append("[").append(Store.time(n*32L)).append("]  ");
                if(!timed||!line.equals("[Quiet]"))lines.append(line).append("\n\n");
                n++;
                if(live&&modern&&t.optBoolean("translate")&&!line.equals("[Quiet]")){
                    String translated=Store.read(d,key+"-en");
                    if(translated.isEmpty()){
                        translated=Accounts.text(this,plan,model,effort,"Translate into English. Preserve every timestamp and speaker label.",line);
                        require(d,t);Store.put(d,key+"-en",translated);
                    }
                    english.append(translated).append("\n\n");
                }
            }
            if(live&&lines.length()>0){
                require(d,t);
                if(modern){
                    Store.put(d,"draft",lines.toString());
                    if(english.length()>0)Store.put(d,"english",english.toString());
                    if(!Store.read(d,"edition").equals("Final"))Store.put(d,"edition","Live draft");
                }
                if(!Store.read(d,"edition").equals("Final"))Store.put(d,"transcript",lines.toString());
            }
            if(new File(d,"open").exists()){Store.put(d,"state","Live • "+n+" sections processed");return;}
            if(live&&Store.list(d,".m4a").length>available.length){process(d,t);return;}
            if(n==0){
                File file=new File(d,"call.m4a");
                if(!file.exists())throw new IOException("Recording unavailable");
                Store.put(d,"state","Transcribing saved audio");
                if(file.length()>24000000||t.getBoolean("separate")){
                    if(!live&&t.optInt("timeline")>=2)throw new IOException("No audio sections available");
                    split(file);process(d,t);return;
                }
                require(d,t);
                lines.append(Accounts.speech(this,file,speech,t.optString("language")));
            }
            require(d,t);
            tx=lines.toString();
            if(finishing)tx=finishTranscript(d,t);
            if(tx.trim().isEmpty())throw new IOException("No speech detected. Try again with separate tracks off.");
            if(!live){
                Review.replace(d,tx,"Final");
                new File(d,"raw-tracks").delete();
            }
            act=t.getBoolean("auto")?"notes":"done";
        }
        String ready="Ready";
        if(act.equals("correct")||(generate&&t.optBoolean("review")&&(!live||finishing))){
            require(d,t);
            if(tx.trim().isEmpty())throw new IOException("Add a transcript first");
            Store.put(d,"state","Reviewing wording • "+model);
            String cache="clip-"+t.getString("id")+"-review";
            String candidate=Store.read(d,cache);
            if(candidate.isEmpty()){
                candidate=Review.candidate(tx,reviewText(plan,model,effort,Review.input(tx)));
                require(d,t);Store.put(d,cache,candidate);
            }
            require(d,t);
            if(!candidate.equals(tx)){
                Store.put(d,"suggested",candidate);
                ready="Review proposed corrections";
            }else{
                new File(d,"suggested").delete();
                ready="No changes suggested";
            }
            if(act.equals("correct"))act="done";
        }
        if(!act.equals("done")){
            if(!generate&&!Store.read(d,"corrected").isEmpty())tx=Store.read(d,"corrected");
            require(d,t);
            if(tx.trim().isEmpty())throw new IOException("Add a transcript first");
            Store.put(d,"state","Analyzing • "+model);
            String prompt=act.equals("notes")?"Write concise English meeting minutes with technical details, decisions, risks, action owners, deadlines and open questions. Distinguish proposals from commitments.":
                act.equals("english")?"Translate into English preserving technical terms, speaker labels and times.":"Answer this question about the transcript: "+t.getString("question");
            if(act.equals("ask")&&new File(d,"open").exists())throw new IOException("Wait for the call to finish");
            String result=Accounts.text(this,plan,model,effort,prompt,tx);
            require(d,t);
            if(act.equals("ask"))result=Store.read(d,"ask")+"\n"+t.getString("question")+"\n\n"+result+"\n\n";
            Store.put(d,act,result);
        }
        require(d,t);
        Store.put(d,"state",ready);new File(d,"task").delete();new File(d,"retry").delete();
        if(new File(d,"call.m4a").exists())Store.cleanChunks(d);
        for(File f:Store.list(d,""))if(f.getName().startsWith("clip-"))f.delete();
        notifyReady(d);
    }
    String reviewText(boolean plan,String model,String effort,String input)throws Exception{
        return Accounts.text(this,plan,model,effort,Review.PROMPT,input);
    }
    String draftSection(File d,File f,JSONObject t,String key,long base)throws Exception{
        Conversation draft=new Conversation("");
        window(d,t,f,key,draft,base,true);
        String result=draft.render();
        return result.isEmpty()?"[Quiet]":result;
    }
    String finishTranscript(File d,JSONObject t)throws Exception{
        require(d,t);
        File saved=new File(d,"call.m4a");
        if(!saved.isFile()||new File(d,"open").exists())throw new IOException("Wait for saved audio");
        String id="clip-"+t.getString("id")+"-final";
        if(!Store.read(d,id+"-done").isEmpty())return Store.read(d,"transcript");
        MediaExtractor ex=new MediaExtractor();
        long duration;
        try{
            ex.setDataSource(saved.toString());
            duration=(ex.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION)+999)/1000;
        }finally{ex.release();}
        String ref=Store.read(d,"draft");
        if(ref.isEmpty())ref=Store.read(d,"transcript");
        Conversation result=new Conversation(ref);
        for(long base=0;base<duration;base+=Conversation.STEP){
            require(d,t);
            Store.put(d,"state","Final pass • "+Store.time(base/1000)+" of "+Store.time(duration/1000));
            window(d,t,saved,id+"-"+base,result,base,false);
            if(base+Conversation.STEP+Conversation.OVERLAP>=duration)break;
        }
        require(d,t);
        String text=result.render();
        if(text.isEmpty())throw new IOException("No speech recognized. The previous transcript was kept.");
        Review.replace(d,text,"Final");
        Store.put(d,"raw-tracks",result.raw.toString());
        Store.put(d,id+"-done","1");
        return text;
    }
    void window(File d,JSONObject t,File source,String key,Conversation out,long base,boolean live)throws Exception{
        File left=File.createTempFile("cb-left-",".wav",getCacheDir());
        File right=File.createTempFile("cb-right-",".wav",getCacheDir());
        try{
            decode(source,left,right,live?0:base,live?Long.MAX_VALUE:base+Conversation.STEP+Conversation.OVERLAP);
            long pad=0;
            if(live){
                String samples=Store.read(d,Store.change(source,".samples").getName());
                if(!samples.isEmpty())pad=64*Math.max(0,Math.min(2,(left.length()-44)/2048-(Long.parseLong(samples)+1023)/1024));
            }
            List<Turns.Turn> spans=Turns.timeline(new byte[][]{
                java.nio.file.Files.readAllBytes(left.toPath()),java.nio.file.Files.readAllBytes(right.toPath())});
            for(int side=0;side<2;side++){
                boolean audible=false;
                for(Turns.Turn turn:spans)if(turn.side==side){audible=true;break;}
                if(!audible)continue;
                require(d,t);
                String cache=key+"-channel-"+side;
                String value=Store.read(d,cache);
                if(value.isEmpty()){
                    File track=side==0?left:right;
                    if(track.length()<32044)padShort(track);
                    value="+"+submitTurn(track,t.getString("speech"),t.optString("language","auto")).trim();
                    require(d,t);Store.put(d,cache,value);
                }
                if(!live&&value.substring(1).trim().isEmpty()){
                    long frames=0;
                    for(Turns.Turn turn:spans)if(turn.side==side)frames+=turn.end-turn.start;
                    if(frames>75){
                        new File(d,cache).delete();
                        throw new IOException("No words returned for an active track. Check playback and retry.");
                    }
                }
                out.add(side,base,pad,spans,value.substring(1));
            }
        }finally{left.delete();right.delete();}
    }
    static void padShort(File track)throws IOException{
        try(RandomAccessFile file=new RandomAccessFile(track,"rw")){
            file.setLength(32044);
            file.seek(4);file.writeInt(Integer.reverseBytes(32036));
            file.seek(40);file.writeInt(Integer.reverseBytes(32000));
        }
    }
    void notifyReady(File d){
        Watch.notice(this,d,"Callbook • Results ready","Tap to view your call notes");
    }
    static void verifySequence(File[] files)throws IOException{
        int next=0;
        for(File file:files){
            if(file.getName().equals("call.m4a"))continue;
            if(!file.getName().equals(String.format(Locale.US,"%07d.m4a",next++)))
                throw new IOException("Missing audio section. Re-transcribe from the saved recording");
        }
    }
    String submitTurn(File clip,String speech,String language)throws Exception{
        return Accounts.speech(this,clip,speech,language);
    }
    JSONObject submitWords(File track,String language)throws Exception{
        return Accounts.speechResponse(this,track,"whisper-1",language,true);
    }
    static void split(File file)throws Exception{
        MediaExtractor x=new MediaExtractor();MediaMuxer mux=null;
        try{
            x.setDataSource(file.toString());x.selectTrack(0);
            long base=-1;int index=0,track=0;ByteBuffer buffer=ByteBuffer.allocate(65536);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            while(true){
                buffer.clear();int n=x.readSampleData(buffer,0);if(n<0)break;
                long time=x.getSampleTime();
                if(base<0||time>=index*32000000L){
                    if(mux!=null){mux.stop();mux.release();mux=null;}
                    base=time;File chunk=new File(file.getParent(),String.format(Locale.US,"%07d.split",index++));
                    mux=new MediaMuxer(chunk.toString(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                    track=mux.addTrack(x.getTrackFormat(0));mux.start();
                }
                info.set(0,n,time-base,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                mux.writeSampleData(track,buffer,info);x.advance();
            }
            if(mux==null)throw new IOException("No audio frames");
            mux.stop();mux.release();mux=null;
            for(File f:Store.list(file.getParentFile(),".split"))if(!f.renameTo(Store.change(f,".m4a")))throw new IOException("Could not prepare recording");
        }finally{x.release();if(mux!=null)mux.release();}
    }
    String timedSection(File d,File f,JSONObject t,String key,String speech,long baseMs)throws Exception{
        File left=new File(getCacheDir(),"mic.wav"),right=new File(getCacheDir(),"others.wav");
        try{
            int[] peaks=decode(f,left,right);
            // The saved M4A has already been trimmed in Store.join. Live AAC
            // sections can include up to two extra frames of encoder priming.
            long primingMs=0;
            if("live".equals(t.getString("action"))){
                String count=Store.read(d,Store.change(f,".samples").getName());
                if(!count.isEmpty()){
                    long frames=(left.length()-Turns.HEADER)/2048;
                    long wanted=(Long.parseLong(count)+1023)/1024;
                    primingMs=64*Math.max(0,Math.min(2,frames-wanted));
                }
            }
            String language=t.optString("language","auto");
            if(t.optInt("timeline")>=2&&"whisper-1".equals(speech)){
                WordTimeline timeline=new WordTimeline();
                for(int side=0;side<2;side++){
                    if(peaks[side]<350)continue;
                    File track=side==0?left:right;
                    String id=key+"-words-"+side;
                    String cache=Store.read(d,id);
                    require(d,t);
                    JSONObject result=cache.isEmpty()?submitWords(track,language):new JSONObject(cache);
                    timeline.add(side,result,(track.length()-Turns.HEADER)/32);
                    if(cache.isEmpty())Store.put(d,id,result.toString());
                }
                String text=timeline.render(baseMs,primingMs);
                return text.isEmpty()?"[Quiet]":text;
            }
            String result=Turns.transcribe(d,key,left,right,new File(getCacheDir(),"turn.wav"),baseMs,primingMs,clip->{
                require(d,t);
                return submitTurn(clip,speech,language);
            });
            return result.isEmpty()?"[Quiet]":result;
        }finally{left.delete();right.delete();}
    }
    // Finish pre-upgrade jobs with their original request grouping and checkpoints.
    String transcribe(File d,File f,JSONObject t,String key,String speech)throws Exception{
        if(!t.getBoolean("separate"))return Accounts.speech(this,f,speech,t.optString("language"));
        File left=new File(getCacheDir(),"mic.wav"),right=new File(getCacheDir(),"others.wav");
        try{
            int[] peaks=decode(f,left,right);
            StringBuilder text=new StringBuilder();
            for(int channel=0;channel<2;channel++){
                if(peaks[channel]<350)continue;
                String id=key+"-"+channel;
                String words=Store.read(d,id);
                if(words.isEmpty()){
                    require(d,t);
                    words=Accounts.speech(this,channel==0?left:right,speech,t.optString("language"));
                    Store.put(d,id,words);
                }
                if(!words.isEmpty())text.append(channel==0?"Me • ":"Remote • ").append(words).append("\n");
            }
            return text.length()==0?"[Quiet]":text.toString().trim();
        }finally{left.delete();right.delete();}
    }
    static int[] decode(File f,File left,File right)throws Exception{
        return decode(f,left,right,0,Long.MAX_VALUE);
    }
    static int[] decode(File f,File left,File right,long fromMs,long untilMs)throws Exception{
        MediaExtractor x=new MediaExtractor();MediaCodec dec=null;
        int[] peaks={0,0};
        try(RandomAccessFile l=new RandomAccessFile(left,"rw");RandomAccessFile r=new RandomAccessFile(right,"rw")){
            l.setLength(0);r.setLength(0);l.seek(44);r.seek(44);
            x.setDataSource(f.toString());x.selectTrack(0);
            if(fromMs>0){
                x.seekTo(fromMs*1000,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                while(x.getSampleTime()>=0&&x.getSampleTime()+500<fromMs*1000)x.advance();
                if(x.getSampleTime()<0||Math.abs(x.getSampleTime()-fromMs*1000)>64000)throw new IOException("Cannot seek to audio section");
            }
            MediaFormat fmt=x.getTrackFormat(0);
            dec=MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));dec.configure(fmt,null,null,0);dec.start();
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean end=false;int stall=0;
            while(true){
                if(++stall>1000)throw new IOException("Decoder timeout");
                int i=end?-1:dec.dequeueInputBuffer(5000);
                if(i>=0){
                    int n=x.getSampleTime()/1000>=untilMs?-1:x.readSampleData(dec.getInputBuffer(i),0);end=n<0;
                    dec.queueInputBuffer(i,0,Math.max(0,n),end?0:x.getSampleTime(),end?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                    if(!end)x.advance();
                }
                int j=dec.dequeueOutputBuffer(info,5000);
                if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat out=dec.getOutputFormat();
                    if(out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=2||out.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=16000)throw new IOException("Expected stereo 16 kHz audio");
                }
                if(j>=0){
                    stall=0;
                    ByteBuffer b=dec.getOutputBuffer(j).order(ByteOrder.LITTLE_ENDIAN);
                    ByteBuffer a=ByteBuffer.allocate(info.size/2).order(ByteOrder.LITTLE_ENDIAN);
                    ByteBuffer z=ByteBuffer.allocate(info.size/2).order(ByteOrder.LITTLE_ENDIAN);
                    while(b.remaining()>=4){
                        short lv=b.getShort(),rv=b.getShort();
                        peaks[0]=Math.max(peaks[0],Math.abs(lv));peaks[1]=Math.max(peaks[1],Math.abs(rv));
                        a.putShort(lv);z.putShort(rv);
                    }
                    l.write(a.array());r.write(z.array());dec.releaseOutputBuffer(j,false);
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
                }
            }
            for(RandomAccessFile out:new RandomAccessFile[]{l,r}){
                int len=(int)out.length()-44;
                out.seek(0);out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                  .put("RIFF".getBytes()).putInt(36+len).put("WAVEfmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)1)
                  .putInt(16000).putInt(32000).putShort((short)2).putShort((short)16).put("data".getBytes()).putInt(len).array());
            }
            return peaks;
        }finally{x.release();if(dec!=null)dec.release();}
    }
}
