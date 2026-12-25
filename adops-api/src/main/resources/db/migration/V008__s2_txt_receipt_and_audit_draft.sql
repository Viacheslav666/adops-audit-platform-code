-- S2c PREPARATION_ONLY. No actual DNS, proof activation, grant or dispatch.
CREATE TABLE s2_txt_verification_attempt (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, claim_id uuid NOT NULL, id uuid NOT NULL,
 requested_by text NOT NULL,
 source varchar(20) NOT NULL CHECK(source IN ('FIXTURE_ONLY','CONTROLLED_DNS_TXT')),
 intent_key varchar(128) NOT NULL CHECK(intent_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 question varchar(254) NOT NULL, challenge_sha256 varchar(64) NOT NULL CHECK(challenge_sha256 ~ '^[0-9a-f]{64}$'),
 requested_at timestamptz NOT NULL DEFAULT clock_timestamp(), deadline_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,project_id,claim_id,id), UNIQUE(workspace_id,project_id,claim_id,intent_key),
 FOREIGN KEY(workspace_id,project_id,claim_id) REFERENCES s2_domain_claim(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,requested_by) REFERENCES s1_member(workspace_id,principal),
 CHECK(isfinite(requested_at) AND isfinite(deadline_at) AND deadline_at>requested_at),
 CHECK(source='FIXTURE_ONLY') -- controlled DNS explicitly unavailable in V008
);
CREATE INDEX s2_txt_attempt_rate ON s2_txt_verification_attempt(workspace_id,project_id,requested_at);
CREATE TABLE s2_txt_verification_result (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, claim_id uuid NOT NULL, attempt_id uuid NOT NULL,
 decision varchar(20) NOT NULL CHECK(decision IN ('MATCHED_FIXTURE','MATCHED_CONTROLLED','NO_MATCH','AMBIGUOUS','INCOMPLETE','NXDOMAIN','TRANSIENT','STALE','REVOKED','INVALID_RECEIPT')),
 receipt_source varchar(20) NOT NULL CHECK(receipt_source='FIXTURE_ONLY'),
 resolver_id varchar(64) CHECK(resolver_id ~ '^[A-Za-z0-9._:-]{1,64}$'),
 resolver_revision varchar(64) CHECK(resolver_revision ~ '^[A-Za-z0-9._:-]{1,64}$'),
 trace_id varchar(128) CHECK(trace_id ~ '^[A-Za-z0-9._:-]{1,128}$'),
 observed_at timestamptz CHECK(isfinite(observed_at)), rcode int CHECK(rcode BETWEEN 0 AND 65535),
 complete boolean, truncated boolean, alias_encountered boolean,
 response_sha256 varchar(64) CHECK(response_sha256 ~ '^[0-9a-f]{64}$'),
 response_bytes int CHECK(response_bytes BETWEEN 0 AND 65536),
 recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 policy_revision varchar(32) NOT NULL DEFAULT 'txt-ownership-v1' CHECK(policy_revision='txt-ownership-v1'),
 PRIMARY KEY(workspace_id,project_id,claim_id,attempt_id),
 FOREIGN KEY(workspace_id,project_id,claim_id,attempt_id) REFERENCES s2_txt_verification_attempt(workspace_id,project_id,claim_id,id),
 CHECK(decision<>'MATCHED_CONTROLLED'),
 CHECK((resolver_id IS NOT NULL AND resolver_revision IS NOT NULL AND trace_id IS NOT NULL AND observed_at IS NOT NULL AND rcode IS NOT NULL AND complete IS NOT NULL AND truncated IS NOT NULL AND alias_encountered IS NOT NULL AND response_sha256 IS NOT NULL AND response_bytes IS NOT NULL) OR
   (decision IN ('TRANSIENT','INVALID_RECEIPT','STALE','REVOKED') AND resolver_id IS NULL AND resolver_revision IS NULL AND trace_id IS NULL AND observed_at IS NULL AND rcode IS NULL AND complete IS NULL AND truncated IS NULL AND alias_encountered IS NULL AND response_sha256 IS NULL AND response_bytes IS NULL)),
 CHECK(decision<>'MATCHED_FIXTURE' OR (rcode=0 AND complete AND NOT truncated AND NOT alias_encountered))
);
-- Future controlled proofs are structurally separate. In V008 no receipt source can
-- authorize one, and insertion is unconditionally denied by trigger below.
CREATE TABLE s2_controlled_txt_proof (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, claim_id uuid NOT NULL, attempt_id uuid NOT NULL,
 source varchar(20) NOT NULL CHECK(source='CONTROLLED_DNS_TXT'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,claim_id,attempt_id),
 FOREIGN KEY(workspace_id,project_id,claim_id,attempt_id) REFERENCES s2_txt_verification_result(workspace_id,project_id,claim_id,attempt_id)
);
CREATE TABLE s2_future_audit_draft (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, id uuid NOT NULL,
 version int NOT NULL CHECK(version BETWEEN 1 AND 1000),
 scope_version_id uuid NOT NULL, scope_sha256 varchar(64) NOT NULL CHECK(scope_sha256 ~ '^[0-9a-f]{64}$'),
 config_id uuid NOT NULL, catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(), expires_at timestamptz NOT NULL,
 mode varchar(20) NOT NULL DEFAULT 'PREPARATION_ONLY' CHECK(mode='PREPARATION_ONLY'),
 selected_rule_ids jsonb NOT NULL CHECK(jsonb_typeof(selected_rule_ids)='array' AND jsonb_array_length(selected_rule_ids) BETWEEN 1 AND 184),
 policy_revision varchar(32) NOT NULL DEFAULT 'future-audit-draft-v1' CHECK(policy_revision='future-audit-draft-v1'),
 draft_sha256 varchar(64) NOT NULL CHECK(draft_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id), UNIQUE(workspace_id,project_id,version),
 FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK(isfinite(created_at) AND expires_at=created_at+interval '24 hours')
);
CREATE TABLE s2_future_audit_revocation (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, draft_id uuid NOT NULL,
 revoked_by text NOT NULL, revoked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,draft_id),
 FOREIGN KEY(workspace_id,project_id,draft_id) REFERENCES s2_future_audit_draft(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,revoked_by) REFERENCES s1_member(workspace_id,principal)
);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s2_txt_verification_attempt','s2_txt_verification_result','s2_controlled_txt_proof','s2_future_audit_draft','s2_future_audit_revocation'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2c_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2c_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END;
$$;
CREATE FUNCTION s2c_active_claim(w uuid,p uuid,cid uuid) RETURNS s2_domain_claim LANGUAGE plpgsql AS $$
DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=w AND project_id=p AND id=cid FOR UPDATE;
 IF NOT FOUND OR c.expires_at<=clock_timestamp() OR EXISTS(SELECT 1 FROM s2_domain_revocation WHERE workspace_id=w AND project_id=p AND claim_id=cid) THEN
   RAISE EXCEPTION 'S2c inactive claim';
 END IF;
 RETURN c;
