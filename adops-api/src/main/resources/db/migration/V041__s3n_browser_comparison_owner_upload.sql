-- V041 / S3n offline owner browser comparison receipt. No provider traffic, raw capture, URLs, text or new evaluator.
CREATE TABLE s3n_browser_comparison_preview (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 run_sha256 varchar(64) NOT NULL CHECK(run_sha256 ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 receipt jsonb NOT NULL CHECK(jsonb_typeof(receipt)='object'),preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 CHECK(expires_at=created_at+interval '15 minutes')
);
CREATE TABLE s3n_browser_comparison_import (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,preview_id uuid NOT NULL,config_version_id uuid NOT NULL,
 catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 raw_file_sha256 varchar(64) NOT NULL CHECK(raw_file_sha256 ~ '^[0-9a-f]{64}$'),
 declaration_sha256 varchar(64) NOT NULL CHECK(declaration_sha256 ~ '^[0-9a-f]{64}$'),
 run_sha256 varchar(64) NOT NULL CHECK(run_sha256 ~ '^[0-9a-f]{64}$'),
 preview_hash varchar(64) NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 confirm_existing_report boolean NOT NULL CHECK(confirm_existing_report),
 idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 varchar(64) NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 status varchar(12) NOT NULL DEFAULT 'COMMITTED' CHECK(status='COMMITTED'),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,id),
 UNIQUE(workspace_id,project_id,preview_id),UNIQUE(workspace_id,project_id,created_by,idem_key),
 UNIQUE(workspace_id,project_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256),
 UNIQUE(workspace_id,project_id,config_version_id,catalog_version,run_sha256),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,preview_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by)
 REFERENCES s3n_browser_comparison_preview(workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,run_sha256,preview_hash,created_by),
 CHECK(id<>preview_id)
);
CREATE INDEX s3n_browser_comparison_preview_history ON s3n_browser_comparison_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3n_browser_comparison_import_history ON s3n_browser_comparison_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3n_browser_comparison_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3n_browser_comparison_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3n_browser_comparison_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3n_browser_comparison_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3n_browser_comparison_preview_scope ON s3n_browser_comparison_preview USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);
CREATE POLICY s3n_browser_comparison_import_scope ON s3n_browser_comparison_import USING(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid) WITH CHECK(workspace_id=nullif(current_setting('adops.workspace_id',true),'')::uuid);


