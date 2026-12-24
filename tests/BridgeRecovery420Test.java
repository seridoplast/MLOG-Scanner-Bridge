package br.com.seridoplast.mlogbridge;
public final class BridgeRecovery420Test {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        for(int flags=0;flags<16;flags++){
            check(BridgeRecovery420.recheck((flags&1)!=0,(flags&2)!=0,(flags&4)!=0,(flags&8)!=0)==(flags==9));
        }
        check(BridgeRecovery420.retry(true,true,30000,8000)==1000);
        check(BridgeRecovery420.retry(true,false,30000,8000)==30000);
        check(BridgeRecovery420.retry(false,true,30000,8000)==8000);
        check(BridgeRecovery420.retry(false,false,30000,750)==750);
        check(BridgeRecovery420.probeInterval(1)<BridgeRecovery420.probeInterval(0));
        System.out.println("BridgeRecovery420Test OK");
    }
}
