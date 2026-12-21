package br.com.seridoplast.mlogbridge;

/** Independent, opt-in routing. An ambiguous dispatch must never be replayed via ADB. */
final class AccessibilityDirectPolicy {
    static final int ENTER = 0, UNSUPPORTED = -1;
    private AccessibilityDirectPolicy(){}
    static boolean active(int sdk, boolean selected, boolean zebra, boolean broadcast){
        return sdk>=33 && selected && !zebra && broadcast;
    }
    // Read authorization and productivity classification are independent.
    // Test, consultation and activity-selection scans are useful even when
    // they must NOT generate note/item events in the ranking.
    static boolean screenAllowed(String screen,boolean blocked){
        if(blocked || screen==null)return false;
        switch(screen){
            case "teste_bipe": case "consulta": case "atividades":
            case "notas": case "pedidos": case "separacao":
            case "conferencia_venda": case "conferencia_produto":
            case "conferencia_inicio": case "conferencia_entrada_produto":
                return true;
            default:return false;
        }
    }
    // Android InputType masks/classes. Refuse password and non-text/number fields.
    static boolean editorTypeAllowed(int type){
        int cls=type & 0xf, variation=type & 0xff0;
        if(cls==1)return variation!=0x80 && variation!=0x90 && variation!=0xe0;
        if(cls==2)return variation!=0x10;
        return false;
    }
    // Explicit alternative to Enter; never send both. Avoid NEXT/PREVIOUS/navigation.
    static int confirmation(boolean editorAction,int options,int customAction){
        if(!editorAction)return ENTER;
        if(customAction!=0)return UNSUPPORTED;
        int action=options & 0xff;
        return action==2 || action==3 || action==4 || action==6 ? action : UNSUPPORTED;
    }
    interface Delivery {
        void commit(String code);
        void confirm(int action);
    }
    static boolean dispatch(String code,int action,Delivery delivery){
        if(code==null || code.isEmpty() || action<0 || delivery==null)return false;
        try{
            delivery.commit(code);
            delivery.confirm(action);
            return true;
        }catch(RuntimeException error){
            // Commit/Enter may already be in flight: no retry, no alternate route.
            return false;
        }
    }
}
