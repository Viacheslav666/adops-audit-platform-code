-- S2b fixture-only persistence. No real network admission or credential/artifact API.
CREATE TABLE s2_fixture_blob (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256 ~ '^[0-9a-f]{64}$'),
 artifact_bytes bytea NOT NULL,
 byte_count int NOT NULL CHECK(byte_count BETWEEN 0 AND 1048576),
 source varchar(20) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(source='FIXTURE_ONLY'),
 artifact_type varchar(32) NOT NULL CHECK(artifact_type IN ('JSON','TEXT','HTML','XML','BINARY','X509')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,artifact_sha256),
 FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id),
 CHECK(byte_count=octet_length(artifact_bytes)),
 CHECK(artifact_sha256=encode(sha256(artifact_bytes),'hex'))
);
CREATE TABLE s2_fixture_blob_ref (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 job_id uuid NOT NULL,
 attempt bigint NOT NULL CHECK(attempt>0),
 claim_event varchar(12) NOT NULL DEFAULT 'CLAIMED' CHECK(claim_event='CLAIMED'),
 evidence_id uuid NOT NULL,
 artifact_sha256 varchar(64) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,evidence_id),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s1_run(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,job_id,attempt,claim_event) REFERENCES s1_job_attempt(workspace_id,job_id,attempt,event),
 FOREIGN KEY(workspace_id,evidence_id) REFERENCES s1_evidence(workspace_id,evidence_id),
 FOREIGN KEY(workspace_id,project_id,artifact_sha256) REFERENCES s2_fixture_blob(workspace_id,project_id,artifact_sha256)
);
CREATE INDEX s2_blob_ref_scope ON s2_fixture_blob_ref(workspace_id,project_id,artifact_sha256,evidence_id);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s2_fixture_blob','s2_fixture_blob_ref'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2_artifact_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2_artifact_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END;
$$;

-- Reuse V006 project lock to serialize the 16MiB per-project distinct-blob quota.
CREATE FUNCTION s2_fixture_blob_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_bytes bigint;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT coalesce(sum(byte_count),0) INTO current_bytes FROM s2_fixture_blob
   WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id;
 IF current_bytes+NEW.byte_count>16777216 THEN
   RAISE EXCEPTION 'S2b fixture storage quota exceeded';
 END IF;
 NEW.created_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_blob_guard BEFORE INSERT ON s2_fixture_blob FOR EACH ROW EXECUTE FUNCTION s2_fixture_blob_guard();

-- Shared fence for synthetic writes only, parent→job under project lock.
CREATE FUNCTION s2_lock_fixture_claim(w uuid,p uuid,r uuid,j uuid,a bigint) RETURNS void LANGUAGE plpgsql AS $$
DECLARE runrow s1_run%ROWTYPE;
DECLARE jobrow s1_job%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);
 SELECT * INTO runrow FROM s1_run WHERE workspace_id=w AND project_id=p AND id=r FOR UPDATE;
 IF NOT FOUND OR runrow.execution_mode<>'FIXTURE_ONLY' OR runrow.status<>'RUNNING' THEN
   RAISE EXCEPTION 'S2b requires active fixture run';
 END IF;
 SELECT * INTO jobrow FROM s1_job WHERE workspace_id=w AND project_id=p AND run_id=r AND id=j FOR UPDATE;
 IF NOT FOUND OR jobrow.status<>'RUNNING' OR jobrow.attempt<>a
    OR jobrow.lease_until IS NULL OR jobrow.lease_until<=clock_timestamp()
    OR NOT EXISTS(SELECT 1 FROM s1_job_attempt WHERE workspace_id=w AND job_id=j AND attempt=a AND event='CLAIMED') THEN
   RAISE EXCEPTION 'S2b stale fixture attempt';
 END IF;
END;
$$;
CREATE FUNCTION s2_fixture_ref_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE e s1_evidence%ROWTYPE;
DECLARE b s2_fixture_blob%ROWTYPE;
BEGIN
 PERFORM s2_lock_fixture_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
 SELECT * INTO e FROM s1_evidence WHERE workspace_id=NEW.workspace_id AND evidence_id=NEW.evidence_id;
 IF NOT FOUND OR ROW(e.project_id,e.run_id,e.job_id,e.attempt) IS DISTINCT FROM
    ROW(NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt) OR e.capture_mode<>'FIXTURE_ONLY' THEN
   RAISE EXCEPTION 'S2b artifact ref evidence scope or attempt mismatch';
 END IF;
 SELECT * INTO b FROM s2_fixture_blob WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND artifact_sha256=NEW.artifact_sha256;
 IF NOT FOUND OR ROW(b.artifact_sha256,b.artifact_type,b.byte_count::bigint) IS DISTINCT FROM
    ROW(e.artifact_sha256,e.artifact_type,e.artifact_bytes) THEN
   RAISE EXCEPTION 'S2b artifact ref digest/type/size mismatch';
 END IF;
 NEW.created_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_artifact_ref_guard BEFORE INSERT ON s2_fixture_blob_ref FOR EACH ROW EXECUTE FUNCTION s2_fixture_ref_guard();

