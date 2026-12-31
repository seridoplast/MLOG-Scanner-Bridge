package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.util.Log;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Local privileged input (detached service or authorized ADB); bounded serialized scan queue. */
final class LocalAdbScanClient {
    private final Context context;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r -> {
        Thread thread=new Thread(r,"bridge-adb-scans");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicInteger pending=new AtomicInteger();
    private final AtomicBoolean cameraBusy=new AtomicBoolean(false);
    private final Handler main=new Handler(Looper.getMainLooper());
    LocalAdbScanClient(Context context) {this.context=context.getApplicationContext();}
    void start(){LocalAdbBridge.tick(context);}
    void connect(){LocalAdbBridge.retry(context);}
    boolean ready(){return !ZebraPassiveMode.enabled(context)&&!AccessibilityDirectMode.enabled(context)&&LocalAdbBridge.ready();}
    void stop(){worker.shutdownNow();}

    /** Nao recuperar a tela enquanto houver comandos de leitura na fila. */
    boolean hasPendingScans(){return pending.get()>0 || cameraBusy.get();}

    /** No coalescing by barcode value: two deliberate reads must remain two. */
    boolean scan(String raw) {return scan(raw,null);}
    boolean scan(String raw,ProductivityLog.Event event) {
        final boolean protectTarget=ExternalScanSettings.enabled(context);
        return queueScan(raw,event,false,()->{
            if(!protectTarget && !ExternalScanSettings.enabled(context))return true;
            MlogFocusAccessibilityService svc=MlogFocusAccessibilityService.current();
            return svc!=null && svc.isMlogActiveForScan();
        });
    }
    boolean scanExternal(String raw,BooleanSupplier stillFocused){
        // External barcodes are never classified, audited, or transmitted to the Central.
        if(stillFocused==null)return false;
        return queueScan(raw,null,true,stillFocused);
    }
    private boolean queueScan(String raw,ProductivityLog.Event event,boolean external,BooleanSupplier guard) {
        // O CMX pode anexar CR/LF/TAB/NUL ou marcadores invisiveis. O teste
        // de leitura mostra o codigo, mas o caminho Adb antigo recusava
        // o payload completo antes de digitar no Flutter.
        final String code=AdbBarcodePayload.prepare(raw);
        final boolean product=event!=null && "product".equals(event.kind);
        if(!AdbScanMode.supported(code)){
            Log.w("MLOGBridge","ADB_PAYLOAD_UNSUPPORTED_OR_EMPTY");
            ScanCoordinator.status(context,"Leitura nao enviada: caracteres incompatíveis ou codigo vazio.");
            if(product)ProductivityLog.audit(context,event,"failed");return false;
        }
        if(raw!=null && raw.length()!=code.length())
            Log.i("MLOGBridge","ADB_TRANSPORT_SUFFIX_REMOVED_COUNT_"+(raw.length()-code.length()));
        if(cameraBusy.get()){
            ScanCoordinator.status(context,"Recuperacao de Volume em andamento. Bipe novamente depois.");
            if(product)ProductivityLog.audit(context,event,"failed");return false;
        }
        if(!ready()){
            ScanCoordinator.status(context,"Serviço local e ADB indisponíveis. Leitura não enviada.");
            if(product)ProductivityLog.audit(context,event,"failed");return false;
        }
        context.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE)
            .edit().putLong("bridge_last_adb_scan_wall",System.currentTimeMillis()).apply();
        if(pending.incrementAndGet()>AdbScanMode.MAX_PENDING){
            pending.decrementAndGet();
            ScanCoordinator.status(context,external?"Fila cheia. Bipe novamente.":"Fila cheia. Leitura nao enviada; confira o MLOG.");
            if(product)ProductivityLog.audit(context,event,"failed");return false;
        }
        try {
            worker.execute(()->{
                boolean delivered=false;
                try {
                    if(!context.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE)
                        .getBoolean(AdbScanMode.PREF,false))return;
                    if(!ready()){
                        ScanCoordinator.status(context,"Serviço local indisponível; leitura não enviada.");
                        return;
                    }
                    // Same acknowledgement as 4.0.4. Never retry an uncertain dispatch.
                    if(!guard.getAsBoolean()){
                        ScanCoordinator.status(context,"Leitura cancelada: o aplicativo ou campo mudou.");
                        return;
                    }
                    delivered=LocalAdbBridge.scan(code,guard);
                    if(delivered){
                        if(!external)ProductivityLog.record(context,event);
                        else ScanCoordinator.status(context,"Leitura enviada ao aplicativo.");
                    }else ScanCoordinator.status(context,external?"Leitura sem confirmação. Confira o campo.":"Leitura sem confirmação. Confira o MLOG.");
                } catch(Exception ex) {
                    Log.w("MLOGBridge","ADB_REMOTE_COMMAND_FAILED",ex);
                    ScanCoordinator.status(context,external?"Falha na leitura. Confira o campo.":"Falha na injeção local. Confira o MLOG.");
                } finally {
                    if(product&&!delivered)ProductivityLog.audit(context,event,"failed");
                    if(product)ProductivityLog.tick(context);
                    pending.decrementAndGet();
                }
            });
            return true;
        } catch(RuntimeException ex) {
            pending.decrementAndGet();
            if(product)ProductivityLog.audit(context,event,"failed");
            Log.w("MLOGBridge","ADB_QUEUE_FAILED",ex);
            return false;
        }
    }

    interface VolumeRecoveryCallback {
        /** true = comandos aceitos pelo shell; NAO confirma retorno da tela Flutter. */
        void onComplete(boolean commandsOk);
    }

    /**
     * Toca no Volume e depois na seta da tela interna do MLOG, na mesma
     * sessao shell Adb. A pausa curta foi validada via ADB no piloto.
     * Nao garante que a UI Flutter tenha terminado de navegar.
     */
    boolean recoverVolume(int x,int y,int pauseMs,VolumeRecoveryCallback callback){
        if(callback==null || x<1 || y<1 || x>4096 || y>4096 ||
           pauseMs<1 || pauseMs>99 || !ready() || pending.get()!=0 ||
           !cameraBusy.compareAndSet(false,true))return false;
        try{
            worker.execute(()->{
                boolean ok=false;
                long started=android.os.SystemClock.elapsedRealtime();
                try{
                    if(ready()){
                        // Apenas inteiros validados; nenhum argumento arbitrario.
                        // Se o toque falhar, '&&' impede o BACK.
                        String sequence=VolumeRecoveryTarget.shellSequence(x,y,pauseMs);
                        ok=LocalAdbBridge.volume(x,y,pauseMs);
                    }
                    Log.i("MLOGBridge",(ok?"VOLUME_ADB_SEQUENCE_OK":"VOLUME_ADB_SEQUENCE_FAILED")+
                        " elapsed_ms="+(android.os.SystemClock.elapsedRealtime()-started)+
                        " between_commands_ms="+pauseMs);
                }catch(Exception ex){
                    Log.w("MLOGBridge","VOLUME_ADB_COMMAND_FAILED",ex);
                }finally{
                    final boolean result=ok;
                    cameraBusy.set(false);
                    main.post(()->callback.onComplete(result));
                }
            });
            return true;
        }catch(RuntimeException ex){
            cameraBusy.set(false);
            Log.w("MLOGBridge","VOLUME_ADB_QUEUE_FAILED",ex);
            return false;
        }
    }

}
