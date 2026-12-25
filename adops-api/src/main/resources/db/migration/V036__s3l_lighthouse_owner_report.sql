-- S3l pinned already-saved Lighthouse native owner report; no transport, evaluator or provider binding.
-- Only typed masked receipt survives the parser boundary. Neither SQL nor digest authenticates producer or navigation.
CREATE TABLE s3_lighthouse_report_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 confirm_existing_owner_report boolean NOT NULL CHECK(confirm_existing_owner_report),
 receipt jsonb NOT NULL,preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),UNIQUE(workspace_id,project_id,id,config_version_id,raw_file_sha256),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 CHECK(expires_at=created_at+interval '15 minutes')
);
CREATE TABLE s3_lighthouse_report_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,config_version_id uuid NOT NULL,
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 confirm_owner_upload boolean NOT NULL CHECK(confirm_owner_upload),
 idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,preview_id),UNIQUE(workspace_id,project_id,created_by,idem_key),
 UNIQUE(workspace_id,project_id,config_version_id,raw_file_sha256),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,preview_id,config_version_id,raw_file_sha256)
 REFERENCES s3_lighthouse_report_preview(workspace_id,project_id,id,config_version_id,raw_file_sha256)
);
CREATE INDEX s3_lighthouse_report_preview_history ON s3_lighthouse_report_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3_lighthouse_report_import_history ON s3_lighthouse_report_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_lighthouse_report_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_lighthouse_report_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_lighthouse_report_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_lighthouse_report_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3_lighthouse_report_preview_scope ON s3_lighthouse_report_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3_lighthouse_report_import_scope ON s3_lighthouse_report_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);

