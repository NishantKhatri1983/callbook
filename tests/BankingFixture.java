package local.teamsnote;
import android.os.*;
import local.teamsnote.Diagnostics.Event;

/** Only wired into the isolated debug package by build-diagnostics.ps1. */
final class BankingFixture extends Watch {
    static int phase,requests;
    static long busyAt;
    static boolean enabled(){return phase>0;}
    @Override boolean allowed(){return true;}
    @Override Event[] networkStatus(){
        return new Event[]{Event.WIFI_UP,Event.WIFI,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_ON};
    }
    @Override synchronized void update(String value){status=value;}
    static void require(boolean ok){if(!ok)throw new AssertionError("Banking phase "+phase);}
    static Event reply(){
        require(phase==2);
        if(++requests==1){busyAt=SystemClock.uptimeMillis();return AudioRecovery.reason(6);}
        require(requests==2&&SystemClock.uptimeMillis()-busyAt>=1990);
        phase=3;
        return AudioRecovery.reason(10);
    }
    static void controls(Home h){
        String[] names={"Simulate pause","Simulate restore","Awaiting retry","Retry complete","Verify handshake","End simulation"};
        h.btn(h.box,names[phase],Home.WHITE,()->{
            if(phase==2)return;
            if(phase==0){
                require(h.getPackageName().equals("local.callbook.diagnosticsqa"));
                require(!AudioRecovery.trusted(h,android.os.Process.myUid()));
                Message m=Message.obtain(null,401,1,12);
                require(!DevModeCoordination.valid(m));
                m.replyTo=new Messenger(new Handler(Looper.getMainLooper()));
                for(int op:new int[]{401,403,405,407}){
                    m.what=op;
                    require(DevModeCoordination.valid(m));
                    m.arg2=0;require(!DevModeCoordination.valid(m));m.arg2=12;
                }
                m.arg1=2;require(!DevModeCoordination.valid(m));m.arg1=1;
                m.getData().putInt("ignored",1);require(!DevModeCoordination.valid(m));m.recycle();
                phase=1;requests=0;
                BankingFixture w=new BankingFixture();
                w.attachBaseContext(h.getApplicationContext());
                Watch.self=w;w.running=true;
                h.p.edit().putBoolean("requested",true).putBoolean("tilesRecovery",true).apply();
                w.starting=true;
                require(DevModeCoordination.dispatch(h,401,1)==0);
                h.p.edit().putBoolean("shareHealth",true).apply();
                require(DevModeCoordination.dispatch(h,401,2)==2);
                w.starting=false;Watch.saving.incrementAndGet();
                require(DevModeCoordination.dispatch(h,401,3)==3);
                Watch.saving.decrementAndGet();
                require(DevModeCoordination.dispatch(h,401,4)==0);
                h.p.edit().putBoolean("shareHealth",false).apply();
                require(DevModeCoordination.dispatch(h,405,5)==1);
                require(DevModeCoordination.dispatch(h,403,6)==0);
                AudioRecovery.request(h,true);
            }else if(phase==1){
                require(requests==0&&AudioRecovery.paused());
                phase=2;
                require(DevModeCoordination.dispatch(h,407,7)==1);
                require(DevModeCoordination.dispatch(h,403,8)==1);
                String snapshot=Health.data(h).getString("timeline","");
                require(DevModeCoordination.dispatch(h,407,99)==1);
                require(snapshot.equals(Health.data(h).getString("timeline","")));
                require(DevModeCoordination.dispatch(h,403,8)==0);
            }else if(phase==3){
                require(requests==2&&AudioRecovery.paused());
                phase=4;
                require(DevModeCoordination.dispatch(h,407,9)==1);
                require(DevModeCoordination.dispatch(h,403,10)==1);
                require(DevModeCoordination.dispatch(h,405,11)==1);
            }else if(phase==4){
                require(requests==2&&AudioRecovery.paused());
                phase=5;
                require(DevModeCoordination.dispatch(h,407,12)==1);
                require(DevModeCoordination.dispatch(h,403,17)==1);
                Link.recorder=new Binder();
                Watch w=Watch.self;w.online=true;w.supported=3;w.features=Engine.SUPERVISED;
                w.observedIdle=true;Watch.beat=SystemClock.uptimeMillis();Watch.status="Armed";
                h.p.edit().putBoolean("shareHealth",true).apply();
                w.saveFailed=true;
                require(DevModeCoordination.dispatch(h,401,18)==0);
                w.saveFailed=false;
                require(DevModeCoordination.dispatch(h,401,13)==1);
                require(DevModeCoordination.dispatch(h,403,14)==0);
                h.p.edit().putBoolean("shareHealth",false).apply();
                AudioRecovery.ready(h);
            }else{
                require(requests==2&&!AudioRecovery.restoring());
                require(Health.data(h).getLong("restoreToReadyMs",-1)>=0);
                require(Health.data(h).getLong("bridgeToReadyMs",-1)>=0);
                Link.recorder=null;Watch.self=null;Watch.status="Monitoring off";
                h.p.edit().clear().apply();AudioRecovery.cancel();
                require(DevModeCoordination.dispatch(h,403,15)==0);
                require(DevModeCoordination.dispatch(h,405,16)==0);
                phase=0;
            }
            h.render();
        });
    }
}
