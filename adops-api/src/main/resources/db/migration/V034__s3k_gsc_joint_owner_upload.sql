-- S3 joint query/page/day receipt: separate immutable owner-upload storage, no evaluator or transport.
-- The authorized parser is the trusted raw-input boundary; SQL independently validates all retained fields.
-- Raw URL/query/property literals are intentionally unavailable to SQL; URL_PREFIX hash/scope is parser-attested, not provider proof.
CREATE TABLE s3_gsc_joint_preview (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, id uuid NOT NULL,
 config_version_id uuid NOT NULL, catalog_version varchar(64) NOT NULL REFERENCES catalog_version(version),
 expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(), expires_at timestamptz NOT NULL,
 receipt jsonb NOT NULL, preview_hash text NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id), UNIQUE(workspace_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id),
 CHECK(expires_at=created_at+interval '15 minutes')
);
CREATE TABLE s3_gsc_joint_import (
 workspace_id uuid NOT NULL, project_id uuid NOT NULL, id uuid NOT NULL, preview_id uuid NOT NULL,
 preview_hash text NOT NULL CHECK(preview_hash ~ '^[0-9a-f]{64}$'),
 created_by text NOT NULL, created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 confirm_owner_upload boolean NOT NULL CHECK(confirm_owner_upload),
 idem_key text NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),
 request_sha256 text NOT NULL CHECK(request_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id), UNIQUE(workspace_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 UNIQUE(workspace_id,project_id,preview_id), UNIQUE(workspace_id,project_id,created_by,idem_key),
 FOREIGN KEY(workspace_id,project_id,preview_id) REFERENCES s3_gsc_joint_preview(workspace_id,project_id,id)
);
CREATE INDEX s3_gsc_joint_preview_history ON s3_gsc_joint_preview(workspace_id,project_id,created_at DESC,id);
CREATE INDEX s3_gsc_joint_import_history ON s3_gsc_joint_import(workspace_id,project_id,created_at DESC,id);
ALTER TABLE s3_gsc_joint_preview ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_gsc_joint_preview FORCE ROW LEVEL SECURITY;
ALTER TABLE s3_gsc_joint_import ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_gsc_joint_import FORCE ROW LEVEL SECURITY;
CREATE POLICY s3_gsc_joint_preview_scope ON s3_gsc_joint_preview USING(workspace_id::text=current_setting('adops.workspace_id',true)) WITH CHECK(workspace_id::text=current_setting('adops.workspace_id',true));
CREATE POLICY s3_gsc_joint_import_scope ON s3_gsc_joint_import USING(workspace_id::text=current_setting('adops.workspace_id',true)) WITH CHECK(workspace_id::text=current_setting('adops.workspace_id',true));

