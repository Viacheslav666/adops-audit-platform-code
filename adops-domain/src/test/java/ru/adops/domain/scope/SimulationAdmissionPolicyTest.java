package ru.adops.domain.scope;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static ru.adops.domain.scope.SimulationAdmissionPolicy.*;

class SimulationAdmissionPolicyTest {
    private static UUID id(int n){return new UUID(0,n);}
    private static final UUID WALK=id(8), DNS_INTENT=id(9);
    private static final String URL="https://example.com/a", OTHER="https://example.com/b";
    private static final String KEY="simulation-key-001";
    private static final SessionBinding BINDING=new SessionBinding(id(1),id(2),id(3),"a".repeat(64),id(4),id(5),id(6),1);
    private static Request dns(){return new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,0,null,0,0);}
    private static Request dial(long bytes,int headers){return new Request(KEY,Phase.SIMULATED_DIAL,URL,WALK,0,DNS_INTENT,bytes,headers);}
    private static Context state(int dns,int dials,long bytes,int open,long elapsed){
        return new Context(Set.of(URL),new Counters(dns,dials,bytes,open),elapsed,true,true,true,true);
    }
    private static void is(Decision expected,Request r,Context c){assertEquals(expected,evaluate(r,c));}

    @Test void pureTypesAndFixedCapsMatchScopeRevision(){
        assertEquals("s2a-fixed-v1",QUOTA_REVISION);assertEquals("simulation-admission-v1",SIMULATION_REVISION);
        assertEquals(10,MAX_DNS_QUERIES);assertEquals(10,MAX_REQUESTS);assertEquals(1048576,MAX_RESERVED_BODY_BYTES);
        assertEquals(32768,MAX_RESERVED_HEADER_BYTES);assertEquals(3,MAX_REDIRECTS);assertEquals(1,MAX_CONCURRENCY);
        assertEquals(30000,TOTAL_TIMEOUT_MS);
        assertEquals(List.of("SIMULATED_DNS","SIMULATED_DIAL"),java.util.Arrays.stream(Phase.values()).map(Enum::name).toList());
    }
    @Test void exactUrlAndKeyAndHopShapeNeverSilentlyNormalized(){
        assertEquals(Decision.ACCEPTED,validate(dns()));
        for(String bad:List.of("HTTPS://EXAMPLE.COM/a","https://example.com:443/a","https://example.com/a?","https://example.com/a#",
            "https://example.com/a/../b","https://example.com/a%2fb","http://127.0.0.1/","https://u:p@example.com/a")){
            assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,bad,WALK,0,null,0,0)),bad);
        }
        for(String key:List.of("a".repeat(15),"a".repeat(129),"bad key with spaces","xxxxxxxxxxxxxxx\n","xxxxxxxxxxxxxxxé"))
            assertEquals(Decision.INVALID_REQUEST,validate(new Request(key,Phase.SIMULATED_DNS,URL,WALK,0,null,0,0)));
        for(String key:List.of("a".repeat(16),"a".repeat(128),"abc-DEF_0123.:456"))
            assertEquals(Decision.ACCEPTED,validate(new Request(key,Phase.SIMULATED_DNS,URL,WALK,0,null,0,0)));
        for(int hop:List.of(-1,4,Integer.MAX_VALUE))
            assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,hop,null,0,0)));
        assertEquals(Decision.ACCEPTED,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,3,null,0,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,null,0,null,0,0)));
    }
    @Test void dnsCarriesNoBytesOrParentAndDialRequiresParent(){
        assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,0,DNS_INTENT,0,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,0,null,1,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,0,null,0,1)));
        assertEquals(Decision.DNS_INTENT_REQUIRED,validate(new Request(KEY,Phase.SIMULATED_DIAL,URL,WALK,0,null,0,0)));
        assertEquals(Decision.ACCEPTED,validate(dial(MAX_RESERVED_BODY_BYTES,MAX_RESERVED_HEADER_BYTES)));
        assertEquals(Decision.INVALID_REQUEST,validate(dial(MAX_RESERVED_BODY_BYTES+1,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(dial(0,MAX_RESERVED_HEADER_BYTES+1)));
        assertEquals(Decision.INVALID_REQUEST,validate(dial(-1,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(dial(Long.MAX_VALUE,0)));
        assertEquals(Decision.INVALID_REQUEST,validate(dial(0,-1)));
    }
    @Test void exactFrozenInventoryAndImmutableContext(){
        var targets=new HashSet<String>();targets.add(URL);
        var c=new Context(targets,new Counters(0,0,0,0),0,true,true,true,true);
        targets.add(OTHER);
        assertThrows(UnsupportedOperationException.class,()->c.exactTargets().add(OTHER));
        is(Decision.ACCEPTED,dns(),c);
        is(Decision.OUT_OF_SCOPE,new Request(KEY,Phase.SIMULATED_DNS,OTHER,WALK,0,null,0,0),c);
        is(Decision.OUT_OF_SCOPE,new Request(KEY,Phase.SIMULATED_DNS,"https://www.example.com/a",WALK,0,null,0,0),c);
        is(Decision.OUT_OF_SCOPE,new Request(KEY,Phase.SIMULATED_DNS,"http://example.com/a",WALK,0,null,0,0),c);
    }
    @Test void currentSessionFenceProofAndDeadlineRequired(){
        var count=new Counters(0,0,0,0);
        is(Decision.SESSION_STALE,dns(),new Context(Set.of(URL),count,0,false,true,true,true));
        is(Decision.FENCE_REJECTED,dns(),new Context(Set.of(URL),count,0,true,false,true,true));
        is(Decision.PROOF_STALE,dns(),new Context(Set.of(URL),count,0,true,true,false,true));
        is(Decision.ACCEPTED,dns(),state(0,0,0,0,TOTAL_TIMEOUT_MS-1));
        is(Decision.DEADLINE_EXCEEDED,dns(),state(0,0,0,0,TOTAL_TIMEOUT_MS));
        is(Decision.DEADLINE_EXCEEDED,dial(0,0),state(1,0,0,0,TOTAL_TIMEOUT_MS));
        is(Decision.INVALID_REQUEST,dns(),state(0,0,0,0,-1));
    }
    @Test void dnsAndDialCountsSeparateAndExactBoundary(){
        is(Decision.ACCEPTED,dns(),state(9,9,0,0,0));
        is(Decision.QUOTA_EXCEEDED,dns(),state(10,0,0,0,0));
        is(Decision.ACCEPTED,dial(0,0),state(10,9,0,0,0));
        is(Decision.QUOTA_EXCEEDED,dial(0,0),state(10,10,0,0,0));
        is(Decision.DNS_INTENT_REQUIRED,dial(0,0),state(0,0,0,0,0));
        is(Decision.DNS_INTENT_REQUIRED,dial(0,0),new Context(Set.of(URL),new Counters(1,0,0,0),0,true,true,true,false));
        is(Decision.INVALID_REQUEST,dial(0,0),state(0,1,0,0,0));
    }
    @Test void bodyReservationCumulativeNoRefundAndHeaderPerDial(){
        is(Decision.ACCEPTED,dial(1,MAX_RESERVED_HEADER_BYTES),state(2,1,MAX_RESERVED_BODY_BYTES-1,0,0));
        is(Decision.QUOTA_EXCEEDED,dial(2,0),state(2,1,MAX_RESERVED_BODY_BYTES-1,0,0));
        is(Decision.ACCEPTED,dial(0,MAX_RESERVED_HEADER_BYTES),state(2,1,MAX_RESERVED_BODY_BYTES,0,0));
        // Closing the previous intent released one open slot but not its reserved bytes or count.
        is(Decision.QUOTA_EXCEEDED,dial(1,0),state(2,1,MAX_RESERVED_BODY_BYTES,0,0));
        is(Decision.QUOTA_EXCEEDED,dial(1,0),state(2,1,Long.MAX_VALUE,0,0));
        is(Decision.INVALID_REQUEST,dial(0,0),state(2,1,-1,0,0));
    }
    @Test void concurrencyOnlyOpenDialNoNewDialUntilResolved(){
        is(Decision.CONCURRENCY_LIMIT,dial(1,0),state(2,1,1,1,0));
        is(Decision.ACCEPTED,dial(1,0),state(2,1,1,0,0));
        // DNS is separately accounted; only DIAL participates in open-DIAL limit.
        is(Decision.ACCEPTED,dns(),state(2,1,1,1,0));
        is(Decision.INVALID_REQUEST,dial(0,0),state(1,0,0,1,0));
    }
    @Test void payloadDigestBindsKeyScopeAttemptPhaseTargetHopAndReservations(){
        String digest=payloadSha256(BINDING,dns());
        assertEquals("ff8829a17eed9fcc31c453cb4c345cdc1c9a7f2cf8739248818e69420c340b37",digest);assertEquals(digest,payloadSha256(BINDING,dns()));
        assertEquals(Decision.ACCEPTED,compareReplay(digest,payloadSha256(BINDING,dns())));
        for(Request changed:List.of(new Request("simulation-key-002",Phase.SIMULATED_DNS,URL,WALK,0,null,0,0),
            new Request(KEY,Phase.SIMULATED_DNS,OTHER,WALK,0,null,0,0),
            new Request(KEY,Phase.SIMULATED_DNS,URL,id(18),0,null,0,0),
            new Request(KEY,Phase.SIMULATED_DNS,URL,WALK,1,null,0,0),dial(0,0))){
            assertEquals(Decision.IDEMPOTENCY_CONFLICT,compareReplay(digest,payloadSha256(BINDING,changed)));
        }
        String d2=payloadSha256(BINDING,dial(0,0));
        assertNotEquals(d2,payloadSha256(BINDING,dial(1,0)));
        assertNotEquals(d2,payloadSha256(BINDING,dial(0,1)));
        assertNotEquals(d2,payloadSha256(BINDING,new Request(KEY,Phase.SIMULATED_DIAL,URL,WALK,0,id(10),0,0)));
        assertNotEquals(digest,payloadSha256(new SessionBinding(id(1),id(2),id(3),"a".repeat(64),id(4),id(5),id(6),2),dns()));
        assertNotEquals(digest,payloadSha256(new SessionBinding(id(1),id(2),id(3),"b".repeat(64),id(4),id(5),id(6),1),dns()));
        assertNotEquals(digest,payloadSha256(new SessionBinding(id(11),id(2),id(3),"a".repeat(64),id(4),id(5),id(6),1),dns()));
        assertThrows(IllegalArgumentException.class,()->payloadSha256(BINDING,null));
        assertEquals(Decision.INVALID_REQUEST,compareReplay("bad",digest));
    }
}
