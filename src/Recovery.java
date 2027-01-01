package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

import android.app.*;
import android.content.*;
import java.util.List;
import java.util.Locale;

/** Main-thread recovery of previously armed monitoring. Never grants audio access. */
final class Recovery {
    static final int ALERT=3;

    /** Only explicit user force stops (or stopping the Android user) disarm monitoring.
     *  Swiping from Recents / "Close all" reports REASON_USER_REQUESTED with "remove task". */
    static boolean shouldDisarm(int reason,String description){
        if(reason==ApplicationExitInfo.REASON_USER_STOPPED)return true;
        if(reason!=ApplicationExitInfo.REASON_USER_REQUESTED)return false;
        String desc=description==null?"":description.toLowerCase(Locale.ROOT);
        if(desc.contains("remove task")||desc.contains("finished inst")||desc.contains("start instr"))return false;
        return true;
    }

    static boolean requested(Context c){
        SharedPreferences p=Watch.prefs(c);
        if(!p.getBoolean("requested",false))return false;
        long since=p.getLong("armedAt",0);
        try{
            List<ApplicationExitInfo> exits=c.getSystemService(ActivityManager.class)
                .getHistoricalProcessExitReasons(null,0,16);
            for(ApplicationExitInfo e:exits){
                if(!c.getPackageName().equals(e.getProcessName()))continue;
                if(e.getTimestamp()<=since)break;
                int reason=e.getReason();
                if(reason==ApplicationExitInfo.REASON_USER_REQUESTED || reason==ApplicationExitInfo.REASON_USER_STOPPED){
                    if(shouldDisarm(reason,e.getDescription())){
                        disarm(c,Event.FORCE_STOP);
                        alert(c,"Callbook was stopped","Monitoring was turned off after Android force-stopped Callbook. Tap to re-arm.");
                        return false;
                    }
                    if(e.getTimestamp()>p.getLong("lastRemovedTask",0)){
                        p.edit().putLong("lastRemovedTask",e.getTimestamp()).apply();
                        Health.event(c,e.getTimestamp(),Event.REMOVED_TASK);
                    }
                }
                // v1.4 did not save the arm time. Only use its most recent exit.
                if(since==0)break;
            }
        }catch(RuntimeException unavailable){return true;}
        return true;
    }
    static void disarm(Context c){disarm(c,Event.STOP);}
    static void disarm(Context c,Event reason){
        Watch.prefs(c).edit().putBoolean("requested",false).remove("armedAt").commit();
        PrivateApi.stop(Watch.self);
        AudioRecovery.cancel();
        if(HealthSignal.enabled(c))HealthSignal.withdraw(c);
        HealthJob.cancel(c);
        Health.stopped(c,reason);
        clear(c);
    }
    static boolean allowed(Context c){
        NotificationManager m=c.getSystemService(NotificationManager.class);
        NotificationChannel ch=m.getNotificationChannel(Watch.CH);
        SharedPreferences p=Watch.prefs(c);
        return m.areNotificationsEnabled()&&ch!=null&&ch.getImportance()!=0 &&
            (p.getBoolean("teams",true)||p.getBoolean("wa",true));
    }
    static void restore(Context c){
        if(Watch.self!=null||!requested(c))return;
        Watch.channels(c);
        if(!allowed(c)){disarm(c,Event.NOTIF_OFF);return;}
        HealthJob.schedule(c);
        try{
            c.startForegroundService(new Intent(c,Watch.class).setAction("resume"));
        }catch(IllegalStateException|SecurityException denied){
            Health.event(c,Event.BLOCKED);
            alert(c,"Monitoring paused","Open Callbook to resume monitoring.");
        }
    }
    static void alert(Context c,String title,String text){
        alert(c,title,text,false);
    }
    static void alert(Context c,String title,String text,boolean retryAction){
        Watch.channels(c);
        Notification.Builder n=new Notification.Builder(c,Watch.DONE).setSmallIcon(R.drawable.wave)
            .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(Watch.open(c,null)).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE);
        if(retryAction){
            PendingIntent retry=PendingIntent.getService(c,703,
                new Intent(c,Watch.class).setAction("retry"),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            n.addAction(new Notification.Action.Builder(null,"Retry recovery",retry).build());
        }
        c.getSystemService(NotificationManager.class).notify(ALERT,n.build());
    }
    static void clear(Context c){c.getSystemService(NotificationManager.class).cancel(ALERT);}
}
