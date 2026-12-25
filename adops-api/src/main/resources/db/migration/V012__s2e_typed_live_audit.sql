-- S2e v2 extends existing preview/consent/run/job graph. V1 M08 path and digests retained.
ALTER TABLE s2_live_preview ALTER COLUMN missing_url DROP NOT NULL,
 DROP CONSTRAINT s2_live_preview_expected_missing_check,DROP CONSTRAINT s2_live_preview_quota_revision_check,
 ADD COLUMN acquisition_roots jsonb,
 ADD CONSTRAINT s2e_preview_revision CHECK((quota_revision='live-http-pilot-v1' AND acquisition_roots IS NULL AND missing_url IS NOT NULL AND expected_missing) OR
 (quota_revision='live-http-audit-v2' AND acquisition_roots IS NOT NULL AND jsonb_typeof(acquisition_roots)='array' AND jsonb_array_length(acquisition_roots) BETWEEN 1 AND 8));
ALTER TABLE s2_live_result ALTER COLUMN verdict TYPE varchar(20), DROP CONSTRAINT s2_live_result_check,DROP CONSTRAINT s2_live_result_verdict_check,
 ADD COLUMN result_revision varchar(32) NOT NULL DEFAULT 'http-live-m08-v1',ADD COLUMN reason_codes jsonb NOT NULL DEFAULT '[]',ADD COLUMN missing_sources jsonb NOT NULL DEFAULT '[]',
 ADD CONSTRAINT s2e_result_verdict CHECK((result_revision='http-live-m08-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND (verdict='NO_DATA' OR evidence_id IS NOT NULL)) OR
 (result_revision='acquired-audit-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA','NOT_APPLICABLE') AND evidence_id IS NULL)),
 ADD CONSTRAINT s2e_result_codes CHECK(jsonb_typeof(reason_codes)='array' AND jsonb_array_length(reason_codes)<=64 AND jsonb_typeof(missing_sources)='array' AND jsonb_array_length(missing_sources)<=32);
-- Replace the generated s2_live_job status/verdict check with the same old semantics plus v2 N/A.
DO $$ DECLARE cn text;BEGIN
 SELECT conname INTO cn FROM pg_constraint WHERE conrelid='s2_live_job'::regclass AND contype='c' AND pg_get_constraintdef(oid) LIKE '%verdict%' AND pg_get_constraintdef(oid) LIKE '%NO_DATA%';
 IF cn IS NULL THEN RAISE EXCEPTION 'S2e prior job verdict check not found'; END IF;
 EXECUTE format('ALTER TABLE s2_live_job DROP CONSTRAINT %I',cn);
END; $$;
ALTER TABLE s2_live_job ALTER COLUMN verdict TYPE varchar(20), ADD CONSTRAINT s2e_job_verdict CHECK((status IN ('QUEUED','RUNNING') AND verdict IS NULL AND reason IS NULL) OR
 (status IN ('COMPLETED','SKIPPED','ERROR','CANCELLED') AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA','NOT_APPLICABLE') AND reason IS NOT NULL));
CREATE FUNCTION s2e_validate_preview(v s2_live_preview,d s2_future_audit_draft) RETURNS void LANGUAGE plpgsql AS $$
DECLARE s s2_scope_version%ROWTYPE;DECLARE policy jsonb;DECLARE root jsonb;DECLARE url text;DECLARE rid text;DECLARE last_rule text;DECLARE last_url text;DECLARE ord int:=0;DECLARE active int:=0;DECLARE all_urls jsonb:='[]';
BEGIN
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(d.workspace_id,d.project_id,d.scope_version_id);
 IF NOT FOUND OR jsonb_typeof(v.rule_policy)<>'array' OR jsonb_array_length(v.rule_policy)<>jsonb_array_length(d.selected_rule_ids) OR octet_length(convert_to(v.rule_policy::text,'UTF8'))>65536 OR octet_length(convert_to(v.acquisition_roots::text,'UTF8'))>65536 THEN RAISE EXCEPTION 'S2e invalid policy inventory'; END IF;
 FOR policy IN SELECT value FROM jsonb_array_elements(v.rule_policy) LOOP
   IF jsonb_typeof(policy)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(policy))<>5 OR NOT policy ?& ARRAY['ruleId','targetUrls','evaluatorRevision','requiredSources','policy'] OR jsonb_typeof(policy->'ruleId')<>'string' OR jsonb_typeof(policy->'targetUrls')<>'array' OR jsonb_typeof(policy->'requiredSources')<>'array' OR jsonb_array_length(policy->'targetUrls')>100 OR jsonb_array_length(policy->'requiredSources')>16 THEN RAISE EXCEPTION 'S2e policy shape'; END IF;
   rid=policy->>'ruleId';IF NOT d.selected_rule_ids ? rid OR (last_rule IS NOT NULL AND rid COLLATE "C"<=last_rule COLLATE "C") THEN RAISE EXCEPTION 'S2e exact sorted selected rules required'; END IF;last_rule=rid;
   IF policy->'policy'='null'::jsonb THEN
      IF policy->'targetUrls'<>'[]'::jsonb OR (rid IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') AND policy->>'evaluatorRevision'<>'acquired-audit-v1') OR (rid NOT IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') AND policy->>'evaluatorRevision'<>'UNIMPLEMENTED') THEN RAISE EXCEPTION 'S2e omitted policy shape'; END IF;
   ELSE
      IF rid NOT IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') OR policy->>'evaluatorRevision'<>'acquired-audit-v1' OR jsonb_typeof(policy->'policy')<>'object' THEN RAISE EXCEPTION 'S2e unsupported rule policy'; END IF;active=active+1;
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
 -- A known missing assertion always evaluates direct response only, never a redirect walk.
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) p WHERE p->>'ruleId'='M-08' AND p->'policy'<>'null'::jsonb AND (p->'policy'->'confirmKnownMissing' IS DISTINCT FROM 'true'::jsonb OR NOT (p->'targetUrls' ? (p->'policy'->>'missingUrl')) OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(v.acquisition_roots) r WHERE r->>'rootUrl'=p->'policy'->>'missingUrl' AND r->>'maxRedirects'='0'))) THEN RAISE EXCEPTION 'S2e missing assertion/root required'; END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(v.rule_policy) p JOIN jsonb_array_elements(v.acquisition_roots) r ON p->'policy'->>'missingUrl'=r->>'rootUrl' WHERE p->>'ruleId'='M-08' AND p->'policy'<>'null'::jsonb AND r->>'maxRedirects'<>'0') THEN RAISE EXCEPTION 'S2e missing URL must not redirect'; END IF;
END; $$;

