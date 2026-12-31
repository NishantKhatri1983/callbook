package local.teamsnote;

import android.app.*;
import local.teamsnote.Diagnostics.Event;
import android.content.*;
import android.os.*;
import java.text.DateFormat;
import java.util.Date;

/** Local operational metadata only. Never persist heartbeats, audio, call identifiers or exception text. */
final class Health {
    static SharedPreferences data(Context c){return c.getSharedPreferences("health",0);}
    static String time(long ms){
        return ms<=0?"—":DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.MEDIUM).format(new Date(ms));
    }
    static String duration(long ms){return Diagnostics.duration(ms);}
    static synchronized void event(Context c,long when,Event reason){
        SharedPreferences p=data(c);
        p.edit().putString("timeline",Diagnostics.add(p.getString("timeline",""),when,reason,0)).apply();
    }
    static void event(Context c,Event reason){event(c,System.currentTimeMillis(),reason);}
    static int boot(Context c){
        try{return android.provider.Settings.Global.getInt(c.getContentResolver(),"boot_count",-1);}
        catch(RuntimeException unavailable){return -1;}
    }
    static long ongoing(Context c){
        SharedPreferences p=data(c);
        if(!p.contains("down"))return 0;
        int id=p.getInt("downBoot",-1);
        return Diagnostics.elapsed(p.getLong("down",0),System.currentTimeMillis(),
            p.getLong("downTick",-1),SystemClock.elapsedRealtime(),id>=0&&id==boot(c));
    }
    static synchronized void lost(Context c,long when,Event reason){
        SharedPreferences p=data(c);
        if(p.contains("down"))return;
        long tick=SystemClock.elapsedRealtime()-Math.max(0,System.currentTimeMillis()-when);
        p.edit().putLong("down",when).putLong("lastLoss",when).putString("reason",reason.label)
            .putLong("downTick",tick).putInt("downBoot",boot(c))
            .putString("timeline",Diagnostics.add(p.getString("timeline",""),when,reason,0)).apply();
    }
    static synchronized void finishGap(Context c,boolean recovered){
        SharedPreferences p=data(c);
        if(!p.contains("down"))return;
        long gap=ongoing(c);
        p.edit().remove("down").remove("downTick").remove("downBoot").putLong("total",p.getLong("total",0)+gap)
            .putInt("recoveries",p.getInt("recoveries",0)+(recovered?1:0))
            .putString("timeline",Diagnostics.add(p.getString("timeline",""),System.currentTimeMillis(),
                recovered?Event.RESTORED:Event.CLOSED,gap)).apply();
    }
    static synchronized String report(Context c){
        SharedPreferences p=data(c);
        Watch w=Watch.self;
        return Diagnostics.report(p.getString("timeline",""),Watch.prefs(c).getBoolean("requested",false),
            w!=null&&w.running&&w.online&&connected()&&!stale(w),AudioRecovery.enabled(c),
            p.getInt("recoveries",0),p.getLong("total",0),ongoing(c),w==null?new Event[0]:w.networkStatus())
            +"\n\nApp process only (excludes shell audio)\nAge: "+(SystemClock.elapsedRealtime()-android.os.Process.getStartElapsedRealtime())+" ms"
            +"\nCPU since process start: "+android.os.Process.getElapsedCpuTime()+" ms"
            +"\nCurrent PSS: "+Debug.getPss()+" KiB"
            +(w==null?"":"\nListener age: "+(SystemClock.elapsedRealtime()-w.since)+" ms"
                +"\nConnections: "+w.connections+" · Idle packets: "+w.idlePackets)
            +"\nDevice battery: "+battery(c)+" (whole phone, not app drain)";
    }
    private static String battery(Context c){
        try{
            BatteryManager manager=c.getSystemService(BatteryManager.class);
            int level=manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            if(level>=0&&level<=100)return level+"%"+(manager.isCharging()?" charging":"");
        }catch(RuntimeException ignored){}
        return "unavailable";
    }
    static synchronized void clearHistory(Context c){
        data(c).edit().remove("timeline").remove("events").remove("reason").remove("lastLoss")
            .remove("recoveries").remove("total").apply();
    }
    static synchronized void started(Context c,boolean manual){
        SharedPreferences p=data(c);
        long now=System.currentTimeMillis();
        if(!manual&&p.contains("session")&&!p.contains("down")){
            long when=now;
            Event reason=Event.RESTART;
            try{
                for(ApplicationExitInfo exit:c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null,0,4)){
                    if(!c.getPackageName().equals(exit.getProcessName())||exit.getTimestamp()<p.getLong("session",0))continue;
                    when=Math.min(now,exit.getTimestamp());
                    switch(exit.getReason()){
                        case ApplicationExitInfo.REASON_LOW_MEMORY:reason=Event.MEMORY;break;
                        case ApplicationExitInfo.REASON_CRASH:case ApplicationExitInfo.REASON_CRASH_NATIVE:reason=Event.CRASH;break;
                        case ApplicationExitInfo.REASON_ANR:reason=Event.ANR;break;
                        case ApplicationExitInfo.REASON_PACKAGE_UPDATED:reason=Event.UPDATE;break;
                        default:reason=Event.EXIT;
                    }
                    break;
                }
            }catch(RuntimeException unavailable){}
            lost(c,when,reason);
        }
        if(manual)finishGap(c,false);
        p.edit().putLong("session",now).apply();
        event(c,now,manual?Event.ARM:Event.START);
    }
    static void stopped(Context c){stopped(c,Event.STOP);}
    static void stopped(Context c,Event reason){
        finishGap(c,false);
        data(c).edit().remove("session").apply();
        event(c,System.currentTimeMillis(),reason);
    }
    static boolean connected(){
        IBinder b=Link.recorder;
        return b!=null&&b.isBinderAlive();
    }
    static final int STALE_EVENT_MS=42_000, STALE_LEGACY_MS=9_000;
    static long staleMs(Watch w){
        if(Watch.current!=null)return STALE_LEGACY_MS;
        return w!=null&&(w.features&Engine.MODERN)!=0&&(w.features&Engine.EVENTS)!=0?STALE_EVENT_MS:STALE_LEGACY_MS;
    }
    static boolean stale(Watch w){
        return w!=null&&w.running&&w.online&&SystemClock.uptimeMillis()-Watch.beat>staleMs(w);
    }
    static String state(Context c){
        Watch w=Watch.self;
        if(w==null||!w.running)return Watch.prefs(c).getBoolean("requested",false)?"Offline":"Disarmed";
        if(!w.allowed()||stale(w)||Watch.status.contains("offline")||Watch.status.contains("silenced"))return "Offline";
        if(!w.online||!connected())return Watch.status.startsWith("Checking")?"Checking…":"Recovering";
        if(Watch.current!=null)return "Recording";
        int mask=w.mask();
        if((w.supported&mask)==0)return "Offline";
        return (w.supported&mask)==mask?"Armed":"Limited";
    }
    static String mode(Watch w){
        if(w==null||!w.online)return "Disconnected";
        if((w.features&Engine.MODERN)==0)return "Previous engine";
        return (w.features&Engine.EVENTS)!=0?"Playback events + fallback":"Polling fallback";
    }
    static String supervisor(Watch w){
        if(w==null||!w.online)return "Unconfirmed";
        if((w.features&Engine.MODERN)==0)return "Update audio session";
        return (w.features&Engine.SUPERVISED)!=0?"Connected":"Unavailable";
    }
    static String details(Context c){
        SharedPreferences p=data(c);
        Watch w=Watch.self;
        long now=System.currentTimeMillis();
        int level=c.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean exempt=c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName());
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        NotificationChannel alerts=nm.getNotificationChannel(Watch.DONE);
        boolean canAlert=nm.areNotificationsEnabled()&&alerts!=null&&alerts.getImportance()!=0;
        StringBuilder network=new StringBuilder();
        if(w!=null)for(Event value:w.networkStatus())if(value!=null)network.append("\nCurrent   ").append(value.label);
        return "Listener uptime   "+(w==null?"—":duration(SystemClock.elapsedRealtime()-w.since))+
            "\nLast recovery   "+AudioRecovery.detail(c)+network+
            "\nAudio engine   "+mode(w)+"\nSupervisor   "+supervisor(w)+
            "\nLast response   "+time(w==null?0:w.lastResponse)+
            "\nHealth job   "+(HealthJob.pending(c)?"Scheduled":"Off")+
            "\nLast scheduled check   "+time(p.getLong("job",0))+
            "\nAlerts   "+(canAlert?"Enabled":"Blocked")+
            "\nLast interruption   "+time(p.getLong("lastLoss",0))+
            "\nReason   "+p.getString("reason","—")+
            "\nRecoveries   "+p.getInt("recoveries",0)+
            "\nObserved downtime   "+duration(p.getLong("total",0)+ongoing(c))+
            "\nLast boot (approx.)   "+time(now-SystemClock.elapsedRealtime())+
            "\nPhone battery   "+(level>=0&&level<=100?level+"%":"—")+
            "\nBattery optimization   "+(exempt?"Unrestricted":"Managed by Android");
    }
}
