-- V059 / S3u: owner-held offline masked HAR video-response source, no native upload/acquisition/evaluator admission.
CREATE TABLE s3_har_video_response_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 file_sha256 varchar(64) NOT NULL CHECK(file_sha256 ~ '^[0-9a-f]{64}$'),
 native_file_sha256 varchar(64) NOT NULL CHECK(native_file_sha256 ~ '^[0-9a-f]{64}$'),
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object' AND octet_length(receipt::text)<=1048576),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 already_held_native_report boolean NOT NULL CHECK(already_held_native_report),
 authorized_project_scope boolean NOT NULL CHECK(authorized_project_scope),
 no_personal_secrets_or_restricted_data boolean NOT NULL CHECK(no_personal_secrets_or_restricted_data),
 acknowledge_unverified_and_no_coverage boolean NOT NULL CHECK(acknowledge_unverified_and_no_coverage),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 CHECK(expires_at=created_at+interval '15 minutes')
);
CREATE TABLE s3_har_video_response_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 file_sha256 varchar(64) NOT NULL CHECK(file_sha256 ~ '^[0-9a-f]{64}$'),
 native_file_sha256 varchar(64) NOT NULL CHECK(native_file_sha256 ~ '^[0-9a-f]{64}$'),
 binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 confirm_import boolean NOT NULL CHECK(confirm_import),
 idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL DEFAULT 'COMMITTED' CHECK(status='COMMITTED'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,preview_id),UNIQUE(workspace_id,project_id,created_by,idem_key),
 UNIQUE(workspace_id,project_id,config_version_id,catalog_version,file_sha256),
 UNIQUE(workspace_id,project_id,config_version_id,catalog_version,native_file_sha256),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,preview_id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by)
 REFERENCES s3_har_video_response_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3u_har_video_response_preview_history ON s3_har_video_response_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3u_har_video_response_import_history ON s3_har_video_response_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_har_video_response_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_har_video_response_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_har_video_response_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_har_video_response_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3u_har_video_response_preview_scope ON s3_har_video_response_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3u_har_video_response_import_scope ON s3_har_video_response_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);