CREATE OR REPLACE FUNCTION s2d_preview_digest(v s2_live_preview) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT CASE WHEN v.quota_revision='live-http-pilot-v1' THEN encode(sha256(convert_to(jsonb_build_object('workspaceId',v.workspace_id::text,'projectId',v.project_id::text,'previewId',v.id::text,'draftId',v.draft_id::text,'draftSha256',v.draft_sha256,'scopeVersionId',v.scope_version_id::text,'scopeSha256',v.scope_sha256,'configId',v.config_id::text,'catalogVersion',v.catalog_version,'proofBindings',v.proof_bindings,'rulePolicy',v.rule_policy,'owner',v.owner,'createdEpoch',extract(epoch FROM v.created_at),'expiryEpoch',extract(epoch FROM v.expires_at),'quotaRevision',v.quota_revision,'maxHttp',32,'maxDnsWire',64,'maxBodyBytes',4194304,'maxExchangeBytes',1048576,'maxHeaderBytes',32768,'maxRedirects',3,'maxConcurrency',1,'runMs',120000,'walkMs',30000,'expectedHttp',1,'expectedDnsWire',2,'followRedirects',false,'costMinor',0,'currency','USD','mode','LIVE_HTTP_ONLY')::text,'UTF8')),'hex') ELSE encode(sha256(convert_to(jsonb_build_object('workspaceId',v.workspace_id,'projectId',v.project_id,'previewId',v.id,'draftId',v.draft_id,'draftSha256',v.draft_sha256,'scopeVersionId',v.scope_version_id,'scopeSha256',v.scope_sha256,'configId',v.config_id,'catalogVersion',v.catalog_version,'proofBindings',v.proof_bindings,'rulePolicy',v.rule_policy,'acquisitionRoots',v.acquisition_roots,'quotaRevision',v.quota_revision,'owner',v.owner,'createdEpoch',extract(epoch FROM v.created_at),'expiryEpoch',extract(epoch FROM v.expires_at),'maxRoots',8,'maxHttp',32,'maxDnsWire',64,'maxBodyBytes',4194304,'maxExchangeBytes',1048576,'maxHeaderBytes',32768,'maxRedirects',3,'maxConcurrency',1,'runMs',120000,'walkMs',30000,'costMinor',0,'currency','USD','mode','LIVE_HTTP_ONLY')::text,'UTF8')),'hex') END;
$$;

CREATE OR REPLACE FUNCTION s2d_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d s2_future_audit_draft%ROWTYPE;DECLARE s s2_scope_version%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner,true);
 d:=s2d_current_draft(NEW.workspace_id,NEW.project_id,NEW.draft_id);
 IF (SELECT count(*) FROM s2_live_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S2d preview limit'; END IF;
 IF NEW.quota_revision='live-http-audit-v2' THEN
   PERFORM s2e_validate_preview(NEW,d);NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
 END IF;
 IF NOT d.selected_rule_ids ? 'M-08' OR NOT NEW.expected_missing THEN RAISE EXCEPTION 'S2d M-08 explicit missing assertion required'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,d.scope_version_id);
 IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=NEW.missing_url) THEN RAISE EXCEPTION 'S2d target outside exact scope'; END IF;
 NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;
 NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.rule_policy=s2d_pilot_policy(d.selected_rule_ids,NEW.missing_url);
 NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
