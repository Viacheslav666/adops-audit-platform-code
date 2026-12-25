package ru.adops.domain.indexing;

import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Pure, bounded direct robots.txt declaration comparison. A caller must bind the
 * observation to the exact approved first-hop DIAL and committed receipt of the
 * selected run; this helper does not authorize or acquire anything.
 */
public final class AiRobotsDeclarationEvidence {
    public static final String REVISION = "ai-robots-declaration-evidence-v1";
    private static final int MAX_BYTES = 512_000, MAX_LINES = 20_000, MAX_LINE = 4096;
    private static final int MAX_RULES = 4096, MAX_PATTERN = 1024, MAX_CELLS = 32, MAX_PAIRS = 8;
    private static final int MAX_EXAMINATIONS = 16_000, MAX_STEPS = 2_000_000;
    private static final int STAR = -1;
    private AiRobotsDeclarationEvidence() {}

    public enum Purpose { SEARCH, TRAINING }
    public enum Decision { ALLOW, DISALLOW }
    public enum BodyState {
        READY_200_UTF8_TEXT, NON_SUCCESS, BODY_INCOMPLETE, UNSUPPORTED_MEDIA,
        NON_IDENTITY, INVALID_ENCODING, PARSER_LIMIT, UNSUPPORTED_SYNTAX
    }
    public enum DecisionSource { MATCHED_RULE, DEFAULT_NO_MATCH_ALLOW }
    public enum Group { EXACT, WILDCARD, NO_MATCH }
    public enum Comparison { MATCH, CONFLICT }
    public enum SeparationComparison { SEPARATION_MATCH, SEPARATION_CONFLICT }
    public enum Rule { M_61("M-61"), M_62("M-62"), F_01("F-01");
        public final String ruleId;
        Rule(String ruleId) { this.ruleId = ruleId; }
    }
    public enum Verdict { PARTIAL, NO_DATA }

    /** Source-only input; raw URL is never returned in facts or diagnostic text. */
    public record Cell(String targetUrl, Purpose purpose, String agent, Decision expectedDecision) {
        @Override public String toString() { return "Cell[redacted]"; }
    }
    public record SeparationPair(String targetUrl, String searchAgent, String trainingAgent) {
        @Override public String toString() { return "SeparationPair[redacted]"; }
    }
    /** Lists contain all field occurrences, not only a selected or joined occurrence.
     * trustedFirstHop is set only by the caller after run/receipt/root/scope/TLS verification.
     * bodySha256 is the committed lowercase SHA-256, never chosen by this parser. */
    public record Observation(int status, boolean trustedFirstHop, boolean headersComplete,
                              boolean bodyComplete, List<String> contentTypes,
                              List<String> contentEncodings, byte[] body, String bodySha256) {
        public Observation {
            contentTypes = List.copyOf(contentTypes);
            contentEncodings = List.copyOf(contentEncodings);
            body = body == null ? null : body.clone();
        }
        @Override public byte[] body() { return body == null ? null : body.clone(); }
        @Override public String toString() { return "Observation[redacted]"; }
    }
    public record CellFact(int cellOrdinal, String targetUrlSha256, Purpose purpose, String agent,
                           Decision expectedDecision, Decision observedDecision,
                           DecisionSource decisionSource, Group group, Integer winningLineOrdinal,
                           Integer winningSpecificity, String winningRuleSha256,
                           Comparison comparison) {}
    public record PairFact(int searchCellOrdinal, int trainingCellOrdinal,
                           SeparationComparison comparison) {}
    public record RuleAssessment(Rule rule, Verdict verdict, boolean complete, List<String> reasons) {
        public RuleAssessment { reasons = List.copyOf(reasons); }
    }
    /** Null bodyState is SOURCE_UNAVAILABLE (no verified first hop or digest mismatch):
     * no per-root evidence row may be persisted or linked by the caller. */
    public record Result(BodyState bodyState, List<CellFact> cells, List<PairFact> pairs,
                         List<RuleAssessment> assessments) {
        public Result {
            cells = List.copyOf(cells);
            pairs = List.copyOf(pairs);
            assessments = List.copyOf(assessments);
        }
    }