-- Fixed domain-separated token encoding. All scalar types validated independently below.
CREATE FUNCTION s3n_browser_comparison_binding_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=s3f_digest_field('browser-comparison-binding-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','expectedOriginSha256','bindingRevision','normalizerRevision','sourceTrust'] LOOP
  acc:=acc||s3f_digest_field(r->>k);
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;
CREATE FUNCTION s3n_browser_comparison_declaration_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=s3f_digest_field('browser-comparison-declaration-v1');k text;
BEGIN
 FOREACH k IN ARRAY ARRAY['bindingSha256','confirmExistingOwnerReport','confirmPublicNonSensitiveTargetsAndNoCredentials','confirmNoLiveCollectionRequested','confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit','capturedStartAt','capturedEndAt','browserFamily','browserVersion','runSha256','releaseSha256','locale','region','contextSha256'] LOOP
  acc:=acc||s3f_digest_field(r->>k);
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;
CREATE FUNCTION s3n_browser_comparison_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=s3f_digest_field('browser-comparison-normalized-receipt-v1');k text;g jsonb;item jsonb;measurement jsonb;
BEGIN
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','receiptId','sourceTrust','normalizerRevision','bindingRevision','expectedOriginSha256','bindingSha256','rawFileSha256','rawFileBytes','declarationSha256','parsedAt','confirmExistingOwnerReport','confirmPublicNonSensitiveTargetsAndNoCredentials','confirmNoLiveCollectionRequested','confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit','capturedStartAt','capturedEndAt','browserFamily','browserVersion','runSha256','releaseSha256','locale','region','contextSha256','groupsReturned','capturedProfiles','notCapturedProfiles','failedProfiles','navigationErrorProfiles','timeoutProfiles','blockedProfiles','redirectedProfiles','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible','mobileWidthMeasuredProfiles','titleMeasuredProfiles','mainTextMeasuredProfiles','h1MeasuredProfiles','canonicalMeasuredProfiles','populationCoverageKnown','authorizesMetricPass','historicalReleaseVerified','captureProvenanceVerified'] LOOP
  acc:=acc||s3f_digest_field(r->>k);
 END LOOP;
 acc:=acc||s3f_digest_field(jsonb_array_length(r->'groups')::text);
 FOR g IN SELECT j.value FROM jsonb_array_elements(r->'groups') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  FOREACH k IN ARRAY ARRAY['groupOrdinal','pageUrlSha256','mainSelectorSha256','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible'] LOOP
   acc:=acc||s3f_digest_field(g->>k);
  END LOOP;
  acc:=acc||s3f_digest_field(jsonb_array_length(g->'profiles')::text);
  FOR item IN SELECT j.value FROM jsonb_array_elements(g->'profiles') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   FOREACH k IN ARRAY ARRAY['profileOrdinal','profile','state','capturedAt','finalMatchesTarget','httpStatus','userAgentSha256','documentClientWidthCssPx','documentScrollWidthCssPx','title','mainText','h1Count','canonical'] LOOP
    IF k IN ('title','mainText','canonical') THEN
     measurement:=item->k;
     IF measurement='null'::jsonb THEN acc:=acc||s3f_digest_field(NULL);
     ELSIF k='canonical' THEN acc:=acc||s3f_digest_field('PRESENT')||s3f_digest_field(measurement->>'state')||s3f_digest_field(measurement->>'hrefSha256');
     ELSE acc:=acc||s3f_digest_field('PRESENT')||s3f_digest_field(measurement->>'state')||s3f_digest_field(measurement->>'codePointCount')||s3f_digest_field(measurement->>'sha256');
     END IF;
    ELSE acc:=acc||s3f_digest_field(item->>k);END IF;
   END LOOP;
  END LOOP;
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;
CREATE FUNCTION s3n_browser_comparison_preview_digest(pr s3n_browser_comparison_preview) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT encode(sha256(s3f_digest_field('browser-comparison-preview-v1')||s3f_digest_field(pr.workspace_id::text)||
 s3f_digest_field(pr.project_id::text)||s3f_digest_field(pr.config_version_id::text)||s3f_digest_field(pr.catalog_version)||
 s3f_digest_field(pr.created_by)||s3f_digest_field(pr.id::text)||s3f_digest_field(s3m_ai_referral_time(pr.created_at))||
 s3f_digest_field(s3m_ai_referral_time(pr.expires_at))||s3f_digest_field(pr.receipt->>'normalizedSha256')),'hex')
$$;
CREATE FUNCTION s3n_browser_comparison_request_digest(im s3n_browser_comparison_import) RETURNS text LANGUAGE sql IMMUTABLE AS $$
 SELECT encode(sha256(s3f_digest_field('browser-comparison-confirm-v1')||s3f_digest_field(im.workspace_id::text)||
 s3f_digest_field(im.project_id::text)||s3f_digest_field(im.created_by)||s3f_digest_field(im.idem_key)||
 s3f_digest_field(im.preview_id::text)||s3f_digest_field(im.preview_hash)||s3f_digest_field(im.confirm_existing_report::text)),'hex')
$$;

-- Stored config origin binding only; no URL preimage is retained or inferred from a hash.
CREATE FUNCTION s3n_browser_comparison_origin_sha(w uuid,p uuid,c uuid) RETURNS text LANGUAGE plpgsql STABLE AS $$
DECLARE raw text;host text;path text;authority text;
BEGIN
 SELECT payload->>'siteUrl' INTO raw FROM s1_config WHERE (workspace_id,project_id,id)=(w,p,c);
 IF raw IS NULL OR length(raw)>8192 OR raw !~ '^[!-~]+$' OR raw !~* '^https://[a-z0-9.-]+(:443)?(/[^?#]*)?$' THEN RETURN NULL;END IF;
 authority:=substring(raw FROM '(?i)^https://([^/]+)');host:=lower(regexp_replace(authority,':443$','') COLLATE "C");
 IF length(host)>239 OR NOT s2_public_name_shape(host) OR host~'\.(home|corp|localdomain|intranet|private)$' THEN RETURN NULL;END IF;
 path:=coalesce(substring(raw FROM '(?i)^https://[^/]+(/.*)$'),'/');
 IF length(path)>2048 OR path LIKE '%//%' OR path~'(^|/)\.{1,2}(/|$)' OR path!~'^[A-Za-z0-9_~.!$&''()*+,=:@/-]*$' THEN RETURN NULL;END IF;
 RETURN encode(sha256(convert_to('https://'||host,'UTF8')),'hex');