END; $$;

CREATE OR REPLACE FUNCTION s2d_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_live_consent%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;
BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2d_live_gate();PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);c:=s2d_current_consent(NEW.workspace_id,NEW.project_id,NEW.consent_id);
   IF c.approved_by<>NEW.created_by OR c.consent_sha256<>NEW.consent_sha256 OR NEW.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d run consent mismatch'; END IF;
   v:=s2d_preview_current(NEW.workspace_id,NEW.project_id,c.preview_id);
   NEW.preview_id=v.id;NEW.preview_sha256=v.preview_sha256;NEW.scope_sha256=v.scope_sha256;NEW.selected=jsonb_array_length(v.rule_policy);
   NEW.body_sha256=encode(sha256(convert_to(NEW.consent_id::text||':'||NEW.consent_sha256,'UTF8')),'hex');NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.consent_id,NEW.consent_sha256,NEW.preview_id,NEW.preview_sha256,NEW.scope_sha256,NEW.created_by,NEW.idem_key,NEW.body_sha256,NEW.mode,NEW.selected,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.consent_id,OLD.consent_sha256,OLD.preview_id,OLD.preview_sha256,OLD.scope_sha256,OLD.created_by,OLD.idem_key,OLD.body_sha256,OLD.mode,OLD.selected,OLD.created_at) THEN RAISE EXCEPTION 'S2d immutable run binding'; END IF;
 IF OLD.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal run immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' THEN PERFORM s2d_live_gate();PERFORM s2d_current_consent(OLD.workspace_id,OLD.project_id,OLD.consent_id);NEW.started_at=clock_timestamp();NEW.finished_at=NULL;
 ELSIF NEW.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN
   IF EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND status IN ('QUEUED','RUNNING')) THEN RAISE EXCEPTION 'S2d run still has active jobs'; END IF;
   IF NEW.status='CANCELLED' AND NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2d cancellation requires OWNER'; END IF;
   IF NEW.status='COMPLETED' AND EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND (status<>'COMPLETED' OR verdict NOT IN ('PASS','FAIL','NOT_APPLICABLE') OR NOT EXISTS(SELECT 1 FROM s2_live_result r WHERE r.workspace_id=s2_live_job.workspace_id AND r.job_id=s2_live_job.id AND r.complete))) THEN RAISE EXCEPTION 'S2d complete run has partial jobs'; END IF;
   NEW.started_at=OLD.started_at;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S2d invalid run transition'; END IF;RETURN NEW;
END; $$;

CREATE OR REPLACE FUNCTION s2d_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE policy jsonb;DECLARE ord int;DECLARE res s2_live_result%ROWTYPE;DECLARE v2 boolean;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d run missing'; END IF;
 SELECT quota_revision='live-http-audit-v2' INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF TG_OP='INSERT' THEN
   IF rr.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d frozen job set'; END IF;
   SELECT t.value,t.ordinality::int INTO policy,ord FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND t.value->>'ruleId'=NEW.rule_id;
   IF NOT FOUND OR NEW.ordinal<>ord THEN RAISE EXCEPTION 'S2d job rule not in preview'; END IF;
   NEW.target_url=policy->'targetUrls'->>0;NEW.evaluator_revision=policy->>'evaluatorRevision';NEW.attempt=0;NEW.lease_until=NULL;
   IF (NOT v2 AND NEW.rule_id='M-08') OR (v2 AND NEW.evaluator_revision='acquired-audit-v1' AND policy->'policy'<>'null'::jsonb) THEN NEW.status='QUEUED';NEW.verdict=NULL;NEW.reason=NULL; ELSE NEW.status='SKIPPED';NEW.verdict='NO_DATA';NEW.reason=CASE WHEN v2 AND NEW.rule_id IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') THEN 'POLICY_MISSING' ELSE 'LIVE_RULE_UNSUPPORTED' END; END IF;RETURN NEW;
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
CREATE OR REPLACE FUNCTION s2d_job_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' AND NEW.status='SKIPPED' THEN INSERT INTO s2_live_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason) VALUES(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,0,'SKIPPED','NO_DATA',false,NEW.reason);
 ELSIF TG_OP='UPDATE' AND NEW.attempt=1 THEN INSERT INTO s2_live_job_attempt(workspace_id,project_id,run_id,job_id,attempt,event) VALUES(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,1,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END); END IF;
 RETURN NULL;END; $$;
