package br.com.seridoplast.mlogbridge;

/** One physical dispatch can earn at most one confirmed event, irrespective of quantity.
 * Same order, item, units, a genuine visible increment, and no counter regression. */
final class ScanReceiptPolicy {
    static final long WAIT_MS=4500L, SETTLE_MS=1200L, UNTRACKED_SETTLE_MS=650L;
    private ScanReceiptPolicy(){}
    static boolean confirmed(String orderBefore,String orderAfter,SeparationVisualReceipt before,SeparationVisualReceipt after){
        if(orderBefore==null||orderBefore.isEmpty()||!orderBefore.equals(orderAfter)||before==null||!before.sameCounters(after))return false;
        if(before.target>=0&&after.target>=0&&(before.target!=after.target||!before.targetUnit.equals(after.targetUnit)))return false;
        long a=before.separated<0?0:(long)after.separated-before.separated;
        long b=before.fractionated<0?0:(long)after.fractionated-before.fractionated;
        if(a<0||b<0||(a>0)==(b>0))return false;
        // A multi-unit package is still one scan. Require an explicit matching target
        // for a jump of more than one; never accept an increase above the visible target.
        long delta=a>0?a:b;String unit=a>0?before.separatedUnit:before.fractionatedUnit;
        int value=a>0?after.separated:after.fractionated;
        boolean bounded=before.target>0&&before.targetUnit.equals(unit);
        if(bounded&&value>before.target)return false;
        return delta==1||bounded;
    }
    static boolean completedTransition(String orderBefore,String orderAfter,SeparationVisualReceipt before,SeparationVisualReceipt after,boolean explicitCompletion){
        // Product/header change alone (skip, manual navigation, wrong code) is NEVER enough.
        return explicitCompletion&&orderBefore!=null&&!orderBefore.isEmpty()&&orderBefore.equals(orderAfter)&&
            before!=null&&after!=null&&!before.product.equals(after.product)&&before.lastUnit();
    }
    static boolean completionSignal(CharSequence text){
        String s=BarcodeErrorDialogPolicy.normalized(text).replaceAll("[.!]+$","").trim();
        return s.equals("item separado com sucesso")||s.equals("produto separado com sucesso")||s.equals("separacao do item concluida");
    }
    static boolean manualNavigation(CharSequence text){
        String s=BarcodeErrorDialogPolicy.normalized(text);
        return s.equals("pular item")||s.equals("encerrar item")||s.equals("trocar lote")||s.equals("voltar")||s.equals("cancelar");
    }
    static boolean rejection(CharSequence text){
        String s=BarcodeErrorDialogPolicy.normalized(text);
        return BarcodeErrorDialogPolicy.isKnownNormalized(s)||s.contains("codigo de barras invalido")||s.contains("codigo de barras nao encontrado")||s.contains("nao pertence ao pedido")||
            s.contains("nao pertence a nota")||s.contains("quantidade excedida")||s.contains("quantidade superior")||s.contains("item nao encontrado")||s.contains("produto nao consta")||s.contains("produto nao pertence");
    }
}