END $$;

CREATE FUNCTION s3n_browser_comparison_time(j jsonb,k text,nullable boolean DEFAULT false) RETURNS timestamptz LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE t timestamptz;
BEGIN
 IF j->k='null'::jsonb AND nullable THEN RETURN NULL;END IF;
 IF jsonb_typeof(j->k) IS DISTINCT FROM 'string' OR j->>k!~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]\.[0-9]{6}Z$' THEN RAISE EXCEPTION 'S3n time';END IF;
 t:=(j->>k)::timestamptz;
 IF NOT isfinite(t) OR t<'1970-01-01T00:00:00Z'::timestamptz OR t>'9999-12-31T23:59:59.999999Z'::timestamptz OR s3m_ai_referral_time(t) IS DISTINCT FROM j->>k THEN RAISE EXCEPTION 'S3n time';END IF;
 RETURN t;
END $$;
CREATE FUNCTION s3n_browser_comparison_text_measurement(m jsonb) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE n bigint;h text;state text;
BEGIN
 IF s3d_shape(m,ARRAY['state','codePointCount','sha256']) IS NOT TRUE OR jsonb_typeof(m->'state') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3n text measurement';END IF;
 state:=m->>'state';n:=s3d_count(m,'codePointCount',true);h:=s3d_sha(m,'sha256',true);
 IF state='NOT_MEASURED' AND n IS NULL AND h IS NULL THEN RETURN false;
 ELSIF state='MEASURED_EMPTY' AND n=0 AND h='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855' THEN RETURN true;
 ELSIF state='MEASURED_NONEMPTY' AND n BETWEEN 1 AND 1000000 AND h IS NOT NULL AND h<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855' THEN RETURN true;
 ELSE RAISE EXCEPTION 'S3n text measurement';END IF;
END $$;
CREATE FUNCTION s3n_browser_comparison_canonical_measurement(m jsonb) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE h text;state text;
BEGIN
 IF s3d_shape(m,ARRAY['state','hrefSha256']) IS NOT TRUE OR jsonb_typeof(m->'state') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3n canonical measurement';END IF;
 state:=m->>'state';h:=s3d_sha(m,'hrefSha256',true);
 IF state='NOT_MEASURED' AND h IS NULL THEN RETURN false;
 ELSIF state IN ('ABSENT','MULTIPLE') AND h IS NULL THEN RETURN true;
 ELSIF state='SINGLE' AND h IS NOT NULL AND h<>'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855' THEN RETURN true;
 ELSE RAISE EXCEPTION 'S3n canonical measurement';END IF;
END $$;

