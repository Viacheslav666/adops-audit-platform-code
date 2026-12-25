package ru.adops.domain.audit;

import ru.adops.domain.http.FixtureHttpEvaluator;
import ru.adops.domain.http.HttpEvidenceModel;
import ru.adops.domain.http.HttpEvidenceModel.*;
import ru.adops.domain.http.transport.ApprovedTargets;
import ru.adops.domain.http.transport.GuardedHttpWalk;
import ru.adops.domain.indexing.IndexingEvidence;
import ru.adops.domain.indexing.MetaRobotsEvaluator;
import ru.adops.domain.indexing.RobotsEvaluator;
import ru.adops.domain.indexing.SitemapEvaluator;
import ru.adops.domain.scope.ScopeValidator;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;

/** Pure bridge from server-owned acquired evidence to existing deterministic evaluators. Never acquires a URL. */
public final class AcquiredAuditEvaluator {
    public static final String REVISION="acquired-audit-v1";
    public static final int MAX_TARGETS=100, MAX_RULE_PROBES=500, MAX_BODY_BYTES=2_000_000;
    public static final long MAX_ALL_BYTES=32_000_000;
    public enum IndexRule { M_26,M_27,M_28 }
    public record RobotsPlan(IndexingEvidence.Scope scope,List<RobotsEvaluator.PathPolicy> paths){
        public RobotsPlan{Objects.requireNonNull(scope);paths=List.copyOf(paths);if(paths.size()>MAX_RULE_PROBES||paths.stream().anyMatch(p->p.agent().length()>64))bad("Robots plan limit");}
    }
    public record MetaPlan(IndexingEvidence.Scope scope,List<MetaRobotsEvaluator.PagePolicy> pages){
        public MetaPlan{Objects.requireNonNull(scope);pages=List.copyOf(pages);if(pages.size()>MAX_RULE_PROBES||pages.stream().anyMatch(p->p.agents().size()>16||p.agents().stream().anyMatch(a->a.length()>64))||pages.stream().mapToInt(p->p.agents().size()).sum()>MAX_RULE_PROBES)bad("Meta plan limit");
            if(pages.stream().map(MetaRobotsEvaluator.PagePolicy::page).distinct().count()!=pages.size())bad("Duplicate meta page");}
    }
    /** Frozen rule policies and exact independent acquisition roots. Policy completeness is server-declared.
     * Approved URLs are not authorization tokens; existing ownership/admission still mandatory. */
    public record AuditPlan(PlanBinding binding,ApprovedTargets approved,Set<URI> acquisitionRoots,
                            List<HttpEvidenceModel.Plan> httpRules,RobotsPlan robots,
                            SitemapEvaluator.Policy sitemap,MetaPlan meta){
        public AuditPlan {
            Objects.requireNonNull(binding);Objects.requireNonNull(approved);
            if(!identity(binding).equals(approved.identity()))bad("Plan identity mismatch");
            if(approved.targets().size()>MAX_TARGETS||approved.limits().maxBodyBytes()>MAX_BODY_BYTES)bad("Acquisition bounds");
            approved.targets().forEach(AcquiredAuditEvaluator::exact);
            acquisitionRoots=Set.copyOf(acquisitionRoots);httpRules=List.copyOf(httpRules);
            if(acquisitionRoots.size()>MAX_TARGETS||!approved.targets().containsAll(acquisitionRoots)||httpRules.size()>Rule.values().length)bad("Invalid acquisition inventory");
            if(httpRules.stream().map(HttpEvidenceModel.Plan::rule).distinct().count()!=httpRules.size())bad("Duplicate HTTP rule");
            int probeCount=0;
            for(var p:httpRules){
                if(!binding.equals(p.binding())||!FixtureHttpEvaluator.REVISION.equals(p.evaluatorRevision()))bad("HTTP policy identity/revision");
                probeCount+=p.probes().size();if(probeCount>MAX_RULE_PROBES)bad("HTTP plan limit");
                for(var probe:p.probes()){
                    requireRoot(acquisitionRoots,probe.request());
                    if(probe.expectedCanonical()!=null)requireApproved(approved,probe.expectedCanonical());
                }
                for(URI origin:p.expectedMirrorOrigins()){
                    exact(origin);
                    if(approved.targets().stream().noneMatch(u->sameOrigin(u,origin)))bad("Mirror origin outside approved scope");
                }
            }
            if(robots!=null){
                bind(binding,robots.scope());
                for(var p:robots.paths()){requireRoot(acquisitionRoots,p.robots());requireApproved(approved,p.target());}
            }
            if(sitemap!=null){
                bind(binding,sitemap.scope());
                if(sitemap.maxDocuments()>MAX_TARGETS||sitemap.maxLocations()>1_000)bad("Sitemap plan limit");
                for(URI u:sitemap.approvedDocuments())requireRoot(acquisitionRoots,u);
                for(URI u:sitemap.approvedPages())requireRoot(acquisitionRoots,u);
            }
            if(meta!=null){bind(binding,meta.scope());for(var p:meta.pages())requireRoot(acquisitionRoots,p.page());}
        }
        @Override public String toString(){return "AcquiredAuditPlan[redacted]";}
    }
    /** Trusted server-only envelope. Raw walk data is ephemeral; artifact ID must bind stored/redacted evidence.
     * Guard results and timestamps are not accepted from customer or provider payload. */
    public record Acquisition(URI requested,Instant observedAt,EvidenceBinding binding,String artifactSha256,GuardedHttpWalk.Result walk){
        public Acquisition{exact(requested);Objects.requireNonNull(observedAt);Objects.requireNonNull(binding);Objects.requireNonNull(walk);if(artifactSha256==null||!artifactSha256.matches("[a-f0-9]{64}"))bad("Invalid artifact digest");}
        @Override public String toString(){return "Acquisition[redacted]";}
    }
    public record SourceStatus(URI requested,GuardedHttpWalk.End end,String sourceId,String artifactId,String artifactSha256,Instant observedAt,boolean accepted,String reason){ }
    public record AuditResult(PlanBinding binding,String revision,Map<Rule,HttpEvidenceModel.Result> http,
                              Map<IndexRule,IndexingEvidence.Result> indexing,List<SourceStatus> sources){
        public AuditResult{http=Map.copyOf(http);indexing=Map.copyOf(indexing);sources=List.copyOf(sources);}
    }
    public AuditResult evaluate(AuditPlan plan,List<Acquisition> acquisitions){
        Objects.requireNonNull(plan);Objects.requireNonNull(acquisitions);
        if(acquisitions.size()>MAX_TARGETS)bad("Too many receipts");
        var indexed=new HashMap<URI,Acquisition>();var statuses=new ArrayList<SourceStatus>();var artifactIds=new HashSet<String>();
        long total=0;
        for(var a:acquisitions){
            if(!plan.acquisitionRoots().contains(a.requested()))bad("Unplanned receipt");
            if(indexed.containsKey(a.requested())||!artifactIds.add(a.binding().artifactId()))bad("Duplicate receipt identity");
            // No raw body copies beyond bounded receipt envelope and no arbitrary source ID accepted as trust.
            long bytes=validate(plan,a);total+=bytes;
            if(total>MAX_ALL_BYTES)bad("Aggregate evidence bound");
            indexed.put(a.requested(),a);
            statuses.add(new SourceStatus(a.requested(),a.walk().end(),a.binding().sourceId(),a.binding().artifactId(),a.artifactSha256(),a.observedAt(),true,"GUARDED_RECEIPT"));
        }
        var http=new EnumMap<Rule,HttpEvidenceModel.Result>(Rule.class);
        var evaluator=new FixtureHttpEvaluator();
        for(var p:plan.httpRules()){
            var obs=new ArrayList<Observation>();
            for(var probe:p.probes()){
                Acquisition a=indexed.get(probe.request());if(a==null)continue;
                if(p.rule()==Rule.M_10){
                    // Verified TLS handshake receipt does not carry certificate dates. No inferred expiry or failed chain facts.
                    if(!a.walk().hops().isEmpty()&&a.walk().hops().getFirst().tlsVerified()){
                        obs.add(new TlsObservation(probe.id(),a.requested(),a.observedAt(),a.binding().artifactId(),true,true,true,null,null,a.binding()));
                    }else obs.add(new TlsObservation(probe.id(),a.requested(),a.observedAt(),a.binding().artifactId(),null,null,null,null,null,a.binding()));
                }else {
                    var hops=a.walk().hops().stream().map(h->new HttpEvidenceModel.Hop(h.request(),h.status(),h.values("location"),true)).toList();
                    // No canonical HTML/sitemap metadata extraction in the guard, hence M03 cannot receive invented evidence.
                    obs.add(new HttpObservation(probe.id(),a.requested(),a.observedAt(),a.binding().artifactId(),completion(a.walk().end()),hops,null,a.binding()));
                }
            }
            http.put(p.rule(),evaluator.evaluate(p,obs));
        }
        var indexing=new EnumMap<IndexRule,IndexingEvidence.Result>(IndexRule.class);
        if(plan.robots()!=null){var p=plan.robots();var urls=p.paths().stream().map(RobotsEvaluator.PathPolicy::robots).collect(java.util.stream.Collectors.toSet());
            indexing.put(IndexRule.M_26,new RobotsEvaluator().evaluate(p.scope(),p.paths(),responses(indexed,urls)));}
        if(plan.sitemap()!=null){var p=plan.sitemap();var pageFacts=new ArrayList<SitemapEvaluator.PageFacts>();
            for(var u:p.approvedPages()){
                var a=indexed.get(u);if(a==null||a.walk().hops().isEmpty())continue;
                var first=a.walk().hops().getFirst();
                // Direct status only; redirect destination, canonical and noindex are not inferred from loc or static HTML.
                pageFacts.add(new SitemapEvaluator.PageFacts(u,a.observedAt(),a.binding(),first.status(),null,false,null));
            }
            indexing.put(IndexRule.M_27,sanitizeSitemap(new SitemapEvaluator().evaluate(p,responses(indexed,p.approvedDocuments()),pageFacts),p));}
        if(plan.meta()!=null){var p=plan.meta();var urls=p.pages().stream().map(MetaRobotsEvaluator.PagePolicy::page).collect(java.util.stream.Collectors.toSet());
            indexing.put(IndexRule.M_28,new MetaRobotsEvaluator().evaluate(p.scope(),p.pages(),responses(indexed,urls)));}
        statuses.sort(Comparator.comparing(s->s.requested().toString()));
        return new AuditResult(plan.binding(),REVISION,http,indexing,statuses);
    }
    // Sitemap loc values originate in untrusted XML. Never expose a discovered URL outside the exact
    // frozen inventory, even when it carries no userinfo (query/path may contain a secret).
    private static IndexingEvidence.Result sanitizeSitemap(IndexingEvidence.Result r,SitemapEvaluator.Policy p){
        var subjects=new HashSet<String>();subjects.add("roots");
        p.approvedDocuments().forEach(u->subjects.add(u.toString()));p.approvedPages().forEach(u->subjects.add(u.toString()));
        var safe=r.findings().stream().map(f->subjects.contains(f.subject())?f:new IndexingEvidence.Finding(
            "UNAPPROVED_LOC_SHA256:"+sha(f.subject()),f.verdict(),f.complete(),f.reasons(),f.artifacts())).toList();
        return new IndexingEvidence.Result(r.localVerdict(),r.parentVerdict(),r.localComplete(),safe,r.missingSources());
    }
    private static String sha(String v){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException("SHA-256 unavailable");}
    }
    private static List<IndexingEvidence.Response> responses(Map<URI,Acquisition> indexed,Set<URI> urls){
        var out=new ArrayList<IndexingEvidence.Response>();
        for(var u:urls){
            var a=indexed.get(u);if(a==null||a.walk().hops().isEmpty())continue;
            var first=a.walk().hops().getFirst();
            // A redirect is observed as its original status. Never substitute final content under first URL.
            var headers=first.headers().stream().filter(h->Set.of("content-type","x-robots-tag","content-encoding","content-length").contains(h.name().toLowerCase(Locale.ROOT)))
                .map(h->new IndexingEvidence.Header(h.name(),h.value())).toList();
            // For a nonredirect, accept body completeness only when guard finished. Keep bounded first-hop known restrictions when incomplete.
            out.add(new IndexingEvidence.Response(u,a.observedAt(),a.binding(),first.status(),true,
                first.completeBody()&&a.walk().end()==GuardedHttpWalk.End.COMPLETE&&a.walk().hops().size()==1,headers,first.body()));
        }
        return out;
    }
    private static Completion completion(GuardedHttpWalk.End end){return switch(end){
        case COMPLETE->Completion.COMPLETE;
        case BODY_LIMIT,DEADLINE,REDIRECT_LIMIT->Completion.LIMIT_REACHED;
        case ADAPTER_DISABLED,ADMISSION_DENIED,OUT_OF_SCOPE,URL_INVALID,DNS_REJECTED,PEER_MISMATCH,TLS_UNVERIFIED,RESPONSE_REJECTED,REDIRECT_INVALID,REDIRECT_LOOP->Completion.POLICY_BLOCKED;
        case DNS_UNAVAILABLE,CONNECTOR_UNAVAILABLE->Completion.TRANSPORT_ERROR;
    };}
    private static long validate(AuditPlan plan,Acquisition a){
        var walk=a.walk();if(!plan.binding().equals(a.binding().plan())||!plan.approved().identity().equals(walk.identity()))bad("Receipt plan mismatch");
        var limits=plan.approved().limits();var hops=walk.hops();
        if(walk.end()==null||hops.size()>limits.maxRequests()||walk.requests()<hops.size()||walk.requests()>limits.maxRequests()||
            walk.resolutions()<walk.requests()||walk.resolutions()>limits.maxRequests()+1)bad("Invalid receipt counters");
        if(hops.isEmpty()){if(walk.end()==GuardedHttpWalk.End.COMPLETE)bad("Empty completed receipt");return 0;}
        if(!hops.getFirst().request().equals(a.requested()))bad("Receipt first hop mismatch");
        long body=0,all=0;var seen=new HashSet<URI>();
        for(int i=0;i<hops.size();i++){
            var h=hops.get(i);requireApproved(plan.approved(),h.request());
            if(!seen.add(h.request())||h.pin()==null||!h.pin().isPublic()||h.status()<200||h.status()>599||
                h.tlsVerified()!=h.request().getScheme().equals("https")||h.headers().size()>limits.maxHeaderValues())bad("Invalid guard hop");
            int bytes=h.body().length;body+=bytes;all+=bytes;
            if(body>limits.maxBodyBytes())bad("Guard body cap");
            long headerBytes=0;
            for(var header:h.headers()){
                if(header.name().length()>256||header.value().length()>16384||!header.name().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")||
                    header.value().chars().anyMatch(c->(c<32&&c!=9)||c>126)||!Set.of("location","content-type","content-length","content-encoding","x-robots-tag","cache-control","expires","last-modified","etag","retry-after").contains(header.name().toLowerCase(Locale.ROOT)))bad("Invalid retained header");
                headerBytes+=(long)header.name().length()+header.value().length()+4;
            }
            if(headerBytes>limits.maxHeaderBytes())bad("Guard header cap");all+=2*headerBytes;
            if(i+1<hops.size()){
                var loc=h.values("location");if(!h.completeBody()||!redirect(h.status())||loc.size()!=1||
                    !ApprovedTargets.resolveRedirect(h.request(),loc.getFirst()).equals(hops.get(i+1).request()))bad("Invalid guard redirect trace");
            }
        }
        var last=hops.getLast();
        if(walk.end()==GuardedHttpWalk.End.COMPLETE&&(!last.completeBody()||redirect(last.status())||walk.requests()!=hops.size()))bad("False completed receipt");
        if(walk.end()!=GuardedHttpWalk.End.BODY_LIMIT&&!last.completeBody())bad("Invalid incomplete body receipt");
        return all;
    }
    private static boolean redirect(int status){return status==301||status==302||status==303||status==307||status==308;}
    private static boolean sameOrigin(URI a,URI b){return a.getScheme().equals(b.getScheme())&&a.getHost().equals(b.getHost());}
    private static void bind(PlanBinding binding,IndexingEvidence.Scope scope){if(!binding.equals(scope.binding()))bad("Indexing policy identity mismatch");}
    private static void requireRoot(Set<URI> roots,URI uri){exact(uri);if(!roots.contains(uri))bad("Rule has unplanned acquisition root");}
    private static void requireApproved(ApprovedTargets approved,URI uri){exact(uri);if(!approved.targets().contains(uri))bad("Policy/receipt outside approved inventory");}
    private static void exact(URI uri){
        Objects.requireNonNull(uri);if(!ApprovedTargets.canonical(uri).equals(uri)||!ScopeValidator.canonicalUrl(uri.toString(),uri.getHost()).equals(uri.toString()))bad("Noncanonical target");
    }
    public static ApprovedTargets.PlanIdentity identity(PlanBinding b){return new ApprovedTargets.PlanIdentity(b.tenantId(),b.projectId(),b.runId(),b.planHash());}
    private static void bad(String reason){throw new IllegalArgumentException(reason);}
}
