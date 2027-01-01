package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

public final class RecoveryPolicyCheck {
    static int passes;
    static void check(boolean valid){if(!valid)throw new AssertionError("case "+passes);passes++;}
    public static void main(String[] args){
        RecoveryPolicy p=new RecoveryPolicy();
        for(int mask=0;mask<16;mask++){
            int actual=RecoveryPolicy.preflight((mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0);
            check(actual==((mask&1)==0?0:(mask&2)!=0?2:(mask&4)!=0?3:(mask&8)!=0?1:0));
        }
        long now=500000;
        check(p.failure(Event.DISABLED,false,now)==60000);
        check(p.failure(Event.BUSY,true,now+26000)==2000);
        check(p.failure(Event.BUSY,true,now+28000)==5000);
        check(p.failure(Event.BUSY,true,now+33000)==10000);
        check(p.failure(Event.BUSY,true,now+43000)>=60000);
        check(!p.restoring(now+43000));
        for(int i=0;i<1000;i++){
            now+=60000;
            check(p.failure(Event.PAUSED,false,now)==0);
            check(p.paused()&&!p.restoring(now));
            check(p.failure(Event.BUSY,true,now)==0);
            p.restore(now);
            check(!p.paused()&&p.restoring(now+29999)&&!p.restoring(now+30000));
            check(p.failure(Event.BUSY,false,now)==60000);
            check(!p.restoring(now));
            p.restore(now);
            check(p.failure(Event.BUSY,true,now)==2000);
            check(p.failure(Event.REJECTED,true,now)==60000);
            check(p.failure(Event.DISABLED,false,now)==300000);
            check(p.failure(Event.TIMEOUT,true,now)==900000);
            p.reset();
            check(!p.paused()&&!p.restoring(now));
        }
        System.out.println(passes+" recovery policy assertions passed");
    }
}
