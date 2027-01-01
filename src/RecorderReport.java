package local.teamsnote;

import android.app.*;
import android.app.job.JobScheduler;
import android.content.*;
import android.os.*;
import org.json.*;
import local.teamsnote.Diagnostics.Event;

/** Strict allowlist shared by both transports. No paths, Android logs, arbitrary strings or call content. */
final class RecorderReport {
    static JSONArray events(String input,int limit) throws JSONException {
        JSONArray out=new JSONArray();
        for(String row:input.split("\n")){
            if(out.length()>=limit)break;
            String[] a=row.split(" ");
            if(a.length!=3)continue;
            try{
                long time=Long.parseLong(a[0]),duration=Long.parseLong(a[2]);
                Event e=Event.valueOf(a[1]);
                if(time<=0||duration<0)continue;
                JSONObject entry=new JSONObject().put("atMs",time).put("code",e.name()).put("message",e.label);
                if(e==Event.RESTORED||e==Event.CLOSED)entry.put("durationMs",duration);
                out.put(entry);
            }catch(IllegalArgumentException invalid){/* Drop unknown and pre-structured log lines. */}
        }
        return out;
    }
    static String label(String text){
        for(Event e:Event.values())if(e.label.equals(text))return e.name();
        return "UNKNOWN";
    }
    static String json(Context c,String view) throws Exception {
        if(!("status".equals(view)||"logs".equals(view)||"diagnostics".equals(view)))throw new IllegalArgumentException();
        SharedPreferences h=Health.data(c),p=Watch.prefs(c);
        JSONObject j=new JSONObject().put("schema",1).put("generatedMs",System.currentTimeMillis())
            .put("version",c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName)
            .put("sdk",Build.VERSION.SDK_INT);
        if(!view.equals("logs")){
            Watch w=Watch.self;
            int engine=Health.engine(w);
            String state=Health.state(c);
            Event[] net=w==null?new Event[0]:w.networkStatus();
            JSONObject network=new JSONObject();
            String[] keys={"wifi","route","wirelessDebugging","usbDebugging","developerOptions"};
            for(int i=0;i<keys.length;i++)network.put(keys[i],i<net.length&&net[i]!=null?net[i].name():"UNKNOWN");
            ComponentName provider=AudioRecovery.provider(c);
            boolean launcher=provider!=null&&c.getPackageManager().getLaunchIntentForPackage(provider.getPackageName())!=null;
            boolean live=engine==1;
            long now=SystemClock.elapsedRealtime();
            AccessState access=MobileAccess.status();
            boolean eligible=w!=null&&w.running&&provider!=null&&AudioRecovery.enabled(c)&&!AudioRecovery.paused()
                &&p.getBoolean("requested",false);
            boolean local=eligible&&access.local(net,now);
            j.put("requested",p.getBoolean("requested",false)).put("state",state)
             .put("ready",live&&(state.equals("Armed")||state.equals("Recording")))
             .put("bankingPaused",AudioRecovery.paused()).put("restoring",AudioRecovery.restoring())
             .put("saving",Watch.saving.get()>0)
             .put("restoreToReadyMs",h.contains("restoreToReadyMs")?h.getLong("restoreToReadyMs",0):JSONObject.NULL)
             .put("bridgeToReadyMs",h.contains("bridgeToReadyMs")?h.getLong("bridgeToReadyMs",0):JSONObject.NULL)
             .put("engine",new String[]{"unknown","running","stopped"}[engine])
             .put("mode",Health.mode(w)).put("supervisor",Health.supervisor(w))
             .put("enginePid",live?w.enginePid:0).put("supervisorPid",live?w.parentPid:0)
             .put("engineAgeMs",live&&w.engineBirth>0?Math.max(0,now-w.engineBirth):JSONObject.NULL)
             .put("listener",w!=null&&w.running).put("listenerAgeMs",w==null?0:now-w.since)
             .put("lastPacketMs",w==null?0:w.lastResponse).put("stale",Health.stale(w))
             .put("connections",w==null?0:w.connections).put("idlePackets",w==null?0:w.idlePackets)
             .put("automatic",AudioRecovery.enabled(c)).put("providerPresent",provider!=null).put("providerLauncher",launcher)
             .put("recovery",Health.support(c,w)).put("lastResult",label(h.getString("providerStatus","")))
             .put("retryInMs",live?0:AudioRecovery.retryInMs()).put("network",network)
             .put("routeObstacle",local?"":Diagnostics.obstacle(net)).put("sharing",HealthSignal.enabled(c))
             .put("recoveryTransport",eligible?access.transport(net,now):"UNAVAILABLE")
             .put("mobileRecoveryAvailable",local)
             .put("accessCheckAgeMs",eligible&&access.fresh(now)?now-access.checked:JSONObject.NULL)
             .put("mobileSessionRemainingMs",JSONObject.NULL)
             .put("mobileRecoveryAttempts",h.getInt("mobileAttempts",0))
             .put("mobileRecoverySuccesses",h.getInt("mobileSuccesses",0))
             .put("lastMobileRecoveryMs",h.contains("mobileDuration")?h.getLong("mobileDuration",0):JSONObject.NULL)
             .put("lastMobileRecoveryFailure",h.contains("mobileFailure")?label(h.getString("mobileFailure","")):JSONObject.NULL)
             .put("privateApi",PrivateApi.status(c)).put("readerResult",PrivateApi.lastAttempt).put("lastRemoteReadMs",PrivateApi.lastRead)
             .put("monitorJob",HealthJob.pending(c)).put("lastJobMs",h.getLong("job",0))
             .put("lastLossMs",h.getLong("lastLoss",0)).put("lossReason",label(h.getString("reason","")))
             .put("currentGapMs",Health.ongoing(c)).put("closedGapsMs",h.getLong("total",0))
             .put("recoveries",h.getInt("recoveries",0)).put("checkRemainingMs",Observation.remaining(c))
             .put("teamsEnabled",p.getBoolean("teams",true)).put("whatsappEnabled",p.getBoolean("wa",true))
             .put("micEnabled",p.getBoolean("mic",true)).put("liveEnabled",p.getBoolean("live",false))
             .put("selectedMask",w==null?0:w.mask()).put("availableMask",live?w.supported:0)
             .put("jobsBusy",Jobs.busy).put("jobsScheduled",c.getSystemService(JobScheduler.class).getPendingJob(Jobs.ID)!=null)
             .put("storageWarning",!Store.trouble.isEmpty()).put("freeMiB",c.getFilesDir().getUsableSpace()/1048576)
             .put("battery",Health.battery(c)).put("batteryExempt",c.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(c.getPackageName()))
             .put("notifications",c.getSystemService(NotificationManager.class).areNotificationsEnabled())
             .put("appAgeMs",now-android.os.Process.getStartElapsedRealtime())
             .put("appCpuMs",android.os.Process.getElapsedCpuTime());
            if(view.equals("diagnostics")){
                j.put("appPssKiB",Debug.getPss());
                JSONArray exits=new JSONArray();
                try{
                    for(ApplicationExitInfo e:c.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null,0,8))
                        if(c.getPackageName().equals(e.getProcessName()))exits.put(new JSONObject().put("atMs",e.getTimestamp())
                            .put("reason",e.getReason()).put("status",e.getStatus()).put("pssKiB",e.getPss()));
                }catch(RuntimeException ignored){}
                j.put("processExits",exits);
            }
        }
        if(!view.equals("status")){
            j.put("events",events(h.getString("timeline",""),Diagnostics.LIMIT));
            j.put("independence",events(c.getSharedPreferences("observation",0).getString("log",""),Diagnostics.LIMIT));
        }
        return j.toString();
    }
}
