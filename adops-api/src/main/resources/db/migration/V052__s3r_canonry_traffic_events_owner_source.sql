-- V052 / S3r: owner-held offline masked Canonry traffic-event observations, no native upload/acquisition/evaluator admission.
CREATE TABLE s3_canonry_traffic_events_preview (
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
CREATE TABLE s3_canonry_traffic_events_import (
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
 REFERENCES s3_canonry_traffic_events_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3r_canonry_traffic_events_preview_history ON s3_canonry_traffic_events_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3r_canonry_traffic_events_import_history ON s3_canonry_traffic_events_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_canonry_traffic_events_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_traffic_events_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_traffic_events_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_traffic_events_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3r_canonry_traffic_events_preview_scope ON s3_canonry_traffic_events_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3r_canonry_traffic_events_import_scope ON s3_canonry_traffic_events_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);





CREATE FUNCTION s3r_canonry_traffic_events_token(t text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN t IS NULL THEN convert_to('N','UTF8') ELSE convert_to('V'||octet_length(convert_to(t,'UTF8'))::text||':','UTF8')||convert_to(t,'UTF8') END
$$;

CREATE FUNCTION s3r_canonry_traffic_events_scalar(v jsonb) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF v IS NULL OR v='null'::jsonb THEN RETURN s3r_canonry_traffic_events_token(NULL);END IF;
 IF jsonb_typeof(v)='boolean' THEN RETURN s3r_canonry_traffic_events_token(CASE WHEN v='true'::jsonb THEN '1' ELSE '0' END);END IF;
 IF jsonb_typeof(v) IN ('string','number') THEN RETURN s3r_canonry_traffic_events_token(v#>>'{}');END IF;
 RAISE EXCEPTION 'S3r scalar digest';
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_nested_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result bytea;fields text[];k text;sub text;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3r_canonry_traffic_events_token(NULL);END IF;
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3r digest array';END IF;
  result:=s3r_canonry_traffic_events_token(jsonb_array_length(j)::text);sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||s3r_canonry_traffic_events_nested_tokens(v,sub);END LOOP;
  RETURN result;
 END IF;
 fields:=CASE kind WHEN 'counts' THEN ARRAY['nativeEventRowsCount','retainedCount','omittedUnknownBotCount','omittedUnknownVerificationCount','omittedClaimedUnverifiedCount','omittedNoneligibleCount','omittedUnsupportedPathCount','omittedIncompleteManifestCount','omittedLimitCount']
 WHEN 'row' THEN ARRAY['ordinal','tsHour','botId','verificationStatus','pathSha256','pathClass','status','hits','verificationUnattributedHits','manifestUsages'] WHEN 'manifest' THEN ARRAY['manifestSha256','hits'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3r digest object';END IF;
 result:=s3r_canonry_traffic_events_token('1');
 FOREACH k IN ARRAY fields LOOP result:=result||CASE WHEN k='manifestUsages' THEN s3r_canonry_traffic_events_nested_tokens(j->k,'manifest[]') ELSE s3r_canonry_traffic_events_scalar(j->k) END;END LOOP;
 RETURN result;
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3r_canonry_traffic_events_token('canonry-traffic-events-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','adapterRevision'] LOOP b:=b||s3r_canonry_traffic_events_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_declaration_digest(r jsonb,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3r_canonry_traffic_events_token('canonry-traffic-events-declaration-v1');k text;
BEGIN
 b:=b||s3r_canonry_traffic_events_scalar(to_jsonb(held))||s3r_canonry_traffic_events_scalar(to_jsonb(scope))||s3r_canonry_traffic_events_scalar(to_jsonb(no_secrets))||s3r_canonry_traffic_events_scalar(to_jsonb(ack));
 FOREACH k IN ARRAY ARRAY['nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','sourceIdSha256','windowStart','windowEnd'] LOOP b:=b||s3r_canonry_traffic_events_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3r_canonry_traffic_events_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3r_canonry_traffic_events_token('canonry-traffic-events-receipt-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','sourceIdSha256','windowStart','windowEnd'] LOOP b:=b||s3r_canonry_traffic_events_scalar(r->k);END LOOP;
 b:=b||s3r_canonry_traffic_events_nested_tokens(r->'counts','counts')||s3r_canonry_traffic_events_nested_tokens(r->'rows','row[]');
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_preview_digest(pr s3_canonry_traffic_events_preview) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3r_canonry_traffic_events_token('canonry-traffic-events-preview-v1')||s3r_canonry_traffic_events_token(pr.workspace_id::text)||s3r_canonry_traffic_events_token(pr.project_id::text)||s3r_canonry_traffic_events_token(pr.config_version_id::text)||s3r_canonry_traffic_events_token(pr.catalog_version)||s3r_canonry_traffic_events_token(pr.created_by)||s3r_canonry_traffic_events_token(pr.id::text)||s3r_canonry_traffic_events_token(s3m_ai_referral_time(pr.created_at))||s3r_canonry_traffic_events_token(s3m_ai_referral_time(pr.expires_at))||s3r_canonry_traffic_events_token(pr.receipt->>'normalizedSha256')),'hex')
$$;

CREATE FUNCTION s3r_canonry_traffic_events_request_digest(im s3_canonry_traffic_events_import) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3r_canonry_traffic_events_token('canonry-traffic-events-confirm-v1')||s3r_canonry_traffic_events_token(im.workspace_id::text)||s3r_canonry_traffic_events_token(im.project_id::text)||s3r_canonry_traffic_events_token(im.created_by)||s3r_canonry_traffic_events_token(im.idem_key)||s3r_canonry_traffic_events_token(im.preview_id::text)||s3r_canonry_traffic_events_token(im.preview_hash)||s3r_canonry_traffic_events_scalar(to_jsonb(im.confirm_import))),'hex')
$$;

CREATE FUNCTION s3r_canonry_traffic_events_origin_sha(w uuid,p uuid,c uuid) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT s3n_browser_comparison_origin_sha(w,p,c)
$$;

CREATE FUNCTION s3r_canonry_traffic_events_int(j jsonb,k text,low_n bigint,high_n bigint) RETURNS bigint LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t text:=j->>k;n bigint;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' OR NOT coalesce(t~'^(0|[1-9][0-9]{0,11})$',false) THEN RAISE EXCEPTION 'S3r integer shape';END IF;
 n:=t::bigint;IF n NOT BETWEEN low_n AND high_n THEN RAISE EXCEPTION 'S3r integer bounds';END IF;RETURN n;
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR NOT coalesce(j->>k~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{6}Z$',false) THEN RAISE EXCEPTION 'S3r time shape';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59.999999Z'::timestamptz OR to_char(t AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3r time value';END IF;
 RETURN t;
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_native_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 t:=s3r_canonry_traffic_events_time(j,k);
 IF right(j->>k,14) IS DISTINCT FROM ':00:00.000000Z' THEN RAISE EXCEPTION 'S3r native full-hour precision';END IF;
 RETURN t;
END $$;

-- Structural reconstruction from already validated ASCII typed fields, NOT proof
-- of originally transmitted bytes or discarded native/source/path/manifest preimages.
CREATE FUNCTION s3r_canonry_traffic_events_canonical(j jsonb,kind text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result text;fields text[];k text;sub text;v jsonb;first_value boolean:=true;
BEGIN
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3r canonical array';END IF;
  result:='[';sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP
   result:=result||CASE WHEN first_value THEN '' ELSE ',' END||s3r_canonry_traffic_events_canonical(v,sub);first_value:=false;
  END LOOP;
  RETURN result||']';
 END IF;
 fields:=CASE kind
  WHEN 'file' THEN ARRAY['schema','adapterRevision','nativeFileSha256','nativeFileBytes','nativeRelease','expectedOriginSha256','sourceIdSha256','windowStart','windowEnd','counts','rows']
  WHEN 'counts' THEN ARRAY['nativeEventRowsCount','retainedCount','omittedUnknownBotCount','omittedUnknownVerificationCount','omittedClaimedUnverifiedCount','omittedNoneligibleCount','omittedUnsupportedPathCount','omittedIncompleteManifestCount','omittedLimitCount']
  WHEN 'row' THEN ARRAY['ordinal','tsHour','botId','verificationStatus','pathSha256','pathClass','status','hits','verificationUnattributedHits','manifestUsages'] WHEN 'manifest' THEN ARRAY['manifestSha256','hits'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3r canonical object';END IF;
 result:='{';
 FOREACH k IN ARRAY fields LOOP
  v:=j->k;
  result:=result||CASE WHEN first_value THEN '' ELSE ',' END||to_json(k)::text||':'||
   CASE WHEN k='counts' THEN s3r_canonry_traffic_events_canonical(v,'counts')
        WHEN k='rows' THEN s3r_canonry_traffic_events_canonical(v,'row[]')
        WHEN k='manifestUsages' THEN s3r_canonry_traffic_events_canonical(v,'manifest[]')
        WHEN jsonb_typeof(v) IN ('string','number','null','boolean') THEN v::text
        ELSE NULL END;
  IF result IS NULL THEN RAISE EXCEPTION 'S3r canonical scalar';END IF;
  first_value:=false;
 END LOOP;
 RETURN result||'}';
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;c jsonb;item jsonb;manifest_item jsonb;f jsonb;previous_ordinal bigint:=0;item_ordinal bigint;hits_n bigint;manifest_sum bigint;manifest_hash text;seen_manifests text[];row_key jsonb;seen_keys jsonb[]:='{}';
DECLARE native_n bigint;retained bigint;omitted_n bigint:=0;limit_n bigint;
DECLARE parsed timestamptz;window_start timestamptz;window_end timestamptz;row_at timestamptz;previous_hour timestamptz;tokens bigint;depth_n int;canonical_file text;
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','sourceIdSha256','windowStart','windowEnd','counts','rows']) IS NOT TRUE
 OR origin_sha IS NULL OR recorded IS NULL OR NOT isfinite(recorded) OR held IS DISTINCT FROM true OR scope IS DISTINCT FROM true OR no_secrets IS DISTINCT FROM true OR ack IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3r receipt envelope';END IF;
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','nativeRelease','adapterRevision'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3r scalar identity';END IF;
 END LOOP;
 IF ROW(r->>'receiptId',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'expectedOriginSha256',r->>'source',r->>'sourceVersion',r->>'normalizerRevision',r->>'bindingRevision',r->>'sourceTrust',r->>'nativeRelease',r->>'adapterRevision')
 IS DISTINCT FROM ROW(rid::text,ws::text,p::text,cfg::text,cat,origin_sha,'CANONRY_TRAFFIC_EVENTS_OWNER','owner-upload-v1','canonry-v7.200.0-traffic-events-v1','canonry-traffic-events-binding-v1','OWNER_UPLOADED_UNVERIFIED','v7.200.0','canonry-traffic-events-offline-v1') OR cat<>'2026-12-23-v1'
 OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR r->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3r identity/trust';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','sourceIdSha256','fileSha256','nativeFileSha256'] LOOP
  IF s3d_sha(r,k)=empty_sha THEN RAISE EXCEPTION 'S3r nonempty digest';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['bindingSha256','declarationSha256','normalizedSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 PERFORM s3r_canonry_traffic_events_int(r,'fileBytes',774,131072);
 PERFORM s3r_canonry_traffic_events_int(r,'nativeFileBytes',1,8388608);
 parsed:=s3r_canonry_traffic_events_time(r,'parsedAt');window_start:=s3r_canonry_traffic_events_native_time(r,'windowStart');window_end:=s3r_canonry_traffic_events_native_time(r,'windowEnd');
 IF parsed>recorded OR window_end>recorded OR window_start>=window_end OR extract(epoch FROM window_end-window_start)>604800 THEN RAISE EXCEPTION 'S3r completed full-hour chronology';END IF;
 c:=r->'counts';
 IF s3d_shape(c,ARRAY['nativeEventRowsCount','retainedCount','omittedUnknownBotCount','omittedUnknownVerificationCount','omittedClaimedUnverifiedCount','omittedNoneligibleCount','omittedUnsupportedPathCount','omittedIncompleteManifestCount','omittedLimitCount']) IS NOT TRUE OR jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'rows')>100 THEN RAISE EXCEPTION 'S3r count/row shape';END IF;
 native_n:=s3r_canonry_traffic_events_int(c,'nativeEventRowsCount',0,2000);retained:=s3r_canonry_traffic_events_int(c,'retainedCount',0,100);
 FOREACH k IN ARRAY ARRAY['omittedUnknownBotCount','omittedUnknownVerificationCount','omittedClaimedUnverifiedCount','omittedNoneligibleCount','omittedUnsupportedPathCount','omittedIncompleteManifestCount','omittedLimitCount'] LOOP
  omitted_n:=omitted_n+s3r_canonry_traffic_events_int(c,k,0,2000);
 END LOOP;
 limit_n:=s3r_canonry_traffic_events_int(c,'omittedLimitCount',0,2000);
 IF native_n<>retained+omitted_n OR jsonb_array_length(r->'rows')<>retained OR (limit_n>0 AND retained<>100) THEN RAISE EXCEPTION 'S3r original event partition';END IF;
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['ordinal','tsHour','botId','verificationStatus','pathSha256','pathClass','status','hits','verificationUnattributedHits','manifestUsages']) IS NOT TRUE OR s3d_sha(item,'pathSha256')=empty_sha OR
   jsonb_typeof(item->'botId') IS DISTINCT FROM 'string' OR item->>'botId' NOT IN ('openai-gptbot','openai-searchbot','anthropic-claudebot','claude-searchbot','perplexity-bot','parallel-shapbot') OR
   item->'verificationStatus' IS DISTINCT FROM '"verified"'::jsonb OR jsonb_typeof(item->'pathClass') IS DISTINCT FROM 'string' OR item->>'pathClass' NOT IN ('content','sitemap','robots','asset','other')
   THEN RAISE EXCEPTION 'S3r retained row shape';END IF;
  item_ordinal:=s3r_canonry_traffic_events_int(item,'ordinal',1,native_n);
  PERFORM s3r_canonry_traffic_events_int(item,'status',100,599);
  hits_n:=s3r_canonry_traffic_events_int(item,'hits',1,1000000000);
  PERFORM s3r_canonry_traffic_events_int(item,'verificationUnattributedHits',0,0);
  row_at:=s3r_canonry_traffic_events_native_time(item,'tsHour');
  IF item_ordinal<=previous_ordinal OR row_at<window_start OR row_at>=window_end OR row_at>recorded OR (previous_hour IS NOT NULL AND row_at>previous_hour) THEN RAISE EXCEPTION 'S3r original ordinal/hour/window';END IF;
  previous_ordinal:=item_ordinal;previous_hour:=row_at;
  row_key:=jsonb_build_array(item->'tsHour',item->'botId',item->'verificationStatus',item->'pathSha256',item->'status');
  IF row_key=ANY(seen_keys) THEN RAISE EXCEPTION 'S3r duplicate retained hourly key';END IF;
  seen_keys:=array_append(seen_keys,row_key);
  IF jsonb_typeof(item->'manifestUsages') IS DISTINCT FROM 'array' OR jsonb_array_length(item->'manifestUsages') NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S3r manifest array';END IF;
  seen_manifests:='{}';manifest_sum:=0;
  FOR manifest_item IN SELECT x.value FROM jsonb_array_elements(item->'manifestUsages') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
   IF s3d_shape(manifest_item,ARRAY['manifestSha256','hits']) IS NOT TRUE THEN RAISE EXCEPTION 'S3r manifest usage shape';END IF;
   manifest_hash:=s3d_sha(manifest_item,'manifestSha256');
   IF manifest_hash=empty_sha OR manifest_hash=ANY(seen_manifests) THEN RAISE EXCEPTION 'S3r manifest digest uniqueness';END IF;
   seen_manifests:=array_append(seen_manifests,manifest_hash);
   manifest_sum:=manifest_sum+s3r_canonry_traffic_events_int(manifest_item,'hits',1,1000000000);
  END LOOP;
  IF manifest_sum<>hits_n THEN RAISE EXCEPTION 'S3r incomplete manifest attribution';END IF;
 END LOOP;
 -- Omitted positive events must follow the last retained original event.
 -- Retained-only checks cannot prove discarded preimage/order/completeness.
 IF limit_n>0 AND previous_ordinal>native_n-limit_n THEN RAISE EXCEPTION 'S3r first-100 ordinal feasibility';END IF;
 f:=(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','canonry-traffic-events-owner-file-v1');
 WITH RECURSIVE tree(value,depth) AS (
  SELECT f,1 UNION ALL SELECT x.value,t.depth+1 FROM tree t CROSS JOIN LATERAL (
   SELECT value FROM jsonb_each(CASE WHEN jsonb_typeof(t.value)='object' THEN t.value ELSE '{}'::jsonb END)
   UNION ALL SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.value)='array' THEN t.value ELSE '[]'::jsonb END)
  ) x(value)
 )
 SELECT sum(CASE jsonb_typeof(t.value) WHEN 'object' THEN 2+(SELECT count(*) FROM jsonb_object_keys(t.value)) WHEN 'array' THEN 2 ELSE 1 END),max(t.depth) INTO tokens,depth_n FROM tree t;
 IF tokens>8000 OR depth_n>8 OR tokens+34>8000 THEN RAISE EXCEPTION 'S3r global typed structure cap';END IF;
 -- Typed reconstruction can independently verify the canonical masked projection.
 -- It cannot prove the original transmitted bytes, discarded native/source/path or manifest preimages.
 canonical_file:=s3r_canonry_traffic_events_canonical(f,'file');
 IF octet_length(canonical_file) NOT BETWEEN 774 AND 131072 OR octet_length(canonical_file) IS DISTINCT FROM (r->>'fileBytes')::int
 OR encode(sha256(convert_to(canonical_file,'UTF8')),'hex') IS DISTINCT FROM r->>'fileSha256' THEN RAISE EXCEPTION 'S3r canonical masked projection digest';END IF;
 IF r->>'bindingSha256' IS DISTINCT FROM s3r_canonry_traffic_events_binding_digest(r)
 OR r->>'declarationSha256' IS DISTINCT FROM s3r_canonry_traffic_events_declaration_digest(r,held,scope,no_secrets,ack)
 OR r->>'normalizedSha256' IS DISTINCT FROM s3r_canonry_traffic_events_normalized_digest(r) THEN RAISE EXCEPTION 'S3r immutable digest';END IF;
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_preview_proof(pr s3_canonry_traffic_events_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_sha text;
BEGIN
 origin_sha:=s3r_canonry_traffic_events_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_sha IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR pr.created_at IS NULL OR pr.expires_at IS NULL OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
 OR pr.file_sha256 IS DISTINCT FROM pr.receipt->>'fileSha256' OR pr.native_file_sha256 IS DISTINCT FROM pr.receipt->>'nativeFileSha256' OR pr.binding_sha256 IS DISTINCT FROM pr.receipt->>'bindingSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
 OR pr.preview_hash IS DISTINCT FROM s3r_canonry_traffic_events_preview_digest(pr) THEN RAISE EXCEPTION 'S3r preview envelope';END IF;
 PERFORM s3r_canonry_traffic_events_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at,pr.already_held_native_report,pr.authorized_project_scope,pr.no_personal_secrets_or_restricted_data,pr.acknowledge_unverified_and_no_coverage);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_CANONRY_TRAFFIC_EVENTS_SOURCE';
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_import_proof(pr s3_canonry_traffic_events_preview,im s3_canonry_traffic_events_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3r_canonry_traffic_events_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
 IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
 OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_import IS DISTINCT FROM true OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false)
 OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp() OR im.request_sha256 IS DISTINCT FROM s3r_canonry_traffic_events_request_digest(im) THEN RAISE EXCEPTION 'S3r import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_CANONRY_TRAFFIC_EVENTS_SOURCE';
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3_canonry_traffic_events_preview%ROWTYPE;observation timestamptz;origin_sha text;item jsonb;future_report boolean:=false;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0521' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_CONFIG_STALE';END IF;
 origin_sha:=s3r_canonry_traffic_events_origin_sha(NEW.workspace_id,NEW.project_id,NEW.config_version_id);
 IF origin_sha IS NULL OR NEW.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0524' USING MESSAGE='INVALID_CANONRY_TRAFFIC_EVENTS_SCOPE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN
  IF octet_length(NEW.receipt::text)>1048576 OR jsonb_typeof(NEW.receipt->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(NEW.receipt->'rows')>100 THEN RAISE EXCEPTION 'S3r row shape';END IF;
  observation:=s3r_canonry_traffic_events_native_time(NEW.receipt,'windowStart');future_report:=observation>NEW.created_at;
  observation:=s3r_canonry_traffic_events_native_time(NEW.receipt,'windowEnd');future_report:=future_report OR observation>NEW.created_at;
  FOR item IN SELECT x.value FROM jsonb_array_elements(NEW.receipt->'rows') x LOOP
   observation:=s3r_canonry_traffic_events_native_time(item,'tsHour');future_report:=future_report OR observation>NEW.created_at;
  END LOOP;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_CANONRY_TRAFFIC_EVENTS_SOURCE';END;
 IF future_report THEN RAISE SQLSTATE 'P0532' USING MESSAGE='INVALID_CANONRY_TRAFFIC_EVENTS_REPORT';END IF;
 IF (SELECT count(*) FROM s3_canonry_traffic_events_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0522' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3_canonry_traffic_events_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0523' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3r_canonry_traffic_events_preview_digest(pr);pr:=NEW;
 PERFORM s3r_canonry_traffic_events_preview_proof(pr);RETURN NEW;
END $$;

CREATE FUNCTION s3r_canonry_traffic_events_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_canonry_traffic_events_preview%ROWTYPE;current_cfg uuid;im s3_canonry_traffic_events_import%ROWTYPE;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Repository first performs exact actor-scoped replay under this same lock. Insert trigger
 -- cannot return the existing row; direct duplicate keys are always prevented.
 IF EXISTS(SELECT 1 FROM s3_canonry_traffic_events_import WHERE (workspace_id,project_id,created_by,idem_key)=(NEW.workspace_id,NEW.project_id,NEW.created_by,NEW.idem_key)) THEN RAISE SQLSTATE 'P0530' USING MESSAGE='IDEMPOTENCY_CONFLICT';END IF;
 SELECT * INTO pr FROM s3_canonry_traffic_events_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 IF NOT FOUND THEN RAISE SQLSTATE 'P0531' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_NOT_FOUND';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0525' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_MISMATCH';END IF;
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 origin_sha:=s3r_canonry_traffic_events_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1' OR origin_sha IS NULL OR pr.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0521' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_CONFIG_STALE';END IF;
 NEW.created_at:=clock_timestamp();
 IF pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0526' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_EXPIRED';END IF;
 IF EXISTS(SELECT 1 FROM s3_canonry_traffic_events_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0527' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_PREVIEW_USED';END IF;
 IF EXISTS(SELECT 1 FROM s3_canonry_traffic_events_import WHERE (workspace_id,project_id,config_version_id,catalog_version)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version) AND (file_sha256=pr.file_sha256 OR native_file_sha256=pr.native_file_sha256)) THEN RAISE SQLSTATE 'P0528' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_DUPLICATE_REPORT';END IF;
 IF (SELECT count(*) FROM s3_canonry_traffic_events_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0529' USING MESSAGE='CANONRY_TRAFFIC_EVENTS_IMPORT_LIMIT';END IF;
 im:=NEW;NEW.request_sha256:=s3r_canonry_traffic_events_request_digest(im);im:=NEW;
 PERFORM s3r_canonry_traffic_events_import_proof(pr,im);RETURN NEW;
END $$;

CREATE TRIGGER s3r_canonry_traffic_events_preview_insert BEFORE INSERT ON s3_canonry_traffic_events_preview FOR EACH ROW EXECUTE FUNCTION s3r_canonry_traffic_events_preview_guard();
CREATE TRIGGER s3r_canonry_traffic_events_import_insert BEFORE INSERT ON s3_canonry_traffic_events_import FOR EACH ROW EXECUTE FUNCTION s3r_canonry_traffic_events_import_guard();
CREATE TRIGGER s3r_canonry_traffic_events_preview_immutable BEFORE UPDATE OR DELETE ON s3_canonry_traffic_events_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3r_canonry_traffic_events_import_immutable BEFORE UPDATE OR DELETE ON s3_canonry_traffic_events_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3r_canonry_traffic_events_preview_no_truncate BEFORE TRUNCATE ON s3_canonry_traffic_events_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3r_canonry_traffic_events_import_no_truncate BEFORE TRUNCATE ON s3_canonry_traffic_events_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();





REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_token(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_scalar(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_nested_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_declaration_digest(jsonb,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_preview_digest(s3_canonry_traffic_events_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_request_digest(s3_canonry_traffic_events_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_origin_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_int(jsonb,text,bigint,bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_native_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_canonical(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_validate(jsonb,uuid,uuid,uuid,text,uuid,text,timestamptz,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_preview_proof(s3_canonry_traffic_events_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_import_proof(s3_canonry_traffic_events_preview,s3_canonry_traffic_events_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3r_canonry_traffic_events_import_guard() FROM PUBLIC;
