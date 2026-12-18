package br.com.seridoplast.mlogbridge;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Durable, private outbox. Delete only the event IDs acknowledged by the Central. */
final class ProductivityLog extends SQLiteOpenHelper {
    private static ProductivityLog instance;
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"bridge-productivity");t.setDaemon(true);return t;});
    private static final AtomicBoolean sending=new AtomicBoolean();
    private static volatile long retryAt;
    private ProductivityLog(Context c){super(c.getApplicationContext(),"productivity_outbox.db",null,3);}
    private static synchronized ProductivityLog db(Context c){if(instance==null)instance=new ProductivityLog(c);return instance;}
    @Override public void onCreate(SQLiteDatabase d){d.execSQL("CREATE TABLE events (id TEXT PRIMARY KEY, at INTEGER NOT NULL, kind TEXT NOT NULL, operator TEXT NOT NULL, code TEXT NOT NULL, order_no TEXT NOT NULL, screen TEXT NOT NULL DEFAULT '')");d.execSQL("CREATE INDEX event_time ON events(at,id)");createAudit(d);}
    @Override public void onUpgrade(SQLiteDatabase d,int old,int next){if(old<2)d.execSQL("ALTER TABLE events ADD COLUMN screen TEXT NOT NULL DEFAULT ''");if(old<3)createAudit(d);}
    private static void createAudit(SQLiteDatabase d){
        d.execSQL("CREATE TABLE IF NOT EXISTS scan_audit (id TEXT PRIMARY KEY, at INTEGER NOT NULL, operator TEXT NOT NULL, code TEXT NOT NULL, order_no TEXT NOT NULL, result TEXT NOT NULL)");
        d.execSQL("CREATE INDEX IF NOT EXISTS audit_time ON scan_audit(at)");
    }
    static void audit(Context c,Event e,String result){
        if(e==null || !"product".equals(e.kind))return;
        try{
            SQLiteDatabase d=db(c).getWritableDatabase();
            d.beginTransaction();
            try{
                ContentValues v=new ContentValues();v.put("id",e.id);v.put("at",e.at);v.put("operator",e.operator);
                v.put("code",e.code);v.put("order_no",e.order);v.put("result",result);
                long newRow=d.insertWithOnConflict("scan_audit",null,v,SQLiteDatabase.CONFLICT_IGNORE);
                if(newRow!=-1 && "registered".equals(result))d.insertOrThrow("events",null,values(e));
                if(newRow!=-1)Log.i("BridgeProductivity","Bipe auditado: "+result+" · "+e.screen);
                d.delete("scan_audit","at<?",new String[]{Long.toString(System.currentTimeMillis()-7L*86400000)});
                d.setTransactionSuccessful();
            }finally{d.endTransaction();}
        }catch(Exception ex){Log.e("BridgeProductivity","Falha ao gravar resultado",ex);}
    }
    private static ContentValues values(Event e){
        ContentValues v=new ContentValues();v.put("id",e.id);v.put("at",e.at);v.put("kind",e.kind);
        v.put("operator",e.operator);v.put("code",e.code);v.put("order_no",e.order);v.put("screen",e.screen);return v;
    }
    static String stats(Context c,int page){
        java.util.Calendar cal=java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("America/Sao_Paulo"));
        cal.set(java.util.Calendar.HOUR_OF_DAY,0);cal.set(java.util.Calendar.MINUTE,0);cal.set(java.util.Calendar.SECOND,0);cal.set(java.util.Calendar.MILLISECOND,0);
        String operator=MlogLoginIdentityPolicy.username(OrderNotesClient.mlogOperator(c));
        if(operator==null)return "Entre no MLOG para visualizar suas estatísticas de hoje.";
        String[] args={Long.toString(cal.getTimeInMillis()),operator};
        try{
            SQLiteDatabase d=db(c).getReadableDatabase();int total=0,registered=0,failed=0,valid=0,rejected=0,unknown=0,unique=0;
            try(Cursor r=d.rawQuery("SELECT result,COUNT(*) FROM scan_audit WHERE at>=? AND operator=? COLLATE NOCASE GROUP BY result",args)){
                while(r.moveToNext()){int n=r.getInt(1);total+=n;switch(r.getString(0)){case "registered":registered+=n;break;case "failed":failed+=n;break;case "valid":valid+=n;break;case "rejected":rejected+=n;break;default:unknown+=n;}}
            }
            try(Cursor r=d.rawQuery("SELECT COUNT(*) FROM (SELECT order_no,code FROM scan_audit WHERE at>=? AND operator=? COLLATE NOCASE AND result IN ('valid','registered') GROUP BY order_no,code)",args)){if(r.moveToFirst())unique=r.getInt(0);}
            StringBuilder b=new StringBuilder("Operador: "+operator+"\n\nItens por código e pedido: "+unique+"\nBipes de produto: "+total+"\nRegistrados para a Central: "+(registered+valid)+"\nFalha ou envio incerto: "+failed);
            if(valid+rejected+unknown>0)b.append("\n\nVersões anteriores de hoje\nConfirmados: ").append(valid).append("\nRejeitados: ").append(rejected).append("\nSem confirmação: ").append(unknown);
            b.append("\n\nBipes de hoje · página ").append(page+1);
            try(Cursor r=d.rawQuery("SELECT code,order_no,result,at FROM scan_audit WHERE at>=? AND operator=? COLLATE NOCASE ORDER BY at DESC LIMIT 100 OFFSET "+(Math.max(0,page)*100),args)){
                java.text.SimpleDateFormat time=new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT);time.setTimeZone(java.util.TimeZone.getTimeZone("America/Sao_Paulo"));
                while(r.moveToNext())b.append("\n").append(time.format(new java.util.Date(r.getLong(3)))).append(" · ").append(r.getString(0)).append(" · ").append("registered".equals(r.getString(2))?"Registrado":"failed".equals(r.getString(2))?"Falha ou envio incerto":"valid".equals(r.getString(2))?"Confirmado":"rejected".equals(r.getString(2))?"Rejeitado":"Sem confirmação").append(" · Pedido ").append(r.getString(1));
            }
            return b.toString();
        }catch(Exception ex){return "Não foi possível consultar a atividade local.";}
    }
    static final class Event {
        final String id=UUID.randomUUID().toString().replace("-","");
        final long at=System.currentTimeMillis();
        final String kind,operator,code,order,screen;
        Event(Context c,String kind,String code,String order,String screen){this.kind=kind;String user=MlogLoginIdentityPolicy.username(OrderNotesClient.mlogOperator(c));this.operator=user==null?"":user;this.code=code;this.order=order==null?"":order;this.screen=screen==null?"":screen;}
    }
    static Event capture(Context c,String kind,String code,String order){
        return capture(c,kind,code,order,"");
    }
    static Event capture(Context c,String kind,String code,String order,String screen){
        if(kind==null || kind.isEmpty() || code==null || code.isEmpty() || code.length()>128)return null;
        return new Event(c,kind,code,order,screen);
    }
    static void record(Context c,Event e){
        if(e==null)return;
        // Local dispatch succeeded or DataWedge supplied a physical Zebra event.
        // Persist history and outbox together without waiting for any UI change.
        if("product".equals(e.kind)){audit(c,e,"registered");return;}
        try{ContentValues v=new ContentValues();v.put("id",e.id);v.put("at",e.at);v.put("kind",e.kind);v.put("operator",e.operator);v.put("code",e.code);v.put("order_no",e.order);v.put("screen",e.screen);
            db(c).getWritableDatabase().insertOrThrow("events",null,v);
        }catch(Exception ex){Log.e("BridgeProductivity","Falha ao gravar evento de produtividade",ex);}
    }
    static void recordOrder(Context c,String order,String screen){
        Context app=c.getApplicationContext();Event e=capture(app,"order",order,order,screen);
        if(e!=null)IO.execute(()->record(app,e));
    }
    static void networkAvailable(Context c){retryAt=0;tick(c);}
    static void tick(Context c){
        if(SystemClock.elapsedRealtime()<retryAt || !sending.compareAndSet(false,true))return;
        Context app=c.getApplicationContext();IO.execute(()->{
            try{
                // Bounded batches below the existing 8 KiB protocol limit.
                for(int batch=0;batch<4;batch++){
                    SQLiteDatabase d=db(app).getWritableDatabase();JSONArray events=new JSONArray();
                    try(Cursor rows=d.rawQuery("SELECT id,at,kind,operator,code,order_no,screen FROM events ORDER BY at,id LIMIT 12",null)){
                        while(rows.moveToNext()){
                            JSONObject e=new JSONObject();e.put("id",rows.getString(0));e.put("at",rows.getLong(1));e.put("kind",rows.getString(2));e.put("operator",rows.getString(3));e.put("code",rows.getString(4));e.put("order",rows.getString(5));if(!rows.getString(6).isEmpty())e.put("screen",rows.getString(6));events.put(e);
                        }
                    }
                    if(events.length()==0)break;
                    JSONObject body=new JSONObject();body.put("id",OrderNotesClient.deviceId(app));body.put("events",events);
                    JSONObject response=OrderNotesClient.request(app,"POST","/api/device/productivity",body);
                    JSONArray ack=response.optJSONArray("accepted");if(ack==null || ack.length()==0)throw new java.io.IOException("Sem confirmação de produtividade");
                    java.util.HashSet<String> sent=new java.util.HashSet<>();for(int i=0;i<events.length();i++)sent.add(events.getJSONObject(i).getString("id"));
                    d.beginTransaction();try{for(int i=0;i<ack.length();i++){String id=ack.optString(i,"");if(sent.contains(id))d.delete("events","id=?",new String[]{id});}d.setTransactionSuccessful();}finally{d.endTransaction();}
                    Log.i("BridgeProductivity","Central confirmou "+ack.length()+" eventos de "+events.length()+" enviados.");
                }
                retryAt=SystemClock.elapsedRealtime()+5000;
            }catch(Exception ex){retryAt=SystemClock.elapsedRealtime()+5000;Log.w("BridgeProductivity","Envio pendente: "+ex.getClass().getSimpleName());}
            finally{sending.set(false);}
        });
    }
}
