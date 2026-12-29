package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.io.*;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.net.ssl.*;

final class DiagnosticArchive {
    static final long MAX_ZIP=80L*1024*1024;
    private static final String PIN="diagnostic_cert_sha256", SENT="diagnostic_sent", STATE="diagnostic_state", ENDPOINT="diagnostic_https_endpoint";
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static final AtomicBoolean uploading=new AtomicBoolean();
    private static final Object ARCHIVE_LOCK=new Object();
    private static volatile long lastAttempt=-300000L;
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);}
    static File dir(Context c){File d=new File(c.getFilesDir(),"diagnosticos");d.mkdirs();return d;}
    static File latest(Context c){return new File(dir(c),"ultimo-diagnostico.zip");}
    static String status(Context c){return prefs(c).getString(STATE,"Nenhum diagnóstico concluído.");}
    static void status(Context c,String s){prefs(c).edit().putString(STATE,s).apply();}
    static String pin(Context c){return prefs(c).getString(PIN,"");}
    static String endpoint(Context c){return prefs(c).getString(ENDPOINT,"");}
    static boolean setEndpoint(Context c,String value){
        String v=value.trim();
        if(!v.isEmpty())try{
            URI u=new URI(v);
            if(!"https".equals(u.getScheme())||u.getHost()==null||u.getPort()<1||
                u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
                (u.getRawPath()!=null&&!u.getRawPath().isEmpty())||
                !OrderNotesClient.validHost("http://"+u.getHost()+":"+u.getPort()))return false;
        }catch(Exception e){return false;}
        prefs(c).edit().putString(ENDPOINT,v).apply();lastAttempt=-300000L;return true;
    }
    static boolean setPin(Context c,String s){
        String v=s.replace(":","").replace(" ","").trim().toLowerCase(Locale.ROOT);
        if(!v.isEmpty()&&!v.matches("[0-9a-f]{64}"))return false;
        prefs(c).edit().putString(PIN,v).apply();lastAttempt=-300000L;return true;
    }
    static String fingerprint(byte[] der)throws Exception{
        byte[] b=MessageDigest.getInstance("SHA-256").digest(der);StringBuilder out=new StringBuilder();
        for(byte v:b)out.append(String.format(Locale.ROOT,"%02x",v&255));return out.toString();
    }
    static void finish(Context c,File video,File log,File telemetry,String summary)throws Exception{
        File tmp=new File(dir(c),"diagnostico.tmp");
        try {
            try(ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))){
                out.setLevel(java.util.zip.Deflater.BEST_SPEED);
                out.putNextEntry(new ZipEntry("resumo.txt"));out.write(summary.getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
                for(File f:new File[]{video,log,telemetry}){
                    if(f==null||!f.isFile()||f.length()==0)continue;
                    out.putNextEntry(new ZipEntry(f.getName()));
                    try(InputStream in=new FileInputStream(f)){byte[] buf=new byte[32768];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);}
                    out.closeEntry();
                }
            }
            if(tmp.length()>MAX_ZIP)throw new IOException("Limite do diagnóstico excedido");
            synchronized(ARCHIVE_LOCK){
                try{Files.move(tmp.toPath(),latest(c).toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
                catch(java.nio.file.AtomicMoveNotSupportedException e){Files.move(tmp.toPath(),latest(c).toPath(),StandardCopyOption.REPLACE_EXISTING);}
                prefs(c).edit().remove(SENT).putString("diagnostic_generation",java.util.UUID.randomUUID().toString()).apply();
                status(c,"ZIP salvo no coletor · aguardando envio à Central.");lastAttempt=-300000L;
            }
        }finally{tmp.delete();}
    }
    // Refresh the small audit entry while preserving every existing capture,
    // including the manual video. Atomic replacement keeps uploads consistent.
    static void attachIntegrity(Context c,String history)throws Exception{
        if(history.isEmpty())return;
        byte[] audit=history.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(audit.length>256*1024)throw new IOException("Auditoria excede limite");
        synchronized(ARCHIVE_LOCK){
            File src=latest(c);if(!src.isFile())return;
            File tmp=File.createTempFile("diagnostico-export-",".tmp",dir(c));
            try{
                try(java.util.zip.ZipFile zip=new java.util.zip.ZipFile(src)){
                    ZipEntry previous=zip.getEntry("integridade.log");
                    if(previous!=null && previous.getSize()==audit.length){
                        try(InputStream in=zip.getInputStream(previous)){
                            ByteArrayOutputStream bytes=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;
                            while((n=in.read(buf))!=-1){bytes.write(buf,0,n);if(bytes.size()>audit.length)break;}
                            if(java.util.Arrays.equals(audit,bytes.toByteArray()))return;
                        }
                    }
                    try(ZipOutputStream out=new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))){
                        out.setLevel(java.util.zip.Deflater.BEST_SPEED);
                        java.util.Enumeration<? extends ZipEntry> entries=zip.entries();
                        long total=0;byte[] buf=new byte[32768];
                        while(entries.hasMoreElements()){
                            ZipEntry entry=entries.nextElement();
                            if("integridade.log".equals(entry.getName()))continue;
                            out.putNextEntry(new ZipEntry(entry.getName()));
                            try(InputStream in=zip.getInputStream(entry)){
                                int n;while((n=in.read(buf))!=-1){
                                    total+=n;if(total>MAX_ZIP*2)throw new IOException("Relatório excede limite");
                                    out.write(buf,0,n);
                                }
                            }
                            out.closeEntry();
                        }
                        out.putNextEntry(new ZipEntry("integridade.log"));out.write(audit);out.closeEntry();
                    }
                }
                if(tmp.length()>MAX_ZIP)throw new IOException("Limite do diagnóstico excedido");
                try{Files.move(tmp.toPath(),src.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
                catch(java.nio.file.AtomicMoveNotSupportedException e){Files.move(tmp.toPath(),src.toPath(),StandardCopyOption.REPLACE_EXISTING);}
                prefs(c).edit().remove(SENT).putString("diagnostic_generation",java.util.UUID.randomUUID().toString()).apply();
                status(c,"ZIP salvo no coletor.");lastAttempt=-300000L;
            }finally{tmp.delete();}
        }
    }
    static void sendNow(Context c){
        if(!uploading.get()){
            synchronized(ARCHIVE_LOCK){prefs(c).edit().remove(SENT).apply();}
        }
        retry(c);
    }
    private static String archiveId(Context c){return prefs(c).getString("diagnostic_generation",latest(c).lastModified()+":"+latest(c).length());}
    static void retry(Context c){lastAttempt=-300000L;tick(c);}
    static void tick(Context context){
        Context c=context.getApplicationContext();
        if(DiagnosticRecordingService.busy()||!latest(c).isFile()||!OrderNotesClient.configured(c))return;
        String id; synchronized(ARCHIVE_LOCK){id=archiveId(c);}
        if(id.equals(prefs(c).getString(SENT,""))||SystemClock.elapsedRealtime()-lastAttempt<300000L)return;
        if(!uploading.compareAndSet(false,true))return;
        lastAttempt=SystemClock.elapsedRealtime();
        IO.execute(()->{
            HttpsURLConnection conn=null;FileInputStream snapshot=null;
            try{
                long length;
                synchronized(ARCHIVE_LOCK){
                    if(!id.equals(archiveId(c))){lastAttempt=-300000L;return;}
                    File f=latest(c);length=f.length();
                    if(length<=0||length>MAX_ZIP)throw new IOException("ZIP inválido");
                    // Open the exact revision while the replacement is locked. The
                    // file descriptor remains valid even if a new checkpoint replaces the path.
                    snapshot=new FileInputStream(f);
                }
                URI saved=new URI(OrderNotesClient.base(c));
                URI target=endpoint(c).isEmpty()?new URI("https",null,saved.getHost(),8443,null,null,null):new URI(endpoint(c));
                URI url=new URI("https",null,target.getHost(),target.getPort(),"/api/device/diagnostics","id="+OrderNotesClient.deviceId(c),null);
                conn=(HttpsURLConnection)url.toURL().openConnection();
                String certPin=RankingClient422.effectivePin(c,target.getHost());
                if(!certPin.isEmpty()){
                    X509TrustManager trust=new X509TrustManager(){
                        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
                        public void checkClientTrusted(X509Certificate[] chain,String auth)throws java.security.cert.CertificateException{throw new java.security.cert.CertificateException();}
                        public void checkServerTrusted(X509Certificate[] chain,String auth)throws java.security.cert.CertificateException{
                            try{if(chain==null||chain.length==0||!certPin.equals(fingerprint(chain[0].getEncoded())))throw new java.security.cert.CertificateException("Certificado não corresponde à Central autorizada");
                                chain[0].checkValidity();
                            }catch(java.security.cert.CertificateException ex){throw ex;}catch(Exception ex){throw new java.security.cert.CertificateException(ex);}
                        }
                    };
                    SSLContext tls=SSLContext.getInstance("TLS");tls.init(null,new TrustManager[]{trust},null);conn.setSSLSocketFactory(tls.getSocketFactory());
                    // Preserve default hostname verification, even with an explicitly pinned certificate.
                }
                conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(5000);conn.setReadTimeout(30000);
                conn.setRequestMethod("POST");conn.setRequestProperty("X-Bridge-Token",OrderNotesClient.token(c));
                conn.setRequestProperty("Content-Type","application/zip");conn.setDoOutput(true);conn.setFixedLengthStreamingMode(length);
                try(OutputStream out=conn.getOutputStream()){byte[] b=new byte[32768];int n;while((n=snapshot.read(b))!=-1)out.write(b,0,n);}
                int response=conn.getResponseCode();
                if(response!=200)throw new IOException("Central HTTP "+response);
                try(InputStream in=conn.getInputStream();ByteArrayOutputStream body=new ByteArrayOutputStream()){
                    byte[] buf=new byte[1024];int n;
                    while((n=in.read(buf))!=-1){if(body.size()+n>4096)throw new IOException("Resposta inválida");body.write(buf,0,n);}
                    if(!new org.json.JSONObject(new String(body.toByteArray(),java.nio.charset.StandardCharsets.UTF_8)).optBoolean("ok"))throw new IOException("Sem confirmação");
                }
                synchronized(ARCHIVE_LOCK){if(id.equals(archiveId(c))){
                    prefs(c).edit().putString(SENT,id).apply();status(c,"Último diagnóstico enviado à Central. Cópia local mantida.");
                }}
            }catch(Exception e){
                synchronized(ARCHIVE_LOCK){if(id.equals(archiveId(c)))status(c,e instanceof SSLException?"ZIP salvo · configure o certificado HTTPS da Central.":"ZIP salvo · Central indisponível ou antiga. Nova tentativa automática.");}
            }finally{if(snapshot!=null)try{snapshot.close();}catch(IOException ignored){}if(conn!=null)conn.disconnect();uploading.set(false);}
        });
    }
}