CREATE FUNCTION s3u_har_video_response_token(t text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN t IS NULL THEN convert_to('N','UTF8') ELSE convert_to('V'||octet_length(convert_to(t,'UTF8'))::text||':','UTF8')||convert_to(t,'UTF8') END
$$;

CREATE FUNCTION s3u_har_video_response_scalar(v jsonb) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF v IS NULL OR v='null'::jsonb THEN RETURN s3u_har_video_response_token(NULL);END IF;
 IF jsonb_typeof(v)='boolean' THEN RETURN s3u_har_video_response_token(CASE WHEN v='true'::jsonb THEN '1' ELSE '0' END);END IF;
 IF jsonb_typeof(v) IN ('string','number') THEN RETURN s3u_har_video_response_token(v#>>'{}');END IF;
 RAISE EXCEPTION 'S3u scalar digest';
END $$;

CREATE FUNCTION s3u_har_video_response_nested_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result bytea;fields text[];k text;sub text;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3u_har_video_response_token(NULL);END IF;
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3u digest array';END IF;
  result:=s3u_har_video_response_token(jsonb_array_length(j)::text);sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||s3u_har_video_response_nested_tokens(v,sub);END LOOP;
  RETURN result;
 END IF;
 fields:=CASE kind WHEN 'counts' THEN ARRAY['nativeEntriesCount','approvedMediaCount','retainedCount','omittedUnknownCount','omittedUnsupportedCount','omittedUnselectedCount','omittedNoneligibleCount','omittedLimitCount']
 WHEN 'row' THEN ARRAY['ordinal','resourceUrlSha256','startedAt','reportedStatus','declaredExpectedMime','reportedMime','candidateKind']
 WHEN 'approved' THEN ARRAY['resourceUrlSha256','declaredExpectedMime'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3u digest object';END IF;
 result:=s3u_har_video_response_token('1');
 FOREACH k IN ARRAY fields LOOP result:=result||s3u_har_video_response_scalar(j->k);END LOOP;
 RETURN result;
END $$;

CREATE FUNCTION s3u_har_video_response_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3u_har_video_response_token('har-video-response-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','adapterRevision'] LOOP b:=b||s3u_har_video_response_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3u_har_video_response_declaration_digest(r jsonb,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3u_har_video_response_token('har-video-response-declaration-v1');k text;
BEGIN
 b:=b||s3u_har_video_response_scalar(to_jsonb(held))||s3u_har_video_response_scalar(to_jsonb(scope))||s3u_har_video_response_scalar(to_jsonb(no_secrets))||s3u_har_video_response_scalar(to_jsonb(ack));
 FOREACH k IN ARRAY ARRAY['nativeHarVersion','nativeFileSha256','nativeFileBytes','adapterRevision','creatorProduct','pageUrlSha256','pageStartedAt','documentOrdinal','documentStartedAt','approvedInventoryFileSha256','approvedInventoryFileBytes'] LOOP b:=b||s3u_har_video_response_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3u_har_video_response_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3u_har_video_response_token('har-video-response-receipt-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','nativeHarVersion','nativeFileSha256','nativeFileBytes','adapterRevision','creatorProduct','pageUrlSha256','pageStartedAt','documentOrdinal','documentStartedAt','approvedInventoryFileSha256','approvedInventoryFileBytes'] LOOP b:=b||s3u_har_video_response_scalar(r->k);END LOOP;
 b:=b||s3u_har_video_response_nested_tokens(r->'approvedMedia','approved[]')||s3u_har_video_response_nested_tokens(r->'counts','counts')||s3u_har_video_response_nested_tokens(r->'rows','row[]');
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3u_har_video_response_preview_digest(pr s3_har_video_response_preview) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3u_har_video_response_token('har-video-response-preview-v1')||s3u_har_video_response_token(pr.workspace_id::text)||s3u_har_video_response_token(pr.project_id::text)||s3u_har_video_response_token(pr.config_version_id::text)||s3u_har_video_response_token(pr.catalog_version)||s3u_har_video_response_token(pr.created_by)||s3u_har_video_response_token(pr.id::text)||s3u_har_video_response_token(s3m_ai_referral_time(pr.created_at))||s3u_har_video_response_token(s3m_ai_referral_time(pr.expires_at))||s3u_har_video_response_token(pr.receipt->>'normalizedSha256')),'hex')
$$;

CREATE FUNCTION s3u_har_video_response_request_digest(im s3_har_video_response_import) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3u_har_video_response_token('har-video-response-confirm-v1')||s3u_har_video_response_token(im.workspace_id::text)||s3u_har_video_response_token(im.project_id::text)||s3u_har_video_response_token(im.created_by)||s3u_har_video_response_token(im.idem_key)||s3u_har_video_response_token(im.preview_id::text)||s3u_har_video_response_token(im.preview_hash)||s3u_har_video_response_scalar(to_jsonb(im.confirm_import))),'hex')
$$;

CREATE FUNCTION s3u_har_video_response_origin_sha(w uuid,p uuid,c uuid) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT s3n_browser_comparison_origin_sha(w,p,c)
$$;

CREATE FUNCTION s3u_har_video_response_int(j jsonb,k text,low_n bigint,high_n bigint) RETURNS bigint LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t text:=j->>k;n bigint;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' OR NOT coalesce(t~'^(0|[1-9][0-9]{0,11})$',false) THEN RAISE EXCEPTION 'S3u integer shape';END IF;
 n:=t::bigint;IF n NOT BETWEEN low_n AND high_n THEN RAISE EXCEPTION 'S3u integer bounds';END IF;RETURN n;
END $$;

