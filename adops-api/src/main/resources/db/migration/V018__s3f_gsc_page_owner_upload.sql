-- S3f owner-uploaded, unverified PAGE export. No provider dispatch, credentials, raw URLs, CSV bytes or filenames.
CREATE TABLE s3_gsc_page_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 created_by text NOT NULL,expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE TABLE s3_gsc_page_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL DEFAULT 'COMPLETED' CHECK(status='COMPLETED'),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,preview_id),
 UNIQUE(workspace_id,project_id,created_by,idem_key),
 FOREIGN KEY(workspace_id,project_id,preview_id) REFERENCES s3_gsc_page_preview(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal)
);
CREATE INDEX s3f_preview_history ON s3_gsc_page_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3f_import_history ON s3_gsc_page_import(workspace_id,project_id,created_at DESC,id);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_gsc_page_preview','s3_gsc_page_import'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY s3f_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3f_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s3f_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
-- Shared exact JSON shape predicate; null fields must be explicitly present.
CREATE FUNCTION s3f_shape(j jsonb,keys text[]) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN jsonb_typeof(j)='object' THEN j ?& keys AND (SELECT count(*) FROM jsonb_object_keys(j))=cardinality(keys) ELSE false END;
$$;
CREATE FUNCTION s3f_sha(j jsonb,nullable boolean DEFAULT false) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce((nullable AND j='null'::jsonb) OR (jsonb_typeof(j)='string' AND j#>>'{}' ~ '^[0-9a-f]{64}$'),false);
$$;
-- Parser digest is SHA256 of length-prefixed UTF-8 field strings, null sentinel -1.
CREATE FUNCTION s3f_digest_field(v text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN v IS NULL THEN int4send(-1) ELSE int4send(octet_length(convert_to(v,'UTF8')))||convert_to(v,'UTF8') END;
$$;
CREATE FUNCTION s3f_normalized_digest(q jsonb,domain text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE m jsonb:=q->'declared';DECLARE r jsonb;DECLARE z jsonb;DECLARE v text;DECLARE b bytea:=''::bytea;
BEGIN
 FOREACH v IN ARRAY ARRAY[q->>'revision',q->>'sourceTrust',q->>'workspaceId',q->>'projectId',q->>'configVersionId',domain,q->>'rawFileSha256',m->>'propertyKind',m->>'sitePropertySha256',m->>'startDate',m->>'endDate',m->>'timezone',m->>'searchType',m->>'scope',m->>'ownerDeclaredFinal',m->>'countryEquals',m->>'deviceEquals',m->>'pageEqualsSha256',m->>'confirmOnlyDeclaredFilters',m->>'locale',m->>'delimiter',m->>'decimal',m->>'ctrFormat',m#>>'{mapping,page}',m#>>'{mapping,clicks}',m#>>'{mapping,impressions}',m#>>'{mapping,ctr}',m#>>'{mapping,position}',q->>'returnedRows'] LOOP b:=b||s3f_digest_field(v);END LOOP;
 FOR r IN SELECT j FROM jsonb_array_elements(q->'rows') j LOOP
  FOREACH v IN ARRAY ARRAY[r->>'ordinal',r->>'urlSha256',r->>'clicks',r->>'impressions',trim_scale((r->>'ctr')::numeric)::text,trim_scale((r->>'position')::numeric)::text,jsonb_array_length(r->'zeroEncoded')::text] LOOP b:=b||s3f_digest_field(v);END LOOP;
  FOR z IN SELECT j FROM jsonb_array_elements(r->'zeroEncoded') j LOOP b:=b||s3f_digest_field(z#>>'{}');END LOOP;
 END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3f_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE q jsonb:=NEW.receipt;DECLARE m jsonb:=q->'declared';DECLARE map jsonb;DECLARE r jsonb;DECLARE z jsonb;DECLARE k text;DECLARE n int:=0;DECLARE cols int;DECLARE count_val numeric;DECLARE clicks numeric;DECLARE impressions numeric;DECLARE ctr numeric;DECLARE pos numeric;DECLARE c text;DECLARE start_d date;DECLARE end_d date;DECLARE today date;DECLARE parsed timestamptz;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) OR NEW.expected_domain IS DISTINCT FROM (SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.config_version_id)) THEN RAISE EXCEPTION 'S3f config/domain stale';END IF;
 IF (SELECT count(*) FROM s3_gsc_page_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 OR (SELECT count(*) FROM s3_gsc_page_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3f preview cap';END IF;
 IF octet_length(q::text)>1048576 OR NOT s3f_shape(q,ARRAY['workspaceId','projectId','configVersionId','importId','revision','sourceTrust','declared','rawFileSha256','rawFileBytes','normalizedSha256','parsedAt','coverage','returnedRows','rows','populationCoverageKnown','authorizesMetricPass'])
 OR ROW(q->>'workspaceId',q->>'projectId',q->>'configVersionId',q->>'importId',q->>'revision',q->>'sourceTrust',q->>'coverage') IS DISTINCT FROM ROW(NEW.workspace_id::text,NEW.project_id::text,NEW.config_version_id::text,NEW.id::text,'gsc-page-csv-v1','OWNER_UPLOADED_UNVERIFIED','OWNER_EXPORTED_TOP_ROWS_UNKNOWN')
 OR q->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb OR q->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR NOT s3f_sha(q->'rawFileSha256') OR NOT s3f_sha(q->'normalizedSha256')
 OR jsonb_typeof(q->'rawFileBytes') IS DISTINCT FROM 'number' OR NOT coalesce(q->>'rawFileBytes' ~ '^[0-9]{1,7}$',false) OR (q->>'rawFileBytes')::int NOT BETWEEN 1 AND 1048576
 OR jsonb_typeof(q->'returnedRows') IS DISTINCT FROM 'number' OR NOT coalesce(q->>'returnedRows' ~ '^[0-9]{1,4}$',false) OR (q->>'returnedRows')::int NOT BETWEEN 0 AND 1000 OR jsonb_typeof(q->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'rows')<>(q->>'returnedRows')::int THEN RAISE EXCEPTION 'S3f invalid receipt shape/binding';END IF;
 IF NOT s3f_shape(m,ARRAY['propertyKind','sitePropertySha256','startDate','endDate','timezone','searchType','scope','ownerDeclaredFinal','countryEquals','deviceEquals','pageEqualsSha256','confirmOnlyDeclaredFilters','locale','delimiter','decimal','ctrFormat','mapping'])
 OR NOT coalesce(m->>'propertyKind' IN ('URL_PREFIX','DOMAIN'),false) OR NOT s3f_sha(m->'sitePropertySha256') OR NOT s3f_sha(m->'pageEqualsSha256',true)
 OR m->>'timezone' IS DISTINCT FROM 'America/Los_Angeles' OR NOT coalesce(m->>'searchType' IN ('WEB','IMAGE','VIDEO','NEWS','DISCOVER','GOOGLE_NEWS','WEB_MULTIMODAL'),false)
 OR NOT coalesce(m->>'scope' IN ('OVERALL','GENERATIVE_AI'),false) OR jsonb_typeof(m->'ownerDeclaredFinal') IS DISTINCT FROM 'boolean'
 OR NOT (m->'countryEquals'='null'::jsonb OR (jsonb_typeof(m->'countryEquals')='string' AND m->>'countryEquals' ~ '^[A-Z]{3}$'))
 OR NOT (m->'deviceEquals'='null'::jsonb OR m->>'deviceEquals' IN ('DESKTOP','MOBILE','TABLET'))
 OR m->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb OR NOT coalesce(m->>'locale' IN ('EN','RU','OTHER'),false) OR NOT coalesce(m->>'delimiter' IN ('COMMA','SEMICOLON'),false)
 OR NOT coalesce(m->>'decimal' IN ('DOT','COMMA'),false) OR NOT coalesce(m->>'ctrFormat' IN ('PERCENT_SUFFIX','FRACTION'),false) THEN RAISE EXCEPTION 'S3f invalid declaration';END IF;
 IF m->>'propertyKind'='DOMAIN' AND m->>'sitePropertySha256'<>encode(sha256(convert_to('sc-domain:'||NEW.expected_domain,'UTF8')),'hex') THEN RAISE EXCEPTION 'S3f domain property hash mismatch';END IF;
 IF jsonb_typeof(m->'startDate') IS DISTINCT FROM 'string' OR jsonb_typeof(m->'endDate') IS DISTINCT FROM 'string' OR NOT coalesce(m->>'startDate'~'^\d{4}-\d{2}-\d{2}$',false) OR NOT coalesce(m->>'endDate'~'^\d{4}-\d{2}-\d{2}$',false) THEN RAISE EXCEPTION 'S3f date shape';END IF;
 start_d:=(m->>'startDate')::date;end_d:=(m->>'endDate')::date;today:=(clock_timestamp() AT TIME ZONE 'America/Los_Angeles')::date;
 IF end_d<start_d OR end_d-start_d>=90 OR end_d>today OR start_d<(today-interval '16 months')::date OR (m->>'scope'='GENERATIVE_AI' AND (m->>'searchType' NOT IN ('WEB','WEB_MULTIMODAL','DISCOVER') OR start_d<date '2026-05-18')) THEN RAISE EXCEPTION 'S3f invalid date/filter range';END IF;
 IF jsonb_typeof(q->'parsedAt') IS DISTINCT FROM 'string' OR NOT coalesce(q->>'parsedAt'~'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$',false) THEN RAISE EXCEPTION 'S3f invalid parse timestamp';END IF;
 parsed:=(q->>'parsedAt')::timestamptz;IF NOT isfinite(parsed) OR parsed>clock_timestamp() OR parsed<clock_timestamp()-interval '2 minutes' THEN RAISE EXCEPTION 'S3f invalid parse age';END IF;
 cols:=CASE WHEN m->>'scope'='GENERATIVE_AI' OR m->>'searchType' IN ('DISCOVER','GOOGLE_NEWS') THEN 4 ELSE 5 END;map:=m->'mapping';
 IF NOT s3f_shape(map,ARRAY['page','clicks','impressions','ctr','position']) OR (cols=4 AND map->'position' IS DISTINCT FROM 'null'::jsonb) THEN RAISE EXCEPTION 'S3f invalid mapping';END IF;
 FOREACH k IN ARRAY (CASE WHEN cols=4 THEN ARRAY['page','clicks','impressions','ctr'] ELSE ARRAY['page','clicks','impressions','ctr','position'] END) LOOP
  IF jsonb_typeof(map->k) IS DISTINCT FROM 'number' OR NOT coalesce(map->>k~'^[0-4]$',false) OR (map->>k)::int>=cols THEN RAISE EXCEPTION 'S3f invalid mapping index';END IF;
 END LOOP;
 IF (SELECT count(DISTINCT value) FROM jsonb_each(map) WHERE value<>'null'::jsonb)<>cols THEN RAISE EXCEPTION 'S3f duplicate mapping index';END IF;
 IF (SELECT count(DISTINCT j->>'urlSha256') FROM jsonb_array_elements(q->'rows') j)<>(q->>'returnedRows')::int THEN RAISE EXCEPTION 'S3f duplicate row identity';END IF;
 FOR r IN SELECT j FROM jsonb_array_elements(q->'rows') j LOOP
  n:=n+1;
  IF NOT s3f_shape(r,ARRAY['ordinal','urlSha256','clicks','impressions','ctr','position','zeroEncoded']) OR jsonb_typeof(r->'ordinal') IS DISTINCT FROM 'number' OR r->>'ordinal' IS DISTINCT FROM n::text OR NOT s3f_sha(r->'urlSha256') OR (m->'pageEqualsSha256'<>'null'::jsonb AND r->>'urlSha256'<>m->>'pageEqualsSha256')
  OR jsonb_typeof(r->'zeroEncoded') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'zeroEncoded')>4 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements(r->'zeroEncoded'))<>jsonb_array_length(r->'zeroEncoded') THEN RAISE EXCEPTION 'S3f invalid row identity';END IF;
  FOREACH k IN ARRAY ARRAY['clicks','impressions','ctr','position'] LOOP
   IF r->k<>'null'::jsonb THEN
    IF jsonb_typeof(r->k) IS DISTINCT FROM 'number' OR length(r->>k)>32 OR (r->>k)::numeric<=0 OR r->'zeroEncoded' ? upper(k) THEN RAISE EXCEPTION 'S3f invalid positive metric';END IF;
    count_val:=(r->>k)::numeric;
    IF k IN ('clicks','impressions') AND (NOT coalesce(r->>k~'^[0-9]{1,16}$',false) OR count_val>9007199254740991) OR k='ctr' AND (count_val>1 OR scale(count_val)>10) OR k='position' AND (count_val NOT BETWEEN 1 AND 1000000 OR scale(count_val)>8) THEN RAISE EXCEPTION 'S3f metric range';END IF;
   END IF;
  END LOOP;
  FOR z IN SELECT j FROM jsonb_array_elements(r->'zeroEncoded') j LOOP
   IF jsonb_typeof(z) IS DISTINCT FROM 'string' OR z#>>'{}' NOT IN ('CLICKS','IMPRESSIONS','CTR','POSITION') OR r->lower(z#>>'{}') IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3f invalid encoded zero';END IF;
  END LOOP;
  IF cols=4 AND (r->'position' IS DISTINCT FROM 'null'::jsonb OR r->'zeroEncoded' ? 'POSITION') THEN RAISE EXCEPTION 'S3f position not applicable';END IF;
  clicks:=(r->>'clicks')::numeric;impressions:=(r->>'impressions')::numeric;ctr:=(r->>'ctr')::numeric;
  IF clicks>impressions OR (clicks IS NOT NULL AND r->'zeroEncoded' ? 'IMPRESSIONS') OR (ctr IS NOT NULL AND (r->'zeroEncoded' ? 'CLICKS' OR r->'zeroEncoded' ? 'IMPRESSIONS')) THEN RAISE EXCEPTION 'S3f inconsistent metrics';END IF;
 END LOOP;
 IF s3f_normalized_digest(q,NEW.expected_domain)<>q->>'normalizedSha256' THEN RAISE EXCEPTION 'S3f normalized digest mismatch';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 NEW.preview_hash:=encode(sha256(convert_to(jsonb_build_object('workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'previewId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'expectedDomain',NEW.expected_domain,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'receipt',q)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE TRIGGER s3f_preview_insert BEFORE INSERT ON s3_gsc_page_preview FOR EACH ROW EXECUTE FUNCTION s3f_preview_guard();
CREATE FUNCTION s3f_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s3_gsc_page_preview%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s3_gsc_page_preview WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 IF NOT FOUND OR p.created_by<>NEW.created_by OR p.preview_hash<>NEW.preview_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S3f stale/unapproved preview';END IF;
 NEW.created_at:=clock_timestamp();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('previewId',NEW.preview_id,'previewHash',NEW.preview_hash,'confirmOwnerUpload',true)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE TRIGGER s3f_import_insert BEFORE INSERT ON s3_gsc_page_import FOR EACH ROW EXECUTE FUNCTION s3f_import_guard();
