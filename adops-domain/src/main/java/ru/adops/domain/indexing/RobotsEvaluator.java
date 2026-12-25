package ru.adops.domain.indexing;

import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import static ru.adops.domain.http.HttpEvidenceModel.Verdict;
import static ru.adops.domain.indexing.IndexingEvidence.*;

/** RFC-style group matching and longest literal octet precedence. Pure, bounded fixture input. */
public final class RobotsEvaluator {
    public record PathPolicy(URI robots, String agent, URI target, boolean shouldAllow, boolean fileRequired) {
        public PathPolicy {
            url(robots);url(target);
            if(!"/robots.txt".equals(robots.getRawPath())||robots.getRawQuery()!=null||!sameOrigin(robots,target)||
                agent==null||!agent.matches("[A-Za-z_-][A-Za-z0-9_-]*")) throw new IllegalArgumentException("Invalid robots policy");
        }
    }
    private record Rule(boolean allow,String pattern,boolean end,int specificity){}
    private record Group(List<String> agents,List<Rule> rules){}
    public Result evaluate(Scope scope,List<PathPolicy> policies,List<Response> observations) {
        var missing=List.of("CRAWLSEO","GSC_INSPECTIONS");
        if(policies.size()>10_000)throw new IllegalArgumentException("Policy limit");
        if(!scope.policyDefined())return combine(scope,List.of(),missing);
        var map=responses(observations);var findings=new ArrayList<Finding>();
        var parsed=new HashMap<URI,List<Group>>();var invalid=new HashSet<URI>();
        for(var p:policies) {
            String id=p.agent()+" "+p.target();
            var r=map.get(p.robots());
            if(!scope.accepts(r)||unavailable(r.status())) {findings.add(finding(id,Verdict.NO_DATA,false,"ROBOTS_UNAVAILABLE",null));continue;}
            if(r.status()==404||r.status()==410) {
                boolean fail=p.fileRequired()||!p.shouldAllow();
                findings.add(finding(id,fail?Verdict.FAIL:Verdict.PASS,true,fail?"ROBOTS_REQUIRED_OR_EXCLUSION_MISSING":"OPTIONAL_FILE_ABSENT",r));continue;
            }
            if(r.status()!=200||!r.bodyComplete()||!r.headersComplete()||!plainText(r)) {findings.add(finding(id,Verdict.NO_DATA,false,"ROBOTS_RESPONSE_INCOMPLETE",r));continue;}
            if(!parsed.containsKey(p.robots())&&!invalid.contains(p.robots())){
                try {parsed.put(p.robots(),parse(r.body()));} catch(IllegalArgumentException ex){invalid.add(p.robots());}
            }
            if(invalid.contains(p.robots())) {findings.add(finding(id,Verdict.NO_DATA,false,"ROBOTS_PARSE_LIMIT_OR_ENCODING",r));continue;}
            String path=p.target().getRawPath();
            if(path==null||path.isEmpty())path="/";
            if(p.target().getRawQuery()!=null)path+="?"+p.target().getRawQuery();
            boolean allowed=allowed(parsed.get(p.robots()),p.agent(),path);
            findings.add(finding(id,allowed==p.shouldAllow()?Verdict.PASS:Verdict.FAIL,true,allowed==p.shouldAllow()?"ROBOTS_POLICY_MET":"ROBOTS_POLICY_CONFLICT",r));
        }
        return combine(scope,findings,missing);
    }
    private static boolean plainText(Response r){
        var v=r.values("Content-Type");
        return v.size()==1&&v.getFirst().strip().toLowerCase(Locale.ROOT).matches("text/plain(?:\\s*;\\s*charset\\s*=\\s*[\"']?utf-8[\"']?)?");
    }
    private static List<Group> parse(byte[] bytes) {
        if(bytes.length>512_000)throw new IllegalArgumentException("Robots cap");
        String input;
        try{input=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();}
        catch(CharacterCodingException ex){throw new IllegalArgumentException("Not UTF8");}
        if(input.startsWith("\uFEFF"))input=input.substring(1);
        if(input.stripLeading().startsWith("<"))throw new IllegalArgumentException("Unexpected HTML/XML instead of robots");
        var groups=new ArrayList<Group>();var agents=new ArrayList<String>();var rules=new ArrayList<Rule>();
        boolean records=false,recognized=false,nonempty=false;int count=0;
        for(String line:input.split("\\R",-1)){
            if(++count>20_000||line.length()>4096)throw new IllegalArgumentException("Line limit");
            line=line.split("#",2)[0].strip();if(line.isEmpty())continue;
            nonempty=true;int colon=line.indexOf(':');if(colon<0)throw new IllegalArgumentException("Unrecognized nonempty robots line");
            String name=line.substring(0,colon).strip().toLowerCase(Locale.ROOT),value=line.substring(colon+1).strip();
            if(name.equals("user-agent")){
                recognized=true;
                if(records){groups.add(new Group(List.copyOf(agents),List.copyOf(rules)));agents.clear();rules.clear();records=false;}
                if(value.matches("\\*|[A-Za-z_-][A-Za-z0-9_-]*"))agents.add(value.toLowerCase(Locale.ROOT));
                else throw new IllegalArgumentException("Unknown agent syntax");
            } else if((name.equals("allow")||name.equals("disallow"))&&!agents.isEmpty()){
                recognized=true;records=true;if(value.isEmpty())continue;
                if(!value.startsWith("/"))throw new IllegalArgumentException("Invalid pattern");
                rules.add(compile(value,name.equals("allow")));
            } else if(name.equals("sitemap")) {
                URI sitemap=URI.create(value);url(sitemap);recognized=true;
            } else if(name.equals("allow")||name.equals("disallow"))throw new IllegalArgumentException("Directive without agent");

        }
        if(nonempty&&!recognized)throw new IllegalArgumentException("No recognized robots record");
        if(!agents.isEmpty())groups.add(new Group(List.copyOf(agents),List.copyOf(rules)));return groups;
    }
    private static boolean allowed(List<Group> groups,String agent,String path){
        String ua=agent.toLowerCase(Locale.ROOT);boolean specific=groups.stream().anyMatch(g->g.agents.contains(ua));
        String target=normalize(path);Rule best=null;
        for(Group g:groups)if(g.agents.contains(specific?ua:"*"))for(Rule r:g.rules)
            if(matches(r,target)&&(best==null||r.specificity>best.specificity||(r.specificity==best.specificity&&r.allow)))best=r;
        return best==null||best.allow;
    }
    private static Rule compile(String raw,boolean allow){
        String v=normalize(raw);boolean end=v.endsWith("$");if(end)v=v.substring(0,v.length()-1);
        String[] parts=v.split("\\*",-1);
        // Limit wildcard count prevents pathological regex backtracking.
        if(parts.length>5||v.length()>1024)throw new IllegalArgumentException("Pattern cap");
        
        int score=v.replace("*","").replaceAll("%[0-9A-F]{2}","x").length();
        return new Rule(allow,v,end,score);
    }
    private static boolean matches(Rule r,String target){
        // Bounded greedy glob matching; no untrusted regular expression/backtracking.
        String pat=r.pattern+(r.end?"":"*");int pi=0,ti=0,star=-1,matched=0;
        while(ti<target.length()){
            if(pi<pat.length()&&pat.charAt(pi)!='*'&&pat.charAt(pi)==target.charAt(ti)){pi++;ti++;}
            else if(pi<pat.length()&&pat.charAt(pi)=='*'){star=pi++;matched=ti;}
            else if(star>=0){pi=star+1;ti=++matched;}
            else return false;
        }
        while(pi<pat.length()&&pat.charAt(pi)=='*')pi++;
        return pi==pat.length();
    }
    private static String normalize(String s) {
        var out=new StringBuilder();
        for(int i=0;i<s.length();){
            char c=s.charAt(i);
            if(c=='%'&&i+2<s.length()&&Character.digit(s.charAt(i+1),16)>=0&&Character.digit(s.charAt(i+2),16)>=0){
                int b=Integer.parseInt(s.substring(i+1,i+3),16);char ch=(char)b;
                if(b<128&&(Character.isLetterOrDigit(ch)||"-._~".indexOf(ch)>=0))out.append(ch);
                else out.append(String.format(Locale.ROOT,"%%%02X",b));i+=3;
            }else if(c>127){int cp=s.codePointAt(i);for(byte b:new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8))out.append(String.format(Locale.ROOT,"%%%02X",b&255));i+=Character.charCount(cp);}
            else{out.append(c);i++;}
        }
        return out.toString();
    }
}
