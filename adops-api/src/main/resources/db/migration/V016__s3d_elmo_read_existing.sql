-- S3d Elmo v0.8.2 read-existing graph. Separate from S3a and live audit.
CREATE TABLE s3_elmo_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,connector_id uuid NOT NULL,
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),config_version_id uuid NOT NULL,
 provider_organization_id varchar(128) NOT NULL CHECK(provider_organization_id ~ '^[A-Za-z0-9_-]{1,128}$'),provider_brand_id varchar(128) NOT NULL CHECK(provider_brand_id ~ '^[A-Za-z0-9_-]{1,128}$'),provider_prompt_id uuid NOT NULL,expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 provider_run_id uuid NOT NULL,
 source_version varchar(12) NOT NULL DEFAULT 'v0.8.2' CHECK(source_version='v0.8.2'),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),lease_until timestamptz,
 reason varchar(40) CHECK(reason IN ('SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','BRAND_CHANGED','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR','CANCELLED')),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK((status='QUEUED' AND attempt=0 AND started_at IS NULL AND finished_at IS NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status='RUNNING' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NULL AND lease_until IS NOT NULL AND reason IS NULL) OR
 (status='COMPLETED' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status IN ('FAILED','CANCELLED') AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NOT NULL))
);
CREATE UNIQUE INDEX s3d_one_active_import ON s3_elmo_import(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX s3d_import_history ON s3_elmo_import(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s3_elmo_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,event varchar(16) NOT NULL CHECK(event IN ('QUEUED','CLAIMED','READ_RESERVED','COMPLETED','FAILED','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,import_id,event),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_elmo_import(workspace_id,project_id,id)
);
CREATE TABLE s3_elmo_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 sequence int NOT NULL CHECK(sequence BETWEEN 1 AND 4),endpoint varchar(16) NOT NULL CHECK(endpoint IN ('ME','BRAND','RUN','BRAND_RECHECK')),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 method varchar(3) NOT NULL DEFAULT 'GET' CHECK(method='GET'),reserved_body_bytes int NOT NULL CHECK(reserved_body_bytes BETWEEN 1 AND 1048576),timeout_ms int NOT NULL CHECK(timeout_ms BETWEEN 1 AND 10000),issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),deadline_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,import_id,id),UNIQUE(workspace_id,import_id,sequence),UNIQUE(workspace_id,import_id,endpoint,request_sha256),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_elmo_import(workspace_id,project_id,id),CHECK(deadline_at>issued_at AND deadline_at<=issued_at+interval '10 seconds')
);
CREATE TABLE s3_elmo_response (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,intent_id uuid NOT NULL,outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),
 raw_response_sha256 varchar(64) CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),raw_response_bytes int CHECK(raw_response_bytes BETWEEN 0 AND 1048576),observed_at timestamptz,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,import_id,intent_id) REFERENCES s3_elmo_intent(workspace_id,project_id,import_id,id),
 CHECK((outcome='COMPLETE' AND raw_response_sha256 IS NOT NULL AND raw_response_bytes IS NOT NULL AND observed_at IS NOT NULL AND isfinite(observed_at)) OR
 (outcome<>'COMPLETE' AND raw_response_sha256 IS NULL AND raw_response_bytes IS NULL AND observed_at IS NULL))
);
CREATE TABLE s3_elmo_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 PRIMARY KEY(workspace_id,import_id),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_elmo_import(workspace_id,project_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_elmo_import','s3_elmo_event','s3_elmo_intent','s3_elmo_response','s3_elmo_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3d_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t='s3_elmo_import' THEN EXECUTE format('CREATE TRIGGER s3d_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3d_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s3_elmo_binding_gate(b text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.elmo_enabled',true) IS DISTINCT FROM 'on' OR current_setting('adops.elmo_binding_sha256',true) IS DISTINCT FROM b THEN RAISE EXCEPTION 'S3d current admin binding required'; END IF;
END; $$;
CREATE FUNCTION s3_elmo_current(r s3_elmo_import) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s3_elmo_binding_gate(r.binding_sha256);
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=r.workspace_id AND principal=r.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3d import owner revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(r.workspace_id,r.project_id,r.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/')=r.expected_domain) THEN RAISE EXCEPTION 'S3d import config stale or domain mismatch'; END IF;
END; $$;
CREATE FUNCTION s3_elmo_request_digest(r s3_elmo_import) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'configVersionId',r.config_version_id,'providerOrganizationId',r.provider_organization_id,'providerBrandId',r.provider_brand_id,'providerPromptId',r.provider_prompt_id,'expectedDomain',r.expected_domain,'providerRunId',r.provider_run_id,'sourceVersion',r.source_version,'owner',r.created_by)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s3_elmo_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);PERFORM s3_elmo_current(NEW);
   IF NEW.status<>'QUEUED' OR NEW.attempt<>0 THEN RAISE EXCEPTION 'S3d import must start queued'; END IF;
   IF (SELECT count(*) FROM s3_elmo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S3d import history limit'; END IF;
   IF (SELECT count(*) FROM s3_elmo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3d import rate limit'; END IF;
   NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;NEW.lease_until=NULL;NEW.reason=NULL;NEW.request_sha256=s3_elmo_request_digest(NEW);RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.connector_id,NEW.binding_sha256,NEW.config_version_id,NEW.provider_organization_id,NEW.provider_brand_id,NEW.provider_prompt_id,NEW.expected_domain,NEW.provider_run_id,NEW.source_version,NEW.created_by,NEW.idem_key,NEW.request_sha256,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.connector_id,OLD.binding_sha256,OLD.config_version_id,OLD.provider_organization_id,OLD.provider_brand_id,OLD.provider_prompt_id,OLD.expected_domain,OLD.provider_run_id,OLD.source_version,OLD.created_by,OLD.idem_key,OLD.request_sha256,OLD.created_at) THEN RAISE EXCEPTION 'S3d immutable import identity'; END IF;
 IF OLD.status IN ('COMPLETED','FAILED','CANCELLED') THEN RAISE EXCEPTION 'S3d terminal import immutable'; END IF;
 IF OLD.status='QUEUED' AND NEW.status='RUNNING' THEN
   PERFORM s3_elmo_current(OLD);NEW.attempt=1;NEW.started_at=clock_timestamp();NEW.lease_until=NEW.started_at+interval '90 seconds';NEW.finished_at=NULL;NEW.reason=NULL;
 ELSIF OLD.status='RUNNING' AND NEW.status='COMPLETED' THEN
   PERFORM s3_elmo_current(OLD);
   IF OLD.lease_until<=clock_timestamp() OR OLD.started_at+interval '40 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_elmo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id AND attempt=OLD.attempt) THEN RAISE EXCEPTION 'S3d completed result/fence required'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason=NULL;
 ELSIF NEW.status='CANCELLED' THEN
   IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.elmo_actor',true) AND role='OWNER') OR EXISTS(SELECT 1 FROM s3_elmo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) THEN RAISE EXCEPTION 'S3d cancellation requires OWNER and no result'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason='CANCELLED';
 ELSIF NEW.status='FAILED' THEN
   IF EXISTS(SELECT 1 FROM s3_elmo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) OR NEW.reason IS NULL OR NEW.reason='CANCELLED' THEN RAISE EXCEPTION 'S3d failed result forbidden'; END IF;
   IF NEW.reason='LEASE_EXPIRED' AND (OLD.status<>'RUNNING' OR OLD.lease_until>clock_timestamp()) THEN RAISE EXCEPTION 'S3d lease not expired'; END IF;
   IF NEW.reason='CONFIG_STALE' AND EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(OLD.workspace_id,OLD.project_id,OLD.config_version_id)) THEN RAISE EXCEPTION 'S3d config current'; END IF;
   IF NEW.reason='OWNER_REVOKED' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3d owner current'; END IF;
   IF NEW.reason='BINDING_STALE' AND current_setting('adops.elmo_binding_sha256',true) IS NOT DISTINCT FROM OLD.binding_sha256 THEN RAISE EXCEPTION 'S3d binding current'; END IF;
   IF NEW.reason NOT IN ('LEASE_EXPIRED','CONFIG_STALE','OWNER_REVOKED','BINDING_STALE') AND (OLD.status<>'RUNNING' OR OLD.lease_until<=clock_timestamp()) THEN RAISE EXCEPTION 'S3d failure requires active attempt'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S3d invalid import transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s3d_import_guard BEFORE INSERT OR UPDATE ON s3_elmo_import FOR EACH ROW EXECUTE FUNCTION s3_elmo_import_guard();
