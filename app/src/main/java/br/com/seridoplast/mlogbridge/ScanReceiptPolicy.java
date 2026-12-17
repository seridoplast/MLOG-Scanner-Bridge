package br.com.seridoplast.mlogbridge;

/** A single visual counter increment in the same order and item, never mere Enter delivery. */
final class ScanReceiptPolicy {
    private ScanReceiptPolicy(){}
    static boolean confirmed(String orderBefore,String orderAfter,SeparationVisualReceipt before,SeparationVisualReceipt after){
        if(orderBefore==null||orderBefore.isEmpty()||!orderBefore.equals(orderAfter)||before==null||!before.sameCounters(after))return false;
        long a=before.separated<0?0:(long)after.separated-before.separated;
        long b=before.fractionated<0?0:(long)after.fractionated-before.fractionated;
        return a>=0 && b>=0 && a+b==1;
    }
    static boolean rejection(CharSequence text){
        String s=BarcodeErrorDialogPolicy.normalized(text);
        return BarcodeErrorDialogPolicy.isKnownNormalized(s)||s.contains("codigo de barras invalido")||s.contains("codigo de barras nao encontrado")||s.contains("nao pertence ao pedido")||
            s.contains("nao pertence a nota")||s.contains("quantidade excedida")||
            s.contains("quantidade superior")||s.contains("item nao encontrado")||
            s.contains("produto nao consta")||s.contains("produto nao pertence");
    }
}