CREATE TABLE s2_live_v2_walk (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,id uuid NOT NULL,ordinal int NOT NULL CHECK(ordinal BETWEEN 1 AND 8),root_url varchar(4096) NOT NULL,allowed_urls jsonb NOT NULL,max_redirects int NOT NULL CHECK(max_redirects IN (0,3)),opened_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,ordinal),UNIQUE(workspace_id,run_id,root_url),FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s2_live_run(workspace_id,project_id,id)
);
CREATE TABLE s2_live_v2_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,walk_id uuid NOT NULL,id uuid NOT NULL,hop int NOT NULL CHECK(hop BETWEEN 0 AND 3),phase varchar(4) NOT NULL CHECK(phase IN ('DNS','DIAL')),target_url varchar(4096) NOT NULL,operation_key varchar(128) NOT NULL CHECK(operation_key ~ '^[A-Za-z0-9._:-]{16,128}$'),dns_intent_id uuid,reserved_body_bytes int NOT NULL CHECK(reserved_body_bytes BETWEEN 0 AND 1048576),issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,walk_id,hop,phase),UNIQUE(workspace_id,run_id,operation_key),UNIQUE(workspace_id,run_id,dns_intent_id),FOREIGN KEY(workspace_id,project_id,run_id,walk_id) REFERENCES s2_live_v2_walk(workspace_id,project_id,run_id,id),FOREIGN KEY(workspace_id,project_id,run_id,dns_intent_id) REFERENCES s2_live_v2_intent(workspace_id,project_id,run_id,id),
 CHECK((phase='DNS' AND dns_intent_id IS NULL AND reserved_body_bytes=0) OR (phase='DIAL' AND dns_intent_id IS NOT NULL))
);
CREATE TABLE s2_live_v2_completion (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,intent_id uuid NOT NULL,outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),
 receipt_sha256 varchar(64) CHECK(receipt_sha256 ~ '^[0-9a-f]{64}$'),selected_pin_hex varchar(32) CHECK(selected_pin_hex ~ '^([0-9a-f]{8}|[0-9a-f]{32})$'),
 http_status int CHECK(http_status BETWEEN 100 AND 599),complete_body boolean,tls_verified boolean,body_bytes int CHECK(body_bytes BETWEEN 0 AND 1048576),redirect_target varchar(4096),redirect_sha256 varchar(64) CHECK(redirect_sha256 ~ '^[0-9a-f]{64}$'),observed_at timestamptz,completed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,run_id,intent_id) REFERENCES s2_live_v2_intent(workspace_id,project_id,run_id,id),
 CHECK((outcome='COMPLETE' AND receipt_sha256 IS NOT NULL AND selected_pin_hex IS NOT NULL AND observed_at IS NOT NULL) OR (outcome<>'COMPLETE' AND receipt_sha256 IS NULL AND selected_pin_hex IS NULL AND http_status IS NULL AND complete_body IS NULL AND tls_verified IS NULL AND body_bytes IS NULL AND redirect_target IS NULL AND redirect_sha256 IS NULL AND observed_at IS NULL))
);
CREATE TABLE s2_live_v2_walk_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,walk_id uuid NOT NULL,id uuid NOT NULL,root_url varchar(4096) NOT NULL,end_reason varchar(32) NOT NULL CHECK(end_reason IN ('COMPLETE','ADAPTER_DISABLED','ADMISSION_DENIED','OUT_OF_SCOPE','URL_INVALID','DNS_REJECTED','DNS_UNAVAILABLE','CONNECTOR_UNAVAILABLE','PEER_MISMATCH','TLS_UNVERIFIED','RESPONSE_REJECTED','BODY_LIMIT','DEADLINE','REDIRECT_LIMIT','REDIRECT_INVALID','REDIRECT_LOOP')),
 observed_at timestamptz NOT NULL,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256 ~ '^[0-9a-f]{64}$'),artifact_bytes int NOT NULL CHECK(artifact_bytes BETWEEN 1 AND 65536),normalized_payload jsonb NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,walk_id),FOREIGN KEY(workspace_id,project_id,run_id,walk_id) REFERENCES s2_live_v2_walk(workspace_id,project_id,run_id,id)
);
CREATE TABLE s2_live_v2_rule_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,evidence_id uuid NOT NULL,
 PRIMARY KEY(workspace_id,job_id,evidence_id),FOREIGN KEY(workspace_id,job_id) REFERENCES s2_live_result(workspace_id,job_id),FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),FOREIGN KEY(workspace_id,project_id,run_id,evidence_id) REFERENCES s2_live_v2_walk_evidence(workspace_id,project_id,run_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_v2_walk','s2_live_v2_intent','s2_live_v2_completion','s2_live_v2_walk_evidence','s2_live_v2_rule_evidence'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2e_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);EXECUTE format('CREATE TRIGGER s2e_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END; $$;
CREATE FUNCTION s2e_claim(w uuid,p uuid,r uuid) RETURNS s2_live_run LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE; BEGIN
 PERFORM s2d_live_gate();PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(w,p,r) FOR UPDATE;
 IF NOT FOUND OR rr.status<>'RUNNING' OR rr.started_at IS NULL OR rr.started_at+interval '120 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(w,p,rr.preview_id) AND quota_revision='live-http-audit-v2') THEN RAISE EXCEPTION 'S2e active v2 run required'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status='RUNNING' AND attempt=1 AND lease_until>clock_timestamp()) OR EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status IN ('QUEUED','RUNNING') AND (status<>'RUNNING' OR attempt<>1 OR lease_until IS NULL OR lease_until<=clock_timestamp())) THEN RAISE EXCEPTION 'S2e stale attempts'; END IF;
 PERFORM s2d_current_consent(w,p,rr.consent_id);RETURN rr;
END; $$;
CREATE FUNCTION s2e_walk_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE root jsonb;BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT value INTO root FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.acquisition_roots) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND value->>'ordinal'=NEW.ordinal::text;
 IF NOT FOUND OR NEW.root_url IS DISTINCT FROM root->>'rootUrl' OR NEW.allowed_urls IS DISTINCT FROM root->'allowedUrls' OR NEW.max_redirects IS DISTINCT FROM (root->>'maxRedirects')::int THEN RAISE EXCEPTION 'S2e walk outside frozen roots'; END IF;
 IF NEW.ordinal>1 AND NOT EXISTS(SELECT 1 FROM s2_live_v2_walk w JOIN s2_live_v2_walk_evidence e ON (e.workspace_id,e.walk_id)=(w.workspace_id,w.id) WHERE w.workspace_id=NEW.workspace_id AND w.run_id=NEW.run_id AND w.ordinal=NEW.ordinal-1) THEN RAISE EXCEPTION 'S2e sequential walk required'; END IF;
 NEW.opened_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2e_walk_insert BEFORE INSERT ON s2_live_v2_walk FOR EACH ROW EXECUTE FUNCTION s2e_walk_guard();
