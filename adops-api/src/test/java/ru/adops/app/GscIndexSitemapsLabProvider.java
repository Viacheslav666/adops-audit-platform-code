package ru.adops.app;

import ru.adops.app.connector.gsc.GscIndexSitemapsConnector;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;
import ru.adops.app.connector.gsc.GscOAuthIssuerLab;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;

/** TEST ONLY. Closed numeric-loopback TLS fixture; deliberately no production provider bean. */
final class GscIndexSitemapsLabProvider implements GscIndexSitemapsFixtureProvider {
    private static final byte[] LOOP={127,0,0,1};
    private static final int HEADER_CAP=16_384;
    private static final String TOKEN="/fixture/token";
    private static final String GSC="/fixture/gsc";
    private static final String JSON="application/json";
    private final GscOAuthIssuerLab lab;
    private final FixtureTransportDescriptor descriptor;
    GscIndexSitemapsLabProvider(GscOAuthIssuerLab lab){
        this.lab=Objects.requireNonNull(lab);
        String routeDigest=GscIndexSitemapsFixtureProvider.recordsDigest(List.of(TRANSPORT_REVISION,
            "POST /fixture/token","GET /fixture/gsc/webmasters/v3/sites/{property}",
            "POST /fixture/gsc/v1/urlInspection/index:inspect",
            "GET /fixture/gsc/webmasters/v3/sites/{property}/sitemaps",
            "GET /fixture/gsc/webmasters/v3/sites/{property}/sitemaps/{detail}",
            "GET /fixture/gsc/webmasters/v3/sites/{property}","single connect, no retry"));
        this.descriptor=new FixtureTransportDescriptor(lab.gscOrigin(),routeDigest,lab.trustSha256(),
            GscIndexSitemapsConnector.sha(lab.clientId()),TRANSPORT_REVISION);
    }
    @Override public FixtureTransportDescriptor descriptor(){return descriptor;}

    @Override public Session open(Binding binding,List<Request> frozenPlan){
        if(binding==null||!lab.propertyId().equals(binding.propertyId())||frozenPlan==null)
            throw new IllegalArgumentException("Invalid fixture read binding");
        List<Request> expected=GscIndexSitemapsFixtureProvider.exactPlan(binding);
        if(expected.size()!=frozenPlan.size())throw new IllegalArgumentException("Invalid fixture read plan");
        for(int i=0;i<expected.size();i++){
            Request supplied=frozenPlan.get(i);
            if(!GscIndexSitemapsFixtureProvider.sameLogicalRequest(expected.get(i),supplied)
                ||supplied.maxResponseBytes()!=MAX_BYTES||!READ_TIMEOUT.equals(supplied.timeout()))
                throw new IllegalArgumentException("Invalid fixture read plan");
        }
        // Only a memory session; no socket or token action until the explicit fence.
        return new LabSession(expected);
    }

