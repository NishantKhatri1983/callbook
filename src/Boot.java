package local.teamsnote;
import android.content.*;
public class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction()))Recovery.restore(c);
        else if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())&&Watch.self==null&&Recovery.requested(c))
            Recovery.alert(c,"Callbook needs audio access","Open Callbook to reconnect after restarting.");
    }
}
