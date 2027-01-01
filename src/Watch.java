package local.teamsnote;
import local.teamsnote.Diagnostics.Event;
import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import android.util.Log;
import java.io.*;

public class Watch extends Service {
    static final String CH="capture", DONE="saved";
    static volatile Watch self;
    static void qa(Context c,String signal){
        if(prefs(c).getLong("qaUntil",0)>System.currentTimeMillis())Log.i("CallbookQA",signal);
    }
    static volatile File current;
    // The last audio packet and the asynchronous file commit are separate events.
    static final java.util.concurrent.atomic.AtomicInteger saving=new java.util.concurrent.atomic.AtomicInteger();
    volatile boolean starting,observedIdle,saveFailed;
    static volatile long beat,start;
    static volatile String status="Monitoring off",route="";
    static volatile boolean mute,skip;
    int source;
    private volatile NetworkHistory network;
    Event[] networkStatus(){
        NetworkHistory observer=network;
        return observer==null?new Event[0]:observer.snapshot();
    }
    // Persist only the user's controls, so a replacement engine cannot undo them mid-call.
    static void guard(Context c,int id,boolean stop,boolean muted){
        SharedPreferences.Editor e=prefs(c).edit();
        if(stop||muted)e.putInt("guardSource",id).putBoolean("guardStop",stop);
        else e.remove("guardSource").remove("guardStop");
        e.commit();
    }
    static int answer(Context c,int id){
        SharedPreferences p=prefs(c);
        if(p.getInt("guardSource",-1)==id)return p.getBoolean("guardStop",false)?0:2;
        return p.getBoolean("mic",true)?1:2;
    }
    volatile boolean running,online,confirmedLoss,providerPresent;
    volatile long engineBirth;
    volatile int enginePid,parentPid;
    static void refreshStatus(){
        Watch w=self;
        if(w==null||!w.running)return;
        if(AudioRecovery.enabled(w))w.providerPresent=AudioRecovery.provider(w)!=null;
        else w.providerPresent=false;
        synchronized(w){if(current==null)w.update(status);}
    }
    volatile int supported,features;
    volatile long lastResponse;
    final long since=SystemClock.elapsedRealtime();
    String ready(){
        int selected=mask();
        if((selected&supported)==0)return "No selected app accessible";
        return (selected&supported)==selected?"Armed":"Only one app accessible";
    }
    volatile ParcelFileDescriptor socket;
    PowerManager.WakeLock lock;
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("callbook",0);}
    static String health(){
        Watch w=self;
        if(w!=null&&w.running&&(current==null&&AudioRecovery.paused()||!w.online||!Health.connected()||Health.stale(w)))return AudioRecovery.offline();
        return status;
    }
    static void channels(Context c){
        NotificationManager m=c.getSystemService(NotificationManager.class);
        NotificationChannel n=new NotificationChannel(CH,"Recorder & live timer",NotificationManager.IMPORTANCE_DEFAULT);
        n.setSound(null,null); n.enableVibration(false);m.createNotificationChannel(n);
        m.createNotificationChannel(new NotificationChannel(DONE,"Recorded calls",NotificationManager.IMPORTANCE_DEFAULT));
    }
    static PendingIntent open(Context c,File file){
        Intent i=new Intent(c,Home.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if(file!=null)i.putExtra("call",file.getName());
        return PendingIntent.getActivity(c,file==null?0:file.getName().hashCode(),i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    static void notice(Context c,File file,String title,String line){
        channels(c);
        Notification n=new Notification.Builder(c,DONE).setSmallIcon(R.drawable.wave)
            .setContentTitle(title).setContentText(line).setContentIntent(open(c,file)).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build();
        c.getSystemService(NotificationManager.class).notify(file==null?2:file.getName().hashCode(),n);
    }
    PendingIntent action(String id){
        return PendingIntent.getService(this,id.hashCode(),new Intent(this,Watch.class).setAction(id),PendingIntent.FLAG_IMMUTABLE);
    }
    Notification build(){
        boolean rec=current!=null;
        String title=health();
        String support=Health.support(this,this);
        if("Armed".equals(title)&&support.startsWith("Recovery limited"))title="Armed · recovery limited";
        Notification.Builder n=new Notification.Builder(this,CH).setSmallIcon(R.drawable.wave)
           .setContentTitle(rec?"Recording • "+route:title)
           .setContentText(rec?(mute?"Remote only • Callbook mic off":"Local mic on, even if muted in the call"):support)
           .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(this,current))
           .setVisibility(Notification.VISIBILITY_PRIVATE).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if(rec){
            n.setWhen(start).setUsesChronometer(true).setShowWhen(true).setCategory(Notification.CATEGORY_STATUS);
            if(Build.VERSION.SDK_INT>=36)n.getExtras().putBoolean("android.requestPromotedOngoing",true);
            if(prefs(this).getBoolean("mic",true))n.addAction(new Notification.Action.Builder(null,mute?"Enable mic":"Mute here",action("mute")).build());
            n.addAction(new Notification.Action.Builder(null,"Stop recording",action("stop")).build());
        }else{
            if(RecoveryPolicy.PAUSED.equals(title)||RecoveryPolicy.RESTORING.equals(title)){
                n.setColor(RecoveryPolicy.PAUSED.equals(title)?Home.AMBER:Home.BLUE);
                n.setStyle(new Notification.BigTextStyle().bigText(support));
            }else if("Recording unavailable".equals(title)){
                long gap=Health.ongoing(this);
                if(gap>0)n.setWhen(System.currentTimeMillis()-gap).setUsesChronometer(true).setShowWhen(true);
                n.setStyle(new Notification.BigTextStyle().bigText(support+". Calls may be missed. Open Callbook to review recovery."));
                n.setColor(0xffe76065);
            }
            if(!AudioRecovery.paused())n.addAction(new Notification.Action.Builder(null,"Check now",action("check")).build());
        }
        return n.build();
    }
    synchronized void update(String text){
        if(!running||self!=this)return;
        if(!status.equals(text))qa(this,text);
        status=text;
        if(running)getSystemService(NotificationManager.class).notify(1,build());
    }
    boolean allowed(){return Recovery.allowed(this);}
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent i,int flags,int id){
        String a=i==null?"resume":i.getAction();
        if("off".equals(a)){off();return START_NOT_STICKY;}
        if("check".equals(a)){
            if(running){HealthJob.check(this,false);return START_STICKY;}
            if(Recovery.requested(this)){AudioRecovery.defer(this,true);a="resume";}
            else{stopSelf();return START_NOT_STICKY;}
        }
        if("retry".equals(a)){
            if(running){AudioRecovery.request(this,true);synchronized(Link.life){Link.life.notifyAll();}return START_STICKY;}
            if(Recovery.requested(this)){AudioRecovery.defer(this,true);a="resume";}
            else{stopSelf();return START_NOT_STICKY;}
        }
        if("stop".equals(a)||"mute".equals(a)){
            if(current!=null){
                if("stop".equals(a))skip=true;else mute=!mute;
                guard(this,source,skip,mute);
                if(!skip)update(status);
            }
            if(running)return START_STICKY;
            stopSelf();return START_NOT_STICKY;
        }
        if(running)return START_STICKY;
        channels(this);
        boolean manual="arm".equals(a);
        if(!allowed()||(!manual&&!Recovery.requested(this))){
            if(!allowed()&&prefs(this).getBoolean("requested",false))Recovery.disarm(this,Event.NOTIF_OFF);
            stopSelf();return START_NOT_STICKY;
        }
        status="Checking recorder";beat=SystemClock.uptimeMillis();
        try{startForeground(1,build());}
        catch(IllegalStateException|SecurityException denied){
            status="Monitoring off";stopSelf();
            Recovery.alert(this,"Monitoring paused","Open Callbook to resume monitoring.");
            return START_NOT_STICKY;
        }
        running=true;self=this;
        if(manual||!prefs(this).contains("armedAt"))
            prefs(this).edit().putBoolean("requested",true).putLong("armedAt",System.currentTimeMillis()).commit();
        Observation.resume(this);
        Health.started(this,manual);
        providerPresent=AudioRecovery.enabled(this)&&AudioRecovery.provider(this)!=null;
        network=new NetworkHistory(this);
        network.start();
        PrivateApi.refresh(this);
        HealthJob.schedule(this);
        AudioRecovery.consumePending(this);
        HealthSignal.changed(this);
        new Thread(this::loop,"CallbookMonitor").start();
        return START_STICKY;
    }
    void off(){off(Event.STOP);}
    void off(Event reason){
        disconnect();
        Recovery.disarm(this,reason);
        stopSelf();
    }
    synchronized void disconnect(){
        running=false;
        PrivateApi.stop(this);
        if(network!=null){network.stop();network=null;}
        synchronized(Link.life){Link.life.notifyAll();}
        resetSocket();
    }
    void resetSocket(){
        ParcelFileDescriptor s=socket;
        if(s!=null){
            try{android.system.Os.shutdown(s.getFileDescriptor(),android.system.OsConstants.SHUT_RDWR);}catch(Exception ignored){}
        }
    }
    public void onDestroy(){
        disconnect();
        if(self==this){self=null;status="Monitoring off";}
        super.onDestroy();
    }
    int mask(){
        return (prefs(this).getBoolean("teams",true)?1:0)|(prefs(this).getBoolean("wa",true)?2:0);
    }
    long offlineSince=-1;
    volatile boolean warned;
    synchronized void disconnected(){
        if(!running||self!=this)return;
        long now=SystemClock.uptimeMillis();
        if(offlineSince<0){
            offlineSince=now;
            Event loss=Diagnostics.loss(online,Health.connected());
            confirmedLoss=loss==Event.ENGINE_STOPPED||(!Health.connected()&&confirmedLoss);
            online=false;
            Health.lost(this,System.currentTimeMillis(),loss);
            update("Reconnecting audio");
            HealthSignal.changed(this);
        }else if(!warned&&!AudioRecovery.paused()&&!AudioRecovery.restoring()&&now-offlineSince>=15000){
            warned=true;
            update("Audio access offline");
            if(!Health.connected())HealthSignal.changed(this);
            String text=AudioRecovery.enabled(this)
                ?AudioRecovery.detail(this)+". Callbook retries automatically when Wi-Fi or Wireless debugging returns."
                :"Tap to restore phone audio access. Callbook will keep checking.";
            Recovery.alert(this,"Callbook cannot detect calls",text,AudioRecovery.enabled(this));
        }
    }
    void loop(){
        while(running){
            IBinder before=Link.recorder;
            try{
                if(!allowed()){off(Event.NOTIF_OFF);break;}
                connect();
            }catch(Exception ex){
                if(!running)break;
                if(offlineSince<0)Log.w("Callbook","Audio link interrupted: "+ex.getClass().getSimpleName());
                disconnected();
                // Give the existing supervisor first chance to replace the child.
                if(!AudioRecovery.paused()&&SystemClock.uptimeMillis()-offlineSince>=2500&&AudioRecovery.enabled(this)&&!Health.connected())
                    AudioRecovery.request(this,false);
                synchronized(Link.life){
                    beat=SystemClock.uptimeMillis();
                    // No periodic reconnect attempts during a confirmed hold. Restore,
                    // disarm and a new engine attachment all signal the same monitor.
                    long wait=warned?(Health.connected()?5000:60000):1500;
                    if(AudioRecovery.paused()&&before==null)wait=0;
                    try{if(running&&before==Link.recorder)Link.life.wait(wait);}
                    catch(InterruptedException ignored){}
                }
            }
        }
    }
    volatile long idlePackets,connections;
    static final class Controls {
        private long since=-1;
        private boolean skipping;
        boolean idle(Context c,boolean skipped,long now){
            if(skipped){skipping=true;since=-1;return false;}
            if(prefs(c).contains("guardSource")){
                if(since<0)since=now;
                // SKIPPING -> IDLE confirms the engine already waited its grace period.
                if(skipping||now-since>=Engine.GRACE)guard(c,0,false,false);
            }
            skipping=false;
            if(prefs(c).contains("guardSource"))return true;
            since=-1;
            return false;
        }
        int start(Context c,int id,long now){
            if(since>=0&&now-since>=Engine.GRACE)guard(c,0,false,false);
            since=-1;skipping=false;
            return answer(c,id);
        }
    }
    // The transferred socket has a long idle timeout. Bound every active read,
    // including partial PCM frames, without changing the owner's socket options.
    static final class Stream extends FilterInputStream {
        final android.system.StructPollfd[] poll;
        boolean active;
        Stream(FileDescriptor fd){
            super(new FileInputStream(fd));
            poll=new android.system.StructPollfd[]{Engine.readable(fd)};
        }
        void waitForData(int timeout)throws IOException{
            try{
                if(Engine.poll(poll,timeout)==0)throw new java.net.SocketTimeoutException("Audio stalled");
            }catch(android.system.ErrnoException e){throw new IOException(e);}
        }
        public int read()throws IOException{
            if(active)waitForData(Engine.ACTIVE_MS);
            return in.read();
        }
        public int read(byte[] b,int off,int len)throws IOException{
            if(active&&len>0)waitForData(Engine.ACTIVE_MS);
            return in.read(b,off,len);
        }
    }
    static boolean policyDue(boolean active,long elapsed){return elapsed>=(active?1000:Engine.IDLE_MS);}
    void connect()throws Exception{
        Store.Session session=null;
        boolean interrupted=true;int blocks=0;boolean gap=false;
        try(ParcelFileDescriptor s=Link.connect()){
            socket=s;
            if(!running)return;
            // Receive timeout is configured before transfer by the descriptor owner.
            DataOutputStream out=new DataOutputStream(new FileOutputStream(s.getFileDescriptor()));
            Stream stream=new Stream(s.getFileDescriptor());
            DataInputStream in=new DataInputStream(stream);
            Controls controls=new Controls();
            out.writeByte(mask()|Engine.TELEMETRY|Engine.IDENTITY);
            byte[] pcm=null;long checked=0;
            while(running){
                int packet=in.readUnsignedByte();if(!running)return;
                int op=packet&15;
                beat=SystemClock.uptimeMillis();
                lastResponse=System.currentTimeMillis();
                if(policyDue(session!=null,beat-checked)){
                    checked=beat;
                    if(!allowed()){off(Event.NOTIF_OFF);return;}
                    if(session!=null){
                        if((mask()&(1<<source))==0)return;
                        if(!mute&&!prefs(this).getBoolean("mic",true)){mute=true;update("Remote only");}
                    }
                }
                if(op==Engine.READY){
                    connections++;
                    int info=in.readUnsignedByte();
                    supported=info&3;
                    features=info&~(3|Engine.IDENTITY);
                    if((info&Engine.IDENTITY)!=0){
                        long born=in.readLong();
                        int pid=in.readInt(),parent=in.readInt();
                        Health.identify(this,this,born,pid,(features&Engine.SUPERVISED)!=0?parent:0);
                    }else{engineBirth=0;enginePid=parentPid=0;}
                    if((mask()&supported)==0)throw new IOException("No supported apps");
                    offlineSince=-1;warned=false;online=true;confirmedLoss=false;
                    HealthSignal.changed(this);
                    Health.event(this,Event.READY);
                    Health.finishGap(this,true);
                    AudioRecovery.ready(this);
                    Recovery.clear(this);
                    update(ready());
                }else if(op==Engine.IDLE||op==Engine.SKIPPING){
                    observedIdle=op==Engine.IDLE;
                    int previous=features;
                    features=packet&~15;
                    if((previous&Engine.SUPERVISED)!=0&&(features&Engine.SUPERVISED)==0){
                        Health.event(this,lastResponse,Event.SUPERVISOR);
                        Recovery.alert(this,"Audio recovery unavailable","Start a fresh phone audio session to restore automatic recovery.");
                    }
                    if((previous&Engine.SUPERVISED)==0&&(features&Engine.SUPERVISED)!=0)
                        Health.event(this,Event.PARENT_OK);
                    Observation.packet(this);
                    String state=ready();
                    if(!state.equals(status)||((previous^features)&Engine.SUPERVISED)!=0)update(state);
                    idlePackets++;
                    boolean guarded=controls.idle(this,op==Engine.SKIPPING,SystemClock.elapsedRealtime());
                    out.writeByte(mask()|(guarded?Engine.GUARD_PENDING:0));
                }else if(op==Engine.START){
                    starting=true;
                    observedIdle=false;
                    stream.active=true;
                    int id=in.readUnsignedByte();
                    if(id>1||(mask()&(1<<id))==0||!allowed()){
                        if(!allowed()){out.writeByte(0);off(Event.NOTIF_OFF);return;}
                        out.writeByte(0);return;
                    }
                    checked=beat;
                    int answer=controls.start(this,id,SystemClock.elapsedRealtime());
                    if(answer==0){out.writeByte(0);stream.active=false;starting=false;continue;}
                    lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Callbook:active");
                    lock.acquire(8*3600000L);
                    source=id;route=Engine.LABEL[id];skip=false;mute=answer==2;
                    session=new Store.Session(this,id,prefs(this).getBoolean("live",false));
                    start=session.start;current=session.dir;blocks=0;gap=false;
                    starting=false;
                    update("Recording "+route);
                    out.writeByte(mute?2:1);
                }else if(op==Engine.BLOCK){
                    if(pcm==null)pcm=new byte[6400];
                    int flags=in.readUnsignedByte();in.readFully(pcm);
                    if((flags&1)==0&&!mute){mute=true;update("Remote only");}
                    if((flags&2)!=0&&!status.contains("silenced")){update("Playback silenced");Store.put(current,"warning","Android silenced remote audio during this call");}
                    Observation.packet(this);
                    session.block(pcm);out.writeByte(skip?0:mute?2:1);
                    gap=false;
                    if(++blocks%50==0||blocks==2)qa(this,"frames="+blocks+" micPeak="+session.mic+" remotePeak="+session.other+" flags="+flags);
                }else if(op==Engine.GAP){
                    Observation.packet(this);
                    if(!gap){gap=true;qa(this,"Voice playback stopped • waiting for teardown");}
                    out.writeByte(skip?0:mute?2:1);
                }else if(op==Engine.END){
                    stream.active=false;
                    closeSession(session,false);session=null;
                    if(!skip&&prefs(this).getInt("guardSource",-1)==source)guard(this,source,false,false);
                    update(ready());
                }else if(op==Engine.FAIL){
                    String err=in.readUTF();notice(this,null,"Capture unsuccessful",err);throw new IOException(err);
                }else throw new IOException("Unexpected recorder state");
            }
        }finally{
            observedIdle=false;
            starting=false;
            socket=null;
            if(session!=null)closeSession(session,interrupted);
            if(lock!=null&&lock.isHeld())lock.release();
        }
    }
    void closeSession(Store.Session session,boolean interrupted){
        File saved=session.dir;
        saving.incrementAndGet();
        current=null;start=0;
        if(interrupted)try{Store.put(saved,"warning","Recording interrupted");}catch(Exception ignored){}
        if(lock!=null&&lock.isHeld())lock.release();
        session.end(()->{
            boolean ok=new File(saved,"call.m4a").exists();
            saveFailed=!ok;
            saving.decrementAndGet();
            qa(this,"Saved="+ok+" source="+Store.read(saved,"source")+" durationMs="+Store.read(saved,"duration")+
                " bytes="+new File(saved,"call.m4a").length()+" peaks="+Store.read(saved,"signal")+" interrupted="+interrupted);
            notice(this,saved,ok?"Recorded • "+Store.read(saved,"source"):"Recording incomplete",
                ok?Store.time(Long.parseLong("0"+Store.read(saved,"duration"))/1000)+" • Tap to play":"Open Callbook to check audio access");
        });
    }
}
