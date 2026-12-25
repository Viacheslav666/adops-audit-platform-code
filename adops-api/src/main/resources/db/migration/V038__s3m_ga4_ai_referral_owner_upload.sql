-- S3m owner-uploaded GA4 session-source observation. No provider traffic or raw report values.
CREATE TABLE s3_ga4_ai_referral_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 CHECK(expires_at=created_at+interval '15 minutes')
);
CREATE TABLE s3_ga4_ai_referral_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 confirm_owner_upload boolean NOT NULL CHECK(confirm_owner_upload),
 idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL DEFAULT 'COMMITTED' CHECK(status='COMMITTED'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,preview_id),UNIQUE(workspace_id,project_id,created_by,idem_key),
 UNIQUE(workspace_id,project_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by)
 REFERENCES s3_ga4_ai_referral_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3m_ai_referral_preview_history ON s3_ga4_ai_referral_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3m_ai_referral_import_history ON s3_ga4_ai_referral_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_ga4_ai_referral_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_ga4_ai_referral_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_ga4_ai_referral_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_ga4_ai_referral_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3m_ai_referral_preview_scope ON s3_ga4_ai_referral_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3m_ai_referral_import_scope ON s3_ga4_ai_referral_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);

-- Exact V018/V021 signed big-endian byte-length tokens, independent of JSON key order.
CREATE FUNCTION s3m_ai_referral_time(v timestamptz) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT to_char(v AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"')
$$;
CREATE FUNCTION s3m_ai_referral_declaration_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=''::bytea;k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['normalizerRevision','bindingRevision','hostListRevision','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','propertyIdSha256','propertyTimezone','currentStartDate','currentEndDate','priorStartDate','priorEndDate','declaredExportedAt','currentEndExclusiveAt','sourceSelection','thresholding','sampling','dataLossFromOtherRow','declaredProviderRowCount','confirmSingleWebHostname','confirmSamePropertySessionScopeAndFilters','confirmLandingPathWithoutQueryAndNoSensitiveData','confirmExistingExportNoJoinedRows'] LOOP
  IF k IN ('declaredExportedAt','currentEndExclusiveAt') THEN
   acc:=acc||s3f_digest_field(s3m_ai_referral_time((r->>k)::timestamptz));
  ELSE acc:=acc||s3f_digest_field(r->>k);END IF;
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;
CREATE FUNCTION s3m_ai_referral_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=''::bytea;k text;item jsonb;
BEGIN
 FOREACH k IN ARRAY ARRAY['declarationSha256','receiptId','parsedAt','rawFileSha256','rawFileBytes','coverage','populationCoverageKnown','authorizesMetricPass','returnedRows','knownReferralPathRows','knownReferralNoPathRows','knownNonReferralRows','unrecognizedSourceRows'] LOOP
  IF k='parsedAt' THEN acc:=acc||s3f_digest_field(s3m_ai_referral_time((r->>k)::timestamptz));
  ELSE acc:=acc||s3f_digest_field(r->>k);END IF;
 END LOOP;
 FOR item IN SELECT j.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  FOREACH k IN ARRAY ARRAY['ordinal','date','classification','sourceHost','landingKind','landingPathSha256','sessionsState','reportedSessions'] LOOP
   acc:=acc||s3f_digest_field(item->>k);
  END LOOP;
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;
CREATE FUNCTION s3m_ai_referral_preview_digest(pr s3_ga4_ai_referral_preview) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT encode(sha256(s3f_digest_field('ga4-ai-referral-preview-hash-v1')||s3f_digest_field(pr.workspace_id::text)||
  s3f_digest_field(pr.project_id::text)||s3f_digest_field(pr.config_version_id::text)||s3f_digest_field(pr.catalog_version)||
  s3f_digest_field(pr.id::text)||s3f_digest_field(pr.created_by)||s3f_digest_field(s3m_ai_referral_time(pr.created_at))||
  s3f_digest_field(s3m_ai_referral_time(pr.expires_at))||s3f_digest_field(pr.declaration_sha256)||s3f_digest_field(pr.receipt->>'normalizedSha256')),'hex')
$$;
CREATE FUNCTION s3m_ai_referral_request_digest(im s3_ga4_ai_referral_import) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT encode(sha256(s3f_digest_field('ga4-ai-referral-confirm-hash-v1')||s3f_digest_field(im.workspace_id::text)||
  s3f_digest_field(im.project_id::text)||s3f_digest_field(im.created_by)||s3f_digest_field(im.preview_id::text)||
  s3f_digest_field(im.preview_hash)||s3f_digest_field(im.confirm_owner_upload::text)),'hex')
$$;

-- Independent structural, identity, date, classification and digest validation. Does not
-- authenticate the owner-declared property, reported attribution, or completeness.
CREATE FUNCTION s3m_ai_referral_validate(r jsonb,ws uuid,prj uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;item jsonb;n int:=0;cls text;kind text;state text;host text;current_start date;current_end date;prior_start date;prior_end date;
 date_row date;instant_value timestamptz;exported timestamptz;parsed timestamptz;end_exclusive timestamptz;
 path_count int:=0;nopath_count int:=0;nonref_count int:=0;unknown_count int:=0;
BEGIN
 IF octet_length(r::text)>1048576 OR NOT s3f_shape(r,ARRAY[
 'workspaceId','projectId','configVersionId','catalogVersionId','receiptId','sourceTrust','normalizerRevision','bindingRevision','hostListRevision',
 'expectedOriginSha256','propertyIdSha256','propertyTimezone','currentStartDate','currentEndDate','priorStartDate','priorEndDate','declaredExportedAt','currentEndExclusiveAt',
 'sourceSelection','thresholding','sampling','dataLossFromOtherRow','declaredProviderRowCount','confirmSingleWebHostname','confirmSamePropertySessionScopeAndFilters',
 'confirmLandingPathWithoutQueryAndNoSensitiveData','confirmExistingExportNoJoinedRows','parsedAt','rawFileSha256','rawFileBytes','declarationSha256',
 'normalizedSha256','returnedRows','knownReferralPathRows','knownReferralNoPathRows','knownNonReferralRows','unrecognizedSourceRows','coverage',
 'populationCoverageKnown','authorizesMetricPass','rows']) THEN RAISE EXCEPTION 'S3m invalid receipt shape';END IF;
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','receiptId','sourceTrust','normalizerRevision','bindingRevision','hostListRevision',
 'propertyTimezone','currentStartDate','currentEndDate','priorStartDate','priorEndDate','declaredExportedAt','currentEndExclusiveAt',
 'sourceSelection','thresholding','sampling','dataLossFromOtherRow','parsedAt','coverage'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3m invalid retained text';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','propertyIdSha256','rawFileSha256','declarationSha256','normalizedSha256'] LOOP
  IF NOT s3f_sha(r->k) THEN RAISE EXCEPTION 'S3m invalid retained digest';END IF;
 END LOOP;
 IF ROW(r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'receiptId',r->>'expectedOriginSha256')
     IS DISTINCT FROM ROW(ws::text,prj::text,cfg::text,cat,rid::text,origin_sha)
  OR cat<>'2026-12-23-v1' OR origin_sha IS NULL
  OR r->>'sourceTrust'<>'OWNER_UPLOADED_UNVERIFIED' OR r->>'normalizerRevision'<>'ga4-ai-referral-csv-v1'
  OR r->>'bindingRevision'<>'ga4-ai-referral-owner-v1' OR r->>'hostListRevision'<>'ai-hosts-exact-v1'
  OR r->>'coverage'<>'OWNER_EXPORTED_ROWS_UNKNOWN' OR r->'populationCoverageKnown'<>'false'::jsonb OR r->'authorizesMetricPass'<>'false'::jsonb
  OR r->>'sourceSelection' NOT IN ('OWNER_EXPORTED_ALL_AVAILABLE_ROWS','OWNER_SELECTED_ROWS') THEN RAISE EXCEPTION 'S3m invalid retained binding';END IF;
 FOREACH k IN ARRAY ARRAY['thresholding','sampling','dataLossFromOtherRow'] LOOP
  IF r->>k NOT IN ('YES','NO','UNKNOWN') THEN RAISE EXCEPTION 'S3m invalid quality declaration';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['confirmSingleWebHostname','confirmSamePropertySessionScopeAndFilters','confirmLandingPathWithoutQueryAndNoSensitiveData','confirmExistingExportNoJoinedRows'] LOOP
  IF r->k IS DISTINCT FROM 'true'::jsonb THEN RAISE EXCEPTION 'S3m missing owner declaration';END IF;
 END LOOP;
 IF length(r->>'propertyTimezone') NOT BETWEEN 1 AND 128 OR NOT EXISTS(SELECT 1 FROM pg_timezone_names WHERE name=r->>'propertyTimezone') THEN RAISE EXCEPTION 'S3m invalid property timezone';END IF;
 FOREACH k IN ARRAY ARRAY['currentStartDate','currentEndDate','priorStartDate','priorEndDate'] LOOP
  IF r->>k !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' OR to_char((r->>k)::date,'YYYY-MM-DD')<>r->>k THEN RAISE EXCEPTION 'S3m invalid retained date';END IF;
 END LOOP;
 current_start:=(r->>'currentStartDate')::date;current_end:=(r->>'currentEndDate')::date;prior_start:=(r->>'priorStartDate')::date;prior_end:=(r->>'priorEndDate')::date;
 IF prior_start<'1970-01-01'::date OR current_end>'9999-12-30'::date OR current_end-current_start<>27 OR prior_end-prior_start<>27 OR current_start-prior_end<>1 THEN RAISE EXCEPTION 'S3m invalid date windows';END IF;
 FOREACH k IN ARRAY ARRAY['declaredExportedAt','currentEndExclusiveAt','parsedAt'] LOOP
  IF r->>k !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\.[0-9]{1,6})?Z$' THEN RAISE EXCEPTION 'S3m invalid UTC timestamp shape';END IF;
  instant_value:=(r->>k)::timestamptz;
  IF NOT isfinite(instant_value) OR instant_value<'1970-01-01T00:00:00Z'::timestamptz OR instant_value>'9999-12-31T23:59:59.999999Z'::timestamptz
   OR left(s3m_ai_referral_time(instant_value),19)<>left(r->>k,19) THEN RAISE EXCEPTION 'S3m invalid UTC timestamp';END IF;
 END LOOP;
 parsed:=(r->>'parsedAt')::timestamptz;exported:=(r->>'declaredExportedAt')::timestamptz;end_exclusive:=(r->>'currentEndExclusiveAt')::timestamptz;
 IF NOT isfinite(recorded) OR recorded IS NULL OR parsed>recorded OR exported>parsed
  OR (exported AT TIME ZONE (r->>'propertyTimezone'))::date-current_end<3
  OR end_exclusive IS DISTINCT FROM ((current_end+1)::timestamp AT TIME ZONE (r->>'propertyTimezone'))
 THEN RAISE EXCEPTION 'S3m invalid retained time binding';END IF;
 IF jsonb_typeof(r->'rawFileBytes') IS DISTINCT FROM 'number' OR r->>'rawFileBytes' !~ '^[1-9][0-9]{0,6}$' OR (r->>'rawFileBytes')::int>1048576 THEN RAISE EXCEPTION 'S3m invalid raw file size';END IF;
 FOREACH k IN ARRAY ARRAY['returnedRows','knownReferralPathRows','knownReferralNoPathRows','knownNonReferralRows','unrecognizedSourceRows'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'number' OR r->>k !~ '^(0|[1-9][0-9]{0,3})$' OR (r->>k)::int>1000 THEN RAISE EXCEPTION 'S3m invalid retained counts';END IF;
 END LOOP;
 IF r->'declaredProviderRowCount'<>'null'::jsonb THEN
  IF jsonb_typeof(r->'declaredProviderRowCount') IS DISTINCT FROM 'number' OR r->>'declaredProviderRowCount' !~ '^(0|[1-9][0-9]{0,15})$'
   OR (r->>'declaredProviderRowCount')::numeric>9007199254740991 OR (r->>'declaredProviderRowCount')::numeric<(r->>'returnedRows')::int
   OR (r->>'sourceSelection'='OWNER_EXPORTED_ALL_AVAILABLE_ROWS' AND (r->>'declaredProviderRowCount')::numeric<>(r->>'returnedRows')::int)
  THEN RAISE EXCEPTION 'S3m inconsistent declared row count';END IF;
 END IF;
 IF jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'rows')<>(r->>'returnedRows')::int THEN RAISE EXCEPTION 'S3m inconsistent returned row count';END IF;
 FOR item IN SELECT j.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  n:=n+1;
  IF NOT s3f_shape(item,ARRAY['ordinal','date','classification','sourceHost','landingKind','landingPathSha256','sessionsState','reportedSessions'])
   OR jsonb_typeof(item->'ordinal') IS DISTINCT FROM 'number' OR item->>'ordinal' IS DISTINCT FROM n::text
   OR jsonb_typeof(item->'date') IS DISTINCT FROM 'string' OR item->>'date' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
   OR jsonb_typeof(item->'classification') IS DISTINCT FROM 'string' OR jsonb_typeof(item->'sessionsState') IS DISTINCT FROM 'string'
  THEN RAISE EXCEPTION 'S3m invalid row shape or ordinal';END IF;
  date_row:=(item->>'date')::date;
  IF date_row<prior_start OR date_row>current_end OR to_char(date_row,'YYYY-MM-DD')<>item->>'date' THEN RAISE EXCEPTION 'S3m invalid row date';END IF;
  cls:=item->>'classification';kind:=item->>'landingKind';state:=item->>'sessionsState';host:=item->>'sourceHost';
  IF cls='UNRECOGNIZED_SOURCE' THEN
   unknown_count:=unknown_count+1;
   IF item->'sourceHost' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3m unknown source must be discarded';END IF;
  ELSIF cls IN ('KNOWN_REFERRAL_PATH','KNOWN_REFERRAL_NO_PATH','KNOWN_NON_REFERRAL') THEN
   IF jsonb_typeof(item->'sourceHost') IS DISTINCT FROM 'string' OR host NOT IN ('chatgpt.com','chat.openai.com','claude.ai','perplexity.ai','gemini.google.com','copilot.microsoft.com') THEN RAISE EXCEPTION 'S3m invalid known source';END IF;
  ELSE RAISE EXCEPTION 'S3m invalid classification';END IF;
  IF cls='KNOWN_REFERRAL_PATH' THEN
   path_count:=path_count+1;
   IF jsonb_typeof(item->'landingKind') IS DISTINCT FROM 'string' OR kind<>'PATH' OR NOT s3f_sha(item->'landingPathSha256') THEN RAISE EXCEPTION 'S3m invalid retained path';END IF;
   IF state='POSITIVE' THEN
    IF jsonb_typeof(item->'reportedSessions') IS DISTINCT FROM 'number' OR item->>'reportedSessions' !~ '^[1-9][0-9]{0,15}$' OR (item->>'reportedSessions')::numeric>9007199254740991 THEN RAISE EXCEPTION 'S3m invalid positive metric';END IF;
   ELSIF state='EXPLICIT_ZERO' THEN
    IF jsonb_typeof(item->'reportedSessions') IS DISTINCT FROM 'number' OR item->>'reportedSessions'<>'0' THEN RAISE EXCEPTION 'S3m invalid explicit zero';END IF;
   ELSIF state='UNAVAILABLE' THEN
    IF item->'reportedSessions' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3m unavailable metric must be null';END IF;
   ELSE RAISE EXCEPTION 'S3m invalid retained metric state';END IF;
  ELSE
   IF cls='KNOWN_REFERRAL_NO_PATH' THEN
    nopath_count:=nopath_count+1;
    IF jsonb_typeof(item->'landingKind') IS DISTINCT FROM 'string' OR kind NOT IN ('NOT_SET','OTHER','UNAVAILABLE') THEN RAISE EXCEPTION 'S3m invalid unavailable path kind';END IF;
   ELSE
    IF cls='KNOWN_NON_REFERRAL' THEN nonref_count:=nonref_count+1;END IF;
    IF item->'landingKind' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3m discarded path kind must be null';END IF;
   END IF;
   IF item->'landingPathSha256' IS DISTINCT FROM 'null'::jsonb OR item->'reportedSessions' IS DISTINCT FROM 'null'::jsonb OR state<>'NOT_RETAINED' THEN RAISE EXCEPTION 'S3m discarded raw fields forbidden';END IF;
  END IF;
 END LOOP;
 IF ROW(path_count,nopath_count,nonref_count,unknown_count,n) IS DISTINCT FROM ROW((r->>'knownReferralPathRows')::int,(r->>'knownReferralNoPathRows')::int,(r->>'knownNonReferralRows')::int,(r->>'unrecognizedSourceRows')::int,(r->>'returnedRows')::int)
  OR (SELECT count(DISTINCT ROW(j->>'date',j->>'sourceHost',j->>'landingPathSha256')) FROM jsonb_array_elements(r->'rows') j WHERE j->>'classification'='KNOWN_REFERRAL_PATH')<>path_count
 THEN RAISE EXCEPTION 'S3m inconsistent classification counts or duplicate retained tuple';END IF;
 IF s3m_ai_referral_declaration_digest(r) IS DISTINCT FROM r->>'declarationSha256' OR s3m_ai_referral_normalized_digest(r) IS DISTINCT FROM r->>'normalizedSha256' THEN RAISE EXCEPTION 'S3m receipt digest mismatch';END IF;
