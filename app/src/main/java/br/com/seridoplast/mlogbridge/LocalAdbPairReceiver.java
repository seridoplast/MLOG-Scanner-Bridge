package br.com.seridoplast.mlogbridge;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

/** UI entry point; all discovery and direct replies belong to the short-lived service. */
final class LocalAdbPairReceiver {
    private LocalAdbPairReceiver() {}
    static void showPairing(Activity a) {
        if (LocalAdbBridge.pairing()) { toast(a,"Pareamento em andamento. Aguarde o resultado."); return; }
        if (Build.VERSION.SDK_INT < 30) { toast(a,"ADB sem fio exige Android 11 ou superior."); return; }
        if(ZebraPassiveMode.enabled(a))return;
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},3619);
            toast(a,"Autorize as notificações para digitar o código."); return;
        }
        NotificationManager nm = a.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) { toast(a,"Ative as notificações do Bridge."); return; }
        try {
            LocalAdbPairService.createChannels(nm);
            if (nm.getNotificationChannel(LocalAdbPairService.INPUT_CHANNEL).getImportance() < android.app.NotificationManager.IMPORTANCE_HIGH) {
                toast(a,"Para o aviso aparecer na tela, permita notificações de pareamento em destaque.");
            }
            a.startForegroundService(new Intent(a,LocalAdbPairService.class).setAction(LocalAdbPairService.START));
        } catch (RuntimeException e) { toast(a,"Não foi possível iniciar a busca de pareamento. Tente novamente."); return; }
        // Only system Settings may handle the OEM shortcut. Keep Android's own
        // pairing dialog open while the operator replies through the notification.
        if(open(a,new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS")
                .setPackage("com.android.settings")))return;
        if(openExportedPage(a))return;
        android.os.Bundle args=new android.os.Bundle();
        args.putString(":settings:fragment_args_key","toggle_adb_wireless");
        Intent dev=new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key","toggle_adb_wireless")
            .putExtra(":settings:show_fragment_args",args);
        if(open(a,dev)){
            toast(a,"Depuração sem fio → Parear dispositivo com código");return;
        }
        if(!open(a,new Intent(Settings.ACTION_SETTINGS))){
            a.stopService(new Intent(a,LocalAdbPairService.class));
            toast(a,"Configurações indisponíveis neste aparelho.");
        }
    }
    // Some vendor builds expose a dedicated page without registering an action.
    private static boolean openExportedPage(Activity a){
        final String settings="com.android.settings";
        try{
            android.content.pm.PackageInfo pkg=a.getPackageManager().getPackageInfo(settings,PackageManager.GET_ACTIVITIES);
            if(pkg.activities==null)return false;
            for(android.content.pm.ActivityInfo page:pkg.activities){
                if(!page.exported || !page.enabled || page.name==null)continue;
                String simple=page.name.substring(Math.max(page.name.lastIndexOf('.'),page.name.lastIndexOf('$'))+1);
                if(!simple.matches("(WirelessDebugging|AdbWireless|WifiAdb|AdbWifi|WifiDebugging)(Settings|Dashboard)?Activity"))continue;
                if(open(a,new Intent().setClassName(settings,page.name)))return true;
            }
        }catch(PackageManager.NameNotFoundException | SecurityException ignored){}
        return false;
    }
    private static boolean open(Activity a,Intent i){
        try{a.startActivity(i);return true;}
        catch(android.content.ActivityNotFoundException | SecurityException ex){return false;}
    }
    private static void toast(Activity a,String message){Toast.makeText(a,message,Toast.LENGTH_LONG).show();}
}
