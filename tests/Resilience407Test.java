package br.com.seridoplast.mlogbridge;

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
        System.out.println("Resilience407Test OK");
    }
}
