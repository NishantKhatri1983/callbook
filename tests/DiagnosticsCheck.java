package local.teamsnote;

import local.teamsnote.Diagnostics.Event;

/** No Android dependencies. Exercise the same codec and clock policy as the release. */
public class DiagnosticsCheck {
    static int passed;
    static void check(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
        passed++;
    }
    public static void main(String[] args){
        check(Diagnostics.debug("1")==Event.DEBUG_ON,"debug on");
        check(Diagnostics.debug("0")==Event.DEBUG_OFF,"debug off");
        check(Diagnostics.debug(null)==Event.DEBUG_UNKNOWN,"hidden setting");
        check(Diagnostics.debug("unexpected")==Event.DEBUG_UNKNOWN,"invalid setting");
        check(Diagnostics.route(false,true)==Event.CELL,"mobile data");
        check(Diagnostics.route(true,false)==Event.WIFI,"Wi-Fi");
        check(Diagnostics.route(false,false)==Event.OTHER,"unknown transport");
        check(Diagnostics.loss(true,false)==Event.ENGINE_STOPPED,"lost engine");
        check(Diagnostics.loss(false,false)==Event.OFFLINE,"startup offline");
        check(Diagnostics.loss(true,true)==Event.INTERRUPTED,"socket only");
        check(Diagnostics.elapsed(2000,1000,100,2600,true)==2500,"clock change");
        check(Diagnostics.elapsed(1000,4000,100,2600,false)==3000,"reboot");
        check(Diagnostics.elapsed(2000,1000,300,50,false)==0,"no negative downtime");
        check(Diagnostics.elapsed(1000,3500,-1,4000,true)==2500,"old version gap");
        check(Diagnostics.duration(125).equals("<1s"),"brief interruption");
        String log="";
        long time=1800000000000L;
        for(Event e:new Event[]{Event.WIFI_DOWN,Event.CELL,Event.DEBUG_OFF,Event.ENGINE_STOPPED,
                Event.RETRY,Event.SENT,Event.DISABLED,Event.WIFI_UP,Event.DEBUG_ON,Event.RETRY,
                Event.SENT,Event.LAUNCHED,Event.READY,Event.RESTORED,Event.VERIFIED})
            log=Diagnostics.add(log,time+=1000,e,e==Event.RESTORED?10000:0);
        String report=Diagnostics.report(log,true,true,true,1,10000,0,Event.WIFI_UP,Event.DEBUG_ON);
        check(report.contains("gap 0h 0m 10s"),"per-incident duration");
        check(report.contains("Observed downtime: 0h 0m 10s"),"closed total");
        check(report.indexOf(Event.READY.label)<report.indexOf(Event.LAUNCHED.label),"newest first");
        check(report.indexOf(Event.RETRY.label)!=report.lastIndexOf(Event.RETRY.label),"retries preserved");
        check(Diagnostics.render(log,3).split("\n").length==3,"collapsed history");
        check(Diagnostics.report("",true,false,false,2,65000,35000).contains("0h 1m 40s"),"ongoing counted");
        check(Diagnostics.report("",false,false,false,0,0,0).contains("Disarmed"),"stopped");
        String raw="legacy PRIVATE\n100 PRIVATE 0\n100 READY 0 PRIVATE\n100 READY PRIVATE\n100 READY -1\n100 READY 0";
        check(Diagnostics.render(raw,120).endsWith(Event.READY.label),"valid entry retained");
        check(!Diagnostics.report(raw,true,true,false,0,0,0).contains("PRIVATE"),"no untrusted fields");
        for(int i=0;i<240;i++)log=Diagnostics.add(log,++time,Event.CELL,0);
        check(log.split("\n").length==120&&log.startsWith(time+" "),"ring bound");
        check(!Diagnostics.render(log,120).contains(Event.READY.label),"expired events removed");
        for(Event e:Event.values())check(Diagnostics.render(Diagnostics.add("",time,e,0),1).contains(e.label),"round trip "+e);
        check(Diagnostics.retryLabel(500).equals("1s"),"retry label sub-second");
        check(Diagnostics.retryLabel(14_200).equals("15s"),"retry label seconds");
        check(Diagnostics.retryLabel(60_000).equals("1 min"),"retry label 1m");
        check(Diagnostics.retryLabel(241_000).equals("5 min"),"retry label ceil minutes");
        check(Diagnostics.report("",true,true,true,0,0,0).startsWith("Callbook 1.13 "),"report version 1.13");
        check(Diagnostics.usb("0")==Event.USB_OFF&&Diagnostics.usb("1")==Event.USB_ON&&Diagnostics.usb(null)==Event.USB_UNKNOWN,"USB observer");
        Event[] ready={Event.WIFI_UP,Event.WIFI,Event.DEBUG_ON,Event.USB_OFF};
        Event[] mobile={Event.WIFI_DOWN,Event.CELL,Event.DEBUG_ON,Event.USB_OFF};
        check(Diagnostics.wifiCandidate(ready)&&!Diagnostics.wifiCandidate(mobile),"Mobile data is not Wi-Fi");
        check(Diagnostics.recovery(true,true,true,ready).contains("configured"),"Do not assume verified access");
        check(Diagnostics.recovery(true,true,true,mobile).contains("limited"),"Mobile recovery limited");
        check(Diagnostics.recovery(true,true,false,ready).contains("supervisor"),"Supervisor missing");
        check(Diagnostics.recovery(true,false,true,ready).contains("Dev Mode unavailable"),"Provider unavailable");
        check(Diagnostics.recovery(false,true,true,ready).contains("manual"),"Preference respected");
        check(Diagnostics.engine(false,false)==0&&Diagnostics.engine(true,false)==1&&Diagnostics.engine(false,true)==2,"Only confirmed loss means stopped");
        check(Diagnostics.developer("1")==Event.DEV_ON&&Diagnostics.developer(null)==Event.DEV_UNKNOWN,"Master switch readable");
        check(Diagnostics.obstacle(mobile).contains("Wi-Fi"),"Green debugging without route");
        check(Diagnostics.obstacle(new Event[]{Event.WIFI_DOWN,Event.CELL,Event.DEBUG_OFF}).startsWith("Wireless"),"Debugging disabled");
        Event[] blocked={Event.WIFI_UP,Event.WIFI,Event.DEBUG_ON,Event.USB_OFF,Event.DEV_OFF};
        check(!Diagnostics.wifiCandidate(blocked)&&Diagnostics.obstacle(blocked).startsWith("Developer"),"Master disabled");
        check(Diagnostics.obstacle(ready).isEmpty(),"Recovery candidate");
        System.out.println(passed+" diagnostics checks passed");
    }
}
