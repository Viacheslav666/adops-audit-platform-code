-- S3c OpenSEO v0.1.37 read-existing graph. Separate from S3a and live audit.
CREATE TABLE s3_openseo_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,connector_id uuid NOT NULL,
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),config_version_id uuid NOT NULL,
 provider_project_id varchar(128) NOT NULL CHECK(provider_project_id ~ '^[A-Za-z0-9_-]{1,128}$'),expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 provider_audit_id varchar(128) NOT NULL CHECK(provider_audit_id ~ '^[A-Za-z0-9_-]{1,128}$' AND lower(provider_audit_id)<>'latest'),
 source_version varchar(12) NOT NULL DEFAULT 'v0.1.37' CHECK(source_version='v0.1.37'),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),lease_until timestamptz,
 reason varchar(40) CHECK(reason IN ('SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','INCONSISTENT_PAGINATION','MCP_ERROR','AUDIT_CHANGED','AUDIT_NOT_COMPLETED','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR','CANCELLED')),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK((status='QUEUED' AND attempt=0 AND started_at IS NULL AND finished_at IS NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status='RUNNING' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NULL AND lease_until IS NOT NULL AND reason IS NULL) OR
 (status='COMPLETED' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status IN ('FAILED','CANCELLED') AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NOT NULL))
);
CREATE UNIQUE INDEX s3c_one_active_import ON s3_openseo_import(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX s3c_import_history ON s3_openseo_import(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s3_openseo_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,event varchar(16) NOT NULL CHECK(event IN ('QUEUED','CLAIMED','READ_RESERVED','COMPLETED','FAILED','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,import_id,event),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_openseo_import(workspace_id,project_id,id)
);
CREATE TABLE s3_openseo_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 sequence int NOT NULL CHECK(sequence BETWEEN 1 AND 12),endpoint varchar(16) NOT NULL CHECK(endpoint IN ('LIST','PAGES','ISSUES','RECHECK')),
 tool varchar(32) NOT NULL CHECK(tool IN ('LIST_SITE_AUDITS','GET_AUDIT_PAGES','GET_AUDIT_ISSUES')),page int CHECK(page BETWEEN 1 AND 5), connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 method varchar(4) NOT NULL DEFAULT 'POST' CHECK(method='POST'),reserved_body_bytes int NOT NULL CHECK(reserved_body_bytes BETWEEN 1 AND 1048576),timeout_ms int NOT NULL CHECK(timeout_ms BETWEEN 1 AND 10000),issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),deadline_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,import_id,id),UNIQUE(workspace_id,import_id,sequence),UNIQUE(workspace_id,import_id,endpoint,request_sha256),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_openseo_import(workspace_id,project_id,id),CHECK(deadline_at>issued_at AND deadline_at<=issued_at+interval '10 seconds')
);
CREATE TABLE s3_openseo_response (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,intent_id uuid NOT NULL,outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),
 raw_response_sha256 varchar(64) CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),raw_response_bytes int CHECK(raw_response_bytes BETWEEN 0 AND 1048576),observed_at timestamptz,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,import_id,intent_id) REFERENCES s3_openseo_intent(workspace_id,project_id,import_id,id),
 CHECK((outcome='COMPLETE' AND raw_response_sha256 IS NOT NULL AND raw_response_bytes IS NOT NULL AND observed_at IS NOT NULL AND isfinite(observed_at)) OR
 (outcome<>'COMPLETE' AND raw_response_sha256 IS NULL AND raw_response_bytes IS NULL AND observed_at IS NULL))
);
CREATE TABLE s3_openseo_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 PRIMARY KEY(workspace_id,import_id),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_openseo_import(workspace_id,project_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_openseo_import','s3_openseo_event','s3_openseo_intent','s3_openseo_response','s3_openseo_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3c_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t='s3_openseo_import' THEN EXECUTE format('CREATE TRIGGER s3c_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3c_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s3_openseo_binding_gate(b text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.openseo_enabled',true) IS DISTINCT FROM 'on' OR current_setting('adops.openseo_binding_sha256',true) IS DISTINCT FROM b THEN RAISE EXCEPTION 'S3c current admin binding required'; END IF;
END; $$;
CREATE FUNCTION s3_openseo_current(r s3_openseo_import) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s3_openseo_binding_gate(r.binding_sha256);
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=r.workspace_id AND principal=r.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3c import owner revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(r.workspace_id,r.project_id,r.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/')=r.expected_domain) THEN RAISE EXCEPTION 'S3c import config stale or domain mismatch'; END IF;
END; $$;
CREATE FUNCTION s3_openseo_request_digest(r s3_openseo_import) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'configVersionId',r.config_version_id,'providerProjectId',r.provider_project_id,'expectedDomain',r.expected_domain,'providerAuditId',r.provider_audit_id,'sourceVersion',r.source_version,'owner',r.created_by)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s3_openseo_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);PERFORM s3_openseo_current(NEW);
   IF NEW.status<>'QUEUED' OR NEW.attempt<>0 THEN RAISE EXCEPTION 'S3c import must start queued'; END IF;
   IF (SELECT count(*) FROM s3_openseo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S3c import history limit'; END IF;
   IF (SELECT count(*) FROM s3_openseo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3c import rate limit'; END IF;
   NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;NEW.lease_until=NULL;NEW.reason=NULL;NEW.request_sha256=s3_openseo_request_digest(NEW);RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.connector_id,NEW.binding_sha256,NEW.config_version_id,NEW.provider_project_id,NEW.expected_domain,NEW.provider_audit_id,NEW.source_version,NEW.created_by,NEW.idem_key,NEW.request_sha256,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.connector_id,OLD.binding_sha256,OLD.config_version_id,OLD.provider_project_id,OLD.expected_domain,OLD.provider_audit_id,OLD.source_version,OLD.created_by,OLD.idem_key,OLD.request_sha256,OLD.created_at) THEN RAISE EXCEPTION 'S3c immutable import identity'; END IF;
 IF OLD.status IN ('COMPLETED','FAILED','CANCELLED') THEN RAISE EXCEPTION 'S3c terminal import immutable'; END IF;
 IF OLD.status='QUEUED' AND NEW.status='RUNNING' THEN
   PERFORM s3_openseo_current(OLD);NEW.attempt=1;NEW.started_at=clock_timestamp();NEW.lease_until=NEW.started_at+interval '90 seconds';NEW.finished_at=NULL;NEW.reason=NULL;
 ELSIF OLD.status='RUNNING' AND NEW.status='COMPLETED' THEN
   PERFORM s3_openseo_current(OLD);
   IF OLD.lease_until<=clock_timestamp() OR OLD.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_openseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id AND attempt=OLD.attempt) THEN RAISE EXCEPTION 'S3c completed result/fence required'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason=NULL;
 ELSIF NEW.status='CANCELLED' THEN
   IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.openseo_actor',true) AND role='OWNER') OR EXISTS(SELECT 1 FROM s3_openseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) THEN RAISE EXCEPTION 'S3c cancellation requires OWNER and no result'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason='CANCELLED';
 ELSIF NEW.status='FAILED' THEN
   IF EXISTS(SELECT 1 FROM s3_openseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) OR NEW.reason IS NULL OR NEW.reason='CANCELLED' THEN RAISE EXCEPTION 'S3c failed result forbidden'; END IF;
   IF NEW.reason='LEASE_EXPIRED' AND (OLD.status<>'RUNNING' OR OLD.lease_until>clock_timestamp()) THEN RAISE EXCEPTION 'S3c lease not expired'; END IF;
   IF NEW.reason='CONFIG_STALE' AND EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(OLD.workspace_id,OLD.project_id,OLD.config_version_id)) THEN RAISE EXCEPTION 'S3c config current'; END IF;
   IF NEW.reason='OWNER_REVOKED' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3c owner current'; END IF;
   IF NEW.reason='BINDING_STALE' AND current_setting('adops.openseo_binding_sha256',true) IS NOT DISTINCT FROM OLD.binding_sha256 THEN RAISE EXCEPTION 'S3c binding current'; END IF;
   IF NEW.reason NOT IN ('LEASE_EXPIRED','CONFIG_STALE','OWNER_REVOKED','BINDING_STALE') AND (OLD.status<>'RUNNING' OR OLD.lease_until<=clock_timestamp()) THEN RAISE EXCEPTION 'S3c failure requires active attempt'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S3c invalid import transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s3c_import_guard BEFORE INSERT OR UPDATE ON s3_openseo_import FOR EACH ROW EXECUTE FUNCTION s3_openseo_import_guard();
