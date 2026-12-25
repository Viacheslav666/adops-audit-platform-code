-- V045 S3o: immutable owner-selected masked Google Organic Advanced SERP source only.
-- No native bytes/provider access/credentials/stored-plan source or evaluator changes.
CREATE TABLE s3o_serp_advanced_preview (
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
CREATE TABLE s3o_serp_advanced_import (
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
 REFERENCES s3o_serp_advanced_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3o_serp_advanced_preview_history ON s3o_serp_advanced_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3o_serp_advanced_import_history ON s3o_serp_advanced_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3o_serp_advanced_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3o_serp_advanced_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3o_serp_advanced_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3o_serp_advanced_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3o_serp_advanced_preview_scope ON s3o_serp_advanced_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3o_serp_advanced_import_scope ON s3o_serp_advanced_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);

-- Exact S3o domain-separated UTF8 tokens; object key order is fixed by typed schema.
CREATE FUNCTION s3o_serp_advanced_token(t text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN t IS NULL THEN convert_to('N','UTF8') ELSE convert_to('V'||octet_length(convert_to(t,'UTF8'))::text||':','UTF8')||convert_to(t,'UTF8') END
$$;
CREATE FUNCTION s3o_serp_advanced_scalar(v jsonb) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF v IS NULL OR v='null'::jsonb THEN RETURN s3o_serp_advanced_token(NULL);END IF;
 IF jsonb_typeof(v)='boolean' THEN RETURN s3o_serp_advanced_token(CASE WHEN v='true'::jsonb THEN '1' ELSE '0' END);END IF;
 IF jsonb_typeof(v) IN ('string','number') THEN RETURN s3o_serp_advanced_token(v#>>'{}');END IF;
 RAISE EXCEPTION 'S3o scalar digest';
END $$;
CREATE FUNCTION s3o_serp_advanced_nested_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result bytea;fields text[];k text;sub text;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3o_serp_advanced_token(NULL);END IF;
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3o digest array';END IF;
  result:=s3o_serp_advanced_token(jsonb_array_length(j)::text);sub:=left(kind,length(kind)-2);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||s3o_serp_advanced_nested_tokens(v,sub);END LOOP;
  RETURN result;
 END IF;
 fields:=CASE kind
  WHEN 'summary' THEN ARRAY['type','listed']
  WHEN 'item' THEN ARRAY['itemOrdinal','type','rankGroup','rankAbsolute','page','position','url','details']
  WHEN 'url' THEN ARRAY['state','urlSha256','hostSha256']
  WHEN 'paa' THEN ARRAY['questionsState','questions','otherChildCount']
  WHEN 'question' THEN ARRAY['questionOrdinal','questionSha256','expandedState','answers','otherExpandedCount']
  WHEN 'answer' THEN ARRAY['answerOrdinal','url','textState']
  WHEN 'aio' THEN ARRAY['asynchronous','markdownState','elementsState','elements','otherElementCount','referencesState','references','otherReferenceCount']
  WHEN 'element' THEN ARRAY['elementOrdinal','textState','referencesState','references','otherReferenceCount']
  WHEN 'reference' THEN ARRAY['referenceOrdinal','url']
  WHEN 'counts' THEN ARRAY['retainedItems','otherTopItems','organicItems','featuredSnippetItems','paaItems','aioItems','paaQuestions','paaAnswers','aioElements','aioReferences','usableUrls','unavailableUrls','unsupportedUrls']
  ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3o digest object shape';END IF;
 result:=s3o_serp_advanced_token('1');
 FOREACH k IN ARRAY fields LOOP
  sub:=CASE k
   WHEN 'url' THEN 'url'
   WHEN 'details' THEN CASE j->>'type' WHEN 'PEOPLE_ALSO_ASK' THEN 'paa' WHEN 'AI_OVERVIEW' THEN 'aio' ELSE 'null' END
   WHEN 'questions' THEN 'question[]'
   WHEN 'answers' THEN 'answer[]'
   WHEN 'elements' THEN 'element[]'
   WHEN 'references' THEN 'reference[]'
   ELSE NULL END;
  IF sub IS NULL THEN result:=result||s3o_serp_advanced_scalar(j->k);
  ELSE result:=result||s3o_serp_advanced_nested_tokens(j->k,sub);END IF;
 END LOOP;
 RETURN result;
END $$;
CREATE FUNCTION s3o_serp_advanced_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3o_serp_advanced_token('serp-advanced-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','adapterRevision'] LOOP b:=b||s3o_serp_advanced_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3o_serp_advanced_declaration_digest(r jsonb,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3o_serp_advanced_token('serp-advanced-declaration-v1');k text;
BEGIN
 b:=b||s3o_serp_advanced_scalar(to_jsonb(held))||s3o_serp_advanced_scalar(to_jsonb(scope))||s3o_serp_advanced_scalar(to_jsonb(no_secrets))||s3o_serp_advanced_scalar(to_jsonb(ack));
 FOREACH k IN ARRAY ARRAY['nativeApiVersion','nativeFileSha256','nativeFileBytes','adapterRevision','querySha256','searchDomainSha256','locationCode','languageCode','device','os','observedAt','spellState','correctionType','correctedQuerySha256','nativeItemsState','nativeItemsCount'] LOOP b:=b||s3o_serp_advanced_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3o_serp_advanced_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3o_serp_advanced_token('serp-advanced-receipt-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','nativeApiVersion','nativeFileSha256','nativeFileBytes','adapterRevision','querySha256','searchDomainSha256','locationCode','languageCode','device','os','observedAt','spellState','correctionType','correctedQuerySha256','nativeItemsState','nativeItemsCount'] LOOP b:=b||s3o_serp_advanced_scalar(r->k);END LOOP;
 b:=b||s3o_serp_advanced_nested_tokens(r->'typeSummary','summary[]')||s3o_serp_advanced_nested_tokens(r->'items','item[]')||s3o_serp_advanced_nested_tokens(r->'counts','counts');
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3o_serp_advanced_preview_digest(pr s3o_serp_advanced_preview) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3o_serp_advanced_token('serp-advanced-preview-v1')||s3o_serp_advanced_token(pr.workspace_id::text)||s3o_serp_advanced_token(pr.project_id::text)||s3o_serp_advanced_token(pr.config_version_id::text)||s3o_serp_advanced_token(pr.catalog_version)||s3o_serp_advanced_token(pr.created_by)||s3o_serp_advanced_token(pr.id::text)||s3o_serp_advanced_token(s3m_ai_referral_time(pr.created_at))||s3o_serp_advanced_token(s3m_ai_referral_time(pr.expires_at))||s3o_serp_advanced_token(pr.receipt->>'normalizedSha256')),'hex')
$$;
CREATE FUNCTION s3o_serp_advanced_request_digest(im s3o_serp_advanced_import) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3o_serp_advanced_token('serp-advanced-confirm-v1')||s3o_serp_advanced_token(im.workspace_id::text)||s3o_serp_advanced_token(im.project_id::text)||s3o_serp_advanced_token(im.created_by)||s3o_serp_advanced_token(im.idem_key)||s3o_serp_advanced_token(im.preview_id::text)||s3o_serp_advanced_token(im.preview_hash)||s3o_serp_advanced_scalar(to_jsonb(im.confirm_import))),'hex')
$$;
CREATE FUNCTION s3o_serp_advanced_origin_sha(w uuid,p uuid,c uuid) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT s3n_browser_comparison_origin_sha(w,p,c)
$$;
CREATE FUNCTION s3o_serp_advanced_observed_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR j->>k!~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]Z$' THEN RAISE EXCEPTION 'S3o observed time';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59Z'::timestamptz OR to_char(t AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"') IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3o observed time';END IF;
 RETURN t;
END $$;
CREATE FUNCTION s3o_serp_advanced_enum(j jsonb,k text,allowed text[]) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE v text:=j->>k;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR NOT coalesce((v COLLATE "C")=ANY(allowed),false) THEN RAISE EXCEPTION 'S3o enum';END IF;
 RETURN v;
END $$;
CREATE FUNCTION s3o_serp_advanced_url(u jsonb) RETURNS int LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE st text;empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF s3d_shape(u,ARRAY['state','urlSha256','hostSha256']) IS NOT TRUE THEN RAISE EXCEPTION 'S3o URL shape';END IF;
 st:=s3o_serp_advanced_enum(u,'state',ARRAY['USABLE','UNAVAILABLE','UNSAFE_OR_UNSUPPORTED']);
 IF st='USABLE' THEN
  IF s3d_sha(u,'urlSha256')=empty_sha OR s3d_sha(u,'hostSha256')=empty_sha THEN RAISE EXCEPTION 'S3o URL digest';END IF;
  RETURN 11;
 END IF;
 IF u->'urlSha256' IS DISTINCT FROM 'null'::jsonb OR u->'hostSha256' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3o URL state';END IF;
 RETURN CASE st WHEN 'UNAVAILABLE' THEN 12 ELSE 13 END;
END $$;
CREATE FUNCTION s3o_serp_advanced_array(rows jsonb,st text,other_n bigint,ordinal_key text,cap int) RETURNS void LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE j jsonb;previous_n bigint:=0;actual_n bigint;total_n bigint;
BEGIN
 IF jsonb_typeof(rows) IS DISTINCT FROM 'array' OR other_n IS NULL OR other_n<0 OR cap<0 OR st IS NULL OR st NOT IN ('NOT_AVAILABLE','ARRAY_RETAINED') THEN RAISE EXCEPTION 'S3o retained array';END IF;
 total_n:=jsonb_array_length(rows)+other_n;
 IF total_n>cap OR (st='NOT_AVAILABLE' AND total_n<>0) THEN RAISE EXCEPTION 'S3o retained bounds';END IF;
 FOR j IN SELECT e.value FROM jsonb_array_elements(rows) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP
  actual_n:=s3d_count(j,ordinal_key);
  IF actual_n<=previous_n OR actual_n>total_n THEN RAISE EXCEPTION 'S3o retained ordinal';END IF;
  previous_n:=actual_n;
 END LOOP;
END $$;
CREATE FUNCTION s3o_serp_advanced_refs(d jsonb,c int[]) RETURNS int[] LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE j jsonb;idx int;st text;
BEGIN
 st:=s3o_serp_advanced_enum(d,'referencesState',ARRAY['NOT_AVAILABLE','ARRAY_RETAINED']);
 PERFORM s3o_serp_advanced_array(d->'references',st,s3d_count(d,'otherReferenceCount'),'referenceOrdinal',50);
 FOR j IN SELECT e.value FROM jsonb_array_elements(d->'references') WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP
  IF s3d_shape(j,ARRAY['referenceOrdinal','url']) IS NOT TRUE THEN RAISE EXCEPTION 'S3o reference shape';END IF;
  idx:=s3o_serp_advanced_url(j->'url');c[idx]:=c[idx]+1;c[10]:=c[10]+1;
 END LOOP;
 RETURN c;
END $$;

CREATE FUNCTION s3o_serp_advanced_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;item jsonb;d jsonb;q jsonb;a jsonb;e jsonb;summary jsonb;f jsonb;st text;typ text;idx int;idx_type int;ord int:=0;n bigint;parsed timestamptz;observed timestamptz;tokens bigint;depth_n int;
DECLARE types text[]:=ARRAY['ORGANIC','FEATURED_SNIPPET','PEOPLE_ALSO_ASK','AI_OVERVIEW'];listed boolean[]:=array_fill(false,ARRAY[4]);
DECLARE count_fields text[]:=ARRAY['retainedItems','otherTopItems','organicItems','featuredSnippetItems','paaItems','aioItems','paaQuestions','paaAnswers','aioElements','aioReferences','usableUrls','unavailableUrls','unsupportedUrls'];counts int[]:=array_fill(0,ARRAY[13]);
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';arr_states text[]:=ARRAY['NOT_AVAILABLE','ARRAY_RETAINED'];text_states text[]:=ARRAY['UNAVAILABLE','EMPTY','NONEMPTY'];
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','nativeApiVersion','nativeFileSha256','nativeFileBytes','adapterRevision','querySha256','searchDomainSha256','locationCode','languageCode','device','os','observedAt','spellState','correctionType','correctedQuerySha256','nativeItemsState','nativeItemsCount','typeSummary','items','counts']) IS NOT TRUE
 OR origin_sha IS NULL OR recorded IS NULL OR NOT isfinite(recorded) OR held IS DISTINCT FROM true OR scope IS DISTINCT FROM true OR no_secrets IS DISTINCT FROM true OR ack IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3o receipt envelope';END IF;
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','adapterRevision'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3o scalar identity';END IF;
 END LOOP;
 IF ROW(r->>'receiptId',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'expectedOriginSha256',r->>'source',r->>'sourceVersion',r->>'normalizerRevision',r->>'bindingRevision',r->>'sourceTrust',r->>'adapterRevision')
 IS DISTINCT FROM ROW(rid::text,ws::text,p::text,cfg::text,cat,origin_sha,'SERP_ADVANCED_OWNER','owner-upload-v1','dataforseo-google-organic-task-get-advanced-v1','serp-advanced-binding-v1','OWNER_UPLOADED_UNVERIFIED','serp-advanced-offline-v1') OR cat<>'2026-12-23-v1'
 OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR r->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3o identity/trust';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','fileSha256','nativeFileSha256','querySha256','searchDomainSha256'] LOOP
  IF s3d_sha(r,k)=empty_sha THEN RAISE EXCEPTION 'S3o nonempty digest';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['bindingSha256','declarationSha256','normalizedSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 IF s3d_count(r,'fileBytes') NOT BETWEEN 1 AND 524288 OR s3d_count(r,'nativeFileBytes') NOT BETWEEN 1 AND 16777216 OR s3d_count(r,'locationCode') NOT BETWEEN 1 AND 2147483647 THEN RAISE EXCEPTION 'S3o declared bounds';END IF;
 IF jsonb_typeof(r->'nativeApiVersion') IS DISTINCT FROM 'string' OR length(r->>'nativeApiVersion')>32 OR r->>'nativeApiVersion'!~'^[0-9]+(\.[0-9]+){1,3}$'
 OR jsonb_typeof(r->'languageCode') IS DISTINCT FROM 'string' OR length(r->>'languageCode')>22 OR r->>'languageCode'!~'^[a-z]{2,3}(-[a-z0-9]{2,8}){0,2}$' THEN RAISE EXCEPTION 'S3o native metadata shape';END IF;
 typ:=s3o_serp_advanced_enum(r,'device',ARRAY['DESKTOP','MOBILE']);
 st:=s3o_serp_advanced_enum(r,'os',ARRAY['WINDOWS','MACOS','ANDROID','IOS']);
 IF (typ='DESKTOP' AND st NOT IN ('WINDOWS','MACOS')) OR (typ='MOBILE' AND st NOT IN ('ANDROID','IOS')) THEN RAISE EXCEPTION 'S3o device/OS';END IF;
 st:=s3o_serp_advanced_enum(r,'spellState',ARRAY['NONE_REPORTED','CORRECTION_REPORTED']);
 IF st='NONE_REPORTED' THEN
  IF r->'correctionType' IS DISTINCT FROM 'null'::jsonb OR r->'correctedQuerySha256' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3o spell state';END IF;
 ELSE
  PERFORM s3o_serp_advanced_enum(r,'correctionType',ARRAY['DID_YOU_MEAN','SHOWING_RESULTS_FOR','NO_RESULTS_FOUND_FOR','INCLUDING_RESULTS_FOR']);
  IF s3d_sha(r,'correctedQuerySha256')=empty_sha THEN RAISE EXCEPTION 'S3o correction digest';END IF;
 END IF;
 parsed:=s3n_browser_comparison_time(r,'parsedAt');observed:=s3o_serp_advanced_observed_time(r,'observedAt');
 IF parsed>recorded OR observed>recorded THEN RAISE EXCEPTION 'S3o receipt chronology';END IF;
 IF jsonb_typeof(r->'typeSummary') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'typeSummary')<>4 THEN RAISE EXCEPTION 'S3o type inventory';END IF;
 FOR summary IN SELECT x.value FROM jsonb_array_elements(r->'typeSummary') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  ord:=ord+1;
  IF s3d_shape(summary,ARRAY['type','listed']) IS NOT TRUE OR jsonb_typeof(summary->'type') IS DISTINCT FROM 'string' OR summary->>'type' IS DISTINCT FROM types[ord] OR jsonb_typeof(summary->'listed') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S3o type summary shape';END IF;
  listed[ord]:=(summary->>'listed')::boolean;
 END LOOP;
 st:=s3o_serp_advanced_enum(r,'nativeItemsState',arr_states);n:=s3d_count(r,'nativeItemsCount');
 IF n>500 OR jsonb_typeof(r->'items') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'items')>100 THEN RAISE EXCEPTION 'S3o top items';END IF;
 counts[1]:=jsonb_array_length(r->'items');counts[2]:=n-counts[1];
 PERFORM s3o_serp_advanced_array(r->'items',st,counts[2],'itemOrdinal',500);
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'items') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['itemOrdinal','type','rankGroup','rankAbsolute','page','position','url','details']) IS NOT TRUE OR s3d_count(item,'rankGroup') NOT BETWEEN 1 AND 1000 OR s3d_count(item,'rankAbsolute') NOT BETWEEN 1 AND 1000 OR s3d_count(item,'page') NOT BETWEEN 1 AND 100 THEN RAISE EXCEPTION 'S3o item shape/rank';END IF;
  typ:=s3o_serp_advanced_enum(item,'type',types);idx_type:=array_position(types,typ);
  IF listed[idx_type] IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3o unlisted retained type';END IF;
  counts[idx_type+2]:=counts[idx_type+2]+1;
  PERFORM s3o_serp_advanced_enum(item,'position',ARRAY['LEFT','RIGHT']);d:=item->'details';
  IF typ IN ('ORGANIC','FEATURED_SNIPPET') THEN
   IF d IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3o no detail';END IF;
   idx:=s3o_serp_advanced_url(item->'url');counts[idx]:=counts[idx]+1;
  ELSIF typ='PEOPLE_ALSO_ASK' THEN
   IF item->'url' IS DISTINCT FROM 'null'::jsonb OR s3d_shape(d,ARRAY['questionsState','questions','otherChildCount']) IS NOT TRUE THEN RAISE EXCEPTION 'S3o PAA shape';END IF;
   st:=s3o_serp_advanced_enum(d,'questionsState',arr_states);
   PERFORM s3o_serp_advanced_array(d->'questions',st,s3d_count(d,'otherChildCount'),'questionOrdinal',30);
   counts[7]:=counts[7]+jsonb_array_length(d->'questions');
   FOR q IN SELECT x.value FROM jsonb_array_elements(d->'questions') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
    IF s3d_shape(q,ARRAY['questionOrdinal','questionSha256','expandedState','answers','otherExpandedCount']) IS NOT TRUE OR s3d_sha(q,'questionSha256')=empty_sha THEN RAISE EXCEPTION 'S3o question shape';END IF;
    st:=s3o_serp_advanced_enum(q,'expandedState',arr_states);
    PERFORM s3o_serp_advanced_array(q->'answers',st,s3d_count(q,'otherExpandedCount'),'answerOrdinal',20);
    counts[8]:=counts[8]+jsonb_array_length(q->'answers');
    FOR a IN SELECT x.value FROM jsonb_array_elements(q->'answers') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
     IF s3d_shape(a,ARRAY['answerOrdinal','url','textState']) IS NOT TRUE THEN RAISE EXCEPTION 'S3o PAA answer shape';END IF;
     PERFORM s3o_serp_advanced_enum(a,'textState',text_states);idx:=s3o_serp_advanced_url(a->'url');counts[idx]:=counts[idx]+1;
    END LOOP;
   END LOOP;
  ELSE
   IF item->'url' IS DISTINCT FROM 'null'::jsonb OR s3d_shape(d,ARRAY['asynchronous','markdownState','elementsState','elements','otherElementCount','referencesState','references','otherReferenceCount']) IS NOT TRUE OR jsonb_typeof(d->'asynchronous') IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S3o AIO shape';END IF;
   PERFORM s3o_serp_advanced_enum(d,'markdownState',text_states);st:=s3o_serp_advanced_enum(d,'elementsState',arr_states);
   PERFORM s3o_serp_advanced_array(d->'elements',st,s3d_count(d,'otherElementCount'),'elementOrdinal',30);
   counts[9]:=counts[9]+jsonb_array_length(d->'elements');counts:=s3o_serp_advanced_refs(d,counts);
   FOR e IN SELECT x.value FROM jsonb_array_elements(d->'elements') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
    IF s3d_shape(e,ARRAY['elementOrdinal','textState','referencesState','references','otherReferenceCount']) IS NOT TRUE THEN RAISE EXCEPTION 'S3o AIO element shape';END IF;
    PERFORM s3o_serp_advanced_enum(e,'textState',text_states);counts:=s3o_serp_advanced_refs(e,counts);
   END LOOP;
  END IF;
 END LOOP;
 IF s3d_shape(r->'counts',count_fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3o count shape';END IF;
 FOR idx IN 1..13 LOOP IF s3d_count(r->'counts',count_fields[idx]) IS DISTINCT FROM counts[idx]::bigint THEN RAISE EXCEPTION 'S3o count mismatch';END IF;END LOOP;
 -- Reconstruct only the typed normalized file-shaped object, not native preimages or the raw file.
 f:=(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','counts'])||jsonb_build_object('schema','serp-advanced-owner-file-v1');
 WITH RECURSIVE tree(value,depth) AS (
  SELECT f,1 UNION ALL SELECT x.value,t.depth+1 FROM tree t CROSS JOIN LATERAL (
   SELECT value FROM jsonb_each(CASE WHEN jsonb_typeof(t.value)='object' THEN t.value ELSE '{}'::jsonb END)
   UNION ALL SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.value)='array' THEN t.value ELSE '[]'::jsonb END)
  ) x(value)
 )
 SELECT sum(CASE jsonb_typeof(t.value) WHEN 'object' THEN 2+(SELECT count(*) FROM jsonb_object_keys(t.value)) WHEN 'array' THEN 2 ELSE 1 END),max(t.depth) INTO tokens,depth_n FROM tree t;
 IF tokens>50000 OR depth_n>12 THEN RAISE EXCEPTION 'S3o global typed structure cap';END IF;
 IF r->>'bindingSha256' IS DISTINCT FROM s3o_serp_advanced_binding_digest(r)
 OR r->>'declarationSha256' IS DISTINCT FROM s3o_serp_advanced_declaration_digest(r,held,scope,no_secrets,ack)
 OR r->>'normalizedSha256' IS DISTINCT FROM s3o_serp_advanced_normalized_digest(r) THEN RAISE EXCEPTION 'S3o immutable digest';END IF;
