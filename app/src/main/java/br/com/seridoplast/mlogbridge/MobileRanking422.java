package br.com.seridoplast.mlogbridge;

import java.text.Collator;
import java.util.*;

/** Same selection and ordering as the public TV ranking. No local counters. */
final class MobileRanking422 {
    static final Set<String> CRITERIA=Collections.unmodifiableSet(new HashSet<>(Arrays.asList("products","completed","notes","orders","tp","pph")));
    static final class Row {
        final String name;
        final int products,completed,notes,orders,intervals;
        final double tp,pph;
        Row(String name,int products,int completed,int notes,int orders,int intervals,double tp,double pph){
            this.name=name;this.products=products;this.completed=completed;this.notes=notes;this.orders=orders;this.intervals=intervals;this.tp=tp;this.pph=pph;
        }
        double value(String key){
            switch(key){
                case "completed":return completed;case "notes":return notes;case "orders":return orders;
                case "tp":return tp;case "pph":return pph;default:return products;
            }
        }
    }
    static String criterion(String key,boolean speed){
        return CRITERIA.contains(key)&&(speed||!("tp".equals(key)||"pph".equals(key)))?key:"products";
    }
    static List<Row> visible(List<Row> input,String sort){
        List<Row> rows=new ArrayList<>(input);
        boolean active=false;for(Row r:rows)if(r.products>0){active=true;break;}
        if(active)rows.removeIf(r->r.products<=0);
        Collator names=Collator.getInstance(new Locale("pt","BR"));
        rows.sort((a,b)->{
            if("tp".equals(sort)||"pph".equals(sort)){
                int valid=Boolean.compare(b.intervals>0,a.intervals>0);if(valid!=0)return valid;
            }
            int c="tp".equals(sort)?Double.compare(a.value(sort),b.value(sort)):Double.compare(b.value(sort),a.value(sort));
            if(c==0)c=Integer.compare(b.products,a.products);
            if(c==0)c=Integer.compare(b.completed,a.completed);
            return c==0?names.compare(a.name,b.name):c;
        });
        return rows;
    }
    static int ownIndex(List<Row> rows,String name){
        if(name==null||name.trim().isEmpty())return -1;
        for(int i=0;i<rows.size();i++)if(name.trim().equalsIgnoreCase(rows.get(i).name.trim()))return i;
        return -1;
    }
    static List<Integer> compact(int count,int own){
        List<Integer> result=new ArrayList<>();
        for(int i=0;i<Math.min(3,count);i++)result.add(i);
        if(own>=3&&own<count)result.add(own);
        return result;
    }
}
