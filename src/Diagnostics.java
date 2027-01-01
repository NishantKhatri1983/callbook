package local.teamsnote;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Only event codes and numeric times cross the storage and sharing boundary. */
final class Diagnostics {
    static final int LIMIT=120;
    enum Event {
        ARM("Recorder armed"), START("Listener started"), STOP("Monitoring stopped"),
        RESTART("Listener restarted"), BOOT("Phone restarted"), UPDATE("App updated"),
        FORCE_STOP("Disarmed after Android force stop"), NOTIF_OFF("Disarmed: notifications or apps off"),
        REMOVED_TASK("Removed from Recents; staying armed"),
        MEMORY("Android reclaimed memory"), CRASH("App crash"), ANR("App unresponsive"),
        EXIT("Android process ended"), MISSING("Listener and audio engine unavailable"),
        STALL("Audio connection stalled"), INTERRUPTED("Audio connection interrupted"),
        ENGINE_STOPPED("Audio engine stopped"), OFFLINE("Audio engine unavailable"), SUPERVISOR("Audio supervisor lost"),
        READY("Audio engine ready"), RESTORED("Monitoring restored"), CLOSED("Monitoring ended during outage"),
        SCHEDULE("Health job could not be scheduled"), WATCHDOG("Watchdog attempting recovery"),
        CHECK("Manual recorder check"), RETRY("Automatic recovery requested"),
        MANUAL_RETRY("Manual recovery requested"), BLOCKED("Android blocked listener startup"),
        RETRY_DEBUG("Retrying: Wireless debugging on"), RETRY_WIFI("Retrying: Wi-Fi connected"),
        AUTO("Dev Mode Tiles recovery enabled"), MANUAL("Manual recovery selected"),
        INSTALL("Install signed Dev Mode Tiles 1.9 or later"), UNBOUND("Dev Mode Tiles connection unavailable"),
        SENT("Sent launcher request to Dev Mode Tiles"), LAUNCHED("Dev Mode Tiles reported launcher success"),
        TIMEOUT("Recovery timed out"), DISCONNECTED("Provider disconnected"),
        CANCELLED("Recovery request cancelled"), VERIFIED("Audio verified after recovery request"),
        DISABLED("Wireless debugging is off"), PAIR("Pair Local ADB in Dev Mode Tiles"),
        PORT("Check Wi-Fi and Wireless debugging"), BUSY("Dev Mode busy · another operation in progress"),
        PAUSED("Paused for banking"), RESUME("Dev Mode released the banking pause"),
        RETRY_RESTORE("Checking access after Restore"),
        BRIDGE_READY("Dev Mode confirmed local access"), RETRY_BUSY("Retrying after Dev Mode was busy"),
        LOCAL_TIMEOUT("Local ADB timed out"), REJECTED("Callbook identity rejected"),
        FAILED("Verify Local ADB pairing in Dev Mode Tiles"),
        WIFI_UP("Wi-Fi connected"), WIFI_DOWN("Wi-Fi disconnected"), WIFI_UNKNOWN("Wi-Fi status unavailable"),
        CELL("Mobile data active"), WIFI("Wi-Fi active"), OTHER("Other network active"),
        NONE("No active network"), UNKNOWN("Active network unknown"),
        DEV_ON("Developer options on"), DEV_OFF("Developer options off"), DEV_UNKNOWN("Developer options status unavailable"),
        DEBUG_ON("Wireless debugging on"), DEBUG_OFF("Wireless debugging off"),
        DEBUG_UNKNOWN("Wireless debugging status unavailable"),
        USB_ON("USB debugging on"), USB_OFF("USB debugging off"), USB_UNKNOWN("USB debugging status unavailable"),
        ENGINE_NEW("New audio process connected"), PARENT_NEW("New supervisor detected"),
        PARENT_OK("Supervisor connected"), BINDER_LOST("Audio process connection died"),
        CONDITION_LOST("Recovery skipped because connectivity changed"),
        RETRY_MOBILE("Mobile route changed, checking authorized recovery"),
        LOCAL_ON("Dev Mode confirmed local recovery access"),
        LOCAL_OFF("Local recovery no longer confirmed"),
        MOBILE_SENT("Recovery requested on mobile data"),
        MOBILE_READY("Audio verified on mobile data"),
        MOBILE_WAIT("Waiting for recovery access on mobile data"),
        MOBILE_CHANGED("Route changed during mobile recovery"),
        LOCAL_RETRY("Local recovery became available"),
        TEST_START("Independence check started"), TEST_END("Independence check ended"),
        TEST_GAP("Recording readiness interrupted"), TEST_OK("Recording ready at checkpoint"),
        TEST_UNKNOWN("Recording readiness unconfirmed");
        final String label;
        Event(String text){label=text;}
    }

