package local.teamsnote;

import android.app.*;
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
    static String duration(long ms){
        long s=Math.max(0,ms)/1000;
        return (s/3600)+"h "+((s/60)%60)+"m "+(s%60)+"s";
    }
    static synchronized void event(Context c,long when,String reason){
        SharedPreferences p=data(c);
        String[] lines=p.getString("events","").split("\n");
        StringBuilder log=new StringBuilder(time(when)).append("  ·  ").append(reason);
        for(int i=0;i<Math.min(11,lines.length);i++)if(!lines[i].isEmpty())log.append('\n').append(lines[i]);
        p.edit().putString("events",log.toString()).apply();
    }
    static synchronized void lost(Context c,long when,String reason){
        SharedPreferences p=data(c);
        if(p.contains("down"))return;
        p.edit().putLong("down",when).putLong("lastLoss",when).putString("reason",reason).apply();
        event(c,when,reason);
    }
    static synchronized void finishGap(Context c,boolean recovered){
        SharedPreferences p=data(c);
        long now=System.currentTimeMillis(),down=p.getLong("down",0);
        if(down==0)return;
        p.edit().remove("down").putLong("total",p.getLong("total",0)+Math.max(0,now-down))
            .putInt("recoveries",p.getInt("recoveries",0)+(recovered?1:0)).apply();
        if(recovered)event(c,now,"Monitoring restored");
    }
    static synchronized void started(Context c,boolean manual){
        SharedPreferences p=data(c);
        long now=System.currentTimeMillis();
        if(!manual&&p.contains("session")&&!p.contains("down")){
            long when=now;
            String reason="Listener restarted";
            try{
                for(ApplicationExitInfo exit:c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null,0,4)){
                    if(!c.getPackageName().equals(exit.getProcessName())||exit.getTimestamp()<p.getLong("session",0))continue;
                    when=Math.min(now,exit.getTimestamp());
                    switch(exit.getReason()){
                        case ApplicationExitInfo.REASON_LOW_MEMORY:reason="Android reclaimed memory";break;
                        case ApplicationExitInfo.REASON_CRASH:case ApplicationExitInfo.REASON_CRASH_NATIVE:reason="App crash";break;
                        case ApplicationExitInfo.REASON_ANR:reason="App unresponsive";break;
                        case ApplicationExitInfo.REASON_PACKAGE_UPDATED:reason="App updated";break;
                        default:reason="Android process exit ("+exit.getReason()+")";
                    }
                    break;
                }
            }catch(RuntimeException unavailable){}
            lost(c,when,reason);
        }
        if(manual)finishGap(c,false);
        p.edit().putLong("session",now).apply();
        event(c,now,manual?"Recorder armed":"Listener started");
    }
    static void stopped(Context c){
        finishGap(c,false);
        data(c).edit().remove("session").apply();
        event(c,System.currentTimeMillis(),"Monitoring stopped");
    }
    static boolean connected(){
        IBinder b=Link.recorder;
        return b!=null&&b.isBinderAlive();
    }
    static boolean stale(Watch w){
        return w!=null&&w.running&&w.online&&SystemClock.uptimeMillis()-Watch.beat>9000;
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
        long now=System.currentTimeMillis(),down=p.getLong("down",now);
        int level=c.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        boolean exempt=c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName());
        NotificationManager nm=c.getSystemService(NotificationManager.class);
        NotificationChannel alerts=nm.getNotificationChannel(Watch.DONE);
        boolean canAlert=nm.areNotificationsEnabled()&&alerts!=null&&alerts.getImportance()!=0;
        return "Listener uptime   "+(w==null?"—":duration(SystemClock.elapsedRealtime()-w.since))+
            "\nRecovery   "+AudioRecovery.detail(c)+
            "\nAudio engine   "+mode(w)+"\nSupervisor   "+supervisor(w)+
            "\nLast response   "+time(w==null?0:w.lastResponse)+
            "\nHealth job   "+(HealthJob.pending(c)?"Scheduled":"Off")+
            "\nLast scheduled check   "+time(p.getLong("job",0))+
            "\nAlerts   "+(canAlert?"Enabled":"Blocked")+
            "\nLast interruption   "+time(p.getLong("lastLoss",0))+
            "\nReason   "+p.getString("reason","—")+
            "\nRecoveries   "+p.getInt("recoveries",0)+
            "\nObserved downtime   "+duration(p.getLong("total",0)+Math.max(0,now-down))+
            "\nLast boot (approx.)   "+time(now-SystemClock.elapsedRealtime())+
            "\nPhone battery   "+(level>=0&&level<=100?level+"%":"—")+
            "\nBattery optimization   "+(exempt?"Unrestricted":"Managed by Android");
    }
}
