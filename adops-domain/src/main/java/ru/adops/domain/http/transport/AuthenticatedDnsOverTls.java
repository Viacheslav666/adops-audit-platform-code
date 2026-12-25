package ru.adops.domain.http.transport;

import ru.adops.domain.scope.ScopeValidator;
import ru.adops.domain.scope.TrustedDnsTxtResolver;
import javax.net.ssl.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.*;
import java.security.*;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;
import static ru.adops.domain.scope.OwnershipVerificationPolicy.*;

/**
 * Standalone administrator-configured authenticated DNS-over-TLS adapter, fixed TCP 853.
 * One query/connection, numeric pin, stock PKIX, exact checked DNS question/transaction.
 * No Spring bean/default resolver, system DNS, cleartext, aliases, retries or fallback.
 */
public final class AuthenticatedDnsOverTls implements TrustedDnsTxtResolver,ControlledRawDnsResolver.Backend {
    public static final int PORT=853;
    /** Reserve both actual wire questions durably before calling the logical A+AAAA phase. */
    public static final int WIRE_QUERIES_PER_ADDRESS_LOOKUP=2;
    private static final int MAX_PAIR_BYTES=65_536;
    private static final int CONNECT_TIMEOUT_MS=5_000, READ_TIMEOUT_MS=5_000;
    private static final SecureRandom RANDOM=new SecureRandom();
    private static final ScheduledThreadPoolExecutor WATCHDOG=watchdog();

    /** Administrator-owned configuration, never request-selected. Exact public pin + DNS TLS identity. */
    public record Config(PublicAddress resolverPin,String tlsHostname,String resolverId,String resolverRevision){
        public Config{
            if(resolverPin==null||!resolverPin.isPublic()||tlsHostname==null||
                !tlsHostname.equals(ScopeValidator.canonicalClaimHost(tlsHostname)))
                throw new IllegalArgumentException("Invalid trusted resolver endpoint");
            new ResolverIdentity(Source.CONTROLLED_DNS_TXT,resolverId,resolverRevision);
        }
    }

    @FunctionalInterface interface SocketProvider { Socket open() throws IOException; }
    private final Config config;
    private final SocketProvider sockets;
    private final SSLSocketFactory tlsFactory;
    private final Runnable beforeDial;
    private final Clock clock;

    /**
     * Server-owned stock SunJSSE PKIX + administrator-controlled JVM truststore, no client key
     * managers, no user-configurable factory. Construction does not open a connection.
     * Enabling actual use requires separate live admission/consent + approved egress and capability.
     */
    public static AuthenticatedDnsOverTls systemTrust(Config config)throws GeneralSecurityException{ return systemTrust(config,()->{}); }
    /** Pilot use requires a server-owned, deadline-bounded authorization callback for every physical connection. */
    public static AuthenticatedDnsOverTls systemTrust(Config config,Runnable beforeDial)throws GeneralSecurityException{
        requireOfflineTrustConfiguration();
        TrustManagerFactory trust=TrustManagerFactory.getInstance("PKIX","SunJSSE");
        trust.init((KeyStore)null);
        SSLContext ssl=SSLContext.getInstance("TLS","SunJSSE");
        ssl.init(new KeyManager[0],trust.getTrustManagers(),new SecureRandom());
        return new AuthenticatedDnsOverTls(config,()->new Socket(Proxy.NO_PROXY),ssl.getSocketFactory(),Clock.systemUTC(),beforeDial);
    }
    // Package-private isolated fixture seam: no runtime flags and no production private pin permission.
    AuthenticatedDnsOverTls(Config config,SocketProvider sockets,SSLSocketFactory tlsFactory,Clock clock){this(config,sockets,tlsFactory,clock,()->{});}
    AuthenticatedDnsOverTls(Config config,SocketProvider sockets,SSLSocketFactory tlsFactory,Clock clock,Runnable beforeDial){
        this.config=Objects.requireNonNull(config);this.sockets=Objects.requireNonNull(sockets);
        this.tlsFactory=Objects.requireNonNull(tlsFactory);this.beforeDial=Objects.requireNonNull(beforeDial);this.clock=Objects.requireNonNull(clock);
    }
    public Config config(){return config;}
    @Override public Source source(){return Source.CONTROLLED_DNS_TXT;}
    @Override public String resolverId(){return config.resolverId();}
    @Override public String resolverRevision(){return config.resolverRevision();}
    static int queuedWatchdogs(){return WATCHDOG.getQueue().size();}

