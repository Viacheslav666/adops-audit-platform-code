package ru.adops.domain.http.transport;

import javax.net.ssl.*;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;
import static ru.adops.domain.http.transport.GuardedHttpWalk.*;

/**
 * Direct JDK HTTP/1.1 GET adapter. No URL client, system DNS, proxies, pooling, cookies,
 * credentials, redirect handling or retries. Not wired in the application.
 */
public final class PinnedSocketHttp11Connector implements PinnedConnector {
    @FunctionalInterface interface SocketProvider { Socket open() throws IOException; }

    private static final ScheduledThreadPoolExecutor WATCHDOG = watchdog();
    private final SocketProvider sockets;
    private final SSLSocketFactory tlsFactory;
    private final Runnable beforeDial;

    private static ScheduledThreadPoolExecutor watchdog() {
        var executor = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "adops-http-deadline"); t.setDaemon(true); return t;
        });
        executor.setRemoveOnCancelPolicy(true);
        executor.setKeepAliveTime(10,TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    /**
     * Production construction seam: stock SunJSSE PKIX + administrator-controlled JVM truststore.
     * No client key managers, no configured custom SSLSocketFactory, never trust-all.
     * Must still be combined with reviewed DNS/egress/admission, not enabled by this factory alone.
     */
    public static PinnedSocketHttp11Connector systemTrust() throws GeneralSecurityException {return systemTrust(()->{});}
    /** Server-owned pilot pre-dial authorization callback. */
    public static PinnedSocketHttp11Connector systemTrust(Runnable beforeDial) throws GeneralSecurityException {
        requireOfflineTrustConfiguration();
        TrustManagerFactory trust = TrustManagerFactory.getInstance("PKIX", "SunJSSE");
        trust.init((KeyStore)null);
        SSLContext ssl = SSLContext.getInstance("TLS","SunJSSE");
        ssl.init(new KeyManager[0],trust.getTrustManagers(),new SecureRandom());
        return new PinnedSocketHttp11Connector(() -> new Socket(Proxy.NO_PROXY),ssl.getSocketFactory(),beforeDial);
    }

    // Package-private test fixture injection. Never obtained from configuration or request payload.
    PinnedSocketHttp11Connector(SocketProvider sockets,SSLSocketFactory tlsFactory) {this(sockets,tlsFactory,()->{});}
    PinnedSocketHttp11Connector(SocketProvider sockets,SSLSocketFactory tlsFactory,Runnable beforeDial) {
        this.sockets=Objects.requireNonNull(sockets);this.tlsFactory=Objects.requireNonNull(tlsFactory);this.beforeDial=Objects.requireNonNull(beforeDial);
    }
    static int queuedWatchdogs(){return WATCHDOG.getQueue().size();}

    /**
     * Do not allow optional online certificate issuer/revocation fetches from arbitrary URLs.
     * The current adapter performs normal offline PKIX path/hostname checks (not online
     * revocation checks). A network-independent revocation policy is a deployment gate.
     */
    private static void requireOfflineTrustConfiguration() throws GeneralSecurityException {
        for(String key:List.of("com.sun.security.enableAIAcaIssuers","com.sun.net.ssl.checkRevocation",
            "com.sun.security.enableCRLDP","ocsp.enable")) {
            if(Boolean.parseBoolean(System.getProperty(key)) || Boolean.parseBoolean(Security.getProperty(key)))
                throw new GeneralSecurityException("Online certificate retrieval unsupported");
        }
    }

    @Override public Exchange get(PinnedGet request) throws Unavailable {
        Socket raw=null;SSLSocket tls=null;ScheduledFuture<?> watchdog=null;
        try {
            validate(request);
            long start=System.nanoTime(), deadline=start+TimeUnit.MILLISECONDS.toNanos(request.totalRemainingMs());
            boolean https=request.tlsServerName()!=null;
            if(https) requireOfflineTrustConfiguration();
            // The input address has already passed raw-byte policy checks. getByAddress does not resolve.
            InetAddress numeric=InetAddress.getByAddress(request.pin().bytes());
            InetSocketAddress endpoint=new InetSocketAddress(numeric,request.port());
            raw=sockets.open();
            if(raw==null || raw.isConnected() || raw.isClosed())throw new IOException("Invalid socket state");
            Socket closeTarget=raw;
            watchdog=WATCHDOG.schedule(() -> closeQuietly(closeTarget), remainingNanos(deadline), TimeUnit.NANOSECONDS);
            beforeDial.run(); // immediately before physical connect; never enlarge deadline after authorization
            raw.connect(endpoint,Math.min(request.connectTimeoutMs(),remainingMs(deadline)));
            assertPeer(raw,request);
            raw.setSoTimeout(Math.min(request.readTimeoutMs(),remainingMs(deadline)));
            Socket stream=raw;
            if(https) {
                // Layer over the verified established connection; logical DNS identity is used
                // for TLS/SNI/hostname checks only, never for a new connection.
                Socket layered=tlsFactory.createSocket(raw,request.tlsServerName(),request.port(),true);
                if(!(layered instanceof SSLSocket ssl)) {closeQuietly(layered);throw new IOException("Not TLS");}
                tls=ssl;
                assertPeer(tls,request);
                tls.setUseClientMode(true);
                SSLParameters params=tls.getSSLParameters();
                params.setEndpointIdentificationAlgorithm("HTTPS");
                params.setServerNames(List.of(new SNIHostName(request.tlsServerName())));
                params.setProtocols(new String[]{"TLSv1.3","TLSv1.2"});
                params.setApplicationProtocols(new String[]{"http/1.1"});
                tls.setSSLParameters(params);
                tls.setSoTimeout(Math.min(request.readTimeoutMs(),remainingMs(deadline)));
                tls.startHandshake();
                assertPeer(tls,request);
                var session=tls.getSession();
                var chain=session.getPeerCertificates();
                if(!request.tlsServerName().equalsIgnoreCase(session.getPeerHost())||chain.length==0||
                    !(chain[0] instanceof java.security.cert.X509Certificate leaf))
                    throw new SSLPeerUnverifiedException("TLS identity unavailable");
                // Even when the leaf is directly trusted as a trust anchor, require current validity.
                leaf.checkValidity();
                String alpn=tls.getApplicationProtocol();
                if(alpn!=null&&!alpn.isEmpty()&&!alpn.equals("http/1.1")) throw new IOException("Unsupported ALPN");
                stream=tls;
            }
            // Verify peer again before the only application write. No retry or second DNS/dial.
            assertPeer(stream,request);remainingMs(deadline);
            String path=request.url().getRawPath()+(request.url().getRawQuery()==null?"":"?"+request.url().getRawQuery());
            StringBuilder wire=new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\n");
            for(Header header:request.requestHeaders()) wire.append(header.name()).append(": ").append(header.value()).append("\r\n");
            byte[] bytes=wire.append("\r\n").toString().getBytes(StandardCharsets.US_ASCII);
            if(bytes.length>8192)throw new IOException("Request too large");
            stream.getOutputStream().write(bytes);
            stream.getOutputStream().flush();
            remainingMs(deadline);
            var parsed=StrictHttp11Response.read(stream,request,deadline);
            remainingMs(deadline);
            assertPeer(stream,request);
            return new Exchange(new PublicAddress(stream.getInetAddress().getAddress()),https?request.tlsServerName():null,
                https,parsed.status(),parsed.headers(),parsed.body(),parsed.completeBody());
        }catch(IOException|GeneralSecurityException|RuntimeException ex){
            // Deliberately do not leak URL, credentials, response or low-level socket diagnostics.
            throw new Unavailable();
        }finally{
            // Closing the raw transport first prevents a blocking TLS close-notify write.
            closeQuietly(raw);closeQuietly(tls);
            if(watchdog!=null)watchdog.cancel(false);
        }
    }

    private static void validate(PinnedGet r) throws IOException {
        if(r==null||!r.pin().isPublic())throw new IOException("Forbidden pin");
        URI canonical=ApprovedTargets.canonical(r.url());
        if(!canonical.equals(r.url())||!r.hostHeader().equals(canonical.getHost()))throw new IOException("Invalid authority");
        boolean tls=canonical.getScheme().equals("https");
        if(r.port()!=(tls?443:80)||!Objects.equals(r.tlsServerName(),tls?canonical.getHost():null))
            throw new IOException("Logical identity mismatch");
        if(r.connectTimeoutMs()<1||r.connectTimeoutMs()>10_000||r.readTimeoutMs()<1||r.readTimeoutMs()>10_000||
            r.totalRemainingMs()<1||r.totalRemainingMs()>30_000||r.maxBodyBytes()<0||r.maxBodyBytes()>8_388_608||
            r.maxHeaderBytes()<1||r.maxHeaderBytes()>65_536||r.maxHeaderValues()<1||r.maxHeaderValues()>128)
            throw new IOException("Invalid budgets");
    }

    private static void assertPeer(Socket s,PinnedGet r) throws IOException {
        if(!s.isConnected()||s.isClosed()||s.getInetAddress()==null||s.getPort()!=r.port()||
            !r.pin().equals(new PublicAddress(s.getInetAddress().getAddress())))throw new IOException("Peer mismatch");
    }

    private static void closeQuietly(Socket socket) {
        if(socket!=null)try{socket.close();}catch(IOException ignored){}
    }
    static long remainingNanos(long deadline) throws SocketTimeoutException {
        long left=deadline-System.nanoTime();if(left<=0)throw new SocketTimeoutException("Deadline expired");return left;
    }
    static int remainingMs(long deadline) throws SocketTimeoutException {
        return (int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(remainingNanos(deadline)));
    }
}
