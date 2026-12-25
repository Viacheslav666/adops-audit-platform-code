-- S2d control plane. Existing V008 fixture rows cannot be promoted. Real adapters
-- remain configuration gated; DB provenance and current consent are not dispatch alone.
ALTER TABLE s2_txt_verification_attempt DROP CONSTRAINT s2_txt_verification_attempt_source_check1;
ALTER TABLE s2_txt_verification_attempt ADD COLUMN reserved_resolver_id varchar(64), ADD COLUMN reserved_resolver_revision varchar(64),
 ADD CONSTRAINT s2d_attempt_descriptor CHECK((source='FIXTURE_ONLY' AND reserved_resolver_id IS NULL AND reserved_resolver_revision IS NULL) OR
 (source='CONTROLLED_DNS_TXT' AND reserved_resolver_id ~ '^[A-Za-z0-9._:-]{1,64}$' AND reserved_resolver_revision ~ '^[A-Za-z0-9._:-]{1,64}$' AND reserved_resolver_id IS NOT NULL AND reserved_resolver_revision IS NOT NULL));
ALTER TABLE s2_txt_verification_result DROP CONSTRAINT s2_txt_verification_result_decision_check1,
 DROP CONSTRAINT s2_txt_verification_result_receipt_source_check,
 ADD CONSTRAINT s2d_receipt_source CHECK(receipt_source IN ('FIXTURE_ONLY','CONTROLLED_DNS_TXT')),
 ADD CONSTRAINT s2d_receipt_matched_source CHECK((decision<>'MATCHED_FIXTURE' OR receipt_source='FIXTURE_ONLY') AND
 (decision<>'MATCHED_CONTROLLED' OR (receipt_source='CONTROLLED_DNS_TXT' AND rcode=0 AND complete AND NOT truncated AND NOT alias_encountered)));
ALTER TABLE s2_controlled_txt_proof ADD COLUMN resolver_id varchar(64) NOT NULL, ADD COLUMN resolver_revision varchar(64) NOT NULL,
 ADD COLUMN trace_id varchar(128) NOT NULL, ADD COLUMN receipt_sha256 varchar(64) NOT NULL CHECK(receipt_sha256 ~ '^[0-9a-f]{64}$'),
 ADD COLUMN observed_at timestamptz NOT NULL, ADD COLUMN valid_until timestamptz NOT NULL,
 ADD CONSTRAINT s2d_proof_validity CHECK(isfinite(observed_at) AND isfinite(valid_until) AND observed_at<valid_until AND valid_until<=observed_at+interval '30 minutes');
