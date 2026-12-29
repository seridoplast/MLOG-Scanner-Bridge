package br.com.seridoplast.mlogbridge;

import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;
import java.util.*;
import org.json.*;

/** Public HTTPS ranking. No admin routes, device token, cookies or credentials. */
final class RankingClient422 {
    // Public leaf fingerprint from the supplied 4.0.13 server's active certificate.
    // Only applies to its exact address; a configured pin always takes precedence.
    private static final String COMPANY_HOST="192.168.0.250";
    private static final String COMPANY_PIN="7f1202a157a63c3ec8618aa7890a8c3161bcd0ede1f8a5c5f9cc13ca5f276d86";
    static String endpoint(Context c)throws Exception{
        String custom=DiagnosticArchive.endpoint(c).trim();
        String host;
        if(custom.isEmpty()){
            String base=OrderNotesClient.base(c);
            if(!OrderNotesClient.validHost(base))throw new IOException("Central não localizada");
            host=new URI(base).getHost();
            return "https://"+host+":8443";
        }
        URI u=new URI(custom);
        if(!"https".equalsIgnoreCase(u.getScheme())||u.getHost()==null||u.getPort()<1||u.getPort()>65535||
            u.getUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            !OrderNotesClient.validHost("http://"+u.getHost()+":"+u.getPort())||
            (u.getPath()!=null&&!u.getPath().isEmpty()&&!"/".equals(u.getPath())))throw new IOException("Endereço HTTPS inválido");
        return "https://"+u.getHost()+":"+u.getPort();
    }
    static final class Snapshot {
        final String endpoint,criterion,start,end;
        final long received;
        final boolean showSep,showConf;
        final List<MobileRanking422.Row> sep,conf;
        Snapshot(String endpoint,JSONObject payload)throws JSONException{
            this.endpoint=endpoint;
            JSONObject view=payload.getJSONObject("view"),report=payload.getJSONObject("report");
            criterion=MobileRanking422.criterion(view.optString("sort","products"),view.optBoolean("showSpeed"));
            showSep=!view.optBoolean("hideSeparators");showConf=!view.optBoolean("hideCheckers");
            start=report.optString("start","");end=report.optString("end","");
            sep=showSep?MobileRanking422.visible(rows(report),criterion):Collections.emptyList();
            JSONObject conference=report.optJSONObject("conference");
            conf=showConf&&conference!=null?MobileRanking422.visible(rows(conference),criterion):Collections.emptyList();
            received=System.currentTimeMillis();
        }
    }
    private static List<MobileRanking422.Row> rows(JSONObject report)throws JSONException{
        JSONArray arr=report.optJSONArray("rows");List<MobileRanking422.Row> result=new ArrayList<>();
        if(arr==null)return result;
        if(arr.length()>5000)throw new JSONException("Ranking excede limite");
        for(int i=0;i<arr.length();i++){
            JSONObject r=arr.optJSONObject(i);if(r==null||!r.optBoolean("identified"))continue;
            String name=r.optString("name","").trim();if(name.isEmpty())continue;
            result.add(new MobileRanking422.Row(name,r.optInt("products"),r.optInt("completed"),r.optInt("notes"),r.optInt("orders"),r.optInt("intervals"),r.optDouble("tp",0),r.optDouble("pph",0)));
        }
        return result;
    }
    static String effectivePin(Context c,String host){
        String pin=DiagnosticArchive.pin(c).replace(":","").trim().toLowerCase(Locale.ROOT);
        return pin.isEmpty()&&COMPANY_HOST.equals(host)?COMPANY_PIN:pin;
    }
    static Snapshot fetch(Context c)throws Exception{
        String url=endpoint(c);
        URL target=new URL(url+"/api/ranking/live");
        String pin=effectivePin(c,target.getHost());
        HttpsURLConnection h=(HttpsURLConnection)target.openConnection();
        h.setInstanceFollowRedirects(false);h.setConnectTimeout(4000);h.setReadTimeout(6000);
        h.setRequestProperty("Accept","application/json");h.setRequestProperty("Cache-Control","no-cache");
        // Preserve the platform hostname verifier even when using the private certificate.
        if(!pin.isEmpty())h.setSSLSocketFactory(pinned(pin));
        try{
            int code=h.getResponseCode();if(code!=200)throw new IOException("HTTP "+code);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            try(InputStream in=h.getInputStream()){
                byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){
                    if(out.size()+n>1_048_576)throw new IOException("Ranking muito grande");out.write(buf,0,n);
                }
            }
            return new Snapshot(url,new JSONObject(new String(out.toByteArray(),StandardCharsets.UTF_8)));
        }finally{h.disconnect();}
    }
    private static SSLSocketFactory pinned(String pin)throws GeneralSecurityException{
        if(!pin.matches("[a-f0-9]{64}"))throw new GeneralSecurityException("Certificado inválido");
        byte[] expected=new byte[32];for(int i=0;i<32;i++)expected[i]=(byte)Integer.parseInt(pin.substring(2*i,2*i+2),16);
        X509TrustManager trust=new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] chain,String auth)throws CertificateException{throw new CertificateException("Cliente não permitido");}
            public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{
                if(chain==null||chain.length==0)throw new CertificateException("Certificado ausente");
                chain[0].checkValidity();
                try{if(!MessageDigest.isEqual(expected,MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded())))throw new CertificateException("Certificado diferente");}
                catch(GeneralSecurityException ex){throw new CertificateException(ex);}
            }
        };
        SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(null,new TrustManager[]{trust},null);return ssl.getSocketFactory();
    }
}