-- Exact primitive token grammar; length counts UTF-8 bytes, not characters.
CREATE FUNCTION s3l_lighthouse_token(v text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN v IS NULL THEN convert_to('N;','UTF8') ELSE
  convert_to('V'||octet_length(convert_to(v,'UTF8'))::text||':','UTF8')||convert_to(v,'UTF8')||convert_to(';','UTF8') END
$$;

CREATE FUNCTION s3l_lighthouse_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=''::bytea;k text;audit_row jsonb;item jsonb;
BEGIN
 FOREACH k IN ARRAY ARRAY['normalizerRevision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','declaredOrigin','pageUrlSha256'] LOOP
  acc:=acc||s3l_lighthouse_token(r->>k);
 END LOOP;
 acc:=acc||s3l_lighthouse_token(to_char((r->>'observedAt')::timestamptz AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'));
 FOREACH k IN ARRAY ARRAY['rawFileSha256','rawFileBytes','formFactor'] LOOP acc:=acc||s3l_lighthouse_token(r->>k);END LOOP;
 FOREACH k IN ARRAY ARRAY['width','height','dprMilli'] LOOP acc:=acc||s3l_lighthouse_token(r->'configuredViewport'->>k);END LOOP;
 FOREACH k IN ARRAY ARRAY['populationCoverageKnown','authorizesMetricPass'] LOOP acc:=acc||s3l_lighthouse_token(r->>k);END LOOP;
 acc:=acc||s3l_lighthouse_token(jsonb_array_length(r->'audits')::text);
 FOR audit_row IN SELECT j.value FROM jsonb_array_elements(r->'audits') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  FOREACH k IN ARRAY ARRAY['auditKind','state','reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount'] LOOP acc:=acc||s3l_lighthouse_token(audit_row->>k);END LOOP;
  acc:=acc||s3l_lighthouse_token(jsonb_array_length(audit_row->'items')::text);
  FOR item IN SELECT j.value FROM jsonb_array_elements(audit_row->'items') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   FOREACH k IN ARRAY ARRAY['ordinal','resourceUrlSha256','totalBytes','wastedBytes'] LOOP acc:=acc||s3l_lighthouse_token(item->>k);END LOOP;
  END LOOP;
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;

CREATE FUNCTION s3l_lighthouse_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,domain text,recorded timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;viewport jsonb;audit_row jsonb;item jsonb;seen int:=0;prior int;observed timestamptz;reported int;retained int;zero_count int;unsupported_count int;limit_count int;ord int;total numeric;wasted numeric;
BEGIN
 IF NOT s3f_shape(r,ARRAY['normalizerRevision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','declaredOrigin','pageUrlSha256','observedAt','rawFileSha256','rawFileBytes','formFactor','configuredViewport','populationCoverageKnown','authorizesMetricPass','audits','normalizedSha256']) THEN RAISE EXCEPTION 'S3l invalid retained receipt shape';END IF;
 FOREACH k IN ARRAY ARRAY['normalizerRevision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','declaredOrigin','pageUrlSha256','observedAt','rawFileSha256','formFactor','normalizedSha256'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3l invalid retained text';END IF;
 END LOOP;
 IF r->>'normalizerRevision'<>'lighthouse-native-report-v1' OR r->>'sourceVersion'<>'12.8.2' OR r->>'sourceTrust'<>'OWNER_UPLOADED_UNVERIFIED'
  OR r->>'workspaceId'<>ws::text OR r->>'projectId'<>p::text OR r->>'configVersionId'<>cfg::text OR r->>'catalogVersionId'<>cat OR r->>'expectedDomain'<>domain
  OR r->>'declaredOrigin' NOT IN ('NATIVE_LOCAL','OPENSEO_NATIVE_EXPORT','PSI_NATIVE_LHR_EXPORT') OR r->>'formFactor' NOT IN ('mobile','desktop')
  OR NOT s3f_sha(r->'pageUrlSha256') OR NOT s3f_sha(r->'rawFileSha256') OR NOT s3f_sha(r->'normalizedSha256')
  OR r->'populationCoverageKnown'<>'false'::jsonb OR r->'authorizesMetricPass'<>'false'::jsonb
 THEN RAISE EXCEPTION 'S3l invalid retained declarations';END IF;
 IF r->>'observedAt' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\.[0-9]{1,6})?Z$' THEN RAISE EXCEPTION 'S3l invalid observation time';END IF;
 observed:=(r->>'observedAt')::timestamptz;
 IF NOT isfinite(observed) OR observed<'1970-01-01T00:00:00Z'::timestamptz OR observed>'9999-12-31T23:59:59.999999Z'::timestamptz OR observed>recorded
  OR to_char(observed AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS')<>left(r->>'observedAt',19) THEN RAISE EXCEPTION 'S3l invalid observation time';END IF;
 IF jsonb_typeof(r->'rawFileBytes') IS DISTINCT FROM 'number' OR r->>'rawFileBytes' !~ '^[1-9][0-9]{0,6}$' OR (r->>'rawFileBytes')::int>4194304 THEN RAISE EXCEPTION 'S3l invalid raw file size';END IF;
 viewport:=r->'configuredViewport';
 IF NOT s3f_shape(viewport,ARRAY['width','height','dprMilli']) THEN RAISE EXCEPTION 'S3l invalid configured viewport';END IF;
 FOREACH k IN ARRAY ARRAY['width','height','dprMilli'] LOOP
  IF jsonb_typeof(viewport->k) IS DISTINCT FROM 'number' OR viewport->>k !~ '^[1-9][0-9]{0,4}$' OR (viewport->>k)::int>10000 THEN RAISE EXCEPTION 'S3l invalid configured viewport';END IF;
 END LOOP;
 IF jsonb_typeof(r->'audits') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'audits')<>3 THEN RAISE EXCEPTION 'S3l invalid audit summaries';END IF;
 FOR audit_row IN SELECT j.value FROM jsonb_array_elements(r->'audits') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  seen:=seen+1;
  IF NOT s3f_shape(audit_row,ARRAY['auditKind','state','reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount','items'])
   OR jsonb_typeof(audit_row->'auditKind') IS DISTINCT FROM 'string' OR audit_row->>'auditKind' IS DISTINCT FROM (ARRAY['JS_UNUSED','CSS_UNUSED','IMAGE_RESPONSIVE'])[seen]
   OR jsonb_typeof(audit_row->'state') IS DISTINCT FROM 'string' OR audit_row->>'state' NOT IN ('MISSING','UNAVAILABLE','MEASURED')
   OR jsonb_typeof(audit_row->'items') IS DISTINCT FROM 'array'
  THEN RAISE EXCEPTION 'S3l invalid audit summary';END IF;
  IF audit_row->>'state'<>'MEASURED' THEN
   FOREACH k IN ARRAY ARRAY['reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount'] LOOP
    IF jsonb_typeof(audit_row->k) IS DISTINCT FROM 'null' THEN RAISE EXCEPTION 'S3l unavailable counts must be unknown';END IF;
   END LOOP;
   IF jsonb_array_length(audit_row->'items')<>0 THEN RAISE EXCEPTION 'S3l unavailable items forbidden';END IF;
   CONTINUE;
  END IF;
  FOREACH k IN ARRAY ARRAY['reportedItemCount','retainedItemCount','omittedZeroCount','omittedUnsupportedCount','omittedLimitCount'] LOOP
   IF jsonb_typeof(audit_row->k) IS DISTINCT FROM 'number' OR audit_row->>k !~ '^(0|[1-9][0-9]{0,2})$' OR (audit_row->>k)::int>500 THEN RAISE EXCEPTION 'S3l invalid audit counts';END IF;
  END LOOP;
  reported:=(audit_row->>'reportedItemCount')::int;retained:=(audit_row->>'retainedItemCount')::int;zero_count:=(audit_row->>'omittedZeroCount')::int;unsupported_count:=(audit_row->>'omittedUnsupportedCount')::int;limit_count:=(audit_row->>'omittedLimitCount')::int;
  IF retained>100 OR retained<>jsonb_array_length(audit_row->'items') OR reported<>retained+zero_count+unsupported_count+limit_count OR (limit_count>0 AND retained<>100) THEN RAISE EXCEPTION 'S3l inconsistent audit counts';END IF;
  prior:=0;
  FOR item IN SELECT j.value FROM jsonb_array_elements(audit_row->'items') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   IF NOT s3f_shape(item,ARRAY['ordinal','resourceUrlSha256','totalBytes','wastedBytes']) OR NOT s3f_sha(item->'resourceUrlSha256') THEN RAISE EXCEPTION 'S3l invalid retained item';END IF;
   FOREACH k IN ARRAY ARRAY['ordinal','totalBytes','wastedBytes'] LOOP
    IF jsonb_typeof(item->k) IS DISTINCT FROM 'number' OR item->>k !~ '^[1-9][0-9]{0,9}$' OR (item->>k)::numeric>1000000000 THEN RAISE EXCEPTION 'S3l invalid item number';END IF;
   END LOOP;
   ord:=(item->>'ordinal')::int;total:=(item->>'totalBytes')::numeric;wasted:=(item->>'wastedBytes')::numeric;
   IF ord<=prior OR ord>reported-limit_count OR wasted>total THEN RAISE EXCEPTION 'S3l invalid item order or byte estimate';END IF;
   prior:=ord;
  END LOOP;
 END LOOP;
 IF s3l_lighthouse_normalized_digest(r) IS DISTINCT FROM r->>'normalizedSha256' THEN RAISE EXCEPTION 'S3l normalized digest mismatch';END IF;
END $$;

CREATE FUNCTION s3l_lighthouse_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid; current_domain text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT p.current_config_id,substring(c.payload->>'siteUrl' FROM '^https?://([^/:?#]+)') INTO current_cfg,current_domain
 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id)
 WHERE (p.workspace_id,p.id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.expected_domain IS DISTINCT FROM current_domain OR NEW.catalog_version<>'2026-12-23-v1' OR NOT NEW.confirm_existing_owner_report THEN RAISE EXCEPTION 'S3l stale or unapproved configuration';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 IF (SELECT count(*) FROM s3_lighthouse_report_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 OR
 (SELECT count(*) FROM s3_lighthouse_report_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3l preview limit';END IF;
 PERFORM s3l_lighthouse_validate(NEW.receipt,NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,NEW.expected_domain,NEW.created_at);
 IF NEW.preview_hash IS DISTINCT FROM NEW.receipt->>'normalizedSha256' OR NEW.raw_file_sha256 IS DISTINCT FROM NEW.receipt->>'rawFileSha256' THEN RAISE EXCEPTION 'S3l preview hash mismatch';END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION s3l_lighthouse_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_lighthouse_report_preview%ROWTYPE; current_cfg uuid;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO pr FROM s3_lighthouse_report_preview WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 NEW.created_at:=clock_timestamp();
 IF NOT FOUND OR pr.id IS NULL OR pr.created_by IS DISTINCT FROM NEW.created_by OR NOT NEW.confirm_owner_upload OR NOT pr.confirm_existing_owner_report
   OR pr.preview_hash IS DISTINCT FROM NEW.preview_hash OR pr.expires_at<=NEW.created_at OR pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1'
   OR NEW.config_version_id IS DISTINCT FROM pr.config_version_id OR NEW.raw_file_sha256 IS DISTINCT FROM pr.raw_file_sha256
 THEN RAISE EXCEPTION 'S3l invalid or stale confirmation';END IF;
 NEW.request_sha256:=encode(sha256(s3l_lighthouse_token('lighthouse-owner-report-confirm-v1')||s3l_lighthouse_token(NEW.workspace_id::text)||s3l_lighthouse_token(NEW.project_id::text)||s3l_lighthouse_token(NEW.created_by)||s3l_lighthouse_token(NEW.preview_id::text)||s3l_lighthouse_token(NEW.preview_hash)||s3l_lighthouse_token('true')),'hex');
 RETURN NEW;
END $$;
CREATE TRIGGER s3l_lighthouse_preview_insert BEFORE INSERT ON s3_lighthouse_report_preview FOR EACH ROW EXECUTE FUNCTION s3l_lighthouse_preview_guard();
CREATE TRIGGER s3l_lighthouse_import_insert BEFORE INSERT ON s3_lighthouse_report_import FOR EACH ROW EXECUTE FUNCTION s3l_lighthouse_import_guard();
CREATE TRIGGER s3l_lighthouse_preview_immutable BEFORE UPDATE OR DELETE ON s3_lighthouse_report_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3l_lighthouse_import_immutable BEFORE UPDATE OR DELETE ON s3_lighthouse_report_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3l_lighthouse_preview_no_truncate BEFORE TRUNCATE ON s3_lighthouse_report_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3l_lighthouse_import_no_truncate BEFORE TRUNCATE ON s3_lighthouse_report_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