    private final class LabSession implements Session {
        private final List<Request> expected;
        private final long began=System.nanoTime();
        private int consumed,readIndex,bytes;
        private byte[] currentAccess;
        private boolean refreshed,closed;
        LabSession(List<Request> expected){this.expected=expected;}
        @Override public synchronized RefreshReply refresh(GscOAuthSafety.Secret refreshToken,CallBudget budget,PreDial fence){
            byte[] secret=null,form=null;
            try {
                if(closed||consumed!=0||refreshToken==null||budget==null||fence==null)throw failure(Reason.INVALID_RESPONSE);
                int max=Math.min(MAX_REFRESH_BYTES,cap(budget.maxResponseBytes()));
                Duration timeout=timeout(budget.timeout());
                secret=refreshToken.copy();
                if(secret.length<1||secret.length>GscOAuthSafety.MAX_SECRET)throw failure(Reason.INVALID_RESPONSE);
                form=refreshForm(secret);
                if(form.length>MAX_REFRESH_BYTES)throw failure(Reason.LIMIT);
                consumed++; // No retry even when fence or socket fails.
                Instant started=lab.fixtureNow();
                try(RawResponse r=exchange("POST",TOKEN,"application/x-www-form-urlencoded",form,null,max,timeout,fence)){
                    charge(r.bytes.length);
                    Instant at=lab.fixtureNow();
                    if(r.status==200&&jsonType(r.contentType)&&r.bytes.length>0){
                        // Independent memory-only check binds subsequent reads to this job's access value.
                        // Worker still parses independently, checks lifetime, commits refresh/rotation.
                        try(var material=GscOAuthSafety.parseTokenResponse(r.bytes,GscOAuthSafety.Exchange.REFRESH,started)){
                            currentAccess=material.access().copy();refreshed=true;
                        }catch(RuntimeException invalid){close();}
                    } else {close();}
                    if(r.status==200&&!jsonType(r.contentType))throw failure(Reason.INVALID_RESPONSE);
                    return new RefreshReply(r.status,r.bytes,at);
                }
            }catch(RuntimeException e){close();throw redacted(e);}
            finally{wipe(secret);wipe(form);}
        }
        @Override public synchronized Response read(Request request,GscOAuthSafety.Secret accessToken,CallBudget budget,PreDial fence){
            byte[] supplied=null,body=null;
            try {
                if(closed||!refreshed||readIndex>=expected.size()||consumed>=MAX_PHYSICAL_CALLS
                    ||request==null||accessToken==null||budget==null||fence==null)
                    throw failure(Reason.INVALID_RESPONSE);
                Request next=expected.get(readIndex);
                if(!GscIndexSitemapsFixtureProvider.sameLogicalRequest(next,request))
                    throw failure(Reason.SCOPE_MISMATCH);
                supplied=accessToken.copy();
                if(currentAccess==null||!MessageDigest.isEqual(currentAccess,supplied)||!bearer(supplied))
                    throw failure(Reason.AUTH_OR_QUOTA_DENIED);
                int max=cap(Math.min(request.maxResponseBytes(),budget.maxResponseBytes()));
                Duration timeout=timeout(min(request.timeout(),budget.timeout()));
                body=next.body();
                // Use canonical expected route and body, never concatenate response-derived paths.
                String route=GSC+next.uri().getRawPath();
                readIndex++;consumed++; // In-memory one-attempt fence in addition to durable PreDial.
                try(RawResponse r=exchange(next.method().name(),route,body.length==0?null:JSON,body,supplied,max,timeout,fence)){
                    charge(r.bytes.length);
                    Response result=new Response(r.status,r.contentType,r.bytes,lab.fixtureNow());
                    if(r.status!=200||!jsonType(r.contentType)||readIndex==expected.size())close();
                    return result;
                }
            }catch(RuntimeException e){close();throw redacted(e);}
            finally{wipe(supplied);wipe(body);}
        }
        private int cap(int requested){
            int remaining=MAX_TOTAL_BYTES-bytes;
            if(remaining<=0||requested<1)throw failure(Reason.LIMIT);
            return Math.min(remaining,requested);
        }
        private Duration timeout(Duration requested){
            long elapsed=System.nanoTime()-began;
            if(elapsed<0||elapsed>=TOTAL_TIMEOUT.toNanos())throw failure(Reason.UNKNOWN_OUTCOME);
            return Duration.ofNanos(Math.min(requested.toNanos(),TOTAL_TIMEOUT.toNanos()-elapsed));
        }
        private void charge(int received){if(received<0||received>MAX_TOTAL_BYTES-bytes)throw failure(Reason.LIMIT);bytes+=received;}
        @Override public synchronized void close(){closed=true;refreshed=false;wipe(currentAccess);currentAccess=null;}
        @Override public String toString(){return "GscReadLabSession[redacted]";}
    }
    private static Duration min(Duration a,Duration b){return a.compareTo(b)<0?a:b;}
    private byte[] refreshForm(byte[] token){
        // Fixed form names/client test identity; no URI/log/string token material.
        try(WipeBuffer raw=new WipeBuffer()){
            raw.writeBytes(ascii("grant_type=refresh_token&client_id="));
            appendEncoded(raw,ascii(lab.clientId()));raw.writeBytes(ascii("&client_secret="));
            appendEncoded(raw,ascii(lab.clientSecret()));raw.writeBytes(ascii("&refresh_token="));
            appendEncoded(raw,token);return raw.toByteArray();
        }
    }
    private static void appendEncoded(ByteArrayOutputStream out,byte[] raw){
        for(byte b:raw){int c=b&255;if(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='-'||c=='_'||c=='.'||c=='~')out.write(c);
            else{out.write('%');out.write("0123456789ABCDEF".charAt(c>>>4));out.write("0123456789ABCDEF".charAt(c&15));}}
    }
    private static boolean bearer(byte[] raw){
        if(raw==null||raw.length<1||raw.length>GscOAuthSafety.MAX_SECRET)return false;
        boolean padding=false;int count=0;
        for(byte b:raw){int c=b&255;if(c=='='){padding=true;continue;}
            if(padding||!(c>='a'&&c<='z'||c>='A'&&c<='Z'||c>='0'&&c<='9'||c=='.'||c=='_'||c=='~'||c=='+'||c=='/'||c=='-'))return false;
            count++;
        }
        return count>0;
    }
    private static boolean jsonType(String media){return media!=null&&media.length()<=128&&media.matches("(?i)application/json(?:\\s*;\\s*charset=UTF-8)?");}
    private static byte[] ascii(String s){return s.getBytes(StandardCharsets.US_ASCII);}
    private static void wipe(byte[] b){if(b!=null)Arrays.fill(b,(byte)0);}
    private static Failure failure(Reason r){return new Failure(r);}
    private static RuntimeException redacted(RuntimeException e){return e instanceof Failure f?failure(f.reason()):failure(Reason.UNKNOWN_OUTCOME);}
    private static final class WipeBuffer extends ByteArrayOutputStream {
        @Override public void close(){Arrays.fill(buf,(byte)0);reset();}
    }
    private record RawResponse(int status,String contentType,byte[] bytes) implements AutoCloseable {
        @Override public void close(){wipe(bytes);}
        @Override public String toString(){return "RawFixtureResponse[redacted]";}
    }

