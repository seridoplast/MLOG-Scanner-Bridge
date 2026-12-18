package br.com.seridoplast.mlogbridge;

/** A separate restart throttle for the in-device loopback agent; does not
 * restart a healthy ADB transport or alter network authorization. */
final class AgentRecoveryPolicy {
    private int failed;
    private long last=-1;
    synchronized long delay(){return failed<=1?2_000L:failed==2?5_000L:failed==3?10_000L:30_000L;}
    synchronized boolean mayLaunch(long now){return last<0||now-last>=delay();}
    synchronized void launched(long now){last=now;failed=Math.min(4,failed+1);}
    synchronized void healthy(){last=-1;failed=0;}
}
