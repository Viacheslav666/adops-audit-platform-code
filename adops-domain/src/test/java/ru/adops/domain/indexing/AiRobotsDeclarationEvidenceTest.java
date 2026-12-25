package ru.adops.domain.indexing;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import ru.adops.domain.indexing.AiRobotsDeclarationEvidence.*;

class AiRobotsDeclarationEvidenceTest {
    private static final String ROOT="https://example.test/robots.txt";
    private static final String HOST="https://example.test";
    private static final Set<Rule> SEARCH=EnumSet.of(Rule.M_61);
    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (Exception ex) { throw new AssertionError(ex); }
    }
    private static Observation obs(String body) {
        return obs(body.getBytes(StandardCharsets.UTF_8));
    }
    private static Observation obs(byte[] b) {
        return new Observation(200,true,true,true,List.of("text/plain; charset=UTF-8"),List.of(),b,hash(b));
    }
    private static Cell search(String path,String agent,Decision expected) {
        return new Cell(HOST+path,Purpose.SEARCH,agent,expected);
    }
    private static Cell train(String path,String agent,Decision expected) {
        return new Cell(HOST+path,Purpose.TRAINING,agent,expected);
    }
    private static Result one(String body, String path) {
        return AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),List.of(search(path,"bot",Decision.ALLOW)),List.of(),SEARCH,()->false);
    }
    private static Result result(Observation observation) {
        return AiRobotsDeclarationEvidence.evaluate(ROOT,observation,List.of(search("/p","bot",Decision.ALLOW)),List.of(),SEARCH,()->false);
    }
    private static CellFact forAgent(Result r,String agent) {
        return r.cells().stream().filter(c->c.agent().equals(agent)).findFirst().orElseThrow();
    }
    private static void noData(Result r,BodyState state) {
        assertEquals(state,r.bodyState());
        for (CellFact c:r.cells()) {
            assertNull(c.observedDecision()); assertNull(c.decisionSource()); assertNull(c.group());
            assertNull(c.winningLineOrdinal()); assertNull(c.winningSpecificity()); assertNull(c.winningRuleSha256());
            assertNull(c.comparison());
        }
        for (PairFact p:r.pairs()) assertNull(p.comparison());
        for (RuleAssessment a:r.assessments()) {
            assertEquals(Verdict.NO_DATA,a.verdict()); assertFalse(a.complete());
        }
    }

    @Test void unicodeLiteralOctetExpansionCannotExceedWinningSpecificityCap() {
        // The raw UTF-16 pattern length is below 1024 in both cases.
        // Slash + 511 two-octet characters + one ASCII octet is exactly 1024.
        String atCap="/"+"é".repeat(511)+"a";
        var known=one("User-agent: bot\nDisallow: "+atCap+"\n",atCap);
        assertEquals(BodyState.READY_200_UTF8_TEXT,known.bodyState());
        assertEquals(Decision.DISALLOW,known.cells().getFirst().observedDecision());
        assertEquals(1024,known.cells().getFirst().winningSpecificity());
        // Slash + 512 two-octet characters is 1025 normalized literal octets.
        // Do not publish any winning fact, even for an unrelated target.
        String overCap="/"+"é".repeat(512);
        noData(one("User-agent: bot\nDisallow: "+overCap+"\n","/p"),BodyState.PARSER_LIMIT);
    }

    @Test void exactProductGroupsMergeAndOverrideWildcardIncludingEmptyExactGroup() {
        String body="User-agent: *\nDisallow: /\nUser-agent: BOT\nDisallow: /catalog\n"
            +"User-agent: other\nDisallow: /other\nUser-agent: bot\nAllow: /catalog/item\nUser-agent: empty\n";
        var r=AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),
                List.of(search("/catalog/item","bot",Decision.ALLOW),search("/catalog","bot",Decision.DISALLOW),
                        search("/catalog/item","bot2",Decision.DISALLOW),search("/catalog/item","empty",Decision.ALLOW)),
                List.of(),SEARCH,()->false);
        assertEquals(BodyState.READY_200_UTF8_TEXT,r.bodyState());
        assertEquals(List.of(Decision.DISALLOW,Decision.ALLOW,Decision.DISALLOW,Decision.ALLOW),
                r.cells().stream().map(CellFact::observedDecision).toList());
        assertEquals(Group.EXACT,r.cells().get(0).group());
        assertEquals(Group.EXACT,r.cells().get(1).group());
        assertEquals(Group.WILDCARD,forAgent(r,"bot2").group());
        assertEquals(DecisionSource.DEFAULT_NO_MATCH_ALLOW,forAgent(r,"empty").decisionSource());
        assertEquals(Group.NO_MATCH,forAgent(r,"empty").group());
        assertEquals(Verdict.PARTIAL,r.assessments().getFirst().verdict());
        assertFalse(r.assessments().getFirst().complete());
    }

    @Test void exactGroupNoMatchingPathDoesNotFallBackToWildcard() {
        var c=one("User-agent: *\nDisallow: /\nUser-agent: bot\nDisallow: /different","/p").cells().getFirst();
        assertEquals(Decision.ALLOW,c.observedDecision());
        assertEquals(DecisionSource.DEFAULT_NO_MATCH_ALLOW,c.decisionSource());
        assertNull(c.winningLineOrdinal()); assertNull(c.winningRuleSha256());
    }

    @Test void longestLiteralOctetTieAllowAndEarliestSameActionWinner() {
        var r=one("User-agent: bot\r\nDisallow: /%41/*\r\nAllow: /A/*\r\nAllow: /%41/*\r\nDisallow: /A\r\n","/A/foo");
        var c=r.cells().getFirst();
        assertEquals(Decision.ALLOW,c.observedDecision());
        assertEquals(3,c.winningLineOrdinal());
        assertEquals(3,c.winningSpecificity());
        assertEquals(hash("ALLOW\n/A/*".getBytes(StandardCharsets.UTF_8)),c.winningRuleSha256());
        var longer=one("User-agent: bot\nAllow: /a*\nDisallow: /a/b\n","/a/b");
        assertEquals(Decision.DISALLOW,longer.cells().getFirst().observedDecision());
        assertEquals(4,longer.cells().getFirst().winningSpecificity());
        var unicode=one("User-agent: bot\nDisallow: /é\nAllow: /%C3%A9\n","/%c3%a9");
        assertEquals(Decision.ALLOW,unicode.cells().getFirst().observedDecision());
        assertEquals(3,unicode.cells().getFirst().winningSpecificity());
    }
    @Test void reservedEscapesRemainDistinctAndQueryIncluded() {
        String body="User-agent: bot\nDisallow: /a%2fb$\nAllow: /a/b$\nDisallow: /p?q=secret$";
        assertEquals(Decision.DISALLOW,one(body,"/a%2Fb").cells().getFirst().observedDecision());
        assertEquals(Decision.ALLOW,one(body,"/a/b").cells().getFirst().observedDecision());
        assertEquals(Decision.DISALLOW,one(body,"/p?q=secret").cells().getFirst().observedDecision());
        assertEquals(Decision.ALLOW,one(body,"/p?q=secretx").cells().getFirst().observedDecision());
        assertEquals(Decision.ALLOW,one(body,"/p").cells().getFirst().observedDecision());
    }
    @Test void wildcardAnchorAndEncodedLiteralSymbols() {
        String body="User-agent: bot\nDisallow: /foo*bar$\nDisallow: /x%2A%24$\nDisallow: /tail*";
        assertEquals(Decision.DISALLOW,one(body,"/foobarbbar").cells().getFirst().observedDecision());
        assertEquals(Decision.ALLOW,one(body,"/foobarx").cells().getFirst().observedDecision());
        assertEquals(Decision.DISALLOW,one(body,"/x%2a%24").cells().getFirst().observedDecision());
        assertEquals(Decision.ALLOW,one(body,"/x*$").cells().getFirst().observedDecision());
        assertEquals(Decision.DISALLOW,one(body,"/tail").cells().getFirst().observedDecision());
    }
    @Test void bomCommentEmptyRulesAndExtensionsDoNotSplitGroups() {
        var r=one("\ufeff# header\r\nUser-agent: bot\r\nContent-Signal: search=no\r\nUser-agent: second\r\nDisallow:\r\nAllow: # ignored\r\nDisallow: /p # comment\r\n", "/p");
        assertEquals(Decision.DISALLOW,r.cells().getFirst().observedDecision());
        assertEquals(7,r.cells().getFirst().winningLineOrdinal());
        assertEquals(Decision.ALLOW,one("User-agent: bot\nAllow: \nDisallow:\n","/p").cells().getFirst().observedDecision());
        var two=AiRobotsDeclarationEvidence.evaluate(ROOT,obs("User-agent: bot\nSitemap: x\nUser-agent: second\nDisallow: /p"),
                List.of(search("/p","second",Decision.DISALLOW)),List.of(),SEARCH,()->false);
        assertEquals(Decision.DISALLOW,two.cells().getFirst().observedDecision());
    }
    @Test void emptyAndCommentOnlyKnownButIgnoredExtensionOnlyUnsupported() {
        for (String body:List.of("","# comment\n", "\ufeff\r\n \t# comment\r")) {
            CellFact f=one(body,"/p").cells().getFirst();
            assertEquals(Decision.ALLOW,f.observedDecision());
            assertEquals(DecisionSource.DEFAULT_NO_MATCH_ALLOW,f.decisionSource());
        }
        for(String body:List.of("Sitemap: https://example.test/map.xml","Content-Signal: training=no"))
            noData(one(body,"/p"),BodyState.UNSUPPORTED_SYNTAX);
    }
    @Test void strictSyntaxRejectsWholeResponseIncludingLateBadRecord() {
        for(String invalid:List.of("No colon","<html>bad</html>","User-agent: Bad Bot","User-agent: ",
                "Disallow: /bad%QZ", "Disallow: /bad%0A", "Disallow: /a$b",
                "Disallow: /a*a*a*a*a*a", "Disallow: relative","X : \u0000","X : \ufeff")) {
            noData(one("User-agent: bot\nDisallow: /p\n"+invalid,"/p"),BodyState.UNSUPPORTED_SYNTAX);
        }
        noData(one("Disallow: /p\nUser-agent: bot","/p"),BodyState.UNSUPPORTED_SYNTAX);
        noData(one("\ufeff\ufeffUser-agent: bot","/p"),BodyState.UNSUPPORTED_SYNTAX);
    }
    @Test void observationTrustCompletenessAndMediaAreConservative() {
        byte[] b="User-agent: *\nDisallow: /".getBytes(StandardCharsets.UTF_8);
        for(int status:new int[]{301,302,307,401,403,404,410,429,500,503}) {
            noData(result(new Observation(status,true,true,true,List.of("text/plain"),List.of(),b,hash(b))),BodyState.NON_SUCCESS);
        }
        noData(result(null),null);
        noData(result(new Observation(200,false,true,true,List.of("text/plain"),List.of(),b,hash(b))),null);
        noData(result(new Observation(200,true,true,true,List.of("text/plain"),List.of(),b,"0".repeat(64))),null);
        noData(result(new Observation(200,true,false,true,List.of("text/plain"),List.of(),b,hash(b))),BodyState.BODY_INCOMPLETE);
        noData(result(new Observation(200,true,true,false,List.of("text/plain"),List.of(),b,hash(b))),BodyState.BODY_INCOMPLETE);
        for(List<String> media:List.of(List.<String>of(),List.of("text/html"),List.of("text/plain","text/plain"),
                List.of("text/plain; charset=latin1"),List.of("text/plain; charset=utf-8; charset=utf-8"),
                List.of("text/plain,text/html"))) {
            noData(result(new Observation(200,true,true,true,media,List.of(),b,hash(b))),BodyState.UNSUPPORTED_MEDIA);
        }
        for(List<String> encoding:List.of(List.of("gzip"),List.of("identity","identity"),List.of("identity,gzip")))
            noData(result(new Observation(200,true,true,true,List.of("text/plain"),encoding,b,hash(b))),BodyState.NON_IDENTITY);
        assertEquals(BodyState.READY_200_UTF8_TEXT,result(new Observation(200,true,true,true,
                List.of(" Text/Plain ; Charset = \"UTF-8\" "),List.of("IDENTITY"),b,hash(b))).bodyState());
        noData(result(obs(new byte[]{(byte)0xc3,(byte)0x28})),BodyState.INVALID_ENCODING);
    }
    @Test void policyDistinctPurposesAndExplicitContrastWithConflictPriority() {
        String body="User-agent: searchbot\nAllow: /a\nDisallow: /b\nUser-agent: trainbot\nDisallow: /a\nAllow: /b";
        List<Cell> cells=List.of(train("/b","trainbot",Decision.DISALLOW),search("/a","searchbot",Decision.ALLOW),
                search("/b","searchbot",Decision.ALLOW),train("/a","trainbot",Decision.DISALLOW));
        List<SeparationPair> pairs=List.of(new SeparationPair(HOST+"/b","searchbot","trainbot"),
                new SeparationPair(HOST+"/a","searchbot","trainbot"));
        var r=AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),cells,pairs,EnumSet.allOf(Rule.class),()->false);
        assertEquals(List.of(1,2,3,4),r.cells().stream().map(CellFact::cellOrdinal).toList());
        assertEquals(List.of(Comparison.MATCH,Comparison.MATCH,Comparison.CONFLICT,Comparison.CONFLICT),
                r.cells().stream().map(CellFact::comparison).toList());
        assertEquals(List.of(new PairFact(1,2,SeparationComparison.SEPARATION_MATCH),
                new PairFact(3,4,SeparationComparison.SEPARATION_CONFLICT)), r.pairs());
        assertEquals(List.of("AI_SEARCH_DECLARATION_CONFLICT_CANDIDATE","AI_SEARCH_DECLARATION_MATCH"),r.assessments().get(0).reasons());
        assertEquals(List.of("AI_TRAINING_DECLARATION_CONFLICT_CANDIDATE","AI_TRAINING_DECLARATION_MATCH"),r.assessments().get(1).reasons());
        assertEquals(List.of("AI_SEARCH_TRAINING_SEPARATION_CONFLICT_CANDIDATE","AI_SEARCH_TRAINING_SEPARATION_MATCH"),r.assessments().get(2).reasons());
        assertTrue(r.assessments().stream().allMatch(a->a.verdict()==Verdict.PARTIAL&&!a.complete()));
        var reversed=new ArrayList<>(cells);
        java.util.Collections.reverse(reversed);
        assertEquals(r,AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),reversed,List.of(pairs.get(1),pairs.get(0)),EnumSet.allOf(Rule.class),()->false));
        var only=AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),List.of(search("/a","searchbot",Decision.ALLOW),train("/a","trainbot",Decision.DISALLOW)),
                List.of(new SeparationPair(HOST+"/a","searchbot","trainbot")),Set.of(Rule.F_01),()->false);
        assertEquals(1,only.assessments().size());
        assertEquals(Rule.F_01,only.assessments().getFirst().rule());
        noData(AiRobotsDeclarationEvidence.evaluate(ROOT,obs("invalid"),cells,pairs,EnumSet.allOf(Rule.class),()->false),BodyState.UNSUPPORTED_SYNTAX);
    }
    @Test void f01NeverInferredFromIndependentCellsWithoutPair() {
        var r=AiRobotsDeclarationEvidence.evaluate(ROOT,obs("User-agent: bot\nAllow: /p\nUser-agent: train\nDisallow: /p"),
                List.of(search("/p","bot",Decision.ALLOW),train("/p","train",Decision.DISALLOW)),List.of(),
                EnumSet.allOf(Rule.class),()->false);
        assertTrue(r.pairs().isEmpty());
        assertEquals(Verdict.NO_DATA,r.assessments().get(2).verdict());
    }
    @Test void rejectBadProjectionAndCrossOriginRatherThanSilentlyIgnore() {
        Cell s=search("/p","bot",Decision.ALLOW), t=train("/p","train",Decision.DISALLOW);
        var pair=new SeparationPair(HOST+"/p","bot","train");
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,s),List.of(),SEARCH,()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,train("/p","bot",Decision.DISALLOW)),List.of(),EnumSet.allOf(Rule.class),()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,train("/p","train",Decision.ALLOW)),List.of(pair),EnumSet.allOf(Rule.class),()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,t),List.of(pair,pair),Set.of(Rule.F_01),()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,t),List.of(),SEARCH,()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(s,t),List.of(pair),SEARCH,()->false));
        assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.evaluate(ROOT,obs(""),List.of(search("/p","BOT",Decision.ALLOW)),List.of(),SEARCH,()->false));
        for(String path:List.of("https://else.test/p","http://example.test/p","https://example.test:444/p",
                "https://u@example.test/p","https://example.test/p#f","https://example.test/%QZ","https://example.test/%0A"))
            assertThrows(IllegalArgumentException.class,()->AiRobotsDeclarationEvidence.validateTarget(ROOT,path));
        assertDoesNotThrow(()->AiRobotsDeclarationEvidence.validateTarget(ROOT,HOST+":443/a%2Fb?q=é"));
    }
    @Test void parserBoundariesAndSharedRuleCapFailClosed() {
        noData(one("#"+"x".repeat(512_000),"/p"),BodyState.PARSER_LIMIT);
        noData(one("#"+"x".repeat(4096),"/p"),BodyState.PARSER_LIMIT);
        noData(one("\n".repeat(20_001),"/p"),BodyState.PARSER_LIMIT);
        noData(one("User-agent: bot\nDisallow: /"+"a".repeat(1024),"/p"),BodyState.PARSER_LIMIT);
        noData(one("User-agent: *\n"+"Disallow: /x\n".repeat(4097),"/p"),BodyState.PARSER_LIMIT);
        String body="User-agent: *\n"+"Disallow: /x\n".repeat(4096);
        List<Cell> cells=new ArrayList<>();
        for(int i=0;i<32;i++) cells.add(search("/p"+i,"bot",Decision.ALLOW));
        noData(AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),cells,List.of(),SEARCH,()->false),BodyState.PARSER_LIMIT);
    }
    @Test void sharedCharacterBudgetAndDeadlineDiscardEvenEarlierKnownFacts() {
        String body="User-agent: *\n"+"Disallow: /*"+"a".repeat(100)+"b$\n";
        // Many long greedy wildcard candidates consume the cross-cell character budget
        // before the 16k candidate-exam budget.
        String repeated="User-agent: *\n"+("Disallow: /*"+"a".repeat(100)+"b$\n").repeat(10);
        List<Cell> cells=List.of(search("/a","bot",Decision.ALLOW),search("/"+"a".repeat(3990),"bot",Decision.ALLOW));
        noData(AiRobotsDeclarationEvidence.evaluate(ROOT,obs(repeated),cells,List.of(),SEARCH,()->false),BodyState.PARSER_LIMIT);
        noData(AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),cells,List.of(),SEARCH,()->true),BodyState.PARSER_LIMIT);
        AtomicInteger checks=new AtomicInteger();
        noData(AiRobotsDeclarationEvidence.evaluate(ROOT,obs(body),cells,List.of(),SEARCH,()->checks.incrementAndGet()>20),BodyState.PARSER_LIMIT);
    }
    @Test void outputNeverIncludesRawTargetTextOrRuleAndInputToStringsRedact() {
        String path="/very-sensitive-target", pattern="/secret-provider-rule";
        var c=search(path,"bot",Decision.ALLOW);
        var o=obs("User-agent: bot\nDisallow: "+pattern);
        var r=AiRobotsDeclarationEvidence.evaluate(ROOT,o,List.of(c),List.of(),SEARCH,()->false);
        assertEquals(hash((HOST+path).getBytes(StandardCharsets.UTF_8)),r.cells().getFirst().targetUrlSha256());
        assertFalse(r.toString().contains(path)); assertFalse(r.toString().contains(pattern));
        assertFalse(c.toString().contains(path)); assertFalse(o.toString().contains(pattern));
        assertFalse(new SeparationPair(HOST+path,"bot","train").toString().contains(path));
    }
    @Test void greedyMatcherAgreesWithSmallBoundedReference() {
        Random random=new Random(7319);
        for(int n=0;n<240;n++) {
            StringBuilder p=new StringBuilder("/");
            int length=random.nextInt(8)+1, stars=0;
            for(int i=0;i<length;i++) {
                char c="ab*".charAt(random.nextInt(3));
                if(c=='*' && stars++>=4) c='a';
                p.append(c);
            }
            boolean end=random.nextBoolean();
            StringBuilder path=new StringBuilder("/");
            for(int i=0,k=random.nextInt(10);i<k;i++) path.append(random.nextBoolean()?'a':'b');
            String pattern=p+(end?"$":"");
            boolean expected=reference(p.toString(),path.toString(),end);
            var observed=one("User-agent: bot\nDisallow: "+pattern,path.toString()).cells().getFirst().observedDecision();
            assertEquals(expected?Decision.DISALLOW:Decision.ALLOW,observed,"case "+pattern+" vs "+path);
        }
    }
    private static boolean reference(String p,String s,boolean exactEnd) {
        boolean[][] reachable=new boolean[p.length()+1][s.length()+1];
        reachable[0][0]=true;
        for(int i=0;i<p.length();i++) for(int j=0;j<=s.length();j++) {
            if(!reachable[i][j]) continue;
            if(p.charAt(i)=='*') {
                for(int k=j;k<=s.length();k++) reachable[i+1][k]=true;
            } else if(j<s.length() && p.charAt(i)==s.charAt(j)) reachable[i+1][j+1]=true;
        }
        if(exactEnd) return reachable[p.length()][s.length()];
        for(boolean b:reachable[p.length()]) if(b) return true;
        return false;
    }
}