    /** Freeze helper: rejects an unsupported comparison URL, never discovers/acquires it. */
    public static void validateTarget(String robotsUrl, String targetUrl) {
        prepareTarget(parseRoot(robotsUrl), targetUrl);
    }

    /**
     * Evaluate one root. Caller supplies a stop/deadline predicate (monotonic worker
     * deadline/cancellation); it must become true before the run's deadline.
     * A bad owner-policy projection is rejected, not silently converted to NO_DATA.
     */
    public static Result evaluate(String robotsUrl, Observation observation, List<Cell> cells,
                                  List<SeparationPair> pairs, Set<Rule> selected,
                                  BooleanSupplier stopRequested) {
        Objects.requireNonNull(stopRequested, "stop predicate required");
        var policy = prepare(robotsUrl, cells, pairs, selected);
        var work = new Work(stopRequested);
        if (observation == null || !observation.trustedFirstHop())
            return result(policy, null, null);
        // Reject unbound complete-body digests, including mismatch on non-200 responses.
        byte[] body = observation.body;
        if (observation.bodyComplete() && (body == null || !sha(body).equals(observation.bodySha256())))
            return result(policy, null, null);
        if (observation.status() != 200) return result(policy, BodyState.NON_SUCCESS, null);
        if (!observation.headersComplete() || !observation.bodyComplete() || body == null)
            return result(policy, BodyState.BODY_INCOMPLETE, null);
        if (!textPlain(observation.contentTypes())) return result(policy, BodyState.UNSUPPORTED_MEDIA, null);
        if (!identity(observation.contentEncodings())) return result(policy, BodyState.NON_IDENTITY, null);
        if (body.length > MAX_BYTES) return result(policy, BodyState.PARSER_LIMIT, null);
        try {
            work.check();
            String decoded = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString();
            List<AgentGroup> groups = parse(decoded, work);
            List<CellFact> facts = new ArrayList<>();
            for (PreparedCell cell : policy.cells) {
                work.check();
                facts.add(assessCell(cell, groups, work));
            }
            work.check();
            return result(policy, BodyState.READY_200_UTF8_TEXT, facts);
        } catch (CharacterCodingException ex) {
            return result(policy, BodyState.INVALID_ENCODING, null);
        } catch (Limit ex) {
            return result(policy, BodyState.PARSER_LIMIT, null);
        } catch (Syntax ex) {
            return result(policy, BodyState.UNSUPPORTED_SYNTAX, null);
        }
    }

    private record PreparedCell(Cell cell, int ordinal, int[] path, String targetSha) {}
    private record CellKey(String target, String agent) {}
    private record PreparedPair(int searchOrdinal, int trainingOrdinal) {}
    private record Policy(List<PreparedCell> cells, List<PreparedPair> pairs, EnumSet<Rule> selected) {}

