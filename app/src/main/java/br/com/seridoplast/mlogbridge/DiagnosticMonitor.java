package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Debug;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs in the existing Bridge process; no extra automatic foreground service,
 * screen capture, privileged logcat, network probing or wake lock. */
final class DiagnosticMonitor {
    private static final String AUTO="diagnostic_auto_enabled_v406";
    private static final ScheduledExecutorService IO=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"bridge-diagnostic-monitor");t.setDaemon(true);return t;});
    private static final AtomicBoolean started=new AtomicBoolean();
    private static final DiagnosticTriggerPolicy policy=new DiagnosticTriggerPolicy();
    private static final DiagnosticCyclePolicy cycles=new DiagnosticCyclePolicy();
    private static final Map<String,Long> outageTimes=new HashMap<>(),lastCriticalAttempt=new HashMap<>();
    private static final DiagnosticRing events=new DiagnosticRing(700_000), bridge=new DiagnosticRing(1_500_000);
    private static volatile boolean manual, automatic;
    private static volatile long sessionStart;
    private static long lastCheckpoint,lastMemory=-30_000L,pss=-1;
    private static volatile long centralRtt=-1, centralSuccess=-1;
    private static volatile String centralResult="aguardando";
    private static volatile java.lang.Process logcat;
    private static volatile Thread logThread;
    private static long generation;
    private static volatile long activeGeneration;
    private static volatile String detail="";
    private static Context app;
    private static DiagnosticJournal journal;
    private static long beatOk,beatFail,valid,rejected,unconfirmed,losses,recoveries;
    private static void resetCounts(){beatOk=beatFail=valid=rejected=unconfirmed=losses=recoveries=0;}
    private static boolean sessionActive(){return manual||automatic;}
    private DiagnosticMonitor(){}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);}
    static boolean enabled(Context c){return prefs(c).getBoolean(AUTO,true);}
    static boolean automaticActive(){return automatic;}
    static String status(Context c){
        if(manual)return enabled(c)?"Automático habilitado · sessão manual tem prioridade.":"Automático desativado · sessão manual ativa.";
        if(automatic)return "Diagnóstico automático ativo · "+detail+". "+elapsed()+" · logs sem vídeo.";
        return enabled(c)?"Automático habilitado · aguardando uma desconexão.":"Diagnóstico automático desativado.";
    }
    static String elapsed(){long s=Math.max(0,SystemClock.elapsedRealtime()-sessionStart)/1000;return String.format(Locale.ROOT,"%02dh %02dm %02ds",s/3600,(s/60)%60,s%60);}
    static synchronized void start(Context c){
        if(!started.compareAndSet(false,true))return;
        app=c.getApplicationContext();
        journal=new DiagnosticJournal(DiagnosticArchive.dir(app),96*1024);
        IO.scheduleWithFixedDelay(()->{try{sample();}catch(RuntimeException ex){event("Amostra indisponível: "+ex.getClass().getSimpleName());}},0,5,TimeUnit.SECONDS);
    }
    static void setEnabled(Context c,boolean value){
        start(c);
        prefs(c).edit().putBoolean(AUTO,value).apply();
        IO.execute(()->{
            policy.reset();cycles.reset();outageTimes.clear();
            if(!value&&automatic){checkpoint("Monitoramento automático interrompido",null);automatic=false;stopLogs();events.clear();bridge.clear();}
            else if(value)event("Diagnóstico automático habilitado");
        });
    }
    static void beginManual(Context c){
        start(c);
        IO.execute(()->{
            if(automatic){checkpoint("Encerrado para iniciar sessão manual",null);automatic=false;}
            cycles.reset();
            stopLogs();bridge.clear();events.clear();manual=true;sessionStart=SystemClock.elapsedRealtime();resetCounts();
            detail="sessão manual";event("Diagnóstico manual iniciado; vídeo autorizado pelo operador");startLogs();
            sample();
        });
    }
    static void videoEnded(Context c,String reason,File video){
        start(c);IO.execute(()->{event("Gravação de tela encerrada: "+reason+"; logs continuam ativos");if(video!=null&&manual)checkpoint("Vídeo encerrado; sessão manual continua: "+reason,video);});
    }
    static void finishManual(Context c,File video,String reason,Runnable completed){
        start(c);
        IO.execute(()->{
            try{
                event("Encerramento manual: "+reason);
                sample();
                checkpoint(reason,video);
            }finally{
                manual=false;stopLogs();events.clear();bridge.clear();
                if(video!=null)video.delete();
                completed.run();
            }
        });
    }
    static void centralResult(Context c,boolean success,long duration,String problem){
        start(c);IO.execute(()->{
            centralRtt=duration;centralResult=success?"OK":problem;
            if(success)centralSuccess=SystemClock.elapsedRealtime();
            if(sessionActive()){if(success)beatOk++;else beatFail++;event("Central heartbeat "+centralResult+" em "+duration+" ms");}
            observe("Central",OrderNotesClient.configured(app),success);
        });
    }
    static void scanResult(Context c,String result){
        start(c);IO.execute(()->{if(sessionActive()){if("valid".equals(result))valid++;else if("rejected".equals(result))rejected++;else unconfirmed++;}});
    }
    static void critical(Context c,String message){start(c);IO.execute(()->attemptLine(message));}
    private static void attemptLine(String message){
        long now=SystemClock.elapsedRealtime();Long last=lastCriticalAttempt.get(message);
        // Preserve real state transitions even during prolonged failed retries.
        if(last==null||now-last>=300_000L){lastCriticalAttempt.put(message,now);criticalLine(message);}
        else event(message);
    }
    static void backendResult(Context c,String source,boolean healthy,String reason){
        start(c);IO.execute(()->{
            boolean monitored=LocalAdbBridge.enabled(app)&&!LocalAdbBridge.pairing();
            if(monitored){attemptLine(source+": "+reason);observe(source,true,healthy);}
        });
    }
    static void networkEvent(Context c,String indication){start(c);IO.execute(()->event("Rede/Android: "+indication));}
    static void debugChanged(Context c,boolean on){
        start(c);IO.execute(()->{
            event("Rede/Android: depuração Wi-Fi "+(on?"ligada":"desligada"));
            observe("Depuração Wi-Fi",LocalAdbBridge.enabled(app)&&!LocalAdbBridge.pairing(),on);
        });
    }
    private static String timestamp(){return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z",Locale.ROOT).format(new Date());}
    private static void event(String msg){if(app!=null&&(enabled(app)||manual||automatic))events.add(timestamp()+" | uptime="+SystemClock.elapsedRealtime()+" | "+msg);}
    private static void criticalLine(String msg){
        if(app==null||(!enabled(app)&&!sessionActive()))return;
        String line=timestamp()+" | uptime="+SystemClock.elapsedRealtime()+" | "+msg;
        events.add(line);
        try{journal.append(line);}catch(IOException e){event("Diário crítico indisponível: "+e.getClass().getSimpleName());}
    }
    private static void observe(String source,boolean enabled,boolean healthy){
        if(!enabled)outageTimes.remove(source);
        DiagnosticTriggerPolicy.Change change=policy.observe(source,enabled,healthy);
        if(change==DiagnosticTriggerPolicy.Change.NONE)return;
        long observed=SystemClock.elapsedRealtime();
        String message=(change==DiagnosticTriggerPolicy.Change.LOSS?"DESCONEXÃO: ":"RECUPERAÇÃO: ")+source;
        if(change==DiagnosticTriggerPolicy.Change.LOSS)outageTimes.put(source,observed);
        else{Long loss=outageTimes.remove(source);if(loss!=null)message+=" · duração observada="+(observed-loss)+" ms";}
        criticalLine(message);
        if(sessionActive()){if(change==DiagnosticTriggerPolicy.Change.LOSS)losses++;else recoveries++;}
        if(manual||DiagnosticRecordingService.busy())return;
        if(!enabled(app))return;
        if(change==DiagnosticTriggerPolicy.Change.LOSS){
            long now=observed;
            DiagnosticCyclePolicy.Action action=cycles.loss(source,now);
            if(!automatic){
                automatic=true;sessionStart=now;resetCounts();losses=1;detail=source;startLogs();
                checkpoint("Primeira desconexão automática: "+source,null);
            }else if(action==DiagnosticCyclePolicy.Action.ROTATE){
                // The prior episode is closed by the next distinct outage. Begin
                // the new episode immediately, preserving the closing marker in both.
                checkpoint("Nova desconexão detectada: "+source,null);
                events.clear();bridge.clear();sessionStart=now;resetCounts();losses=1;detail=source;event(message);
            }else{detail=detail+", "+source;event("Ocorrência correlacionada à mesma queda");}
        }else if(automatic){detail="recuperado: "+source;checkpoint("Recuperação: "+source,null);}
    }
    private static void sample(){
        Context c=app;if(c==null||(!enabled(c)&&!manual&&!automatic))return;
        boolean adb=LocalAdbBridge.enabled(c)&&!LocalAdbBridge.pairing();
        boolean debugging=AdbWifiRecovery.wifiDebugOn(c);
        DiagnosticRecordingService.checkDeadline();
        boolean wifi=false, known=false;
        String wifiData="WiFi=indisponível";
        try{
            ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
            if(cm!=null){
                known=true;
                for(Network n:cm.getAllNetworks()){
                    NetworkCapabilities caps=cm.getNetworkCapabilities(n);
                    if(caps!=null&&caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)){wifi=true;break;}
                }
            }
            if(wifi){
                WifiManager wm=c.getSystemService(WifiManager.class);
                WifiInfo info=wm==null?null:wm.getConnectionInfo();
                wifiData="WiFi=conectado";
                if(info!=null){
                    int rssi=info.getRssi();
                    if(rssi>=-126&&rssi<=0)wifiData+=" RSSI="+rssi+" dBm";
                    if(info.getLinkSpeed()>0)wifiData+=" link="+info.getLinkSpeed()+" Mbps";
                    if(info.getFrequency()>0)wifiData+=" frequência="+info.getFrequency()+" MHz";
                    String ap=info.getBSSID();
                    if(ap!=null&&!ap.equals("02:00:00:00:00:00")&&!ap.equals("00:00:00:00:00:00"))wifiData+=" AP="+Integer.toHexString(ap.hashCode());
                }
            }
        }catch(RuntimeException ex){wifiData=wifi?"WiFi=conectado (detalhes indisponíveis)":"WiFi=estado indisponível";}
        int battery=-1;try{BatteryManager bm=c.getSystemService(BatteryManager.class);if(bm!=null)battery=bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);}catch(RuntimeException ignored){}
        if((manual||automatic)&&SystemClock.elapsedRealtime()-lastMemory>=30_000L){lastMemory=SystemClock.elapsedRealtime();try{pss=Debug.getPss();}catch(RuntimeException ignored){pss=-1;}}
        String state="ADB="+LocalAdbBridge.status()+" | local="+OfflineShell.ready()+" | transporte="+LocalAdbBridge.transportReady()
            +" | depuração="+debugging+" | recuperação="+AdbWifiRecovery.status(c)+" | Zebra="+ZebraPassiveMode.enabled(c)
            +" | Central="+OrderNotesClient.connectionStatus(c)+" | heartbeat="+centralResult+" | RTT="+centralRtt+"ms | último sucesso="+(centralSuccess<0?-1:SystemClock.elapsedRealtime()-centralSuccess)+"ms"
            +" | MLOG em primeiro plano="+MlogFocusAccessibilityService.mlogForeground()+" | "+wifiData+" | bateria="+battery+"%"+((manual||automatic)?" | memória PSS="+pss+" KiB":"");
        event(state);
        observe("Wi-Fi",known,wifi);
        observe("ADB operacional",adb,LocalAdbBridge.ready());
        observe("Agente local",adb,OfflineShell.ready());
        observe("Transporte ADB",adb,LocalAdbBridge.transportReady());
        observe("Depuração Wi-Fi",adb,debugging);
        if(!OrderNotesClient.configured(c))observe("Central",false,false);
        if(manual||automatic)startLogs();
        if(automatic&&!manual&&!DiagnosticRecordingService.busy()&&SystemClock.elapsedRealtime()-lastCheckpoint>=300_000L){checkpoint("Estado automático periódico (logs continuam)",null);}
    }
    // Text is restricted to our own PID and preselected diagnostic tags; no code,
    // credentials, raw Wi-Fi identifiers or arbitrary system logs are collected.
    private static void startLogs(){
        if(logThread!=null&&logThread.isAlive())return;
        final long id=++generation;activeGeneration=id;
        logThread=new Thread(()->{
            java.lang.Process p=null;
            try{
                p=new ProcessBuilder("/system/bin/logcat","-v","threadtime","-T","200","--pid="+android.os.Process.myPid(),"-s","BridgeLocalADB","BridgeOffline","BridgeReceipt","BridgeProductivity","MLOGBridge").redirectErrorStream(true).start();
                synchronized(DiagnosticMonitor.class){if(activeGeneration!=id){p.destroy();return;}logcat=p;}
                try(BufferedReader reader=new BufferedReader(new InputStreamReader(p.getInputStream(),StandardCharsets.UTF_8))){
                    String line;
                    while(activeGeneration==id&&(line=reader.readLine())!=null){
                        String lower=line.toLowerCase(Locale.ROOT);
                        if(lower.contains("password")||lower.contains("senha")||lower.contains("token")||lower.contains("secret")||lower.contains("credential"))continue;
                        if(activeGeneration==id)bridge.add(line);
                    }
                }
            }catch(Exception ex){if(activeGeneration==id)bridge.add("Coleta logcat indisponível: "+ex.getClass().getSimpleName());}
            finally{if(p!=null)p.destroy();synchronized(DiagnosticMonitor.class){if(activeGeneration==id)logcat=null;}}
        },"bridge-diagnostic-log");logThread.setDaemon(true);logThread.start();
    }
    private static synchronized void stopLogs(){
        activeGeneration=++generation;
        java.lang.Process p=logcat;logcat=null;if(p!=null)p.destroy();
        logThread=null;
    }
    private static void checkpoint(String reason,File video){
        Context c=app;File dir=DiagnosticArchive.dir(c);
        File log=new File(dir,"bridge.log"), state=new File(dir,"estado.log");
        lastCheckpoint=SystemClock.elapsedRealtime();
        try{
            String trace=bridge.snapshot();write(log,trace.isEmpty()?"Sem eventos logcat capturados até este ponto.\n":trace);String critical="";
            try{critical=journal.snapshot();}catch(IOException e){critical="Diário indisponível: "+e.getClass().getSimpleName()+"\n";}
            write(state,"=== HISTÓRICO CRÍTICO PERSISTENTE (inclui sessões anteriores) ===\n"+critical+"\n=== ESTADO RECENTE ===\n"+events.snapshot());
            long videoMs=videoDuration(video);
            boolean includeVideo=videoMs>0&&video.length()<=65L*1024*1024;
            String version=c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionName;
            String summary="MLOG Bridge "+version+"\nModo: "+(manual?"manual":"automático")+"\nDuração ms: "+Math.max(0,SystemClock.elapsedRealtime()-sessionStart)
                +"\nResultado: "+reason+"\nColetor: "+OrderNotesClient.deviceName(c)+"\nAndroid: "+Build.VERSION.RELEASE+"\nModelo: "+Build.MODEL
                +"\nVídeo: "+(includeVideo?"presente; duração real do MP4="+videoMs+" ms":"ausente ou inválido")
                +"\nHeartbeats durante a sessão: OK="+beatOk+"; falhas="+beatFail
                +"\nTransições durante a sessão: perdas="+losses+"; recuperações="+recoveries
                +"\nBipes de produto auditados durante a sessão: válidos="+valid+"; rejeitados="+rejected+"; sem confirmação="+unconfirmed
                +"\nSem áudio. Estado recente em buffer rotativo; histórico crítico persistente limitado a 192 KiB. A duração do vídeo pode ser menor se o Android suspender ou bloquear a captura.\n";
            DiagnosticArchive.finish(c,includeVideo?video:null,log,state,summary);
            if(!manual)DiagnosticArchive.retry(c);
        }catch(Exception ex){DiagnosticArchive.status(c,"Falha ao salvar diagnóstico · ZIP anterior preservado ("+ex.getClass().getSimpleName()+").");}
        finally{log.delete();state.delete();}
    }
    private static long videoDuration(File file){
        if(file==null||!file.isFile()||file.length()==0)return -1;
        android.media.MediaMetadataRetriever retriever=new android.media.MediaMetadataRetriever();
        try{retriever.setDataSource(file.getAbsolutePath());return Long.parseLong(retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));}
        catch(Exception e){return -1;}
        finally{try{retriever.release();}catch(Exception ignored){}}
    }
    private static void write(File file,String text)throws IOException{
        try(OutputStream out=new FileOutputStream(file)){out.write(text.getBytes(StandardCharsets.UTF_8));}
    }
}
