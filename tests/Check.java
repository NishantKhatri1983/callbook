package local.teamsnote;
import android.app.*;
import android.os.*;
import android.media.*;
import android.content.*;
import java.io.*;
import java.util.concurrent.*;
import java.nio.*;

public class Check extends Instrumentation {
    Bundle args,report=new Bundle();
    public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    void check(boolean b,String name){if(!b)throw new AssertionError(name);report.putString(name,"PASS");}
    void verifyShare(Context c,File d)throws Exception{
        ContentResolver resolver=c.getContentResolver();
        Intent intent=AudioShare.send(c,d,null);
        android.net.Uri uri=intent.getParcelableExtra(Intent.EXTRA_STREAM,android.net.Uri.class);
        check(Intent.ACTION_SEND.equals(intent.getAction())&&"audio/mp4".equals(intent.getType())&&
            uri.equals(intent.getClipData().getItemAt(0).getUri())&&intent.getFlags()==Intent.FLAG_GRANT_READ_URI_PERMISSION,"Audio intent");
        try(android.database.Cursor cursor=resolver.query(uri,null,null,null,null)){
            check(cursor.moveToFirst()&&cursor.getString(0).endsWith(".m4a")&&cursor.getLong(1)==new File(d,"call.m4a").length(),"Audio metadata");
        }
        try(InputStream data=resolver.openInputStream(uri)){
            check(data.readNBytes(8)[4]=='f',"Open M4A");
        }
        try{resolver.openFileDescriptor(uri,"rw").close();throw new AssertionError("Writable audio");}
        catch(FileNotFoundException expected){}
        for(android.net.Uri invalid:new android.net.Uri[]{uri.buildUpon().appendPath("transcript").build(),AudioShare.uri(c,".."),AudioShare.uri(c,"123-0/../456-0")}){
            try{AudioShare.recording(c,invalid);throw new AssertionError("Invalid URI accepted");}
            catch(FileNotFoundException expected){}
        }
        check(true,"Share restrictions");
    }
    void await(java.util.function.BooleanSupplier condition,int seconds,String name){
        long end=SystemClock.uptimeMillis()+seconds*1000L;
        while(!condition.getAsBoolean()&&SystemClock.uptimeMillis()<end)SystemClock.sleep(100);
        check(condition.getAsBoolean(),name);
    }
    boolean alert(Context c){
        for(android.service.notification.StatusBarNotification item:c.getSystemService(NotificationManager.class).getActiveNotifications())
            if(item.getId()==Recovery.ALERT)return true;
        return false;
    }
    // Only run this fixture in a separate test package whose engine targets its own UID.
    void playbackEvents(Context c)throws Exception{
        check(Engine.APPS[0].equals(c.getPackageName()),"Isolated event fixture");
        try(ParcelFileDescriptor fd=Link.connect()){
            DataInputStream in=new DataInputStream(new FileInputStream(fd.getFileDescriptor()));
            DataOutputStream out=new DataOutputStream(new FileOutputStream(fd.getFileDescriptor()));
            out.writeByte(1|Engine.TELEMETRY);
            check(in.readUnsignedByte()==Engine.READY,"Extended handshake");
            int info=in.readUnsignedByte();
            check((info&Engine.EVENTS)!=0,"Playback callback registered");
            check((info&Engine.SUPERVISED)!=0,"Parent verified");
            check((in.readUnsignedByte()&15)==Engine.IDLE,"Idle before stream");
            long idle=0;
            for(int i=0;i<10&&idle<Engine.IDLE_MS-100;i++){
                long sent=SystemClock.uptimeMillis();
                out.writeByte(1);
                check((in.readUnsignedByte()&15)==Engine.IDLE,"Idle heartbeat");
                idle=SystemClock.uptimeMillis()-sent;
            }
            report.putLong("idleMs",idle);
            check(idle>=Engine.IDLE_MS-100,"Low frequency fallback");
            AudioTrack track=new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(96000).build();
            try{
                track.write(new byte[96000],0,96000,AudioTrack.WRITE_NON_BLOCKING);
                out.writeByte(1);
                SystemClock.sleep(200);
                long t=SystemClock.uptimeMillis();
                track.play();
                int op;
                while(((op=in.readUnsignedByte())&15)==Engine.IDLE)out.writeByte(1);
                long latency=SystemClock.uptimeMillis()-t;
                report.putLong("detectionMs",latency);
                check(op==Engine.START&&in.readUnsignedByte()==0,"Voice playback detected");
                out.writeByte(0); // Decline capture. This test never opens the microphone.
                check((in.readUnsignedByte()&15)==Engine.SKIPPING,"Declined capture");
                out.writeByte(0);
                check(latency<1500,"Detected before fallback");
            }finally{track.release();}
        }
    }
    void recovery(Context c){
        check(!AudioRecovery.enabled(c),"Manual provider by default");
        check(AudioRecovery.delay(1)==60000&&AudioRecovery.delay(2)==300000&&AudioRecovery.delay(20)==900000,"Bounded retries");
        check(AudioRecovery.conditionDelay(1200,20000,15000)==1200,"Stabilization delay when cooldown expired");
        check(AudioRecovery.conditionDelay(1200,3000,15000)==12000,"Cooldown enforced after recent attempt");
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"remove task"),"Swipe from Recents keeps armed");
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"stop local.teamsnote due to finished inst"),"Instrumentation exit keeps armed");
        check(Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"stop local.teamsnote due to from pid 123 (com.android.settings)"),"Settings force stop disarms");
        check(Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_STOPPED,"stop user 0"),"User stop disarms");
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_OTHER,"o-kill(35)"),"ColorOS system kill keeps armed");
        check(AudioRecovery.reason(3).label.contains("off")&&AudioRecovery.reason(6).label.contains("progress"),"Recovery status codes");
        IBinder original=Link.recorder;
        check(original!=null&&original.isBinderAlive(),"Audio link for recovery test");
        check(!Watch.prefs(c).getBoolean("requested",false)&&!Watch.prefs(c).getBoolean("live",false),"Fresh test profile");
        Intent service=new Intent(c,Watch.class);
        try{
            Link.recorder=null;
            c.startForegroundService(new Intent(service).setAction("arm"));
            await(()->Watch.status.equals("Reconnecting audio"),5,"Retry while missing");
            check(HealthJob.pending(c),"Watchdog scheduled");
            check(c.getSystemService(android.app.job.JobScheduler.class).getPendingJob(HealthJob.ID).isPersisted(),"Watchdog persisted across reboot");
            check(Health.state(c).equals("Recovering"),"Recovery tile");
            await(()->alert(c)&&Watch.status.equals("Audio access offline"),20,"Offline warning");
            check(Health.state(c).equals("Offline"),"Offline tile");
            synchronized(Link.life){Link.recorder=original;Link.life.notifyAll();}
            await(()->Watch.status.equals("Armed")&&!alert(c),8,"Automatic reconnect and clear warning");
            check(Health.state(c).equals("Armed")&&RecorderTile.active(Health.state(c)),"Armed tile");
            check(Health.data(c).getInt("recoveries",0)>0&&Health.data(c).getLong("total",0)>=14000,"Downtime recorded");
            check(Health.details(c).contains("Playback events")&&Health.supervisor(Watch.self).equals("Connected"),"Engine telemetry");
            runOnMainSync(()->{
                for(String action:new String[]{"mute","stop"})
                    check(Watch.self.onStartCommand(new Intent(service).setAction(action),0,1)==Service.START_STICKY,"Sticky after "+action);
            });
            Watch.guard(c,1,false,true);
            c.stopService(service);
            await(()->Watch.self==null,4,"Service interrupted");
            runOnMainSync(()->HealthJob.check(c,true));
            check(Health.data(c).getLong("job",0)>0,"Scheduled check recorded");
            await(()->Watch.status.equals("Armed"),8,"Previously armed listener recovered");
            check(Watch.answer(c,1)==2&&Watch.answer(c,0)==1,"Mute survives reconnect for this source");
            Watch.guard(c,1,true,false);
            check(Watch.answer(c,1)==0,"Stop suppresses capture on reconnect");
            await(()->Watch.answer(c,1)==1,12,"Idle clears call controls");
            Watch w=Watch.self;
            w.supported=1;
            check(Health.state(c).equals("Limited"),"Partial access tile");
            w.supported=3;
            Watch.beat=SystemClock.uptimeMillis()-(Health.staleMs(w)+3000);
            check(Health.state(c).equals("Offline"),"Stale heartbeat hidden");
            runOnMainSync(()->HealthJob.check(c,true));
            await(()->Watch.beat>SystemClock.uptimeMillis()-5000&&Health.state(c).equals("Armed")&&!alert(c),10,"Stalled socket recovered");
            c.startService(new Intent(service).setAction("off"));
            await(()->Watch.self==null&&!Recovery.requested(c),4,"Disarm persisted");
            runOnMainSync(()->Recovery.restore(c));
            SystemClock.sleep(1000);
            check(Watch.self==null,"Disarm blocks recovery");
            check(!HealthJob.pending(c)&&Health.state(c).equals("Disarmed"),"Disarm cancels watchdog");
            runOnMainSync(()->AudioRecovery.configure(c,true));
            waitForIdleSync();
            check(AudioRecovery.enabled(c)&&Watch.self==null&&!Recovery.requested(c),"Provider cannot rearm after Disarm");
            runOnMainSync(()->AudioRecovery.configure(c,false));
            check(!AudioRecovery.enabled(c),"Manual provider revokes access");
            for(int j=0;j<=Diagnostics.LIMIT;j++)Health.event(c,Diagnostics.Event.READY);
            check(Health.data(c).getString("timeline","").split("\\n").length==Diagnostics.LIMIT,"History bounded");
        }finally{
            Link.recorder=original;
            Recovery.disarm(c);
            Watch.guard(c,0,false,false);
            c.stopService(service);
        }
    }
    void timing(Context c)throws Exception{
        check(Engine.idleWait(true,0,0)==2500&&Engine.idleWait(true,10000,0)==30000,"Adaptive heartbeat");
        check(Engine.idleWait(true,20000,170)==170&&Engine.idleWait(false,20000,0)==350,"Grace deadline and polling fallback");
        check(Watch.policyDue(true,1000)&&!Watch.policyDue(true,999)&&!Watch.policyDue(false,29000),"Active policy checks");
        for(int id=0;id<2;id++)for(int answer:new int[]{0,2}){
            String name=" source "+id+" answer "+answer;
            Watch.guard(c,id,answer==0,answer==2);
            Watch.Controls controls=new Watch.Controls();
            check(controls.start(c,id,90000)==answer,"No observed gap"+name);
            controls.idle(c,true,100000);
            check(controls.start(c,id,115000)==answer,"Skipping alone preserves controls"+name);
            check(controls.idle(c,false,120000)&&controls.start(c,id,127999)==answer,"Short gap"+name);
            controls.idle(c,false,150000);
            check(controls.start(c,id,158000)==1,"Exact grace boundary"+name);
            Watch.guard(c,id,answer==0,answer==2);
            controls.idle(c,false,160000);
            check(controls.start(c,id,172000)==1,"New call before idle heartbeat"+name);
            Watch.guard(c,id,answer==0,answer==2);
            controls.idle(c,false,180000);controls.idle(c,false,187999);
            check(!controls.idle(c,false,188000)&&Watch.answer(c,id)==1,"Grace timer not reset"+name);
            Watch.guard(c,id,answer==0,answer==2);
            controls.idle(c,true,190000);
            check(!controls.idle(c,false,198000)&&Watch.answer(c,id)==1,"Engine confirmed end"+name);
        }
        AudioRecovery.Edge edge=new AudioRecovery.Edge();
        for(int i=0;i<100;i++)edge.queue(Diagnostics.Event.RETRY_WIFI,5000+i,2500,4000);
        edge.queue(Diagnostics.Event.RETRY_DEBUG,13000,1200,4000);
        check(edge.trigger==Diagnostics.Event.RETRY_DEBUG&&edge.due==19000,"One edge after burst with cooldown");
        edge.clear();check(edge.trigger==null&&edge.due==0,"Clear deferred retry");
        for(boolean wifi:new boolean[]{true,false})for(boolean debug:new boolean[]{true,false}){
            Diagnostics.Event[] states={wifi?Diagnostics.Event.WIFI_UP:Diagnostics.Event.WIFI_DOWN,
                Diagnostics.Event.CELL,debug?Diagnostics.Event.DEBUG_ON:Diagnostics.Event.DEBUG_OFF};
            check(AudioRecovery.Edge.available(states)==(wifi&&debug),"Current route and debugging "+wifi+" "+debug);
        }
        check(AudioRecovery.delay(1)==60000&&AudioRecovery.delay(2)==300000&&AudioRecovery.delay(99)==900000,"Bounded backoff");
        for(int offset:new int[]{10,120,520,700}){
            ParcelFileDescriptor[] pair=ParcelFileDescriptor.createSocketPair();
            try(ParcelFileDescriptor client=pair[0];ParcelFileDescriptor server=pair[1];
                    Engine.IdleSignal wake=new Engine.IdleSignal(server.getFileDescriptor())){
                for(int i=0;i<100;i++)wake.signal();
                wake.await(500);
                FutureTask<Boolean> wait=new FutureTask<>(()->{
                    try{wake.await(Engine.IDLE_MS);return false;}catch(EOFException expected){return true;}
                });
                new Thread(wait).start();
                SystemClock.sleep(offset);
                long start=SystemClock.elapsedRealtime();
                if(offset==700)android.system.Os.shutdown(server.getFileDescriptor(),android.system.OsConstants.SHUT_RDWR);
                else client.close();
                check(wait.get(2,TimeUnit.SECONDS),"Listener close during quiet wait "+offset);
                report.putLong("releaseMs"+offset,SystemClock.elapsedRealtime()-start);
            }
        }
        ParcelFileDescriptor[] pair=ParcelFileDescriptor.createSocketPair();
        try(ParcelFileDescriptor client=pair[0];ParcelFileDescriptor server=pair[1]){
            Watch.Stream input=new Watch.Stream(client.getFileDescriptor());input.active=true;
            new FileOutputStream(server.getFileDescriptor()).write(42);
            check(input.read()==42,"Active frame delivered");
            // Match a real active session. Idle tests above deliberately hold no wake lock.
            PowerManager.WakeLock lock=c.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Callbook:qaActive");
            lock.acquire(12000);
            long start=SystemClock.elapsedRealtime(),up=SystemClock.uptimeMillis();
            try{input.read(new byte[1]);throw new AssertionError("Stall not detected");}
            catch(java.net.SocketTimeoutException expected){
                long awake=SystemClock.uptimeMillis()-up,elapsed=SystemClock.elapsedRealtime()-start;
                report.putLong("stallAwakeMs",awake);report.putLong("stallElapsedMs",elapsed);
                report.putLong("stallSuspendMs",elapsed-awake);
                check(awake>=Engine.ACTIVE_MS-100&&awake<9000,"Active read timeout "+awake+" ms awake, "+elapsed+" ms elapsed");
            }finally{if(lock.isHeld())lock.release();}
        }
    }
    void bookmark(Context c)throws Exception{
        Store.Session ss=new Store.Session(c,1,false);
        try{
            byte[] silence=new byte[6400];
            for(int i=0;i<40;i++)ss.block(silence);
            CountDownLatch done=new CountDownLatch(1);
            ss.end(done::countDown);check(done.await(20,TimeUnit.SECONDS),"Synthetic audio saved");
            verifyShare(c,ss.dir);
            String file=new File(ss.dir,"call.m4a").getPath();
            Home.Bookmark mark;
            MediaPlayer player=new MediaPlayer();
            try{
                player.setDataSource(file);player.prepare();
                player.seekTo(2100,MediaPlayer.SEEK_CLOSEST);
                await(()->Math.abs(player.getCurrentPosition()-2100)<150,3,"Initial seek");
                mark=new Home.Bookmark(ss.dir,player,1.75f);
            }finally{player.release();}
            MediaPlayer restored=new MediaPlayer();
            try{
                restored.setDataSource(file);restored.prepare();
                check(mark.restore(c.getFilesDir(),restored)==1f&&restored.getCurrentPosition()==0,"Other recordings start fresh");
                check(mark.restore(ss.dir,restored)==1.75f,"Restore speed");
                await(()->Math.abs(restored.getCurrentPosition()-2100)<150,3,"Restore position");
                check(!restored.isPlaying(),"Remains paused");
            }finally{restored.release();}
        }finally{Store.remove(ss.dir);}
    }
    void statusChecks(Context c)throws Exception{
        check(!HealthSignal.enabled(c),"Health sharing off on fresh profile");
        check(HealthSignal.receiver(c)==null,"QA identity cannot use real provider");
        for(int engine=0;engine<=2;engine++)for(int pref=1;pref<=2;pref++){
            Message msg=HealthSignal.message(engine,pref);
            Parcel wire=Parcel.obtain();
            try{
                msg.writeToParcel(wire,0);wire.setDataPosition(0);
                Message copy=Message.CREATOR.createFromParcel(wire);
                check(copy.what==301&&copy.arg1==engine&&copy.arg2==pref&&copy.obj==null&&
                    copy.replyTo==null&&copy.peekData()==null,"Health wire format "+engine+" "+pref);
                copy.recycle();
            }finally{wire.recycle();msg.recycle();}
        }
        Message withdrawal=HealthSignal.message(0,0);
        check(withdrawal.what==301&&withdrawal.arg1==0&&withdrawal.arg2==0,"Health withdrawal");
        withdrawal.recycle();
        try{HealthSignal.message(3,1);throw new AssertionError("Invalid state accepted");}
        catch(IllegalArgumentException expected){check(true,"Invalid state rejected");}
        check(!HealthSignal.due(11,11,59999)&&HealthSignal.due(11,11,60000)&&HealthSignal.due(11,21,0),"Health pacing and changes");
        check(RecorderTile.active("Armed · recovery limited")&&!RecorderTile.active("Recording unavailable"),"Tile separates readiness");
        Diagnostics.Event[] mobile={Diagnostics.Event.WIFI_DOWN,Diagnostics.Event.CELL,Diagnostics.Event.DEBUG_OFF,Diagnostics.Event.USB_OFF};
        check(!AudioRecovery.Edge.available(Diagnostics.Event.RETRY_MOBILE,mobile),"Debugging off blocks mobile trigger");
        mobile[2]=Diagnostics.Event.DEBUG_ON;
        check(AudioRecovery.Edge.available(Diagnostics.Event.RETRY_MOBILE,mobile)&&
            !AudioRecovery.Edge.available(Diagnostics.Event.RETRY_WIFI,mobile),"Only mobile trigger can ask provider on cellular");
        Health.clearHistory(c);
        Observation.start(c);
        check(Observation.active(c)&&Observation.remaining(c)>0,"Bounded local check");
        for(Diagnostics.Event e:mobile)Health.event(c,e);
        Health.lost(c,System.currentTimeMillis(),Diagnostics.Event.ENGINE_STOPPED);
        Health.finishGap(c,true);
        Observation.stop(c);
        String result=Observation.summary(c);
        check(result.contains("Recording readiness unconfirmed"),"No cached success after a pending change");
        check(!Observation.active(c)&&result.contains("USB debugging off")&&result.contains("Mobile data active")
            &&result.contains("Monitoring restored")&&result.contains("Audio engine stopped"),"Local check keeps transitions");
        Observation.start(c);
        c.getSharedPreferences("observation",0).edit().putLong("start",SystemClock.elapsedRealtime()-Observation.WINDOW-1).apply();
        check(Observation.summary(c).contains("check ended")&&!Observation.active(c),"Check expires without a running timer");
        Health.clearHistory(c);
        check(Observation.summary(c).contains("No independence"),"Check cleared");
        Watch w=new Watch();
        Health.identify(c,w,100,101,102);
        check(w.enginePid==101&&w.parentPid==102&&w.engineBirth==100,"Engine identity");
        String reportText=Health.report(c);
        check(!reportText.contains("Engine PID")&&!reportText.contains("Supervisor PID"),"PIDs stay local");
        Health.clearHistory(c);
    }
    void diagnostics(Context c)throws Exception{
        if(!c.getPackageName().equals("local.callbook.diagnosticsqa"))throw new AssertionError("Use isolated diagnostics QA package");
        statusChecks(c);timing(c);bookmark(c);
        Health.clearHistory(c);
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"remove task"),"Swipe from Recents keeps armed");
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"stop local.teamsnote due to finished inst"),"Instrumentation exit keeps armed");
        check(Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_REQUESTED,"stop local.teamsnote due to from pid 123 (com.android.settings)"),"Settings force stop disarms");
        check(Recovery.shouldDisarm(ApplicationExitInfo.REASON_USER_STOPPED,"stop user 0"),"User stop disarms");
        check(!Recovery.shouldDisarm(ApplicationExitInfo.REASON_OTHER,"o-kill(35)"),"ColorOS system kill keeps armed");
        check(AudioRecovery.conditionDelay(1200,20000,15000)==1200,"Condition delay after cooldown");
        check(AudioRecovery.conditionDelay(1200,3000,15000)==12000,"Condition delay honors cooldown");
        check(AudioRecovery.conditionDelay(2500,0,15000)==15000,"Wi-Fi trigger cooldown");
        check(Health.staleMs(null)==9_000,"Legacy stale threshold");
        check(Engine.IDLE_MS==30_000&&Engine.RECV_MS==40_000&&Health.STALE_EVENT_MS>Engine.RECV_MS,"Heartbeat timeout chain");
        check(Diagnostics.retryLabel(500).equals("1s")&&Diagnostics.retryLabel(241000).equals("5 min"),"Retry countdown labels");
        c.getSystemService(android.app.job.JobScheduler.class).schedule(new android.app.job.JobInfo.Builder(
            HealthJob.ID,new ComponentName(c,HealthJob.class)).setPeriodic(900000).build());
        HealthJob.schedule(c);
        try{
            android.app.job.JobInfo j=c.getSystemService(android.app.job.JobScheduler.class).getPendingJob(HealthJob.ID);
            check(j!=null&&j.isPersisted(),"HealthJob persists across reboot");
        }finally{HealthJob.cancel(c);}
        SharedPreferences data=Health.data(c);
        data.edit().putString("events","PRIVATE legacy").putString("reason","PRIVATE reason")
            .putString("providerStatus","PRIVATE key").apply();
        NetworkHistory observer=new NetworkHistory(c);
        runOnMainSync(observer::start);
        try{
            waitForIdleSync();
            String initial=data.getString("timeline","");
            check(initial.contains(" WIFI_")&&initial.contains(" DEBUG_")&&initial.contains(" USB_"),"Network and debugging baseline");
            check(observer.snapshot()[1]!=null,"Default transport observed");
            check(!initial.contains("PRIVATE"),"Structured history");
        }finally{runOnMainSync(observer::stop);}
        Health.lost(c,System.currentTimeMillis()-5000,Diagnostics.Event.ENGINE_STOPPED);
        Health.lost(c,System.currentTimeMillis(),Diagnostics.Event.OFFLINE);
        check(Health.ongoing(c)>=5000,"Repeated loss keeps start time");
        Health.finishGap(c,true);
        Health.finishGap(c,true);
        check(data.getInt("recoveries",0)==1&&data.getLong("total",0)>=5000,"Recovery counted once");
        String snapshot=Health.report(c);
        check(snapshot.contains("Current PSS:")&&snapshot.contains("CPU since process start:")&&snapshot.contains("whole phone"),"Process snapshot scope");
        String full=RecorderReport.json(c,"diagnostics");
        check(!full.contains("PRIVATE")&&full.contains("RESTORED")&&full.contains("appPssKiB"),"Allowlisted reader export");
        check(!RecorderReport.json(c,"status").contains("events")&&!RecorderReport.json(c,"logs").contains("battery"),"Separate views");
        check(RecorderReport.events("1 OFFLINE 0\n2 PRIVATE 0\n3 MEMORY 0",1).length()==1,"Event cap and validation");
        check(PrivateApi.tail("100.64.1.1")&&!PrivateApi.tail("100.128.0.1")&&!PrivateApi.tail("0.0.0.0")
             &&!PrivateApi.tail("127.0.0.1")&&!PrivateApi.tail("100.64.1.256")&&!PrivateApi.tail("localhost"),"VPN-only addresses");
        for(String request:new String[]{"POST /v1/status","GET /v1/diagnostics?token=bad","GET /v1/../calls","GET /v1/revoke","GET /v1/arm"}){
            check(PrivateApi.request(new ByteArrayInputStream((request+" HTTP/1.1\r\n\r\n").getBytes()))==null,"Reject "+request);
        }
        check("logs".equals(PrivateApi.request(new ByteArrayInputStream("GET /v1/logs HTTP/1.1\r\n\r\n".getBytes()))),"Read logs");
        check(PrivateApi.request(new ByteArrayInputStream(new byte[4096]))==null,"Bound request size");
        check(!snapshot.contains("PRIVATE")&&snapshot.contains("Monitoring restored"),"Report excludes free text");
        Health.event(c,Diagnostics.Event.RETRY);
        Intent share=Home.shareReport(snapshot);
        check(Intent.ACTION_SEND.equals(share.getAction())&&"text/plain".equals(share.getType())
            &&share.getFlags()==0&&share.getClipData()==null&&share.getData()==null
            &&share.getExtras().size()==2&&!share.hasExtra(Intent.EXTRA_STREAM)
            &&snapshot.equals(share.getStringExtra(Intent.EXTRA_TEXT)),"Preview equals text-only share");
        Health.lost(c,System.currentTimeMillis()-2000,Diagnostics.Event.OFFLINE);
        Health.clearHistory(c);
        check(!data.contains("timeline")&&!data.contains("events")&&!data.contains("total")
            &&Health.ongoing(c)>=2000,"Clear retains open gap only");
        Health.finishGap(c,false);
        check(data.getInt("recoveries",0)==0&&!data.contains("down"),"Disarm closes gap without recovery");
        Health.clearHistory(c);
    }
    public void onStart(){
        Context c=getTargetContext();
        try{
            if(args.containsKey("reader")&&c.getPackageName().equals("local.callbook.diagnosticsqa")){
                class Fake extends Watch {Fake(){attachBaseContext(c);running=true;}}
                Watch w=new Fake();Watch.self=w;
                Watch.prefs(c).edit().putBoolean("requested",true).commit();
                try{
                    runOnMainSync(()->PrivateApi.refresh(w));
                    await(()->PrivateApi.status(c).startsWith("Listening"),12,"VPN listener");
                    await(()->PrivateApi.lastRead>0,45,"Authenticated read");
                    SystemClock.sleep(4500);
                }finally{runOnMainSync(()->{PrivateApi.revoke(c);w.running=false;Watch.self=null;Watch.prefs(c).edit().remove("requested").commit();});}
                check(!PrivateApi.paired(c),"Reader revoked");finish(-1,report);return;
            }
            if(args.containsKey("diagnostics")){diagnostics(c);finish(-1,report);return;}
            if(args.containsKey("qaWindow")){
                Watch.prefs(c).edit().putLong("qaUntil",System.currentTimeMillis()+3600000L).commit();
                finish(-1,report);return;
            }
            if(args.containsKey("tone")){
                AudioTrack track=new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(16000).build();
                short[] samples=new short[1600];
                for(int k=0;k<samples.length;k++)samples[k]=(short)(18*Math.sin(.19*k));
                try{track.play();for(int i=0;i<38;i++)track.write(samples,0,samples.length);}
                finally{track.stop();track.release();}
                finish(-1,report);return;
            }
            for(int i=0;i<40&&(Link.recorder==null||!Link.recorder.isBinderAlive());i++)SystemClock.sleep(250);
            if(args.containsKey("events")){playbackEvents(c);finish(-1,report);return;}
            if(args.containsKey("recovery")){recovery(c);finish(-1,report);return;}
            try(ParcelFileDescriptor fd=Link.connect()){
                DataOutputStream out=new DataOutputStream(new FileOutputStream(fd.getFileDescriptor()));
                DataInputStream in=new DataInputStream(new FileInputStream(fd.getFileDescriptor()));
                out.writeByte(3);check(in.readUnsignedByte()==Engine.READY,"Handshake");
                check(in.readUnsignedByte()==3,"Both app IDs");
                int code=in.readUnsignedByte();out.writeByte(0);
                check(code==Engine.IDLE,"Idle detection");
            }
            if(!Watch.prefs(c).getBoolean("live",false)){
                final CountDownLatch fakeEnd=new CountDownLatch(1);
                IBinder orig=Link.recorder;
                Link.recorder=new Binder(){
                    protected boolean onTransact(int code,Parcel req,Parcel res,int flags){
                        try{
                            req.enforceInterface(Link.AUTH);
                            ParcelFileDescriptor[] pair=ParcelFileDescriptor.createSocketPair();
                            res.writeNoException();pair[0].writeToParcel(res,Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                            new Thread(()->{
                                try(ParcelFileDescriptor fd=pair[1]){
                                    DataInputStream input=new DataInputStream(new FileInputStream(fd.getFileDescriptor()));
                                    DataOutputStream send=new DataOutputStream(new FileOutputStream(fd.getFileDescriptor()));
                                    input.readByte();send.writeByte(Engine.READY);send.writeByte(3);
                                    SystemClock.sleep(400);
                                    send.writeByte(Engine.START);send.writeByte(1);input.readByte();
                                    for(int i=0;i<32;i++){
                                        send.writeByte(Engine.BLOCK);send.writeByte(1);send.write(new byte[6400]);input.readByte();SystemClock.sleep(100);
                                    }
                                    send.writeByte(Engine.END);fakeEnd.countDown();SystemClock.sleep(5000);
                                }catch(Exception e){android.util.Log.e("Callbook","Fixture",e);}
                            }).start();return true;
                        }catch(Exception e){throw new IllegalStateException(e);}
                    }
                };
                boolean requested=Watch.prefs(c).getBoolean("requested",false);
                File sample=null;
                try{
                    c.startForegroundService(new Intent(c,Watch.class).setAction("arm"));
                    SystemClock.sleep(2000);sample=Watch.current;
                    check(sample!=null,"Recording state");
                    check(Health.state(c).equals("Recording"),"Recording tile");
                    NotificationManager nm=c.getSystemService(NotificationManager.class);
                    Notification timer=null;
                    for(android.service.notification.StatusBarNotification item:nm.getActiveNotifications())if(item.getId()==1)timer=item.getNotification();
                    check(timer!=null&&timer.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)&&timer.actions.length==2,"Timer and actions");
                    report.putString("promotion","eligible="+timer.hasPromotableCharacteristics()+" allowed="+nm.canPostPromotedNotifications()+" promoted="+((timer.flags&Notification.FLAG_PROMOTED_ONGOING)!=0));
                    check(fakeEnd.await(6,TimeUnit.SECONDS),"Synthetic teardown");
                    SystemClock.sleep(1800);
                    check(Watch.current==null&&new File(sample,"call.m4a").exists(),"Notification session saved");
                    boolean saved=false;
                    for(android.service.notification.StatusBarNotification item:nm.getActiveNotifications())if(item.getId()==sample.getName().hashCode())saved=true;
                    check(saved,"Saved notification");
                }finally{
                    c.stopService(new Intent(c,Watch.class));SystemClock.sleep(400);
                    if(!requested)Recovery.disarm(c);
                    Link.recorder=orig;
                    Watch.prefs(c).edit().putBoolean("requested",requested).commit();
                    if(sample!=null){
                        c.getSystemService(NotificationManager.class).cancel(sample.getName().hashCode());
                        Store.remove(sample);
                    }
                }
            }
            Engine.Pair pair=new Engine.Pair();
            byte[] side=new byte[3200];side[0]=12;pair.add(false,side,side.length);
            check(!pair.pop(true,false,false)&&pair.r==3200,"Remote retained");
            side[0]=44;pair.add(true,side,side.length);
            check(pair.pop(true,false,false)&&pair.pcm[0]==44&&pair.pcm[2]==12,"Channels aligned");
            pair.add(false,side,side.length);pair.add(true,side,side.length);
            check(pair.pop(true,true,false)&&pair.pcm[0]==0&&pair.pcm[2]==44,"Mic mute");
            Accounts.save(c,"qa","synthetic secret");check(Accounts.load(c,"qa").equals("synthetic secret")&&!Watch.prefs(c).getString("qa","").contains("secret"),"Keystore");
            Watch.prefs(c).edit().remove("qa").commit();
            check(Accounts.stream(new BufferedReader(new StringReader("data: {\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}\n\ndata: {\"type\":\"response.completed\"}\n"))).equals("ok"),"Responses parser");
            Store.Session ss=new Store.Session(c,1,false);
            try{
                byte[] buf=new byte[6400];
                for(int i=0;i<325;i++){
                    ByteBuffer b=ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                    for(int k=0;k<1600;k++){b.putShort((short)(Math.sin(k*.2)*900));b.putShort((short)(Math.sin(k*.4)*10000));}
                    ss.block(buf);
                }
                CountDownLatch done=new CountDownLatch(1);
                ss.end(done::countDown);check(done.await(50,TimeUnit.SECONDS),"Compression");
                File audio=new File(ss.dir,"call.m4a");
                check(audio.exists()&&audio.length()>20000&&audio.length()<500000,"Saved M4A");
                verifyShare(c,ss.dir);
                MediaPlayer player=new MediaPlayer();
                try{
                    player.setDataSource(audio.toString());player.prepare();int duration=player.getDuration();
                    report.putString("audio",audio.length()+" bytes "+duration+"ms");
                    check(Math.abs(duration-32500)<70,"Duration");
                    player.setVolume(0,0);player.start();SystemClock.sleep(200);
                    check(player.isPlaying(),"Playback");player.seekTo(15000);SystemClock.sleep(250);
                    check(player.getCurrentPosition()>13500,"Seek");
                }finally{player.release();}
                Jobs.split(audio);File[] parts=Store.list(ss.dir,".m4a");check(parts.length==3,"Segment boundaries");
                int[] peaks=Jobs.decode(parts[0],new File(ss.dir,"left"),new File(ss.dir,"right"));
                report.putString("peaks",peaks[0]+"/"+peaks[1]);check(peaks[0]>100&&peaks[0]<2500&&peaks[1]>7000,"Track recovery");
                try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(new File(ss.dir,"right"))))){
                    in.skipBytes(44);int first=-1,last=-1,idx=0;
                    while(in.available()>1){if(Math.abs(Short.reverseBytes(in.readShort()))>6000){if(first<0)first=idx;last=idx;}idx++;}
                    report.putString("samples",first+"-"+last+" of "+idx);
                }
                check(Store.read(ss.dir,"source").equals("WhatsApp"),"Source");
            }finally{Store.remove(ss.dir);}
            Store.Session rec=new Store.Session(c,0,false);
            try{
                for(int i=0;i<10;i++)rec.block(new byte[6400]);
                rec.out.close();Store.finish(c,rec.dir);check(new File(rec.dir,"call.m4a").exists(),"Crash recovery");
            }finally{Store.remove(rec.dir);}
            finish(-1,report);
        }catch(Throwable t){report.putString("FAIL",android.util.Log.getStackTraceString(t));finish(0,report);}
    }
    public static void main(String[] args)throws Exception{
        Workarounds.apply();
        int uid=Engine.uid("local.teamsnote");
        if(args.length>0){
            Engine.audio=(AudioManager)FakeContext.get().getSystemService("audio");
            Engine.active=AudioPlaybackConfiguration.class.getDeclaredMethod("isActive");
            Engine.owner=AudioPlaybackConfiguration.class.getDeclaredMethod("getClientUid");
            Engine.active.setAccessible(true);Engine.owner.setAccessible(true);
            Engine.ids[0]=uid;Engine.ids[1]=-1;
            long limit=SystemClock.elapsedRealtime()+12000;
            while(Engine.detect(1)<0&&SystemClock.elapsedRealtime()<limit)SystemClock.sleep(120);
            if(Engine.detect(1)<0)throw new IOException("Test stream not detected");
            ByteArrayOutputStream buf=new ByteArrayOutputStream();
            byte[] replies=new byte[500];java.util.Arrays.fill(replies,(byte)2);
            long t=SystemClock.elapsedRealtime();
            Engine.capture(0,2,new DataInputStream(new ByteArrayInputStream(replies)),new DataOutputStream(buf));
            DataInputStream in=new DataInputStream(new ByteArrayInputStream(buf.toByteArray()));
            int frames=0,peak=0,gaps=0;
            while(in.available()>0){int op=in.readUnsignedByte();if(op==Engine.GAP){gaps++;continue;}in.readByte();
                byte[] samples=in.readNBytes(6400);frames++;peak=Math.max(peak,Store.peak(samples,1));}
            System.out.println("Controlled stream frames="+frames+" peak="+peak+" gap checks="+gaps+" elapsed="+(SystemClock.elapsedRealtime()-t));
            if(frames<10||peak==0||gaps<10)throw new IOException("Capture quality");
            return;
        }
        PlaybackCapture cap=PlaybackCapture.start(uid);
        try{System.out.println("Audio policy registered for test app only • silenced="+cap.isSilenced());}
        finally{cap.stop();}
    }
}
