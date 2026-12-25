-- Append-only S1a queue integrity, independent of application-level guards.
-- Do not edit the applied V002. Future authorized retention needs a separately reviewed migration.
CREATE FUNCTION s1_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE planned_count integer;
DECLARE job_count integer;
DECLARE open_count integer;
DECLARE cancelled_count integer;
BEGIN
 IF TG_OP='DELETE' THEN
   RAISE EXCEPTION 'S1a run deletion is not allowed';
 END IF;
 IF TG_OP='INSERT' THEN
   SELECT jsonb_array_length(rule_ids) INTO planned_count
     FROM s1_plan WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id
       AND id=NEW.plan_id AND config_id=NEW.config_id AND catalog_version=NEW.catalog_version;
   IF NOT FOUND OR NEW.status<>'QUEUED' OR NEW.selected<>planned_count THEN
     RAISE EXCEPTION 'S1a run must be queued and match immutable plan';
   END IF;
   RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.plan_id,NEW.config_id,NEW.catalog_version,
        NEW.idem_key,NEW.body_hash,NEW.selected,NEW.created_at)
    IS DISTINCT FROM
    ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.plan_id,OLD.config_id,OLD.catalog_version,
        OLD.idem_key,OLD.body_hash,OLD.selected,OLD.created_at) THEN
   RAISE EXCEPTION 'S1a run identity is immutable';
 END IF;
 IF NOT ((OLD.status='QUEUED' AND NEW.status IN ('RUNNING','CANCELLED')) OR
         (OLD.status='RUNNING' AND NEW.status IN ('COMPLETED_PARTIAL','CANCELLED'))) THEN
   RAISE EXCEPTION 'S1a illegal run transition';
 END IF;
 SELECT count(*)::int,
        count(*) FILTER(WHERE status IN ('QUEUED','RUNNING'))::int,
        count(*) FILTER(WHERE status='CANCELLED')::int
 INTO job_count,open_count,cancelled_count
 FROM s1_job WHERE workspace_id=OLD.workspace_id AND project_id=OLD.project_id AND run_id=OLD.id;
 IF job_count<>OLD.selected THEN
   RAISE EXCEPTION 'S1a run job count does not match plan';
 END IF;
 IF NEW.status IN ('COMPLETED_PARTIAL','CANCELLED') AND open_count<>0 THEN
   RAISE EXCEPTION 'S1a terminal run still has open jobs';
 END IF;
 IF NEW.status='COMPLETED_PARTIAL' AND cancelled_count<>0 THEN
   RAISE EXCEPTION 'S1a completed run cannot contain cancelled jobs';
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER s1_run_guard_v003 BEFORE INSERT OR UPDATE OR DELETE ON s1_run
 FOR EACH ROW EXECUTE FUNCTION s1_run_guard();

CREATE FUNCTION s1_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE parent_status varchar(25);
DECLARE parent_selected integer;
DECLARE parent_catalog varchar(64);
DECLARE expected_rule text;
BEGIN
 IF TG_OP='DELETE' THEN
   RAISE EXCEPTION 'S1a job deletion is not allowed';
 END IF;
 -- Lock parent before checking insertion eligibility. Normal service transitions
 -- already lock run first. The lock also serializes insert vs cancellation/claim.
 SELECT r.status,r.selected,r.catalog_version,p.rule_ids->>(NEW.ordinal-1)
   INTO parent_status,parent_selected,parent_catalog,expected_rule
   FROM s1_run r JOIN s1_plan p
    ON p.workspace_id=r.workspace_id AND p.project_id=r.project_id AND p.id=r.plan_id
   WHERE r.workspace_id=NEW.workspace_id AND r.project_id=NEW.project_id AND r.id=NEW.run_id
   FOR UPDATE OF r;
 IF NOT FOUND OR NEW.ordinal<1 OR NEW.ordinal>parent_selected OR
    NEW.catalog_version<>parent_catalog OR NEW.rule_id IS DISTINCT FROM expected_rule THEN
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
 IF OLD.status='RUNNING' AND NEW.status='SKIPPED' AND parent_status='RUNNING' AND
    OLD.lease_until>now() AND NEW.attempt=OLD.attempt AND NEW.lease_until IS NULL AND
    NEW.verdict='NO_DATA' AND NEW.reason='AUDIT_EXECUTION_NOT_IMPLEMENTED' THEN
   RETURN NEW;
 END IF;
 IF OLD.status IN ('QUEUED','RUNNING') AND NEW.status='CANCELLED' AND parent_status IN ('QUEUED','RUNNING') AND
    NEW.attempt=OLD.attempt+1 AND NEW.lease_until IS NULL AND NEW.verdict='NO_DATA' AND NEW.reason='RUN_CANCELLED' THEN
   RETURN NEW;
 END IF;
 RAISE EXCEPTION 'S1a illegal job transition or stale fence';
END;
$$;
CREATE TRIGGER s1_job_guard_v003 BEFORE INSERT OR UPDATE OR DELETE ON s1_job
 FOR EACH ROW EXECUTE FUNCTION s1_job_guard();
