package ru.adops.app;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.domain.http.transport.PublicAddress;
import java.net.URI;
import java.util.*;

/** Independently consumes admin binding metadata only, even when acquisition/egress is disabled.
 * No credential value reads, provider calls, transports, DNS or worker construction. */
@Component
final class ElmoGeoSampleBinding {
    private record Bound(UUID workspace,UUID project,GeoSampleModels.CurrentBinding value){}
    private final Bound bound;
    ElmoGeoSampleBinding(Environment env){
        Bound found=null;
        try{
            var b=new ElmoConnector.Binding(uuid(env,"WORKSPACE_ID"),uuid(env,"PROJECT_ID"),uuid(env,"CONNECTOR_ID"),
                URI.create(required(env,"ORIGIN")),required(env,"CREDENTIAL_REF"),ElmoConnector.VERSION,
                required(env,"PROVIDER_ORGANIZATION_ID"),required(env,"PROVIDER_BRAND_ID"),uuid(env,"PROVIDER_PROMPT_ID"),required(env,"EXPECTED_DOMAIN"));
            String pin=required(env,"PIN");validatePin(pin);
            var view=new GeoSampleModels.CurrentBinding(b.connectorId(),ElmoGate.digest(b,pin),b.providerOrganizationId(),b.providerBrandId(),b.providerPromptId(),b.expectedDomain());
            found=new Bound(b.workspaceId(),b.projectId(),view);
        }catch(RuntimeException invalid){/* unavailable; do not log metadata or reasons containing raw values */}
        bound=found;
    }
    GeoSampleModels.CurrentBinding current(UUID ws,UUID p){
        return bound!=null&&bound.workspace.equals(ws)&&bound.project.equals(p)?bound.value:null;
    }
    private static String required(Environment env,String key){return env.getRequiredProperty("ADOPS_ELMO_"+key);}
    private static UUID uuid(Environment env,String key){
        String raw=required(env,key);UUID id=UUID.fromString(raw);if(!id.toString().equals(raw))throw new IllegalArgumentException("Invalid binding ID");return id;
    }
    private static void validatePin(String pin){
        if(!pin.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}"))throw new IllegalArgumentException("Invalid binding pin");
        String[] parts=pin.split("\\.");byte[] bytes=new byte[4];
        for(int i=0;i<4;i++){int v=Integer.parseInt(parts[i]);if(v>255)throw new IllegalArgumentException("Invalid binding pin");bytes[i]=(byte)v;}
        if(!new PublicAddress(bytes).isPublic())throw new IllegalArgumentException("Invalid binding pin class");
    }
}
