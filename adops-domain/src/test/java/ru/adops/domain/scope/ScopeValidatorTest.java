package ru.adops.domain.scope;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.scope.ScopeValidator.*;

class ScopeValidatorTest {
    private static final UUID A=UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID B=UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static TargetInput t(UUID id,String host,String url){return new TargetInput(id,host,url);}

    @Test void exactAsciiHostAndConservativeIdnaAlabel(){
        assertEquals("example.com",canonicalClaimHost("Example.COM"));
        assertEquals("www.example.com",canonicalClaimHost("WWW.EXAMPLE.COM"));
        assertEquals("xn--bcher-kva.example.com",canonicalClaimHost("XN--BCHER-KVA.Example.com"));
        assertEquals("xn--e1afmkfd.xn--p1ai",canonicalClaimHost("XN--E1AFMKFD.XN--P1AI"));
    }
    @Test void rejectsWildcardIpAuthoritiesReservedSuffixesAndAmbiguousIdna(){
        for(String bad:List.of("*.example.com","example.com."," example.com","example.com ","https://example.com",
            "example.com/path","example.com:443","user@example.com","example.com?q=x","example.com#fragment",
            "127.0.0.1","127.1","0177.0.0.1","0x7f.0x0.0x0.0x1","[::1]","::1","2130706433",
            "localhost","a.localhost","a.local","a.internal","a.lan","a.home","a.home.arpa","a.corp",
            "a.localdomain","a.intranet","a.private","a.test","a.invalid","a.example","a.onion","a.arpa",
            "a..com","-a.example.com","a-.example.com","a".repeat(64)+".com","a_b.example.com",
            "xn--.com","xn--a.com","bücher.example.com","example。com","例子.com","example%2ecom")){
            assertThrows(IllegalArgumentException.class,()->canonicalClaimHost(bad),bad);
        }
        assertThrows(IllegalArgumentException.class,()->canonicalClaimHost(null));
    }
    @Test void challengeNameLengthBoundaryAppliesAlsoToTargetValidation(){
        String base="a".repeat(63)+"."+"b".repeat(63)+"."+"c".repeat(63)+".";
        String max=base+"d".repeat(43)+".com";
        String tooLong=base+"d".repeat(44)+".com";
        assertEquals(239,max.length());assertEquals(240,tooLong.length());
        assertEquals(239,MAX_CLAIM_HOST_LENGTH);
        assertEquals(253,(OWNERSHIP_TXT_PREFIX+canonicalClaimHost(max)).length());
        assertEquals("https://"+max+"/",canonicalUrl("https://"+max,max));
        assertEquals(max,canonicalTargets(List.of(t(A,max,"https://"+max+"/"))).targets().getFirst().host());
        assertThrows(IllegalArgumentException.class,()->canonicalClaimHost(tooLong));
        assertThrows(IllegalArgumentException.class,()->canonicalUrl("https://"+tooLong+"/",tooLong));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(t(A,tooLong,"https://"+tooLong+"/"))));
        assertThrows(IllegalArgumentException.class,()->new CanonicalTarget(A,tooLong,"https://"+tooLong+"/"));
        assertThrows(IllegalArgumentException.class,()->canonicalUrl("https://"+tooLong+"/",max));
    }
    @Test void exactCanonicalOriginAndPath(){
        var scope=canonicalTargets(List.of(
            t(A,"EXAMPLE.COM","HTTPS://EXAMPLE.COM:443"),
            t(A,"example.com","https://example.com/A"),
            t(A,"example.com","https://example.com/A/"),
            t(A,"example.com","HTTP://EXAMPLE.COM:80/a")));
        assertEquals(List.of("http://example.com/a","https://example.com/","https://example.com/A","https://example.com/A/"),
            scope.targets().stream().map(CanonicalTarget::url).toList());
        assertEquals(List.of("http://example.com","https://example.com","https://example.com","https://example.com"),
            scope.targets().stream().map(CanonicalTarget::origin).toList());
        assertFalse(scope.productionEligible());
        assertThrows(UnsupportedOperationException.class,()->scope.targets().clear());
    }
    @Test void queryFragmentsCredentialsEncodingAndNonstandardPortsNeverStripped(){
        for(String bad:List.of("https://example.com/?token=secret","https://example.com/?",
            "https://example.com/#fragment","https://example.com/#","https://user:pass@example.com/",
            "https://example.com:80/","http://example.com:443/","http://example.com:080/",
            "https://example.com:8443/","ftp://example.com/","file:///etc/passwd","//example.com/a",
            "https://example.com/a%2fb","https://example.com/a/%2e%2e/b","https://example.com/a/../b",
            "https://example.com/a/./b","https://example.com/a//b","https://example.com/a\\b",
            "https://example.com/a;param","https://example.com/путь","https://example.com/a b",
            "https://example.com./","https://example.com:","https://example.com/"+ "a".repeat(2049))){
            assertThrows(IllegalArgumentException.class,()->canonicalUrl(bad,"example.com"),bad);
        }
        assertThrows(IllegalArgumentException.class,()->canonicalUrl("https://example.com/"+"a".repeat(8192),"example.com"));
        assertThrows(IllegalArgumentException.class,()->canonicalUrl(null,"example.com"));
    }
    @Test void aliasesRequireTheirOwnExplicitClaim(){
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(t(A,"example.com","https://www.example.com/a"))));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(
            t(A,"example.com","https://example.com/a"),t(A,"www.example.com","https://www.example.com/a"))));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(
            t(A,"example.com","https://example.com/a"),t(B,"EXAMPLE.COM","https://example.com/b"))));
        var approved=canonicalTargets(List.of(t(A,"example.com","https://example.com/a"),
            t(B,"www.example.com","https://www.example.com/a")));
        assertEquals(List.of(A,B),approved.targets().stream().map(CanonicalTarget::claimId).toList());
    }
    @Test void duplicatesDetectedAfterCanonicalization(){
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(
            t(A,"example.com","https://example.com"),t(A,"EXAMPLE.COM","HTTPS://EXAMPLE.COM:443/"))));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(
            t(A,"example.com","https://example.com/a"),t(B,"example.com","https://example.com/a"))));
    }
    @Test void deterministicSha256BindsExactUrlClaimAndRevision(){
        var first=t(A,"EXAMPLE.COM","HTTP://EXAMPLE.COM:80/a");
        var second=t(B,"WWW.EXAMPLE.COM","https://www.example.com/b");
        var forward=canonicalTargets(List.of(first,second));
        var reverse=canonicalTargets(List.of(second,first));
        assertEquals(forward,reverse);
        assertEquals("1d3e318081d37eec70e5b6b505289745ef55f625798a6c87870c2c939937caf9",forward.scopeSha256());
        var changedClaim=canonicalTargets(List.of(t(B,"example.com","http://example.com/a"),t(A,"www.example.com","https://www.example.com/b")));
        assertNotEquals(forward.scopeSha256(),changedClaim.scopeSha256());
        var changedPath=canonicalTargets(List.of(t(A,"example.com","http://example.com/A"),second));
        assertNotEquals(forward.scopeSha256(),changedPath.scopeSha256());
        assertEquals("scope-url-v1",CANONICAL_REVISION);
    }
    @Test void boundsNullEntriesAndImmutableCopy(){
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(null));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of()));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(Arrays.asList((TargetInput)null)));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(t(null,"example.com","https://example.com/"))));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(List.of(t(A,null,"https://example.com/"))));
        var max=new ArrayList<TargetInput>();
        for(int i=0;i<100;i++)max.add(t(A,"example.com","https://example.com/p"+i));
        var scope=canonicalTargets(max);assertEquals(100,scope.targets().size());
        max.add(t(A,"example.com","https://example.com/p100"));
        assertThrows(IllegalArgumentException.class,()->canonicalTargets(max));
        max.clear();assertEquals(100,scope.targets().size());
    }
    @Test void forgedCanonicalDigestAndOrderRejected(){
        var scope=canonicalTargets(List.of(t(A,"example.com","https://example.com/a"),t(A,"example.com","https://example.com/b")));
        assertThrows(IllegalArgumentException.class,()->new CanonicalScope(scope.targets(),"0".repeat(64)));
        var reversed=new ArrayList<>(scope.targets());Collections.reverse(reversed);
        assertThrows(IllegalArgumentException.class,()->new CanonicalScope(reversed,scope.scopeSha256()));
        assertThrows(IllegalArgumentException.class,()->new CanonicalTarget(A,"EXAMPLE.COM","https://example.com/"));
        assertThrows(IllegalArgumentException.class,()->new CanonicalTarget(A,"example.com","https://example.com:443/"));
        assertFalse(scope.productionEligible());
    }
}