    @Override public TxtReceipt resolve(TxtQuestion question,int timeoutMs,int maxBytes){
        try{
            if(question==null||timeoutMs<1||timeoutMs>MAX_TIMEOUT_MS||maxBytes<12||maxBytes>MAX_RESPONSE_BYTES)
                throw new IllegalArgumentException("Invalid TXT request bounds");
            long deadline=deadline(timeoutMs);
            var q=DnsWireCodec.query(RANDOM.nextInt(65_536),question.absoluteQuestion(),DnsWireCodec.TXT);
            byte[] packet=exchange(q,deadline,Math.min(maxBytes,DnsWireCodec.MAX_FRAME));
            var parsed=DnsWireCodec.parse(packet,q,MAX_TXT_RECORDS);
            Instant observed=clock.instant();
            remainingNanos(deadline);
            return new TxtReceipt(question.workspaceId(),question.projectId(),question.claimId(),question.attemptId(),
                question.absoluteQuestion(),source(),resolverId(),resolverRevision(),UUID.randomUUID().toString(),
                observed,parsed.rcode(),parsed.complete(),parsed.truncated(),parsed.aliasEncountered(),parsed.txt(),
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packet)),packet.length);
        }catch(IOException|GeneralSecurityException|RuntimeException ex){
            // No raw packet/query/domain or low-level credential-bearing errors escape.
            throw new TrustedDnsTxtResolver.Unavailable();
        }
    }

    @Override public ControlledRawDnsResolver.Answers bothTypes(String absoluteQuestion,int timeoutMs,int maxAnswers)
        throws GuardedHttpWalk.Unavailable {
        try{
            if(absoluteQuestion==null||!absoluteQuestion.endsWith(".")||timeoutMs<1||timeoutMs>10_000||
                maxAnswers<1||maxAnswers>64)throw new IllegalArgumentException("Invalid address request bounds");
            String host=absoluteQuestion.substring(0,absoluteQuestion.length()-1);
            if(!host.equals(ScopeValidator.canonicalClaimHost(host)))throw new IllegalArgumentException("Exact canonical address host required");
            long deadline=deadline(timeoutMs);
            var answers=new ArrayList<ControlledRawDnsResolver.Record>();
            int remainingBytes=MAX_PAIR_BYTES;
            for(int type:new int[]{DnsWireCodec.A,DnsWireCodec.AAAA}){
                var q=DnsWireCodec.query(RANDOM.nextInt(65_536),absoluteQuestion,type);
                byte[] packet=exchange(q,deadline,Math.min(remainingBytes,DnsWireCodec.MAX_FRAME));
                remainingBytes-=packet.length;
                var parsed=DnsWireCodec.parse(packet,q,maxAnswers);
                if(parsed.rcode()!=0||!parsed.complete()||parsed.truncated()||parsed.aliasEncountered())throw new IOException("Incomplete address answer");
                if(parsed.addresses().size()>maxAnswers-answers.size())throw new IOException("Address answer cap");
                // Do not filter forbidden records into a pass. Raw bytes retained in parsed records;
                // any nonpublic answer invalidates the logical dual-family lookup.
                for(var record:parsed.addresses()){
                    if(!new PublicAddress(record.address()).isPublic())throw new IOException("Forbidden address answer");
                    answers.add(record);
                }
                remainingNanos(deadline);
            }
            if(answers.isEmpty())throw new IOException("Both address families empty");
            return new ControlledRawDnsResolver.Answers(absoluteQuestion,true,true,answers);
        }catch(IOException|GeneralSecurityException|RuntimeException ex){
            throw new GuardedHttpWalk.Unavailable();
        }
    }

    /** Single framed query and response via a separately authenticated pinned TLS connection. */
    private byte[] exchange(DnsWireCodec.Query query,long deadline,int maxBytes)throws IOException,GeneralSecurityException{
        if(maxBytes<12||maxBytes>DnsWireCodec.MAX_FRAME)throw new IOException("Frame cap unavailable");
        requireOfflineTrustConfiguration();
        Socket raw=null;SSLSocket tls=null;ScheduledFuture<?> watchdog=null;
        try{
            // Numeric bytes only. No getByName/getAllByName or ProxySelector.
            var endpoint=new InetSocketAddress(InetAddress.getByAddress(config.resolverPin().bytes()),PORT);
            remainingNanos(deadline);
            raw=sockets.open();
            if(raw==null||raw.isConnected()||raw.isClosed())throw new IOException("Invalid socket state");
            Socket closeTarget=raw;
            watchdog=WATCHDOG.schedule(()->closeQuietly(closeTarget),remainingNanos(deadline),TimeUnit.NANOSECONDS);
            beforeDial.run(); // immediately before physical connect; never enlarge deadline after authorization
            raw.connect(endpoint,Math.min(CONNECT_TIMEOUT_MS,remainingMs(deadline)));
            assertPeer(raw);
            raw.setSoTimeout(Math.min(READ_TIMEOUT_MS,remainingMs(deadline)));
            Socket layered=tlsFactory.createSocket(raw,config.tlsHostname(),PORT,true);
            if(!(layered instanceof SSLSocket ssl)){closeQuietly(layered);throw new IOException("TLS required");}
            tls=ssl;assertPeer(tls);tls.setUseClientMode(true);
            SSLParameters params=tls.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            params.setServerNames(List.of(new SNIHostName(config.tlsHostname())));
            params.setProtocols(new String[]{"TLSv1.3","TLSv1.2"});
            params.setApplicationProtocols(new String[]{"dot"});
            tls.setSSLParameters(params);
            tls.setSoTimeout(Math.min(READ_TIMEOUT_MS,remainingMs(deadline)));
            tls.startHandshake();assertPeer(tls);
            var session=tls.getSession();var chain=session.getPeerCertificates();
            if(!config.tlsHostname().equalsIgnoreCase(session.getPeerHost())||chain.length==0||
                !(chain[0] instanceof java.security.cert.X509Certificate cert))
                throw new SSLPeerUnverifiedException("Resolver TLS identity unavailable");
            cert.checkValidity();
            String alpn=tls.getApplicationProtocol();
            if(alpn!=null&&!alpn.isEmpty()&&!alpn.equals("dot"))throw new IOException("Unsupported resolver ALPN");

            byte[] q=query.bytes();
            byte[] framed=new byte[q.length+2];
            framed[0]=(byte)(q.length>>>8);framed[1]=(byte)q.length;
            System.arraycopy(q,0,framed,2,q.length);
            assertPeer(tls);remainingNanos(deadline);
            tls.getOutputStream().write(framed);tls.getOutputStream().flush();
            remainingNanos(deadline);
            InputStream in=tls.getInputStream();
            byte[] prefix=readExact(tls,in,2,deadline);
            int length=((prefix[0]&255)<<8)|(prefix[1]&255);
            if(length<12||length>maxBytes)throw new IOException("Response frame over/under cap");
            byte[] packet=readExact(tls,in,length,deadline);
            assertPeer(tls);remainingNanos(deadline);
            return packet;
        }finally{
            // Raw first prevents blocking TLS close-notify. Always cancel/remove watchdog.
            closeQuietly(raw);closeQuietly(tls);if(watchdog!=null)watchdog.cancel(false);
        }
    }

    private static byte[] readExact(Socket s,InputStream in,int length,long deadline)throws IOException{
        byte[] bytes=new byte[length];int offset=0;
        while(offset<length){
            s.setSoTimeout(Math.min(READ_TIMEOUT_MS,remainingMs(deadline)));
            int n=in.read(bytes,offset,length-offset);if(n<=0)throw new IOException("Short DNS frame");
            offset+=n;remainingNanos(deadline);
        }
        return bytes;
    }
    private void assertPeer(Socket s)throws IOException{
        if(!s.isConnected()||s.isClosed()||s.getInetAddress()==null||s.getPort()!=PORT||
            !config.resolverPin().equals(new PublicAddress(s.getInetAddress().getAddress())))
            throw new IOException("Resolver peer mismatch");
    }
    private static long deadline(int ms){return System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(ms);}
    private static long remainingNanos(long deadline)throws SocketTimeoutException{
        long n=deadline-System.nanoTime();if(n<=0)throw new SocketTimeoutException("Resolver deadline expired");return n;
    }
    private static int remainingMs(long deadline)throws SocketTimeoutException{
        return (int)Math.max(1,TimeUnit.NANOSECONDS.toMillis(remainingNanos(deadline)));
    }
    private static void closeQuietly(Socket socket){if(socket!=null)try{socket.close();}catch(IOException ignored){}}
    private static ScheduledThreadPoolExecutor watchdog(){
        var e=new ScheduledThreadPoolExecutor(1,r->{Thread t=new Thread(r,"adops-dot-deadline");t.setDaemon(true);return t;});
        e.setRemoveOnCancelPolicy(true);e.setKeepAliveTime(10,TimeUnit.SECONDS);e.allowCoreThreadTimeOut(true);return e;
    }
    /** Refuse optional online certificate issuer/revocation retrieval; vetted immutable JVM policy required. */
    private static void requireOfflineTrustConfiguration()throws GeneralSecurityException{
        for(String key:List.of("com.sun.security.enableAIAcaIssuers","com.sun.net.ssl.checkRevocation",
            "com.sun.security.enableCRLDP","ocsp.enable")){
            if(Boolean.parseBoolean(System.getProperty(key))||Boolean.parseBoolean(Security.getProperty(key)))
                throw new GeneralSecurityException("Online certificate retrieval unsupported");
        }
    }
}
