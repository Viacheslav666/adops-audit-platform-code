-- S3b Canonry v7.200.0 read-existing graph. Separate from S3a and live audit.
CREATE TABLE s3_canonry_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,connector_id uuid NOT NULL,
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),config_version_id uuid NOT NULL,
 provider_project_id varchar(128) NOT NULL CHECK(provider_project_id ~ '^[A-Za-z0-9_-]{1,128}$'),provider_project_name varchar(128) NOT NULL CHECK(provider_project_name ~ '^[A-Za-z0-9_-]{1,128}$'),expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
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
CREATE UNIQUE INDEX s3b_one_active_import ON s3_canonry_import(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX s3b_import_history ON s3_canonry_import(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s3_canonry_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,event varchar(16) NOT NULL CHECK(event IN ('QUEUED','CLAIMED','READ_RESERVED','COMPLETED','FAILED','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,import_id,event),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_import(workspace_id,project_id,id)
);
CREATE TABLE s3_canonry_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 sequence int NOT NULL CHECK(sequence BETWEEN 1 AND 14),endpoint varchar(16) NOT NULL CHECK(endpoint IN ('PROJECT','SCORE','CRAWL','PAGES','ISSUES','PROJECT_RECHECK')),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 method varchar(3) NOT NULL DEFAULT 'GET' CHECK(method='GET'),reserved_body_bytes int NOT NULL CHECK(reserved_body_bytes BETWEEN 1 AND 1048576),timeout_ms int NOT NULL CHECK(timeout_ms BETWEEN 1 AND 10000),issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),deadline_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,import_id,id),UNIQUE(workspace_id,import_id,sequence),UNIQUE(workspace_id,import_id,endpoint,request_sha256),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_import(workspace_id,project_id,id),CHECK(deadline_at>issued_at AND deadline_at<=issued_at+interval '10 seconds')
);
CREATE TABLE s3_canonry_response (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,intent_id uuid NOT NULL,outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),
 raw_response_sha256 varchar(64) CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),raw_response_bytes int CHECK(raw_response_bytes BETWEEN 0 AND 1048576),observed_at timestamptz,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,import_id,intent_id) REFERENCES s3_canonry_intent(workspace_id,project_id,import_id,id),
 CHECK((outcome='COMPLETE' AND raw_response_sha256 IS NOT NULL AND raw_response_bytes IS NOT NULL AND observed_at IS NOT NULL AND isfinite(observed_at)) OR
 (outcome<>'COMPLETE' AND raw_response_sha256 IS NULL AND raw_response_bytes IS NULL AND observed_at IS NULL))
);
CREATE TABLE s3_canonry_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 PRIMARY KEY(workspace_id,import_id),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_canonry_import(workspace_id,project_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_canonry_import','s3_canonry_event','s3_canonry_intent','s3_canonry_response','s3_canonry_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3b_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t='s3_canonry_import' THEN EXECUTE format('CREATE TRIGGER s3b_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3b_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s3_canonry_binding_gate(b text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.canonry_enabled',true) IS DISTINCT FROM 'on' OR current_setting('adops.canonry_binding_sha256',true) IS DISTINCT FROM b THEN RAISE EXCEPTION 'S3b current admin binding required'; END IF;
END; $$;
CREATE FUNCTION s3_canonry_current(r s3_canonry_import) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s3_canonry_binding_gate(r.binding_sha256);
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=r.workspace_id AND principal=r.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3b import owner revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(r.workspace_id,r.project_id,r.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/')=r.expected_domain) THEN RAISE EXCEPTION 'S3b import config stale or domain mismatch'; END IF;
END; $$;
CREATE FUNCTION s3_canonry_request_digest(r s3_canonry_import) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'configVersionId',r.config_version_id,'providerProjectId',r.provider_project_id,'providerProjectName',r.provider_project_name,'expectedDomain',r.expected_domain,'providerRunId',r.provider_run_id,'sourceVersion',r.source_version,'owner',r.created_by)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s3_canonry_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);PERFORM s3_canonry_current(NEW);
   IF NEW.status<>'QUEUED' OR NEW.attempt<>0 THEN RAISE EXCEPTION 'S3b import must start queued'; END IF;
   IF (SELECT count(*) FROM s3_canonry_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S3b import history limit'; END IF;
   IF (SELECT count(*) FROM s3_canonry_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3b import rate limit'; END IF;
   NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;NEW.lease_until=NULL;NEW.reason=NULL;NEW.request_sha256=s3_canonry_request_digest(NEW);RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.connector_id,NEW.binding_sha256,NEW.config_version_id,NEW.provider_project_id,NEW.provider_project_name,NEW.expected_domain,NEW.provider_run_id,NEW.source_version,NEW.created_by,NEW.idem_key,NEW.request_sha256,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.connector_id,OLD.binding_sha256,OLD.config_version_id,OLD.provider_project_id,OLD.provider_project_name,OLD.expected_domain,OLD.provider_run_id,OLD.source_version,OLD.created_by,OLD.idem_key,OLD.request_sha256,OLD.created_at) THEN RAISE EXCEPTION 'S3b immutable import identity'; END IF;
 IF OLD.status IN ('COMPLETED','FAILED','CANCELLED') THEN RAISE EXCEPTION 'S3b terminal import immutable'; END IF;
 IF OLD.status='QUEUED' AND NEW.status='RUNNING' THEN
   PERFORM s3_canonry_current(OLD);NEW.attempt=1;NEW.started_at=clock_timestamp();NEW.lease_until=NEW.started_at+interval '90 seconds';NEW.finished_at=NULL;NEW.reason=NULL;
 ELSIF OLD.status='RUNNING' AND NEW.status='COMPLETED' THEN
   PERFORM s3_canonry_current(OLD);
   IF OLD.lease_until<=clock_timestamp() OR OLD.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_canonry_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id AND attempt=OLD.attempt) THEN RAISE EXCEPTION 'S3b completed result/fence required'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason=NULL;
 ELSIF NEW.status='CANCELLED' THEN
   IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.canonry_actor',true) AND role='OWNER') OR EXISTS(SELECT 1 FROM s3_canonry_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) THEN RAISE EXCEPTION 'S3b cancellation requires OWNER and no result'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason='CANCELLED';
 ELSIF NEW.status='FAILED' THEN
   IF EXISTS(SELECT 1 FROM s3_canonry_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) OR NEW.reason IS NULL OR NEW.reason='CANCELLED' THEN RAISE EXCEPTION 'S3b failed result forbidden'; END IF;
   IF NEW.reason='LEASE_EXPIRED' AND (OLD.status<>'RUNNING' OR OLD.lease_until>clock_timestamp()) THEN RAISE EXCEPTION 'S3b lease not expired'; END IF;
   IF NEW.reason='CONFIG_STALE' AND EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(OLD.workspace_id,OLD.project_id,OLD.config_version_id)) THEN RAISE EXCEPTION 'S3b config current'; END IF;
   IF NEW.reason='OWNER_REVOKED' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3b owner current'; END IF;
   IF NEW.reason='BINDING_STALE' AND current_setting('adops.canonry_binding_sha256',true) IS NOT DISTINCT FROM OLD.binding_sha256 THEN RAISE EXCEPTION 'S3b binding current'; END IF;
   IF NEW.reason NOT IN ('LEASE_EXPIRED','CONFIG_STALE','OWNER_REVOKED','BINDING_STALE') AND (OLD.status<>'RUNNING' OR OLD.lease_until<=clock_timestamp()) THEN RAISE EXCEPTION 'S3b failure requires active attempt'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S3b invalid import transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s3b_import_guard BEFORE INSERT OR UPDATE ON s3_canonry_import FOR EACH ROW EXECUTE FUNCTION s3_canonry_import_guard();
