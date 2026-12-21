package br.com.seridoplast.mlogbridge;

public final class AccessibilityDirectPolicyTest {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    private static final class Fake implements AccessibilityDirectPolicy.Delivery {
        int commits, confirms; String code; int action; boolean failCommit, failConfirm;
        public void commit(String value){commits++;code=value;if(failCommit)throw new IllegalStateException();}
        public void confirm(int value){confirms++;action=value;if(failConfirm)throw new IllegalStateException();}
    }
    public static void main(String[] args){
        check(!AccessibilityDirectPolicy.active(35,false,false,true));
        check(!AccessibilityDirectPolicy.active(32,true,false,true));
        check(!AccessibilityDirectPolicy.active(35,true,true,true));
        check(!AccessibilityDirectPolicy.active(35,true,false,false));
        check(AccessibilityDirectPolicy.active(33,true,false,true));
        // Regression: CMX TC60 diagnostic on MLOG 9.3.5. These screens
        // must allow scanning, without contributing items to the ranking.
        for(String page:new String[]{"teste_bipe","consulta","atividades"}){
            check(AccessibilityDirectPolicy.screenAllowed(page,false));
            check(ProductivityPolicy.kind(page,false,"7891234567895").isEmpty());
            check(!AccessibilityDirectPolicy.screenAllowed(page,true));
        }
        for(String page:new String[]{"notas","pedidos","separacao","conferencia_venda",
                "conferencia_produto","conferencia_inicio","conferencia_entrada_produto"})
            check(AccessibilityDirectPolicy.screenAllowed(page,false));
        for(String page:new String[]{"desconhecida","login","configuracoes","","menu"})
            check(!AccessibilityDirectPolicy.screenAllowed(page,false));
        check(!AccessibilityDirectPolicy.screenAllowed(null,false));

        check(AccessibilityDirectPolicy.editorTypeAllowed(1));
        check(AccessibilityDirectPolicy.editorTypeAllowed(2));
        for(int type:new int[]{0,3,4,0x81,0x91,0xe1,0x12})
            check(!AccessibilityDirectPolicy.editorTypeAllowed(type));
        check(AccessibilityDirectPolicy.confirmation(false,6,99)==0);
        check(AccessibilityDirectPolicy.confirmation(true,0x10000006,0)==6);
        for(int action:new int[]{0,1,5,7})
            check(AccessibilityDirectPolicy.confirmation(true,action,0)==-1);
        check(AccessibilityDirectPolicy.confirmation(true,6,100)==-1);
        Fake enter=new Fake();
        check(AccessibilityDirectPolicy.dispatch("00000123",0,enter));
        check(enter.commits==1 && enter.confirms==1 && enter.action==0 && enter.code.equals("00000123"));
        Fake editor=new Fake();
        check(AccessibilityDirectPolicy.dispatch("ABC123",6,editor));
        check(editor.commits==1 && editor.confirms==1 && editor.action==6);
        Fake fail=new Fake();fail.failCommit=true;
        check(!AccessibilityDirectPolicy.dispatch("123",0,fail));
        check(fail.commits==1 && fail.confirms==0);
        Fake uncertain=new Fake();uncertain.failConfirm=true;
        check(!AccessibilityDirectPolicy.dispatch("123",0,uncertain));
        check(uncertain.commits==1 && uncertain.confirms==1);
        Fake unsupported=new Fake();
        check(!AccessibilityDirectPolicy.dispatch("123",-1,unsupported));
        check(unsupported.commits==0 && unsupported.confirms==0);
        System.out.println("AccessibilityDirectPolicyTest OK");
    }
}
