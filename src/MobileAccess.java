package local.teamsnote;

import android.content.*;
import android.os.*;
import local.teamsnote.Diagnostics.Event;

/** Read-only, action-scoped capability checks. All callbacks run on the main thread. */
final class MobileAccess implements ServiceConnection {
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static volatile AccessState last=AccessState.EMPTY;
    private static MobileAccess pending;
    private static final Runnable refresh=()->{
        Watch w=Watch.self;
        if(w!=null)check(w);
    };
    private static final Runnable expire=()->{
        if(!last.fresh(SystemClock.elapsedRealtime()))publish(AccessState.EMPTY);
    };
    private final Context app;
    private boolean bound;
    private int uid=-1,base=-1,local=-1;
    private final Runnable timeout=()->finish(AccessState.EMPTY);
    private MobileAccess(Context c){app=c.getApplicationContext();}

    static AccessState status(){return last;}
    static boolean available(Event[] net){return last.local(net,SystemClock.elapsedRealtime());}
    static String obstacle(Event[] net){return available(net)?"":Diagnostics.obstacle(net);}
    private static boolean enabled(Context c){
        Watch w=Watch.self;
        return w!=null&&w.running&&!AudioRecovery.paused()&&AudioRecovery.enabled(c)
            &&Watch.prefs(c).getBoolean("requested",false);
    }
    static void clear(){
        main.removeCallbacks(refresh);
        main.removeCallbacks(expire);
        if(pending!=null)pending.close();
        last=AccessState.EMPTY;
    }
    // Invalidate a previous network's Wi-Fi evidence immediately. Debounce VPN handoffs.
    static void changed(){
        if(pending!=null)pending.close();
        main.removeCallbacks(refresh);
        if(last.base==AccessState.RECENT)last=new AccessState(last.local,AccessState.CHECK,last.checked);
        main.postDelayed(refresh,650);
    }
    // Reuse existing idle packets and opt-in status sends, without a wakeup alarm.
    static void tick(){
        AccessState s=last;
        if(s.checked>=0&&SystemClock.elapsedRealtime()-s.checked>=40_000&&s.local==1)
            main.post(refresh);
    }
    static void check(Context c){
        if(!enabled(c)||pending!=null)return;
        MobileAccess p=new MobileAccess(c);
        pending=p;
        p.start();
    }
    private void start(){
        ComponentName name=AudioRecovery.provider(app);
        try{
            if(name!=null&&app.getPackageManager().getPackageInfo(name.getPackageName(),0).getLongVersionCode()>=26)
                bound=app.bindService(new Intent().setComponent(name),this,Context.BIND_AUTO_CREATE);
        }catch(Exception ignored){}
        if(!bound){finish(AccessState.EMPTY);return;}
        main.postDelayed(timeout,2500);
    }
    public void onServiceConnected(ComponentName name,IBinder binder){
        if(pending!=this)return;
        try{
            int provider=app.getPackageManager().getPackageUid(name.getPackageName(),0);
            if(!AudioRecovery.trusted(app,provider)||!enabled(app)){finish(AccessState.EMPTY);return;}
            query(binder,provider);
        }catch(Exception e){finish(AccessState.EMPTY);}
    }
    private void query(IBinder binder,int provider){
        uid=provider;
        try{
            Messenger remote=new Messenger(binder);
            Messenger receiver=new Messenger(new Handler(Looper.getMainLooper(),this::reply));
            for(int op:new int[]{501,503}){
                Message m=Message.obtain(null,op,1,1);
                m.replyTo=receiver;
                remote.send(m);
            }
        }catch(RemoteException e){finish(AccessState.EMPTY);}
    }
    private boolean reply(Message m){
        if(pending!=this||m.sendingUid!=uid)return true;
        if(!AccessState.valid(m.what,m.arg1,m.arg2,m.obj!=null||m.peekData()!=null||m.replyTo!=null)
                ||(m.what==502?base:local)>=0){finish(AccessState.EMPTY);return true;}
        if(m.what==502)base=m.arg2;else local=m.arg2;
        if(base>=0&&local>=0)finish(new AccessState(local,base,SystemClock.elapsedRealtime()));
        return true;
    }
    public void onServiceDisconnected(ComponentName n){finish(AccessState.EMPTY);}
    public void onBindingDied(ComponentName n){finish(AccessState.EMPTY);}
    public void onNullBinding(ComponentName n){finish(AccessState.EMPTY);}
    private void close(){
        pending=null;
        main.removeCallbacks(timeout);
        if(bound)app.unbindService(this);
        bound=false;
    }
    private void finish(AccessState result){
        if(pending!=this)return;
        close();
        if(enabled(app))publish(result);
        AudioRecovery.accessChecked();
    }
    private static void publish(AccessState result){
        AccessState previous=last;
        last=result;
        main.removeCallbacks(expire);
        if(result.checked>=0)main.postDelayed(expire,AccessState.TTL);
        Watch w=Watch.self;
        if(w==null||!enabled(w))return;
        Event[] net=w.networkStatus();
        long now=SystemClock.elapsedRealtime();
        boolean had=previous.granted(previous.checked),has=result.granted(now);
        if(had!=has){
            Health.event(w,has?Event.LOCAL_ON:Event.LOCAL_OFF);
            if(has&&!AccessState.switchesOff(net)&&!Diagnostics.wifiCandidate(net))
                AudioRecovery.onConditionChanged(w,Event.LOCAL_RETRY,0);
        }
        if(previous.base!=result.base||previous.local!=result.local||previous.checked>=0&&!previous.fresh(now))Watch.refreshStatus();
    }
}
