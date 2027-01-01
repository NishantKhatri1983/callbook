package local.teamsnote;
import android.os.*;
import android.content.SharedPreferences;
import local.teamsnote.Diagnostics.Event;

/** Synthetic service replies and idle packets in the isolated diagnostics APK only. */
final class MobileFixture extends Watch {
    static int phase,requests;
    static boolean grant;
    static long busyAt;
    static boolean enabled(){return phase>0;}
    @Override boolean allowed(){return true;}
    @Override Event[] networkStatus(){
        return new Event[]{Event.WIFI_DOWN,Event.CELL,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_ON};
    }
    @Override synchronized void update(String text){providerPresent=true;status=text;}
    static void require(boolean b){if(!b)throw new AssertionError("Mobile phase "+phase+" / "+requests);}
    static void answer(Handler.Callback receive){
        // A forged positive reply must have no effect. The real answers may arrive in either order.
        Message bad=Message.obtain(null,504,1,1);
        bad.sendingUid=41;receive.handleMessage(bad);bad.recycle();
        for(int code:requests%2==0?new int[]{502,504}:new int[]{504,502}){
            Message m=Message.obtain(null,code,1,code==502?AccessState.NEED_WIFI:grant?1:0);
            m.sendingUid=42;receive.handleMessage(m);m.recycle();
        }
    }
    static boolean busy(){
        require(grant);
        requests++;
        if(phase==2&&requests==1){busyAt=SystemClock.elapsedRealtime();return true;}
        if(phase==2){require(requests==2&&SystemClock.elapsedRealtime()-busyAt>=1990);phase=3;return false;}
        if(phase==4){require(requests==3);grant=false;return true;}
        require(phase==5&&requests==4);
        AudioRecovery.routeChanged();
        phase=6;
        return false;
    }
    static void attachIdle(){
        Link.recorder=new Binder();
        Watch w=Watch.self;w.online=w.providerPresent=w.observedIdle=true;
        w.supported=3;w.features=Engine.SUPERVISED;Watch.beat=SystemClock.uptimeMillis();Watch.status="Armed";
        AudioRecovery.ready(w);
    }
    static void lose(){
        Link.recorder=null;Watch.self.online=false;
        AudioRecovery.request(Watch.self,false);
    }
    static void controls(Home h){
        String[] names={"Verify mobile access","Lose idle engine","Waiting for retry","Revoke during retry","Simulate handoff","Request pending","Finish mobile test"};
        h.btn(h.box,names[phase],Home.WHITE,()->{
            SharedPreferences data=Health.data(h);
            if(phase==0){
                require(h.getPackageName().equals("local.callbook.diagnosticsqa"));
                MobileFixture w=new MobileFixture();w.attachBaseContext(h.getApplicationContext());
                Health.clearHistory(h);
                h.p.edit().putBoolean("requested",true).putBoolean("tilesRecovery",true).apply();
                phase=1;requests=0;grant=true;
                Watch.self=w;w.running=true;
                attachIdle();MobileAccess.check(h);
            }else if(phase==1){
                require(Health.heading(h).equals("Armed · mobile recovery"));
                phase=2;lose();
            }else if(phase==3){
                require(requests==2&&data.getInt("mobileSuccesses",0)==1&&data.contains("mobileDuration"));
                require(data.getString("mobileFailure","").equals(Event.BUSY.label));
                phase=4;lose();
            }else if(phase==4){
                require(requests==3&&!MobileAccess.available(Watch.self.networkStatus()));
                require(!AudioRecovery.restoring()&&AudioRecovery.retryInMs()>10000);
                phase=5;grant=true;MobileAccess.check(h);
            }else if(phase==6){
                require(requests==4&&data.getInt("mobileAttempts",0)==4&&data.getInt("mobileSuccesses",0)==1);
                require(data.getString("mobileFailure","").equals(Event.MOBILE_CHANGED.label));
                AudioRecovery.cancel();Link.recorder=null;Watch.self=null;Watch.status="Monitoring off";
                h.p.edit().clear().apply();Health.clearHistory(h);
                require(!data.contains("mobileAttempts")&&!data.contains("mobileDuration")&&!data.contains("mobileFailure"));
                phase=0;
            }
            h.render();
        });
    }
}
