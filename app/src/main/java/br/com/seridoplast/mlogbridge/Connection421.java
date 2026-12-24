package br.com.seridoplast.mlogbridge;

/** Cached endpoints belong to one Android boot only. */
final class Connection421 {
    private Connection421(){}
    static boolean reusable(int current,int saved,int port){
        return current>=0 && current==saved && port>0 && port<=65535;
    }
    static boolean mayRecover(boolean active,boolean pairing,boolean agent,boolean transport,boolean wifi){
        return active && !pairing && !agent && !transport && wifi;
    }
}
