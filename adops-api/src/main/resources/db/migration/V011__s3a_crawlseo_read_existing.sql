-- S3a read-existing CrawlSEO v0.4.0 imports only. No provider credentials/origin,
-- crawler creation, mutation, retries, or local SEO verdicts in the import graph.
CREATE TABLE s3_crawlseo_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,connector_id uuid NOT NULL,
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),config_version_id uuid NOT NULL,
 site_id varchar(128) NOT NULL CHECK(site_id ~ '^[A-Za-z0-9_-]{1,128}$'),expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 crawl_id varchar(128) NOT NULL CHECK(crawl_id ~ '^[A-Za-z0-9_-]{1,128}$' AND lower(crawl_id)<>'latest'),
 source_version varchar(12) NOT NULL DEFAULT 'v0.4.0' CHECK(source_version='v0.4.0'),requested_limit int NOT NULL DEFAULT 500 CHECK(requested_limit=500),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','FAILED','CANCELLED')),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),lease_until timestamptz,
 reason varchar(40) CHECK(reason IN ('SCOPE_MISMATCH','SOURCE_UNAVAILABLE','AUTH_DENIED','NOT_FOUND','RATE_LIMITED','REDIRECT_DENIED','HTTP_ERROR','BODY_LIMIT','INVALID_RESPONSE','CRAWL_NOT_COMPLETED','DEADLINE_EXCEEDED','BINDING_STALE','CONFIG_STALE','OWNER_REVOKED','LEASE_EXPIRED','INTERNAL_ERROR','CANCELLED')),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK((status='QUEUED' AND attempt=0 AND started_at IS NULL AND finished_at IS NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status='RUNNING' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NULL AND lease_until IS NOT NULL AND reason IS NULL) OR
 (status='COMPLETED' AND attempt=1 AND started_at IS NOT NULL AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NULL) OR
 (status IN ('FAILED','CANCELLED') AND finished_at IS NOT NULL AND lease_until IS NULL AND reason IS NOT NULL))
);
CREATE UNIQUE INDEX s3_one_active_import ON s3_crawlseo_import(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE INDEX s3_import_history ON s3_crawlseo_import(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s3_crawlseo_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,event varchar(16) NOT NULL CHECK(event IN ('QUEUED','CLAIMED','READ_RESERVED','COMPLETED','FAILED','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,import_id,event),FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_crawlseo_import(workspace_id,project_id,id)
);
CREATE TABLE s3_crawlseo_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,request_sha256 varchar(64) NOT NULL,
 method varchar(3) NOT NULL DEFAULT 'GET' CHECK(method='GET'),endpoint_path varchar(320) NOT NULL,requested_limit int NOT NULL DEFAULT 500 CHECK(requested_limit=500),
 issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,import_id,id),UNIQUE(workspace_id,import_id),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_crawlseo_import(workspace_id,project_id,id)
);
CREATE TABLE s3_crawlseo_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,import_id uuid NOT NULL,intent_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL,site_id varchar(128) NOT NULL,crawl_id varchar(128) NOT NULL,source_version varchar(12) NOT NULL CHECK(source_version='v0.4.0'),
 normalizer_revision varchar(32) NOT NULL CHECK(normalizer_revision='crawlseo-issues-v1'),
 fetched_at timestamptz NOT NULL,crawl_started_at timestamptz NOT NULL,crawl_finished_at timestamptz NOT NULL,
 pages_found bigint NOT NULL CHECK(pages_found BETWEEN 0 AND 2147483647),provider_issues_found bigint NOT NULL CHECK(provider_issues_found BETWEEN 0 AND 2147483647),health_score int CHECK(health_score BETWEEN 0 AND 100),
 visible_total bigint NOT NULL CHECK(visible_total BETWEEN 0 AND 2147483647),by_severity jsonb NOT NULL,
 noindex_pages bigint NOT NULL CHECK(noindex_pages BETWEEN 0 AND 2147483647),noindex_warning jsonb,requested_limit int NOT NULL CHECK(requested_limit=500),
 coverage varchar(32) NOT NULL CHECK(coverage IN ('COMPLETE_VISIBLE_ISSUE_LIST','PARTIAL_LIMIT','PARTIAL_INCONSISTENT_COUNTS')),
 issues jsonb NOT NULL CHECK(jsonb_typeof(issues)='array' AND jsonb_array_length(issues)<=500),
 raw_response_sha256 varchar(64) NOT NULL CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),raw_response_bytes int NOT NULL CHECK(raw_response_bytes BETWEEN 1 AND 1048576),
 normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 PRIMARY KEY(workspace_id,import_id),FOREIGN KEY(workspace_id,project_id,import_id,intent_id) REFERENCES s3_crawlseo_intent(workspace_id,project_id,import_id,id),
 CHECK(isfinite(crawl_started_at) AND isfinite(crawl_finished_at) AND isfinite(fetched_at) AND crawl_started_at<=crawl_finished_at AND crawl_finished_at<=fetched_at)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_crawlseo_import','s3_crawlseo_event','s3_crawlseo_intent','s3_crawlseo_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t='s3_crawlseo_import' THEN EXECUTE format('CREATE TRIGGER s3_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s3_crawlseo_binding_gate(b text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 IF current_setting('adops.crawlseo_enabled',true) IS DISTINCT FROM 'on' OR current_setting('adops.crawlseo_binding_sha256',true) IS DISTINCT FROM b THEN RAISE EXCEPTION 'S3a current admin binding required'; END IF;
END; $$;
CREATE FUNCTION s3_crawlseo_current(r s3_crawlseo_import) RETURNS void LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s3_crawlseo_binding_gate(r.binding_sha256);
 IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=r.workspace_id AND principal=r.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3a import owner revoked'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(r.workspace_id,r.project_id,r.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/')=r.expected_domain) THEN RAISE EXCEPTION 'S3a import config stale or domain mismatch'; END IF;