END $$;
CREATE FUNCTION s3o_serp_advanced_preview_proof(pr s3o_serp_advanced_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_sha text;
BEGIN
 origin_sha:=s3o_serp_advanced_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_sha IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR pr.created_at IS NULL OR pr.expires_at IS NULL OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
 OR pr.file_sha256 IS DISTINCT FROM pr.receipt->>'fileSha256' OR pr.native_file_sha256 IS DISTINCT FROM pr.receipt->>'nativeFileSha256' OR pr.binding_sha256 IS DISTINCT FROM pr.receipt->>'bindingSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
 OR pr.preview_hash IS DISTINCT FROM s3o_serp_advanced_preview_digest(pr) THEN RAISE EXCEPTION 'S3o preview envelope';END IF;
 PERFORM s3o_serp_advanced_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at,pr.already_held_native_report,pr.authorized_project_scope,pr.no_personal_secrets_or_restricted_data,pr.acknowledge_unverified_and_no_coverage);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SERP_SOURCE';
END $$;
CREATE FUNCTION s3o_serp_advanced_import_proof(pr s3o_serp_advanced_preview,im s3o_serp_advanced_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3o_serp_advanced_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
 IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
 OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_import IS DISTINCT FROM true OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false)
 OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp() OR im.request_sha256 IS DISTINCT FROM s3o_serp_advanced_request_digest(im) THEN RAISE EXCEPTION 'S3o import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SERP_SOURCE';
