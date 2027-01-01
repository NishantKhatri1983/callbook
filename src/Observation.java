package local.teamsnote;

import android.content.*;
import android.os.*;
import local.teamsnote.Diagnostics.Event;

/** Passive, bounded test. No settings writes, audio access or extra network probes. */
final class Observation {
    static final long WINDOW=300_000;
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static Runnable end;
    private static volatile boolean observing;
    private static volatile boolean awaiting;
    private static volatile long changed;
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("observation",0);}
    static boolean active(Context c){return prefs(c).contains("start");}
    static synchronized void start(Context c){
        clear(c);
        SharedPreferences p=prefs(c);
        p.edit().putLong("start",SystemClock.elapsedRealtime()).putInt("boot",Health.boot(c))
            .putString("log",Diagnostics.add("",System.currentTimeMillis(),Event.TEST_START,0)).apply();
        observing=true;
        Watch w=Watch.self;
        if(w!=null){
            for(Event e:w.networkStatus())if(e!=null)note(c,System.currentTimeMillis(),e,0);
            note(c,System.currentTimeMillis(),(w.features&Engine.SUPERVISED)!=0?Event.PARENT_OK:Event.SUPERVISOR,0);
        }
        checkpoint(c);
        schedule(c,WINDOW);
    }
    private static void schedule(Context c,long delay){
        Context app=c.getApplicationContext();
        if(end!=null)main.removeCallbacks(end);
        end=()->stop(app);
        main.postDelayed(end,delay);
    }
    static synchronized void resume(Context c){
        if(!active(c)||observing)return;
        observing=true;
        long left=remaining(c);
        if(left<=0){finish(c,false);return;}
        note(c,System.currentTimeMillis(),Event.TEST_UNKNOWN,0);
        schedule(c,left);
    }
    static long remaining(Context c){
        SharedPreferences p=prefs(c);
        if(!active(c)||p.getInt("boot",-1)!=Health.boot(c))return 0;
        long age=SystemClock.elapsedRealtime()-p.getLong("start",0);
        return age<0?0:Math.max(0,WINDOW-age);
    }
    private static void checkpoint(Context c){
        Watch w=Watch.self;
        String state=Health.state(c);
        Event event=state.equals("Armed")||state.equals("Recording")?Event.TEST_OK:
            Health.engine(w)==2?Event.TEST_GAP:Event.TEST_UNKNOWN;
        append(c,System.currentTimeMillis(),event,0);
    }
    private static void append(Context c,long when,Event event,long ms){
        SharedPreferences p=prefs(c);
        p.edit().putString("log",Diagnostics.add(p.getString("log",""),when,event,ms)).apply();
    }
    static synchronized void note(Context c,long when,Event event,long ms){
        if(!observing)return;
        if(remaining(c)<=0){finish(c,false);return;}
        append(c,when,event,ms);
        switch(event){
            case DEV_OFF:case DEV_ON:case DEBUG_OFF:case DEBUG_ON:case USB_OFF:case USB_ON:case WIFI_DOWN:case WIFI_UP:
            case CELL:case WIFI:case NONE:case OTHER:case READY:
                changed=SystemClock.uptimeMillis();awaiting=true;break;
            default:break;
        }
    }
    // Use a fresh packet after a transition rather than trusting cached Armed state.
    static void packet(Context c){
        if(!awaiting||SystemClock.uptimeMillis()-changed<1000)return;
        synchronized(Observation.class){
            if(!observing||!awaiting||SystemClock.uptimeMillis()-changed<1000)return;
            awaiting=false;
            if(remaining(c)<=0){finish(c,false);return;}
            checkpoint(c);
        }
    }
    static synchronized void stop(Context c){if(active(c))finish(c,true);}
    private static void finish(Context c,boolean current){
        if(end!=null)main.removeCallbacks(end);
        end=null;observing=false;
        if(current&&!awaiting)checkpoint(c);
        else append(c,System.currentTimeMillis(),Event.TEST_UNKNOWN,0);
        awaiting=false;
        append(c,System.currentTimeMillis(),Event.TEST_END,0);
        prefs(c).edit().remove("start").apply();
    }
    static synchronized void clear(Context c){
        if(end!=null)main.removeCallbacks(end);
        end=null;observing=false;awaiting=false;
        prefs(c).edit().clear().apply();
    }
    static synchronized String summary(Context c){
        resume(c);
        if(active(c)&&remaining(c)==0)finish(c,false);
        String log=prefs(c).getString("log","");
        if(log.isEmpty())return "No independence check yet";
        return (active(c)?"Checking · "+Diagnostics.retryLabel(remaining(c))+" remaining":"Last independence check")
            +"\n"+Diagnostics.render(log,Diagnostics.LIMIT);
    }
}
