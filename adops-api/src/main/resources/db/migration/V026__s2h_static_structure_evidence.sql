-- S2h v5 shared acquisition, append-only static structure evidence; V1-V4 historical rows and digests untouched.
ALTER TABLE s2_live_preview DROP CONSTRAINT s2e_preview_revision,
 ADD CONSTRAINT s2e_preview_revision CHECK((quota_revision='live-http-pilot-v1' AND acquisition_roots IS NULL AND missing_url IS NOT NULL AND expected_missing) OR
 (quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') AND acquisition_roots IS NOT NULL AND jsonb_typeof(acquisition_roots)='array' AND jsonb_array_length(acquisition_roots) BETWEEN 1 AND 8));
ALTER TABLE s2_live_result DROP CONSTRAINT s2e_result_verdict,
 ADD CONSTRAINT s2e_result_verdict CHECK((result_revision='http-live-m08-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND (verdict='NO_DATA' OR evidence_id IS NOT NULL)) OR
 (result_revision='acquired-audit-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA','NOT_APPLICABLE') AND evidence_id IS NULL) OR
 (result_revision IN ('static-http-v3','static-content-http-v4','static-structure-http-v5') AND verdict IN ('FAIL','PARTIAL','NO_DATA') AND NOT complete AND evidence_id IS NULL));
CREATE FUNCTION s2h_structure_rule(r text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT r IN ('M-22','M-29','M-32','M-39','M-40','M-42','M-43','M-45','M-49','M-67','M-71');
$$;
CREATE FUNCTION s2h_missing_sources(r text) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE r
  WHEN 'M-22' THEN '["ANCHOR_VALIDATION","LINK_INVENTORY","RENDERED_DOM","TARGET_HTTP"]'::jsonb
  WHEN 'M-29' THEN '["EDITOR_REVIEW","NAVIGATION_PATH","SECTION_INVENTORY","TARGET_HTTP"]'::jsonb
  WHEN 'M-32' THEN '["EDITOR_REVIEW","LANGUAGE_CONTEXT","TEMPLATE_INVENTORY"]'::jsonb
  WHEN 'M-39' THEN '["ACCESSIBLE_NAME","EDITOR_REVIEW","RENDERED_DOM","TARGET_CONTENT"]'::jsonb
  WHEN 'M-40' THEN '["RENDERED_NAVIGATION","SCHEMA_VALIDATOR","TARGET_HTTP","TEMPLATE_INVENTORY"]'::jsonb
  WHEN 'M-42' THEN '["EDITOR_REVIEW","IMAGE_APPLICABILITY","LANGUAGE_CONTEXT","RENDERED_DOM"]'::jsonb
  WHEN 'M-43' THEN '["COMPUTED_STYLE","EDITOR_REVIEW","INTERACTION_STATES","RENDERED_DOM"]'::jsonb
  WHEN 'M-45' THEN '["EDITOR_REVIEW","PLACEMENT_REGISTRY","RENDERED_DOM","TARGET_HTTP"]'::jsonb
  WHEN 'M-49' THEN '["INDEXABILITY","LANGUAGE_CONTENT","RECIPROCAL_ALTERNATES","SITEMAP_XML","TARGET_HTTP"]'::jsonb
  WHEN 'M-67' THEN '["AGENT_READINESS","BLOCK_APPLICABILITY","CRAWLER_ACCESS","RENDERED_DOM"]'::jsonb
  WHEN 'M-71' THEN '["AGENT_READINESS","CDN_POLICY","ENFORCEMENT_EVIDENCE","PATH_POLICY"]'::jsonb END;
$$;
CREATE FUNCTION s2h_validate_structure_policy(row_policy jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE rid text:=row_policy->>'ruleId';DECLARE p jsonb:=row_policy->'policy';DECLARE t jsonb;DECLARE urls jsonb:='[]';DECLARE last_url text;DECLARE expected_keys text[];DECLARE item jsonb;DECLARE ent record;DECLARE ord int;
BEGIN
 IF NOT s3f_shape(p,ARRAY['ruleId','targets']) OR p->>'ruleId' IS DISTINCT FROM rid OR jsonb_typeof(p->'targets') IS DISTINCT FROM 'array' OR jsonb_array_length(p->'targets') NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S2h structure policy shape';END IF;
 FOR t IN SELECT value FROM jsonb_array_elements(p->'targets') LOOP
  expected_keys:=CASE rid WHEN 'M-22' THEN ARRAY['url','expectedRelativeHrefTargets'] WHEN 'M-29' THEN ARRAY['url','expectedSectionUrlHashes'] WHEN 'M-32' THEN ARRAY['url','maxPathTokenOccurrences','maxPathChars','excludedTokenHashes'] WHEN 'M-39' THEN ARRAY['url','genericAnchorTextHashes'] WHEN 'M-40' THEN ARRAY['url','expectedItems'] WHEN 'M-42' THEN ARRAY['url','maxTokenOccurrences','maxCommaPhrases','excludedImageSrcHashes'] WHEN 'M-45' THEN ARRAY['url','registeredExternalTargets'] WHEN 'M-49' THEN ARRAY['url','expectedAlternates'] WHEN 'M-67' THEN ARRAY['url','requireIndexableDeclaration','requireSnippetAllowed','minSnippetChars','prohibitDataNosnippet'] WHEN 'M-71' THEN ARRAY['url','expectedSignals'] ELSE ARRAY['url'] END;
  IF NOT s3f_shape(t,expected_keys) OR jsonb_typeof(t->'url') IS DISTINCT FROM 'string' OR (last_url IS NOT NULL AND t->>'url' COLLATE "C"<=last_url COLLATE "C") THEN RAISE EXCEPTION 'S2h exact sorted structure target policy';END IF;last_url:=t->>'url';urls:=urls||jsonb_build_array(last_url);
  IF rid='M-22' THEN
   IF jsonb_typeof(t->'expectedRelativeHrefTargets') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(t->'expectedRelativeHrefTargets')) NOT BETWEEN 1 AND 100 OR EXISTS(SELECT 1 FROM jsonb_each(t->'expectedRelativeHrefTargets') e WHERE e.key !~ '^[0-9a-f]{64}$' OR NOT s3f_sha(e.value)) THEN RAISE EXCEPTION 'S2h expected relative hash map';END IF;
  ELSIF rid='M-29' AND NOT s2g_hash_array(t->'expectedSectionUrlHashes',1,100) THEN RAISE EXCEPTION 'S2h expected section hash inventory';
  ELSIF rid='M-32' AND (NOT s2f_int(t->'maxPathTokenOccurrences',1,100) OR NOT s2f_int(t->'maxPathChars',1,8192) OR NOT s2g_hash_array(t->'excludedTokenHashes',0,100)) THEN RAISE EXCEPTION 'S2h bounded path policy';
  ELSIF rid='M-39' AND NOT s2g_hash_array(t->'genericAnchorTextHashes',0,100) THEN RAISE EXCEPTION 'S2h generic anchor hash inventory';
  ELSIF rid='M-40' THEN
   IF jsonb_typeof(t->'expectedItems') IS DISTINCT FROM 'array' OR jsonb_array_length(t->'expectedItems') NOT BETWEEN 1 AND 20 THEN RAISE EXCEPTION 'S2h breadcrumb policy shape';END IF;
   ord:=0;FOR item IN SELECT value FROM jsonb_array_elements(t->'expectedItems') LOOP
    ord:=ord+1;IF NOT s3f_shape(item,ARRAY['position','itemSha256','nameSha256']) OR NOT s2f_int(item->'position',ord,ord) OR NOT s3f_sha(item->'itemSha256') OR NOT s3f_sha(item->'nameSha256') THEN RAISE EXCEPTION 'S2h exact breadcrumb order';END IF;
   END LOOP;
  ELSIF rid='M-42' AND (NOT s2f_int(t->'maxTokenOccurrences',1,100) OR NOT s2f_int(t->'maxCommaPhrases',1,100) OR NOT s2g_hash_array(t->'excludedImageSrcHashes',0,100)) THEN RAISE EXCEPTION 'S2h image policy limits';
  ELSIF rid='M-45' THEN
   IF jsonb_typeof(t->'registeredExternalTargets') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(t->'registeredExternalTargets')) NOT BETWEEN 1 AND 100 OR EXISTS(SELECT 1 FROM jsonb_each(t->'registeredExternalTargets') e WHERE e.key !~ '^[0-9a-f]{64}$' OR NOT s2g_sorted_text_array(e.value,1,3) OR NOT s2f_enum_array(e.value,ARRAY['nofollow','sponsored','ugc'],1,3)) THEN RAISE EXCEPTION 'S2h registered external target policy';END IF;
  ELSIF rid='M-49' THEN
   IF jsonb_typeof(t->'expectedAlternates') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(t->'expectedAlternates')) NOT BETWEEN 1 AND 100 OR EXISTS(SELECT 1 FROM jsonb_each(t->'expectedAlternates') e WHERE e.key !~ '^([a-z]{2,3}(-[A-Z]{2})?|x-default)$' OR NOT s3f_sha(e.value)) THEN RAISE EXCEPTION 'S2h alternate policy';END IF;
  ELSIF rid='M-67' THEN
   IF jsonb_typeof(t->'requireIndexableDeclaration') IS DISTINCT FROM 'boolean' OR jsonb_typeof(t->'requireSnippetAllowed') IS DISTINCT FROM 'boolean' OR NOT s2f_int(t->'minSnippetChars',0,1000000) OR jsonb_typeof(t->'prohibitDataNosnippet') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2h robots meta policy';END IF;
  ELSIF rid='M-71' THEN
   IF last_url !~ '^https?://[^/]+/robots[.]txt$' OR jsonb_typeof(t->'expectedSignals') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(t->'expectedSignals')) NOT BETWEEN 1 AND 20 THEN RAISE EXCEPTION 'S2h exact robots signals policy';END IF;
   FOR ent IN SELECT key,value FROM jsonb_each(t->'expectedSignals') LOOP
    IF ent.key !~ '^([a-z][a-z0-9_-]{0,127}|[*])$' OR jsonb_typeof(ent.value) IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(ent.value)) NOT BETWEEN 1 AND 3 OR EXISTS(SELECT 1 FROM jsonb_each(ent.value) e WHERE e.key NOT IN ('search','ai-input','ai-train') OR NOT s2f_enum(e.value,ARRAY['YES','NO'])) THEN RAISE EXCEPTION 'S2h robots signal map';END IF;
   END LOOP;
  END IF;
 END LOOP;
 IF urls IS DISTINCT FROM row_policy->'targetUrls' THEN RAISE EXCEPTION 'S2h structure target inventory mismatch';END IF;