END $$;
CREATE FUNCTION s3o_serp_advanced_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3o_serp_advanced_preview%ROWTYPE;observation timestamptz;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0451' USING MESSAGE='SERP_CONFIG_STALE';END IF;
 origin_sha:=s3o_serp_advanced_origin_sha(NEW.workspace_id,NEW.project_id,NEW.config_version_id);
 IF origin_sha IS NULL OR NEW.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0454' USING MESSAGE='INVALID_SERP_SCOPE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN observation:=s3o_serp_advanced_observed_time(NEW.receipt,'observedAt');
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SERP_SOURCE';END;
 IF observation>NEW.created_at THEN RAISE SQLSTATE 'P0462' USING MESSAGE='INVALID_SERP_REPORT';END IF;
 IF (SELECT count(*) FROM s3o_serp_advanced_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0452' USING MESSAGE='SERP_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3o_serp_advanced_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0453' USING MESSAGE='SERP_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3o_serp_advanced_preview_digest(pr);pr:=NEW;
 PERFORM s3o_serp_advanced_preview_proof(pr);RETURN NEW;
END $$;
CREATE FUNCTION s3o_serp_advanced_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3o_serp_advanced_preview%ROWTYPE;current_cfg uuid;im s3o_serp_advanced_import%ROWTYPE;origin_sha text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Repository first performs exact actor-scoped replay under this same lock. Insert trigger
 -- cannot return the existing row; direct duplicate keys are always prevented.
 IF EXISTS(SELECT 1 FROM s3o_serp_advanced_import WHERE (workspace_id,project_id,created_by,idem_key)=(NEW.workspace_id,NEW.project_id,NEW.created_by,NEW.idem_key)) THEN RAISE SQLSTATE 'P0460' USING MESSAGE='IDEMPOTENCY_CONFLICT';END IF;
 SELECT * INTO pr FROM s3o_serp_advanced_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 IF NOT FOUND THEN RAISE SQLSTATE 'P0461' USING MESSAGE='SERP_PREVIEW_NOT_FOUND';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0455' USING MESSAGE='SERP_PREVIEW_MISMATCH';END IF;
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 origin_sha:=s3o_serp_advanced_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1' OR origin_sha IS NULL OR pr.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_sha THEN RAISE SQLSTATE 'P0451' USING MESSAGE='SERP_CONFIG_STALE';END IF;
 NEW.created_at:=clock_timestamp();
 IF pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0456' USING MESSAGE='SERP_PREVIEW_EXPIRED';END IF;
 IF EXISTS(SELECT 1 FROM s3o_serp_advanced_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0457' USING MESSAGE='SERP_PREVIEW_USED';END IF;
 IF EXISTS(SELECT 1 FROM s3o_serp_advanced_import WHERE (workspace_id,project_id,config_version_id,catalog_version)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version) AND (file_sha256=pr.file_sha256 OR native_file_sha256=pr.native_file_sha256)) THEN RAISE SQLSTATE 'P0458' USING MESSAGE='SERP_DUPLICATE_REPORT';END IF;
 IF (SELECT count(*) FROM s3o_serp_advanced_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0459' USING MESSAGE='SERP_IMPORT_LIMIT';END IF;
 im:=NEW;NEW.request_sha256:=s3o_serp_advanced_request_digest(im);im:=NEW;
 PERFORM s3o_serp_advanced_import_proof(pr,im);RETURN NEW;
END $$;
CREATE TRIGGER s3o_serp_advanced_preview_insert BEFORE INSERT ON s3o_serp_advanced_preview FOR EACH ROW EXECUTE FUNCTION s3o_serp_advanced_preview_guard();
CREATE TRIGGER s3o_serp_advanced_import_insert BEFORE INSERT ON s3o_serp_advanced_import FOR EACH ROW EXECUTE FUNCTION s3o_serp_advanced_import_guard();
CREATE TRIGGER s3o_serp_advanced_preview_immutable BEFORE UPDATE OR DELETE ON s3o_serp_advanced_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3o_serp_advanced_import_immutable BEFORE UPDATE OR DELETE ON s3o_serp_advanced_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3o_serp_advanced_preview_no_truncate BEFORE TRUNCATE ON s3o_serp_advanced_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3o_serp_advanced_import_no_truncate BEFORE TRUNCATE ON s3o_serp_advanced_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();

-- Invoker-only; staging grants exact inventory.
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_token(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_scalar(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_nested_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_declaration_digest(jsonb,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_preview_digest(s3o_serp_advanced_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_request_digest(s3o_serp_advanced_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_origin_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_observed_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_enum(jsonb,text,text[]) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_url(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_array(jsonb,text,bigint,text,int) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_refs(jsonb,int[]) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_validate(jsonb,uuid,uuid,uuid,text,uuid,text,timestamptz,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_preview_proof(s3o_serp_advanced_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_import_proof(s3o_serp_advanced_preview,s3o_serp_advanced_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3o_serp_advanced_import_guard() FROM PUBLIC;
