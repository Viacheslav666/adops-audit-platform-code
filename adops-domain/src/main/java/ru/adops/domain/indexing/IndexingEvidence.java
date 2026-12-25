package ru.adops.domain.indexing;

import ru.adops.domain.http.HttpEvidenceModel.*;
import java.net.URI;
import java.time.Instant;
import java.util.*;

/** Immutable server-bound fixture contract only; no acquisition or authorization. */
public final class IndexingEvidence {
    public static final String REVISION="indexing-fixtures-v2";
    private IndexingEvidence() {}
    public record Scope(PlanBinding binding, Instant from, Instant to, boolean policyDefined, boolean complete) {
        public Scope {
            Objects.requireNonNull(binding); Objects.requireNonNull(from); Objects.requireNonNull(to);
            if(from.isAfter(to) || (!policyDefined && complete)) throw new IllegalArgumentException("Invalid scope");
        }
        boolean accepts(Response r) {
            return r!=null && binding.equals(r.binding().plan()) && !r.observed().isBefore(from) && !r.observed().isAfter(to);
        }
    }
    public record Header(String name,String value) {
        public Header { Objects.requireNonNull(name); Objects.requireNonNull(value); if(name.length()>256 || value.length()>16384) throw new IllegalArgumentException("Header cap"); }
    }
    public record Response(URI uri, Instant observed, EvidenceBinding binding, int status,
                           boolean headersComplete, boolean bodyComplete, List<Header> headers, byte[] body) {
        public Response {
            url(uri); Objects.requireNonNull(observed); Objects.requireNonNull(binding);
            if(status<200||status>599 || body==null || body.length>2_000_000 || headers.size()>128) throw new IllegalArgumentException("Response cap");
            headers=List.copyOf(headers); body=body.clone();
        }
        @Override public byte[] body(){return body.clone();}
        List<String> values(String name){return headers.stream().filter(h->h.name.equalsIgnoreCase(name)).map(Header::value).toList();}
    }
    public record Finding(String subject,Verdict verdict,boolean complete,List<String> reasons,List<String> artifacts) {
        public Finding { reasons=List.copyOf(reasons);artifacts=List.copyOf(artifacts); }
    }
    public record Result(Verdict localVerdict,Verdict parentVerdict,boolean localComplete,List<Finding> findings,List<String> missingSources) {
        public Result { findings=List.copyOf(findings);missingSources=List.copyOf(missingSources); }
    }
    static Finding finding(String subject,Verdict verdict,boolean complete,String reason,Response response) {
        return new Finding(subject,verdict,complete,List.of(reason),response==null?List.of():List.of(response.binding.artifactId()));
    }
    static Result combine(Scope scope,List<Finding> findings,List<String> missing) {
        boolean complete=scope.complete&&!findings.isEmpty()&&findings.stream().allMatch(Finding::complete);
        Verdict local= findings.stream().anyMatch(f->f.verdict==Verdict.FAIL)?Verdict.FAIL:
            complete&&findings.stream().allMatch(f->f.verdict==Verdict.PASS)?Verdict.PASS:
            findings.stream().anyMatch(f->f.verdict!=Verdict.NO_DATA)?Verdict.PARTIAL:Verdict.NO_DATA;
        Verdict parent=local==Verdict.PASS&&!missing.isEmpty()?Verdict.PARTIAL:local;
        return new Result(local,parent,complete,findings,missing);
    }
    static void url(URI u) {
        if(u==null||u.toString().length()>8192||!u.isAbsolute()||u.isOpaque()||u.getHost()==null||u.getRawUserInfo()!=null||u.getRawFragment()!=null||
            !(u.getScheme().equalsIgnoreCase("http")||u.getScheme().equalsIgnoreCase("https"))||u.toString().contains("\\")) throw new IllegalArgumentException("Invalid URL");
    }
    static boolean sameOrigin(URI a,URI b){
        return a.getScheme().equalsIgnoreCase(b.getScheme())&&a.getHost().equalsIgnoreCase(b.getHost())&&port(a)==port(b);
    }
    static int port(URI u){return u.getPort()!=-1?u.getPort():u.getScheme().equalsIgnoreCase("https")?443:80;}
    static boolean unavailable(int s){return s==401||s==403||s==429||s>=500;}
    static Map<URI,Response> responses(List<Response> responses) {
        if(responses.size()>10_000) throw new IllegalArgumentException("Evidence limit");
        var map=new HashMap<URI,Response>();
        long bytes=0;
        for(Response r:responses) {
            bytes+=r.body.length;
            for(Header h:r.headers)bytes+=2L*(h.name.length()+h.value.length());
            if(bytes>32_000_000)throw new IllegalArgumentException("Aggregate fixture cap");
            if(map.put(r.uri,r)!=null) throw new IllegalArgumentException("Duplicate response");
        }
        return map;
    }
}
