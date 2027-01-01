package local.teamsnote;

import android.content.Context;
import android.database.ContentObserver;
import android.net.*;
import android.os.*;
import android.provider.Settings;
import java.util.HashSet;
import local.teamsnote.Diagnostics.Event;

/** Passive listeners scoped to one running Watch. Never request a network or change settings. */
final class NetworkHistory {
    private final Context app;
    private final ConnectivityManager manager;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final HashSet<Network> wifi=new HashSet<>();
    private boolean active,watchingWifi,watchingDefault,watchingDebug;
    private Network current;
    private volatile Event connection,route,debug,usb,developer;

    NetworkHistory(Context context){
        app=context.getApplicationContext();
        manager=app.getSystemService(ConnectivityManager.class);
    }
    Event[] snapshot(){return new Event[]{connection,route,debug,usb,developer};}
    private final ConnectivityManager.NetworkCallback wifiCallback=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network n){wifi.add(n);updateWifi();}
        @Override public void onLost(Network n){wifi.remove(n);updateWifi();}
    };
    private final ConnectivityManager.NetworkCallback defaultCallback=new ConnectivityManager.NetworkCallback(){
        @Override public void onAvailable(Network n){current=n;}
        @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities caps){
            if(n.equals(current))updateRoute(caps);
        }
        @Override public void onLost(Network n){
            if(n.equals(current)){current=null;updateRoute(null);}
        }
    };
    private final ContentObserver debugObserver=new ContentObserver(main){
        @Override public void onChange(boolean selfChange){updateDebug();}
    };
    private synchronized Event change(Event previous,Event value){
        if(active&&previous!=value){
            if(previous!=null&&(value==Event.WIFI_UP||value==Event.WIFI_DOWN||previous==Event.CELL))
                AudioRecovery.routeChanged();
            MobileAccess.changed();
            Health.event(app,value);
            if(previous!=null)main.post(Watch::refreshStatus);
        }
        return value;
    }
    private void updateWifi(){
        Event prev=connection;
        connection=change(prev,wifi.isEmpty()?Event.WIFI_DOWN:Event.WIFI_UP);
        if(active&&prev==Event.WIFI_UP&&connection==Event.WIFI_DOWN&&route==Event.CELL)
            AudioRecovery.onConditionChanged(app,Event.RETRY_MOBILE,2500L);
        if(active&&prev==Event.WIFI_DOWN&&connection==Event.WIFI_UP)
            AudioRecovery.onConditionChanged(app,Event.RETRY_WIFI,2_500L);
    }
    private void updateRoute(NetworkCapabilities caps){
        Event prev=route;
        route=change(prev,caps==null?Event.NONE:Diagnostics.route(
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)));
        if(active&&prev!=null&&prev!=Event.CELL&&route==Event.CELL&&connection!=Event.WIFI_UP)
            AudioRecovery.onConditionChanged(app,Event.RETRY_MOBILE,2500L);
        if(active&&prev!=null&&prev!=Event.WIFI&&route==Event.WIFI)
            AudioRecovery.onConditionChanged(app,Event.RETRY_WIFI,2_500L);
    }
    private void updateDebug(){
        Event prev=debug;
        Event value=Event.DEBUG_UNKNOWN;
        try{
            String setting=Settings.Global.getString(app.getContentResolver(),"adb_wifi_enabled");
            value=Diagnostics.debug(setting);
        }catch(RuntimeException inaccessible){}
        debug=change(prev,value);
        Event master=Event.DEV_UNKNOWN;
        try{master=Diagnostics.developer(Settings.Global.getString(app.getContentResolver(),"development_settings_enabled"));}
        catch(RuntimeException inaccessible){}
        Event oldMaster=developer;
        developer=change(oldMaster,master);
        Event wired=Event.USB_UNKNOWN;
        try{wired=Diagnostics.usb(Settings.Global.getString(app.getContentResolver(),"adb_enabled"));}
        catch(RuntimeException inaccessible){}
        usb=change(usb,wired);
        if(active&&prev!=null&&(prev!=Event.DEBUG_ON||oldMaster==Event.DEV_OFF&&developer==Event.DEV_ON)&&debug==Event.DEBUG_ON)
            AudioRecovery.onConditionChanged(app,Event.RETRY_DEBUG,1_200L);
    }
    @SuppressWarnings("deprecation")
    synchronized void start(){
        active=true;
        try{
            NetworkRequest request=new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build();
            manager.registerNetworkCallback(request,wifiCallback,main);
            watchingWifi=true;
            // One initial snapshot, including Wi-Fi when mobile data is the default.
            for(Network n:manager.getAllNetworks()){
                NetworkCapabilities caps=manager.getNetworkCapabilities(n);
                if(caps!=null&&request.canBeSatisfiedBy(caps))wifi.add(n);
            }
            updateWifi();
        }catch(RuntimeException unavailable){connection=change(connection,Event.WIFI_UNKNOWN);}
        try{
            manager.registerDefaultNetworkCallback(defaultCallback,main);
            watchingDefault=true;
            current=manager.getActiveNetwork();
            if(current==null)updateRoute(null);
            else{
                NetworkCapabilities caps=manager.getNetworkCapabilities(current);
                if(caps!=null)updateRoute(caps);
                else route=change(route,Event.UNKNOWN);
            }
        }catch(RuntimeException unavailable){route=change(route,Event.UNKNOWN);}
        try{
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"),false,debugObserver);
            watchingDebug=true;
        }catch(RuntimeException unavailable){}
        try{
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor("adb_enabled"),false,debugObserver);
            watchingDebug=true;
        }catch(RuntimeException unavailable){}
        try{
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor("development_settings_enabled"),false,debugObserver);
            watchingDebug=true;
        }catch(RuntimeException unavailable){}
        updateDebug();
    }
    synchronized void stop(){
        active=false;
        try{if(watchingWifi)manager.unregisterNetworkCallback(wifiCallback);}catch(RuntimeException ignored){}
        try{if(watchingDefault)manager.unregisterNetworkCallback(defaultCallback);}catch(RuntimeException ignored){}
        try{if(watchingDebug)app.getContentResolver().unregisterContentObserver(debugObserver);}catch(RuntimeException ignored){}
    }
}
