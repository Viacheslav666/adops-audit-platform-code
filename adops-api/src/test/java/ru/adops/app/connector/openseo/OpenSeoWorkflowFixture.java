package ru.adops.app.connector.openseo;
import ru.adops.domain.http.transport.*;
import java.util.*;
import java.time.*;
import static ru.adops.app.connector.openseo.OpenSeoConnector.*;
import static ru.adops.app.connector.openseo.OpenSeoConnectorTest.*;
public final class OpenSeoWorkflowFixture{
    private OpenSeoWorkflowFixture(){}
    // Actual historical timestamp from fixture safely precedes current execution.
    private static Call call(Phase phase,int ordinal,Integer page){
        Tool tool=switch(phase){case LIST,RECHECK->Tool.LIST_SITE_AUDITS;case PAGES->Tool.GET_AUDIT_PAGES;case ISSUES->Tool.GET_AUDIT_ISSUES;};
        String a=page==null?null:"audit1";Integer limit=page==null?null:LIMIT;
        return new Call(W,P,C,binding().mcpOrigin().resolve("/mcp"),"ref1",phase,tool,"project1",a,ordinal,page,limit,READ_TIMEOUT,MAX_BYTES,canonicalRequest(tool,"project1",a,ordinal,page,limit));
    }
    private static List<Call> calls(){return List.of(call(Phase.LIST,1,null),call(Phase.PAGES,2,1),call(Phase.ISSUES,3,1),call(Phase.RECHECK,4,null));}
    public static List<String> wires(){return calls().stream().map(c->new String(c.requestBytes(),java.nio.charset.StandardCharsets.US_ASCII)).toList();}
    public static List<String> bodies(){return calls().stream().map(c->envelope(c,data(c))).toList();}
    public static Reply response(Call c){return new Reply(200,"application/json",null,envelope(c,data(c)).getBytes(),Instant.now());}
    public static Reply running(Call c){return new Reply(200,"application/json",null,envelope(c,HISTORY.replace("\"completed\"","\"running\"").replace("\"completedAt\":\"2026-12-23T10:01:00Z\"","\"completedAt\":null")).getBytes(),Instant.now());}
    public static ReadOnlyMcpTransport transport(Binding b,String audit,OpenSeoWorkflowTlsLab lab){
        var client=lab.adapter(new OpenSeoPinnedHttp11.Config(b.mcpOrigin(),new PublicAddress(new byte[]{8,8,8,8}),b.providerProjectId(),audit));
        return new OpenSeoPinnedTransport(b,audit,(w,p,c,r,t)->"oseo_fixture-key123".toCharArray(),client::post,Clock.systemUTC());
    }
}