CREATE FUNCTION s3u_har_video_response_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR NOT coalesce(j->>k~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{6}Z$',false) THEN RAISE EXCEPTION 'S3u time shape';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59.999999Z'::timestamptz OR to_char(t AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3u time value';END IF;
 RETURN t;
END $$;

CREATE FUNCTION s3u_har_video_response_native_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 t:=s3u_har_video_response_time(j,k);
 IF right(j->>k,4) IS DISTINCT FROM '000Z' THEN RAISE EXCEPTION 'S3u native millisecond precision';END IF;
 RETURN t;
END $$;

-- Structural reconstruction from already validated ASCII typed fields, NOT proof
-- of originally transmitted bytes or discarded HAR/URL preimages.
CREATE FUNCTION s3u_har_video_response_canonical(j jsonb,kind text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result text;fields text[];k text;sub text;v jsonb;first_value boolean:=true;
BEGIN
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3u canonical array';END IF;
  result:='[';sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP
   result:=result||CASE WHEN first_value THEN '' ELSE ',' END||s3u_har_video_response_canonical(v,sub);first_value:=false;
  END LOOP;
  RETURN result||']';
 END IF;
 fields:=CASE kind
  WHEN 'file' THEN ARRAY['schema','adapterRevision','nativeFileSha256','nativeFileBytes','nativeHarVersion','creatorProduct','expectedOriginSha256','pageUrlSha256','pageStartedAt','documentOrdinal','documentStartedAt','approvedInventoryFileSha256','approvedInventoryFileBytes','approvedMedia','counts','rows']
  WHEN 'counts' THEN ARRAY['nativeEntriesCount','approvedMediaCount','retainedCount','omittedUnknownCount','omittedUnsupportedCount','omittedUnselectedCount','omittedNoneligibleCount','omittedLimitCount']
  WHEN 'row' THEN ARRAY['ordinal','resourceUrlSha256','startedAt','reportedStatus','declaredExpectedMime','reportedMime','candidateKind']
 WHEN 'approved' THEN ARRAY['resourceUrlSha256','declaredExpectedMime'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3u canonical object';END IF;
 result:='{';
 FOREACH k IN ARRAY fields LOOP
  v:=j->k;
  result:=result||CASE WHEN first_value THEN '' ELSE ',' END||to_json(k)::text||':'||
   CASE WHEN k='approvedMedia' THEN s3u_har_video_response_canonical(v,'approved[]')
        WHEN k='counts' THEN s3u_har_video_response_canonical(v,'counts')
        WHEN k='rows' THEN s3u_har_video_response_canonical(v,'row[]')
        WHEN jsonb_typeof(v) IN ('string','number','null','boolean') THEN v::text
        ELSE NULL END;
  IF result IS NULL THEN RAISE EXCEPTION 'S3u canonical scalar';END IF;
  first_value:=false;
 END LOOP;
 RETURN result||'}';
END $$;

CREATE FUNCTION s3u_har_video_response_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;c jsonb;item jsonb;f jsonb;previous_ordinal bigint:=0;item_ordinal bigint;doc_ordinal bigint;status_n bigint;
DECLARE native_n bigint;approved_n bigint;retained bigint;unknown_n bigint;unsupported_n bigint;unselected_n bigint;noneligible_n bigint;limit_n bigint;
DECLARE approved jsonb;previous_sha text;resource_sha text;expected_mime text;reported_mime text;candidate_kind text;
DECLARE parsed timestamptz;page_at timestamptz;doc_at timestamptz;row_at timestamptz;tokens bigint;depth_n int;canonical_file text;
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','nativeHarVersion','nativeFileSha256','nativeFileBytes','adapterRevision','creatorProduct','pageUrlSha256','pageStartedAt','documentOrdinal','documentStartedAt','approvedInventoryFileSha256','approvedInventoryFileBytes','approvedMedia','counts','rows']) IS NOT TRUE
 OR origin_sha IS NULL OR recorded IS NULL OR NOT isfinite(recorded) OR held IS DISTINCT FROM true OR scope IS DISTINCT FROM true OR no_secrets IS DISTINCT FROM true OR ack IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3u receipt envelope';END IF;
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','nativeHarVersion','adapterRevision','creatorProduct'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3u scalar identity';END IF;
 END LOOP;
 IF ROW(r->>'receiptId',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'expectedOriginSha256',r->>'source',r->>'sourceVersion',r->>'normalizerRevision',r->>'bindingRevision',r->>'sourceTrust',r->>'nativeHarVersion',r->>'adapterRevision',r->>'creatorProduct')
 IS DISTINCT FROM ROW(rid::text,ws::text,p::text,cfg::text,cat,origin_sha,'HAR_VIDEO_RESPONSE_OWNER','owner-upload-v1','devtools-har-1.2-video-response-v1','har-video-response-binding-v1','OWNER_UPLOADED_UNVERIFIED','1.2','har-video-response-offline-v1','WEBINSPECTOR_WEBKIT_537_36') OR cat<>'2026-12-23-v1'
 OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR r->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3u identity/trust';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','pageUrlSha256','fileSha256','nativeFileSha256','approvedInventoryFileSha256'] LOOP
  IF s3d_sha(r,k)=empty_sha THEN RAISE EXCEPTION 'S3u nonempty digest';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['bindingSha256','declarationSha256','normalizedSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 PERFORM s3u_har_video_response_int(r,'fileBytes',1045,65536);
 PERFORM s3u_har_video_response_int(r,'nativeFileBytes',1,8388608);
 PERFORM s3u_har_video_response_int(r,'approvedInventoryFileBytes',1,65536);
 parsed:=s3u_har_video_response_time(r,'parsedAt');page_at:=s3u_har_video_response_native_time(r,'pageStartedAt');doc_at:=s3u_har_video_response_native_time(r,'documentStartedAt');
 IF parsed>recorded OR page_at>recorded OR doc_at>recorded OR page_at<doc_at-interval '3600 seconds' OR page_at>doc_at+interval '3600 seconds' THEN RAISE EXCEPTION 'S3u capture/page chronology';END IF;
 c:=r->'counts';
 IF s3d_shape(c,ARRAY['nativeEntriesCount','approvedMediaCount','retainedCount','omittedUnknownCount','omittedUnsupportedCount','omittedUnselectedCount','omittedNoneligibleCount','omittedLimitCount']) IS NOT TRUE OR jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'rows')>100 THEN RAISE EXCEPTION 'S3u count/row shape';END IF;
 native_n:=s3u_har_video_response_int(c,'nativeEntriesCount',1,2000);approved_n:=s3u_har_video_response_int(c,'approvedMediaCount',1,100);retained:=s3u_har_video_response_int(c,'retainedCount',0,100);
 unknown_n:=s3u_har_video_response_int(c,'omittedUnknownCount',0,2000);unsupported_n:=s3u_har_video_response_int(c,'omittedUnsupportedCount',0,2000);unselected_n:=s3u_har_video_response_int(c,'omittedUnselectedCount',0,2000);noneligible_n:=s3u_har_video_response_int(c,'omittedNoneligibleCount',0,2000);limit_n:=s3u_har_video_response_int(c,'omittedLimitCount',0,2000);
 doc_ordinal:=s3u_har_video_response_int(r,'documentOrdinal',1,native_n);
 IF native_n<>1+retained+unknown_n+unsupported_n+unselected_n+noneligible_n+limit_n OR jsonb_array_length(r->'rows')<>retained OR (limit_n>0 AND retained<>100) THEN RAISE EXCEPTION 'S3u original entry partition';END IF;
 IF jsonb_typeof(r->'approvedMedia') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'approvedMedia')<>approved_n THEN RAISE EXCEPTION 'S3u approved inventory cardinality';END IF;
 FOR approved IN SELECT x.value FROM jsonb_array_elements(r->'approvedMedia') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(approved,ARRAY['resourceUrlSha256','declaredExpectedMime']) IS NOT TRUE THEN RAISE EXCEPTION 'S3u approved inventory shape';END IF;
  resource_sha:=s3d_sha(approved,'resourceUrlSha256');
  IF resource_sha=empty_sha OR (previous_sha IS NOT NULL AND resource_sha COLLATE "C"<=previous_sha COLLATE "C")
    OR jsonb_typeof(approved->'declaredExpectedMime') IS DISTINCT FROM 'string' OR approved->>'declaredExpectedMime' NOT IN ('video/mp4','video/webm','video/ogg') THEN RAISE EXCEPTION 'S3u approved inventory value/order';END IF;
  previous_sha:=resource_sha;
 END LOOP;
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['ordinal','resourceUrlSha256','startedAt','reportedStatus','declaredExpectedMime','reportedMime','candidateKind']) IS NOT TRUE OR s3d_sha(item,'resourceUrlSha256')=empty_sha THEN RAISE EXCEPTION 'S3u retained row shape';END IF;
  item_ordinal:=s3u_har_video_response_int(item,'ordinal',1,native_n);status_n:=s3u_har_video_response_int(item,'reportedStatus',200,410);
  IF item_ordinal<=previous_ordinal OR item_ordinal=doc_ordinal OR status_n NOT IN (200,404,410) THEN RAISE EXCEPTION 'S3u original ordinal/status';END IF;
  resource_sha:=s3d_sha(item,'resourceUrlSha256');
  IF jsonb_typeof(item->'declaredExpectedMime') IS DISTINCT FROM 'string' OR jsonb_typeof(item->'reportedMime') IS DISTINCT FROM 'string' OR jsonb_typeof(item->'candidateKind') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3u row typed media labels';END IF;
  expected_mime:=item->>'declaredExpectedMime';reported_mime:=item->>'reportedMime';candidate_kind:=item->>'candidateKind';
  IF expected_mime NOT IN ('video/mp4','video/webm','video/ogg') OR reported_mime NOT IN ('video/mp4','video/webm','video/ogg','text/html','application/json','UNRETAINED')
  OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(r->'approvedMedia') a WHERE a->>'resourceUrlSha256'=resource_sha AND a->>'declaredExpectedMime'=expected_mime)
  OR NOT ((candidate_kind='REPORTED_HTTP_NOT_FOUND' AND status_n IN (404,410)) OR (candidate_kind='REPORTED_NONVIDEO_MIME_HTTP200' AND status_n=200 AND reported_mime IN ('text/html','application/json'))) THEN RAISE EXCEPTION 'S3u declared inventory membership/reported candidate';END IF;
  previous_ordinal:=item_ordinal;row_at:=s3u_har_video_response_native_time(item,'startedAt');
  IF row_at<doc_at OR row_at>doc_at+interval '3600 seconds' OR row_at>recorded THEN RAISE EXCEPTION 'S3u row capture window';END IF;
 END LOOP;
 -- All omitted positive candidates follow the last retained original entry.
 -- A trailing document anchor uses another nonpositive ordinal.
 IF limit_n>0 AND previous_ordinal>native_n-limit_n-(CASE WHEN doc_ordinal>previous_ordinal THEN 1 ELSE 0 END) THEN RAISE EXCEPTION 'S3u first-100 ordinal feasibility';END IF;
 f:=(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','har-video-response-owner-file-v1');
 WITH RECURSIVE tree(value,depth) AS (
  SELECT f,1 UNION ALL SELECT x.value,t.depth+1 FROM tree t CROSS JOIN LATERAL (
   SELECT value FROM jsonb_each(CASE WHEN jsonb_typeof(t.value)='object' THEN t.value ELSE '{}'::jsonb END)
   UNION ALL SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.value)='array' THEN t.value ELSE '[]'::jsonb END)
  ) x(value)
 )
 SELECT sum(CASE jsonb_typeof(t.value) WHEN 'object' THEN 2+(SELECT count(*) FROM jsonb_object_keys(t.value)) WHEN 'array' THEN 2 ELSE 1 END),max(t.depth) INTO tokens,depth_n FROM tree t;
 IF tokens>4000 OR depth_n>6 OR tokens+34>4000 THEN RAISE EXCEPTION 'S3u global typed structure cap';END IF;
 -- Typed reconstruction can independently verify the canonical masked projection.
 -- It cannot prove the original transmitted bytes, native HAR or resource URL preimages.
 canonical_file:=s3u_har_video_response_canonical(f,'file');
 IF octet_length(canonical_file) NOT BETWEEN 1045 AND 65536 OR octet_length(canonical_file) IS DISTINCT FROM (r->>'fileBytes')::int
 OR encode(sha256(convert_to(canonical_file,'UTF8')),'hex') IS DISTINCT FROM r->>'fileSha256' THEN RAISE EXCEPTION 'S3u canonical masked projection digest';END IF;
 IF r->>'bindingSha256' IS DISTINCT FROM s3u_har_video_response_binding_digest(r)
 OR r->>'declarationSha256' IS DISTINCT FROM s3u_har_video_response_declaration_digest(r,held,scope,no_secrets,ack)
 OR r->>'normalizedSha256' IS DISTINCT FROM s3u_har_video_response_normalized_digest(r) THEN RAISE EXCEPTION 'S3u immutable digest';END IF;