CREATE FUNCTION s3_openseo_status_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s3_openseo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END,NEW.attempt);RETURN NULL;
END; $$;
CREATE TRIGGER s3c_import_event AFTER INSERT OR UPDATE ON s3_openseo_import FOR EACH ROW EXECUTE FUNCTION s3_openseo_status_event();
CREATE FUNCTION s3_openseo_claim(w uuid,p uuid,i uuid,a bigint) RETURNS s3_openseo_import LANGUAGE plpgsql AS $$
DECLARE r s3_openseo_import%ROWTYPE; BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO r FROM s3_openseo_import WHERE (workspace_id,project_id,id)=(w,p,i) FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR r.attempt<>a OR r.lease_until IS NULL OR r.lease_until<=clock_timestamp() OR r.started_at+interval '60 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_openseo_event WHERE workspace_id=w AND import_id=i AND event='CLAIMED' AND attempt=a) THEN RAISE EXCEPTION 'S3c stale import attempt'; END IF;
 PERFORM s3_openseo_current(r);RETURN r;
END; $$;
CREATE FUNCTION s3c_body_used(w uuid,i uuid) RETURNS bigint LANGUAGE sql STABLE AS $$ SELECT coalesce(sum(CASE WHEN r.outcome='COMPLETE' THEN r.raw_response_bytes ELSE q.reserved_body_bytes END),0) FROM s3_openseo_intent q LEFT JOIN s3_openseo_response r ON (r.workspace_id,r.intent_id)=(q.workspace_id,q.id) WHERE q.workspace_id=w AND q.import_id=i; $$;
CREATE FUNCTION s3c_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_openseo_import%ROWTYPE;DECLARE prior s3_openseo_intent%ROWTYPE;DECLARE n int;BEGIN
 r:=s3_openseo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) THEN RAISE EXCEPTION 'S3c exact binding required'; END IF;
 SELECT count(*)::int INTO n FROM s3_openseo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF NEW.sequence<>n+1 OR n>=12 OR s3c_body_used(NEW.workspace_id,NEW.import_id)+NEW.reserved_body_bytes>4194304 THEN RAISE EXCEPTION 'S3c sequence/body quota'; END IF;
 IF n=0 THEN IF NEW.endpoint<>'LIST' THEN RAISE EXCEPTION 'S3c initial LIST required'; END IF;
 ELSE
   SELECT * INTO prior FROM s3_openseo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=n;
   IF NOT EXISTS(SELECT 1 FROM s3_openseo_response r2 WHERE r2.workspace_id=NEW.workspace_id AND r2.intent_id=prior.id AND r2.outcome='COMPLETE') THEN RAISE EXCEPTION 'S3c prior successful response required'; END IF;
   IF NOT ((prior.endpoint='LIST' AND NEW.endpoint='PAGES') OR (prior.endpoint='PAGES' AND NEW.endpoint IN ('PAGES','ISSUES')) OR (prior.endpoint='ISSUES' AND NEW.endpoint IN ('ISSUES','RECHECK'))) THEN RAISE EXCEPTION 'S3c invalid endpoint transition'; END IF;
 END IF;
 IF NEW.endpoint IN ('PAGES','ISSUES') THEN
   IF NEW.page IS NULL OR NEW.page<>(SELECT count(*)+1 FROM s3_openseo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND endpoint=NEW.endpoint) OR NEW.page>5 OR NEW.tool IS DISTINCT FROM (CASE NEW.endpoint WHEN 'PAGES' THEN 'GET_AUDIT_PAGES' ELSE 'GET_AUDIT_ISSUES' END) THEN RAISE EXCEPTION 'S3c pagination quota/tool'; END IF;
 ELSE IF NEW.page IS NOT NULL OR NEW.tool<>'LIST_SITE_AUDITS' THEN RAISE EXCEPTION 'S3c exact list tool'; END IF; END IF;
 -- Canonical fixed JSON wire; all identifiers constrained ASCII. DB independently binds physical intent to exact bytes.
 IF NEW.request_sha256<>encode(sha256(convert_to('{"jsonrpc":"2.0","id":'||NEW.sequence||',"method":"tools/call","params":{"name":"'|| CASE NEW.tool WHEN 'LIST_SITE_AUDITS' THEN 'list_site_audits' WHEN 'GET_AUDIT_PAGES' THEN 'get_audit_pages' ELSE 'get_audit_issues' END ||'","arguments":{"projectId":"'||r.provider_project_id||'"'||CASE WHEN NEW.page IS NULL THEN '' ELSE ',"auditId":"'||r.provider_audit_id||'","page":'||NEW.page||',"limit":100'||CASE WHEN NEW.endpoint='PAGES' THEN ',"sort":"url","order":"asc"' ELSE '' END END||'}}}','UTF8')),'hex') THEN RAISE EXCEPTION 'S3c exact request digest'; END IF;
 NEW.issued_at=clock_timestamp();NEW.deadline_at=least(r.started_at+interval '60 seconds',NEW.issued_at+NEW.timeout_ms*interval '1 millisecond');RETURN NEW;
