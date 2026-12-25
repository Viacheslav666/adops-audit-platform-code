-- S1d fixture-only workflow. V001–V004 remain unchanged. No live dispatch.
ALTER TABLE s1_plan
 ADD COLUMN execution_mode varchar(20) NOT NULL DEFAULT 'PLAN_ONLY',
 ADD COLUMN fixture_id varchar(64),
 ADD COLUMN fixture_revision varchar(64),
 ADD COLUMN fixture_sha256 varchar(64),
 ADD COLUMN fixture_label varchar(120),
 ADD CONSTRAINT s1_plan_fixture_mode_check CHECK (
  (execution_mode='PLAN_ONLY' AND fixture_id IS NULL AND fixture_revision IS NULL AND fixture_sha256 IS NULL AND fixture_label IS NULL)
  OR (execution_mode='FIXTURE_ONLY' AND fixture_id IS NOT NULL AND fixture_revision IS NOT NULL
      AND fixture_sha256 IS NOT NULL AND fixture_label IS NOT NULL
      AND fixture_id ~ '^[A-Za-z0-9._-]{1,64}$' AND fixture_revision ~ '^[A-Za-z0-9._-]{1,64}$'
      AND fixture_sha256 ~ '^[0-9a-f]{64}$' AND length(btrim(fixture_label))>0 AND fixture_label !~ '[[:cntrl:]]'));
ALTER TABLE s1_run
 ADD COLUMN execution_mode varchar(20) NOT NULL DEFAULT 'PLAN_ONLY',
 ADD COLUMN fixture_id varchar(64),
 ADD COLUMN fixture_revision varchar(64),
 ADD COLUMN fixture_sha256 varchar(64),
 ADD COLUMN fixture_label varchar(120),
 ADD CONSTRAINT s1_run_fixture_mode_check CHECK (
  (execution_mode='PLAN_ONLY' AND fixture_id IS NULL AND fixture_revision IS NULL AND fixture_sha256 IS NULL AND fixture_label IS NULL)
  OR (execution_mode='FIXTURE_ONLY' AND fixture_id IS NOT NULL AND fixture_revision IS NOT NULL
      AND fixture_sha256 IS NOT NULL AND fixture_label IS NOT NULL
      AND fixture_id ~ '^[A-Za-z0-9._-]{1,64}$' AND fixture_revision ~ '^[A-Za-z0-9._-]{1,64}$'
      AND fixture_sha256 ~ '^[0-9a-f]{64}$' AND length(btrim(fixture_label))>0 AND fixture_label !~ '[[:cntrl:]]'));
ALTER TABLE s1_run DROP CONSTRAINT s1_run_status_check;
ALTER TABLE s1_run ADD CONSTRAINT s1_run_status_check CHECK(status IN ('QUEUED','RUNNING','COMPLETED','COMPLETED_PARTIAL','CANCELLED'));
ALTER TABLE s1_job ALTER COLUMN verdict TYPE varchar(20);
ALTER TABLE s1_job DROP CONSTRAINT s1_job_status_check;
ALTER TABLE s1_job ADD CONSTRAINT s1_job_status_check CHECK(status IN ('QUEUED','RUNNING','SKIPPED','CANCELLED','COMPLETED','ERROR'));
ALTER TABLE s1_job DROP CONSTRAINT s1_job_check1;
ALTER TABLE s1_job ADD CONSTRAINT s1_job_check1 CHECK (
 (status IN ('SKIPPED','CANCELLED','ERROR') AND verdict IS NOT NULL AND verdict='NO_DATA' AND reason IS NOT NULL)
 OR (status='COMPLETED' AND verdict IS NOT NULL AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND reason IS NOT NULL)
 OR (status IN ('QUEUED','RUNNING') AND verdict IS NULL AND reason IS NULL));
ALTER TABLE s1_job_attempt DROP CONSTRAINT s1_job_attempt_event_check;
ALTER TABLE s1_job_attempt ADD CONSTRAINT s1_job_attempt_event_check CHECK(event IN ('CLAIMED','SKIPPED','CANCELLED','COMPLETED','ERROR'));

CREATE FUNCTION s1_fixture_code_list_valid(value jsonb, min_items integer, max_items integer, code_pattern text)
 RETURNS boolean IMMUTABLE STRICT LANGUAGE plpgsql AS $$
