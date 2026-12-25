package ru.adops.domain.indexing;

import javax.xml.stream.*;
import java.net.URI;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.time.Instant;
import ru.adops.domain.http.HttpEvidenceModel.EvidenceBinding;
import ru.adops.domain.http.HttpEvidenceModel.Verdict;
import static ru.adops.domain.indexing.IndexingEvidence.*;

/** Bounded, DTD/entity-free XML and pre-acquired-only sitemap graph walk. */
public final class SitemapEvaluator {
    private static final String NS="http://www.sitemaps.org/schemas/sitemap/0.9";
    public record Policy(Scope scope,Set<URI> roots,Set<URI> approvedDocuments,Set<URI> approvedPages,Set<URI> requiredPages,
                         int maxDepth,int maxDocuments,int maxLocations,int maxXmlBytes) {
        public Policy {
            Objects.requireNonNull(scope);roots=Set.copyOf(roots);approvedDocuments=Set.copyOf(approvedDocuments);
            approvedPages=Set.copyOf(approvedPages);requiredPages=Set.copyOf(requiredPages);
            roots.forEach(IndexingEvidence::url);approvedDocuments.forEach(IndexingEvidence::url);approvedPages.forEach(IndexingEvidence::url);
            if(!approvedDocuments.containsAll(roots)||!approvedPages.containsAll(requiredPages)||
                maxDepth<0||maxDepth>10||maxDocuments<1||maxDocuments>1000||maxLocations<1||maxLocations>10000||
                maxXmlBytes<1||maxXmlBytes>2_000_000||approvedDocuments.size()>1000||approvedPages.size()>10000)
                throw new IllegalArgumentException("Invalid sitemap bounds/scope");
        }
    }
    /** Page facts are trusted server-acquired independently, not inferred from a sitemap loc. */
    public record PageFacts(URI page,Instant observed,EvidenceBinding binding,int status,
                            List<URI> canonicalUrls,boolean canonicalComplete,Boolean noindex) {
        public PageFacts {
            url(page); Objects.requireNonNull(observed);Objects.requireNonNull(binding);
            if(status<200||status>599)throw new IllegalArgumentException("Invalid status");
            if(canonicalUrls!=null){canonicalUrls=List.copyOf(canonicalUrls);canonicalUrls.forEach(IndexingEvidence::url);}
            if(canonicalComplete&&canonicalUrls==null)throw new IllegalArgumentException("Missing canonical");
        }
    }
    private record Parsed(boolean index,List<URI> locations){}
    private record Node(URI uri,int depth,Set<URI> ancestors,Response referring){}
    private static final class Bound extends RuntimeException {}
    public Result evaluate(Policy p,List<Response> observations,List<PageFacts> pages) {
        var missing=List.of("CRAWLSEO","GSC_SITEMAPS","GSC_INSPECTIONS");
        if(!p.scope().policyDefined())return combine(p.scope(),List.of(),missing);
        var map=responses(observations);var facts=new HashMap<URI,PageFacts>();
        if(pages.size()>10000)throw new IllegalArgumentException("Page facts cap");
        for(var f:pages)if(facts.put(f.page(),f)!=null)throw new IllegalArgumentException("Duplicate page fact");
        var findings=new ArrayList<Finding>();
        var pending=new ArrayDeque<Node>();p.roots().stream().sorted(Comparator.comparing(URI::toString)).forEach(u->pending.add(new Node(u,0,Set.of(),null)));
        var visited=new HashSet<URI>();var seenPages=new LinkedHashSet<URI>();
        boolean inventoryComplete=p.scope().complete()&&!pending.isEmpty();int locCount=0;int remainingXmlBudget=32_000_000;
        while(!pending.isEmpty()){
            Node n=pending.removeFirst();String id=n.uri().toString();
            if(n.ancestors().contains(n.uri())){findings.add(finding(id,Verdict.FAIL,false,"SITEMAP_CYCLE",n.referring()));inventoryComplete=false;continue;}
            if(!p.approvedDocuments().contains(n.uri())||n.depth()>p.maxDepth()||visited.size()>=p.maxDocuments()){
                findings.add(finding(id,Verdict.NO_DATA,false,"SITEMAP_SCOPE_OR_LIMIT",null));inventoryComplete=false;continue;
            }
            if(!visited.add(n.uri())){findings.add(finding(id,Verdict.FAIL,false,"DUPLICATE_SITEMAP_LOC",n.referring()));inventoryComplete=false;continue;}
            Response r=map.get(n.uri());
            if(!p.scope().accepts(r)||unavailable(r.status())||!r.bodyComplete()){
                findings.add(finding(id,Verdict.NO_DATA,false,"SITEMAP_UNAVAILABLE",null));inventoryComplete=false;continue;
            }
            if(r.status()!=200){findings.add(finding(id,Verdict.FAIL,false,"SITEMAP_STATUS_WRONG",r));inventoryComplete=false;continue;}
            Parsed parsed;
            try{
                int allocation=Math.min(p.maxXmlBytes(),remainingXmlBudget);
                if(allocation<=0)throw new Bound();
                // Charge the allocated upper bound even for malformed/truncated compressed input.
                remainingXmlBudget-=allocation;
                parsed=parse(r.body(),allocation,p.maxLocations()-locCount);
            }
            catch(Bound ex){findings.add(finding(id,Verdict.NO_DATA,false,"SITEMAP_PARSE_LIMIT",r));inventoryComplete=false;continue;}
            catch(Exception ex){findings.add(finding(id,Verdict.FAIL,false,"SITEMAP_MALFORMED_OR_UNSAFE_XML",r));inventoryComplete=false;continue;}
            if(parsed.locations().isEmpty()){
                findings.add(finding(id,Verdict.FAIL,true,"SITEMAP_EMPTY_REQUIRED_INVENTORY",r));
                continue;
            }
            locCount+=parsed.locations().size();
            findings.add(finding(id,Verdict.PASS,true,"SITEMAP_XML_PARSED",r));
            for(URI u:parsed.locations()){
                if(parsed.index()){
                    if(n.depth()>=p.maxDepth()||!p.approvedDocuments().contains(u)){
                        findings.add(finding(u.toString(),Verdict.NO_DATA,false,"SITEMAP_CHILD_NOT_APPROVED_OR_DEPTH_LIMIT",r));inventoryComplete=false;continue;
                    }
                    var ancestry=new HashSet<>(n.ancestors());ancestry.add(n.uri());
                    pending.addLast(new Node(u,n.depth()+1,Set.copyOf(ancestry),r));
                }else {
                    if(!seenPages.add(u)){findings.add(finding(u.toString(),Verdict.FAIL,true,"DUPLICATE_PAGE_LOC",r));continue;}
                    if(!p.approvedPages().contains(u)){findings.add(finding(u.toString(),Verdict.NO_DATA,false,"PAGE_LOC_OUTSIDE_APPROVED_SCOPE",r));inventoryComplete=false;continue;}
                    findings.add(checkPage(p.scope(),u,facts.get(u)));
                }
            }
        }
        for(URI required:p.requiredPages().stream().sorted(Comparator.comparing(URI::toString)).toList())
            if(!seenPages.contains(required))findings.add(finding(required.toString(),inventoryComplete?Verdict.FAIL:Verdict.NO_DATA,inventoryComplete,
                inventoryComplete?"REQUIRED_LOC_MISSING":"REQUIRED_LOC_NOT_OBSERVED_INCOMPLETE_INVENTORY",null));
        if(p.roots().isEmpty())findings.add(finding("roots",Verdict.NO_DATA,false,"NO_SITEMAP_ROOTS",null));
        return combine(p.scope(),findings,missing);
    }
    private static Finding checkPage(Scope s,URI u,PageFacts f){
        String id=u.toString();
        if(f==null||!s.binding().equals(f.binding().plan())||f.observed().isBefore(s.from())||f.observed().isAfter(s.to())||unavailable(f.status()))
            return finding(id,Verdict.NO_DATA,false,"PAGE_FACTS_UNAVAILABLE",null);
        boolean canonicalKnown=f.canonicalComplete()&&f.canonicalUrls()!=null;
        boolean complete=canonicalKnown&&f.noindex()!=null;var reasons=new ArrayList<String>();
        if(f.status()!=200)reasons.add("LOC_STATUS_WRONG");
        if(Boolean.TRUE.equals(f.noindex()))reasons.add("LOC_NOINDEX");
        if(f.canonicalUrls()!=null&&(f.canonicalUrls().size()>1||f.canonicalUrls().stream().anyMatch(x->!x.equals(u))||(canonicalKnown&&f.canonicalUrls().isEmpty())))
            reasons.add("LOC_CANONICAL_MISMATCH");
        Verdict v=!reasons.isEmpty()?Verdict.FAIL:complete?Verdict.PASS:Verdict.PARTIAL;
        if(reasons.isEmpty())reasons.add(complete?"LOC_FACTS_CORRECT":"LOC_FACTS_INCOMPLETE");
        return new Finding(id,v,complete,reasons,List.of(f.binding().artifactId()));
    }
    private static byte[] unpack(byte[] encoded,int cap)throws IOException{
        if(encoded.length>=2&&(encoded[0]&255)==0x1f&&(encoded[1]&255)==0x8b){
            try(var in=new GZIPInputStream(new ByteArrayInputStream(encoded))){byte[] b=in.readNBytes(cap+1);if(b.length>cap)throw new Bound();return b;}
        }
        if(encoded.length>cap)throw new Bound();return encoded;
    }
    private static Parsed parse(byte[] input,int cap,int locCap)throws Exception{
        byte[] xml=unpack(input,cap);
        XMLInputFactory f=XMLInputFactory.newFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD,false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES,false);
        f.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES,true);
        f.setXMLResolver((a,b,c,d)->{throw new XMLStreamException("External entity prohibited");});
        XMLStreamReader r=f.createXMLStreamReader(new ByteArrayInputStream(xml));
        try{
            int depth=0,events=0;boolean root=false,index=false,entry=false;int count=0;var locations=new ArrayList<URI>();
            StringBuilder loc=null;
            while(r.hasNext()){
                int event=r.next();if(++events>100000)throw new Bound();
                if(event==XMLStreamConstants.DTD||event==XMLStreamConstants.ENTITY_REFERENCE)throw new XMLStreamException("DTD/entity");
                if(event==XMLStreamConstants.START_ELEMENT){
                    if(++depth>16||r.getAttributeCount()>32)throw new Bound();
                    String name=r.getLocalName();boolean ns=NS.equals(r.getNamespaceURI());
                    if(depth==1){if(root||!ns||(!name.equals("urlset")&&!name.equals("sitemapindex")))throw new XMLStreamException("Root");root=true;index=name.equals("sitemapindex");}
                    else if(depth==2){if(!ns||!name.equals(index?"sitemap":"url"))throw new XMLStreamException("Entry");entry=true;count=0;}
                    else if(depth==3&&ns&&name.equals("loc")){if(++count!=1)throw new XMLStreamException("Duplicate entry loc");loc=new StringBuilder();}
                    else if(loc!=null)throw new XMLStreamException("Markup in loc");
                }else if(event==XMLStreamConstants.CHARACTERS||event==XMLStreamConstants.CDATA){
                    if(loc!=null){loc.append(r.getText());if(loc.length()>8192)throw new Bound();}
                    else if(depth<=2&&!r.isWhiteSpace())throw new XMLStreamException("Unexpected text");
                }else if(event==XMLStreamConstants.END_ELEMENT){
                    if(depth==3&&loc!=null){if(locations.size()>=locCap)throw new Bound();URI u=URI.create(loc.toString().strip());url(u);locations.add(u);loc=null;}
                    if(depth==2){if(!entry||count!=1)throw new XMLStreamException("Missing loc");entry=false;}depth--;
                }
            }
            if(!root||depth!=0)throw new XMLStreamException("Missing root");return new Parsed(index,List.copyOf(locations));
        } finally {r.close();}
    }
}