END; $$;
CREATE FUNCTION s3_crawlseo_request_digest(r s3_crawlseo_import) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'configVersionId',r.config_version_id,'siteId',r.site_id,'expectedDomain',r.expected_domain,'crawlId',r.crawl_id,'sourceVersion',r.source_version,'requestedLimit',r.requested_limit,'owner',r.created_by)::text,'UTF8')),'hex');
$$;
CREATE FUNCTION s3_crawlseo_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);PERFORM s3_crawlseo_current(NEW);
   IF NEW.status<>'QUEUED' OR NEW.attempt<>0 THEN RAISE EXCEPTION 'S3a import must start queued'; END IF;
   IF (SELECT count(*) FROM s3_crawlseo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S3a import history limit'; END IF;
   IF (SELECT count(*) FROM s3_crawlseo_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3a import rate limit'; END IF;
   NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;NEW.lease_until=NULL;NEW.reason=NULL;NEW.request_sha256=s3_crawlseo_request_digest(NEW);RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.connector_id,NEW.binding_sha256,NEW.config_version_id,NEW.site_id,NEW.expected_domain,NEW.crawl_id,NEW.source_version,NEW.requested_limit,NEW.created_by,NEW.idem_key,NEW.request_sha256,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.connector_id,OLD.binding_sha256,OLD.config_version_id,OLD.site_id,OLD.expected_domain,OLD.crawl_id,OLD.source_version,OLD.requested_limit,OLD.created_by,OLD.idem_key,OLD.request_sha256,OLD.created_at) THEN RAISE EXCEPTION 'S3a immutable import identity'; END IF;
 IF OLD.status IN ('COMPLETED','FAILED','CANCELLED') THEN RAISE EXCEPTION 'S3a terminal import immutable'; END IF;
 IF OLD.status='QUEUED' AND NEW.status='RUNNING' THEN
   PERFORM s3_crawlseo_current(OLD);NEW.attempt=1;NEW.started_at=clock_timestamp();NEW.lease_until=NEW.started_at+interval '30 seconds';NEW.finished_at=NULL;NEW.reason=NULL;
 ELSIF OLD.status='RUNNING' AND NEW.status='COMPLETED' THEN
   PERFORM s3_crawlseo_current(OLD);
   IF OLD.lease_until<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_crawlseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id AND attempt=OLD.attempt) THEN RAISE EXCEPTION 'S3a completed result/fence required'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason=NULL;
 ELSIF NEW.status='CANCELLED' THEN
   IF NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.crawlseo_actor',true) AND role='OWNER') OR EXISTS(SELECT 1 FROM s3_crawlseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) THEN RAISE EXCEPTION 'S3a cancellation requires OWNER and no result'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();NEW.reason='CANCELLED';
 ELSIF NEW.status='FAILED' THEN
   IF EXISTS(SELECT 1 FROM s3_crawlseo_result WHERE workspace_id=OLD.workspace_id AND import_id=OLD.id) OR NEW.reason IS NULL OR NEW.reason='CANCELLED' THEN RAISE EXCEPTION 'S3a failed result forbidden'; END IF;
   IF NEW.reason='LEASE_EXPIRED' AND (OLD.status<>'RUNNING' OR OLD.lease_until>clock_timestamp()) THEN RAISE EXCEPTION 'S3a lease not expired'; END IF;
   IF NEW.reason='CONFIG_STALE' AND EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(OLD.workspace_id,OLD.project_id,OLD.config_version_id)) THEN RAISE EXCEPTION 'S3a config current'; END IF;
   IF NEW.reason='OWNER_REVOKED' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.created_by AND role='OWNER') THEN RAISE EXCEPTION 'S3a owner current'; END IF;
   IF NEW.reason='BINDING_STALE' AND current_setting('adops.crawlseo_binding_sha256',true) IS NOT DISTINCT FROM OLD.binding_sha256 THEN RAISE EXCEPTION 'S3a binding current'; END IF;
   IF NEW.reason NOT IN ('LEASE_EXPIRED','CONFIG_STALE','OWNER_REVOKED','BINDING_STALE') AND (OLD.status<>'RUNNING' OR OLD.lease_until<=clock_timestamp()) THEN RAISE EXCEPTION 'S3a failure requires active attempt'; END IF;
   NEW.attempt=OLD.attempt;NEW.started_at=OLD.started_at;NEW.lease_until=NULL;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S3a invalid import transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s3_import_guard BEFORE INSERT OR UPDATE ON s3_crawlseo_import FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_import_guard();
