package br.com.seridoplast.mlogbridge;
public final class ScanReceiptPolicyTest {
    static void eq(boolean b){if(!b)throw new AssertionError();}
    static SeparationVisualReceipt card(String product,int n){return SeparationVisualReceipt.parse(product+" - Produto\nSEPARAR 10 PC\n"+n+" PC SEPARADO");}
    public static void main(String[] args){
        eq(ScanReceiptPolicy.confirmed("123","123",card("111",0),card("111",1)));
        eq(!ScanReceiptPolicy.confirmed("123","123",card("111",0),card("111",0)));
        eq(!ScanReceiptPolicy.confirmed("123","124",card("111",0),card("111",1)));
        eq(!ScanReceiptPolicy.confirmed("123","123",card("111",0),card("222",1)));
        eq(ScanReceiptPolicy.confirmed("123","123",card("111",0),card("111",2)));
        eq(!ScanReceiptPolicy.confirmed("123","123",card("111",0),card("111",11)));
        eq(!ScanReceiptPolicy.confirmed("123","123",SeparationVisualReceipt.parse("111 - A\nSEPARAR\n0 PC SEPARADO"),SeparationVisualReceipt.parse("111 - A\nSEPARAR\n2 PC SEPARADO")));
        eq(!ScanReceiptPolicy.confirmed("123","123",card("111",2),card("111",1)));
        eq(!ScanReceiptPolicy.completedTransition("123","123",card("111",9),card("222",0),false));
        eq(ScanReceiptPolicy.completedTransition("123","123",card("111",9),card("222",0),true));
        eq(!ScanReceiptPolicy.completedTransition("123","123",card("111",8),card("222",0),true));
        eq(!ScanReceiptPolicy.completedTransition("123","124",card("111",9),card("222",0),true));
        eq(ScanReceiptPolicy.rejection("Código de barras bipado não foi encontrado"));
        eq(ScanReceiptPolicy.completionSignal("Produto separado com sucesso."));
        eq(!ScanReceiptPolicy.completionSignal("Produto a separar"));
        eq(SeparationVisualReceipt.parse("111 - A\nSEPARAR 10 PC\n1 PC SEPARADO\n2 PC SEPARADO")==null);
        eq(SeparationVisualReceipt.parse("111 - A\nSEPARAR 10 PC\n1 PC SEPARADO\n222 - B")==null);
        eq(!ScanReceiptPolicy.confirmed("123","123",null,card("111",1)));
        eq(ScanReceiptPolicy.rejection("Produto não pertence ao pedido"));
        eq(ScanReceiptPolicy.rejection("Código de barras inválido"));
        eq(!ScanReceiptPolicy.rejection("Produto separado"));
        System.out.println("ScanReceiptPolicyTest OK");
    }
}
