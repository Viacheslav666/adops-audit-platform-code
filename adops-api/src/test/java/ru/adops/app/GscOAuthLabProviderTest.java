package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ru.adops.app.connector.gsc.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GscOAuthLabProviderTest {
    @TempDir Path temp;
    @Test void exactFixtureSeamAndFenceBeforePhysicalRequest()throws Exception{
        var callback=URI.create("http://127.0.0.1:9443/oauth/gsc/callback");String property="https://example.test/";
        var now=Instant.parse("2026-03-01T10:00:00Z");
        var binding=new GscOAuthSafety.Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"a".repeat(64),"b".repeat(64));
        try(var lab=new GscOAuthIssuerLab(temp,callback,property,Clock.fixed(now,ZoneOffset.UTC));
            var material=GscOAuthSafety.issue(new GscOAuthSafety.StateBinding(binding,"oidc:"+"c".repeat(64),"d".repeat(64)),now);
            var browser=lab.client()){
            var p=new GscOAuthLabProvider(lab,property);
            assertEquals(lab.authorizeEndpoint(),p.authorizationEndpoint());
            assertEquals(lab.clientId(),p.clientId());
            byte[] state=material.state().copy();String text;
            try{text=new String(state,StandardCharsets.US_ASCII);}finally{Arrays.fill(state,(byte)0);}
            var r=browser.send(HttpRequest.newBuilder(lab.authorizeUri(text,material.challenge())).GET().build(),HttpResponse.BodyHandlers.discarding());
            assertEquals(303,r.statusCode());
            URI target=URI.create(r.headers().firstValue("location").orElseThrow());
            String code=Arrays.stream(target.getRawQuery().split("&")).filter(q->q.startsWith("code=")).findFirst().orElseThrow().substring(5);
            AtomicInteger checks=new AtomicInteger();
            Runnable deny=()->{checks.incrementAndGet();throw new IllegalStateException("Fixture fence revoked");};
            assertThrows(IllegalArgumentException.class,()->p.exchange(code,material.verifier(),URI.create("http://127.0.0.1:1234/oauth/gsc/callback"),deny));
            assertEquals(0,checks.get());assertEquals(0,lab.tokenCalls());
            assertThrows(IllegalStateException.class,()->p.exchange(code,material.verifier(),callback,deny));
            assertEquals(1,checks.get());assertEquals(0,lab.tokenCalls());
            byte[] raw=p.exchange(code,material.verifier(),callback,checks::incrementAndGet);
            assertEquals(2,checks.get());assertEquals(1,lab.tokenCalls());
            try(var tokens=GscOAuthSafety.parseTokenResponse(raw,GscOAuthSafety.Exchange.NEW_GRANT,now)){
                assertThrows(IllegalArgumentException.class,()->p.property("sc-domain:other.test",tokens.access(),deny));
                assertThrows(IllegalStateException.class,()->p.property(property,tokens.access(),deny));
                assertEquals(0,lab.propertyCalls());assertEquals(3,checks.get());
                byte[] result=p.property(property,tokens.access(),checks::incrementAndGet);
                try{assertTrue(new String(result,StandardCharsets.UTF_8).contains("siteOwner"));}finally{Arrays.fill(result,(byte)0);}
                assertEquals(1,lab.propertyCalls());assertEquals(4,checks.get());
                lab.propertyMode(GscOAuthIssuerLab.PropertyMode.REDIRECT);
                assertThrows(IllegalStateException.class,()->p.property(property,tokens.access(),checks::incrementAndGet));
                assertEquals(2,lab.propertyCalls());assertEquals(5,checks.get());
            }finally{Arrays.fill(raw,(byte)0);}
        }
    }
}