DECLARE n integer;
BEGIN
 IF jsonb_typeof(value)<>'array' THEN RETURN false; END IF;
 n=jsonb_array_length(value);
 IF n<min_items OR n>max_items THEN RETURN false; END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(value) e(item)
             WHERE jsonb_typeof(item)<>'string' OR (item #>> '{}') !~ code_pattern) THEN RETURN false; END IF;
 RETURN (SELECT count(DISTINCT item)=n FROM jsonb_array_elements(value) e(item));
END;
$$;

CREATE TABLE s1_fixture_result (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 job_id uuid NOT NULL,
 attempt bigint NOT NULL CHECK(attempt>0),
 claim_event varchar(12) NOT NULL DEFAULT 'CLAIMED' CHECK(claim_event='CLAIMED'),
 status varchar(12) NOT NULL CHECK(status IN ('COMPLETED','SKIPPED','ERROR')),
 verdict varchar(20) NOT NULL CHECK(verdict IN ('PASS','FAIL','PARTIAL','NO_DATA')),
 complete boolean NOT NULL,
 reason_codes jsonb NOT NULL CHECK(s1_fixture_code_list_valid(reason_codes,1,32,'^[A-Z0-9_]{1,50}$')),
 missing_sources jsonb NOT NULL CHECK(s1_fixture_code_list_valid(missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$')),
 recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,job_id),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s1_run(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,job_id,attempt,claim_event) REFERENCES s1_job_attempt(workspace_id,job_id,attempt,event),
 CHECK((status='SKIPPED' AND verdict='NO_DATA' AND NOT complete AND reason_codes->>0='FIXTURE_RULE_UNSUPPORTED')
    OR (status='ERROR' AND verdict='NO_DATA' AND NOT complete AND reason_codes->>0='FIXTURE_EVALUATION_ERROR')
    OR (status='COMPLETED' AND (verdict='FAIL' OR (verdict='PASS' AND complete)
       OR (verdict IN ('PARTIAL','NO_DATA') AND NOT complete)))),
 CHECK(NOT complete OR jsonb_array_length(missing_sources)=0)
);
CREATE INDEX s1_fixture_result_run_idx ON s1_fixture_result(workspace_id,project_id,run_id,job_id);
CREATE TABLE s1_fixture_result_evidence (
 workspace_id uuid NOT NULL,
 job_id uuid NOT NULL,
 evidence_id uuid NOT NULL,
 PRIMARY KEY(workspace_id,job_id,evidence_id),
 FOREIGN KEY(workspace_id,job_id) REFERENCES s1_fixture_result(workspace_id,job_id),
 FOREIGN KEY(workspace_id,evidence_id) REFERENCES s1_evidence(workspace_id,evidence_id)
);
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s1_fixture_result','s1_fixture_result_evidence'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s1_fixture_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s1_reject_evidence_mutation()',t);
  EXECUTE format('CREATE TRIGGER s1_fixture_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s1_reject_evidence_mutation()',t);
 END LOOP;
END;
$$;

-- Result admission while the matching fixture claim is live. Lock order is
-- parent→job, as in queue/skip/cancel and V004. Reject NULL explicitly.
CREATE FUNCTION s1_fixture_result_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s1_run%ROWTYPE;
DECLARE j s1_job%ROWTYPE;
BEGIN
 IF NEW.workspace_id IS DISTINCT FROM nullif(current_setting('adops.workspace_id', true), '')::uuid THEN
   RAISE EXCEPTION 'S1d fixture result workspace rejected';
 END IF;
 SELECT * INTO r FROM s1_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 IF NOT FOUND OR r.execution_mode<>'FIXTURE_ONLY' OR r.status<>'RUNNING' OR r.project_id<>NEW.project_id THEN
   RAISE EXCEPTION 'S1d fixture result run binding or state rejected';
 END IF;
 SELECT * INTO j FROM s1_job WHERE workspace_id=NEW.workspace_id AND id=NEW.job_id FOR UPDATE;
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>NEW.attempt OR j.run_id<>NEW.run_id OR j.project_id<>NEW.project_id
   OR j.lease_until IS NULL OR j.lease_until<=clock_timestamp() THEN
   RAISE EXCEPTION 'S1d fixture result stale fence';
 END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_job_attempt a WHERE a.workspace_id=j.workspace_id AND a.job_id=j.id
                  AND a.attempt=j.attempt AND a.event='CLAIMED') THEN
   RAISE EXCEPTION 'S1d fixture result requires claimed attempt';
 END IF;
 NEW.recorded_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s1_fixture_result_guard BEFORE INSERT ON s1_fixture_result
 FOR EACH ROW EXECUTE FUNCTION s1_fixture_result_insert_guard();

