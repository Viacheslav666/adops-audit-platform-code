package ru.adops.app.connector.canonry;

import ru.adops.domain.http.transport.*;
import java.util.*;
import static ru.adops.app.connector.canonry.CanonryConnector.*;
import static ru.adops.app.connector.canonry.CanonryConnectorTest.*;

/** Test-only factory connects the actual pinned transport state machine to lab TLS socket mapping. */
public final class CanonryWorkflowFixture {
    private CanonryWorkflowFixture(){}
    public static List<String> paths(){String b="/api/v1/projects/site1";return List.of(b,b+"/agent-readiness?runId=run1",b+"/agent-readiness/crawl?runId=run1",
        b+"/agent-readiness/crawl/pages?runId=run1&limit=100&sort=url",b+"/agent-readiness/crawl/pages?runId=run1&limit=100&sort=url&cursor=pagecursor",
        b+"/agent-readiness/issues?runId=run1&limit=25",b+"/agent-readiness/issues?runId=run1&limit=25&cursor=issuecursor",b);}
    public static List<String> bodies(){return List.of(PROJECT,SCORE,CRAWL,pages(page(1),"\"pagecursor\"",2),pages(page(2),"null",2),issues(issue(1),"\"issuecursor\"",2),issues(issue(2),"null",2),PROJECT);}
    public static ReadOnlyTransport transport(Binding binding,String run,CanonryWorkflowTlsLab lab){
        var client=lab.adapter(new CanonryPinnedHttp11.Config(binding.origin(),new PublicAddress(new byte[]{10,1,2,3}),binding.providerProjectName(),run));
        return new CanonryPinnedTransport(binding,run,(w,p,c,r,t)->"fixture_key-123".toCharArray(),client::get);
    }
    public static Reply project(){return reply(PROJECT);}
    public static Reply response(Get g){return reply(data(g));}
}
