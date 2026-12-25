package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import ru.adops.app.connector.elmo.ElmoConnector;
import java.net.URI;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ElmoGeoSampleBindingTest {
    private final UUID ws=UUID.randomUUID(),project=UUID.randomUUID(),connector=UUID.randomUUID(),prompt=UUID.randomUUID();
    private Map<String,String> metadata(){
        return Map.of("WORKSPACE_ID",ws.toString(),"PROJECT_ID",project.toString(),"CONNECTOR_ID",connector.toString(),
            "PROVIDER_PROMPT_ID",prompt.toString(),"PROVIDER_ORGANIZATION_ID","fixture-org","PROVIDER_BRAND_ID","fixture-brand",
            "ORIGIN","https://elmo.example.com","CREDENTIAL_REF","fixture-ref","EXPECTED_DOMAIN","example.com","PIN","93.184.216.34");
    }
    @Test void exactMetadataOnlyNoCredentialOrLiveFlagsRequired(){
        var e=mock(Environment.class);for(var item:metadata().entrySet())when(e.getRequiredProperty("ADOPS_ELMO_"+item.getKey())).thenReturn(item.getValue());
        var b=new ElmoGeoSampleBinding(e);var current=b.current(ws,project);assertNotNull(current);
        var exact=new ElmoConnector.Binding(ws,project,connector,URI.create("https://elmo.example.com"),"fixture-ref",ElmoConnector.VERSION,
            "fixture-org","fixture-brand",prompt,"example.com");
        assertEquals(ElmoGate.digest(exact,"93.184.216.34"),current.bindingRevision());
        assertNull(b.current(UUID.randomUUID(),project));assertNull(b.current(ws,UUID.randomUUID()));assertFalse(current.toString().contains("example.com"));
        for(String k:metadata().keySet())verify(e).getRequiredProperty("ADOPS_ELMO_"+k);
        verifyNoMoreInteractions(e); // Includes API key/file reads, egress flags and worker flags.
    }
    @Test void missingOrInvalidBindingFailsClosedWithoutNetwork(){
        assertNull(new ElmoGeoSampleBinding(new MockEnvironment()).current(ws,project));
        var e=new MockEnvironment();metadata().forEach((k,v)->e.setProperty("ADOPS_ELMO_"+k,v));assertNotNull(new ElmoGeoSampleBinding(e).current(ws,project));
        e.setProperty("ADOPS_ELMO_PIN","127.0.0.1");assertNull(new ElmoGeoSampleBinding(e).current(ws,project));
        e.setProperty("ADOPS_ELMO_PIN","93.184.216.34");e.setProperty("ADOPS_ELMO_EXPECTED_DOMAIN","example.test");assertNull(new ElmoGeoSampleBinding(e).current(ws,project));
    }
}