CREATE FUNCTION s1_fixture_result_evidence_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE f s1_fixture_result%ROWTYPE;
DECLARE r s1_run%ROWTYPE;
DECLARE j s1_job%ROWTYPE;
BEGIN
 IF NEW.workspace_id IS DISTINCT FROM nullif(current_setting('adops.workspace_id', true), '')::uuid THEN
   RAISE EXCEPTION 'S1d fixture evidence link workspace rejected';
 END IF;
 SELECT * INTO f FROM s1_fixture_result WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id;
 IF NOT FOUND THEN RAISE EXCEPTION 'S1d fixture result missing'; END IF;
 SELECT * INTO r FROM s1_run WHERE workspace_id=f.workspace_id AND id=f.run_id FOR UPDATE;
 IF NOT FOUND OR r.execution_mode<>'FIXTURE_ONLY' OR r.status<>'RUNNING' THEN RAISE EXCEPTION 'S1d fixture run no longer active'; END IF;
 SELECT * INTO j FROM s1_job WHERE workspace_id=f.workspace_id AND id=f.job_id FOR UPDATE;
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>f.attempt OR j.lease_until IS NULL OR j.lease_until<=clock_timestamp() THEN
   RAISE EXCEPTION 'S1d fixture evidence link stale fence';
 END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_evidence e WHERE e.workspace_id=f.workspace_id AND e.evidence_id=NEW.evidence_id
    AND e.job_id=f.job_id AND e.run_id=f.run_id AND e.project_id=f.project_id AND e.attempt=f.attempt
    AND e.capture_mode='FIXTURE_ONLY') THEN
   RAISE EXCEPTION 'S1d fixture evidence link wrong claim binding';
 END IF;
 IF (SELECT count(*) FROM s1_fixture_result_evidence WHERE workspace_id=f.workspace_id AND job_id=f.job_id)>=256 THEN
   RAISE EXCEPTION 'S1d fixture evidence link limit';
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER s1_fixture_result_evidence_guard BEFORE INSERT ON s1_fixture_result_evidence
 FOR EACH ROW EXECUTE FUNCTION s1_fixture_result_evidence_insert_guard();

-- Enforce atomic result publication: an individually inserted result may not
-- commit without matching terminal job and corresponding attempt event.
CREATE FUNCTION s1_fixture_result_commit_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s1_job j WHERE j.workspace_id=NEW.workspace_id AND j.id=NEW.job_id
      AND j.run_id=NEW.run_id AND j.project_id=NEW.project_id AND j.attempt=NEW.attempt
      AND j.status=NEW.status AND j.verdict=NEW.verdict AND j.reason=NEW.reason_codes->>0)
    OR NOT EXISTS(SELECT 1 FROM s1_job_attempt a WHERE a.workspace_id=NEW.workspace_id
      AND a.job_id=NEW.job_id AND a.attempt=NEW.attempt AND a.event=NEW.status) THEN
   RAISE EXCEPTION 'S1d fixture result must finalize matching job and event in one transaction';
 END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_job j WHERE j.workspace_id=NEW.workspace_id AND j.run_id=NEW.run_id
       AND j.status IN ('QUEUED','RUNNING'))
    AND EXISTS(SELECT 1 FROM s1_run r WHERE r.workspace_id=NEW.workspace_id AND r.id=NEW.run_id AND r.status='RUNNING') THEN
   RAISE EXCEPTION 'S1d last fixture result must finalize parent run in one transaction';
 END IF;
 IF NEW.verdict IN ('PASS','FAIL','PARTIAL') AND NOT EXISTS(SELECT 1 FROM s1_fixture_result_evidence e
      WHERE e.workspace_id=NEW.workspace_id AND e.job_id=NEW.job_id) THEN
   RAISE EXCEPTION 'S1d informative fixture verdict requires evidence';
 END IF;
 RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER s1_fixture_result_finalized AFTER INSERT ON s1_fixture_result
 DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s1_fixture_result_commit_guard();

