package br.com.seridoplast.mlogbridge;

import android.app.*;
import android.content.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import java.io.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit, time-limited screen capture using Android's consent dialog. No audio. */
public final class DiagnosticRecordingService extends Service {
    static final long DURATION=600_000L;
    static final String STOP="br.com.seridoplast.mlogbridge.STOP_DIAGNOSTIC";
    private static final int ID=40510;
    private static final AtomicBoolean active=new AtomicBoolean();
    private static volatile long started;
    private final Handler main=new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private MediaRecorder recorder;
    private VirtualDisplay display;
    private File video,logs,telemetry;
    private boolean recorderStarted;
    private volatile boolean finishing;
    private volatile java.lang.Process logcat;
    private Thread logThread;
    private static final String CHANNEL="bridge_diagnostic";
    static boolean busy(){return active.get();}
    static String progress(Context c){
        if(!busy())return DiagnosticArchive.status(c);
        long remain=Math.max(0,DURATION-(SystemClock.elapsedRealtime()-started))/1000;
        return "Gravando diagnóstico · "+String.format(java.util.Locale.ROOT,"%02d:%02d",remain/60,remain%60)+" restantes";
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&STOP.equals(intent.getAction())){finish("Interrompido pelo operador");return START_NOT_STICKY;}
        if(intent==null||!active.compareAndSet(false,true)){if(!active.get())stopSelf();return START_NOT_STICKY;}
        started=SystemClock.elapsedRealtime();
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Diagnóstico em andamento",NotificationManager.IMPORTANCE_LOW));
            PendingIntent cancel=PendingIntent.getService(this,ID,new Intent(this,DiagnosticRecordingService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ui_pulse).setContentTitle("MLOG Bridge · gravando diagnóstico")
                .setContentText("Tela e registros por até 10 minutos, sem áudio").setOngoing(true).addAction(new Notification.Action.Builder(null,"Encerrar",cancel).build()).build();
            if(Build.VERSION.SDK_INT>=29)startForeground(ID,n,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);else startForeground(ID,n);
            Intent consent=Build.VERSION.SDK_INT>=33?intent.getParcelableExtra("consent",Intent.class):intent.getParcelableExtra("consent");
            if(consent==null)throw new IOException("Consentimento ausente");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,consent);
            if(projection==null)throw new IOException("Captura indisponível");
            projection.registerCallback(new MediaProjection.Callback(){@Override public void onStop(){finish("Captura encerrada pelo Android");}},main);
            File d=DiagnosticArchive.dir(this);video=new File(d,"tela.mp4");logs=new File(d,"bridge.log");telemetry=new File(d,"estado.log");
            video.delete();logs.delete();telemetry.delete();
            DisplayMetrics dm=new DisplayMetrics();getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
            double scale=Math.min(1d,720d/Math.min(dm.widthPixels,dm.heightPixels));int w=Math.max(2,((int)(dm.widthPixels*scale)/2)*2),h=Math.max(2,((int)(dm.heightPixels*scale)/2)*2);
            recorder=new MediaRecorder();recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);recorder.setVideoSize(w,h);recorder.setVideoFrameRate(12);recorder.setVideoEncodingBitRate(650000);
            recorder.setMaxFileSize(65L*1024*1024);recorder.setOutputFile(video.getAbsolutePath());
            recorder.setOnInfoListener((r,what,extra)->{if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)main.post(()->finish("Limite de espaço atingido"));});
            recorder.setOnErrorListener((r,what,extra)->main.post(()->finish("Erro do gravador")));
            recorder.prepare();display=projection.createVirtualDisplay("BridgeDiagnostic",w,h,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,recorder.getSurface(),null,main);
            recorder.start();recorderStarted=true;startLogs();main.post(sample);main.postDelayed(()->finish("10 minutos concluídos"),DURATION);
        }catch(Exception e){finish("Falha ao iniciar captura: "+e.getClass().getSimpleName());}
        return START_NOT_STICKY;
    }
    private void startLogs(){
        logThread=new Thread(()->{
            try{
                java.lang.Process p=new ProcessBuilder("/system/bin/logcat","-v","threadtime","-T","1","--pid="+android.os.Process.myPid(),"-s","BridgeLocalADB","BridgeOffline","BridgeReceipt","BridgeProductivity","MLOGBridge").redirectErrorStream(true).start();
                logcat=p;
                try(BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream()));BufferedWriter out=new BufferedWriter(new FileWriter(logs))){
                    String line;long written=0;
                    while((line=in.readLine())!=null&&active.get()&&!finishing&&written<3L*1024*1024){
                        // Do not dump settings, keys, credentials or other application logcat.
                        String lower=line.toLowerCase(java.util.Locale.ROOT);
                        if(lower.contains("password")||lower.contains("senha")||lower.contains("token")||lower.contains("secret"))continue;
                        out.write(line);out.newLine();written+=line.length()+1;
                    }
                }finally{p.destroy();}
            }catch(Exception ignored){}
        },"bridge-diagnostic-log");logThread.setDaemon(true);logThread.start();
    }
    private final Runnable sample=new Runnable(){public void run(){
        if(finishing||!active.get()||telemetry==null)return;
        try(BufferedWriter out=new BufferedWriter(new FileWriter(telemetry,true))){
            out.write(System.currentTimeMillis()+" ADB="+LocalAdbBridge.status()+" | depuração="+AdbWifiRecovery.wifiDebugOn(DiagnosticRecordingService.this)
                +" | recuperação="+AdbWifiRecovery.status(DiagnosticRecordingService.this)+" | Zebra="+ZebraPassiveMode.enabled(DiagnosticRecordingService.this)
                +" | Central="+OrderNotesClient.connectionStatus(DiagnosticRecordingService.this)+" | MLOG="+MlogFocusAccessibilityService.mlogForeground()+"\n");
        }catch(Exception ignored){}
        main.postDelayed(this,5000L);
    }};
    private void finish(String reason){
        if(finishing||!active.get())return;finishing=true;main.removeCallbacksAndMessages(null);
        long duration=SystemClock.elapsedRealtime()-started;
        if(recorder!=null){try{if(recorderStarted)recorder.stop();else if(video!=null)video.delete();}catch(Exception e){if(video!=null)video.delete();}try{recorder.release();}catch(Exception ignored){}}
        if(display!=null)display.release();if(projection!=null)try{projection.stop();}catch(Exception ignored){}
        if(logcat!=null)logcat.destroy();
        Context c=getApplicationContext();
        // Finalize and replace only after the new ZIP is complete. Keep the last good ZIP if it fails.
        new Thread(()->{
            try{
                if(logThread!=null)logThread.join(1500L);
                if(video==null&&logs==null&&telemetry==null){DiagnosticArchive.status(c,reason+" · sem captura; ZIP anterior preservado.");return;}
                String summary="MLOG Bridge 4.0.5\nDuração ms: "+duration+"\nResultado: "+reason+"\nColetor: "+OrderNotesClient.deviceName(c)+"\nAndroid: "+Build.VERSION.RELEASE+"\nModelo: "+Build.MODEL+"\nVídeo: "+(video!=null&&video.isFile()?"presente":"indisponível")+"\nSem áudio.\n";
                DiagnosticArchive.finish(c,video,logs,telemetry,summary);
            }catch(Exception e){DiagnosticArchive.status(c,"Falha ao salvar diagnóstico · ZIP anterior preservado.");}
            finally{
                for(File f:new File[]{video,logs,telemetry})if(f!=null)f.delete();
                active.set(false);DiagnosticArchive.retry(c);main.post(()->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
            }
        },"bridge-diagnostic-save").start();
    }
    @Override public void onDestroy(){if(active.get()&&!finishing)finish("Serviço encerrado");super.onDestroy();}
}
