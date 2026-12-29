package br.com.seridoplast.mlogbridge;
import android.content.Context;
import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class LocalAdbApkInstaller {
    private static final AtomicBoolean INSTALLING=new AtomicBoolean();
    private LocalAdbApkInstaller(){}
    static boolean available(Context c){return LocalAdbBridge.enabled(c);}
    /** Separate LAN APK cache; no dependency on the manual GitHub selection. */
    static void installFleet(Context context, File apk, String tag) throws Exception {
        if(!INSTALLING.compareAndSet(false,true))throw new IllegalStateException("Outra instalação em andamento");
        try{
            long code=GitHubReleaseVersion.versionCode(tag);
            if(code<=GitHubReleaseUpdater.code(context.getPackageManager().getPackageInfo(context.getPackageName(),0)))throw new SecurityException("Versão não é superior à instalada");
            GitHubReleaseUpdater.verifyApk(context.getPackageManager(),context.getPackageName(),apk,code,tag.substring(1));
            if(!available(context) || !BridgeIdleInstallWorker.isCollectorIdle(context))throw new IllegalStateException("Aguardando ADB e coletor livre");
            if(!LocalAdbBridge.installBridge(context,apk,true))throw new IOException("Instalação sem confirmação");
        }finally{INSTALLING.set(false);}
    }

}