-- Extend existing V003 guards without weakening PLAN_ONLY transitions.
CREATE OR REPLACE FUNCTION s1_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE planned_count integer;
DECLARE job_count integer;
DECLARE open_count integer;
DECLARE cancelled_count integer;
DECLARE final_count integer;
DECLARE informative_count integer;
DECLARE p s1_plan%ROWTYPE;
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'S1a run deletion is not allowed'; END IF;
 IF TG_OP='INSERT' THEN
   SELECT * INTO p FROM s1_plan WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id
       AND id=NEW.plan_id AND config_id=NEW.config_id AND catalog_version=NEW.catalog_version;
   IF NOT FOUND OR NEW.status<>'QUEUED' OR NEW.selected<>jsonb_array_length(p.rule_ids)
     OR ROW(NEW.execution_mode,NEW.fixture_id,NEW.fixture_revision,NEW.fixture_sha256,NEW.fixture_label)
        IS DISTINCT FROM ROW(p.execution_mode,p.fixture_id,p.fixture_revision,p.fixture_sha256,p.fixture_label) THEN
     RAISE EXCEPTION 'S1a run must be queued and match immutable plan';
   END IF;
   RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.plan_id,NEW.config_id,NEW.catalog_version,
        NEW.idem_key,NEW.body_hash,NEW.selected,NEW.created_at,
        NEW.execution_mode,NEW.fixture_id,NEW.fixture_revision,NEW.fixture_sha256,NEW.fixture_label)
    IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.plan_id,OLD.config_id,OLD.catalog_version,
        OLD.idem_key,OLD.body_hash,OLD.selected,OLD.created_at,
        OLD.execution_mode,OLD.fixture_id,OLD.fixture_revision,OLD.fixture_sha256,OLD.fixture_label) THEN
   RAISE EXCEPTION 'S1a run identity is immutable';
 END IF;
 IF NOT ((OLD.status='QUEUED' AND NEW.status IN ('RUNNING','CANCELLED'))
      OR (OLD.status='RUNNING' AND NEW.status IN ('COMPLETED_PARTIAL','CANCELLED'))
      OR (OLD.status='RUNNING' AND NEW.status='COMPLETED' AND OLD.execution_mode='FIXTURE_ONLY')) THEN
   RAISE EXCEPTION 'S1a illegal run transition';
 END IF;
 SELECT count(*)::int,
        count(*) FILTER(WHERE status IN ('QUEUED','RUNNING'))::int,
        count(*) FILTER(WHERE status='CANCELLED')::int
 INTO job_count,open_count,cancelled_count
 FROM s1_job WHERE workspace_id=OLD.workspace_id AND project_id=OLD.project_id AND run_id=OLD.id;
 IF job_count<>OLD.selected THEN RAISE EXCEPTION 'S1a run job count does not match plan'; END IF;
 IF NEW.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') AND open_count<>0 THEN
   RAISE EXCEPTION 'S1a terminal run still has open jobs';
 END IF;
 IF NEW.status IN ('COMPLETED','COMPLETED_PARTIAL') AND cancelled_count<>0 THEN
   RAISE EXCEPTION 'S1a completed run cannot contain cancelled jobs';
 END IF;
 IF OLD.execution_mode='FIXTURE_ONLY' AND NEW.status='CANCELLED' AND cancelled_count=0 THEN
   RAISE EXCEPTION 'S1d cancelled fixture run must contain a cancelled job';
 END IF;
 IF OLD.execution_mode='FIXTURE_ONLY' AND NEW.status IN ('COMPLETED','COMPLETED_PARTIAL') THEN
   SELECT count(*)::int,count(*) FILTER(WHERE verdict IN ('PASS','FAIL') AND complete)::int
    INTO final_count,informative_count FROM s1_fixture_result WHERE workspace_id=OLD.workspace_id
    AND project_id=OLD.project_id AND run_id=OLD.id;
   IF final_count<>OLD.selected OR ((NEW.status='COMPLETED') IS DISTINCT FROM (informative_count=OLD.selected)) THEN
     RAISE EXCEPTION 'S1d terminal fixture run must reflect all winning fixture results';
   END IF;
 END IF;
 RETURN NEW;
END;
$$;

