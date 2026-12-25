package ru.adops.app.connector.elmo;
import ru.adops.domain.http.transport.*;
import java.util.*;
import java.time.*;
import static ru.adops.app.connector.elmo.ElmoConnector.*;
import static ru.adops.app.connector.elmo.ElmoConnectorTest.*;
public final class ElmoWorkflowFixture{
    private ElmoWorkflowFixture(){}
    public static UUID promptId(){return PROMPT;}public static UUID runId(){return RUN;}
    public static List<String> paths(){return Arrays.stream(Endpoint.values()).map(e->exactUri(binding(),RUN,e).getRawPath()).toList();}
    public static List<String> bodies(){return Arrays.stream(Endpoint.values()).map(ElmoConnectorTest::data).toList();}
    public static Reply response(Get g){return new Reply(200,"application/json",null,data(g.endpoint()).getBytes(),Instant.now());}
    public static Reply writeKey(Get g){return new Reply(200,"application/json",null,ME.replace("\"read\"","\"read\",\"write\"").getBytes(),Instant.now());}
    public static ReadOnlyTransport transport(Binding b,Request request,ElmoWorkflowTlsLab lab){
        return transport(b,request,lab,()->{},(w,p,c,r,t)->"elmo_fixture-123".toCharArray());
    }
    public static ReadOnlyTransport transport(Binding b,Request request,ElmoWorkflowTlsLab lab,Runnable hook,ElmoPinnedTransport.SecretProvider secrets){
        var client=lab.adapter(new ElmoPinnedHttp11.Config(b.origin(),new PublicAddress(new byte[]{10,1,2,3}),b.providerBrandId(),b.providerPromptId(),request.providerRunId()),hook);
        return new ElmoPinnedTransport(b,request,secrets,client::get,Clock.systemUTC());
    }
}
