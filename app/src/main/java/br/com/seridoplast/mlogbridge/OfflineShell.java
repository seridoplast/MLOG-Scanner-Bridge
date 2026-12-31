package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Separate health/command path: never waits for ADB discovery or Wi-Fi. */
final class OfflineShell {
    private static final String PORT="offline_shell_port_v3628", KEY="offline_shell_key_v3628";
    private static final ExecutorService WATCH=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"bridge-offline-watch");t.setDaemon(true);return t;});
    private static final AtomicBoolean probing=new AtomicBoolean();
    private static final Object RPC=new Object();
    private static volatile boolean ready;
    private static volatile int missedProbes;
    private static volatile Context app;
    private static final AgentRecoveryPolicy RESTART=new AgentRecoveryPolicy();
    private static volatile long lastProbe=-1;
    private OfflineShell(){}
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);}
    static long retryDelay(){return RESTART.delay();}
    static boolean ready(){Context c=app;return ready && c!=null && LocalAdbBridge.enabled(c);}
    static void verifyNow(Context c){lastProbe=-1;tick(c);}
    static void tick(Context c){
        app=c.getApplicationContext();
        if(!LocalAdbBridge.enabled(app)){ready=false;return;}
        long now=SystemClock.elapsedRealtime();if(lastProbe>=0 && now-lastProbe<BridgeRecovery420.probeInterval(missedProbes))return;
        if(!probing.compareAndSet(false,true))return;
        WATCH.execute(()->{try{synchronized(RPC){if(LocalAdbBridge.enabled(app))probe(app);else ready=false;}}finally{lastProbe=SystemClock.elapsedRealtime();probing.set(false);}});
    }
    // IO thread only. Reuse the saved loopback agent after app restart BEFORE
    // attempting discovery or turning wireless debugging back on.
    static boolean confirm(Context c){
        app=c.getApplicationContext();
        synchronized(RPC){return probe(app);}
    }
    private static boolean probe(Context c){
        boolean ok=false,refused=false;String reason="ping_sem_resposta";
        try{ok=LocalAdbBridge.enabled(c)&&call(c,OfflineShellProtocol.PING,1200);}
        catch(Exception ex){reason=ex.getClass().getSimpleName();for(Throwable t=ex;t!=null&&t!=t.getCause();t=t.getCause())if(t instanceof java.net.ConnectException){refused=true;break;}}
        boolean wasReady=ready;
        if(ok){
            ready=true;missedProbes=0;RESTART.healthy();
            if(!wasReady){android.util.Log.i("BridgeOffline","Agente local confirmado");DiagnosticMonitor.backendResult(c,"Agente local",true,"agente local confirmado");}
        }else if(!LocalAdbBridge.enabled(c)||refused||++missedProbes>=2){
            ready=false;
            if(wasReady&&LocalAdbBridge.enabled(c)){RESTART.healthy();LocalAdbBridge.agentUnavailable(c,refused?"conexao_local_recusada":reason);}
        }
        return ready;
    }
    private static boolean call(Context c,String request,int timeout)throws Exception{
        SharedPreferences p=prefs(c);int port=p.getInt(PORT,0);String secret=p.getString(KEY,"");
        if(port<30000||port>55000||secret.isEmpty())return false;
        return OfflineShellProtocol.call(port,OfflineShellProtocol.key(secret),request,timeout);
    }
    interface Launcher{boolean launch(String fixed)throws Exception;}
    /** Called only after UID 2000 has been verified over authorized ADB. */
    // True only if a launch was actually attempted and left the agent unavailable.
    static boolean ensure(Context c,Launcher launcher){
        app=c.getApplicationContext();if(!LocalAdbBridge.enabled(app)||ready())return false;
        synchronized(RPC){
            if(!LocalAdbBridge.enabled(app)||probe(app))return false;
            long now=SystemClock.elapsedRealtime();if(!RESTART.mayLaunch(now))return false;RESTART.launched(now);
            DiagnosticMonitor.critical(c,"Tentativa de inicialização do agente local");
            boolean attempted=false;
            try{
                SharedPreferences p=prefs(app);int port=p.getInt(PORT,0);String secret=p.getString(KEY,"");
                if(port<30000||port>55000||!secret.matches("[0-9a-f]{64}")){
                    port=30000+new SecureRandom().nextInt(25001);secret=OfflineShellProtocol.hex(OfflineShellProtocol.nonce());
                    if(!p.edit().putInt(PORT,port).putString(KEY,secret).commit())return false;
                }
                String apk=app.getApplicationInfo().sourceDir;
                if(apk==null||!apk.startsWith("/data/app/")||!apk.matches("[A-Za-z0-9_./=+~-]+\\.apk"))return false;
                // Key is passed on stdin (not the agent's argv). Redirect output and detach
                // from the ADB shell session so loss of the transport need not kill the agent.
                String fixed="printf '%s\\n' '"+secret+"' | CLASSPATH='"+apk+"' /system/bin/setsid /system/bin/nohup /system/bin/app_process /system/bin br.com.seridoplast.mlogbridge.OfflineShellAgent "+port+" >/dev/null 2>&1 &";
                // Existing command() appends a semicolon; terminate with a harmless command.
                attempted=true;
                boolean launched=launcher.launch(fixed+" true");
                if(!launched)DiagnosticMonitor.critical(c,"Comando de inicialização sem confirmação");
                for(int i=0;i<8 && LocalAdbBridge.enabled(app);i++){
                    if(probe(app))return false;Thread.sleep(150L);
                }
                android.util.Log.w("BridgeOffline","Serviço local ainda não confirmado; ADB permanece disponível.");
                DiagnosticMonitor.critical(c,"Agente ainda não confirmado após inicialização");
            }catch(Exception ex){if(ex instanceof InterruptedException)Thread.currentThread().interrupt();android.util.Log.w("BridgeOffline","Inicialização local não confirmada: "+ex.getClass().getSimpleName());DiagnosticMonitor.critical(c,"Falha ao inicializar agente: "+ex.getClass().getSimpleName());}
            return attempted;
        }
    }
    static boolean execute(String request)throws Exception{return execute(request,()->true);}
    static boolean execute(String request,java.util.function.BooleanSupplier guard)throws Exception{
        synchronized(RPC){
            Context c=app;if(c==null||!LocalAdbBridge.enabled(c)||!ready)throw new OfflineShellProtocol.BeforeDispatch(new IOException("Serviço local indisponível"));
            // A health check may have held the RPC lock; validate focus after acquiring it.
            // Cancellation is not a connection failure and must never trigger a fallback.
            if(!guard.getAsBoolean())return false;
            try{return call(c,request,6500);}catch(Exception ex){boolean wasReady=ready;ready=false;missedProbes=2;if(wasReady){RESTART.healthy();LocalAdbBridge.agentUnavailable(c,ex.getClass().getSimpleName());}throw ex;}
        }
    }
    static void disable(Context c){
        ready=false;Context context=c.getApplicationContext();
        WATCH.execute(()->{synchronized(RPC){if(LocalAdbBridge.enabled(context))return;
            try{call(context,OfflineShellProtocol.STOP,1200);}catch(Exception ignored){}
            prefs(context).edit().remove(PORT).remove(KEY).apply();ready=false;RESTART.healthy();lastProbe=-1;
        }});
    }
}
