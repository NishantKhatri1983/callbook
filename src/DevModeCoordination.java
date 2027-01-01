package local.teamsnote;

import android.app.Service;
import android.content.*;
import android.os.*;

/** On-device coordination only. No call metadata in the 301 report or the replies. */
public final class DevModeCoordination extends Service {
    private final Messenger messenger=new Messenger(new Handler(Looper.getMainLooper(),this::receive));
    @Override public IBinder onBind(Intent intent){return messenger.getBinder();}

    static boolean valid(Message m){
        return (m.what==401||m.what==403||m.what==405||m.what==407)
            &&m.arg1==1&&m.arg2>0&&m.replyTo!=null&&m.obj==null&&m.peekData()==null;
    }
    private boolean receive(Message m){
        if(!valid(m)||!AudioRecovery.trusted(this,m.sendingUid))return true;
        int result=dispatch(this,m.what,m.arg2);
        try{m.replyTo.send(Message.obtain(null,m.what+1,result,m.arg2));}
        catch(RemoteException ignored){}
        return true;
    }
    static int dispatch(Context c,int what,int id){
        Watch w=Watch.self;
        if(!Watch.prefs(c).getBoolean("requested",false))return 0;
        boolean sharing=HealthSignal.enabled(c);
        if(what==401){
            if(!sharing)return 0;
            boolean idle=w!=null&&w.observedIdle&&!w.saveFailed&&Health.engine(w)==1
                    &&w.allowed()&&(w.supported&w.mask())==w.mask();
            return RecoveryPolicy.preflight(sharing,Watch.current!=null||(w!=null&&w.starting),
                    Watch.saving.get()>0,idle);
        }
        if(what==407||what==403){
            if(sharing)HealthSignal.resend(c);
        }
        if(!AudioRecovery.enabled(c))return 0;
        if(what==405){AudioRecovery.pause(c);return 1;}
        if(what==407){AudioRecovery.resume(c);return 1;}
        if(what==403){
            if(Health.connected())MobileAccess.check(c);
            else if(AudioRecovery.bridgeReady(c,id))return 1;
        }
        return 0;
    }
}
