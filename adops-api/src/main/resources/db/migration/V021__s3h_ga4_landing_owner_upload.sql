-- S3h owner-uploaded, unverified GA4 organic landing export (session scope only). No provider dispatch, credentials, raw property identifiers, paths or query strings, CSV bytes or filenames.
CREATE TABLE s3_ga4_landing_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 created_by text NOT NULL,expected_origin varchar(512) NOT NULL CHECK(expected_origin ~ '^https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?/$'),
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE TABLE s3_ga4_landing_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL DEFAULT 'COMPLETED' CHECK(status='COMPLETED'),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,preview_id),
 UNIQUE(workspace_id,project_id,created_by,idem_key),
 FOREIGN KEY(workspace_id,project_id,preview_id) REFERENCES s3_ga4_landing_preview(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE INDEX s3h_preview_history ON s3_ga4_landing_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3h_import_history ON s3_ga4_landing_import(workspace_id,project_id,created_at DESC,id);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_ga4_landing_preview','s3_ga4_landing_import'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY s3h_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3h_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s3h_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
-- Reuse V018 exact shape, SHA and length-prefixed UTF-8 field helpers.
CREATE FUNCTION s3h_normalized_digest(q jsonb,origin text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE m jsonb:=q->'declared';DECLARE r jsonb;DECLARE z jsonb;DECLARE v text;DECLARE b bytea:=''::bytea;
BEGIN
 FOREACH v IN ARRAY ARRAY[q->>'revision',q->>'sourceTrust',q->>'workspaceId',q->>'projectId',q->>'configVersionId',origin,q->>'rawFileSha256',m->>'propertyIdSha256',m->>'propertyTimezone',m->>'originSha256',m->>'startDate',m->>'endDate',m->>'sessionSource',m->>'sessionMedium',m->>'confirmSingleWebHostname',m->>'confirmOnlyDeclaredFilters',m->>'thresholding',m->>'sampling',m->>'locale',m->>'delimiter',m#>>'{mapping,landingPage}',m#>>'{mapping,sessions}',m#>>'{mapping,engagedSessions}',q->>'returnedRows'] LOOP b:=b||s3f_digest_field(v);END LOOP;
 FOR r IN SELECT j FROM jsonb_array_elements(q->'rows') j LOOP
  FOREACH v IN ARRAY ARRAY[r->>'ordinal',r->>'landingKind',r->>'landingPathSha256',r->>'sessions',r->>'engagedSessions',jsonb_array_length(r->'zeroEncoded')::text] LOOP b:=b||s3f_digest_field(v);END LOOP;
  FOR z IN SELECT j FROM jsonb_array_elements(r->'zeroEncoded') j LOOP b:=b||s3f_digest_field(z#>>'{}');END LOOP;
 END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3h_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE q jsonb:=NEW.receipt;DECLARE m jsonb:=q->'declared';DECLARE map jsonb;DECLARE r jsonb;DECLARE z jsonb;DECLARE k text;DECLARE n int:=0;DECLARE count_val numeric;DECLARE sessions numeric;DECLARE engaged numeric;DECLARE start_d date;DECLARE end_d date;DECLARE today date;DECLARE parsed timestamptz;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) OR NEW.expected_origin IS DISTINCT FROM (SELECT substring(payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' FROM s1_config WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.config_version_id)) THEN RAISE EXCEPTION 'S3h config/origin stale';END IF;
 IF (SELECT count(*) FROM s3_ga4_landing_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 OR (SELECT count(*) FROM s3_ga4_landing_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3h preview cap';END IF;
 IF octet_length(q::text)>1048576 OR NOT s3f_shape(q,ARRAY['workspaceId','projectId','configVersionId','importId','revision','sourceTrust','declared','rawFileSha256','rawFileBytes','normalizedSha256','parsedAt','coverage','returnedRows','rows','populationCoverageKnown','authorizesMetricPass'])
 OR ROW(q->>'workspaceId',q->>'projectId',q->>'configVersionId',q->>'importId',q->>'revision',q->>'sourceTrust',q->>'coverage') IS DISTINCT FROM ROW(NEW.workspace_id::text,NEW.project_id::text,NEW.config_version_id::text,NEW.id::text,'ga4-landing-csv-v1','OWNER_UPLOADED_UNVERIFIED','OWNER_EXPORTED_ROWS_UNKNOWN')
 OR q->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb OR q->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR NOT s3f_sha(q->'rawFileSha256') OR NOT s3f_sha(q->'normalizedSha256')
 OR jsonb_typeof(q->'rawFileBytes') IS DISTINCT FROM 'number' OR NOT coalesce(q->>'rawFileBytes' ~ '^[0-9]{1,7}$',false) OR (q->>'rawFileBytes')::int NOT BETWEEN 1 AND 1048576
 OR jsonb_typeof(q->'returnedRows') IS DISTINCT FROM 'number' OR NOT coalesce(q->>'returnedRows' ~ '^[0-9]{1,4}$',false) OR (q->>'returnedRows')::int NOT BETWEEN 0 AND 1000 OR jsonb_typeof(q->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'rows')<>(q->>'returnedRows')::int THEN RAISE EXCEPTION 'S3h invalid receipt shape/binding';END IF;
 IF NOT s3f_shape(m,ARRAY['propertyIdSha256','propertyTimezone','originSha256','startDate','endDate','sessionSource','sessionMedium','confirmSingleWebHostname','confirmOnlyDeclaredFilters','thresholding','sampling','locale','delimiter','mapping'])
 OR NOT s3f_sha(m->'propertyIdSha256') OR NOT s3f_sha(m->'originSha256') OR m->>'originSha256'<>encode(sha256(convert_to(NEW.expected_origin,'UTF8')),'hex')
 OR jsonb_typeof(m->'propertyTimezone') IS DISTINCT FROM 'string' OR length(m->>'propertyTimezone') NOT BETWEEN 1 AND 128 OR NOT EXISTS(SELECT 1 FROM pg_timezone_names WHERE name=m->>'propertyTimezone')
 OR m->>'sessionSource' IS DISTINCT FROM 'google' OR m->>'sessionMedium' IS DISTINCT FROM 'organic'
 OR m->'confirmSingleWebHostname' IS DISTINCT FROM 'true'::jsonb OR m->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb
 OR NOT coalesce(m->>'thresholding' IN ('APPLIED','NOT_APPLIED','UNKNOWN'),false) OR NOT coalesce(m->>'sampling' IN ('APPLIED','NOT_APPLIED','UNKNOWN'),false)
 OR NOT coalesce(m->>'locale' IN ('EN','RU','OTHER'),false) OR NOT coalesce(m->>'delimiter' IN ('COMMA','SEMICOLON'),false) THEN RAISE EXCEPTION 'S3h invalid declaration';END IF;
 IF jsonb_typeof(m->'startDate') IS DISTINCT FROM 'string' OR jsonb_typeof(m->'endDate') IS DISTINCT FROM 'string' OR NOT coalesce(m->>'startDate'~'^\d{4}-\d{2}-\d{2}$',false) OR NOT coalesce(m->>'endDate'~'^\d{4}-\d{2}-\d{2}$',false) THEN RAISE EXCEPTION 'S3h date shape';END IF;
 start_d:=(m->>'startDate')::date;end_d:=(m->>'endDate')::date;today:=(clock_timestamp() AT TIME ZONE (m->>'propertyTimezone'))::date;
 IF end_d<start_d OR end_d-start_d>=90 OR end_d>=today THEN RAISE EXCEPTION 'S3h invalid date range';END IF;
 IF jsonb_typeof(q->'parsedAt') IS DISTINCT FROM 'string' OR NOT coalesce(q->>'parsedAt'~'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$',false) THEN RAISE EXCEPTION 'S3h invalid parse timestamp';END IF;
 parsed:=(q->>'parsedAt')::timestamptz;IF NOT isfinite(parsed) OR parsed>clock_timestamp() OR parsed<clock_timestamp()-interval '2 minutes' THEN RAISE EXCEPTION 'S3h invalid parse age';END IF;
 map:=m->'mapping';
 IF NOT s3f_shape(map,ARRAY['landingPage','sessions','engagedSessions']) THEN RAISE EXCEPTION 'S3h invalid mapping';END IF;
 FOREACH k IN ARRAY ARRAY['landingPage','sessions','engagedSessions'] LOOP
  IF jsonb_typeof(map->k) IS DISTINCT FROM 'number' OR NOT coalesce(map->>k~'^[0-2]$',false) THEN RAISE EXCEPTION 'S3h invalid mapping index';END IF;
 END LOOP;
 IF (SELECT count(DISTINCT value) FROM jsonb_each(map))<>3 THEN RAISE EXCEPTION 'S3h duplicate mapping index';END IF;
 IF (SELECT count(DISTINCT ROW(j->>'landingKind',j->>'landingPathSha256')) FROM jsonb_array_elements(q->'rows') j)<>(q->>'returnedRows')::int THEN RAISE EXCEPTION 'S3h duplicate row identity';END IF;
 FOR r IN SELECT j FROM jsonb_array_elements(q->'rows') j LOOP
  n:=n+1;
  IF NOT s3f_shape(r,ARRAY['ordinal','landingKind','landingPathSha256','sessions','engagedSessions','zeroEncoded']) OR jsonb_typeof(r->'ordinal') IS DISTINCT FROM 'number' OR r->>'ordinal' IS DISTINCT FROM n::text
  OR NOT coalesce(r->>'landingKind' IN ('PATH','NOT_SET','OTHER'),false) OR (r->>'landingKind'='PATH' AND NOT s3f_sha(r->'landingPathSha256')) OR (r->>'landingKind'<>'PATH' AND r->'landingPathSha256' IS DISTINCT FROM 'null'::jsonb)
  OR jsonb_typeof(r->'zeroEncoded') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'zeroEncoded')>2 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements(r->'zeroEncoded'))<>jsonb_array_length(r->'zeroEncoded') THEN RAISE EXCEPTION 'S3h invalid row identity';END IF;
  FOREACH k IN ARRAY ARRAY['sessions','engagedSessions'] LOOP
   IF r->k<>'null'::jsonb THEN
    IF jsonb_typeof(r->k) IS DISTINCT FROM 'number' OR NOT coalesce(r->>k~'^[0-9]{1,16}$',false) OR (r->>k)::numeric NOT BETWEEN 1 AND 9007199254740991 THEN RAISE EXCEPTION 'S3h invalid positive session metric';END IF;
   END IF;
  END LOOP;
  IF r->'zeroEncoded' IS DISTINCT FROM (SELECT coalesce(jsonb_agg(j ORDER BY array_position(ARRAY['SESSIONS','ENGAGED_SESSIONS'],j#>>'{}')),'[]'::jsonb) FROM jsonb_array_elements(r->'zeroEncoded') j) THEN RAISE EXCEPTION 'S3h invalid encoded zero order';END IF;
  FOR z IN SELECT j FROM jsonb_array_elements(r->'zeroEncoded') j LOOP
   IF jsonb_typeof(z) IS DISTINCT FROM 'string' OR z#>>'{}' NOT IN ('SESSIONS','ENGAGED_SESSIONS') OR r->(CASE z#>>'{}' WHEN 'SESSIONS' THEN 'sessions' ELSE 'engagedSessions' END) IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3h invalid encoded zero';END IF;
  END LOOP;
  sessions:=(r->>'sessions')::numeric;engaged:=(r->>'engagedSessions')::numeric;
  IF engaged>sessions OR (engaged IS NOT NULL AND r->'zeroEncoded' ? 'SESSIONS') THEN RAISE EXCEPTION 'S3h inconsistent metrics';END IF;
 END LOOP;
 IF s3h_normalized_digest(q,NEW.expected_origin)<>q->>'normalizedSha256' THEN RAISE EXCEPTION 'S3h normalized digest mismatch';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 NEW.preview_hash:=encode(sha256(convert_to(jsonb_build_object('workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'previewId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'expectedOrigin',NEW.expected_origin,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'receipt',q)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE TRIGGER s3h_preview_insert BEFORE INSERT ON s3_ga4_landing_preview FOR EACH ROW EXECUTE FUNCTION s3h_preview_guard();
CREATE FUNCTION s3h_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s3_ga4_landing_preview%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s3_ga4_landing_preview WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 IF NOT FOUND OR p.created_by<>NEW.created_by OR p.preview_hash<>NEW.preview_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S3h stale/unapproved preview';END IF;
 NEW.created_at:=clock_timestamp();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('previewId',NEW.preview_id,'previewHash',NEW.preview_hash,'confirmOwnerUpload',true)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE TRIGGER s3h_import_insert BEFORE INSERT ON s3_ga4_landing_import FOR EACH ROW EXECUTE FUNCTION s3h_import_guard();
