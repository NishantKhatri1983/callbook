package local.teamsnote;

import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;

/** Opt-in status only. Never send a call state, timestamp, address, token or callback. */
final class HealthSignal implements ServiceConnection {
    static final long PERIOD=60_000;
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static HealthSignal pending;
    private static Runnable refresh;
    private static int last=-1;
    private static long sent;
    static String status="Waiting for monitoring";
    private final Context app;
    private final ComponentName target;
    private final boolean withdraw;
    private final Runnable timeout=()->finish("Dev Mode did not connect");

    private HealthSignal(Context app,ComponentName target,boolean withdraw){
        this.app=app;this.target=target;this.withdraw=withdraw;
    }
    static boolean enabled(Context c){return Watch.prefs(c).getBoolean("shareHealth",false);}
    static ComponentName receiver(Context c){
        ComponentName recovery=AudioRecovery.provider(c);
        if(recovery==null)return null;
        // Resolve the sibling service from the same pinned APK, never an implicit broadcast.
        ComponentName target=new ComponentName(recovery.getPackageName(),recovery.getPackageName()+".CallbookHealth");
        try{
            ServiceInfo service=c.getPackageManager().getServiceInfo(target,0);
            if(service.enabled&&service.exported&&"local.teamsnote.permission.RECOVER_AUDIO".equals(service.permission))
                return target;
        }catch(Exception unavailable){}
        return null;
    }
    static Message message(int engine,int recovery){
        if(engine<0||engine>2||recovery<0||recovery>2||(recovery==0&&engine!=0))throw new IllegalArgumentException();
        return Message.obtain(null,301,engine,recovery);
    }
    static boolean due(int previous,int current,long age){return previous!=current||age>=PERIOD;}
    static void configure(Context c,boolean on){
        Watch.prefs(c).edit().putBoolean("shareHealth",on).commit();
        last=-1;
        if(on)changed(c);else withdraw(c);
    }
    private static int signal(Context c){
        Watch w=Watch.self;
        if(w==null||!w.running||!enabled(c)||!Watch.prefs(c).getBoolean("requested",false))return 0;
        return 10*Health.engine(w)+(AudioRecovery.enabled(c)?1:2);
    }
    static void resend(Context c){
        last=-1;
        changed(c);
    }
    static void changed(Context c){
        Context app=c.getApplicationContext();
        main.post(()->{
            int code=signal(app);
            if(code==0)return;
            if(!due(last,code,SystemClock.elapsedRealtime()-sent))return;
            if(refresh!=null)main.removeCallbacks(refresh);
            refresh=()->{
                long remaining=PERIOD-(SystemClock.elapsedRealtime()-sent);
                if(remaining>0&&last==signal(app))main.postDelayed(refresh,remaining);
                else changed(app);
            };
            main.postDelayed(refresh,PERIOD);
            if(SystemClock.elapsedRealtime()-MobileAccess.status().checked>=45_000)MobileAccess.check(app);
            deliver(app,false);
        });
    }
    static void withdraw(Context c){
        Context app=c.getApplicationContext();
        main.post(()->{
            if(refresh!=null)main.removeCallbacks(refresh);
            refresh=null;last=-1;
            deliver(app,true);
        });
    }
    private static void deliver(Context app,boolean withdraw){
        if(pending!=null)pending.finish("Updating");
        ComponentName target=receiver(app);
        if(target==null){status="Needs signed Dev Mode 2.7 or later";return;}
        HealthSignal attempt=new HealthSignal(app,target,withdraw);
        pending=attempt;
        try{
            if(app.bindService(new Intent().setComponent(target),attempt,Context.BIND_AUTO_CREATE)){
                main.postDelayed(attempt.timeout,5000);
                return;
            }
        }catch(RuntimeException ignored){}
        pending=null;status="Dev Mode unavailable";
    }
    public void onServiceConnected(ComponentName name,IBinder binder){
        if(pending!=this)return;
        int code=withdraw?0:signal(app);
        if(!target.equals(name)||!target.equals(receiver(app))){finish("Provider changed");return;}
        try{
            new Messenger(binder).send(message(code/10,code%10));
            sent=SystemClock.elapsedRealtime();last=code;
            finish(code==0?"Status withdrawn":"Sent to Dev Mode · delivery beyond phone unconfirmed");
        }catch(RemoteException|RuntimeException failed){finish("Could not send status");}
    }
    public void onServiceDisconnected(ComponentName name){finish("Dev Mode disconnected");}
    public void onBindingDied(ComponentName name){onServiceDisconnected(name);}
    public void onNullBinding(ComponentName name){onServiceDisconnected(name);}
    private void finish(String result){
        if(pending!=this)return;
        pending=null;status=result;
        main.removeCallbacks(timeout);
        try{app.unbindService(this);}catch(IllegalArgumentException ignored){}
    }
}