-- No orphan byte writes at transaction commit.
CREATE FUNCTION s2_fixture_blob_commit_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s2_fixture_blob_ref WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND artifact_sha256=NEW.artifact_sha256) THEN
   RAISE EXCEPTION 'S2b fixture artifact requires scoped reference in same transaction';
 END IF;
 RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER s2_blob_has_reference AFTER INSERT ON s2_fixture_blob
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2_fixture_blob_commit_guard();

-- Simulation admission is deliberately NOT a network capability. No credential,
-- DNS answer, collected body or socket data is recorded here.
CREATE TABLE s2_sim_session (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 id uuid NOT NULL,
 scope_version_id uuid NOT NULL,
 scope_sha256 varchar(64) NOT NULL CHECK(scope_sha256 ~ '^[0-9a-f]{64}$'),
 opened_job_id uuid NOT NULL,
 opened_attempt bigint NOT NULL CHECK(opened_attempt>0),
 claim_event varchar(12) NOT NULL DEFAULT 'CLAIMED' CHECK(claim_event='CLAIMED'),
 opened_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 simulation_mode varchar(20) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(simulation_mode='FIXTURE_ONLY'),
 PRIMARY KEY(workspace_id,id),
 UNIQUE(workspace_id,run_id),
 UNIQUE(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s1_run(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,opened_job_id,opened_attempt,claim_event) REFERENCES s1_job_attempt(workspace_id,job_id,attempt,event)
);
CREATE TABLE s2_sim_intent (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 session_id uuid NOT NULL,
 job_id uuid NOT NULL,
 attempt bigint NOT NULL CHECK(attempt>0),
 claim_event varchar(12) NOT NULL DEFAULT 'CLAIMED' CHECK(claim_event='CLAIMED'),
 id uuid NOT NULL,
 intent_key varchar(128) NOT NULL CHECK(intent_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 payload_sha256 varchar(64) NOT NULL CHECK(payload_sha256 ~ '^[0-9a-f]{64}$'),
 phase varchar(20) NOT NULL CHECK(phase IN ('SIMULATED_DNS','SIMULATED_DIAL')),
 target_url varchar(4096) NOT NULL,
 walk_id uuid NOT NULL,
 hop_index int NOT NULL CHECK(hop_index BETWEEN 0 AND 3),
 dns_intent_id uuid,
 reserved_body_bytes bigint NOT NULL CHECK(reserved_body_bytes BETWEEN 0 AND 1048576),
 reserved_header_bytes int NOT NULL CHECK(reserved_header_bytes BETWEEN 0 AND 32768),
 issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),
 UNIQUE(workspace_id,session_id,id),
 UNIQUE(workspace_id,session_id,intent_key),
 UNIQUE(workspace_id,session_id,job_id,attempt,walk_id,hop_index,phase),
 UNIQUE(workspace_id,session_id,dns_intent_id),
 FOREIGN KEY(workspace_id,project_id,run_id,session_id) REFERENCES s2_sim_session(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,job_id,attempt,claim_event) REFERENCES s1_job_attempt(workspace_id,job_id,attempt,event),
 FOREIGN KEY(workspace_id,session_id,dns_intent_id) REFERENCES s2_sim_intent(workspace_id,session_id,id),
 CHECK((phase='SIMULATED_DNS' AND dns_intent_id IS NULL AND reserved_body_bytes=0 AND reserved_header_bytes=0)
       OR (phase='SIMULATED_DIAL' AND dns_intent_id IS NOT NULL))
);
CREATE TABLE s2_sim_completion (
 workspace_id uuid NOT NULL,
 session_id uuid NOT NULL,
 intent_id uuid NOT NULL,
 completed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 outcome varchar(24) NOT NULL CHECK(outcome IN ('SIMULATED_COMPLETE','SIMULATED_ABORTED')),
 PRIMARY KEY(workspace_id,intent_id),
 FOREIGN KEY(workspace_id,session_id,intent_id) REFERENCES s2_sim_intent(workspace_id,session_id,id)
);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s2_sim_session','s2_sim_intent','s2_sim_completion'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2_sim_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2_sim_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END;
$$;

-- Caller already holds project lock via s2_lock_fixture_claim. Revalidate exact
-- latest scope/hash and all active pinned synthetic proof references every call.
CREATE FUNCTION s2_require_current_fixture_scope(w uuid,p uuid,scope_id uuid,digest text) RETURNS s2_scope_version LANGUAGE plpgsql AS $$
DECLARE s s2_scope_version%ROWTYPE;
DECLARE c s2_domain_claim%ROWTYPE;
DECLARE target jsonb;
DECLARE current_proof s2_domain_proof%ROWTYPE;
BEGIN
 SELECT * INTO s FROM s2_scope_version WHERE workspace_id=w AND project_id=p AND id=scope_id;
 IF NOT FOUND OR s.scope_sha256 IS DISTINCT FROM digest OR s.canonical_policy_revision<>'scope-url-v1'
     OR s.quota_policy_revision<>'s2a-fixed-v1' OR EXISTS(SELECT 1 FROM s2_scope_version x
        WHERE x.workspace_id=w AND x.project_id=p AND x.version>s.version) THEN
   RAISE EXCEPTION 'S2b SESSION_STALE';
 END IF;
 FOR target IN SELECT value FROM jsonb_array_elements(s.targets) LOOP
   SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=w AND project_id=p AND id=(target->>'claimId')::uuid FOR UPDATE;
   IF NOT FOUND OR c.expires_at<=clock_timestamp() OR c.host<>substring(target->>'url' FROM '^https?://([^/]+)/')
      OR EXISTS(SELECT 1 FROM s2_domain_revocation WHERE workspace_id=w AND project_id=p AND claim_id=c.id) THEN
     RAISE EXCEPTION 'S2b PROOF_STALE';
   END IF;
   SELECT * INTO current_proof FROM s2_domain_proof WHERE workspace_id=w AND project_id=p AND claim_id=c.id
      ORDER BY observed_at DESC,id DESC LIMIT 1;
   IF NOT FOUND OR current_proof.id IS DISTINCT FROM (target->>'proofId')::uuid OR current_proof.source<>'FIXTURE_ONLY'
       OR current_proof.observed_at>clock_timestamp() OR current_proof.valid_until<=clock_timestamp()
       OR current_proof.valid_until>c.expires_at THEN
     RAISE EXCEPTION 'S2b PROOF_STALE';
   END IF;
 END LOOP;
 RETURN s;
END;
$$;

CREATE FUNCTION s2_sim_open_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 PERFORM s2_lock_fixture_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.opened_job_id,NEW.opened_attempt);
 PERFORM s2_require_current_fixture_scope(NEW.workspace_id,NEW.project_id,NEW.scope_version_id,NEW.scope_sha256);
 NEW.opened_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_session_guard BEFORE INSERT ON s2_sim_session FOR EACH ROW EXECUTE FUNCTION s2_sim_open_guard();

