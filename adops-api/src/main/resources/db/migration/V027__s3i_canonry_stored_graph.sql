-- S3i Canonry v7.200.0 read-existing graph/inventory, separate from historical readiness imports and live audit.
CREATE TABLE s3_canonry_graph_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,connector_id uuid NOT NULL,
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),config_version_id uuid NOT NULL,
 provider_project_id varchar(128) NOT NULL CHECK(provider_project_id ~ '^[A-Za-z0-9_-]{1,128}$'),provider_project_name varchar(128) NOT NULL CHECK(provider_project_name ~ '^[A-Za-z0-9_-]{1,128}$'),expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 provider_site_key varchar(253) NOT NULL CHECK(s2_public_name_shape(provider_site_key) AND provider_site_key=regexp_replace(expected_domain,'^www[.]','')),
 provider_run_id varchar(128) NOT NULL CHECK(provider_run_id ~ '^[A-Za-z0-9_-]{1,128}$' AND lower(provider_run_id)<>'latest'),
 source_version varchar(12) NOT NULL DEFAULT 'v7.200.0' CHECK(source_version='v7.200.0'),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),lease_until timestamptz,
 reason varchar(40) CHECK(reason IN ('SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','INCONSISTENT_PAGINATION','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR','CANCELLED')),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK((status='QUEUED' AND attempt=0 AND started_at IS NULL AND finished_at IS NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status='RUNNING' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NULL AND lease_until IS NOT NULL AND reason IS NULL) OR
 (status='COMPLETED' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status IN ('FAILED','CANCELLED') AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NOT NULL))
);
CREATE UNIQUE INDEX s3i_one_active_import ON s3_canonry_graph_import(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX s3i_import_history ON s3_canonry_graph_import(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s3_canonry_graph_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,event varchar(16) NOT NULL CHECK(event IN ('QUEUED','CLAIMED','READ_RESERVED','COMPLETED','FAILED','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,import_id,event),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_graph_import(workspace_id,project_id,id)
);
CREATE TABLE s3_canonry_graph_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 sequence int NOT NULL CHECK(sequence BETWEEN 1 AND 14),endpoint varchar(16) NOT NULL CHECK(endpoint IN ('PROJECT','CRAWL','PAGES','EDGES','CRAWL_RECHECK','PROJECT_RECHECK')),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 method varchar(3) NOT NULL DEFAULT 'GET' CHECK(method='GET'),cursor_offset int,cursor_selection_sha256 varchar(64) CHECK(cursor_selection_sha256 ~ '^[0-9a-f]{64}$'),
 CHECK((endpoint='PAGES' AND cursor_offset BETWEEN 0 AND 499 AND ((cursor_offset=0 AND cursor_selection_sha256 IS NULL) OR (cursor_offset>0 AND cursor_selection_sha256 IS NOT NULL))) OR
 (endpoint='EDGES' AND cursor_offset BETWEEN 0 AND 999 AND cursor_selection_sha256 IS NULL) OR
 (endpoint NOT IN ('PAGES','EDGES') AND cursor_offset IS NULL AND cursor_selection_sha256 IS NULL)),
 reserved_body_bytes int NOT NULL CHECK(reserved_body_bytes BETWEEN 1 AND 1048576),timeout_ms int NOT NULL CHECK(timeout_ms BETWEEN 1 AND 10000),issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),deadline_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,import_id,id),UNIQUE(workspace_id,import_id,sequence),UNIQUE(workspace_id,import_id,endpoint,request_sha256),UNIQUE(workspace_id,import_id,endpoint,cursor_offset),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_graph_import(workspace_id,project_id,id),CHECK(deadline_at>issued_at AND deadline_at<=issued_at+interval '10 seconds')
);
CREATE TABLE s3_canonry_graph_response (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,intent_id uuid NOT NULL,outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),
 http_status int CHECK(http_status=200),raw_response_sha256 varchar(64) CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),raw_response_bytes int CHECK(raw_response_bytes BETWEEN 0 AND 1048576),observed_at timestamptz,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,import_id,intent_id) REFERENCES s3_canonry_graph_intent(workspace_id,project_id,import_id,id),
 CHECK((outcome='COMPLETE' AND http_status=200 AND raw_response_sha256 IS NOT NULL AND raw_response_bytes IS NOT NULL AND observed_at IS NOT NULL AND isfinite(observed_at)) OR
 (outcome<>'COMPLETE' AND http_status IS NULL AND raw_response_sha256 IS NULL AND raw_response_bytes IS NULL AND observed_at IS NULL))
);
CREATE TABLE s3_canonry_graph_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 PRIMARY KEY(workspace_id,import_id),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_graph_import(workspace_id,project_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_canonry_graph_import','s3_canonry_graph_event','s3_canonry_graph_intent','s3_canonry_graph_response','s3_canonry_graph_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3i_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t='s3_canonry_graph_import' THEN EXECUTE format('CREATE TRIGGER s3i_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3i_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s3_canonry_graph_binding_gate(b text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.canonry_graph_enabled',true) IS DISTINCT FROM 'on' OR current_setting('adops.canonry_graph_binding_sha256',true) IS DISTINCT FROM b THEN RAISE EXCEPTION 'S3i current admin binding required'; END IF;
END; $$;
CREATE FUNCTION s3_canonry_graph_current(r s3_canonry_graph_import) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s3_canonry_graph_binding_gate(r.binding_sha256);
 IF current_setting('adops.canonry_graph_config_version_id',true) IS DISTINCT FROM r.config_version_id::text THEN RAISE EXCEPTION 'S3i exact pinned config required';END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=r.workspace_id AND principal=r.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3i import owner revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(r.workspace_id,r.project_id,r.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([^/:?#]+)')=r.expected_domain) THEN RAISE EXCEPTION 'S3i import config stale or domain mismatch'; END IF;
END; $$;
CREATE FUNCTION s3_canonry_graph_request_digest(r s3_canonry_graph_import) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'configVersionId',r.config_version_id,'providerProjectId',r.provider_project_id,'providerProjectName',r.provider_project_name,'expectedDomain',r.expected_domain,'providerSiteKey',r.provider_site_key,'providerRunId',r.provider_run_id,'sourceVersion',r.source_version,'owner',r.created_by)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s3_canonry_graph_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);PERFORM s3_canonry_graph_current(NEW);
   IF NEW.status<>'QUEUED' OR NEW.attempt<>0 THEN RAISE EXCEPTION 'S3i import must start queued'; END IF;
   IF (SELECT count(*) FROM s3_canonry_graph_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S3i import history limit'; END IF;
   IF (SELECT count(*) FROM s3_canonry_graph_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3i import rate limit'; END IF;
   NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;NEW.lease_until=NULL;NEW.reason=NULL;NEW.request_sha256=s3_canonry_graph_request_digest(NEW);RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.connector_id,NEW.binding_sha256,NEW.config_version_id,NEW.provider_project_id,NEW.provider_project_name,NEW.expected_domain,NEW.provider_site_key,NEW.provider_run_id,NEW.source_version,NEW.created_by,NEW.idem_key,NEW.request_sha256,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.connector_id,OLD.binding_sha256,OLD.config_version_id,OLD.provider_project_id,OLD.provider_project_name,OLD.expected_domain,OLD.provider_site_key,OLD.provider_run_id,OLD.source_version,OLD.created_by,OLD.idem_key,OLD.request_sha256,OLD.created_at) THEN RAISE EXCEPTION 'S3i immutable import identity'; END IF;
 IF OLD.status IN ('COMPLETED','FAILED','CANCELLED') THEN RAISE EXCEPTION 'S3i terminal import immutable'; END IF;
 IF OLD.status='QUEUED' AND NEW.status='RUNNING' THEN
   PERFORM s3_canonry_graph_current(OLD);NEW.attempt=1;NEW.started_at=clock_timestamp();NEW.lease_until=NEW.started_at+interval '90 seconds';NEW.finished_at=NULL;NEW.reason=NULL;
 ELSIF OLD.status='RUNNING' AND NEW.status='COMPLETED' THEN
   PERFORM s3_canonry_graph_current(OLD);
   IF OLD.lease_until<=clock_timestamp() OR OLD.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_canonry_graph_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id AND attempt=OLD.attempt) THEN RAISE EXCEPTION 'S3i completed result/fence required'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason=NULL;
 ELSIF NEW.status='CANCELLED' THEN
   IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.canonry_graph_actor',true) AND role='OWNER') OR EXISTS(SELECT 1 FROM s3_canonry_graph_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) THEN RAISE EXCEPTION 'S3i cancellation requires OWNER and no result'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason='CANCELLED';
 ELSIF NEW.status='FAILED' THEN
   IF EXISTS(SELECT 1 FROM s3_canonry_graph_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) OR NEW.reason IS NULL OR NEW.reason='CANCELLED' THEN RAISE EXCEPTION 'S3i failed result forbidden'; END IF;
   IF NEW.reason='LEASE_EXPIRED' AND (OLD.status<>'RUNNING' OR OLD.lease_until>clock_timestamp()) THEN RAISE EXCEPTION 'S3i lease not expired'; END IF;
   IF NEW.reason='CONFIG_STALE' AND EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(OLD.workspace_id,OLD.project_id,OLD.config_version_id)) THEN RAISE EXCEPTION 'S3i config current'; END IF;
   IF NEW.reason='OWNER_REVOKED' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3i owner current'; END IF;
   IF NEW.reason='BINDING_STALE' AND current_setting('adops.canonry_graph_binding_sha256',true) IS NOT DISTINCT FROM OLD.binding_sha256 THEN RAISE EXCEPTION 'S3i binding current'; END IF;
   IF NEW.reason NOT IN ('LEASE_EXPIRED','CONFIG_STALE','OWNER_REVOKED','BINDING_STALE') AND (OLD.status<>'RUNNING' OR OLD.lease_until<=clock_timestamp()) THEN RAISE EXCEPTION 'S3i failure requires active attempt'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S3i invalid import transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s3i_import_guard BEFORE INSERT OR UPDATE ON s3_canonry_graph_import FOR EACH ROW EXECUTE FUNCTION s3_canonry_graph_import_guard();
CREATE FUNCTION s3_canonry_graph_status_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s3_canonry_graph_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END,NEW.attempt);RETURN NULL;
END; $$;
CREATE TRIGGER s3i_import_event AFTER INSERT OR UPDATE ON s3_canonry_graph_import FOR EACH ROW EXECUTE FUNCTION s3_canonry_graph_status_event();
CREATE FUNCTION s3_canonry_graph_claim(w uuid,p uuid,i uuid,a bigint) RETURNS s3_canonry_graph_import LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_graph_import%ROWTYPE; BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO r FROM s3_canonry_graph_import WHERE (workspace_id,project_id,id)=(w,p,i) FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR r.attempt<>a OR r.lease_until IS NULL OR r.lease_until<=clock_timestamp() OR r.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_canonry_graph_event WHERE workspace_id=w AND import_id=i AND event='CLAIMED' AND attempt=a) THEN RAISE EXCEPTION 'S3i stale import attempt'; END IF;
 PERFORM s3_canonry_graph_current(r);RETURN r;
