package ru.adops.domain.audit;

import ru.adops.domain.CatalogSnapshot;
import ru.adops.domain.http.FixtureHttpEvaluator;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.http.transport.ApprovedTargets;
import ru.adops.domain.indexing.*;
import ru.adops.domain.scope.ScopeValidator;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.util.*;

/** Server-only deterministic compilation of explicit owner-selected policy. No network or authorization. */
public final class LiveV2PolicyCompiler {
    public static final String QUOTA_REVISION="live-http-audit-v2";
    public static final int MAX_ROOTS=8, MAX_GET=32, MAX_DNS_WIRE=64, MAX_BODY=4_194_304, MAX_RUN_TIMEOUT_MS=120_000;
    public static final int MAX_WALK_GET=4,MAX_WALK_BODY=1_048_576,MAX_WALK_TIMEOUT_MS=30_000;
    public static final Set<String> SUPPORTED=Set.of("M-01","M-02","M-03","M-04","M-08","M-10","M-26","M-27","M-28");
    public record Pair(String from,String to){}
    public record RobotsPath(String robotsUrl,String targetUrl,String agent,Boolean shouldAllow,Boolean fileRequired){}
    public record SitemapInput(List<String> rootUrls,List<String> documentUrls,List<String> pageUrls,List<String> requiredPageUrls){
        public SitemapInput{rootUrls=copy(rootUrls);documentUrls=copy(documentUrls);pageUrls=copy(pageUrls);requiredPageUrls=copy(requiredPageUrls);}
    }
    public record MetaPage(String url,List<String> agents){public MetaPage{agents=copy(agents);}}
    /** Null unused fields are mandatory. Variant-specific validation rejects even empty wrong-variant fields. */
    public record PolicyInput(String ruleId,String canonicalUrl,List<String> mirrorUrls,List<Pair> pairs,String missingUrl,
                              Boolean confirmKnownMissing,String tlsUrl,List<RobotsPath> robotsPaths,SitemapInput sitemap,List<MetaPage> metaPages){
        public PolicyInput{mirrorUrls=copy(mirrorUrls);pairs=copy(pairs);robotsPaths=copy(robotsPaths);metaPages=copy(metaPages);}
    }
    /** Scope IDs, selected rule IDs and approvedUrls resolved by server from immutable authorized draft/scope. */
    public record Input(UUID workspaceId,UUID projectId,UUID scopeVersionId,String scopeSha256,UUID configVersionId,
                        String catalogVersion,Set<String> approvedUrls,Set<String> selectedRuleIds,List<PolicyInput> policies){
        public Input{Objects.requireNonNull(workspaceId);Objects.requireNonNull(projectId);Objects.requireNonNull(scopeVersionId);Objects.requireNonNull(configVersionId);
            sha(scopeSha256);if(!CatalogSnapshot.BASELINE.equals(catalogVersion))bad("Unsupported catalog version");approvedUrls=set(approvedUrls);selectedRuleIds=set(selectedRuleIds);policies=copy(policies);if(policies==null)bad("Policies required");}
    }
    public record RuleRow(String ruleId,List<String> targetUrls,String evaluatorRevision,List<String> requiredSources,PolicyInput policy){
        public RuleRow{targetUrls=List.copyOf(targetUrls);requiredSources=List.copyOf(requiredSources);}
    }
    public record RootRow(int ordinal,String rootUrl,List<String> allowedUrls,int maxRedirects){
        public RootRow{allowedUrls=List.copyOf(allowedUrls);}
    }
    public static final class Frozen {
        private final Input input;private final String policySha256;private final List<RuleRow> rules;private final List<RootRow> roots;
        private Frozen(Input input,List<RuleRow> rules,List<RootRow> roots){this.input=input;this.rules=List.copyOf(rules);this.roots=List.copyOf(roots);this.policySha256=digest(input,this.rules,this.roots);}
        public Input input(){return input;}public String policySha256(){return policySha256;}public List<RuleRow> rules(){return rules;}public List<RootRow> acquisitionRoots(){return roots;}
        @Override public String toString(){return "FrozenLiveV2Policy[redacted]";}
    }
    private static final class Root { String destination;boolean knownMissing; }
    /** Normalize selected policy rows, exact root allowlists, and deterministic auxiliary digest. */
    public Frozen freeze(Input input){return freeze(input,false);}
    /** v3 shares acquisition roots with independently validated static policies. */
    public Frozen freezeShared(Input input){return freeze(input,true);}
    private Frozen freeze(Input input,boolean shared){
        Objects.requireNonNull(input);
        if(input.approvedUrls().isEmpty()||input.approvedUrls().size()>100||input.selectedRuleIds().isEmpty()||input.selectedRuleIds().size()>184||(!shared&&input.policies().isEmpty())||input.policies().size()>SUPPORTED.size())bad("Policy inventory limit");
        input.approvedUrls().forEach(LiveV2PolicyCompiler::uri);input.selectedRuleIds().forEach(LiveV2PolicyCompiler::token);
        var requested=new TreeMap<String,PolicyInput>();
        for(var p:input.policies()){
            if(p==null||!SUPPORTED.contains(p.ruleId())||!input.selectedRuleIds().contains(p.ruleId())||requested.put(p.ruleId(),p)!=null)bad("Unknown, unselected or duplicate policy");
        }
        var roots=new TreeMap<String,Root>();var rows=new ArrayList<RuleRow>();
        for(var id:input.selectedRuleIds().stream().sorted().toList()){
            var p=requested.get(id);
            if(p==null){rows.add(new RuleRow(id,List.of(),SUPPORTED.contains(id)?AcquiredAuditEvaluator.REVISION:"UNIMPLEMENTED",sources(id,false),null));continue;}
            var targets=new TreeSet<String>();PolicyInput normalized=normalize(input,p,targets,roots);
            rows.add(new RuleRow(id,List.copyOf(targets),AcquiredAuditEvaluator.REVISION,sources(id,id.equals("M-04")&&normalized.pairs().isEmpty()),normalized));
        }
        if((!shared&&roots.isEmpty())||roots.size()>MAX_ROOTS)bad("Need 1..8 independent acquisition roots");
        var rootRows=new ArrayList<RootRow>();int ordinal=0;
        for(var entry:roots.entrySet()){
            String root=entry.getKey(),dest=entry.getValue().destination;
            if(entry.getValue().knownMissing&&(dest!=null||roots.values().stream().anyMatch(x->root.equals(x.destination))))bad("Known-missing and redirect policy conflict");
            rootRows.add(new RootRow(++ordinal,root,dest==null?List.of(root):List.of(root,dest).stream().sorted().toList(),dest==null?0:3));
        }
        var canonicalInput=new Input(input.workspaceId(),input.projectId(),input.scopeVersionId(),input.scopeSha256(),input.configVersionId(),input.catalogVersion(),input.approvedUrls(),input.selectedRuleIds(),rows.stream().map(RuleRow::policy).filter(Objects::nonNull).toList());
        return new Frozen(canonicalInput,rows,rootRows);
    }
    /** Recompile from immutable server snapshot and reject any persisted row/root discrepancy. */
    public Frozen restore(Input input,List<RuleRow> rules,List<RootRow> roots){
        var f=freeze(input);if(!f.rules().equals(rules)||!f.acquisitionRoots().equals(roots))bad("Frozen policy mismatch");return f;
    }
    /** Materialize with the full persisted preview SHA, NOT the auxiliary compiler digest. */
    public AcquiredAuditEvaluator.AuditPlan materialize(Frozen f,UUID runId,String previewSha256,Instant notBefore,Instant asOf){
        Objects.requireNonNull(f);Objects.requireNonNull(runId);sha(previewSha256);
        var b=new PlanBinding(f.input().workspaceId().toString(),f.input().projectId().toString(),runId.toString(),previewSha256);
        var all=f.input().approvedUrls().stream().map(LiveV2PolicyCompiler::uri).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var roots=f.acquisitionRoots().stream().map(x->uri(x.rootUrl())).collect(java.util.stream.Collectors.toUnmodifiableSet());
        var approved=new ApprovedTargets(AcquiredAuditEvaluator.identity(b),all,limits(3,MAX_WALK_BODY,MAX_WALK_TIMEOUT_MS));
        var http=new ArrayList<Plan>();AcquiredAuditEvaluator.RobotsPlan robots=null;SitemapEvaluator.Policy sitemap=null;AcquiredAuditEvaluator.MetaPlan meta=null;
        var scope=new IndexingEvidence.Scope(b,notBefore,asOf,true,true);
        for(var row:f.rules()){
            if(row.policy()==null)continue;var p=row.policy();var probes=new ArrayList<Probe>();var mirrors=new ArrayList<URI>();String na=null;
            switch(row.ruleId()){
                case "M-01"->{URI canonical=uri(p.canonicalUrl());probes.add(new Probe("canonical",ProbeKind.CANONICAL,canonical,null));mirrors.add(origin(canonical));int n=0;
                    for(String x:p.mirrorUrls()){URI from=uri(x);mirrors.add(origin(from));probes.add(new Probe("mirror-"+(++n),ProbeKind.REDIRECT,from,canonical));}}
                case "M-02","M-03","M-04"->{int n=0;for(var pair:p.pairs())probes.add(new Probe("pair-"+(++n),ProbeKind.REDIRECT,uri(pair.from()),uri(pair.to())));if(row.ruleId().equals("M-04")&&p.pairs().isEmpty())na="NO_LEGACY_ALIAS_POLICY";}
                case "M-08"->probes.add(new Probe("known-missing",ProbeKind.MISSING,uri(p.missingUrl()),null));
                case "M-10"->probes.add(new Probe("tls",ProbeKind.TLS,uri(p.tlsUrl()),null));
                case "M-26"->{robots=new AcquiredAuditEvaluator.RobotsPlan(scope,p.robotsPaths().stream().map(x->new RobotsEvaluator.PathPolicy(uri(x.robotsUrl()),x.agent(),uri(x.targetUrl()),x.shouldAllow(),x.fileRequired())).toList());continue;}
                case "M-27"->{var s=p.sitemap();sitemap=new SitemapEvaluator.Policy(scope,uris(s.rootUrls()),uris(s.documentUrls()),uris(s.pageUrls()),uris(s.requiredPageUrls()),3,MAX_ROOTS,1000,MAX_WALK_BODY);continue;}
                case "M-28"->{meta=new AcquiredAuditEvaluator.MetaPlan(scope,p.metaPages().stream().map(x->new MetaRobotsEvaluator.PagePolicy(uri(x.url()),Set.copyOf(x.agents()),true,true)).toList());continue;}
                default->throw new IllegalStateException("Unimplemented rule");
            }
            http.add(new Plan(Rule.valueOf(row.ruleId().replace('-','_')),f.input().configVersionId().toString(),QUOTA_REVISION,FixtureHttpEvaluator.REVISION,
                notBefore,asOf,true,false,row.ruleId().equals("M-02"),na,probes,b,true,mirrors));
        }
        return new AcquiredAuditEvaluator.AuditPlan(b,approved,roots,http,robots,sitemap,meta);
    }
    /** Each root's guard uses only its frozen explicit allowlist, not the full project inventory. Run-level DB gate still required. */
    public ApprovedTargets guardFor(Frozen f,UUID runId,String previewSha256,int ordinal,int remainingBodyBytes,int remainingRunMs){
        sha(previewSha256);Objects.requireNonNull(runId);
        if(ordinal<1||ordinal>f.acquisitionRoots().size()||remainingBodyBytes<1||remainingBodyBytes>MAX_BODY||remainingRunMs<1||remainingRunMs>MAX_RUN_TIMEOUT_MS)bad("Invalid remaining budget/root");
        var root=f.acquisitionRoots().get(ordinal-1);
        return new ApprovedTargets(new ApprovedTargets.PlanIdentity(f.input().workspaceId().toString(),f.input().projectId().toString(),runId.toString(),previewSha256),uris(root.allowedUrls()),
            limits(root.maxRedirects(),Math.min(MAX_WALK_BODY,remainingBodyBytes),Math.min(MAX_WALK_TIMEOUT_MS,remainingRunMs)));
    }
    private static ApprovedTargets.Limits limits(int redirects,int body,int total){return new ApprovedTargets.Limits(MAX_WALK_GET,redirects,16,body,32768,128,10000,3000,3000,total);}
    private static PolicyInput normalize(Input in,PolicyInput p,Set<String> targets,Map<String,Root> roots){
        String id=p.ruleId();int mask=mask(p);
        switch(id){
            case "M-01"->{if(mask!=3)bad("M01 policy variant");String canonical=target(in,p.canonicalUrl(),targets);URI c=uri(canonical);if(!c.getScheme().equals("https"))bad("Canonical HTTPS required");
                List<String> mirrors=strings(p.mirrorUrls(),3,3);var expected=new HashSet<String>();String host=c.getHost(),alt=host.startsWith("www.")?host.substring(4):"www."+host;
                for(String h:List.of(host,alt))for(String scheme:List.of("http","https"))expected.add(scheme+"://"+h+c.getRawPath());expected.remove(canonical);
                if(!expected.equals(new HashSet<>(mirrors)))bad("Explicit four-origin mirror policy required");root(roots,canonical,null,false);
                for(String m:mirrors){target(in,m,targets);root(roots,m,canonical,false);}return new PolicyInput(id,canonical,mirrors,null,null,null,null,null,null,null);}
            case "M-02","M-03","M-04"->{if(mask!=4||p.pairs().size()>8||(!id.equals("M-04")&&p.pairs().isEmpty()))bad("Pair policy variant/limit");
                if(p.pairs().stream().anyMatch(x->x.from()==null||x.to()==null))bad("Pair URLs required");var pairs=p.pairs().stream().sorted(Comparator.comparing(Pair::from).thenComparing(Pair::to)).toList();if(new HashSet<>(pairs).size()!=pairs.size())bad("Duplicate pair");
                for(var pair:pairs){String from=target(in,pair.from(),targets),to=target(in,pair.to(),targets);validatePair(id,uri(from),uri(to));root(roots,from,to,false);}
                return new PolicyInput(id,null,null,pairs,null,null,null,null,null,null);}
            case "M-08"->{if(mask!=24||!Boolean.TRUE.equals(p.confirmKnownMissing()))bad("Explicit known missing confirmation required");String u=target(in,p.missingUrl(),targets);root(roots,u,null,true);return new PolicyInput(id,null,null,null,u,true,null,null,null,null);}
            case "M-10"->{if(mask!=32)bad("TLS policy variant");String u=target(in,p.tlsUrl(),targets);URI x=uri(u);if(!x.getScheme().equals("https")||!x.getRawPath().equals("/"))bad("Exact HTTPS origin required");root(roots,u,null,false);return new PolicyInput(id,null,null,null,null,null,u,null,null,null);}
            case "M-26"->{if(mask!=64||p.robotsPaths().isEmpty()||p.robotsPaths().size()>100)bad("Robots policy variant/limit");if(p.robotsPaths().stream().anyMatch(x->x.robotsUrl()==null||x.targetUrl()==null||x.agent()==null))bad("Robots fields required");var list=p.robotsPaths().stream().sorted(Comparator.comparing(RobotsPath::robotsUrl).thenComparing(RobotsPath::targetUrl).thenComparing(RobotsPath::agent)).toList();var keys=new HashSet<List<String>>();
                for(var x:list){String r=target(in,x.robotsUrl(),targets),t=target(in,x.targetUrl(),targets);if(x.shouldAllow()==null||x.fileRequired()==null||x.agent()==null||x.agent().length()>64||!keys.add(List.of(r,t,x.agent().toLowerCase(Locale.ROOT))))bad("Invalid/duplicate robots policy");new RobotsEvaluator.PathPolicy(uri(r),x.agent(),uri(t),x.shouldAllow(),x.fileRequired());root(roots,r,null,false);}
                return new PolicyInput(id,null,null,null,null,null,null,list,null,null);}
            case "M-27"->{if(mask!=128)bad("Sitemap policy variant");var s=p.sitemap();var r=strings(s.rootUrls(),1,MAX_ROOTS);var d=strings(s.documentUrls(),1,MAX_ROOTS);var pages=strings(s.pageUrls(),1,MAX_ROOTS);var req=strings(s.requiredPageUrls(),0,MAX_ROOTS);
                if(!d.containsAll(r)||!pages.containsAll(req)||!Collections.disjoint(d,pages))bad("Sitemap inventory mismatch");for(String x:d){target(in,x,targets);root(roots,x,null,false);}for(String x:pages){target(in,x,targets);root(roots,x,null,false);}return new PolicyInput(id,null,null,null,null,null,null,null,new SitemapInput(r,d,pages,req),null);}
            case "M-28"->{if(mask!=256||p.metaPages().isEmpty()||p.metaPages().size()>MAX_ROOTS)bad("Meta policy variant/limit");var list=new ArrayList<MetaPage>();var seen=new HashSet<String>();
                for(var x:p.metaPages()){String u=target(in,x.url(),targets);if(!seen.add(u))bad("Duplicate meta page");var agents=strings(x.agents(),1,16);if(agents.stream().anyMatch(a->a.length()>64)||agents.stream().map(a->a.toLowerCase(Locale.ROOT)).distinct().count()!=agents.size())bad("Invalid agents");new MetaRobotsEvaluator.PagePolicy(uri(u),Set.copyOf(agents),true,true);root(roots,u,null,false);list.add(new MetaPage(u,agents));}list.sort(Comparator.comparing(MetaPage::url));return new PolicyInput(id,null,null,null,null,null,null,null,null,list);}
            default->throw new IllegalArgumentException("Unknown policy");
        }
    }
    private static int mask(PolicyInput p){return (p.canonicalUrl()!=null?1:0)|(p.mirrorUrls()!=null?2:0)|(p.pairs()!=null?4:0)|(p.missingUrl()!=null?8:0)|(p.confirmKnownMissing()!=null?16:0)|(p.tlsUrl()!=null?32:0)|(p.robotsPaths()!=null?64:0)|(p.sitemap()!=null?128:0)|(p.metaPages()!=null?256:0);}
    private static void validatePair(String id,URI from,URI to){
        String a=from.getRawPath(),b=to.getRawPath();boolean same=from.getScheme().equals(to.getScheme())&&from.getHost().equals(to.getHost());
        boolean ok=switch(id){case "M-02"->from.getScheme().equals("http")&&to.getScheme().equals("https")&&from.getHost().equals(to.getHost())&&a.equals(b);
            case "M-03"->same&&!a.equals("/")&&!b.equals("/")&&(a.equals(b+"/")||b.equals(a+"/"));
            case "M-04"->same&&a.endsWith("/index.php")&&a.substring(0,a.length()-"index.php".length()).equals(b);default->false;};if(!ok)bad("Pair does not match rule policy");
    }
    private static void root(Map<String,Root> roots,String source,String destination,boolean missing){
        Root r=roots.computeIfAbsent(source,x->new Root());if(destination!=null){if(r.destination!=null&&!r.destination.equals(destination))bad("Conflicting redirect roots");r.destination=destination;}r.knownMissing|=missing;
    }
    private static String target(Input in,String value,Set<String> targets){uri(value);if(!in.approvedUrls().contains(value))bad("Policy URL outside frozen approved scope");targets.add(value);return value;}
    private static List<String> sources(String id,boolean na){if(na)return List.of();return switch(id){
        case "M-01","M-04","M-08"->List.of("HTTP");case "M-02"->List.of("CANONRY","HTTP");case "M-03"->List.of("CANONICAL_HTML","HTTP","SITEMAP");case "M-10"->List.of("HTTP","TLS_CERTIFICATE");
        case "M-26"->List.of("CRAWLSEO","GSC_INSPECTIONS","HTTP");case "M-27"->List.of("CRAWLSEO","GSC_INSPECTIONS","GSC_SITEMAPS","HTTP");case "M-28"->List.of("CANONRY","HTTP","RENDERED_HTML");default->List.of();};}
    private static URI origin(URI u){return URI.create(u.getScheme()+"://"+u.getHost()+"/");}
    private static URI uri(String value){if(value==null)bad("URL required");URI u=URI.create(value);if(!ScopeValidator.canonicalUrl(value,u.getHost()).equals(value))bad("Exact canonical URL required");return u;}
    private static Set<URI> uris(List<String> values){return values.stream().map(LiveV2PolicyCompiler::uri).collect(java.util.stream.Collectors.toUnmodifiableSet());}
    private static List<String> strings(List<String> values,int min,int max){if(values==null||values.size()<min||values.size()>max||values.stream().anyMatch(Objects::isNull)||new HashSet<>(values).size()!=values.size())bad("Invalid list bounds/duplicates");return values.stream().sorted().toList();}
    private static <T> List<T> copy(List<T> x){if(x==null)return null;if(x.stream().anyMatch(Objects::isNull))bad("Null list item");return List.copyOf(x);}
    private static <T> Set<T> set(Set<T> x){if(x==null||x.stream().anyMatch(Objects::isNull))bad("Set required");return Set.copyOf(x);}
    private static void token(String s){if(s==null||!s.matches("[A-Za-z0-9._:-]{1,128}"))bad("Invalid binding token");}
    private static void sha(String s){if(s==null||!s.matches("[a-f0-9]{64}"))bad("Invalid digest");}
    private static void bad(String s){throw new IllegalArgumentException(s);}
    // Canonical structural auxiliary digest with length-prefixed strings, ordered rows and typed nested fields.
    private static String digest(Input in,List<RuleRow> rules,List<RootRow> roots){
        try{var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
            write(out,QUOTA_REVISION);write(out,in.workspaceId().toString());write(out,in.projectId().toString());write(out,in.scopeVersionId().toString());write(out,in.scopeSha256());write(out,in.configVersionId().toString());write(out,in.catalogVersion());
            for(int n:new int[]{MAX_ROOTS,MAX_GET,MAX_DNS_WIRE,MAX_BODY,MAX_RUN_TIMEOUT_MS,MAX_WALK_GET,MAX_WALK_BODY,MAX_WALK_TIMEOUT_MS})out.writeInt(n);
            writeList(out,in.approvedUrls().stream().sorted().toList());out.writeInt(rules.size());
            for(var row:rules){write(out,row.ruleId());writeList(out,row.targetUrls());write(out,row.evaluatorRevision());writeList(out,row.requiredSources());var p=row.policy();out.writeBoolean(p!=null);if(p==null)continue;
                out.writeInt(mask(p));if(p.canonicalUrl()!=null)write(out,p.canonicalUrl());if(p.mirrorUrls()!=null)writeList(out,p.mirrorUrls());
                if(p.pairs()!=null){out.writeInt(p.pairs().size());for(var x:p.pairs()){write(out,x.from());write(out,x.to());}}
                if(p.missingUrl()!=null)write(out,p.missingUrl());if(p.confirmKnownMissing()!=null)out.writeBoolean(p.confirmKnownMissing());if(p.tlsUrl()!=null)write(out,p.tlsUrl());
                if(p.robotsPaths()!=null){out.writeInt(p.robotsPaths().size());for(var x:p.robotsPaths()){write(out,x.robotsUrl());write(out,x.targetUrl());write(out,x.agent());out.writeBoolean(x.shouldAllow());out.writeBoolean(x.fileRequired());}}
                if(p.sitemap()!=null){var s=p.sitemap();writeList(out,s.rootUrls());writeList(out,s.documentUrls());writeList(out,s.pageUrls());writeList(out,s.requiredPageUrls());}
                if(p.metaPages()!=null){out.writeInt(p.metaPages().size());for(var x:p.metaPages()){write(out,x.url());writeList(out,x.agents());}}
            }
            out.writeInt(roots.size());for(var r:roots){out.writeInt(r.ordinal());write(out,r.rootUrl());writeList(out,r.allowedUrls());out.writeInt(r.maxRedirects());}out.flush();
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        }catch(IOException|NoSuchAlgorithmException e){throw new IllegalStateException("Canonical digest unavailable");}
    }
    private static void write(DataOutputStream out,String s)throws IOException{byte[] b=s.getBytes(StandardCharsets.UTF_8);out.writeInt(b.length);out.write(b);}
    private static void writeList(DataOutputStream out,List<String> list)throws IOException{out.writeInt(list.size());for(String s:list)write(out,s);}
}
