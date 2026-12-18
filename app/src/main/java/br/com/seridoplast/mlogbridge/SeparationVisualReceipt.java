package br.com.seridoplast.mlogbridge;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Evidence from the visible MLOG card. No assumption about server persistence. */
final class SeparationVisualReceipt {
    private static final String UNIT="KG|CX|PC|UNID|UND|UN|PÇS|PÇ|FD|CT|ML|PT|RL|DZ|LT|PCT|MT";
    private static final Pattern PRODUCT=Pattern.compile("(?m)^\\s*([0-9]{2,})\\s*[-–]");
    private static final Pattern TARGET=Pattern.compile("(?is)\\bSEPARAR\\s*([0-9]+)\\s*("+UNIT+")\\b");
    private static final Pattern SEPARATED=Pattern.compile("(?is)([0-9]+)\\s*("+UNIT+")\\s*SEPARADO(?:S|AS)?");
    private static final Pattern FRACTIONATED=Pattern.compile("(?is)([0-9]+)\\s*("+UNIT+")\\s*FRACIONADO(?:S|AS)?");
    final String product,separatedUnit,fractionatedUnit,targetUnit;
    final int separated,fractionated,target;

    private SeparationVisualReceipt(String product,String separatedUnit,int separated,String fractionatedUnit,int fractionated,String targetUnit,int target){
        this.product=product;this.separatedUnit=separatedUnit;this.separated=separated;
        this.fractionatedUnit=fractionatedUnit;this.fractionated=fractionated;this.targetUnit=targetUnit;this.target=target;
    }
    static boolean productHeading(CharSequence value){return value!=null&&PRODUCT.matcher(value).find();}
    private static final class Quantity {
        final int n;final String unit;
        Quantity(int n,String unit){this.n=n;this.unit=unit;}
    }
    // Conflicting repeated values are ambiguous, even if another ancestor has a usable value.
    private static Quantity quantity(Pattern pattern,String value){
        Matcher m=pattern.matcher(value);Quantity found=null;
        while(m.find()){
            Quantity q=new Quantity(Integer.parseInt(m.group(1)),m.group(2).toUpperCase(Locale.ROOT));
            if(found!=null&&(q.n!=found.n||!q.unit.equals(found.unit)))throw new IllegalArgumentException("ambiguous quantity");
            found=q;
        }
        return found;
    }
    static SeparationVisualReceipt parse(CharSequence card){
        if(card==null||card.length()>16000)return null;
        String s=card.toString();
        if(!s.toUpperCase(Locale.ROOT).contains("SEPARAR"))return null;
        Matcher p=PRODUCT.matcher(s);String product=null;
        while(p.find()){String next=p.group(1);if(product!=null&&!product.equals(next))return null;product=next;}
        if(product==null)return null;
        try{
            Quantity a=quantity(SEPARATED,s),b=quantity(FRACTIONATED,s),t=quantity(TARGET,s);
            if(a==null&&b==null)return null;
            return new SeparationVisualReceipt(product,a==null?"":a.unit,a==null?-1:a.n,b==null?"":b.unit,b==null?-1:b.n,t==null?"":t.unit,t==null?-1:t.n);
        }catch(IllegalArgumentException ex){return null;}
    }
    boolean sameCounters(SeparationVisualReceipt other){
        return other!=null&&product.equals(other.product)&&separatedUnit.equals(other.separatedUnit)&&fractionatedUnit.equals(other.fractionatedUnit);
    }
    boolean sameObservation(SeparationVisualReceipt other){
        return sameCounters(other)&&separated==other.separated&&fractionated==other.fractionated&&(target<0||other.target<0||(target==other.target&&targetUnit.equals(other.targetUnit)));
    }
    boolean increased(SeparationVisualReceipt next){
        if(!sameCounters(next))return false;
        return (next.separated>separated||next.fractionated>fractionated)&&next.separated>=separated&&next.fractionated>=fractionated;
    }
    boolean lastUnit(){
        if(target<1)return false;
        if(targetUnit.equals(separatedUnit)&&separated==target-1)return fractionated<=0;
        if(targetUnit.equals(fractionatedUnit)&&fractionated==target-1)return separated<=0;
        return false;
    }
}
