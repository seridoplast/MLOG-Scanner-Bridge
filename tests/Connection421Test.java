package br.com.seridoplast.mlogbridge;
public final class Connection421Test {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        check(Connection421.reusable(9,9,37551));
        check(!Connection421.reusable(10,9,37551));
        check(!Connection421.reusable(-1,-1,37551));
        check(!Connection421.reusable(9,9,0));
        check(!Connection421.reusable(9,9,65536));
        for(int i=0;i<32;i++){
            boolean eligible=Connection421.mayRecover((i&1)>0,(i&2)>0,(i&4)>0,(i&8)>0,(i&16)>0);
            check(eligible==(i==17));
        }
        System.out.println("Connection421Test OK");
    }
}
