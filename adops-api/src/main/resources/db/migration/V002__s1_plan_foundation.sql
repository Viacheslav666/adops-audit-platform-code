-- S1a dev-only foundation. No external scan dispatch, provider connections or costs.
CREATE TABLE s1_workspace (
 workspace_id uuid PRIMARY KEY,
 name text NOT NULL
);
CREATE TABLE s1_member (
 workspace_id uuid NOT NULL REFERENCES s1_workspace(workspace_id),
 principal text NOT NULL,
 role varchar(12) NOT NULL CHECK (role IN ('OWNER','VIEWER')),
 PRIMARY KEY(workspace_id,principal)
);
CREATE TABLE s1_project (
 workspace_id uuid NOT NULL REFERENCES s1_workspace(workspace_id),
 id uuid NOT NULL,
 name varchar(120) NOT NULL,
 current_config_id uuid,
 created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(workspace_id,id)
);
CREATE TABLE s1_config (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 id uuid NOT NULL,
 version int NOT NULL CHECK(version > 0),
 payload jsonb NOT NULL CHECK(jsonb_typeof(payload)='object'),
 created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(workspace_id,project_id,id),
 UNIQUE(workspace_id,project_id,version),
 FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id)
);
ALTER TABLE s1_project ADD CONSTRAINT s1_project_config_fk
 FOREIGN KEY(workspace_id,id,current_config_id) REFERENCES s1_config(workspace_id,project_id,id);

CREATE TABLE s1_plan (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 id uuid NOT NULL,
 config_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 plan_hash varchar(64) NOT NULL CHECK(plan_hash ~ '^[0-9a-f]{64}$'),
 expires_at timestamptz NOT NULL,
 rule_ids jsonb NOT NULL CHECK(jsonb_typeof(rule_ids)='array' AND jsonb_array_length(rule_ids) BETWEEN 1 AND 184),
 PRIMARY KEY(workspace_id,project_id,id),
 UNIQUE(workspace_id,project_id,id,config_id,catalog_version),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id)
);
CREATE TABLE s1_run (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 id uuid NOT NULL,
 plan_id uuid NOT NULL,
 config_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 idem_key varchar(128) NOT NULL,
 body_hash varchar(64) NOT NULL CHECK(body_hash ~ '^[0-9a-f]{64}$'),
 status varchar(25) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED_PARTIAL','CANCELLED')),
 selected integer NOT NULL CHECK(selected BETWEEN 1 AND 184),
 created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(workspace_id,id),
 UNIQUE(workspace_id,project_id,id),
 UNIQUE(workspace_id,project_id,id,catalog_version),
 UNIQUE(workspace_id,project_id,plan_id),
 UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,plan_id,config_id,catalog_version) REFERENCES s1_plan(workspace_id,project_id,id,config_id,catalog_version)
);
CREATE TABLE s1_job (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 run_id uuid NOT NULL,
 id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL,
 rule_id varchar(64) NOT NULL,
 ordinal int NOT NULL CHECK(ordinal BETWEEN 1 AND 184),
 status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','SKIPPED','CANCELLED')),
 verdict varchar(12),
 reason varchar(50),
 attempt bigint NOT NULL DEFAULT 0 CHECK(attempt >= 0),
 lease_until timestamptz,
 PRIMARY KEY(workspace_id,id),
 UNIQUE(workspace_id,run_id,rule_id),
 UNIQUE(workspace_id,run_id,ordinal),
 FOREIGN KEY(workspace_id,project_id,run_id,catalog_version) REFERENCES s1_run(workspace_id,project_id,id,catalog_version),
 FOREIGN KEY(catalog_version,rule_id) REFERENCES catalog_rule(version,rule_id),
 CHECK((status='RUNNING')=(lease_until IS NOT NULL)),
 CHECK((status IN ('SKIPPED','CANCELLED') AND verdict IS NOT NULL AND verdict='NO_DATA' AND reason IS NOT NULL) OR
       (status IN ('QUEUED','RUNNING') AND verdict IS NULL AND reason IS NULL))
);
CREATE INDEX s1_run_queue_idx ON s1_run(workspace_id,status,created_at,id);
CREATE INDEX s1_job_queue_idx ON s1_job(workspace_id,run_id,status,lease_until,ordinal);
CREATE TABLE s1_job_attempt (
 workspace_id uuid NOT NULL,
 job_id uuid NOT NULL,
 attempt bigint NOT NULL CHECK (attempt > 0),
 event varchar(12) NOT NULL CHECK(event IN ('CLAIMED','SKIPPED','CANCELLED')),
 created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(workspace_id,job_id,attempt,event),
 FOREIGN KEY(workspace_id,job_id) REFERENCES s1_job(workspace_id,id)
);

CREATE FUNCTION s1_reject_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'S1a immutable snapshot';
END;
$$;
CREATE TRIGGER s1_config_immutable BEFORE UPDATE OR DELETE ON s1_config FOR EACH ROW EXECUTE FUNCTION s1_reject_immutable();
CREATE TRIGGER s1_plan_immutable BEFORE UPDATE OR DELETE ON s1_plan FOR EACH ROW EXECUTE FUNCTION s1_reject_immutable();
CREATE TRIGGER s1_attempt_immutable BEFORE UPDATE OR DELETE ON s1_job_attempt FOR EACH ROW EXECUTE FUNCTION s1_reject_immutable();

CREATE FUNCTION s1_reject_terminal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s1_run' AND OLD.status IN ('COMPLETED_PARTIAL','CANCELLED') THEN
   RAISE EXCEPTION 'Terminal run immutable';
 ELSIF TG_TABLE_NAME='s1_job' AND OLD.status IN ('SKIPPED','CANCELLED') THEN
   RAISE EXCEPTION 'Terminal job immutable';
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER s1_run_terminal BEFORE UPDATE ON s1_run FOR EACH ROW EXECUTE FUNCTION s1_reject_terminal();
CREATE TRIGGER s1_job_terminal BEFORE UPDATE ON s1_job FOR EACH ROW EXECUTE FUNCTION s1_reject_terminal();

-- Application also includes workspace predicates and checks membership. FORCE applies
-- even to a non-BYPASSRLS table owner; production must use distinct migration/runtime roles.
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s1_workspace','s1_member','s1_project','s1_config','s1_plan','s1_run','s1_job','s1_job_attempt']
 LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
 END LOOP;
END;
$$;
