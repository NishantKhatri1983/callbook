package local.teamsnote;

import local.teamsnote.Diagnostics.Event;

/** Main looper owns transitions. The monitor and the diagnostics reader only read state. */
final class RecoveryPolicy {
    static final String PAUSED="Paused for banking", RESTORING="Restoring audio access";
    private static final long[] BUSY_MS={2000,5000,10000};
    private int busy,failures;
    private volatile boolean paused;
    private volatile long restoringUntil;

    static long delay(int failures){return failures<=1?60000:failures==2?300000:900000;}
    boolean paused(){return paused;}
    boolean restoring(long now){return !paused&&now<restoringUntil;}
    void reset(){busy=failures=0;restoringUntil=0;paused=false;}
    void pause(){reset();paused=true;}
    void restore(long now){reset();restoringUntil=now+30000;}
    long failure(Event event,boolean routeReady,long now){
        if(event==Event.PAUSED){pause();return 0;}
        if(paused)return 0;
        if(event==Event.BUSY&&routeReady&&busy<BUSY_MS.length){
            long wait=BUSY_MS[busy++];
            restoringUntil=now+wait+26000;
            return wait;
        }
        // Only a fresh restore or verified handshake renews the burst budget.
        restoringUntil=0;
        return delay(++failures);
    }
    static int preflight(boolean optIn,boolean active,boolean finalizing,boolean verifiedIdle){
        if(!optIn)return 0;
        if(active)return 2;
        if(finalizing)return 3;
        return verifiedIdle?1:0;
    }
}
