-- V057 / S3t: owner-held offline masked Elmo editorial passage diagnostic, no native upload/acquisition/evaluator admission.
CREATE TABLE s3_elmo_article_passages_preview (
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
CREATE TABLE s3_elmo_article_passages_import (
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
 REFERENCES s3_elmo_article_passages_preview(workspace_id,project_id,id,config_version_id,catalog_version,file_sha256,native_file_sha256,binding_sha256,declaration_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3t_elmo_article_passages_preview_history ON s3_elmo_article_passages_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3t_elmo_article_passages_import_history ON s3_elmo_article_passages_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_elmo_article_passages_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_elmo_article_passages_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_elmo_article_passages_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_elmo_article_passages_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3t_elmo_article_passages_preview_scope ON s3_elmo_article_passages_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3t_elmo_article_passages_import_scope ON s3_elmo_article_passages_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);





CREATE FUNCTION s3t_elmo_article_passages_token(t text) RETURNS bytea LANGUAGE sql IMMUTABLE AS $$
 SELECT CASE WHEN t IS NULL THEN convert_to('N','UTF8') ELSE convert_to('V'||octet_length(convert_to(t,'UTF8'))::text||':','UTF8')||convert_to(t,'UTF8') END
$$;

CREATE FUNCTION s3t_elmo_article_passages_scalar(v jsonb) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN
 IF v IS NULL OR v='null'::jsonb THEN RETURN s3t_elmo_article_passages_token(NULL);END IF;
 IF jsonb_typeof(v)='boolean' THEN RETURN s3t_elmo_article_passages_token(CASE WHEN v='true'::jsonb THEN '1' ELSE '0' END);END IF;
 IF jsonb_typeof(v) IN ('string','number') THEN RETURN s3t_elmo_article_passages_token(v#>>'{}');END IF;
 RAISE EXCEPTION 'S3t scalar digest';
END $$;

CREATE FUNCTION s3t_elmo_article_passages_nested_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result bytea;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3t_elmo_article_passages_token(NULL);END IF;
 IF kind='row[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3t digest array';END IF;
  result:=s3t_elmo_article_passages_token(jsonb_array_length(j)::text);
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||s3t_elmo_article_passages_nested_tokens(v,'row');END LOOP;
  RETURN result;
 END IF;
 IF kind<>'row' OR s3d_shape(j,ARRAY['ordinal','pageUrlSha256']) IS NOT TRUE THEN RAISE EXCEPTION 'S3t digest row';END IF;
 RETURN s3t_elmo_article_passages_token('1')||s3t_elmo_article_passages_scalar(j->'ordinal')||s3t_elmo_article_passages_scalar(j->'pageUrlSha256');
END $$;

CREATE FUNCTION s3t_elmo_article_passages_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3t_elmo_article_passages_token('elmo-article-passages-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','adapterRevision'] LOOP b:=b||s3t_elmo_article_passages_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3t_elmo_article_passages_declaration_digest(r jsonb,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3t_elmo_article_passages_token('elmo-article-passages-declaration-v1');k text;
BEGIN
 b:=b||s3t_elmo_article_passages_scalar(to_jsonb(held))||s3t_elmo_article_passages_scalar(to_jsonb(scope))||s3t_elmo_article_passages_scalar(to_jsonb(no_secrets))||s3t_elmo_article_passages_scalar(to_jsonb(ack));
 FOREACH k IN ARRAY ARRAY['nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','auditedAt','reportedBudgetExhausted','reportedCheckOrdinal','reportedCheckStatus','sampledPageCount','affectedPageCount'] LOOP b:=b||s3t_elmo_article_passages_scalar(r->k);END LOOP;
 RETURN encode(sha256(b),'hex');
END $$;
CREATE FUNCTION s3t_elmo_article_passages_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=s3t_elmo_article_passages_token('elmo-article-passages-receipt-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','auditedAt','reportedBudgetExhausted','reportedCheckOrdinal','reportedCheckStatus','sampledPageCount','affectedPageCount'] LOOP b:=b||s3t_elmo_article_passages_scalar(r->k);END LOOP;
 b:=b||s3t_elmo_article_passages_nested_tokens(r->'pages','row[]')||s3t_elmo_article_passages_nested_tokens(r->'rows','row[]');
 RETURN encode(sha256(b),'hex');
END $$;

CREATE FUNCTION s3t_elmo_article_passages_preview_digest(pr s3_elmo_article_passages_preview) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3t_elmo_article_passages_token('elmo-article-passages-preview-v1')||s3t_elmo_article_passages_token(pr.workspace_id::text)||s3t_elmo_article_passages_token(pr.project_id::text)||s3t_elmo_article_passages_token(pr.config_version_id::text)||s3t_elmo_article_passages_token(pr.catalog_version)||s3t_elmo_article_passages_token(pr.created_by)||s3t_elmo_article_passages_token(pr.id::text)||s3t_elmo_article_passages_token(s3m_ai_referral_time(pr.created_at))||s3t_elmo_article_passages_token(s3m_ai_referral_time(pr.expires_at))||s3t_elmo_article_passages_token(pr.receipt->>'normalizedSha256')),'hex')
$$;

CREATE FUNCTION s3t_elmo_article_passages_request_digest(im s3_elmo_article_passages_import) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3t_elmo_article_passages_token('elmo-article-passages-confirm-v1')||s3t_elmo_article_passages_token(im.workspace_id::text)||s3t_elmo_article_passages_token(im.project_id::text)||s3t_elmo_article_passages_token(im.created_by)||s3t_elmo_article_passages_token(im.idem_key)||s3t_elmo_article_passages_token(im.preview_id::text)||s3t_elmo_article_passages_token(im.preview_hash)||s3t_elmo_article_passages_scalar(to_jsonb(im.confirm_import))),'hex')
$$;