CREATE FUNCTION s2e_body_used(w uuid,r uuid) RETURNS bigint LANGUAGE sql STABLE AS $$
 SELECT coalesce(sum(CASE WHEN c.outcome='COMPLETE' AND c.complete_body THEN c.body_bytes ELSE i.reserved_body_bytes END),0) FROM s2_live_v2_intent i LEFT JOIN s2_live_v2_completion c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=w AND i.run_id=r AND i.phase='DIAL';
$$;
CREATE FUNCTION s2e_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE prior s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;BEGIN
 PERFORM s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.walk_id);
 IF NOT FOUND OR w.opened_at+interval '30 seconds'<=clock_timestamp() OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence WHERE workspace_id=NEW.workspace_id AND walk_id=w.id) OR NOT w.allowed_urls ? NEW.target_url OR NEW.hop>w.max_redirects OR (NEW.hop=0 AND NEW.target_url<>w.root_url) THEN RAISE EXCEPTION 'S2e walk deadline/scope'; END IF;
 IF NEW.hop>0 THEN
   SELECT * INTO prior FROM s2_live_v2_intent WHERE workspace_id=NEW.workspace_id AND run_id=NEW.run_id AND walk_id=NEW.walk_id AND hop=NEW.hop-1 AND phase='DIAL';
   IF NOT FOUND THEN RAISE EXCEPTION 'S2e prior hop missing'; END IF;
   SELECT * INTO c FROM s2_live_v2_completion WHERE workspace_id=NEW.workspace_id AND intent_id=prior.id;
   IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status NOT IN (301,302,303,307,308) OR c.redirect_target IS DISTINCT FROM NEW.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_intent WHERE workspace_id=NEW.workspace_id AND run_id=NEW.run_id AND walk_id=NEW.walk_id AND phase='DNS' AND hop<NEW.hop AND target_url=NEW.target_url) THEN RAISE EXCEPTION 'S2e unsafe redirect continuation'; END IF;
 END IF;
 IF NEW.phase='DNS' THEN
   IF (SELECT count(*) FROM s2_live_v2_intent WHERE workspace_id=NEW.workspace_id AND run_id=NEW.run_id AND phase='DNS')>=32 THEN RAISE EXCEPTION 'S2e wire DNS quota'; END IF;
 ELSE
   SELECT * INTO prior FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dns_intent_id);
   IF NOT FOUND OR prior.phase<>'DNS' OR (prior.walk_id,prior.hop,prior.target_url) IS DISTINCT FROM (NEW.walk_id,NEW.hop,NEW.target_url) OR NOT EXISTS(SELECT 1 FROM s2_live_v2_completion WHERE workspace_id=NEW.workspace_id AND intent_id=prior.id AND outcome='COMPLETE' AND selected_pin_hex IS NOT NULL) THEN RAISE EXCEPTION 'S2e completed DNS required'; END IF;
   IF EXISTS(SELECT 1 FROM s2_live_v2_intent i WHERE i.workspace_id=NEW.workspace_id AND i.run_id=NEW.run_id AND i.phase='DIAL' AND NOT EXISTS(SELECT 1 FROM s2_live_v2_completion cc WHERE cc.workspace_id=i.workspace_id AND cc.intent_id=i.id)) OR (SELECT count(*) FROM s2_live_v2_intent WHERE workspace_id=NEW.workspace_id AND run_id=NEW.run_id AND phase='DIAL')>=32 OR s2e_body_used(NEW.workspace_id,NEW.run_id)+NEW.reserved_body_bytes>4194304 THEN RAISE EXCEPTION 'S2e request/body/concurrency quota'; END IF;
 END IF;
 NEW.issued_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2e_intent_insert BEFORE INSERT ON s2_live_v2_intent FOR EACH ROW EXECUTE FUNCTION s2e_intent_guard();