    /** One physical connect, direct numeric address, explicit isolated trust and peer pin, absolute time budget. */
    private RawResponse exchange(String method,String path,String media,byte[] body,byte[] bearer,int cap,
                                 Duration limit,PreDial fence){
        final long started=System.nanoTime();
        if(!(path.equals(TOKEN)||path.startsWith(GSC+"/webmasters/v3/sites/")||path.equals(GSC+"/v1/urlInspection/index:inspect"))
            ||path.indexOf('?')>=0||path.indexOf('#')>=0||path.length()>25_000
            ||(!"GET".equals(method)&&!"POST".equals(method))
            ||(bearer==null)!=path.equals(TOKEN)||!descriptor.origin().equals(lab.gscOrigin()))
            throw failure(Reason.INVALID_RESPONSE);
        try(Socket raw=new Socket(Proxy.NO_PROXY);
            ScheduledExecutorService timer=Executors.newSingleThreadScheduledExecutor(r->Thread.ofVirtual().name("gsc-fixture-timeout").unstarted(r))){
            // Closing the actual socket on the monotonic deadline bounds handshake, writes and body reads as well.
            ScheduledFuture<?> close=timer.schedule(()->{try{raw.close();}catch(IOException ignored){}},limit.toNanos(),TimeUnit.NANOSECONDS);
            try {
                InetAddress loop=InetAddress.getByAddress(LOOP);
                var dest=new InetSocketAddress(loop,descriptor.origin().getPort());
                int connectTimeout=leftMillis(started,limit);
                fence.beforeConnect(); // mandatory durable pre-dial CAS; no retry on rejection.
                raw.connect(dest,Math.min(connectTimeout,leftMillis(started,limit)));
                if(!loop.equals(raw.getInetAddress())||raw.getPort()!=descriptor.origin().getPort())throw failure(Reason.SCOPE_MISMATCH);
                try(SSLSocket ssl=(SSLSocket)lab.trust().getSocketFactory().createSocket(raw,"127.0.0.1",dest.getPort(),true)){
                    SSLParameters params=ssl.getSSLParameters();params.setEndpointIdentificationAlgorithm("HTTPS");ssl.setSSLParameters(params);
                    ssl.setSoTimeout(leftMillis(started,limit));ssl.startHandshake();
                    String pin=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(ssl.getSession().getPeerCertificates()[0].getEncoded()));
                    if(!descriptor.trustSha256().equals(pin))throw failure(Reason.SCOPE_MISMATCH);
                    ssl.setSoTimeout(leftMillis(started,limit));
                    var out=ssl.getOutputStream();
                    out.write(ascii(method+" "+path+" HTTP/1.1\r\nHost: 127.0.0.1:"+dest.getPort()
                        +"\r\nConnection: close\r\nAccept: application/json\r\nAccept-Encoding: identity\r\n"));
                    if(bearer!=null){out.write(ascii("Authorization: Bearer "));out.write(bearer);out.write(ascii("\r\n"));}
                    if(media!=null)out.write(ascii("Content-Type: "+media+"\r\nContent-Length: "+body.length+"\r\n"));
                    out.write(ascii("\r\n"));if(body.length>0)out.write(body);out.flush();
                    ssl.setSoTimeout(leftMillis(started,limit));var in=new BufferedInputStream(ssl.getInputStream(),4096);
                    RawResponse response=readResponse(in,cap);
                    try{leftMillis(started,limit);return response;}
                    catch(RuntimeException late){response.close();throw late;}
                }
            }finally{close.cancel(true);timer.shutdownNow();}
        }catch(Failure e){throw failure(e.reason());}
        catch(IOException|GeneralSecurityException|RuntimeException e){throw failure(Reason.UNKNOWN_OUTCOME);}
    }
    private static int leftMillis(long start,Duration limit){
        long left=limit.toNanos()-(System.nanoTime()-start);
        if(left<=0)throw failure(Reason.UNKNOWN_OUTCOME);
        return (int)Math.max(1,Math.min(10_000,(left+999_999)/1_000_000));
    }
    private static RawResponse readResponse(InputStream in,int cap)throws IOException{
        int[] left={HEADER_CAP};
        String statusLine=line(in,left);
        if(!statusLine.matches("HTTP/1\\.[01] [2-5][0-9]{2}(?: [\\x20-\\x7E]*)?"))throw failure(Reason.INVALID_RESPONSE);
        int status=Integer.parseInt(statusLine.substring(9,12));
        Map<String,String> headers=new HashMap<>();
        for(;;){
            String l=line(in,left);if(l.isEmpty())break;
            int c=l.indexOf(':');if(c<1||!l.substring(0,c).matches("[!#$%&'*+.^_\u0060|~0-9A-Za-z-]+"))throw failure(Reason.INVALID_RESPONSE);
            String key=l.substring(0,c).toLowerCase(Locale.ROOT);
            if(Set.of("content-length","content-type","content-encoding","transfer-encoding").contains(key)){
                if(headers.putIfAbsent(key,l.substring(c+1).strip())!=null)throw failure(Reason.INVALID_RESPONSE);
            }
        }
        String length=headers.get("content-length"),encoding=headers.get("content-encoding");
        if(headers.containsKey("transfer-encoding")||(encoding!=null&&!"identity".equalsIgnoreCase(encoding))
            ||length==null||!length.matches("0|[1-9][0-9]{0,9}"))
            throw failure(Reason.INVALID_RESPONSE);
        long size=Long.parseLong(length);
        if(size>cap)throw failure(Reason.LIMIT);
        byte[] raw=in.readNBytes((int)size);
        if(raw.length!=size){wipe(raw);throw failure(Reason.UNKNOWN_OUTCOME);}
        return new RawResponse(status,headers.get("content-type"),raw);
    }
    private static String line(InputStream in,int[] left)throws IOException{
        var bytes=new ByteArrayOutputStream();
        while(left[0]-->0){
            int a=in.read();if(a<0)throw failure(Reason.UNKNOWN_OUTCOME);
            if(a=='\r'){if(left[0]--<=0||in.read()!='\n')throw failure(Reason.INVALID_RESPONSE);return bytes.toString(StandardCharsets.US_ASCII);}
            if(a!='\t'&&(a<32||a>126))throw failure(Reason.INVALID_RESPONSE);
            bytes.write(a);
        }
        throw failure(Reason.LIMIT);
    }
}