CREATE FUNCTION s3_canonry_status_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s3_canonry_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END,NEW.attempt);RETURN NULL;
END; $$;
CREATE TRIGGER s3b_import_event AFTER INSERT OR UPDATE ON s3_canonry_import FOR EACH ROW EXECUTE FUNCTION s3_canonry_status_event();
CREATE FUNCTION s3_canonry_claim(w uuid,p uuid,i uuid,a bigint) RETURNS s3_canonry_import LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_import%ROWTYPE; BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO r FROM s3_canonry_import WHERE (workspace_id,project_id,id)=(w,p,i) FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR r.attempt<>a OR r.lease_until IS NULL OR r.lease_until<=clock_timestamp() OR r.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_canonry_event WHERE workspace_id=w AND import_id=i AND event='CLAIMED' AND attempt=a) THEN RAISE EXCEPTION 'S3b stale import attempt'; END IF;
 PERFORM s3_canonry_current(r);RETURN r;
END; $$;
CREATE FUNCTION s3b_body_used(w uuid,i uuid) RETURNS bigint LANGUAGE sql STABLE AS $$ SELECT coalesce(sum(CASE WHEN r.outcome='COMPLETE' THEN r.raw_response_bytes ELSE q.reserved_body_bytes END),0) FROM s3_canonry_intent q LEFT JOIN s3_canonry_response r ON (r.workspace_id,r.intent_id)=(q.workspace_id,q.id) WHERE q.workspace_id=w AND q.import_id=i; $$;
CREATE FUNCTION s3b_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_import%ROWTYPE;DECLARE prior s3_canonry_intent%ROWTYPE;DECLARE n int;BEGIN
 r:=s3_canonry_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) THEN RAISE EXCEPTION 'S3b exact binding required'; END IF;
 SELECT count(*)::int INTO n FROM s3_canonry_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF NEW.sequence<>n+1 OR n>=14 OR s3b_body_used(NEW.workspace_id,NEW.import_id)+NEW.reserved_body_bytes>4194304 THEN RAISE EXCEPTION 'S3b sequence/body quota'; END IF;
 IF n=0 THEN IF NEW.endpoint<>'PROJECT' THEN RAISE EXCEPTION 'S3b initial project required'; END IF;
 ELSE
   SELECT * INTO prior FROM s3_canonry_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=n;
   IF NOT EXISTS(SELECT 1 FROM s3_canonry_response r2 WHERE r2.workspace_id=NEW.workspace_id AND r2.intent_id=prior.id AND r2.outcome='COMPLETE') THEN RAISE EXCEPTION 'S3b prior successful response required'; END IF;
   IF NOT ((prior.endpoint='PROJECT' AND NEW.endpoint='SCORE') OR (prior.endpoint='SCORE' AND NEW.endpoint='CRAWL') OR
      (prior.endpoint IN ('CRAWL','PAGES') AND NEW.endpoint IN ('PAGES','ISSUES','PROJECT_RECHECK')) OR (prior.endpoint='ISSUES' AND NEW.endpoint IN ('ISSUES','PROJECT_RECHECK'))) THEN RAISE EXCEPTION 'S3b invalid endpoint transition'; END IF;
 END IF;
 IF NEW.endpoint IN ('PAGES','ISSUES') AND (SELECT count(*) FROM s3_canonry_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND endpoint=NEW.endpoint)>=5 THEN RAISE EXCEPTION 'S3b pagination quota'; END IF;
 NEW.issued_at=clock_timestamp();NEW.deadline_at=least(r.started_at+interval '60 seconds',NEW.issued_at+NEW.timeout_ms*interval '1 millisecond');RETURN NEW;