-- Every retained normalized field, ordinal, measurement and derived count is exact.
-- Original raw target/file preimages were discarded; this never authenticates the capture.
CREATE FUNCTION s3n_browser_comparison_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,rid uuid,origin_sha text,recorded timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE k text;g jsonb;item jsonb;state text;t timestamptz;parsed timestamptz;start_at timestamptz;end_at timestamptz;minimum timestamptz;maximum timestamptz;
DECLARE gidx int:=0;idx int;h text;seen text[]:='{}';n bigint;status_n bigint;cw bigint;sw bigint;ua text;pair_ok boolean;pair_flags boolean[];
DECLARE times timestamptz[];uas text[];comparable boolean;counts int[]:=array_fill(0,ARRAY[16]);counter_fields text[]:=ARRAY['groupsReturned','capturedProfiles','notCapturedProfiles','failedProfiles','navigationErrorProfiles','timeoutProfiles','blockedProfiles','redirectedProfiles','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible','mobileWidthMeasuredProfiles','titleMeasuredProfiles','mainTextMeasuredProfiles','h1MeasuredProfiles','canonicalMeasuredProfiles'];counter_idx int;pair_fields text[]:=ARRAY['pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible'];
DECLARE empty_sha constant text:='e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
BEGIN
 IF r IS NULL OR octet_length(r::text)>1048576 OR s3d_shape(r,ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','receiptId','sourceTrust','normalizerRevision','bindingRevision','expectedOriginSha256','bindingSha256','rawFileSha256','rawFileBytes','declarationSha256','normalizedSha256','parsedAt','confirmExistingOwnerReport','confirmPublicNonSensitiveTargetsAndNoCredentials','confirmNoLiveCollectionRequested','confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit','capturedStartAt','capturedEndAt','browserFamily','browserVersion','runSha256','releaseSha256','locale','region','contextSha256','groupsReturned','capturedProfiles','notCapturedProfiles','failedProfiles','navigationErrorProfiles','timeoutProfiles','blockedProfiles','redirectedProfiles','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible','mobileWidthMeasuredProfiles','titleMeasuredProfiles','mainTextMeasuredProfiles','h1MeasuredProfiles','canonicalMeasuredProfiles','populationCoverageKnown','authorizesMetricPass','historicalReleaseVerified','captureProvenanceVerified','groups']) IS NOT TRUE OR recorded IS NULL OR NOT isfinite(recorded) OR origin_sha IS NULL THEN RAISE EXCEPTION 'S3n receipt shape';END IF;
 FOREACH k IN ARRAY ARRAY['workspaceId','projectId','configVersionId','catalogVersionId','receiptId','sourceTrust','normalizerRevision','bindingRevision','browserFamily'] LOOP
  IF jsonb_typeof(r->k) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3n receipt scalar';END IF;
 END LOOP;
 IF ROW(r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'catalogVersionId',r->>'receiptId',r->>'sourceTrust',r->>'normalizerRevision',r->>'bindingRevision',r->>'browserFamily',r->>'expectedOriginSha256')
  IS DISTINCT FROM ROW(ws::text,p::text,cfg::text,cat,rid::text,'OWNER_UPLOADED_UNVERIFIED','browser-comparison-normalized-v1','browser-comparison-owner-v1','CHROMIUM',origin_sha) OR cat<>'2026-12-23-v1' THEN RAISE EXCEPTION 'S3n receipt identity';END IF;
 FOREACH k IN ARRAY ARRAY['expectedOriginSha256','bindingSha256','rawFileSha256','declarationSha256','normalizedSha256','runSha256'] LOOP PERFORM s3d_sha(r,k);END LOOP;
 PERFORM s3d_sha(r,'releaseSha256',true);PERFORM s3d_sha(r,'contextSha256',true);
 FOREACH k IN ARRAY ARRAY['confirmExistingOwnerReport','confirmPublicNonSensitiveTargetsAndNoCredentials','confirmNoLiveCollectionRequested','confirmDeclaredCaptureConditionsAccurateAndUnknownExplicit'] LOOP IF r->k IS DISTINCT FROM 'true'::jsonb THEN RAISE EXCEPTION 'S3n confirmation';END IF;END LOOP;
 FOREACH k IN ARRAY ARRAY['populationCoverageKnown','authorizesMetricPass','historicalReleaseVerified','captureProvenanceVerified'] LOOP IF r->k IS DISTINCT FROM 'false'::jsonb THEN RAISE EXCEPTION 'S3n trust';END IF;END LOOP;
 IF s3d_count(r,'rawFileBytes') NOT BETWEEN 1 AND 524288 OR r->>'rawFileSha256'=empty_sha THEN RAISE EXCEPTION 'S3n file length';END IF;
 parsed:=s3n_browser_comparison_time(r,'parsedAt');start_at:=s3n_browser_comparison_time(r,'capturedStartAt');end_at:=s3n_browser_comparison_time(r,'capturedEndAt');
 IF start_at>end_at OR end_at>recorded OR parsed>recorded OR end_at-start_at>interval '24 hours' THEN RAISE EXCEPTION 'S3n capture time';END IF;
 IF r->'browserVersion'<>'null'::jsonb AND (jsonb_typeof(r->'browserVersion') IS DISTINCT FROM 'string' OR length(r->>'browserVersion')>64 OR r->>'browserVersion'!~'^[0-9]+(\.[0-9]+)*$') THEN RAISE EXCEPTION 'S3n browser version';END IF;
 IF r->'locale'<>'null'::jsonb AND (jsonb_typeof(r->'locale') IS DISTINCT FROM 'string' OR r->>'locale'!~'^[a-z]{2}(-[A-Z]{2})?$') THEN RAISE EXCEPTION 'S3n locale';END IF;
 IF r->'region'<>'null'::jsonb AND (jsonb_typeof(r->'region') IS DISTINCT FROM 'string' OR (r->>'region')<>ALL(string_to_array('AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW',' '))) THEN RAISE EXCEPTION 'S3n region';END IF;
 comparable:=(r->>'browserVersion' IS NOT NULL AND r->>'releaseSha256' IS NOT NULL AND r->>'contextSha256' IS NOT NULL AND r->>'locale' IS NOT NULL AND r->>'region' IS NOT NULL);
 IF jsonb_typeof(r->'groups') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'groups') NOT BETWEEN 1 AND 50 THEN RAISE EXCEPTION 'S3n group limit';END IF;
 FOR g IN SELECT j.value FROM jsonb_array_elements(r->'groups') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
  gidx:=gidx+1;counts[1]:=gidx;
  IF s3d_shape(g,ARRAY['groupOrdinal','pageUrlSha256','mainSelectorSha256','pairDesktopMobile360Eligible','pairDesktopMobile390Eligible','pairDesktopJsToggleEligible','profiles']) IS NOT TRUE OR s3d_count(g,'groupOrdinal')<>gidx OR jsonb_typeof(g->'profiles') IS DISTINCT FROM 'array' OR jsonb_array_length(g->'profiles')<>4 THEN RAISE EXCEPTION 'S3n group shape/order';END IF;
  h:=s3d_sha(g,'pageUrlSha256');IF h=empty_sha OR h=ANY(seen) THEN RAISE EXCEPTION 'S3n duplicate target';END IF;seen:=array_append(seen,h);
  IF s3d_sha(g,'mainSelectorSha256')=empty_sha THEN RAISE EXCEPTION 'S3n selector';END IF;
  idx:=0;times:=array_fill(NULL::timestamptz,ARRAY[4]);uas:=array_fill(NULL::text,ARRAY[4]);
  FOR item IN SELECT j.value FROM jsonb_array_elements(g->'profiles') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   idx:=idx+1;
   IF s3d_shape(item,ARRAY['profileOrdinal','profile','state','capturedAt','finalMatchesTarget','httpStatus','userAgentSha256','documentClientWidthCssPx','documentScrollWidthCssPx','title','mainText','h1Count','canonical']) IS NOT TRUE OR s3d_count(item,'profileOrdinal')<>idx
    OR jsonb_typeof(item->'profile') IS DISTINCT FROM 'string' OR item->>'profile' IS DISTINCT FROM (ARRAY['DESKTOP_JS_ON','MOBILE_360_JS_ON','MOBILE_390_JS_ON','DESKTOP_JS_OFF'])[idx]
    OR jsonb_typeof(item->'state') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3n profile shape/order';END IF;
   state:=item->>'state';
   IF state NOT IN ('NOT_CAPTURED','NAVIGATION_ERROR','TIMEOUT','BLOCKED','REDIRECTED','CAPTURED') THEN RAISE EXCEPTION 'S3n profile state';END IF;
   t:=s3n_browser_comparison_time(item,'capturedAt',true);
   IF state='NOT_CAPTURED' THEN
    IF t IS NOT NULL OR item->'httpStatus' IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3n missing profile';END IF;
    counts[3]:=counts[3]+1;
   ELSE
    IF t IS NULL OR t<start_at OR t>end_at OR t>recorded THEN RAISE EXCEPTION 'S3n profile time';END IF;
    minimum:=least(minimum,t);maximum:=greatest(maximum,t);
   END IF;
   status_n:=s3d_count(item,'httpStatus',true);
   IF status_n IS NOT NULL AND status_n NOT BETWEEN 100 AND 599 THEN RAISE EXCEPTION 'S3n status';END IF;
   IF state<>'CAPTURED' THEN
    FOREACH k IN ARRAY ARRAY['finalMatchesTarget','userAgentSha256','documentClientWidthCssPx','documentScrollWidthCssPx','title','mainText','h1Count','canonical'] LOOP
     IF item->k IS DISTINCT FROM 'null'::jsonb THEN RAISE EXCEPTION 'S3n failed profile measurement';END IF;
    END LOOP;
    IF state<>'NOT_CAPTURED' THEN
     counts[4]:=counts[4]+1;
     counter_idx:=CASE state WHEN 'NAVIGATION_ERROR' THEN 5 WHEN 'TIMEOUT' THEN 6 WHEN 'BLOCKED' THEN 7 ELSE 8 END;
     counts[counter_idx]:=counts[counter_idx]+1;
    END IF;
   ELSE
    IF item->'finalMatchesTarget' IS DISTINCT FROM 'true'::jsonb OR status_n IS DISTINCT FROM 200::bigint THEN RAISE EXCEPTION 'S3n captured profile status';END IF;
    ua:=s3d_sha(item,'userAgentSha256');IF ua=empty_sha THEN RAISE EXCEPTION 'S3n UA';END IF;
    times[idx]:=t;uas[idx]:=ua;counts[2]:=counts[2]+1;
    cw:=s3d_count(item,'documentClientWidthCssPx',true);sw:=s3d_count(item,'documentScrollWidthCssPx',true);
    IF (cw IS NULL)<>(sw IS NULL) OR (cw IS NOT NULL AND (cw NOT BETWEEN 1 AND 10000000 OR sw NOT BETWEEN 1 AND 10000000 OR sw<cw)) THEN RAISE EXCEPTION 'S3n width';END IF;
    IF idx IN (2,3) AND cw IS NOT NULL THEN counts[12]:=counts[12]+1;END IF;
    IF s3n_browser_comparison_text_measurement(item->'title') THEN counts[13]:=counts[13]+1;END IF;
    IF s3n_browser_comparison_text_measurement(item->'mainText') THEN counts[14]:=counts[14]+1;END IF;
    n:=s3d_count(item,'h1Count',true);IF n IS NOT NULL THEN IF n NOT BETWEEN 0 AND 10000 THEN RAISE EXCEPTION 'S3n h1 count';END IF;counts[15]:=counts[15]+1;END IF;
    IF s3n_browser_comparison_canonical_measurement(item->'canonical') THEN counts[16]:=counts[16]+1;END IF;
   END IF;
  END LOOP;
  FOR idx IN 2..4 LOOP
   pair_ok:=coalesce(comparable AND times[1] IS NOT NULL AND times[idx] IS NOT NULL AND abs(extract(epoch FROM(times[1]-times[idx])))<=600 AND (idx<>4 OR uas[1]=uas[4]),false);
   IF s3d_bool(g,pair_fields[idx-1]) IS DISTINCT FROM pair_ok THEN RAISE EXCEPTION 'S3n derived pair eligibility';END IF;
   IF pair_ok THEN counts[7+idx]:=counts[7+idx]+1;END IF;
  END LOOP;
 END LOOP;
 IF counts[2]<1 OR minimum IS DISTINCT FROM start_at OR maximum IS DISTINCT FROM end_at OR counts[2]+counts[3]+counts[4]<>4*gidx THEN RAISE EXCEPTION 'S3n retained coverage';END IF;
 FOR counter_idx IN 1..16 LOOP
  IF s3d_count(r,counter_fields[counter_idx]) IS DISTINCT FROM counts[counter_idx]::bigint THEN RAISE EXCEPTION 'S3n derived counts';END IF;
 END LOOP;
 IF s3n_browser_comparison_binding_digest(r) IS DISTINCT FROM r->>'bindingSha256'
 OR s3n_browser_comparison_declaration_digest(r) IS DISTINCT FROM r->>'declarationSha256'
 OR s3n_browser_comparison_normalized_digest(r) IS DISTINCT FROM r->>'normalizedSha256' THEN RAISE EXCEPTION 'S3n receipt digest';END IF;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_BROWSER_COMPARISON_RECEIPT';
