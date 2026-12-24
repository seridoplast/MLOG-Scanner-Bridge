package br.com.seridoplast.mlogbridge;

/** Delays only. The scanner never queues a second dispatch here. */
final class BridgeRecovery420 {
    private BridgeRecovery420(){}
    static long retry(boolean transport,boolean validating,long launchDelay,long connectionDelay){
        if(!transport)return connectionDelay;
        return validating?1000L:launchDelay;
    }
    static long probeInterval(int missed){return missed==1?1500L:4000L;}
    static boolean recheck(boolean enabled,boolean pairing,boolean local,boolean connected){
        return enabled && !pairing && !local && connected;
    }
}
