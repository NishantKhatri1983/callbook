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
    private static long lastResumeAt=-1;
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
            if(AccessState.switchesOff(states))return false;
            if(trigger==Event.RETRY_MOBILE)return AccessState.cellular(states);
            if(trigger==Event.LOCAL_RETRY)return MobileAccess.available(states);
            if(trigger==Event.RETRY_BUSY||trigger==Event.BRIDGE_READY||trigger==Event.RETRY_RESTORE||trigger==Event.RETRY_DEBUG)
                return available(states)||MobileAccess.available(states);
            return available(states);
        }
    }
    private static final Edge pending=new Edge();
    private final Event trigger;
    private final Context app;
    private int providerUid=-1;
    private boolean bound;
    private boolean checking;
    private long sentAt=-1;
    private boolean changedRoute;
    private final Runnable accessTimeout=()->afterCheck(false);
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
        long now=SystemClock.elapsedRealtime();
        if(AccessState.duplicateRestore(lastResumeAt,now,paused()))return;
        // Restore is only a release of the hold. Require a fresh handshake for Armed.
        Health.event(app,Event.RESUME);
        // Ignore a late reply to any request sent before the hold was released.
        cancel();
        lastResumeAt=now;
        MobileAccess.changed();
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
        if(!w.running||!Edge.available(Event.BRIDGE_READY,w.networkStatus())){
            if(w.running)MobileAccess.check(app);
            return false;
        }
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
        if(enable){MobileAccess.check(c);request(c,true);}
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
            if(pending.trigger==Event.RETRY_RESTORE&&trigger!=Event.RETRY_MOBILE&&trigger!=Event.LOCAL_RETRY)return;
            if(trigger==Event.LOCAL_RETRY){
                if(active!=null||!MobileAccess.available(w.networkStatus()))return;
                pending.trigger=trigger;
                pending.due=SystemClock.elapsedRealtime();
            }else pending.queue(trigger,SystemClock.elapsedRealtime(),stabilizeMs,lastAttempt);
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
        Event[] net=w.networkStatus();
        if(trigger!=null){
            if(!Edge.available(trigger,net)){
                if(trigger==Event.RETRY_BUSY){
                    next=SystemClock.elapsedRealtime()+policy.failure(Event.CONDITION_LOST,false,SystemClock.elapsedRealtime());
                    Health.event(app,Event.CONDITION_LOST);
                    Watch.refreshStatus();
                }
                return;
            }
            if(trigger!=Event.BRIDGE_READY)Health.event(app,trigger);
            synchronized(Link.life){Link.life.notifyAll();}
        }else if(!manual&&(SystemClock.elapsedRealtime()<next||pending.trigger!=null))return;
        clearTrigger();
        lastAttempt=SystemClock.elapsedRealtime();
        AudioRecovery op=new AudioRecovery(app,trigger);
        active=op;
        Health.event(app,manual?Event.MANUAL_RETRY:Event.RETRY);
        if(!Edge.available(net)&&!AccessState.switchesOff(net)){
            // A cached local grant is never sufficient for a fast retry.
            op.checking=true;
            main.postDelayed(op.accessTimeout,3500);
            MobileAccess.check(app);
        }else op.start();
    }
    static void accessChecked(){
        if(active!=null&&active.checking)active.afterCheck(true);
    }
    static void routeChanged(){
        if(active!=null&&active.sentAt>=0)active.changedRoute=true;
    }
    private void afterCheck(boolean completed){
        if(active!=this||!checking)return;
        checking=false;
        main.removeCallbacks(accessTimeout);
        if(Watch.self==null||!Watch.self.running||paused()||!enabled(app)||Health.connected()||!Watch.prefs(app).getBoolean("requested",false)){
            release();return;
        }
        Event[] net=Watch.self.networkStatus();
        boolean requiresGrant=trigger!=null&&trigger!=Event.RETRY_MOBILE&&!Edge.available(net);
        if(AccessState.switchesOff(net)||trigger!=null&&!Edge.available(trigger,net)||requiresGrant&&!completed){
            finish(Event.CONDITION_LOST,false);return;
        }
        // A first ordinary request can refresh a stale worker. The provider alone authorizes it.
        start();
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
        try{
            new Messenger(binder).send(msg);
            recordSend();
        }catch(RemoteException ex){finish(Event.DISCONNECTED,false);}
    }
    private void recordSend(){
        Health.event(app,Event.SENT);
        Watch w=Watch.self;
        if(w==null||!AccessState.cellular(w.networkStatus()))return;
        sentAt=SystemClock.elapsedRealtime();
        SharedPreferences h=Health.data(app);
        h.edit().putInt("mobileAttempts",h.getInt("mobileAttempts",0)+1).apply();
        Health.event(app,Event.MOBILE_SENT);
    }
    private void recordResult(Event result,boolean success){
        if(sentAt<0)return;
        Watch w=Watch.self;
        SharedPreferences h=Health.data(app);
        if(changedRoute||w==null||!AccessState.cellular(w.networkStatus())){
            Health.event(app,Event.MOBILE_CHANGED);
            h.edit().putString("mobileFailure",Event.MOBILE_CHANGED.label).apply();
        }else if(success){
            long elapsed=SystemClock.elapsedRealtime()-sentAt;
            h.edit().putInt("mobileSuccesses",h.getInt("mobileSuccesses",0)+1)
                .putLong("mobileDuration",elapsed).apply();
            Health.event(app,Event.MOBILE_READY);
        }else h.edit().putString("mobileFailure",result.label).apply();
        sentAt=-1;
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
        lastResumeAt=-1;
        MobileAccess.clear();
        clearTrigger();
        pendingManual=false;
        if(active!=null){Health.event(active.app,Event.CANCELLED);active.recordResult(Event.CANCELLED,false);active.release();}
        if(expiry!=null)main.removeCallbacks(expiry);
        expiry=null;
        policy.reset();next=0;lastAttempt=0;restoreStarted=bridgeStarted=0;
        if(held)wake();
    }
    private void release(){
        active=null;
        main.removeCallbacks(accessTimeout);
        main.removeCallbacks(timeout);
        if(bound)app.unbindService(this);
        bound=false;
    }
    private void finish(Event result,boolean success){
        if(active!=this)return;
        recordResult(result,success);
        release();
        if(result==Event.PAUSED){pause(app);return;}
        long wait=0;
        if(!success){
            Watch w=Watch.self;
            long now=SystemClock.elapsedRealtime();
            boolean routeReady=w!=null&&Edge.available(Event.RETRY_BUSY,w.networkStatus());
            wait=policy.failure(result,routeReady,now);
            if(!routeReady&&w!=null&&AccessState.cellular(w.networkStatus()))Health.event(app,Event.MOBILE_WAIT);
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
                +" Callbook retries automatically when recovery access returns.";
            Recovery.alert(app,"Callbook cannot detect calls",msg,true);
        }
    }
}