CREATE FUNCTION s3t_elmo_article_passages_origin_hashes(w uuid,p uuid,c uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE raw text;host text;path text;authority text;
BEGIN
 SELECT payload->>'siteUrl' INTO raw FROM s1_config WHERE (workspace_id,project_id,id)=(w,p,c);
 IF raw IS NULL OR length(raw)>8192 OR raw !~ '^[!-~]+$' OR raw !~* '^https://[a-z0-9.-]+(:443)?(/[^?#]*)?$' THEN RETURN NULL;END IF;
 authority:=substring(raw FROM '(?i)^https://([^/]+)');host:=lower(regexp_replace(authority,':443$','') COLLATE "C");
 IF length(host)>239 OR NOT s2_public_name_shape(host) OR host~'\.(home|corp|localdomain|intranet|private)$' THEN RETURN NULL;END IF;
 path:=coalesce(substring(raw FROM '(?i)^https://[^/]+(/.*)$'),'/');
 IF length(path)>2048 OR path LIKE '%//%' OR path~'(^|/)\.{1,2}(/|$)' OR path!~'^[A-Za-z0-9_~.!$&''()*+,=:@/-]*$' THEN RETURN NULL;END IF;
 RETURN jsonb_build_object('expectedOriginSha256',encode(sha256(convert_to('https://'||host,'UTF8')),'hex'),'rootPageUrlSha256',encode(sha256(convert_to('https://'||host||'/','UTF8')),'hex'));
END $$;

CREATE FUNCTION s3t_elmo_article_passages_int(j jsonb,k text,low_n bigint,high_n bigint) RETURNS bigint LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t text:=j->>k;n bigint;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'number' OR NOT coalesce(t~'^(0|[1-9][0-9]{0,11})$',false) THEN RAISE EXCEPTION 'S3t integer shape';END IF;
 n:=t::bigint;IF n NOT BETWEEN low_n AND high_n THEN RAISE EXCEPTION 'S3t integer bounds';END IF;RETURN n;
END $$;

CREATE FUNCTION s3t_elmo_article_passages_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR NOT coalesce(j->>k~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{6}Z$',false) THEN RAISE EXCEPTION 'S3t time shape';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59.999999Z'::timestamptz OR to_char(t AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3t time value';END IF;
 RETURN t;
END $$;

CREATE FUNCTION s3t_elmo_article_passages_native_time(j jsonb,k text) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 t:=s3t_elmo_article_passages_time(j,k);
 IF right(j->>k,4) IS DISTINCT FROM '000Z' THEN RAISE EXCEPTION 'S3t native milliseconds precision';END IF;
 RETURN t;
END $$;

-- Structural reconstruction from already validated ASCII typed fields, NOT proof
-- of originally transmitted bytes or discarded native/URL preimages.
CREATE FUNCTION s3t_elmo_article_passages_canonical(j jsonb,kind text) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE result text;fields text[];k text;v jsonb;first_value boolean:=true;
BEGIN
 IF kind='row[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3t canonical array';END IF;
  result:='[';
  FOR v IN SELECT e.value FROM jsonb_array_elements(j) WITH ORDINALITY e(value,ord) ORDER BY e.ord LOOP result:=result||CASE WHEN first_value THEN '' ELSE ',' END||s3t_elmo_article_passages_canonical(v,'row');first_value:=false;END LOOP;
  RETURN result||']';
 END IF;
 fields:=CASE kind WHEN 'file' THEN ARRAY['schema','adapterRevision','nativeFileSha256','nativeFileBytes','nativeRelease','expectedOriginSha256','auditedAt','reportedBudgetExhausted','reportedCheckOrdinal','reportedCheckStatus','sampledPageCount','affectedPageCount','pages','rows'] WHEN 'row' THEN ARRAY['ordinal','pageUrlSha256'] ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S3t canonical object';END IF;
 result:='{';
 FOREACH k IN ARRAY fields LOOP
  v:=j->k;
  result:=result||CASE WHEN first_value THEN '' ELSE ',' END||to_json(k)::text||':'||
   CASE WHEN k IN ('pages','rows') THEN s3t_elmo_article_passages_canonical(v,'row[]') WHEN jsonb_typeof(v) IN ('string','number','boolean') THEN v::text ELSE NULL END;
  IF result IS NULL THEN RAISE EXCEPTION 'S3t canonical scalar';END IF;
  first_value:=false;
 END LOOP;
 RETURN result||'}';
END $$;

CREATE FUNCTION s3t_elmo_article_passages_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_hashes jsonb,recorded timestamptz,held boolean,scope boolean,no_secrets boolean,ack boolean) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;item jsonb;f jsonb;item_ordinal bigint;prev bigint:=0;inventory text[]:='{}';page_hash text;sampled bigint;affected bigint;status_label text;
DECLARE parsed timestamptz;audited timestamptz;tokens bigint;depth_n int;canonical_file text;
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256','nativeRelease','nativeFileSha256','nativeFileBytes','adapterRevision','auditedAt','reportedBudgetExhausted','reportedCheckOrdinal','reportedCheckStatus','sampledPageCount','affectedPageCount','pages','rows']) IS NOT TRUE
 OR s3d_shape(origin_hashes,ARRAY['expectedOriginSha256','rootPageUrlSha256']) IS NOT TRUE OR recorded IS NULL OR NOT isfinite(recorded) OR held IS DISTINCT FROM true OR scope IS DISTINCT FROM true OR no_secrets IS DISTINCT FROM true OR ack IS DISTINCT FROM true THEN RAISE EXCEPTION 'S3t receipt envelope';END IF;
 FOREACH k IN ARRAY ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','nativeRelease','adapterRevision'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3t scalar identity';END IF;
 END LOOP;
 IF ROW(r->>'receiptId',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'expectedOriginSha256',r->>'source',r->>'sourceVersion',r->>'normalizerRevision',r->>'bindingRevision',r->>'sourceTrust',r->>'nativeRelease',r->>'adapterRevision')
 IS DISTINCT FROM ROW(rid::text,ws::text,p::text,cfg::text,cat,origin_hashes->>'expectedOriginSha256','ELMO_ARTICLE_PASSAGES_OWNER','owner-upload-v1','elmo-v0.8.2-article-passages-v1','elmo-article-passages-binding-v1','OWNER_UPLOADED_UNVERIFIED','v0.8.2','elmo-article-passages-offline-v1') OR cat<>'2026-12-23-v1'
 OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb OR r->'populationCoverageKnown' IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3t identity/trust';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','fileSha256','nativeFileSha256'] LOOP
  IF s3d_sha(r,k)=empty_sha THEN RAISE EXCEPTION 'S3t nonempty digest';END IF;
 END LOOP;
 FOREACH k IN ARRAY ARRAY['bindingSha256','declarationSha256','normalizedSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 PERFORM s3d_sha(origin_hashes,'rootPageUrlSha256');PERFORM s3d_sha(origin_hashes,'expectedOriginSha256');
 PERFORM s3t_elmo_article_passages_int(r,'fileBytes',610,65536);PERFORM s3t_elmo_article_passages_int(r,'nativeFileBytes',1,8388608);
 parsed:=s3t_elmo_article_passages_time(r,'parsedAt');audited:=s3t_elmo_article_passages_native_time(r,'auditedAt');
 IF parsed>recorded OR audited>recorded THEN RAISE EXCEPTION 'S3t independent completion and parse chronology';END IF;
 PERFORM s3d_bool(r,'reportedBudgetExhausted');PERFORM s3t_elmo_article_passages_int(r,'reportedCheckOrdinal',32,32);
 status_label:=s3d_token(r,'reportedCheckStatus',16);
 IF status_label NOT IN ('warn','fail','pass','not_checked') THEN RAISE EXCEPTION 'S3t reported check label';END IF;
 sampled:=s3t_elmo_article_passages_int(r,'sampledPageCount',1,100);affected:=s3t_elmo_article_passages_int(r,'affectedPageCount',0,sampled);
 IF jsonb_typeof(r->'pages') IS DISTINCT FROM 'array' OR jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'pages')<>sampled OR jsonb_array_length(r->'rows')<>affected
  OR ((status_label IN ('warn','fail')) IS DISTINCT FROM (affected>0)) THEN RAISE EXCEPTION 'S3t inventory/count/status shape';END IF;
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'pages') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['ordinal','pageUrlSha256']) IS NOT TRUE THEN RAISE EXCEPTION 'S3t inventory row shape';END IF;
  item_ordinal:=s3t_elmo_article_passages_int(item,'ordinal',1,sampled);page_hash:=s3d_sha(item,'pageUrlSha256');
  IF item_ordinal<>prev+1 OR page_hash=empty_sha OR page_hash=ANY(inventory) OR (item_ordinal=1 AND page_hash IS DISTINCT FROM origin_hashes->>'rootPageUrlSha256') THEN RAISE EXCEPTION 'S3t dense distinct root inventory';END IF;
  inventory:=array_append(inventory,page_hash);prev:=item_ordinal;
 END LOOP;
 prev:=0;
 FOR item IN SELECT x.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY x(value,ord) ORDER BY x.ord LOOP
  IF s3d_shape(item,ARRAY['ordinal','pageUrlSha256']) IS NOT TRUE THEN RAISE EXCEPTION 'S3t affected row shape';END IF;
  item_ordinal:=s3t_elmo_article_passages_int(item,'ordinal',1,sampled);page_hash:=s3d_sha(item,'pageUrlSha256');
  IF item_ordinal<=prev OR page_hash=empty_sha OR page_hash IS DISTINCT FROM inventory[item_ordinal::int] THEN RAISE EXCEPTION 'S3t affected exact original inventory subset';END IF;
  prev:=item_ordinal;
 END LOOP;
 f:=(r-ARRAY['receiptId','workspaceId','projectId','configVersionId','catalogVersionId','source','sourceVersion','normalizerRevision','bindingRevision','sourceTrust','authorizesMetricPass','populationCoverageKnown','parsedAt','fileSha256','fileBytes','bindingSha256','declarationSha256','normalizedSha256'])||jsonb_build_object('schema','elmo-article-passages-owner-file-v1');
 WITH RECURSIVE tree(value,depth) AS (
  SELECT f,1 UNION ALL SELECT x.value,t.depth+1 FROM tree t CROSS JOIN LATERAL (
   SELECT value FROM jsonb_each(CASE WHEN jsonb_typeof(t.value)='object' THEN t.value ELSE '{}'::jsonb END)
   UNION ALL SELECT value FROM jsonb_array_elements(CASE WHEN jsonb_typeof(t.value)='array' THEN t.value ELSE '[]'::jsonb END)
  ) x(value)
 )
 SELECT sum(CASE jsonb_typeof(t.value) WHEN 'object' THEN 2+(SELECT count(*) FROM jsonb_object_keys(t.value)) WHEN 'array' THEN 2 ELSE 1 END),max(t.depth) INTO tokens,depth_n FROM tree t;
 IF tokens>4000 OR depth_n>6 OR tokens+34>4000 THEN RAISE EXCEPTION 'S3t global typed structure cap';END IF;
 -- Independently reconstructed canonical masked projection, not original native/URL preimage verification.
 canonical_file:=s3t_elmo_article_passages_canonical(f,'file');
 IF octet_length(canonical_file) NOT BETWEEN 610 AND 65536 OR octet_length(canonical_file) IS DISTINCT FROM (r->>'fileBytes')::int
 OR encode(sha256(convert_to(canonical_file,'UTF8')),'hex') IS DISTINCT FROM r->>'fileSha256' THEN RAISE EXCEPTION 'S3t canonical masked projection digest';END IF;
 IF r->>'bindingSha256' IS DISTINCT FROM s3t_elmo_article_passages_binding_digest(r)
 OR r->>'declarationSha256' IS DISTINCT FROM s3t_elmo_article_passages_declaration_digest(r,held,scope,no_secrets,ack)
 OR r->>'normalizedSha256' IS DISTINCT FROM s3t_elmo_article_passages_normalized_digest(r) THEN RAISE EXCEPTION 'S3t immutable digest';END IF;
