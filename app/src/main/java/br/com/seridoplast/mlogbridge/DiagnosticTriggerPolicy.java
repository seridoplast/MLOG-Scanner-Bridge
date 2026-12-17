package br.com.seridoplast.mlogbridge;

import java.util.HashMap;
import java.util.Map;

/** A new outage requires a real previous healthy observation. Repeated failures
 * and deliberately disabled modes must not create new incidents. */
final class DiagnosticTriggerPolicy {
    enum Change { NONE, LOSS, RECOVERY }
    private final Map<String,Boolean> states=new HashMap<>();
    Change observe(String source,boolean enabled,boolean healthy){
        if(!enabled){states.remove(source);return Change.NONE;}
        Boolean previous=states.get(source);
        if(previous==null){if(healthy)states.put(source,true);return Change.NONE;}
        if(previous==healthy)return Change.NONE;
        states.put(source,healthy);
        return healthy?Change.RECOVERY:Change.LOSS;
    }
    void reset(){states.clear();}
}