CREATE OR REPLACE FUNCTION s1_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE parent_status varchar(25);
DECLARE parent_selected integer;
DECLARE parent_catalog varchar(64);
DECLARE parent_mode varchar(20);
DECLARE expected_rule text;
BEGIN
 IF TG_OP='DELETE' THEN RAISE EXCEPTION 'S1a job deletion is not allowed'; END IF;
 SELECT r.status,r.selected,r.catalog_version,r.execution_mode,p.rule_ids->>(NEW.ordinal-1)
   INTO parent_status,parent_selected,parent_catalog,parent_mode,expected_rule
   FROM s1_run r JOIN s1_plan p ON p.workspace_id=r.workspace_id AND p.project_id=r.project_id AND p.id=r.plan_id
   WHERE r.workspace_id=NEW.workspace_id AND r.project_id=NEW.project_id AND r.id=NEW.run_id FOR UPDATE OF r;
 IF NOT FOUND OR NEW.ordinal<1 OR NEW.ordinal>parent_selected OR NEW.catalog_version<>parent_catalog OR NEW.rule_id IS DISTINCT FROM expected_rule THEN
   RAISE EXCEPTION 'S1a job must match parent plan and ordinal';
 END IF;
 IF TG_OP='INSERT' THEN
   IF parent_status<>'QUEUED' OR NEW.status<>'QUEUED' OR NEW.attempt<>0 OR
      NEW.lease_until IS NOT NULL OR NEW.verdict IS NOT NULL OR NEW.reason IS NOT NULL THEN
     RAISE EXCEPTION 'S1a job insert only allowed while parent queued';
   END IF;
   RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,NEW.catalog_version,NEW.rule_id,NEW.ordinal)
    IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.run_id,OLD.id,OLD.catalog_version,OLD.rule_id,OLD.ordinal) THEN
   RAISE EXCEPTION 'S1a job identity is immutable';
 END IF;
 IF NEW.status='RUNNING' AND parent_status='RUNNING' AND
    (OLD.status='QUEUED' OR (OLD.status='RUNNING' AND OLD.lease_until<=now())) AND
    NEW.attempt=OLD.attempt+1 AND NEW.lease_until>now() THEN
   RETURN NEW;
 END IF;
 IF parent_mode='PLAN_ONLY' AND OLD.status='RUNNING' AND NEW.status='SKIPPED' AND parent_status='RUNNING' AND
    OLD.lease_until>now() AND NEW.attempt=OLD.attempt AND NEW.lease_until IS NULL AND
    NEW.verdict='NO_DATA' AND NEW.reason='AUDIT_EXECUTION_NOT_IMPLEMENTED' THEN
   RETURN NEW;
 END IF;
 IF parent_mode='FIXTURE_ONLY' AND OLD.status='RUNNING' AND NEW.status IN ('COMPLETED','SKIPPED','ERROR')
    AND parent_status='RUNNING' AND OLD.lease_until IS NOT NULL AND OLD.lease_until>clock_timestamp()
    AND NEW.attempt=OLD.attempt AND NEW.lease_until IS NULL
    AND EXISTS(SELECT 1 FROM s1_fixture_result f WHERE f.workspace_id=OLD.workspace_id AND f.job_id=OLD.id
                AND f.run_id=OLD.run_id AND f.project_id=OLD.project_id AND f.attempt=OLD.attempt
                AND f.status=NEW.status AND f.verdict=NEW.verdict AND f.reason_codes->>0=NEW.reason) THEN
   RETURN NEW;
 END IF;
 IF OLD.status IN ('QUEUED','RUNNING') AND NEW.status='CANCELLED' AND parent_status IN ('QUEUED','RUNNING') AND
    NEW.attempt=OLD.attempt+1 AND NEW.lease_until IS NULL AND NEW.verdict='NO_DATA' AND NEW.reason='RUN_CANCELLED' THEN
   RETURN NEW;
 END IF;
 RAISE EXCEPTION 'S1a illegal job transition or stale fence';
END;
$$;

CREATE OR REPLACE FUNCTION s1_reject_terminal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s1_run' AND OLD.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN
   RAISE EXCEPTION 'Terminal run immutable';
 ELSIF TG_TABLE_NAME='s1_job' AND OLD.status IN ('COMPLETED','ERROR','SKIPPED','CANCELLED') THEN
   RAISE EXCEPTION 'Terminal job immutable';
 END IF;
 RETURN NEW;
END;
$$;