END; $$;
CREATE FUNCTION s3i_body_used(w uuid,i uuid) RETURNS bigint LANGUAGE sql STABLE AS $$ SELECT coalesce(sum(CASE WHEN r.outcome='COMPLETE' THEN r.raw_response_bytes ELSE q.reserved_body_bytes END),0) FROM s3_canonry_graph_intent q LEFT JOIN s3_canonry_graph_response r ON (r.workspace_id,r.intent_id)=(q.workspace_id,q.id) WHERE q.workspace_id=w AND q.import_id=i; $$;
CREATE FUNCTION s3i_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_graph_import%ROWTYPE;DECLARE prior s3_canonry_graph_intent%ROWTYPE;DECLARE n int;DECLARE pn int;DECLARE prior_page s3_canonry_graph_intent%ROWTYPE;BEGIN
 r:=s3_canonry_graph_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) THEN RAISE EXCEPTION 'S3i exact binding required'; END IF;
 SELECT count(*)::int INTO n FROM s3_canonry_graph_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF NEW.sequence<>n+1 OR n>=14 OR s3i_body_used(NEW.workspace_id,NEW.import_id)+NEW.reserved_body_bytes>4194304 THEN RAISE EXCEPTION 'S3i sequence/body quota'; END IF;
 IF n=0 THEN IF NEW.endpoint<>'PROJECT' THEN RAISE EXCEPTION 'S3i initial project required'; END IF;
 ELSE
   SELECT * INTO prior FROM s3_canonry_graph_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=n;
   IF NOT EXISTS(SELECT 1 FROM s3_canonry_graph_response r2 WHERE r2.workspace_id=NEW.workspace_id AND r2.intent_id=prior.id AND r2.outcome='COMPLETE') THEN RAISE EXCEPTION 'S3i prior successful response required'; END IF;
   IF NOT ((prior.endpoint='PROJECT' AND NEW.endpoint='CRAWL') OR (prior.endpoint='CRAWL' AND NEW.endpoint='PAGES') OR
      (prior.endpoint='PAGES' AND NEW.endpoint IN ('PAGES','EDGES')) OR (prior.endpoint='EDGES' AND NEW.endpoint IN ('EDGES','CRAWL_RECHECK')) OR
      (prior.endpoint='CRAWL_RECHECK' AND NEW.endpoint='PROJECT_RECHECK')) THEN RAISE EXCEPTION 'S3i invalid endpoint transition'; END IF;
 END IF;
 IF NEW.endpoint IN ('PAGES','EDGES') THEN
   SELECT count(*)::int INTO pn FROM s3_canonry_graph_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND endpoint=NEW.endpoint;
   IF pn>=5 OR NEW.cursor_offset IS NULL THEN RAISE EXCEPTION 'S3i pagination quota'; END IF;
   IF pn=0 THEN IF NEW.cursor_offset<>0 THEN RAISE EXCEPTION 'S3i first page must not have cursor'; END IF;
   ELSE
    SELECT * INTO prior_page FROM s3_canonry_graph_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND endpoint=NEW.endpoint ORDER BY sequence DESC LIMIT 1;
    IF NEW.cursor_offset-prior_page.cursor_offset<>(CASE NEW.endpoint WHEN 'PAGES' THEN 100 ELSE 200 END) OR
      NEW.endpoint='PAGES' AND pn>1 AND NEW.cursor_selection_sha256 IS DISTINCT FROM prior_page.cursor_selection_sha256 THEN RAISE EXCEPTION 'S3i monotone stable cursor required';END IF;
   END IF;
 END IF;
 NEW.issued_at=clock_timestamp();NEW.deadline_at=least(r.started_at+interval '60 seconds',NEW.issued_at+NEW.timeout_ms*interval '1 millisecond');RETURN NEW;
