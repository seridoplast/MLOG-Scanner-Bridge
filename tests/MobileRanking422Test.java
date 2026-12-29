package br.com.seridoplast.mlogbridge;
import java.util.*;
public class MobileRanking422Test {
    private static void check(boolean b){if(!b)throw new AssertionError();}
    private static MobileRanking422.Row row(String name,int p,int c,int intervals,double tp,double pph){
        return new MobileRanking422.Row(name,p,c,c+1,0,intervals,tp,pph);
    }
    public static void main(String[] args){
        var a=row("Ana",0,0,0,0,0);var b=row("Bruno",0,0,0,0,0);
        check(MobileRanking422.visible(Arrays.asList(b,a),"products").get(0)==a);
        check(MobileRanking422.visible(Arrays.asList(b,a),"products").size()==2);
        var c=row("Carlos",8,1,0,0,0);
        check(MobileRanking422.visible(Arrays.asList(a,b,c),"products").equals(Arrays.asList(c)));
        var d=row("Davi",8,2,1,5,100);var e=row("Erica",8,2,1,3,120);
        check(MobileRanking422.visible(Arrays.asList(c,e,d),"products").equals(Arrays.asList(d,e,c)));
        check(MobileRanking422.visible(Arrays.asList(c,e,d),"tp").equals(Arrays.asList(e,d,c)));
        check(MobileRanking422.visible(Arrays.asList(c,d,e),"pph").equals(Arrays.asList(e,d,c)));
        check(MobileRanking422.criterion("tp",false).equals("products"));
        check(MobileRanking422.criterion("pph",true).equals("pph"));
        check(MobileRanking422.criterion("unknown",true).equals("products"));
        check(MobileRanking422.ownIndex(Arrays.asList(c,d,e),"  erica ")==2);
        check(MobileRanking422.ownIndex(Arrays.asList(c,d,e),"Ana")==-1);
        check(MobileRanking422.compact(0,0).isEmpty());
        check(MobileRanking422.compact(1,0).equals(Arrays.asList(0)));
        check(MobileRanking422.compact(7,1).equals(Arrays.asList(0,1,2)));
        check(MobileRanking422.compact(7,6).equals(Arrays.asList(0,1,2,6)));
        check(MobileRanking422.compact(7,-1).equals(Arrays.asList(0,1,2)));
        System.out.println("MobileRanking422Test OK");
    }
}
