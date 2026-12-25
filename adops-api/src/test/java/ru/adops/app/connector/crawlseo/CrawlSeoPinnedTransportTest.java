package ru.adops.app.connector.crawlseo;
import org.junit.jupiter.api.Test;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.app.connector.crawlseo.CrawlSeoConnector.*;

class CrawlSeoPinnedTransportTest {
    static final UUID W=UUID.randomUUID(),P=UUID.randomUUID(),C=UUID.randomUUID();
    static final URI ORIGIN=URI.create("https://crawlseo.internal:8443");
    static final URI GET=ORIGIN.resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=500");
    static Binding binding(){return new Binding(W,P,C,ORIGIN,"ref1",VERSION,"site1","example.com");}
    static PublicAddress pin(){return new PublicAddress(new byte[]{10,1,2,3});}
    static Get request(URI uri){return new Get(W,P,C,uri,"ref1",TIMEOUT,MAX_BYTES);}
    @Test void mismatchesBeforeSecretLookupOrNetwork()throws Exception{
        AtomicInteger calls=new AtomicInteger();var t=CrawlSeoPinnedTransport.systemTrust(binding(),pin(),(w,p,c,r,b)->{calls.incrementAndGet();throw new AssertionError("no secret lookup");});
        for(URI u:new URI[]{URI.create("https://other.internal/api/v1/sites/site1/crawls/crawl1/issues?limit=500"),ORIGIN.resolve("/api/v1/sites/site2/crawls/crawl1/issues?limit=500"),ORIGIN.resolve("/api/v1/sites/site1/crawls/latest/issues?limit=500"),ORIGIN.resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=500&severity=INFO"),URI.create(GET+"#fragment"),ORIGIN.resolve("/api/v1/sites/site1/crawls/crawl1/issues?limit=501")})
            assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(request(u))).reason());
        assertEquals(Reason.SCOPE_MISMATCH,assertThrows(Failure.class,()->t.get(new Get(UUID.randomUUID(),P,C,GET,"ref1",TIMEOUT,MAX_BYTES))).reason());
        assertEquals(0,calls.get());
    }
    @Test void scopedSecretLookupAndInvalidKeyWipedWithoutNetwork()throws Exception{
        char[] key="invalid\r\nkey".toCharArray();AtomicInteger calls=new AtomicInteger();
        var t=CrawlSeoPinnedTransport.systemTrust(binding(),pin(),(w,p,c,r,b)->{assertEquals(W,w);assertEquals(P,p);assertEquals(C,c);assertEquals("ref1",r);assertEquals(TIMEOUT,b);calls.incrementAndGet();return key;});
        assertEquals(Reason.AUTH_DENIED,assertThrows(Failure.class,()->t.get(request(GET))).reason());assertEquals(1,calls.get());assertArrayEquals(new char[key.length],key);
    }
    @Test void lateProviderCannotDial()throws Exception{
        char[] key="fixture".toCharArray();var t=CrawlSeoPinnedTransport.systemTrust(binding(),pin(),(w,p,c,r,b)->{try{Thread.sleep(30);}catch(InterruptedException e){Thread.currentThread().interrupt();}return key;});
        var req=new Get(W,P,C,GET,"ref1",Duration.ofMillis(1),100);
        assertEquals(Reason.DEADLINE_EXCEEDED,assertThrows(Failure.class,()->t.get(req)).reason());assertArrayEquals(new char[key.length],key);
    }
}