    private static Policy prepare(String root, List<Cell> inputCells, List<SeparationPair> inputPairs,
                                  Set<Rule> inputSelected) {
        URI rootUri = parseRoot(root);
        if (inputCells == null || inputPairs == null || inputSelected == null || inputSelected.isEmpty()
                || inputCells.isEmpty() || inputCells.size() > MAX_CELLS || inputPairs.size() > MAX_PAIRS)
            throw badPolicy();
        if (inputSelected.stream().anyMatch(Objects::isNull)) throw badPolicy();
        EnumSet<Rule> selected = EnumSet.copyOf(inputSelected);
        if (!selected.contains(Rule.F_01) && !inputPairs.isEmpty()) throw badPolicy();
        List<Cell> sorted = new ArrayList<>(inputCells);
        for (Cell c : sorted) {
            if (c == null || c.purpose() == null || c.expectedDecision() == null
                    || !concreteToken(c.agent()) || !c.agent().equals(c.agent().toLowerCase(Locale.ROOT))
                    || c.targetUrl() == null) throw badPolicy();
        }
        sorted.sort(Comparator.comparing(Cell::targetUrl).thenComparing(Cell::purpose).thenComparing(Cell::agent));
        List<PreparedCell> cells = new ArrayList<>();
        Map<CellKey, PreparedCell> byKey = new HashMap<>();
        for (Cell c : sorted) {
            int[] path = prepareTarget(rootUri, c.targetUrl());
            var prepared = new PreparedCell(c, cells.size() + 1, path, sha(c.targetUrl().getBytes(StandardCharsets.UTF_8)));
            if (byKey.put(new CellKey(c.targetUrl(), c.agent()), prepared) != null) throw badPolicy();
            cells.add(prepared);
        }
        List<PreparedPair> pairs = new ArrayList<>();
        Set<PreparedPair> unique = new HashSet<>();
        Set<Integer> paired = new HashSet<>();
        for (SeparationPair p : inputPairs) {
            if (p == null || p.targetUrl() == null || p.searchAgent() == null || p.trainingAgent() == null)
                throw badPolicy();
            PreparedCell search = byKey.get(new CellKey(p.targetUrl(), p.searchAgent()));
            PreparedCell train = byKey.get(new CellKey(p.targetUrl(), p.trainingAgent()));
            if (search == null || train == null || search.cell.purpose() != Purpose.SEARCH
                    || train.cell.purpose() != Purpose.TRAINING
                    || search.cell.expectedDecision() == train.cell.expectedDecision()) throw badPolicy();
            var pair = new PreparedPair(search.ordinal, train.ordinal);
            if (!unique.add(pair)) throw badPolicy();
            paired.add(search.ordinal);
            paired.add(train.ordinal);
            pairs.add(pair);
        }
        pairs.sort(Comparator.comparingInt(PreparedPair::searchOrdinal).thenComparingInt(PreparedPair::trainingOrdinal));
        for (PreparedCell c : cells) {
            boolean direct = c.cell.purpose() == Purpose.SEARCH ? selected.contains(Rule.M_61) : selected.contains(Rule.M_62);
            if (!direct && !paired.contains(c.ordinal)) throw badPolicy();
        }
        // A missing projection is handled by the surrounding plan/aggregate, not fabricated here.
        return new Policy(List.copyOf(cells), List.copyOf(pairs), selected);
    }

