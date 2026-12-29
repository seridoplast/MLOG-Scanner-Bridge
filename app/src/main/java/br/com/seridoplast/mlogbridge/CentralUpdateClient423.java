package br.com.seridoplast.mlogbridge;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.*;
import org.json.*;

/** Internal HTTPS catalog and exact per-device assignment; no external fallback or URL from response. */
final class CentralUpdateClient423 {
    static final long MAX=120L*1024*1024;
    static final class Release {
        final String hash,tag;final long size,version;
        Release(JSONObject row){
            hash=row.optString("id");tag=row.optString("tag");size=row.optLong("size");version=GitHubReleaseVersion.versionCode(tag);
        }
    }
    static final class Job {
        final String id,hash,tag,device;final boolean manual;
        Job(JSONObject j) {
            id=j.optString("id");hash=j.optString("packageId");tag=j.optString("tag");device=j.optString("deviceId");manual=j.optBoolean("manual");
        }
    }
    static final class HttpFailure extends IOException {
        final int code;
        HttpFailure(int code,String msg){super("HTTP "+code+" · "+msg);this.code=code;}
        boolean revoked(){return (code==403||code==404) && !getMessage().contains("Coletor não identificado")&&!getMessage().contains("Chave individual");}
    }
    static long installed(Context c)throws Exception{
        return GitHubReleaseUpdater.code(c.getPackageManager().getPackageInfo(c.getPackageName(),0));
    }
    private static synchronized String individualKey(Context c)throws IOException{
        android.content.SharedPreferences p=c.getSharedPreferences("central_update_identity_423",Context.MODE_PRIVATE);
        String key=p.getString("key","");
        if(key.matches("[a-f0-9]{64}"))return key;
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder hex=new StringBuilder(64);for(byte b:bytes)hex.append(String.format(Locale.ROOT,"%02x",b&255));
        key=hex.toString();if(!p.edit().putString("key",key).commit())throw new IOException("Não foi possível salvar identidade de atualização");
        return key;
    }
    static HttpsURLConnection open(Context c,String method,String path)throws Exception{
        if(!OrderNotesClient.configured(c))throw new IOException("Central não localizada");
        String root=RankingClient422.endpoint(c);
        // Updates are only accepted from the same registered LAN server as fleet heartbeat.
        if(!new URI(root).getHost().equals(new URI(OrderNotesClient.base(c)).getHost()))throw new IOException("Endereço HTTPS diferente da Central cadastrada");
        URL url=new URL(root+path);
        HttpsURLConnection h=(HttpsURLConnection)url.openConnection();
        h.setInstanceFollowRedirects(false);h.setConnectTimeout(5000);h.setReadTimeout(15000);
        h.setRequestMethod(method);h.setRequestProperty("X-Bridge-Token",OrderNotesClient.token(c));
        h.setRequestProperty("X-Bridge-Device-Key",individualKey(c));
        h.setRequestProperty("Cache-Control","no-store");
        String pin=RankingClient422.effectivePin(c,url.getHost());
        if(!pin.isEmpty())h.setSSLSocketFactory(RankingClient422.pinned(pin));
        return h;
    }
    private static String body(InputStream in,int limit)throws IOException{
        if(in==null)return "";
        try(InputStream stream=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];int n;while((n=stream.read(buf))!=-1){
                if(out.size()+n>limit)throw new IOException("Resposta muito grande");
                out.write(buf,0,n);
            }
            return new String(out.toByteArray(),StandardCharsets.UTF_8);
        }
    }
    private static void check(HttpsURLConnection h)throws Exception{
        int status=h.getResponseCode();if(status>=200&&status<300)return;
        String message="Central indisponível";
        try{message=new JSONObject(body(h.getErrorStream(),8192)).optString("error",message);}catch(Exception ignored){}
        throw new HttpFailure(status,message);
    }
    static JSONObject request(Context c,String method,String path,JSONObject payload)throws Exception{
        if(!"/api/device/apk/enroll".equals(path)){
            JSONObject enrollment=new JSONObject().put("id",OrderNotesClient.deviceId(c));
            rawRequest(c,"POST","/api/device/apk/enroll",enrollment);
        }
        return rawRequest(c,method,path,payload);
    }
    private static JSONObject rawRequest(Context c,String method,String path,JSONObject payload)throws Exception{
        HttpsURLConnection h=open(c,method,path);
        h.setRequestProperty("Accept","application/json");
        try{
            if(payload!=null){
                byte[] bytes=payload.toString().getBytes(StandardCharsets.UTF_8);
                h.setDoOutput(true);h.setRequestProperty("Content-Type","application/json");h.setFixedLengthStreamingMode(bytes.length);
                try(OutputStream out=h.getOutputStream()){out.write(bytes);}
            }
            check(h);
            return new JSONObject(body(h.getInputStream(),1024*1024));
        }finally{h.disconnect();}
    }
    static List<Release> catalog(Context c)throws Exception{
        JSONObject response=request(c,"GET","/api/device/apk/catalog?id="+OrderNotesClient.deviceId(c),null);
        JSONArray rows=response.getJSONArray("packages");long installed=installed(c);List<Release> list=new ArrayList<>();
        if(rows.length()>5000)throw new IOException("Catálogo muito grande");
        for(int i=0;i<rows.length();i++){
            Release release=new Release(rows.getJSONObject(i));
            if(CentralUpdatePolicy423.release(release.hash,release.tag,installed)&&CentralUpdatePolicy423.validSize(release.size))list.add(release);
        }
        list.sort((a,b)->Long.compare(b.version,a.version));
        return list;
    }
    static Job select(Context c,Release release)throws Exception{
        if(!CentralUpdatePolicy423.release(release.hash,release.tag,installed(c)))throw new IOException("Versão inválida ou anterior");
        JSONObject payload=new JSONObject().put("id",OrderNotesClient.deviceId(c)).put("packageId",release.hash);
        Job job=new Job(request(c,"POST","/api/device/apk/select",payload));
        if(!job.manual||!CentralUpdatePolicy423.job(job.id,job.device,OrderNotesClient.deviceId(c))||!release.hash.equals(job.hash)||!release.tag.equals(job.tag))
            throw new IOException("Autorização da Central inválida");
        return job;
    }
    static void status(Context c,Job job,String status,String detail)throws Exception{
        if(!CentralUpdatePolicy423.job(job.id,job.device,OrderNotesClient.deviceId(c)))throw new SecurityException("Destino inválido");
        String message=detail==null?"Falha sem detalhe":detail;
        JSONObject payload=new JSONObject().put("id",job.device).put("job",job.id).put("status",status).put("detail",message.length()>160?message.substring(0,160):message);
        request(c,"POST","/api/device/apk/status",payload);
        BridgeUpdater.status(c,message);
    }
    static void verify(Context c,Job job,File apk)throws Exception{
        if(!CentralUpdatePolicy423.release(job.hash,job.tag,installed(c))||!CentralUpdatePolicy423.validSize(apk.length())
            ||!job.hash.equals(GitHubReleaseUpdater.sha256(apk)))throw new SecurityException("APK ou versão inválida");
        try{GitHubReleaseUpdater.verifyApk(c.getPackageManager(),c.getPackageName(),apk,GitHubReleaseVersion.versionCode(job.tag),job.tag.substring(1));}
        catch(Exception ex){throw new SecurityException("APK rejeitado: "+ex.getMessage());}
    }
    static File download(Context c,Job job,File dir,java.util.function.BooleanSupplier cancelled)throws Exception{
        if(!CentralUpdatePolicy423.job(job.id,job.device,OrderNotesClient.deviceId(c))||!CentralUpdatePolicy423.release(job.hash,job.tag,installed(c)))throw new SecurityException("Atualização inválida");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Pasta de atualização indisponível");
        File apk=new File(dir,job.hash+".apk"),tmp=new File(dir,job.hash+".part");
        status(c,job,"downloading","Baixando "+job.tag+" da Central");
        if(!apk.isFile()||!job.hash.equals(GitHubReleaseUpdater.sha256(apk))){
            HttpsURLConnection h=open(c,"GET","/api/device/apk?id="+job.device+"&job="+job.id);
            try{
                check(h);long length=h.getContentLengthLong();if(length>MAX)throw new IOException("APK grande demais");
                long n=0;
                try(InputStream in=h.getInputStream();OutputStream out=new FileOutputStream(tmp)){
                    byte[] buf=new byte[65536];int r;while((r=in.read(buf))!=-1){
                        if(cancelled.getAsBoolean())throw new IOException("Download interrompido");
                        n+=r;if(n>MAX)throw new IOException("APK grande demais");out.write(buf,0,r);
                    }
                }
                if(!CentralUpdatePolicy423.validSize(n)||!job.hash.equals(GitHubReleaseUpdater.sha256(tmp)))throw new SecurityException("SHA-256 do APK divergente");
                if(apk.exists()&&!apk.delete())throw new IOException("Cache ocupado");
                if(!tmp.renameTo(apk))throw new IOException("Cache indisponível");
            }finally{h.disconnect();tmp.delete();}
        }
        try{verify(c,job,apk);}catch(Exception ex){apk.delete();throw ex;}
        return apk;
    }
}
