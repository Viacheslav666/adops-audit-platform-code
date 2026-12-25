package ru.adops.app;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.util.*;

/** One deploy mode, never mixed. The early environment processor repeats validation before bean startup. */
@Component
final class AdopsRuntimeMode {
    private static final Set<String> ACTIVE_EXTERNAL=Set.of(
        "ADOPS_FIXTURE_ENABLED","ADOPS_SCOPE_SETUP_ENABLED","ADOPS_REAL_PROOF_ENABLED","ADOPS_LIVE_HTTP_ENABLED","ADOPS_LIVE_V3_ENABLED","ADOPS_LIVE_V4_ENABLED","ADOPS_LIVE_V5_ENABLED","ADOPS_LIVE_V6_ENABLED",
        "ADOPS_LIVE_HTTP_WORKER_ENABLED","ADOPS_LIVE_EGRESS_APPROVED","ADOPS_CRAWLSEO_ENABLED","ADOPS_CRAWLSEO_WORKER_ENABLED",
        "ADOPS_CRAWLSEO_EGRESS_APPROVED","ADOPS_CANONRY_ENABLED","ADOPS_CANONRY_WORKER_ENABLED","ADOPS_CANONRY_EGRESS_APPROVED","ADOPS_CANONRY_GRAPH_ENABLED","ADOPS_CANONRY_GRAPH_WORKER_ENABLED","ADOPS_CANONRY_GRAPH_EGRESS_APPROVED","ADOPS_OPENSEO_ENABLED","ADOPS_OPENSEO_WORKER_ENABLED","ADOPS_OPENSEO_EGRESS_APPROVED","ADOPS_ELMO_ENABLED","ADOPS_ELMO_WORKER_ENABLED","ADOPS_ELMO_EGRESS_APPROVED");
    private final boolean staging,lab,planWorkerEnabled,pilot,gscOAuthFixture,gscReadFixture;
    private final PilotPolicy policy;
    private final List<UUID> workspaces;
    private final String issuer,clientId,clientSecret,publicBase;
    AdopsRuntimeMode(Environment env){
        var profiles=Set.copyOf(Arrays.asList(env.getActiveProfiles()));
        if(profiles.isEmpty())throw bad("Explicit dev/test or staging profile required");
        staging=profiles.contains("staging");lab=profiles.contains("oidc-local-lab");pilot=profiles.contains("pilot-egress");
        if(env.getProperty("ADOPS_GSC_OAUTH_ENABLED",Boolean.class,false)||env.getProperty("ADOPS_GSC_OAUTH_EGRESS_APPROVED",Boolean.class,false))throw bad("Real GSC OAuth is not implemented");
        gscOAuthFixture=env.getProperty("ADOPS_GSC_OAUTH_FIXTURE_ENABLED",Boolean.class,false);
        if(env.getProperty("ADOPS_GSC_READ_ENABLED",Boolean.class,false)||env.getProperty("ADOPS_GSC_READ_EGRESS_APPROVED",Boolean.class,false))throw bad("Real GSC reads are not implemented");
        for(String key:List.of("ADOPS_GSC_READ_ENDPOINT","ADOPS_GSC_READ_TOKEN_ENDPOINT","ADOPS_GSC_READ_API_BASE","ADOPS_GSC_READ_FIXTURE_ENDPOINT","ADOPS_GSC_READ_CLIENT_SECRET","ADOPS_GSC_READ_REFRESH_TOKEN"))if(env.containsProperty(key))throw bad("GSC read endpoint or credential overrides are forbidden");
        gscReadFixture=env.getProperty("ADOPS_GSC_READ_FIXTURE_ENABLED",Boolean.class,false);
        if(gscReadFixture&&(!gscOAuthFixture||!staging||!lab||pilot))throw bad("GSC read fixture requires isolated OAuth fixture lab");
        if(gscOAuthFixture&&(!staging||!lab||pilot))throw bad("GSC OAuth fixture requires isolated staging OIDC local lab");
        if(gscOAuthFixture&&(env.getProperty("server.tomcat.accesslog.enabled",Boolean.class,false)||env.getProperty("spring.mvc.log-request-details",Boolean.class,false)))throw bad("OAuth fixture request logging forbidden");
        boolean pilotFlag=env.getProperty("ADOPS_PILOT_EGRESS_ENABLED",Boolean.class,false);
        String policyFile=env.getProperty("ADOPS_PILOT_POLICY_FILE","");
        if(pilot!=pilotFlag||pilot!=!policyFile.isBlank()||pilot&&!staging)throw bad("Explicit pilot profile, flag and read-only policy required together");
        planWorkerEnabled=env.getProperty("ADOPS_PLAN_WORKER_ENABLED",Boolean.class,!staging);
        if(staging){
            var expected=new HashSet<String>();expected.add("staging");if(lab)expected.add("oidc-local-lab");if(pilot)expected.add("pilot-egress");
            if(!profiles.equals(expected))throw bad("Mixed/unsupported staging profiles");
            for(String key:List.of("ADOPS_DEV_USERNAME","ADOPS_DEV_PASSWORD","ADOPS_DEV_ROLE"))if(env.containsProperty(key))throw bad("Dev credentials forbidden in staging");
            for(String key:ACTIVE_EXTERNAL)if((!pilot||key.equals("ADOPS_FIXTURE_ENABLED"))&&env.getProperty(key,Boolean.class,false))throw bad("External and fixture execution forbidden in staging");
            if(env.getProperty("spring.flyway.enabled",Boolean.class,true))throw bad("Runtime Flyway disabled in staging");
            if(env.getProperty("server.servlet.session.cookie.secure",Boolean.class,!lab)==lab||
                !env.getProperty("server.servlet.session.cookie.http-only",Boolean.class,true)||
                !"lax".equalsIgnoreCase(env.getProperty("server.servlet.session.cookie.same-site","lax"))||
                !env.getProperty("server.servlet.session.cookie.domain","").isBlank()||
                !"/".equals(env.getProperty("server.servlet.session.cookie.path","/"))||
                !"none".equalsIgnoreCase(env.getProperty("server.forward-headers-strategy","none")))
                throw bad("Unsafe staging session or forwarded-header configuration");
            if(!"adops_runtime".equals(env.getProperty("spring.datasource.username","")))throw bad("Dedicated runtime DB identity required");
            workspaces=parse(env.getProperty("ADOPS_STAGING_WORKSPACE_IDS",""));
            policy=pilot?PilotPolicy.load(policyFile,workspaces,java.time.Instant.now()):null;
            if(pilot)for(String provider:List.of("CRAWLSEO","CANONRY","CANONRY_GRAPH","OPENSEO","ELMO"))if(env.containsProperty("ADOPS_"+provider+"_API_KEY"))throw bad("Pilot credentials must be file-backed");
            issuer=required(env,"ADOPS_OIDC_ISSUER_URI",2048);clientId=required(env,"ADOPS_OIDC_CLIENT_ID",256);clientSecret=required(env,"ADOPS_OIDC_CLIENT_SECRET",4096);
            URI issuerUri=endpoint(issuer,lab,false);
            URI base=endpoint(required(env,"ADOPS_PUBLIC_BASE_URL",2048),lab,true);
            publicBase=base.toString().endsWith("/")?base.toString().substring(0,base.toString().length()-1):base.toString();
            if(lab&&(!issuerUri.getHost().equals("127.0.0.1")||!base.getHost().equals("127.0.0.1")))throw bad("Local lab requires loopback issuer and public base");
        }else{
            if(profiles.stream().anyMatch(x->!x.equals("dev")&&!x.equals("test")))throw bad("Unsupported authentication profile");
            workspaces=List.of();policy=null;issuer=null;clientId=null;clientSecret=null;publicBase=null;
        }
    }
    boolean gscReadFixture(){return gscReadFixture;}
    boolean gscOAuthFixture(){return gscOAuthFixture;}String gscOAuthCallback(){if(!gscOAuthFixture)throw bad("GSC OAuth fixture unavailable");return publicBase+"/oauth/gsc/callback";}
    boolean staging(){return staging;}boolean pilot(){return pilot;}PilotPolicy policy(){return policy;}boolean lab(){return lab;}boolean planWorkerEnabled(){return planWorkerEnabled;}List<UUID> workspaces(){return workspaces;}
    boolean allows(UUID id){return !staging||workspaces.contains(id);}
    String issuer(){return issuer;}String clientId(){return clientId;}String clientSecret(){return clientSecret;}
    String callback(){return publicBase+"/login/oauth2/code/adops";}
    void validateProviderEndpoint(String value){endpoint(value,lab,false);}
    private static URI endpoint(String value,boolean lab,boolean origin){
        try{
            URI u=URI.create(value);String host=u.getHost();
            if(u.isOpaque()||host==null||u.getRawUserInfo()!=null||u.getFragment()!=null||u.getRawQuery()!=null||u.getPort()==0||u.getPort()>65535||
                (!lab&&!"https".equals(u.getScheme()))||(lab&&(!"http".equals(u.getScheme())||!"127.0.0.1".equals(host)||u.getPort()<1024))||
                (!lab&&(!host.matches("[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")||host.matches("[0-9.]+")||host.toLowerCase(Locale.ROOT).endsWith(".localhost")))||
                (origin&&!(u.getRawPath().isEmpty()||u.getRawPath().equals("/"))))throw new IllegalArgumentException();
            return u;
        }catch(RuntimeException invalid){throw bad("Invalid configured OIDC HTTPS origin/endpoint");}
    }
    private static String required(Environment e,String k,int max){String v=e.getProperty(k,"");if(v.isBlank()||v.length()>max||v.chars().anyMatch(Character::isISOControl))throw bad("Missing or invalid OIDC configuration");return v;}
    private static List<UUID> parse(String value){
        if(value.isBlank())throw bad("Explicit staging workspace allowlist required");
        try{var ids=new TreeSet<UUID>();for(String part:value.split(",",-1)){String raw=part.strip();UUID u=UUID.fromString(raw);
            if(!u.toString().equalsIgnoreCase(raw)||!ids.add(u))throw new IllegalArgumentException();}if(ids.size()>100)throw new IllegalArgumentException();return List.copyOf(ids);}
        catch(RuntimeException invalid){throw bad("Invalid staging workspace allowlist");}
    }
    private static IllegalStateException bad(String reason){return new IllegalStateException(reason);}
    @Override public String toString(){return "AdopsRuntimeMode[staging="+staging+"]";}
}
