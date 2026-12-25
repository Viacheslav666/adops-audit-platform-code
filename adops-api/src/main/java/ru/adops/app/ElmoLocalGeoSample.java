package ru.adops.app;

import ru.adops.app.connector.elmo.ElmoConnector;
import ru.adops.app.connector.elmo.ElmoConnector.*;
import ru.adops.domain.scope.ScopeValidator;
import java.time.*;
import java.util.*;
import java.security.*;
import java.nio.charset.StandardCharsets;

/** Offline aggregation of explicitly selected, immutable V016 observations. No provider or raw-text I/O. */
final class ElmoLocalGeoSample {
    static final String REVISION="elmo-local-observed-sample-v1";
    static final int MAX_SELECTED=120, MAX_CELLS=8, MAX_EXPECTED_PER_CELL=60;
    private static final Set<String> MODELS=Set.of("chatgpt","claude","google-ai-mode","google-ai-overview","gemini","copilot","bing-ai-mode","perplexity","grok","mistral","deepseek","kimi","qwen","glm","meta");
    private static final Set<String> PROVIDERS=Set.of("searchapi","olostep","brightdata","oxylabs","cloro","openai-api","anthropic-api","mistral-api","gemini-api","zai-api","dataforseo","openrouter");
    private static final Set<String> COUNTRIES=Set.of(Locale.getISOCountries());
    private static final Set<String> LANGUAGES=Set.of(Locale.getISOLanguages());
    private static final Comparator<CellKey> CELL_ORDER=Comparator.comparing(CellKey::model).thenComparing(CellKey::provider)
        .thenComparing(CellKey::country,Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(CellKey::webSearchEnabled);
    private static final Comparator<UUID> UUID_ORDER=Comparator.comparing(UUID::toString);
    enum SourceTrust { STORED_GEO_SAMPLE_ONLY }
    enum DeclarationTrust { OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED }
    enum Verdict { PARTIAL, NO_DATA }
    enum Reason { REPEATED_OBSERVED_LABEL_SAMPLE, NO_REPEATED_KNOWN_CELL }
    private static void require(boolean valid){if(!valid)throw new IllegalArgumentException("Invalid stored GEO sample");}
    private static boolean sha(String s){return s!=null&&s.matches("[0-9a-f]{64}");}
    private static boolean optionalSha(String s){return s==null||sha(s);}
    private static boolean id(String s){return s!=null&&s.matches("[A-Za-z0-9_-]{1,128}");}
    private static String hash(String s){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}
        catch(GeneralSecurityException e){throw new IllegalStateException("SHA-256 unavailable");}
    }
    /** Current catalog gate is supplied by caller, not asserted by source receipt. */
    record Binding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,
                   UUID connectorId,String bindingRevision,String providerOrganizationId,String providerBrandId,
                   UUID providerPromptId,String expectedDomain){
        Binding{
            require(workspaceId!=null&&projectId!=null&&configVersionId!=null&&connectorId!=null&&providerPromptId!=null
                &&"2026-12-23-v1".equals(catalogVersionId)&&sha(bindingRevision)
                &&id(providerOrganizationId)&&id(providerBrandId)&&expectedDomain!=null
                &&ScopeValidator.canonicalClaimHost(expectedDomain).equals(expectedDomain));
        }
        @Override public String toString(){return "Binding[redacted]";}
    }
    record Declarations(UUID expectedPromptId,String declaredPromptTextSha256,String declaredLanguage,
                        String declaredBrandDictionarySha256){
        Declarations{
            require(expectedPromptId!=null&&optionalSha(declaredPromptTextSha256)&&optionalSha(declaredBrandDictionarySha256)
                &&(declaredLanguage==null||LANGUAGES.contains(declaredLanguage)&&declaredLanguage.matches("[a-z]{2}")));
        }
        public DeclarationTrust trust(){return DeclarationTrust.OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED;}
    }
    record CellKey(String model,String provider,String country,boolean webSearchEnabled){
        CellKey{require(model!=null&&MODELS.contains(model)&&provider!=null&&PROVIDERS.contains(provider)
            &&(country==null||COUNTRIES.contains(country)));}
    }
    record CellPlan(CellKey key,int expectedCount,List<UUID> selectedImportIds){
        CellPlan{
            require(key!=null&&expectedCount>=1&&expectedCount<=MAX_EXPECTED_PER_CELL&&selectedImportIds!=null
                &&selectedImportIds.size()<=expectedCount);
            TreeSet<UUID> ids=new TreeSet<>(UUID_ORDER);
            for(UUID id:selectedImportIds)require(id!=null&&ids.add(id));
            selectedImportIds=List.copyOf(ids);
        }
    }
    record Plan(Binding binding,Instant windowStart,Instant windowEnd,Instant plannedAt,Declarations declarations,List<CellPlan> cells){
        Plan{
            require(binding!=null&&windowStart!=null&&windowEnd!=null&&plannedAt!=null&&windowEnd.isAfter(windowStart)
                &&!windowEnd.isAfter(plannedAt)&&Duration.between(windowStart,windowEnd).compareTo(Duration.ofDays(90))<=0
                &&declarations!=null&&binding.providerPromptId().equals(declarations.expectedPromptId())
                &&cells!=null&&!cells.isEmpty()&&cells.size()<=MAX_CELLS);
            Map<CellKey,CellPlan> sorted=new TreeMap<>(CELL_ORDER);
            Set<UUID> selected=new HashSet<>();int expected=0;
            for(CellPlan cell:cells){
                require(cell!=null&&sorted.put(cell.key(),cell)==null);
                expected+=cell.expectedCount();
                for(UUID source:cell.selectedImportIds())require(selected.add(source));
            }
            require(expected<=MAX_SELECTED&&!selected.isEmpty()&&selected.size()<=MAX_SELECTED);
            cells=List.copyOf(sorted.values());
        }
    }
    /** Only repository-produced completed rows; SQL must validate digest against immutable retained V016 receipt.
     * The pure helper checks binding/shape but cannot attest DB origin, role, or stored receipt hash. */
    record StoredSource(UUID importId,UUID configVersionId,String bindingRevision,String expectedDomain,
                       String status,String normalizedSha256,Instant recordedAt,UUID providerRunId,Receipt receipt){
        StoredSource{
            require(importId!=null&&configVersionId!=null&&sha(bindingRevision)&&expectedDomain!=null
                &&"COMPLETED".equals(status)&&sha(normalizedSha256)&&recordedAt!=null&&providerRunId!=null&&receipt!=null);
        }
        @Override public String toString(){return "StoredSource[redacted]";}
    }
    /** Exact n/d, consumer may display rounded percent with counts. No inferred population. */
    record Ratio(int numerator,int denominator){
        Ratio{require(denominator>0&&numerator>=0&&numerator<=denominator);}
    }
    record Selected(UUID importId,String normalizedSha256,UUID providerRunId,Instant observedAt,Instant fetchedAt,
                    AnswerState answerState,boolean eligible,Boolean reportedBrandMentioned,Boolean withOwnDomainCitation){
        Selected{
            require(importId!=null&&sha(normalizedSha256)&&providerRunId!=null&&observedAt!=null&&fetchedAt!=null&&answerState!=null);
            require(eligible?reportedBrandMentioned!=null&&withOwnDomainCitation!=null:reportedBrandMentioned==null&&withOwnDomainCitation==null);
        }
    }
    record CellResult(CellKey key,int expectedCount,int selectedCount,int eligibleCount,int noExtractedTextCount,
                      int unselectedExpectedCount,int reportedBrandMentions,int withOwnDomainCitation,
                      Ratio selectionCoverage,Ratio observedMentionRate,Ratio observedOwnDomainCitationRate,
                      List<Selected> selected){
        CellResult{selected=List.copyOf(selected);}
        public boolean populationCoverageKnown(){return false;}
    }
    record Metric(String ruleId,Verdict verdict,Reason reason,List<CellKey> qualifyingCells,
                  List<UUID> eligibleSourceImportIds,boolean complete){
        Metric{qualifyingCells=List.copyOf(qualifyingCells);eligibleSourceImportIds=List.copyOf(eligibleSourceImportIds);}
    }
    record ResultBinding(UUID workspaceId,UUID projectId,UUID configVersionId,String catalogVersionId,
                         UUID connectorId,String bindingRevision,String providerOrganizationId,String providerBrandId,
                         UUID providerPromptId,String expectedDomainSha256){}
    record Result(String normalizerRevision,SourceTrust sourceTrust,ResultBinding binding,Instant windowStart,Instant windowEnd,
                  Instant plannedAt,Declarations declarations,DeclarationTrust declarationTrust,List<CellResult> cells,Metric metric,
                  boolean authorizesMetricPass,boolean sampleCoverageKnown,boolean historicalBrandDomainVerified,
                  boolean historicalPromptVersionVerified,boolean historicalLanguageVerified,boolean modelVersionVerified){
        Result{cells=List.copyOf(cells);}
    }
    static Result evaluate(Plan plan,List<StoredSource> supplied){
        require(plan!=null&&supplied!=null&&supplied.size()<=MAX_SELECTED);
        Map<UUID,StoredSource> byId=new HashMap<>();
        for(StoredSource source:supplied)require(source!=null&&byId.put(source.importId(),source)==null);
        List<CellResult> results=new ArrayList<>();List<CellKey> qualifying=new ArrayList<>();List<UUID> eligibleRefs=new ArrayList<>();
        Set<UUID> providerRuns=new HashSet<>();
        for(CellPlan cell:plan.cells()){
            int eligible=0,mentions=0,cited=0;
            List<Selected> refs=new ArrayList<>();
            for(UUID id:cell.selectedImportIds()){
                StoredSource source=byId.remove(id);require(source!=null);
                Selected ref=selected(plan,cell.key(),source);
                require(providerRuns.add(ref.providerRunId()));
                refs.add(ref);
                if(ref.eligible()){eligible++;if(ref.reportedBrandMentioned())mentions++;if(ref.withOwnDomainCitation())cited++;}
            }
            if(cell.key().country()!=null&&eligible>=2){
                qualifying.add(cell.key());
                for(Selected ref:refs)if(ref.eligible())eligibleRefs.add(ref.importId());
            }
            int selected=refs.size();
            results.add(new CellResult(cell.key(),cell.expectedCount(),selected,eligible,selected-eligible,cell.expectedCount()-selected,
                mentions,cited,new Ratio(selected,cell.expectedCount()),eligible==0||cell.key().country()==null?null:new Ratio(mentions,eligible),
                eligible==0||cell.key().country()==null?null:new Ratio(cited,eligible),refs));
        }
        require(byId.isEmpty());
        Metric metric=new Metric("M-V1",qualifying.isEmpty()?Verdict.NO_DATA:Verdict.PARTIAL,
            qualifying.isEmpty()?Reason.NO_REPEATED_KNOWN_CELL:Reason.REPEATED_OBSERVED_LABEL_SAMPLE,qualifying,eligibleRefs,false);
        Binding b=plan.binding();
        ResultBinding redacted=new ResultBinding(b.workspaceId(),b.projectId(),b.configVersionId(),b.catalogVersionId(),b.connectorId(),b.bindingRevision(),
            b.providerOrganizationId(),b.providerBrandId(),b.providerPromptId(),hash(b.expectedDomain()));
        return new Result(REVISION,SourceTrust.STORED_GEO_SAMPLE_ONLY,redacted,plan.windowStart(),plan.windowEnd(),plan.plannedAt(),
            plan.declarations(),DeclarationTrust.OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED,results,metric,false,false,false,false,false,false);
    }
    private static Selected selected(Plan plan,CellKey cell,StoredSource source){
        Binding b=plan.binding();Receipt r=source.receipt();Observation o=r.observation();
        require(source.configVersionId().equals(b.configVersionId())&&source.bindingRevision().equals(b.bindingRevision())
            &&source.expectedDomain().equals(b.expectedDomain())&&!source.recordedAt().isAfter(plan.plannedAt())
            &&b.workspaceId().equals(r.workspaceId())&&b.projectId().equals(r.projectId())&&b.connectorId().equals(r.connectorId())
            &&source.importId().equals(r.runId())&&ElmoConnector.VERSION.equals(r.sourceVersion())&&ElmoConnector.REVISION.equals(r.revision())
            &&b.providerOrganizationId().equals(r.providerOrganizationId())&&b.providerBrandId().equals(r.providerBrandId())
            &&b.providerPromptId().equals(r.providerPromptId())&&!r.authorizesMetricPass()&&o!=null&&source.providerRunId().equals(o.providerRunId())
            &&o.observedAt()!=null&&!o.observedAt().isBefore(plan.windowStart())&&o.observedAt().isBefore(plan.windowEnd())
            &&cell.model().equals(o.model())&&cell.provider().equals(o.provider())&&Objects.equals(cell.country(),o.country())
            &&cell.webSearchEnabled()==o.webSearchEnabled()&&hash(cell.model()).equals(o.modelSha256())&&hash(cell.provider()).equals(o.providerSha256())
            &&!o.sampleCoverageKnown()&&!o.historicalBrandDomainVerified()&&o.language()==null);
        require(r.sources()!=null&&r.sources().size()==4);
        Instant prior=null,fetch=null;long bytes=0;
        for(int i=0;i<4;i++){
            SourceEvidence row=r.sources().get(i);
            require(row!=null&&row.endpoint()==Endpoint.values()[i]&&sha(row.requestSha256())&&sha(row.rawResponseSha256())
                &&row.rawResponseBytes()>0&&row.rawResponseBytes()<=ElmoConnector.MAX_BYTES&&row.fetchedAt()!=null
                &&(prior==null||!row.fetchedAt().isBefore(prior))&&!row.fetchedAt().isAfter(source.recordedAt()));
            prior=row.fetchedAt();bytes+=row.rawResponseBytes();
            if(row.endpoint()==Endpoint.RUN)fetch=row.fetchedAt();
        }
        require(bytes<=ElmoConnector.MAX_TOTAL_BYTES&&fetch!=null&&!o.observedAt().isAfter(fetch)
            &&o.ageSeconds()>=0&&Math.abs(Duration.between(o.observedAt(),fetch).getSeconds()-o.ageSeconds())<=1);
        require(o.answerState()!=null);
        boolean eligible=false;
        if(o.answerState()==AnswerState.TEXT_RETAINED){
            require(sha(o.answerSha256())&&o.answerChars()!=null&&o.answerChars()>=0&&o.answerChars()<=524288);
            eligible=o.answerChars()>0;
            if(o.answerChars()==0)require(hash("").equals(o.answerSha256()));
        }else require(o.answerSha256()==null&&o.answerChars()==null);
        require(o.citations()!=null&&o.citations().size()<=ElmoConnector.MAX_CITATIONS);
        boolean own=false;int priorCitation=-1;
        for(Citation c:o.citations()){
            require(c!=null&&sha(c.urlSha256())&&sha(c.domainSha256())&&c.citationIndex()>=priorCitation
                &&c.citationIndex()>=0&&c.citationIndex()<=1_000_000);
            priorCitation=c.citationIndex();if(c.sameDomain())own=true;
        }
        return new Selected(source.importId(),source.normalizedSha256(),o.providerRunId(),o.observedAt(),fetch,
            o.answerState(),eligible,eligible?o.brandMentioned():null,eligible?own:null);
    }
}