END; $$;
CREATE TRIGGER s3b_intent_insert BEFORE INSERT ON s3_canonry_intent FOR EACH ROW EXECUTE FUNCTION s3b_intent_guard();
CREATE FUNCTION s3b_intent_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.sequence=1 THEN INSERT INTO s3_canonry_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.import_id,'READ_RESERVED',NEW.attempt);END IF;RETURN NULL;END; $$;
CREATE TRIGGER s3b_first_intent_event AFTER INSERT ON s3_canonry_intent FOR EACH ROW EXECUTE FUNCTION s3b_intent_event();
CREATE FUNCTION s3b_response_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_canonry_intent%ROWTYPE;BEGIN
 SELECT * INTO i FROM s3_canonry_intent WHERE (workspace_id,project_id,import_id,id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S3b intent missing'; END IF;
 PERFORM s3_canonry_claim(i.workspace_id,i.project_id,i.import_id,i.attempt);
 IF NEW.outcome='COMPLETE' AND (NEW.raw_response_bytes>i.reserved_body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>i.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S3b response exceeded reservation'; END IF;
 NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3b_response_insert BEFORE INSERT ON s3_canonry_response FOR EACH ROW EXECUTE FUNCTION s3b_response_guard();
CREATE FUNCTION s3b_shape(j jsonb,keys text[]) RETURNS boolean IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT CASE WHEN jsonb_typeof(j)='object' THEN (SELECT count(*) FROM jsonb_object_keys(j))=cardinality(keys) AND j ?& keys ELSE false END; $$;
CREATE FUNCTION s3b_count(j jsonb,k text,nullable boolean DEFAULT false) RETURNS bigint IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE x jsonb:=j->k;DECLARE t text;BEGIN IF x='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 t=j->>k;IF jsonb_typeof(x) IS DISTINCT FROM 'number' OR t IS NULL OR t !~ '^[0-9]{1,10}$' OR t::bigint>2147483647 THEN RAISE EXCEPTION 'S3b invalid normalized count'; END IF;RETURN t::bigint;END; $$;
CREATE FUNCTION s3b_bool(j jsonb,k text,nullable boolean DEFAULT false) RETURNS boolean IMMUTABLE LANGUAGE plpgsql AS $$ BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S3b invalid normalized boolean'; END IF;RETURN (j->>k)::boolean;END; $$;
CREATE FUNCTION s3b_token(j jsonb,k text,maxlen int,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR length(t)>maxlen OR t !~ '^[A-Za-z0-9._:+/-]+$' OR t LIKE '%://%' OR t LIKE '/%' THEN RAISE EXCEPTION 'S3b invalid normalized token'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3b_sha(j jsonb,k text,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR t !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'S3b invalid normalized digest'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3b_time(j jsonb,k text,nullable boolean DEFAULT false) RETURNS timestamptz LANGUAGE plpgsql AS $$
DECLARE t timestamptz;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR (j->>k) !~ '^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$' THEN RAISE EXCEPTION 'S3b invalid normalized time'; END IF;t:=(j->>k)::timestamptz;IF NOT isfinite(t) THEN RAISE EXCEPTION 'S3b invalid timestamp'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3b_score(j jsonb,k text) RETURNS numeric IMMUTABLE LANGUAGE plpgsql AS $$ DECLARE n numeric;BEGIN IF j->k='null'::jsonb THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' THEN RAISE EXCEPTION 'S3b invalid score'; END IF;n:=(j->>k)::numeric;IF n<0 OR n>100 THEN RAISE EXCEPTION 'S3b invalid score range'; END IF;RETURN n;END; $$;
CREATE FUNCTION s3b_coverage(j jsonb,returned int,batches int) RETURNS void LANGUAGE plpgsql AS $$
DECLARE st text;DECLARE n bigint;BEGIN IF NOT s3b_shape(j,ARRAY['state','total','returned']) THEN RAISE EXCEPTION 'S3b coverage shape'; END IF;
 st=s3b_token(j,'state',32);n=s3b_count(j,'total',true);IF s3b_count(j,'returned')<>returned OR n IS NOT NULL AND returned>n OR st NOT IN ('COMPLETE_RETAINED','PARTIAL_LIMIT','UNAVAILABLE') OR (st='COMPLETE_RETAINED' AND n IS DISTINCT FROM returned::bigint) OR (st='PARTIAL_LIMIT' AND (batches<>5 OR n IS NULL OR n<=returned)) OR (n IS NULL AND returned<>0) THEN RAISE EXCEPTION 'S3b invalid list coverage'; END IF;END; $$;
CREATE FUNCTION s3b_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_canonry_import%ROWTYPE;DECLARE q jsonb:=NEW.receipt;DECLARE score jsonb;DECLARE crawl jsonb;DECLARE row jsonb;DECLARE ic jsonb;DECLARE src jsonb;DECLARE actual record;DECLARE idx int:=0;DECLARE page_batches int;DECLARE issue_batches int;DECLARE total_intents int;DECLARE fetched timestamptz;DECLARE at timestamptz;DECLARE next_at timestamptz;DECLARE has_crawl boolean;DECLARE has_details boolean;DECLARE complete_crawl boolean;DECLARE has_score boolean;DECLARE hist boolean;DECLARE t text;DECLARE n bigint;DECLARE seen text[]:='{}';DECLARE normalized bytea;
BEGIN
 r:=s3_canonry_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S3b result binding/authority mismatch'; END IF;
 IF NOT s3b_shape(q,ARRAY['workspaceId','projectId','connectorId','runId','sourceVersion','revision','providerProjectId','providerProjectName','providerRunId','runStatus','fetchedAt','score','crawl','pageCoverage','pages','issueListCoverage','issueCoverage','issues','sources']) OR
   ROW(q->>'workspaceId',q->>'projectId',q->>'connectorId',q->>'runId',q->>'sourceVersion',q->>'revision',q->>'providerProjectId',q->>'providerProjectName',q->>'providerRunId') IS DISTINCT FROM
   ROW(r.workspace_id::text,r.project_id::text,r.connector_id::text,r.id::text,r.source_version,'canonry-readiness-v1',r.provider_project_id,r.provider_project_name,r.provider_run_id) OR q->>'runStatus' NOT IN ('COMPLETED','PARTIAL') THEN RAISE EXCEPTION 'S3b receipt identity/shape'; END IF;
 fetched:=s3b_time(q,'fetchedAt');IF fetched<r.started_at OR fetched>clock_timestamp() OR fetched>r.started_at+interval '60 seconds' THEN RAISE EXCEPTION 'S3b receipt time'; END IF;
 SELECT count(*)::int,count(*) FILTER(WHERE endpoint='PAGES')::int,count(*) FILTER(WHERE endpoint='ISSUES')::int INTO total_intents,page_batches,issue_batches FROM s3_canonry_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF jsonb_typeof(q->'sources')<>'array' OR jsonb_array_length(q->'sources')<>total_intents OR total_intents NOT BETWEEN 4 AND 14 OR NOT EXISTS(SELECT 1 FROM s3_canonry_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=total_intents AND endpoint='PROJECT_RECHECK') THEN RAISE EXCEPTION 'S3b final project recheck required'; END IF;
 FOR actual IN SELECT i.sequence,i.endpoint,i.request_sha256,i.issued_at,c.outcome,c.raw_response_sha256,c.raw_response_bytes,c.observed_at,lead(i.issued_at) OVER(ORDER BY i.sequence) AS next_at FROM s3_canonry_intent i LEFT JOIN s3_canonry_response c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=NEW.workspace_id AND i.import_id=NEW.import_id ORDER BY i.sequence LOOP
   src=q->'sources'->idx;idx=idx+1;IF NOT s3b_shape(src,ARRAY['endpoint','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']) OR actual.outcome IS DISTINCT FROM 'COMPLETE' OR ROW(src->>'endpoint',s3b_sha(src,'requestSha256'),s3b_sha(src,'rawResponseSha256'),s3b_count(src,'rawResponseBytes')) IS DISTINCT FROM ROW(actual.endpoint::text,actual.request_sha256::text,actual.raw_response_sha256::text,actual.raw_response_bytes::bigint) THEN RAISE EXCEPTION 'S3b ordered source evidence mismatch'; END IF;
   at:=s3b_time(src,'fetchedAt');IF at<actual.observed_at OR at>fetched OR (actual.next_at IS NOT NULL AND at>actual.next_at) THEN RAISE EXCEPTION 'S3b source observation order'; END IF;
 END LOOP;
 score=q->'score';crawl=q->'crawl';
 IF NOT s3b_shape(score,ARRAY['hasData','aggregateScore','auditedAt','pagesDiscovered','pagesAudited','pagesSkipped','pagesErrored','historicalDomainVerified']) OR NOT s3b_shape(crawl,ARRAY['hasCrawlData','complete','termination','detailsAvailable','schemaVersion','engineVersion','pagesDiscovered','pagesFetched','pagesEligible','findings','inventoryTotal']) THEN RAISE EXCEPTION 'S3b summary shape'; END IF;
 has_score:=s3b_bool(score,'hasData');hist:=s3b_bool(score,'historicalDomainVerified');at:=s3b_time(score,'auditedAt',true);PERFORM s3b_count(score,'pagesDiscovered');PERFORM s3b_count(score,'pagesSkipped');PERFORM s3b_count(score,'pagesErrored');n:=s3b_count(score,'pagesAudited');PERFORM s3b_score(score,'aggregateScore');
 IF (NOT has_score AND (n<>0 OR at IS NOT NULL OR score->'aggregateScore'<>'null'::jsonb)) OR (has_score AND hist AND (n=0 OR at IS NULL OR score->'aggregateScore'='null'::jsonb)) OR (NOT hist AND score->'aggregateScore'<>'null'::jsonb) OR at>fetched THEN RAISE EXCEPTION 'S3b historical score mismatch'; END IF;
 has_crawl:=s3b_bool(crawl,'hasCrawlData');complete_crawl:=s3b_bool(crawl,'complete');has_details:=s3b_bool(crawl,'detailsAvailable');t:=s3b_token(crawl,'termination',64,true);PERFORM s3b_token(crawl,'schemaVersion',128,true);PERFORM s3b_token(crawl,'engineVersion',128,true);PERFORM s3b_count(crawl,'pagesDiscovered');PERFORM s3b_count(crawl,'pagesFetched');PERFORM s3b_count(crawl,'pagesEligible');PERFORM s3b_count(crawl,'findings');n:=s3b_count(crawl,'inventoryTotal',true);
 IF (NOT has_crawl AND (complete_crawl OR has_details OR t IS NOT NULL OR n IS NOT NULL OR page_batches<>0 OR issue_batches<>0)) OR (has_crawl AND issue_batches=0) OR (has_crawl AND has_details AND page_batches=0) OR (NOT has_details AND page_batches<>0) OR (n IS NOT NULL AND NOT has_details) OR (complete_crawl AND (q->>'runStatus'='PARTIAL' OR t IS DISTINCT FROM 'complete')) THEN RAISE EXCEPTION 'S3b crawl/endpoint coverage mismatch'; END IF;
 IF jsonb_typeof(q->'pages')<>'array' OR jsonb_array_length(q->'pages')>500 OR jsonb_typeof(q->'issues')<>'array' OR jsonb_array_length(q->'issues')>125 OR jsonb_array_length(q->'pages')>page_batches*100 OR jsonb_array_length(q->'issues')>issue_batches*25 THEN RAISE EXCEPTION 'S3b retained row cap'; END IF;
 PERFORM s3b_coverage(q->'pageCoverage',jsonb_array_length(q->'pages'),page_batches);PERFORM s3b_coverage(q->'issueListCoverage',jsonb_array_length(q->'issues'),issue_batches);
 IF q->'pageCoverage'->>'state'='COMPLETE_RETAINED' AND (n IS NULL OR n IS DISTINCT FROM s3b_count(q->'pageCoverage','total',true)) THEN RAISE EXCEPTION 'S3b retained inventory mismatch'; END IF;
 FOR row IN SELECT value FROM jsonb_array_elements(q->'pages') LOOP
   IF NOT s3b_shape(row,ARRAY['nodeKeySha256','urlSha256','sameDomain','fetchState','httpStatus','indexabilityState','auditState','auditScore','inventoryEligible','healthState','healthReason','canonicalSameUrl']) THEN RAISE EXCEPTION 'S3b page shape'; END IF;
   t:=s3b_sha(row,'nodeKeySha256');IF t=ANY(seen) THEN RAISE EXCEPTION 'S3b duplicate page identity'; END IF;seen=array_append(seen,t);PERFORM s3b_sha(row,'urlSha256');PERFORM s3b_bool(row,'sameDomain');PERFORM s3b_token(row,'fetchState',64);n:=s3b_count(row,'httpStatus',true);IF n IS NOT NULL AND n NOT BETWEEN 100 AND 599 THEN RAISE EXCEPTION 'S3b invalid page status'; END IF;
   PERFORM s3b_token(row,'indexabilityState',64);PERFORM s3b_token(row,'auditState',64);PERFORM s3b_score(row,'auditScore');PERFORM s3b_bool(row,'inventoryEligible');PERFORM s3b_token(row,'healthState',64);PERFORM s3b_token(row,'healthReason',128,true);PERFORM s3b_bool(row,'canonicalSameUrl',true);
 END LOOP;
 seen='{}';
 FOR row IN SELECT value FROM jsonb_array_elements(q->'issues') LOOP
   IF NOT s3b_shape(row,ARRAY['idSha256','stableIdentity','code','source','severity','factorId','findingType','disposition','affectedPages','exampleUrlSha256','examplesTruncated']) THEN RAISE EXCEPTION 'S3b issue shape'; END IF;
   t:=s3b_sha(row,'idSha256');IF t=ANY(seen) THEN RAISE EXCEPTION 'S3b duplicate issue identity'; END IF;seen=array_append(seen,t);PERFORM s3b_bool(row,'stableIdentity');PERFORM s3b_token(row,'code',256);PERFORM s3b_token(row,'factorId',256,true);
   IF s3b_token(row,'source',32) NOT IN ('PAGE_FINDING','CROSS_PAGE','CRITICAL_DEFECT') OR s3b_token(row,'severity',32,true) NOT IN ('CRITICAL','WARNING') OR s3b_token(row,'findingType',32) NOT IN ('FOUND','MISSING','INFO','TIMEOUT','UNREACHABLE') OR s3b_token(row,'disposition',32) NOT IN ('ACTIONABLE','ADVISORY','UNVERIFIED','INFORMATIONAL') THEN RAISE EXCEPTION 'S3b issue enum'; END IF;
   n:=s3b_count(row,'affectedPages');IF jsonb_typeof(row->'exampleUrlSha256')<>'array' OR jsonb_array_length(row->'exampleUrlSha256')>least(3,n) OR EXISTS(SELECT 1 FROM jsonb_array_elements(row->'exampleUrlSha256') e WHERE jsonb_typeof(e)<>'string' OR e#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S3b issue example shape'; END IF;PERFORM s3b_bool(row,'examplesTruncated');
 END LOOP;
 ic=q->'issueCoverage';IF NOT has_crawl THEN IF ic IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3b no crawl issue evidence'; END IF;ELSE
   IF NOT s3b_shape(ic,ARRAY['state','pageFindings','crossPage','auditedPages','pagesWithFindingEvidence','pagesWithoutFindingEvidence','omittedFindings','attemptIdSha256','observedAt']) THEN RAISE EXCEPTION 'S3b issue coverage shape'; END IF;
   t:=s3b_token(ic,'state',32);IF t NOT IN ('UNAVAILABLE','PARTIAL','AVAILABLE') OR s3b_token(ic,'pageFindings',32) NOT IN ('AVAILABLE','PARTIAL','UNAVAILABLE') OR s3b_token(ic,'crossPage',32) NOT IN ('AVAILABLE','UNAVAILABLE') OR s3b_count(ic,'pagesWithFindingEvidence')+s3b_count(ic,'pagesWithoutFindingEvidence')>s3b_count(ic,'auditedPages') THEN RAISE EXCEPTION 'S3b issue evidence coverage'; END IF;
   n:=s3b_count(ic,'omittedFindings');at:=s3b_time(ic,'observedAt',true);PERFORM s3b_sha(ic,'attemptIdSha256',true);IF at>fetched OR (t='AVAILABLE' AND (NOT complete_crawl OR ic->>'pageFindings'<>'AVAILABLE' OR ic->>'crossPage'<>'AVAILABLE' OR n<>0 OR s3b_count(ic,'pagesWithoutFindingEvidence')<>0 OR at IS NULL OR ic->'attemptIdSha256'='null'::jsonb)) THEN RAISE EXCEPTION 'S3b issue evidence incomplete'; END IF;
 END IF;
 normalized=convert_to(jsonb_build_object('bindingSha256',NEW.binding_sha256,'receipt',q,'authorizesMetricPass',false)::text,'UTF8');IF octet_length(normalized)>1048576 THEN RAISE EXCEPTION 'S3b normalized receipt size limit'; END IF;
 NEW.normalized_sha256=encode(sha256(normalized),'hex');NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3b_result_insert BEFORE INSERT ON s3_canonry_result FOR EACH ROW EXECUTE FUNCTION s3b_result_guard();
CREATE FUNCTION s3b_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NOT EXISTS(SELECT 1 FROM s3_canonry_import r JOIN s3_canonry_event e ON (e.workspace_id,e.import_id)=(r.workspace_id,r.id) WHERE (r.workspace_id,r.id)=(NEW.workspace_id,NEW.import_id) AND r.status='COMPLETED' AND e.event='COMPLETED' AND e.attempt=NEW.attempt) THEN RAISE EXCEPTION 'S3b result/status/event atomicity'; END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s3b_result_commit AFTER INSERT ON s3_canonry_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3b_result_commit();
