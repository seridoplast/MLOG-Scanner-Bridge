package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.SystemClock;
import java.net.InetSocketAddress;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;

/** One discovery registration per connection attempt. Resolve services serially
 * on the Bridge IO queue. No arbitrary LAN endpoint is ever handed to ADB. */
@SuppressWarnings("deprecation")
final class LocalDiscovery421 implements NsdManager.DiscoveryListener {
    private final ArrayBlockingQueue<NsdServiceInfo> pending=new ArrayBlockingQueue<>(64);
    private volatile boolean failed,closed;
    private final NsdManager nsd;
    LocalDiscovery421(Context c){nsd=c.getSystemService(NsdManager.class);}
    public void onServiceFound(NsdServiceInfo s){if(!closed && s!=null)pending.offer(s);}
    public void onServiceLost(NsdServiceInfo s){if(s!=null)pending.remove(s);}
    public void onDiscoveryStarted(String type){}
    public void onDiscoveryStopped(String type){if(!closed)failed=true;}
    public void onStartDiscoveryFailed(String type,int error){failed=true;}
    public void onStopDiscoveryFailed(String type,int error){failed=true;}
    private boolean running(Context c,long end){
        return !failed && SystemClock.elapsedRealtime()<end && LocalAdbBridge.enabled(c)
            && !LocalAdbBridge.pairing() && AdbWifiRecovery.wifiDebugOn(c);
    }
    InetSocketAddress find(Context c,long duration)throws InterruptedException{
        if(nsd==null)return null;
        long end=SystemClock.elapsedRealtime()+duration;
        try{
            nsd.discoverServices("_adb-tls-connect._tcp.",NsdManager.PROTOCOL_DNS_SD,this);
            while(running(c,end)){
                NsdServiceInfo next=pending.poll(120,TimeUnit.MILLISECONDS);
                if(next==null)continue;
                Resolution r=new Resolution();
                nsd.resolveService(next,r);
                while(running(c,end) && !r.done.await(120,TimeUnit.MILLISECONDS)){}
                if(r.endpoint!=null && running(c,end))return r.endpoint;
            }
            return null;
        }catch(RuntimeException ex){
            android.util.Log.w("BridgeLocalADB","mDNS indisponível: "+ex.getClass().getSimpleName());
            return null;
        }finally{
            closed=true;
            try{nsd.stopServiceDiscovery(this);}catch(RuntimeException ignored){}
        }
    }
    private static final class Resolution implements NsdManager.ResolveListener {
        final CountDownLatch done=new CountDownLatch(1);
        volatile InetSocketAddress endpoint;
        public void onResolveFailed(NsdServiceInfo info,int code){done.countDown();}
        public void onServiceResolved(NsdServiceInfo info){
            try{endpoint=LocalAdbPairInput.localEndpoint(info.getHost(),info.getPort());}
            finally{done.countDown();}
        }
    }
}
