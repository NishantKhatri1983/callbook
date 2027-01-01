package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

import android.content.*;
import android.content.pm.*;
import android.os.*;
import java.security.MessageDigest;
import java.util.Locale;

/** One opt-in operation. No shell text, address, pairing key or recording crosses this interface. */
final class AudioRecovery implements ServiceConnection {
    private static final String ACTION="local.teamsnote.RECOVER_AUDIO";
    private static final String SIGNER="31b11be948fdf9af7e948c43fe4e04314ecba823c4546872583aeb85c65da8ec";
    static final long TRIGGER_COOLDOWN=15_000L;
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static volatile AudioRecovery active;
    private static final RecoveryPolicy policy=new RecoveryPolicy();
    private static int lastHint;
    private static long lastHintAt,restoreStarted,bridgeStarted;
    private static Runnable expiry;
    private static volatile long next;
    private static long lastAttempt;
    private static boolean pendingManual;
    private static Runnable pendingTrigger;
    static final class Edge {
        Event trigger;
        long due;
        void queue(Event value,long now,long stabilize,long last){
            trigger=value;
            due=Math.max(due,now+conditionDelay(stabilize,now-last,TRIGGER_COOLDOWN));
        }
        void clear(){trigger=null;due=0;}
        static boolean available(Event[] states){
            return Diagnostics.wifiCandidate(states);
        }
        static boolean available(Event trigger,Event[] states){
            // Dev Mode alone verifies a user-started, authorized timed test.
            // This request cannot start or extend a test or change any switches.
            if(trigger==Event.RETRY_MOBILE)return states.length>=3&&states[1]==Event.CELL&&states[0]!=Event.WIFI_UP;
            return available(states);
        }
    }
    private static final Edge pending=new Edge();
    private final Event trigger;
    private final Context app;
    private int providerUid=-1;
    private boolean bound;
    private final Runnable timeout=()->finish(Event.TIMEOUT,false);

