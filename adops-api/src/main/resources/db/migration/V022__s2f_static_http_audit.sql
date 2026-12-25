-- S2f v3 shared acquisition, append-only static HTML evidence; V1/V2 bytes, digests and historical rows untouched.
ALTER TABLE s2_live_preview DROP CONSTRAINT s2e_preview_revision,
 ADD CONSTRAINT s2e_preview_revision CHECK((quota_revision='live-http-pilot-v1' AND acquisition_roots IS NULL AND missing_url IS NOT NULL AND expected_missing) OR
 (quota_revision IN ('live-http-audit-v2','live-http-audit-v3') AND acquisition_roots IS NOT NULL AND jsonb_typeof(acquisition_roots)='array' AND jsonb_array_length(acquisition_roots) BETWEEN 1 AND 8));
ALTER TABLE s2_live_result DROP CONSTRAINT s2e_result_verdict,
 ADD CONSTRAINT s2e_result_verdict CHECK((result_revision='http-live-m08-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND (verdict='NO_DATA' OR evidence_id IS NOT NULL)) OR
 (result_revision='acquired-audit-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA','NOT_APPLICABLE') AND evidence_id IS NULL) OR
 (result_revision='static-http-v3' AND verdict IN ('FAIL','PARTIAL','NO_DATA') AND NOT complete AND evidence_id IS NULL));