END $$;
CREATE OR REPLACE FUNCTION s2e_validate_preview(v s2_live_preview,d s2_future_audit_draft) RETURNS void LANGUAGE plpgsql AS $$
DECLARE s s2_scope_version%ROWTYPE;DECLARE policy jsonb;DECLARE root jsonb;DECLARE url text;DECLARE rid text;DECLARE last_rule text;DECLARE last_url text;DECLARE ord int:=0;DECLARE active int:=0;DECLARE all_urls jsonb:='[]';DECLARE redirect_destinations text[];
BEGIN
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(d.workspace_id,d.project_id,d.scope_version_id);
 IF NOT FOUND OR jsonb_typeof(v.rule_policy)<>'array' OR jsonb_array_length(v.rule_policy)<>jsonb_array_length(d.selected_rule_ids) OR octet_length(convert_to(v.rule_policy::text,'UTF8'))>65536 OR octet_length(convert_to(v.acquisition_roots::text,'UTF8'))>65536 THEN RAISE EXCEPTION 'S2e invalid policy inventory'; END IF;
 FOR policy IN SELECT value FROM jsonb_array_elements(v.rule_policy) LOOP
   IF jsonb_typeof(policy)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(policy))<>5 OR NOT policy ?& ARRAY['ruleId','targetUrls','evaluatorRevision','requiredSources','policy'] OR jsonb_typeof(policy->'ruleId')<>'string' OR jsonb_typeof(policy->'targetUrls')<>'array' OR jsonb_typeof(policy->'requiredSources')<>'array' OR jsonb_array_length(policy->'targetUrls')>100 OR jsonb_array_length(policy->'requiredSources')>16 THEN RAISE EXCEPTION 'S2e policy shape'; END IF;
   rid=policy->>'ruleId';IF NOT d.selected_rule_ids ? rid OR (last_rule IS NOT NULL AND rid COLLATE "C"<=last_rule COLLATE "C") THEN RAISE EXCEPTION 'S2e exact sorted selected rules required'; END IF;last_rule=rid;
   IF v.quota_revision='live-http-audit-v5' AND s2h_structure_rule(rid) AND policy->'requiredSources' IS DISTINCT FROM
    (SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM jsonb_array_elements_text(s2h_missing_sources(rid)||'["HTTP"]'::jsonb) x) THEN RAISE EXCEPTION 'S2h exact required sources';END IF;
   IF policy->'policy'='null'::jsonb THEN
      IF policy->'targetUrls'<>'[]'::jsonb OR policy->>'evaluatorRevision' IS DISTINCT FROM (CASE WHEN rid IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') THEN 'acquired-audit-v1' WHEN v.quota_revision IN ('live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') AND s2f_static_rule(rid) THEN 'static-html-evidence-v1' WHEN v.quota_revision IN ('live-http-audit-v4','live-http-audit-v5') AND s2g_content_rule(rid) THEN 'static-content-evidence-v1' WHEN v.quota_revision='live-http-audit-v5' AND s2h_structure_rule(rid) THEN 'static-structure-evidence-v1' ELSE 'UNIMPLEMENTED' END) THEN RAISE EXCEPTION 'S2e omitted policy shape'; END IF;
   ELSE
      IF v.quota_revision IN ('live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') AND s2f_static_rule(rid) THEN
        IF policy->>'evaluatorRevision' IS DISTINCT FROM 'static-html-evidence-v1' THEN RAISE EXCEPTION 'S2f static evaluator revision';END IF;
        PERFORM s2f_validate_static_policy(policy);
      ELSIF v.quota_revision IN ('live-http-audit-v4','live-http-audit-v5') AND s2g_content_rule(rid) THEN
        IF policy->>'evaluatorRevision' IS DISTINCT FROM 'static-content-evidence-v1' THEN RAISE EXCEPTION 'S2g content evaluator revision';END IF;
        PERFORM s2g_validate_content_policy(policy);
      ELSIF v.quota_revision='live-http-audit-v5' AND s2h_structure_rule(rid) THEN
        IF policy->>'evaluatorRevision' IS DISTINCT FROM 'static-structure-evidence-v1' THEN RAISE EXCEPTION 'S2h structure evaluator revision';END IF;
        PERFORM s2h_validate_structure_policy(policy);
      ELSIF rid NOT IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') OR policy->>'evaluatorRevision'<>'acquired-audit-v1' OR jsonb_typeof(policy->'policy')<>'object' THEN RAISE EXCEPTION 'S2e unsupported rule policy'; END IF;active=active+1;
   END IF;
   FOR url IN SELECT jsonb_array_elements_text(policy->'targetUrls') LOOP
      IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=url) THEN RAISE EXCEPTION 'S2e policy target outside exact scope'; END IF;all_urls=all_urls||jsonb_build_array(url);
   END LOOP;
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(policy->'requiredSources') t WHERE jsonb_typeof(t)<>'string' OR length(t#>>'{}')>64 OR (t#>>'{}') !~ '^[A-Za-z0-9._:-]+$') THEN RAISE EXCEPTION 'S2e source shape'; END IF;
 END LOOP;
 IF active=0 OR jsonb_typeof(v.acquisition_roots)<>'array' OR jsonb_array_length(v.acquisition_roots) NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S2e at least one acquisition root required'; END IF;
 FOR root IN SELECT value FROM jsonb_array_elements(v.acquisition_roots) LOOP
   ord=ord+1;
   IF jsonb_typeof(root)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(root))<>4 OR NOT root ?& ARRAY['ordinal','rootUrl','allowedUrls','maxRedirects'] OR root->>'ordinal'<>ord::text OR root->>'maxRedirects' NOT IN ('0','3') OR jsonb_typeof(root->'rootUrl')<>'string' OR jsonb_typeof(root->'allowedUrls')<>'array' OR jsonb_array_length(root->'allowedUrls') NOT BETWEEN 1 AND 4 THEN RAISE EXCEPTION 'S2e root shape'; END IF;
   url=root->>'rootUrl';IF NOT all_urls ? url OR (last_url IS NOT NULL AND url COLLATE "C"<=last_url COLLATE "C") OR NOT root->'allowedUrls' ? url OR (root->>'maxRedirects'='0' AND jsonb_array_length(root->'allowedUrls')<>1) THEN RAISE EXCEPTION 'S2e exact sorted roots required'; END IF;last_url=url;
   IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(root->'allowedUrls'))<>jsonb_array_length(root->'allowedUrls') THEN RAISE EXCEPTION 'S2e root duplicate allowlist'; END IF;
   FOR url IN SELECT jsonb_array_elements_text(root->'allowedUrls') LOOP IF NOT all_urls ? url OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=url) THEN RAISE EXCEPTION 'S2e walk allowlist outside exact policy/scope'; END IF;END LOOP;
 END LOOP;
 IF v.quota_revision IN ('live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') THEN
  -- Every static target is an explicit root; static-only roots may not redirect. A shared redirect
  -- root is permitted only where an existing V2 redirect policy actually requires that root.
  IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) pr CROSS JOIN LATERAL jsonb_array_elements_text(pr->'targetUrls') AS x(url)
    WHERE pr->>'evaluatorRevision' IN ('static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1') AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v.acquisition_roots) rr WHERE rr->>'rootUrl'=x.url)) THEN RAISE EXCEPTION 'S2f missing static acquisition root';END IF;
  FOR root IN SELECT r FROM jsonb_array_elements(v.acquisition_roots) r WHERE r->>'maxRedirects'<>'0' AND EXISTS(
      SELECT 1 FROM jsonb_array_elements(v.rule_policy) pr WHERE pr->>'evaluatorRevision' IN ('static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1') AND pr->'targetUrls' ? (r->>'rootUrl'))
  LOOP
    url:=root->>'rootUrl';
    SELECT array_agg(DISTINCT candidate.destination) INTO redirect_destinations FROM (
      SELECT old->'policy'->>'canonicalUrl' AS destination
        FROM jsonb_array_elements(v.rule_policy) old
        WHERE old->>'evaluatorRevision'='acquired-audit-v1' AND old->>'ruleId'='M-01'
          AND old->'policy'->'mirrorUrls' ? url
      UNION ALL
      SELECT z->>'to' AS destination FROM jsonb_array_elements(v.rule_policy) old
        CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN jsonb_typeof(old->'policy'->'pairs')='array'
                                                    THEN old->'policy'->'pairs' ELSE '[]'::jsonb END) z
        WHERE old->>'evaluatorRevision'='acquired-audit-v1' AND old->>'ruleId' IN ('M-02','M-03','M-04') AND z->>'from'=url
    ) candidate;
    IF cardinality(redirect_destinations) IS DISTINCT FROM 1 OR redirect_destinations[1] IS NULL OR redirect_destinations[1]=url
       OR jsonb_array_length(root->'allowedUrls')<>2 OR NOT root->'allowedUrls' ? redirect_destinations[1] THEN
       RAISE EXCEPTION 'S2f static redirect requires exact explicit shared source and destination';
    END IF;
  END LOOP;
 END IF;
 -- A known missing assertion always evaluates direct response only, never a redirect walk.
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) p WHERE p->>'ruleId'='M-08' AND p->'policy'<>'null'::jsonb AND (p->'policy'->'confirmKnownMissing' IS DISTINCT FROM 'true'::jsonb OR NOT (p->'targetUrls' ? (p->'policy'->>'missingUrl')) OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v.acquisition_roots) r WHERE r->>'rootUrl'=p->'policy'->>'missingUrl' AND r->>'maxRedirects'='0'))) THEN RAISE EXCEPTION 'S2e missing assertion/root required'; END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) p JOIN jsonb_array_elements(v.acquisition_roots) r ON p->'policy'->>'missingUrl'=r->>'rootUrl' WHERE p->>'ruleId'='M-08' AND p->'policy'<>'null'::jsonb AND r->>'maxRedirects'<>'0') THEN RAISE EXCEPTION 'S2e missing URL must not redirect'; END IF;
END; $$;
CREATE OR REPLACE FUNCTION s2d_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d s2_future_audit_draft%ROWTYPE;DECLARE s s2_scope_version%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner,true);
 d:=s2d_current_draft(NEW.workspace_id,NEW.project_id,NEW.draft_id);
 IF (SELECT count(*) FROM s2_live_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S2d preview limit'; END IF;
 IF NEW.quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') THEN
   PERFORM s2e_validate_preview(NEW,d);NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
 END IF;
 IF NOT d.selected_rule_ids ? 'M-08' OR NOT NEW.expected_missing THEN RAISE EXCEPTION 'S2d M-08 explicit missing assertion required'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,d.scope_version_id);
 IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=NEW.missing_url) THEN RAISE EXCEPTION 'S2d target outside exact scope'; END IF;
 NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;
 NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.rule_policy=s2d_pilot_policy(d.selected_rule_ids,NEW.missing_url);
 NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2d_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE policy jsonb;DECLARE ord int;DECLARE res s2_live_result%ROWTYPE;DECLARE v2 boolean;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d run missing'; END IF;
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF TG_OP='INSERT' THEN
   IF rr.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d frozen job set'; END IF;
   SELECT t.value,t.ordinality::int INTO policy,ord FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND t.value->>'ruleId'=NEW.rule_id;
   IF NOT FOUND OR NEW.ordinal<>ord THEN RAISE EXCEPTION 'S2d job rule not in preview'; END IF;
   NEW.target_url=policy->'targetUrls'->>0;NEW.evaluator_revision=policy->>'evaluatorRevision';NEW.attempt=0;NEW.lease_until=NULL;
   IF (NOT v2 AND NEW.rule_id='M-08') OR (v2 AND NEW.evaluator_revision IN ('acquired-audit-v1','static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1') AND policy->'policy'<>'null'::jsonb) THEN NEW.status='QUEUED';NEW.verdict=NULL;NEW.reason=NULL; ELSE NEW.status='SKIPPED';NEW.verdict='NO_DATA';NEW.reason=CASE WHEN v2 AND (NEW.rule_id IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') OR NEW.evaluator_revision IN ('static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1')) THEN 'POLICY_MISSING' ELSE 'LIVE_RULE_UNSUPPORTED' END; END IF;RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,NEW.rule_id,NEW.ordinal,NEW.target_url,NEW.evaluator_revision) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.run_id,OLD.id,OLD.rule_id,OLD.ordinal,OLD.target_url,OLD.evaluator_revision) THEN RAISE EXCEPTION 'S2d immutable job binding'; END IF;
 IF OLD.status IN ('SKIPPED','COMPLETED','ERROR','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal job immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' AND rr.status='RUNNING' THEN
   PERFORM s2d_live_gate();PERFORM s2d_current_consent(rr.workspace_id,rr.project_id,rr.consent_id);NEW.attempt=1;NEW.lease_until=least(rr.started_at+interval '120 seconds',clock_timestamp()+CASE WHEN v2 THEN interval '120 seconds' ELSE interval '60 seconds' END);NEW.verdict=NULL;NEW.reason=NULL;
 ELSIF NEW.status IN ('COMPLETED','ERROR','CANCELLED') THEN
   SELECT * INTO res FROM s2_live_result WHERE workspace_id=OLD.workspace_id AND job_id=OLD.id;
   IF NOT FOUND OR ROW(res.attempt,res.status,res.verdict,res.reason) IS DISTINCT FROM ROW(OLD.attempt,NEW.status,NEW.verdict,NEW.reason) THEN RAISE EXCEPTION 'S2d matching terminal result required'; END IF;
   NEW.attempt=OLD.attempt;NEW.lease_until=NULL;
 ELSE RAISE EXCEPTION 'S2d invalid job transition'; END IF;RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2e_claim(w uuid,p uuid,r uuid) RETURNS s2_live_run LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE; BEGIN
 PERFORM s2d_live_gate();PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(w,p,r) FOR UPDATE;
 IF NOT FOUND OR rr.status<>'RUNNING' OR rr.started_at IS NULL OR rr.started_at+interval '120 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(w,p,rr.preview_id) AND quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5')) THEN RAISE EXCEPTION 'S2e active v2 run required'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status='RUNNING' AND attempt=1 AND lease_until>clock_timestamp()) OR EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status IN ('QUEUED','RUNNING') AND (status<>'RUNNING' OR attempt<>1 OR lease_until IS NULL OR lease_until<=clock_timestamp())) THEN RAISE EXCEPTION 'S2e stale attempts'; END IF;
 PERFORM s2d_current_consent(w,p,rr.consent_id);RETURN rr;
