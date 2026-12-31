package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import java.io.*;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

/** Opt-in, local-device only ADB. Never accepts shell commands or APK URLs from LAN. */
final class LocalAdbBridge {
    static final String PREF="local_adb_enabled_v3619";
    private static final String TCP_MODE="local_adb_tcp_mode_v412";
    private static final String PORT="local_adb_port_v3619";
    private static final String BOOT="adb_endpoint_boot_421";
    private static int boot(Context c){
        try{return android.provider.Settings.Global.getInt(c.getContentResolver(),android.provider.Settings.Global.BOOT_COUNT,-1);}
        catch(RuntimeException ex){return -1;}
    }
    private static final String HOST="local_adb_host_v3620";
    private static final String TAG="BridgeLocalADB";
    private static final Object PAIR_LOCK=new Object();
    private static final ScheduledExecutorService WATCH=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"bridge-adb-watch");t.setDaemon(true);return t;});
    private static volatile PairAttempt pairing;
    private static final String KEY="bridge_adb_wrap_v3619";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"bridge-local-adb");t.setDaemon(true);return t;});
    private static final AtomicBoolean checking=new AtomicBoolean();
    private static volatile Manager manager;
    private static volatile boolean connected;
    private static final AdbConnectionHealth HEALTH=new AdbConnectionHealth();
    private static volatile boolean validateRequested;
    private static volatile long lastCheck;
    private static volatile long lastNetworkWake=-30000L;
    private static final AtomicBoolean recoveryUrgent=new AtomicBoolean();
    private static ScheduledFuture<?> recoveryWake,heartbeat;
    private static synchronized void monitor(Context c){
        if(!enabled(c)||(heartbeat!=null&&!heartbeat.isDone()))return;
        heartbeat=WATCH.scheduleWithFixedDelay(()->{
            try{
                if(!enabled(c)){stopMonitor(c);return;}
                if(pairing==null){
                    if(OfflineShell.ready())OfflineShell.tick(c);
                    else tick(c);
                }
            }catch(RuntimeException ex){android.util.Log.w(TAG,"Monitor: "+ex.getClass().getSimpleName());}
        },2,2,TimeUnit.SECONDS);
    }
    private static synchronized void stopMonitor(Context c){
        if(enabled(c))return;
        if(heartbeat!=null)heartbeat.cancel(false);
        if(recoveryWake!=null)recoveryWake.cancel(false);
        heartbeat=null;recoveryWake=null;
    }
    static void verifyNow(Context context){
        Context c=context.getApplicationContext();
        if(!enabled(c)||pairing!=null)return;
        OfflineShell.verifyNow(c);
        if(!OfflineShell.ready()){requestValidation();HEALTH.wake();}
        retry(c);
    }
    private static long recoveryDelay(){
        return BridgeRecovery420.retry(transportReady(),validateRequested,OfflineShell.retryDelay(),HEALTH.retryDelay());
    }
    static boolean validating(){return validateRequested&&transportReady()&&!OfflineShell.ready();}
    private static synchronized void scheduleRecovery(Context c){
        if(recoveryWake!=null)recoveryWake.cancel(false);
        if(!enabled(c)||pairing!=null||OfflineShell.ready())return;
        boolean urgent=recoveryUrgent.getAndSet(false);
        if(urgent)lastCheck=0;
        long delay=urgent?250L:recoveryDelay()+100L;
        recoveryWake=WATCH.schedule(()->tick(c),delay,TimeUnit.MILLISECONDS);
    }
    private static volatile boolean lastLocalReady;
    private static volatile String status="Não pareado";
    private LocalAdbBridge(){}
    static boolean enabled(Context c){return !ZebraPassiveMode.enabled(c) && !AccessibilityDirectMode.enabled(c) && Build.VERSION.SDK_INT>=30 && prefs(c).getBoolean(PREF,false);}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);}
    // Operational readiness differs from transport readiness (APK installer still needs ADB).
    static boolean ready(){return pairing==null && (OfflineShell.ready() || transportReady());}
    static boolean transportReady(){Manager m=manager;return pairing==null && connected && m!=null && m.isConnected();}
    static String status(){return pairing==null && OfflineShell.ready()?
        (transportReady()?"Serviço local ativo · ADB disponível":"Serviço local ativo · ADB em espera"):
        validating()?"Verificando resposta do ADB":(transportReady()?"ADB conectado · serviço offline ainda não confirmado":status);}
    static void tick(Context context){
        Context c=context.getApplicationContext();
        DiagnosticMonitor.start(c);
        if(!enabled(c) || pairing())return;
        monitor(c);
        OfflineShell.tick(c);
        AdbNetworkWatch.start(c);
        boolean local=OfflineShell.ready();
        if(lastLocalReady&&!local){lastCheck=0;HEALTH.wake();}
        lastLocalReady=local;
        if(local){
            AdbWifiRecovery.transportHealthy();
            AdbConnectionNotice.clear(c);
            if(!AdbDemandPolicy.needsTransport(true,AdbWifiRecovery.pendingProvision(c),false)){
                // No discovery, reconnect, probe or intentional disconnect while the local agent is healthy.
                lastCheck=0;return;
            }
        }
        long now=SystemClock.elapsedRealtime();
        long delay=local&&transportReady()&&!validateRequested?30_000L:recoveryDelay();
        if(lastCheck!=0 && now-lastCheck<delay)return;
        if(!checking.compareAndSet(false,true))return;
        recoveryUrgent.set(false);lastCheck=now;
        IO.execute(()->{
            try{ensure(c);}catch(Exception | LinkageError ex){if(pairing==null){connectionFailure(c,ex);DiagnosticMonitor.backendResult(c,"Transporte ADB",false,"falha "+ex.getClass().getSimpleName());}}
            finally{
                try{if(enabled(c) && pairing==null){
                    if(!ready()){HEALTH.lost(SystemClock.elapsedRealtime());HEALTH.retryFailed();lastCheck=SystemClock.elapsedRealtime();}
                    else if(!validateRequested) HEALTH.healthy();
                    AdbConnectionNotice.update(c,HEALTH,ready());
                }}finally{
                    checking.set(false);
                    // No dependency on the 5s accessibility/UI tick for a failed bootstrap.
                    scheduleRecovery(c);
                }
            }
        });
    }
    // A refused local socket is a real agent loss. Queue recovery immediately,
    // even if the transport is still available, without replaying the failed scan.
    static void agentUnavailable(Context context,String reason){
        Context c=context.getApplicationContext();
        android.util.Log.w(TAG,"Agente local perdido: "+reason);
        DiagnosticMonitor.backendResult(c,"Agente local",false,"perda: "+reason);
        WATCH.execute(()->{
            if(!enabled(c)||pairing!=null||OfflineShell.ready())return;
            requestValidation();HEALTH.wake();lastCheck=0;recoveryUrgent.set(true);
            if(!checking.get())tick(c);
        });
    }
    static void debugStateChanged(Context context,boolean on){
        Context c=context.getApplicationContext();
        if(!enabled(c)||pairing!=null||OfflineShell.ready())return;
        // React to the actual Android settings event independently of the 10s
        // Wi-Fi callback debounce. A healthy local agent is never interrupted.
        WATCH.execute(()->{
            if(!enabled(c)||pairing!=null||OfflineShell.ready())return;
            if(on){HEALTH.wake();lastCheck=0;recoveryUrgent.set(true);if(!checking.get())tick(c);}
            else if(!ready()){lastCheck=0;if(!checking.get())tick(c);}
        });
    }
    static void retry(Context c){lastCheck=0;tick(c);}
    static void wakeIfUnavailable(Context c){
        // A real availability event or opening the app can bypass backoff, but
        // never forces an existing healthy transport or local agent to reconnect.
        if(!enabled(c)||pairing!=null||ready()||checking.get())return;
        HEALTH.wake();retry(c);
    }
    static void networkChanged(Context c,boolean available){
        if(ready())return;
        long now=SystemClock.elapsedRealtime();
        if(available && now-lastNetworkWake>=10_000L){lastNetworkWake=now;wakeIfUnavailable(c);}else tick(c);
    }
    static boolean tcpMode(Context c){return true;}
    static void selectTcpMode(Context c,boolean on){
        SharedPreferences.Editor e=prefs(c).edit().putBoolean(TCP_MODE,on);
        if(on)e.putBoolean(PREF,true);
        e.apply();HEALTH.wake();retry(c);
    }
    static boolean checking(){return checking.get() || pairing!=null;}
    // Only fixed permission grants, after consent and verified UID 2000. No LAN command path.
    private static void provisionRecovery(Context c,Manager m){
        if(!AdbWifiRecovery.shouldProvision(c))return;
        try{
            if(AdbWifiRecovery.provisionConsent(c) && !AdbWifiRecovery.hasGrant(c))command(m,"/system/bin/pm grant br.com.seridoplast.mlogbridge android.permission.WRITE_SECURE_SETTINGS",5000);
            if(AdbWifiRecovery.provisionConsent(c) && !AdbWifiRecovery.hasBackground(c) && c.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                command(m,"/system/bin/pm grant br.com.seridoplast.mlogbridge android.permission.ACCESS_BACKGROUND_LOCATION",5000);
        }catch(Exception ex){android.util.Log.w(TAG,"Autorização recuperação: "+ex.getClass().getSimpleName());}
        finally{AdbWifiRecovery.provisionResult(c);}
    }
    static void disable(Context context){
        synchronized(PAIR_LOCK){
            PairAttempt current=pairing;
            if(current!=null)finishPair(current,false,"Pareamento cancelado");
            prefs(context).edit().putBoolean(PREF,false).apply();connected=false;status="Desativado";
            HEALTH.reset();recoveryUrgent.set(false);AdbWifiRecovery.transportHealthy();validateRequested=false;lastLocalReady=false;AdbConnectionNotice.clear(context);
            stopMonitor(context);
            OfflineShell.disable(context);
        }
        IO.execute(()->{try{if(manager!=null)manager.disconnect();}catch(Exception ignored){}});
    }
    interface PairCallback{void done(boolean ok,String message);}
    private static final class PairAttempt {
        final PairCallback cb;
        volatile LocalAdbPairTransport transport;
        volatile ScheduledFuture<?> watchdog;
        PairAttempt(PairCallback cb){this.cb=cb;}
    }
    static boolean pairing(){return pairing!=null || LocalAdbPairService.searching();}
    // Cancel only this abandoned handshake. Keep stored keys, authorizations and the local agent.
    static void restartPairing(){
        PairAttempt current=pairing;
        if(current!=null)finishPair(current,false,"Pareamento reiniciado");
    }
    private static void finishPair(PairAttempt attempt,boolean ok,String message){
        synchronized(PAIR_LOCK){
            if(pairing!=attempt)return;
            pairing=null;status=message;
            if(!ok)connected=false;
            if(attempt.watchdog!=null)attempt.watchdog.cancel(false);
            if(attempt.transport!=null)attempt.transport.close();
        }
        attempt.cb.done(ok,message);
    }
    static void pair(Context context,String host,int port,String code,PairCallback cb){
        Context c=context.getApplicationContext();
        if(ZebraPassiveMode.enabled(c)||AccessibilityDirectMode.enabled(c)){cb.done(false,"Volte ao modo Agente local antes de parear.");return;}
        if(Build.VERSION.SDK_INT<30 || port<1 || port>65535 || code==null || !code.matches("[0-9]{6}")){cb.done(false,"Informe a porta de pareamento e o código de seis dígitos.");return;}
        final PairAttempt attempt=new PairAttempt(cb);
        synchronized(PAIR_LOCK){
            if(pairing!=null){cb.done(false,"Já existe uma tentativa de pareamento.");return;}
            pairing=attempt;connected=false;status="Pareando ADB (até 25 segundos)";
            HEALTH.reset();validateRequested=false;AdbConnectionNotice.clear(c);
            attempt.watchdog=WATCH.schedule(()->finishPair(attempt,false,"Tempo de pareamento esgotado. Gere um novo código."),25,TimeUnit.SECONDS);
        }
        IO.execute(()->{
            if(pairing!=attempt)return;
            try{
                Manager m=get(c);m.disconnect();
                if(pairing!=attempt)return;
                try(LocalAdbPairTransport transport=new LocalAdbPairTransport(host,port,18_000L)){
                    synchronized(PAIR_LOCK){if(pairing!=attempt)return;attempt.transport=transport;status="Pareando: autenticando com o Android";}
                    android.util.Log.i(TAG,"Pareamento: transporte local aberto; iniciando TLS");
                    boolean ok;
                    try{ok=m.pair("127.0.0.1",transport.port(),code);}
                    catch(Exception | LinkageError ex){
                        if(transport.timedOut())throw new java.net.SocketTimeoutException("Tempo de pareamento esgotado");
                        throw ex;
                    }
                    if(!ok || transport.timedOut())throw new IOException("Pareamento recusado ou expirado");
                }
                synchronized(PAIR_LOCK){
                    if(pairing!=attempt)return;
                    prefs(c).edit().putBoolean(PREF,true).remove(PORT).remove(HOST).apply();
                    android.util.Log.i(TAG,"Pareamento concluído; iniciando descoberta de conexão");
                    lastCheck=0;finishPair(attempt,true,"Pareado; procurando porta de conexão");
                }
                HEALTH.wake();retry(c);
            }catch(Exception | LinkageError ex){
                // Never log the pairing code, credentials or arbitrary exception messages.
                android.util.Log.w(TAG,"Pareamento falhou: "+ex.getClass().getSimpleName()+"; causa="+(ex.getCause()==null?"-":ex.getCause().getClass().getSimpleName()));
                String message=ex instanceof java.net.SocketTimeoutException?"Tempo de pareamento esgotado. Gere um novo código.":ex instanceof java.net.ConnectException?"Porta recusada. Confira a porta da janela de pareamento ou use IP:porta.":"Pareamento falhou: "+ex.getClass().getSimpleName()+". Gere um novo código.";
                finishPair(attempt,false,message);
            }
        });
    }
    static void setConnectionPort(Context c,String host,int port)throws IOException{
        if(port<1 || port>65535)throw new IOException("Porta inválida");
        LocalAdbPairTransport.localAddress(host);
        if(!enabled(c))throw new IOException("Pareie o ADB primeiro");
        prefs(c).edit().putInt(PORT,port).putString(HOST,host).putInt(BOOT,boot(c)).apply();retry(c);
    }
    private static void connectionFailure(Context c,Throwable ex){
        android.util.Log.w(TAG,"Conexão falhou: "+ex.getClass().getSimpleName());
        if(ex instanceof IOException && ("Identidade local ausente".equals(ex.getMessage()) ||
            "Chave de proteção indisponível".equals(ex.getMessage()))){
            DiagnosticMonitor.authorizationFailure(c,"Identidade ADB indisponível");
            failed("Identidade ADB indisponível · confira o pareamento");return;
        }
        if(isAuthorizationFailure(ex)){DiagnosticMonitor.authorizationFailure(c,"Falha de autenticação ADB");failed("Verifique a autorização do ADB no coletor");return;}
        failed("Pareado; conexão indisponível ("+ex.getClass().getSimpleName()+"). Aguardando recuperação automática.");
    }
    private static boolean verifiedShell(Manager m)throws Exception{
        // Short non-interactive shell, no PTY prompt or echoed command.
        AdbStream stream=m.openStream("shell:/system/bin/id -u");
        try{return readUntil(stream,"(?:^|\\n)2000\\n",5_000).contains("\n2000\n");}
        finally{try{stream.close();}catch(IOException ignored){}}
    }
    private static void markConnected(Context c,Manager m){
        connected=enabled(c)&&pairing==null;
        if(connected){validateRequested=false;HEALTH.healthy();AdbWifiRecovery.transportHealthy();status="Conectado";DiagnosticMonitor.backendResult(c,"Transporte ADB",true,"transporte autenticado");provisionRecovery(c,m);startOffline(c,m);}
    }
    private static void startOffline(Context c,Manager m){
        boolean failedLaunch=OfflineShell.ensure(c,fixed->command(m,fixed,3500).contains("\n__BRIDGE_RC_0\n"));
        if(failedLaunch && BridgeRecovery420.recheck(enabled(c),pairing!=null,OfflineShell.ready(),connected)){
            requestValidation();
            lastCheck=SystemClock.elapsedRealtime();
            DiagnosticMonitor.critical(c,"Agente sem resposta após tentativa. Verificando sessão ADB.");
        }
    }
    private static void ensure(Context c)throws Exception{
        if(LocalAdbPairService.searching())return;
        if(!enabled(c) || pairing!=null){connected=false;return;}
        boolean local=OfflineShell.confirm(c);
        if(local){HEALTH.healthy();AdbWifiRecovery.transportHealthy();}
        if(!AdbDemandPolicy.needsTransport(local,AdbWifiRecovery.pendingProvision(c),false)){
            return;
        }
        // Local-agent loss alone does not invalidate an authenticated transport.
        try{ensureTransport(c);}catch(Exception ex){
            // Authentication and unexpected failures must not trigger a radio reset.
            AdbWifiRecovery.transportUnavailable();
            throw ex;
        }
    }
    private static boolean isAuthorizationFailure(Throwable error){
        for(Throwable t=error;t!=null;t=t.getCause()){
            String name=t.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
            String msg=t.getMessage();msg=msg==null?"":msg.toLowerCase(java.util.Locale.ROOT);
            if(name.contains("unauthor")||name.contains("authenticat")||msg.contains("não autorizado")||msg.contains("unauthorized"))return true;
            if(t.getCause()==t)break;
        }
        return false;
    }
    // Only call on IO: service bootstrap, explicit provisioning, or verified APK install.
    private static void ensureTransport(Context c)throws Exception{
        if(LocalAdbPairService.searching())return;
        if(!enabled(c) || pairing!=null){connected=false;return;}
        try{AdbWifiRecovery.migrateLegacy(c);}catch(RuntimeException ex){android.util.Log.w(TAG,"Cadastro Wi-Fi indisponível");}
        Manager m=manager;
        // Preserve the already authenticated transport. A network callback or a
        // periodic tick is not a reason to open a shell or reconnect it.
        if(m!=null && m.isConnected() && connected){
            if(!validateRequested){status="Conectado";provisionRecovery(c,m);startOffline(c,m);return;}
            // An actual failed operation requests validation, not a replay.
            boolean ok=false;
            try{ok=verifiedShell(m);}catch(Exception ex){android.util.Log.w(TAG,"Validação ADB: "+ex.getClass().getSimpleName());}
            if(ok){markConnected(c,m);return;}
            if(m.isConnected() && !HEALTH.probeFailed()){
                status="Conectado · verificando resposta do ADB";
                // A second independent validation is scheduled on the next tick.
                lastCheck=0;return;
            }
        }
        if(connected){HEALTH.lost(SystemClock.elapsedRealtime());connected=false;}
        validateRequested=false;
        if(m!=null){try{m.disconnect();}catch(Exception ignored){}}
        if(tcpMode(c)){
            m=get(c);status="ADB TCP/IP: conectando";
            try{
                if(tryEndpoint(m,"127.0.0.1",5555) && verifiedShell(m)){
                    markConnected(c,m);
                    DiagnosticMonitor.critical(c,"ADB TCP/IP local autenticado");return;
                }
            }catch(Exception ex){android.util.Log.w(TAG,"TCP local indisponível: "+ex.getClass().getSimpleName());}
            try{m.disconnect();}catch(Exception ignored){}
            DiagnosticMonitor.critical(c,"TCP/IP indisponível; recuperação Wi-Fi");
        }
        if(pairing()||!enabled(c))return;
        if(!wifiAvailable(c)){AdbWifiRecovery.transportUnavailable();status="Aguardando conexão Wi-Fi";return;}
        if(!AdbWifiRecovery.wifiDebugOn(c)){
            AdbWifiRecovery.transportUnavailable();
            boolean requested=AdbWifiRecovery.recoverIfNeeded(c);
            if(requested)DiagnosticMonitor.critical(c,"Depuração Wi-Fi: reativação solicitada");
            if(!AdbWifiRecovery.wifiDebugOn(c)){
                status="Depuração Wi-Fi desligada · "+AdbWifiRecovery.status(c);return;
            }
        }
        m=get(c);
        status="Procurando ADB sem fio";
        int generation=boot(c);
        int old=prefs(c).getInt(PORT,0);
        String saved=prefs(c).getString(HOST,"127.0.0.1");
        boolean cached=Connection421.reusable(generation,prefs(c).getInt(BOOT,-1),old);
        if(cached && !pairing()){
            if(tryEndpoint(m,"127.0.0.1",old) ||
                (!"127.0.0.1".equals(saved) && tryEndpoint(m,saved,old))){
                if(!verifiedShell(m))throw new IOException("ADB não autorizado");
                markConnected(c,m);return;
            }
        }
        if(!enabled(c)||pairing())return;
        DiagnosticMonitor.critical(c,cached?"Porta salva indisponível · redescobrindo":"Descoberta da porta ADB deste boot");
        java.net.InetSocketAddress found=new LocalDiscovery421(c).find(c,HEALTH.discoveryTimeout());
        if(!enabled(c)||pairing())return;
        if(found!=null){
            String host=found.getAddress().getHostAddress();
            int port=found.getPort();
            if(tryEndpoint(m,host,port) || (!"127.0.0.1".equals(host) && tryEndpoint(m,"127.0.0.1",port))){
                if(!verifiedShell(m))throw new IOException("ADB não autorizado");
                prefs(c).edit().putInt(PORT,port).putString(HOST,host).putInt(BOOT,generation).apply();
                DiagnosticMonitor.critical(c,"mDNS local · sessão ADB confirmada");
                markConnected(c,m);return;
            }
        }
        status=found==null?"Aguardando anúncio ADB local":"Porta anunciada indisponível";
        android.util.Log.w(TAG,status);
        DiagnosticMonitor.critical(c,status);
        if(Connection421.mayRecover(enabled(c),pairing(),OfflineShell.ready(),transportReady(),
                                   wifiAvailable(c)&&AdbWifiRecovery.wifiDebugOn(c))){
            // Existing opt-in policy checks grant, enrolled network, repeated failures and cooldown.
            if(AdbWifiRecovery.staleTransportFailed(c)){
                status="Depuração reiniciada · procurando nova porta";
                DiagnosticMonitor.critical(c,status);
                prefs(c).edit().remove(BOOT).apply();
                HEALTH.wake();
            }
        }else AdbWifiRecovery.transportUnavailable();
    }
    private static boolean tryEndpoint(Manager m,String host,int port)throws Exception{
        if(port<1||port>65535)return false;
        try{
            LocalAdbPairTransport.localAddress(host);
            m.connect(host,port);
            if(m.isConnected())return true;
        }catch(Exception ex){if(isAuthorizationFailure(ex))throw ex;}
        m.disconnect();return false;
    }
    private static boolean wifiAvailable(Context c){
        try{
            android.net.ConnectivityManager cm=c.getSystemService(android.net.ConnectivityManager.class);
            if(cm==null)return true;
            for(android.net.Network n:cm.getAllNetworks()){
                android.net.NetworkCapabilities cap=cm.getNetworkCapabilities(n);
                if(cap!=null && cap.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI))return true;
            }
            return false;
        }catch(RuntimeException ex){return true;}
    }
    private static void failed(String message){if(connected)HEALTH.lost(SystemClock.elapsedRealtime());connected=false;validateRequested=false;if(pairing==null)status=message;try{if(manager!=null)manager.disconnect();}catch(Exception ignored){}}
    private static Manager get(Context c)throws Exception{if(manager==null)manager=new Manager(c);return manager;}
    private static <T> T submit(Callable<T> task,long ms)throws Exception{
        AtomicBoolean began=new AtomicBoolean();
        Future<T> f=IO.submit(()->{began.set(true);return task.call();});
        try{return f.get(ms,TimeUnit.MILLISECONDS);}
        catch(TimeoutException | InterruptedException ex){f.cancel(true);if(began.get())requestValidation();if(ex instanceof InterruptedException)Thread.currentThread().interrupt();throw ex;}
    }
    private static void requestValidation(){if(connected){validateRequested=true;lastCheck=0;}}
    private static void operationFailure(String message){
        Manager m=manager;
        if(m==null || !m.isConnected())failed(message);
        else {status="Conectado · operação sem confirmação";requestValidation();}
    }
    /** One atomic choice of backend for text+Enter; never replay uncertain operations. */
    static boolean scan(String code)throws Exception{return scan(code,()->true);}
    static boolean scan(String code,java.util.function.BooleanSupplier guard)throws Exception{
        if(!AdbScanMode.supported(code)||pairing!=null)return false;
        if(OfflineShell.ready())try{return OfflineShell.execute("SCAN:"+code,guard);}
        catch(OfflineShellProtocol.BeforeDispatch ex){if(!transportReady())throw ex;}
        // A fallback is allowed ONLY before the agent sent any operation byte.
        // Recheck on the ADB worker as well: a queued scan may outlive its focused field.
        return execute("/system/bin/input text '"+code+"' && sleep 0.11 && /system/bin/input keyevent 66",6000,guard);
    }
    static boolean volume(int x,int y,int pause)throws Exception{
        if(x<1||x>4096||y<1||y>4096||pause<1||pause>99||pairing!=null)return false;
        String local=OfflineShellProtocol.volume(x,y,pause);
        if(OfflineShell.ready() && OfflineShellProtocol.valid(local))try{return OfflineShell.execute(local);}
        catch(OfflineShellProtocol.BeforeDispatch ex){if(!transportReady())throw ex;}
        return execute(VolumeRecoveryTarget.shellSequence(x,y,pause),6000);
    }
    private static boolean execute(String fixed,long ms)throws Exception{return execute(fixed,ms,()->true);}
    private static boolean execute(String fixed,long ms,java.util.function.BooleanSupplier guard)throws Exception{
        if(!transportReady())return false;
        return submit(()->{if(!transportReady()||!guard.getAsBoolean())return false;try{return command(manager,fixed,ms).contains("\n__BRIDGE_RC_0\n");}catch(Exception ex){operationFailure("ADB desconectado");throw ex;}},ms+1500);
    }
    // Legacy shell streams can throw IOException at normal EOF. Only accept explicit exit marker.
    private static String command(Manager m,String fixed,long ms)throws Exception{
        if(m==null)throw new IOException("ADB ausente");
        // Send the command over the stream instead of putting it in the OPEN destination.
        AdbStream s=m.openStream("shell:");
        try{
            OutputStream out=s.openOutputStream();
            out.write((fixed+"; printf '\\n__BRIDGE_RC_%s\\n' $?; exit\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
            return readUntil(s,"(?:^|\\n)__BRIDGE_RC_[0-9]+\\n",ms);
        }finally{try{s.close();}catch(IOException ignored){/* A confirmed exit marker remains valid. */}}
    }
    private static String readUntil(AdbStream s,String marker,long ms)throws Exception{
        java.util.regex.Pattern pattern=java.util.regex.Pattern.compile(marker);
        long deadline=SystemClock.elapsedRealtime()+ms;ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buf=new byte[4096];
        while(SystemClock.elapsedRealtime()<deadline){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            int available;try{available=s.available();}catch(IOException e){break;}
            if(available<=0){if(s.isClosed())break;Thread.sleep(15);continue;}
            int n=s.read(buf,0,Math.min(buf.length,available));if(n<=0)break;
            bytes.write(buf,0,n);if(bytes.size()>65536)throw new IOException("Resposta ADB excedida");
            String out=bytes.toString("UTF-8").replace("\r","");
            if(pattern.matcher(out).find())return "\n"+out;
        }
        String out=bytes.toString("UTF-8").replace("\r","");
        if(pattern.matcher(out).find())return "\n"+out;
        throw new IOException("ADB sem confirmação");
    }
    /** Only the updater calls this, after package/version/pinned signer verification. */
    static boolean installBridge(Context context,File apk,boolean fleet)throws Exception{
        Context c=context.getApplicationContext();
        if(!enabled(c) || apk==null || !apk.isFile())return false;
        long size=apk.length();if(size<51200 || size>120L*1024*1024)return false;
        return submit(()->{
            try{
                if(!enabled(c)||pairing()||(fleet&&!BridgeIdleInstallWorker.isCollectorIdle(c)))return false;
                boolean debugWasOn=AdbWifiRecovery.wifiDebugOn(c);
                if(connected)validateRequested=true;
                ensureTransport(c);
                // Reactivation of authorized Wi-Fi debugging is asynchronous on Android.
                if(!transportReady()&&!debugWasOn&&wifiAvailable(c)){
                    long deadline=SystemClock.elapsedRealtime()+10_000L;
                    while(enabled(c)&&pairing==null&&!AdbWifiRecovery.wifiDebugOn(c)&&SystemClock.elapsedRealtime()<deadline)Thread.sleep(500);
                    if(AdbWifiRecovery.wifiDebugOn(c))ensureTransport(c);
                }
                if(!transportReady()||(fleet&&!BridgeIdleInstallWorker.isCollectorIdle(c)))return false;
                try(AdbStream stream=manager.openStream("exec:/system/bin/pm install -r -S "+size);InputStream in=new FileInputStream(apk)){
                    OutputStream out=stream.openOutputStream();byte[] buf=new byte[4096];int n;
                    while((n=in.read(buf))!=-1){if(Thread.currentThread().isInterrupted())throw new InterruptedException();out.write(buf,0,n);}
                    out.flush();return readUntil(stream,"(?:^|\\n)Success\\n",120_000L).contains("\nSuccess\n");
                }catch(Exception ex){operationFailure("Instalação ADB sem confirmação");throw ex;}
            }catch(Exception ex){if(!transportReady() && pairing==null)connectionFailure(c,ex);throw ex;}
            
        },180_000L);
    }
    /** A software RSA identity is required by TLS; encrypted at rest using AndroidKeyStore AES. */
    private static final class Manager extends AbsAdbConnectionManager{
        private final PrivateKey key;private final Certificate cert;
        Manager(Context c)throws Exception{
            setApi(Build.VERSION.SDK_INT);setTimeout(5,TimeUnit.SECONDS);setThrowOnUnauthorised(true);
            KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
            android.util.AtomicFile file=new android.util.AtomicFile(new File(c.getNoBackupFilesDir(),"adb_identity_v3619.bin"));
            boolean existing=file.getBaseFile().exists() || new File(file.getBaseFile().getPath()+".bak").exists();
            if(!ks.containsAlias(KEY)){
                if(existing)throw new IOException("Chave de proteção indisponível");
                KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
                gen.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());gen.generateKey();
            }
            SecretKey wrapping=(SecretKey)ks.getKey(KEY,null);
            if(existing){
                byte[] blob=file.readFully();if(blob.length<29 || blob.length>16384)throw new IOException("Identidade ADB inválida");
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.DECRYPT_MODE,wrapping,new GCMParameterSpec(128,blob,0,12));
                try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(cipher.doFinal(blob,12,blob.length-12)))){
                    int n=in.readInt();if(n<=0||n>8192)throw new IOException("Chave inválida");byte[] k=new byte[n];in.readFully(k);
                    key=KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(k));cert=CertificateFactory.getInstance("X.509").generateCertificate(in);
                }
            }else{
                if(pairing==null && (prefs(c).getBoolean("adb_identity_confirmed_421",false) || !prefs(c).getBoolean(TCP_MODE,false) || prefs(c).contains(PORT)))
                    throw new IOException("Identidade local ausente");
                KeyPairGenerator gen=KeyPairGenerator.getInstance("RSA");gen.initialize(2048);KeyPair pair=gen.generateKeyPair();key=pair.getPrivate();
                X500Name name=new X500Name("CN=MLOG Bridge local");long now=System.currentTimeMillis();
                cert=new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(name,new BigInteger(120,new SecureRandom()).add(BigInteger.ONE),new Date(now-86400000L),new Date(now+10L*365*86400000L),name,pair.getPublic()).build(new JcaContentSignerBuilder("SHA256withRSA").build(key)));
                ByteArrayOutputStream bytes=new ByteArrayOutputStream();DataOutputStream data=new DataOutputStream(bytes);byte[] pk=key.getEncoded();data.writeInt(pk.length);data.write(pk);data.write(cert.getEncoded());data.flush();
                Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,wrapping);byte[] encrypted=cipher.doFinal(bytes.toByteArray());
                FileOutputStream out=file.startWrite();try{out.write(cipher.getIV());out.write(encrypted);file.finishWrite(out);}catch(Exception ex){file.failWrite(out);throw ex;}
            }
            prefs(c).edit().putBoolean("adb_identity_confirmed_421",true).apply();
        }
        @Override protected PrivateKey getPrivateKey(){return key;}
        @Override protected Certificate getCertificate(){return cert;}
        @Override protected String getDeviceName(){return "MLOG Scanner Bridge";}
    }
}
