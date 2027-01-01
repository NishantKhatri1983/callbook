package local.teamsnote;

import local.teamsnote.Diagnostics.Event;

/** A recent provider observation, never an authorization token or a session deadline. */
final class AccessState {
    static final int UNKNOWN=-1,BLOCKED=0,PAUSED=1,DISABLED=2,NEED_WIFI=3,CHECK=4,RECENT=5,REVIEW=6,BUSY=7;
    static final long TTL=75_000;
    static final AccessState EMPTY=new AccessState(UNKNOWN,UNKNOWN,-1);
    final int local,base;
    final long checked;
    AccessState(int local,int base,long checked){
        this.local=local;this.base=base;this.checked=checked;
    }
    static boolean valid(int code,int version,int value,boolean payload){
        return version==1&&!payload&&value>=0&&((code==504&&value<=1)||(code==502&&value<=BUSY));
    }
    static boolean cellular(Event[] net){
        return net.length>=2&&net[0]==Event.WIFI_DOWN&&net[1]==Event.CELL;
    }
    static boolean switchesOff(Event[] net){
        return (net.length>2&&net[2]==Event.DEBUG_OFF)||(net.length>4&&net[4]==Event.DEV_OFF);
    }
    boolean fresh(long now){return checked>=0&&now>=checked&&now-checked<TTL;}
    boolean granted(long now){
        return fresh(now)&&local==1&&base>=NEED_WIFI&&base<=BUSY;
    }
    boolean local(Event[] net,long now){return granted(now)&&!switchesOff(net);}
    String transport(Event[] net,long now){
        if(switchesOff(net))return "UNAVAILABLE";
        if(local(net,now))return "LOCAL_SESSION";
        if(fresh(now)&&(base==BLOCKED||base==PAUSED||base==DISABLED))return "UNAVAILABLE";
        if(Diagnostics.wifiCandidate(net))return fresh(now)&&base==RECENT?"WIFI_VERIFIED":"WIFI_UNVERIFIED";
        return fresh(now)&&local==0?"UNAVAILABLE":"UNKNOWN";
    }
    String description(Event[] net,long now){
        if(switchesOff(net))return "Recovery limited · "+Diagnostics.obstacle(net);
        if(local(net,now))return cellular(net)?"Mobile recovery available · local session":"Local session · mobile recovery available";
        if(fresh(now)){
            if(base==BLOCKED)return "Recovery limited · access blocked in Dev Mode";
            if(base==PAUSED)return "Recovery limited · Dev Mode paused";
            if(base==DISABLED)return "Recovery limited · debugging unavailable";
            if(base==RECENT&&Diagnostics.wifiCandidate(net))return "Wi-Fi recovery · recently verified";
            if(base==REVIEW)return "Recovery limited · review session in Dev Mode";
            if(local==0&&cellular(net))return "Recovery limited · no verified local session";
        }
        return "";
    }
    static boolean duplicateRestore(long previous,long now,boolean held){
        return !held&&previous>=0&&now>=previous&&now-previous<2000;
    }
}