    private static URI parseRoot(String raw) {
        URI uri = parseUrl(raw);
        if (!"/robots.txt".equals(uri.getRawPath()) || uri.getRawQuery() != null) throw badPolicy();
        return uri;
    }
    private static URI parseUrl(String raw) {
        if (raw == null || raw.length() > 4096) throw badPolicy();
        URI uri;
        try { uri = URI.create(raw); } catch (IllegalArgumentException ex) { throw badPolicy(); }
        if (uri.isOpaque() || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535
                || !("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())))
            throw badPolicy();
        return uri;
    }
    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }
    private static int[] prepareTarget(URI root, String raw) {
        URI target = parseUrl(raw);
        if (!root.getScheme().equalsIgnoreCase(target.getScheme()) || !root.getHost().equalsIgnoreCase(target.getHost())
                || effectivePort(root) != effectivePort(target)) throw badPolicy();
        String path = target.getRawPath();
        if (path == null || !path.startsWith("/")) throw badPolicy();
        if (target.getRawQuery() != null) path += "?" + target.getRawQuery();
        try { return normalize(path, false).tokens; } catch (Syntax ex) { throw badPolicy(); }
    }
    private static IllegalArgumentException badPolicy() { return new IllegalArgumentException("Invalid AI robots owner-policy projection"); }

    private record PathPattern(int[] tokens, boolean exactEnd, int specificity, String normalized) {}
    private static PathPattern normalize(String value, boolean pattern) {
        if (value.isEmpty() || value.charAt(0) != '/') throw new Syntax();
        boolean exactEnd = pattern && value.endsWith("$");
        int limit = value.length() - (exactEnd ? 1 : 0);
        // UTF-16 length is bounded upstream; every code point has <=4 UTF-8 octets.
        int[] tokens = new int[value.length() * 4];
        int used = 0, wildcards = 0, specificity = 0;
        var normalized = new StringBuilder(value.length());
        for (int i = 0; i < limit; ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '%') {
                if (i + 1 >= limit) throw new Syntax();
                int hi = hex(value.charAt(i++)), lo = hex(value.charAt(i++));
                if (hi < 0 || lo < 0) throw new Syntax();
                int octet = (hi << 4) | lo;
                // Encoded controls are deliberately unsupported; encoded reserved octets
                // remain distinct from their raw spelling.
                if (octet < 32 || octet == 127) throw new Syntax();
                int token = unreserved(octet) ? octet : 256 + octet;
                tokens[used++] = token;
                appendCanonical(normalized, token);
                specificity++;
            } else if (pattern && cp == '*') {
                if (++wildcards > 4) throw new Syntax();
                tokens[used++] = STAR;
                normalized.append('*');
            } else if (pattern && cp == '$') {
                throw new Syntax();
            } else if (cp < 128) {
                if (!rawUriChar(cp)) throw new Syntax();
                tokens[used++] = cp;
                normalized.append((char) cp);
                specificity++;
            } else {
                if (Character.isISOControl(cp) || cp == 0xfeff || !Character.isValidCodePoint(cp)
                        || (cp >= 0xd800 && cp <= 0xdfff) || Character.isWhitespace(cp)) throw new Syntax();
                byte[] octets = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                for (byte b : octets) {
                    int token = 256 + (b & 255);
                    tokens[used++] = token;
                    appendCanonical(normalized, token);
                    specificity++;
                }
            }
        }
        if (exactEnd) normalized.append('$');
        return new PathPattern(Arrays.copyOf(tokens, used), exactEnd, specificity, normalized.toString());
    }
    private static final String HEX = "0123456789ABCDEF";
    private static void appendCanonical(StringBuilder b, int token) {
        if (token < 256) b.append((char)token);
        else b.append('%').append(HEX.charAt((token - 256) >>> 4)).append(HEX.charAt(token & 15));
    }
    private static int hex(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
    private static boolean unreserved(int c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                || c == '-' || c == '.' || c == '_' || c == '~';
    }
    private static boolean rawUriChar(int c) {
        return unreserved(c) || "!$&'()*+,;=:@/?".indexOf(c) >= 0;
    }

    private record AccessRule(Decision action, PathPattern pattern, int line, String sha256) {}
    private static final class AgentGroup {
        final Set<String> agents = new HashSet<>();
        final List<AccessRule> rules = new ArrayList<>();
        boolean accessSeen;
    }
    private static boolean concreteToken(String s) {
        if (s == null || s.isEmpty() || s.length() > 64) return false;
        for (int i=0; i<s.length(); i++) {
            char c = s.charAt(i);
            boolean alpha = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
            if (!alpha && c != '-' && c != '_' && !(i > 0 && c >= '0' && c <= '9')) return false;
        }
        return true;
    }
    private static boolean directiveName(String s) {
        if (s.isEmpty() || s.length() > 64) return false;
        for (int i=0; i<s.length(); i++) {
            char c = s.charAt(i);
            boolean alpha = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
            if (!alpha && !(i > 0 && (c == '-' || c == '_' || c >= '0' && c <= '9'))) return false;
        }
        return true;
    }
    private static String trimOws(String s) {
        int begin=0, end=s.length();
        while (begin < end && (s.charAt(begin)==' ' || s.charAt(begin)=='\t')) begin++;
        while (end > begin && (s.charAt(end-1)==' ' || s.charAt(end-1)=='\t')) end--;
        return s.substring(begin,end);
    }
    private static List<AgentGroup> parse(String text, Work work) {
        if (text.startsWith("\ufeff")) text = text.substring(1);
        for (int i=0; i<text.length(); i++) {
            char c = text.charAt(i);
            if ((c == '\ufeff' || Character.isISOControl(c)) && c != '\t' && c != '\r' && c != '\n')
                throw new Syntax();
            if ((i & 1023) == 0) work.check();
        }
        List<AgentGroup> groups = new ArrayList<>();
        AgentGroup current = null;
        int lineNo=0, rules=0, recordCount=0;
        boolean understood=false;
        for (int start=0; start < text.length(); ) {
            work.check();
            int end=start;
            while(end < text.length() && text.charAt(end)!='\r' && text.charAt(end)!='\n') {
                if (++end-start > MAX_LINE) throw new Limit();
            }
            if (++lineNo > MAX_LINES) throw new Limit();
            String line=text.substring(start,end);
            start=end+1;
            if (end < text.length() && text.charAt(end)=='\r' && start < text.length() && text.charAt(start)=='\n') start++;
            int comment=line.indexOf('#');
            if (comment >= 0) line=line.substring(0,comment);
            line=trimOws(line);
            if (line.isEmpty()) continue;
            recordCount++;
            int colon=line.indexOf(':');
            if (colon < 0) throw new Syntax();
            String name=trimOws(line.substring(0,colon));
            if (!directiveName(name)) throw new Syntax();
            name=name.toLowerCase(Locale.ROOT);
            String value=trimOws(line.substring(colon+1));
            if (name.equals("user-agent")) {
                if (!value.equals("*") && !concreteToken(value)) throw new Syntax();
                if (current == null || current.accessSeen) {
                    current = new AgentGroup();
                    groups.add(current);
                }
                current.agents.add(value.toLowerCase(Locale.ROOT));
                understood=true;
            } else if (name.equals("allow") || name.equals("disallow")) {
                if (current == null) throw new Syntax();
                understood=true;
                current.accessSeen=true;
                if (value.isEmpty()) continue;
                if (value.length() > MAX_PATTERN || ++rules > MAX_RULES) throw new Limit();
                PathPattern p=normalize(value,true);
                if (p.specificity > MAX_PATTERN) throw new Limit();
                Decision action=name.equals("allow") ? Decision.ALLOW : Decision.DISALLOW;
                // Action + normalized ASCII path pattern, including wildcard/end syntax;
                // explicit action prevents collisions between opposite declarations.
                String ruleDigest=sha((action.name()+"\n"+p.normalized).getBytes(StandardCharsets.UTF_8));
                current.rules.add(new AccessRule(action,p,lineNo,ruleDigest));
            } // ignored well-formed extension records never form/terminate a group
        }
        if (recordCount != 0 && !understood) throw new Syntax();
        return groups;
    }

    private static CellFact assessCell(PreparedCell c, List<AgentGroup> groups, Work work) {
        boolean exact=false;
        for (AgentGroup g:groups) {
            work.check();
            if (g.agents.contains(c.cell.agent())) exact=true;
        }
        String groupKey=exact ? c.cell.agent() : "*";
        AccessRule best=null;
        for (AgentGroup g:groups) {
            work.check();
            if (!g.agents.contains(groupKey)) continue;
            for (AccessRule rule:g.rules) {
                work.examine();
                if (matches(rule.pattern, c.path, work) && preferred(rule,best)) best=rule;
            }
        }
        Decision observed=best==null ? Decision.ALLOW : best.action;
        Comparison cmp=observed==c.cell.expectedDecision() ? Comparison.MATCH : Comparison.CONFLICT;
        return new CellFact(c.ordinal,c.targetSha,c.cell.purpose(),c.cell.agent(),c.cell.expectedDecision(),observed,
                best==null ? DecisionSource.DEFAULT_NO_MATCH_ALLOW : DecisionSource.MATCHED_RULE,
                best==null ? Group.NO_MATCH : exact ? Group.EXACT : Group.WILDCARD,
                best==null ? null : best.line,best==null ? null : best.pattern.specificity,
                best==null ? null : best.sha256,cmp);
    }
    private static boolean preferred(AccessRule candidate, AccessRule best) {
        if (best==null) return true;
        if (candidate.pattern.specificity != best.pattern.specificity)
            return candidate.pattern.specificity > best.pattern.specificity;
        if (candidate.action != best.action) return candidate.action==Decision.ALLOW;
        return candidate.line < best.line;
    }
    /** Greedy wildcard matcher over octet tokens, not regex/substring or exponential backtracking. */
    private static boolean matches(PathPattern pattern,int[] path,Work work) {
        int[] p=pattern.tokens;
        int i=0,j=0,lastStar=-1,mark=0;
        while(i < path.length) {
            work.step();
            if (j==p.length && !pattern.exactEnd) return true;
            if (j < p.length && p[j]==STAR) {
                lastStar=j++; mark=i;
            } else if (j < p.length && p[j]==path[i]) {
                i++; j++;
            } else if (lastStar >= 0 && mark < path.length) {
                j=lastStar+1; i=++mark;
            } else return false;
        }
        while(j < p.length && p[j]==STAR) { work.step(); j++; }
        return j==p.length;
    }

    private static Result result(Policy policy, BodyState state, List<CellFact> known) {
        List<CellFact> facts = new ArrayList<>();
        if (known==null) {
            for (PreparedCell c:policy.cells) facts.add(new CellFact(c.ordinal,c.targetSha,c.cell.purpose(),c.cell.agent(),
                    c.cell.expectedDecision(),null,null,null,null,null,null,null));
        } else facts.addAll(known);
        List<PairFact> pairs=new ArrayList<>();
        for (PreparedPair p:policy.pairs) {
            CellFact search=facts.get(p.searchOrdinal-1),train=facts.get(p.trainingOrdinal-1);
            SeparationComparison comparison=search.comparison==null || train.comparison==null ? null
                    : search.comparison==Comparison.MATCH && train.comparison==Comparison.MATCH
                    ? SeparationComparison.SEPARATION_MATCH : SeparationComparison.SEPARATION_CONFLICT;
            pairs.add(new PairFact(p.searchOrdinal,p.trainingOrdinal,comparison));
        }
        List<RuleAssessment> assessments=new ArrayList<>();
        for (Rule rule:policy.selected) {
            boolean match, conflict;
            String prefix;
            if (rule==Rule.F_01) {
                prefix="AI_SEARCH_TRAINING_SEPARATION";
                match=pairs.stream().anyMatch(p->p.comparison()==SeparationComparison.SEPARATION_MATCH);
                conflict=pairs.stream().anyMatch(p->p.comparison()==SeparationComparison.SEPARATION_CONFLICT);
            } else {
                Purpose purpose=rule==Rule.M_61 ? Purpose.SEARCH : Purpose.TRAINING;
                prefix=rule==Rule.M_61 ? "AI_SEARCH_DECLARATION" : "AI_TRAINING_DECLARATION";
                match=facts.stream().anyMatch(f->f.purpose()==purpose && f.comparison()==Comparison.MATCH);
                conflict=facts.stream().anyMatch(f->f.purpose()==purpose && f.comparison()==Comparison.CONFLICT);
            }
            List<String> reasons=new ArrayList<>(2);
            if (conflict) reasons.add(prefix+"_CONFLICT_CANDIDATE");
            if (match) reasons.add(prefix+"_MATCH");
            boolean partial=!reasons.isEmpty();
            if (!partial) reasons.add(state==null || state==BodyState.READY_200_UTF8_TEXT ? "SOURCE_UNAVAILABLE" : state.name());
            assessments.add(new RuleAssessment(rule,partial ? Verdict.PARTIAL : Verdict.NO_DATA,false,reasons));
        }
        return new Result(state,facts,pairs,assessments);
    }
    private static boolean identity(List<String> values) {
        return values.isEmpty() || values.size()==1 && trimOws(values.getFirst()).equalsIgnoreCase("identity");
    }
    private static boolean textPlain(List<String> values) {
        if (values.size()!=1) return false;
        String s=values.getFirst();
        int semicolon=s.indexOf(';');
        if (semicolon<0) return trimOws(s).equalsIgnoreCase("text/plain");
        if (!trimOws(s.substring(0,semicolon)).equalsIgnoreCase("text/plain")) return false;
        String param=trimOws(s.substring(semicolon+1));
        int equal=param.indexOf('=');
        if (equal<0 || !trimOws(param.substring(0,equal)).equalsIgnoreCase("charset")) return false;
        String value=trimOws(param.substring(equal+1));
        return value.equalsIgnoreCase("utf-8") || value.equalsIgnoreCase("\"utf-8\"");
    }
    private static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 unavailable",ex); }
    }
    private static final class Work {
        final BooleanSupplier stop;
        int exams, steps;
        Work(BooleanSupplier stop) { this.stop=stop; }
        void check() { if (stop.getAsBoolean()) throw new Limit(); }
        void examine() { if (++exams>MAX_EXAMINATIONS) throw new Limit(); check(); }
        void step() { if (++steps>MAX_STEPS) throw new Limit(); if ((steps&255)==0) check(); }
    }
    private static final class Limit extends RuntimeException {
        Limit() { super(null,null,false,false); }
    }
    private static final class Syntax extends RuntimeException {
        Syntax() { super(null,null,false,false); }
    }
}