END; $$;
CREATE OR REPLACE FUNCTION s2e_link_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_v2_walk_evidence%ROWTYPE;BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT * INTO e FROM s2_live_v2_walk_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.evidence_id);
 IF NOT FOUND OR j.status<>'RUNNING' OR j.evaluator_revision<>'acquired-audit-v1' OR NOT EXISTS(SELECT 1 FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) policy WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND policy->>'ruleId'=j.rule_id AND policy->'targetUrls' ? e.root_url) THEN RAISE EXCEPTION 'S2e result evidence scope mismatch'; END IF;RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2d_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_evidence%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE v2 boolean;DECLARE policy jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) FOR UPDATE;
 IF NOT FOUND OR j.attempt<>NEW.attempt THEN RAISE EXCEPTION 'S2d result attempt mismatch'; END IF;
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v2 THEN
   NEW.result_revision=CASE WHEN j.evaluator_revision='static-html-evidence-v1' THEN 'static-http-v3' WHEN j.evaluator_revision='static-content-evidence-v1' THEN 'static-content-http-v4' WHEN j.evaluator_revision='static-structure-evidence-v1' THEN 'static-structure-http-v5' ELSE 'acquired-audit-v1' END;
   IF NEW.result_revision IN ('static-http-v3','static-content-http-v4','static-structure-http-v5') AND (NEW.complete OR NEW.verdict NOT IN ('FAIL','PARTIAL','NO_DATA')) THEN RAISE EXCEPTION 'S2f static result incomplete only';END IF;IF NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2e legacy evidence forbidden'; END IF;
   SELECT value INTO policy FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND value->>'ruleId'=j.rule_id;
   IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason IS DISTINCT FROM j.reason THEN RAISE EXCEPTION 'S2e unsupported result mismatch'; END IF;
   ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2e cancel unauthorized'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e consent stale invalid'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e lease stale invalid'; END IF;
   ELSE
     PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
     IF NEW.status<>'COMPLETED' OR j.evaluator_revision NOT IN ('acquired-audit-v1','static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1') THEN RAISE EXCEPTION 'S2e typed completed result required'; END IF;
     IF NEW.verdict='PASS' AND (NOT NEW.complete OR NEW.missing_sources<>'[]'::jsonb OR j.rule_id IN ('M-02','M-03','M-10','M-26','M-27','M-28')) THEN RAISE EXCEPTION 'S2e unsupported complete PASS'; END IF;
     IF NEW.verdict='NOT_APPLICABLE' AND (j.rule_id<>'M-04' OR policy->'policy'->'pairs' IS DISTINCT FROM '[]'::jsonb OR NOT NEW.complete OR NEW.reason<>'NO_LEGACY_ALIAS_POLICY') THEN RAISE EXCEPTION 'S2e N/A requires explicit empty alias policy'; END IF;
   END IF;
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.reason_codes||NEW.missing_sources) x WHERE jsonb_typeof(x)<>'string' OR length(x#>>'{}')>64 OR (x#>>'{}') !~ '^[A-Za-z0-9._:-]+$') THEN RAISE EXCEPTION 'S2e result code shape'; END IF;
   IF NEW.reason_codes='[]'::jsonb THEN NEW.reason_codes=jsonb_build_array(NEW.reason); END IF;
   NEW.created_at=clock_timestamp();RETURN NEW;
 END IF;
 IF NEW.result_revision<>'http-live-m08-v1' OR NEW.verdict='NOT_APPLICABLE' THEN RAISE EXCEPTION 'S2e V1 result protected'; END IF;

 IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'LIVE_RULE_UNSUPPORTED' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d unsupported result mismatch'; END IF;
 ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NEW.evidence_id IS NOT NULL OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2d cancel result unauthorized'; END IF;
 ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d consent stale result invalid'; END IF;
 ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d stale lease result invalid'; END IF;
 ELSE
   PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
   IF NEW.evidence_id IS NULL THEN IF NEW.status<>'ERROR' OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2d non-observed result invalid'; END IF;
   ELSE
     SELECT * INTO e FROM s2_live_evidence WHERE (workspace_id,project_id,run_id,job_id,attempt,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt,NEW.evidence_id);
     IF NOT FOUND THEN RAISE EXCEPTION 'S2d evidence missing'; END IF;
     IF e.http_status IN (401,403,429) OR e.http_status>=500 OR e.http_status<200 THEN NEW.verdict='NO_DATA';NEW.complete=false;NEW.reason='HTTP_RESPONSE_UNAVAILABLE';NEW.status='COMPLETED';
     ELSIF e.http_status IN (404,410) AND e.complete_body THEN NEW.verdict='PASS';NEW.complete=true;NEW.reason='MISSING_STATUS_CORRECT';NEW.status='COMPLETED';
     ELSIF e.http_status IN (404,410) THEN NEW.verdict='PARTIAL';NEW.complete=false;NEW.reason='HTTP_TRACE_INCOMPLETE';NEW.status='COMPLETED';
     ELSE NEW.verdict='FAIL';NEW.complete=e.complete_body;NEW.reason='MISSING_STATUS_WRONG';NEW.status='COMPLETED';END IF;
   END IF;
 END IF;NEW.created_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2f_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision NOT IN ('live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') THEN RAISE EXCEPTION 'S2f v3 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2f exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2f committed DIAL before finalized walk required';END IF;
 policies:=s2f_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2f static policy target missing';END IF;
 IF v.quota_revision IN ('live-http-audit-v4','live-http-audit-v5') AND EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-html-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2g v4 static evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2f normalized evidence cap';END IF;
 PERFORM s2f_validate_facts(NEW.normalized_payload,policies,c,i.target_url LIKE 'https://%');
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-html-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v3_static_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v3_static_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2f artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s2g_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision NOT IN ('live-http-audit-v4','live-http-audit-v5') THEN RAISE EXCEPTION 'S2g v4 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2g exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2g committed DIAL before finalized walk required';END IF;
 policies:=s2g_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2g static policy target missing';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-content-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2g content evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2g normalized evidence cap';END IF;
 PERFORM s2g_validate_facts(NEW.normalized_payload,policies,c,i.target_url);
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-content-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v4_content_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v4_content_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2g artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE TABLE s2_live_v5_structure_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,walk_id uuid NOT NULL,dial_intent_id uuid NOT NULL,id uuid NOT NULL,
 consent_id uuid NOT NULL,consent_sha256 varchar(64) NOT NULL,preview_id uuid NOT NULL,preview_sha256 varchar(64) NOT NULL,
 scope_sha256 varchar(64) NOT NULL,config_id uuid NOT NULL,catalog_version varchar(64) NOT NULL,
 root_ordinal int NOT NULL CHECK(root_ordinal BETWEEN 1 AND 8),hop_index int NOT NULL CHECK(hop_index=0),
 target_sha256 varchar(64) NOT NULL CHECK(target_sha256 ~ '^[0-9a-f]{64}$'),body_sha256 varchar(64) NOT NULL CHECK(body_sha256 ~ '^[0-9a-f]{64}$'),
 body_bytes int NOT NULL CHECK(body_bytes BETWEEN 0 AND 1048576),http_status int NOT NULL CHECK(http_status BETWEEN 200 AND 599),tls_verified boolean NOT NULL,body_complete boolean NOT NULL,
 observed_at timestamptz NOT NULL,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 policy_sha256 varchar(64) NOT NULL CHECK(policy_sha256 ~ '^[0-9a-f]{64}$'),normalizer_revision varchar(40) NOT NULL CHECK(normalizer_revision='static-structure-evidence-v1'),
 normalized_payload jsonb NOT NULL,artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256 ~ '^[0-9a-f]{64}$'),artifact_bytes int NOT NULL CHECK(artifact_bytes BETWEEN 1 AND 65536),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,dial_intent_id),UNIQUE(workspace_id,run_id,walk_id),
 FOREIGN KEY(workspace_id,project_id,run_id,walk_id) REFERENCES s2_live_v2_walk(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,dial_intent_id) REFERENCES s2_live_v2_intent(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,dial_intent_id) REFERENCES s2_live_v2_completion(workspace_id,intent_id),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id)
);
CREATE TABLE s2_live_v5_rule_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,evidence_id uuid NOT NULL,
 PRIMARY KEY(workspace_id,job_id,evidence_id),
 FOREIGN KEY(workspace_id,job_id) REFERENCES s2_live_result(workspace_id,job_id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,evidence_id) REFERENCES s2_live_v5_structure_evidence(workspace_id,project_id,run_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_v5_structure_evidence','s2_live_v5_rule_evidence'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2h_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2h_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
CREATE FUNCTION s2h_target_policies(policy_rows jsonb,target text) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT coalesce(jsonb_agg(jsonb_build_object('ruleId',p->>'ruleId','target',t) ORDER BY p->>'ruleId' COLLATE "C"),'[]'::jsonb)
 FROM jsonb_array_elements(policy_rows) p CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN p->>'evaluatorRevision'='static-structure-evidence-v1' AND p->'policy'<>'null'::jsonb THEN p#>'{policy,targets}' ELSE '[]'::jsonb END) t WHERE t->>'url'=target;
$$;
-- Independent typed structure witness guard: no raw text, paths, hrefs or registry values.
CREATE FUNCTION s2h_validate_facts(q jsonb,policies jsonb,c s2_live_v2_completion,target text) RETURNS void LANGUAGE plpgsql AS $$
DECLARE rel jsonb:=q->'relative';DECLARE sm jsonb:=q->'htmlSitemap';DECLARE up jsonb:=q->'urlPath';DECLARE an jsonb:=q->'anchors';DECLARE bc jsonb:=q->'breadcrumbs';DECLARE im jsonb:=q->'imageAttributes';DECLARE hi jsonb:=q->'hidden';DECLARE ex jsonb:=q->'external';DECLARE hr jsonb:=q->'hreflang';DECLARE sn jsonb:=q->'snippets';DECLARE cs jsonb:=q->'contentSignals';
DECLARE f jsonb;DECLARE t jsonb;DECLARE policy jsonb;DECLARE k text;DECLARE rid text;DECLARE html boolean;DECLARE trusted boolean;DECLARE verdict text;DECLARE reason text;DECLARE expect_verdict text;DECLARE expect_reason text;DECLARE unavailable text;
DECLARE raw_path text;DECLARE count_tokens int;DECLARE distinct_tokens int;DECLARE max_occurrences int;DECLARE excluded_count int;DECLARE policy_signal_count int;DECLARE expected_mismatch boolean;
DECLARE reasons text[]:=ARRAY['POLICY_MISSING','SOURCE_UNAVAILABLE','BODY_INCOMPLETE','UNSUPPORTED_MEDIA','PARSER_LIMIT','RELATIVE_TARGET_MISMATCH','RELATIVE_LINK_DECLARATIONS_OBSERVED','HTML_SITEMAP_DECLARATIONS_OBSERVED','URL_PATH_LEXICAL_CANDIDATE','URL_PATH_LEXICAL_OBSERVED','ANCHOR_DECLARATIONS_OBSERVED','BREADCRUMB_DECLARATIONS_OBSERVED','IMAGE_ATTRIBUTE_LEXICAL_CANDIDATE','IMAGE_ATTRIBUTE_LEXICAL_OBSERVED','HIDDEN_DECLARATIONS_OBSERVED','EXTERNAL_REL_DECLARATION_CANDIDATE','EXTERNAL_LINK_DECLARATIONS_OBSERVED','HREFLANG_DECLARATIONS_OBSERVED','SNIPPET_RESTRICTION_CANDIDATE','SNIPPET_DECLARATIONS_OBSERVED','CONTENT_SIGNAL_DECLARATION_CANDIDATE','CONTENT_SIGNAL_DECLARATIONS_OBSERVED'];
BEGIN
 IF NOT s3f_shape(q,ARRAY['revision','bodyState','bodySha256','relative','htmlSitemap','urlPath','anchors','breadcrumbs','imageAttributes','hidden','external','hreflang','snippets','contentSignals','findings','parentMetricPassAuthorized'])
 OR q->>'revision' IS DISTINCT FROM 'static-structure-evidence-v1' OR q->>'bodySha256' IS DISTINCT FROM c.receipt_sha256 OR q->'parentMetricPassAuthorized' IS DISTINCT FROM 'false'::jsonb
 OR NOT s2f_enum(q->'bodyState',ARRAY['COMPLETE_UTF8_HTML','COMPLETE_UTF8_TEXT','NON_SUCCESS','BODY_INCOMPLETE','NON_IDENTITY','UNSUPPORTED_MEDIA','INVALID_UTF8','UNSUPPORTED_CHARSET','INVALID_HEADERS','PARSER_LIMIT'])
 OR jsonb_typeof(q->'findings') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(q->'findings'))<>jsonb_array_length(policies) OR NOT (q->'findings' ?& ARRAY(SELECT j->>'ruleId' FROM jsonb_array_elements(policies) j)) THEN RAISE EXCEPTION 'S2h structure receipt identity/shape';END IF;
 html:=q->>'bodyState'='COMPLETE_UTF8_HTML';trusted:=q->>'bodyState'<>'INVALID_HEADERS' AND (target NOT LIKE 'https://%' OR c.tls_verified);
 IF q->>'bodyState' IN ('COMPLETE_UTF8_HTML','COMPLETE_UTF8_TEXT','PARSER_LIMIT','UNSUPPORTED_CHARSET','INVALID_UTF8','NON_IDENTITY','UNSUPPORTED_MEDIA') AND (NOT c.complete_body OR c.http_status<>200 OR NOT trusted)
 OR q->>'bodyState'='NON_SUCCESS' AND (c.http_status=200 OR NOT trusted)
 OR q->>'bodyState'='BODY_INCOMPLETE' AND (c.http_status<>200 OR c.complete_body OR NOT trusted)
 OR q->>'bodyState'<>'INVALID_HEADERS' AND NOT trusted THEN RAISE EXCEPTION 'S2h body status incompatible with DIAL';END IF;
 IF NOT s3f_shape(rel,ARRAY['relativeDeclarations','matchedExpected','matchedTarget','mismatchedTarget','unsupportedExpected','baseAmbiguous']) OR jsonb_typeof(rel->'baseAmbiguous') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2h relative shape';END IF;
 FOREACH k IN ARRAY ARRAY['relativeDeclarations','matchedExpected','matchedTarget','mismatchedTarget','unsupportedExpected'] LOOP IF NOT s2f_int(rel->k,0,1000) THEN RAISE EXCEPTION 'S2h relative count';END IF;END LOOP;
 IF (rel->>'matchedExpected')::int>(rel->>'relativeDeclarations')::int OR (rel->>'matchedTarget')::int+(rel->>'mismatchedTarget')::int+(rel->>'unsupportedExpected')::int<>(rel->>'matchedExpected')::int OR rel->'baseAmbiguous'='true'::jsonb AND ((rel->>'matchedTarget')::int<>0 OR (rel->>'mismatchedTarget')::int<>0) THEN RAISE EXCEPTION 'S2h relative count mismatch';END IF;
 IF NOT s3f_shape(sm,ARRAY['declarations','classified','distinctMatchedSections','expectedSections','unsupported']) THEN RAISE EXCEPTION 'S2h sitemap shape';END IF;
 FOREACH k IN ARRAY ARRAY['declarations','classified','unsupported'] LOOP IF NOT s2f_int(sm->k,0,1000) THEN RAISE EXCEPTION 'S2h sitemap count';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['distinctMatchedSections','expectedSections'] LOOP IF NOT s2f_int(sm->k,0,100) THEN RAISE EXCEPTION 'S2h sitemap section count';END IF;END LOOP;
 IF (sm->>'classified')::int+(sm->>'unsupported')::int<>(sm->>'declarations')::int OR (sm->>'distinctMatchedSections')::int>least((sm->>'classified')::int,(sm->>'expectedSections')::int) OR (rel->>'relativeDeclarations')::int>(sm->>'declarations')::int THEN RAISE EXCEPTION 'S2h sitemap count mismatch';END IF;
 IF NOT s3f_shape(up,ARRAY['pathChars','tokenCount','distinctTokens','maxOccurrences','repeatedOverPolicy','longerThanPolicy','excludedOccurrences']) OR jsonb_typeof(up->'repeatedOverPolicy') IS DISTINCT FROM 'boolean' OR jsonb_typeof(up->'longerThanPolicy') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2h path shape';END IF;
 FOREACH k IN ARRAY ARRAY['pathChars','tokenCount','distinctTokens','maxOccurrences','excludedOccurrences'] LOOP IF NOT s2f_int(up->k,0,8192) THEN RAISE EXCEPTION 'S2h path count';END IF;END LOOP;
 IF (up->>'distinctTokens')::int>(up->>'tokenCount')::int OR (up->>'maxOccurrences')::int>(up->>'tokenCount')::int OR (up->>'tokenCount')::int+(up->>'excludedOccurrences')::int>(up->>'pathChars')::int THEN RAISE EXCEPTION 'S2h path count mismatch';END IF;
 IF NOT s3f_shape(an,ARRAY['internalAnchors','emptySourceText','genericSourceText','withAriaLabel','withAriaLabelledby','withImageAlt','unsupported']) THEN RAISE EXCEPTION 'S2h anchors shape';END IF;
 FOREACH k IN ARRAY ARRAY['internalAnchors','emptySourceText','genericSourceText','withAriaLabel','withAriaLabelledby','withImageAlt','unsupported'] LOOP IF NOT s2f_int(an->k,0,1000) THEN RAISE EXCEPTION 'S2h anchor count';END IF;END LOOP;
 IF (an->>'internalAnchors')::int>(sm->>'declarations')::int OR (an->>'unsupported')::int>(sm->>'declarations')::int OR greatest((an->>'emptySourceText')::int,(an->>'genericSourceText')::int,(an->>'withAriaLabel')::int,(an->>'withAriaLabelledby')::int,(an->>'withImageAlt')::int)>(an->>'internalAnchors')::int THEN RAISE EXCEPTION 'S2h anchor count mismatch';END IF;
 IF NOT s3f_shape(bc,ARRAY['blocks','applicableLists','expectedItems','comparableItems','matchingItems','mismatchingItems','unsupportedItems','invalidJson','jsonCapped']) OR jsonb_typeof(bc->'jsonCapped') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2h breadcrumb shape';END IF;
 FOREACH k IN ARRAY ARRAY['blocks','applicableLists','unsupportedItems','invalidJson'] LOOP IF NOT s2f_int(bc->k,0,1000) THEN RAISE EXCEPTION 'S2h breadcrumb count';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['expectedItems','comparableItems','matchingItems','mismatchingItems'] LOOP IF NOT s2f_int(bc->k,0,20) THEN RAISE EXCEPTION 'S2h breadcrumb item count';END IF;END LOOP;
 IF (bc->>'invalidJson')::int>(bc->>'blocks')::int OR (bc->>'comparableItems')::int>(bc->>'expectedItems')::int OR (bc->>'matchingItems')::int+(bc->>'mismatchingItems')::int<>(bc->>'comparableItems')::int
 OR (bc->>'comparableItems')::int>0 AND ((bc->>'applicableLists')::int<>1 OR bc->'jsonCapped'='true'::jsonb OR (bc->>'invalidJson')::int<>0) THEN RAISE EXCEPTION 'S2h breadcrumb count mismatch';END IF;
 IF NOT s3f_shape(im,ARRAY['imageDeclarations','excludedImages','attributeSamples','repeatCandidates','listCandidates','unsupportedAttributes']) THEN RAISE EXCEPTION 'S2h image shape';END IF;
 FOREACH k IN ARRAY ARRAY['imageDeclarations','excludedImages'] LOOP IF NOT s2f_int(im->k,0,1000) THEN RAISE EXCEPTION 'S2h image count';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['attributeSamples','repeatCandidates','listCandidates','unsupportedAttributes'] LOOP IF NOT s2f_int(im->k,0,2000) THEN RAISE EXCEPTION 'S2h image attribute count';END IF;END LOOP;
 IF (im->>'excludedImages')::int>(im->>'imageDeclarations')::int OR (im->>'attributeSamples')::int+(im->>'unsupportedAttributes')::int>2*((im->>'imageDeclarations')::int-(im->>'excludedImages')::int) OR greatest((im->>'repeatCandidates')::int,(im->>'listCandidates')::int)>(im->>'attributeSamples')::int THEN RAISE EXCEPTION 'S2h image count mismatch';END IF;
 IF NOT s3f_shape(hi,ARRAY['hiddenAttributeElements','displayNoneDeclarations','visibilityHiddenDeclarations','ariaHiddenTrueElements','unsupportedStyle']) THEN RAISE EXCEPTION 'S2h hidden shape';END IF;
 FOREACH k IN ARRAY ARRAY['hiddenAttributeElements','displayNoneDeclarations','visibilityHiddenDeclarations','ariaHiddenTrueElements','unsupportedStyle'] LOOP IF NOT s2f_int(hi->k,0,10000) THEN RAISE EXCEPTION 'S2h hidden count';END IF;END LOOP;
 IF NOT s3f_shape(ex,ARRAY['externalDeclarations','registeredMatches','matchingRel','mismatchingRel','unsupported']) THEN RAISE EXCEPTION 'S2h external shape';END IF;
 FOREACH k IN ARRAY ARRAY['externalDeclarations','registeredMatches','matchingRel','mismatchingRel','unsupported'] LOOP IF NOT s2f_int(ex->k,0,1000) THEN RAISE EXCEPTION 'S2h external count';END IF;END LOOP;
 IF (ex->>'externalDeclarations')::int>(sm->>'declarations')::int OR (ex->>'registeredMatches')::int>(ex->>'externalDeclarations')::int OR (ex->>'matchingRel')::int+(ex->>'mismatchingRel')::int>(ex->>'registeredMatches')::int OR (ex->>'unsupported')::int>(sm->>'declarations')::int THEN RAISE EXCEPTION 'S2h external count mismatch';END IF;
 IF NOT s3f_shape(hr,ARRAY['htmlDeclarations','headerDeclarations','matchedLanguage','matchingTarget','mismatchingTarget','duplicateLanguage','unsupported']) OR NOT s2f_int(hr->'unsupported',0,10000) THEN RAISE EXCEPTION 'S2h hreflang shape';END IF;
 FOREACH k IN ARRAY ARRAY['htmlDeclarations','headerDeclarations','matchedLanguage','matchingTarget','mismatchingTarget','duplicateLanguage'] LOOP IF NOT s2f_int(hr->k,0,1000) THEN RAISE EXCEPTION 'S2h hreflang count';END IF;END LOOP;
 IF (hr->>'htmlDeclarations')::int+(hr->>'headerDeclarations')::int>1000 OR greatest((hr->>'matchedLanguage')::int,(hr->>'duplicateLanguage')::int)>(hr->>'htmlDeclarations')::int+(hr->>'headerDeclarations')::int OR (hr->>'matchingTarget')::int+(hr->>'mismatchingTarget')::int<>(hr->>'matchedLanguage')::int THEN RAISE EXCEPTION 'S2h hreflang count mismatch';END IF;
 IF NOT s3f_shape(sn,ARRAY['metaDeclarations','headerDeclarations','noindexObserved','nosnippetObserved','minMaxSnippet','unlimitedObserved','dataNosnippetElements','unsupported','policyMismatchCandidate']) OR NOT s2f_int(sn->'minMaxSnippet',0,1000000,true) THEN RAISE EXCEPTION 'S2h snippet shape';END IF;
 FOREACH k IN ARRAY ARRAY['noindexObserved','nosnippetObserved','unlimitedObserved','policyMismatchCandidate'] LOOP IF jsonb_typeof(sn->k) IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2h snippet boolean';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['metaDeclarations','headerDeclarations'] LOOP IF NOT s2f_int(sn->k,0,1000) THEN RAISE EXCEPTION 'S2h snippet count';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['dataNosnippetElements','unsupported'] LOOP IF NOT s2f_int(sn->k,0,10000) THEN RAISE EXCEPTION 'S2h snippet count cap';END IF;END LOOP;
 IF (sn->>'headerDeclarations')::int>128 OR coalesce((sn->>'minMaxSnippet')::int=0,false) AND sn->'nosnippetObserved'='false'::jsonb THEN RAISE EXCEPTION 'S2h snippet count mismatch';END IF;
 IF NOT s3f_shape(cs,ARRAY['groups','signalLines','knownFields','matchingExpected','mismatchingExpected','conflictingExpected','unspecifiedExpected','experimentalUseFields','unsupported']) THEN RAISE EXCEPTION 'S2h signals shape';END IF;
 FOREACH k IN ARRAY ARRAY['groups','signalLines','knownFields','experimentalUseFields','unsupported'] LOOP IF NOT s2f_int(cs->k,0,10000) THEN RAISE EXCEPTION 'S2h signal count';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['matchingExpected','mismatchingExpected','conflictingExpected','unspecifiedExpected'] LOOP IF NOT s2f_int(cs->k,0,60) THEN RAISE EXCEPTION 'S2h signal expected count';END IF;END LOOP;
 IF (cs->>'matchingExpected')::int+(cs->>'mismatchingExpected')::int+(cs->>'conflictingExpected')::int+(cs->>'unspecifiedExpected')::int>60 THEN RAISE EXCEPTION 'S2h signals count mismatch';END IF;
 unavailable:=CASE q->>'bodyState' WHEN 'BODY_INCOMPLETE' THEN 'BODY_INCOMPLETE' WHEN 'PARSER_LIMIT' THEN 'PARSER_LIMIT' WHEN 'UNSUPPORTED_MEDIA' THEN 'UNSUPPORTED_MEDIA' WHEN 'NON_IDENTITY' THEN 'UNSUPPORTED_MEDIA' WHEN 'UNSUPPORTED_CHARSET' THEN 'UNSUPPORTED_MEDIA' ELSE 'SOURCE_UNAVAILABLE' END;
 FOR t IN SELECT value FROM jsonb_array_elements(policies) LOOP
  rid=t->>'ruleId';policy=t->'target';f=q->'findings'->rid;
  IF NOT s3f_shape(f,ARRAY['verdict','complete','reasons','missingSources']) OR NOT s2f_enum(f->'verdict',ARRAY['FAIL','PARTIAL','NO_DATA']) OR f->'complete' IS DISTINCT FROM 'false'::jsonb OR NOT s2f_enum_array(f->'reasons',reasons,1,1) OR f->'missingSources' IS DISTINCT FROM s2h_missing_sources(rid) THEN RAISE EXCEPTION 'S2h finding shape';END IF;
  verdict:=f->>'verdict';reason:=f->'reasons'->>0;expect_verdict:=CASE WHEN html THEN 'PARTIAL' ELSE 'NO_DATA' END;
  expect_reason:=CASE WHEN html THEN CASE rid WHEN 'M-22' THEN 'RELATIVE_LINK_DECLARATIONS_OBSERVED' WHEN 'M-29' THEN 'HTML_SITEMAP_DECLARATIONS_OBSERVED' WHEN 'M-39' THEN 'ANCHOR_DECLARATIONS_OBSERVED' WHEN 'M-40' THEN 'BREADCRUMB_DECLARATIONS_OBSERVED' WHEN 'M-42' THEN CASE WHEN (im->>'repeatCandidates')::int>0 OR (im->>'listCandidates')::int>0 THEN 'IMAGE_ATTRIBUTE_LEXICAL_CANDIDATE' ELSE 'IMAGE_ATTRIBUTE_LEXICAL_OBSERVED' END WHEN 'M-43' THEN 'HIDDEN_DECLARATIONS_OBSERVED' WHEN 'M-45' THEN CASE WHEN (ex->>'mismatchingRel')::int>0 THEN 'EXTERNAL_REL_DECLARATION_CANDIDATE' ELSE 'EXTERNAL_LINK_DECLARATIONS_OBSERVED' END WHEN 'M-49' THEN 'HREFLANG_DECLARATIONS_OBSERVED' ELSE NULL END ELSE unavailable END;
  IF rid='M-22' THEN
   IF (rel->>'matchedTarget')::int+(rel->>'mismatchedTarget')::int>(SELECT count(*) FROM jsonb_object_keys(policy->'expectedRelativeHrefTargets')) THEN RAISE EXCEPTION 'S2h unique supported relative policy count';END IF;
   IF html AND rel->'baseAmbiguous'='false'::jsonb AND (rel->>'mismatchedTarget')::int>0 THEN expect_verdict:='FAIL';expect_reason:='RELATIVE_TARGET_MISMATCH';END IF;
  ELSIF rid='M-29' THEN IF (sm->>'expectedSections')::int<>jsonb_array_length(policy->'expectedSectionUrlHashes') THEN RAISE EXCEPTION 'S2h section policy count';END IF;
  ELSIF rid='M-32' THEN
   raw_path:=substring(target FROM '^https?://[^/]+(/.*)$');
   IF raw_path IS NOT NULL AND raw_path~'^[A-Za-z0-9/._-]*$' THEN
    WITH tok AS (SELECT token FROM regexp_split_to_table(lower(raw_path COLLATE "C"),'[^a-z0-9]+') token WHERE token<>''),
    counts AS (SELECT token,count(*)::int AS n FROM tok WHERE NOT policy->'excludedTokenHashes' ? encode(sha256(convert_to(token,'UTF8')),'hex') GROUP BY token)
    SELECT coalesce(sum(n),0)::int,count(*)::int,coalesce(max(n),0),(SELECT count(*)::int FROM tok WHERE policy->'excludedTokenHashes' ? encode(sha256(convert_to(token,'UTF8')),'hex')) INTO count_tokens,distinct_tokens,max_occurrences,excluded_count FROM counts;
    IF (up->>'pathChars')::int<>length(raw_path) OR (up->>'tokenCount')::int<>count_tokens OR (up->>'distinctTokens')::int<>distinct_tokens OR (up->>'maxOccurrences')::int<>max_occurrences OR (up->>'excludedOccurrences')::int<>excluded_count
     OR up->'repeatedOverPolicy' IS DISTINCT FROM to_jsonb(max_occurrences>(policy->>'maxPathTokenOccurrences')::int) OR up->'longerThanPolicy' IS DISTINCT FROM to_jsonb(length(raw_path)>(policy->>'maxPathChars')::int) THEN RAISE EXCEPTION 'S2h path policy evidence mismatch';END IF;
   ELSIF (up->>'pathChars')::int<>0 OR up->'repeatedOverPolicy'='true'::jsonb OR up->'longerThanPolicy'='true'::jsonb THEN RAISE EXCEPTION 'S2h unsupported lexical path';END IF;
   expect_verdict:=CASE WHEN html AND (up->>'pathChars')::int>0 THEN 'PARTIAL' ELSE 'NO_DATA' END;
   expect_reason:=CASE WHEN expect_verdict='PARTIAL' THEN CASE WHEN up->'repeatedOverPolicy'='true'::jsonb OR up->'longerThanPolicy'='true'::jsonb THEN 'URL_PATH_LEXICAL_CANDIDATE' ELSE 'URL_PATH_LEXICAL_OBSERVED' END WHEN html THEN 'UNSUPPORTED_MEDIA' ELSE unavailable END;
  ELSIF rid='M-40' THEN IF (bc->>'expectedItems')::int<>jsonb_array_length(policy->'expectedItems') THEN RAISE EXCEPTION 'S2h breadcrumb policy count';END IF;
  ELSIF rid='M-67' THEN
   expected_mismatch:=((policy->>'requireIndexableDeclaration')::boolean AND (sn->>'noindexObserved')::boolean) OR (((policy->>'requireSnippetAllowed')::boolean OR (policy->>'minSnippetChars')::int>0) AND (sn->>'nosnippetObserved')::boolean) OR coalesce((sn->>'minMaxSnippet')::int<(policy->>'minSnippetChars')::int,false) OR ((policy->>'prohibitDataNosnippet')::boolean AND (sn->>'dataNosnippetElements')::int>0);
   IF sn->'policyMismatchCandidate' IS DISTINCT FROM to_jsonb(expected_mismatch) THEN RAISE EXCEPTION 'S2h snippet policy mismatch contradiction';END IF;
   IF html THEN expect_reason:=CASE WHEN expected_mismatch THEN 'SNIPPET_RESTRICTION_CANDIDATE' ELSE 'SNIPPET_DECLARATIONS_OBSERVED' END;END IF;
  ELSIF rid='M-71' THEN
   IF target !~ '^https?://[^/]+/robots[.]txt$' THEN RAISE EXCEPTION 'S2h exact robots signals target';END IF;
   SELECT sum((SELECT count(*) FROM jsonb_object_keys(e.value)))::int INTO policy_signal_count FROM jsonb_each(policy->'expectedSignals') e;
   IF (cs->>'matchingExpected')::int+(cs->>'mismatchingExpected')::int+(cs->>'conflictingExpected')::int+(cs->>'unspecifiedExpected')::int<>(CASE WHEN q->>'bodyState'='COMPLETE_UTF8_TEXT' THEN policy_signal_count ELSE 0 END) THEN RAISE EXCEPTION 'S2h content signal policy count';END IF;
   expect_verdict:=CASE WHEN q->>'bodyState'='COMPLETE_UTF8_TEXT' THEN 'PARTIAL' ELSE 'NO_DATA' END;
   expect_reason:=CASE WHEN expect_verdict='PARTIAL' THEN CASE WHEN (cs->>'mismatchingExpected')::int>0 OR (cs->>'conflictingExpected')::int>0 THEN 'CONTENT_SIGNAL_DECLARATION_CANDIDATE' ELSE 'CONTENT_SIGNAL_DECLARATIONS_OBSERVED' END ELSE unavailable END;
  END IF;
  IF verdict IS DISTINCT FROM expect_verdict OR reason IS DISTINCT FROM expect_reason THEN RAISE EXCEPTION 'S2h exact typed structure verdict witness';END IF;
 END LOOP;
