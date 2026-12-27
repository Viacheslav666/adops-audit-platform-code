-- V063 / S3w: owner-held offline masked Canonry agent journey status sequence only; no native upload/acquisition/evaluator admission.
CREATE TABLE s3_canonry_agent_journey_preview (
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
CREATE TABLE s3_canonry_agent_journey_import (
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
 REFERENCES s3_canonry_agent_journey_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3w_canonry_agent_journey_preview_history ON s3_canonry_agent_journey_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3w_canonry_agent_journey_import_history ON s3_canonry_agent_journey_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_canonry_agent_journey_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_agent_journey_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_agent_journey_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_canonry_agent_journey_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3w_canonry_agent_journey_preview_scope ON s3_canonry_agent_journey_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3w_canonry_agent_journey_import_scope ON s3_canonry_agent_journey_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);





CREATE FUNCTION s3w_canonry_agent_journey_token(t text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN t IS NULL THEN convert_to('N','UTF8') ELSE convert_to('V'||octet_length(convert_to(t,'UTF8'))::text||':','UTF8')||convert_to(t,'UTF8') END
$$;

CREATE FUNCTION s3w_canonry_agent_journey_scalar(v jsonb) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF v IS NULL OR v='null'::jsonb THEN RETURN s3w_canonry_agent_journey_token(NULL);END IF;
 IF jsonb_typeof(v)='boolean' THEN RETURN s3w_canonry_agent_journey_token(CASE WHEN v='true'::jsonb THEN '1' ELSE '0' END);END IF;
 IF jsonb_typeof(v) IN ('string','number') THEN RETURN s3w_canonry_agent_journey_token(v#>>'{}');END IF;
 RAISE EXCEPTION 'S3w scalar digest';
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_nested_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result bytea;fields text[];k text;sub text;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3w_canonry_agent_journey_token(NULL);END IF;
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3w digest array';END IF;
  result:=s3w_canonry_agent_journey_token(jsonb_array_length(j)::text);sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||s3w_canonry_agent_journey_nested_tokens(v,sub);END LOOP;
  RETURN result;
 END IF;
 IF kind='scalar' THEN RETURN s3w_canonry_agent_journey_scalar(j);END IF;
 fields:=CASE kind WHEN 'row' THEN ARRAY['ordinal','observedAt','pathSha256','reportedMethod','reportedStatus','reportedVerificationStatus','reportedTrust','reportedTrustReasons','verificationManifestSha256'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3w digest object';END IF;
 result:=s3w_canonry_agent_journey_token('1');
 FOREACH k IN ARRAY fields LOOP result:=result||(CASE WHEN k='reportedTrustReasons' THEN s3w_canonry_agent_journey_nested_tokens(j->k,'scalar[]') ELSE s3w_canonry_agent_journey_scalar(j->k) END);END LOOP;
 RETURN result;
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3w_canonry_agent_journey_token('canonry-agent-journey-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','adapterRevision'] LOOP b:=b||s3w_canonry_agent_journey_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_declaration_digest(r jsonb,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3w_canonry_agent_journey_token('canonry-agent-journey-declaration-v1');k text;
BEGIN
 b:=b||s3w_canonry_agent_journey_scalar(to_jsonb(held))||s3w_canonry_agent_journey_scalar(to_jsonb(scope))||s3w_canonry_agent_journey_scalar(to_jsonb(no_secrets))||s3w_canonry_agent_journey_scalar(to_jsonb(ack));
 FOREACH k IN ARRAY ARRAY['nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','declaredSourceSha256','reportedAgentId','reportedSourceType','windowStart','windowEnd','reportedCorrelationBasis','reportedCorrelation','reportedStartedAt','reportedEndedAt','reportedEventCount','reportedErrorCount'] LOOP b:=b||s3w_canonry_agent_journey_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3w_canonry_agent_journey_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3w_canonry_agent_journey_token('canonry-agent-journey-receipt-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','declaredSourceSha256','reportedAgentId','reportedSourceType','windowStart','windowEnd','reportedCorrelationBasis','reportedCorrelation','reportedStartedAt','reportedEndedAt','reportedEventCount','reportedErrorCount'] LOOP b:=b||s3w_canonry_agent_journey_scalar(r->k);END LOOP;
 b:=b||s3w_canonry_agent_journey_nested_tokens(r->'rows','row[]');
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_preview_digest(pr s3_canonry_agent_journey_preview) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3w_canonry_agent_journey_token('canonry-agent-journey-preview-v1')||s3w_canonry_agent_journey_token(pr.workspace_id::text)||s3w_canonry_agent_journey_token(pr.project_id::text)||s3w_canonry_agent_journey_token(pr.config_version_id::text)||s3w_canonry_agent_journey_token(pr.catalog_version)||s3w_canonry_agent_journey_token(pr.created_by)||s3w_canonry_agent_journey_token(pr.id::text)||s3w_canonry_agent_journey_token(s3m_ai_referral_time(pr.created_at))||s3w_canonry_agent_journey_token(s3m_ai_referral_time(pr.expires_at))||s3w_canonry_agent_journey_token(pr.receipt->>'normalizedSha256')),'hex')
$$;

CREATE FUNCTION s3w_canonry_agent_journey_request_digest(im s3_canonry_agent_journey_import) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3w_canonry_agent_journey_token('canonry-agent-journey-confirm-v1')||s3w_canonry_agent_journey_token(im.workspace_id::text)||s3w_canonry_agent_journey_token(im.project_id::text)||s3w_canonry_agent_journey_token(im.created_by)||s3w_canonry_agent_journey_token(im.idem_key)||s3w_canonry_agent_journey_token(im.preview_id::text)||s3w_canonry_agent_journey_token(im.preview_hash)||s3w_canonry_agent_journey_scalar(to_jsonb(im.confirm_import))),'hex')
$$;

CREATE FUNCTION s3w_canonry_agent_journey_origin_sha(w uuid,p uuid,c uuid) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT s3n_browser_comparison_origin_sha(w,p,c)
$$;

CREATE FUNCTION s3w_canonry_agent_journey_int(j jsonb,k text,low_n bigint,high_n bigint) RETURNS bigint LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t text:=j->>k;n bigint;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' OR NOT coalesce(t~'^(0|[1-9][0-9]{0,11})$',false) THEN RAISE EXCEPTION 'S3w integer shape';END IF;
 n:=t::bigint;IF n NOT BETWEEN low_n AND high_n THEN RAISE EXCEPTION 'S3w integer bounds';END IF;RETURN n;
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR NOT coalesce(j->>k~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{6}Z$',false) THEN RAISE EXCEPTION 'S3w time shape';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59.999999Z'::timestamptz OR to_char(t AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3w time value';END IF;
 RETURN t;
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_native_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 t:=s3w_canonry_agent_journey_time(j,k);
 IF right(j->>k,4) IS DISTINCT FROM '000Z' THEN RAISE EXCEPTION 'S3w native millisecond precision';END IF;
 RETURN t;
END $$;

-- Structural reconstruction from already validated ASCII typed fields, NOT proof
-- of originally transmitted bytes or discarded native/path preimages.
CREATE FUNCTION s3w_canonry_agent_journey_canonical(j jsonb,kind text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result text;fields text[];k text;sub text;v jsonb;first_value boolean:=true;
BEGIN
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3w canonical array';END IF;
  result:='[';sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP
   result:=result||CASE WHEN first_value THEN '' ELSE ',' END||s3w_canonry_agent_journey_canonical(v,sub);first_value:=false;
  END LOOP;
  RETURN result||']';
 END IF;
 IF kind='scalar' THEN
  IF jsonb_typeof(j) NOT IN ('string','number','null','boolean') THEN RAISE EXCEPTION 'S3w canonical scalar';END IF;
  RETURN j::text;
 END IF;
 fields:=CASE kind WHEN 'file' THEN ARRAY['schema','adapterRevision','nativeFileSha256','nativeFileBytes','nativeRelease','expectedOriginSha256','declaredSourceSha256','reportedAgentId','reportedSourceType','windowStart','windowEnd','reportedCorrelationBasis','reportedCorrelation','reportedStartedAt','reportedEndedAt','reportedEventCount','reportedErrorCount','rows'] WHEN 'row' THEN ARRAY['ordinal','observedAt','pathSha256','reportedMethod','reportedStatus','reportedVerificationStatus','reportedTrust','reportedTrustReasons','verificationManifestSha256'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3w canonical object';END IF;
 result:='{';
 FOREACH k IN ARRAY fields LOOP
  v:=j->k;
  result:=result||CASE WHEN first_value THEN '' ELSE ',' END||to_json(k)::text||':'||
   CASE WHEN k='rows' THEN s3w_canonry_agent_journey_canonical(v,'row[]')
        WHEN k='reportedTrustReasons' THEN s3w_canonry_agent_journey_canonical(v,'scalar[]')
        WHEN jsonb_typeof(v) IN ('string','number','null','boolean') THEN v::text
        ELSE NULL END;
 IF result IS NULL THEN RAISE EXCEPTION 'S3w canonical scalar';END IF;
  first_value:=false;
 END LOOP;
 RETURN result||'}';
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;item jsonb;f jsonb;previous_ordinal bigint:=0;item_ordinal bigint;status_n bigint;event_count bigint;error_count bigint;actual_errors bigint:=0;
DECLARE parsed timestamptz;window_start timestamptz;window_end timestamptz;started timestamptz;ended timestamptz;row_at timestamptz;previous_at timestamptz;first_at timestamptz;
DECLARE reason jsonb;reason_name text;reason_rank int;previous_rank int;reasons text[];ip_count int;verified_label boolean;expected_trust text;tokens bigint;depth_n int;canonical_file text;
DECLARE reason_order text[]:=ARRAY['scanner-path','scanner-burst','unusual-user-agent','ip-in-published-list','ip-outside-published-list','no-ip','no-published-list','documented-user-agent'];
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','declaredSourceSha256','reportedAgentId','reportedSourceType','windowStart','windowEnd','reportedCorrelationBasis','reportedCorrelation','reportedStartedAt','reportedEndedAt','reportedEventCount','reportedErrorCount','rows']) IS NOT TRUE
 OR origin_sha IS NULL OR recorded IS NULL OR NOT isfinite(recorded) OR held IS DISTINCT FROM true OR scope IS DISTINCT FROM true OR no_secrets IS DISTINCT FROM true OR ack IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3w receipt envelope';END IF;
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','nativeRelease','adapterRevision','reportedAgentId','reportedSourceType','reportedCorrelationBasis','reportedCorrelation'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3w scalar identity';END IF;
 END LOOP;
 IF ROW(r->>'receiptId',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'expectedOriginSha256',r->>'source',r->>'sourceVersion',r->>'normalizerRevision',r->>'bindingRevision',r->>'sourceTrust',r->>'nativeRelease',r->>'adapterRevision',r->>'reportedAgentId',r->>'reportedSourceType',r->>'reportedCorrelationBasis',r->>'reportedCorrelation')
 IS DISTINCT FROM ROW(rid::text,ws::text,p::text,cfg::text,cat,origin_sha,'CANONRY_AGENT_JOURNEY_OWNER','owner-upload-v1','canonry-v7.200.0-agent-journey-v1','canonry-agent-journey-binding-v1','OWNER_UPLOADED_UNVERIFIED','v7.200.0','canonry-agent-journey-offline-v1','openai-chatgpt-user','generic-log','ip-ua','inferred') OR cat<>'2026-12-23-v1'
 OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR r->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3w identity/trust';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','declaredSourceSha256','fileSha256','nativeFileSha256'] LOOP
  IF s3d_sha(r,k)=empty_sha THEN RAISE EXCEPTION 'S3w nonempty digest';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['bindingSha256','declarationSha256','normalizedSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 PERFORM s3w_canonry_agent_journey_int(r,'fileBytes',1120,65536);PERFORM s3w_canonry_agent_journey_int(r,'nativeFileBytes',1,8388608);
 parsed:=s3w_canonry_agent_journey_time(r,'parsedAt');window_start:=s3w_canonry_agent_journey_native_time(r,'windowStart');window_end:=s3w_canonry_agent_journey_native_time(r,'windowEnd');
 started:=s3w_canonry_agent_journey_native_time(r,'reportedStartedAt');ended:=s3w_canonry_agent_journey_native_time(r,'reportedEndedAt');
 IF parsed>recorded OR window_end>recorded OR window_end<=window_start OR extract(epoch FROM window_end-window_start)>604800 OR started<window_start OR ended>window_end OR ended<started THEN RAISE EXCEPTION 'S3w independent window/summary/parse chronology';END IF;
 event_count:=s3w_canonry_agent_journey_int(r,'reportedEventCount',1,100);error_count:=s3w_canonry_agent_journey_int(r,'reportedErrorCount',0,event_count);
 IF jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'rows')<>event_count THEN RAISE EXCEPTION 'S3w exact event count';END IF;
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['ordinal','observedAt','pathSha256','reportedMethod','reportedStatus','reportedVerificationStatus','reportedTrust','reportedTrustReasons','verificationManifestSha256']) IS NOT TRUE OR s3d_sha(item,'pathSha256')=empty_sha THEN RAISE EXCEPTION 'S3w retained row shape';END IF;
  item_ordinal:=s3w_canonry_agent_journey_int(item,'ordinal',1,event_count);status_n:=s3w_canonry_agent_journey_int(item,'reportedStatus',100,599);
  IF item_ordinal<>previous_ordinal+1 THEN RAISE EXCEPTION 'S3w dense original ordinal';END IF;
  IF status_n BETWEEN 400 AND 599 THEN actual_errors:=actual_errors+1;END IF;
  row_at:=s3w_canonry_agent_journey_native_time(item,'observedAt');
  IF row_at<window_start OR row_at>window_end OR row_at>recorded OR (previous_at IS NOT NULL AND (row_at<=previous_at OR extract(epoch FROM row_at-previous_at)>=1800)) THEN RAISE EXCEPTION 'S3w original sequence and idle gap';END IF;
  IF first_at IS NULL THEN first_at:=row_at;END IF;previous_at:=row_at;previous_ordinal:=item_ordinal;
  IF jsonb_typeof(item->'reportedMethod') IS DISTINCT FROM 'string' OR item->>'reportedMethod'<>'GET'
   OR jsonb_typeof(item->'reportedVerificationStatus') IS DISTINCT FROM 'string' OR item->>'reportedVerificationStatus' NOT IN ('verified','claimed_unverified')
   OR jsonb_typeof(item->'reportedTrust') IS DISTINCT FROM 'string' OR item->>'reportedTrust' NOT IN ('verified','likely_real','unknown')
   OR jsonb_typeof(item->'reportedTrustReasons') IS DISTINCT FROM 'array' OR jsonb_array_length(item->'reportedTrustReasons') NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S3w typed reported labels';END IF;
  previous_rank:=0;reasons:='{}';ip_count:=0;
  FOR reason IN SELECT x.value FROM jsonb_array_elements(item->'reportedTrustReasons') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
   IF jsonb_typeof(reason) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3w typed reason';END IF;
   reason_name:=reason#>>'{}';reason_rank:=array_position(reason_order,reason_name);
   IF reason_rank IS NULL OR reason_rank<=previous_rank THEN RAISE EXCEPTION 'S3w exact reason order/uniqueness';END IF;
   IF reason_rank BETWEEN 4 AND 7 THEN ip_count:=ip_count+1;END IF;
   reasons:=array_append(reasons,reason_name);previous_rank:=reason_rank;
  END LOOP;
  IF ip_count<>1 OR ('documented-user-agent'=ANY(reasons) AND 'unusual-user-agent'=ANY(reasons)) THEN RAISE EXCEPTION 'S3w reason consistency';END IF;
  verified_label:='ip-in-published-list'=ANY(reasons);
  IF verified_label IS DISTINCT FROM (item->>'reportedVerificationStatus'='verified') THEN RAISE EXCEPTION 'S3w reported verification consistency';END IF;
  IF verified_label THEN expected_trust:='verified';
  ELSIF reasons&&ARRAY['scanner-path','scanner-burst','unusual-user-agent'] THEN RAISE EXCEPTION 'S3w unsupported reported likely_fake profile';
  ELSIF reasons&&ARRAY['no-ip','no-published-list'] AND 'documented-user-agent'=ANY(reasons) THEN expected_trust:='likely_real';
  ELSE expected_trust:='unknown';END IF;
  IF item->>'reportedTrust' IS DISTINCT FROM expected_trust THEN RAISE EXCEPTION 'S3w reported trust consistency';END IF;
  IF item->'verificationManifestSha256' IS DISTINCT FROM 'null'::jsonb THEN
   IF s3d_sha(item,'verificationManifestSha256')=empty_sha THEN RAISE EXCEPTION 'S3w empty declared manifest digest';END IF;
  END IF;
 END LOOP;
 IF actual_errors<>error_count OR first_at IS DISTINCT FROM started OR previous_at IS DISTINCT FROM ended THEN RAISE EXCEPTION 'S3w exact original first/last/counts';END IF;
 f:=(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','canonry-agent-journey-owner-file-v1');
 WITH RECURSIVE tree(value,depth) AS (
  SELECT f,1 UNION ALL SELECT x.value,t.depth+1 FROM tree t CROSS JOIN LATERAL (
   SELECT value FROM jsonb_each(CASE WHEN jsonb_typeof(t.value)='object' THEN t.value ELSE '{}'::jsonb END)
   UNION ALL SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.value)='array' THEN t.value ELSE '[]'::jsonb END)
  ) x(value)
 )
 SELECT sum(CASE jsonb_typeof(t.value) WHEN 'object' THEN 2+(SELECT count(*) FROM jsonb_object_keys(t.value)) WHEN 'array' THEN 2 ELSE 1 END),max(t.depth) INTO tokens,depth_n FROM tree t;
 IF tokens>4000 OR depth_n>6 OR tokens+34>4000 THEN RAISE EXCEPTION 'S3w global typed structure cap';END IF;
 -- Typed reconstruction can independently verify the canonical masked projection.
 -- It cannot prove the original transmitted bytes, native report, manifest or path preimages.
 canonical_file:=s3w_canonry_agent_journey_canonical(f,'file');
 IF octet_length(canonical_file) NOT BETWEEN 1120 AND 65536 OR octet_length(canonical_file) IS DISTINCT FROM (r->>'fileBytes')::int
 OR encode(sha256(convert_to(canonical_file,'UTF8')),'hex') IS DISTINCT FROM r->>'fileSha256' THEN RAISE EXCEPTION 'S3w canonical masked projection digest';END IF;
 IF r->>'bindingSha256' IS DISTINCT FROM s3w_canonry_agent_journey_binding_digest(r)
 OR r->>'declarationSha256' IS DISTINCT FROM s3w_canonry_agent_journey_declaration_digest(r,held,scope,no_secrets,ack)
 OR r->>'normalizedSha256' IS DISTINCT FROM s3w_canonry_agent_journey_normalized_digest(r) THEN RAISE EXCEPTION 'S3w immutable digest';END IF;
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_preview_proof(pr s3_canonry_agent_journey_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_sha text;
BEGIN
 origin_sha:=s3w_canonry_agent_journey_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_sha IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR pr.created_at IS NULL OR pr.expires_at IS NULL OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
 OR pr.file_sha256 IS DISTINCT FROM pr.receipt->>'fileSha256' OR pr.native_file_sha256 IS DISTINCT FROM pr.receipt->>'nativeFileSha256' OR pr.binding_sha256 IS DISTINCT FROM pr.receipt->>'bindingSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
 OR pr.preview_hash IS DISTINCT FROM s3w_canonry_agent_journey_preview_digest(pr) THEN RAISE EXCEPTION 'S3w preview envelope';END IF;
 PERFORM s3w_canonry_agent_journey_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at,pr.already_held_native_report,pr.authorized_project_scope,pr.no_personal_secrets_or_restricted_data,pr.acknowledge_unverified_and_no_coverage);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_CANONRY_AGENT_JOURNEY_SOURCE';
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_import_proof(pr s3_canonry_agent_journey_preview,im s3_canonry_agent_journey_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3w_canonry_agent_journey_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
 IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
 OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_import IS DISTINCT FROM true OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false)
 OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp() OR im.request_sha256 IS DISTINCT FROM s3w_canonry_agent_journey_request_digest(im) THEN RAISE EXCEPTION 'S3w import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_CANONRY_AGENT_JOURNEY_SOURCE';
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3_canonry_agent_journey_preview%ROWTYPE;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0631' USING MESSAGE='CANONRY_AGENT_JOURNEY_CONFIG_STALE';END IF;
 origin_sha:=s3w_canonry_agent_journey_origin_sha(NEW.workspace_id,NEW.project_id,NEW.config_version_id);
 IF origin_sha IS NULL OR NEW.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0634' USING MESSAGE='INVALID_CANONRY_AGENT_JOURNEY_SCOPE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN
  PERFORM s3w_canonry_agent_journey_validate(NEW.receipt,NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,NEW.id,origin_sha,NEW.created_at,NEW.already_held_native_report,NEW.authorized_project_scope,NEW.no_personal_secrets_or_restricted_data,NEW.acknowledge_unverified_and_no_coverage);
 EXCEPTION WHEN OTHERS THEN RAISE SQLSTATE 'P0642' USING MESSAGE='INVALID_CANONRY_AGENT_JOURNEY_REPORT';END;
 IF (SELECT count(*) FROM s3_canonry_agent_journey_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0632' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3_canonry_agent_journey_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0633' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3w_canonry_agent_journey_preview_digest(pr);pr:=NEW;
 PERFORM s3w_canonry_agent_journey_preview_proof(pr);RETURN NEW;
END $$;

CREATE FUNCTION s3w_canonry_agent_journey_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_canonry_agent_journey_preview%ROWTYPE;current_cfg uuid;im s3_canonry_agent_journey_import%ROWTYPE;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Repository first performs exact actor-scoped replay under this same lock. Insert trigger
 -- cannot return the existing row; direct duplicate keys are always prevented.
 IF EXISTS(SELECT 1 FROM s3_canonry_agent_journey_import WHERE (workspace_id,project_id,created_by,idem_key)=(NEW.workspace_id,NEW.project_id,NEW.created_by,NEW.idem_key)) THEN RAISE SQLSTATE 'P0640' USING MESSAGE='IDEMPOTENCY_CONFLICT';END IF;
 SELECT * INTO pr FROM s3_canonry_agent_journey_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 IF NOT FOUND THEN RAISE SQLSTATE 'P0641' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_NOT_FOUND';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0635' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_MISMATCH';END IF;
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 origin_sha:=s3w_canonry_agent_journey_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1' OR origin_sha IS NULL OR pr.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0631' USING MESSAGE='CANONRY_AGENT_JOURNEY_CONFIG_STALE';END IF;
 NEW.created_at:=clock_timestamp();
 IF pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0636' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_EXPIRED';END IF;
 IF EXISTS(SELECT 1 FROM s3_canonry_agent_journey_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0637' USING MESSAGE='CANONRY_AGENT_JOURNEY_PREVIEW_USED';END IF;
 IF EXISTS(SELECT 1 FROM s3_canonry_agent_journey_import WHERE (workspace_id,project_id,config_version_id,catalog_version)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version) AND (file_sha256=pr.file_sha256 OR native_file_sha256=pr.native_file_sha256)) THEN RAISE SQLSTATE 'P0638' USING MESSAGE='CANONRY_AGENT_JOURNEY_DUPLICATE_REPORT';END IF;
 IF (SELECT count(*) FROM s3_canonry_agent_journey_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0639' USING MESSAGE='CANONRY_AGENT_JOURNEY_IMPORT_LIMIT';END IF;
 im:=NEW;NEW.request_sha256:=s3w_canonry_agent_journey_request_digest(im);im:=NEW;
 PERFORM s3w_canonry_agent_journey_import_proof(pr,im);RETURN NEW;
END $$;

CREATE TRIGGER s3w_canonry_agent_journey_preview_insert BEFORE INSERT ON s3_canonry_agent_journey_preview FOR EACH ROW EXECUTE FUNCTION s3w_canonry_agent_journey_preview_guard();
CREATE TRIGGER s3w_canonry_agent_journey_import_insert BEFORE INSERT ON s3_canonry_agent_journey_import FOR EACH ROW EXECUTE FUNCTION s3w_canonry_agent_journey_import_guard();
CREATE TRIGGER s3w_canonry_agent_journey_preview_immutable BEFORE UPDATE OR DELETE ON s3_canonry_agent_journey_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3w_canonry_agent_journey_import_immutable BEFORE UPDATE OR DELETE ON s3_canonry_agent_journey_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3w_canonry_agent_journey_preview_no_truncate BEFORE TRUNCATE ON s3_canonry_agent_journey_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3w_canonry_agent_journey_import_no_truncate BEFORE TRUNCATE ON s3_canonry_agent_journey_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();





REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_token(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_scalar(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_nested_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_declaration_digest(jsonb,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_preview_digest(s3_canonry_agent_journey_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_request_digest(s3_canonry_agent_journey_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_origin_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_int(jsonb,text,bigint,bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_native_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_canonical(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_validate(jsonb,uuid,uuid,uuid,text,uuid,text,timestamptz,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_preview_proof(s3_canonry_agent_journey_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_import_proof(s3_canonry_agent_journey_preview,s3_canonry_agent_journey_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3w_canonry_agent_journey_import_guard() FROM PUBLIC;
