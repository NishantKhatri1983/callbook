package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

import android.app.*;
import android.content.*;
import java.util.List;

/** Main-thread recovery of previously armed monitoring. Never grants audio access. */
final class Recovery {
    static final int ALERT=3;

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
                    disarm(c);
                    return false;
                }
                // v1.4 did not save the arm time. Only use its most recent exit.
                if(since==0)break;
            }
        }catch(RuntimeException unavailable){return false;}
        return true;
    }
    static void disarm(Context c){
        Watch.prefs(c).edit().putBoolean("requested",false).remove("armedAt").commit();
        AudioRecovery.cancel();
        HealthJob.cancel(c);
        Health.stopped(c);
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
        if(!allowed(c)){disarm(c);return;}
        HealthJob.schedule(c);
        try{
            c.startForegroundService(new Intent(c,Watch.class).setAction("resume"));
        }catch(IllegalStateException|SecurityException denied){
            Health.event(c,Event.BLOCKED);
            alert(c,"Monitoring paused","Open Callbook to resume monitoring.");
        }
    }
    static void alert(Context c,String title,String text){
        Watch.channels(c);
        Notification n=new Notification.Builder(c,Watch.DONE).setSmallIcon(R.drawable.wave)
            .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
            .setContentIntent(Watch.open(c,null)).setAutoCancel(true).setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).build();
        c.getSystemService(NotificationManager.class).notify(ALERT,n);
    }
    static void clear(Context c){c.getSystemService(NotificationManager.class).cancel(ALERT);}
}