CREATE FUNCTION s2e_completion_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE dns s2_live_v2_completion%ROWTYPE;BEGIN
 PERFORM s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S2e intent missing'; END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE workspace_id=NEW.workspace_id AND id=i.walk_id;
 IF (NEW.outcome='COMPLETE' AND w.opened_at+interval '30 seconds'<=clock_timestamp()) OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence WHERE workspace_id=NEW.workspace_id AND walk_id=w.id) THEN RAISE EXCEPTION 'S2e walk finalized/deadline'; END IF;
 IF NEW.outcome='COMPLETE' THEN
   IF NEW.observed_at<i.issued_at OR NEW.observed_at>clock_timestamp() THEN RAISE EXCEPTION 'S2e observed receipt time'; END IF;
   IF i.phase='DNS' THEN
      IF NEW.http_status IS NOT NULL OR NEW.complete_body IS NOT NULL OR NEW.tls_verified IS NOT NULL OR NEW.body_bytes IS NOT NULL OR NEW.redirect_target IS NOT NULL OR NEW.redirect_sha256 IS NOT NULL THEN RAISE EXCEPTION 'S2e DNS receipt shape'; END IF;
   ELSE
      SELECT * INTO dns FROM s2_live_v2_completion WHERE workspace_id=NEW.workspace_id AND intent_id=i.dns_intent_id;
      IF NOT FOUND OR dns.outcome<>'COMPLETE' OR dns.selected_pin_hex IS DISTINCT FROM NEW.selected_pin_hex OR NEW.http_status IS NULL OR NEW.complete_body IS NULL OR NEW.tls_verified IS NULL OR NEW.body_bytes IS NULL OR NEW.body_bytes>i.reserved_body_bytes OR (i.target_url LIKE 'https://%' AND NOT NEW.tls_verified) OR (i.target_url LIKE 'http://%' AND NEW.tls_verified) THEN RAISE EXCEPTION 'S2e DIAL receipt/pin mismatch'; END IF;
      IF NEW.redirect_target IS NOT NULL AND (NEW.http_status NOT IN (301,302,303,307,308) OR NOT w.allowed_urls ? NEW.redirect_target OR NEW.redirect_sha256 IS NULL) THEN RAISE EXCEPTION 'S2e unsafe stored redirect'; END IF;
   END IF;
 END IF;
 NEW.completed_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2e_completion_insert BEFORE INSERT ON s2_live_v2_completion FOR EACH ROW EXECUTE FUNCTION s2e_completion_guard();
CREATE FUNCTION s2e_walk_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE metadata jsonb;DECLARE bytes bytea;DECLARE last_dial s2_live_v2_completion%ROWTYPE;BEGIN
 PERFORM s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.walk_id);
 IF NOT FOUND OR NEW.root_url<>w.root_url OR NEW.observed_at<w.opened_at OR NEW.observed_at>clock_timestamp() OR EXISTS(SELECT 1 FROM s2_live_v2_intent i WHERE i.workspace_id=NEW.workspace_id AND i.walk_id=w.id AND NOT EXISTS(SELECT 1 FROM s2_live_v2_completion c WHERE c.workspace_id=i.workspace_id AND c.intent_id=i.id)) THEN RAISE EXCEPTION 'S2e unsettled walk evidence'; END IF;
 SELECT c.* INTO last_dial FROM s2_live_v2_intent i JOIN s2_live_v2_completion c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=NEW.workspace_id AND i.walk_id=w.id AND i.phase='DIAL' ORDER BY i.hop DESC LIMIT 1;
 IF NEW.end_reason='COMPLETE' AND (NOT FOUND OR last_dial.outcome<>'COMPLETE' OR NOT last_dial.complete_body OR last_dial.http_status IN (301,302,303,307,308)) THEN RAISE EXCEPTION 'S2e complete walk not observed'; END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('intentId',i.id,'phase',i.phase,'hop',i.hop,'targetUrl',i.target_url,'reservedBodyBytes',i.reserved_body_bytes,'outcome',c.outcome,'responseSha256',c.receipt_sha256,'selectedPinHex',c.selected_pin_hex,'status',c.http_status,'completeBody',c.complete_body,'tlsVerified',c.tls_verified,'bodyBytes',c.body_bytes,'redirectTarget',c.redirect_target,'redirectSha256',c.redirect_sha256,'observedEpoch',extract(epoch FROM c.observed_at)) ORDER BY i.hop,i.phase DESC),'[]'::jsonb) INTO metadata FROM s2_live_v2_intent i JOIN s2_live_v2_completion c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=NEW.workspace_id AND i.walk_id=w.id;
 NEW.normalized_payload=jsonb_build_object('revision','acquired-audit-v1','runId',NEW.run_id,'walkId',w.id,'rootUrl',w.root_url,'end',NEW.end_reason,'observedEpoch',extract(epoch FROM NEW.observed_at),'intents',metadata);bytes=convert_to(NEW.normalized_payload::text,'UTF8');NEW.artifact_bytes=octet_length(bytes);NEW.artifact_sha256=encode(sha256(bytes),'hex');NEW.recorded_at=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v2_walk_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v2_walk_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2e artifact quota'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s2e_walk_evidence_insert BEFORE INSERT ON s2_live_v2_walk_evidence FOR EACH ROW EXECUTE FUNCTION s2e_walk_evidence_guard();