CREATE INDEX s2d_proof_latest ON s2_controlled_txt_proof(workspace_id,project_id,claim_id,observed_at DESC,attempt_id);
CREATE FUNCTION s2d_controlled_gate() RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.controlled_dns_enabled',true) IS DISTINCT FROM 'on' THEN RAISE EXCEPTION 'S2d controlled DNS gate required'; END IF;
END; $$;
CREATE OR REPLACE FUNCTION s2c_attempt_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 IF NEW.source='CONTROLLED_DNS_TXT' THEN
   PERFORM s2d_controlled_gate();
   PERFORM 1 FROM s1_workspace WHERE workspace_id=NEW.workspace_id FOR UPDATE;
   IF NOT FOUND THEN RAISE EXCEPTION 'S2d workspace not found'; END IF;
   IF (SELECT count(*) FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND source='CONTROLLED_DNS_TXT' AND requested_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S2d workspace verification rate limit'; END IF;
 END IF;
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.requested_by,true);
 c:=s2c_active_claim(NEW.workspace_id,NEW.project_id,NEW.claim_id);
 IF NEW.question IS DISTINCT FROM '_adops-verify.'||c.host||'.' OR NEW.challenge_sha256 IS DISTINCT FROM c.challenge_hash THEN RAISE EXCEPTION 'S2c claim binding mismatch'; END IF;
 IF (SELECT count(*) FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id)>=1000 THEN RAISE EXCEPTION 'S2c attempt limit'; END IF;
 IF EXISTS(SELECT 1 FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id AND requested_at>clock_timestamp()-interval '60 seconds') OR
 (SELECT count(*) FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND requested_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S2c attempt rate limit'; END IF;
 NEW.requested_at=clock_timestamp();NEW.deadline_at=least(c.expires_at,NEW.requested_at+interval '30 seconds');RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2c_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE a s2_txt_verification_attempt%ROWTYPE; DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO a FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id AND id=NEW.attempt_id;
 IF NOT FOUND OR NEW.receipt_source IS DISTINCT FROM a.source THEN RAISE EXCEPTION 'S2c result attempt/source mismatch'; END IF;
 IF a.source='CONTROLLED_DNS_TXT' THEN
   PERFORM s2d_controlled_gate();
   IF NEW.resolver_id IS NOT NULL AND ROW(NEW.resolver_id,NEW.resolver_revision) IS DISTINCT FROM ROW(a.reserved_resolver_id,a.reserved_resolver_revision) THEN RAISE EXCEPTION 'S2d resolver binding mismatch'; END IF;
 END IF;
 SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND id=NEW.claim_id FOR UPDATE;
 IF EXISTS(SELECT 1 FROM s2_domain_revocation WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id) THEN
   IF NEW.decision<>'REVOKED' OR NEW.observed_at IS NOT NULL THEN RAISE EXCEPTION 'S2c result revoked'; END IF;
 ELSIF clock_timestamp()>=least(a.deadline_at,c.expires_at) THEN
   IF NEW.decision<>'STALE' OR NEW.observed_at IS NOT NULL THEN RAISE EXCEPTION 'S2c result stale'; END IF;
 ELSIF NEW.observed_at IS NOT NULL AND (NEW.observed_at<a.requested_at OR NEW.observed_at>a.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S2c result stale observation'; END IF;
 NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2c_controlled_disabled() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s2_txt_verification_result%ROWTYPE; DECLARE c s2_domain_claim%ROWTYPE; DECLARE a s2_txt_verification_attempt%ROWTYPE;
BEGIN
 PERFORM s2d_controlled_gate();PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 c:=s2c_active_claim(NEW.workspace_id,NEW.project_id,NEW.claim_id);
 SELECT * INTO r FROM s2_txt_verification_result WHERE (workspace_id,project_id,claim_id,attempt_id)=(NEW.workspace_id,NEW.project_id,NEW.claim_id,NEW.attempt_id);
 IF NOT FOUND OR r.decision<>'MATCHED_CONTROLLED' OR r.receipt_source<>'CONTROLLED_DNS_TXT' OR r.observed_at IS NULL OR r.observed_at>clock_timestamp() OR r.observed_at<clock_timestamp()-interval '5 minutes' THEN RAISE EXCEPTION 'S2d trusted controlled match required'; END IF;
 SELECT * INTO a FROM s2_txt_verification_attempt WHERE (workspace_id,project_id,claim_id,id)=(NEW.workspace_id,NEW.project_id,NEW.claim_id,NEW.attempt_id);
 IF NOT FOUND OR a.source<>'CONTROLLED_DNS_TXT' OR a.deadline_at<=clock_timestamp() THEN RAISE EXCEPTION 'S2d controlled attempt stale'; END IF;
 NEW.resolver_id=r.resolver_id;NEW.resolver_revision=r.resolver_revision;NEW.trace_id=r.trace_id;NEW.receipt_sha256=r.response_sha256;NEW.observed_at=r.observed_at;
 NEW.valid_until=least(c.expires_at,r.observed_at+interval '30 minutes');NEW.created_at=clock_timestamp();RETURN NEW;
END; $$;
-- Matched controlled receipt and proof must be committed atomically.
CREATE FUNCTION s2d_match_has_proof() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NEW.decision='MATCHED_CONTROLLED' AND NOT EXISTS(SELECT 1 FROM s2_controlled_txt_proof WHERE (workspace_id,project_id,claim_id,attempt_id)=(NEW.workspace_id,NEW.project_id,NEW.claim_id,NEW.attempt_id)) THEN RAISE EXCEPTION 'S2d match requires atomic proof'; END IF; RETURN NULL;
END; $$;
CREATE CONSTRAINT TRIGGER s2d_match_proof_commit AFTER INSERT ON s2_txt_verification_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2d_match_has_proof();

CREATE TABLE s2_live_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,draft_id uuid NOT NULL,draft_sha256 varchar(64) NOT NULL,
 scope_version_id uuid NOT NULL,scope_sha256 varchar(64) NOT NULL,config_id uuid NOT NULL,catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 proof_bindings jsonb NOT NULL CHECK(jsonb_typeof(proof_bindings)='array' AND jsonb_array_length(proof_bindings) BETWEEN 1 AND 100),
 rule_policy jsonb NOT NULL CHECK(jsonb_typeof(rule_policy)='array' AND jsonb_array_length(rule_policy) BETWEEN 1 AND 184),
 missing_url varchar(4096) NOT NULL,expected_missing boolean NOT NULL CHECK(expected_missing),
 quota_revision varchar(32) NOT NULL DEFAULT 'live-http-pilot-v1' CHECK(quota_revision='live-http-pilot-v1'),
 preview_sha256 varchar(64) NOT NULL CHECK(preview_sha256 ~ '^[0-9a-f]{64}$'),owner text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,draft_id) REFERENCES s2_future_audit_draft(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,owner) REFERENCES s1_member(workspace_id,principal),
 CHECK(isfinite(created_at) AND isfinite(expires_at) AND expires_at>created_at AND expires_at<=created_at+interval '5 minutes')
);
CREATE TABLE s2_live_consent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,preview_sha256 varchar(64) NOT NULL,
 approved_by text NOT NULL,approved_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 consent_sha256 varchar(64) NOT NULL CHECK(consent_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id), UNIQUE(workspace_id,project_id,preview_id),
 FOREIGN KEY(workspace_id,project_id,preview_id) REFERENCES s2_live_preview(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,approved_by) REFERENCES s1_member(workspace_id,principal),
 CHECK(isfinite(approved_at) AND isfinite(expires_at) AND expires_at>approved_at AND expires_at<=approved_at+interval '30 minutes')
);
CREATE TABLE s2_live_consent_revocation (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,consent_id uuid NOT NULL,revoked_by text NOT NULL,revoked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,consent_id),FOREIGN KEY(workspace_id,project_id,consent_id) REFERENCES s2_live_consent(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,revoked_by) REFERENCES s1_member(workspace_id,principal)
);
DO $$ DECLARE t text; BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_preview','s2_live_consent','s2_live_consent_revocation'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2d_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2d_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END; $$;
CREATE FUNCTION s2d_current_draft(w uuid,p uuid,did uuid) RETURNS s2_future_audit_draft LANGUAGE plpgsql AS $$
DECLARE d s2_future_audit_draft%ROWTYPE;DECLARE s s2_scope_version%ROWTYPE;
BEGIN
 SELECT * INTO d FROM s2_future_audit_draft WHERE (workspace_id,project_id,id)=(w,p,did);
 IF NOT FOUND OR d.expires_at<=clock_timestamp() OR EXISTS(SELECT 1 FROM s2_future_audit_revocation WHERE (workspace_id,project_id,draft_id)=(w,p,did)) THEN RAISE EXCEPTION 'S2d draft stale or revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(w,p,d.config_id)) THEN RAISE EXCEPTION 'S2d config stale'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id)=(w,p) ORDER BY version DESC LIMIT 1;
 IF NOT FOUND OR (s.id,s.scope_sha256) IS DISTINCT FROM (d.scope_version_id,d.scope_sha256) THEN RAISE EXCEPTION 'S2d scope stale'; END IF;
 RETURN d;
