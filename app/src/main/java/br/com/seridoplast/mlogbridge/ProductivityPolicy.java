package br.com.seridoplast.mlogbridge;

/** Conservative classification by the MLOG screen at the physical scan, not EAN length. */
final class ProductivityPolicy {
    private ProductivityPolicy(){}
    static boolean paddedNote(String code){
        if(code==null || code.length()<6 || code.length()>32 || !code.startsWith("00000"))return false;
        boolean nonzero=false;
        for(int i=0;i<code.length();i++){char c=code.charAt(i);if(c<'0'||c>'9')return false;if(c!='0')nonzero=true;}
        if(!nonzero)return false;
        int n=code.length();
        if(n==8||n==12||n==13||n==14){int sum=0,w=3;for(int i=n-2;i>=0;i--){sum+=(code.charAt(i)-'0')*w;w=4-w;}if((10-sum%10)%10==code.charAt(n-1)-'0')return false;}
        return true;
    }
    static String kind(String screen,boolean blocked,String code){
        String base=kind(screen,blocked);
        if(!blocked && "product".equals(base) && paddedNote(code))return "note";
        return base;
    }
    static String kind(String screen,boolean blocked){
        if(blocked || screen==null)return "";
        switch(screen){
            case "notas": case "pedidos": case "conferencia_venda": return "note";
            case "separacao": case "conferencia_produto": case "conferencia_inicio":
            case "conferencia_entrada_produto": return "product";
            default:return "";
        }
    }
}
