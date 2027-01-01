package local.teamsnote;

import android.app.*;
import android.content.*;
import android.os.*;
import android.service.quicksettings.*;

public class RecorderTile extends TileService {
    private final Handler main=new Handler(Looper.getMainLooper());
    private String shown;
    private final Runnable refresh=new Runnable(){
        public void run(){
            Tile tile=getQsTile();
            if(tile==null)return;
            String state=Health.heading(RecorderTile.this);
            if(!state.equals(shown)){
                shown=state;
                tile.setLabel("Callbook");
                tile.setSubtitle(state);
                tile.setContentDescription("Callbook, "+state);
                tile.setState(active(state)?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
                tile.updateTile();
            }
            main.postDelayed(this,2000);
        }
    };
    static boolean active(String s){return "Armed".equals(s)||s.startsWith("Armed · ")||"Recording".equals(s);}
    public void onStartListening(){
        super.onStartListening();
        MobileAccess.check(this);
        shown=null;
        main.removeCallbacks(refresh);
        refresh.run();
    }
    public void onStopListening(){main.removeCallbacks(refresh);super.onStopListening();}
    public void onDestroy(){main.removeCallbacks(refresh);super.onDestroy();}
    public void onClick(){
        Intent i=new Intent(this,Home.class).setAction("health").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,702,i,PendingIntent.FLAG_IMMUTABLE));
        else startActivityAndCollapse(i);
    }
}