END; $$;
CREATE TRIGGER s3i_intent_insert BEFORE INSERT ON s3_canonry_graph_intent FOR EACH ROW EXECUTE FUNCTION s3i_intent_guard();
CREATE FUNCTION s3i_intent_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.sequence=1 THEN INSERT INTO s3_canonry_graph_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.import_id,'READ_RESERVED',NEW.attempt);END IF;RETURN NULL;END; $$;
CREATE TRIGGER s3i_first_intent_event AFTER INSERT ON s3_canonry_graph_intent FOR EACH ROW EXECUTE FUNCTION s3i_intent_event();
CREATE FUNCTION s3i_response_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_canonry_graph_intent%ROWTYPE;BEGIN
 SELECT * INTO i FROM s3_canonry_graph_intent WHERE (workspace_id,project_id,import_id,id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S3i intent missing'; END IF;
 PERFORM s3_canonry_graph_claim(i.workspace_id,i.project_id,i.import_id,i.attempt);
 IF NEW.outcome='COMPLETE' AND (NEW.raw_response_bytes>i.reserved_body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>i.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S3i response exceeded reservation'; END IF;
 NEW.http_status=CASE WHEN NEW.outcome='COMPLETE' THEN 200 ELSE NULL END;NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3i_response_insert BEFORE INSERT ON s3_canonry_graph_response FOR EACH ROW EXECUTE FUNCTION s3i_response_guard();
-- Exact redacted, typed graph receipt. Coverage is for these two stored filtered lists only.
CREATE FUNCTION s3i_coverage(v jsonb,retained int,batches int,last_offset int,batch_limit int) RETURNS void LANGUAGE plpgsql AS $$
DECLARE total bigint;DECLARE returned bigint;DECLARE st text;
BEGIN
 IF NOT s3b_shape(v,ARRAY['state','total','returned']) THEN RAISE EXCEPTION 'S3i coverage shape';END IF;
 st:=s3b_token(v,'state',32);total:=s3b_count(v,'total');returned:=s3b_count(v,'returned');
 IF batches NOT BETWEEN 1 AND 5 OR last_offset IS NULL OR returned<>retained OR returned>total OR returned<last_offset OR returned-last_offset>batch_limit OR batches>1 AND returned=last_offset
 OR st NOT IN ('COMPLETE_RETAINED','PARTIAL_LIMIT') OR st='COMPLETE_RETAINED' AND returned<>total
 OR batches<>greatest(1,ceil(returned::numeric/batch_limit)::int) OR st='PARTIAL_LIMIT' AND (batches<>5 OR returned<>5*batch_limit OR returned>=total) THEN RAISE EXCEPTION 'S3i filtered list coverage mismatch';END IF;
END $$;
CREATE FUNCTION s3i_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_graph_import%ROWTYPE;DECLARE q jsonb:=NEW.receipt;DECLARE crawl jsonb;DECLARE vers jsonb;DECLARE counts jsonb;DECLARE inventory jsonb;DECLARE site jsonb;DECLARE row jsonb;DECLARE src jsonb;DECLARE actual record;DECLARE idx int:=0;DECLARE page_batches int;DECLARE edge_batches int;DECLARE total_intents int;DECLARE page_offset int;DECLARE edge_offset int;DECLARE fetched timestamptz;DECLARE observed timestamptz;DECLARE at timestamptz;DECLARE k text;DECLARE t text;DECLARE n bigint;DECLARE root_matches int;DECLARE root_node text;DECLARE normalized bytea;DECLARE nodes jsonb:='{}';DECLARE seen text[]:='{}';DECLARE ord int;
BEGIN
 r:=s3_canonry_graph_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S3i result binding/authority mismatch'; END IF;
 IF NOT s3b_shape(q,ARRAY['workspaceId','projectId','connectorId','runId','sourceVersion','revision','providerProjectId','providerProjectName','expectedDomain','providerSiteKey','providerRunId','configVersionId','providerConfigRevision','runStatus','fetchedAt','observedAt','observationBasis','crawl','pagesCoverage','pages','edgesCoverage','templateDetection','edges','sources'])
 OR ROW(q->>'workspaceId',q->>'projectId',q->>'connectorId',q->>'runId',q->>'sourceVersion',q->>'revision',q->>'providerProjectId',q->>'providerProjectName',q->>'expectedDomain',q->>'providerSiteKey',q->>'providerRunId',q->>'configVersionId') IS DISTINCT FROM
 ROW(r.workspace_id::text,r.project_id::text,r.connector_id::text,r.id::text,r.source_version,'canonry-stored-graph-v1',r.provider_project_id,r.provider_project_name,r.expected_domain,r.provider_site_key,r.provider_run_id,r.config_version_id::text)
 OR NOT s2f_enum(q->'runStatus',ARRAY['COMPLETED','PARTIAL']) OR NOT s2f_enum(q->'observationBasis',ARRAY['SELECTED_RUN_CREATED_AT','UNKNOWN']) OR NOT s2f_enum(q->'templateDetection',ARRAY['APPLIED','APPLIED_PLACEMENT','APPLIED_PLACEMENT_WITH_UBIQUITY','APPLIED_PLACEMENT_PARTIAL','UNAVAILABLE_TOO_FEW_PAGES','UNAVAILABLE_LEGACY_SCAN']) THEN RAISE EXCEPTION 'S3i receipt identity/shape';END IF;
 PERFORM s3b_count(q,'providerConfigRevision');
 fetched:=s3b_time(q,'fetchedAt');observed:=s3b_time(q,'observedAt',true);
 IF fetched<r.started_at OR fetched>clock_timestamp() OR fetched>r.started_at+interval '60 seconds' OR observed>fetched OR (observed IS NULL) IS DISTINCT FROM (q->>'observationBasis'='UNKNOWN') THEN RAISE EXCEPTION 'S3i receipt chronology';END IF;
 SELECT count(*)::int,count(*) FILTER(WHERE endpoint='PAGES')::int,count(*) FILTER(WHERE endpoint='EDGES')::int,max(cursor_offset) FILTER(WHERE endpoint='PAGES'),max(cursor_offset) FILTER(WHERE endpoint='EDGES')
 INTO total_intents,page_batches,edge_batches,page_offset,edge_offset FROM s3_canonry_graph_intent WHERE (workspace_id,project_id,import_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id);
 IF jsonb_typeof(q->'sources') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'sources')<>total_intents OR total_intents NOT BETWEEN 6 AND 14 OR page_batches NOT BETWEEN 1 AND 5 OR edge_batches NOT BETWEEN 1 AND 5
 OR NOT EXISTS(SELECT 1 FROM s3_canonry_graph_intent WHERE (workspace_id,project_id,import_id,sequence,endpoint)=(NEW.workspace_id,NEW.project_id,NEW.import_id,total_intents-1,'CRAWL_RECHECK'))
 OR NOT EXISTS(SELECT 1 FROM s3_canonry_graph_intent WHERE (workspace_id,project_id,import_id,sequence,endpoint)=(NEW.workspace_id,NEW.project_id,NEW.import_id,total_intents,'PROJECT_RECHECK')) THEN RAISE EXCEPTION 'S3i complete ordered graph read required';END IF;
 FOR actual IN SELECT i.sequence,i.endpoint,i.request_sha256,i.issued_at,c.outcome,c.http_status,c.raw_response_sha256,c.raw_response_bytes,c.observed_at,lead(i.issued_at) OVER(ORDER BY i.sequence) AS next_at FROM s3_canonry_graph_intent i LEFT JOIN s3_canonry_graph_response c ON (c.workspace_id,c.project_id,c.import_id,c.intent_id)=(i.workspace_id,i.project_id,i.import_id,i.id) WHERE (i.workspace_id,i.project_id,i.import_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id) ORDER BY i.sequence LOOP
   src:=q->'sources'->idx;idx:=idx+1;IF NOT s3b_shape(src,ARRAY['endpoint','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']) OR actual.outcome IS DISTINCT FROM 'COMPLETE' OR actual.http_status IS DISTINCT FROM 200 OR actual.raw_response_bytes<=0
   OR ROW(src->>'endpoint',s3b_sha(src,'requestSha256'),s3b_sha(src,'rawResponseSha256'),s3b_count(src,'rawResponseBytes')) IS DISTINCT FROM ROW(actual.endpoint::text,actual.request_sha256::text,actual.raw_response_sha256::text,actual.raw_response_bytes::bigint) THEN RAISE EXCEPTION 'S3i ordered exact source evidence mismatch';END IF;
   at:=s3b_time(src,'fetchedAt');IF at IS DISTINCT FROM actual.observed_at OR at>fetched OR (actual.next_at IS NOT NULL AND at>actual.next_at) OR idx=total_intents AND at IS DISTINCT FROM fetched THEN RAISE EXCEPTION 'S3i source timestamp/order mismatch';END IF;
 END LOOP;
 crawl:=q->'crawl';vers:=crawl->'versions';counts:=crawl->'counts';inventory:=crawl->'inventory';site:=crawl->'site';
 IF NOT s3b_shape(crawl,ARRAY['complete','detailsAvailable','termination','rootUrlSha256','requestedRootUrlSha256','rootNodeSha256','versions','effectiveOptionsSha256','counts','inventory','siteRecorded','site','selectedDate']) OR s3b_bool(crawl,'detailsAvailable') IS DISTINCT FROM true OR NOT s3b_shape(vers,ARRAY['crawlSchemaSha256','engineSha256','normalizationSha256','indexabilitySha256','linkScoreSha256'])
 OR NOT s3b_shape(counts,ARRAY['pagesDiscovered','pagesFetched','pagesEligible','edges','internalLinks','findings']) THEN RAISE EXCEPTION 'S3i crawl metadata shape';END IF;
 t:=s3b_token(crawl,'termination',64,true);
 IF t IS NOT NULL AND t NOT IN ('COMPLETE','UNKNOWN','MAX_PAGES','MAX_EDGES','MAX_FETCHES','MAX_DURATION','MAX_BYTES','MAX_PAGE_BYTES','MAX_DEPTH','MAX_LINKS_PER_PAGE','MAX_QUERY_VARIANTS','MAX_SITEMAP_FANOUT','MAX_SITEMAP_URLS','ROOT_HOST_REDIRECT') OR s3b_bool(crawl,'complete') AND (q->>'runStatus'='PARTIAL' OR t IS DISTINCT FROM 'COMPLETE') THEN RAISE EXCEPTION 'S3i crawl termination/status';END IF;
 PERFORM s3b_sha(crawl,'rootUrlSha256');PERFORM s3b_sha(crawl,'requestedRootUrlSha256');PERFORM s3b_sha(crawl,'rootNodeSha256',true);PERFORM s3b_sha(crawl,'effectiveOptionsSha256');
 FOREACH k IN ARRAY ARRAY['crawlSchemaSha256','engineSha256','normalizationSha256','indexabilitySha256','linkScoreSha256'] LOOP PERFORM s3b_sha(vers,k,true);END LOOP;
 FOREACH k IN ARRAY ARRAY['pagesDiscovered','pagesFetched','pagesEligible','edges','findings'] LOOP PERFORM s3b_count(counts,k);END LOOP;PERFORM s3b_count(counts,'internalLinks',true);
 IF jsonb_typeof(crawl->'selectedDate') IS DISTINCT FROM 'string' OR crawl->>'selectedDate' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' OR observed IS NOT NULL AND (observed AT TIME ZONE 'UTC')::date<>(crawl->>'selectedDate')::date THEN RAISE EXCEPTION 'S3i observation date mismatch';END IF;
 PERFORM (crawl->>'selectedDate')::date;
 IF inventory IS DISTINCT FROM 'null'::jsonb THEN
  IF NOT s3b_shape(inventory,ARRAY['total','eligible','excluded','urlVersions','urlVersionsNotFetched']) OR s3b_count(inventory,'eligible')+s3b_count(inventory,'excluded')<>s3b_count(inventory,'total') OR s3b_count(inventory,'urlVersions',true)>s3b_count(inventory,'excluded') THEN RAISE EXCEPTION 'S3i snapshot inventory mismatch';END IF;
  PERFORM s3b_count(inventory,'urlVersionsNotFetched',true);
 END IF;
 IF s3b_bool(crawl,'siteRecorded') THEN
  IF NOT s3b_shape(site,ARRAY['rootUrlSha256','pages','pagesEligible','pagesAudited']) OR s3b_sha(site,'rootUrlSha256') IS DISTINCT FROM crawl->>'rootUrlSha256' THEN RAISE EXCEPTION 'S3i exact site root mismatch';END IF;
  PERFORM s3b_count(site,'pages');PERFORM s3b_count(site,'pagesEligible');PERFORM s3b_count(site,'pagesAudited');
 ELSIF site IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3i unrecorded site metadata';END IF;
 IF jsonb_typeof(q->'pages') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'pages')>500 OR jsonb_typeof(q->'edges') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'edges')>1000 THEN RAISE EXCEPTION 'S3i graph row cap';END IF;
 PERFORM s3i_coverage(q->'pagesCoverage',jsonb_array_length(q->'pages'),page_batches,page_offset,100);
 PERFORM s3i_coverage(q->'edgesCoverage',jsonb_array_length(q->'edges'),edge_batches,edge_offset,200);
 ord:=0;root_matches:=0;
 FOR row IN SELECT value FROM jsonb_array_elements(q->'pages') LOOP
  ord:=ord+1;
  IF NOT s3b_shape(row,ARRAY['ordinal','nodeKeySha256','urlSha256','pathSha256','parentPathSha256','pathDepth','hasQuery','finalUrlSha256','finalUrlSameDomain','canonicalUrlSha256','canonicalSameDomain','urlVersionOfSha256','urlVersionOfSameDomain','discoverySourceKnown','fetchStateKnown','httpStatus','indexabilityStateKnown','inventoryEligible','depth','inboundUniqueEdges','outboundUniqueEdges','inboundOccurrences','outboundOccurrences']) OR s3b_count(row,'ordinal')<>ord THEN RAISE EXCEPTION 'S3i page shape/order';END IF;
  t:=s3b_sha(row,'nodeKeySha256');IF nodes ? t THEN RAISE EXCEPTION 'S3i duplicate node key';END IF;nodes:=nodes||jsonb_build_object(t,s3b_sha(row,'urlSha256'));
  PERFORM s3b_sha(row,'pathSha256');PERFORM s3b_sha(row,'parentPathSha256');PERFORM s3b_count(row,'pathDepth',true);PERFORM s3b_count(row,'depth',true);PERFORM s3b_bool(row,'hasQuery');PERFORM s3b_bool(row,'inventoryEligible');
  IF (s3b_sha(row,'finalUrlSha256',true) IS NULL) IS DISTINCT FROM (s3b_bool(row,'finalUrlSameDomain',true) IS NULL)
  OR (s3b_sha(row,'canonicalUrlSha256',true) IS NULL) IS DISTINCT FROM (s3b_bool(row,'canonicalSameDomain',true) IS NULL)
  OR (s3b_sha(row,'urlVersionOfSha256',true) IS NULL) IS DISTINCT FROM (s3b_bool(row,'urlVersionOfSameDomain',true) IS NULL) THEN RAISE EXCEPTION 'S3i URL reference identity mismatch';END IF;
  IF row->'discoverySourceKnown'<>'null'::jsonb AND NOT s2f_enum(row->'discoverySourceKnown',ARRAY['ROOT','SITEMAP','LINK','CRAWL']) OR row->'fetchStateKnown'<>'null'::jsonb AND NOT s2f_enum(row->'fetchStateKnown',ARRAY['DISCOVERED','ROBOTS_BLOCKED','HTML','REDIRECT','NON_HTML','FETCH_ERROR'])
   OR row->'indexabilityStateKnown'<>'null'::jsonb AND NOT s2f_enum(row->'indexabilityStateKnown',ARRAY['INDEXABLE','NOINDEX','BLOCKED','UNKNOWN']) THEN RAISE EXCEPTION 'S3i page enum';END IF;
  n:=s3b_count(row,'httpStatus',true);IF n IS NOT NULL AND n NOT BETWEEN 200 AND 599 THEN RAISE EXCEPTION 'S3i page HTTP status';END IF;
  FOREACH k IN ARRAY ARRAY['inboundUniqueEdges','outboundUniqueEdges','inboundOccurrences','outboundOccurrences'] LOOP PERFORM s3b_count(row,k);END LOOP;
  IF row->>'urlSha256'=crawl->>'rootUrlSha256' THEN root_matches:=root_matches+1;root_node:=t;END IF;
 END LOOP;
 IF crawl->>'rootNodeSha256' IS DISTINCT FROM (CASE WHEN root_matches=1 THEN root_node ELSE NULL END) THEN RAISE EXCEPTION 'S3i exact retained root node mismatch';END IF;
 ord:=0;seen:='{}';
 FOR row IN SELECT value FROM jsonb_array_elements(q->'edges') LOOP
  ord:=ord+1;
  IF NOT s3b_shape(row,ARRAY['ordinal','edgeKeySha256','sourceNodeKeySha256','sourceUrlSha256','targetNodeKeySha256','targetUrlSha256','relation','internal','followable','occurrences','followableOccurrences','nofollowOccurrences','anchorSamplesCount','isTemplate','templateRatio','templateSource','placementCounts']) OR s3b_count(row,'ordinal')<>ord THEN RAISE EXCEPTION 'S3i edge shape/order';END IF;
  t:=s3b_sha(row,'edgeKeySha256');IF t=ANY(seen) THEN RAISE EXCEPTION 'S3i duplicate edge key';END IF;seen:=array_append(seen,t);
  PERFORM s3b_sha(row,'sourceNodeKeySha256');PERFORM s3b_sha(row,'sourceUrlSha256');PERFORM s3b_sha(row,'targetNodeKeySha256',true);PERFORM s3b_sha(row,'targetUrlSha256');
  IF nodes ? (row->>'sourceNodeKeySha256') AND nodes->>(row->>'sourceNodeKeySha256') IS DISTINCT FROM row->>'sourceUrlSha256' OR row->>'targetNodeKeySha256' IS NOT NULL AND nodes ? (row->>'targetNodeKeySha256') AND nodes->>(row->>'targetNodeKeySha256') IS DISTINCT FROM row->>'targetUrlSha256' THEN RAISE EXCEPTION 'S3i retained node URL identity mismatch';END IF;
  IF NOT s2f_enum(row->'relation',ARRAY['ANCHOR','REDIRECT','CANONICAL','LEGACY_LINK','UNKNOWN']) OR s3b_bool(row,'internal') IS DISTINCT FROM true OR s3b_bool(row,'followable') IS DISTINCT FROM true OR NOT s2f_enum(row->'templateSource',ARRAY['PLACEMENT','UBIQUITY','UNMEASURED']) THEN RAISE EXCEPTION 'S3i internal followable edge shape';END IF;
  n:=s3b_count(row,'occurrences');IF n<1 OR s3b_count(row,'followableOccurrences')+s3b_count(row,'nofollowOccurrences')>n OR s3b_count(row,'anchorSamplesCount')>1000 THEN RAISE EXCEPTION 'S3i edge occurrence counts';END IF;
  PERFORM s3b_bool(row,'isTemplate',true);
  IF row->'templateRatio'<>'null'::jsonb AND (jsonb_typeof(row->'templateRatio') IS DISTINCT FROM 'number' OR (row->>'templateRatio')::numeric NOT BETWEEN 0 AND 1) THEN RAISE EXCEPTION 'S3i template ratio';END IF;
  IF row->'placementCounts'<>'null'::jsonb THEN
   IF NOT s3b_shape(row->'placementCounts',ARRAY['navigation','content','unknown']) THEN RAISE EXCEPTION 'S3i placement shape';END IF;
   FOREACH k IN ARRAY ARRAY['navigation','content','unknown'] LOOP PERFORM s3b_count(row->'placementCounts',k);END LOOP;
  END IF;
  IF row->>'templateSource'='PLACEMENT' AND (row->'isTemplate'='null'::jsonb OR row->'placementCounts'='null'::jsonb) OR row->>'templateSource'='UBIQUITY' AND (row->'isTemplate'='null'::jsonb OR row->'templateRatio'='null'::jsonb) THEN RAISE EXCEPTION 'S3i template provenance missing';END IF;
 END LOOP;
 normalized:=convert_to(jsonb_build_object('bindingSha256',NEW.binding_sha256,'receipt',q,'authorizesMetricPass',false)::text,'UTF8');
 IF octet_length(normalized)>4194304 THEN RAISE EXCEPTION 'S3i normalized graph receipt size cap';END IF;
 NEW.normalized_sha256:=encode(sha256(normalized),'hex');NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE TRIGGER s3i_result_insert BEFORE INSERT ON s3_canonry_graph_result FOR EACH ROW EXECUTE FUNCTION s3i_result_guard();
CREATE FUNCTION s3i_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_canonry_graph_import r JOIN s3_canonry_graph_event e ON (e.workspace_id,e.project_id,e.import_id)=(r.workspace_id,r.project_id,r.id) WHERE (r.workspace_id,r.project_id,r.id)=(NEW.workspace_id,NEW.project_id,NEW.import_id) AND r.status='COMPLETED' AND e.event='COMPLETED' AND e.attempt=NEW.attempt) THEN RAISE EXCEPTION 'S3i graph result/status/event atomicity';END IF;RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s3i_result_commit AFTER INSERT ON s3_canonry_graph_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3i_result_commit();
