package local.teamsnote;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import android.content.*;
import android.media.*;
import android.util.*;
import java.util.concurrent.*;

final class Store {
    static final ExecutorService disk=Executors.newSingleThreadExecutor();
    static volatile int version;
    static volatile String trouble="";
    static File root(Context c){File f=new File(c.getFilesDir(),"calls");f.mkdirs();return f;}
    static File[] list(File dir,String suffix){
        File[] a=dir.listFiles(f->f.getName().endsWith(suffix));
        if(a==null)return new File[0];
        Arrays.sort(a);return a;
    }
    static String read(File dir,String name){
        try{return new String(Files.readAllBytes(new File(dir,name).toPath()),"UTF-8");}
        catch(Exception ex){return "";}
    }
    static synchronized void put(File dir,String name,String s)throws IOException{
        if(!dir.isDirectory())throw new IOException("Session unavailable");
        File f=new File(dir,name),tmp=new File(dir,name+".tmp");
        Files.write(tmp.toPath(),s.getBytes("UTF-8"));
        if(!tmp.renameTo(f))throw new IOException("Save failed");
        version++;
    }
    static String time(long sec){return String.format(Locale.US,"%02d:%02d",sec/60,sec%60);}
    static void remove(File dir)throws IOException{
        for(File f:list(dir,""))Files.deleteIfExists(f.toPath());
        Files.deleteIfExists(dir.toPath());version++;
    }
    static int peak(byte[] pcm,int side){
        int peak=0;
        for(int i=side*2;i+1<pcm.length;i+=4)peak=Math.max(peak,Math.abs((pcm[i]&255)|(pcm[i+1]<<8)));
        return peak;
    }
    static class Session {
        final File dir;
        final long start;
        int count,bytes,mic,other;
        File part;
        FileOutputStream out;
        final Context ctx;
        final boolean live;
        final StringBuilder peaks=new StringBuilder();
        Session(Context c,int source,boolean live)throws Exception{
            this(c,source,live,System.currentTimeMillis());
        }
        Session(Context c,int source,boolean live,long time)throws Exception{
            start=time;
            ctx=c;this.live=live;
            dir=new File(root(c),start+"-"+source);
            if(!dir.mkdir())throw new IOException("Recording folder unavailable");
            put(dir,"open","1");put(dir,"source",Engine.LABEL[source]);
            if(live)try{Jobs.configure(c,dir,"live","");}catch(Exception ignored){put(dir,"state","Live unavailable • audio saved locally");}
        }
        void block(byte[] pcm)throws Exception{
            if(out==null){
                if(dir.getUsableSpace()<24L*1024*1024)throw new IOException("Low storage");
                part=new File(dir,String.format(Locale.US,"%07d.part",count++));
                out=new FileOutputStream(part);
            }
            out.write(pcm);
            int l=peak(pcm,0),r=peak(pcm,1);
            mic=Math.max(l,mic);other=Math.max(r,other);
            peaks.append((char)(33+Math.min(90,(int)Math.sqrt(Math.max(l,r))/2)));
            bytes+=pcm.length;
            if(bytes>=64000*32)seal();
        }
        void seal()throws Exception{
            if(out==null)return;
            out.close();out=null;
            File raw=change(part,".pcm");
            if(!part.renameTo(raw))throw new IOException("Saving failed");
            put(dir,"wave",peaks.toString());
            bytes=0;
            disk.execute(()->{
                try{
                    compress(raw);
                    if(live)Jobs.schedule(ctx);
                }catch(Exception e){problem(dir,e);}
            });
        }
        void end(Runnable done){
            try{seal();put(dir,"signal",mic+" "+other);}
            catch(Exception ex){problem(dir,ex);}
            disk.execute(()->{
                try{finish(ctx,dir);}catch(Exception e){problem(dir,e);}
                finally{done.run();}
            });
        }
    }
    static File change(File f,String ext){return new File(f.getParent(),f.getName().split("\\.")[0]+ext);}
    static void problem(File dir,Exception e){
        trouble="Recording needs recovery • "+e.getClass().getSimpleName();
        Log.e("Callbook","Audio storage",e);
        try{put(dir,"warning",trouble);}catch(Exception ignored){}
    }
    // 32 seconds is exactly 500 AAC frames. Each journal is independently recoverable.
    static void compress(File raw)throws Exception{
        if(raw.length()<4){raw.delete();return;}
        File output=change(raw,".m4a"),tmp=change(raw,".building");
        if(output.exists()){raw.delete();return;}
        MediaCodec enc=MediaCodec.createEncoderByType("audio/mp4a-latm");
        MediaMuxer mux=null;
        try(FileInputStream in=new FileInputStream(raw)){
            MediaFormat fmt=MediaFormat.createAudioFormat("audio/mp4a-latm",16000,2);
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE,64000);
            enc.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);enc.start();
            mux=new MediaMuxer(tmp.toString(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            int track=-1,pos=0,stalls=0;boolean eos=false;
            byte[] data=new byte[4096];
            while(true){
                if(++stalls>1200)throw new IOException("Audio encoder timed out");
                int i=eos?-1:enc.dequeueInputBuffer(5000);
                if(i>=0){
                    ByteBuffer b=enc.getInputBuffer(i); b.clear();
                    int n=in.read(data,0,Math.min(data.length,b.remaining()));
                    eos=n<0;if(!eos)b.put(data,0,n);
                    enc.queueInputBuffer(i,0,Math.max(0,n),pos*1000000L/64000,eos?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                    pos+=Math.max(n,0);stalls=0;
                }
                int j=enc.dequeueOutputBuffer(info,eos?10000:0);
                if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){track=mux.addTrack(enc.getOutputFormat());mux.start();}
                if(j>=0){
                    stalls=0;
                    if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0&&info.size>0)
                        mux.writeSampleData(track,enc.getOutputBuffer(j),info);
                    enc.releaseOutputBuffer(j,false);
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)break;
                }
            }
            mux.stop();mux.release();mux=null;
            put(raw.getParentFile(),change(raw,".samples").getName(),Long.toString(raw.length()/4));
            if(!tmp.renameTo(output))throw new IOException("Audio rename failed");
            raw.delete();
        }finally{enc.release();if(mux!=null)mux.release();}
    }
    static void finish(Context c,File dir)throws Exception{
        for(File f:list(dir,".part"))if(!f.renameTo(change(f,".pcm")))throw new IOException("Journal recovery failed");
        for(File f:list(dir,".pcm"))compress(f);
        File finalFile=join(dir);
        MediaMetadataRetriever m=new MediaMetadataRetriever();
        try{m.setDataSource(finalFile.toString());put(dir,"duration",m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}
        finally{m.release();}
        new File(dir,"open").delete();
        if(read(dir,"task").isEmpty()&&!new File(dir,"retry").exists())cleanChunks(dir);
        else Jobs.schedule(c);
        version++;
    }
    static File join(File dir)throws Exception{
        File[] chunks=list(dir,".m4a");
        if(chunks.length==0)throw new IOException("No recorded audio");
        File finalFile=new File(dir,"call.m4a");
        if(!finalFile.exists()){
            File tmp=new File(dir,"join.tmp");
            MediaMuxer mux=new MediaMuxer(tmp.toString(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            long offset=0;
            int track=-1;
            try{
                ByteBuffer bytes=ByteBuffer.allocate(65536);
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                for(File f:chunks){
                    MediaExtractor ex=new MediaExtractor();
                    try{
                        ex.setDataSource(f.toString());ex.selectTrack(0);
                        if(track<0){track=mux.addTrack(ex.getTrackFormat(0));mux.start();}
                        long samples=Long.parseLong(read(dir,change(f,".samples").getName()));
                        // This phone's AAC encoder primes with two frames. Measure available
                        // padding too, so a shorter encoder output does not drop content.
                        long frameCount=(ex.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION)+32000L)/64000L;
                        long target=(samples+1023)/1024;
                        long trim=Math.max(0,Math.min(2,frameCount-target));
                        for(int i=0;i<trim;i++)ex.advance();
                        long first=ex.getSampleTime(),last=offset;
                        while(true){
                            bytes.clear();int n=ex.readSampleData(bytes,0);if(n<0||target--<=0)break;
                            last=offset+ex.getSampleTime()-first;
                            info.set(0,n,last,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                            mux.writeSampleData(track,bytes,info);ex.advance();
                        }
                        offset=last+64000;
                    }finally{ex.release();}
                }
                mux.stop();
            }finally{mux.release();}
            if(!tmp.renameTo(finalFile))throw new IOException("Join failed");
        }
        return finalFile;
    }
    static void cleanChunks(File dir){
        for(File f:list(dir,".m4a"))if(!f.getName().equals("call.m4a"))f.delete();
    }
    static void recover(Context c){
        disk.execute(()->{
            for(File f:list(root(c),"")){
                if(f.equals(Watch.current))continue;
                if(new File(f,"open").exists()){
                    try{put(f,"warning","Recovered after interruption");finish(c,f);}
                    catch(Exception e){problem(f,e);}
                }
                if(!read(f,"task").isEmpty())Jobs.schedule(c);
            }
        });
    }
}