END; $$;
CREATE FUNCTION s2d_current_proofs(w uuid,p uuid,sid uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE sid_claim uuid;DECLARE s s2_scope_version%ROWTYPE;DECLARE pr s2_controlled_txt_proof%ROWTYPE;DECLARE bindings jsonb:='[]';
BEGIN
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(w,p,sid);
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d scope missing'; END IF;
 FOR sid_claim IN SELECT DISTINCT (t->>'claimId')::uuid FROM jsonb_array_elements(s.targets) t ORDER BY 1 LOOP
   PERFORM s2c_active_claim(w,p,sid_claim);
   SELECT * INTO pr FROM s2_controlled_txt_proof WHERE (workspace_id,project_id,claim_id)=(w,p,sid_claim) AND valid_until>clock_timestamp() AND observed_at<=clock_timestamp() ORDER BY observed_at DESC,attempt_id LIMIT 1;
   IF NOT FOUND THEN RAISE EXCEPTION 'S2d controlled ownership required'; END IF;
   bindings=bindings||jsonb_build_array(jsonb_build_object('claimId',sid_claim::text,'attemptId',pr.attempt_id::text,'validUntil',extract(epoch FROM pr.valid_until),'receiptSha256',pr.receipt_sha256));
 END LOOP;
 RETURN bindings;
END; $$;
CREATE FUNCTION s2d_pilot_policy(rules jsonb,url text) RETURNS jsonb IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT jsonb_agg(CASE WHEN r='M-08' THEN jsonb_build_object('ruleId',r,'targetUrls',jsonb_build_array(url),'evaluatorRevision','http-live-m08-v1','requiredSources',jsonb_build_array('HTTP'),'expectedMissing',true)
 ELSE jsonb_build_object('ruleId',r,'targetUrls','[]'::jsonb,'evaluatorRevision','UNIMPLEMENTED','requiredSources','[]'::jsonb,'expectedMissing',false) END ORDER BY r COLLATE "C") FROM jsonb_array_elements_text(rules) r;
$$;
CREATE FUNCTION s2d_preview_digest(v s2_live_preview) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',v.workspace_id::text,'projectId',v.project_id::text,'previewId',v.id::text,'draftId',v.draft_id::text,'draftSha256',v.draft_sha256,'scopeVersionId',v.scope_version_id::text,'scopeSha256',v.scope_sha256,'configId',v.config_id::text,'catalogVersion',v.catalog_version,'proofBindings',v.proof_bindings,'rulePolicy',v.rule_policy,'owner',v.owner,'createdEpoch',extract(epoch FROM v.created_at),'expiryEpoch',extract(epoch FROM v.expires_at),'quotaRevision',v.quota_revision,'maxHttp',32,'maxDnsWire',64,'maxBodyBytes',4194304,'maxExchangeBytes',1048576,'maxHeaderBytes',32768,'maxRedirects',3,'maxConcurrency',1,'runMs',120000,'walkMs',30000,'expectedHttp',1,'expectedDnsWire',2,'followRedirects',false,'costMinor',0,'currency','USD','mode','LIVE_HTTP_ONLY')::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s2d_proof_expiry(bindings jsonb) RETURNS timestamptz IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT min(to_timestamp((t->>'validUntil')::double precision)) FROM jsonb_array_elements(bindings) t; $$;
CREATE FUNCTION s2d_preview_current(w uuid,p uuid,vid uuid) RETURNS s2_live_preview LANGUAGE plpgsql AS $$
DECLARE v s2_live_preview%ROWTYPE;DECLARE d s2_future_audit_draft%ROWTYPE;
BEGIN
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(w,p,vid);
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d preview missing'; END IF;
 d:=s2d_current_draft(w,p,v.draft_id);
 IF (v.draft_sha256,v.scope_version_id,v.scope_sha256,v.config_id,v.catalog_version) IS DISTINCT FROM (d.draft_sha256,d.scope_version_id,d.scope_sha256,d.config_id,d.catalog_version) OR
 v.proof_bindings IS DISTINCT FROM s2d_current_proofs(w,p,v.scope_version_id) OR v.preview_sha256 IS DISTINCT FROM s2d_preview_digest(v) THEN RAISE EXCEPTION 'S2d preview binding stale'; END IF;
 RETURN v;
END; $$;
CREATE FUNCTION s2d_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d s2_future_audit_draft%ROWTYPE;DECLARE s s2_scope_version%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner,true);
 d:=s2d_current_draft(NEW.workspace_id,NEW.project_id,NEW.draft_id);
 IF (SELECT count(*) FROM s2_live_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S2d preview limit'; END IF;
 IF NOT d.selected_rule_ids ? 'M-08' OR NOT NEW.expected_missing THEN RAISE EXCEPTION 'S2d M-08 explicit missing assertion required'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,d.scope_version_id);
 IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=NEW.missing_url) THEN RAISE EXCEPTION 'S2d target outside exact scope'; END IF;
 NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;
 NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.rule_policy=s2d_pilot_policy(d.selected_rule_ids,NEW.missing_url);
 NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
