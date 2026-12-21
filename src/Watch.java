package local.teamsnote;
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
    static volatile long beat,start;
    static volatile String status="Monitoring off",route="";
    static volatile boolean mute,skip;
    volatile boolean running;
    volatile ParcelFileDescriptor socket;
    PowerManager.WakeLock lock;
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("callbook",0);}
    static String health(){
        if(self!=null&&SystemClock.elapsedRealtime()-beat>6000)return "Recorder unavailable";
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
        return PendingIntent.getService(this,0,new Intent(this,Watch.class).setAction(id),PendingIntent.FLAG_IMMUTABLE);
    }
    Notification build(){
        boolean rec=current!=null;
        Notification.Builder n=new Notification.Builder(this,CH).setSmallIcon(R.drawable.wave)
           .setContentTitle(rec?"Recording • "+route:status)
           .setContentText(rec?(mute?"Remote only • Callbook mic off":"Local mic on, even if muted in the call"):"Callbook  •  Tap to manage")
           .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(this,current))
           .setVisibility(Notification.VISIBILITY_PRIVATE).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if(rec){
            n.setWhen(start).setUsesChronometer(true).setShowWhen(true).setCategory(Notification.CATEGORY_STATUS);
            if(Build.VERSION.SDK_INT>=36)n.getExtras().putBoolean("android.requestPromotedOngoing",true);
            if(prefs(this).getBoolean("mic",true))n.addAction(new Notification.Action.Builder(null,mute?"Enable mic":"Mute here",action("mute")).build());
            n.addAction(new Notification.Action.Builder(null,"Stop recording",action("stop")).build());
        }else n.addAction(new Notification.Action.Builder(null,"Disarm",action("off")).build());
        return n.build();
    }
    void update(String text){
        if(!status.equals(text))qa(this,text);
        status=text;
        if(running)getSystemService(NotificationManager.class).notify(1,build());
    }
    boolean allowed(){
        NotificationManager m=getSystemService(NotificationManager.class);
        return m.areNotificationsEnabled()&&m.getNotificationChannel(CH).getImportance()!=0;
    }
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent i,int flags,int id){
        String a=i==null?"arm":i.getAction();
        if("off".equals(a)){off();return START_NOT_STICKY;}
        if("stop".equals(a)||"mute".equals(a)){
            if(current!=null){if("stop".equals(a))skip=true;else{mute=!mute;update(status);}}
            if(!running)stopSelf();return START_NOT_STICKY;
        }
        if(!running){
            channels(this);running=true;self=this;status="Checking recorder";beat=SystemClock.elapsedRealtime();
            startForeground(1,build());prefs(this).edit().putBoolean("requested",true).apply();
            new Thread(this::loop,"CallbookMonitor").start();
        }
        return START_STICKY;
    }
    void off(){
        prefs(this).edit().putBoolean("requested",false).apply();
        running=false;
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        stopSelf();
    }
    public void onDestroy(){
        running=false;
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        if(self==this){self=null;status="Monitoring off";}
        super.onDestroy();
    }
    int mask(){
        return (prefs(this).getBoolean("teams",true)?1:0)|(prefs(this).getBoolean("wa",true)?2:0);
    }
    void loop(){
        while(running){
            try{
                if(!allowed()||mask()==0){off();break;}
                connect();
            }catch(Exception ex){
                if(running){
                    Log.w("Callbook","Capture link: "+ex);
                    update("Audio access offline");
                    for(int i=0;i<10&&running;i++){beat=SystemClock.elapsedRealtime();SystemClock.sleep(500);}
                }
            }
        }
    }
    void connect()throws Exception{
        Store.Session session=null;
        boolean interrupted=true;int blocks=0;boolean gap=false;
        try(ParcelFileDescriptor s=Link.connect()){
            socket=s;
            // Receive timeout is configured before transfer by the descriptor owner.
            DataOutputStream out=new DataOutputStream(new FileOutputStream(s.getFileDescriptor()));
            DataInputStream in=new DataInputStream(new FileInputStream(s.getFileDescriptor()));
            out.writeByte(mask());
            byte[] pcm=new byte[6400];long checked=0;
            while(running){
                int op=in.readUnsignedByte();beat=SystemClock.elapsedRealtime();
                if(beat-checked>1000){
                    checked=beat;
                    if(!allowed()){off();return;}
                }
                if(op==Engine.READY){
                    int supported=in.readUnsignedByte();
                    if((mask()&supported)==0)throw new IOException("No supported apps");
                    update((mask()&supported)==mask()?"Armed":"Only one app accessible");
                }else if(op==Engine.IDLE){
                    out.writeByte(mask());
                }else if(op==Engine.START){
                    int id=in.readUnsignedByte();
                    if(id>1||(mask()&(1<<id))==0||!allowed()){out.writeByte(0);return;}
                    lock=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Callbook:active");
                    lock.acquire(8*3600000L);
                    route=Engine.LABEL[id];skip=false;mute=!prefs(this).getBoolean("mic",true);
                    session=new Store.Session(this,id,prefs(this).getBoolean("live",false));
                    start=session.start;current=session.dir;blocks=0;gap=false;
                    update("Recording "+route);
                    out.writeByte(mute?2:1);
                }else if(op==Engine.BLOCK){
                    int flags=in.readUnsignedByte();in.readFully(pcm);
                    if((flags&1)==0&&!mute){mute=true;update("Remote only");}
                    if((flags&2)!=0&&!status.contains("silenced")){update("Playback silenced");Store.put(current,"warning","Android silenced remote audio during this call");}
                    session.block(pcm);out.writeByte(skip?0:mute?2:1);
                    gap=false;
                    if(++blocks%50==0||blocks==2)qa(this,"frames="+blocks+" micPeak="+session.mic+" remotePeak="+session.other+" flags="+flags);
                }else if(op==Engine.GAP){
                    if(!gap){gap=true;qa(this,"Voice playback stopped • waiting for teardown");}
                    out.writeByte(skip?0:mute?2:1);
                }else if(op==Engine.END){
                    closeSession(session,false);session=null;update("Armed");
                }else if(op==Engine.FAIL){
                    String err=in.readUTF();notice(this,null,"Capture unsuccessful",err);throw new IOException(err);
                }else throw new IOException("Unexpected recorder state");
            }
        }finally{
            if(session!=null)closeSession(session,interrupted);
            if(lock!=null&&lock.isHeld())lock.release();
        }
    }
    void closeSession(Store.Session session,boolean interrupted){
        File saved=session.dir;
        current=null;start=0;
        if(interrupted)try{Store.put(saved,"warning","Recording interrupted");}catch(Exception ignored){}
        if(lock!=null&&lock.isHeld())lock.release();
        session.end(()->{
            boolean ok=new File(saved,"call.m4a").exists();
            qa(this,"Saved="+ok+" source="+Store.read(saved,"source")+" durationMs="+Store.read(saved,"duration")+
                " bytes="+new File(saved,"call.m4a").length()+" peaks="+Store.read(saved,"signal")+" interrupted="+interrupted);
            notice(this,saved,ok?"Recorded • "+Store.read(saved,"source"):"Recording incomplete",
                ok?Store.time(Long.parseLong("0"+Store.read(saved,"duration"))/1000)+" • Tap to play":"Open Callbook to check audio access");
        });
    }
}