CREATE FUNCTION s3k_joint_country(v text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT v=ANY(string_to_array('ABW AFG AGO AIA ALA ALB AND ARE ARG ARM ASM ATA ATF ATG AUS AUT AZE BDI BEL BEN BES BFA BGD BGR BHR BHS BIH BLM BLR BLZ BMU BOL BRA BRB BRN BTN BVT BWA CAF CAN CCK CHE CHL CHN CIV CMR COD COG COK COL COM CPV CRI CUB CUW CXR CYM CYP CZE DEU DJI DMA DNK DOM DZA ECU EGY ERI ESH ESP EST ETH FIN FJI FLK FRA FRO FSM GAB GBR GEO GGY GHA GIB GIN GLP GMB GNB GNQ GRC GRD GRL GTM GUF GUM GUY HKG HMD HND HRV HTI HUN IDN IMN IND IOT IRL IRN IRQ ISL ISR ITA JAM JEY JOR JPN KAZ KEN KGZ KHM KIR KNA KOR KWT LAO LBN LBR LBY LCA LIE LKA LSO LTU LUX LVA MAC MAF MAR MCO MDA MDG MDV MEX MHL MKD MLI MLT MMR MNE MNG MNP MOZ MRT MSR MTQ MUS MWI MYS MYT NAM NCL NER NFK NGA NIC NIU NLD NOR NPL NRU NZL OMN PAK PAN PCN PER PHL PLW PNG POL PRI PRK PRT PRY PSE PYF QAT REU ROU RUS RWA SAU SDN SEN SGP SGS SHN SJM SLB SLE SLV SMR SOM SPM SRB SSD STP SUR SVK SVN SWE SWZ SXM SYC SYR TCA TCD TGO THA TJK TKL TKM TLS TON TTO TUN TUR TUV TWN TZA UGA UKR UMI URY USA UZB VAT VCT VEN VGB VIR VNM VUT WLF WSM YEM ZAF ZMB ZWE',' '))
$$;

CREATE FUNCTION s3k_joint_normalized_digest(r jsonb) RETURNS text LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE acc bytea:=''::bytea; k text; item jsonb; metric text; value_text text;
BEGIN
 FOREACH k IN ARRAY ARRAY['revision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','propertyKind','sitePropertySha256','dateStart','dateEnd','sourceTimeZone','searchType','scope','dataStateDeclared','country','device','grain','confirmOnlyDeclaredFilters','csvFormatRevision','reportedCtrConsistencyVerified','coverage','populationCoverageKnown','authorizesMetricPass','rawFileSha256','rawFileBytes','retainedRowCount'] LOOP
   acc:=acc||s3f_digest_field(r->>k);
 END LOOP;
 FOR item IN SELECT j.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   FOREACH k IN ARRAY ARRAY['ordinal','date','querySha256','urlSha256','country','device','clicks','impressions','ctr','position'] LOOP
     value_text:=item->>k;
     IF k IN ('ctr','position') AND value_text IS NOT NULL THEN value_text:=trim_scale(value_text::numeric)::text; END IF;
     acc:=acc||s3f_digest_field(value_text);
   END LOOP;
   acc:=acc||s3f_digest_field(jsonb_array_length(item->'zeroEncoded')::text);
   FOR metric IN SELECT a.value FROM jsonb_array_elements_text(item->'zeroEncoded') WITH ORDINALITY AS a(value,ord) ORDER BY a.ord LOOP
     acc:=acc||s3f_digest_field(metric);
   END LOOP;
 END LOOP;
 RETURN encode(sha256(acc),'hex');
END $$;

CREATE FUNCTION s3k_joint_validate(r jsonb,ws uuid,p uuid,cfg uuid,cat text,domain text,recorded timestamptz) RETURNS void LANGUAGE plpgsql AS $$
DECLARE item jsonb; metric text; idx int:=0; row_day date; start_day date; end_day date; today date;
 clicks_val numeric; impressions_val numeric; ctr_val numeric; z jsonb; ordered_z jsonb;
BEGIN
 IF NOT s3f_shape(r,ARRAY['revision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','propertyKind','sitePropertySha256','dateStart','dateEnd','sourceTimeZone','searchType','scope','dataStateDeclared','country','device','grain','confirmOnlyDeclaredFilters','csvFormatRevision','reportedCtrConsistencyVerified','coverage','populationCoverageKnown','authorizesMetricPass','rawFileSha256','rawFileBytes','rowCount','retainedRowCount','rows','normalizedSha256']) THEN RAISE EXCEPTION 'S3k invalid retained receipt shape'; END IF;
 FOREACH metric IN ARRAY ARRAY['revision','sourceVersion','sourceTrust','workspaceId','projectId','configVersionId','catalogVersionId','expectedDomain','propertyKind','sitePropertySha256','dateStart','dateEnd','sourceTimeZone','searchType','scope','dataStateDeclared','country','device','grain','csvFormatRevision','coverage','rawFileSha256','normalizedSha256'] LOOP
   IF jsonb_typeof(r->metric) IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S3k invalid retained text'; END IF;
 END LOOP;
 IF r->>'revision'<>'gsc-query-page-day-csv-v1' OR r->>'sourceVersion'<>'owner-upload-v1' OR r->>'sourceTrust'<>'OWNER_UPLOADED_UNVERIFIED'
  OR r->>'workspaceId'<>ws::text OR r->>'projectId'<>p::text OR r->>'configVersionId'<>cfg::text OR r->>'catalogVersionId'<>cat OR r->>'expectedDomain'<>domain
  OR r->>'propertyKind' NOT IN ('DOMAIN','URL_PREFIX') OR NOT s3f_sha(r->'sitePropertySha256') OR NOT s3f_sha(r->'rawFileSha256') OR NOT s3f_sha(r->'normalizedSha256')
  OR (r->>'propertyKind'='DOMAIN' AND r->>'sitePropertySha256'<>encode(sha256(convert_to('sc-domain:'||domain,'UTF8')),'hex'))
  OR r->>'sourceTimeZone'<>'America/Los_Angeles' OR r->>'searchType'<>'WEB' OR r->>'scope'<>'OVERALL' OR r->>'dataStateDeclared'<>'FINAL'
  OR NOT s3k_joint_country(r->>'country') OR r->>'device' NOT IN ('DESKTOP','MOBILE','TABLET') OR r->>'grain'<>'QUERY_PAGE_DAY_COUNTRY_DEVICE'
  OR r->'confirmOnlyDeclaredFilters'<>'true'::jsonb OR r->>'csvFormatRevision'<>'gsc-query-page-day-fixed-nine-v1'
  OR r->'reportedCtrConsistencyVerified'<>'false'::jsonb OR r->>'coverage'<>'OWNER_EXPORTED_TOP_ROWS_UNKNOWN'
  OR r->'populationCoverageKnown'<>'false'::jsonb OR r->'authorizesMetricPass'<>'false'::jsonb THEN RAISE EXCEPTION 'S3k invalid retained declarations'; END IF;
 IF r->>'dateStart' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' OR r->>'dateEnd' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' THEN RAISE EXCEPTION 'S3k invalid date'; END IF;
 start_day:=(r->>'dateStart')::date; end_day:=(r->>'dateEnd')::date; today:=(recorded AT TIME ZONE 'America/Los_Angeles')::date;
 IF to_char(start_day,'YYYY-MM-DD')<>r->>'dateStart' OR to_char(end_day,'YYYY-MM-DD')<>r->>'dateEnd'
  OR end_day-start_day<>55 OR end_day>=today OR start_day<(today-interval '16 months')::date THEN RAISE EXCEPTION 'S3k invalid PT window'; END IF;
 FOREACH metric IN ARRAY ARRAY['rawFileBytes','rowCount','retainedRowCount'] LOOP
   IF jsonb_typeof(r->metric) IS DISTINCT FROM 'number' OR r->>metric !~ '^(0|[1-9][0-9]{0,6})$' THEN RAISE EXCEPTION 'S3k invalid count'; END IF;
 END LOOP;
 IF (r->>'rawFileBytes')::int NOT BETWEEN 62 AND 1048576 OR (r->>'rowCount')::int NOT BETWEEN 0 AND 1000 OR r->>'rowCount'<>r->>'retainedRowCount'
  OR jsonb_typeof(r->'rows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'rows')<>(r->>'retainedRowCount')::int THEN RAISE EXCEPTION 'S3k invalid retained bounds'; END IF;
 FOR item IN SELECT j.value FROM jsonb_array_elements(r->'rows') WITH ORDINALITY AS j(value,ord) ORDER BY j.ord LOOP
   idx:=idx+1;
   IF NOT s3f_shape(item,ARRAY['ordinal','date','querySha256','urlSha256','country','device','clicks','impressions','ctr','position','zeroEncoded'])
    OR jsonb_typeof(item->'ordinal') IS DISTINCT FROM 'number' OR item->>'ordinal' IS DISTINCT FROM idx::text
    OR jsonb_typeof(item->'date') IS DISTINCT FROM 'string' OR item->>'date' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
    OR NOT s3f_sha(item->'querySha256') OR NOT s3f_sha(item->'urlSha256')
    OR jsonb_typeof(item->'country') IS DISTINCT FROM 'string' OR item->>'country' IS DISTINCT FROM r->>'country'
    OR jsonb_typeof(item->'device') IS DISTINCT FROM 'string' OR item->>'device' IS DISTINCT FROM r->>'device'
    OR jsonb_typeof(item->'zeroEncoded') IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S3k invalid retained row'; END IF;
   row_day:=(item->>'date')::date;
   IF to_char(row_day,'YYYY-MM-DD')<>item->>'date' OR row_day NOT BETWEEN start_day AND end_day THEN RAISE EXCEPTION 'S3k row outside PT window'; END IF;
   z:=item->'zeroEncoded';
   SELECT coalesce(jsonb_agg(to_jsonb(a.m) ORDER BY a.ord),'[]'::jsonb) INTO ordered_z FROM unnest(ARRAY['CLICKS','IMPRESSIONS','CTR','POSITION']) WITH ORDINALITY AS a(m,ord) WHERE z ? a.m;
   IF z IS DISTINCT FROM ordered_z THEN RAISE EXCEPTION 'S3k invalid zero markers'; END IF;
   FOREACH metric IN ARRAY ARRAY['clicks','impressions','ctr','position'] LOOP
     IF jsonb_typeof(item->metric) NOT IN ('number','null') OR (z ? upper(metric) AND jsonb_typeof(item->metric)<>'null') THEN RAISE EXCEPTION 'S3k invalid metric type/marker'; END IF;
     IF jsonb_typeof(item->metric)='number' THEN
       IF metric IN ('clicks','impressions') THEN
         IF item->>metric !~ '^[1-9][0-9]{0,15}$' OR (item->>metric)::numeric>9007199254740991 THEN RAISE EXCEPTION 'S3k invalid count metric'; END IF;
       ELSE
         IF item->>metric !~ '^(0|[1-9][0-9]{0,6})(\.[0-9]{1,8})?$' OR (item->>metric)::numeric<=0 OR
          (metric='ctr' AND (item->>metric)::numeric>1) OR (metric='position' AND (item->>metric)::numeric NOT BETWEEN 1 AND 1000000) THEN RAISE EXCEPTION 'S3k invalid decimal metric'; END IF;
       END IF;
     END IF;
   END LOOP;
   clicks_val:=CASE WHEN z ? 'CLICKS' THEN 0 ELSE (item->>'clicks')::numeric END;
   impressions_val:=CASE WHEN z ? 'IMPRESSIONS' THEN 0 ELSE (item->>'impressions')::numeric END;
   ctr_val:=(item->>'ctr')::numeric;
   IF clicks_val>impressions_val OR (ctr_val>0 AND (clicks_val=0 OR impressions_val=0)) THEN RAISE EXCEPTION 'S3k contradictory known metrics'; END IF;
 END LOOP;
 IF (SELECT count(DISTINCT (j.value->>'date',j.value->>'querySha256',j.value->>'urlSha256')) FROM jsonb_array_elements(r->'rows') AS j(value))<>idx THEN RAISE EXCEPTION 'S3k duplicate retained row'; END IF;
 IF s3k_joint_normalized_digest(r) IS DISTINCT FROM r->>'normalizedSha256' THEN RAISE EXCEPTION 'S3k normalized digest mismatch'; END IF;
END $$;

CREATE FUNCTION s3k_joint_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE current_cfg uuid; current_domain text;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT p.current_config_id,substring(c.payload->>'siteUrl' FROM '^https?://([^/:?#]+)') INTO current_cfg,current_domain
 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id)
 WHERE (p.workspace_id,p.id)=(NEW.workspace_id,NEW.project_id);
 IF NEW.config_version_id IS DISTINCT FROM current_cfg OR NEW.expected_domain IS DISTINCT FROM current_domain OR NEW.catalog_version<>'2026-12-23-v1' THEN RAISE EXCEPTION 'S3k stale configuration'; END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 IF (SELECT count(*) FROM s3_gsc_joint_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=100 OR
 (SELECT count(*) FROM s3_gsc_joint_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>NEW.created_at-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3k preview limit'; END IF;
 PERFORM s3k_joint_validate(NEW.receipt,NEW.workspace_id,NEW.project_id,NEW.config_version_id,NEW.catalog_version,NEW.expected_domain,NEW.created_at);
 IF NEW.preview_hash IS DISTINCT FROM NEW.receipt->>'normalizedSha256' THEN RAISE EXCEPTION 'S3k preview hash mismatch'; END IF;
 RETURN NEW;
END $$;

CREATE FUNCTION s3k_joint_import_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pr s3_gsc_joint_preview%ROWTYPE; current_cfg uuid;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO pr FROM s3_gsc_joint_preview WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 SELECT current_config_id INTO current_cfg FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id);
 NEW.created_at:=clock_timestamp();
 IF NOT FOUND OR pr.id IS NULL OR pr.created_by IS DISTINCT FROM NEW.created_by OR NOT NEW.confirm_owner_upload
  OR pr.preview_hash IS DISTINCT FROM NEW.preview_hash OR pr.expires_at<=NEW.created_at OR pr.config_version_id IS DISTINCT FROM current_cfg OR pr.catalog_version<>'2026-12-23-v1'
 THEN RAISE EXCEPTION 'S3k invalid or stale confirmation'; END IF;
 NEW.request_sha256:=encode(sha256(s3f_digest_field('gsc-query-page-day-confirm-v1')||s3f_digest_field(NEW.workspace_id::text)||s3f_digest_field(NEW.project_id::text)||s3f_digest_field(NEW.created_by)||s3f_digest_field(NEW.preview_id::text)||s3f_digest_field(NEW.preview_hash)||s3f_digest_field('true')),'hex');
 RETURN NEW;
END $$;
CREATE TRIGGER s3k_joint_preview_insert BEFORE INSERT ON s3_gsc_joint_preview FOR EACH ROW EXECUTE FUNCTION s3k_joint_preview_guard();
CREATE TRIGGER s3k_joint_import_insert BEFORE INSERT ON s3_gsc_joint_import FOR EACH ROW EXECUTE FUNCTION s3k_joint_import_guard();
CREATE TRIGGER s3k_joint_preview_immutable BEFORE UPDATE OR DELETE ON s3_gsc_joint_preview FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3k_joint_import_immutable BEFORE UPDATE OR DELETE ON s3_gsc_joint_import FOR EACH ROW EXECUTE FUNCTION s2_immutable();
