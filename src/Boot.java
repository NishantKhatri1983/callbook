package local.teamsnote;
import android.content.*;
public class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())&&Watch.prefs(c).getBoolean("requested",false))
            Watch.notice(c,null,"Callbook needs audio access","Open Callbook to reconnect after restarting.");
    }
}
