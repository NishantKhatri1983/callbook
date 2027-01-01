package local.teamsnote;
import local.teamsnote.Diagnostics.Event;

import android.app.job.*;
import android.content.*;

/** A separate, network-free system job. Android may batch or defer it while asleep. */
public class HealthJob extends JobService {
    static final int ID=702;
    static boolean pending(Context c){
        return c.getSystemService(JobScheduler.class).getPendingJob(ID)!=null;
    }
    static void schedule(Context c){
        JobInfo existing=c.getSystemService(JobScheduler.class).getPendingJob(ID);
        if(existing!=null&&existing.isPersisted())return;
        JobInfo job=new JobInfo.Builder(ID,new ComponentName(c,HealthJob.class))
            .setPeriodic(15*60_000L).setPersisted(true).build();
        try{
            if(c.getSystemService(JobScheduler.class).schedule(job)==JobScheduler.RESULT_SUCCESS)return;
        }catch(IllegalStateException ignored){}
        Health.event(c,System.currentTimeMillis(),Event.SCHEDULE);
    }
    static void cancel(Context c){c.getSystemService(JobScheduler.class).cancel(ID);}
    static void check(Context c,boolean scheduled){
        if(!Watch.prefs(c).getBoolean("requested",false)){cancel(c);return;}
        if(!Recovery.requested(c))return;
        if(scheduled)Health.data(c).edit().putLong("job",System.currentTimeMillis()).apply();
        if(!scheduled)Health.event(c,Event.CHECK);
        MobileAccess.check(c);
        Watch w=Watch.self;
        if(w!=null&&AudioRecovery.paused()&&w.allowed())return;
        if(scheduled&&(w==null||Health.stale(w)||!w.online||!Health.connected()))
            Health.event(c,Event.WATCHDOG);
        if(w==null){
            if(!Health.connected()){
                Health.lost(c,System.currentTimeMillis(),Event.MISSING);
                if(AudioRecovery.enabled(c)){
                    AudioRecovery.defer(c,!scheduled);
                    Recovery.restore(c);
                }else Recovery.alert(c,"Callbook is offline","Open Callbook to restore phone audio access.");
            }else Recovery.restore(c);
            return;
        }
        if(!w.running)return;
        if(!w.allowed()){w.off(Event.NOTIF_OFF);return;}
        if(Health.stale(w)){
            Health.lost(c,System.currentTimeMillis(),Event.STALL);
            w.resetSocket();
            Recovery.alert(c,"Checking audio access","The recorder stopped responding. Callbook is reconnecting.");
        }else if(!w.online||!Health.connected()){
            AudioRecovery.request(c,!scheduled);
            synchronized(Link.life){Link.life.notifyAll();}
            if(w.warned&&!AudioRecovery.restoring())Recovery.alert(c,"Callbook cannot detect calls",
                AudioRecovery.detail(c)+". Tap Retry recovery or open Callbook.",AudioRecovery.enabled(c));
        }else if((w.supported&w.mask())!=w.mask()){
            Recovery.alert(c,"Check calling apps","Some selected apps are inaccessible. Check your recorder settings.");
        }else if((w.features&Engine.SUPERVISED)==0){
            Recovery.alert(c,"Audio recovery unavailable","The listener is running. Start a fresh phone audio session to restore automatic recovery.");
        }
    }
    public boolean onStartJob(JobParameters params){
        check(this,true);
        return false;
    }
    public boolean onStopJob(JobParameters params){return false;}
}
