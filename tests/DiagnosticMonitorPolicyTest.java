package br.com.seridoplast.mlogbridge;

public final class DiagnosticMonitorPolicyTest {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        DiagnosticTriggerPolicy trigger=new DiagnosticTriggerPolicy();
        check(trigger.observe("ADB",true,false)==DiagnosticTriggerPolicy.Change.NONE,"initial setup is not loss");
        check(trigger.observe("ADB",true,true)==DiagnosticTriggerPolicy.Change.NONE,"establish baseline");
        check(trigger.observe("ADB",true,false)==DiagnosticTriggerPolicy.Change.LOSS,"first real loss");
        check(trigger.observe("ADB",true,false)==DiagnosticTriggerPolicy.Change.NONE,"repeated failures not new incident");
        check(trigger.observe("ADB",true,true)==DiagnosticTriggerPolicy.Change.RECOVERY,"recovery");
        check(trigger.observe("ADB",true,false)==DiagnosticTriggerPolicy.Change.LOSS,"second loss after recovery");
        check(trigger.observe("ADB",false,false)==DiagnosticTriggerPolicy.Change.NONE,"disabled Zebra/ADB not loss");
        check(trigger.observe("ADB",true,false)==DiagnosticTriggerPolicy.Change.NONE,"re-enabled must establish baseline");
        check(trigger.observe("Central",true,true)==DiagnosticTriggerPolicy.Change.NONE,"separate source");
        check(trigger.observe("Central",true,false)==DiagnosticTriggerPolicy.Change.LOSS,"Central outage");
        trigger.reset();
        check(trigger.observe("Central",true,false)==DiagnosticTriggerPolicy.Change.NONE,"reset baseline");
        DiagnosticCyclePolicy cycle=new DiagnosticCyclePolicy();
        check(cycle.loss("WiFi",0)==DiagnosticCyclePolicy.Action.START,"first incident");
        check(cycle.loss("Central",1_000)==DiagnosticCyclePolicy.Action.CORRELATE,"cascaded failure");
        check(cycle.loss("WiFi",3_000)==DiagnosticCyclePolicy.Action.ROTATE,"new same-source outage after recovery");
        check(cycle.loss("ADB",3_500)==DiagnosticCyclePolicy.Action.CORRELATE,"same episode cascade");
        check(cycle.loss("Central",20_000)==DiagnosticCyclePolicy.Action.ROTATE,"distinct later outage");
        cycle.reset();
        check(cycle.loss("Central",20_001)==DiagnosticCyclePolicy.Action.START,"re-arm");
        DiagnosticRing ring=new DiagnosticRing(12);
        ring.add("first");ring.add("next");
        check(ring.snapshot().equals("first\nnext\n"),"ordered history");
        ring.add("latest");
        check(ring.snapshot().equals("next\nlatest\n"),"evict oldest retain latest");
        ring.add("0123456789xxxxxxxx");
        check(ring.snapshot().equals("0123456789x\n"),"oversize bounded");
        ring.clear();check(ring.snapshot().isEmpty(),"clear");
        System.out.println("DiagnosticMonitorPolicyTest OK");
    }
}