END $$;

CREATE FUNCTION s3u_har_video_response_preview_proof(pr s3_har_video_response_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_sha text;
BEGIN
 origin_sha:=s3u_har_video_response_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_sha IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR pr.created_at IS NULL OR pr.expires_at IS NULL OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
 OR pr.file_sha256 IS DISTINCT FROM pr.receipt->>'fileSha256' OR pr.native_file_sha256 IS DISTINCT FROM pr.receipt->>'nativeFileSha256' OR pr.binding_sha256 IS DISTINCT FROM pr.receipt->>'bindingSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
 OR pr.preview_hash IS DISTINCT FROM s3u_har_video_response_preview_digest(pr) THEN RAISE EXCEPTION 'S3u preview envelope';END IF;
 PERFORM s3u_har_video_response_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at,pr.already_held_native_report,pr.authorized_project_scope,pr.no_personal_secrets_or_restricted_data,pr.acknowledge_unverified_and_no_coverage);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_HAR_VIDEO_RESPONSE_SOURCE';
END $$;

CREATE FUNCTION s3u_har_video_response_import_proof(pr s3_har_video_response_preview,im s3_har_video_response_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3u_har_video_response_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
 IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
 OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_import IS DISTINCT FROM true OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false)
 OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp() OR im.request_sha256 IS DISTINCT FROM s3u_har_video_response_request_digest(im) THEN RAISE EXCEPTION 'S3u import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_HAR_VIDEO_RESPONSE_SOURCE';