END $$;
CREATE FUNCTION s2h_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision<>'live-http-audit-v5' THEN RAISE EXCEPTION 'S2h v5 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2h exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2h committed DIAL before finalized walk required';END IF;
 policies:=s2h_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2h static policy target missing';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-structure-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2h structure evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2h normalized evidence cap';END IF;
 PERFORM s2h_validate_facts(NEW.normalized_payload,policies,c,i.target_url);
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-structure-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v5_structure_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v5_structure_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2h artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s2h_static_insert BEFORE INSERT ON s2_live_v5_structure_evidence FOR EACH ROW EXECUTE FUNCTION s2h_static_guard();
CREATE FUNCTION s2h_link_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_v5_structure_evidence%ROWTYPE;DECLARE r s2_live_result%ROWTYPE;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>1 OR j.evaluator_revision<>'static-structure-evidence-v1' THEN RAISE EXCEPTION 'S2h static job fence';END IF;
 SELECT * INTO r FROM s2_live_result WHERE (workspace_id,project_id,run_id,job_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT * INTO e FROM s2_live_v5_structure_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.evidence_id);
 IF NOT FOUND OR r.result_revision<>'static-structure-http-v5' OR r.attempt<>j.attempt OR r.verdict NOT IN ('FAIL','PARTIAL') OR NOT coalesce(e.normalized_payload->'findings'->j.rule_id->>'verdict' IN ('FAIL','PARTIAL'),false) THEN RAISE EXCEPTION 'S2h static evidence link mismatch';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s2h_link_insert BEFORE INSERT ON s2_live_v5_rule_evidence FOR EACH ROW EXECUTE FUNCTION s2h_link_guard();