CREATE FUNCTION s3_crawlseo_status_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s3_crawlseo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END,NEW.attempt);RETURN NULL;
END; $$;
CREATE TRIGGER s3_import_event AFTER INSERT OR UPDATE ON s3_crawlseo_import FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_status_event();
CREATE FUNCTION s3_crawlseo_claim(w uuid,p uuid,i uuid,a bigint) RETURNS s3_crawlseo_import LANGUAGE plpgsql AS $$
DECLARE r s3_crawlseo_import%ROWTYPE; BEGIN
 PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO r FROM s3_crawlseo_import WHERE (workspace_id,project_id,id)=(w,p,i) FOR UPDATE;
 IF NOT FOUND OR r.status<>'RUNNING' OR r.attempt<>a OR r.lease_until IS NULL OR r.lease_until<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s3_crawlseo_event WHERE workspace_id=w AND import_id=i AND event='CLAIMED' AND attempt=a) THEN RAISE EXCEPTION 'S3a stale import attempt'; END IF;
 PERFORM s3_crawlseo_current(r);RETURN r;
END; $$;
CREATE FUNCTION s3_crawlseo_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_crawlseo_import%ROWTYPE; BEGIN
 r:=s3_crawlseo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 IF ROW(NEW.connector_id,NEW.binding_sha256,NEW.request_sha256) IS DISTINCT FROM ROW(r.connector_id,r.binding_sha256,r.request_sha256) OR NEW.endpoint_path IS DISTINCT FROM '/api/v1/sites/'||r.site_id||'/crawls/'||r.crawl_id||'/issues?limit=500' THEN RAISE EXCEPTION 'S3a exact GET binding required'; END IF;
 NEW.issued_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3_intent_guard BEFORE INSERT ON s3_crawlseo_intent FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_intent_guard();