END $$;

CREATE FUNCTION s3t_elmo_article_passages_preview_proof(pr s3_elmo_article_passages_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_hashes jsonb;
BEGIN
 origin_hashes:=s3t_elmo_article_passages_origin_hashes(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_hashes IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR pr.created_at IS NULL OR pr.expires_at IS NULL OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
 OR pr.file_sha256 IS DISTINCT FROM pr.receipt->>'fileSha256' OR pr.native_file_sha256 IS DISTINCT FROM pr.receipt->>'nativeFileSha256' OR pr.binding_sha256 IS DISTINCT FROM pr.receipt->>'bindingSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256'
 OR pr.preview_hash IS DISTINCT FROM s3t_elmo_article_passages_preview_digest(pr) THEN RAISE EXCEPTION 'S3t preview envelope';END IF;
 PERFORM s3t_elmo_article_passages_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_hashes,pr.created_at,pr.already_held_native_report,pr.authorized_project_scope,pr.no_personal_secrets_or_restricted_data,pr.acknowledge_unverified_and_no_coverage);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_ELMO_ARTICLE_PASSAGES_SOURCE';
END $$;

CREATE FUNCTION s3t_elmo_article_passages_import_proof(pr s3_elmo_article_passages_preview,im s3_elmo_article_passages_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3t_elmo_article_passages_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.file_sha256,im.native_file_sha256,im.binding_sha256,im.declaration_sha256,im.preview_hash,im.created_by)
 IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.file_sha256,pr.native_file_sha256,pr.binding_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)
 OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_import IS DISTINCT FROM true OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false)
 OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp() OR im.request_sha256 IS DISTINCT FROM s3t_elmo_article_passages_request_digest(im) THEN RAISE EXCEPTION 'S3t import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_ELMO_ARTICLE_PASSAGES_SOURCE';