CREATE FUNCTION s3_elmo_status_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s3_elmo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END,NEW.attempt);RETURN NULL;
END; $$;
CREATE TRIGGER s3d_import_event AFTER INSERT OR UPDATE ON s3_elmo_import FOR EACH ROW EXECUTE FUNCTION s3_elmo_status_event();
CREATE FUNCTION s3_elmo_claim(w uuid,p uuid,i uuid,a bigint) RETURNS s3_elmo_import LANGUAGE plpgsql AS $$
DECLARE r s3_elmo_import%ROWTYPE; BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO r FROM s3_elmo_import WHERE (workspace_id,project_id,id)=(w,p,i) FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR r.attempt<>a OR r.lease_until IS NULL OR r.lease_until<=clock_timestamp() OR r.started_at+interval '40 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_elmo_event WHERE workspace_id=w AND import_id=i AND event='CLAIMED' AND attempt=a) THEN RAISE EXCEPTION 'S3d stale import attempt'; END IF;
 PERFORM s3_elmo_current(r);RETURN r;
END; $$;
CREATE FUNCTION s3d_body_used(w uuid,i uuid) RETURNS bigint LANGUAGE sql STABLE AS $$ SELECT coalesce(sum(CASE WHEN r.outcome='COMPLETE' THEN r.raw_response_bytes ELSE q.reserved_body_bytes END),0) FROM s3_elmo_intent q LEFT JOIN s3_elmo_response r ON (r.workspace_id,r.intent_id)=(q.workspace_id,q.id) WHERE q.workspace_id=w AND q.import_id=i; $$;
CREATE FUNCTION s3d_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_elmo_import%ROWTYPE;DECLARE prior s3_elmo_intent%ROWTYPE;DECLARE n int;BEGIN
 r:=s3_elmo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) THEN RAISE EXCEPTION 'S3d exact binding required'; END IF;
 SELECT count(*)::int INTO n FROM s3_elmo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF NEW.sequence<>n+1 OR n>=4 OR s3d_body_used(NEW.workspace_id,NEW.import_id)+NEW.reserved_body_bytes>4194304 THEN RAISE EXCEPTION 'S3d sequence/body quota'; END IF;
 IF NEW.endpoint IS DISTINCT FROM (ARRAY['ME','BRAND','RUN','BRAND_RECHECK'])[NEW.sequence] THEN RAISE EXCEPTION 'S3d exact endpoint sequence'; END IF;
 IF n>0 THEN
   SELECT * INTO prior FROM s3_elmo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id AND sequence=n;
   IF NOT EXISTS(SELECT 1 FROM s3_elmo_response r2 WHERE r2.workspace_id=NEW.workspace_id AND r2.intent_id=prior.id AND r2.outcome='COMPLETE') THEN RAISE EXCEPTION 'S3d prior successful response required'; END IF;
 END IF;
 -- Canonical bounded origin-relative GET path; server binding SHA separately freezes exact origin and credential ref.
 IF NEW.request_sha256<>encode(sha256(convert_to('GET '||(CASE NEW.endpoint WHEN 'ME' THEN '/api/v1/me' WHEN 'RUN' THEN '/api/v1/prompts/'||r.provider_prompt_id::text||'/runs/'||r.provider_run_id::text ELSE '/api/v1/brands/'||r.provider_brand_id END),'UTF8')),'hex') THEN RAISE EXCEPTION 'S3d exact request digest'; END IF;
 NEW.issued_at=clock_timestamp();NEW.deadline_at=least(r.started_at+interval '40 seconds',NEW.issued_at+NEW.timeout_ms*interval '1 millisecond');RETURN NEW;