END $$;

-- Historic reads and confirmation re-derive the exact private envelope against the
-- immutable original configuration, not the current config or latest import.
CREATE FUNCTION s3m_ai_referral_preview_proof(pr s3_ga4_ai_referral_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin text;origin_sha text;
BEGIN
 SELECT substring(payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' INTO origin FROM s1_config
 WHERE (workspace_id,project_id,id)=(pr.workspace_id,pr.project_id,pr.config_version_id);
 origin_sha:=encode(sha256(convert_to(origin,'UTF8')),'hex');
 IF origin IS NULL OR length(origin)>4096 OR pr.catalog_version<>'2026-12-23-v1'
  OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at<>pr.created_at+interval '15 minutes'
  OR pr.raw_file_sha256 IS DISTINCT FROM pr.receipt->>'rawFileSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
  OR pr.preview_hash IS DISTINCT FROM s3m_ai_referral_preview_digest(pr) THEN RAISE EXCEPTION 'S3m invalid preview envelope';END IF;
 PERFORM s3m_ai_referral_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at);
 RETURN true;
END $$;
CREATE FUNCTION s3m_ai_referral_import_proof(pr s3_ga4_ai_referral_preview,im s3_ga4_ai_referral_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF NOT s3m_ai_referral_preview_proof(pr) OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.raw_file_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
  IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
  OR im.id IS NULL OR im.id=pr.id OR im.status<>'COMMITTED' OR im.confirm_owner_upload IS DISTINCT FROM true
  OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false) OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp()
  OR im.request_sha256 IS DISTINCT FROM s3m_ai_referral_request_digest(im) THEN RAISE EXCEPTION 'S3m invalid import envelope';END IF;
 RETURN true;
END $$;
CREATE FUNCTION s3m_ai_referral_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3_ga4_ai_referral_preview%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0381' USING MESSAGE='S3m stale configuration';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 IF (SELECT count(*) FROM s3_ga4_ai_referral_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0382' USING MESSAGE='S3m preview limit';END IF;
 IF (SELECT count(*) FROM s3_ga4_ai_referral_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0383' USING MESSAGE='S3m preview rate limit';END IF;
 pr:=NEW;
 NEW.preview_hash:=s3m_ai_referral_preview_digest(pr);
 pr:=NEW;
 PERFORM s3m_ai_referral_preview_proof(pr);
 RETURN NEW;
END $$;
CREATE FUNCTION s3m_ai_referral_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_ga4_ai_referral_preview%ROWTYPE;current_cfg uuid;im s3_ga4_ai_referral_import%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO pr FROM s3_ga4_ai_referral_preview WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 NEW.created_at:=clock_timestamp();
 IF pr.id IS NULL OR pr.config_version_id IS DISTINCT FROM current_cfg OR pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0384' USING MESSAGE='S3m invalid or stale confirmation';END IF;
 im:=NEW;
 NEW.request_sha256:=s3m_ai_referral_request_digest(im);
 im:=NEW;
 PERFORM s3m_ai_referral_import_proof(pr,im);
 RETURN NEW;
END $$;
CREATE TRIGGER s3m_ai_referral_preview_insert BEFORE INSERT ON s3_ga4_ai_referral_preview FOR EACH ROW EXECUTE FUNCTION s3m_ai_referral_preview_guard();
CREATE TRIGGER s3m_ai_referral_import_insert BEFORE INSERT ON s3_ga4_ai_referral_import FOR EACH ROW EXECUTE FUNCTION s3m_ai_referral_import_guard();
CREATE TRIGGER s3m_ai_referral_preview_immutable BEFORE UPDATE OR DELETE ON s3_ga4_ai_referral_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3m_ai_referral_import_immutable BEFORE UPDATE OR DELETE ON s3_ga4_ai_referral_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3m_ai_referral_preview_no_truncate BEFORE TRUNCATE ON s3_ga4_ai_referral_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3m_ai_referral_import_no_truncate BEFORE TRUNCATE ON s3_ga4_ai_referral_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
