-- V046 / S6p: retained masked SERP feature witnesses, no acquisition or source-table changes.
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_graph_policies_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_graph_policies_check CHECK(jsonb_typeof(graph_policies)='array' AND jsonb_array_length(graph_policies)<=CASE WHEN evaluator_revision IN ('stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN 5 ELSE 3 END);
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_evaluator_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_evaluator_revision_check CHECK(evaluator_revision IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') AND (evaluator_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') OR graph_policies='[]'::jsonb));
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_joint_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_joint_revision_check CHECK((evaluator_revision='stored-import-evaluator-v7' OR (evaluator_revision IN ('stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') AND rule_ids ?| ARRAY['N-05','F-08']))=(joint_policies IS NOT NULL));
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6l_elmo_policy_revision;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6l_elmo_policy_revision CHECK((evaluator_revision='stored-import-evaluator-v10' OR (evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') AND rule_ids ? 'F-17'))=(elmo_leader_policy IS NOT NULL));
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6p_v14_required_rule CHECK(evaluator_revision<>'stored-import-evaluator-v14' OR rule_ids ?| ARRAY['N-44','N-45','N-46']);
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_source_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_source_check CHECK(source IN ('CRAWLSEO','CANONRY','OPENSEO','ELMO','GSC_PAGE_CSV','GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV','CANONRY_GRAPH','GSC_QUERY_PAGE_DAY_CSV','LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV','BROWSER_COMPARISON_REPORT','SERP_ADVANCED_OWNER'));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_kind_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_kind_check CHECK(kind IN ('PAGE','ISSUE','SUMMARY','CRAWL','OBSERVATION','QUERY','LANDING','EDGE','QUERY_PAGE_DAY','LIGHTHOUSE_RESOURCE','LIGHTHOUSE_AUDIT','GA4_AI_REFERRAL_ROW','BROWSER_PROFILE','SERP_ROW') AND (kind<>'EDGE' OR source='CANONRY_GRAPH') AND ((kind='QUERY_PAGE_DAY')=(source='GSC_QUERY_PAGE_DAY_CSV')) AND (source<>'GSC_QUERY_PAGE_DAY_CSV' OR ordinal IS NOT NULL) AND ((kind IN ('LIGHTHOUSE_RESOURCE','LIGHTHOUSE_AUDIT'))=(source='LIGHTHOUSE_REPORT')) AND (source<>'LIGHTHOUSE_REPORT' OR ordinal IS NOT NULL) AND ((kind='GA4_AI_REFERRAL_ROW')=(source='GA4_AI_REFERRAL_CSV')) AND (source<>'GA4_AI_REFERRAL_CSV' OR ordinal IS NOT NULL) AND ((kind='BROWSER_PROFILE')=(source='BROWSER_COMPARISON_REPORT')) AND (source<>'BROWSER_COMPARISON_REPORT' OR ordinal IS NOT NULL) AND ((kind='SERP_ROW')=(source='SERP_ADVANCED_OWNER')) AND (source<>'SERP_ADVANCED_OWNER' OR ordinal IS NOT NULL));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_ordinal_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_ordinal_check CHECK(ordinal BETWEEN 1 AND CASE WHEN kind='SERP_ROW' THEN 50000 WHEN kind='BROWSER_PROFILE' THEN 200 WHEN kind='LIGHTHOUSE_RESOURCE' THEN 1500 WHEN kind='LIGHTHOUSE_AUDIT' THEN 3 WHEN kind='GA4_AI_REFERRAL_ROW' THEN 1000 WHEN (source,kind) IN (('GSC_PAGE_CSV','PAGE'),('GSC_QUERY_CSV','QUERY'),('GA4_LANDING_CURRENT_CSV','LANDING'),('GA4_LANDING_BASELINE_CSV','LANDING'),('CANONRY_GRAPH','EDGE'),('GSC_QUERY_PAGE_DAY_CSV','QUERY_PAGE_DAY')) THEN 1000 ELSE 500 END);
ALTER TABLE s6_stored_rule_result ADD COLUMN serp_witness_groups jsonb;
ALTER TABLE s6_stored_rule_result ADD CONSTRAINT s6p_groups_shape CHECK(serp_witness_groups IS NULL OR (rule_id IN ('N-44','N-45','N-46') AND jsonb_typeof(serp_witness_groups)='array' AND jsonb_array_length(serp_witness_groups)<=100));
ALTER TABLE s6_stored_rule_result DROP CONSTRAINT s6_stored_rule_result_matched_evidence_count_check;
ALTER TABLE s6_stored_rule_result ADD CONSTRAINT s6_stored_rule_result_matched_evidence_count_check CHECK(matched_evidence_count BETWEEN 0 AND CASE WHEN serp_witness_groups IS NOT NULL AND rule_id IN ('N-44','N-45','N-46') THEN 50000 ELSE 2500 END);
ALTER TABLE s6_stored_rule_result DROP CONSTRAINT s6_stored_rule_result_omitted_evidence_count_check;
ALTER TABLE s6_stored_rule_result ADD CONSTRAINT s6_stored_rule_result_omitted_evidence_count_check CHECK(omitted_evidence_count BETWEEN 0 AND CASE WHEN serp_witness_groups IS NOT NULL AND rule_id IN ('N-44','N-45','N-46') THEN 50000 ELSE 2500 END);

CREATE FUNCTION s6p_rule(rid text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT rid IN ('N-44','N-45','N-46') $$;
CREATE FUNCTION s6p_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision='stored-import-evaluator-v14' THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(rules) WITH ORDINALITY t(j,ord) WHERE NOT s6p_rule(j#>>'{}')) ELSE rules END
$$;
CREATE FUNCTION s6p_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision='stored-import-evaluator-v14' THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(sources) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'SERP_ADVANCED_OWNER') ELSE sources END
$$;
CREATE FUNCTION s6p_outer_revision(revision text,rules jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision<>'stored-import-evaluator-v14' THEN revision
 WHEN rules ?| ARRAY['M-76','F-12','N-43'] THEN 'stored-import-evaluator-v13'
 WHEN rules ? 'M-23' THEN 'stored-import-evaluator-v12'
 WHEN rules ?| ARRAY['M-18','M-19','M-25'] THEN 'stored-import-evaluator-v11' ELSE 'stored-import-evaluator-v14' END
$$;
CREATE FUNCTION s6p_browser_revision(revision text,rules jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT s6o_browser_revision(s6p_outer_revision(revision,rules),s6p_residual_rules(revision,rules))
$$;
CREATE FUNCTION s6p_legacy_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT s6o_legacy_rules(s6p_outer_revision(revision,rules),s6p_residual_rules(revision,rules))
$$;
CREATE FUNCTION s6p_legacy_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT s6m_residual_sources(s6p_residual_sources(revision,sources))
$$;
-- Frozen config origin validation is the exact V045/V041 helper; independent host digest never exposes the host.
CREATE FUNCTION s6p_declared_project_host_sha(ws uuid,p uuid,cfg uuid) RETURNS text LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE raw text;authority text;host text;origin_sha text;
BEGIN
 origin_sha:=s3o_serp_advanced_origin_sha(ws,p,cfg);IF origin_sha IS NULL THEN RETURN NULL;END IF;
 SELECT payload->>'siteUrl' INTO raw FROM s1_config WHERE (workspace_id,project_id,id)=(ws,p,cfg);
 authority:=substring(raw FROM '(?i)^https://([^/]+)');host:=lower(regexp_replace(authority,':443$','') COLLATE "C");
 IF host IS NULL OR encode(sha256(convert_to('https://'||host,'UTF8')),'hex') IS DISTINCT FROM origin_sha THEN RETURN NULL;END IF;
 RETURN encode(sha256(convert_to(host,'UTF8')),'hex');
END $$;
CREATE FUNCTION s6p_serp_advanced_source_data(ws uuid,p uuid,cfg uuid,cat text,i uuid,plan_at timestamptz,max_age int,strict_current boolean) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE im s3o_serp_advanced_import%ROWTYPE;pr s3o_serp_advanced_preview%ROWTYPE;r jsonb;observed timestamptz;fresh text;meta jsonb;host_sha text;
BEGIN
 IF strict_current IS NULL OR plan_at IS NULL OR NOT isfinite(plan_at) OR max_age IS NULL OR max_age NOT BETWEEN 1 AND 90 THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 SELECT * INTO im FROM s3o_serp_advanced_import WHERE (workspace_id,project_id,id,config_version_id,catalog_version)=(ws,p,i,cfg,cat) AND status='COMMITTED';
 IF NOT FOUND OR (strict_current AND NOT EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(ws,p,cfg))) THEN RAISE EXCEPTION USING ERRCODE='P0002',MESSAGE='SOURCE_IMPORT_UNAVAILABLE';END IF;
 BEGIN
  SELECT * INTO pr FROM s3o_serp_advanced_preview WHERE (workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by)=(ws,p,im.preview_id,cfg,cat,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by);
  IF NOT FOUND OR cat<>'2026-12-23-v1' OR s3o_serp_advanced_import_proof(pr,im) IS NOT TRUE OR im.created_at>plan_at THEN RAISE EXCEPTION 'S6p original immutable SERP proof';END IF;
  r:=pr.receipt;observed:=s3o_serp_advanced_observed_time(r,'observedAt');host_sha:=s6p_declared_project_host_sha(ws,p,cfg);
  IF host_sha IS NULL OR host_sha='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855' OR observed>pr.created_at OR observed>plan_at OR s3n_browser_comparison_time(r,'parsedAt')>pr.created_at THEN RAISE EXCEPTION 'S6p immutable time/scope';END IF;
  fresh:=CASE WHEN observed<plan_at-make_interval(secs=>least(max_age,30)*86400) THEN 'STALE' ELSE 'FRESH' END;
  meta:=jsonb_build_object('source','SERP_ADVANCED_OWNER','importId',i,'configVersionId',cfg,'sourceVersion',r->'sourceVersion','normalizerRevision',r->'normalizerRevision','bindingRevision',r->'bindingRevision','normalizedSha256',r->'normalizedSha256','importedAt',s3m_ai_referral_time(im.created_at),'observationAt',s3m_ai_referral_time(observed),'ageBasis','OWNER_DECLARED_SERP_OBSERVATION','freshness',fresh,'sourceTrust',r->'sourceTrust','declaredProjectHostSha256',host_sha,'receipt',r-'items');
  RETURN jsonb_build_object('source',meta,'receipt',r,'proof',jsonb_build_object('previewId',pr.id,'previewCreatedAt',s3m_ai_referral_time(pr.created_at),'previewExpiresAt',s3m_ai_referral_time(pr.expires_at),'previewHash',pr.preview_hash,'importCreatedAt',s3m_ai_referral_time(im.created_at),'requestSha256',im.request_sha256));
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END;
END $$;
-- Index every actual retained row, not just witnesses. Caller has authoritative full receipt proof.
CREATE FUNCTION s6p_serp_rows(receipt jsonb) RETURNS TABLE(flat_ordinal int,serp_row jsonb) LANGUAGE sql IMMUTABLE STRICT AS $$
 WITH items AS MATERIALIZED(SELECT j AS item,(j->>'itemOrdinal')::int AS item_n,j->>'type' AS typ,j->'details' AS d FROM jsonb_array_elements(receipt->'items') j),
 rows AS (
  SELECT item_n,0 AS major,0 AS el_n,0 AS ch_n,
   jsonb_build_object('rowKind','BLOCK','itemOrdinal',item_n,'block',jsonb_build_object('type',item->'type','rankGroup',item->'rankGroup','rankAbsolute',item->'rankAbsolute','page',item->'page','position',item->'position','url',item->'url','detailsSummary',
    CASE typ WHEN 'PEOPLE_ALSO_ASK' THEN jsonb_build_object('questionsState',d->'questionsState','retainedQuestions',jsonb_array_length(d->'questions'),'otherChildCount',d->'otherChildCount')
     WHEN 'AI_OVERVIEW' THEN jsonb_build_object('asynchronous',d->'asynchronous','markdownState',d->'markdownState','elementsState',d->'elementsState','retainedElements',jsonb_array_length(d->'elements'),'otherElementCount',d->'otherElementCount','referencesState',d->'referencesState','retainedTopReferences',jsonb_array_length(d->'references'),'otherReferenceCount',d->'otherReferenceCount') ELSE NULL END)) AS body
  FROM items
  UNION ALL
  SELECT item_n,1,0,(q->>'questionOrdinal')::int,jsonb_build_object('rowKind','QUESTION','itemOrdinal',item_n,'question',q)
  FROM items CROSS JOIN LATERAL jsonb_array_elements(CASE typ WHEN 'PEOPLE_ALSO_ASK' THEN d->'questions' ELSE '[]'::jsonb END) q
  UNION ALL
  SELECT item_n,1,0,(ref->>'referenceOrdinal')::int,jsonb_build_object('rowKind','REFERENCE','itemOrdinal',item_n,'referenceLocation','TOP_LEVEL','elementOrdinal',NULL,'elementTextState',NULL,'reference',ref)
  FROM items CROSS JOIN LATERAL jsonb_array_elements(CASE typ WHEN 'AI_OVERVIEW' THEN d->'references' ELSE '[]'::jsonb END) ref
  UNION ALL
  SELECT item_n,2,(el->>'elementOrdinal')::int,(ref->>'referenceOrdinal')::int,jsonb_build_object('rowKind','REFERENCE','itemOrdinal',item_n,'referenceLocation','DIRECT_ELEMENT','elementOrdinal',el->'elementOrdinal','elementTextState',el->'textState','reference',ref)
  FROM items CROSS JOIN LATERAL jsonb_array_elements(CASE typ WHEN 'AI_OVERVIEW' THEN d->'elements' ELSE '[]'::jsonb END) el
  CROSS JOIN LATERAL jsonb_array_elements(el->'references') ref
 ), numbered AS (SELECT row_number() OVER(ORDER BY item_n,major,el_n,ch_n)::int AS n,body FROM rows)
 SELECT n,body||jsonb_build_object('flatOrdinal',n) FROM numbered ORDER BY n
$$;
CREATE FUNCTION s6p_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;q jsonb;host_sha text;missing text[];reason text;grp jsonb:='[]';refs jsonb:='[]';matched int:=0;retained int:=0;row_n int:=0;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision<>'stored-import-evaluator-v14' OR s6p_rule(rid) IS NOT TRUE OR NOT p.rule_ids ? rid THEN RAISE EXCEPTION 'S6p authoritative plan binding';END IF;
 missing:=CASE rid WHEN 'N-44' THEN ARRAY['REPRESENTATIVE_SERP_COVERAGE','VERIFIED_OWNER_VISIBILITY','VERIFIED_QUERY_MARKET_CONTEXT','VERIFIED_SERP_SOURCE_IDENTITY']
 WHEN 'N-45' THEN ARRAY['EDITORIAL_REVIEW','REPRESENTATIVE_SERP_COVERAGE','VERIFIED_QUERY_MARKET_CONTEXT','VERIFIED_QUESTION_AND_ANSWER_CONTENT']
 ELSE ARRAY['REPRESENTATIVE_SERP_COVERAGE','VERIFIED_AI_OVERVIEW_CONTENT','VERIFIED_OWNER_VISIBILITY','VERIFIED_QUERY_MARKET_CONTEXT','VERIFIED_REFERENCE_ATTRIBUTION'] END;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER';
 IF src IS NOT NULL THEN
  data:=s6p_serp_advanced_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  q:=data->'receipt';host_sha:=src->>'declaredProjectHostSha256';
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN reason:='SERP_SOURCE_MISSING_OR_STALE';missing:=array_append(missing,'FRESH_COMPATIBLE_SERP_REPORT');
 ELSE
  WITH idx AS MATERIALIZED (SELECT flat_ordinal AS ord,serp_row AS j,(serp_row->>'itemOrdinal')::int AS item_n FROM s6p_serp_rows(q)),
  blocks AS MATERIALIZED (SELECT ord,j,item_n FROM idx WHERE j->>'rowKind'='BLOCK'),
  groups_all AS (
   SELECT b.ord AS parent,NULL::int AS child,jsonb_build_object('kind','SERP_FEATURED_SNIPPET_SOURCE','itemOrdinal',b.item_n,'blockEvidenceOrdinal',b.ord,'observedAt',q->'observedAt','declaredProjectHostHashMatch',b.j#>>'{block,url,hostSha256}'=host_sha) AS g
   FROM blocks b WHERE rid='N-44' AND b.j#>>'{block,type}'='FEATURED_SNIPPET' AND b.j#>>'{block,url,state}'='USABLE'
   UNION ALL
   SELECT b.ord,c.ord,jsonb_build_object('kind','SERP_PAA_QUESTION','itemOrdinal',b.item_n,'questionOrdinal',c.j#>'{question,questionOrdinal}','blockEvidenceOrdinal',b.ord,'questionEvidenceOrdinal',c.ord,'observedAt',q->'observedAt','retainedAnswerCount',jsonb_array_length(c.j#>'{question,answers}'),'usableAnswerCount',a.usable,'declaredProjectHostMatchedAnswerCount',a.matched)
   FROM blocks b JOIN idx c ON c.item_n=b.item_n AND c.j->>'rowKind'='QUESTION'
   CROSS JOIN LATERAL (SELECT count(*) FILTER(WHERE x#>>'{url,state}'='USABLE')::int AS usable,count(*) FILTER(WHERE x#>>'{url,state}'='USABLE' AND x#>>'{url,hostSha256}'=host_sha)::int AS matched FROM jsonb_array_elements(c.j#>'{question,answers}') x) a
   WHERE rid='N-45' AND b.j#>>'{block,type}'='PEOPLE_ALSO_ASK'
   UNION ALL
   SELECT b.ord,c.ord,jsonb_build_object('kind','SERP_AI_OVERVIEW_REFERENCE','itemOrdinal',b.item_n,'referenceLocation',c.j->'referenceLocation','elementOrdinal',c.j->'elementOrdinal','referenceOrdinal',c.j#>'{reference,referenceOrdinal}','blockEvidenceOrdinal',b.ord,'referenceEvidenceOrdinal',c.ord,'observedAt',q->'observedAt','declaredProjectHostHashMatch',c.j#>>'{reference,url,hostSha256}'=host_sha)
   FROM blocks b JOIN idx c ON c.item_n=b.item_n AND c.j->>'rowKind'='REFERENCE'
   WHERE rid='N-46' AND b.j#>>'{block,type}'='AI_OVERVIEW' AND c.j#>>'{reference,url,state}'='USABLE'
  ), ordered AS MATERIALIZED (
   SELECT parent,child,g,CASE WHEN rid='N-44' THEN row_number() OVER(ORDER BY parent,child) ELSE row_number() OVER(ORDER BY parent,child)+dense_rank() OVER(ORDER BY parent) END AS used
   FROM groups_all
  ), retained_groups AS MATERIALIZED (SELECT parent,child,g FROM ordered WHERE used<=100),
  all_refs AS (SELECT parent AS ord FROM ordered UNION SELECT child FROM ordered WHERE child IS NOT NULL),
  kept_refs AS (SELECT parent AS ord FROM retained_groups UNION SELECT child FROM retained_groups WHERE child IS NOT NULL)
  SELECT (SELECT count(*)::int FROM idx),(SELECT count(*)::int FROM all_refs),(SELECT count(*)::int FROM kept_refs),
   (SELECT coalesce(jsonb_agg(g ORDER BY parent,child),'[]'::jsonb) FROM retained_groups),
   (SELECT coalesce(jsonb_agg(jsonb_build_object('source','SERP_ADVANCED_OWNER','importId',src->>'importId','kind','SERP_ROW','ordinal',ord) ORDER BY ord),'[]'::jsonb) FROM kept_refs)
   INTO row_n,matched,retained,grp,refs;
  IF row_n>50000 OR matched>row_n OR retained>100 OR retained>matched OR jsonb_array_length(grp)>100 THEN RAISE EXCEPTION 'S6p impossible row/group bounds';END IF;
  IF matched=0 THEN reason:='NO_ELIGIBLE_RETAINED_SERP_FEATURE';missing:=array_append(missing,CASE rid WHEN 'N-44' THEN 'RETAINED_FEATURED_SNIPPET_SOURCE' WHEN 'N-45' THEN 'RETAINED_PAA_QUESTION' ELSE 'RETAINED_AI_OVERVIEW_REFERENCE' END);
  ELSE reason:=CASE rid WHEN 'N-44' THEN 'SERP_RETAINED_FEATURED_SNIPPET_WITH_SOURCE' WHEN 'N-45' THEN 'SERP_RETAINED_PEOPLE_ALSO_ASK_QUESTION' ELSE 'SERP_RETAINED_AI_OVERVIEW_REFERENCE' END;END IF;
 END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN matched=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',matched,'omitted',matched-retained,'refs',refs,'serpWitnessGroups',grp);
END $$;
CREATE FUNCTION s6p_resolve_groups(p s6_stored_plan,run_id uuid,expected jsonb) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE result jsonb:='[]';g jsonb;src jsonb;k text;e uuid;ordinal_n int;public_key text;run_ref uuid:=run_id;fields text[];
BEGIN
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER';
 FOR g IN SELECT j.value FROM jsonb_array_elements(expected->'serpWitnessGroups') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  fields:=CASE g->>'kind' WHEN 'SERP_FEATURED_SNIPPET_SOURCE' THEN ARRAY['blockEvidenceOrdinal'] WHEN 'SERP_PAA_QUESTION' THEN ARRAY['blockEvidenceOrdinal','questionEvidenceOrdinal'] WHEN 'SERP_AI_OVERVIEW_REFERENCE' THEN ARRAY['blockEvidenceOrdinal','referenceEvidenceOrdinal'] ELSE NULL END;
  IF fields IS NULL THEN RAISE EXCEPTION 'S6p exact group kind';END IF;
  FOREACH k IN ARRAY fields LOOP
   ordinal_n:=(g->>k)::int;public_key:=replace(k,'Ordinal','Id');
   SELECT ev.id INTO e FROM s6_stored_evidence ev WHERE (ev.workspace_id,ev.project_id,ev.run_id,ev.source,ev.import_id,ev.kind,ev.ordinal)=(p.workspace_id,p.project_id,run_ref,'SERP_ADVANCED_OWNER',(src->>'importId')::uuid,'SERP_ROW',ordinal_n) AND ev.normalized_sha256=src->>'normalizedSha256';
   IF NOT FOUND THEN RAISE EXCEPTION 'S6p exact same-run typed evidence ref';END IF;
   g:=(g-k)||jsonb_build_object(public_key,e);
  END LOOP;
  result:=result||jsonb_build_array(g);
 END LOOP;
 RETURN result;
END $$;
CREATE FUNCTION s6p_rule_proof(p s6_stored_plan,r s6_stored_rule_result) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE expected jsonb;actual_refs jsonb;groups jsonb;
BEGIN
 expected:=s6p_expected(p,r.rule_id);
 SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
 FROM jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ordinality)
 JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(r.workspace_id,r.project_id,r.run_id,ids.id::uuid);
 groups:=s6p_resolve_groups(p,r.run_id,expected);
 IF r.workspace_id IS DISTINCT FROM p.workspace_id OR r.project_id IS DISTINCT FROM p.project_id OR r.catalog_version IS DISTINCT FROM p.catalog_version
 OR r.status IS DISTINCT FROM 'COMPLETED' OR r.complete IS DISTINCT FROM false OR r.verdict IS DISTINCT FROM expected->>'verdict'
 OR r.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR r.missing_sources IS DISTINCT FROM expected->'missingSources'
 OR r.matched_evidence_count IS DISTINCT FROM (expected->>'matched')::int OR r.omitted_evidence_count IS DISTINCT FROM (expected->>'omitted')::int
 OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs) IS DISTINCT FROM jsonb_array_length(r.evidence_ids)
 OR r.serp_witness_groups IS DISTINCT FROM groups OR r.witness_groups IS NOT NULL OR r.joint_witness_groups IS NOT NULL OR r.browser_witness_groups IS NOT NULL OR r.canonry_issue_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6p exact whole retained SERP feature witness';END IF;
 RETURN true;
END $$;


CREATE OR REPLACE FUNCTION s6o_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;q jsonb;ic jsonb;missing text[];reason text;grp jsonb:='[]';refs jsonb:='[]';n int:=0;eligible boolean;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR s6p_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v13' OR s6o_rule(rid) IS NOT TRUE OR NOT p.rule_ids ? rid THEN RAISE EXCEPTION 'S6o authoritative plan binding';END IF;
 missing:=CASE rid WHEN 'M-76' THEN ARRAY['OWNER_APPROVED_ACTION_REGISTRY','PAGE_LEVEL_DECLARATION_REVIEW','VERIFIED_INTERFACE_BEHAVIOR','VERIFIED_INTERFACE_DESTINATION']
 WHEN 'F-12' THEN ARRAY['BUSINESS_PRIMARY_DOCUMENTS','EDITORIAL_APPLICABILITY_REVIEW','VERIFIED_AUTHOR_IDENTITY_CREDENTIALS','VERIFIED_MEDIA_FACTS','VERIFIED_TRUST_PAGE_CONTENT']
 ELSE ARRAY['EDITORIAL_REVIEW','EXACT_CONTENT_FRAGMENT_CONTEXT','SEMANTIC_ANSWER_VALIDATION','VERIFIED_QUERY_INTENT'] END;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY';
 IF src IS NOT NULL THEN
  data:=s6o_canonry_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  q:=data->'receipt';ic:=q->'issueCoverage';
 END IF;
 eligible:=coalesce(src->>'freshness'='FRESH' AND q->>'runStatus' IN ('COMPLETED','PARTIAL') AND q#>>'{score,historicalDomainVerified}'='true'
 AND q#>>'{crawl,hasCrawlData}'='true' AND q#>>'{crawl,detailsAvailable}'='true' AND q#>>'{crawl,schemaVersion}'='2.0' AND q#>>'{crawl,engineVersion}'='8.2.0'
 AND ic->>'state' IN ('AVAILABLE','PARTIAL') AND ic->>'pageFindings' IN ('AVAILABLE','PARTIAL') AND ic->>'attemptIdSha256' IS NOT NULL AND ic->>'attemptIdSha256'<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
 AND (ic->>'auditedPages')::int>=1 AND (ic->>'pagesWithFindingEvidence')::int>=1 AND q#>>'{issueListCoverage,state}' IN ('COMPLETE_RETAINED','PARTIAL_LIMIT')
 AND s6o_epoch_ns(ic->>'observedAt')>=extract(epoch FROM p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400))*1000000000,false);
 IF NOT eligible THEN reason:='CANONRY_SOURCE_MISSING_STALE_OR_UNSUPPORTED';missing:=array_append(missing,'FRESH_COMPATIBLE_CANONRY_FINDINGS');
 ELSE
  WITH issue_rows AS (
   SELECT j AS item,ord::int AS issue_ord FROM jsonb_array_elements(q->'issues') WITH ORDINALITY t(j,ord)
   WHERE s6o_label_rule(j)=rid AND (j->>'affectedPages')::bigint>=1 AND jsonb_array_length(j->'exampleUrlSha256') BETWEEN 1 AND 3
  ), examples AS (
   SELECT issue_ord,item,e.value AS sha,e.ord::int AS example_ord,count(*) OVER(PARTITION BY issue_ord,e.value COLLATE "C") AS hash_count
   FROM issue_rows CROSS JOIN LATERAL jsonb_array_elements_text(item->'exampleUrlSha256') WITH ORDINALITY e(value,ord)
  ), pages AS (
   SELECT j AS page,ord::int AS page_ord,(j->>'urlSha256') COLLATE "C" AS sha,count(*) OVER(PARTITION BY (j->>'urlSha256') COLLATE "C") AS hash_count
   FROM jsonb_array_elements(q->'pages') WITH ORDINALITY t(j,ord)
  ), pairs AS (
   SELECT e.issue_ord,e.example_ord,p0.page_ord,e.item
   FROM examples e JOIN pages p0 ON e.sha COLLATE "C"=p0.sha WHERE e.hash_count=1 AND p0.hash_count=1
   AND p0.page->'sameDomain'='true'::jsonb AND p0.page->>'fetchState'='html' AND p0.page->'httpStatus'='200'::jsonb AND p0.page->>'auditState'='success'
  )
  SELECT coalesce(jsonb_agg(jsonb_build_object('kind','CANONRY_RETAINED_PAGE_FINDING','issueOrdinal',issue_ord,'exampleOrdinal',example_ord,'pageOrdinal',page_ord,'issueEvidenceOrdinal',issue_ord,'pageEvidenceOrdinal',page_ord,'factorId',item->'factorId','code',item->'code','findingType',item->'findingType','disposition',item->'disposition','observedAt',ic->'observedAt') ORDER BY issue_ord,example_ord,page_ord),'[]'::jsonb)
   INTO grp FROM pairs;
  SELECT coalesce(jsonb_agg(jsonb_build_object('source','CANONRY','importId',src->>'importId','kind',kind,'ordinal',ord) ORDER BY kind COLLATE "C",ord),'[]'::jsonb) INTO refs
   FROM (SELECT DISTINCT 'ISSUE'::text AS kind,(j->>'issueOrdinal')::int AS ord FROM jsonb_array_elements(grp) j UNION SELECT 'PAGE'::text,(j->>'pageOrdinal')::int FROM jsonb_array_elements(grp) j) all_refs;
  n:=jsonb_array_length(refs);
  IF jsonb_array_length(grp)>(CASE rid WHEN 'M-76' THEN 9 WHEN 'F-12' THEN 12 ELSE 3 END) OR n>(CASE rid WHEN 'M-76' THEN 12 WHEN 'F-12' THEN 16 ELSE 4 END) THEN RAISE EXCEPTION 'S6o impossible retained bounds';END IF;
  IF n=0 THEN reason:='NO_ELIGIBLE_RETAINED_CANONRY_PAGE_FINDING';missing:=array_append(missing,'RETAINED_SCOPED_PAGE_FINDING');
  ELSE reason:=CASE rid WHEN 'M-76' THEN 'CANONRY_RETAINED_AGENT_EXPOSURE_STRUCTURAL_FINDING' WHEN 'F-12' THEN 'CANONRY_RETAINED_AUTHORSHIP_TRUST_MARKUP_FINDING' ELSE 'CANONRY_RETAINED_DIRECT_ANSWER_HEURISTIC_FINDING' END;END IF;
 END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN n=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',n,'omitted',0,'refs',refs,'canonryIssueWitnessGroups',grp);
END $$;

CREATE OR REPLACE FUNCTION s6m_prior_revision(p s6_stored_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN p.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN p.evaluator_revision
 WHEN s6p_legacy_rules(p.evaluator_revision,p.rule_ids) ? 'F-17' THEN 'stored-import-evaluator-v10'
 WHEN s6p_legacy_rules(p.evaluator_revision,p.rule_ids) ? 'M-V7' THEN 'stored-import-evaluator-v9'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(s6p_legacy_rules(p.evaluator_revision,p.rule_ids)) j WHERE s6j_new_rule(j)) THEN 'stored-import-evaluator-v8'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(s6p_legacy_rules(p.evaluator_revision,p.rule_ids)) j WHERE s6i_new_rule(j)) THEN 'stored-import-evaluator-v7'
 ELSE s6k_legacy_revision(s6p_legacy_rules(p.evaluator_revision,p.rule_ids),s6p_legacy_sources(p.evaluator_revision,p.sources),false,false,true) END
$$;

CREATE OR REPLACE FUNCTION s6l_prior_revision(p s6_stored_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN s6m_prior_revision(p)<>'stored-import-evaluator-v10' THEN s6m_prior_revision(p)
 WHEN p.rule_ids ? 'M-V7' THEN 'stored-import-evaluator-v9'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(p.rule_ids) j WHERE s6j_new_rule(j)) THEN 'stored-import-evaluator-v8'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(p.rule_ids) j WHERE s6i_new_rule(j)) THEN 'stored-import-evaluator-v7'
 ELSE s6k_legacy_revision(
 CASE WHEN p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN s6p_legacy_rules(p.evaluator_revision,p.rule_ids)-'F-17' ELSE p.rule_ids-'F-17' END,
 CASE WHEN p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN s6p_legacy_sources(p.evaluator_revision,p.sources) ELSE p.sources END,
 false,false,true) END
$$;

CREATE OR REPLACE FUNCTION s6m_plan_digest(p s6_stored_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(convert_to((
 jsonb_build_object('mode','STORED_IMPORT_ONLY','evaluatorRevision',p.evaluator_revision,'workspaceId',p.workspace_id,'projectId',p.project_id,'planId',p.id,'createdBy',p.created_by,'configVersionId',p.config_version_id,'catalogVersionId',p.catalog_version,'createdEpoch',extract(epoch FROM p.created_at),'expiresEpoch',extract(epoch FROM p.expires_at),'ruleIds',p.rule_ids,'sources',p.sources,'maxAgeDays',p.max_age_days,'importantUrlSha256',p.important_url_sha256)
 ||CASE WHEN s6k_legacy_revision(s6p_legacy_rules(p.evaluator_revision,p.rule_ids)-'F-17',s6p_legacy_sources(p.evaluator_revision,p.sources),false,false,true) IN ('stored-import-evaluator-v5','stored-import-evaluator-v6') THEN jsonb_build_object('graphPolicies',p.graph_policies) ELSE '{}'::jsonb END
 ||CASE WHEN p.rule_ids ?| ARRAY['N-05','F-08'] THEN jsonb_build_object('jointPolicies',p.joint_policies) ELSE '{}'::jsonb END
 ||CASE WHEN s6m_prior_revision(p)='stored-import-evaluator-v10' THEN jsonb_build_object('elmoLeaderPolicy',p.elmo_leader_policy) ELSE '{}'::jsonb END
 )::text,'UTF8')),'hex')
$$;

CREATE OR REPLACE FUNCTION s6m_plan_proof(p s6_stored_plan) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;residual_rules jsonb;residual_sources jsonb;effective text;base_revision text;n int;base_count int;cap int;legacy_count int;graph_revision text;policy_rules jsonb;joint_source jsonb;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') OR p.catalog_version<>'2026-12-23-v1' OR NOT ((p.evaluator_revision='stored-import-evaluator-v11' AND p.rule_ids ?| ARRAY['M-18','M-19','M-25']) OR (p.evaluator_revision='stored-import-evaluator-v12' AND p.rule_ids ? 'M-23') OR (p.evaluator_revision='stored-import-evaluator-v13' AND p.rule_ids ?| ARRAY['M-76','F-12','N-43']) OR (p.evaluator_revision='stored-import-evaluator-v14' AND p.rule_ids ?| ARRAY['N-44','N-45','N-46']))
 OR p.created_at IS NULL OR NOT isfinite(p.created_at) OR p.created_at>clock_timestamp() OR p.expires_at IS DISTINCT FROM p.created_at+interval '15 minutes' OR p.max_age_days NOT BETWEEN 1 AND 90
 OR jsonb_typeof(p.rule_ids) IS DISTINCT FROM 'array' OR jsonb_array_length(p.rule_ids) NOT BETWEEN 1 AND 184
 THEN RAISE EXCEPTION 'S6m frozen plan proof';END IF;
 IF jsonb_typeof(p.sources) IS DISTINCT FROM 'array' OR jsonb_array_length(p.sources) NOT BETWEEN 1 AND (CASE WHEN p.evaluator_revision='stored-import-evaluator-v14' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER') THEN 14 ELSE 13 END) THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 IF (SELECT count(DISTINCT j->>'source') FROM jsonb_array_elements(p.sources) j)<>jsonb_array_length(p.sources)
 OR (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(p.sources) j)<>jsonb_array_length(p.sources)
 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(p.rule_ids))<>jsonb_array_length(p.rule_ids)
 OR EXISTS(SELECT 1 FROM jsonb_array_elements(p.rule_ids) j WHERE jsonb_typeof(j)<>'string' OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=p.catalog_version AND rule_id=j#>>'{}')) THEN RAISE EXCEPTION 'S6m frozen plan identity';END IF;
 IF p.rule_ids IS DISTINCT FROM (SELECT jsonb_agg(j ORDER BY j#>>'{}') FROM jsonb_array_elements(p.rule_ids) j)
 OR p.sources IS DISTINCT FROM (SELECT jsonb_agg(j ORDER BY j->>'source') FROM jsonb_array_elements(p.sources) j)
 OR jsonb_typeof(p.important_url_sha256) IS DISTINCT FROM 'array' OR jsonb_array_length(p.important_url_sha256)>100
 OR p.important_url_sha256 IS DISTINCT FROM (SELECT coalesce(jsonb_agg(j ORDER BY j#>>'{}'),'[]'::jsonb) FROM jsonb_array_elements(p.important_url_sha256) j)
 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(p.important_url_sha256))<>jsonb_array_length(p.important_url_sha256)
 OR EXISTS(SELECT 1 FROM jsonb_array_elements(p.important_url_sha256) j WHERE jsonb_typeof(j)<>'string' OR j#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S6m frozen plan order';END IF;
 residual_rules:=s6p_legacy_rules(p.evaluator_revision,p.rule_ids);residual_sources:=s6p_legacy_sources(p.evaluator_revision,p.sources);effective:=s6l_prior_revision(p);
 cap:=CASE effective WHEN 'stored-import-evaluator-v9' THEN 12 WHEN 'stored-import-evaluator-v8' THEN 11 WHEN 'stored-import-evaluator-v7' THEN 10 WHEN 'stored-import-evaluator-v6' THEN 9 WHEN 'stored-import-evaluator-v5' THEN 9 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END;
 base_revision:=s6k_legacy_revision(residual_rules-'F-17',residual_sources,false,false,false);
 SELECT count(*)::int INTO base_count FROM jsonb_array_elements(residual_sources) j WHERE j->>'source' NOT IN ('GA4_AI_REFERRAL_CSV','LIGHTHOUSE_REPORT','GSC_QUERY_PAGE_DAY_CSV','CANONRY_GRAPH');
 IF (p.evaluator_revision<>'stored-import-evaluator-v14' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER')) OR (p.evaluator_revision='stored-import-evaluator-v14' AND jsonb_array_length(s6p_residual_rules(p.evaluator_revision,p.rule_ids))>0 AND jsonb_array_length(s6p_residual_sources(p.evaluator_revision,p.sources))=0)
 OR (p.evaluator_revision IN ('stored-import-evaluator-v13','stored-import-evaluator-v14') AND s6p_browser_revision(p.evaluator_revision,p.rule_ids) NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT')) OR jsonb_array_length(residual_sources)>cap OR (jsonb_array_length(residual_rules)>0 AND jsonb_array_length(residual_sources)=0)
 OR base_count>(CASE base_revision WHEN 'stored-import-evaluator-v5' THEN 8 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END)
 OR (NOT residual_rules ? 'M-V7' AND EXISTS(SELECT 1 FROM jsonb_array_elements(residual_sources) j WHERE j->>'source'='GA4_AI_REFERRAL_CSV'))
 OR (NOT EXISTS(SELECT 1 FROM jsonb_array_elements_text(residual_rules) j WHERE s6j_new_rule(j)) AND EXISTS(SELECT 1 FROM jsonb_array_elements(residual_sources) j WHERE j->>'source'='LIGHTHOUSE_REPORT'))
 OR (NOT residual_rules ?| ARRAY['N-05','F-08'] AND (p.joint_policies IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements(residual_sources) j WHERE j->>'source'='GSC_QUERY_PAGE_DAY_CSV')))
 OR (residual_rules ? 'F-17' AND p.elmo_leader_policy IS DISTINCT FROM s6l_policy(p.elmo_leader_policy)) OR (NOT residual_rules ? 'F-17' AND p.elmo_leader_policy IS NOT NULL) THEN RAISE EXCEPTION 'S6m frozen plan admission';END IF;
 graph_revision:=s6k_legacy_revision(residual_rules-'F-17',residual_sources,false,false,true);
 SELECT coalesce(jsonb_agg(j),'[]'::jsonb) INTO policy_rules FROM jsonb_array_elements(residual_rules) j WHERE NOT (s6j_new_rule(j#>>'{}') OR s6k_new_rule(j#>>'{}') OR j#>>'{}'='F-17');
 IF graph_revision='stored-import-evaluator-v6' THEN
  IF p.graph_policies IS DISTINCT FROM s6h_policies(p.graph_policies,policy_rules) THEN RAISE EXCEPTION 'S6m frozen graph policy';END IF;
 ELSIF graph_revision='stored-import-evaluator-v5' THEN
  IF p.graph_policies IS DISTINCT FROM s6e_policies(p.graph_policies,policy_rules) THEN RAISE EXCEPTION 'S6m frozen graph policy';END IF;
 ELSIF p.graph_policies IS DISTINCT FROM '[]'::jsonb THEN RAISE EXCEPTION 'S6m frozen graph policy';END IF;
 IF residual_rules ?| ARRAY['N-05','F-08'] THEN
  SELECT j INTO joint_source FROM jsonb_array_elements(residual_sources) j WHERE j->>'source'='GSC_QUERY_PAGE_DAY_CSV';
  IF p.joint_policies IS DISTINCT FROM s6i_policies(p.joint_policies,policy_rules,joint_source) THEN RAISE EXCEPTION 'S6m frozen joint policy';END IF;
 END IF;
 FOR src IN SELECT j FROM jsonb_array_elements(p.sources) j LOOP
  IF p.evaluator_revision='stored-import-evaluator-v14' AND src->>'source'='SERP_ADVANCED_OWNER' THEN
   data:=s6p_serp_advanced_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6p_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v13' AND src->>'source'='CANONRY' THEN
   data:=s6o_canonry_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF src->>'source'='BROWSER_COMPARISON_REPORT' THEN
   data:=s6m_browser_comparison_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6m_prior_revision(p)='stored-import-evaluator-v10' AND src->>'source'='ELMO' THEN
   data:=s6l_elmo_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF src->>'source' IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV','GSC_QUERY_PAGE_DAY_CSV') THEN
   data:=s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSE
   data:=s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true);
  END IF;
  IF data->'source' IS DISTINCT FROM src OR (s6p_browser_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v12' AND src->>'source'='BROWSER_COMPARISON_REPORT' AND src#>>'{receipt,expectedOriginSha256}'='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855') THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 END LOOP;
 IF p.plan_hash IS DISTINCT FROM s6m_plan_digest(p) THEN RAISE EXCEPTION 'S6m frozen plan digest';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN
 IF SQLERRM='INVALID_STORED_SOURCE' OR SQLERRM='SOURCE_IMPORT_UNAVAILABLE' THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_RESULT';
END $$;

CREATE OR REPLACE FUNCTION s6m_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;g jsonb;a jsonb;b jsonb;
DECLARE cutoff timestamptz;gidx int;idx int;start_idx int;end_idx int;flat_a int;flat_b int;client int;scroll int;diff text[];a_state text;b_state text;
DECLARE all_ord int[]:='{}';kept_ord int[]:='{}';candidate int[];combined int[];retaining boolean:=true;group_item jsonb;
DECLARE groups_found jsonb:='[]';refs jsonb:='[]';missing text[];reason text;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR s6p_browser_revision(p.evaluator_revision,p.rule_ids) NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') OR s6n_browser_rule(s6p_browser_revision(p.evaluator_revision,p.rule_ids),rid) IS DISTINCT FROM true OR NOT p.rule_ids ? rid THEN RAISE EXCEPTION 'S6m expected rule binding';END IF;
 missing:=CASE rid
 WHEN 'M-23' THEN ARRAY['CANONICAL_INTENT_REVIEW','COMPLETE_TEMPLATE_LANGUAGE_INVENTORY','NEAR_DUPLICATE_SIMILARITY','VERIFIED_BROWSER_CAPTURE','VERIFIED_CONTENT_EXTRACTION','VERIFIED_RELEASE_CONTEXT']
 WHEN 'M-18' THEN ARRAY['MANUAL_MOBILE_USABILITY','PRIMARY_CONTROL_VISIBILITY','TEMPLATE_DEVICE_INVENTORY','VERIFIED_BROWSER_CAPTURE']
 WHEN 'M-19' THEN ARRAY['CRITICAL_CONTENT_SEMANTIC_REVIEW','FULL_RENDERED_DOM_AND_LINKS','ROBOTS_SCHEMA_PARITY','TEMPLATE_DEVICE_INVENTORY','VERIFIED_BROWSER_CAPTURE','VERIFIED_RELEASE_CONTEXT']
 ELSE ARRAY['GSC_URL_INSPECTION','IMPORTANT_FACTS_REVIEW','SOURCE_HTML_COMPARISON','TEMPLATE_URL_INVENTORY','VERIFIED_BROWSER_CAPTURE','VERIFIED_RELEASE_CONTEXT'] END;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT';
 IF src IS NOT NULL THEN
  data:=s6m_browser_comparison_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src OR (s6p_browser_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v12' AND src#>>'{receipt,expectedOriginSha256}'='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855') THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN
  reason:='BROWSER_COMPARISON_SOURCE_MISSING_OR_STALE';missing:=array_append(missing,'FRESH_COMPATIBLE_BROWSER_REPORT');
 ELSE
  cutoff:=p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400);
  IF rid='M-23' THEN
   IF data#>>'{receipt,browserVersion}' IS NOT NULL AND data#>>'{receipt,releaseSha256}' IS NOT NULL
    AND data#>>'{receipt,locale}' IS NOT NULL AND data#>>'{receipt,region}' IS NOT NULL AND data#>>'{receipt,contextSha256}' IS NOT NULL THEN
    WITH eligible AS (
     SELECT (entry.j->>'groupOrdinal')::int AS group_n,entry.j->>'pageUrlSha256' AS page_sha,
      (entry.j->>'mainSelectorSha256') COLLATE "C" AS selector_sha,(prof.j->>'userAgentSha256') COLLATE "C" AS ua_sha,
      (prof.j#>>'{mainText,sha256}') COLLATE "C" AS text_sha,(prof.j#>>'{mainText,codePointCount}')::int AS chars,
      (prof.j->>'capturedAt')::timestamptz AS captured
     FROM jsonb_array_elements(data#>'{receipt,groups}') entry(j) CROSS JOIN LATERAL (SELECT entry.j->'profiles'->0 AS j) prof
     WHERE prof.j->>'profileOrdinal'='1' AND prof.j->>'profile'='DESKTOP_JS_ON' AND prof.j->>'state'='CAPTURED'
      AND prof.j->'finalMatchesTarget'='true'::jsonb AND prof.j->'httpStatus'='200'::jsonb AND (prof.j->>'capturedAt')::timestamptz>=cutoff
      AND prof.j#>>'{mainText,state}'='MEASURED_NONEMPTY' AND (prof.j#>>'{mainText,codePointCount}')::int BETWEEN 1 AND 1000000
      AND prof.j#>>'{mainText,sha256}'~'^[0-9a-f]{64}$' AND prof.j#>>'{mainText,sha256}'<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
      AND prof.j->>'userAgentSha256'~'^[0-9a-f]{64}$' AND prof.j->>'userAgentSha256'<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
      AND entry.j->>'mainSelectorSha256'~'^[0-9a-f]{64}$' AND entry.j->>'mainSelectorSha256'<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
      AND entry.j->>'pageUrlSha256'~'^[0-9a-f]{64}$' AND entry.j->>'pageUrlSha256'<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855'
    ), adjacency AS (
     SELECT *,lag(group_n) OVER by_fingerprint AS previous_group,lag(captured) OVER by_fingerprint AS previous_capture,lag(page_sha) OVER by_fingerprint AS previous_page
     FROM eligible WINDOW by_fingerprint AS (PARTITION BY selector_sha,ua_sha,text_sha,chars ORDER BY captured,group_n)
    ), pairs AS (
     SELECT least(group_n,previous_group) AS l, greatest(group_n,previous_group) AS r,chars
     FROM adjacency WHERE previous_group IS NOT NULL AND captured-previous_capture<=interval '600 seconds' AND page_sha COLLATE "C"<>previous_page COLLATE "C"
    )
    SELECT coalesce(jsonb_agg(jsonb_build_object('kind','CROSS_PAGE_MAIN_TEXT_EQUAL','leftGroupOrdinal',l,'rightGroupOrdinal',r,'leftProfileOrdinal',1,'rightProfileOrdinal',1,'leftEvidenceOrdinal',(l-1)*4+1,'rightEvidenceOrdinal',(r-1)*4+1,'codePointCount',chars) ORDER BY l,r),'[]'::jsonb)
     INTO groups_found FROM pairs;
    SELECT coalesce(array_agg(DISTINCT v ORDER BY v),'{}'::int[]) INTO all_ord FROM jsonb_array_elements(groups_found) j CROSS JOIN LATERAL unnest(ARRAY[(j->>'leftEvidenceOrdinal')::int,(j->>'rightEvidenceOrdinal')::int]) v;
    kept_ord:=all_ord;
    IF cardinality(all_ord)>50 OR jsonb_array_length(groups_found)>49 THEN RAISE EXCEPTION 'S6n impossible adjacency bound';END IF;
   END IF;
  ELSE
  FOR g IN SELECT j.value FROM jsonb_array_elements(data#>'{receipt,groups}') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   gidx:=(g->>'groupOrdinal')::int;start_idx:=CASE WHEN rid='M-25' THEN 4 ELSE 2 END;end_idx:=CASE WHEN rid='M-25' THEN 4 ELSE 3 END;
   FOR idx IN start_idx..end_idx LOOP
    b:=g->'profiles'->(idx-1);flat_b:=(gidx-1)*4+idx;
    IF b->>'state'<>'CAPTURED' OR (b->>'capturedAt')::timestamptz<cutoff THEN CONTINUE;END IF;
    IF rid='M-18' THEN
     IF b->>'documentClientWidthCssPx' IS NULL OR b->>'documentScrollWidthCssPx' IS NULL THEN CONTINUE;END IF;
     client:=(b->>'documentClientWidthCssPx')::int;scroll:=(b->>'documentScrollWidthCssPx')::int;
     IF scroll-client<2 THEN CONTINUE;END IF;
     candidate:=ARRAY[flat_b];
     group_item:=jsonb_build_object('kind','MOBILE_OVERFLOW','groupOrdinal',gidx,'profileOrdinal',idx,'evidenceOrdinal',flat_b,'clientWidthCssPx',client,'scrollWidthCssPx',scroll,'deltaCssPx',scroll-client);
    ELSE
     a:=g->'profiles'->0;flat_a:=(gidx-1)*4+1;
     IF a->>'state'<>'CAPTURED' OR (a->>'capturedAt')::timestamptz<cutoff THEN CONTINUE;END IF;
     IF rid='M-19' THEN
      IF (idx=2 AND g->'pairDesktopMobile360Eligible'<>'true'::jsonb) OR (idx=3 AND g->'pairDesktopMobile390Eligible'<>'true'::jsonb) THEN CONTINUE;END IF;
      diff:='{}';a_state:=a#>>'{canonical,state}';b_state:=b#>>'{canonical,state}';
      IF (a_state='SINGLE' AND b_state='SINGLE' AND a#>>'{canonical,hrefSha256}'<>b#>>'{canonical,hrefSha256}') OR (a_state='SINGLE' AND b_state='ABSENT') OR (a_state='ABSENT' AND b_state='SINGLE') THEN diff:=array_append(diff,'CANONICAL');END IF;
      IF a->>'h1Count' IS NOT NULL AND b->>'h1Count' IS NOT NULL AND a->>'h1Count'<>b->>'h1Count' THEN diff:=array_append(diff,'H1_COUNT');END IF;
      IF a#>>'{mainText,state}' IN ('MEASURED_EMPTY','MEASURED_NONEMPTY') AND b#>>'{mainText,state}' IN ('MEASURED_EMPTY','MEASURED_NONEMPTY') AND a#>>'{mainText,sha256}'<>b#>>'{mainText,sha256}' THEN diff:=array_append(diff,'MAIN_TEXT');END IF;
      IF a#>>'{title,state}' IN ('MEASURED_EMPTY','MEASURED_NONEMPTY') AND b#>>'{title,state}' IN ('MEASURED_EMPTY','MEASURED_NONEMPTY') AND a#>>'{title,sha256}'<>b#>>'{title,sha256}' THEN diff:=array_append(diff,'TITLE');END IF;
      IF cardinality(diff)=0 THEN CONTINUE;END IF;
      candidate:=ARRAY[flat_a,flat_b];
      group_item:=jsonb_build_object('kind','DESKTOP_MOBILE_SIGNAL_MISMATCH','groupOrdinal',gidx,'desktopProfileOrdinal',1,'mobileProfileOrdinal',idx,'desktopEvidenceOrdinal',flat_a,'mobileEvidenceOrdinal',flat_b,'differingFields',to_jsonb(diff));
     ELSE
      IF g->'pairDesktopJsToggleEligible'<>'true'::jsonb OR b#>>'{mainText,state}'<>'MEASURED_EMPTY' OR a#>>'{mainText,state}'<>'MEASURED_NONEMPTY' THEN CONTINUE;END IF;
      candidate:=ARRAY[flat_b,flat_a];
      group_item:=jsonb_build_object('kind','JS_TOGGLE_MAIN_TEXT_GAP','groupOrdinal',gidx,'jsOffProfileOrdinal',4,'jsOnProfileOrdinal',1,'jsOffEvidenceOrdinal',flat_b,'jsOnEvidenceOrdinal',flat_a);
     END IF;
    END IF;
    SELECT array_agg(DISTINCT n ORDER BY n) INTO all_ord FROM unnest(all_ord||candidate) n;
    IF retaining THEN
     SELECT array_agg(DISTINCT n ORDER BY n) INTO combined FROM unnest(kept_ord||candidate) n;
     IF cardinality(combined)>100 THEN retaining:=false;
     ELSE kept_ord:=combined;groups_found:=groups_found||jsonb_build_array(group_item);END IF;
    END IF;
   END LOOP;
  END LOOP;
  END IF;
  IF cardinality(all_ord)=0 THEN reason:='NO_ELIGIBLE_RETAINED_BROWSER_WITNESS';missing:=array_append(missing,'FRESH_COMPATIBLE_POSITIVE_OBSERVATION');
  ELSE reason:=CASE rid WHEN 'M-23' THEN 'OWNER_DECLARED_EQUAL_MAIN_TEXT_FINGERPRINT_CANDIDATE' WHEN 'M-18' THEN 'OWNER_DECLARED_MOBILE_HORIZONTAL_OVERFLOW_CANDIDATE' WHEN 'M-19' THEN 'OWNER_DECLARED_DESKTOP_MOBILE_MEASURED_SIGNAL_MISMATCH' ELSE 'OWNER_DECLARED_JS_TOGGLE_MAIN_TEXT_EMPTY_NONEMPTY' END;END IF;
 END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('source','BROWSER_COMPARISON_REPORT','importId',src->>'importId','kind','BROWSER_PROFILE','ordinal',n) ORDER BY n),'[]'::jsonb) INTO refs FROM unnest(kept_ord) n;
 RETURN jsonb_build_object('verdict',CASE WHEN cardinality(all_ord)=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',cardinality(all_ord),'omitted',cardinality(all_ord)-cardinality(kept_ord),'refs',refs,'browserWitnessGroups',groups_found);
END $$;

CREATE OR REPLACE FUNCTION s6m_resolve_groups(p s6_stored_plan,rid uuid,expected jsonb) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE result jsonb:='[]';g jsonb;src jsonb;fields text[];k text;e uuid;ordinal_n int;public_key text;
BEGIN
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT';
 FOR g IN SELECT j.value FROM jsonb_array_elements(expected->'browserWitnessGroups') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  fields:=CASE g->>'kind' WHEN 'MOBILE_OVERFLOW' THEN ARRAY['evidenceOrdinal'] WHEN 'DESKTOP_MOBILE_SIGNAL_MISMATCH' THEN ARRAY['desktopEvidenceOrdinal','mobileEvidenceOrdinal'] WHEN 'JS_TOGGLE_MAIN_TEXT_GAP' THEN ARRAY['jsOffEvidenceOrdinal','jsOnEvidenceOrdinal'] WHEN 'CROSS_PAGE_MAIN_TEXT_EQUAL' THEN CASE WHEN s6p_browser_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v12' THEN ARRAY['leftEvidenceOrdinal','rightEvidenceOrdinal'] ELSE NULL END ELSE NULL END;
  IF fields IS NULL THEN RAISE EXCEPTION 'S6n unknown witness group kind or revision';END IF;
  FOREACH k IN ARRAY fields LOOP
   ordinal_n:=(g->>k)::int;public_key:=replace(k,'Ordinal','Id');
   SELECT id INTO e FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id,source,import_id,kind,ordinal)=(p.workspace_id,p.project_id,rid,'BROWSER_COMPARISON_REPORT',(src->>'importId')::uuid,'BROWSER_PROFILE',ordinal_n) AND normalized_sha256=src->>'normalizedSha256';
   IF NOT FOUND THEN RAISE EXCEPTION 'S6m missing exact group evidence';END IF;
   g:=(g-k)||jsonb_build_object(public_key,e);
  END LOOP;
  result:=result||jsonb_build_array(g);
 END LOOP;
 RETURN result;
END $$;

CREATE OR REPLACE FUNCTION s6_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE item jsonb;DECLARE snapshots jsonb:='[]';DECLARE rule text;DECLARE n int;DECLARE v7 boolean;DECLARE old_revision text;DECLARE joint_source jsonb;DECLARE old_count int;DECLARE v8 boolean;DECLARE effective_revision text;DECLARE policy_rules jsonb;DECLARE legacy_count int;DECLARE v9 boolean;DECLARE old_source_count int;DECLARE v10 boolean;DECLARE prior_revision text;DECLARE base_revision text;DECLARE base_count int;DECLARE v11 boolean;DECLARE v12 boolean;DECLARE v13 boolean;DECLARE v14 boolean;DECLARE outer_rules jsonb;DECLARE outer_sources jsonb;DECLARE legacy_sources jsonb;DECLARE legacy_rules jsonb;DECLARE pr s6_stored_plan%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.catalog_version<>'2026-12-23-v1' OR NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale config';END IF;
 IF (SELECT count(*) FROM s6_stored_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S6 plan capacity';END IF;
 IF jsonb_typeof(NEW.rule_ids)<>'array' OR jsonb_array_length(NEW.rule_ids) NOT BETWEEN 1 AND 184 OR jsonb_typeof(NEW.sources)<>'array' OR jsonb_array_length(NEW.sources) NOT BETWEEN 1 AND 14 OR jsonb_typeof(NEW.important_url_sha256)<>'array' OR jsonb_array_length(NEW.important_url_sha256)>100 THEN RAISE EXCEPTION 'S6 invalid plan shape'; END IF;
 v14:=NEW.rule_ids ?| ARRAY['N-44','N-45','N-46'];
 outer_rules:=s6p_residual_rules(CASE WHEN v14 THEN 'stored-import-evaluator-v14' ELSE 'stored-import-evaluator-v13' END,NEW.rule_ids);
 outer_sources:=s6p_residual_sources(CASE WHEN v14 THEN 'stored-import-evaluator-v14' ELSE 'stored-import-evaluator-v13' END,NEW.sources);
 IF (NOT v14 AND (jsonb_array_length(NEW.sources)>13 OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER')))
 OR (v14 AND jsonb_array_length(outer_rules)>0 AND jsonb_array_length(outer_sources)=0)
 OR (v14 AND (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources)) THEN RAISE EXCEPTION 'S6p invalid residual source selection';END IF;
 v13:=outer_rules ?| ARRAY['M-76','F-12','N-43'];
 v12:=outer_rules ? 'M-23';
 v11:=v12 OR outer_rules ?| ARRAY['M-18','M-19','M-25'];
 legacy_rules:=CASE WHEN v11 THEN s6n_residual_rules(CASE WHEN v12 THEN 'stored-import-evaluator-v12' ELSE 'stored-import-evaluator-v11' END,outer_rules) ELSE outer_rules END;
 IF v13 THEN legacy_rules:=s6o_residual_rules('stored-import-evaluator-v13',legacy_rules);END IF;
 legacy_sources:=CASE WHEN v11 THEN s6m_residual_sources(outer_sources) ELSE outer_sources END;
 IF (v13 AND (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources)) OR (NOT v11 AND (jsonb_array_length(outer_sources)>12 OR EXISTS(SELECT 1 FROM jsonb_array_elements(outer_sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT'))) OR
    (v11 AND ((jsonb_array_length(legacy_rules)>0 AND jsonb_array_length(legacy_sources)=0)
      OR (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources))) THEN RAISE EXCEPTION 'S6m invalid residual source selection';END IF;
 v10:=legacy_rules ? 'F-17';
 IF v10 THEN NEW.elmo_leader_policy:=s6l_policy(NEW.elmo_leader_policy);
 ELSIF NEW.elmo_leader_policy IS NOT NULL THEN RAISE EXCEPTION 'S6l unexpected Elmo leader policy';END IF;
 v9:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6k_new_rule(j));
 SELECT count(*)::int INTO old_source_count FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'<>'GA4_AI_REFERRAL_CSV';
 IF (NOT v9 AND (jsonb_array_length(legacy_sources)>11 OR EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='GA4_AI_REFERRAL_CSV'))) OR old_source_count>11 THEN RAISE EXCEPTION 'S6k GA4 session-source requires selected new rule';END IF;
 IF v9 AND (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(legacy_sources) j)<>jsonb_array_length(legacy_sources) THEN RAISE EXCEPTION 'S6k duplicate selected import';END IF;
 v8:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6j_new_rule(j));
 v7:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6i_new_rule(j));
 IF NOT v8 AND (old_source_count>10 OR EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='LIGHTHOUSE_REPORT')) THEN RAISE EXCEPTION 'S6j Lighthouse source requires selected new rule';END IF;
 SELECT count(*)::int INTO legacy_count FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' NOT IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV');
 IF NOT v7 AND (NEW.joint_policies IS NOT NULL OR legacy_count>9 OR EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='GSC_QUERY_PAGE_DAY_CSV')) THEN RAISE EXCEPTION 'S6i joint source/policy requires selected new rule';END IF;
 IF v7 AND legacy_count>10 THEN RAISE EXCEPTION 'S6i too many sources';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.rule_ids))<>jsonb_array_length(NEW.rule_ids) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.rule_ids) j WHERE jsonb_typeof(j)<>'string' OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=NEW.catalog_version AND rule_id=j#>>'{}')) THEN RAISE EXCEPTION 'S6 invalid catalog rules';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.important_url_sha256))<>jsonb_array_length(NEW.important_url_sha256) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.important_url_sha256) j WHERE jsonb_typeof(j)<>'string' OR j#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S6 invalid important URL hash';END IF;
 IF (SELECT count(DISTINCT j->>'source') FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources) THEN RAISE EXCEPTION 'S6 duplicate source';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) a JOIN jsonb_array_elements(NEW.sources) b ON (a->>'importId')::uuid=(b->>'importId')::uuid WHERE a->>'source'='GA4_LANDING_CURRENT_CSV' AND b->>'source'='GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c distinct GA4 imports required';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 FOR item IN SELECT j FROM jsonb_array_elements(NEW.sources) j ORDER BY j->>'source' LOOP
  IF jsonb_typeof(item)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(item))<>2 OR NOT item ?& ARRAY['source','importId'] OR jsonb_typeof(item->'source')<>'string' OR jsonb_typeof(item->'importId')<>'string' THEN RAISE EXCEPTION 'S6 invalid source selection';END IF;
  IF v14 AND item->>'source'='SERP_ADVANCED_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6p_serp_advanced_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v13 AND item->>'source'='CANONRY' THEN
   snapshots:=snapshots||jsonb_build_array(s6o_canonry_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v11 AND item->>'source'='BROWSER_COMPARISON_REPORT' THEN
   snapshots:=snapshots||jsonb_build_array(s6m_browser_comparison_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v10 AND item->>'source'='ELMO' THEN
   snapshots:=snapshots||jsonb_build_array(s6l_elmo_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF item->>'source' IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV') THEN
   snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF item->>'source'='GSC_QUERY_PAGE_DAY_CSV' THEN
   joint_source:=s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source';
   snapshots:=snapshots||jsonb_build_array(joint_source);
  ELSE
   snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days)->'source');
  END IF;
 END LOOP;
 NEW.sources:=snapshots;
 outer_sources:=s6p_residual_sources(CASE WHEN v14 THEN 'stored-import-evaluator-v14' ELSE 'stored-import-evaluator-v13' END,NEW.sources);
 legacy_sources:=CASE WHEN v11 THEN s6m_residual_sources(outer_sources) ELSE outer_sources END;
 effective_revision:=CASE WHEN v9 THEN s6k_legacy_revision(legacy_rules,legacy_sources,false,true,true) WHEN v8 THEN s6j_legacy_revision(legacy_rules,legacy_sources,true,true) WHEN v7 THEN 'stored-import-evaluator-v7' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6h_new_rule(j)) THEN 'stored-import-evaluator-v6' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6e_new_rule(j)) OR EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='CANONRY_GRAPH') THEN 'stored-import-evaluator-v5' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6d_new_rule(j)) THEN 'stored-import-evaluator-v4' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV')) THEN 'stored-import-evaluator-v3' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='GSC_PAGE_CSV') THEN 'stored-import-evaluator-v2' ELSE 'stored-import-evaluator-v1' END;
 IF v10 OR v11 OR v13 OR v14 THEN
   prior_revision:=CASE WHEN v9 THEN 'stored-import-evaluator-v9' WHEN v8 THEN 'stored-import-evaluator-v8' ELSE effective_revision END;
   base_revision:=s6k_legacy_revision(legacy_rules-'F-17',legacy_sources,false,false,false);
   SELECT count(*)::int INTO base_count FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' NOT IN ('GA4_AI_REFERRAL_CSV','LIGHTHOUSE_REPORT','GSC_QUERY_PAGE_DAY_CSV','CANONRY_GRAPH');
   IF jsonb_array_length(legacy_sources)>(CASE prior_revision WHEN 'stored-import-evaluator-v9' THEN 12 WHEN 'stored-import-evaluator-v8' THEN 11 WHEN 'stored-import-evaluator-v7' THEN 10 WHEN 'stored-import-evaluator-v6' THEN 9 WHEN 'stored-import-evaluator-v5' THEN 9 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END)
    OR base_count>(CASE base_revision WHEN 'stored-import-evaluator-v5' THEN 8 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END) THEN RAISE EXCEPTION 'S6l legacy source cap';END IF;
 END IF;
 NEW.evaluator_revision:=CASE WHEN v14 THEN 'stored-import-evaluator-v14' WHEN v13 THEN 'stored-import-evaluator-v13' WHEN v12 THEN 'stored-import-evaluator-v12' WHEN v11 THEN 'stored-import-evaluator-v11' WHEN v10 THEN 'stored-import-evaluator-v10' WHEN v9 THEN 'stored-import-evaluator-v9' WHEN v8 THEN 'stored-import-evaluator-v8' ELSE effective_revision END;
 SELECT jsonb_agg(j ORDER BY j#>>'{}') INTO NEW.rule_ids FROM jsonb_array_elements(NEW.rule_ids) j;
 legacy_rules:=s6p_legacy_rules(NEW.evaluator_revision,NEW.rule_ids);
 SELECT coalesce(jsonb_agg(j),'[]'::jsonb) INTO policy_rules FROM jsonb_array_elements(legacy_rules) j WHERE NOT ((v8 AND s6j_new_rule(j#>>'{}')) OR (v9 AND s6k_new_rule(j#>>'{}')) OR (v10 AND j#>>'{}'='F-17'));
 SELECT coalesce(jsonb_agg(j ORDER BY j#>>'{}'),'[]') INTO NEW.important_url_sha256 FROM jsonb_array_elements(NEW.important_url_sha256) j;
 IF v7 THEN
  old_revision:=CASE WHEN v9 THEN s6k_legacy_revision(legacy_rules,legacy_sources,false,false,true) WHEN v8 THEN s6j_legacy_revision(legacy_rules,legacy_sources,false,true) ELSE s6i_legacy_revision(legacy_rules,legacy_sources,true) END;
  SELECT count(*)::int INTO old_count FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' NOT IN ('GSC_QUERY_PAGE_DAY_CSV','LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV');
  IF old_revision='stored-import-evaluator-v6' THEN NEW.graph_policies:=s6h_policies(NEW.graph_policies,policy_rules);
  ELSIF old_revision='stored-import-evaluator-v5' THEN NEW.graph_policies:=s6e_policies(NEW.graph_policies,policy_rules);
  ELSIF NEW.graph_policies<>'[]'::jsonb OR old_count>8 THEN RAISE EXCEPTION 'S6e graph-only policy revision required';END IF;
  IF old_count>9 THEN RAISE EXCEPTION 'S6i too many legacy sources';END IF;
  NEW.joint_policies:=s6i_policies(coalesce(NEW.joint_policies,'[]'::jsonb),policy_rules,joint_source);
 ELSIF effective_revision='stored-import-evaluator-v6' THEN NEW.graph_policies:=s6h_policies(NEW.graph_policies,policy_rules);
 ELSIF effective_revision='stored-import-evaluator-v5' THEN NEW.graph_policies:=s6e_policies(NEW.graph_policies,policy_rules);
 ELSIF NEW.graph_policies<>'[]'::jsonb OR legacy_count>8 THEN RAISE EXCEPTION 'S6e graph-only policy revision required';END IF;
 IF v11 OR v13 OR v14 THEN
  IF v12 AND EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT' AND j#>>'{receipt,expectedOriginSha256}'='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855') THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  pr:=NEW;NEW.plan_hash:=s6m_plan_digest(pr);RETURN NEW;END IF;
 NEW.plan_hash:=encode(sha256(convert_to((jsonb_build_object('mode','STORED_IMPORT_ONLY','evaluatorRevision',NEW.evaluator_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'planId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'catalogVersionId',NEW.catalog_version,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'ruleIds',NEW.rule_ids,'sources',NEW.sources,'maxAgeDays',NEW.max_age_days,'importantUrlSha256',NEW.important_url_sha256)||CASE WHEN (NOT (v8 OR v9) OR jsonb_array_length(policy_rules)>0) AND (effective_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6') OR (v7 AND old_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6'))) THEN jsonb_build_object('graphPolicies',NEW.graph_policies) ELSE '{}'::jsonb END||CASE WHEN v7 THEN jsonb_build_object('jointPolicies',NEW.joint_policies) ELSE '{}'::jsonb END||CASE WHEN v10 THEN jsonb_build_object('elmoLeaderPolicy',NEW.elmo_leader_policy) ELSE '{}'::jsonb END)::text,'UTF8')),'hex');
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE src jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR s6l_prior_revision(p) NOT IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') OR NEW.created_by<>p.created_by OR NEW.plan_hash<>p.plan_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale/unapproved plan';END IF;
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') OR s6m_prior_revision(p)='stored-import-evaluator-v10' OR s6l_prior_revision(p) IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') THEN
  FOR src IN SELECT j FROM jsonb_array_elements(p.sources) j LOOP
   IF p.evaluator_revision='stored-import-evaluator-v14' AND src->>'source'='SERP_ADVANCED_OWNER' THEN
    IF s6p_serp_advanced_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6p_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v13' AND src->>'source'='CANONRY' THEN
    IF s6o_canonry_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6p_browser_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') AND src->>'source'='BROWSER_COMPARISON_REPORT' THEN
    IF s6m_browser_comparison_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6m_prior_revision(p)='stored-import-evaluator-v10' AND src->>'source'='ELMO' THEN
    IF s6l_elmo_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF src->>'source'='GA4_AI_REFERRAL_CSV' THEN
    IF s6l_prior_revision(p)<>'stored-import-evaluator-v9' OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF src->>'source'='LIGHTHOUSE_REPORT' THEN
    IF NOT (s6l_prior_revision(p)='stored-import-evaluator-v8' OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6j immutable Lighthouse source mismatch';END IF;
   ELSIF src->>'source'='GSC_QUERY_PAGE_DAY_CSV' THEN
    IF NOT (s6l_prior_revision(p)='stored-import-evaluator-v7' OR (s6l_prior_revision(p)='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6i immutable joint source mismatch';END IF;
   ELSIF s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6e immutable source mismatch';END IF;
  END LOOP;
 END IF;
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN PERFORM s6m_plan_proof(p);END IF;
 NEW.created_at:=clock_timestamp();NEW.finished_at:=NEW.created_at;NEW.creation_txid:=pg_current_xact_id();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('planId',p.id,'planHash',p.plan_hash)::text,'UTF8')),'hex');RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE s jsonb;DECLARE payload jsonb;DECLARE arr jsonb;DECLARE joint_row jsonb;DECLARE audit_row jsonb;DECLARE audit_order int;DECLARE original_ordinal int;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT j INTO s FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=NEW.source AND (j->>'importId')::uuid=NEW.import_id;
 IF NOT FOUND OR NEW.normalized_sha256<>s->>'normalizedSha256' THEN RAISE EXCEPTION 'S6 unbound evidence';END IF;
 IF NEW.source='SERP_ADVANCED_OWNER' THEN
  IF p.evaluator_revision<>'stored-import-evaluator-v14' OR NOT p.rule_ids ?| ARRAY['N-44','N-45','N-46'] OR s->>'freshness'<>'FRESH' OR NEW.kind<>'SERP_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 50000 THEN RAISE EXCEPTION 'S6p invalid SERP evidence';END IF;
  -- Original run guard revalidates full source; exact eligible flat refs/group/link union checked at result/deferred commit.
  RETURN NEW;
 END IF;
 IF NEW.source='BROWSER_COMPARISON_REPORT' THEN
  IF s6p_browser_revision(p.evaluator_revision,p.rule_ids) NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') OR NOT ((s6p_browser_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v11' AND p.rule_ids ?| ARRAY['M-18','M-19','M-25']) OR (s6p_browser_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v12' AND p.rule_ids ? 'M-23')) OR s->>'freshness'<>'FRESH' OR NEW.kind<>'BROWSER_PROFILE' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 200 THEN RAISE EXCEPTION 'S6m invalid browser evidence';END IF;
  -- Same creation transaction run guard independently verified the whole receipt and digest.
  SELECT pr.receipt INTO payload
   FROM s3n_browser_comparison_import im JOIN s3n_browser_comparison_preview pr ON
    (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256,pr.run_sha256,pr.preview_hash,pr.created_by)=
    (im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.raw_file_sha256,im.declaration_sha256,im.run_sha256,im.preview_hash,im.created_by)
   WHERE (im.workspace_id,im.project_id,im.id,im.config_version_id,im.catalog_version)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id,p.catalog_version)
    AND im.status='COMMITTED' AND im.confirm_existing_report AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND im.created_at<=p.created_at;
  IF NOT FOUND THEN RAISE EXCEPTION 'S6m missing bound browser receipt';END IF;
  audit_row:=payload->'groups'->((NEW.ordinal-1)/4)->'profiles'->((NEW.ordinal-1)%4);
  IF audit_row->>'state' IS DISTINCT FROM 'CAPTURED' OR (audit_row->>'profileOrdinal')::int IS DISTINCT FROM (NEW.ordinal-1)%4+1 OR (audit_row->>'capturedAt')::timestamptz < p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400) THEN RAISE EXCEPTION 'S6m invalid retained browser profile';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='GA4_AI_REFERRAL_CSV' THEN
  IF s6l_prior_revision(p)<>'stored-import-evaluator-v9' OR NOT p.rule_ids ? 'M-V7' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'GA4_AI_REFERRAL_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 1000 THEN RAISE EXCEPTION 'S6k invalid GA4 session-source evidence';END IF;
  -- Same-transaction run guard independently revalidated whole immutable receipt and envelope.
  SELECT pr.receipt INTO payload
   FROM s3_ga4_ai_referral_import imp JOIN s3_ga4_ai_referral_preview pr ON
    (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)=
    (imp.workspace_id,imp.project_id,imp.preview_id,imp.config_version_id,imp.catalog_version,imp.raw_file_sha256,imp.declaration_sha256,imp.preview_hash,imp.created_by)
   WHERE (imp.workspace_id,imp.project_id,imp.id,imp.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND imp.status='COMMITTED' AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'ordinal'] IS DISTINCT FROM NEW.ordinal::text
   OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'classification'] IS DISTINCT FROM 'KNOWN_REFERRAL_PATH'
   OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'sessionsState'] IS DISTINCT FROM 'POSITIVE'
   OR coalesce((payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'reportedSessions'])::numeric,0)<=0
   OR (SELECT count(*) FROM jsonb_array_elements(payload->'rows') j WHERE j->>'classification'='KNOWN_REFERRAL_PATH' AND j->>'sessionsState'='POSITIVE' AND (j->>'ordinal')::int<=NEW.ordinal)>100
  THEN RAISE EXCEPTION 'S6k invalid retained GA4 session-source ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='LIGHTHOUSE_REPORT' THEN
  IF NOT (s6l_prior_revision(p)='stored-import-evaluator-v8' OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) OR s->>'freshness'<>'FRESH' OR NEW.ordinal IS NULL THEN RAISE EXCEPTION 'S6j invalid Lighthouse evidence';END IF;
  -- Same-transaction run guard has revalidated the complete receipt and digest.
  SELECT pr.receipt INTO payload
   FROM s3_lighthouse_report_import imp JOIN s3_lighthouse_report_preview pr ON (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.raw_file_sha256)=(imp.workspace_id,imp.project_id,imp.preview_id,imp.config_version_id,imp.raw_file_sha256)
   WHERE (imp.workspace_id,imp.project_id,imp.id,imp.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND pr.confirm_existing_owner_report AND imp.created_by=pr.created_by
    AND imp.preview_hash=pr.preview_hash AND imp.preview_hash=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND THEN RAISE EXCEPTION 'S6j invalid Lighthouse evidence snapshot';END IF;
  IF NEW.kind='LIGHTHOUSE_RESOURCE' AND NEW.ordinal BETWEEN 1 AND 1500 THEN
   audit_order:=(NEW.ordinal-1)/500+1;original_ordinal:=(NEW.ordinal-1)%500+1;
   audit_row:=payload->'audits'->(audit_order-1);
   IF audit_row->>'state' IS DISTINCT FROM 'MEASURED' OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(audit_row->'items') j WHERE (j->>'ordinal')::int=original_ordinal AND (j->>'wastedBytes')::numeric>0) THEN RAISE EXCEPTION 'S6j invalid Lighthouse resource ordinal';END IF;
  ELSIF NEW.kind='LIGHTHOUSE_AUDIT' AND NEW.ordinal BETWEEN 1 AND 3 THEN
   IF payload->'audits'->(NEW.ordinal-1)->>'state' IS DISTINCT FROM 'MEASURED' THEN RAISE EXCEPTION 'S6j invalid Lighthouse audit ordinal';END IF;
  ELSE RAISE EXCEPTION 'S6j invalid Lighthouse evidence kind';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='GSC_QUERY_PAGE_DAY_CSV' THEN
  IF NOT (s6l_prior_revision(p)='stored-import-evaluator-v7' OR (s6l_prior_revision(p)='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) OR s->>'freshness'<>'FRESH' OR NEW.kind<>'QUERY_PAGE_DAY' OR NEW.ordinal IS NULL THEN RAISE EXCEPTION 'S6i invalid joint evidence';END IF;
  -- The run insertion in this same transaction independently verified the whole receipt/digest.
  -- Re-read only the exact immutable selected row here; result guard re-derives entire groups independently.
  SELECT pr.receipt->'rows'->(NEW.ordinal-1) INTO joint_row
   FROM s3_gsc_joint_import imp JOIN s3_gsc_joint_preview pr ON (pr.workspace_id,pr.project_id,pr.id)=(imp.workspace_id,imp.project_id,imp.preview_id)
   WHERE (imp.workspace_id,imp.project_id,imp.id,pr.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND imp.preview_hash=pr.preview_hash AND imp.preview_hash=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND OR NEW.ordinal<1 OR (joint_row->>'ordinal')::int IS DISTINCT FROM NEW.ordinal OR coalesce((joint_row->>'impressions')::numeric,0)<=0
  THEN RAISE EXCEPTION 'S6i invalid joint evidence ordinal or snapshot';END IF;
  RETURN NEW;
 END IF;
 payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,NEW.source,NEW.import_id,p.created_at,p.max_age_days,false)->'receipt';
 IF NEW.source='CANONRY_GRAPH' THEN
  IF s6h_legacy_revision(p)<>'stored-import-evaluator-v5' OR s->>'freshness'<>'FRESH' OR NEW.kind NOT IN ('PAGE','EDGE') THEN RAISE EXCEPTION 'S6e invalid graph evidence';END IF;
  arr:=CASE NEW.kind WHEN 'PAGE' THEN payload->'pages' ELSE payload->'edges' END;
 ELSIF NEW.source='GSC_PAGE_CSV' THEN
  IF s6h_legacy_revision(p) NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6b manual evidence requires v2';END IF;
  IF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
  ELSIF NEW.kind='PAGE' THEN arr:=payload->'rows';
  ELSE RAISE EXCEPTION 'S6b invalid manual evidence kind';END IF;
 ELSIF NEW.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
  IF s6h_legacy_revision(p) NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6c manual evidence requires v3';END IF;
  IF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
  ELSIF (NEW.source='GSC_QUERY_CSV' AND NEW.kind='QUERY') OR (NEW.source IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') AND NEW.kind='LANDING') THEN arr:=payload->'rows';
  ELSE RAISE EXCEPTION 'S6c invalid manual evidence kind';END IF;
 ELSIF NEW.kind='PAGE' THEN arr:=payload->'pages';ELSIF NEW.kind='ISSUE' THEN arr:=payload->'issues';ELSIF NEW.kind='SUMMARY' AND NEW.source='OPENSEO' THEN arr:=payload->'summary';
 ELSIF NEW.kind='CRAWL' AND NEW.source IN ('CRAWLSEO','CANONRY','OPENSEO') AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='OBSERVATION' AND NEW.source='ELMO' AND jsonb_typeof(payload->'observation')='object' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSE RAISE EXCEPTION 'S6 unsupported evidence kind';END IF;
 IF NEW.ordinal IS NULL OR jsonb_typeof(arr) IS DISTINCT FROM 'array' OR NEW.ordinal>jsonb_array_length(arr) THEN RAISE EXCEPTION 'S6 invalid evidence ordinal';END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE ev jsonb;DECLARE n int;DECLARE e s6_stored_evidence%ROWTYPE;DECLARE src jsonb;DECLARE data jsonb;DECLARE row_data jsonb;DECLARE page_hashes text[]:='{}';DECLARE issue_hashes text[]:='{}';DECLARE witnessed boolean:=false;DECLARE manual_hashes text[]:='{}';DECLARE candidate_hashes text[]:='{}';DECLARE manual_present boolean:=false;DECLARE current_rows jsonb:='{}';DECLARE baseline_rows jsonb:='{}';DECLARE curr jsonb;DECLARE base jsonb;DECLARE k text;DECLARE lower_found boolean:=false;DECLARE query_present boolean:=false;DECLARE eligible_count int:=0;DECLARE lower_count int:=0;DECLARE kept_lower_count int:=0;DECLARE current_payload jsonb;DECLARE baseline_payload jsonb;DECLARE compatible boolean:=false;DECLARE expected jsonb;DECLARE actual_refs jsonb;DECLARE legacy_revision text;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);legacy_revision:=s6h_legacy_revision(p);
 IF NEW.catalog_version<>p.catalog_version OR NOT p.rule_ids ? NEW.rule_id THEN RAISE EXCEPTION 'S6 rule not selected';END IF;
 IF NOT s1_fixture_code_list_valid(NEW.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(NEW.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$') OR jsonb_array_length(NEW.reason_codes)<1 OR jsonb_typeof(NEW.evidence_ids)<>'array' OR jsonb_array_length(NEW.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.evidence_ids))<>jsonb_array_length(NEW.evidence_ids) OR NEW.matched_evidence_count<>jsonb_array_length(NEW.evidence_ids)+NEW.omitted_evidence_count THEN RAISE EXCEPTION 'S6 invalid result shape';END IF;
 n:=jsonb_array_length(NEW.evidence_ids);
 IF p.evaluator_revision='stored-import-evaluator-v14' AND s6p_rule(NEW.rule_id) THEN PERFORM s6p_rule_proof(p,NEW);RETURN NEW;END IF;
 IF NEW.serp_witness_groups IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='SERP_ADVANCED_OWNER') THEN RAISE EXCEPTION 'S6p SERP witness only for selected V14 family';END IF;
 IF s6p_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v13' AND s6o_rule(NEW.rule_id) THEN PERFORM s6o_rule_proof(p,NEW);RETURN NEW;END IF;
 IF NEW.canonry_issue_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6o Canonry groups require V13 selected family';END IF;
 IF s6p_browser_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') AND s6n_browser_rule(s6p_browser_revision(p.evaluator_revision,p.rule_ids),NEW.rule_id) THEN
  PERFORM s6m_rule_proof(p,NEW);
  RETURN NEW;
 END IF;
 IF NEW.browser_witness_groups IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='BROWSER_COMPARISON_REPORT') THEN RAISE EXCEPTION 'S6m browser witness only for selected V11 family';END IF;
 IF s6m_prior_revision(p)='stored-import-evaluator-v10' AND NEW.rule_id='F-17' THEN
  expected:=s6l_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS NOT NULL OR NEW.joint_witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6l exact retained Elmo same-response witness required';END IF;
  RETURN NEW;
 END IF;
 IF s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_new_rule(NEW.rule_id) THEN
  expected:=s6k_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS NOT NULL OR NEW.joint_witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6k exact retained GA4 session-source witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF (s6l_prior_revision(p)='stored-import-evaluator-v8' OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) AND s6j_new_rule(NEW.rule_id) THEN
  expected:=s6j_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS NOT NULL OR NEW.joint_witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6j exact whole retained Lighthouse diagnostic required';END IF;
  RETURN NEW;
 END IF;
 IF (s6l_prior_revision(p)='stored-import-evaluator-v7' OR (s6l_prior_revision(p)='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) AND s6i_new_rule(NEW.rule_id) THEN
  expected:=s6i_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.joint_witness_groups IS DISTINCT FROM expected->'jointWitnessGroups' OR NEW.witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6i exact whole retained joint witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF NEW.joint_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6i joint witnesses only for new selected rules';END IF;
 IF (s6l_prior_revision(p)='stored-import-evaluator-v6' OR (s6l_prior_revision(p)='stored-import-evaluator-v7' AND s6i_legacy_revision(p.rule_ids,p.sources,true)='stored-import-evaluator-v6') OR (s6l_prior_revision(p)='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,false,true)='stored-import-evaluator-v6') OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,false,true)='stored-import-evaluator-v6')) AND s6h_new_rule(NEW.rule_id) THEN
  expected:=s6h_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS DISTINCT FROM expected->'witnessGroups' THEN RAISE EXCEPTION 'S6h exact whole retained graph witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF NEW.witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6h witness witness_list only for new selected rules';END IF;
 IF NOT (s6_supported_rule(NEW.rule_id) OR (legacy_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='M-X7') OR (legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id IN ('N-07','N-11')) OR (legacy_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id)) OR (legacy_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id))) THEN
  IF NEW.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR n<>0 OR NEW.matched_evidence_count<>0 THEN RAISE EXCEPTION 'S6 unsupported verdict';END IF;
 ELSIF NEW.status<>'COMPLETED' THEN RAISE EXCEPTION 'S6 supported result status';END IF;
 IF NEW.verdict IN ('FAIL','PARTIAL') AND n=0 OR NEW.verdict='NO_DATA' AND (n<>0 OR NEW.matched_evidence_count<>0) THEN RAISE EXCEPTION 'S6 evidence completeness';END IF;
 IF legacy_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id) THEN
  expected:=s6e_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n THEN RAISE EXCEPTION 'S6e exact retained graph witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF legacy_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id) THEN
  expected:=s6d_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n THEN RAISE EXCEPTION 'S6d exact retained provider witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 FOR ev IN SELECT j FROM jsonb_array_elements(NEW.evidence_ids) j LOOP
  SELECT * INTO e FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,(ev#>>'{}')::uuid);
  IF NOT FOUND THEN RAISE EXCEPTION 'S6 cross-run evidence';END IF;
  IF e.source='GA4_AI_REFERRAL_CSV' THEN RAISE EXCEPTION 'S6k GA4 session-source evidence isolated to selected rule';END IF;
  IF e.source='LIGHTHOUSE_REPORT' THEN RAISE EXCEPTION 'S6j Lighthouse evidence isolated to selected diagnostic';END IF;
  IF e.source='GSC_QUERY_PAGE_DAY_CSV' THEN RAISE EXCEPTION 'S6i joint evidence isolated to selected joint rule';END IF;
  IF e.source='CANONRY_GRAPH' THEN RAISE EXCEPTION 'S6e graph evidence isolated to selected graph rule';END IF;
  IF NEW.rule_id='N-07' AND e.source<>'GSC_QUERY_CSV' OR NEW.rule_id='N-11' AND e.source NOT IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c incompatible rule evidence';END IF;
  IF e.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
   IF legacy_revision NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('A-16','N-07','N-11') THEN RAISE EXCEPTION 'S6c unverified manual evidence cannot support this result';END IF;
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE WHEN e.kind IN ('QUERY','LANDING') THEN data->'rows'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='A-16' THEN
    IF e.kind<>'SUMMARY' OR NOT (NEW.reason_codes ? CASE WHEN e.source='GA4_LANDING_BASELINE_CSV' THEN 'OWNER_DECLARED_BASELINE_PERIOD' WHEN src->>'freshness'='FRESH' THEN 'OWNER_DECLARED_REPORT_FRESH' WHEN src->>'freshness'='STALE' THEN 'OWNER_DECLARED_REPORT_STALE' ELSE 'OWNER_DECLARED_REPORT_UNVERIFIED' END) THEN RAISE EXCEPTION 'S6c report age reason mismatch';END IF;
   ELSIF NEW.rule_id='N-07' THEN
    IF e.source<>'GSC_QUERY_CSV' OR src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' OR src->'ownerDeclaredFinal' IS DISTINCT FROM 'true'::jsonb OR (src->>'endDate')::date-(src->>'startDate')::date<>27 THEN RAISE EXCEPTION 'S6c unsuitable query declaration';END IF;
    IF e.kind='QUERY' THEN
     IF row_data->'n07Candidate' IS DISTINCT FROM 'true'::jsonb OR coalesce((row_data->>'impressions')::numeric,0)<100 OR coalesce((row_data->>'position')::numeric,0) NOT BETWEEN 4 AND 20 OR NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY' OR NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY' THEN RAISE EXCEPTION 'S6c invalid query candidate';END IF;
    ELSIF e.kind='SUMMARY' THEN
     IF NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY' OR NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY' OR EXISTS(SELECT 1 FROM jsonb_array_elements(data->'rows') j WHERE j->'n07Candidate'='true'::jsonb AND coalesce((j->>'impressions')::numeric,0)>=100) THEN RAISE EXCEPTION 'S6c query sample contradicted';END IF;
    ELSE RAISE EXCEPTION 'S6c query kind mismatch';END IF;
    query_present:=true;
   ELSE
    IF e.source NOT IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') OR e.kind<>'LANDING' OR row_data->>'landingKind' IS DISTINCT FROM 'PATH' OR coalesce((row_data->>'sessions')::numeric,0)<=0 OR NOT s3f_sha(row_data->'landingPathSha256') THEN RAISE EXCEPTION 'S6c invalid landing row';END IF;
    k:=row_data->>'landingPathSha256';
    IF e.source='GA4_LANDING_CURRENT_CSV' THEN current_rows:=current_rows||jsonb_build_object(k,row_data->'sessions');ELSE baseline_rows:=baseline_rows||jsonb_build_object(k,row_data->'sessions');END IF;
   END IF;
  ELSIF e.source='GSC_PAGE_CSV' THEN
   IF legacy_revision NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('M-X7','M-06','M-34','M-35','A-16') THEN RAISE EXCEPTION 'S6b unverified manual evidence cannot support this result';END IF;
   manual_present:=true;
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE WHEN e.kind='PAGE' THEN data->'rows'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='A-16' THEN
    IF e.kind<>'SUMMARY' OR NOT (NEW.reason_codes ? CASE src->>'freshness' WHEN 'FRESH' THEN 'OWNER_DECLARED_REPORT_FRESH' WHEN 'STALE' THEN 'OWNER_DECLARED_REPORT_STALE' ELSE 'OWNER_DECLARED_REPORT_UNVERIFIED' END) THEN RAISE EXCEPTION 'S6b manual age reason mismatch';END IF;
   ELSIF NEW.rule_id='M-X7' AND e.kind='SUMMARY' THEN
    IF src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' OR NOT NEW.reason_codes ? 'OWNER_DECLARED_SAMPLE_ONLY' THEN RAISE EXCEPTION 'S6b manual sample reason mismatch';END IF;
   ELSE
    IF e.kind<>'PAGE' OR src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' THEN RAISE EXCEPTION 'S6b unsuitable manual row';END IF;
    IF NEW.rule_id='M-X7' AND (NOT NEW.reason_codes ? 'OWNER_DECLARED_PAGE_OPPORTUNITY' OR coalesce((row_data->>'impressions')::numeric,0)<100 OR coalesce((row_data->>'position')::numeric,0) NOT BETWEEN 4 AND 20) THEN RAISE EXCEPTION 'S6b unsupported opportunity';
    ELSIF NEW.rule_id='M-06' AND (NOT NEW.reason_codes ? 'OWNER_DECLARED_HISTORICAL_LANDING' OR coalesce((row_data->>'clicks')::numeric,0)<=0) THEN RAISE EXCEPTION 'S6b unsupported landing';
    ELSIF NEW.rule_id IN ('M-34','M-35') THEN
     IF NOT NEW.reason_codes ? 'OWNER_DECLARED_IMPRESSION_CANDIDATE' OR coalesce((row_data->>'impressions')::numeric,0)<=0 THEN RAISE EXCEPTION 'S6b unsupported impression candidate';END IF;
     manual_hashes:=array_append(manual_hashes,row_data->>'urlSha256');
    END IF;
   END IF;
  ELSIF legacy_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.verdict='PARTIAL' AND NEW.rule_id IN ('M-34','M-35') AND e.kind='ISSUE' AND e.source IN ('CRAWLSEO','OPENSEO') THEN
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=data->'issues'->(e.ordinal-1);
   IF src->>'freshness'='FRESH' AND row_data->>'sameDomain'='true' AND
    ((e.source='CRAWLSEO' AND (CASE NEW.rule_id WHEN 'M-34' THEN row_data->>'type' IN ('MISSING_TITLE','DUPLICATE_TITLE') ELSE row_data->>'type' IN ('MISSING_DESCRIPTION','DUPLICATE_DESCRIPTION') END))
    OR (e.source='OPENSEO' AND (CASE NEW.rule_id WHEN 'M-34' THEN row_data->>'issueType' IN ('missing-title','duplicate-title') ELSE row_data->>'issueType' IN ('missing-meta-description','duplicate-meta-description') END))) THEN candidate_hashes:=array_append(candidate_hashes,row_data->>'urlSha256');END IF;
  END IF;
  IF NEW.verdict='FAIL' THEN
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   IF NEW.rule_id<>'A-16' AND src->>'freshness'<>'FRESH' THEN RAISE EXCEPTION 'S6 stale source failure';END IF;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE e.kind WHEN 'PAGE' THEN data->'pages'->(e.ordinal-1) WHEN 'ISSUE' THEN data->'issues'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='M-05' THEN
    IF e.source<>'OPENSEO' OR e.kind<>'ISSUE' OR row_data->>'sameDomain'<>'true' OR row_data->>'issueType' NOT IN ('redirect-chain','redirect-loop') THEN RAISE EXCEPTION 'S6 missing redirect witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-06' THEN
    IF e.source NOT IN ('CANONRY','OPENSEO') OR e.kind<>'PAGE' OR row_data->>'sameDomain'<>'true' OR NOT p.important_url_sha256 ? (row_data->>'urlSha256') OR NOT (coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) IN (404,410,429) OR coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) BETWEEN 500 AND 599) THEN RAISE EXCEPTION 'S6 missing important URL HTTP error witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-33' THEN
    IF e.source<>'OPENSEO' OR row_data->>'sameDomain'<>'true' THEN RAISE EXCEPTION 'S6 missing H1 witness';END IF;
    IF e.kind='PAGE' AND row_data->>'fetchClass'='OK' AND (row_data->>'statusCode')::int=200 AND (row_data->>'h1Count')::int=0 THEN page_hashes:=array_append(page_hashes,row_data->>'urlSha256');
    ELSIF e.kind='ISSUE' AND row_data->>'issueType'='missing-h1' THEN issue_hashes:=array_append(issue_hashes,row_data->>'urlSha256');
    ELSE RAISE EXCEPTION 'S6 invalid H1 witness';END IF;
   ELSIF NEW.rule_id='M-77' THEN
    IF e.source<>'CANONRY' OR e.kind<>'CRAWL' OR data#>>'{crawl,hasCrawlData}'<>'true' OR data#>>'{crawl,complete}'<>'false' THEN RAISE EXCEPTION 'S6 missing incomplete crawl witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='A-16' THEN
    IF e.source NOT IN ('CRAWLSEO','CANONRY','OPENSEO') OR e.kind<>'CRAWL' THEN RAISE EXCEPTION 'S6 invalid source coverage witness';END IF;
    IF (NEW.reason_codes ? 'SOURCE_STALE' AND src->>'freshness'='STALE') OR (NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT' AND
      (CASE e.source WHEN 'CRAWLSEO' THEN data->>'coverage' IN ('PARTIAL_LIMIT','PARTIAL_INCONSISTENT_COUNTS')
       WHEN 'OPENSEO' THEN jsonb_array_length(data->'crawlStopTypes')>0 OR data#>>'{pagesCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issuesCoverage,state}'='PARTIAL_LIMIT'
       ELSE (data#>>'{crawl,hasCrawlData}'='true' AND data#>>'{crawl,complete}'='false') OR data#>>'{pageCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issueListCoverage,state}'='PARTIAL_LIMIT' END)) THEN witnessed:=true;
    ELSE RAISE EXCEPTION 'S6 source not stale or limited';END IF;
   END IF;
  END IF;
 END LOOP;
 IF legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-07' THEN
  SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GSC_QUERY_CSV';
  compatible:=src IS NOT NULL AND src->>'freshness'='FRESH' AND src->>'searchType'='WEB' AND src->>'scope'='OVERALL'
    AND src->'ownerDeclaredFinal'='true'::jsonb AND (src->>'endDate')::date-(src->>'startDate')::date=27;
  IF compatible IS TRUE THEN
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GSC_QUERY_CSV',(src->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   SELECT count(*)::int INTO eligible_count FROM jsonb_array_elements(data->'rows') j WHERE j->'n07Candidate'='true'::jsonb AND coalesce((j->>'impressions')::numeric,0)>=100;
   IF NEW.verdict<>'PARTIAL' OR NOT query_present OR NEW.matched_evidence_count<>greatest(1,eligible_count) OR n<>least(100,greatest(1,eligible_count))
    OR (eligible_count>0 AND NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY') OR (eligible_count=0 AND NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY') THEN
    RAISE EXCEPTION 'S6c exact retained query aggregate required';END IF;
  ELSIF NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S6c query declaration is not eligible';END IF;
 END IF;
 IF legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-11' THEN
  SELECT j INTO curr FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GA4_LANDING_CURRENT_CSV';
  SELECT j INTO base FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GA4_LANDING_BASELINE_CSV';
  compatible:=NOT (curr IS NULL OR base IS NULL OR curr->>'importId'=base->>'importId' OR curr->>'freshness'<>'FRESH' OR base->>'freshness' NOT IN ('FRESH','STALE')
   OR (curr->>'endDate')::date-(curr->>'startDate')::date<>27 OR (base->>'endDate')::date-(base->>'startDate')::date<>27
   OR (base->>'endDate')::date+1<>(curr->>'startDate')::date
   OR curr->>'propertyIdSha256' IS DISTINCT FROM base->>'propertyIdSha256' OR curr->>'originSha256' IS DISTINCT FROM base->>'originSha256'
   OR curr->>'expectedOrigin' IS DISTINCT FROM base->>'expectedOrigin' OR curr->>'propertyTimezone' IS DISTINCT FROM base->>'propertyTimezone'
   OR curr->>'configVersionId' IS DISTINCT FROM base->>'configVersionId'
   OR curr->>'thresholding' IS DISTINCT FROM 'NOT_APPLIED' OR curr->>'sampling' IS DISTINCT FROM 'NOT_APPLIED'
   OR base->>'thresholding' IS DISTINCT FROM 'NOT_APPLIED' OR base->>'sampling' IS DISTINCT FROM 'NOT_APPLIED'
   OR curr->>'sessionSource' IS DISTINCT FROM 'google' OR base->>'sessionSource' IS DISTINCT FROM 'google'
   OR curr->>'sessionMedium' IS DISTINCT FROM 'organic' OR base->>'sessionMedium' IS DISTINCT FROM 'organic'
   OR curr->'confirmSingleWebHostname' IS DISTINCT FROM 'true'::jsonb OR base->'confirmSingleWebHostname' IS DISTINCT FROM 'true'::jsonb
   OR curr->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb OR base->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb);
  IF compatible IS TRUE THEN
   current_payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GA4_LANDING_CURRENT_CSV',(curr->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   baseline_payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GA4_LANDING_BASELINE_CSV',(base->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   -- Bounded exact intersection of retained positive PATH rows, not unseen report population.
   SELECT count(*)::int,count(*) FILTER (WHERE (a.value->>'sessions')::numeric<(b.value->>'sessions')::numeric)::int INTO eligible_count,lower_count
    FROM jsonb_array_elements(current_payload->'rows') a(value) JOIN jsonb_array_elements(baseline_payload->'rows') b(value)
     ON a.value->>'landingPathSha256'=b.value->>'landingPathSha256'
    WHERE a.value->>'landingKind'='PATH' AND b.value->>'landingKind'='PATH' AND (a.value->>'sessions')::numeric>0 AND (b.value->>'sessions')::numeric>0;
  ELSE eligible_count:=0;END IF;
  IF eligible_count=0 THEN
   IF NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S6c no compatible positive retained GA4 pairs';END IF;
  ELSE
   IF NEW.verdict<>'PARTIAL' OR current_rows='{}'::jsonb OR (SELECT array_agg(key ORDER BY key) FROM jsonb_each(current_rows)) IS DISTINCT FROM (SELECT array_agg(key ORDER BY key) FROM jsonb_each(baseline_rows))
    OR NEW.matched_evidence_count<>2*eligible_count OR n<>least(100,2*eligible_count) THEN RAISE EXCEPTION 'S6c exact retained GA4 pair aggregate required';END IF;
   FOR k IN SELECT key FROM jsonb_each(current_rows) LOOP
    IF (current_rows->>k)::numeric<(baseline_rows->>k)::numeric THEN kept_lower_count:=kept_lower_count+1;END IF;
   END LOOP;
   IF kept_lower_count<>least(50,lower_count) THEN RAISE EXCEPTION 'S6c lower retained GA4 pairs must be prioritized';END IF;
   IF lower_count>0 THEN
    IF NOT NEW.reason_codes ? 'OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS' OR NEW.reason_codes ? 'OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS' THEN RAISE EXCEPTION 'S6c lower retained mismatch';END IF;
   ELSIF NOT NEW.reason_codes ? 'OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS' OR NEW.reason_codes ? 'OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS' THEN RAISE EXCEPTION 'S6c comparable retained mismatch';END IF;
  END IF;
 END IF;
 IF NEW.rule_id='M-X7' AND NEW.verdict='PARTIAL' AND NOT manual_present THEN RAISE EXCEPTION 'S6b opportunity requires manual evidence';END IF;
 IF cardinality(manual_hashes)>0 AND NOT (manual_hashes<@candidate_hashes) THEN RAISE EXCEPTION 'S6b manual candidate requires matching retained issue';END IF;
 IF NEW.rule_id='M-33' AND page_hashes&&issue_hashes THEN witnessed:=true;END IF;
 IF NEW.verdict='FAIL' AND (NOT witnessed OR NOT ((NEW.rule_id='M-05' AND NEW.reason_codes ? 'REDIRECT_CHAIN_OR_LOOP') OR (NEW.rule_id='M-06' AND NEW.reason_codes ? 'IMPORTANT_URL_HTTP_ERROR') OR (NEW.rule_id='M-33' AND NEW.reason_codes ? 'MISSING_H1_ON_LOADED_PAGE') OR (NEW.rule_id='M-77' AND NEW.reason_codes ? 'CANONRY_CRAWL_INCOMPLETE') OR (NEW.rule_id='A-16' AND (NEW.reason_codes ? 'SOURCE_STALE' OR NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT')))) THEN RAISE EXCEPTION 'S6 unsupported failure reason';END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6m_run_proof(w uuid,pid uuid,run_id uuid) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE pl s6_stored_plan%ROWTYPE;rr s6_stored_run%ROWTYPE;r s6_stored_rule_result%ROWTYPE;ev s6_stored_evidence%ROWTYPE;
DECLARE src jsonb;expected jsonb;actual_refs jsonb;legacy_revision text;effective text;n int;legacy_cap int;legacy_n int;browser_n int;serp_n int;
BEGIN
 SELECT * INTO rr FROM s6_stored_run WHERE (workspace_id,project_id,id)=(w,pid,run_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S6m run unavailable';END IF;
 SELECT * INTO pl FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(w,pid,rr.plan_id);
 IF NOT FOUND OR pl.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') OR s6m_plan_proof(pl) IS NOT TRUE
 OR rr.created_by IS DISTINCT FROM pl.created_by OR rr.plan_hash IS DISTINCT FROM pl.plan_hash OR rr.status IS DISTINCT FROM 'COMPLETED_PARTIAL'
 OR rr.request_sha256 IS DISTINCT FROM encode(sha256(convert_to(jsonb_build_object('planId',pl.id,'planHash',pl.plan_hash)::text,'UTF8')),'hex')
 OR NOT isfinite(rr.created_at) OR rr.created_at>clock_timestamp() OR rr.created_at<pl.created_at OR rr.created_at>=pl.expires_at OR rr.finished_at IS DISTINCT FROM rr.created_at
 THEN RAISE EXCEPTION 'S6m run envelope';END IF;
 effective:=s6l_prior_revision(pl);legacy_revision:=s6h_legacy_revision(pl);
 legacy_cap:=CASE WHEN effective='stored-import-evaluator-v9' THEN 3600 ELSE 3500 END;
 SELECT count(*) FILTER(WHERE source NOT IN ('BROWSER_COMPARISON_REPORT','SERP_ADVANCED_OWNER'))::int,count(*) FILTER(WHERE source='BROWSER_COMPARISON_REPORT')::int,count(*) FILTER(WHERE source='SERP_ADVANCED_OWNER')::int INTO legacy_n,browser_n,serp_n FROM s6_stored_evidence WHERE (workspace_id,project_id,s6_stored_evidence.run_id)=(w,pid,rr.id);
 IF legacy_n>legacy_cap OR browser_n>200 OR serp_n>300 OR (serp_n>0 AND (pl.evaluator_revision<>'stored-import-evaluator-v14' OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER'))) OR (browser_n>0 AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT')) THEN RAISE EXCEPTION 'S6m distinct evidence partition cap';END IF;
 IF (SELECT count(*) FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id))<>jsonb_array_length(pl.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) AND NOT pl.rule_ids ? x.rule_id)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) AND x.evidence_ids ? e.id::text))
 THEN RAISE EXCEPTION 'S6m incomplete exact rule/evidence union';END IF;
 FOR ev IN SELECT * FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) LOOP
  SELECT j INTO src FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'=ev.source AND (j->>'importId')::uuid=ev.import_id;
  IF NOT FOUND OR ev.normalized_sha256 IS DISTINCT FROM src->>'normalizedSha256' THEN RAISE EXCEPTION 'S6m unbound historical evidence';END IF;
 END LOOP;
 FOR r IN SELECT * FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) LOOP
  IF r.catalog_version IS DISTINCT FROM pl.catalog_version OR NOT s1_fixture_code_list_valid(r.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(r.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$')
   OR jsonb_typeof(r.evidence_ids) IS DISTINCT FROM 'array' OR jsonb_array_length(r.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(r.evidence_ids))<>jsonb_array_length(r.evidence_ids)
   OR r.matched_evidence_count<>jsonb_array_length(r.evidence_ids)+r.omitted_evidence_count THEN RAISE EXCEPTION 'S6m historical result shape';END IF;
  n:=jsonb_array_length(r.evidence_ids);
  IF pl.evaluator_revision='stored-import-evaluator-v14' AND s6p_rule(r.rule_id) THEN PERFORM s6p_rule_proof(pl,r);CONTINUE;END IF;
  IF r.serp_witness_groups IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='SERP_ADVANCED_OWNER') THEN RAISE EXCEPTION 'S6p unexpected SERP witness in prior rule';END IF;
  IF s6p_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v13' AND s6o_rule(r.rule_id) THEN PERFORM s6o_rule_proof(pl,r);CONTINUE;END IF;
  IF r.canonry_issue_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6o unexpected group for prior rule';END IF;
  IF s6n_browser_rule(s6p_browser_revision(pl.evaluator_revision,pl.rule_ids),r.rule_id) THEN PERFORM s6m_rule_proof(pl,r);CONTINUE;END IF;
  IF r.browser_witness_groups IS NOT NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='BROWSER_COMPARISON_REPORT') THEN RAISE EXCEPTION 'S6m browser witness in old rule';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
    FROM jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(w,pid,rr.id,ids.id::uuid);
  IF jsonb_array_length(actual_refs)<>n THEN RAISE EXCEPTION 'S6m missing/cross-run legacy evidence';END IF;
  expected:=NULL;
  IF r.rule_id='F-17' AND s6m_prior_revision(pl)='stored-import-evaluator-v10' THEN expected:=s6l_expected(pl,r.rule_id);
  ELSIF s6k_new_rule(r.rule_id) THEN expected:=s6k_expected(pl,r.rule_id);
  ELSIF s6j_new_rule(r.rule_id) THEN expected:=s6j_expected(pl,r.rule_id);
  ELSIF s6i_new_rule(r.rule_id) THEN expected:=s6i_expected(pl,r.rule_id);
  ELSIF s6h_new_rule(r.rule_id) THEN expected:=s6h_expected(pl,r.rule_id);
  ELSIF s6e_new_rule(r.rule_id) AND legacy_revision='stored-import-evaluator-v5' THEN expected:=s6e_expected(pl,r.rule_id);
  ELSIF s6d_new_rule(r.rule_id) AND legacy_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') THEN expected:=s6d_expected(pl,r.rule_id);
  END IF;
  IF expected IS NOT NULL THEN
   IF r.status<>'COMPLETED' OR r.complete OR r.verdict IS DISTINCT FROM expected->>'verdict' OR r.reason_codes IS DISTINCT FROM expected->'reasonCodes'
    OR r.missing_sources IS DISTINCT FROM expected->'missingSources' OR r.matched_evidence_count IS DISTINCT FROM (expected->>'matched')::int
    OR r.omitted_evidence_count IS DISTINCT FROM coalesce((expected->>'omitted')::int,0) OR actual_refs IS DISTINCT FROM expected->'refs'
    OR r.witness_groups IS DISTINCT FROM expected->'witnessGroups' OR r.joint_witness_groups IS DISTINCT FROM expected->'jointWitnessGroups'
    THEN RAISE EXCEPTION 'S6m legacy exact witness drift';END IF;
  ELSE
   -- Keep V1-3 generic output semantics and guards; Java also verifies its prior recorded projection.
   IF r.witness_groups IS NOT NULL OR r.joint_witness_groups IS NOT NULL OR r.complete THEN RAISE EXCEPTION 'S6m unexpected legacy group';END IF;
   IF NOT (s6_supported_rule(r.rule_id) OR (legacy_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND r.rule_id='M-X7') OR (legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND r.rule_id IN ('N-07','N-11'))) THEN
    IF r.status<>'SKIPPED' OR r.verdict<>'NO_DATA' OR n<>0 OR r.matched_evidence_count<>0 THEN RAISE EXCEPTION 'S6m unsupported historical verdict';END IF;
   ELSIF r.status<>'COMPLETED' THEN RAISE EXCEPTION 'S6m historical result status';END IF;
   IF (r.verdict IN ('FAIL','PARTIAL') AND n=0) OR (r.verdict='NO_DATA' AND (n<>0 OR r.matched_evidence_count<>0)) THEN RAISE EXCEPTION 'S6m legacy result completeness';END IF;
  END IF;
 END LOOP;
 RETURN true;
EXCEPTION WHEN OTHERS THEN
 IF SQLERRM='INVALID_STORED_SOURCE' OR SQLERRM='SOURCE_IMPORT_UNAVAILABLE' THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_RESULT';
END $$;

CREATE OR REPLACE FUNCTION s6_run_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;
BEGIN
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14') THEN PERFORM s6m_run_proof(NEW.workspace_id,NEW.project_id,NEW.id);RETURN NULL;END IF;
 IF (SELECT count(*) FROM s6_stored_rule_result WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))<>jsonb_array_length(p.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result rr WHERE (rr.workspace_id,rr.project_id,rr.run_id)=(e.workspace_id,e.project_id,e.run_id) AND rr.evidence_ids ? e.id::text))
 OR (p.evaluator_revision='stored-import-evaluator-v10' AND s6l_prior_revision(p)<>'stored-import-evaluator-v9' AND (SELECT count(*) FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))>3500)
 OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND (SELECT count(*) FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))>3600)
 THEN RAISE EXCEPTION 'S6 incomplete atomic run';END IF;RETURN NULL;
END $$;

REVOKE EXECUTE ON FUNCTION s6p_rule(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_residual_rules(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_residual_sources(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_outer_revision(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_browser_revision(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_legacy_rules(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_legacy_sources(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_declared_project_host_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_serp_advanced_source_data(uuid,uuid,uuid,text,uuid,timestamptz,int,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_serp_rows(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_expected(s6_stored_plan,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_resolve_groups(s6_stored_plan,uuid,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6p_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM PUBLIC;