CREATE FUNCTION s2e_link_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_v2_walk_evidence%ROWTYPE;BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT * INTO e FROM s2_live_v2_walk_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.evidence_id);
 IF NOT FOUND OR j.status<>'RUNNING' OR NOT EXISTS(SELECT 1 FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) policy WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND policy->>'ruleId'=j.rule_id AND policy->'targetUrls' ? e.root_url) THEN RAISE EXCEPTION 'S2e result evidence scope mismatch'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s2e_link_insert BEFORE INSERT ON s2_live_v2_rule_evidence FOR EACH ROW EXECUTE FUNCTION s2e_link_guard();

CREATE OR REPLACE FUNCTION s2d_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_evidence%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE v2 boolean;DECLARE policy jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) FOR UPDATE;
 IF NOT FOUND OR j.attempt<>NEW.attempt THEN RAISE EXCEPTION 'S2d result attempt mismatch'; END IF;
 SELECT quota_revision='live-http-audit-v2' INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v2 THEN
   NEW.result_revision='acquired-audit-v1';IF NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2e legacy evidence forbidden'; END IF;
   SELECT value INTO policy FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND value->>'ruleId'=j.rule_id;
   IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason IS DISTINCT FROM j.reason THEN RAISE EXCEPTION 'S2e unsupported result mismatch'; END IF;
   ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2e cancel unauthorized'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e consent stale invalid'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e lease stale invalid'; END IF;
   ELSE
     PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
     IF NEW.status<>'COMPLETED' OR j.evaluator_revision<>'acquired-audit-v1' THEN RAISE EXCEPTION 'S2e typed completed result required'; END IF;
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
CREATE FUNCTION s2e_result_evidence_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE cnt int;DECLARE rid text;DECLARE policy jsonb;DECLARE roots jsonb;DECLARE root text;
BEGIN
 IF NEW.result_revision='acquired-audit-v1' THEN
  SELECT count(*) INTO cnt FROM s2_live_v2_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id;
  IF (NEW.verdict IN ('PASS','FAIL','PARTIAL') AND cnt=0) OR (NEW.verdict='NOT_APPLICABLE' AND cnt<>0) THEN RAISE EXCEPTION 'S2e informative result evidence required'; END IF;
  IF NEW.verdict='PASS' THEN
   SELECT j.rule_id,pr->'policy' INTO rid,policy FROM s2_live_job j JOIN s2_live_run r ON (r.workspace_id,r.project_id,r.id)=(j.workspace_id,j.project_id,j.run_id) JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(r.workspace_id,r.project_id,r.preview_id) CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) pr WHERE (j.workspace_id,j.id)=(NEW.workspace_id,NEW.job_id) AND pr->>'ruleId'=j.rule_id;
   IF rid='M-08' THEN roots=jsonb_build_array(policy->>'missingUrl');
   ELSIF rid='M-01' THEN roots=jsonb_build_array(policy->>'canonicalUrl')||(policy->'mirrorUrls');
   ELSIF rid='M-04' THEN SELECT jsonb_agg(x->>'from') INTO roots FROM jsonb_array_elements(policy->'pairs') x;
   ELSE RAISE EXCEPTION 'S2e unsupported PASS rule'; END IF;
   IF roots IS NULL OR jsonb_typeof(roots)<>'array' OR jsonb_array_length(roots)=0 OR roots @> '[null]'::jsonb THEN RAISE EXCEPTION 'S2e PASS requires explicit roots'; END IF;
   FOR root IN SELECT jsonb_array_elements_text(roots) LOOP
    IF NOT EXISTS(SELECT 1 FROM s2_live_v2_rule_evidence l JOIN s2_live_v2_walk_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.id)=(l.workspace_id,l.project_id,l.run_id,l.evidence_id)
      CROSS JOIN LATERAL (SELECT c.http_status,c.complete_body,c.outcome FROM s2_live_v2_intent i JOIN s2_live_v2_completion c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=e.workspace_id AND i.walk_id=e.walk_id AND i.phase='DIAL' ORDER BY i.hop DESC LIMIT 1) last
      WHERE l.workspace_id=NEW.workspace_id AND l.job_id=NEW.job_id AND e.root_url=root AND e.end_reason='COMPLETE' AND last.outcome='COMPLETE' AND last.complete_body AND (CASE WHEN rid='M-08' THEN last.http_status IN (404,410) ELSE last.http_status=200 END)) THEN RAISE EXCEPTION 'S2e PASS missing complete observed required root'; END IF;
   END LOOP;
  END IF;
 END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s2e_result_evidence_commit AFTER INSERT ON s2_live_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2e_result_evidence_commit();

