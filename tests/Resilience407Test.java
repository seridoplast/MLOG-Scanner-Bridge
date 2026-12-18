package br.com.seridoplast.mlogbridge;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;

public final class Resilience407Test {
    static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception{
        AgentRecoveryPolicy p=new AgentRecoveryPolicy();
        check(p.mayLaunch(0),"immediate first restart");p.launched(0);
        check(!p.mayLaunch(1999)&&p.mayLaunch(2000),"first retry 2s");p.launched(2000);
        check(!p.mayLaunch(6999)&&p.mayLaunch(7000),"second retry 5s");p.launched(7000);
        check(p.mayLaunch(17000),"third retry 10s");p.launched(17000);
        check(!p.mayLaunch(46999)&&p.mayLaunch(47000),"cap 30s");p.healthy();
        check(p.mayLaunch(17001),"healthy clears backoff");
        check(CentralConnectionPolicy.state(true,45001,false)==CentralConnectionPolicy.State.WAITING,"late is not disconnected");
        check(CentralConnectionPolicy.state(true,-1,true)==CentralConnectionPolicy.State.DISCONNECTED,"explicit failure");
        check(CentralConnectionPolicy.state(true,200,false)==CentralConnectionPolicy.State.CONNECTED,"confirmed success");
        check(CentralConnectionPolicy.state(false,200,false)==CentralConnectionPolicy.State.NOT_CONFIGURED,"not configured");
        DiagnosticRing ring=new DiagnosticRing(12);ring.add("áéíóúãõ");
        check(ring.snapshot().getBytes(StandardCharsets.UTF_8).length<=12,"byte limit");
        File dir=Files.createTempDirectory("mlog-critical-test").toFile();
        try{
            DiagnosticJournal j=new DiagnosticJournal(dir,24);
            j.append("first");j.append("second");j.append("third");j.append("fourth");
            String retained=new DiagnosticJournal(dir,24).snapshot();
            check(retained.contains("first")&&retained.contains("fourth"),"rotated journal survives recreation");
            j.append("0123456789ABCDEFGHIJ");j.append("new");
            String recent=j.snapshot();
            check(recent.contains("new")&&!recent.contains("first"),"only latest two chunks");
            for(File f:dir.listFiles())check(f.length()<=24,"file bound");
        }finally{for(File f:dir.listFiles())f.delete();dir.delete();}
        System.out.println("Resilience407Test OK");
    }
}