END $$;

CREATE FUNCTION s3n_browser_comparison_preview_proof(pr s3n_browser_comparison_preview) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE origin_sha text;
BEGIN
 origin_sha:=s3n_browser_comparison_origin_sha(pr.workspace_id,pr.project_id,pr.config_version_id);
 IF origin_sha IS NULL OR pr.catalog_version<>'2026-12-23-v1' OR NOT isfinite(pr.created_at) OR NOT isfinite(pr.expires_at) OR pr.created_at>clock_timestamp() OR pr.expires_at IS DISTINCT FROM pr.created_at+interval '15 minutes'
  OR pr.raw_file_sha256 IS DISTINCT FROM pr.receipt->>'rawFileSha256' OR pr.declaration_sha256 IS DISTINCT FROM pr.receipt->>'declarationSha256' OR pr.run_sha256 IS DISTINCT FROM pr.receipt->>'runSha256'
  OR pr.preview_hash IS DISTINCT FROM s3n_browser_comparison_preview_digest(pr) THEN RAISE EXCEPTION 'S3n preview envelope';END IF;
 PERFORM s3n_browser_comparison_validate(pr.receipt,pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.id,origin_sha,pr.created_at);
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_BROWSER_COMPARISON_RECEIPT';
END $$;
CREATE FUNCTION s3n_browser_comparison_import_proof(pr s3n_browser_comparison_preview,im s3n_browser_comparison_import) RETURNS boolean LANGUAGE plpgsql AS $$
BEGIN
 IF s3n_browser_comparison_preview_proof(pr) IS NOT TRUE OR ROW(im.workspace_id,im.project_id,im.preview_id,im.config_version_id,im.catalog_version,im.raw_file_sha256,im.declaration_sha256,im.run_sha256,im.preview_hash,im.created_by)
  IS DISTINCT FROM ROW(pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256,pr.run_sha256,pr.preview_hash,pr.created_by)
  OR im.id IS NULL OR im.id=pr.id OR im.status IS DISTINCT FROM 'COMMITTED' OR im.confirm_existing_report IS DISTINCT FROM true
  OR NOT coalesce(im.idem_key ~ '^[A-Za-z0-9._:-]{16,128}$',false) OR im.created_at IS NULL OR NOT isfinite(im.created_at) OR im.created_at<pr.created_at OR im.created_at>=pr.expires_at OR im.created_at>clock_timestamp()
  OR im.request_sha256 IS DISTINCT FROM s3n_browser_comparison_request_digest(im) THEN RAISE EXCEPTION 'S3n import envelope';END IF;
 RETURN true;
EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_BROWSER_COMPARISON_RECEIPT';
END $$;
CREATE FUNCTION s3n_browser_comparison_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid;pr s3n_browser_comparison_preview%ROWTYPE;capture_end timestamptz;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE SQLSTATE 'P0410' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_STALE';END IF;
 IF s3n_browser_comparison_origin_sha(NEW.workspace_id,NEW.project_id,NEW.config_version_id) IS NULL THEN RAISE SQLSTATE 'P0418' USING MESSAGE='BROWSER_COMPARISON_SCOPE_UNAVAILABLE';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 BEGIN capture_end:=s3n_browser_comparison_time(NEW.receipt,'capturedEndAt');
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_BROWSER_COMPARISON_RECEIPT';END;
 IF capture_end>NEW.created_at THEN RAISE SQLSTATE 'P0419' USING MESSAGE='BROWSER_COMPARISON_INVALID_TIMESTAMP';END IF;
 IF (SELECT count(*) FROM s3n_browser_comparison_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0411' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_LIMIT';END IF;
 IF (SELECT count(*) FROM s3n_browser_comparison_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE SQLSTATE 'P0412' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_RATE_LIMIT';END IF;
 pr:=NEW;NEW.preview_hash:=s3n_browser_comparison_preview_digest(pr);pr:=NEW;
 PERFORM s3n_browser_comparison_preview_proof(pr);
 RETURN NEW;
END $$;
CREATE FUNCTION s3n_browser_comparison_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3n_browser_comparison_preview%ROWTYPE;current_cfg uuid;im s3n_browser_comparison_import%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 -- Caller performs actor-scoped idempotent read under same lock before insert. The unique constraint
 -- also prevents second rows on bypass of the service; this trigger cannot return an old insert row.
 SELECT * INTO pr FROM s3n_browser_comparison_preview WHERE (workspace_id,project_id,id,created_by)=(NEW.workspace_id,NEW.project_id,NEW.preview_id,NEW.created_by);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 NEW.created_at:=clock_timestamp();
 IF pr.id IS NULL OR pr.config_version_id IS DISTINCT FROM current_cfg OR pr.expires_at<=NEW.created_at THEN RAISE SQLSTATE 'P0410' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_STALE';END IF;
 IF NEW.preview_hash IS DISTINCT FROM pr.preview_hash THEN RAISE SQLSTATE 'P0417' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_MISMATCH';END IF;
 IF EXISTS(SELECT 1 FROM s3n_browser_comparison_import WHERE (workspace_id,project_id,preview_id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id)) THEN RAISE SQLSTATE 'P0414' USING MESSAGE='BROWSER_COMPARISON_PREVIEW_ALREADY_CONFIRMED';END IF;
 IF (SELECT count(*) FROM s3n_browser_comparison_import WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 THEN RAISE SQLSTATE 'P0413' USING MESSAGE='BROWSER_COMPARISON_IMPORT_LIMIT';END IF;
 IF EXISTS(SELECT 1 FROM s3n_browser_comparison_import WHERE (workspace_id,project_id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256)) THEN RAISE SQLSTATE 'P0415' USING MESSAGE='BROWSER_COMPARISON_FILE_ALREADY_IMPORTED';END IF;
 IF EXISTS(SELECT 1 FROM s3n_browser_comparison_import WHERE (workspace_id,project_id,config_version_id,catalog_version,run_sha256)=(pr.workspace_id,pr.project_id,pr.config_version_id,pr.catalog_version,pr.run_sha256)) THEN RAISE SQLSTATE 'P0416' USING MESSAGE='BROWSER_COMPARISON_RUN_ALREADY_IMPORTED';END IF;
 im:=NEW;NEW.request_sha256:=s3n_browser_comparison_request_digest(im);im:=NEW;
 PERFORM s3n_browser_comparison_import_proof(pr,im);
 RETURN NEW;
END $$;
CREATE TRIGGER s3n_browser_comparison_preview_insert BEFORE INSERT ON s3n_browser_comparison_preview FOR EACH ROW EXECUTE FUNCTION s3n_browser_comparison_preview_guard();
CREATE TRIGGER s3n_browser_comparison_import_insert BEFORE INSERT ON s3n_browser_comparison_import FOR EACH ROW EXECUTE FUNCTION s3n_browser_comparison_import_guard();
CREATE TRIGGER s3n_browser_comparison_preview_immutable BEFORE UPDATE OR DELETE ON s3n_browser_comparison_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3n_browser_comparison_import_immutable BEFORE UPDATE OR DELETE ON s3n_browser_comparison_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3n_browser_comparison_preview_no_truncate BEFORE TRUNCATE ON s3n_browser_comparison_preview FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3n_browser_comparison_import_no_truncate BEFORE TRUNCATE ON s3n_browser_comparison_import FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();

-- New functions are invoker-only and never executable by PUBLIC. Staging grants exact inventory.
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_binding_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_declaration_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_normalized_digest(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_preview_digest(s3n_browser_comparison_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_request_digest(s3n_browser_comparison_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_origin_sha(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_time(jsonb,text,boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_text_measurement(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_canonical_measurement(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_validate(jsonb,uuid,uuid,uuid,text,uuid,text,timestamptz) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_preview_proof(s3n_browser_comparison_preview) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_import_proof(s3n_browser_comparison_preview,s3n_browser_comparison_import) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_preview_guard() FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s3n_browser_comparison_import_guard() FROM PUBLIC;