CREATE FUNCTION s2f_static_rule(r text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT r IN ('X-01','M-X1','M-15','M-21','M-37','M-48a');
$$;
CREATE FUNCTION s2f_enum(j jsonb,allowed text[]) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(jsonb_typeof(j)='string' AND j#>>'{}'=ANY(allowed),false);
$$;
CREATE FUNCTION s2f_int(j jsonb,lo numeric,hi numeric,nullable boolean DEFAULT false) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF j='null'::jsonb AND nullable THEN RETURN true;END IF;
 IF jsonb_typeof(j) IS DISTINCT FROM 'number' OR NOT coalesce(j#>>'{}'~'^[0-9]{1,16}$',false) THEN RETURN false;END IF;
 RETURN (j#>>'{}')::numeric BETWEEN lo AND hi;
END $$;
CREATE FUNCTION s2f_enum_array(j jsonb,allowed text[],min_count int,max_count int) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF jsonb_typeof(j) IS DISTINCT FROM 'array' OR jsonb_array_length(j) NOT BETWEEN min_count AND max_count THEN RETURN false;END IF;
 RETURN NOT EXISTS(SELECT 1 FROM jsonb_array_elements(j) x WHERE NOT s2f_enum(x,allowed)) AND (SELECT count(DISTINCT value) FROM jsonb_array_elements(j))=jsonb_array_length(j);
END $$;
CREATE FUNCTION s2f_validate_static_policy(row_policy jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE rid text:=row_policy->>'ruleId';DECLARE p jsonb:=row_policy->'policy';DECLARE t jsonb;DECLARE urls jsonb:='[]';DECLARE last_url text;DECLARE expected_keys text[];
BEGIN
 IF NOT s3f_shape(p,ARRAY['ruleId','targets']) OR p->>'ruleId' IS DISTINCT FROM rid OR jsonb_typeof(p->'targets') IS DISTINCT FROM 'array' OR jsonb_array_length(p->'targets') NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S2f static policy shape';END IF;
 FOR t IN SELECT value FROM jsonb_array_elements(p->'targets') LOOP
  expected_keys:=CASE rid WHEN 'X-01' THEN ARRAY['url','minHstsSeconds','requireIncludeSubdomains'] WHEN 'M-15' THEN ARRAY['url','maxCommentBytes','maxCommentBasisPoints'] WHEN 'M-37' THEN ARRAY['url','prohibitKeywordLists'] WHEN 'M-48a' THEN ARRAY['url','expectedTypes'] ELSE ARRAY['url'] END;
  IF NOT s3f_shape(t,expected_keys) OR jsonb_typeof(t->'url') IS DISTINCT FROM 'string' OR (last_url IS NOT NULL AND t->>'url' COLLATE "C"<=last_url COLLATE "C") THEN RAISE EXCEPTION 'S2f exact sorted target policy';END IF;last_url:=t->>'url';urls:=urls||jsonb_build_array(last_url);
  IF rid='X-01' AND (last_url NOT LIKE 'https://%' OR NOT s2f_int(t->'minHstsSeconds',1,315360000) OR jsonb_typeof(t->'requireIncludeSubdomains') IS DISTINCT FROM 'boolean') OR
     rid='M-15' AND (NOT s2f_int(t->'maxCommentBytes',0,1048576) OR NOT s2f_int(t->'maxCommentBasisPoints',0,10000)) OR
     rid='M-37' AND t->'prohibitKeywordLists' IS DISTINCT FROM 'true'::jsonb OR
     rid='M-48a' AND (NOT s2f_enum_array(t->'expectedTypes',ARRAY['Organization','BreadcrumbList'],1,2) OR (jsonb_array_length(t->'expectedTypes')=2 AND t->'expectedTypes' IS DISTINCT FROM '["BreadcrumbList","Organization"]'::jsonb)) THEN RAISE EXCEPTION 'S2f static bounded policy';END IF;
 END LOOP;
 IF urls IS DISTINCT FROM row_policy->'targetUrls' THEN RAISE EXCEPTION 'S2f static target inventory mismatch';END IF;
END $$;
CREATE OR REPLACE FUNCTION s2e_validate_preview(v s2_live_preview,d s2_future_audit_draft) RETURNS void LANGUAGE plpgsql AS $$
DECLARE s s2_scope_version%ROWTYPE;DECLARE policy jsonb;DECLARE root jsonb;DECLARE url text;DECLARE rid text;DECLARE last_rule text;DECLARE last_url text;DECLARE ord int:=0;DECLARE active int:=0;DECLARE all_urls jsonb:='[]';DECLARE redirect_destinations text[];
BEGIN
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(d.workspace_id,d.project_id,d.scope_version_id);
 IF NOT FOUND OR jsonb_typeof(v.rule_policy)<>'array' OR jsonb_array_length(v.rule_policy)<>jsonb_array_length(d.selected_rule_ids) OR octet_length(convert_to(v.rule_policy::text,'UTF8'))>65536 OR octet_length(convert_to(v.acquisition_roots::text,'UTF8'))>65536 THEN RAISE EXCEPTION 'S2e invalid policy inventory'; END IF;
 FOR policy IN SELECT value FROM jsonb_array_elements(v.rule_policy) LOOP
   IF jsonb_typeof(policy)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(policy))<>5 OR NOT policy ?& ARRAY['ruleId','targetUrls','evaluatorRevision','requiredSources','policy'] OR jsonb_typeof(policy->'ruleId')<>'string' OR jsonb_typeof(policy->'targetUrls')<>'array' OR jsonb_typeof(policy->'requiredSources')<>'array' OR jsonb_array_length(policy->'targetUrls')>100 OR jsonb_array_length(policy->'requiredSources')>16 THEN RAISE EXCEPTION 'S2e policy shape'; END IF;
   rid=policy->>'ruleId';IF NOT d.selected_rule_ids ? rid OR (last_rule IS NOT NULL AND rid COLLATE "C"<=last_rule COLLATE "C") THEN RAISE EXCEPTION 'S2e exact sorted selected rules required'; END IF;last_rule=rid;
   IF policy->'policy'='null'::jsonb THEN
      IF policy->'targetUrls'<>'[]'::jsonb OR policy->>'evaluatorRevision' IS DISTINCT FROM (CASE WHEN rid IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') THEN 'acquired-audit-v1' WHEN v.quota_revision='live-http-audit-v3' AND s2f_static_rule(rid) THEN 'static-html-evidence-v1' ELSE 'UNIMPLEMENTED' END) THEN RAISE EXCEPTION 'S2e omitted policy shape'; END IF;
   ELSE
      IF v.quota_revision='live-http-audit-v3' AND s2f_static_rule(rid) THEN
        IF policy->>'evaluatorRevision' IS DISTINCT FROM 'static-html-evidence-v1' THEN RAISE EXCEPTION 'S2f static evaluator revision';END IF;
        PERFORM s2f_validate_static_policy(policy);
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
 IF v.quota_revision='live-http-audit-v3' THEN
  -- Every static target is an explicit root; static-only roots may not redirect. A shared redirect
  -- root is permitted only where an existing V2 redirect policy actually requires that root.
  IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) pr CROSS JOIN LATERAL jsonb_array_elements_text(pr->'targetUrls') AS x(url)
    WHERE pr->>'evaluatorRevision'='static-html-evidence-v1' AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v.acquisition_roots) rr WHERE rr->>'rootUrl'=x.url)) THEN RAISE EXCEPTION 'S2f missing static acquisition root';END IF;
  FOR root IN SELECT r FROM jsonb_array_elements(v.acquisition_roots) r WHERE r->>'maxRedirects'<>'0' AND EXISTS(
      SELECT 1 FROM jsonb_array_elements(v.rule_policy) pr WHERE pr->>'evaluatorRevision'='static-html-evidence-v1' AND pr->'targetUrls' ? (r->>'rootUrl'))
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
 IF NEW.quota_revision IN ('live-http-audit-v2','live-http-audit-v3') THEN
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
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF TG_OP='INSERT' THEN
   IF rr.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d frozen job set'; END IF;
   SELECT t.value,t.ordinality::int INTO policy,ord FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND t.value->>'ruleId'=NEW.rule_id;
   IF NOT FOUND OR NEW.ordinal<>ord THEN RAISE EXCEPTION 'S2d job rule not in preview'; END IF;
   NEW.target_url=policy->'targetUrls'->>0;NEW.evaluator_revision=policy->>'evaluatorRevision';NEW.attempt=0;NEW.lease_until=NULL;
   IF (NOT v2 AND NEW.rule_id='M-08') OR (v2 AND NEW.evaluator_revision IN ('acquired-audit-v1','static-html-evidence-v1') AND policy->'policy'<>'null'::jsonb) THEN NEW.status='QUEUED';NEW.verdict=NULL;NEW.reason=NULL; ELSE NEW.status='SKIPPED';NEW.verdict='NO_DATA';NEW.reason=CASE WHEN v2 AND (NEW.rule_id IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') OR NEW.evaluator_revision='static-html-evidence-v1') THEN 'POLICY_MISSING' ELSE 'LIVE_RULE_UNSUPPORTED' END; END IF;RETURN NEW;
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
 IF NOT FOUND OR rr.status<>'RUNNING' OR rr.started_at IS NULL OR rr.started_at+interval '120 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(w,p,rr.preview_id) AND quota_revision IN ('live-http-audit-v2','live-http-audit-v3')) THEN RAISE EXCEPTION 'S2e active v2 run required'; END IF;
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
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v2 THEN
   NEW.result_revision=CASE WHEN j.evaluator_revision='static-html-evidence-v1' THEN 'static-http-v3' ELSE 'acquired-audit-v1' END;
   IF NEW.result_revision='static-http-v3' AND (NEW.complete OR NEW.verdict NOT IN ('FAIL','PARTIAL','NO_DATA')) THEN RAISE EXCEPTION 'S2f static result incomplete only';END IF;IF NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2e legacy evidence forbidden'; END IF;
   SELECT value INTO policy FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND value->>'ruleId'=j.rule_id;
   IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason IS DISTINCT FROM j.reason THEN RAISE EXCEPTION 'S2e unsupported result mismatch'; END IF;
   ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2e cancel unauthorized'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e consent stale invalid'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e lease stale invalid'; END IF;
   ELSE
     PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
     IF NEW.status<>'COMPLETED' OR j.evaluator_revision NOT IN ('acquired-audit-v1','static-html-evidence-v1') THEN RAISE EXCEPTION 'S2e typed completed result required'; END IF;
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
CREATE TABLE s2_live_v3_static_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,walk_id uuid NOT NULL,dial_intent_id uuid NOT NULL,id uuid NOT NULL,
 consent_id uuid NOT NULL,consent_sha256 varchar(64) NOT NULL,preview_id uuid NOT NULL,preview_sha256 varchar(64) NOT NULL,
 scope_sha256 varchar(64) NOT NULL,config_id uuid NOT NULL,catalog_version varchar(64) NOT NULL,
 root_ordinal int NOT NULL CHECK(root_ordinal BETWEEN 1 AND 8),hop_index int NOT NULL CHECK(hop_index=0),
 target_sha256 varchar(64) NOT NULL CHECK(target_sha256 ~ '^[0-9a-f]{64}$'),body_sha256 varchar(64) NOT NULL CHECK(body_sha256 ~ '^[0-9a-f]{64}$'),
 body_bytes int NOT NULL CHECK(body_bytes BETWEEN 0 AND 1048576),http_status int NOT NULL CHECK(http_status BETWEEN 200 AND 599),tls_verified boolean NOT NULL,body_complete boolean NOT NULL,
 observed_at timestamptz NOT NULL,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 policy_sha256 varchar(64) NOT NULL CHECK(policy_sha256 ~ '^[0-9a-f]{64}$'),normalizer_revision varchar(40) NOT NULL CHECK(normalizer_revision='static-html-evidence-v1'),
 normalized_payload jsonb NOT NULL,artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256 ~ '^[0-9a-f]{64}$'),artifact_bytes int NOT NULL CHECK(artifact_bytes BETWEEN 1 AND 65536),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,dial_intent_id),UNIQUE(workspace_id,run_id,walk_id),
 FOREIGN KEY(workspace_id,project_id,run_id,walk_id) REFERENCES s2_live_v2_walk(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,dial_intent_id) REFERENCES s2_live_v2_intent(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,dial_intent_id) REFERENCES s2_live_v2_completion(workspace_id,intent_id),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id)
);
CREATE TABLE s2_live_v3_rule_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,evidence_id uuid NOT NULL,
 PRIMARY KEY(workspace_id,job_id,evidence_id),
 FOREIGN KEY(workspace_id,job_id) REFERENCES s2_live_result(workspace_id,job_id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,evidence_id) REFERENCES s2_live_v3_static_evidence(workspace_id,project_id,run_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_v3_static_evidence','s2_live_v3_rule_evidence'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2f_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2f_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
CREATE FUNCTION s2f_target_policies(policy_rows jsonb,target text) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT coalesce(jsonb_agg(jsonb_build_object('ruleId',p->>'ruleId','target',t) ORDER BY p->>'ruleId' COLLATE "C"),'[]'::jsonb)
 FROM jsonb_array_elements(policy_rows) p CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN p->>'evaluatorRevision'='static-html-evidence-v1' AND p->'policy'<>'null'::jsonb THEN p#>'{policy,targets}' ELSE '[]'::jsonb END) t WHERE t->>'url'=target;
$$;
-- Strict bounded typed facts validator; never accepts arbitrary raw content or unknown fields.
CREATE FUNCTION s2f_validate_facts(q jsonb,policies jsonb,c s2_live_v2_completion,https boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE h jsonb:=q->'hsts';DECLARE sz jsonb:=q->'sizeIcons';DECLARE cm jsonb:=q->'comments';DECLARE en jsonb:=q->'encoding';DECLARE kw jsonb:=q->'keywords';DECLARE jl jsonb:=q->'jsonLd';DECLARE f jsonb;DECLARE t jsonb;DECLARE rid text;DECLARE policy jsonb;DECLARE fact jsonb;DECLARE verdict text;DECLARE reason text;DECLARE state_values text[]:=ARRAY['OBSERVED','ABSENT','INVALID','PARTIAL','UNSUPPORTED','NO_DATA'];DECLARE verdict_values text[]:=ARRAY['FAIL','PARTIAL','NO_DATA'];DECLARE reasons text[]:=ARRAY['HSTS_MISSING','HSTS_INVALID','HSTS_MAX_AGE_BELOW_POLICY','HSTS_SUBDOMAINS_REQUIRED','HSTS_OBSERVED','HTML_BYTES_OVER_LIMIT','ICON_DECLARATIONS_OBSERVED','HTML_SIZE_OBSERVED','COMMENT_BUDGET_EXCEEDED','COMMENT_METRICS_OBSERVED','HTML_UTF8_INVALID','CHARSET_CONFLICT','CHARSET_OBSERVED','META_KEYWORD_LIST','META_KEYWORDS_OBSERVED','JSON_LD_INVALID','EXPECTED_SCHEMA_TYPE_UNCONFIRMED','SCHEMA_TYPE_OBSERVED','SOURCE_UNAVAILABLE','BODY_INCOMPLETE','UNSUPPORTED_MEDIA','PARSER_LIMIT','POLICY_MISSING'];DECLARE missing text[]:=ARRAY['TEMPLATE_INVENTORY','RENDERED_DOM','NU_VALIDATOR','SCHEMA_VALIDATOR','ICON_HTTP_TARGETS','PRIOR_RELEASE','EXPLICIT_HSTS_SCOPE'];DECLARE charset text[]:=ARRAY['UTF8','OTHER','ABSENT','INVALID','CONFLICT'];DECLARE html boolean;DECLARE witness boolean;
BEGIN
 IF NOT s3f_shape(q,ARRAY['revision','bodyState','bodySha256','hsts','sizeIcons','comments','encoding','keywords','jsonLd','findings','parentMetricPassAuthorized'])
 OR q->>'revision' IS DISTINCT FROM 'static-html-evidence-v1' OR q->>'bodySha256' IS DISTINCT FROM c.receipt_sha256 OR q->'parentMetricPassAuthorized' IS DISTINCT FROM 'false'::jsonb
 OR NOT s2f_enum(q->'bodyState',ARRAY['COMPLETE_UTF8_HTML','INCOMPLETE','NON_HTML','NON_IDENTITY','INVALID_UTF8','UNSUPPORTED_CHARSET','INVALID_HEADERS','NON_SUCCESS'])
 OR jsonb_typeof(q->'findings') IS DISTINCT FROM 'object' OR (SELECT count(*) FROM jsonb_object_keys(q->'findings'))<>jsonb_array_length(policies) OR NOT (q->'findings' ?& ARRAY(SELECT j->>'ruleId' FROM jsonb_array_elements(policies) j)) THEN RAISE EXCEPTION 'S2f static receipt identity/shape';END IF;
 html:=q->>'bodyState'='COMPLETE_UTF8_HTML';
 IF html AND (NOT c.complete_body OR c.http_status<>200) THEN RAISE EXCEPTION 'S2f complete HTML incompatible with DIAL';END IF;
 IF NOT s3f_shape(h,ARRAY['state','localVerdict','reason','fieldCount','maxAgeSeconds','includeSubdomains']) OR NOT s2f_enum(h->'state',state_values) OR NOT s2f_enum(h->'localVerdict',verdict_values) OR NOT s2f_enum(h->'reason',ARRAY['HSTS_OBSERVED','HSTS_MISSING','HSTS_MAX_AGE_BELOW_POLICY','HSTS_SUBDOMAINS_REQUIRED','HSTS_INVALID','SOURCE_UNAVAILABLE','BODY_INCOMPLETE','POLICY_MISSING','PARSER_LIMIT']) OR NOT s2f_int(h->'fieldCount',0,128) OR NOT s2f_int(h->'maxAgeSeconds',0,9007199254740991,true) OR jsonb_typeof(h->'includeSubdomains') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S2f HSTS shape';END IF;
 IF NOT s3f_shape(sz,ARRAY['state','localVerdict','identityHtmlBytes','iconDeclarations','appleIconDeclarations','iconAvailabilityKnown']) OR NOT s2f_enum(sz->'state',state_values) OR NOT s2f_enum(sz->'localVerdict',verdict_values) OR NOT s2f_int(sz->'identityHtmlBytes',0,1048576,true) OR NOT s2f_int(sz->'iconDeclarations',0,10000) OR NOT s2f_int(sz->'appleIconDeclarations',0,10000) OR sz->'iconAvailabilityKnown' IS DISTINCT FROM 'false'::jsonb OR (sz->'identityHtmlBytes'<>'null'::jsonb AND ((sz->>'identityHtmlBytes')::int<>c.body_bytes OR NOT html)) THEN RAISE EXCEPTION 'S2f size/icon shape';END IF;
 IF NOT s3f_shape(cm,ARRAY['state','localVerdict','observedComments','commentBytes','bodyBytes','basisPoints']) OR NOT s2f_enum(cm->'state',state_values) OR NOT s2f_enum(cm->'localVerdict',verdict_values) OR NOT s2f_int(cm->'observedComments',0,10000) OR NOT s2f_int(cm->'commentBytes',0,1048576,true) OR NOT s2f_int(cm->'bodyBytes',0,1048576,true) OR NOT s2f_int(cm->'basisPoints',0,10000,true) OR cm->'bodyBytes' IS DISTINCT FROM sz->'identityHtmlBytes' OR (cm->'commentBytes'<>'null'::jsonb AND (NOT html OR (cm->>'commentBytes')::int>c.body_bytes)) OR (cm->'basisPoints'<>'null'::jsonb AND (cm->'commentBytes'='null'::jsonb OR c.body_bytes=0 OR (cm->>'basisPoints')::bigint IS DISTINCT FROM ((cm->>'commentBytes')::bigint*10000/greatest(1,c.body_bytes)))) THEN RAISE EXCEPTION 'S2f comments shape';END IF;
 IF NOT s3f_shape(en,ARRAY['state','localVerdict','header','meta','utf8Bom','strictUtf8','charsetDeclarations','first1024','nuValidationAvailable']) OR NOT s2f_enum(en->'state',state_values) OR NOT s2f_enum(en->'localVerdict',verdict_values) OR NOT s2f_enum(en->'header',charset) OR NOT s2f_enum(en->'meta',charset) OR jsonb_typeof(en->'utf8Bom') IS DISTINCT FROM 'boolean' OR jsonb_typeof(en->'strictUtf8') NOT IN ('boolean','null') OR NOT s2f_int(en->'charsetDeclarations',0,10000) OR jsonb_typeof(en->'first1024') IS DISTINCT FROM 'boolean' OR en->'nuValidationAvailable' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S2f encoding shape';END IF;
 IF NOT s3f_shape(kw,ARRAY['state','tags','phrases','repeatedPhrases','largestList','localVerdict','manualSpamJudgmentAvailable']) OR NOT s2f_enum(kw->'state',state_values) OR NOT s2f_enum(kw->'localVerdict',verdict_values) OR NOT s2f_int(kw->'tags',0,10000) OR NOT s2f_int(kw->'phrases',0,10000) OR NOT s2f_int(kw->'repeatedPhrases',0,10000) OR NOT s2f_int(kw->'largestList',0,10000) OR (kw->>'largestList')::int>(kw->>'phrases')::int OR (kw->>'repeatedPhrases')::int>(kw->>'phrases')::int OR kw->'manualSpamJudgmentAvailable' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S2f keywords shape';END IF;
 IF NOT s3f_shape(jl,ARRAY['state','localVerdict','blocks','validBlocks','invalidBlocks','unsupportedContexts','jsonBytes','nodes','matchedExpectedTypes','externalValidationAvailable']) OR NOT s2f_enum(jl->'state',state_values) OR NOT s2f_enum(jl->'localVerdict',verdict_values) OR NOT s2f_int(jl->'blocks',0,10000) OR NOT s2f_int(jl->'validBlocks',0,10000) OR NOT s2f_int(jl->'invalidBlocks',0,10000) OR NOT s2f_int(jl->'unsupportedContexts',0,10000) OR (jl->>'validBlocks')::int+(jl->>'invalidBlocks')::int>(jl->>'blocks')::int OR (jl->>'unsupportedContexts')::int>(jl->>'blocks')::int OR NOT s2f_int(jl->'jsonBytes',0,65536) OR NOT s2f_int(jl->'nodes',0,10000) OR NOT s2f_enum_array(jl->'matchedExpectedTypes',ARRAY['Organization','BreadcrumbList'],0,2) OR jl->'externalValidationAvailable' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S2f JSON-LD shape';END IF;
 FOR t IN SELECT value FROM jsonb_array_elements(policies) LOOP
  rid=t->>'ruleId';policy=t->'target';f=q->'findings'->rid;
  fact:=CASE rid WHEN 'X-01' THEN h WHEN 'M-X1' THEN sz WHEN 'M-15' THEN cm WHEN 'M-21' THEN en WHEN 'M-37' THEN kw ELSE jl END;
  IF NOT s3f_shape(f,ARRAY['verdict','complete','reasons','missingSources']) OR NOT s2f_enum(f->'verdict',verdict_values) OR f->>'verdict' IS DISTINCT FROM fact->>'localVerdict' OR f->'complete' IS DISTINCT FROM 'false'::jsonb OR NOT s2f_enum_array(f->'reasons',reasons,1,1) OR NOT s2f_enum_array(f->'missingSources',missing,1,7) THEN RAISE EXCEPTION 'S2f finding shape';END IF;
  verdict:=f->>'verdict';reason:=f->'reasons'->>0;
  IF rid='M-48a' AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(jl->'matchedExpectedTypes') x WHERE NOT policy->'expectedTypes' ? x) THEN RAISE EXCEPTION 'S2f unrequested schema type';END IF;
  IF rid='X-01' AND verdict<>'FAIL' THEN
   witness:=h->>'reason'=reason AND CASE verdict
    WHEN 'PARTIAL' THEN https AND c.tls_verified AND q->>'bodyState'<>'INVALID_HEADERS' AND
     CASE reason
      WHEN 'HSTS_OBSERVED' THEN h->>'state'='OBSERVED' AND (h->>'fieldCount')::int=1 AND jsonb_typeof(h->'maxAgeSeconds')='number'
       AND (h->>'maxAgeSeconds')::numeric>=(policy->>'minHstsSeconds')::numeric
       AND (NOT (policy->>'requireIncludeSubdomains')::boolean OR (h->>'includeSubdomains')::boolean)
      WHEN 'PARSER_LIMIT' THEN h->>'state'='UNSUPPORTED' AND (h->>'fieldCount')::int=1 AND h->'maxAgeSeconds'='null'::jsonb
      ELSE false END
    WHEN 'NO_DATA' THEN h->>'state'='NO_DATA' AND h->'maxAgeSeconds'='null'::jsonb AND NOT (h->>'includeSubdomains')::boolean AND
     CASE reason
      WHEN 'BODY_INCOMPLETE' THEN q->>'bodyState'='INVALID_HEADERS' AND (h->>'fieldCount')::int=0
      WHEN 'SOURCE_UNAVAILABLE' THEN q->>'bodyState'<>'INVALID_HEADERS' AND (NOT https OR NOT c.tls_verified)
      ELSE false END
    ELSE false END;
   IF witness IS DISTINCT FROM true THEN RAISE EXCEPTION 'S2f HSTS nonfailure requires consistent policy-bound witness';END IF;
  END IF;
  IF verdict='FAIL' THEN
   witness:=CASE rid
    WHEN 'X-01' THEN https AND c.tls_verified AND q->>'bodyState'<>'INVALID_HEADERS' AND h->>'reason'=reason AND
     CASE reason WHEN 'HSTS_MISSING' THEN h->>'state'='ABSENT' AND (h->>'fieldCount')::int=0 AND h->'maxAgeSeconds'='null'::jsonb
      WHEN 'HSTS_INVALID' THEN h->>'state'='INVALID' AND (h->>'fieldCount')::int>0 AND h->'maxAgeSeconds'='null'::jsonb
      WHEN 'HSTS_MAX_AGE_BELOW_POLICY' THEN h->>'state'='OBSERVED' AND (h->>'fieldCount')::int=1 AND (h->>'maxAgeSeconds')::numeric<(policy->>'minHstsSeconds')::numeric
      WHEN 'HSTS_SUBDOMAINS_REQUIRED' THEN h->>'state'='OBSERVED' AND (h->>'fieldCount')::int=1 AND (policy->>'requireIncludeSubdomains')::boolean AND NOT (h->>'includeSubdomains')::boolean AND jsonb_typeof(h->'maxAgeSeconds')='number' AND (h->>'maxAgeSeconds')::numeric>=(policy->>'minHstsSeconds')::numeric
      ELSE false END
    WHEN 'M-X1' THEN reason='HTML_BYTES_OVER_LIMIT' AND html AND c.complete_body AND c.http_status=200 AND (sz->>'identityHtmlBytes')::int>200000
    WHEN 'M-15' THEN reason='COMMENT_BUDGET_EXCEEDED' AND html AND c.complete_body AND c.http_status=200 AND cm->>'state'='OBSERVED' AND cm->'basisPoints'<>'null'::jsonb AND
       ((cm->>'commentBytes')::bigint>(policy->>'maxCommentBytes')::bigint OR (cm->>'commentBytes')::bigint*10000>(policy->>'maxCommentBasisPoints')::bigint*c.body_bytes)
    WHEN 'M-21' THEN c.complete_body AND c.http_status=200 AND en->>'state'='INVALID' AND
       ((reason='HTML_UTF8_INVALID' AND q->>'bodyState'='INVALID_UTF8' AND en->'strictUtf8'='false'::jsonb) OR
       (reason='CHARSET_CONFLICT' AND q->>'bodyState' IN ('COMPLETE_UTF8_HTML','UNSUPPORTED_CHARSET') AND (en->>'header' IN ('OTHER','INVALID','CONFLICT') OR en->>'meta' IN ('OTHER','INVALID','CONFLICT'))))
    WHEN 'M-37' THEN reason='META_KEYWORD_LIST' AND html AND c.complete_body AND c.http_status=200 AND kw->>'state'='OBSERVED' AND policy->'prohibitKeywordLists'='true'::jsonb AND (kw->>'largestList')::int>=2
    WHEN 'M-48a' THEN reason='JSON_LD_INVALID' AND html AND c.complete_body AND c.http_status=200 AND jl->>'state'='INVALID' AND (jl->>'invalidBlocks')::int>0
    ELSE false END;
   IF witness IS DISTINCT FROM true THEN RAISE EXCEPTION 'S2f known failure requires typed policy-bound witness';END IF;
  END IF;
 END LOOP;
END $$;
CREATE FUNCTION s2f_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision<>'live-http-audit-v3' THEN RAISE EXCEPTION 'S2f v3 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2f exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2f committed DIAL before finalized walk required';END IF;
 policies:=s2f_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2f static policy target missing';END IF;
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
CREATE TRIGGER s2f_static_insert BEFORE INSERT ON s2_live_v3_static_evidence FOR EACH ROW EXECUTE FUNCTION s2f_static_guard();
CREATE FUNCTION s2f_link_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_v3_static_evidence%ROWTYPE;DECLARE r s2_live_result%ROWTYPE;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>1 OR j.evaluator_revision<>'static-html-evidence-v1' THEN RAISE EXCEPTION 'S2f static job fence';END IF;
 SELECT * INTO r FROM s2_live_result WHERE (workspace_id,project_id,run_id,job_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT * INTO e FROM s2_live_v3_static_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.evidence_id);
 IF NOT FOUND OR r.result_revision<>'static-http-v3' OR r.attempt<>j.attempt OR r.verdict NOT IN ('FAIL','PARTIAL') OR NOT coalesce(e.normalized_payload->'findings'->j.rule_id->>'verdict' IN ('FAIL','PARTIAL'),false) THEN RAISE EXCEPTION 'S2f static evidence link mismatch';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s2f_link_insert BEFORE INSERT ON s2_live_v3_rule_evidence FOR EACH ROW EXECUTE FUNCTION s2f_link_guard();
CREATE FUNCTION s2f_result_evidence_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rid text;DECLARE expected_count int;DECLARE linked_count int;DECLARE fail_count int;DECLARE expected_verdict text;
BEGIN
 IF NEW.result_revision<>'static-http-v3' THEN RETURN NULL;END IF;
 SELECT rule_id INTO rid FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT count(*) INTO linked_count FROM s2_live_v3_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id;
 IF NEW.status<>'COMPLETED' THEN IF linked_count<>0 THEN RAISE EXCEPTION 'S2f noncompleted static result evidence';END IF;RETURN NULL;END IF;
 SELECT count(*),count(*) FILTER(WHERE e.normalized_payload->'findings'->rid->>'verdict'='FAIL') INTO expected_count,fail_count FROM s2_live_v3_static_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) AND e.normalized_payload->'findings'->rid->>'verdict' IN ('FAIL','PARTIAL');
 expected_verdict:=CASE WHEN fail_count>0 THEN 'FAIL' WHEN expected_count>0 THEN 'PARTIAL' ELSE 'NO_DATA' END;
 IF linked_count<>expected_count OR NEW.verdict<>expected_verdict OR NEW.complete THEN RAISE EXCEPTION 'S2f static aggregate must match all informative evidence';END IF;
 IF NEW.verdict='FAIL' AND NOT EXISTS(SELECT 1 FROM s2_live_v3_rule_evidence l JOIN s2_live_v3_static_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(l.workspace_id,l.project_id,l.run_id,l.evidence_id) WHERE l.workspace_id=NEW.workspace_id AND l.job_id=NEW.job_id AND e.normalized_payload->'findings'->rid->>'verdict'='FAIL' AND NEW.reason_codes ? (e.normalized_payload->'findings'->rid->'reasons'->>0)) THEN RAISE EXCEPTION 'S2f static failure reason witness';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s2f_result_evidence_commit AFTER INSERT ON s2_live_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2f_result_evidence_commit();
