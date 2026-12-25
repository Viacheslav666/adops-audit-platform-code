package ru.adops.app;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ElmoGeoSampleServiceTest {
    @Test void historicalReplayDelegatedEvenWhenMetadataBindingAbsent(){
        var repo=mock(ElmoGeoSampleRepository.class);var descriptor=mock(ElmoGeoSampleBinding.class);var svc=new ElmoGeoSampleService(repo,descriptor);
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID(),plan=UUID.randomUUID();
        var auth=new UsernamePasswordAuthenticationToken("test-owner","ignored",AuthorityUtils.createAuthorityList("ROLE_OWNER"));
        svc.register(ws,p,auth,plan,"a".repeat(64),"fixture-register-key-001");
        verify(repo).register(ws,p,"test-owner",plan,"a".repeat(64),"fixture-register-key-001",null);
        svc.plan(ws,p,auth,plan);svc.history(ws,p,auth);svc.detail(ws,p,auth,plan);
        verify(repo).plan(ws,p,"test-owner",plan);verify(repo).history(ws,p,"test-owner");verify(repo).detail(ws,p,"test-owner",plan);
        verify(descriptor).current(ws,p);verifyNoMoreInteractions(descriptor);
    }
    @Test void noAnonymousFacadeAdmission(){
        var repo=mock(ElmoGeoSampleRepository.class);var descriptor=mock(ElmoGeoSampleBinding.class);var svc=new ElmoGeoSampleService(repo,descriptor);
        UUID ws=UUID.randomUUID(),p=UUID.randomUUID();
        var anonymous=new AnonymousAuthenticationToken("key","anon",AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS"));
        var denied=assertThrows(PlanOnlyProblem.class,()->svc.history(ws,p,anonymous));assertEquals(401,denied.status.value());
        assertThrows(PlanOnlyProblem.class,()->svc.requireOwner(ws,p,null));verifyNoInteractions(repo,descriptor);
    }
}
