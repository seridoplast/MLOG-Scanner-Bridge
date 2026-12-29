package br.com.seridoplast.mlogbridge;
import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.*;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.TimeUnit;

/** Automatically installs only the exact admin-targeted job, never a catalog release. */
public final class FleetUpdateWorker extends Worker {
    public FleetUpdateWorker(@NonNull Context c,@NonNull WorkerParameters p){super(c,p);}
    static void offer(Context c,JSONObject j){
        CentralUpdateClient423.Job job=new CentralUpdateClient423.Job(j);
        if(job.manual||!CentralUpdatePolicy423.job(job.id,job.device,OrderNotesClient.deviceId(c))||
            !CentralUpdatePolicy423.release(job.hash,job.tag,-1))return;
        OneTimeWorkRequest w=new OneTimeWorkRequest.Builder(FleetUpdateWorker.class)
            .setInputData(new Data.Builder().putString("job",job.id).putString("hash",job.hash).putString("tag",job.tag).build())
            .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR,30,TimeUnit.SECONDS).build();
        WorkManager.getInstance(c).enqueueUniqueWork("fleet_apk_"+job.id,ExistingWorkPolicy.KEEP,w);
    }
    @NonNull @Override public Result doWork(){
        Context c=getApplicationContext();File apk=null;CentralUpdateClient423.Job job;
        try{
            JSONObject input=new JSONObject().put("id",getInputData().getString("job")).put("packageId",getInputData().getString("hash"))
                .put("tag",getInputData().getString("tag")).put("deviceId",OrderNotesClient.deviceId(c));
            job=new CentralUpdateClient423.Job(input);
        }catch(Exception ex){return Result.failure();}
        if(!CentralUpdatePolicy423.job(job.id,job.device,OrderNotesClient.deviceId(c))||!CentralUpdatePolicy423.release(job.hash,job.tag,-1))return Result.failure();
        try{
            if(GitHubReleaseVersion.versionCode(job.tag)<=CentralUpdateClient423.installed(c)){
                new File(new File(c.getFilesDir(),"fleet-updates"),job.hash+".apk").delete();return Result.success();
            }
            CentralUpdateClient423.status(c,job,"waiting","Aguardando coletor livre e ADB autorizado");
            if(!LocalAdbApkInstaller.available(c)||!BridgeIdleInstallWorker.isCollectorIdle(c))return Result.retry();
            apk=CentralUpdateClient423.download(c,job,new File(c.getFilesDir(),"fleet-updates"),this::isStopped);
            if(isStopped()||!LocalAdbApkInstaller.available(c)||!BridgeIdleInstallWorker.isCollectorIdle(c)){
                CentralUpdateClient423.status(c,job,"waiting","APK verificado; aguardando coletor livre");return Result.retry();
            }
            CentralUpdateClient423.verify(c,job,apk);
            // This request is an atomic check of authorization immediately before invoking the installer.
            CentralUpdateClient423.status(c,job,"installing","Instalando "+job.tag);
            LocalAdbApkInstaller.installFleet(c,apk,job.tag);
            apk.delete();return Result.success();
        }catch(SecurityException ex){
            if(apk!=null)apk.delete();
            try{CentralUpdateClient423.status(c,job,"rejected",ex.getMessage());}catch(Exception ignored){}
            return Result.failure();
        }catch(Exception ex){
            if(ex instanceof CentralUpdateClient423.HttpFailure && ((CentralUpdateClient423.HttpFailure)ex).revoked()){
                new File(new File(c.getFilesDir(),"fleet-updates"),job.hash+".apk").delete();return Result.success();
            }
            try{CentralUpdateClient423.status(c,job,"retry","Nova tentativa: "+ex.getMessage());}catch(Exception ignored){}
            return Result.retry();
        }
    }
}
