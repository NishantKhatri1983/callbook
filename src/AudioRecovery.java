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
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static AudioRecovery active;
    private static int failures;
    private static long next;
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
    static String detail(Context c){
        if(!enabled(c))return "Manual recovery";
        if(active!=null)return "Contacting Dev Mode Tiles…";
        return Health.data(c).getString("providerStatus","Ready when needed");
    }
    static void configure(Context c,boolean enable){
        cancel();
        Watch.prefs(c).edit().putBoolean("tilesRecovery",enable).apply();
        Health.data(c).edit().remove("providerStatus").apply();
        Health.event(c,System.currentTimeMillis(),enable?Event.AUTO:Event.MANUAL);
        if(enable)request(c,true);
    }
    static long delay(int attempts){return attempts<=1?60_000L:attempts==2?300_000L:900_000L;}
    static void request(Context c,boolean manual){
        Context app=c.getApplicationContext();
        main.post(()->{
            if(active!=null||Watch.self==null||!Watch.self.running||!enabled(app)||Health.connected()||!Watch.prefs(app).getBoolean("requested",false)
                    ||(!manual&&SystemClock.elapsedRealtime()<next)||!Recovery.allowed(app)||!Recovery.requested(app))return;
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
            failures=0;next=0;
            if(active!=null)active.finish(Event.VERIFIED,true);
            else Health.data(app).edit().remove("providerStatus").apply();
        });
    }
    static void cancel(){
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post(AudioRecovery::cancel);return;}
        if(active!=null){Health.event(active.app,Event.CANCELLED);active.release();}
        failures=0;next=0;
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
        if(!success)next=SystemClock.elapsedRealtime()+delay(++failures);
        if(!Watch.prefs(app).getBoolean("requested",false))return;
        SharedPreferences p=Health.data(app);
        Health.event(app,result);
        p.edit().putString("providerStatus",result.label).apply();
    }
}
