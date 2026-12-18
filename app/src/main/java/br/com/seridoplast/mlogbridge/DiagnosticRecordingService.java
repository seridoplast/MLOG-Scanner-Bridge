package br.com.seridoplast.mlogbridge;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/** One explicitly authorized capture, up to 10 minutes; manual log monitoring
 * continues in a visible foreground service until the user ends the session. */
public final class DiagnosticRecordingService extends Service {
    static final long DURATION=600_000L;
    static final String STOP="br.com.seridoplast.mlogbridge.STOP_DIAGNOSTIC";
    private static final int ID=40510;
    private static final String CHANNEL="bridge_diagnostic";
    private static final AtomicBoolean active=new AtomicBoolean();
    private static volatile long started;
    private static volatile boolean videoRunning;
    private static volatile DiagnosticRecordingService current;
    static void checkDeadline(){
        DiagnosticRecordingService service=current;
        if(service!=null&&videoRunning&&SystemClock.elapsedRealtime()-started>=DURATION)
            service.main.post(()->service.endVideo("Limite de 10 minutos atingido"));
    }
    private final Handler main=new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private MediaRecorder recorder;
    private VirtualDisplay display;
    private File video;
    private boolean recorderStarted,videoClosed,finishing,manualStarted;
    private String videoResult="não iniciado";
    static boolean busy(){return active.get();}
    static String progress(Context c){
        if(!busy())return "Nenhum diagnóstico manual em andamento.";
        if(!videoRunning)return "Monitorando logs · "+DiagnosticMonitor.elapsed()+" · vídeo encerrado. Toque em Encerrar diagnóstico quando terminar.";
        long remain=Math.max(0,DURATION-(SystemClock.elapsedRealtime()-started))/1000;
        return "Gravando tela · "+String.format(Locale.ROOT,"%02d:%02d",remain/60,remain%60)+" restantes · logs ativos";
    }
    @Override public IBinder onBind(Intent intent){return null;}
    private Notification notification(boolean recording){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Diagnóstico em andamento",NotificationManager.IMPORTANCE_LOW));
        PendingIntent cancel=PendingIntent.getService(this,ID,new Intent(this,DiagnosticRecordingService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ui_pulse)
            .setContentTitle(recording?"MLOG Bridge · gravando diagnóstico":"MLOG Bridge · monitorando logs")
            .setContentText(recording?"Tela por até 10 minutos, sem áudio":"Vídeo encerrado. Logs até você encerrar.")
            .setOngoing(true).addAction(new Notification.Action.Builder(null,"Encerrar diagnóstico",cancel).build()).build();
    }
    private void foreground(boolean recording){
        Notification n=notification(recording);
        if(Build.VERSION.SDK_INT>=34)startForeground(ID,n,recording?ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION:ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else if(Build.VERSION.SDK_INT>=29)startForeground(ID,n,recording?ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION:0);
        else startForeground(ID,n);
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if(intent!=null&&STOP.equals(intent.getAction())){if(active.get())finish("Interrompido pelo operador");else stopSelf();return START_NOT_STICKY;}
        if(intent==null||!active.compareAndSet(false,true)){if(!active.get())stopSelf();return START_NOT_STICKY;}
        try{
            foreground(true);
        }catch(RuntimeException ex){
            active.set(false);DiagnosticArchive.status(this,"Android não permitiu iniciar o diagnóstico manual.");stopSelf();return START_NOT_STICKY;
        }
        current=this;DiagnosticMonitor.beginManual(this);manualStarted=true;
        try{
            Intent consent=Build.VERSION.SDK_INT>=33?intent.getParcelableExtra("consent",Intent.class):intent.getParcelableExtra("consent");
            if(consent==null)throw new IllegalStateException("Consentimento ausente");
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,consent);
            if(projection==null)throw new IllegalStateException("Captura indisponível");
            projection.registerCallback(new MediaProjection.Callback(){@Override public void onStop(){endVideo("Captura encerrada pelo Android");}},main);
            video=new File(DiagnosticArchive.dir(this),"tela.mp4");video.delete();
            DisplayMetrics dm=new DisplayMetrics();getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(dm);
            // Some collectors exceed the requested bitrate. Reduce resolution and
            // frame rate; the hard size limit preserves server compatibility.
            double scale=Math.min(1d,480d/Math.min(dm.widthPixels,dm.heightPixels));
            int w=Math.max(2,((int)(dm.widthPixels*scale)/2)*2),h=Math.max(2,((int)(dm.heightPixels*scale)/2)*2);
            recorder=new MediaRecorder();recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            recorder.setVideoSize(w,h);recorder.setVideoFrameRate(8);recorder.setVideoEncodingBitRate(320000);
            recorder.setMaxDuration((int)DURATION);recorder.setMaxFileSize(64L*1024*1024);recorder.setOutputFile(video.getAbsolutePath());
            recorder.setOnInfoListener((r,what,extra)->{if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)main.post(()->endVideo("Limite de espaço do vídeo atingido"));else if(what==MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED)main.post(()->endVideo("Limite de 10 minutos atingido"));});
            recorder.setOnErrorListener((r,what,extra)->main.post(()->endVideo("Erro do gravador")));
            recorder.prepare();display=projection.createVirtualDisplay("BridgeDiagnostic",w,h,dm.densityDpi,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,recorder.getSurface(),null,main);
            recorder.start();recorderStarted=true;started=SystemClock.elapsedRealtime();videoRunning=true;
            main.postDelayed(()->endVideo("Limite de 10 minutos atingido"),DURATION);
        }catch(Exception ex){endVideo("Falha ao iniciar captura: "+ex.getClass().getSimpleName());}
        return START_NOT_STICKY;
    }
    private void endVideo(String reason){
        if(videoClosed||!active.get())return;
        videoClosed=true;videoRunning=false;videoResult=reason+(recorderStarted?" · janela de captura="+(SystemClock.elapsedRealtime()-started)+" ms":"");
        main.removeCallbacksAndMessages(null);
        if(recorder!=null){
            try{if(recorderStarted)recorder.stop();else if(video!=null)video.delete();}
            catch(Exception ex){videoResult+=" (encerramento do gravador; MP4 será validado)";}
            try{recorder.release();}catch(Exception ignored){}recorder=null;
        }
        if(display!=null){display.release();display=null;}
        if(projection!=null){try{projection.stop();}catch(Exception ignored){}projection=null;}
        if(manualStarted)DiagnosticMonitor.videoEnded(this,videoResult,finishing?null:video);
        if(!finishing){
            try{foreground(false);}
            catch(RuntimeException ex){finish("Android encerrou o serviço de logs após o vídeo");}
        }
    }
    private void finish(String reason){
        if(finishing||!active.get())return;finishing=true;current=null;
        if(!videoClosed)endVideo(reason);
        if(manualStarted){
            DiagnosticMonitor.finishManual(this,video,reason+" · vídeo: "+videoResult,()->{
                active.set(false);DiagnosticArchive.retry(getApplicationContext());
                main.post(()->{stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
            });
        }else{active.set(false);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    }
    @Override public void onDestroy(){
        if(active.get()&&!finishing)finish("Serviço encerrado pelo Android");
        super.onDestroy();
    }
}