END $$;

CREATE FUNCTION s3t_elmo_article_passages_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3_elmo_article_passages_preview%ROWTYPE;origin_hashes jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0571' USING MESSAGE='ELMO_ARTICLE_PASSAGES_CONFIG_STALE';END IF;
 origin_hashes:=s3t_elmo_article_passages_origin_hashes(NEW.workspace_id,NEW.project_id,NEW.config_version_id);
 IF origin_hashes IS NULL OR NEW.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_hashes->>'expectedOriginSha256' THEN RAISE SQLSTATE 'P0574' USING MESSAGE='INVALID_ELMO_ARTICLE_PASSAGES_SCOPE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN
  PERFORM s3t_elmo_article_passages_validate(NEW.receipt,NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,NEW.id,origin_hashes,NEW.created_at,NEW.already_held_native_report,NEW.authorized_project_scope,NEW.no_personal_secrets_or_restricted_data,NEW.acknowledge_unverified_and_no_coverage);
 EXCEPTION WHEN OTHERS THEN RAISE SQLSTATE 'P0582' USING MESSAGE='INVALID_ELMO_ARTICLE_PASSAGES_REPORT';END;
 IF (SELECT count(*) FROM s3_elmo_article_passages_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0572' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3_elmo_article_passages_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0573' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3t_elmo_article_passages_preview_digest(pr);pr:=NEW;
 PERFORM s3t_elmo_article_passages_preview_proof(pr);RETURN NEW;
END $$;

CREATE FUNCTION s3t_elmo_article_passages_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_elmo_article_passages_preview%ROWTYPE;current_cfg uuid;im s3_elmo_article_passages_import%ROWTYPE;origin_hashes jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Repository first performs exact actor-scoped replay under this same lock. Insert trigger
 -- cannot return the existing row; direct duplicate keys are always prevented.
 IF EXISTS(SELECT 1 FROM s3_elmo_article_passages_import WHERE (workspace_id,project_id,created_by,idem_key)=(NEW.workspace_id,NEW.project_id,NEW.created_by,NEW.idem_key)) THEN RAISE SQLSTATE 'P0580' USING MESSAGE='IDEMPOTENCY_CONFLICT';END IF;
 SELECT * INTO pr FROM s3_elmo_article_passages_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 IF NOT FOUND THEN RAISE SQLSTATE 'P0581' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_NOT_FOUND';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0575' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_MISMATCH';END IF;
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 origin_hashes:=s3t_elmo_article_passages_origin_hashes(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1' OR origin_hashes IS NULL OR pr.receipt->>'expectedOriginSha256' IS DISTINCT FROM origin_hashes->>'expectedOriginSha256' THEN RAISE SQLSTATE 'P0571' USING MESSAGE='ELMO_ARTICLE_PASSAGES_CONFIG_STALE';END IF;
 NEW.created_at:=clock_timestamp();
 IF pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0576' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_EXPIRED';END IF;
 IF EXISTS(SELECT 1 FROM s3_elmo_article_passages_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0577' USING MESSAGE='ELMO_ARTICLE_PASSAGES_PREVIEW_USED';END IF;
 IF EXISTS(SELECT 1 FROM s3_elmo_article_passages_import WHERE (workspace_id,project_id,config_version_id,catalog_version)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version) AND (file_sha256=pr.file_sha256 OR native_file_sha256=pr.native_file_sha256)) THEN RAISE SQLSTATE 'P0578' USING MESSAGE='ELMO_ARTICLE_PASSAGES_DUPLICATE_REPORT';END IF;
 IF (SELECT count(*) FROM s3_elmo_article_passages_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0579' USING MESSAGE='ELMO_ARTICLE_PASSAGES_IMPORT_LIMIT';END IF;
 im:=NEW;NEW.request_sha256:=s3t_elmo_article_passages_request_digest(im);im:=NEW;
 PERFORM s3t_elmo_article_passages_import_proof(pr,im);RETURN NEW;
END $$;

CREATE TRIGGER s3t_elmo_article_passages_preview_insert BEFORE INSERT ON s3_elmo_article_passages_preview FOR EACH ROW EXECUTE FUNCTION s3t_elmo_article_passages_preview_guard();
CREATE TRIGGER s3t_elmo_article_passages_import_insert BEFORE INSERT ON s3_elmo_article_passages_import FOR EACH ROW EXECUTE FUNCTION s3t_elmo_article_passages_import_guard();
CREATE TRIGGER s3t_elmo_article_passages_preview_immutable BEFORE UPDATE OR DELETE ON s3_elmo_article_passages_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3t_elmo_article_passages_import_immutable BEFORE UPDATE OR DELETE ON s3_elmo_article_passages_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3t_elmo_article_passages_preview_no_truncate BEFORE TRUNCATE ON s3_elmo_article_passages_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3t_elmo_article_passages_import_no_truncate BEFORE TRUNCATE ON s3_elmo_article_passages_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();





REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_token(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_scalar(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_nested_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_declaration_digest(jsonb,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_preview_digest(s3_elmo_article_passages_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_request_digest(s3_elmo_article_passages_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_origin_hashes(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_int(jsonb,text,bigint,bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_native_time(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_canonical(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_validate(jsonb,uuid,uuid,uuid,text,uuid,jsonb,timestamptz,boolean,boolean,boolean,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_preview_proof(s3_elmo_article_passages_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_import_proof(s3_elmo_article_passages_preview,s3_elmo_article_passages_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3t_elmo_article_passages_import_guard() FROM PUBLIC;