CREATE FUNCTION s3_crawlseo_intent_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN INSERT INTO s3_crawlseo_event(workspace_id,project_id,import_id,event,attempt) VALUES(NEW.workspace_id,NEW.project_id,NEW.import_id,'READ_RESERVED',NEW.attempt);RETURN NULL;END; $$;
CREATE TRIGGER s3_intent_event AFTER INSERT ON s3_crawlseo_intent FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_intent_event();
-- Canonical redacted provider receipt only; no source URL, raw body/message or credentials.
CREATE FUNCTION s3_crawlseo_normalized(r s3_crawlseo_result) RETURNS jsonb IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT jsonb_build_object('workspaceId',r.workspace_id,'projectId',r.project_id,'importId',r.import_id,'intentId',r.intent_id,'attempt',r.attempt,'connectorId',r.connector_id,'bindingSha256',r.binding_sha256,'siteId',r.site_id,'crawlId',r.crawl_id,'sourceVersion',r.source_version,'normalizerRevision',r.normalizer_revision,'fetchedEpoch',extract(epoch FROM r.fetched_at),'crawlStartedEpoch',extract(epoch FROM r.crawl_started_at),'crawlFinishedEpoch',extract(epoch FROM r.crawl_finished_at),'pagesFound',r.pages_found,'providerIssuesFound',r.provider_issues_found,'healthScore',r.health_score,'visibleTotal',r.visible_total,'bySeverity',r.by_severity,'noindexPages',r.noindex_pages,'noindexWarning',r.noindex_warning,'requestedLimit',r.requested_limit,'coverage',r.coverage,'issues',r.issues,'rawResponseSha256',r.raw_response_sha256,'rawResponseBytes',r.raw_response_bytes,'authorizesMetricPass',false);
$$;
CREATE FUNCTION s3_crawlseo_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE r s3_crawlseo_import%ROWTYPE;DECLARE i s3_crawlseo_intent%ROWTYPE;DECLARE item jsonb;DECLARE sev text;DECLARE n bigint;DECLARE f bigint;DECLARE listed bigint;DECLARE inconsistent boolean:=false;DECLARE expected_coverage text;DECLARE normalized bytea;
BEGIN
 r:=s3_crawlseo_claim(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.attempt);
 SELECT * INTO i FROM s3_crawlseo_intent WHERE (workspace_id,project_id,import_id,id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,NEW.intent_id);
 IF NOT FOUND OR i.attempt<>NEW.attempt OR ROW(NEW.connector_id,NEW.binding_sha256,NEW.site_id,NEW.crawl_id,NEW.source_version,NEW.requested_limit) IS DISTINCT FROM ROW(r.connector_id,r.binding_sha256,r.site_id,r.crawl_id,r.source_version,r.requested_limit) OR NEW.fetched_at<i.issued_at OR NEW.fetched_at>clock_timestamp() THEN RAISE EXCEPTION 'S3a receipt identity/fetch mismatch'; END IF;
 IF jsonb_typeof(NEW.by_severity)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(NEW.by_severity))<>3 OR NOT (NEW.by_severity ?& ARRAY['CRITICAL','WARNING','INFO']) THEN RAISE EXCEPTION 'S3a severity shape'; END IF;
 FOREACH sev IN ARRAY ARRAY['CRITICAL','WARNING','INFO'] LOOP
   IF jsonb_typeof(NEW.by_severity->sev)<>'number' OR NOT ((NEW.by_severity->>sev) ~ '^[0-9]{1,10}$') OR (NEW.by_severity->>sev)::bigint>2147483647 THEN RAISE EXCEPTION 'S3a invalid severity count'; END IF;
   SELECT count(*) INTO listed FROM jsonb_array_elements(NEW.issues) j WHERE j->>'severity'=sev;
   IF listed>(NEW.by_severity->>sev)::bigint THEN inconsistent=true; END IF;
 END LOOP;
 IF (NEW.by_severity->>'CRITICAL')::bigint+(NEW.by_severity->>'WARNING')::bigint+(NEW.by_severity->>'INFO')::bigint<>NEW.visible_total OR jsonb_array_length(NEW.issues)>least(500,NEW.visible_total) THEN RAISE EXCEPTION 'S3a invalid visible counts'; END IF;
 FOR item IN SELECT value FROM jsonb_array_elements(NEW.issues) LOOP
   IF jsonb_typeof(item)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(item))<>4 OR NOT item ?& ARRAY['severity','type','urlSha256','sameDomain'] OR
      jsonb_typeof(item->'severity')<>'string' OR item->>'severity' NOT IN ('CRITICAL','WARNING','INFO') OR jsonb_typeof(item->'type')<>'string' OR
      item->>'type' NOT IN ('BROKEN_LINK','REDIRECT','MISSING_TITLE','MISSING_DESCRIPTION','DUPLICATE_TITLE','DUPLICATE_DESCRIPTION','MISSING_H1','MULTIPLE_H1','MISSING_ALT','MISSING_CANONICAL','MISSING_ROBOTS','MISSING_SITEMAP','MISSING_SCHEMA','SLOW_PAGE','MIXED_CONTENT','LARGE_PAGE','LLMS_TXT_INVALID','LLMS_TXT_INCOMPLETE','LLMS_FULL_DUPLICATE') OR
      jsonb_typeof(item->'urlSha256')<>'string' OR item->>'urlSha256' !~ '^[0-9a-f]{64}$' OR jsonb_typeof(item->'sameDomain')<>'boolean' THEN RAISE EXCEPTION 'S3a invalid redacted issue'; END IF;
 END LOOP;
 IF NEW.noindex_warning IS NOT NULL THEN
   IF jsonb_typeof(NEW.noindex_warning)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(NEW.noindex_warning))<>2 OR NOT NEW.noindex_warning ?& ARRAY['noindexPages','fetchedPages'] OR
      jsonb_typeof(NEW.noindex_warning->'noindexPages')<>'number' OR jsonb_typeof(NEW.noindex_warning->'fetchedPages')<>'number' OR NOT ((NEW.noindex_warning->>'noindexPages') ~ '^[0-9]{1,10}$') OR NOT ((NEW.noindex_warning->>'fetchedPages') ~ '^[0-9]{1,10}$') THEN RAISE EXCEPTION 'S3a warning shape'; END IF;
   n:=(NEW.noindex_warning->>'noindexPages')::bigint;f:=(NEW.noindex_warning->>'fetchedPages')::bigint;
   IF f<1 OR f>2147483647 OR n>f OR n>NEW.noindex_pages OR n*5<f*4 THEN RAISE EXCEPTION 'S3a invalid noindex warning'; END IF;
 END IF;
 IF inconsistent OR jsonb_array_length(NEW.issues)<>least(500,NEW.visible_total) THEN expected_coverage='PARTIAL_INCONSISTENT_COUNTS';
 ELSIF NEW.visible_total>jsonb_array_length(NEW.issues) THEN expected_coverage='PARTIAL_LIMIT';ELSE expected_coverage='COMPLETE_VISIBLE_ISSUE_LIST';END IF;
 IF NEW.coverage<>expected_coverage OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S3a coverage/authority mismatch'; END IF;
 normalized=convert_to(s3_crawlseo_normalized(NEW)::text,'UTF8');IF octet_length(normalized)>1048576 THEN RAISE EXCEPTION 'S3a normalized receipt size limit'; END IF;
 NEW.normalized_sha256=encode(sha256(normalized),'hex');NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s3_result_guard BEFORE INSERT ON s3_crawlseo_result FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_result_guard();
CREATE FUNCTION s3_crawlseo_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_crawlseo_import r JOIN s3_crawlseo_event e ON (e.workspace_id,e.import_id)=(r.workspace_id,r.id) WHERE (r.workspace_id,r.id)=(NEW.workspace_id,NEW.import_id) AND r.status='COMPLETED' AND e.event='COMPLETED' AND e.attempt=NEW.attempt) THEN RAISE EXCEPTION 'S3a result/status/event atomicity'; END IF;RETURN NULL;
END; $$;
CREATE CONSTRAINT TRIGGER s3_result_commit AFTER INSERT ON s3_crawlseo_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3_crawlseo_result_commit();