CREATE FUNCTION s2_check_sim_session(w uuid,session_uuid uuid,r uuid,j uuid,a bigint) RETURNS s2_sim_session LANGUAGE plpgsql AS $$
DECLARE s s2_sim_session%ROWTYPE;
BEGIN
 SELECT * INTO s FROM s2_sim_session WHERE workspace_id=w AND id=session_uuid AND run_id=r;
 IF NOT FOUND OR s.simulation_mode<>'FIXTURE_ONLY' THEN RAISE EXCEPTION 'S2b SESSION_STALE'; END IF;
 PERFORM s2_lock_fixture_claim(w,s.project_id,r,j,a);
 PERFORM s2_require_current_fixture_scope(w,s.project_id,s.scope_version_id,s.scope_sha256);
 IF s.opened_at+interval '30 seconds'<=clock_timestamp() THEN RAISE EXCEPTION 'S2b DEADLINE_EXCEEDED'; END IF;
 RETURN s;
END;
$$;

CREATE FUNCTION s2_sim_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE s s2_sim_session%ROWTYPE;
DECLARE scope_row s2_scope_version%ROWTYPE;
DECLARE expected_digest text;
DECLARE dns_count bigint;
DECLARE dial_count bigint;
DECLARE body_count bigint;
DECLARE open_count bigint;
BEGIN
 s=s2_check_sim_session(NEW.workspace_id,NEW.session_id,NEW.run_id,NEW.job_id,NEW.attempt);
 IF s.project_id<>NEW.project_id THEN RAISE EXCEPTION 'S2b SESSION_STALE'; END IF;
 SELECT * INTO scope_row FROM s2_scope_version WHERE workspace_id=s.workspace_id AND project_id=s.project_id AND id=s.scope_version_id;
 IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(scope_row.targets) t WHERE t->>'url'=NEW.target_url) THEN
   RAISE EXCEPTION 'S2b OUT_OF_SCOPE';
 END IF;
 -- Byte-identical to SimulationAdmissionPolicy's canonical, newline-delimited payload.
 expected_digest=encode(sha256(convert_to(concat_ws(E'\n','simulation-admission-v1','s2a-fixed-v1','scope-url-v1',
   NEW.workspace_id::text,NEW.project_id::text,s.scope_version_id::text,s.scope_sha256,s.id::text,NEW.run_id::text,
   NEW.job_id::text,NEW.attempt::text,NEW.intent_key,NEW.phase,NEW.target_url,NEW.walk_id::text,NEW.hop_index::text,
   coalesce(NEW.dns_intent_id::text,'null'),NEW.reserved_body_bytes::text,NEW.reserved_header_bytes::text)||E'\n','UTF8')),'hex');
 IF NEW.payload_sha256 IS DISTINCT FROM expected_digest THEN RAISE EXCEPTION 'S2b IDEMPOTENCY_CONFLICT'; END IF;
 SELECT count(*) FILTER(WHERE phase='SIMULATED_DNS'),count(*) FILTER(WHERE phase='SIMULATED_DIAL'),
        coalesce(sum(reserved_body_bytes),0)
 INTO dns_count,dial_count,body_count FROM s2_sim_intent WHERE workspace_id=NEW.workspace_id AND session_id=NEW.session_id;
 IF NEW.hop_index>0 AND NOT EXISTS(SELECT 1 FROM s2_sim_intent i JOIN s2_sim_completion c
      ON (c.workspace_id,c.session_id,c.intent_id)=(i.workspace_id,i.session_id,i.id)
      WHERE i.workspace_id=NEW.workspace_id AND i.session_id=NEW.session_id AND i.job_id=NEW.job_id AND i.attempt=NEW.attempt
        AND i.walk_id=NEW.walk_id AND i.hop_index=NEW.hop_index-1 AND i.phase='SIMULATED_DIAL' AND c.outcome='SIMULATED_COMPLETE') THEN
   RAISE EXCEPTION 'S2b DNS_INTENT_REQUIRED';
 END IF;
 IF NEW.phase='SIMULATED_DNS' THEN
   IF dns_count>=10 THEN RAISE EXCEPTION 'S2b QUOTA_EXCEEDED'; END IF;
 ELSE
   IF NOT EXISTS(SELECT 1 FROM s2_sim_intent i WHERE i.workspace_id=NEW.workspace_id AND i.session_id=NEW.session_id
        AND i.id=NEW.dns_intent_id AND i.phase='SIMULATED_DNS' AND i.job_id=NEW.job_id AND i.attempt=NEW.attempt
        AND i.target_url=NEW.target_url AND i.walk_id=NEW.walk_id AND i.hop_index=NEW.hop_index)
      OR EXISTS(SELECT 1 FROM s2_sim_intent i WHERE i.workspace_id=NEW.workspace_id AND i.session_id=NEW.session_id AND i.dns_intent_id=NEW.dns_intent_id) THEN
     RAISE EXCEPTION 'S2b DNS_INTENT_REQUIRED';
   END IF;
   IF dial_count>=10 OR body_count+NEW.reserved_body_bytes>1048576 THEN RAISE EXCEPTION 'S2b QUOTA_EXCEEDED'; END IF;
   SELECT count(*) INTO open_count FROM s2_sim_intent i LEFT JOIN s2_sim_completion c
      ON(c.workspace_id,c.session_id,c.intent_id)=(i.workspace_id,i.session_id,i.id)
      WHERE i.workspace_id=NEW.workspace_id AND i.session_id=NEW.session_id AND i.phase='SIMULATED_DIAL' AND c.intent_id IS NULL;
   IF open_count>=1 THEN RAISE EXCEPTION 'S2b CONCURRENCY_LIMIT'; END IF;
 END IF;
 NEW.issued_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_sim_intent_guard_trigger BEFORE INSERT ON s2_sim_intent
 FOR EACH ROW EXECUTE FUNCTION s2_sim_intent_guard();

CREATE FUNCTION s2_sim_completion_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s2_sim_intent%ROWTYPE;
BEGIN
 SELECT * INTO i FROM s2_sim_intent WHERE workspace_id=NEW.workspace_id AND session_id=NEW.session_id AND id=NEW.intent_id;
 IF NOT FOUND OR i.phase<>'SIMULATED_DIAL' THEN RAISE EXCEPTION 'S2b DNS_INTENT_REQUIRED'; END IF;
 PERFORM s2_check_sim_session(i.workspace_id,i.session_id,i.run_id,i.job_id,i.attempt);
 NEW.completed_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_sim_completion_guard_trigger BEFORE INSERT ON s2_sim_completion
 FOR EACH ROW EXECUTE FUNCTION s2_sim_completion_guard();
