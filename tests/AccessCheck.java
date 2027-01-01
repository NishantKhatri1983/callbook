package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

public final class AccessCheck {
    static int total;
    static void require(boolean valid){if(!valid)throw new AssertionError("Access assertion "+total);total++;}
    public static void main(String[] args){
        for(int op=500;op<=506;op++)for(int version=0;version<=2;version++)for(int value=-2;value<=9;value++){
            boolean valid=version==1&&value>=0&&(op==504&&value<=1||op==502&&value<=7);
            require(AccessState.valid(op,version,value,false)==valid);
            require(!AccessState.valid(op,version,value,true));
        }
        long at=200_000;
        Event[] wifi={Event.WIFI_UP,Event.WIFI,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_ON};
        Event[] cell={Event.WIFI_DOWN,Event.CELL,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_ON};
        Event[] vpn={Event.WIFI_DOWN,Event.OTHER,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_ON};
        for(int local=-1;local<=1;local++)for(int base=-1;base<=7;base++){
            AccessState a=new AccessState(local,base,at);
            boolean granted=local==1&&base>=3;
            require(a.local(cell,at)==granted);
            require(a.local(wifi,at+74_999)==granted);
            require(a.local(vpn,at)==granted&&!AccessState.cellular(vpn));
            require(!a.local(cell,at+75_000)&&!a.local(cell,at-1));
            require(a.transport(cell,at).equals("LOCAL_SESSION")==granted);
            require(a.description(cell,at).startsWith("Mobile recovery")==granted);
            for(int index:new int[]{2,4}){
                Event[] off=cell.clone();off[index]=index==2?Event.DEBUG_OFF:Event.DEV_OFF;
                require(!a.local(off,at)&&a.transport(off,at).equals("UNAVAILABLE"));
            }
            RecoveryPolicy p=new RecoveryPolicy();
            for(int wait:new int[]{2000,5000,10000,60000}){
                long actual=p.failure(Event.BUSY,a.local(cell,at),at);
                require(granted?actual==wait:actual>=60000);
            }
        }
        require(new AccessState(0,5,at).transport(wifi,at).equals("WIFI_VERIFIED"));
        require(!AccessState.EMPTY.local(cell,at)&&!AccessState.cellular(new Event[0]));
        require(AccessState.cellular(cell)&&!AccessState.cellular(wifi));
        require(!AccessState.duplicateRestore(-1,10,false)&&AccessState.duplicateRestore(at,at+11,false));
        require(!AccessState.duplicateRestore(at,at+11,true)&&!AccessState.duplicateRestore(at,at+2000,false));
        System.out.println(total+" access and routing assertions passed");
    }
}
