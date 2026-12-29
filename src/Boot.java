package local.teamsnote;
import local.teamsnote.Diagnostics.Event;
import android.content.*;
public class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction()))Recovery.restore(c);
        else if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())&&Recovery.requested(c)){
            HealthJob.schedule(c);
            if(Watch.self==null){
                Health.lost(c,System.currentTimeMillis(),Event.BOOT);
                if(AudioRecovery.enabled(c))Recovery.restore(c);
                else Recovery.alert(c,"Callbook needs audio access","Open Callbook to reconnect after restarting.");
            }
        }
    }
}
