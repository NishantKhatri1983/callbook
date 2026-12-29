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
    private static AudioRecovery active;
    private static int failures;
    private static long next,lastAttempt;
    private static boolean pendingManual;
    private static Runnable pendingTrigger;
    private final Context app;
    private boolean bound;
    private final Runnable timeout=()->finish(Event.TIMEOUT,false);

    private AudioRecovery(Context c){app=c.getApplicationContext();}
    static ComponentName provider(Context c){
        PackageManager pm=c.getPackageManager();
        try{
            for(ResolveInfo r:pm.queryIntentServices(new Intent(ACTION),0)){
                ServiceInfo s=r.serviceInfo;
                if(s==null||!s.exported||!s.name.equals(s.packageName+".CallbookRecovery")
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
    static boolean enabled(Context c){return Watch.prefs(c).getBoolean("tilesRecovery",false);}
    static long retryInMs(){
        long remain=next-SystemClock.elapsedRealtime();
        return remain>0?remain:0;
    }
    static String detail(Context c){
        if(!enabled(c))return "Manual recovery";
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
    }
    static long delay(int attempts){return attempts<=1?60_000L:attempts==2?300_000L:900_000L;}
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
    /** Trigger an immediate recovery when Wi-Fi or Wireless debugging becomes available again. */
    static void onConditionChanged(Context c,Event trigger,long stabilizeMs){
        Context app=c.getApplicationContext();
        main.post(()->{
            if(Watch.self==null||!Watch.self.running||!enabled(app)||Health.connected()
                    ||!Watch.prefs(app).getBoolean("requested",false)||active!=null)return;
            if(pendingTrigger!=null)main.removeCallbacks(pendingTrigger);
            long wait=conditionDelay(stabilizeMs,SystemClock.elapsedRealtime()-lastAttempt,TRIGGER_COOLDOWN);
            pendingTrigger=()->{
                pendingTrigger=null;
                if(Watch.self==null||!Watch.self.running||!enabled(app)||Health.connected()
                        ||!Watch.prefs(app).getBoolean("requested",false)||active!=null)return;
                failures=0;next=0;
                Health.event(app,trigger);
                synchronized(Link.life){Link.life.notifyAll();}
                request(app,false);
            };
            main.postDelayed(pendingTrigger,wait);
        });
    }
    static void request(Context c,boolean manual){
        Context app=c.getApplicationContext();
        main.post(()->{
            if(active!=null||!enabled(app)||Health.connected()||!Watch.prefs(app).getBoolean("requested",false)
                    ||!Recovery.allowed(app)||!Recovery.requested(app))return;
            if(Watch.self==null||!Watch.self.running){
                if(manual)pendingManual=true;
                return;
            }
            if(!manual&&SystemClock.elapsedRealtime()<next)return;
            if(pendingTrigger!=null){main.removeCallbacks(pendingTrigger);pendingTrigger=null;}
            lastAttempt=SystemClock.elapsedRealtime();
            AudioRecovery op=new AudioRecovery(app);
            active=op;
            Health.event(app,manual?Event.MANUAL_RETRY:Event.RETRY);
            op.start();
        });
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
        if(Watch.self==null||!Watch.self.running||!enabled(app)||!Watch.prefs(app).getBoolean("requested",false)||!Recovery.allowed(app)||Health.connected()){
            cancel();return;
        }
        Message msg=Message.obtain(null,1);
        msg.replyTo=new Messenger(new Handler(Looper.getMainLooper(),reply->{
            if(active!=this)return true;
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
            default:return Event.FAILED;
        }
    }
    public void onServiceDisconnected(ComponentName n){if(active==this&&!Health.connected())finish(Event.DISCONNECTED,false);}
    public void onBindingDied(ComponentName n){onServiceDisconnected(n);}
    public void onNullBinding(ComponentName n){onServiceDisconnected(n);}
    static void ready(Context c){
        Context app=c.getApplicationContext();
        main.post(()->{
            failures=0;next=0;pendingManual=false;
            if(pendingTrigger!=null){main.removeCallbacks(pendingTrigger);pendingTrigger=null;}
            if(active!=null)active.finish(Event.VERIFIED,true);
            else Health.data(app).edit().remove("providerStatus").apply();
        });
    }
    static void cancel(){
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post(AudioRecovery::cancel);return;}
        if(pendingTrigger!=null){main.removeCallbacks(pendingTrigger);pendingTrigger=null;}
        pendingManual=false;
        if(active!=null){Health.event(active.app,Event.CANCELLED);active.release();}
        failures=0;next=0;lastAttempt=0;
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
        long wait=0;
        if(!success){wait=delay(++failures);next=SystemClock.elapsedRealtime()+wait;}
        if(!Watch.prefs(app).getBoolean("requested",false))return;
        SharedPreferences p=Health.data(app);
        Health.event(app,result);
        p.edit().putString("providerStatus",result.label).apply();
        if(!success&&Watch.self!=null&&Watch.self.warned){
            String msg=result.label+". Next retry in "+Diagnostics.retryLabel(wait)+". Callbook retries automatically when Wi-Fi or Wireless debugging returns.";
            Recovery.alert(app,"Callbook cannot detect calls",msg,true);
        }
    }
}