END; $$;
CREATE TRIGGER s2d_preview_insert BEFORE INSERT ON s2_live_preview FOR EACH ROW EXECUTE FUNCTION s2d_preview_guard();
CREATE FUNCTION s2d_consent_digest(c s2_live_consent) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',c.workspace_id::text,'projectId',c.project_id::text,'consentId',c.id::text,'previewId',c.preview_id::text,'previewSha256',c.preview_sha256,'approvedBy',c.approved_by,'approvedEpoch',extract(epoch FROM c.approved_at),'expiryEpoch',extract(epoch FROM c.expires_at),'singleRun',true,'mode','LIVE_HTTP_ONLY')::text,'UTF8')),'hex'); $$;
CREATE FUNCTION s2d_consent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE v s2_live_preview%ROWTYPE;DECLARE d s2_future_audit_draft%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.approved_by,true);v:=s2d_preview_current(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 IF v.expires_at<=clock_timestamp() OR v.preview_sha256 IS DISTINCT FROM NEW.preview_sha256 OR v.owner<>NEW.approved_by THEN RAISE EXCEPTION 'S2d preview stale/hash/owner mismatch'; END IF;
 d:=s2d_current_draft(NEW.workspace_id,NEW.project_id,v.draft_id);NEW.approved_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(v.proof_bindings),NEW.approved_at+interval '30 minutes');NEW.consent_sha256=s2d_consent_digest(NEW);RETURN NEW;