    static Event loss(boolean online,boolean connected){
        if(connected)return Event.INTERRUPTED;
        return online?Event.ENGINE_STOPPED:Event.OFFLINE;
    }
    static Event route(boolean wifi,boolean mobile){
        return wifi?Event.WIFI:mobile?Event.CELL:Event.OTHER;
    }
    static Event usb(String value){
        return "1".equals(value)?Event.USB_ON:"0".equals(value)?Event.USB_OFF:Event.USB_UNKNOWN;
    }
    static boolean wifiCandidate(Event[] states){
        return (states.length<5||states[4]!=Event.DEV_OFF)&&states.length>=3&&states[0]!=Event.WIFI_DOWN&&states[2]!=Event.DEBUG_OFF
            &&(states[0]==Event.WIFI_UP||states[1]==Event.WIFI);
    }
    static Event developer(String value){
        return "1".equals(value)?Event.DEV_ON:"0".equals(value)?Event.DEV_OFF:Event.DEV_UNKNOWN;
    }
    static String obstacle(Event[] states){
        if(states.length>=5&&states[4]==Event.DEV_OFF)return "Developer options off";
        if(states.length>=3&&states[2]==Event.DEBUG_OFF)return "Wireless debugging off";
        if(states.length>0&&states[0]==Event.WIFI_DOWN)return "Waiting for trusted Wi-Fi";
        if(!wifiCandidate(states))return "Wi-Fi status unconfirmed";
        if(states[2]!=Event.DEBUG_ON)return "Wireless debugging unconfirmed";
        return "";
    }
    static String recovery(boolean auto,boolean provider,boolean supervisor,Event[] states){
        if(!supervisor)return "Recovery limited · supervisor unavailable";
        if(!auto)return "Supervisor connected · manual recovery";
        if(!provider)return "Recovery limited · Dev Mode unavailable";
        String reason=obstacle(states);
        if(!reason.isEmpty())return "Recovery limited · "+reason;
        return "Automatic recovery configured · access checked on demand";
    }
    static int engine(boolean responding,boolean confirmedLoss){
        return responding?1:confirmedLoss?2:0;
    }
    static Event debug(String value){
        return "1".equals(value)?Event.DEBUG_ON:"0".equals(value)?Event.DEBUG_OFF:Event.DEBUG_UNKNOWN;
    }
    static String add(String previous,long when,Event event,long duration){
        String entry=when+" "+event.name()+" "+duration;
        if(previous.isEmpty())return entry;
        int end=-1;
        for(int i=1;i<LIMIT;i++){
            end=previous.indexOf('\n',end+1);
            if(end<0)return entry+"\n"+previous;
        }
        return entry+"\n"+previous.substring(0,end);
    }
    static String duration(long millis){
        long seconds=Math.max(0,millis)/1000;
        if(millis>0&&millis<1000)return "<1s";
        return (seconds/3600)+"h "+((seconds/60)%60)+"m "+(seconds%60)+"s";
    }
    static String retryLabel(long millis){
        long seconds=Math.max(1,(millis+999)/1000);
        if(seconds<60)return seconds+"s";
        long mins=(seconds+59)/60;
        return mins+" min";
    }
    static long elapsed(long started,long now,long tick,long current,boolean sameBoot){
        if(sameBoot&&tick>=0&&current>=tick)return current-tick;
        return Math.max(0,now-started);
    }
    static String render(String encoded,int limit){
        SimpleDateFormat time=new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.ROOT);
        StringBuilder result=new StringBuilder();
        int count=0;
        for(String line:encoded.split("\n")){
            if(count>=Math.min(LIMIT,limit))break;
            String[] parts=line.split(" ",-1);
            if(parts.length!=3)continue;
            try{
                long when=Long.parseLong(parts[0]),ms=Long.parseLong(parts[2]);
                Event event=Event.valueOf(parts[1]);
                if(when<=0||ms<0)continue;
                if(count++>0)result.append('\n');
                result.append(time.format(new Date(when))).append("  ·  ").append(event.label);
                if(event==Event.RESTORED||event==Event.CLOSED)result.append(" (gap ").append(duration(ms)).append(')');
            }catch(IllegalArgumentException badRecord){ /* Never echo unknown or legacy text. */ }
        }
        return result.length()==0?"No events yet":result.toString();
    }
    static String report(String encoded,boolean armed,boolean online,boolean automatic,int recoveries,long total,long ongoing,Event... network){
        StringBuilder status=new StringBuilder();
        for(Event value:network)if(value!=null)status.append("\n").append(value.label);
        return "Callbook 1.15 · Recorder diagnostics\n"+
            "Monitoring: "+(!armed?"Disarmed":online?"Connected":"Unavailable")+
            "\nRecovery: "+(automatic?"Automatic":"Manual")+
            "\nRecoveries: "+recoveries+
            "\nObserved downtime: "+duration(total+ongoing)+
            (ongoing>0?"\nCurrent interruption: "+duration(ongoing):"")+
            status.toString()+
            "\n\nRecent events (local time, newest first)\n"+render(encoded,LIMIT);
    }
}
