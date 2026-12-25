-- S1c foundation: metadata for internal synthetic observations only.
-- No raw body, blob URI, header, URL, credential, verdict, or public write route.
CREATE TABLE s1_evidence (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 job_id uuid NOT NULL,
 attempt bigint NOT NULL CHECK(attempt>0),
 claim_event varchar(12) NOT NULL DEFAULT 'CLAIMED' CHECK(claim_event='CLAIMED'),
 rule_id varchar(64) NOT NULL,
 plan_id uuid NOT NULL,
 config_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL,
 plan_hash varchar(64) NOT NULL CHECK(plan_hash ~ '^[0-9a-f]{64}$'),
 probe_id uuid NOT NULL,
 evidence_id uuid NOT NULL,
 capture_mode varchar(20) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(capture_mode='FIXTURE_ONLY'),
 source varchar(20) NOT NULL CHECK(source IN ('FIXTURE_HTTP','FIXTURE_TLS')),
 observed_at timestamptz NOT NULL,
 fetched_at timestamptz NOT NULL,
 scope_sha256 varchar(64) NOT NULL CHECK(scope_sha256 ~ '^[0-9a-f]{64}$'),
 args_sha256 varchar(64) NOT NULL CHECK(args_sha256 ~ '^[0-9a-f]{64}$'),
 observation_sha256 varchar(64) NOT NULL CHECK(observation_sha256 ~ '^[0-9a-f]{64}$'),
 normalizer_revision varchar(64) NOT NULL CHECK(normalizer_revision ~ '^[a-z0-9][a-z0-9._-]{0,63}$'),
 artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256 ~ '^[0-9a-f]{64}$'),
 artifact_type varchar(32) NOT NULL CHECK(artifact_type IN ('JSON','TEXT','HTML','XML','BINARY','X509')),
 artifact_bytes bigint NOT NULL CHECK(artifact_bytes BETWEEN 0 AND 4194304),
 recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,evidence_id),
 FOREIGN KEY(workspace_id,project_id,run_id,catalog_version) REFERENCES s1_run(workspace_id,project_id,id,catalog_version),
 FOREIGN KEY(workspace_id,project_id,plan_id,config_id,catalog_version) REFERENCES s1_plan(workspace_id,project_id,id,config_id,catalog_version),
 FOREIGN KEY(workspace_id,run_id,rule_id) REFERENCES s1_job(workspace_id,run_id,rule_id),
 FOREIGN KEY(workspace_id,job_id,attempt,claim_event) REFERENCES s1_job_attempt(workspace_id,job_id,attempt,event),
 CHECK(observed_at<=fetched_at AND fetched_at<=recorded_at AND isfinite(observed_at) AND isfinite(fetched_at))
);
CREATE INDEX s1_evidence_run_probe_idx ON s1_evidence(workspace_id,project_id,run_id,job_id,probe_id,recorded_at,evidence_id);

ALTER TABLE s1_evidence ENABLE ROW LEVEL SECURITY;
ALTER TABLE s1_evidence FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_scope ON s1_evidence
 USING (workspace_id = nullif(current_setting('adops.workspace_id', true), '')::uuid)
 WITH CHECK (workspace_id = nullif(current_setting('adops.workspace_id', true), '')::uuid);

CREATE FUNCTION s1_evidence_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s1_run%ROWTYPE;
DECLARE j s1_job%ROWTYPE;
DECLARE h varchar(64);
BEGIN
 -- Enforce context even if a dev database superuser bypasses RLS.
 IF NEW.workspace_id IS DISTINCT FROM nullif(current_setting('adops.workspace_id', true), '')::uuid THEN
   RAISE EXCEPTION 'S1c evidence requires the scoped workspace';
 END IF;
 -- Lock parent then job, same order as queue/cancel; parent status and an
 -- claimed attempt cannot be superseded before commit. Admission is evaluated
 -- at the fenced INSERT check; wall time may advance before commit.
 SELECT * INTO r FROM s1_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR
    ROW(NEW.project_id,NEW.plan_id,NEW.config_id,NEW.catalog_version)
      IS DISTINCT FROM ROW(r.project_id,r.plan_id,r.config_id,r.catalog_version) THEN
   RAISE EXCEPTION 'S1c evidence run binding or state rejected';
 END IF;
 SELECT plan_hash INTO h FROM s1_plan WHERE workspace_id=r.workspace_id AND project_id=r.project_id AND id=r.plan_id;
 IF NOT FOUND OR NEW.plan_hash IS DISTINCT FROM h THEN
   RAISE EXCEPTION 'S1c evidence plan hash rejected';
 END IF;
 SELECT * INTO j FROM s1_job WHERE workspace_id=NEW.workspace_id AND id=NEW.job_id FOR UPDATE;
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>NEW.attempt OR
    ROW(NEW.project_id,NEW.run_id,NEW.rule_id,NEW.catalog_version)
      IS DISTINCT FROM ROW(j.project_id,j.run_id,j.rule_id,j.catalog_version) OR
    j.lease_until IS NULL OR j.lease_until<=clock_timestamp() THEN
   RAISE EXCEPTION 'S1c evidence job binding or stale fence rejected';
 END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_job_attempt a WHERE a.workspace_id=j.workspace_id AND a.job_id=j.id
                  AND a.attempt=j.attempt AND a.event='CLAIMED') THEN
   RAISE EXCEPTION 'S1c evidence requires a claimed attempt';
 END IF;
 NEW.recorded_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s1_evidence_guard BEFORE INSERT ON s1_evidence
 FOR EACH ROW EXECUTE FUNCTION s1_evidence_insert_guard();
CREATE FUNCTION s1_reject_evidence_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'S1c fixture evidence is immutable';
END;
$$;
CREATE TRIGGER s1_evidence_immutable BEFORE UPDATE OR DELETE ON s1_evidence
 FOR EACH ROW EXECUTE FUNCTION s1_reject_evidence_mutation();
CREATE TRIGGER s1_evidence_no_truncate BEFORE TRUNCATE ON s1_evidence
 FOR EACH STATEMENT EXECUTE FUNCTION s1_reject_evidence_mutation();
