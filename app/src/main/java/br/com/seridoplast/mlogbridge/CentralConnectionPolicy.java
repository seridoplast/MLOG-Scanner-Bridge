package br.com.seridoplast.mlogbridge;
final class CentralConnectionPolicy {
    enum State { NOT_CONFIGURED, WAITING, CONNECTED, DISCONNECTED }
    static State state(boolean configured,long age,boolean failed){
        if(!configured)return State.NOT_CONFIGURED;
        if(failed)return State.DISCONNECTED;
        return age>=0&&age<45_000L?State.CONNECTED:State.WAITING;
    }
}