CREATE OR REPLACE FUNCTION s2d_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE dns s2_live_intent%ROWTYPE;
BEGIN
 j:=s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id;
 IF NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND quota_revision='live-http-pilot-v1') THEN RAISE EXCEPTION 'S2e V2 cannot reserve or persist V1 evidence'; END IF;
 IF j.rule_id<>'M-08' OR j.target_url IS DISTINCT FROM NEW.target_url OR rr.consent_id<>NEW.consent_id THEN RAISE EXCEPTION 'S2d intent scope mismatch'; END IF;
 IF NEW.phase='DIAL' THEN
   SELECT * INTO dns FROM s2_live_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dns_intent_id);
   IF NOT FOUND OR dns.phase<>'DNS' OR (dns.job_id,dns.attempt,dns.target_url) IS DISTINCT FROM (NEW.job_id,NEW.attempt,NEW.target_url) OR NOT EXISTS(SELECT 1 FROM s2_live_intent_completion c WHERE c.workspace_id=NEW.workspace_id AND c.intent_id=dns.id AND c.outcome='COMPLETE' AND c.actual_dns_questions=2) THEN RAISE EXCEPTION 'S2d completed DNS required'; END IF;
 END IF;
 NEW.payload_sha256=encode(sha256(convert_to(jsonb_build_object('runId',NEW.run_id,'jobId',NEW.job_id,'attempt',NEW.attempt,'consentId',NEW.consent_id,'phase',NEW.phase,'url',NEW.target_url,'operationKey',NEW.operation_key,'dnsIntentId',NEW.dns_intent_id,'body',NEW.reserved_body_bytes)::text,'UTF8')),'hex');NEW.issued_at=clock_timestamp();RETURN NEW;
END; $$;

CREATE OR REPLACE FUNCTION s2d_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE i s2_live_intent%ROWTYPE;DECLARE c s2_live_intent_completion%ROWTYPE;DECLARE b s2_live_artifact%ROWTYPE;
BEGIN
 j:=s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id;
 IF NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND quota_revision='live-http-pilot-v1') THEN RAISE EXCEPTION 'S2e V2 cannot reserve or persist V1 evidence'; END IF;
 SELECT * INTO i FROM s2_live_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR (i.job_id,i.attempt,i.target_url) IS DISTINCT FROM (NEW.job_id,NEW.attempt,NEW.target_url) OR j.target_url<>NEW.target_url OR rr.scope_sha256<>NEW.scope_sha256 THEN RAISE EXCEPTION 'S2d evidence binding mismatch'; END IF;
 SELECT * INTO c FROM s2_live_intent_completion WHERE workspace_id=NEW.workspace_id AND intent_id=i.id;
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.receipt_sha256<>NEW.raw_response_sha256 OR c.actual_body_bytes<>NEW.body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>c.completed_at OR NEW.observed_at>clock_timestamp() THEN RAISE EXCEPTION 'S2d evidence receipt mismatch'; END IF;
 IF NEW.target_url LIKE 'https://%' AND NOT NEW.tls_verified THEN RAISE EXCEPTION 'S2d HTTPS evidence requires verified TLS'; END IF;
 SELECT * INTO b FROM s2_live_artifact WHERE (workspace_id,project_id,sha256)=(NEW.workspace_id,NEW.project_id,NEW.artifact_sha256);
 IF NOT FOUND OR b.artifact_bytes IS DISTINCT FROM s2d_live_artifact_bytes(NEW.http_status,NEW.complete_body,NEW.tls_verified,NEW.body_bytes,NEW.raw_response_sha256) THEN RAISE EXCEPTION 'S2d normalized artifact mismatch'; END IF;
 NEW.args_sha256=i.payload_sha256;NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