END; $$;
CREATE TRIGGER s3c_intent_insert BEFORE INSERT ON s3_openseo_intent FOR EACH ROW EXECUTE FUNCTION s3c_intent_guard();
CREATE FUNCTION s3c_intent_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.sequence=1 THEN INSERT INTO s3_openseo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.import_id,'READ_RESERVED',NEW.attempt);END IF;RETURN NULL;END; $$;
CREATE TRIGGER s3c_first_intent_event AFTER INSERT ON s3_openseo_intent FOR EACH ROW EXECUTE FUNCTION s3c_intent_event();
CREATE FUNCTION s3c_response_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_openseo_intent%ROWTYPE;BEGIN
 SELECT * INTO i FROM s3_openseo_intent WHERE (workspace_id,project_id,import_id,id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S3c intent missing'; END IF;
 PERFORM s3_openseo_claim(i.workspace_id,i.project_id,i.import_id,i.attempt);
 IF NEW.outcome='COMPLETE' AND (NEW.raw_response_bytes>i.reserved_body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>i.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S3c response exceeded reservation'; END IF;
 NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3c_response_insert BEFORE INSERT ON s3_openseo_response FOR EACH ROW EXECUTE FUNCTION s3c_response_guard();
CREATE FUNCTION s3c_shape(j jsonb,keys text[]) RETURNS boolean IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT CASE WHEN jsonb_typeof(j)='object' THEN (SELECT count(*) FROM jsonb_object_keys(j))=cardinality(keys) AND j ?& keys ELSE false END; $$;
CREATE FUNCTION s3c_count(j jsonb,k text,nullable boolean DEFAULT false) RETURNS bigint IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE x jsonb:=j->k;DECLARE t text;BEGIN IF x='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 t=j->>k;IF jsonb_typeof(x) IS DISTINCT FROM 'number' OR t IS NULL OR t !~ '^[0-9]{1,10}$' OR t::bigint>2147483647 THEN RAISE EXCEPTION 'S3c invalid normalized count'; END IF;RETURN t::bigint;END; $$;
CREATE FUNCTION s3c_bool(j jsonb,k text,nullable boolean DEFAULT false) RETURNS boolean IMMUTABLE LANGUAGE plpgsql AS $$ BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S3c invalid normalized boolean'; END IF;RETURN (j->>k)::boolean;END; $$;
CREATE FUNCTION s3c_token(j jsonb,k text,maxlen int,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR length(t)>maxlen OR t !~ '^[A-Za-z0-9._:+/-]+$' OR t LIKE '%://%' OR t LIKE '/%' THEN RAISE EXCEPTION 'S3c invalid normalized token'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3c_sha(j jsonb,k text,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR t !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'S3c invalid normalized digest'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3c_time(j jsonb,k text,nullable boolean DEFAULT false) RETURNS timestamptz LANGUAGE plpgsql AS $$
DECLARE t timestamptz;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR (j->>k) !~ '^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$' THEN RAISE EXCEPTION 'S3c invalid normalized time'; END IF;t:=(j->>k)::timestamptz;IF NOT isfinite(t) THEN RAISE EXCEPTION 'S3c invalid timestamp'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3c_score(j jsonb,k text) RETURNS numeric IMMUTABLE LANGUAGE plpgsql AS $$ DECLARE n numeric;BEGIN IF j->k='null'::jsonb THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' THEN RAISE EXCEPTION 'S3c invalid score'; END IF;n:=(j->>k)::numeric;IF n<0 OR n>100 THEN RAISE EXCEPTION 'S3c invalid score range'; END IF;RETURN n;END; $$;
CREATE FUNCTION s3c_coverage(j jsonb,returned int,batches int) RETURNS void LANGUAGE plpgsql AS $$
DECLARE st text;DECLARE n bigint;BEGIN IF NOT s3c_shape(j,ARRAY['state','total','returned']) THEN RAISE EXCEPTION 'S3c coverage shape'; END IF;
 st=s3c_token(j,'state',32);n=s3c_count(j,'total',true);IF s3c_count(j,'returned')<>returned OR n IS NOT NULL AND returned>n OR st NOT IN ('COMPLETE_RETAINED','PARTIAL_LIMIT','UNAVAILABLE') OR (st='COMPLETE_RETAINED' AND (n IS DISTINCT FROM returned::bigint OR batches<>greatest(1,(returned+99)/100))) OR (st='PARTIAL_LIMIT' AND (batches<>5 OR returned<>500 OR n IS NULL OR n<=returned)) OR (n IS NULL AND returned<>0) THEN RAISE EXCEPTION 'S3c invalid list coverage'; END IF;END; $$;
CREATE FUNCTION s3c_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_openseo_import%ROWTYPE;DECLARE q jsonb:=NEW.receipt;DECLARE m jsonb;DECLARE row jsonb;DECLARE src jsonb;DECLARE actual record;DECLARE idx int:=0;DECLARE page_batches int;DECLARE issue_batches int;DECLARE total_intents int;DECLARE at timestamptz;DECLARE t text;DECLARE n bigint;DECLARE seen text[]:='{}';DECLARE normalized bytea;DECLARE sum_count bigint:=0;DECLARE expected_count bigint;DECLARE actual_count bigint;DECLARE stop_types text[]:='{}';
BEGIN
 r:=s3_openseo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S3c result binding/authority mismatch'; END IF;
 IF NOT s3c_shape(q,ARRAY['workspaceId','projectId','connectorId','runId','sourceVersion','revision','providerProjectId','providerAuditId','metadata','auditCoverage','crawlStopTypes','pagesCoverage','pages','issuesCoverage','summary','issues','sources']) OR
 ROW(q->>'workspaceId',q->>'projectId',q->>'connectorId',q->>'runId',q->>'sourceVersion',q->>'revision',q->>'providerProjectId',q->>'providerAuditId') IS DISTINCT FROM ROW(r.workspace_id::text,r.project_id::text,r.connector_id::text,r.id::text,r.source_version,'openseo-stored-audit-v1',r.provider_project_id,r.provider_audit_id) THEN RAISE EXCEPTION 'S3c receipt shape/identity'; END IF;
 SELECT count(*)::int,count(*) FILTER(WHERE endpoint='PAGES')::int,count(*) FILTER(WHERE endpoint='ISSUES')::int INTO total_intents,page_batches,issue_batches FROM s3_openseo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF jsonb_typeof(q->'sources')<>'array' OR jsonb_array_length(q->'sources')<>total_intents OR total_intents NOT BETWEEN 4 AND 12 OR page_batches<1 OR issue_batches<1 OR NOT EXISTS(SELECT 1 FROM s3_openseo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=total_intents AND endpoint='RECHECK') THEN RAISE EXCEPTION 'S3c final recheck required'; END IF;
 FOR actual IN SELECT i.sequence,i.endpoint,i.tool,i.request_sha256,c.outcome,c.raw_response_sha256,c.raw_response_bytes,c.observed_at FROM s3_openseo_intent i LEFT JOIN s3_openseo_response c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=NEW.workspace_id AND i.import_id=NEW.import_id ORDER BY i.sequence LOOP
 src=q->'sources'->idx;idx=idx+1;IF NOT s3c_shape(src,ARRAY['phase','tool','ordinal','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']) OR actual.outcome IS DISTINCT FROM 'COMPLETE' OR ROW(src->>'phase',src->>'tool',s3c_count(src,'ordinal'),s3c_sha(src,'requestSha256'),s3c_sha(src,'rawResponseSha256'),s3c_count(src,'rawResponseBytes'),s3c_time(src,'fetchedAt')) IS DISTINCT FROM ROW(actual.endpoint::text,actual.tool::text,actual.sequence::bigint,actual.request_sha256::text,actual.raw_response_sha256::text,actual.raw_response_bytes::bigint,actual.observed_at) THEN RAISE EXCEPTION 'S3c ordered source evidence mismatch'; END IF;
 END LOOP;
 m=q->'metadata';IF NOT s3c_shape(m,ARRAY['auditId','startUrlSha256','status','trigger','scheduledFor','startedAt','completedAt','pagesCrawled','pagesTotal','ranLighthouse','renderedJavaScript']) OR m->>'auditId' IS DISTINCT FROM r.provider_audit_id OR m->>'status' IS DISTINCT FROM 'COMPLETED' THEN RAISE EXCEPTION 'S3c completed historical audit required'; END IF;
 PERFORM s3c_sha(m,'startUrlSha256');PERFORM s3c_token(m,'trigger',64);PERFORM s3c_time(m,'scheduledFor',true);IF s3c_time(m,'completedAt')<s3c_time(m,'startedAt') OR s3c_time(m,'completedAt')>r.started_at THEN RAISE EXCEPTION 'S3c historical audit timestamps'; END IF;
 PERFORM s3c_count(m,'pagesCrawled');PERFORM s3c_count(m,'pagesTotal');PERFORM s3c_bool(m,'ranLighthouse');PERFORM s3c_bool(m,'renderedJavaScript');
 IF jsonb_typeof(q->'pages')<>'array' OR jsonb_array_length(q->'pages')>least(500,page_batches*100) OR jsonb_typeof(q->'issues')<>'array' OR jsonb_array_length(q->'issues')>least(500,issue_batches*100) OR jsonb_typeof(q->'summary')<>'array' OR jsonb_array_length(q->'summary')>1000 THEN RAISE EXCEPTION 'S3c retained row cap'; END IF;
 PERFORM s3c_coverage(q->'pagesCoverage',jsonb_array_length(q->'pages'),page_batches);PERFORM s3c_coverage(q->'issuesCoverage',jsonb_array_length(q->'issues'),issue_batches);
 IF q->'pagesCoverage'->>'state'='UNAVAILABLE' OR q->'issuesCoverage'->>'state'='UNAVAILABLE' THEN RAISE EXCEPTION 'S3c completed audit lists required'; END IF;
 FOR row IN SELECT value FROM jsonb_array_elements(q->'pages') LOOP
 IF NOT s3c_shape(row,ARRAY['idSha256','urlSha256','sameDomain','statusCode','fetchClass','indexable','crawlDepth','inSitemap','wordCount','h1Count','imagesTotal','imagesMissingAlt','internalLinks','responseTimeMs','missingTitle','hasTitle','hasMetaDescription']) THEN RAISE EXCEPTION 'S3c page shape'; END IF;
 t:=s3c_sha(row,'idSha256');IF t=ANY(seen) THEN RAISE EXCEPTION 'S3c duplicate page ID'; END IF;seen=array_append(seen,t);PERFORM s3c_sha(row,'urlSha256');PERFORM s3c_bool(row,'sameDomain');n:=s3c_count(row,'statusCode',true);IF n IS NOT NULL AND n NOT BETWEEN 100 AND 599 THEN RAISE EXCEPTION 'S3c invalid status'; END IF;
 IF s3c_token(row,'fetchClass',32) NOT IN ('OK','BLOCKED','RATE_LIMITED','ERROR') THEN RAISE EXCEPTION 'S3c invalid fetch class'; END IF;
 PERFORM s3c_bool(row,'indexable');PERFORM s3c_count(row,'crawlDepth',true);PERFORM s3c_bool(row,'inSitemap');PERFORM s3c_count(row,'wordCount');PERFORM s3c_count(row,'h1Count');IF s3c_count(row,'imagesMissingAlt')>s3c_count(row,'imagesTotal') THEN RAISE EXCEPTION 'S3c images count'; END IF;PERFORM s3c_count(row,'internalLinks');PERFORM s3c_count(row,'responseTimeMs',true);PERFORM s3c_bool(row,'missingTitle');PERFORM s3c_bool(row,'hasTitle',true);PERFORM s3c_bool(row,'hasMetaDescription',true);
 END LOOP;
 seen='{}';
 FOR row IN SELECT value FROM jsonb_array_elements(q->'summary') LOOP
 IF NOT s3c_shape(row,ARRAY['issueType','severity','count']) THEN RAISE EXCEPTION 'S3c issue summary shape'; END IF;
 t:=s3c_token(row,'issueType',128);IF t=ANY(seen) THEN RAISE EXCEPTION 'S3c duplicate summary type'; END IF;seen=array_append(seen,t);IF s3c_token(row,'severity',16) NOT IN ('CRITICAL','WARNING','INFO') THEN RAISE EXCEPTION 'S3c summary severity'; END IF;
 expected_count:=s3c_count(row,'count');IF expected_count=0 THEN RAISE EXCEPTION 'S3c empty summary'; END IF;sum_count:=sum_count+expected_count;
 SELECT count(*) INTO actual_count FROM jsonb_array_elements(q->'issues') e WHERE e->>'issueType'=t;
 IF actual_count>expected_count OR (q->'issuesCoverage'->>'state'='COMPLETE_RETAINED' AND actual_count<>expected_count) THEN RAISE EXCEPTION 'S3c issue summary mismatch'; END IF;
 IF t IN ('crawl-rate-limited','crawl-time-limit','crawl-credits-exhausted','crawl-page-limit') THEN stop_types=array_append(stop_types,t);END IF;
 END LOOP;
 IF sum_count IS DISTINCT FROM s3c_count(q->'issuesCoverage','total',true) THEN RAISE EXCEPTION 'S3c total mismatch'; END IF;
 FOR row IN SELECT value FROM jsonb_array_elements(q->'issues') LOOP
 IF NOT s3c_shape(row,ARRAY['issueType','severity','urlSha256','sameDomain']) OR NOT s3c_token(row,'issueType',128)=ANY(seen) OR s3c_token(row,'severity',16) NOT IN ('CRITICAL','WARNING','INFO') THEN RAISE EXCEPTION 'S3c issue row'; END IF;PERFORM s3c_sha(row,'urlSha256');PERFORM s3c_bool(row,'sameDomain');
 END LOOP;
 IF jsonb_typeof(q->'crawlStopTypes')<>'array' OR jsonb_array_length(q->'crawlStopTypes')<>cardinality(stop_types) OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(q->'crawlStopTypes') e WHERE NOT e=ANY(stop_types)) OR (SELECT count(DISTINCT e) FROM jsonb_array_elements_text(q->'crawlStopTypes') e)<>cardinality(stop_types) OR q->>'auditCoverage' IS DISTINCT FROM (CASE WHEN cardinality(stop_types)>0 THEN 'COMPLETED_CRAWL_STOP' ELSE 'COMPLETED_SITE_COVERAGE_UNKNOWN' END) THEN RAISE EXCEPTION 'S3c stop/coverage mismatch'; END IF;
 normalized=convert_to(jsonb_build_object('bindingSha256',NEW.binding_sha256,'receipt',q,'authorizesMetricPass',false)::text,'UTF8');IF octet_length(normalized)>1048576 THEN RAISE EXCEPTION 'S3c normalized receipt size limit'; END IF;
 NEW.normalized_sha256=encode(sha256(normalized),'hex');NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3c_result_insert BEFORE INSERT ON s3_openseo_result FOR EACH ROW EXECUTE FUNCTION s3c_result_guard();
CREATE FUNCTION s3c_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NOT EXISTS(SELECT 1 FROM s3_openseo_import r JOIN s3_openseo_event e ON (e.workspace_id,e.import_id)=(r.workspace_id,r.id) WHERE (r.workspace_id,r.id)=(NEW.workspace_id,NEW.import_id) AND r.status='COMPLETED' AND e.event='COMPLETED' AND e.attempt=NEW.attempt) THEN RAISE EXCEPTION 'S3c result/status/event atomicity'; END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s3c_result_commit AFTER INSERT ON s3_openseo_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3c_result_commit();
