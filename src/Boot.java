package local.teamsnote;
import android.content.*;
public class Boot extends BroadcastReceiver {
    public void onReceive(Context c,Intent i){
        if(!Watch.prefs(c).getBoolean("requested",false))return;
        if(Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())){
            try{c.startForegroundService(new Intent(c,Watch.class).setAction("arm"));}
            catch(RuntimeException ex){Watch.notice(c,null,"Callbook updated","Open Callbook to resume monitoring.");}
        }else if(Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()))
            Watch.notice(c,null,"Callbook needs audio access","Open Callbook to reconnect after restarting.");
    }
}
