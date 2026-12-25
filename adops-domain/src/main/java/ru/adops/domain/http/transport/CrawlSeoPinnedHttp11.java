package ru.adops.domain.http.transport;

import javax.net.ssl.*;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import static ru.adops.domain.http.transport.PinnedSocketHttp11Connector.remainingMs;
import static ru.adops.domain.http.transport.PinnedSocketHttp11Connector.remainingNanos;

/** Separate administrator-pinned provider channel. Never used for crawling or public-target admission. */
public final class CrawlSeoPinnedHttp11 {
    private static final ScheduledThreadPoolExecutor WATCHDOG = watchdog();
    public static final int MAX_BYTES=1_048_576, MAX_HEADER_BYTES=32_768, MAX_HEADER_VALUES=128, MAX_TIMEOUT_MS=10_000;
    private final Config config;
    private final SocketProvider sockets;
    private final SSLSocketFactory tlsFactory;
    private final Runnable beforeDial;
    @FunctionalInterface interface SocketProvider { Socket open() throws IOException; }
    public record Config(URI origin,PublicAddress pin,String siteId){
        public Config {
            validateOrigin(origin); identifier(siteId);
            if(pin==null||!allowedProviderPin(pin))throw new IllegalArgumentException("Invalid provider pin");
        }
        @Override public String toString(){return "CrawlSeoPinnedConfig[redacted]";}
    }
    public enum Reason { INVALID_REQUEST, UNAVAILABLE, BODY_LIMIT, DEADLINE_EXCEEDED }
    public static final class Failure extends RuntimeException {
        private final Reason reason;
        public Failure(Reason reason){super(reason.name(),null,false,false);this.reason=reason;}
        public Reason reason(){return reason;}
    }
    public record Reply(int status,String mediaType,String contentEncoding,byte[] body){
        public Reply{if(body==null||body.length>MAX_BYTES)throw new Failure(Reason.BODY_LIMIT);body=body.clone();}
        @Override public byte[] body(){return body.clone();}
        @Override public String toString(){return "ProviderReply[status="+status+"]";}
    }
    /** Stock trust, administrator-managed truststore, no client key material or online issuer retrieval. */
    public static CrawlSeoPinnedHttp11 systemTrust(Config config)throws GeneralSecurityException{return systemTrust(config,()->{});}
    /** Server-owned pilot pre-dial authorization callback. */
    public static CrawlSeoPinnedHttp11 systemTrust(Config config,Runnable beforeDial)throws GeneralSecurityException{
        requireOfflineTrust();
        TrustManagerFactory tm=TrustManagerFactory.getInstance("PKIX","SunJSSE");tm.init((KeyStore)null);
        SSLContext ssl=SSLContext.getInstance("TLS","SunJSSE");ssl.init(new KeyManager[0],tm.getTrustManagers(),new SecureRandom());
        return new CrawlSeoPinnedHttp11(config,()->new Socket(Proxy.NO_PROXY),ssl.getSocketFactory(),beforeDial);
    }
    // Test-only seam: actual loopback TLS with mapped logical admin pin, never a production option.
    CrawlSeoPinnedHttp11(Config config,SocketProvider sockets,SSLSocketFactory tlsFactory){this(config,sockets,tlsFactory,()->{});}
    CrawlSeoPinnedHttp11(Config config,SocketProvider sockets,SSLSocketFactory tlsFactory,Runnable beforeDial){
        this.config=Objects.requireNonNull(config);this.sockets=Objects.requireNonNull(sockets);this.tlsFactory=Objects.requireNonNull(tlsFactory);this.beforeDial=Objects.requireNonNull(beforeDial);
    }
    public URI exactUri(String crawlId,int limit){
        identifier(crawlId);
        if("latest".equalsIgnoreCase(crawlId)||limit<1||limit>500)throw new IllegalArgumentException("Invalid explicit crawl request");
        return config.origin().resolve("/api/v1/sites/"+config.siteId()+"/crawls/"+crawlId+"/issues?limit="+limit);
    }
    /** One request, no retries. Caller owns key char[] and must erase it. No arbitrary request URI/header. */
    public Reply get(String crawlId,int limit,char[] key,int timeoutMs,int maxBytes){
        return get(crawlId,limit,key,timeoutMs,maxBytes,()->{});
    }
    /** Additive per-claim hook for old shared binding; never replaces a configured factory hook. */
    public Reply get(String crawlId,int limit,char[] key,int timeoutMs,int maxBytes,Runnable claimBeforeDial){
        Socket raw=null;SSLSocket tls=null;ScheduledFuture<?> watchdog=null;byte[] wire=null;
        long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(Math.max(1,Math.min(MAX_TIMEOUT_MS,timeoutMs)));
        try{
            URI uri=exactUri(crawlId,limit);
            if(timeoutMs<1||timeoutMs>MAX_TIMEOUT_MS||maxBytes<1||maxBytes>MAX_BYTES||!validKey(key))
                throw new Failure(Reason.INVALID_REQUEST);
            requireOfflineTrust();
            String host=config.origin().getHost();int port=config.origin().getPort()==-1?443:config.origin().getPort();
            var endpoint=new InetSocketAddress(InetAddress.getByAddress(config.pin().bytes()),port);
            raw=sockets.open();if(raw==null||raw.isConnected()||raw.isClosed())throw new IOException("Invalid socket");
            Socket closing=raw;watchdog=WATCHDOG.schedule(()->close(closing),remainingNanos(deadline),TimeUnit.NANOSECONDS);
            beforeDial.run(); Objects.requireNonNull(claimBeforeDial).run(); // immediately before physical connect; never enlarge deadline after authorization
            raw.connect(endpoint,Math.min(3000,remainingMs(deadline)));peer(raw,port);
            raw.setSoTimeout(Math.min(3000,remainingMs(deadline)));
            Socket layered=tlsFactory.createSocket(raw,host,port,true);
            if(!(layered instanceof SSLSocket ssl)){close(layered);throw new IOException("Invalid TLS");}
            tls=ssl;peer(tls,port);tls.setUseClientMode(true);
            SSLParameters p=tls.getSSLParameters();p.setEndpointIdentificationAlgorithm("HTTPS");p.setServerNames(List.of(new SNIHostName(host)));
            p.setProtocols(new String[]{"TLSv1.3","TLSv1.2"});p.setApplicationProtocols(new String[]{"http/1.1"});tls.setSSLParameters(p);
            tls.setSoTimeout(Math.min(3000,remainingMs(deadline)));tls.startHandshake();peer(tls,port);
            var session=tls.getSession();var certificates=session.getPeerCertificates();
            if(!host.equalsIgnoreCase(session.getPeerHost())||certificates.length==0||!(certificates[0] instanceof X509Certificate leaf))
                throw new SSLPeerUnverifiedException("TLS identity unavailable");
            leaf.checkValidity();String alpn=tls.getApplicationProtocol();if(alpn!=null&&!alpn.isEmpty()&&!alpn.equals("http/1.1"))throw new IOException("Invalid ALPN");
            remainingMs(deadline);peer(tls,port);
            String authority=host+(port==443?"":":"+port);
            byte[] prefix=("GET "+uri.getRawPath()+"?"+uri.getRawQuery()+" HTTP/1.1\r\nHost: "+authority+
                "\r\nAccept: application/json\r\nAccept-Encoding: identity\r\nConnection: close\r\nUser-Agent: AdOps-CrawlSEO/1\r\nAuthorization: Bearer ").getBytes(StandardCharsets.US_ASCII);
            wire=new byte[prefix.length+key.length+4];System.arraycopy(prefix,0,wire,0,prefix.length);
            for(int i=0;i<key.length;i++)wire[prefix.length+i]=(byte)key[i];
            int last=wire.length-4;wire[last]='\r';wire[last+1]='\n';wire[last+2]='\r';wire[last+3]='\n';
            tls.getOutputStream().write(wire);tls.getOutputStream().flush();Arrays.fill(wire,(byte)0);remainingMs(deadline);
            // Reuse only bounded parser, never the public-target connector admission or auth-free request builder.
            var parserBudget=new GuardedHttpWalk.PinnedGet(uri,config.pin(),host,host,port,3000,3000,remainingMs(deadline),
                maxBytes,MAX_HEADER_BYTES,MAX_HEADER_VALUES);
            var parsed=StrictHttp11Response.read(tls,parserBudget,deadline);remainingMs(deadline);peer(tls,port);
            if(!parsed.completeBody())throw new Failure(Reason.BODY_LIMIT);
            return new Reply(parsed.status(),header(parsed.headers(),"content-type"),header(parsed.headers(),"content-encoding"),parsed.body());
        }catch(Failure e){throw e;}
        catch(IllegalArgumentException e){throw new Failure(Reason.INVALID_REQUEST);}
        catch(IOException|GeneralSecurityException|RuntimeException e){
            throw new Failure(System.nanoTime()-deadline>=0?Reason.DEADLINE_EXCEEDED:Reason.UNAVAILABLE);
        }finally{if(wire!=null)Arrays.fill(wire,(byte)0);close(raw);close(tls);if(watchdog!=null)watchdog.cancel(false);}
    }
    private static String header(List<GuardedHttpWalk.Header> headers,String name)throws IOException{
        var values=headers.stream().filter(h->h.name().equalsIgnoreCase(name)).map(GuardedHttpWalk.Header::value).toList();
        if(values.size()>1)throw new IOException("Ambiguous header");return values.isEmpty()?null:values.getFirst();
    }
    private void peer(Socket s,int port)throws IOException{
        if(!s.isConnected()||s.isClosed()||s.getInetAddress()==null||s.getPort()!=port||
            !Arrays.equals(config.pin().bytes(),s.getInetAddress().getAddress()))throw new IOException("Peer mismatch");
    }
    static boolean allowedProviderPin(PublicAddress pin){
        byte[] b=pin.bytes();int a=b[0]&255,c=b[1]&255;
        // Conservative rejection of ambiguous IPv4 network/broadcast endpoints (subnet unknown).
        if(b.length==4 && ((b[3]&255)==0 || (b[3]&255)==255))return false;
        if(pin.isPublic())return true;
        if(b.length==4)return a==10||(a==172&&c>=16&&c<=31)||(a==192&&c==168);
        // AWS IPv6 metadata prefix: never eligible, even if an administrator pins it.
        if(a==0xfd&&c==0&&(b[2]&255)==0x0e&&(b[3]&255)==0xc2)return false;
        return (a&0xfe)==0xfc; // ULA only; mapped/link local/loopback/metadata not eligible.
    }
    static boolean validKey(char[] key){
        if(key==null||key.length<1||key.length>1024)return false;
        for(char c:key)if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='-'||c=='_'||c=='.'||c=='~'||c=='+'||c=='/'||c=='='))return false;
        return true;
    }
    private static void identifier(String s){if(s==null||!s.matches("[A-Za-z0-9_-]{1,128}"))throw new IllegalArgumentException("Invalid identifier");}
    private static void validateOrigin(URI u){
        if(u==null||!"https".equals(u.getScheme())||u.getRawUserInfo()!=null||u.getRawQuery()!=null||u.getRawFragment()!=null||
            !("".equals(u.getRawPath())||"/".equals(u.getRawPath()))||u.getHost()==null||u.getHost().length()>253||
            !u.getHost().matches("[a-z][a-z0-9-]*(?:\\.[a-z0-9][a-z0-9-]*)+")||u.getPort()==0||u.getPort()>65535||
            !u.getRawAuthority().equals(u.getHost()+(u.getPort()==-1?"":":"+u.getPort())))throw new IllegalArgumentException("Invalid HTTPS origin");
        for(String label:u.getHost().split("\\."))if(label.length()>63||label.endsWith("-"))throw new IllegalArgumentException("Invalid TLS name");
    }
    private static void requireOfflineTrust()throws GeneralSecurityException{
        for(String k:List.of("com.sun.security.enableAIAcaIssuers","com.sun.net.ssl.checkRevocation","com.sun.security.enableCRLDP","ocsp.enable"))
            if(Boolean.parseBoolean(System.getProperty(k))||Boolean.parseBoolean(Security.getProperty(k)))throw new GeneralSecurityException("Online PKIX unsupported");
    }
    private static void close(Socket s){if(s!=null)try{s.close();}catch(IOException ignored){}}
    private static ScheduledThreadPoolExecutor watchdog(){
        var e=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"crawlseo-http-deadline");t.setDaemon(true);return t;});
        e.setRemoveOnCancelPolicy(true);e.setKeepAliveTime(10,TimeUnit.SECONDS);e.allowCoreThreadTimeOut(true);return e;
    }
    static int queuedWatchdogs(){return WATCHDOG.getQueue().size();}
}
