package ru.adops.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector;
import ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;
import static ru.adops.app.connector.gsc.GscIndexSitemapsConnector.*;
import ru.adops.app.connector.gsc.GscOAuthSafety;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Fixture-only read transport seam. No production transport, credentials, or I/O implementation. */
public interface GscIndexSitemapsFixtureProvider {
    String TRANSPORT_REVISION = "gsc-read-loopback-fixture-v1";
    int MAX_PHYSICAL_CALLS = 29;
    int MAX_REFRESH_BYTES = 16_384;
    record FixtureTransportDescriptor(URI origin, String routeMapSha256, String trustSha256,
                                      String clientIdSha256, String transportRevision) {
        public FixtureTransportDescriptor {
            if (origin == null || !"https".equals(origin.getScheme()) || !"127.0.0.1".equals(origin.getHost())
                || origin.getPort() < 1 || origin.getPort() > 65535
                || !("127.0.0.1:"+origin.getPort()).equals(origin.getRawAuthority())
                || !"".equals(origin.getRawPath()) || origin.getRawQuery()!=null || origin.getRawFragment()!=null
                || origin.getRawUserInfo()!=null || !shaShape(routeMapSha256) || !shaShape(trustSha256)
                || !shaShape(clientIdSha256) || !TRANSPORT_REVISION.equals(transportRevision))
                throw new IllegalArgumentException("Invalid fixture transport descriptor");
        }
        @Override public String toString(){return "FixtureTransportDescriptor[redacted]";}
    }
    record CallBudget(int maxResponseBytes, Duration timeout) {
        public CallBudget {
            if(maxResponseBytes<1 || maxResponseBytes>MAX_BYTES || timeout==null || timeout.isZero()
                || timeout.isNegative() || timeout.compareTo(READ_TIMEOUT)>0)
                throw new IllegalArgumentException("Invalid fixture call budget");
        }
    }
    /** Must be committed once just before the sole physical socket connect. Failure means no dial. */
    @FunctionalInterface interface PreDial { void beforeConnect(); }
    /** Ephemeral raw refresh response. Never serialized, hashed, logged or put in a result. */
    @com.fasterxml.jackson.annotation.JsonIgnoreType
    final class RefreshReply implements AutoCloseable {
        private final int status;
        private byte[] body;
        private final Instant receivedAt;
        public RefreshReply(int status, byte[] body, Instant receivedAt){
            if(status<100||status>599||body==null||body.length>MAX_REFRESH_BYTES||receivedAt==null)
                throw new IllegalArgumentException("Invalid fixture refresh response");
            this.status=status;this.body=body.clone();this.receivedAt=receivedAt;
        }
        public int status(){return status;}
        /** Caller must wipe the returned copy in its finally block. */
        public synchronized byte[] body(){if(body==null)throw new IllegalStateException("Refresh reply closed");return body.clone();}
        public Instant receivedAt(){return receivedAt;}
        @Override public synchronized void close(){if(body!=null){Arrays.fill(body,(byte)0);body=null;}}
        @Override public String toString(){return "RefreshReply[redacted]";}
    }
    interface Session extends AutoCloseable {
        RefreshReply refresh(GscOAuthSafety.Secret refreshToken, CallBudget budget, PreDial fence);
        Response read(Request request, GscOAuthSafety.Secret accessToken, CallBudget budget, PreDial fence);
        @Override void close();
    }
    FixtureTransportDescriptor descriptor();
    /** Must be memory-only; no implicit dispatch, token exchange, or socket creation. */
    Session open(Binding binding, List<Request> frozenPlan);

    /** Independently reconstruct the fixed logical sequence; these HTTPS URIs are never dial targets. */
    static List<Request> exactPlan(Binding binding){
        Objects.requireNonNull(binding);
        String base="https://www.googleapis.com/webmasters/v3/sites/"+segment(binding.propertyId());
        var result=new ArrayList<Request>();
        result.add(get(Endpoint.PROPERTY,base));
        var mapper=new ObjectMapper();
        for(String url:binding.inspectionUrls()){
            var json=mapper.createObjectNode().put("inspectionUrl",url).put("siteUrl",binding.propertyId()).put("languageCode","en-US");
            byte[] body;
            try{body=mapper.writeValueAsBytes(json);}
            catch(Exception e){throw new IllegalArgumentException("Invalid fixture inspection plan");}
            result.add(new Request(Endpoint.INSPECT,Method.POST,
                URI.create("https://searchconsole.googleapis.com/v1/urlInspection/index:inspect"),body,MAX_BYTES,READ_TIMEOUT));
        }
        if(binding.includeSitemapList())result.add(get(Endpoint.SITEMAPS_LIST,base+"/sitemaps"));
        for(String url:binding.sitemapDetailUrls())result.add(get(Endpoint.SITEMAP_GET,base+"/sitemaps/"+segment(url)));
        result.add(get(Endpoint.PROPERTY_RECHECK,base));
        if(result.size()<3||result.size()>MAX_CALLS)throw new IllegalArgumentException("Invalid fixture read count");
        return List.copyOf(result);
    }
    static String inventoryDigest(Binding b){
        var r=new ArrayList<String>();r.add(REVISION+":inventory");r.add(Integer.toString(b.approvedUrls().size()));
        r.addAll(b.approvedUrls());return recordsDigest(r);
    }
    static String selectionDigest(Binding b){
        var r=new ArrayList<String>();r.add(REVISION+":selection");r.add("inspect");
        r.add(Integer.toString(b.inspectionUrls().size()));r.addAll(b.inspectionUrls());
        r.add("list");r.add(Boolean.toString(b.includeSitemapList()));r.add("detail");
        r.add(Integer.toString(b.sitemapDetailUrls().size()));r.addAll(b.sitemapDetailUrls());return recordsDigest(r);
    }
    static String recordsDigest(List<String> records){
        try {
            MessageDigest d=MessageDigest.getInstance("SHA-256");
            for(String r:records){byte[] b=r.getBytes(StandardCharsets.UTF_8);d.update(ByteBuffer.allocate(4).putInt(b.length).array());d.update(b);}
            return HexFormat.of().formatHex(d.digest());
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException("Fixture digest unavailable");}
    }
    static boolean sameLogicalRequest(Request expected,Request actual){
        return expected!=null && actual!=null && expected.endpoint()==actual.endpoint() && expected.method()==actual.method()
            && expected.uri().equals(actual.uri()) && Arrays.equals(expected.body(),actual.body())
            && GscIndexSitemapsConnector.requestDigest(expected).equals(GscIndexSitemapsConnector.requestDigest(actual));
    }
    private static Request get(Endpoint endpoint,String uri){
        return new Request(endpoint,Method.GET,URI.create(uri),new byte[0],MAX_BYTES,READ_TIMEOUT);
    }
    private static String segment(String raw){
        var out=new StringBuilder();for(byte b:raw.getBytes(StandardCharsets.UTF_8)){int c=b&255;
            if(c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||c=='-'||c=='.'||c=='_'||c=='~')out.append((char)c);
            else out.append('%').append("0123456789ABCDEF".charAt(c>>>4)).append("0123456789ABCDEF".charAt(c&15));}
        return out.toString();
    }
    private static boolean shaShape(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
}
