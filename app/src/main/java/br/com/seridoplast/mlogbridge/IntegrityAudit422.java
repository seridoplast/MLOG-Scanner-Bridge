package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.provider.Settings;
import android.os.SystemClock;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Read-only Android settings audit, bounded and persisted across app restarts.
 * It cannot read the system's paired-device list or identify who changed settings. */
final class IntegrityAudit422 {
    private static final int LIMIT=64*1024;
    private static final String[] KEYS={"development_settings_enabled","adb_enabled","adb_wifi_enabled","adb_allowed_connection_time","boot_count"};
    private String previous="";
    private long lastWrite;
    private static File file(Context c){return new File(c.getFilesDir(),"integridade-422.log");}
    private static String readSetting(Context c,String key){
        try{
            String value=Settings.Global.getString(c.getContentResolver(),key);
            return value==null||!value.matches("-?[0-9]{1,18}")?"indisponível":value;
        }catch(RuntimeException ex){return "indisponível";}
    }
    synchronized String sample(Context c){
        StringBuilder out=new StringBuilder();
        for(String key:KEYS)out.append(key).append('=').append(readSetting(c,key)).append(' ');
        out.append("WRITE_SECURE_SETTINGS=").append(AdbWifiRecovery.hasGrant(c))
            .append(" agente=").append(OfflineShell.ready()).append(" ADB=").append(LocalAdbBridge.transportReady())
            .append(" modoZebra=").append(ZebraPassiveMode.enabled(c));
        String state=out.toString();
        if(state.equals(previous))return "";
        // Persist only state transitions. Debounce disk writes during very fast flaps.
        long now=SystemClock.elapsedRealtime();
        if(!previous.isEmpty()&&now-lastWrite<1000)return "";
        String old=previous;
        previous=state;
        lastWrite=now;
        String line=(old.isEmpty()?"INICIO ":"ALTERACAO ")+state;
        append(c,new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z",Locale.ROOT).format(new Date())+" uptime="+now+" "+line);
        return line;
    }
    synchronized void authFailure(Context c,String type){
        long now=SystemClock.elapsedRealtime();
        if(now-lastAuth<15000 && lastAuth>=0)return;
        lastAuth=now;
        append(c,new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z",Locale.ROOT).format(new Date())+" uptime="+now+" "+type);
    }
    private long lastAuth=-1;
    private static void append(Context c,String line){
        File f=file(c);
        try{
            byte[] bytes=(line+"\n").getBytes(StandardCharsets.UTF_8);
            if(f.length()+bytes.length>LIMIT){
                // Keep a single bounded rotated log. Do not erase the previous boot at restart.
                File rotated=new File(c.getFilesDir(),"integridade-422.anterior.log");
                if(rotated.exists())rotated.delete();
                if(!f.renameTo(rotated))return;
            }
            try(FileOutputStream stream=new FileOutputStream(f,true)){stream.write(bytes);}
        }catch(IOException ignored){}
    }
    static String history(Context c){
        StringBuilder b=new StringBuilder();
        for(File f:new File[]{new File(c.getFilesDir(),"integridade-422.anterior.log"),file(c)}){
            if(!f.isFile()||f.length()>LIMIT)continue;
            try(BufferedReader r=new BufferedReader(new InputStreamReader(new FileInputStream(f),StandardCharsets.UTF_8))){
                String line;while((line=r.readLine())!=null)b.append(line).append('\n');
            }catch(IOException ignored){}
        }
        return b.toString();
    }
}
