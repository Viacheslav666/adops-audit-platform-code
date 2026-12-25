-- S6a offline stored import-only evaluation. No transport dispatch or provider credentials.
CREATE TABLE s6_stored_plan (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),created_by text NOT NULL,
 evaluator_revision varchar(40) NOT NULL DEFAULT 'stored-import-evaluator-v1' CHECK(evaluator_revision='stored-import-evaluator-v1'),
 rule_ids jsonb NOT NULL,sources jsonb NOT NULL,max_age_days int NOT NULL CHECK(max_age_days BETWEEN 1 AND 90),important_url_sha256 jsonb NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,plan_hash varchar(64) NOT NULL CHECK(plan_hash ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,id), UNIQUE(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE TABLE s6_stored_run (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,plan_id uuid NOT NULL,created_by text NOT NULL,
 plan_hash varchar(64) NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(24) NOT NULL DEFAULT 'COMPLETED_PARTIAL' CHECK(status='COMPLETED_PARTIAL'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),finished_at timestamptz NOT NULL,creation_txid xid8 NOT NULL DEFAULT pg_current_xact_id(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,plan_id),
 UNIQUE(workspace_id,project_id,created_by,idem_key),
 FOREIGN KEY(workspace_id,project_id,plan_id) REFERENCES s6_stored_plan(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE TABLE s6_stored_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,id uuid NOT NULL,
 source varchar(12) NOT NULL CHECK(source IN ('CRAWLSEO','CANONRY','OPENSEO','ELMO')),import_id uuid NOT NULL,
 normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256 ~ '^[0-9a-f]{64}$'),
 kind varchar(12) NOT NULL CHECK(kind IN ('PAGE','ISSUE','SUMMARY','CRAWL','OBSERVATION')),ordinal int CHECK(ordinal BETWEEN 1 AND 500),
 PRIMARY KEY(workspace_id,id),UNIQUE NULLS NOT DISTINCT(workspace_id,run_id,source,import_id,kind,ordinal),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s6_stored_run(workspace_id,project_id,id)
);
CREATE TABLE s6_stored_rule_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,rule_id varchar(64) NOT NULL,catalog_version varchar(64) NOT NULL,
 status varchar(12) NOT NULL CHECK(status IN ('COMPLETED','SKIPPED')),verdict varchar(12) NOT NULL CHECK(verdict IN ('FAIL','PARTIAL','NO_DATA')),
 complete boolean NOT NULL DEFAULT false CHECK(NOT complete),reason_codes jsonb NOT NULL,missing_sources jsonb NOT NULL,evidence_ids jsonb NOT NULL,
 matched_evidence_count int NOT NULL CHECK(matched_evidence_count BETWEEN 0 AND 2500),omitted_evidence_count int NOT NULL CHECK(omitted_evidence_count BETWEEN 0 AND 2500),
 PRIMARY KEY(workspace_id,run_id,rule_id),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s6_stored_run(workspace_id,project_id,id),
 FOREIGN KEY(catalog_version,rule_id) REFERENCES catalog_rule(version,rule_id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s6_stored_plan','s6_stored_run','s6_stored_evidence','s6_stored_rule_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY s6_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s6_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s6_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
CREATE FUNCTION s6_supported_rule(rule text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT rule=ANY(ARRAY['M-05','M-06','M-33','M-34','M-35','M-41','M-77','A-16','N-47','M-V2']);
$$;
-- Only a fixed server-side selector can read a completed normalized import. No read of raw transport bytes.
CREATE FUNCTION s6_source_data(w uuid,p uuid,c uuid,src text,i uuid,at_time timestamptz,max_age int) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE data jsonb;DECLARE meta jsonb;DECLARE observed timestamptz;DECLARE imported timestamptz;DECLARE sv text;DECLARE rev text;DECLARE binding text;DECLARE sha text;DECLARE cfg uuid;DECLARE domain text;DECLARE basis text:='UNKNOWN';DECLARE fresh text;DECLARE score_at timestamptz;DECLARE issue_at timestamptz;
BEGIN
 IF src='CRAWLSEO' THEN
  SELECT s3_crawlseo_normalized(r),a.finished_at,a.source_version,r.normalizer_revision,a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain,r.crawl_finished_at
   INTO data,imported,sv,rev,binding,sha,cfg,domain,observed FROM s3_crawlseo_import a JOIN s3_crawlseo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  basis:='CRAWL_FINISHED';
 ELSIF src='CANONRY' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_canonry_import a JOIN s3_canonry_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  IF data#>>'{score,historicalDomainVerified}'='true' THEN score_at:=(data#>>'{score,auditedAt}')::timestamptz;END IF;
  issue_at:=(data#>>'{issueCoverage,observedAt}')::timestamptz;
  IF score_at IS NOT NULL AND (issue_at IS NULL OR score_at<=issue_at) THEN observed:=score_at;basis:='CANONRY_SCORE';
  ELSIF issue_at IS NOT NULL THEN observed:=issue_at;basis:='CANONRY_ISSUE_EVIDENCE';END IF;
 ELSIF src='OPENSEO' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_openseo_import a JOIN s3_openseo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  observed:=(data#>>'{metadata,completedAt}')::timestamptz;basis:='AUDIT_COMPLETED';
 ELSIF src='ELMO' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_elmo_import a JOIN s3_elmo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  observed:=(data#>>'{observation,observedAt}')::timestamptz;basis:='ELMO_RUN';
 ELSE RAISE EXCEPTION 'S6 unknown source';END IF;
 IF data IS NULL OR cfg IS DISTINCT FROM c OR sha IS NULL OR imported IS NULL OR imported>at_time
 OR domain IS DISTINCT FROM (SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE (workspace_id,project_id,id)=(w,p,c))
 OR (sv||':'||rev) IS DISTINCT FROM (CASE src WHEN 'CRAWLSEO' THEN 'v0.4.0:crawlseo-issues-v1' WHEN 'CANONRY' THEN 'v7.200.0:canonry-readiness-v1' WHEN 'OPENSEO' THEN 'v0.1.37:openseo-stored-audit-v1' ELSE 'v0.8.2:elmo-run-v2-relative-sha' END)
 THEN RAISE EXCEPTION 'S6 source unavailable or config mismatch';END IF;
 IF observed IS NULL OR NOT isfinite(observed) OR observed>imported THEN observed:=NULL;basis:='UNKNOWN';fresh:='UNKNOWN';
 ELSIF observed<at_time-make_interval(secs=>max_age*86400) THEN fresh:='STALE';ELSE fresh:='FRESH';END IF;
 meta:=jsonb_build_object('source',src,'importId',i,'configVersionId',cfg,'sourceVersion',sv,'normalizerRevision',rev,'bindingRevision',binding,'normalizedSha256',sha,'importedAt',to_char(imported AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),'observationAt',CASE WHEN observed IS NULL THEN NULL ELSE to_char(observed AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') END,'ageBasis',basis,'freshness',fresh);
 RETURN jsonb_build_object('source',meta,'receipt',data);
END $$;
CREATE FUNCTION s6_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE item jsonb;DECLARE snapshots jsonb:='[]';DECLARE rule text;DECLARE n int;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.catalog_version<>'2026-12-23-v1' OR NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale config';END IF;
 IF (SELECT count(*) FROM s6_stored_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S6 plan capacity';END IF;
 IF jsonb_typeof(NEW.rule_ids)<>'array' OR jsonb_array_length(NEW.rule_ids) NOT BETWEEN 1 AND 184 OR jsonb_typeof(NEW.sources)<>'array' OR jsonb_array_length(NEW.sources) NOT BETWEEN 1 AND 4 OR jsonb_typeof(NEW.important_url_sha256)<>'array' OR jsonb_array_length(NEW.important_url_sha256)>100 THEN RAISE EXCEPTION 'S6 invalid plan shape'; END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.rule_ids))<>jsonb_array_length(NEW.rule_ids) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.rule_ids) j WHERE jsonb_typeof(j)<>'string' OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=NEW.catalog_version AND rule_id=j#>>'{}')) THEN RAISE EXCEPTION 'S6 invalid catalog rules';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.important_url_sha256))<>jsonb_array_length(NEW.important_url_sha256) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.important_url_sha256) j WHERE jsonb_typeof(j)<>'string' OR j#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S6 invalid important URL hash';END IF;
 IF (SELECT count(DISTINCT j->>'source') FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources) THEN RAISE EXCEPTION 'S6 duplicate source';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 FOR item IN SELECT j FROM jsonb_array_elements(NEW.sources) j ORDER BY j->>'source' LOOP
  IF jsonb_typeof(item)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(item))<>2 OR NOT item ?& ARRAY['source','importId'] OR jsonb_typeof(item->'source')<>'string' OR jsonb_typeof(item->'importId')<>'string' THEN RAISE EXCEPTION 'S6 invalid source selection';END IF;
  snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days)->'source');
 END LOOP;
 NEW.sources:=snapshots;
 SELECT jsonb_agg(j ORDER BY j#>>'{}') INTO NEW.rule_ids FROM jsonb_array_elements(NEW.rule_ids) j;
 SELECT coalesce(jsonb_agg(j ORDER BY j#>>'{}'),'[]') INTO NEW.important_url_sha256 FROM jsonb_array_elements(NEW.important_url_sha256) j;
 NEW.plan_hash:=encode(sha256(convert_to(jsonb_build_object('mode','STORED_IMPORT_ONLY','evaluatorRevision',NEW.evaluator_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'planId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'catalogVersionId',NEW.catalog_version,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'ruleIds',NEW.rule_ids,'sources',NEW.sources,'maxAgeDays',NEW.max_age_days,'importantUrlSha256',NEW.important_url_sha256)::text,'UTF8')),'hex');
 RETURN NEW;
END $$;
CREATE TRIGGER s6_plan_insert BEFORE INSERT ON s6_stored_plan FOR EACH ROW EXECUTE FUNCTION s6_plan_guard();
CREATE FUNCTION s6_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR p.evaluator_revision<>'stored-import-evaluator-v1' OR NEW.created_by<>p.created_by OR NEW.plan_hash<>p.plan_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale/unapproved plan';END IF;
 NEW.created_at:=clock_timestamp();NEW.finished_at:=NEW.created_at;NEW.creation_txid:=pg_current_xact_id();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('planId',p.id,'planHash',p.plan_hash)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE TRIGGER s6_run_insert BEFORE INSERT ON s6_stored_run FOR EACH ROW EXECUTE FUNCTION s6_run_guard();
CREATE FUNCTION s6_child_plan(w uuid,p uuid,r uuid) RETURNS s6_stored_plan LANGUAGE plpgsql AS $$
DECLARE out_plan s6_stored_plan%ROWTYPE;
BEGIN
 SELECT a.* INTO out_plan FROM s6_stored_plan a JOIN s6_stored_run b ON (a.workspace_id,a.project_id,a.id)=(b.workspace_id,b.project_id,b.plan_id)
 WHERE (b.workspace_id,b.project_id,b.id)=(w,p,r) AND b.creation_txid=pg_current_xact_id();
 IF NOT FOUND THEN RAISE EXCEPTION 'S6 child outside atomic creation';END IF;RETURN out_plan;
END $$;
CREATE FUNCTION s6_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE s jsonb;DECLARE payload jsonb;DECLARE arr jsonb;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT j INTO s FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=NEW.source AND (j->>'importId')::uuid=NEW.import_id;
 IF NOT FOUND OR NEW.normalized_sha256<>s->>'normalizedSha256' THEN RAISE EXCEPTION 'S6 unbound evidence';END IF;
 payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,NEW.source,NEW.import_id,p.created_at,p.max_age_days)->'receipt';
 IF NEW.kind='PAGE' THEN arr:=payload->'pages';ELSIF NEW.kind='ISSUE' THEN arr:=payload->'issues';ELSIF NEW.kind='SUMMARY' AND NEW.source='OPENSEO' THEN arr:=payload->'summary';
 ELSIF NEW.kind='CRAWL' AND NEW.source IN ('CRAWLSEO','CANONRY','OPENSEO') AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='OBSERVATION' AND NEW.source='ELMO' AND jsonb_typeof(payload->'observation')='object' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSE RAISE EXCEPTION 'S6 unsupported evidence kind';END IF;
 IF NEW.ordinal IS NULL OR jsonb_typeof(arr) IS DISTINCT FROM 'array' OR NEW.ordinal>jsonb_array_length(arr) THEN RAISE EXCEPTION 'S6 invalid evidence ordinal';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s6_evidence_insert BEFORE INSERT ON s6_stored_evidence FOR EACH ROW EXECUTE FUNCTION s6_evidence_guard();
CREATE FUNCTION s6_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE ev jsonb;DECLARE n int;DECLARE e s6_stored_evidence%ROWTYPE;DECLARE src jsonb;DECLARE data jsonb;DECLARE row_data jsonb;DECLARE page_hashes text[]:='{}';DECLARE issue_hashes text[]:='{}';DECLARE witnessed boolean:=false;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 IF NEW.catalog_version<>p.catalog_version OR NOT p.rule_ids ? NEW.rule_id THEN RAISE EXCEPTION 'S6 rule not selected';END IF;
 IF NOT s1_fixture_code_list_valid(NEW.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(NEW.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$') OR jsonb_array_length(NEW.reason_codes)<1 OR jsonb_typeof(NEW.evidence_ids)<>'array' OR jsonb_array_length(NEW.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.evidence_ids))<>jsonb_array_length(NEW.evidence_ids) OR NEW.matched_evidence_count<>jsonb_array_length(NEW.evidence_ids)+NEW.omitted_evidence_count THEN RAISE EXCEPTION 'S6 invalid result shape';END IF;
 n:=jsonb_array_length(NEW.evidence_ids);
 IF NOT s6_supported_rule(NEW.rule_id) THEN
  IF NEW.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR n<>0 OR NEW.matched_evidence_count<>0 THEN RAISE EXCEPTION 'S6 unsupported verdict';END IF;
 ELSIF NEW.status<>'COMPLETED' THEN RAISE EXCEPTION 'S6 supported result status';END IF;
 IF NEW.verdict IN ('FAIL','PARTIAL') AND n=0 OR NEW.verdict='NO_DATA' AND (n<>0 OR NEW.matched_evidence_count<>0) THEN RAISE EXCEPTION 'S6 evidence completeness';END IF;
 FOR ev IN SELECT j FROM jsonb_array_elements(NEW.evidence_ids) j LOOP
  SELECT * INTO e FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,(ev#>>'{}')::uuid);
  IF NOT FOUND THEN RAISE EXCEPTION 'S6 cross-run evidence';END IF;
  IF NEW.verdict='FAIL' THEN
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   IF NEW.rule_id<>'A-16' AND src->>'freshness'<>'FRESH' THEN RAISE EXCEPTION 'S6 stale source failure';END IF;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days)->'receipt';
   row_data:=CASE e.kind WHEN 'PAGE' THEN data->'pages'->(e.ordinal-1) WHEN 'ISSUE' THEN data->'issues'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='M-05' THEN
    IF e.source<>'OPENSEO' OR e.kind<>'ISSUE' OR row_data->>'sameDomain'<>'true' OR row_data->>'issueType' NOT IN ('redirect-chain','redirect-loop') THEN RAISE EXCEPTION 'S6 missing redirect witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-06' THEN
    IF e.source NOT IN ('CANONRY','OPENSEO') OR e.kind<>'PAGE' OR row_data->>'sameDomain'<>'true' OR NOT p.important_url_sha256 ? (row_data->>'urlSha256') OR NOT (coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) IN (404,410,429) OR coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) BETWEEN 500 AND 599) THEN RAISE EXCEPTION 'S6 missing important URL HTTP error witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-33' THEN
    IF e.source<>'OPENSEO' OR row_data->>'sameDomain'<>'true' THEN RAISE EXCEPTION 'S6 missing H1 witness';END IF;
    IF e.kind='PAGE' AND row_data->>'fetchClass'='OK' AND (row_data->>'statusCode')::int=200 AND (row_data->>'h1Count')::int=0 THEN page_hashes:=array_append(page_hashes,row_data->>'urlSha256');
    ELSIF e.kind='ISSUE' AND row_data->>'issueType'='missing-h1' THEN issue_hashes:=array_append(issue_hashes,row_data->>'urlSha256');
    ELSE RAISE EXCEPTION 'S6 invalid H1 witness';END IF;
   ELSIF NEW.rule_id='M-77' THEN
    IF e.source<>'CANONRY' OR e.kind<>'CRAWL' OR data#>>'{crawl,hasCrawlData}'<>'true' OR data#>>'{crawl,complete}'<>'false' THEN RAISE EXCEPTION 'S6 missing incomplete crawl witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='A-16' THEN
    IF e.source NOT IN ('CRAWLSEO','CANONRY','OPENSEO') OR e.kind<>'CRAWL' THEN RAISE EXCEPTION 'S6 invalid source coverage witness';END IF;
    IF (NEW.reason_codes ? 'SOURCE_STALE' AND src->>'freshness'='STALE') OR (NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT' AND
      (CASE e.source WHEN 'CRAWLSEO' THEN data->>'coverage' IN ('PARTIAL_LIMIT','PARTIAL_INCONSISTENT_COUNTS')
       WHEN 'OPENSEO' THEN jsonb_array_length(data->'crawlStopTypes')>0 OR data#>>'{pagesCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issuesCoverage,state}'='PARTIAL_LIMIT'
       ELSE (data#>>'{crawl,hasCrawlData}'='true' AND data#>>'{crawl,complete}'='false') OR data#>>'{pageCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issueListCoverage,state}'='PARTIAL_LIMIT' END)) THEN witnessed:=true;
    ELSE RAISE EXCEPTION 'S6 source not stale or limited';END IF;
   END IF;
  END IF;
 END LOOP;
 IF NEW.rule_id='M-33' AND page_hashes&&issue_hashes THEN witnessed:=true;END IF;
 IF NEW.verdict='FAIL' AND (NOT witnessed OR NOT ((NEW.rule_id='M-05' AND NEW.reason_codes ? 'REDIRECT_CHAIN_OR_LOOP') OR (NEW.rule_id='M-06' AND NEW.reason_codes ? 'IMPORTANT_URL_HTTP_ERROR') OR (NEW.rule_id='M-33' AND NEW.reason_codes ? 'MISSING_H1_ON_LOADED_PAGE') OR (NEW.rule_id='M-77' AND NEW.reason_codes ? 'CANONRY_CRAWL_INCOMPLETE') OR (NEW.rule_id='A-16' AND (NEW.reason_codes ? 'SOURCE_STALE' OR NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT')))) THEN RAISE EXCEPTION 'S6 unsupported failure reason';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s6_result_insert BEFORE INSERT ON s6_stored_rule_result FOR EACH ROW EXECUTE FUNCTION s6_result_guard();
CREATE FUNCTION s6_run_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;
BEGIN
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF (SELECT count(*) FROM s6_stored_rule_result WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))<>jsonb_array_length(p.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result rr WHERE (rr.workspace_id,rr.project_id,rr.run_id)=(e.workspace_id,e.project_id,e.run_id) AND rr.evidence_ids ? e.id::text))
 THEN RAISE EXCEPTION 'S6 incomplete atomic run';END IF;RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s6_run_atomic AFTER INSERT ON s6_stored_run DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s6_run_commit();