END; $$;
CREATE TRIGGER s2d_consent_insert BEFORE INSERT ON s2_live_consent FOR EACH ROW EXECUTE FUNCTION s2d_consent_guard();
CREATE FUNCTION s2d_consent_revoke_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.revoked_by,true);NEW.revoked_at=clock_timestamp();RETURN NEW; END; $$;
CREATE TRIGGER s2d_consent_revoke_insert BEFORE INSERT ON s2_live_consent_revocation FOR EACH ROW EXECUTE FUNCTION s2d_consent_revoke_guard();
CREATE FUNCTION s2d_current_consent(w uuid,p uuid,cid uuid) RETURNS s2_live_consent LANGUAGE plpgsql AS $$
DECLARE c s2_live_consent%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;
BEGIN
 SELECT * INTO c FROM s2_live_consent WHERE (workspace_id,project_id,id)=(w,p,cid);
 IF NOT FOUND OR c.expires_at<=clock_timestamp() OR EXISTS(SELECT 1 FROM s2_live_consent_revocation WHERE (workspace_id,project_id,consent_id)=(w,p,cid)) THEN RAISE EXCEPTION 'S2d consent stale or revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=w AND principal=c.approved_by AND role='OWNER') THEN RAISE EXCEPTION 'S2d consent owner no longer authorized'; END IF;
 v:=s2d_preview_current(w,p,c.preview_id);
 IF c.preview_sha256 IS DISTINCT FROM v.preview_sha256 OR c.consent_sha256 IS DISTINCT FROM s2d_consent_digest(c) THEN RAISE EXCEPTION 'S2d consent hash mismatch'; END IF;
 RETURN c;
END; $$;