END; $$;
CREATE TRIGGER s3d_intent_insert BEFORE INSERT ON s3_elmo_intent FOR EACH ROW EXECUTE FUNCTION s3d_intent_guard();
CREATE FUNCTION s3d_intent_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NEW.sequence=1 THEN INSERT INTO s3_elmo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.import_id,'READ_RESERVED',NEW.attempt);END IF;RETURN NULL;END; $$;
CREATE TRIGGER s3d_first_intent_event AFTER INSERT ON s3_elmo_intent FOR EACH ROW EXECUTE FUNCTION s3d_intent_event();
CREATE FUNCTION s3d_response_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_elmo_intent%ROWTYPE;BEGIN
 SELECT * INTO i FROM s3_elmo_intent WHERE (workspace_id,project_id,import_id,id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S3d intent missing'; END IF;
 PERFORM s3_elmo_claim(i.workspace_id,i.project_id,i.import_id,i.attempt);
 IF NEW.outcome='COMPLETE' AND (NEW.raw_response_bytes>i.reserved_body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>i.deadline_at OR NEW.observed_at>clock_timestamp()) THEN RAISE EXCEPTION 'S3d response exceeded reservation'; END IF;
 NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3d_response_insert BEFORE INSERT ON s3_elmo_response FOR EACH ROW EXECUTE FUNCTION s3d_response_guard();
CREATE FUNCTION s3d_shape(j jsonb,keys text[]) RETURNS boolean IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT CASE WHEN jsonb_typeof(j)='object' THEN (SELECT count(*) FROM jsonb_object_keys(j))=cardinality(keys) AND j ?& keys ELSE false END; $$;
CREATE FUNCTION s3d_count(j jsonb,k text,nullable boolean DEFAULT false) RETURNS bigint IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE x jsonb:=j->k;DECLARE t text;BEGIN IF x='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 t=j->>k;IF jsonb_typeof(x) IS DISTINCT FROM 'number' OR t IS NULL OR t !~ '^[0-9]{1,10}$' OR t::bigint>2147483647 THEN RAISE EXCEPTION 'S3d invalid normalized count'; END IF;RETURN t::bigint;END; $$;
CREATE FUNCTION s3d_bool(j jsonb,k text,nullable boolean DEFAULT false) RETURNS boolean IMMUTABLE LANGUAGE plpgsql AS $$ BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S3d invalid normalized boolean'; END IF;RETURN (j->>k)::boolean;END; $$;
CREATE FUNCTION s3d_token(j jsonb,k text,maxlen int,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR length(t)>maxlen OR t !~ '^[A-Za-z0-9._:+/-]+$' OR t LIKE '%://%' OR t LIKE '/%' THEN RAISE EXCEPTION 'S3d invalid normalized token'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3d_sha(j jsonb,k text,nullable boolean DEFAULT false) RETURNS text IMMUTABLE LANGUAGE plpgsql AS $$
DECLARE t text:=j->>k;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR t IS NULL OR t !~ '^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'S3d invalid normalized digest'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3d_time(j jsonb,k text,nullable boolean DEFAULT false) RETURNS timestamptz LANGUAGE plpgsql AS $$
DECLARE t timestamptz;BEGIN IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR (j->>k) !~ '^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$' THEN RAISE EXCEPTION 'S3d invalid normalized time'; END IF;t:=(j->>k)::timestamptz;IF NOT isfinite(t) THEN RAISE EXCEPTION 'S3d invalid timestamp'; END IF;RETURN t;END; $$;
CREATE FUNCTION s3d_assessment(j jsonb) RETURNS void LANGUAGE plpgsql AS $$
DECLARE n numeric; BEGIN
 IF NOT s3d_shape(j,ARRAY['mentioned','probability','sentiment','position','mentionCount']) THEN RAISE EXCEPTION 'S3d assessment shape'; END IF;
 PERFORM s3d_bool(j,'mentioned');IF jsonb_typeof(j->'probability') IS DISTINCT FROM 'number' THEN RAISE EXCEPTION 'S3d probability';END IF;
 n:=(j->>'probability')::numeric;IF n<0 OR n>1 OR s3d_token(j,'sentiment',16,true) NOT IN ('POSITIVE','NEUTRAL','NEGATIVE','MIXED') OR s3d_count(j,'position',true)=0 OR s3d_count(j,'mentionCount',true)=0 THEN RAISE EXCEPTION 'S3d assessment fields'; END IF;
END; $$;
CREATE FUNCTION s3d_hash_array(j jsonb,cap int) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF jsonb_typeof(j) IS DISTINCT FROM 'array' OR jsonb_array_length(j)>cap OR EXISTS(SELECT 1 FROM jsonb_array_elements(j) e WHERE jsonb_typeof(e)<>'string' OR e#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S3d hash array'; END IF;
END; $$;
CREATE FUNCTION s3d_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_elmo_import%ROWTYPE;DECLARE q jsonb:=NEW.receipt;DECLARE obs jsonb;DECLARE row jsonb;DECLARE src jsonb;DECLARE actual record;DECLARE idx int:=0;DECLARE total_intents int;DECLARE run_fetched timestamptz;DECLARE at timestamptz;DECLARE t text;DECLARE n bigint;DECLARE prior bigint:=-1;DECLARE seen text[]:='{}';DECLARE normalized bytea;
BEGIN
 r:=s3_elmo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF (NEW.connector_id,NEW.binding_sha256) IS DISTINCT FROM (r.connector_id,r.binding_sha256) OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S3d result binding/authority mismatch'; END IF;
 IF NOT s3d_shape(q,ARRAY['workspaceId','projectId','connectorId','runId','sourceVersion','revision','providerOrganizationId','providerBrandId','providerPromptId','observation','sources']) OR
 ROW(q->>'workspaceId',q->>'projectId',q->>'connectorId',q->>'runId',q->>'sourceVersion',q->>'revision',q->>'providerOrganizationId',q->>'providerBrandId',q->>'providerPromptId') IS DISTINCT FROM ROW(r.workspace_id::text,r.project_id::text,r.connector_id::text,r.id::text,r.source_version,'elmo-run-v2-relative-sha',r.provider_organization_id,r.provider_brand_id,r.provider_prompt_id::text) THEN RAISE EXCEPTION 'S3d receipt shape/identity'; END IF;
 SELECT count(*)::int INTO total_intents FROM s3_elmo_intent WHERE workspace_id=NEW.workspace_id AND import_id=NEW.import_id;
 IF jsonb_typeof(q->'sources')<>'array' OR jsonb_array_length(q->'sources')<>4 OR total_intents<>4 THEN RAISE EXCEPTION 'S3d four exact reads required'; END IF;
 FOR actual IN SELECT i.sequence,i.endpoint,i.request_sha256,c.outcome,c.raw_response_sha256,c.raw_response_bytes,c.observed_at FROM s3_elmo_intent i LEFT JOIN s3_elmo_response c ON (c.workspace_id,c.intent_id)=(i.workspace_id,i.id) WHERE i.workspace_id=NEW.workspace_id AND i.import_id=NEW.import_id ORDER BY i.sequence LOOP
 src=q->'sources'->idx;idx=idx+1;IF NOT s3d_shape(src,ARRAY['endpoint','requestSha256','rawResponseSha256','rawResponseBytes','fetchedAt']) OR actual.outcome IS DISTINCT FROM 'COMPLETE' OR ROW(src->>'endpoint',s3d_sha(src,'requestSha256'),s3d_sha(src,'rawResponseSha256'),s3d_count(src,'rawResponseBytes'),s3d_time(src,'fetchedAt')) IS DISTINCT FROM ROW(actual.endpoint::text,actual.request_sha256::text,actual.raw_response_sha256::text,actual.raw_response_bytes::bigint,actual.observed_at) THEN RAISE EXCEPTION 'S3d ordered source evidence mismatch'; END IF;
 IF actual.endpoint='RUN' THEN run_fetched=actual.observed_at;END IF;
 END LOOP;
 obs=q->'observation';IF NOT s3d_shape(obs,ARRAY['providerRunId','observedAt','ageSeconds','model','modelSha256','provider','providerSha256','webSearchEnabled','country','brandMentioned','competitorsMentionedSha256','judgeState','brandAssessment','competitorAssessments','answerState','answerSha256','answerChars','webQueriesSha256','citations']) OR obs->>'providerRunId' IS DISTINCT FROM r.provider_run_id::text THEN RAISE EXCEPTION 'S3d observation shape/identity'; END IF;
 at:=s3d_time(obs,'observedAt');IF at>run_fetched OR abs(floor(extract(epoch FROM run_fetched-at))-s3d_count(obs,'ageSeconds'))>1 THEN RAISE EXCEPTION 'S3d observation age'; END IF;
 t:=s3d_token(obs,'model',128,true);PERFORM s3d_sha(obs,'modelSha256');IF t IS NOT NULL AND (t NOT IN ('chatgpt','claude','google-ai-mode','google-ai-overview','gemini','copilot','bing-ai-mode','perplexity','grok','mistral','deepseek','kimi','qwen','glm','meta') OR s3d_sha(obs,'modelSha256')<>encode(sha256(convert_to(t,'UTF8')),'hex')) THEN RAISE EXCEPTION 'S3d known model mismatch'; END IF;
 t:=s3d_token(obs,'provider',128,true);PERFORM s3d_sha(obs,'providerSha256',true);IF t IS NOT NULL AND (t NOT IN ('searchapi','olostep','brightdata','oxylabs','cloro','openai-api','anthropic-api','mistral-api','gemini-api','zai-api','dataforseo','openrouter','stub') OR s3d_sha(obs,'providerSha256',true) IS DISTINCT FROM encode(sha256(convert_to(t,'UTF8')),'hex')) THEN RAISE EXCEPTION 'S3d known provider mismatch'; END IF;
 PERFORM s3d_bool(obs,'webSearchEnabled');t:=s3d_token(obs,'country',2,true);IF t IS NOT NULL AND t!~'^[A-Z]{2}$' THEN RAISE EXCEPTION 'S3d invalid country'; END IF;
 PERFORM s3d_bool(obs,'brandMentioned');PERFORM s3d_hash_array(obs->'competitorsMentionedSha256',500);PERFORM s3d_hash_array(obs->'webQueriesSha256',500);
 t:=s3d_token(obs,'judgeState',32);IF t NOT IN ('UNAVAILABLE_LEGACY','RETAINED_EXPERIMENTAL') OR jsonb_typeof(obs->'competitorAssessments') IS DISTINCT FROM 'array' OR jsonb_array_length(obs->'competitorAssessments')>500 OR (t='UNAVAILABLE_LEGACY' AND (obs->'brandAssessment' IS DISTINCT FROM 'null'::jsonb OR jsonb_array_length(obs->'competitorAssessments')<>0)) THEN RAISE EXCEPTION 'S3d judge state';END IF;
 IF obs->'brandAssessment' IS DISTINCT FROM 'null'::jsonb THEN PERFORM s3d_assessment(obs->'brandAssessment');END IF;
 FOR row IN SELECT value FROM jsonb_array_elements(obs->'competitorAssessments') LOOP
 IF NOT s3d_shape(row,ARRAY['nameSha256','assessment']) THEN RAISE EXCEPTION 'S3d competitor assessment'; END IF;
 t:=s3d_sha(row,'nameSha256');IF t=ANY(seen) THEN RAISE EXCEPTION 'S3d duplicate competitor assessment'; END IF;seen=array_append(seen,t);PERFORM s3d_assessment(row->'assessment');
 END LOOP;
 t:=s3d_token(obs,'answerState',32);n:=s3d_count(obs,'answerChars',true);IF t NOT IN ('TEXT_RETAINED','NO_EXTRACTED_TEXT') OR (t='TEXT_RETAINED' AND (n IS NULL OR n>524288 OR s3d_sha(obs,'answerSha256',true) IS NULL)) OR (t='NO_EXTRACTED_TEXT' AND (n IS NOT NULL OR obs->'answerSha256' IS DISTINCT FROM 'null'::jsonb)) THEN RAISE EXCEPTION 'S3d answer state'; END IF;
 IF jsonb_typeof(obs->'citations') IS DISTINCT FROM 'array' OR jsonb_array_length(obs->'citations')>1000 THEN RAISE EXCEPTION 'S3d citation cap'; END IF;
 FOR row IN SELECT value FROM jsonb_array_elements(obs->'citations') LOOP
 IF NOT s3d_shape(row,ARRAY['urlSha256','domainSha256','sameDomain','citationIndex','titlePresent']) THEN RAISE EXCEPTION 'S3d citation shape'; END IF;
 PERFORM s3d_sha(row,'urlSha256');PERFORM s3d_sha(row,'domainSha256');PERFORM s3d_bool(row,'sameDomain');PERFORM s3d_bool(row,'titlePresent');n:=s3d_count(row,'citationIndex');IF n<prior OR n>1000000 THEN RAISE EXCEPTION 'S3d citation order'; END IF;prior=n;
 END LOOP;
 normalized=convert_to(jsonb_build_object('bindingSha256',NEW.binding_sha256,'receipt',q,'authorizesMetricPass',false)::text,'UTF8');IF octet_length(normalized)>1048576 THEN RAISE EXCEPTION 'S3d normalized receipt size limit'; END IF;
 NEW.normalized_sha256=encode(sha256(normalized),'hex');NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3d_result_insert BEFORE INSERT ON s3_elmo_result FOR EACH ROW EXECUTE FUNCTION s3d_result_guard();
CREATE FUNCTION s3d_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NOT EXISTS(SELECT 1 FROM s3_elmo_import r JOIN s3_elmo_event e ON (e.workspace_id,e.import_id)=(r.workspace_id,r.id) WHERE (r.workspace_id,r.id)=(NEW.workspace_id,NEW.import_id) AND r.status='COMPLETED' AND e.event='COMPLETED' AND e.attempt=NEW.attempt) THEN RAISE EXCEPTION 'S3d result/status/event atomicity'; END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s3d_result_commit AFTER INSERT ON s3_elmo_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3d_result_commit();