    private AudioRecovery(Context c,Event trigger){app=c.getApplicationContext();this.trigger=trigger;}
    static ComponentName provider(Context c){
        PackageManager pm=c.getPackageManager();
        try{
            for(ResolveInfo r:pm.queryIntentServices(new Intent(ACTION),0)){
                ServiceInfo s=r.serviceInfo;
                if(s==null||!s.exported||!"com.nishant.devmode".equals(s.packageName)||!s.name.equals(s.packageName+".CallbookRecovery")
                        ||!"local.teamsnote.permission.RECOVER_AUDIO".equals(s.permission))continue;
                PackageInfo p=pm.getPackageInfo(s.packageName,PackageManager.GET_SIGNING_CERTIFICATES);
                if(p.signingInfo==null||p.signingInfo.hasMultipleSigners())continue;
                byte[] bytes=MessageDigest.getInstance("SHA-256").digest(p.signingInfo.getApkContentsSigners()[0].toByteArray());
                StringBuilder hex=new StringBuilder();
                for(byte b:bytes)hex.append(String.format(Locale.ROOT,"%02x",b&255));
                if(SIGNER.contentEquals(hex))return new ComponentName(s.packageName,s.name);
            }
        }catch(Exception unavailable){}
        return null;
    }
    static boolean trusted(Context c,int uid){
        if(uid<0)return false;
        ComponentName service=provider(c);
        if(service==null)return false;
        try{
            String[] names=c.getPackageManager().getPackagesForUid(uid);
            return names!=null&&names.length==1&&service.getPackageName().equals(names[0])
                &&c.getPackageManager().getPackageUid(names[0],0)==uid;
        }catch(PackageManager.NameNotFoundException|SecurityException ignored){return false;}
    }
    static boolean paused(){return policy.paused();}
    static boolean restoring(){return policy.restoring(SystemClock.elapsedRealtime());}
    static String offline(){
        return paused()?RecoveryPolicy.PAUSED:restoring()?RecoveryPolicy.RESTORING:"Recording unavailable";
    }
    private static void wake(){synchronized(Link.life){Link.life.notifyAll();}}
    private static void expireStatus(){
        if(expiry!=null)main.removeCallbacks(expiry);
        expiry=()->{expiry=null;Watch.refreshStatus();};
        main.postDelayed(expiry,30000);
    }
    static void pause(Context c){
        if(paused())return;
        cancel();
        policy.pause();
        Health.event(c,Event.PAUSED);
        Health.data(c).edit().putString("providerStatus",Event.PAUSED.label)
            .remove("restoreToReadyMs").remove("bridgeToReadyMs").apply();
        Recovery.clear(c);
        Watch.refreshStatus();
        wake();
    }
    static void resume(Context c){
        Context app=c.getApplicationContext();
        // Restore is only a release of the hold. Require a fresh handshake for Armed.
        Health.event(app,Event.RESUME);
        // Ignore a late reply to any request sent before the hold was released.
        cancel();
        if(Health.connected()){
            Health.data(app).edit().remove("providerStatus").apply();
            Watch.refreshStatus();
            return;
        }
        Health.data(app).edit().putString("providerStatus",Event.RESUME.label)
            .remove("restoreToReadyMs").remove("bridgeToReadyMs").apply();
        restoreStarted=SystemClock.elapsedRealtime();
        policy.restore(restoreStarted);
        next=restoreStarted+3000;
        expireStatus();
        Watch w=Watch.self;
        if(w==null){Recovery.restore(app);return;}
        // Fallback if the verified hint or the switch edge is lost.
        pending.trigger=Event.RETRY_RESTORE;
        pending.due=next;
        scheduleTrigger(app);
        Watch.refreshStatus();
        wake();
    }
    static boolean bridgeReady(Context c,int id){
        Context app=c.getApplicationContext();
        long now=SystemClock.elapsedRealtime();
        Watch w=Watch.self;
        if(paused()||Health.connected()||!enabled(app)||!Recovery.allowed(app)||!Recovery.requested(app)
                ||(lastHint==id&&now-lastHintAt<30000))return false;
        if(w==null){Recovery.restore(app);return false;}
        if(!w.running||!Edge.available(w.networkStatus()))return false;
        lastHint=id;lastHintAt=now;
        bridgeStarted=now;
        Health.event(app,Event.BRIDGE_READY);
        policy.restore(now);
        expireStatus();
        next=0;
        pending.trigger=Event.BRIDGE_READY;
        pending.due=now;
        scheduleTrigger(app);
        Watch.refreshStatus();
        return true;
    }
    static boolean enabled(Context c){return Watch.prefs(c).getBoolean("tilesRecovery",false);}
    static long retryInMs(){
        long remain=(pending.trigger==null?next:pending.due)-SystemClock.elapsedRealtime();
        return remain>0?remain:0;
    }
    static String detail(Context c){
        if(!enabled(c))return "Manual recovery";
        if(paused())return "Waiting for Restore debugging in Dev Mode";
        if(active!=null)return "Contacting Dev Mode Tiles…";
        String last=Health.data(c).getString("providerStatus","Ready when needed");
        if(!Health.connected()&&Watch.prefs(c).getBoolean("requested",false)){
            long remain=retryInMs();
            if(remain>0)return last+" · next retry in "+Diagnostics.retryLabel(remain);
        }
        return last;
    }
    static void configure(Context c,boolean enable){
        cancel();
        Watch.prefs(c).edit().putBoolean("tilesRecovery",enable).apply();
        Health.data(c).edit().remove("providerStatus").apply();
        Health.event(c,System.currentTimeMillis(),enable?Event.AUTO:Event.MANUAL);
        if(enable)request(c,true);
        Watch.refreshStatus();
        HealthSignal.changed(c);
    }
    static long delay(int attempts){return RecoveryPolicy.delay(attempts);}
    static long conditionDelay(long requestedWait,long sinceLastAttempt,long cooldown){
        long cool=cooldown-Math.max(0,sinceLastAttempt);
        return Math.max(requestedWait,cool);
    }
    static void defer(Context c,boolean manual){
        if(manual)pendingManual=true;
    }
    static void consumePending(Context c){
        Context app=c.getApplicationContext();
        main.post(()->{
            if(!pendingManual)return;
            pendingManual=false;
            request(app,true);
        });
    }
    private static void clearTrigger(){
        if(pendingTrigger!=null)main.removeCallbacks(pendingTrigger);
        pendingTrigger=null;pending.clear();
    }
    // Main thread only. Coalesce transitions while a request is in flight. A
    // failure drains one edge, success and explicit cancellation discard it.
    static void onConditionChanged(Context c,Event trigger,long stabilizeMs){
        Context app=c.getApplicationContext();
        main.post(()->{
            Watch w=Watch.self;
            if(w==null||!w.running||!enabled(app)||Health.connected()
                    ||!Watch.prefs(app).getBoolean("requested",false))return;
            if(paused()){
                // A lost Restore message must not strand the listener. Only a new
                // debugging-on edge can prompt the provider to reconfirm its hold.
                if(trigger!=Event.RETRY_DEBUG)return;
                resume(app);
            }
            if(pending.trigger==Event.BRIDGE_READY||pending.trigger==Event.RETRY_BUSY)return;
            if(pending.trigger==Event.RETRY_RESTORE&&trigger!=Event.RETRY_MOBILE)return;
            pending.queue(trigger,SystemClock.elapsedRealtime(),stabilizeMs,lastAttempt);
            scheduleTrigger(app);
        });
    }
    private static void scheduleTrigger(Context app){
        if(active!=null||pending.trigger==null)return;
        if(pendingTrigger!=null)main.removeCallbacks(pendingTrigger);
        pendingTrigger=()->{
            pendingTrigger=null;
            if(active!=null)return;
            Event trigger=pending.trigger;
            boolean stale=trigger==Event.BRIDGE_READY&&SystemClock.elapsedRealtime()-pending.due>10000;
            clearTrigger();
            if(!stale&&trigger!=null)begin(app,false,trigger);
        };
        main.postDelayed(pendingTrigger,Math.max(0,pending.due-SystemClock.elapsedRealtime()));
    }
    static void request(Context c,boolean manual){
        Context app=c.getApplicationContext();
        main.post(()->begin(app,manual,null));
    }
    private static void begin(Context app,boolean manual,Event trigger){
        if(paused()||active!=null||!enabled(app)||Health.connected()||!Watch.prefs(app).getBoolean("requested",false)
                ||!Recovery.allowed(app)||!Recovery.requested(app))return;
        Watch w=Watch.self;
        if(w==null||!w.running){
            if(manual)pendingManual=true;
            return;
        }
        if(trigger!=null){
            if(!Edge.available(trigger,w.networkStatus()))return;
            if(trigger!=Event.BRIDGE_READY)Health.event(app,trigger);
            synchronized(Link.life){Link.life.notifyAll();}
        }else if(!manual&&(SystemClock.elapsedRealtime()<next||pending.trigger!=null))return;
        clearTrigger();
        lastAttempt=SystemClock.elapsedRealtime();
        AudioRecovery op=new AudioRecovery(app,trigger);
        active=op;
        Health.event(app,manual?Event.MANUAL_RETRY:Event.RETRY);
        op.start();
    }
    private void start(){
        ComponentName service=provider(app);
        if(service==null){finish(Event.INSTALL,false);return;}
        try{bound=app.bindService(new Intent(ACTION).setComponent(service),this,Context.BIND_AUTO_CREATE);}
        catch(RuntimeException denied){bound=false;}
        if(!bound){finish(Event.UNBOUND,false);return;}
        main.postDelayed(timeout,25000);
    }
    public void onServiceConnected(ComponentName name,IBinder binder){
        if(active!=this)return;
        try{providerUid=app.getPackageManager().getPackageUid(name.getPackageName(),0);}
        catch(PackageManager.NameNotFoundException unavailable){finish(Event.INSTALL,false);return;}
        if(!trusted(app,providerUid)){finish(Event.REJECTED,false);return;}
        if(Watch.self==null||!Watch.self.running||!enabled(app)||!Watch.prefs(app).getBoolean("requested",false)||!Recovery.allowed(app)||Health.connected()){
            cancel();return;
        }
        if(trigger!=null&&!Edge.available(trigger,Watch.self.networkStatus())){
            // The provider received nothing. Keep the previous backoff and failure count.
            release();
            Health.event(app,Event.CONDITION_LOST);
            scheduleTrigger(app);
            return;
        }
        Message msg=Message.obtain(null,1);
        msg.replyTo=new Messenger(new Handler(Looper.getMainLooper(),reply->{
            if(active!=this||reply.sendingUid!=providerUid)return true;
            if(reply.what==2){
                // A launcher exit code is insufficient. Wait for the engine READY packet.
                Health.event(app,Event.LAUNCHED);
                main.removeCallbacks(timeout);
                main.postDelayed(timeout,10000);
            }else finish(reason(reply.what),false);
            return true;
        }));
        try{new Messenger(binder).send(msg);Health.event(app,Event.SENT);}catch(RemoteException ex){finish(Event.DISCONNECTED,false);}
    }
    static Event reason(int code){
        switch(code){
            case 3:return Event.DISABLED;
            case 4:return Event.PAIR;
            case 5:return Event.PORT;
            case 6:return Event.BUSY;
            case 8:return Event.LOCAL_TIMEOUT;
            case 9:return Event.REJECTED;
            case 10:return Event.PAUSED;
            default:return Event.FAILED;
        }
    }
    public void onServiceDisconnected(ComponentName n){if(active==this&&!Health.connected())finish(Event.DISCONNECTED,false);}
    public void onBindingDied(ComponentName n){onServiceDisconnected(n);}
    public void onNullBinding(ComponentName n){onServiceDisconnected(n);}
    static void ready(Context c){
        Context app=c.getApplicationContext();
        long now=SystemClock.elapsedRealtime();
        main.post(()->{
            if(paused())return;
            if(restoreStarted>0||bridgeStarted>0){
                SharedPreferences.Editor e=Health.data(app).edit();
                if(restoreStarted>0&&now>=restoreStarted)e.putLong("restoreToReadyMs",now-restoreStarted);
                if(bridgeStarted>0&&now>=bridgeStarted)e.putLong("bridgeToReadyMs",now-bridgeStarted);
                e.apply();
                restoreStarted=bridgeStarted=0;
            }
            if(expiry!=null)main.removeCallbacks(expiry);
            expiry=null;
            policy.reset();next=0;pendingManual=false;
            clearTrigger();
            if(active!=null)active.finish(Event.VERIFIED,true);
            else Health.data(app).edit().remove("providerStatus").apply();
        });
    }
    static void cancel(){
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post(AudioRecovery::cancel);return;}
        boolean held=paused();
        clearTrigger();
        pendingManual=false;
        if(active!=null){Health.event(active.app,Event.CANCELLED);active.release();}
        if(expiry!=null)main.removeCallbacks(expiry);
        expiry=null;
        policy.reset();next=0;lastAttempt=0;restoreStarted=bridgeStarted=0;
        if(held)wake();
    }
    private void release(){
        active=null;
        main.removeCallbacks(timeout);
        if(bound)app.unbindService(this);
        bound=false;
    }
    private void finish(Event result,boolean success){
        if(active!=this)return;
        release();
        if(result==Event.PAUSED){pause(app);return;}
        long wait=0;
        if(!success){
            Watch w=Watch.self;
            long now=SystemClock.elapsedRealtime();
            wait=policy.failure(result,w!=null&&Edge.available(w.networkStatus()),now);
            next=now+wait;
            if(wait<=10000&&pending.trigger!=Event.BRIDGE_READY){
                pending.trigger=Event.RETRY_BUSY;
                pending.due=next;
            }
        }
        if(!Watch.prefs(app).getBoolean("requested",false))return;
        SharedPreferences p=Health.data(app);
        Health.event(app,result);
        p.edit().putString("providerStatus",result.label).apply();
        if(!success){scheduleTrigger(app);Watch.refreshStatus();}
        if(!success&&!restoring()&&Watch.self!=null&&Watch.self.warned){
            String msg=result.label+(pending.trigger==null?". Next retry in "+Diagnostics.retryLabel(wait)+".":". Rechecking connectivity.")
                +" Callbook retries automatically when Wi-Fi or Wireless debugging returns.";
            Recovery.alert(app,"Callbook cannot detect calls",msg,true);
        }
    }
}
