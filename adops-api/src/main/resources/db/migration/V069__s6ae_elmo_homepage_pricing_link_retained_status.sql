-- V069 retained homepage pricing-link reported status. Existing immutable Elmo manifest proof is reused.
-- V28 only; prior residual source/plan/run guards remain authoritative. No new source or table.
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_graph_policies_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_graph_policies_check CHECK(jsonb_typeof(graph_policies)='array' AND jsonb_array_length(graph_policies)<=CASE WHEN evaluator_revision IN ('stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN 5 ELSE 3 END);
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_evaluator_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_evaluator_revision_check CHECK(evaluator_revision IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND (evaluator_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') OR graph_policies='[]'::jsonb));
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_joint_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_joint_revision_check CHECK((evaluator_revision='stored-import-evaluator-v7' OR (evaluator_revision IN ('stored-import-evaluator-v8','stored-import-evaluator-v9','stored-import-evaluator-v10','stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND rule_ids ?| ARRAY['N-05','F-08']))=(joint_policies IS NOT NULL));
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6l_elmo_policy_revision;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6l_elmo_policy_revision CHECK((evaluator_revision='stored-import-evaluator-v10' OR (evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND rule_ids ? 'F-17'))=(elmo_leader_policy IS NOT NULL));
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6ae_v28_required_rule CHECK(evaluator_revision<>'stored-import-evaluator-v28' OR rule_ids ? 'N-26');

CREATE FUNCTION s6ae_prior_outer_revision(revision text,rules jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision<>'stored-import-evaluator-v28' THEN revision
 WHEN rules ? 'M-63' THEN 'stored-import-evaluator-v27'
 WHEN rules ? 'M-56' THEN 'stored-import-evaluator-v26'
 WHEN rules ? 'N-10' THEN 'stored-import-evaluator-v25'
 WHEN rules ? 'M-70' THEN 'stored-import-evaluator-v24'
 WHEN rules ? 'S-02' THEN 'stored-import-evaluator-v23'
 WHEN rules ? 'S-01' THEN 'stored-import-evaluator-v22'
 WHEN rules ? 'M-68' THEN 'stored-import-evaluator-v21'
 WHEN rules ? 'F-06' THEN 'stored-import-evaluator-v20'
 WHEN rules ? 'M-66' THEN 'stored-import-evaluator-v19'
 WHEN rules ? 'M-65' THEN 'stored-import-evaluator-v18'
 WHEN rules ? 'M-07' THEN 'stored-import-evaluator-v17'
 WHEN rules ? 'M-X8' THEN 'stored-import-evaluator-v16'
 WHEN rules ? 'S-12' THEN 'stored-import-evaluator-v15'
 WHEN rules ?| ARRAY['N-44','N-45','N-46'] THEN 'stored-import-evaluator-v14'
 WHEN rules ?| ARRAY['M-76','F-12','N-43'] THEN 'stored-import-evaluator-v13'
 WHEN rules ? 'M-23' THEN 'stored-import-evaluator-v12'
 WHEN rules ?| ARRAY['M-18','M-19','M-25'] THEN 'stored-import-evaluator-v11'
 ELSE 'stored-import-evaluator-v28' END
$$;

CREATE FUNCTION s6ae_residual_sources(revision text,rules jsonb,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision='stored-import-evaluator-v28' AND NOT rules ?| ARRAY['S-01','M-70','N-10','M-56','M-63'] THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(sources) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'ELMO_AUDIT_MANIFEST_OWNER') ELSE sources END
$$;

CREATE FUNCTION s6ae_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision='stored-import-evaluator-v28' THEN rules-'N-26' ELSE rules END
$$;

CREATE FUNCTION s6ae_expected(p s6_stored_plan) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;q jsonb;
DECLARE missing text[]:=ARRAY['ACTUAL_VISIBLE_PRICE_AND_TERMS','APPROVED_BUSINESS_REFERENCE','CONTACT_GUARANTEE_RETURN_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','MARKET_CURRENCY_OFFER_CONCORDANCE','PRICING_LINK_AND_DESTINATION_VERIFICATION','REPRESENTATIVE_PAGE_COVERAGE'];
DECLARE reason text;refs jsonb:='[]';matched int:=0;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision<>'stored-import-evaluator-v28' OR NOT p.rule_ids ? 'N-26' THEN RAISE EXCEPTION 'S6ae authoritative plan binding';END IF;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER';
 IF src IS NOT NULL THEN
  data:=s6y_elmo_audit_manifest_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  q:=data#>'{receipt,checks,34}';
  IF jsonb_array_length(data#>'{receipt,checks}')<>39 OR jsonb_typeof(q) IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(q))<>4 OR q->'ordinal' IS DISTINCT FROM '35'::jsonb OR q->>'checkId' IS DISTINCT FROM 'pricing' OR q->>'group' IS DISTINCT FROM 'understand' OR q->>'reportedStatus' IS NULL OR q->>'reportedStatus' NOT IN ('warn','pass','fail','not_checked','info') THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN
  reason:='FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED';missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');
 ELSIF q->>'reportedStatus' NOT IN ('info','pass','warn') THEN
  reason:='NO_RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS';missing:=array_append(missing,'RETAINED_REPORTED_HOMEPAGE_PRICING_LINK_STATUS');
 ELSE
  reason:='RETAINED_ELMO_HOMEPAGE_PRICING_LINK_STATUS';matched:=1;
  refs:=jsonb_build_array(jsonb_build_object('source','ELMO_AUDIT_MANIFEST_OWNER','importId',src->>'importId','kind','ELMO_AUDIT_MANIFEST_ROW','ordinal',35));
 END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN matched=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',matched,'omitted',0,'refs',refs);
END $$;

CREATE FUNCTION s6ae_rule_proof(p s6_stored_plan,r s6_stored_rule_result) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE expected jsonb;actual_refs jsonb;
BEGIN
 IF r.rule_id IS DISTINCT FROM 'N-26' THEN RAISE EXCEPTION 'S6ae result rule';END IF;
 expected:=s6ae_expected(p);
 SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
 FROM jsonb_array_elements_text(r.evidence_ids) WITH ORDINALITY ids(id,ordinality)
 JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(r.workspace_id,r.project_id,r.run_id,ids.id::uuid);
 IF r.workspace_id IS DISTINCT FROM p.workspace_id OR r.project_id IS DISTINCT FROM p.project_id OR r.catalog_version IS DISTINCT FROM p.catalog_version
 OR r.status IS DISTINCT FROM 'COMPLETED' OR r.complete IS DISTINCT FROM false OR r.verdict IS DISTINCT FROM expected->>'verdict'
 OR r.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR r.missing_sources IS DISTINCT FROM expected->'missingSources'
 OR r.matched_evidence_count IS DISTINCT FROM (expected->>'matched')::int OR r.omitted_evidence_count IS DISTINCT FROM (expected->>'omitted')::int
 OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs) IS DISTINCT FROM jsonb_array_length(r.evidence_ids)
 OR r.serp_witness_groups IS NOT NULL OR r.witness_groups IS NOT NULL OR r.joint_witness_groups IS NOT NULL OR r.browser_witness_groups IS NOT NULL OR r.canonry_issue_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6ae exact retained reported homepage pricing-link status';END IF;
 RETURN true;
END $$;

CREATE OR REPLACE FUNCTION s6ad_prior_outer_revision(revision text,rules jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE prior_revision text;
BEGIN
 prior_revision:=s6ae_prior_outer_revision(revision,rules);
 RETURN CASE WHEN prior_revision<>'stored-import-evaluator-v27' THEN prior_revision
 WHEN rules ? 'M-56' THEN 'stored-import-evaluator-v26'
 WHEN rules ? 'N-10' THEN 'stored-import-evaluator-v25'
 WHEN rules ? 'M-70' THEN 'stored-import-evaluator-v24'
 WHEN rules ? 'S-02' THEN 'stored-import-evaluator-v23'
 WHEN rules ? 'S-01' THEN 'stored-import-evaluator-v22'
 WHEN rules ? 'M-68' THEN 'stored-import-evaluator-v21'
 WHEN rules ? 'F-06' THEN 'stored-import-evaluator-v20'
 WHEN rules ? 'M-66' THEN 'stored-import-evaluator-v19'
 WHEN rules ? 'M-65' THEN 'stored-import-evaluator-v18'
 WHEN rules ? 'M-07' THEN 'stored-import-evaluator-v17'
 WHEN rules ? 'M-X8' THEN 'stored-import-evaluator-v16'
 WHEN rules ? 'S-12' THEN 'stored-import-evaluator-v15'
 WHEN rules ?| ARRAY['N-44','N-45','N-46'] THEN 'stored-import-evaluator-v14'
 WHEN rules ?| ARRAY['M-76','F-12','N-43'] THEN 'stored-import-evaluator-v13'
 WHEN rules ? 'M-23' THEN 'stored-import-evaluator-v12'
 WHEN rules ?| ARRAY['M-18','M-19','M-25'] THEN 'stored-import-evaluator-v11'
 ELSE 'stored-import-evaluator-v27' END;
END $$;

CREATE OR REPLACE FUNCTION s6ad_residual_sources(revision text,rules jsonb,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN s6ae_prior_outer_revision(revision,rules)='stored-import-evaluator-v27' AND NOT rules ?| ARRAY['S-01','M-70','N-10','M-56'] THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6ae_residual_sources(revision,rules,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'ELMO_AUDIT_MANIFEST_OWNER') ELSE s6ae_residual_sources(revision,rules,sources) END
$$;

CREATE OR REPLACE FUNCTION s6ad_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN s6ae_prior_outer_revision(revision,rules)='stored-import-evaluator-v27' THEN s6ae_residual_rules(revision,rules)-'M-63' ELSE s6ae_residual_rules(revision,rules) END
$$;

CREATE OR REPLACE FUNCTION s6ad_expected(p s6_stored_plan) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;q jsonb;
DECLARE missing text[]:=ARRAY['ACTUAL_AI_BOT_UA_RESPONSE_DETAILS','CURRENT_SITE_RESPONSE_VERIFICATION','INDEPENDENT_NATIVE_REPORT_VERIFICATION','PROBE_SCOPE_AND_COVERAGE_VERIFICATION','VERIFIED_REAL_BOT_AVAILABILITY'];
DECLARE reason text;refs jsonb:='[]';matched int:=0;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR s6ae_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v27' OR NOT p.rule_ids ? 'M-63' THEN RAISE EXCEPTION 'S6ad authoritative plan binding';END IF;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER';
 IF src IS NOT NULL THEN
  data:=s6y_elmo_audit_manifest_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  q:=data#>'{receipt,checks,5}';
  IF jsonb_array_length(data#>'{receipt,checks}')<>39 OR jsonb_typeof(q) IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(q))<>4 OR q->'ordinal' IS DISTINCT FROM '6'::jsonb OR q->>'checkId' IS DISTINCT FROM 'bot-reachability' OR q->>'group' IS DISTINCT FROM 'reach' OR q->>'reportedStatus' IS NULL OR q->>'reportedStatus' NOT IN ('warn','pass','fail','not_checked','info') THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN
  reason:='FRESH_COMPATIBLE_ELMO_AUDIT_MANIFEST_REQUIRED';missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');
 ELSIF q->>'reportedStatus' NOT IN ('pass','warn','fail') THEN
  reason:='NO_RETAINED_ELMO_BOT_REACHABILITY_STATUS';missing:=array_append(missing,'RETAINED_REPORTED_BOT_REACHABILITY_STATUS');
 ELSE
  reason:='RETAINED_ELMO_BOT_REACHABILITY_STATUS';matched:=1;
  refs:=jsonb_build_array(jsonb_build_object('source','ELMO_AUDIT_MANIFEST_OWNER','importId',src->>'importId','kind','ELMO_AUDIT_MANIFEST_ROW','ordinal',6));
 END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN matched=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',matched,'omitted',0,'refs',refs);
END $$;

CREATE FUNCTION s6ae_manifest_refs(p s6_stored_plan) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE refs jsonb;prior_refs jsonb;
BEGIN
 refs:=s6ae_expected(p)->'refs';
 IF p.rule_ids ? 'M-63' THEN
  prior_refs:=s6ad_expected(p)->'refs';
  refs:=refs||prior_refs;
 END IF;
 IF p.rule_ids ? 'M-56' THEN
  prior_refs:=s6ac_expected(p)->'refs';
  refs:=refs||prior_refs;
 END IF;
 IF p.rule_ids ? 'N-10' THEN
  prior_refs:=s6ab_expected(p)->'refs';
  refs:=refs||prior_refs;
 END IF;
 IF p.rule_ids ? 'M-70' THEN
  prior_refs:=s6aa_expected(p)->'refs';
  refs:=refs||prior_refs;
 END IF;
 IF p.rule_ids ? 'S-01' THEN
  prior_refs:=s6y_expected(p)->'refs';
  refs:=refs||prior_refs;
 END IF;
 RETURN (SELECT coalesce(jsonb_agg(j ORDER BY (j->>'ordinal')::int),'[]'::jsonb) FROM (SELECT DISTINCT j FROM jsonb_array_elements(refs) j) u);
END $$;

CREATE OR REPLACE FUNCTION s6z_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(sources) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'CANONRY_AGENT_JOURNEY_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6z_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6aa_residual_rules(revision,rules)-'S-02' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6y_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6z_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'ELMO_AUDIT_MANIFEST_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6y_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6z_residual_rules(revision,rules)-'S-01' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6x_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6y_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'HAR_VIDEO_RESPONSE_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6x_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6y_residual_rules(revision,rules)-'M-68' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6w_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6x_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'ELMO_ARTICLE_PASSAGES_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6w_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6x_residual_rules(revision,rules)-'F-06' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6v_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6w_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'ELMO_AGENT_READINESS_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6v_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6w_residual_rules(revision,rules)-'M-66' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6t_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6v_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'CANONRY_TRAFFIC_EVENTS_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6t_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6v_residual_rules(revision,rules)-'M-65' ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6s_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6t_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'HAR_IMAGE_RESPONSE_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6r_prior_outer_revision(revision text,rules jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision NOT IN ('stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN revision
 WHEN rules ? 'S-12' THEN 'stored-import-evaluator-v15'
 WHEN rules ?| ARRAY['N-44','N-45','N-46'] THEN 'stored-import-evaluator-v14'
 WHEN rules ?| ARRAY['M-76','F-12','N-43'] THEN 'stored-import-evaluator-v13'
 WHEN rules ? 'M-23' THEN 'stored-import-evaluator-v12'
 WHEN rules ?| ARRAY['M-18','M-19','M-25'] THEN 'stored-import-evaluator-v11'
 ELSE s6s_prior_outer_revision(revision,rules) END
$$;

CREATE OR REPLACE FUNCTION s6r_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6s_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'LIGHTHOUSE_DELIVERY_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6p_residual_rules(revision text,rules jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6t_residual_rules(revision,rules)) WITH ORDINALITY t(j,ord) WHERE NOT s6p_rule(j#>>'{}') AND NOT (revision IN ('stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND j#>>'{}'='S-12') AND NOT (revision IN ('stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND j#>>'{}'='M-X8') AND NOT (revision IN ('stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND j#>>'{}'='M-07')) ELSE rules END
$$;

CREATE OR REPLACE FUNCTION s6p_residual_sources(revision text,sources jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision IN ('stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN (SELECT coalesce(jsonb_agg(j ORDER BY ord),'[]'::jsonb) FROM jsonb_array_elements(s6r_residual_sources(revision,sources)) WITH ORDINALITY t(j,ord) WHERE j->>'source'<>'SERP_ADVANCED_OWNER') ELSE sources END
$$;

CREATE OR REPLACE FUNCTION s6p_outer_revision(revision text,rules jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN revision NOT IN ('stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN revision
 WHEN rules ?| ARRAY['M-76','F-12','N-43'] THEN 'stored-import-evaluator-v13'
 WHEN rules ? 'M-23' THEN 'stored-import-evaluator-v12'
 WHEN rules ?| ARRAY['M-18','M-19','M-25'] THEN 'stored-import-evaluator-v11' ELSE 'stored-import-evaluator-v14' END
$$;

CREATE OR REPLACE FUNCTION s6m_prior_revision(p s6_stored_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN p.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN p.evaluator_revision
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
 CASE WHEN p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6p_legacy_rules(p.evaluator_revision,p.rule_ids)-'F-17' ELSE p.rule_ids-'F-17' END,
 CASE WHEN p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN s6p_legacy_sources(p.evaluator_revision,p.sources) ELSE p.sources END,
 false,false,true) END
$$;

CREATE OR REPLACE FUNCTION s6m_plan_proof(p s6_stored_plan) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;residual_rules jsonb;residual_sources jsonb;effective text;base_revision text;n int;base_count int;cap int;legacy_count int;graph_revision text;policy_rules jsonb;joint_source jsonb;prior_sources jsonb;prior_rules jsonb;prior_revision text;v25_rules jsonb;v25_sources jsonb;v26_rules jsonb;v26_sources jsonb;v27_rules jsonb;v27_sources jsonb;v28_rules jsonb;v28_sources jsonb;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') OR p.catalog_version<>'2026-12-23-v1' OR NOT ((p.evaluator_revision='stored-import-evaluator-v11' AND p.rule_ids ?| ARRAY['M-18','M-19','M-25']) OR (p.evaluator_revision='stored-import-evaluator-v12' AND p.rule_ids ? 'M-23') OR (p.evaluator_revision='stored-import-evaluator-v13' AND p.rule_ids ?| ARRAY['M-76','F-12','N-43']) OR (p.evaluator_revision='stored-import-evaluator-v14' AND p.rule_ids ?| ARRAY['N-44','N-45','N-46']) OR (p.evaluator_revision='stored-import-evaluator-v15' AND p.rule_ids ? 'S-12') OR (p.evaluator_revision='stored-import-evaluator-v16' AND p.rule_ids ? 'M-X8') OR (p.evaluator_revision='stored-import-evaluator-v17' AND p.rule_ids ? 'M-07') OR (p.evaluator_revision='stored-import-evaluator-v18' AND p.rule_ids ? 'M-65') OR (p.evaluator_revision='stored-import-evaluator-v19' AND p.rule_ids ? 'M-66') OR (p.evaluator_revision='stored-import-evaluator-v20' AND p.rule_ids ? 'F-06') OR (p.evaluator_revision='stored-import-evaluator-v21' AND p.rule_ids ? 'M-68') OR (p.evaluator_revision='stored-import-evaluator-v22' AND p.rule_ids ? 'S-01') OR (p.evaluator_revision='stored-import-evaluator-v23' AND p.rule_ids ? 'S-02') OR (p.evaluator_revision='stored-import-evaluator-v24' AND p.rule_ids ? 'M-70') OR (p.evaluator_revision='stored-import-evaluator-v25' AND p.rule_ids ? 'N-10') OR (p.evaluator_revision='stored-import-evaluator-v26' AND p.rule_ids ? 'M-56') OR (p.evaluator_revision='stored-import-evaluator-v27' AND p.rule_ids ? 'M-63') OR (p.evaluator_revision='stored-import-evaluator-v28' AND p.rule_ids ? 'N-26'))
 OR p.created_at IS NULL OR NOT isfinite(p.created_at) OR p.created_at>clock_timestamp() OR p.expires_at IS DISTINCT FROM p.created_at+interval '15 minutes' OR p.max_age_days NOT BETWEEN 1 AND 90
 OR jsonb_typeof(p.rule_ids) IS DISTINCT FROM 'array' OR jsonb_array_length(p.rule_ids) NOT BETWEEN 1 AND 184
 THEN RAISE EXCEPTION 'S6m frozen plan proof';END IF;
 IF jsonb_typeof(p.sources) IS DISTINCT FROM 'array' OR jsonb_array_length(p.sources) NOT BETWEEN 1 AND ((CASE WHEN s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER') THEN 14 ELSE 13 END)+CASE WHEN s6s_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v16' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='LIGHTHOUSE_DELIVERY_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6t_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v17' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='HAR_IMAGE_RESPONSE_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6v_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v18' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6w_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v19' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_AGENT_READINESS_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6x_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v20' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_ARTICLE_PASSAGES_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6y_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v21' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='HAR_VIDEO_RESPONSE_OWNER') THEN 1 ELSE 0 END+CASE WHEN (s6z_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v22' OR p.evaluator_revision IN ('stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28')) AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER') THEN 1 ELSE 0 END+CASE WHEN s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v23' AND EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY_AGENT_JOURNEY_OWNER') THEN 1 ELSE 0 END) THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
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
 v28_rules:=s6ae_residual_rules(p.evaluator_revision,p.rule_ids);
 v28_sources:=s6ae_residual_sources(p.evaluator_revision,p.rule_ids,p.sources);
 IF p.evaluator_revision='stored-import-evaluator-v28' AND ((jsonb_array_length(v28_rules)=0 AND (jsonb_array_length(p.sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v28_rules)>0 AND jsonb_array_length(v28_sources)=0)) THEN RAISE EXCEPTION 'S6ae frozen residual source selection';END IF;
 v27_rules:=s6ad_residual_rules(p.evaluator_revision,p.rule_ids);
 v27_sources:=s6ad_residual_sources(p.evaluator_revision,p.rule_ids,p.sources);
 IF s6ae_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v27' AND ((jsonb_array_length(v27_rules)=0 AND (jsonb_array_length(v28_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v28_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v27_rules)>0 AND jsonb_array_length(v27_sources)=0)) THEN RAISE EXCEPTION 'S6ad frozen residual source selection';END IF;
 v26_rules:=s6ac_residual_rules(p.evaluator_revision,p.rule_ids);
 v26_sources:=s6ac_residual_sources(p.evaluator_revision,p.rule_ids,p.sources);
 IF s6ad_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v26' AND ((jsonb_array_length(v26_rules)=0 AND (jsonb_array_length(v27_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v27_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v26_rules)>0 AND jsonb_array_length(v26_sources)=0)) THEN RAISE EXCEPTION 'S6ac frozen residual source selection';END IF;
 v25_rules:=s6ab_residual_rules(p.evaluator_revision,p.rule_ids);
 v25_sources:=s6ab_residual_sources(p.evaluator_revision,p.rule_ids,p.sources);
 IF s6ac_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v25' AND ((jsonb_array_length(v25_rules)=0 AND (jsonb_array_length(v26_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v26_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v25_rules)>0 AND jsonb_array_length(v25_sources)=0)) THEN RAISE EXCEPTION 'S6ab frozen residual source selection';END IF;
 prior_revision:=s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids);
 prior_rules:=s6aa_residual_rules(p.evaluator_revision,p.rule_ids);
 prior_sources:=s6aa_residual_sources(p.evaluator_revision,p.rule_ids,p.sources);
 IF s6ab_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v24' AND ((jsonb_array_length(prior_rules)=0 AND (jsonb_array_length(v25_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v25_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(prior_rules)>0 AND jsonb_array_length(prior_sources)=0)) THEN RAISE EXCEPTION 'S6aa frozen residual source selection';END IF;
 residual_rules:=s6p_legacy_rules(p.evaluator_revision,p.rule_ids);residual_sources:=s6p_legacy_sources(p.evaluator_revision,p.sources);effective:=s6l_prior_revision(p);
 cap:=CASE effective WHEN 'stored-import-evaluator-v9' THEN 12 WHEN 'stored-import-evaluator-v8' THEN 11 WHEN 'stored-import-evaluator-v7' THEN 10 WHEN 'stored-import-evaluator-v6' THEN 9 WHEN 'stored-import-evaluator-v5' THEN 9 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END;
 base_revision:=s6k_legacy_revision(residual_rules-'F-17',residual_sources,false,false,false);
 SELECT count(*)::int INTO base_count FROM jsonb_array_elements(residual_sources) j WHERE j->>'source' NOT IN ('GA4_AI_REFERRAL_CSV','LIGHTHOUSE_REPORT','GSC_QUERY_PAGE_DAY_CSV','CANONRY_GRAPH');
 IF (prior_revision<>'stored-import-evaluator-v23' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_AGENT_JOURNEY_OWNER'))
 OR (prior_revision='stored-import-evaluator-v23' AND ((jsonb_array_length(s6z_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(prior_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_AGENT_JOURNEY_OWNER'))) OR (jsonb_array_length(s6z_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6z_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6z_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v22' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))
 OR (s6z_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v22' AND ((jsonb_array_length(s6y_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(s6z_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(s6y_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6y_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6y_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v21' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_VIDEO_RESPONSE_OWNER'))
 OR (s6y_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v21' AND ((jsonb_array_length(s6x_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(s6y_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_VIDEO_RESPONSE_OWNER'))) OR (jsonb_array_length(s6x_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6x_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6x_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v20' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_ARTICLE_PASSAGES_OWNER'))
 OR (s6x_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v20' AND ((jsonb_array_length(s6w_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(s6x_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_ARTICLE_PASSAGES_OWNER'))) OR (jsonb_array_length(s6w_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6w_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6w_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v19' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AGENT_READINESS_OWNER'))
 OR (s6w_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v19' AND ((jsonb_array_length(s6v_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(s6w_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AGENT_READINESS_OWNER'))) OR (jsonb_array_length(s6v_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6v_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6v_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v18' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER'))
 OR (s6v_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v18' AND ((jsonb_array_length(s6t_residual_rules(prior_revision,prior_rules))=0 AND (jsonb_array_length(s6v_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER'))) OR (jsonb_array_length(s6t_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6t_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6t_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v17' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_IMAGE_RESPONSE_OWNER'))
 OR (s6t_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v17' AND ((jsonb_array_length(s6t_residual_rules(prior_revision,prior_rules)-'M-07')=0 AND (jsonb_array_length(s6t_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_IMAGE_RESPONSE_OWNER'))) OR (jsonb_array_length(s6t_residual_rules(prior_revision,prior_rules)-'M-07')>0 AND jsonb_array_length(s6s_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6s_prior_outer_revision(prior_revision,prior_rules)<>'stored-import-evaluator-v16' AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='LIGHTHOUSE_DELIVERY_OWNER'))
 OR (s6s_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v16' AND ((jsonb_array_length((CASE WHEN s6t_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v17' THEN s6t_residual_rules(prior_revision,prior_rules)-'M-07' ELSE s6t_residual_rules(prior_revision,prior_rules) END)-'M-X8')=0 AND (jsonb_array_length(s6s_residual_sources(prior_revision,prior_sources))<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='LIGHTHOUSE_DELIVERY_OWNER'))) OR (jsonb_array_length((CASE WHEN s6t_prior_outer_revision(prior_revision,prior_rules)='stored-import-evaluator-v17' THEN s6t_residual_rules(prior_revision,prior_rules)-'M-07' ELSE s6t_residual_rules(prior_revision,prior_rules) END)-'M-X8')>0 AND jsonb_array_length(s6r_residual_sources(prior_revision,prior_sources))=0)))
 OR (s6r_prior_outer_revision(prior_revision,prior_rules) NOT IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER')) OR (prior_revision IN ('stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND jsonb_array_length(s6p_residual_rules(prior_revision,prior_rules))>0 AND jsonb_array_length(s6p_residual_sources(prior_revision,prior_sources))=0)
 OR (prior_revision IN ('stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') AND s6p_browser_revision(prior_revision,prior_rules) NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12') AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT')) OR jsonb_array_length(residual_sources)>cap OR (jsonb_array_length(residual_rules)>0 AND jsonb_array_length(residual_sources)=0)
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
  IF s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v23' AND src->>'source'='CANONRY_AGENT_JOURNEY_OWNER' THEN
   data:=s6z_canonry_agent_journey_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF (s6z_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v22' OR p.evaluator_revision IN ('stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28')) AND src->>'source'='ELMO_AUDIT_MANIFEST_OWNER' THEN
   data:=s6y_elmo_audit_manifest_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6y_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v21' AND src->>'source'='HAR_VIDEO_RESPONSE_OWNER' THEN
   data:=s6x_har_video_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6x_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v20' AND src->>'source'='ELMO_ARTICLE_PASSAGES_OWNER' THEN
   data:=s6w_elmo_article_passages_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6w_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v19' AND src->>'source'='ELMO_AGENT_READINESS_OWNER' THEN
   data:=s6v_elmo_agent_readiness_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6v_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v18' AND src->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER' THEN
   data:=s6t_canonry_traffic_events_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6t_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v17' AND src->>'source'='HAR_IMAGE_RESPONSE_OWNER' THEN
   data:=s6s_har_image_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6s_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v16' AND src->>'source'='LIGHTHOUSE_DELIVERY_OWNER' THEN
   data:=s6r_lighthouse_delivery_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  ELSIF s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND src->>'source'='SERP_ADVANCED_OWNER' THEN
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

CREATE OR REPLACE FUNCTION s6_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE item jsonb;DECLARE snapshots jsonb:='[]';DECLARE rule text;DECLARE n int;DECLARE v7 boolean;DECLARE old_revision text;DECLARE joint_source jsonb;DECLARE old_count int;DECLARE v8 boolean;DECLARE effective_revision text;DECLARE policy_rules jsonb;DECLARE legacy_count int;DECLARE v9 boolean;DECLARE old_source_count int;DECLARE v10 boolean;DECLARE prior_revision text;DECLARE base_revision text;DECLARE base_count int;DECLARE v11 boolean;DECLARE v12 boolean;DECLARE v13 boolean;DECLARE v14 boolean;DECLARE v15 boolean;DECLARE v16 boolean;DECLARE v17 boolean;DECLARE v18 boolean;DECLARE v19 boolean;DECLARE v20 boolean;DECLARE v21 boolean;DECLARE v22 boolean;DECLARE v23 boolean;DECLARE v24 boolean;DECLARE v25 boolean;DECLARE v26 boolean;DECLARE v27 boolean;DECLARE v28 boolean;DECLARE v28_sources jsonb;DECLARE v28_rules jsonb;DECLARE v27_sources jsonb;DECLARE v27_rules jsonb;DECLARE v26_sources jsonb;DECLARE v26_rules jsonb;DECLARE v25_sources jsonb;DECLARE v25_rules jsonb;DECLARE prior_sources jsonb;DECLARE prior_rules jsonb;DECLARE journey_sources jsonb;DECLARE journey_rules jsonb;DECLARE manifest_sources jsonb;DECLARE manifest_rules jsonb;DECLARE video_sources jsonb;DECLARE video_rules jsonb;DECLARE passages_sources jsonb;DECLARE passages_rules jsonb;DECLARE readiness_sources jsonb;DECLARE readiness_rules jsonb;DECLARE traffic_sources jsonb;DECLARE traffic_rules jsonb;DECLARE har_residual_sources jsonb;DECLARE har_residual_rules jsonb;DECLARE prior_source_selection jsonb;DECLARE serp_revision text;DECLARE outer_rules jsonb;DECLARE outer_sources jsonb;DECLARE legacy_sources jsonb;DECLARE legacy_rules jsonb;DECLARE pr s6_stored_plan%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.catalog_version<>'2026-12-23-v1' OR NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale config';END IF;
 IF (SELECT count(*) FROM s6_stored_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S6 plan capacity';END IF;
 IF jsonb_typeof(NEW.rule_ids)<>'array' OR jsonb_array_length(NEW.rule_ids) NOT BETWEEN 1 AND 184 OR jsonb_typeof(NEW.sources)<>'array' OR jsonb_array_length(NEW.sources) NOT BETWEEN 1 AND 22 OR jsonb_typeof(NEW.important_url_sha256)<>'array' OR jsonb_array_length(NEW.important_url_sha256)>100 THEN RAISE EXCEPTION 'S6 invalid plan shape'; END IF;
 v14:=NEW.rule_ids ?| ARRAY['N-44','N-45','N-46'];
 v15:=NEW.rule_ids ? 'S-12';
 v16:=NEW.rule_ids ? 'M-X8';
 v17:=NEW.rule_ids ? 'M-07';
 v18:=NEW.rule_ids ? 'M-65';
 v19:=NEW.rule_ids ? 'M-66';
 v20:=NEW.rule_ids ? 'F-06';
 v21:=NEW.rule_ids ? 'M-68';
 v22:=NEW.rule_ids ? 'S-01';
 v23:=NEW.rule_ids ? 'S-02';
 v24:=NEW.rule_ids ? 'M-70';
 v28:=NEW.rule_ids ? 'N-26';
 v28_rules:=s6ae_residual_rules(CASE WHEN v28 THEN 'stored-import-evaluator-v28' ELSE 'stored-import-evaluator-v27' END,NEW.rule_ids);
 v28_sources:=s6ae_residual_sources(CASE WHEN v28 THEN 'stored-import-evaluator-v28' ELSE 'stored-import-evaluator-v27' END,NEW.rule_ids,NEW.sources);
 IF v28 AND ((jsonb_array_length(v28_rules)=0 AND (jsonb_array_length(NEW.sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v28_rules)>0 AND jsonb_array_length(v28_sources)=0)) THEN RAISE EXCEPTION 'S6ae invalid residual source selection';END IF;
 v27:=NEW.rule_ids ? 'M-63';
 v27_rules:=s6ad_residual_rules(CASE WHEN v27 THEN 'stored-import-evaluator-v27' ELSE 'stored-import-evaluator-v26' END,v28_rules);
 v27_sources:=s6ad_residual_sources(CASE WHEN v27 THEN 'stored-import-evaluator-v27' ELSE 'stored-import-evaluator-v26' END,v28_rules,v28_sources);
 IF v27 AND ((jsonb_array_length(v27_rules)=0 AND (jsonb_array_length(v28_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v28_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v27_rules)>0 AND jsonb_array_length(v27_sources)=0)) THEN RAISE EXCEPTION 'S6ad invalid residual source selection';END IF;
 v26:=NEW.rule_ids ? 'M-56';
 v26_rules:=s6ac_residual_rules(CASE WHEN v26 THEN 'stored-import-evaluator-v26' ELSE 'stored-import-evaluator-v25' END,v27_rules);
 v26_sources:=s6ac_residual_sources(CASE WHEN v26 THEN 'stored-import-evaluator-v26' ELSE 'stored-import-evaluator-v25' END,v27_rules,v27_sources);
 IF v26 AND ((jsonb_array_length(v26_rules)=0 AND (jsonb_array_length(v27_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v27_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v26_rules)>0 AND jsonb_array_length(v26_sources)=0)) THEN RAISE EXCEPTION 'S6ac invalid residual source selection';END IF;
 v25:=NEW.rule_ids ? 'N-10';
 v25_rules:=s6ab_residual_rules(CASE WHEN v25 THEN 'stored-import-evaluator-v25' ELSE 'stored-import-evaluator-v24' END,v26_rules);
 v25_sources:=s6ab_residual_sources(CASE WHEN v25 THEN 'stored-import-evaluator-v25' ELSE 'stored-import-evaluator-v24' END,v26_rules,v26_sources);
 IF v25 AND ((jsonb_array_length(v25_rules)=0 AND (jsonb_array_length(v26_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v26_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(v25_rules)>0 AND jsonb_array_length(v25_sources)=0)) THEN RAISE EXCEPTION 'S6ab invalid residual source selection';END IF;
 prior_rules:=s6aa_residual_rules(CASE WHEN v24 THEN 'stored-import-evaluator-v24' ELSE 'stored-import-evaluator-v23' END,v25_rules);
 prior_sources:=s6aa_residual_sources(CASE WHEN v24 THEN 'stored-import-evaluator-v24' ELSE 'stored-import-evaluator-v23' END,v25_rules,v25_sources);
 IF v24 AND ((jsonb_array_length(prior_rules)=0 AND (jsonb_array_length(v25_sources)<>1 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v25_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))) OR (jsonb_array_length(prior_rules)>0 AND jsonb_array_length(prior_sources)=0)) THEN RAISE EXCEPTION 'S6aa invalid residual source selection';END IF;
 serp_revision:=CASE WHEN v23 THEN 'stored-import-evaluator-v23' WHEN v22 THEN 'stored-import-evaluator-v22' WHEN v21 THEN 'stored-import-evaluator-v21' WHEN v20 THEN 'stored-import-evaluator-v20' WHEN v19 THEN 'stored-import-evaluator-v19' WHEN v18 THEN 'stored-import-evaluator-v18' WHEN v17 THEN 'stored-import-evaluator-v17' WHEN v16 THEN 'stored-import-evaluator-v16' WHEN v15 THEN 'stored-import-evaluator-v15' WHEN v14 THEN 'stored-import-evaluator-v14' ELSE 'stored-import-evaluator-v13' END;
 journey_sources:=s6z_residual_sources(serp_revision,prior_sources);journey_rules:=s6z_residual_rules(serp_revision,prior_rules);
 IF (NOT v23 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_AGENT_JOURNEY_OWNER'))
 OR (v23 AND ((jsonb_array_length(journey_rules)=0 AND (jsonb_array_length(prior_sources)<>1 OR jsonb_array_length(journey_sources)<>0)) OR (jsonb_array_length(journey_rules)>0 AND jsonb_array_length(journey_sources)=0))) THEN RAISE EXCEPTION 'S6z invalid residual source selection';END IF;
 manifest_sources:=s6y_residual_sources(serp_revision,prior_sources);manifest_rules:=s6y_residual_rules(serp_revision,prior_rules);
 IF (NOT v22 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER'))
 OR (v22 AND ((jsonb_array_length(manifest_rules)=0 AND (jsonb_array_length(journey_sources)<>1 OR jsonb_array_length(manifest_sources)<>0)) OR (jsonb_array_length(manifest_rules)>0 AND jsonb_array_length(manifest_sources)=0))) THEN RAISE EXCEPTION 'S6y invalid residual source selection';END IF;
 video_sources:=s6x_residual_sources(serp_revision,prior_sources);video_rules:=s6x_residual_rules(serp_revision,prior_rules);
 IF (NOT v21 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_VIDEO_RESPONSE_OWNER'))
 OR (v21 AND ((jsonb_array_length(video_rules)=0 AND (jsonb_array_length(manifest_sources)<>1 OR jsonb_array_length(video_sources)<>0)) OR (jsonb_array_length(video_rules)>0 AND jsonb_array_length(video_sources)=0))) THEN RAISE EXCEPTION 'S6x invalid residual source selection';END IF;
 passages_sources:=s6w_residual_sources(serp_revision,prior_sources);passages_rules:=s6w_residual_rules(serp_revision,prior_rules);
 IF (NOT v20 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_ARTICLE_PASSAGES_OWNER'))
 OR (v20 AND ((jsonb_array_length(passages_rules)=0 AND (jsonb_array_length(video_sources)<>1 OR jsonb_array_length(passages_sources)<>0)) OR (jsonb_array_length(passages_rules)>0 AND jsonb_array_length(passages_sources)=0))) THEN RAISE EXCEPTION 'S6w invalid residual source selection';END IF;
 readiness_sources:=s6v_residual_sources(serp_revision,prior_sources);readiness_rules:=s6v_residual_rules(serp_revision,prior_rules);
 IF (NOT v19 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='ELMO_AGENT_READINESS_OWNER'))
 OR (v19 AND ((jsonb_array_length(readiness_rules)=0 AND (jsonb_array_length(passages_sources)<>1 OR jsonb_array_length(readiness_sources)<>0)) OR (jsonb_array_length(readiness_rules)>0 AND jsonb_array_length(readiness_sources)=0))) THEN RAISE EXCEPTION 'S6v invalid residual source selection';END IF;
 traffic_sources:=s6t_residual_sources(serp_revision,prior_sources);traffic_rules:=s6t_residual_rules(serp_revision,prior_rules);
 IF (NOT v18 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER'))
 OR (v18 AND ((jsonb_array_length(traffic_rules)=0 AND (jsonb_array_length(readiness_sources)<>1 OR jsonb_array_length(traffic_sources)<>0)) OR (jsonb_array_length(traffic_rules)>0 AND jsonb_array_length(traffic_sources)=0))) THEN RAISE EXCEPTION 'S6t invalid residual source selection';END IF;
 har_residual_sources:=s6s_residual_sources(serp_revision,prior_sources);
 har_residual_rules:=CASE WHEN v17 THEN traffic_rules-'M-07' ELSE traffic_rules END;
 IF (NOT v17 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='HAR_IMAGE_RESPONSE_OWNER'))
 OR (v17 AND ((jsonb_array_length(har_residual_rules)=0 AND (jsonb_array_length(traffic_sources)<>1 OR jsonb_array_length(har_residual_sources)<>0)) OR (jsonb_array_length(har_residual_rules)>0 AND jsonb_array_length(har_residual_sources)=0))) THEN RAISE EXCEPTION 'S6s invalid residual source selection';END IF;
 prior_source_selection:=s6r_residual_sources(serp_revision,prior_sources);
 IF (NOT v16 AND EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='LIGHTHOUSE_DELIVERY_OWNER'))
 OR (v16 AND ((jsonb_array_length(har_residual_rules-'M-X8')=0 AND (jsonb_array_length(har_residual_sources)<>1 OR jsonb_array_length(prior_source_selection)<>0)) OR (jsonb_array_length(har_residual_rules-'M-X8')>0 AND jsonb_array_length(prior_source_selection)=0))) THEN RAISE EXCEPTION 'S6r invalid residual source selection';END IF;
 outer_rules:=s6p_residual_rules(serp_revision,prior_rules);
 outer_sources:=s6p_residual_sources(serp_revision,prior_sources);
 IF (NOT (v14 OR v15) AND (jsonb_array_length(prior_source_selection)>13 OR EXISTS(SELECT 1 FROM jsonb_array_elements(prior_sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER')))
 OR ((v14 OR v15) AND jsonb_array_length(outer_rules)>0 AND jsonb_array_length(outer_sources)=0)
 OR ((v14 OR v15 OR v16 OR v17 OR v18 OR v19 OR v20 OR v21 OR v22 OR v23 OR v24 OR v25 OR v26 OR v27 OR v28) AND (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources)) THEN RAISE EXCEPTION 'S6p invalid residual source selection';END IF;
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
  IF v23 AND item->>'source'='CANONRY_AGENT_JOURNEY_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6z_canonry_agent_journey_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF (v22 OR v24 OR v25 OR v26 OR v27 OR v28) AND item->>'source'='ELMO_AUDIT_MANIFEST_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6y_elmo_audit_manifest_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v21 AND item->>'source'='HAR_VIDEO_RESPONSE_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6x_har_video_response_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v20 AND item->>'source'='ELMO_ARTICLE_PASSAGES_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6w_elmo_article_passages_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v19 AND item->>'source'='ELMO_AGENT_READINESS_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6v_elmo_agent_readiness_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v18 AND item->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6t_canonry_traffic_events_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v17 AND item->>'source'='HAR_IMAGE_RESPONSE_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6s_har_image_response_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF v16 AND item->>'source'='LIGHTHOUSE_DELIVERY_OWNER' THEN
   snapshots:=snapshots||jsonb_build_array(s6r_lighthouse_delivery_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF (v14 OR v15) AND item->>'source'='SERP_ADVANCED_OWNER' THEN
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
 v28_sources:=s6ae_residual_sources(CASE WHEN v28 THEN 'stored-import-evaluator-v28' ELSE 'stored-import-evaluator-v27' END,NEW.rule_ids,NEW.sources);
 v27_sources:=s6ad_residual_sources(CASE WHEN v27 THEN 'stored-import-evaluator-v27' ELSE 'stored-import-evaluator-v26' END,v28_rules,v28_sources);
 v26_sources:=s6ac_residual_sources(CASE WHEN v26 THEN 'stored-import-evaluator-v26' ELSE 'stored-import-evaluator-v25' END,v27_rules,v27_sources);
 v25_sources:=s6ab_residual_sources(CASE WHEN v25 THEN 'stored-import-evaluator-v25' ELSE 'stored-import-evaluator-v24' END,v26_rules,v26_sources);
 prior_sources:=s6aa_residual_sources(CASE WHEN v24 THEN 'stored-import-evaluator-v24' ELSE 'stored-import-evaluator-v23' END,v25_rules,v25_sources);
 outer_sources:=s6p_residual_sources(serp_revision,prior_sources);
 legacy_sources:=CASE WHEN v11 THEN s6m_residual_sources(outer_sources) ELSE outer_sources END;
 effective_revision:=CASE WHEN v9 THEN s6k_legacy_revision(legacy_rules,legacy_sources,false,true,true) WHEN v8 THEN s6j_legacy_revision(legacy_rules,legacy_sources,true,true) WHEN v7 THEN 'stored-import-evaluator-v7' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6h_new_rule(j)) THEN 'stored-import-evaluator-v6' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6e_new_rule(j)) OR EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='CANONRY_GRAPH') THEN 'stored-import-evaluator-v5' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(legacy_rules) j WHERE s6d_new_rule(j)) THEN 'stored-import-evaluator-v4' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV')) THEN 'stored-import-evaluator-v3' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source'='GSC_PAGE_CSV') THEN 'stored-import-evaluator-v2' ELSE 'stored-import-evaluator-v1' END;
 IF v10 OR v11 OR v13 OR v14 OR v15 OR v16 OR v17 OR v18 OR v19 OR v20 OR v21 OR v22 OR v23 OR v24 OR v25 OR v26 OR v27 OR v28 THEN
   prior_revision:=CASE WHEN v9 THEN 'stored-import-evaluator-v9' WHEN v8 THEN 'stored-import-evaluator-v8' ELSE effective_revision END;
   base_revision:=s6k_legacy_revision(legacy_rules-'F-17',legacy_sources,false,false,false);
   SELECT count(*)::int INTO base_count FROM jsonb_array_elements(legacy_sources) j WHERE j->>'source' NOT IN ('GA4_AI_REFERRAL_CSV','LIGHTHOUSE_REPORT','GSC_QUERY_PAGE_DAY_CSV','CANONRY_GRAPH');
   IF jsonb_array_length(legacy_sources)>(CASE prior_revision WHEN 'stored-import-evaluator-v9' THEN 12 WHEN 'stored-import-evaluator-v8' THEN 11 WHEN 'stored-import-evaluator-v7' THEN 10 WHEN 'stored-import-evaluator-v6' THEN 9 WHEN 'stored-import-evaluator-v5' THEN 9 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END)
    OR base_count>(CASE base_revision WHEN 'stored-import-evaluator-v5' THEN 8 WHEN 'stored-import-evaluator-v4' THEN 8 WHEN 'stored-import-evaluator-v3' THEN 8 WHEN 'stored-import-evaluator-v2' THEN 5 ELSE 4 END) THEN RAISE EXCEPTION 'S6l legacy source cap';END IF;
 END IF;
 NEW.evaluator_revision:=CASE WHEN v28 THEN 'stored-import-evaluator-v28' WHEN v27 THEN 'stored-import-evaluator-v27' WHEN v26 THEN 'stored-import-evaluator-v26' WHEN v25 THEN 'stored-import-evaluator-v25' WHEN v24 THEN 'stored-import-evaluator-v24' WHEN v23 THEN 'stored-import-evaluator-v23' WHEN v22 THEN 'stored-import-evaluator-v22' WHEN v21 THEN 'stored-import-evaluator-v21' WHEN v20 THEN 'stored-import-evaluator-v20' WHEN v19 THEN 'stored-import-evaluator-v19' WHEN v18 THEN 'stored-import-evaluator-v18' WHEN v17 THEN 'stored-import-evaluator-v17' WHEN v16 THEN 'stored-import-evaluator-v16' WHEN v15 THEN 'stored-import-evaluator-v15' WHEN v14 THEN 'stored-import-evaluator-v14' WHEN v13 THEN 'stored-import-evaluator-v13' WHEN v12 THEN 'stored-import-evaluator-v12' WHEN v11 THEN 'stored-import-evaluator-v11' WHEN v10 THEN 'stored-import-evaluator-v10' WHEN v9 THEN 'stored-import-evaluator-v9' WHEN v8 THEN 'stored-import-evaluator-v8' ELSE effective_revision END;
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
 IF v11 OR v13 OR v14 OR v15 OR v16 OR v17 OR v18 OR v19 OR v20 OR v21 OR v22 OR v23 OR v24 OR v25 OR v26 OR v27 OR v28 THEN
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') OR s6m_prior_revision(p)='stored-import-evaluator-v10' OR s6l_prior_revision(p) IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') THEN
  FOR src IN SELECT j FROM jsonb_array_elements(p.sources) j LOOP
   IF s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v23' AND src->>'source'='CANONRY_AGENT_JOURNEY_OWNER' THEN
     IF s6z_canonry_agent_journey_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF (s6z_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v22' OR p.evaluator_revision IN ('stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28')) AND src->>'source'='ELMO_AUDIT_MANIFEST_OWNER' THEN
    IF s6y_elmo_audit_manifest_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6y_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v21' AND src->>'source'='HAR_VIDEO_RESPONSE_OWNER' THEN
    IF s6x_har_video_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6x_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v20' AND src->>'source'='ELMO_ARTICLE_PASSAGES_OWNER' THEN
    IF s6w_elmo_article_passages_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6w_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v19' AND src->>'source'='ELMO_AGENT_READINESS_OWNER' THEN
    IF s6v_elmo_agent_readiness_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6v_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v18' AND src->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER' THEN
    IF s6t_canonry_traffic_events_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6t_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v17' AND src->>'source'='HAR_IMAGE_RESPONSE_OWNER' THEN
    IF s6s_har_image_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6s_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v16' AND src->>'source'='LIGHTHOUSE_DELIVERY_OWNER' THEN
    IF s6r_lighthouse_delivery_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND src->>'source'='SERP_ADVANCED_OWNER' THEN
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN PERFORM s6m_plan_proof(p);END IF;
 NEW.created_at:=clock_timestamp();NEW.finished_at:=NEW.created_at;NEW.creation_txid:=pg_current_xact_id();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('planId',p.id,'planHash',p.plan_hash)::text,'UTF8')),'hex');RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE s jsonb;DECLARE payload jsonb;DECLARE arr jsonb;DECLARE joint_row jsonb;DECLARE audit_row jsonb;DECLARE audit_order int;DECLARE original_ordinal int;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT j INTO s FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=NEW.source AND (j->>'importId')::uuid=NEW.import_id;
 IF NOT FOUND OR NEW.normalized_sha256<>s->>'normalizedSha256' THEN RAISE EXCEPTION 'S6 unbound evidence';END IF;
 IF NEW.source='CANONRY_AGENT_JOURNEY_OWNER' THEN
  IF s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v23' OR NOT p.rule_ids ? 'S-02' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'CANONRY_AGENT_EVENT_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 100 THEN RAISE EXCEPTION 'S6z invalid journey evidence';END IF;
  payload:=s6z_expected(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload->'refs') j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6z invalid original journey ordinal or sequence eligibility';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' AND p.evaluator_revision='stored-import-evaluator-v28' THEN
  IF s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6ae invalid manifest evidence';END IF;
  payload:=s6ae_manifest_refs(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload) j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6ae invalid exact rule union ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' AND p.evaluator_revision='stored-import-evaluator-v27' THEN
  IF s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6ad invalid manifest evidence';END IF;
  payload:=s6ad_manifest_refs(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload) j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6ad invalid exact rule union ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' AND p.evaluator_revision='stored-import-evaluator-v26' THEN
  IF s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6ac invalid manifest evidence';END IF;
  payload:=s6ac_manifest_refs(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload) j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6ac invalid exact rule union ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' AND p.evaluator_revision='stored-import-evaluator-v25' THEN
  IF s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6ab invalid manifest evidence';END IF;
  payload:=s6ab_manifest_refs(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload) j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6ab invalid exact rule union ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' AND p.evaluator_revision='stored-import-evaluator-v24' THEN
  IF s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6aa invalid manifest evidence';END IF;
  IF p.rule_ids ? 'S-01' THEN
   payload:=s6y_expected(p);
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(payload->'refs') j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RETURN NEW;END IF;
  END IF;
  payload:=s6aa_expected(p);
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload->'refs') j WHERE j=jsonb_build_object('source',NEW.source,'importId',NEW.import_id,'kind',NEW.kind,'ordinal',NEW.ordinal)) THEN RAISE EXCEPTION 'S6aa invalid exact rule union ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AUDIT_MANIFEST_OWNER' THEN
  IF s6z_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v22' OR NOT p.rule_ids ? 'S-01' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AUDIT_MANIFEST_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 39 THEN RAISE EXCEPTION 'S6y invalid manifest evidence';END IF;
  payload:=s6y_elmo_audit_manifest_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,NEW.import_id,p.created_at,p.max_age_days,false);
  IF payload->'source' IS DISTINCT FROM s OR payload#>>'{receipt,normalizedSha256}' IS DISTINCT FROM NEW.normalized_sha256
   OR (SELECT count(DISTINCT j->>'group') FROM jsonb_array_elements(payload#>'{receipt,checks}') j WHERE j->>'reportedStatus' IN ('pass','warn','fail'))<>3
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload#>'{receipt,checks}') j WHERE (j->>'ordinal')::int=NEW.ordinal) THEN RAISE EXCEPTION 'S6y invalid original check ordinal or eligibility';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='HAR_VIDEO_RESPONSE_OWNER' THEN
  IF s6y_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v21' OR NOT p.rule_ids ? 'M-68' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'HAR_VIDEO_RESPONSE_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 2000 THEN RAISE EXCEPTION 'S6x invalid video evidence';END IF;
  payload:=s6x_har_video_response_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,NEW.import_id,p.created_at,p.max_age_days,false);
  IF payload->'source' IS DISTINCT FROM s OR payload#>>'{receipt,normalizedSha256}' IS DISTINCT FROM NEW.normalized_sha256
   OR NEW.ordinal=(payload#>>'{receipt,documentOrdinal}')::int OR NEW.ordinal>(payload#>>'{receipt,counts,nativeEntriesCount}')::int
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload#>'{receipt,rows}') j WHERE (j->>'ordinal')::int=NEW.ordinal) THEN RAISE EXCEPTION 'S6x invalid original retained video ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_ARTICLE_PASSAGES_OWNER' THEN
  IF s6x_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v20' OR NOT p.rule_ids ? 'F-06' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_ARTICLE_PASSAGE_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 100 THEN RAISE EXCEPTION 'S6w invalid article_passages evidence';END IF;
  payload:=s6w_elmo_article_passages_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,NEW.import_id,p.created_at,p.max_age_days,false);
  IF payload->'source' IS DISTINCT FROM s OR payload#>>'{receipt,normalizedSha256}' IS DISTINCT FROM NEW.normalized_sha256
   OR payload#>>'{receipt,reportedCheckStatus}' NOT IN ('warn','fail')
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload#>'{receipt,rows}') j WHERE (j->>'ordinal')::int=NEW.ordinal) THEN RAISE EXCEPTION 'S6w invalid original affected article_passages ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='ELMO_AGENT_READINESS_OWNER' THEN
  IF s6w_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v19' OR NOT p.rule_ids ? 'M-66' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'ELMO_AGENT_READINESS_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 100 THEN RAISE EXCEPTION 'S6v invalid readiness evidence';END IF;
  payload:=s6v_elmo_agent_readiness_source_data(p.workspace_id,p.project_id,p.config_version_id,p.catalog_version,NEW.import_id,p.created_at,p.max_age_days,false);
  IF payload->'source' IS DISTINCT FROM s OR payload#>>'{receipt,normalizedSha256}' IS DISTINCT FROM NEW.normalized_sha256
   OR payload#>>'{receipt,reportedCheckStatus}' NOT IN ('warn','fail')
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload#>'{receipt,rows}') j WHERE (j->>'ordinal')::int=NEW.ordinal) THEN RAISE EXCEPTION 'S6v invalid original affected readiness ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='CANONRY_TRAFFIC_EVENTS_OWNER' THEN
  IF s6v_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v18' OR NOT p.rule_ids ? 'M-65' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'CANONRY_TRAFFIC_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 2000 THEN RAISE EXCEPTION 'S6t invalid traffic evidence';END IF;
  -- Same creation transaction run guard already revalidated the complete V052
  -- receipt/preview/import proof. The actual original retained ordinal is required.
  SELECT pr.receipt INTO payload FROM s3_canonry_traffic_events_import im JOIN s3_canonry_traffic_events_preview pr ON
   (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)=
   (im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
   WHERE (im.workspace_id,im.project_id,im.id,im.config_version_id,im.catalog_version)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id,p.catalog_version)
    AND im.status='COMMITTED' AND im.confirm_import AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND im.created_at<=p.created_at;
  IF NOT FOUND OR NEW.ordinal>(payload#>>'{counts,nativeEventRowsCount}')::int
   OR s3r_canonry_traffic_events_native_time(payload,'windowStart') < p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400)
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload->'rows') j WHERE (j->>'ordinal')::int=NEW.ordinal AND j->>'verificationStatus'='verified' AND (j->>'status')::int BETWEEN 100 AND 599 AND (j->>'hits')::bigint>0 AND s3r_canonry_traffic_events_native_time(j,'tsHour')>=p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400)) THEN RAISE EXCEPTION 'S6t invalid original retained traffic ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='HAR_IMAGE_RESPONSE_OWNER' THEN
  IF s6t_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v17' OR NOT p.rule_ids ? 'M-07' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'HAR_IMAGE_RESPONSE_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 2000 THEN RAISE EXCEPTION 'S6s invalid HAR evidence';END IF;
  -- Same creation transaction run guard already revalidated the complete V050
  -- receipt/preview/import proof. The actual original retained ordinal is required.
  SELECT pr.receipt INTO payload FROM s3_har_image_response_import im JOIN s3_har_image_response_preview pr ON
   (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)=
   (im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
   WHERE (im.workspace_id,im.project_id,im.id,im.config_version_id,im.catalog_version)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id,p.catalog_version)
    AND im.status='COMMITTED' AND im.confirm_import AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND im.created_at<=p.created_at;
  IF NOT FOUND OR NEW.ordinal=(payload->>'documentOrdinal')::int OR NEW.ordinal>(payload#>>'{counts,nativeEntriesCount}')::int
   OR s3q_har_image_response_native_time(payload,'documentStartedAt') < p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400)
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(payload->'rows') j WHERE (j->>'ordinal')::int=NEW.ordinal AND (j->>'reportedStatus')::int IN (404,410) AND s3q_har_image_response_native_time(j,'startedAt')>=p.created_at-make_interval(secs=>least(p.max_age_days,30)*86400)) THEN RAISE EXCEPTION 'S6s invalid original retained HAR ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='LIGHTHOUSE_DELIVERY_OWNER' THEN
  IF s6s_prior_outer_revision(p.evaluator_revision,p.rule_ids)<>'stored-import-evaluator-v16' OR NOT p.rule_ids ? 'M-X8' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'LIGHTHOUSE_DELIVERY_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 1000 THEN RAISE EXCEPTION 'S6r invalid delivery evidence';END IF;
  -- Same creation transaction run guard already revalidated the complete V048
  -- receipt/preview/import proof. Check this original retained ordinal directly.
  SELECT pr.receipt INTO payload FROM s3_lighthouse_delivery_import im JOIN s3_lighthouse_delivery_preview pr ON
   (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)=
   (im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
   WHERE (im.workspace_id,im.project_id,im.id,im.config_version_id,im.catalog_version)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id,p.catalog_version)
    AND im.status='COMMITTED' AND im.confirm_import AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND im.created_at<=p.created_at;
  IF NOT FOUND THEN RAISE EXCEPTION 'S6r missing bound delivery receipt';END IF;
  audit_order:=CASE WHEN NEW.ordinal<=500 THEN 0 ELSE 1 END;
  original_ordinal:=NEW.ordinal-audit_order*500;
  audit_row:=payload->'audits'->audit_order;
  IF audit_row->>'state' IS DISTINCT FROM 'MEASURED' OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(audit_row->'items') j WHERE (j->>'ordinal')::int=original_ordinal AND (j->>'wastedBytes')::bigint>0) THEN RAISE EXCEPTION 'S6r invalid original retained delivery ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='SERP_ADVANCED_OWNER' THEN
  IF NOT ((s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v14' AND p.rule_ids ?| ARRAY['N-44','N-45','N-46']) OR (s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v15' AND p.rule_ids ? 'S-12')) OR s->>'freshness'<>'FRESH' OR NEW.kind<>'SERP_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 50000 THEN RAISE EXCEPTION 'S6p invalid SERP evidence';END IF;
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
 IF s6aa_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v23' AND NEW.rule_id='S-02' THEN PERFORM s6z_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='CANONRY_AGENT_JOURNEY_OWNER') THEN RAISE EXCEPTION 'S6z journey evidence only for selected V23 S-02';END IF;
 IF p.evaluator_revision='stored-import-evaluator-v28' AND NEW.rule_id='N-26' THEN PERFORM s6ae_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6ae_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v27' AND NEW.rule_id='M-63' THEN PERFORM s6ad_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6ad_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v26' AND NEW.rule_id='M-56' THEN PERFORM s6ac_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6ac_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v25' AND NEW.rule_id='N-10' THEN PERFORM s6ab_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6ab_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v24' AND NEW.rule_id='M-70' THEN PERFORM s6aa_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6z_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v22' AND NEW.rule_id='S-01' THEN PERFORM s6y_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='ELMO_AUDIT_MANIFEST_OWNER') THEN RAISE EXCEPTION 'S6y manifest evidence only for selected V22 S-01';END IF;
 IF s6y_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v21' AND NEW.rule_id='M-68' THEN PERFORM s6x_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='HAR_VIDEO_RESPONSE_OWNER') THEN RAISE EXCEPTION 'S6x video evidence only for selected V21 M-68';END IF;
 IF s6x_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v20' AND NEW.rule_id='F-06' THEN PERFORM s6w_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='ELMO_ARTICLE_PASSAGES_OWNER') THEN RAISE EXCEPTION 'S6w article_passages evidence only for selected V20 F-06';END IF;
 IF s6w_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v19' AND NEW.rule_id='M-66' THEN PERFORM s6v_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='ELMO_AGENT_READINESS_OWNER') THEN RAISE EXCEPTION 'S6v readiness evidence only for selected V19 M-66';END IF;
 IF s6v_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v18' AND NEW.rule_id='M-65' THEN PERFORM s6t_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='CANONRY_TRAFFIC_EVENTS_OWNER') THEN RAISE EXCEPTION 'S6t traffic evidence only for selected V18 M-65';END IF;
 IF s6t_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v17' AND NEW.rule_id='M-07' THEN PERFORM s6s_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='HAR_IMAGE_RESPONSE_OWNER') THEN RAISE EXCEPTION 'S6s HAR evidence only for selected V17 M-07';END IF;
 IF s6s_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v16' AND NEW.rule_id='M-X8' THEN PERFORM s6r_rule_proof(p,NEW);RETURN NEW;END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.evidence_ids) j(id) JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,j.id::uuid) WHERE row_ref.source='LIGHTHOUSE_DELIVERY_OWNER') THEN RAISE EXCEPTION 'S6r delivery evidence only for selected V16 M-X8';END IF;
 IF s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids)='stored-import-evaluator-v15' AND NEW.rule_id='S-12' THEN PERFORM s6q_rule_proof(p,NEW);RETURN NEW;END IF;
 IF s6r_prior_outer_revision(p.evaluator_revision,p.rule_ids) IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND s6p_rule(NEW.rule_id) THEN PERFORM s6p_rule_proof(p,NEW);RETURN NEW;END IF;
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
DECLARE src jsonb;expected jsonb;actual_refs jsonb;legacy_revision text;effective text;n int;legacy_cap int;legacy_n int;browser_n int;serp_n int;delivery_n int;har_n int;traffic_n int;readiness_n int;passages_n int;video_n int;manifest_n int;journey_n int;
BEGIN
 SELECT * INTO rr FROM s6_stored_run WHERE (workspace_id,project_id,id)=(w,pid,run_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S6m run unavailable';END IF;
 SELECT * INTO pl FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(w,pid,rr.plan_id);
 IF NOT FOUND OR pl.evaluator_revision NOT IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') OR s6m_plan_proof(pl) IS NOT TRUE
 OR rr.created_by IS DISTINCT FROM pl.created_by OR rr.plan_hash IS DISTINCT FROM pl.plan_hash OR rr.status IS DISTINCT FROM 'COMPLETED_PARTIAL'
 OR rr.request_sha256 IS DISTINCT FROM encode(sha256(convert_to(jsonb_build_object('planId',pl.id,'planHash',pl.plan_hash)::text,'UTF8')),'hex')
 OR NOT isfinite(rr.created_at) OR rr.created_at>clock_timestamp() OR rr.created_at<pl.created_at OR rr.created_at>=pl.expires_at OR rr.finished_at IS DISTINCT FROM rr.created_at
 THEN RAISE EXCEPTION 'S6m run envelope';END IF;
 effective:=s6l_prior_revision(pl);legacy_revision:=s6h_legacy_revision(pl);
 legacy_cap:=CASE WHEN effective='stored-import-evaluator-v9' THEN 3600 ELSE 3500 END;
 SELECT count(*) FILTER(WHERE source NOT IN ('BROWSER_COMPARISON_REPORT','SERP_ADVANCED_OWNER','LIGHTHOUSE_DELIVERY_OWNER','HAR_IMAGE_RESPONSE_OWNER','CANONRY_TRAFFIC_EVENTS_OWNER','ELMO_AGENT_READINESS_OWNER','ELMO_ARTICLE_PASSAGES_OWNER','HAR_VIDEO_RESPONSE_OWNER','ELMO_AUDIT_MANIFEST_OWNER','CANONRY_AGENT_JOURNEY_OWNER'))::int,count(*) FILTER(WHERE source='BROWSER_COMPARISON_REPORT')::int,count(*) FILTER(WHERE source='SERP_ADVANCED_OWNER')::int,count(*) FILTER(WHERE source='LIGHTHOUSE_DELIVERY_OWNER')::int,count(*) FILTER(WHERE source='HAR_IMAGE_RESPONSE_OWNER')::int,count(*) FILTER(WHERE source='CANONRY_TRAFFIC_EVENTS_OWNER')::int,count(*) FILTER(WHERE source='ELMO_AGENT_READINESS_OWNER')::int,count(*) FILTER(WHERE source='ELMO_ARTICLE_PASSAGES_OWNER')::int,count(*) FILTER(WHERE source='HAR_VIDEO_RESPONSE_OWNER')::int,count(*) FILTER(WHERE source='ELMO_AUDIT_MANIFEST_OWNER')::int,count(*) FILTER(WHERE source='CANONRY_AGENT_JOURNEY_OWNER')::int INTO legacy_n,browser_n,serp_n,delivery_n,har_n,traffic_n,readiness_n,passages_n,video_n,manifest_n,journey_n FROM s6_stored_evidence WHERE (workspace_id,project_id,s6_stored_evidence.run_id)=(w,pid,rr.id);
 IF journey_n>(CASE WHEN s6aa_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v23' AND pl.rule_ids ? 'S-02' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='CANONRY_AGENT_JOURNEY_OWNER') THEN 100 ELSE 0 END) OR manifest_n>(CASE WHEN pl.evaluator_revision='stored-import-evaluator-v28' THEN jsonb_array_length(s6ae_manifest_refs(pl)) WHEN pl.evaluator_revision='stored-import-evaluator-v27' THEN jsonb_array_length(s6ad_manifest_refs(pl)) WHEN pl.evaluator_revision='stored-import-evaluator-v26' THEN jsonb_array_length(s6ac_manifest_refs(pl)) WHEN pl.evaluator_revision='stored-import-evaluator-v25' THEN jsonb_array_length(s6ab_manifest_refs(pl)) WHEN s6z_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v22' AND pl.rule_ids ? 'S-01' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER') THEN 39 WHEN pl.evaluator_revision='stored-import-evaluator-v24' AND pl.rule_ids ? 'M-70' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='ELMO_AUDIT_MANIFEST_OWNER') THEN 1 ELSE 0 END) OR video_n>(CASE WHEN s6y_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v21' AND pl.rule_ids ? 'M-68' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='HAR_VIDEO_RESPONSE_OWNER') THEN 100 ELSE 0 END) OR passages_n>(CASE WHEN s6x_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v20' AND pl.rule_ids ? 'F-06' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='ELMO_ARTICLE_PASSAGES_OWNER') THEN 100 ELSE 0 END) OR readiness_n>(CASE WHEN s6w_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v19' AND pl.rule_ids ? 'M-66' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='ELMO_AGENT_READINESS_OWNER') THEN 100 ELSE 0 END) OR traffic_n>(CASE WHEN s6v_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v18' AND pl.rule_ids ? 'M-65' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='CANONRY_TRAFFIC_EVENTS_OWNER') THEN 100 ELSE 0 END) OR har_n>(CASE WHEN s6t_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v17' AND pl.rule_ids ? 'M-07' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='HAR_IMAGE_RESPONSE_OWNER') THEN 100 ELSE 0 END) OR delivery_n>(CASE WHEN s6s_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v16' AND pl.rule_ids ? 'M-X8' AND EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='LIGHTHOUSE_DELIVERY_OWNER') THEN 100 ELSE 0 END) OR legacy_n>legacy_cap OR browser_n>200 OR serp_n>(CASE WHEN NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER') THEN 0 WHEN s6r_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v15' THEN 100 + CASE WHEN pl.rule_ids ?| ARRAY['N-44','N-45','N-46'] THEN 300 ELSE 0 END ELSE 300 END) OR (serp_n>0 AND (s6r_prior_outer_revision(pl.evaluator_revision,pl.rule_ids) NOT IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='SERP_ADVANCED_OWNER'))) OR (browser_n>0 AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'='BROWSER_COMPARISON_REPORT')) THEN RAISE EXCEPTION 'S6m distinct evidence partition cap';END IF;
 IF (SELECT count(*) FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id))<>jsonb_array_length(pl.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) AND NOT pl.rule_ids ? x.rule_id)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) AND x.evidence_ids ? e.id::text))
 THEN RAISE EXCEPTION 'S6m incomplete exact rule/evidence union';END IF;
 IF pl.evaluator_revision='stored-import-evaluator-v28' THEN
  expected:=s6ae_manifest_refs(pl);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',e.source,'importId',e.import_id,'kind',e.kind,'ordinal',e.ordinal) ORDER BY e.ordinal,e.id),'[]'::jsonb) INTO actual_refs FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND e.source='ELMO_AUDIT_MANIFEST_OWNER';
  IF actual_refs IS DISTINCT FROM expected THEN RAISE EXCEPTION 'S6ae exact shared evidence union';END IF;
 END IF;
 IF pl.evaluator_revision='stored-import-evaluator-v27' THEN
  expected:=s6ad_manifest_refs(pl);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',e.source,'importId',e.import_id,'kind',e.kind,'ordinal',e.ordinal) ORDER BY e.ordinal,e.id),'[]'::jsonb) INTO actual_refs FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND e.source='ELMO_AUDIT_MANIFEST_OWNER';
  IF actual_refs IS DISTINCT FROM expected THEN RAISE EXCEPTION 'S6ad exact shared evidence union';END IF;
 END IF;
 IF pl.evaluator_revision='stored-import-evaluator-v26' THEN
  expected:=s6ac_manifest_refs(pl);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',e.source,'importId',e.import_id,'kind',e.kind,'ordinal',e.ordinal) ORDER BY e.ordinal,e.id),'[]'::jsonb) INTO actual_refs FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND e.source='ELMO_AUDIT_MANIFEST_OWNER';
  IF actual_refs IS DISTINCT FROM expected THEN RAISE EXCEPTION 'S6ac exact shared evidence union';END IF;
 END IF;
 IF pl.evaluator_revision='stored-import-evaluator-v25' THEN
  expected:=s6ab_manifest_refs(pl);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',e.source,'importId',e.import_id,'kind',e.kind,'ordinal',e.ordinal) ORDER BY e.ordinal,e.id),'[]'::jsonb) INTO actual_refs FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND e.source='ELMO_AUDIT_MANIFEST_OWNER';
  IF actual_refs IS DISTINCT FROM expected THEN RAISE EXCEPTION 'S6ab exact shared evidence union';END IF;
 END IF;
 IF pl.evaluator_revision='stored-import-evaluator-v24' AND EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) AND e.source='ELMO_AUDIT_MANIFEST_OWNER' GROUP BY e.source,e.import_id,e.kind,e.ordinal HAVING count(*)<>1) THEN RAISE EXCEPTION 'S6aa duplicate shared evidence row';END IF;
 FOR ev IN SELECT * FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(w,pid,rr.id) LOOP
  SELECT j INTO src FROM jsonb_array_elements(pl.sources) j WHERE j->>'source'=ev.source AND (j->>'importId')::uuid=ev.import_id;
  IF NOT FOUND OR ev.normalized_sha256 IS DISTINCT FROM src->>'normalizedSha256' THEN RAISE EXCEPTION 'S6m unbound historical evidence';END IF;
 END LOOP;
 FOR r IN SELECT * FROM s6_stored_rule_result x WHERE (x.workspace_id,x.project_id,x.run_id)=(w,pid,rr.id) LOOP
  IF r.catalog_version IS DISTINCT FROM pl.catalog_version OR NOT s1_fixture_code_list_valid(r.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(r.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$')
   OR jsonb_typeof(r.evidence_ids) IS DISTINCT FROM 'array' OR jsonb_array_length(r.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(r.evidence_ids))<>jsonb_array_length(r.evidence_ids)
   OR r.matched_evidence_count<>jsonb_array_length(r.evidence_ids)+r.omitted_evidence_count THEN RAISE EXCEPTION 'S6m historical result shape';END IF;
  n:=jsonb_array_length(r.evidence_ids);
  IF s6aa_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v23' AND r.rule_id='S-02' THEN PERFORM s6z_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='CANONRY_AGENT_JOURNEY_OWNER') THEN RAISE EXCEPTION 'S6z unexpected journey evidence in prior rule';END IF;
  IF pl.evaluator_revision='stored-import-evaluator-v28' AND r.rule_id='N-26' THEN PERFORM s6ae_rule_proof(pl,r);CONTINUE;END IF;
  IF s6ae_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v27' AND r.rule_id='M-63' THEN PERFORM s6ad_rule_proof(pl,r);CONTINUE;END IF;
  IF s6ad_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v26' AND r.rule_id='M-56' THEN PERFORM s6ac_rule_proof(pl,r);CONTINUE;END IF;
  IF s6ac_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v25' AND r.rule_id='N-10' THEN PERFORM s6ab_rule_proof(pl,r);CONTINUE;END IF;
  IF s6ab_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v24' AND r.rule_id='M-70' THEN PERFORM s6aa_rule_proof(pl,r);CONTINUE;END IF;
  IF s6z_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v22' AND r.rule_id='S-01' THEN PERFORM s6y_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='ELMO_AUDIT_MANIFEST_OWNER') THEN RAISE EXCEPTION 'S6y unexpected manifest evidence in prior rule';END IF;
  IF s6y_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v21' AND r.rule_id='M-68' THEN PERFORM s6x_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='HAR_VIDEO_RESPONSE_OWNER') THEN RAISE EXCEPTION 'S6x unexpected video evidence in prior rule';END IF;
  IF s6x_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v20' AND r.rule_id='F-06' THEN PERFORM s6w_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='ELMO_ARTICLE_PASSAGES_OWNER') THEN RAISE EXCEPTION 'S6w unexpected article_passages evidence in prior rule';END IF;
  IF s6w_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v19' AND r.rule_id='M-66' THEN PERFORM s6v_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='ELMO_AGENT_READINESS_OWNER') THEN RAISE EXCEPTION 'S6v unexpected readiness evidence in prior rule';END IF;
  IF s6v_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v18' AND r.rule_id='M-65' THEN PERFORM s6t_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='CANONRY_TRAFFIC_EVENTS_OWNER') THEN RAISE EXCEPTION 'S6t unexpected traffic evidence in prior rule';END IF;
  IF s6t_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v17' AND r.rule_id='M-07' THEN PERFORM s6s_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='HAR_IMAGE_RESPONSE_OWNER') THEN RAISE EXCEPTION 'S6s unexpected HAR evidence in prior rule';END IF;
  IF s6s_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v16' AND r.rule_id='M-X8' THEN PERFORM s6r_rule_proof(pl,r);CONTINUE;END IF;
  IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(r.evidence_ids) ids(id) JOIN s6_stored_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(w,pid,rr.id,ids.id::uuid) WHERE e.source='LIGHTHOUSE_DELIVERY_OWNER') THEN RAISE EXCEPTION 'S6r unexpected delivery evidence in prior rule';END IF;
  IF s6r_prior_outer_revision(pl.evaluator_revision,pl.rule_ids)='stored-import-evaluator-v15' AND r.rule_id='S-12' THEN PERFORM s6q_rule_proof(pl,r);CONTINUE;END IF;
  IF s6r_prior_outer_revision(pl.evaluator_revision,pl.rule_ids) IN ('stored-import-evaluator-v14','stored-import-evaluator-v15') AND s6p_rule(r.rule_id) THEN PERFORM s6p_rule_proof(pl,r);CONTINUE;END IF;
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v11','stored-import-evaluator-v12','stored-import-evaluator-v13','stored-import-evaluator-v14','stored-import-evaluator-v15','stored-import-evaluator-v16','stored-import-evaluator-v17','stored-import-evaluator-v18','stored-import-evaluator-v19','stored-import-evaluator-v20','stored-import-evaluator-v21','stored-import-evaluator-v22','stored-import-evaluator-v23','stored-import-evaluator-v24','stored-import-evaluator-v25','stored-import-evaluator-v26','stored-import-evaluator-v27','stored-import-evaluator-v28') THEN PERFORM s6m_run_proof(NEW.workspace_id,NEW.project_id,NEW.id);RETURN NULL;END IF;
 IF (SELECT count(*) FROM s6_stored_rule_result WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))<>jsonb_array_length(p.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result rr WHERE (rr.workspace_id,rr.project_id,rr.run_id)=(e.workspace_id,e.project_id,e.run_id) AND rr.evidence_ids ? e.id::text))
 OR (p.evaluator_revision='stored-import-evaluator-v10' AND s6l_prior_revision(p)<>'stored-import-evaluator-v9' AND (SELECT count(*) FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))>3500)
 OR (s6l_prior_revision(p)='stored-import-evaluator-v9' AND (SELECT count(*) FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))>3600)
 THEN RAISE EXCEPTION 'S6 incomplete atomic run';END IF;RETURN NULL;
END $$;

REVOKE EXECUTE ON FUNCTION s6ae_prior_outer_revision(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6ae_residual_sources(text,jsonb,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6ae_residual_rules(text,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6ae_expected(s6_stored_plan) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6ae_rule_proof(s6_stored_plan,s6_stored_rule_result) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6ae_manifest_refs(s6_stored_plan) FROM PUBLIC;