END $$;

CREATE FUNCTION s3u_har_video_response_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3_har_video_response_preview%ROWTYPE;observation timestamptz;origin_sha text;item jsonb;future_report boolean:=false;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0591' USING MESSAGE='HAR_VIDEO_RESPONSE_CONFIG_STALE';END IF;
 origin_sha:=s3u_har_video_response_origin_sha(NEW.workspace_id,NEW.project_id,NEW.config_version_id);
 IF origin_sha IS NULL OR NEW.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0594' USING MESSAGE='INVALID_HAR_VIDEO_RESPONSE_SCOPE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN
  IF octet_length(NEW.receipt::text)>1048576 OR jsonb_typeof(NEW.receipt->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(NEW.receipt->'rows')>100 THEN RAISE EXCEPTION 'S3u row shape';END IF;
  observation:=s3u_har_video_response_native_time(NEW.receipt,'pageStartedAt');future_report:=observation>NEW.created_at;
  observation:=s3u_har_video_response_native_time(NEW.receipt,'documentStartedAt');future_report:=future_report OR observation>NEW.created_at;
  FOR item IN SELECT x.value FROM jsonb_array_elements(NEW.receipt->'rows') x LOOP
   observation:=s3u_har_video_response_native_time(item,'startedAt');future_report:=future_report OR observation>NEW.created_at;
  END LOOP;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_HAR_VIDEO_RESPONSE_SOURCE';END;
 IF future_report THEN RAISE SQLSTATE 'P0602' USING MESSAGE='INVALID_HAR_VIDEO_RESPONSE_REPORT';END IF;
 IF (SELECT count(*) FROM s3_har_video_response_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0592' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3_har_video_response_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0593' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3u_har_video_response_preview_digest(pr);pr:=NEW;
 PERFORM s3u_har_video_response_preview_proof(pr);RETURN NEW;
END $$;

CREATE FUNCTION s3u_har_video_response_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_har_video_response_preview%ROWTYPE;current_cfg uuid;im s3_har_video_response_import%ROWTYPE;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Repository first performs exact actor-scoped replay under this same lock. Insert trigger
 -- cannot return the existing row; direct duplicate keys are always prevented.
 IF EXISTS(SELECT 1 FROM s3_har_video_response_import WHERE (workspace_id,project_id,created_by,idem_key)=(NEW.workspace_id,NEW.project_id,NEW.created_by,NEW.idem_key)) THEN RAISE SQLSTATE 'P0600' USING MESSAGE='IDEMPOTENCY_CONFLICT';END IF;
 SELECT * INTO pr FROM s3_har_video_response_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 IF NOT FOUND THEN RAISE SQLSTATE 'P0601' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_NOT_FOUND';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0595' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_MISMATCH';END IF;
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 origin_sha:=s3u_har_video_response_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1' OR origin_sha IS NULL OR pr.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0591' USING MESSAGE='HAR_VIDEO_RESPONSE_CONFIG_STALE';END IF;
 NEW.created_at:=clock_timestamp();
 IF pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0596' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_EXPIRED';END IF;
 IF EXISTS(SELECT 1 FROM s3_har_video_response_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0597' USING MESSAGE='HAR_VIDEO_RESPONSE_PREVIEW_USED';END IF;
 IF EXISTS(SELECT 1 FROM s3_har_video_response_import WHERE (workspace_id,project_id,config_version_id,catalog_version)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version) AND (file_sha256=pr.file_sha256 OR native_file_sha256=pr.native_file_sha256)) THEN RAISE SQLSTATE 'P0598' USING MESSAGE='HAR_VIDEO_RESPONSE_DUPLICATE_REPORT';END IF;
 IF (SELECT count(*) FROM s3_har_video_response_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0599' USING MESSAGE='HAR_VIDEO_RESPONSE_IMPORT_LIMIT';END IF;
 im:=NEW;NEW.request_sha256:=s3u_har_video_response_request_digest(im);im:=NEW;
 PERFORM s3u_har_video_response_import_proof(pr,im);RETURN NEW;
END $$;

CREATE TRIGGER s3u_har_video_response_preview_insert BEFORE INSERT ON s3_har_video_response_preview FOR EACH ROW EXECUTE FUNCTION s3u_har_video_response_preview_guard();
CREATE TRIGGER s3u_har_video_response_import_insert BEFORE INSERT ON s3_har_video_response_import FOR EACH ROW EXECUTE FUNCTION s3u_har_video_response_import_guard();
CREATE TRIGGER s3u_har_video_response_preview_immutable BEFORE UPDATE OR DELETE ON s3_har_video_response_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3u_har_video_response_import_immutable BEFORE UPDATE OR DELETE ON s3_har_video_response_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3u_har_video_response_preview_no_truncate BEFORE TRUNCATE ON s3_har_video_response_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3u_har_video_response_import_no_truncate BEFORE TRUNCATE ON s3_har_video_response_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();





REVOKE EXECUTE ON FUNCTION s3u_har_video_response_token(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_scalar(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_nested_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_declaration_digest(jsonb,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_preview_digest(s3_har_video_response_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_request_digest(s3_har_video_response_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_origin_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_int(jsonb,text,bigint,bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_native_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_canonical(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_validate(jsonb,uuid,uuid,uuid,text,uuid,text,timestamptz,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_preview_proof(s3_har_video_response_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_import_proof(s3_har_video_response_preview,s3_har_video_response_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3u_har_video_response_import_guard() FROM PUBLIC;