CREATE FUNCTION s2h_result_evidence_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rid text;DECLARE policy jsonb;DECLARE expected_count int;DECLARE linked_count int;DECLARE fail_count int;DECLARE expected_verdict text;DECLARE expected_reasons jsonb;DECLARE expected_missing jsonb;
BEGIN
 IF NEW.result_revision<>'static-structure-http-v5' THEN RETURN NULL;END IF;
 SELECT j.rule_id,pr.value INTO rid,policy FROM s2_live_job j JOIN s2_live_run r ON (r.workspace_id,r.project_id,r.id)=(j.workspace_id,j.project_id,j.run_id)
 JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(r.workspace_id,r.project_id,r.preview_id)
 CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) pr(value)
 WHERE (j.workspace_id,j.project_id,j.run_id,j.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) AND pr.value->>'ruleId'=j.rule_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2h result policy missing';END IF;
 SELECT count(*) INTO linked_count FROM s2_live_v5_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id;
 IF NEW.status<>'COMPLETED' THEN IF linked_count<>0 THEN RAISE EXCEPTION 'S2h noncompleted structure result evidence';END IF;RETURN NULL;END IF;
 WITH facts AS MATERIALIZED(
  SELECT t.ordinality AS target_ord, e.normalized_payload->'findings'->rid AS finding
  FROM jsonb_array_elements_text(policy->'targetUrls') WITH ORDINALITY t(url,ordinality)
  LEFT JOIN s2_live_v5_structure_evidence e ON (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND e.target_sha256=encode(sha256(convert_to(t.url,'UTF8')),'hex') AND e.normalized_payload->'findings' ? rid
 ), reasons AS (
  SELECT target_ord,CASE WHEN finding->>'verdict'='FAIL' THEN 0 ELSE 1 END AS fail_order,
     coalesce(finding->'reasons'->>0,'SOURCE_UNAVAILABLE') AS reason FROM facts
 ), reason_first AS (
  SELECT DISTINCT ON(reason) reason,fail_order,target_ord FROM reasons ORDER BY reason,fail_order,target_ord
 ), missing AS (
  SELECT value FROM jsonb_array_elements_text(policy->'requiredSources') WHERE value<>'HTTP'
  UNION SELECT m.value FROM facts CROSS JOIN LATERAL jsonb_array_elements_text(finding->'missingSources') m(value)
  UNION SELECT 'HTTP' WHERE EXISTS(SELECT 1 FROM facts WHERE finding IS NULL OR finding->>'verdict'='NO_DATA')
 )
 SELECT (SELECT count(*) FROM facts WHERE finding->>'verdict' IN ('FAIL','PARTIAL')),
        (SELECT count(*) FROM facts WHERE finding->>'verdict'='FAIL'),
        (SELECT coalesce(jsonb_agg(reason ORDER BY fail_order,target_ord),'["SOURCE_UNAVAILABLE"]'::jsonb) FROM reason_first),
        (SELECT coalesce(jsonb_agg(value ORDER BY value COLLATE "C"),'[]'::jsonb) FROM missing)
 INTO expected_count,fail_count,expected_reasons,expected_missing;
 expected_verdict:=CASE WHEN fail_count>0 THEN 'FAIL' WHEN expected_count>0 THEN 'PARTIAL' ELSE 'NO_DATA' END;
 IF linked_count<>expected_count OR NEW.verdict<>expected_verdict OR NEW.complete OR NEW.reason_codes IS DISTINCT FROM expected_reasons OR NEW.reason IS DISTINCT FROM expected_reasons->>0 OR NEW.missing_sources IS DISTINCT FROM expected_missing THEN RAISE EXCEPTION 'S2h exact structure aggregate requires all informative scoped roots';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s2h_result_evidence_commit AFTER INSERT ON s2_live_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2h_result_evidence_commit();
