package ru.adops.app;

import org.springframework.context.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.oidc.userinfo.*;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.*;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.client.web.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.*;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import jakarta.servlet.http.*;
import java.util.*;

@Configuration
@Profile("staging")
class StagingSecurityConfig {
    @Bean ClientRegistrationRepository stagingClients(AdopsRuntimeMode mode,StagingReadiness readiness){
        readiness.requireVerified();
        try{
            // Standard OIDC issuer discovery. Only explicitly configured issuer; no user-supplied authority.
            var registration=ClientRegistrations.fromIssuerLocation(mode.issuer()).registrationId("adops")
                .clientId(mode.clientId()).clientSecret(mode.clientSecret()).clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri(mode.callback())
                .scope("openid").userNameAttributeName("sub").clientName("AdOps SSO").build();
            var provider=registration.getProviderDetails();
            if(!mode.issuer().equals(provider.getIssuerUri()))throw new IllegalStateException();
            mode.validateProviderEndpoint(provider.getAuthorizationUri());mode.validateProviderEndpoint(provider.getTokenUri());mode.validateProviderEndpoint(provider.getJwkSetUri());
            return new InMemoryClientRegistrationRepository(registration);
        }catch(RuntimeException invalid){throw new IllegalStateException("Configured OIDC issuer registration unavailable or invalid");}
    }
    @Bean OAuth2UserService<OidcUserRequest,OidcUser> stagingOidcUserService(AdopsRuntimeMode mode,PlanOnlyService projects){
        var delegate=new OidcUserService();
        // No UserInfo call/email ACL; only verified ID token issuer and sub.
        delegate.setRetrieveUserInfo(request->false);
        return request->{
            try{
                OidcUser raw=delegate.loadUser(request);
                String issuer=raw.getIdToken().getIssuer()==null?null:raw.getIdToken().getIssuer().toString();
                if(!mode.issuer().equals(issuer))throw denied();
                String principal=OidcPrincipalIdentity.principal(issuer,raw.getSubject());
                var roles=projects.workspaces(principal).items().stream().map(PlanOnlyModels.Workspace::role).filter(r->r.equals("OWNER")||r.equals("VIEWER")).distinct().sorted().toList();
                if(roles.isEmpty())throw denied();
                return new StagingUser(principal,raw,roles.stream().map(r->new SimpleGrantedAuthority("ROLE_"+r)).toList());
            }catch(RuntimeException invalid){throw denied();}
        };
    }
    @Bean SecurityFilterChain stagingWeb(HttpSecurity http,ClientRegistrationRepository clients,
        OAuth2UserService<OidcUserRequest,OidcUser> stagingOidcUserService,AdopsRuntimeMode mode,PlanOnlyService projects,StagingReadiness readiness)throws Exception{
        readiness.requireVerified();
        var resolver=new DefaultOAuth2AuthorizationRequestResolver(clients,"/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        http.authorizeHttpRequests(auth->auth.requestMatchers("/login","/error","/oauth2/authorization/adops","/login/oauth2/code/adops","/actuator/health","/actuator/health/**").permitAll()
            .requestMatchers("/api/v1/**").hasAnyRole("OWNER","VIEWER")
            .requestMatchers("/oauth/gsc/callback").access((authentication,ctx)->new org.springframework.security.authorization.AuthorizationDecision(mode.gscOAuthFixture()&&authentication.get().isAuthenticated()&&authentication.get().getPrincipal() instanceof StagingUser))
            .anyRequest().denyAll())
            .exceptionHandling(e->e.defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),new AntPathRequestMatcher("/api/**"))
                .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),new AntPathRequestMatcher("/oauth/gsc/callback")))
            .oauth2Login(o->o.loginPage("/login").authorizationEndpoint(a->a.authorizationRequestResolver(resolver))
                .userInfoEndpoint(u->u.oidcUserService(stagingOidcUserService))
                .authorizedClientRepository(new DiscardAuthorizedClientRepository())
                .successHandler((req,res,auth)->{res.setStatus(302);res.setHeader("Location","/");})
                .failureHandler((req,res,error)->{res.setStatus(302);res.setHeader("Location","/?login=denied");}))
            .sessionManagement(s->s.sessionFixation(f->f.changeSessionId()))
            .logout(l->l.invalidateHttpSession(true).clearAuthentication(true).deleteCookies("JSESSIONID")
                .logoutSuccessHandler((req,res,auth)->{res.setStatus(302);res.setHeader("Location","/");}))
            .requestCache(c->c.disable())
            .addFilterAfter(new StagingMembershipFilter(mode,projects),org.springframework.security.web.authentication.AnonymousAuthenticationFilter.class);
        return http.build(); // framework CSRF enabled; standard OAuth2 state/nonce validation remains intact.
    }
    private static OAuth2AuthenticationException denied(){return new OAuth2AuthenticationException(new OAuth2Error("access_denied"),"OIDC identity not provisioned");}
    /** No refresh/access-token persistence: this application only uses OIDC for server-side login. */
    private static final class DiscardAuthorizedClientRepository implements OAuth2AuthorizedClientRepository {
        @Override public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String id,Authentication principal,HttpServletRequest request){return null;}
        @Override public void saveAuthorizedClient(OAuth2AuthorizedClient c,Authentication principal,HttpServletRequest request,HttpServletResponse response){}
        @Override public void removeAuthorizedClient(String id,Authentication principal,HttpServletRequest request,HttpServletResponse response){}
    }
    static final class StagingUser implements OidcUser {
        private final String principal;private final OidcUser delegate;private final List<SimpleGrantedAuthority> roles;
        StagingUser(String principal,OidcUser delegate,List<SimpleGrantedAuthority> roles){this.principal=principal;this.delegate=delegate;this.roles=List.copyOf(roles);}
        @Override public String getName(){return principal;}
        @Override public Collection<? extends GrantedAuthority> getAuthorities(){return roles;}
        @Override public Map<String,Object> getAttributes(){return delegate.getAttributes();}
        @Override public Map<String,Object> getClaims(){return delegate.getClaims();}
        @Override public OidcUserInfo getUserInfo(){return delegate.getUserInfo();}
        @Override public OidcIdToken getIdToken(){return delegate.getIdToken();}
        @Override public String toString(){return "StagingOidcUser[redacted]";}
    }
}