END;
$$;
CREATE FUNCTION s2c_attempt_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.requested_by,true);
 c:=s2c_active_claim(NEW.workspace_id,NEW.project_id,NEW.claim_id);
 IF NEW.source<>'FIXTURE_ONLY' THEN RAISE EXCEPTION 'S2c controlled DNS disabled'; END IF;
 IF NEW.question IS DISTINCT FROM '_adops-verify.'||c.host||'.' OR NEW.challenge_sha256 IS DISTINCT FROM c.challenge_hash THEN
   RAISE EXCEPTION 'S2c claim binding mismatch'; END IF;
 IF (SELECT count(*) FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id)>=1000 THEN RAISE EXCEPTION 'S2c attempt limit'; END IF;
 IF EXISTS(SELECT 1 FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id AND requested_at>clock_timestamp()-interval '60 seconds') OR
   (SELECT count(*) FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND requested_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S2c attempt rate limit'; END IF;
 NEW.requested_at=clock_timestamp();NEW.deadline_at=least(c.expires_at,NEW.requested_at+interval '30 seconds');
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2c_attempt_insert BEFORE INSERT ON s2_txt_verification_attempt FOR EACH ROW EXECUTE FUNCTION s2c_attempt_guard();
CREATE FUNCTION s2c_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE a s2_txt_verification_attempt%ROWTYPE; DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO a FROM s2_txt_verification_attempt WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id AND id=NEW.attempt_id;
 IF NOT FOUND OR NEW.receipt_source IS DISTINCT FROM a.source OR NEW.receipt_source<>'FIXTURE_ONLY' THEN RAISE EXCEPTION 'S2c result attempt/source mismatch'; END IF;
 SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND id=NEW.claim_id FOR UPDATE;
 IF EXISTS(SELECT 1 FROM s2_domain_revocation WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id) THEN
   IF NEW.decision<>'REVOKED' OR NEW.observed_at IS NOT NULL THEN RAISE EXCEPTION 'S2c result revoked'; END IF;
 ELSIF clock_timestamp()>=least(a.deadline_at,c.expires_at) THEN
   IF NEW.decision<>'STALE' OR NEW.observed_at IS NOT NULL THEN RAISE EXCEPTION 'S2c result stale'; END IF;
 ELSIF NEW.observed_at IS NOT NULL AND (NEW.observed_at<a.requested_at OR NEW.observed_at>a.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S2c result stale observation'; END IF;
 NEW.recorded_at=clock_timestamp();RETURN NEW;
END;
$$;
CREATE TRIGGER s2c_result_insert BEFORE INSERT ON s2_txt_verification_result FOR EACH ROW EXECUTE FUNCTION s2c_result_guard();
CREATE FUNCTION s2c_controlled_disabled() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'S2c controlled proof disabled'; END; $$;
CREATE TRIGGER s2c_controlled_proof_insert BEFORE INSERT ON s2_controlled_txt_proof FOR EACH ROW EXECUTE FUNCTION s2c_controlled_disabled();
-- Immutable digest binds identities, scope/proof snapshot, config/catalog snapshot,
-- selected exact rules, policies, fixed budgets, owner, version, expiry, no authority.
CREATE FUNCTION s2c_draft_digest(w uuid,p uuid,i uuid,v int,s uuid,sh text,c uuid,cv text,actor text,r jsonb,created timestamptz,expires timestamptz) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',w::text,'projectId',p::text,'id',i::text,'version',v,'scopeVersionId',s::text,'scopeSha256',sh,'configVersionId',c::text,'catalogVersion',cv,'owner',actor,'ruleIds',r,'createdEpoch',extract(epoch FROM created),'expiresEpoch',extract(epoch FROM expires),'mode','PREPARATION_ONLY','policyRevision','future-audit-draft-v1','canonicalPolicyRevision','scope-url-v1','quotaPolicyRevision','s2a-fixed-v1','maxRequests',10,'maxDnsQueries',10,'maxBodyBytes',1048576,'maxHeaderBytes',32768,'maxRedirects',3,'maxConcurrency',1,'totalTimeoutMs',30000,'costMinor',0,'currency','USD','productionEligible',false)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s2c_draft_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE s s2_scope_version%ROWTYPE; DECLARE t jsonb; DECLARE rule jsonb; DECLARE rid text; DECLARE prev text; DECLARE next_version int;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NOT EXISTS(SELECT 1 FROM s1_project WHERE workspace_id=NEW.workspace_id AND id=NEW.project_id AND current_config_id=NEW.config_id) THEN RAISE EXCEPTION 'S2c stale config'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id ORDER BY version DESC LIMIT 1;
 IF NOT FOUND OR s.id<>NEW.scope_version_id OR s.scope_sha256<>NEW.scope_sha256 THEN RAISE EXCEPTION 'S2c stale scope'; END IF;
 FOR t IN SELECT value FROM jsonb_array_elements(s.targets) LOOP
   PERFORM s2c_active_claim(NEW.workspace_id,NEW.project_id,(t->>'claimId')::uuid);
 END LOOP;
 IF NEW.catalog_version<>'2026-12-23-v1' THEN RAISE EXCEPTION 'S2c unsupported catalog'; END IF;
 FOR rule IN SELECT value FROM jsonb_array_elements(NEW.selected_rule_ids) LOOP
   IF jsonb_typeof(rule)<>'string' THEN RAISE EXCEPTION 'S2c rule must be string'; END IF;
   rid:=rule#>>'{}';
   IF (prev IS NOT NULL AND rid COLLATE "C"<=prev COLLATE "C") OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=NEW.catalog_version AND rule_id=rid) THEN RAISE EXCEPTION 'S2c unknown/duplicate/noncanonical rule'; END IF;
   prev:=rid;
 END LOOP;
 SELECT coalesce(max(version),0)+1 INTO next_version FROM s2_future_audit_draft WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id;
 IF NEW.version<>next_version OR next_version>1000 THEN RAISE EXCEPTION 'S2c draft version limit'; END IF;
 NEW.created_at=clock_timestamp();NEW.expires_at=NEW.created_at+interval '24 hours';
 NEW.draft_sha256=s2c_draft_digest(NEW.workspace_id,NEW.project_id,NEW.id,NEW.version,NEW.scope_version_id,NEW.scope_sha256,NEW.config_id,NEW.catalog_version,NEW.created_by,NEW.selected_rule_ids,NEW.created_at,NEW.expires_at);
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2c_draft_insert BEFORE INSERT ON s2_future_audit_draft FOR EACH ROW EXECUTE FUNCTION s2c_draft_guard();
CREATE FUNCTION s2c_draft_revoke_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.revoked_by,true);
 NEW.revoked_at=clock_timestamp();RETURN NEW;
END;
$$;
CREATE TRIGGER s2c_draft_revoke_insert BEFORE INSERT ON s2_future_audit_revocation FOR EACH ROW EXECUTE FUNCTION s2c_draft_revoke_guard();
