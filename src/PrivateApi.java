package local.teamsnote;

import android.content.*;
import android.net.*;
import android.os.*;
import android.security.keystore.*;
import java.net.*;
import java.security.*;
import java.security.cert.*;
import java.security.spec.ECGenParameterSpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

/** A single paired reader. No network listener before shell enrollment or while disarmed. */
final class PrivateApi extends ConnectivityManager.NetworkCallback {
    static final int PORT=43793;
    private static final String ALIAS="callbook-health-tls-v1";
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static volatile PrivateApi instance;
    static volatile long lastRead;
    static volatile String lastAttempt="None";
    private final Watch owner;
    private final ConnectivityManager cm;
    private final String peer,local,pin;
    private volatile String state="Waiting for Tailscale";
    private Network vpn;
    private volatile Worker worker;

    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("reader",0);}
    static boolean paired(Context c){return prefs(c).contains("pin");}
    static String status(Context c){
        PrivateApi active=instance;
        return active!=null?active.state:paired(c)?"Paired · offline":"Not paired";
    }
    static boolean tail(String ip){
        if(ip==null||!ip.matches("100\\.[0-9]{2,3}\\.[0-9]{1,3}\\.[0-9]{1,3}"))return false;
        try{
            InetAddress a=InetAddress.getByName(ip);
            return a.getHostAddress().equals(ip)&&(a.getAddress()[1]&192)==64;
        }catch(Exception bad){return false;}
    }
    static String fingerprint(X509Certificate cert)throws Exception{
        StringBuilder b=new StringBuilder();
        for(byte part:MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()))
            b.append(String.format(java.util.Locale.ROOT,"%02x",part&255));
        return b.toString();
    }
    private static KeyStore keys()throws Exception{
        KeyStore k=KeyStore.getInstance("AndroidKeyStore");k.load(null);
        return k;
    }
    // Only called by the DUMP-protected provider after verifying the shell UID.
    static synchronized String pair(Context c,String arg)throws Exception{
        String[] fields=arg.split(",",-1);
        if(fields.length!=3||!tail(fields[0])||!tail(fields[1])||fields[0].equals(fields[1])
                ||!fields[2].matches("[a-f0-9]{64}"))throw new IllegalArgumentException();
        SharedPreferences p=prefs(c);
        if(paired(c)&&(!fields[2].equals(p.getString("pin",""))||!fields[0].equals(p.getString("local",""))
                ||!fields[1].equals(p.getString("peer",""))))throw new SecurityException("Revoke the previous pairing on the phone first");
        KeyStore k=keys();
        if(!k.containsAlias(ALIAS)){
            KeyPairGenerator gen=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN|KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE,KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA384,KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(new X500Principal("CN=Callbook diagnostics"))
                .setCertificateNotAfter(new Date(System.currentTimeMillis()+5L*365*86400000)).build());
            gen.generateKeyPair();
        }
        X509Certificate cert=(X509Certificate)k.getCertificate(ALIAS);
        cert.checkValidity();
        String fingerprint=fingerprint(cert);
        if(!p.edit().putString("local",fields[0]).putString("peer",fields[1]).putString("pin",fields[2]).commit())
            throw new IOException();
        main.post(()->refresh(Watch.self));
        return fingerprint;
    }
    static synchronized void revoke(Context c){
        prefs(c).edit().clear().commit();
        lastRead=0;lastAttempt="None";
        stop(Watch.self);
    }
    PrivateApi(Watch w){
        owner=w;cm=w.getSystemService(ConnectivityManager.class);
        SharedPreferences p=prefs(w);
        local=p.getString("local","");peer=p.getString("peer","");pin=p.getString("pin","");
    }
    static void refresh(Watch w){
        if(w==null||!w.running||!paired(w)||!Watch.prefs(w).getBoolean("requested",false))return;
        stop(w);
        PrivateApi api=new PrivateApi(w);
        instance=api;
        try{
            api.cm.registerNetworkCallback(new NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build(),api,main);
        }catch(RuntimeException blocked){api.state="VPN unavailable";}
    }
    static void stop(Watch w){
        PrivateApi api=instance;
        if(api==null||api.owner!=w)return;
        instance=null;
        api.close();
        try{api.cm.unregisterNetworkCallback(api);}catch(RuntimeException ignored){}
    }
    private void close(){
        Worker old=worker;worker=null;
        if(old!=null)old.shutdown();
        state="Waiting for Tailscale";
    }
    public void onLinkPropertiesChanged(Network n,LinkProperties links){
        if(instance!=this)return;
        boolean present=false;
        for(LinkAddress address:links.getLinkAddresses())
            if(local.equals(address.getAddress().getHostAddress()))present=true;
        if(!present){onLost(n);return;}
        if(n.equals(vpn)&&worker!=null)return;
        close();vpn=n;
        Worker next=new Worker();worker=next;next.start();
    }
    public void onLost(Network n){
        if(n.equals(vpn)){vpn=null;close();}
    }
    private SSLContext context()throws Exception{
        KeyStore store=keys();
        PrivateKey privateKey=(PrivateKey)store.getKey(ALIAS,null);
        X509Certificate certificate=(X509Certificate)store.getCertificate(ALIAS);
        certificate.checkValidity();
        X509ExtendedKeyManager km=new X509ExtendedKeyManager(){
            public String[] getClientAliases(String a,Principal[] b){return null;}
            public String chooseClientAlias(String[] a,Principal[] b,Socket s){return null;}
            public String[] getServerAliases(String a,Principal[] b){return "EC".equals(a)?new String[]{ALIAS}:null;}
            public String chooseServerAlias(String a,Principal[] b,Socket s){return "EC".equals(a)?ALIAS:null;}
            public String chooseEngineServerAlias(String a,Principal[] b,SSLEngine s){return chooseServerAlias(a,b,null);}
            public X509Certificate[] getCertificateChain(String a){return new X509Certificate[]{certificate};}
            public PrivateKey getPrivateKey(String a){return privateKey;}
        };
        X509TrustManager tm=new X509TrustManager(){
            public void checkClientTrusted(X509Certificate[] chain,String auth)throws CertificateException{
                try{
                    if(chain.length==1&&pin.equals(fingerprint(chain[0]))){chain[0].checkValidity();return;}
                }catch(Exception bad){throw new CertificateException(bad);}
                throw new CertificateException("Unpaired");
            }
            public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{throw new CertificateException();}
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
        };
        SSLContext tls=SSLContext.getInstance("TLSv1.3");
        tls.init(new KeyManager[]{km},new TrustManager[]{tm},null);
        return tls;
    }
    static String request(InputStream in)throws IOException{
        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        int suffix=0;
        while(buf.size()<2048){
            int b=in.read();if(b<0)return null;
            suffix=(suffix<<8)|b;buf.write(b);
            if(suffix==0x0d0a0d0a){
                String first=buf.toString("US-ASCII").split("\r\n",2)[0];
                for(String route:new String[]{"status","logs","diagnostics"})
                    if(first.equals("GET /v1/"+route+" HTTP/1.1"))return route;
                return null;
            }
        }
        return null;
    }
    final class Worker extends Thread {
        volatile SSLServerSocket server;
        volatile SSLSocket session;
        Worker(){super("CallbookDiagnostics");}
        boolean allowed(){return instance==PrivateApi.this&&worker==this&&owner.running&&paired(owner)&&Watch.prefs(owner).getBoolean("requested",false);}
        void shutdown(){
            try{if(server!=null)server.close();}catch(IOException ignored){}
            // A handshake may be blocked. Never block the main looper on TLS close.
            SSLSocket s=session;
            if(s!=null)new Thread(()->{try{s.close();}catch(IOException ignored){}},"CallbookClose").start();
        }
        public void run(){
            try(SSLServerSocket ss=(SSLServerSocket)context().getServerSocketFactory().createServerSocket()){
                server=ss;
                if(!allowed())return;
                ss.setEnabledProtocols(new String[]{"TLSv1.3"});ss.setNeedClientAuth(true);
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(InetAddress.getByName(local),PORT),2);
                if(!allowed())return;
                state="Listening · paired reader only";
                while(allowed()){
                    SSLSocket s=(SSLSocket)ss.accept();
                    session=s;
                    try(SSLSocket client=s){
                        if(!allowed())return;
                        if(!peer.equals(client.getInetAddress().getHostAddress())){
                            lastAttempt=client.getInetAddress().isLoopbackAddress()?"Loopback denied":
                                local.equals(client.getInetAddress().getHostAddress())?"Local peer denied":"Peer denied";
                            continue;
                        }
                        lastAttempt="Negotiating TLS";
                        client.setSoTimeout(4500);
                        client.startHandshake();
                        if(!pin.equals(fingerprint((X509Certificate)client.getSession().getPeerCertificates()[0])))continue;
                        lastAttempt="Reading request";
                        String route=request(client.getInputStream());
                        if(!allowed())return;
                        byte[] body=(route==null?"{}":RecorderReport.json(owner,route)).getBytes(StandardCharsets.UTF_8);
                        String header="HTTP/1.1 "+(route==null?"404 Not Found":"200 OK")+"\r\nContent-Type: application/json\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: "+body.length+"\r\n\r\n";
                        if(!allowed())return;
                        OutputStream out=client.getOutputStream();
                        out.write(header.getBytes(StandardCharsets.US_ASCII));out.write(body);out.flush();
                        if(route!=null){lastRead=System.currentTimeMillis();lastAttempt="Success";}
                        else lastAttempt="Invalid request";
                    }catch(Exception denied){
                        if(allowed())lastAttempt=(lastAttempt.equals("Negotiating TLS")?"Handshake":"Request")+" failed · "+denied.getClass().getSimpleName();
                    }
                    finally{session=null;}
                }
            }catch(Exception failure){
                if(allowed()){
                    state="Listener unavailable · "+failure.getClass().getSimpleName();
                    main.postDelayed(()->{if(allowed())refresh(owner);},30000);
                }
            }
        }
    }
}
