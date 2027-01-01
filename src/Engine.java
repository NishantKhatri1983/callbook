package local.teamsnote;
import android.media.*;
import android.net.*;
import android.os.SystemClock;
import android.os.ParcelFileDescriptor;
import android.system.*;
import java.io.*;
import java.lang.reflect.Method;
import java.util.*;
import java.util.regex.*;

/** Only runs on the phone under an explicitly authorized Android shell session.
 * No recording unless our own app is connected and acknowledges a visible notice. */
public final class Engine {
    static final int GRACE=8000;
    static final String[] APPS = {"com.microsoft.teams","com.whatsapp"};
    static final String[] LABEL = {"Teams","WhatsApp"};
    static final int IDLE=0, START=1, BLOCK=2, END=3, FAIL=4, GAP=5, READY=6, SKIPPING=7;
    // Only a client requesting telemetry gets extended READY and idle packets.
    static final int TELEMETRY=128, EVENTS=16, SUPERVISED=32, MODERN=64;
    static final int IDLE_MS=30_000, SKIP_MS=2500, RECV_MS=40_000, CAP_TTL_MS=60_000;
    // Optional READY extension. Older clients and engines keep the original packet size.
    static final int IDENTITY=8;
    private static final long born=SystemClock.elapsedRealtime();
    private static long capCheckedAt=-CAP_TTL_MS;
    private static boolean supervisedCache;
    static int capabilities(boolean events){
        long now=SystemClock.elapsedRealtime();
        if(now-capCheckedAt>=CAP_TTL_MS){
            String parent=System.getenv("CALLBOOK_PARENT"),apk=System.getenv("CLASSPATH");
            supervisedCache=String.valueOf(android.system.Os.getppid()).equals(parent)&&apk!=null&&new File(apk).isFile();
            capCheckedAt=now;
        }
        return MODERN|(events?EVENTS:0)|(supervisedCache?SUPERVISED:0);
    }
    static final int GUARD_PENDING=4, ACTIVE_MS=6500;
    static int idleWait(boolean events,long age,long remaining){
        int base=!events?350:age<10_000?SKIP_MS:IDLE_MS;
        return remaining>0?(int)Math.min(base,remaining):base;
    }
    static StructPollfd readable(FileDescriptor fd){
        StructPollfd p=new StructPollfd();
        p.fd=fd;p.events=(short)OsConstants.POLLIN;
        return p;
    }
    static int poll(StructPollfd[] events,int timeout)throws ErrnoException{
        long deadline=SystemClock.uptimeMillis()+timeout;
        for(;;){
            try{return Os.poll(events,timeout);}
            catch(ErrnoException interrupted){
                if(interrupted.errno!=OsConstants.EINTR)throw interrupted;
                timeout=(int)(deadline-SystemClock.uptimeMillis());
                if(timeout<=0)return 0;
            }
        }
    }
    // One outstanding byte at most. A peer close and a playback change both wake poll.
    static final class IdleSignal implements AutoCloseable {
        final ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
        final StructPollfd[] events;
        final byte[] token={1};
        boolean signalled,closed;
        IdleSignal(FileDescriptor peer)throws IOException{
            events=new StructPollfd[]{readable(peer),readable(pipe[0].getFileDescriptor())};
        }
        synchronized void signal(){
            if(closed||signalled)return;
            try{Os.write(pipe[1].getFileDescriptor(),token,0,1);signalled=true;}
            catch(Exception failure){close();}
        }
        void await(int timeout)throws Exception{
            if(poll(events,timeout)==0)return;
            // No further client input is valid until the next server packet.
            if(events[0].revents!=0)throw new EOFException("Listener disconnected");
            synchronized(this){
                if(closed||!signalled||Os.read(pipe[0].getFileDescriptor(),token,0,1)!=1)
                    throw new IOException("Playback signal unavailable");
                signalled=false;
            }
        }
        public synchronized void close(){
            closed=true;
            for(ParcelFileDescriptor end:pipe)try{end.close();}catch(IOException ignored){}
        }
    }
    static final class Changes extends AudioManager.AudioPlaybackCallback implements AutoCloseable {
        final android.os.HandlerThread thread=new android.os.HandlerThread("PlaybackChanges");
        final IdleSignal wake;
        boolean registered;
        Changes(FileDescriptor peer)throws IOException{
            wake=new IdleSignal(peer);
            thread.start();
            try{
                audio.registerAudioPlaybackCallback(this,new android.os.Handler(thread.getLooper()));
                registered=true;
            }catch(RuntimeException unavailable){thread.quitSafely();}
        }
        public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> ignored){wake.signal();}
        public void close(){
            try{if(registered)audio.unregisterAudioPlaybackCallback(this);}
            catch(RuntimeException ignored){}
            finally{thread.quitSafely();wake.close();}
        }
    }
    static int uid(String name) throws Exception {
        // Prefer direct Binder lookup to avoid forking pm subprocesses on startup/reconnect.
        try{
            int found=FakeContext.get().getPackageManager().getPackageUid(name,
                android.content.pm.PackageManager.PackageInfoFlags.of(0));
            if(found>=10000)return found;
        }catch(android.content.pm.PackageManager.NameNotFoundException missing){
            return -1;
        }catch(Exception unavailable){ /* Fall back to pm below. */ }
        Process proc = new ProcessBuilder("pm","list","packages","--user","0","-U",name).start();
        try(BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()))){
            String line;
            while((line=r.readLine())!=null){
                Matcher m=Pattern.compile("package:"+Pattern.quote(name)+"\\s+uid:(\\d+)").matcher(line);
                if(m.matches())return Integer.parseInt(m.group(1));
            }
        } finally {proc.destroy();}
        return -1;
    }
    static AudioManager audio;
    static Method active,owner;
    static int[] ids={-1,-1};
    static int detect(int mask)throws Exception {
        for(AudioPlaybackConfiguration c:audio.getActivePlaybackConfigurations()){
            if(c.getAudioAttributes().getUsage()!=AudioAttributes.USAGE_VOICE_COMMUNICATION ||
                !(Boolean)active.invoke(c))continue;
            int uid=(int)owner.invoke(c);
            for(int i=0;i<2;i++)if(ids[i]>=10000 && uid==ids[i] && (mask&(1<<i))!=0)return i;
        }
        return -1;
    }
    public static void main(String[] args)throws Exception {
        if(android.os.Process.myUid()!=2000)throw new SecurityException();
        Workarounds.apply();
        audio=(AudioManager)FakeContext.get().getSystemService("audio");
        active=AudioPlaybackConfiguration.class.getDeclaredMethod("isActive");
        owner=AudioPlaybackConfiguration.class.getDeclaredMethod("getClientUid");
        active.setAccessible(true);owner.setAccessible(true);
        Object am=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class<?> api=Class.forName("android.app.IActivityManager");
        final int client=uid("local.teamsnote");
        if(client<10000)throw new SecurityException();
        android.os.Binder binder=new android.os.Binder(){
            protected boolean onTransact(int code,android.os.Parcel data,android.os.Parcel reply,int flags)throws android.os.RemoteException{
                if(code!=FIRST_CALL_TRANSACTION)return super.onTransact(code,data,reply,flags);
                if(getCallingUid()!=client)throw new SecurityException();
                data.enforceInterface(Link.AUTH);
                try{
                    android.os.ParcelFileDescriptor[] pair=android.os.ParcelFileDescriptor.createSocketPair();
                    android.system.Os.setsockoptTimeval(pair[0].getFileDescriptor(),android.system.OsConstants.SOL_SOCKET,android.system.OsConstants.SO_RCVTIMEO,android.system.StructTimeval.fromMillis(RECV_MS));
                    reply.writeNoException();pair[0].writeToParcel(reply,android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                    handover(pair[1]);
                    return true;
                }catch(Exception ex){throw new IllegalStateException(ex);}
            }
        };
        new Thread(()->{
            try{Class.forName("com.android.internal.os.BinderInternal").getMethod("joinThreadPool").invoke(null);}
            catch(Exception e){e.printStackTrace();}
        },"CallbookBinder").start();
        android.os.Bundle extra=new android.os.Bundle();extra.putBinder("engine",binder);
        while(true){
            try{
                android.os.Binder lease=new android.os.Binder();
                Object holder=api.getMethod("getContentProviderExternal",String.class,int.class,android.os.IBinder.class,String.class)
                    .invoke(am,Link.AUTH,0,lease,"Callbook");
                if(holder==null){SystemClock.sleep(2500);continue;}
                android.os.Bundle result;
                try{
                    Object provider=holder.getClass().getField("provider").get(holder);
                    result=(android.os.Bundle)Class.forName("android.content.IContentProvider").getMethod("call",
                        android.content.AttributionSource.class,String.class,String.class,String.class,android.os.Bundle.class)
                        .invoke(provider,FakeContext.get().getAttributionSource(),Link.AUTH,"attach",null,extra);
                }finally{
                    api.getMethod("removeContentProviderExternal",String.class,android.os.IBinder.class).invoke(am,Link.AUTH,lease);
                }
                android.os.IBinder life=result.getBinder("life");
                System.out.println("Callbook attached");
                // Polling a frozen, disarmed app with synchronous Binder calls can kill it.
                java.util.concurrent.CountDownLatch gone=new java.util.concurrent.CountDownLatch(1);
                android.os.IBinder.DeathRecipient death=gone::countDown;
                try{
                    life.linkToDeath(death,0);
                    try{gone.await();}
                    finally{life.unlinkToDeath(death,0);}
                }
                catch(android.os.DeadObjectException alreadyGone){}
                SystemClock.sleep(1000);
                if(uid("local.teamsnote")!=client)return;
            }catch(Exception ex){ex.printStackTrace();SystemClock.sleep(10000);}
        }
    }
    private static final Object ownerLock=new Object(),captureLock=new Object();
    private static ParcelFileDescriptor latest;
    static void handover(ParcelFileDescriptor next){
        synchronized(ownerLock){
            if(latest!=null)try{Os.shutdown(latest.getFileDescriptor(),OsConstants.SHUT_RDWR);}
                catch(ErrnoException ignored){}
            latest=next;
        }
        new Thread(()->runSession(next),"CallbookCapture").start();
    }
    static void runSession(ParcelFileDescriptor fd){
        // Only one thread owns audio. A replacement can interrupt a blocked socket
        // without racing descriptor reuse or waiting for the capture lock.
        synchronized(captureLock){
            try{
                synchronized(ownerLock){if(fd!=latest)return;}
                FileDescriptor peer=fd.getFileDescriptor();
                Os.setsockoptTimeval(peer,OsConstants.SOL_SOCKET,OsConstants.SO_RCVTIMEO,StructTimeval.fromMillis(4000));
                for(int i=0;i<2;i++)ids[i]=uid(APPS[i]);
                DataInputStream in=new DataInputStream(new FileInputStream(peer));
                int request=in.readUnsignedByte();
                try(Changes changes=new Changes(peer)){
                    serve(in,new DataOutputStream(new FileOutputStream(peer)),request&3,(request&TELEMETRY)!=0,(request&IDENTITY)!=0,changes);
                }
            }catch(Exception ex){System.out.println("Session ended "+ex);}
            finally{
                synchronized(ownerLock){if(fd==latest)latest=null;}
                try{fd.close();}catch(IOException ignored){}
            }
        }
    }
    static void serve(DataInputStream in,DataOutputStream out,int mask,boolean extended,boolean identity,Changes changes)throws Exception{
        long connected=SystemClock.elapsedRealtime(),guardDeadline=0;
        int supported=(ids[0]>=10000?1:0)|(ids[1]>=10000?2:0);
        // A live socket alone does not prove that playback queries still work.
        int id=detect(mask);
        out.writeByte(READY);
        out.writeByte(supported|(extended?capabilities(changes.registered):0)|(identity?IDENTITY:0));
        if(identity){
            out.writeLong(born);
            out.writeInt(android.os.Process.myPid());
            out.writeInt(Os.getppid());
        }
        int skip=-1;
        long skippedAt=0;
        while(mask!=0){
            if(id<0){
                if(SystemClock.elapsedRealtime()-skippedAt>=GRACE)skip=-1;
            }else if(id!=skip){
                guardDeadline=0;
                out.writeByte(START);out.writeByte(id);
                int answer=in.readUnsignedByte();
                boolean stopped;
                try{stopped=answer==0||capture(id,answer,in,out);}
                catch(IOException ex){throw ex;}
                catch(Exception ex){out.writeByte(FAIL);out.writeUTF("Audio access failed • "+ex.getClass().getSimpleName());return;}
                if(answer!=0)out.writeByte(END);
                skip=stopped?id:-1;skippedAt=SystemClock.elapsedRealtime();
            }else skippedAt=SystemClock.elapsedRealtime();
            out.writeByte((skip<0?IDLE:SKIPPING)|(extended?capabilities(changes.registered):0));
            int reply=in.readUnsignedByte(),next=reply&3;
            long now=SystemClock.elapsedRealtime();
            if((reply&GUARD_PENDING)==0||skip>=0)guardDeadline=0;
            else if(guardDeadline==0||guardDeadline<=now)guardDeadline=now+GRACE;
            long remaining=skip>=0?Math.min(SKIP_MS,Math.max(1,skippedAt+GRACE-now)):guardDeadline-now;
            // A short check only while reconnecting or waiting out per-call controls.
            if(next!=0&&mask==next)changes.wake.await(idleWait(changes.registered,now-connected,remaining));
            mask=next;
            if(mask!=0)id=detect(mask);
        }
    }
    // Each side has independent buffering. Remote audio drives the timeline.
    static final class Pair {
        byte[] left=new byte[12800],right=new byte[12800],pcm=new byte[6400];
        int l,r;
        void add(boolean mic,byte[] buf,int n){
            byte[] target=mic?left:right;
            int count=mic?l:r;
            if(count+n>target.length){
                int discard=count+n-target.length;
                System.arraycopy(target,discard,target,0,count-discard);
                count-=discard;
            }
            System.arraycopy(buf,0,target,count,n);
            if(mic)l=count+n;else r=count+n;
        }
        boolean pop(boolean waitMic,boolean mute,boolean drain){
            if(r<3200 && (!drain||r==0))return false;
            if(!drain&&waitMic&&l<3200&&r<6400)return false;
            int nl=Math.min(3200,l),nr=Math.min(3200,r);
            Arrays.fill(pcm,(byte)0);
            for(int i=0;i<nr;i+=2){
                if(!mute&&i+1<nl){pcm[i*2]=left[i];pcm[i*2+1]=left[i+1];}
                pcm[i*2+2]=right[i];pcm[i*2+3]=right[i+1];
            }
            l-=nl;r-=nr;
            System.arraycopy(left,nl,left,0,l);System.arraycopy(right,nr,right,0,r);
            return true;
        }
    }
    static boolean capture(int id,int answer,DataInputStream in,DataOutputStream out)throws Exception{
        PlaybackCapture remote=PlaybackCapture.start(ids[id]);
        MicCapture mic=null;
        try{
            if(answer==1)try{mic=MicCapture.start();}catch(Exception ignored){}
            Pair pair=new Pair();
            byte[] buf=new byte[3200];
            long check=0,last=SystemClock.elapsedRealtime(),lastData=last,gap=0;
            boolean paused=false;
            while(true){
                long now=SystemClock.elapsedRealtime();
                if(now-check>=200){
                    check=now;
                    int call=detect(3);
                    if(call!=id){
                        if(call>=0||now-last>=GRACE)return false;
                        paused=true;
                    }else{last=now;paused=false;}
                }
                int n=remote.read(buf);
                if(!paused&&(n<0||now-lastData>5000))throw new IllegalStateException("Playback stalled");
                if(paused)lastData=now;
                if(n>0){pair.add(false,buf,n);lastData=now;}
                int m=mic==null?0:mic.read(buf);
                if(m>0)pair.add(true,buf,m);
                if(paused){
                    pair.l=pair.r=0;
                    if(now-gap>=400){gap=now;out.writeByte(GAP);if(in.readUnsignedByte()==0)return true;}
                    SystemClock.sleep(15);continue;
                }
                if(pair.pop(mic!=null,answer!=1,false)){
                    out.writeByte(BLOCK);out.writeByte((mic==null?0:1)|(remote.isSilenced()?2:0));
                    out.write(pair.pcm);
                    answer=in.readUnsignedByte();
                    if(answer==0)return true;
                }
                if(m<=0&&n==0)SystemClock.sleep(8);
            }
        }finally{if(mic!=null)mic.stop();remote.stop();}
    }
}
