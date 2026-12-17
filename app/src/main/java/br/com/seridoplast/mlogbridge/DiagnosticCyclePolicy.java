package br.com.seridoplast.mlogbridge;

import java.util.HashSet;
import java.util.Set;

/** Group cascaded failures in a short window, but a fresh loss of a source
 * that recovered is always a new episode (even if it flaps quickly). */
final class DiagnosticCyclePolicy {
    enum Action { START, CORRELATE, ROTATE }
    private static final long CORRELATION_MS=15_000L;
    private final Set<String> affected=new HashSet<>();
    private long opened=-1;
    Action loss(String source,long now){
        if(opened<0){open(source,now);return Action.START;}
        if(now-opened<CORRELATION_MS&&!affected.contains(source)){
            affected.add(source);return Action.CORRELATE;
        }
        open(source,now);return Action.ROTATE;
    }
    private void open(String source,long now){opened=now;affected.clear();affected.add(source);}
    void reset(){opened=-1;affected.clear();}
}
