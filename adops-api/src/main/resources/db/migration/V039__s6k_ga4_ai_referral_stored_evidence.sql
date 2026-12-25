-- S6k V9: bounded stored GA4 session-source witnesses. No raw bytes, provider traffic,
-- new policy/group columns or mutable history. Existing V1--V8 guards retain their branches.
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_graph_policies_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_graph_policies_check CHECK(jsonb_typeof(graph_policies)='array' AND jsonb_array_length(graph_policies)<=CASE WHEN evaluator_revision IN ('stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') THEN 5 ELSE 3 END);
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_evaluator_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_evaluator_revision_check CHECK(evaluator_revision IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') AND (evaluator_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') OR graph_policies='[]'::jsonb));
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_joint_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_joint_revision_check CHECK((evaluator_revision='stored-import-evaluator-v7' OR (evaluator_revision IN ('stored-import-evaluator-v8','stored-import-evaluator-v9') AND rule_ids ?| ARRAY['N-05','F-08']))=(joint_policies IS NOT NULL));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_source_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_source_check CHECK(source IN ('CRAWLSEO','CANONRY','OPENSEO','ELMO','GSC_PAGE_CSV','GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV','CANONRY_GRAPH','GSC_QUERY_PAGE_DAY_CSV','LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV'));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_kind_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_kind_check CHECK(kind IN ('PAGE','ISSUE','SUMMARY','CRAWL','OBSERVATION','QUERY','LANDING','EDGE','QUERY_PAGE_DAY','LIGHTHOUSE_RESOURCE','LIGHTHOUSE_AUDIT','GA4_AI_REFERRAL_ROW') AND (kind<>'EDGE' OR source='CANONRY_GRAPH') AND ((kind='QUERY_PAGE_DAY')=(source='GSC_QUERY_PAGE_DAY_CSV')) AND (source<>'GSC_QUERY_PAGE_DAY_CSV' OR ordinal IS NOT NULL) AND ((kind IN ('LIGHTHOUSE_RESOURCE','LIGHTHOUSE_AUDIT'))=(source='LIGHTHOUSE_REPORT')) AND (source<>'LIGHTHOUSE_REPORT' OR ordinal IS NOT NULL) AND ((kind='GA4_AI_REFERRAL_ROW')=(source='GA4_AI_REFERRAL_CSV')) AND (source<>'GA4_AI_REFERRAL_CSV' OR ordinal IS NOT NULL));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_ordinal_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_ordinal_check CHECK(ordinal BETWEEN 1 AND CASE WHEN kind='LIGHTHOUSE_RESOURCE' THEN 1500 WHEN kind='LIGHTHOUSE_AUDIT' THEN 3 WHEN kind='GA4_AI_REFERRAL_ROW' THEN 1000 WHEN (source,kind) IN (('GSC_PAGE_CSV','PAGE'),('GSC_QUERY_CSV','QUERY'),('GA4_LANDING_CURRENT_CSV','LANDING'),('GA4_LANDING_BASELINE_CSV','LANDING'),('CANONRY_GRAPH','EDGE'),('GSC_QUERY_PAGE_DAY_CSV','QUERY_PAGE_DAY')) THEN 1000 ELSE 500 END);

CREATE FUNCTION s6k_new_rule(rule text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT rule='M-V7' $$;

-- Remove only the new rule/source before dispatch to the actual historic layers.
CREATE FUNCTION s6k_legacy_revision(rules jsonb,sources jsonb,allow_v8 boolean,allow_v7 boolean,allow_v6 boolean) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN allow_v8 AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(rules) j WHERE s6j_new_rule(j))
 THEN 'stored-import-evaluator-v8'
 ELSE s6j_legacy_revision(
   (SELECT coalesce(jsonb_agg(j),'[]'::jsonb) FROM jsonb_array_elements(rules) j WHERE NOT s6k_new_rule(j#>>'{}')),
   (SELECT coalesce(jsonb_agg(j),'[]'::jsonb) FROM jsonb_array_elements(sources) j WHERE j->>'source'<>'GA4_AI_REFERRAL_CSV'),
   allow_v7,allow_v6) END
$$;

-- Re-derive the exact historic owner-confirmed receipt. V038's original proof
-- independently checks the original immutable scope, original actor/envelope,
-- preview and request digest, all receipt semantics and both receipt digests.
CREATE FUNCTION s6k_ga4_ai_referral_source_data(w uuid,p uuid,c uuid,i uuid,at_time timestamptz,max_age int,strict_current boolean) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE imp s3_ga4_ai_referral_import%ROWTYPE;pr s3_ga4_ai_referral_preview%ROWTYPE;
DECLARE observed timestamptz;meta jsonb;r jsonb;fresh text;
BEGIN
 IF strict_current IS NULL OR at_time IS NULL OR NOT isfinite(at_time) OR max_age IS NULL OR max_age NOT BETWEEN 1 AND 90 THEN
  RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';
 END IF;
 SELECT * INTO imp FROM s3_ga4_ai_referral_import WHERE (workspace_id,project_id,id,config_version_id)=(w,p,i,c);
 IF NOT FOUND OR (strict_current AND NOT EXISTS(SELECT 1 FROM s1_project WHERE (workspace_id,id,current_config_id)=(w,p,c))) THEN
  RAISE EXCEPTION USING ERRCODE='P0002',MESSAGE='SOURCE_IMPORT_UNAVAILABLE';END IF;
 BEGIN
  SELECT * INTO pr FROM s3_ga4_ai_referral_preview WHERE
   (workspace_id,project_id,id,config_version_id,catalog_version,raw_file_sha256,declaration_sha256,preview_hash,created_by)=
   (w,p,imp.preview_id,c,imp.catalog_version,imp.raw_file_sha256,imp.declaration_sha256,imp.preview_hash,imp.created_by);
  IF NOT FOUND OR imp.catalog_version<>'2026-12-23-v1' OR NOT s3m_ai_referral_import_proof(pr,imp)
   OR imp.created_at>at_time THEN RAISE EXCEPTION 'S6k invalid retained confirmation';END IF;
  r:=pr.receipt;observed:=(r->>'currentEndExclusiveAt')::timestamptz;
  IF NOT isfinite(observed) OR observed>at_time OR (r->>'declaredExportedAt')::timestamptz>at_time OR (r->>'parsedAt')::timestamptz>at_time THEN RAISE EXCEPTION 'S6k invalid retained time';END IF;
  fresh:=CASE WHEN extract(epoch FROM (at_time-observed))>least(max_age,30)::numeric*86400 THEN 'STALE' ELSE 'FRESH' END;
  meta:=jsonb_build_object('source','GA4_AI_REFERRAL_CSV','importId',i,'configVersionId',c,
   'sourceVersion','ga4-ai-referral-csv-v1','normalizerRevision',r->'normalizerRevision','bindingRevision',r->'bindingRevision',
   'hostListRevision',r->'hostListRevision','normalizedSha256',r->'normalizedSha256','declarationSha256',r->'declarationSha256',
   'importedAt',s3m_ai_referral_time(imp.created_at),'observationAt',s3m_ai_referral_time(observed),
   'ageBasis','OWNER_DECLARED_CURRENT_PERIOD_END','freshness',fresh,'sourceTrust',r->'sourceTrust','receiptId',pr.id,
   'expectedOriginSha256',r->'expectedOriginSha256','propertyIdSha256',r->'propertyIdSha256','propertyTimezone',r->'propertyTimezone',
   'currentStartDate',r->'currentStartDate','currentEndDate',r->'currentEndDate','priorStartDate',r->'priorStartDate','priorEndDate',r->'priorEndDate',
   'declaredExportedAt',s3m_ai_referral_time((r->>'declaredExportedAt')::timestamptz),'parsedAt',s3m_ai_referral_time((r->>'parsedAt')::timestamptz),
   'sourceSelection',r->'sourceSelection','thresholding',r->'thresholding','sampling',r->'sampling','dataLossFromOtherRow',r->'dataLossFromOtherRow',
   'declaredProviderRowCount',r->'declaredProviderRowCount','rawFileSha256',r->'rawFileSha256','rawFileBytes',r->'rawFileBytes',
   'returnedRows',r->'returnedRows','knownReferralPathRows',r->'knownReferralPathRows','knownReferralNoPathRows',r->'knownReferralNoPathRows',
   'knownNonReferralRows',r->'knownNonReferralRows','unrecognizedSourceRows',r->'unrecognizedSourceRows','coverage',r->'coverage',
   'populationCoverageKnown',false,'authorizesMetricPass',false);
  RETURN jsonb_build_object('source',meta,'receipt',r,'confirmation',jsonb_build_object(
   'importId',i,'previewHash',imp.preview_hash,'confirmOwnerUpload',true,
   'previewCreatedAt',s3m_ai_referral_time(pr.created_at),'previewExpiresAt',s3m_ai_referral_time(pr.expires_at),'importedAt',s3m_ai_referral_time(imp.created_at)));
 EXCEPTION WHEN OTHERS THEN
  RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';
 END;
END $$;

CREATE FUNCTION s6k_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;refs jsonb:='[]';missing text[];reason text;total int:=0;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision<>'stored-import-evaluator-v9' OR NOT p.rule_ids ? rid OR s6k_new_rule(rid) IS DISTINCT FROM true THEN RAISE EXCEPTION 'S6k plan/rule binding';END IF;
 missing:=ARRAY['CAMPAIGN_PROVENANCE','COMPARABLE_PERIOD_TOTALS','FULL_SESSION_SCOPE_COVERAGE','KEY_EVENTS_AND_REVENUE','SUBDOMAIN_AND_QUERY_GRANULARITY','VERIFIED_PROVIDER_ATTRIBUTION'];
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GA4_AI_REFERRAL_CSV';
 IF src IS NOT NULL THEN
  data:=s6k_ga4_ai_referral_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN
  reason:='SOURCE_MISSING_OR_STALE';missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');
 ELSE
  WITH positive AS MATERIALIZED(SELECT (j->>'ordinal')::int AS ord FROM jsonb_array_elements(data#>'{receipt,rows}') j
   WHERE j->>'classification'='KNOWN_REFERRAL_PATH' AND j->>'sessionsState'='POSITIVE' AND (j->>'reportedSessions')::numeric>0),
   retained AS(SELECT ord FROM positive ORDER BY ord LIMIT 100)
  SELECT (SELECT count(*)::int FROM positive),coalesce(jsonb_agg(jsonb_build_object('source','GA4_AI_REFERRAL_CSV','importId',src->>'importId','kind','GA4_AI_REFERRAL_ROW','ordinal',ord) ORDER BY ord),'[]'::jsonb)
   INTO total,refs FROM retained;
  reason:=CASE WHEN total>0 THEN 'REPORTED_AI_HOST_REFERRAL_SESSION_ROW' ELSE 'NO_RETAINED_POSITIVE_REPORTED_REFERRAL_ROW' END;
 END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN total=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),
  'missingSources',(SELECT jsonb_agg(v ORDER BY v COLLATE "C") FROM unnest(missing) v),'matched',total,'omitted',total-jsonb_array_length(refs),'refs',refs);
END $$;

CREATE OR REPLACE FUNCTION s6j_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;src jsonb;data jsonb;audits jsonb;audit_row jsonb;refs jsonb:='[]';missing text[];reason text;audit_order int;total int;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR NOT (p.evaluator_revision='stored-import-evaluator-v8' OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) OR NOT p.rule_ids ? rid OR s6j_new_rule(rid) IS DISTINCT FROM true THEN RAISE EXCEPTION 'S6j plan/rule binding';END IF;
 missing:=CASE rid
  WHEN 'M-13' THEN ARRAY['ACTUAL_TRANSFER_BYTES','INTERACTION_COVERAGE','TEMPLATE_BUDGET']
  WHEN 'M-14' THEN ARRAY['ACTUAL_TRANSFER_BYTES','INTERACTION_COVERAGE','RENDER_BLOCKING_DIAGNOSTICS','TEMPLATE_BUDGET']
  WHEN 'M-17' THEN ARRAY['ACTUAL_DISPLAYED_IMAGE_DIMENSIONS','ACTUAL_IMAGE_FORMAT','ACTUAL_NATURAL_IMAGE_DIMENSIONS','GALLERY_VIEWPORT_REVIEW','IMAGE_QUALITY_REVIEW']
  ELSE ARRAY['EXPECTED_TEMPLATE_DEVICE_INVENTORY','INDEPENDENT_TRANSFER_VALIDATION','UNCOVERED_TEMPLATE_DEVICE_MEASUREMENTS'] END;
 SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='LIGHTHOUSE_REPORT';
 IF src IS NOT NULL THEN
  data:=s6j_lighthouse_source_data(p.workspace_id,p.project_id,p.config_version_id,(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
  IF data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
  audits:=data#>'{receipt,audits}';
 END IF;
 IF src IS NULL OR src->>'freshness'<>'FRESH' THEN
  reason:='FRESH_COMPATIBLE_LIGHTHOUSE_REQUIRED';missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');
 ELSIF rid='S-04' THEN
  IF EXISTS(SELECT 1 FROM jsonb_array_elements(audits) j WHERE j->>'state'<>'MEASURED') THEN reason:='LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE';
  ELSE
   reason:='RETAINED_LIGHTHOUSE_DIAGNOSTIC_AVAILABILITY';
   SELECT jsonb_agg(jsonb_build_object('source','LIGHTHOUSE_REPORT','importId',src->>'importId','kind','LIGHTHOUSE_AUDIT','ordinal',ord) ORDER BY ord) INTO refs FROM generate_series(1,3) ord;
  END IF;
 ELSE
  audit_order:=CASE rid WHEN 'M-13' THEN 1 WHEN 'M-14' THEN 2 ELSE 3 END;
  audit_row:=audits->(audit_order-1);
  IF audit_row->>'state'<>'MEASURED' THEN reason:='LIGHTHOUSE_DIAGNOSTIC_UNAVAILABLE';
  ELSIF jsonb_array_length(audit_row->'items')=0 THEN reason:='NO_RETAINED_LIGHTHOUSE_RESOURCE';
  ELSE
   reason:=CASE rid WHEN 'M-13' THEN 'RETAINED_UNUSED_JS_DIAGNOSTIC_CANDIDATE' WHEN 'M-14' THEN 'RETAINED_UNUSED_CSS_DIAGNOSTIC_CANDIDATE' ELSE 'RETAINED_RESPONSIVE_IMAGE_SIZE_CANDIDATE' END;
   SELECT jsonb_agg(jsonb_build_object('source','LIGHTHOUSE_REPORT','importId',src->>'importId','kind','LIGHTHOUSE_RESOURCE','ordinal',(audit_order-1)*500+(j->>'ordinal')::int) ORDER BY (j->>'ordinal')::int)
     INTO refs FROM jsonb_array_elements(audit_row->'items') j;
  END IF;
 END IF;
 total:=jsonb_array_length(refs);
 RETURN jsonb_build_object('verdict',CASE WHEN total=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(v ORDER BY v COLLATE "C") FROM unnest(missing) v),'matched',total,'omitted',0,'refs',refs);
END $$;

CREATE OR REPLACE FUNCTION s6_source_data(w uuid,p uuid,c uuid,src text,i uuid,at_time timestamptz,max_age int,verify_digest boolean) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE data jsonb;DECLARE meta jsonb;DECLARE observed timestamptz;DECLARE imported timestamptz;DECLARE sv text;DECLARE rev text;DECLARE binding text;DECLARE sha text;DECLARE cfg uuid;DECLARE domain text;DECLARE origin text;DECLARE basis text:='UNKNOWN';DECLARE fresh text;DECLARE score_at timestamptz;DECLARE issue_at timestamptz;
BEGIN
 IF src='GA4_AI_REFERRAL_CSV' THEN
  RETURN s6k_ga4_ai_referral_source_data(w,p,c,i,at_time,max_age,verify_digest);
 ELSIF src='LIGHTHOUSE_REPORT' THEN
  RETURN s6j_lighthouse_source_data(w,p,c,i,at_time,max_age,verify_digest);
 ELSIF src='GSC_QUERY_PAGE_DAY_CSV' THEN
  RETURN s6i_joint_source_data(w,p,c,i,at_time,max_age,verify_digest);
 ELSIF src='CANONRY_GRAPH' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_canonry_graph_import a JOIN s3_canonry_graph_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED' AND r.attempt=a.attempt AND r.connector_id=a.connector_id
    AND r.binding_sha256=a.binding_sha256 AND NOT r.authorizes_metric_pass
    AND r.receipt->>'workspaceId'=w::text AND r.receipt->>'projectId'=p::text AND r.receipt->>'runId'=i::text
    AND r.receipt->>'configVersionId'=c::text AND r.receipt->>'connectorId'=a.connector_id::text
    AND r.receipt->>'expectedDomain'=a.expected_domain AND r.receipt->>'providerSiteKey'=a.provider_site_key
    AND r.receipt->>'providerRunId'=a.provider_run_id AND r.receipt->>'providerProjectId'=a.provider_project_id
    AND r.receipt->>'providerProjectName'=a.provider_project_name
    AND CASE WHEN verify_digest IS DISTINCT FROM false THEN encode(sha256(convert_to(jsonb_build_object('bindingSha256',r.binding_sha256,'receipt',r.receipt,'authorizesMetricPass',false)::text,'UTF8')),'hex')=r.normalized_sha256 ELSE true END;
  IF data->>'observationBasis'='SELECTED_RUN_CREATED_AT' AND (data->>'observedAt')::timestamptz<=(data->>'fetchedAt')::timestamptz THEN observed:=(data->>'observedAt')::timestamptz;basis:='SELECTED_RUN_CREATED_AT';END IF;
 ELSIF src='CRAWLSEO' THEN
  SELECT s3_crawlseo_normalized(r),a.finished_at,a.source_version,r.normalizer_revision,a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain,r.crawl_finished_at
   INTO data,imported,sv,rev,binding,sha,cfg,domain,observed FROM s3_crawlseo_import a JOIN s3_crawlseo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  basis:='CRAWL_FINISHED';
 ELSIF src='CANONRY' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_canonry_import a JOIN s3_canonry_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  IF data#>>'{score,historicalDomainVerified}'='true' THEN score_at:=(data#>>'{score,auditedAt}')::timestamptz;END IF;
  issue_at:=(data#>>'{issueCoverage,observedAt}')::timestamptz;
  IF score_at IS NOT NULL AND (issue_at IS NULL OR score_at<=issue_at) THEN observed:=score_at;basis:='CANONRY_SCORE';
  ELSIF issue_at IS NOT NULL THEN observed:=issue_at;basis:='CANONRY_ISSUE_EVIDENCE';END IF;
 ELSIF src='OPENSEO' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_openseo_import a JOIN s3_openseo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  observed:=(data#>>'{metadata,completedAt}')::timestamptz;basis:='AUDIT_COMPLETED';
 ELSIF src='GSC_PAGE_CSV' THEN
  SELECT p0.receipt,a.created_at,'owner-upload-v1',p0.receipt->>'revision',p0.preview_hash,p0.receipt->>'normalizedSha256',p0.config_version_id,p0.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_gsc_page_import a JOIN s3_gsc_page_preview p0 ON (a.workspace_id,a.project_id,a.preview_id)=(p0.workspace_id,p0.project_id,p0.id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED' AND a.preview_hash=p0.preview_hash AND p0.receipt->>'sourceTrust'='OWNER_UPLOADED_UNVERIFIED'
   AND p0.receipt->'populationCoverageKnown'='false'::jsonb AND p0.receipt->'authorizesMetricPass'='false'::jsonb;
  IF data IS NOT NULL THEN observed:=(((data#>>'{declared,endDate}')::date+1)::timestamp AT TIME ZONE 'America/Los_Angeles');basis:='OWNER_DECLARED_REPORT_END';END IF;
 ELSIF src='GSC_QUERY_CSV' THEN
  SELECT p0.receipt,a.created_at,'owner-upload-v1',p0.receipt->>'revision',p0.preview_hash,p0.receipt->>'normalizedSha256',p0.config_version_id,p0.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_gsc_query_import a JOIN s3_gsc_query_preview p0 ON (a.workspace_id,a.project_id,a.preview_id)=(p0.workspace_id,p0.project_id,p0.id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED' AND a.preview_hash=p0.preview_hash AND p0.receipt->>'sourceTrust'='OWNER_UPLOADED_UNVERIFIED'
   AND p0.receipt->'populationCoverageKnown'='false'::jsonb AND p0.receipt->'authorizesMetricPass'='false'::jsonb
   AND CASE WHEN verify_digest IS DISTINCT FROM false THEN s3g_normalized_digest(p0.receipt,p0.expected_domain)=p0.receipt->>'normalizedSha256' ELSE true END;
  IF data IS NOT NULL THEN observed:=(((data#>>'{declared,endDate}')::date+1)::timestamp AT TIME ZONE 'America/Los_Angeles');basis:='OWNER_DECLARED_REPORT_END';END IF;
 ELSIF src IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
  SELECT p0.receipt,a.created_at,'owner-upload-v1',p0.receipt->>'revision',p0.preview_hash,p0.receipt->>'normalizedSha256',p0.config_version_id,p0.expected_origin
   INTO data,imported,sv,rev,binding,sha,cfg,origin FROM s3_ga4_landing_import a JOIN s3_ga4_landing_preview p0 ON (a.workspace_id,a.project_id,a.preview_id)=(p0.workspace_id,p0.project_id,p0.id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED' AND a.preview_hash=p0.preview_hash AND p0.receipt->>'sourceTrust'='OWNER_UPLOADED_UNVERIFIED'
   AND p0.receipt->'populationCoverageKnown'='false'::jsonb AND p0.receipt->'authorizesMetricPass'='false'::jsonb
   AND CASE WHEN verify_digest IS DISTINCT FROM false THEN s3h_normalized_digest(p0.receipt,p0.expected_origin)=p0.receipt->>'normalizedSha256' ELSE true END;
  IF origin IS DISTINCT FROM (SELECT substring(payload->>'siteUrl' FROM '^(https?://[^/?#]+)')||'/' FROM s1_config WHERE (workspace_id,project_id,id)=(w,p,c)) THEN RAISE EXCEPTION 'S6c origin mismatch';END IF;
  domain:=substring(origin FROM '^https?://([^/:?#]+)');
  IF data IS NOT NULL THEN observed:=(((data#>>'{declared,endDate}')::date+1)::timestamp AT TIME ZONE (data#>>'{declared,propertyTimezone}'));basis:='OWNER_DECLARED_REPORT_END';END IF;
 ELSIF src='ELMO' THEN
  SELECT r.receipt,a.finished_at,a.source_version,r.receipt->>'revision',a.binding_sha256,r.normalized_sha256,a.config_version_id,a.expected_domain
   INTO data,imported,sv,rev,binding,sha,cfg,domain FROM s3_elmo_import a JOIN s3_elmo_result r ON (a.workspace_id,a.project_id,a.id)=(r.workspace_id,r.project_id,r.import_id)
   WHERE (a.workspace_id,a.project_id,a.id)=(w,p,i) AND a.status='COMPLETED';
  observed:=(data#>>'{observation,observedAt}')::timestamptz;basis:='ELMO_RUN';
 ELSE RAISE EXCEPTION 'S6 unknown source';END IF;
 IF data IS NULL OR cfg IS DISTINCT FROM c OR sha IS NULL OR imported IS NULL OR imported>at_time
 OR domain IS DISTINCT FROM (SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') FROM s1_config WHERE (workspace_id,project_id,id)=(w,p,c))
 OR (sv||':'||rev) IS DISTINCT FROM (CASE src WHEN 'CRAWLSEO' THEN 'v0.4.0:crawlseo-issues-v1' WHEN 'CANONRY' THEN 'v7.200.0:canonry-readiness-v1' WHEN 'CANONRY_GRAPH' THEN 'v7.200.0:canonry-stored-graph-v1' WHEN 'OPENSEO' THEN 'v0.1.37:openseo-stored-audit-v1' WHEN 'GSC_PAGE_CSV' THEN 'owner-upload-v1:gsc-page-csv-v1' WHEN 'GSC_QUERY_CSV' THEN 'owner-upload-v1:gsc-query-csv-v1' WHEN 'GA4_LANDING_CURRENT_CSV' THEN 'owner-upload-v1:ga4-landing-csv-v1' WHEN 'GA4_LANDING_BASELINE_CSV' THEN 'owner-upload-v1:ga4-landing-csv-v1' ELSE 'v0.8.2:elmo-run-v2-relative-sha' END)
 THEN RAISE EXCEPTION 'S6 source unavailable or config mismatch';END IF;
 IF observed IS NULL OR NOT isfinite(observed) OR observed>imported THEN observed:=NULL;basis:='UNKNOWN';fresh:='UNKNOWN';
 ELSIF observed<at_time-make_interval(secs=>max_age*86400) THEN fresh:='STALE';ELSE fresh:='FRESH';END IF;
 meta:=jsonb_build_object('source',src,'importId',i,'configVersionId',cfg,'sourceVersion',sv,'normalizerRevision',rev,'bindingRevision',binding,'normalizedSha256',sha,'importedAt',to_char(imported AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),'observationAt',CASE WHEN observed IS NULL THEN NULL ELSE to_char(observed AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') END,'ageBasis',basis,'freshness',fresh);
 IF src IN ('GSC_PAGE_CSV','GSC_QUERY_CSV') THEN
  meta:=meta||jsonb_build_object('sourceTrust','OWNER_UPLOADED_UNVERIFIED','propertySha256',data#>>'{declared,sitePropertySha256}','expectedDomain',domain,'searchType',data#>>'{declared,searchType}','scope',data#>>'{declared,scope}','startDate',data#>>'{declared,startDate}','endDate',data#>>'{declared,endDate}','ownerDeclaredFinal',data#>'{declared,ownerDeclaredFinal}');
 END IF;
 IF src='GSC_QUERY_CSV' THEN
  meta:=meta||jsonb_build_object('propertyKind',data#>>'{declared,propertyKind}','country',data#>>'{declared,countryEquals}','device',data#>>'{declared,deviceEquals}','attribution','PROPERTY_LEVEL_ONLY');
 ELSIF src IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
  meta:=meta||jsonb_build_object('sourceTrust','OWNER_UPLOADED_UNVERIFIED','propertyIdSha256',data#>>'{declared,propertyIdSha256}','originSha256',data#>>'{declared,originSha256}','expectedOrigin',origin,'propertyTimezone',data#>>'{declared,propertyTimezone}','startDate',data#>>'{declared,startDate}','endDate',data#>>'{declared,endDate}','sessionSource',data#>>'{declared,sessionSource}','sessionMedium',data#>>'{declared,sessionMedium}','confirmSingleWebHostname',data#>'{declared,confirmSingleWebHostname}','confirmOnlyDeclaredFilters',data#>'{declared,confirmOnlyDeclaredFilters}','thresholding',data#>>'{declared,thresholding}','sampling',data#>>'{declared,sampling}','attribution','PROPERTY_DECLARED_SINGLE_HOST');
 END IF;
 RETURN jsonb_build_object('source',meta,'receipt',data);
END $$;

CREATE OR REPLACE FUNCTION s6_source_data(w uuid,p uuid,c uuid,src text,i uuid,at_time timestamptz,max_age int) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
BEGIN
 IF src IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV') THEN RAISE EXCEPTION USING ERRCODE='P0002',MESSAGE='SOURCE_IMPORT_UNAVAILABLE';END IF;
 IF src='GSC_QUERY_PAGE_DAY_CSV' THEN RAISE EXCEPTION 'S6 joint source requires explicit current/frozen mode';END IF;
 RETURN s6_source_data(w,p,c,src,i,at_time,max_age,true);
END $$;

CREATE OR REPLACE FUNCTION s6h_legacy_revision(p s6_stored_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE WHEN p.evaluator_revision='stored-import-evaluator-v9' THEN s6k_legacy_revision(p.rule_ids,p.sources,false,false,false)
 WHEN p.evaluator_revision='stored-import-evaluator-v8' THEN s6j_legacy_revision(p.rule_ids,p.sources,false,false)
 WHEN p.evaluator_revision='stored-import-evaluator-v7' THEN s6i_legacy_revision(p.rule_ids,p.sources,false)
 WHEN p.evaluator_revision<>'stored-import-evaluator-v6' THEN p.evaluator_revision
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(p.rule_ids) j WHERE s6e_new_rule(j)) OR EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY_GRAPH') THEN 'stored-import-evaluator-v5'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(p.rule_ids) j WHERE s6d_new_rule(j)) THEN 'stored-import-evaluator-v4'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source' IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV')) THEN 'stored-import-evaluator-v3'
 WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GSC_PAGE_CSV') THEN 'stored-import-evaluator-v2' ELSE 'stored-import-evaluator-v1' END
$$;

CREATE OR REPLACE FUNCTION s6i_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE; pol jsonb;src jsonb;source_data jsonb;rows_data jsonb;urls jsonb; item jsonb; row_a jsonb;row_b jsonb;
DECLARE witness_list jsonb:='[]';week_list jsonb;refs jsonb:='[]';ordinals int[]:='{}';pair_ordinals int[];missing text[];reason text;eligible_inventory int:=0;
DECLARE wk int;start_day date;lo date;hi date;ordinal_a int;ordinal_b int;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR NOT (p.evaluator_revision='stored-import-evaluator-v7' OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) OR NOT p.rule_ids ? rid OR s6i_new_rule(rid) IS DISTINCT FROM true THEN RAISE EXCEPTION 'S6i plan/rule binding';END IF;
 missing:=CASE rid WHEN 'N-05' THEN ARRAY['SEMANTIC_CLUSTER_MAP_VALIDATION','FULL_QUERY_PAGE_COVERAGE','INTENT_REVIEW'] ELSE ARRAY['FULL_QUERY_PAGE_COVERAGE','TOPIC_INTENT_MAP','SITE_MIGRATION_HISTORY','LANGUAGE_REVIEW'] END;
 SELECT j INTO pol FROM jsonb_array_elements(p.joint_policies) j WHERE j->>'ruleId'=rid;
 IF pol IS NULL THEN reason:='JOINT_POLICY_REQUIRED';
 ELSE
  SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GSC_QUERY_PAGE_DAY_CSV';
  IF src IS NULL OR src->>'freshness'<>'FRESH' THEN reason:='FRESH_COMPATIBLE_JOINT_REQUIRED';missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');
  ELSE
   source_data:=s6_source_data(p.workspace_id,p.project_id,p.config_version_id,'GSC_QUERY_PAGE_DAY_CSV',(src->>'importId')::uuid,p.created_at,p.max_age_days,false);
   IF source_data->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6i immutable joint snapshot mismatch';END IF;
   rows_data:=source_data#>'{receipt,rows}';start_day:=(source_data#>>'{receipt,dateStart}')::date;
   SELECT coalesce(jsonb_object_agg(j->>'urlSha256',true),'{}'::jsonb) INTO urls FROM jsonb_array_elements(rows_data) j;
   IF rid='N-05' THEN
    FOR item IN SELECT j FROM jsonb_array_elements(pol->'mappings') j LOOP
     IF NOT urls ? (item->>'expectedUrlSha256') OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(item->'allowedAlternativeUrlSha256') a(h) WHERE NOT urls ? a.h) THEN CONTINUE;END IF;
     eligible_inventory:=eligible_inventory+1;
     SELECT j INTO row_a FROM jsonb_array_elements(rows_data) j WHERE j->>'querySha256'=item->>'querySha256' AND j->>'country'=item->>'country' AND j->>'device'=item->>'device'
      AND (j->>'impressions')::numeric>0 AND j->>'urlSha256'<>item->>'expectedUrlSha256' AND NOT (item->'allowedAlternativeUrlSha256') ? (j->>'urlSha256')
      ORDER BY (j->>'date') COLLATE "C",(j->>'urlSha256') COLLATE "C",(j->>'ordinal')::int LIMIT 1;
     IF FOUND THEN
      ordinal_a:=(row_a->>'ordinal')::int;
      witness_list:=witness_list||jsonb_build_array(item||jsonb_build_object('actualUrlSha256',row_a->>'urlSha256','refs',jsonb_build_array(jsonb_build_object('kind','QUERY_PAGE_DAY','ordinal',ordinal_a))));
      ordinals:=array_append(ordinals,ordinal_a);
     END IF;
    END LOOP;
   ELSE
    FOR item IN SELECT j FROM jsonb_array_elements(pol->'pairs') j LOOP
     IF NOT urls ? (item->>'urlASha256') OR NOT urls ? (item->>'urlBSha256') THEN CONTINUE;END IF;
     eligible_inventory:=eligible_inventory+1;week_list:='[]';pair_ordinals:='{}';
     FOR wk IN 0..7 LOOP
      lo:=start_day+7*wk;hi:=lo+6;
      SELECT j INTO row_a FROM jsonb_array_elements(rows_data) j WHERE j->>'querySha256'=item->>'querySha256' AND j->>'country'=item->>'country' AND j->>'device'=item->>'device'
       AND (j->>'impressions')::numeric>0 AND j->>'urlSha256'=item->>'urlASha256' AND (j->>'date')::date BETWEEN lo AND hi
       ORDER BY (j->>'date') COLLATE "C",(j->>'ordinal')::int LIMIT 1;
      IF NOT FOUND THEN CONTINUE;END IF;
      SELECT j INTO row_b FROM jsonb_array_elements(rows_data) j WHERE j->>'querySha256'=item->>'querySha256' AND j->>'country'=item->>'country' AND j->>'device'=item->>'device'
       AND (j->>'impressions')::numeric>0 AND j->>'urlSha256'=item->>'urlBSha256' AND (j->>'date')::date BETWEEN lo AND hi
       ORDER BY (j->>'date') COLLATE "C",(j->>'ordinal')::int LIMIT 1;
      IF NOT FOUND THEN CONTINUE;END IF;
      ordinal_a:=(row_a->>'ordinal')::int;ordinal_b:=(row_b->>'ordinal')::int;
      week_list:=week_list||jsonb_build_array(jsonb_build_object('weekIndex',wk,'refs',jsonb_build_array(jsonb_build_object('kind','QUERY_PAGE_DAY','ordinal',ordinal_a),jsonb_build_object('kind','QUERY_PAGE_DAY','ordinal',ordinal_b))));
      pair_ordinals:=pair_ordinals||ARRAY[ordinal_a,ordinal_b];
      EXIT WHEN jsonb_array_length(week_list)=3;
     END LOOP;
     IF jsonb_array_length(week_list)=3 THEN witness_list:=witness_list||jsonb_build_array(item||jsonb_build_object('weeks',week_list));ordinals:=ordinals||pair_ordinals;END IF;
    END LOOP;
   END IF;
   reason:=CASE WHEN eligible_inventory=0 THEN 'JOINT_POLICY_INVENTORY_UNAVAILABLE' WHEN jsonb_array_length(witness_list)=0 THEN 'NO_RETAINED_JOINT_WITNESS'
     WHEN rid='N-05' THEN 'RETAINED_QUERY_PAGE_PLAN_MISMATCH_CANDIDATE' ELSE 'RETAINED_QUERY_MULTI_PAGE_REPEATED_VISIBILITY_CANDIDATE' END;
  END IF;
 END IF;
 SELECT coalesce(jsonb_agg(jsonb_build_object('source','GSC_QUERY_PAGE_DAY_CSV','importId',src->>'importId','kind','QUERY_PAGE_DAY','ordinal',n) ORDER BY n),'[]'::jsonb) INTO refs FROM (SELECT DISTINCT x.n FROM unnest(ordinals) x(n)) q;
 RETURN jsonb_build_object('verdict',CASE WHEN jsonb_array_length(witness_list)>0 THEN 'PARTIAL' ELSE 'NO_DATA' END,'reasonCodes',jsonb_build_array(reason),
  'missingSources',(SELECT jsonb_agg(s ORDER BY s COLLATE "C") FROM unnest(missing) m(s)),'matched',jsonb_array_length(refs),'refs',refs,'jointWitnessGroups',witness_list);
END $$;

CREATE OR REPLACE FUNCTION s6h_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;DECLARE pol jsonb;DECLARE src jsonb;DECLARE source_snapshot jsonb;DECLARE data jsonb;
DECLARE urls jsonb;DECLARE nodes jsonb;DECLARE links jsonb;DECLARE adjacency jsonb;
DECLARE item jsonb;DECLARE link jsonb;DECLARE forward_link jsonb;DECLARE reverse_link jsonb;DECLARE target int;DECLARE hub_page int;DECLARE child_page int;DECLARE root_page int;
DECLARE witness_list jsonb:='[]';DECLARE chain jsonb;DECLARE refs jsonb:='[]';DECLARE reason text;DECLARE missing text[];DECLARE no_data text;
DECLARE visited boolean[];DECLARE previous_page int[];DECLARE previous_edge int[];DECLARE distances int[];
DECLARE queue int[];DECLARE head int;DECLARE here int;DECLARE next_page int;DECLARE examined int;DECLARE found_target boolean;
DECLARE cursor_page int;DECLARE total int;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR NOT (p.evaluator_revision='stored-import-evaluator-v6' OR (p.evaluator_revision='stored-import-evaluator-v7' AND s6i_legacy_revision(p.rule_ids,p.sources,true)='stored-import-evaluator-v6') OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,false,true)='stored-import-evaluator-v6') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,false,true)='stored-import-evaluator-v6')) OR NOT p.rule_ids ? rid OR s6h_new_rule(rid) IS DISTINCT FROM true THEN RAISE EXCEPTION 'S6h plan/rule binding';END IF;
 missing:=CASE rid WHEN 'N-17' THEN ARRAY['COMPETITOR_NAVIGATION','TASK_MAPPING','NAVIGATION_LABELS_EDITOR_REVIEW'] ELSE ARRAY['TOPIC_MAP','CMS_FACT_FRESHNESS','EDITOR_REVIEW'] END;
 SELECT j INTO pol FROM jsonb_array_elements(p.graph_policies) j WHERE j->>'ruleId'=rid;
 IF pol IS NULL THEN no_data:='GRAPH_POLICY_REQUIRED';
 ELSE
  SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY_GRAPH' AND j->>'freshness'='FRESH' AND j->>'ageBasis'='SELECTED_RUN_CREATED_AT';
  IF src IS NULL THEN no_data:='FRESH_COMPATIBLE_GRAPH_REQUIRED';
  ELSE
   source_snapshot:=s6_source_data(p.workspace_id,p.project_id,p.config_version_id,'CANONRY_GRAPH',(src->>'importId')::uuid,p.created_at,p.max_age_days,true);
   data:=source_snapshot->'receipt';
   IF source_snapshot->'source' IS DISTINCT FROM src OR data IS NULL OR data->>'runStatus' NOT IN ('COMPLETED','PARTIAL')
   -- S3i stores microsecond-normalized Instant strings. Compare exact epoch nanoseconds, not PG rounding,
   -- against the existing frozen snapshot clock as the Java decoder does.
   OR s6_geo_epoch_ns(data->>'observedAt') IS DISTINCT FROM extract(epoch FROM (src->>'observationAt')::timestamptz)*1000000000
   OR s6_geo_epoch_ns(data->>'observedAt')>s6_geo_epoch_ns(data->>'fetchedAt')
   OR s6_geo_epoch_ns(data->>'fetchedAt')>extract(epoch FROM (src->>'importedAt')::timestamptz)*1000000000
   OR s6_geo_epoch_ns(data->>'fetchedAt')>extract(epoch FROM p.created_at)*1000000000
   OR NOT EXISTS(SELECT 1 FROM s3_canonry_graph_import a JOIN s3_canonry_graph_result v ON (a.workspace_id,a.project_id,a.id)=(v.workspace_id,v.project_id,v.import_id)
     JOIN s3_canonry_graph_event e ON (e.workspace_id,e.project_id,e.import_id,e.event,e.attempt)=(a.workspace_id,a.project_id,a.id,'COMPLETED',1)
     WHERE (a.workspace_id,a.project_id,a.id,a.config_version_id)=(p.workspace_id,p.project_id,(src->>'importId')::uuid,p.config_version_id)
      AND a.status='COMPLETED' AND a.attempt=1 AND v.attempt=1 AND a.source_version='v7.200.0' AND v.receipt->>'revision'='canonry-stored-graph-v1'
      AND a.request_sha256=s3_canonry_graph_request_digest(a) AND a.binding_sha256=src->>'bindingRevision' AND v.binding_sha256=a.binding_sha256 AND v.normalized_sha256=src->>'normalizedSha256'
      AND v.connector_id=a.connector_id AND NOT v.authorizes_metric_pass AND v.recorded_at<=a.finished_at AND a.finished_at<=p.created_at)
   THEN no_data:='FRESH_COMPATIBLE_GRAPH_REQUIRED';END IF;
  END IF;
 END IF;
 IF no_data IS NULL THEN
  -- Same S6e positive edge qualification; only exact unique retained URL + node match.
  WITH unique_urls AS (SELECT row->>'urlSha256' AS h,min(ord)::int AS ordinal FROM jsonb_array_elements(data->'pages') WITH ORDINALITY t(row,ord) GROUP BY row->>'urlSha256' HAVING count(*)=1)
  SELECT coalesce(jsonb_object_agg(h,ordinal),'{}'::jsonb) INTO urls FROM unique_urls;
  SELECT coalesce(jsonb_object_agg(row->>'nodeKeySha256',ord),'{}'::jsonb) INTO nodes FROM jsonb_array_elements(data->'pages') WITH ORDINALITY t(row,ord)
   WHERE urls ? (row->>'urlSha256');
  SELECT coalesce(jsonb_agg(jsonb_build_object('a',nodes->(row->>'sourceNodeKeySha256'),'b',nodes->(row->>'targetNodeKeySha256'),'e',ord) ORDER BY ord),'[]'::jsonb) INTO links
   FROM jsonb_array_elements(data->'edges') WITH ORDINALITY t(row,ord)
   WHERE row->>'relation'='ANCHOR' AND row->'internal'='true'::jsonb AND row->'followable'='true'::jsonb
    AND (row->>'followableOccurrences')::bigint>0 AND (row->>'occurrences')::bigint>=(row->>'followableOccurrences')::bigint
    AND row->>'sourceNodeKeySha256'<>row->>'targetNodeKeySha256'
    AND nodes ? (row->>'sourceNodeKeySha256') AND nodes ? (row->>'targetNodeKeySha256')
    AND (urls->>(row->>'sourceUrlSha256'))::int=(nodes->>(row->>'sourceNodeKeySha256'))::int
    AND (urls->>(row->>'targetUrlSha256'))::int=(nodes->>(row->>'targetNodeKeySha256'))::int;
  SELECT coalesce(jsonb_object_agg(a,arr),'{}'::jsonb) INTO adjacency FROM (SELECT j->>'a' AS a,jsonb_agg(j ORDER BY (j->>'e')::int) AS arr FROM jsonb_array_elements(links) j GROUP BY j->>'a') t;
  IF rid='N-17' THEN
   root_page:=(urls->>(data#>>'{crawl,rootUrlSha256}'))::int;
   IF root_page IS NOT NULL AND data->'pages'->(root_page-1)->>'nodeKeySha256' IS DISTINCT FROM data#>>'{crawl,rootNodeSha256}' THEN root_page:=NULL;END IF;
   FOR item IN SELECT j FROM jsonb_array_elements(pol->'ownTargetUrlSha256') j LOOP
    target:=(urls->>(item#>>'{}'))::int;IF target IS NULL OR root_page IS NULL OR root_page=target THEN CONTINUE;END IF;
    visited:=array_fill(false,ARRAY[500]);previous_page:=array_fill(NULL::int,ARRAY[500]);previous_edge:=array_fill(NULL::int,ARRAY[500]);distances:=array_fill(0,ARRAY[500]);
    queue:=ARRAY[root_page];visited[root_page]:=true;head:=1;examined:=0;found_target:=false;
    <<own_bfs>> WHILE head<=cardinality(queue) LOOP
     here:=queue[head];head:=head+1;
     IF distances[here]>=8 THEN CONTINUE;END IF;
     FOR link IN SELECT j FROM jsonb_array_elements(coalesce(adjacency->(here::text),'[]')) j LOOP
      examined:=examined+1;IF examined>1000 THEN EXIT own_bfs;END IF;
      next_page:=(link->>'b')::int;IF visited[next_page] THEN CONTINUE;END IF;
      IF cardinality(queue)>=500 THEN EXIT own_bfs;END IF;
      visited[next_page]:=true;previous_page[next_page]:=here;previous_edge[next_page]:=(link->>'e')::int;distances[next_page]:=distances[here]+1;
      IF next_page=target THEN found_target:=true;EXIT own_bfs;END IF;
      queue:=array_append(queue,next_page);
     END LOOP;
    END LOOP own_bfs;
    IF found_target THEN
     chain:=jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',target));cursor_page:=target;
     WHILE cursor_page<>root_page LOOP
      chain:=jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',previous_page[cursor_page]),jsonb_build_object('kind','EDGE','ordinal',previous_edge[cursor_page]))||chain;
      cursor_page:=previous_page[cursor_page];
     END LOOP;
     witness_list:=witness_list||jsonb_build_array(jsonb_build_object('targetUrlSha256',item#>>'{}','refs',chain));
    END IF;
   END LOOP;
   reason:='RETAINED_OWN_NAVIGATION_PATH';
  ELSE
   FOR item IN SELECT j FROM jsonb_array_elements(pol->'pairs') j LOOP
    hub_page:=(urls->>(item->>'hubUrlSha256'))::int;child_page:=(urls->>(item->>'childUrlSha256'))::int;
    IF hub_page IS NULL OR child_page IS NULL OR hub_page=child_page THEN CONTINUE;END IF;
    SELECT j INTO forward_link FROM jsonb_array_elements(coalesce(adjacency->(hub_page::text),'[]')) j WHERE (j->>'b')::int=child_page ORDER BY (j->>'e')::int LIMIT 1;
    IF NOT FOUND THEN CONTINUE;END IF;
    SELECT j INTO reverse_link FROM jsonb_array_elements(coalesce(adjacency->(child_page::text),'[]')) j WHERE (j->>'b')::int=hub_page ORDER BY (j->>'e')::int LIMIT 1;
    IF NOT FOUND THEN CONTINUE;END IF;
    chain:=jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',hub_page),jsonb_build_object('kind','EDGE','ordinal',forward_link->'e'),jsonb_build_object('kind','PAGE','ordinal',child_page),jsonb_build_object('kind','EDGE','ordinal',reverse_link->'e'));
    witness_list:=witness_list||jsonb_build_array(jsonb_build_object('hubUrlSha256',item->>'hubUrlSha256','childUrlSha256',item->>'childUrlSha256','refs',chain));
   END LOOP;
   reason:='RETAINED_RECIPROCAL_ANCHOR_PAIR';
  END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('source','CANONRY_GRAPH','importId',src->>'importId','kind',kind,'ordinal',ordinal) ORDER BY kind COLLATE "C",ordinal),'[]'::jsonb)
   INTO refs FROM (SELECT DISTINCT r->>'kind' AS kind,(r->>'ordinal')::int AS ordinal FROM jsonb_array_elements(witness_list) g CROSS JOIN LATERAL jsonb_array_elements(g->'refs') r) distinct_refs;
  IF jsonb_array_length(refs)=0 THEN no_data:='NO_RETAINED_GRAPH_WITNESS';END IF;
 END IF;
 IF no_data IS NOT NULL THEN reason:=no_data;IF no_data='FRESH_COMPATIBLE_GRAPH_REQUIRED' THEN missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');END IF;END IF;
 total:=jsonb_array_length(refs);IF total>(CASE WHEN rid='N-17' THEN 85 ELSE 80 END) THEN RAISE EXCEPTION 'S6h whole witness cap';END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN total=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',jsonb_build_array(reason),'missingSources',(SELECT jsonb_agg(v ORDER BY v COLLATE "C") FROM unnest(missing) v),'matched',total,'omitted',0,'refs',refs,'witnessGroups',witness_list);
END $$;

CREATE OR REPLACE FUNCTION s6_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE item jsonb;DECLARE snapshots jsonb:='[]';DECLARE rule text;DECLARE n int;DECLARE v7 boolean;DECLARE old_revision text;DECLARE joint_source jsonb;DECLARE old_count int;DECLARE v8 boolean;DECLARE effective_revision text;DECLARE policy_rules jsonb;DECLARE legacy_count int;DECLARE v9 boolean;DECLARE old_source_count int;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.catalog_version<>'2026-12-23-v1' OR NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale config';END IF;
 IF (SELECT count(*) FROM s6_stored_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S6 plan capacity';END IF;
 IF jsonb_typeof(NEW.rule_ids)<>'array' OR jsonb_array_length(NEW.rule_ids) NOT BETWEEN 1 AND 184 OR jsonb_typeof(NEW.sources)<>'array' OR jsonb_array_length(NEW.sources) NOT BETWEEN 1 AND 12 OR jsonb_typeof(NEW.important_url_sha256)<>'array' OR jsonb_array_length(NEW.important_url_sha256)>100 THEN RAISE EXCEPTION 'S6 invalid plan shape'; END IF;
 v9:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6k_new_rule(j));
 SELECT count(*)::int INTO old_source_count FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'<>'GA4_AI_REFERRAL_CSV';
 IF (NOT v9 AND (jsonb_array_length(NEW.sources)>11 OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='GA4_AI_REFERRAL_CSV'))) OR old_source_count>11 THEN RAISE EXCEPTION 'S6k GA4 session-source requires selected new rule';END IF;
 IF v9 AND (SELECT count(DISTINCT (j->>'importId')::uuid) FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources) THEN RAISE EXCEPTION 'S6k duplicate selected import';END IF;
 v8:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6j_new_rule(j));
 v7:=EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6i_new_rule(j));
 IF NOT v8 AND (old_source_count>10 OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='LIGHTHOUSE_REPORT')) THEN RAISE EXCEPTION 'S6j Lighthouse source requires selected new rule';END IF;
 SELECT count(*)::int INTO legacy_count FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source' NOT IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV');
 IF NOT v7 AND (NEW.joint_policies IS NOT NULL OR legacy_count>9 OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source'='GSC_QUERY_PAGE_DAY_CSV')) THEN RAISE EXCEPTION 'S6i joint source/policy requires selected new rule';END IF;
 IF v7 AND legacy_count>10 THEN RAISE EXCEPTION 'S6i too many sources';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.rule_ids))<>jsonb_array_length(NEW.rule_ids) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.rule_ids) j WHERE jsonb_typeof(j)<>'string' OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=NEW.catalog_version AND rule_id=j#>>'{}')) THEN RAISE EXCEPTION 'S6 invalid catalog rules';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.important_url_sha256))<>jsonb_array_length(NEW.important_url_sha256) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.important_url_sha256) j WHERE jsonb_typeof(j)<>'string' OR j#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S6 invalid important URL hash';END IF;
 IF (SELECT count(DISTINCT j->>'source') FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources) THEN RAISE EXCEPTION 'S6 duplicate source';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) a JOIN jsonb_array_elements(NEW.sources) b ON (a->>'importId')::uuid=(b->>'importId')::uuid WHERE a->>'source'='GA4_LANDING_CURRENT_CSV' AND b->>'source'='GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c distinct GA4 imports required';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 FOR item IN SELECT j FROM jsonb_array_elements(NEW.sources) j ORDER BY j->>'source' LOOP
  IF jsonb_typeof(item)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(item))<>2 OR NOT item ?& ARRAY['source','importId'] OR jsonb_typeof(item->'source')<>'string' OR jsonb_typeof(item->'importId')<>'string' THEN RAISE EXCEPTION 'S6 invalid source selection';END IF;
  IF item->>'source' IN ('LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV') THEN
   snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source');
  ELSIF item->>'source'='GSC_QUERY_PAGE_DAY_CSV' THEN
   joint_source:=s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days,true)->'source';
   snapshots:=snapshots||jsonb_build_array(joint_source);
  ELSE
   snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days)->'source');
  END IF;
 END LOOP;
 NEW.sources:=snapshots;
 effective_revision:=CASE WHEN v9 THEN s6k_legacy_revision(NEW.rule_ids,NEW.sources,false,true,true) WHEN v8 THEN s6j_legacy_revision(NEW.rule_ids,NEW.sources,true,true) WHEN v7 THEN 'stored-import-evaluator-v7' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6h_new_rule(j)) THEN 'stored-import-evaluator-v6' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6e_new_rule(j)) OR EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source'='CANONRY_GRAPH') THEN 'stored-import-evaluator-v5' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6d_new_rule(j)) THEN 'stored-import-evaluator-v4' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source' IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV')) THEN 'stored-import-evaluator-v3' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source'='GSC_PAGE_CSV') THEN 'stored-import-evaluator-v2' ELSE 'stored-import-evaluator-v1' END;
 NEW.evaluator_revision:=CASE WHEN v9 THEN 'stored-import-evaluator-v9' WHEN v8 THEN 'stored-import-evaluator-v8' ELSE effective_revision END;
 SELECT jsonb_agg(j ORDER BY j#>>'{}') INTO NEW.rule_ids FROM jsonb_array_elements(NEW.rule_ids) j;
 SELECT coalesce(jsonb_agg(j),'[]'::jsonb) INTO policy_rules FROM jsonb_array_elements(NEW.rule_ids) j WHERE NOT ((v8 AND s6j_new_rule(j#>>'{}')) OR (v9 AND s6k_new_rule(j#>>'{}')));
 SELECT coalesce(jsonb_agg(j ORDER BY j#>>'{}'),'[]') INTO NEW.important_url_sha256 FROM jsonb_array_elements(NEW.important_url_sha256) j;
 IF v7 THEN
  old_revision:=CASE WHEN v9 THEN s6k_legacy_revision(NEW.rule_ids,NEW.sources,false,false,true) WHEN v8 THEN s6j_legacy_revision(NEW.rule_ids,NEW.sources,false,true) ELSE s6i_legacy_revision(NEW.rule_ids,NEW.sources,true) END;
  SELECT count(*)::int INTO old_count FROM jsonb_array_elements(NEW.sources) j WHERE j->>'source' NOT IN ('GSC_QUERY_PAGE_DAY_CSV','LIGHTHOUSE_REPORT','GA4_AI_REFERRAL_CSV');
  IF old_revision='stored-import-evaluator-v6' THEN NEW.graph_policies:=s6h_policies(NEW.graph_policies,policy_rules);
  ELSIF old_revision='stored-import-evaluator-v5' THEN NEW.graph_policies:=s6e_policies(NEW.graph_policies,policy_rules);
  ELSIF NEW.graph_policies<>'[]'::jsonb OR old_count>8 THEN RAISE EXCEPTION 'S6e graph-only policy revision required';END IF;
  IF old_count>9 THEN RAISE EXCEPTION 'S6i too many legacy sources';END IF;
  NEW.joint_policies:=s6i_policies(coalesce(NEW.joint_policies,'[]'::jsonb),policy_rules,joint_source);
 ELSIF effective_revision='stored-import-evaluator-v6' THEN NEW.graph_policies:=s6h_policies(NEW.graph_policies,policy_rules);
 ELSIF effective_revision='stored-import-evaluator-v5' THEN NEW.graph_policies:=s6e_policies(NEW.graph_policies,policy_rules);
 ELSIF NEW.graph_policies<>'[]'::jsonb OR legacy_count>8 THEN RAISE EXCEPTION 'S6e graph-only policy revision required';END IF;
 NEW.plan_hash:=encode(sha256(convert_to((jsonb_build_object('mode','STORED_IMPORT_ONLY','evaluatorRevision',NEW.evaluator_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'planId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'catalogVersionId',NEW.catalog_version,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'ruleIds',NEW.rule_ids,'sources',NEW.sources,'maxAgeDays',NEW.max_age_days,'importantUrlSha256',NEW.important_url_sha256)||CASE WHEN (NOT (v8 OR v9) OR jsonb_array_length(policy_rules)>0) AND (effective_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6') OR (v7 AND old_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6'))) THEN jsonb_build_object('graphPolicies',NEW.graph_policies) ELSE '{}'::jsonb END||CASE WHEN v7 THEN jsonb_build_object('jointPolicies',NEW.joint_policies) ELSE '{}'::jsonb END)::text,'UTF8')),'hex');
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE src jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR p.evaluator_revision NOT IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') OR NEW.created_by<>p.created_by OR NEW.plan_hash<>p.plan_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale/unapproved plan';END IF;
 IF p.evaluator_revision IN ('stored-import-evaluator-v5','stored-import-evaluator-v6','stored-import-evaluator-v7','stored-import-evaluator-v8','stored-import-evaluator-v9') THEN
  FOR src IN SELECT j FROM jsonb_array_elements(p.sources) j LOOP
   IF src->>'source'='GA4_AI_REFERRAL_CSV' THEN
    IF p.evaluator_revision<>'stored-import-evaluator-v9' OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_SOURCE';END IF;
   ELSIF src->>'source'='LIGHTHOUSE_REPORT' THEN
    IF NOT (p.evaluator_revision='stored-import-evaluator-v8' OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6j immutable Lighthouse source mismatch';END IF;
   ELSIF src->>'source'='GSC_QUERY_PAGE_DAY_CSV' THEN
    IF NOT (p.evaluator_revision='stored-import-evaluator-v7' OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) OR s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days,true)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6i immutable joint source mismatch';END IF;
   ELSIF s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6e immutable source mismatch';END IF;
  END LOOP;
 END IF;
 NEW.created_at:=clock_timestamp();NEW.finished_at:=NEW.created_at;NEW.creation_txid:=pg_current_xact_id();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('planId',p.id,'planHash',p.plan_hash)::text,'UTF8')),'hex');RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE s jsonb;DECLARE payload jsonb;DECLARE arr jsonb;DECLARE joint_row jsonb;DECLARE audit_row jsonb;DECLARE audit_order int;DECLARE original_ordinal int;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT j INTO s FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=NEW.source AND (j->>'importId')::uuid=NEW.import_id;
 IF NOT FOUND OR NEW.normalized_sha256<>s->>'normalizedSha256' THEN RAISE EXCEPTION 'S6 unbound evidence';END IF;
 IF NEW.source='GA4_AI_REFERRAL_CSV' THEN
  IF p.evaluator_revision<>'stored-import-evaluator-v9' OR NOT p.rule_ids ? 'M-V7' OR s->>'freshness'<>'FRESH' OR NEW.kind<>'GA4_AI_REFERRAL_ROW' OR NEW.ordinal IS NULL OR NEW.ordinal NOT BETWEEN 1 AND 1000 THEN RAISE EXCEPTION 'S6k invalid GA4 session-source evidence';END IF;
  -- Same-transaction run guard independently revalidated whole immutable receipt and envelope.
  SELECT pr.receipt INTO payload
   FROM s3_ga4_ai_referral_import imp JOIN s3_ga4_ai_referral_preview pr ON
    (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.catalog_version,pr.raw_file_sha256,pr.declaration_sha256,pr.preview_hash,pr.created_by)=
    (imp.workspace_id,imp.project_id,imp.preview_id,imp.config_version_id,imp.catalog_version,imp.raw_file_sha256,imp.declaration_sha256,imp.preview_hash,imp.created_by)
   WHERE (imp.workspace_id,imp.project_id,imp.id,imp.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND imp.status='COMMITTED' AND pr.receipt->>'normalizedSha256'=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'ordinal'] IS DISTINCT FROM NEW.ordinal::text
   OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'classification'] IS DISTINCT FROM 'KNOWN_REFERRAL_PATH'
   OR payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'sessionsState'] IS DISTINCT FROM 'POSITIVE'
   OR coalesce((payload#>>ARRAY['rows',(NEW.ordinal-1)::text,'reportedSessions'])::numeric,0)<=0
   OR (SELECT count(*) FROM jsonb_array_elements(payload->'rows') j WHERE j->>'classification'='KNOWN_REFERRAL_PATH' AND j->>'sessionsState'='POSITIVE' AND (j->>'ordinal')::int<=NEW.ordinal)>100
  THEN RAISE EXCEPTION 'S6k invalid retained GA4 session-source ordinal';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='LIGHTHOUSE_REPORT' THEN
  IF NOT (p.evaluator_revision='stored-import-evaluator-v8' OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) OR s->>'freshness'<>'FRESH' OR NEW.ordinal IS NULL THEN RAISE EXCEPTION 'S6j invalid Lighthouse evidence';END IF;
  -- Same-transaction run guard has revalidated the complete receipt and digest.
  SELECT pr.receipt INTO payload
   FROM s3_lighthouse_report_import imp JOIN s3_lighthouse_report_preview pr ON (pr.workspace_id,pr.project_id,pr.id,pr.config_version_id,pr.raw_file_sha256)=(imp.workspace_id,imp.project_id,imp.preview_id,imp.config_version_id,imp.raw_file_sha256)
   WHERE (imp.workspace_id,imp.project_id,imp.id,imp.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND pr.confirm_existing_owner_report AND imp.created_by=pr.created_by
    AND imp.preview_hash=pr.preview_hash AND imp.preview_hash=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND THEN RAISE EXCEPTION 'S6j invalid Lighthouse evidence snapshot';END IF;
  IF NEW.kind='LIGHTHOUSE_RESOURCE' AND NEW.ordinal BETWEEN 1 AND 1500 THEN
   audit_order:=(NEW.ordinal-1)/500+1;original_ordinal:=(NEW.ordinal-1)%500+1;
   audit_row:=payload->'audits'->(audit_order-1);
   IF audit_row->>'state' IS DISTINCT FROM 'MEASURED' OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(audit_row->'items') j WHERE (j->>'ordinal')::int=original_ordinal AND (j->>'wastedBytes')::numeric>0) THEN RAISE EXCEPTION 'S6j invalid Lighthouse resource ordinal';END IF;
  ELSIF NEW.kind='LIGHTHOUSE_AUDIT' AND NEW.ordinal BETWEEN 1 AND 3 THEN
   IF payload->'audits'->(NEW.ordinal-1)->>'state' IS DISTINCT FROM 'MEASURED' THEN RAISE EXCEPTION 'S6j invalid Lighthouse audit ordinal';END IF;
  ELSE RAISE EXCEPTION 'S6j invalid Lighthouse evidence kind';END IF;
  RETURN NEW;
 END IF;
 IF NEW.source='GSC_QUERY_PAGE_DAY_CSV' THEN
  IF NOT (p.evaluator_revision='stored-import-evaluator-v7' OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) OR s->>'freshness'<>'FRESH' OR NEW.kind<>'QUERY_PAGE_DAY' OR NEW.ordinal IS NULL THEN RAISE EXCEPTION 'S6i invalid joint evidence';END IF;
  -- The run insertion in this same transaction independently verified the whole receipt/digest.
  -- Re-read only the exact immutable selected row here; result guard re-derives entire groups independently.
  SELECT pr.receipt->'rows'->(NEW.ordinal-1) INTO joint_row
   FROM s3_gsc_joint_import imp JOIN s3_gsc_joint_preview pr ON (pr.workspace_id,pr.project_id,pr.id)=(imp.workspace_id,imp.project_id,imp.preview_id)
   WHERE (imp.workspace_id,imp.project_id,imp.id,pr.config_version_id)=(NEW.workspace_id,NEW.project_id,NEW.import_id,p.config_version_id)
    AND imp.confirm_owner_upload AND imp.preview_hash=pr.preview_hash AND imp.preview_hash=NEW.normalized_sha256 AND imp.created_at<=p.created_at;
  IF NOT FOUND OR NEW.ordinal<1 OR (joint_row->>'ordinal')::int IS DISTINCT FROM NEW.ordinal OR coalesce((joint_row->>'impressions')::numeric,0)<=0
  THEN RAISE EXCEPTION 'S6i invalid joint evidence ordinal or snapshot';END IF;
  RETURN NEW;
 END IF;
 payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,NEW.source,NEW.import_id,p.created_at,p.max_age_days,false)->'receipt';
 IF NEW.source='CANONRY_GRAPH' THEN
  IF s6h_legacy_revision(p)<>'stored-import-evaluator-v5' OR s->>'freshness'<>'FRESH' OR NEW.kind NOT IN ('PAGE','EDGE') THEN RAISE EXCEPTION 'S6e invalid graph evidence';END IF;
  arr:=CASE NEW.kind WHEN 'PAGE' THEN payload->'pages' ELSE payload->'edges' END;
 ELSIF NEW.source='GSC_PAGE_CSV' THEN
  IF s6h_legacy_revision(p) NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6b manual evidence requires v2';END IF;
  IF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
  ELSIF NEW.kind='PAGE' THEN arr:=payload->'rows';
  ELSE RAISE EXCEPTION 'S6b invalid manual evidence kind';END IF;
 ELSIF NEW.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
  IF s6h_legacy_revision(p) NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6c manual evidence requires v3';END IF;
  IF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
  ELSIF (NEW.source='GSC_QUERY_CSV' AND NEW.kind='QUERY') OR (NEW.source IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') AND NEW.kind='LANDING') THEN arr:=payload->'rows';
  ELSE RAISE EXCEPTION 'S6c invalid manual evidence kind';END IF;
 ELSIF NEW.kind='PAGE' THEN arr:=payload->'pages';ELSIF NEW.kind='ISSUE' THEN arr:=payload->'issues';ELSIF NEW.kind='SUMMARY' AND NEW.source='OPENSEO' THEN arr:=payload->'summary';
 ELSIF NEW.kind='CRAWL' AND NEW.source IN ('CRAWLSEO','CANONRY','OPENSEO') AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='OBSERVATION' AND NEW.source='ELMO' AND jsonb_typeof(payload->'observation')='object' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSIF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
 ELSE RAISE EXCEPTION 'S6 unsupported evidence kind';END IF;
 IF NEW.ordinal IS NULL OR jsonb_typeof(arr) IS DISTINCT FROM 'array' OR NEW.ordinal>jsonb_array_length(arr) THEN RAISE EXCEPTION 'S6 invalid evidence ordinal';END IF;
 RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION s6_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE ev jsonb;DECLARE n int;DECLARE e s6_stored_evidence%ROWTYPE;DECLARE src jsonb;DECLARE data jsonb;DECLARE row_data jsonb;DECLARE page_hashes text[]:='{}';DECLARE issue_hashes text[]:='{}';DECLARE witnessed boolean:=false;DECLARE manual_hashes text[]:='{}';DECLARE candidate_hashes text[]:='{}';DECLARE manual_present boolean:=false;DECLARE current_rows jsonb:='{}';DECLARE baseline_rows jsonb:='{}';DECLARE curr jsonb;DECLARE base jsonb;DECLARE k text;DECLARE lower_found boolean:=false;DECLARE query_present boolean:=false;DECLARE eligible_count int:=0;DECLARE lower_count int:=0;DECLARE kept_lower_count int:=0;DECLARE current_payload jsonb;DECLARE baseline_payload jsonb;DECLARE compatible boolean:=false;DECLARE expected jsonb;DECLARE actual_refs jsonb;DECLARE legacy_revision text;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);legacy_revision:=s6h_legacy_revision(p);
 IF NEW.catalog_version<>p.catalog_version OR NOT p.rule_ids ? NEW.rule_id THEN RAISE EXCEPTION 'S6 rule not selected';END IF;
 IF NOT s1_fixture_code_list_valid(NEW.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(NEW.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$') OR jsonb_array_length(NEW.reason_codes)<1 OR jsonb_typeof(NEW.evidence_ids)<>'array' OR jsonb_array_length(NEW.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.evidence_ids))<>jsonb_array_length(NEW.evidence_ids) OR NEW.matched_evidence_count<>jsonb_array_length(NEW.evidence_ids)+NEW.omitted_evidence_count THEN RAISE EXCEPTION 'S6 invalid result shape';END IF;
 n:=jsonb_array_length(NEW.evidence_ids);
 IF p.evaluator_revision='stored-import-evaluator-v9' AND s6k_new_rule(NEW.rule_id) THEN
  expected:=s6k_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS NOT NULL OR NEW.joint_witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6k exact retained GA4 session-source witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF (p.evaluator_revision='stored-import-evaluator-v8' OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,true,true,true)='stored-import-evaluator-v8')) AND s6j_new_rule(NEW.rule_id) THEN
  expected:=s6j_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS NOT NULL OR NEW.joint_witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6j exact whole retained Lighthouse diagnostic required';END IF;
  RETURN NEW;
 END IF;
 IF (p.evaluator_revision='stored-import-evaluator-v7' OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,true,true)='stored-import-evaluator-v7') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,true,true)='stored-import-evaluator-v7')) AND s6i_new_rule(NEW.rule_id) THEN
  expected:=s6i_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.joint_witness_groups IS DISTINCT FROM expected->'jointWitnessGroups' OR NEW.witness_groups IS NOT NULL
   THEN RAISE EXCEPTION 'S6i exact whole retained joint witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF NEW.joint_witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6i joint witnesses only for new selected rules';END IF;
 IF (p.evaluator_revision='stored-import-evaluator-v6' OR (p.evaluator_revision='stored-import-evaluator-v7' AND s6i_legacy_revision(p.rule_ids,p.sources,true)='stored-import-evaluator-v6') OR (p.evaluator_revision='stored-import-evaluator-v8' AND s6j_legacy_revision(p.rule_ids,p.sources,false,true)='stored-import-evaluator-v6') OR (p.evaluator_revision='stored-import-evaluator-v9' AND s6k_legacy_revision(p.rule_ids,p.sources,false,false,true)='stored-import-evaluator-v6')) AND s6h_new_rule(NEW.rule_id) THEN
  expected:=s6h_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>0
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n
   OR NEW.witness_groups IS DISTINCT FROM expected->'witnessGroups' THEN RAISE EXCEPTION 'S6h exact whole retained graph witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF NEW.witness_groups IS NOT NULL THEN RAISE EXCEPTION 'S6h witness witness_list only for new selected rules';END IF;
 IF NOT (s6_supported_rule(NEW.rule_id) OR (legacy_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='M-X7') OR (legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id IN ('N-07','N-11')) OR (legacy_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id)) OR (legacy_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id))) THEN
  IF NEW.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR n<>0 OR NEW.matched_evidence_count<>0 THEN RAISE EXCEPTION 'S6 unsupported verdict';END IF;
 ELSIF NEW.status<>'COMPLETED' THEN RAISE EXCEPTION 'S6 supported result status';END IF;
 IF NEW.verdict IN ('FAIL','PARTIAL') AND n=0 OR NEW.verdict='NO_DATA' AND (n<>0 OR NEW.matched_evidence_count<>0) THEN RAISE EXCEPTION 'S6 evidence completeness';END IF;
 IF legacy_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id) THEN
  expected:=s6e_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n THEN RAISE EXCEPTION 'S6e exact retained graph witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 IF legacy_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id) THEN
  expected:=s6d_expected(p,NEW.rule_id);
  SELECT coalesce(jsonb_agg(jsonb_build_object('source',row_ref.source,'importId',row_ref.import_id,'kind',row_ref.kind,'ordinal',row_ref.ordinal) ORDER BY ids.ordinality),'[]'::jsonb) INTO actual_refs
   FROM jsonb_array_elements_text(NEW.evidence_ids) WITH ORDINALITY ids(id,ordinality)
    JOIN s6_stored_evidence row_ref ON (row_ref.workspace_id,row_ref.project_id,row_ref.run_id,row_ref.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,ids.id::uuid);
  IF NEW.status<>'COMPLETED' OR NEW.complete OR NEW.verdict IS DISTINCT FROM expected->>'verdict'
   OR NEW.reason_codes IS DISTINCT FROM expected->'reasonCodes' OR NEW.missing_sources IS DISTINCT FROM expected->'missingSources'
   OR NEW.matched_evidence_count<>(expected->>'matched')::int OR NEW.omitted_evidence_count<>(expected->>'omitted')::int
   OR actual_refs IS DISTINCT FROM expected->'refs' OR jsonb_array_length(actual_refs)<>n THEN RAISE EXCEPTION 'S6d exact retained provider witness aggregate required';END IF;
  RETURN NEW;
 END IF;
 FOR ev IN SELECT j FROM jsonb_array_elements(NEW.evidence_ids) j LOOP
  SELECT * INTO e FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,(ev#>>'{}')::uuid);
  IF NOT FOUND THEN RAISE EXCEPTION 'S6 cross-run evidence';END IF;
  IF e.source='GA4_AI_REFERRAL_CSV' THEN RAISE EXCEPTION 'S6k GA4 session-source evidence isolated to selected rule';END IF;
  IF e.source='LIGHTHOUSE_REPORT' THEN RAISE EXCEPTION 'S6j Lighthouse evidence isolated to selected diagnostic';END IF;
  IF e.source='GSC_QUERY_PAGE_DAY_CSV' THEN RAISE EXCEPTION 'S6i joint evidence isolated to selected joint rule';END IF;
  IF e.source='CANONRY_GRAPH' THEN RAISE EXCEPTION 'S6e graph evidence isolated to selected graph rule';END IF;
  IF NEW.rule_id='N-07' AND e.source<>'GSC_QUERY_CSV' OR NEW.rule_id='N-11' AND e.source NOT IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c incompatible rule evidence';END IF;
  IF e.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
   IF legacy_revision NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('A-16','N-07','N-11') THEN RAISE EXCEPTION 'S6c unverified manual evidence cannot support this result';END IF;
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE WHEN e.kind IN ('QUERY','LANDING') THEN data->'rows'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='A-16' THEN
    IF e.kind<>'SUMMARY' OR NOT (NEW.reason_codes ? CASE WHEN e.source='GA4_LANDING_BASELINE_CSV' THEN 'OWNER_DECLARED_BASELINE_PERIOD' WHEN src->>'freshness'='FRESH' THEN 'OWNER_DECLARED_REPORT_FRESH' WHEN src->>'freshness'='STALE' THEN 'OWNER_DECLARED_REPORT_STALE' ELSE 'OWNER_DECLARED_REPORT_UNVERIFIED' END) THEN RAISE EXCEPTION 'S6c report age reason mismatch';END IF;
   ELSIF NEW.rule_id='N-07' THEN
    IF e.source<>'GSC_QUERY_CSV' OR src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' OR src->'ownerDeclaredFinal' IS DISTINCT FROM 'true'::jsonb OR (src->>'endDate')::date-(src->>'startDate')::date<>27 THEN RAISE EXCEPTION 'S6c unsuitable query declaration';END IF;
    IF e.kind='QUERY' THEN
     IF row_data->'n07Candidate' IS DISTINCT FROM 'true'::jsonb OR coalesce((row_data->>'impressions')::numeric,0)<100 OR coalesce((row_data->>'position')::numeric,0) NOT BETWEEN 4 AND 20 OR NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY' OR NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY' THEN RAISE EXCEPTION 'S6c invalid query candidate';END IF;
    ELSIF e.kind='SUMMARY' THEN
     IF NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY' OR NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY' OR EXISTS(SELECT 1 FROM jsonb_array_elements(data->'rows') j WHERE j->'n07Candidate'='true'::jsonb AND coalesce((j->>'impressions')::numeric,0)>=100) THEN RAISE EXCEPTION 'S6c query sample contradicted';END IF;
    ELSE RAISE EXCEPTION 'S6c query kind mismatch';END IF;
    query_present:=true;
   ELSE
    IF e.source NOT IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') OR e.kind<>'LANDING' OR row_data->>'landingKind' IS DISTINCT FROM 'PATH' OR coalesce((row_data->>'sessions')::numeric,0)<=0 OR NOT s3f_sha(row_data->'landingPathSha256') THEN RAISE EXCEPTION 'S6c invalid landing row';END IF;
    k:=row_data->>'landingPathSha256';
    IF e.source='GA4_LANDING_CURRENT_CSV' THEN current_rows:=current_rows||jsonb_build_object(k,row_data->'sessions');ELSE baseline_rows:=baseline_rows||jsonb_build_object(k,row_data->'sessions');END IF;
   END IF;
  ELSIF e.source='GSC_PAGE_CSV' THEN
   IF legacy_revision NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('M-X7','M-06','M-34','M-35','A-16') THEN RAISE EXCEPTION 'S6b unverified manual evidence cannot support this result';END IF;
   manual_present:=true;
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE WHEN e.kind='PAGE' THEN data->'rows'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='A-16' THEN
    IF e.kind<>'SUMMARY' OR NOT (NEW.reason_codes ? CASE src->>'freshness' WHEN 'FRESH' THEN 'OWNER_DECLARED_REPORT_FRESH' WHEN 'STALE' THEN 'OWNER_DECLARED_REPORT_STALE' ELSE 'OWNER_DECLARED_REPORT_UNVERIFIED' END) THEN RAISE EXCEPTION 'S6b manual age reason mismatch';END IF;
   ELSIF NEW.rule_id='M-X7' AND e.kind='SUMMARY' THEN
    IF src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' OR NOT NEW.reason_codes ? 'OWNER_DECLARED_SAMPLE_ONLY' THEN RAISE EXCEPTION 'S6b manual sample reason mismatch';END IF;
   ELSE
    IF e.kind<>'PAGE' OR src->>'freshness'<>'FRESH' OR src->>'searchType'<>'WEB' OR src->>'scope'<>'OVERALL' THEN RAISE EXCEPTION 'S6b unsuitable manual row';END IF;
    IF NEW.rule_id='M-X7' AND (NOT NEW.reason_codes ? 'OWNER_DECLARED_PAGE_OPPORTUNITY' OR coalesce((row_data->>'impressions')::numeric,0)<100 OR coalesce((row_data->>'position')::numeric,0) NOT BETWEEN 4 AND 20) THEN RAISE EXCEPTION 'S6b unsupported opportunity';
    ELSIF NEW.rule_id='M-06' AND (NOT NEW.reason_codes ? 'OWNER_DECLARED_HISTORICAL_LANDING' OR coalesce((row_data->>'clicks')::numeric,0)<=0) THEN RAISE EXCEPTION 'S6b unsupported landing';
    ELSIF NEW.rule_id IN ('M-34','M-35') THEN
     IF NOT NEW.reason_codes ? 'OWNER_DECLARED_IMPRESSION_CANDIDATE' OR coalesce((row_data->>'impressions')::numeric,0)<=0 THEN RAISE EXCEPTION 'S6b unsupported impression candidate';END IF;
     manual_hashes:=array_append(manual_hashes,row_data->>'urlSha256');
    END IF;
   END IF;
  ELSIF legacy_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.verdict='PARTIAL' AND NEW.rule_id IN ('M-34','M-35') AND e.kind='ISSUE' AND e.source IN ('CRAWLSEO','OPENSEO') THEN
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=data->'issues'->(e.ordinal-1);
   IF src->>'freshness'='FRESH' AND row_data->>'sameDomain'='true' AND
    ((e.source='CRAWLSEO' AND (CASE NEW.rule_id WHEN 'M-34' THEN row_data->>'type' IN ('MISSING_TITLE','DUPLICATE_TITLE') ELSE row_data->>'type' IN ('MISSING_DESCRIPTION','DUPLICATE_DESCRIPTION') END))
    OR (e.source='OPENSEO' AND (CASE NEW.rule_id WHEN 'M-34' THEN row_data->>'issueType' IN ('missing-title','duplicate-title') ELSE row_data->>'issueType' IN ('missing-meta-description','duplicate-meta-description') END))) THEN candidate_hashes:=array_append(candidate_hashes,row_data->>'urlSha256');END IF;
  END IF;
  IF NEW.verdict='FAIL' THEN
   SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=e.source;
   IF NEW.rule_id<>'A-16' AND src->>'freshness'<>'FRESH' THEN RAISE EXCEPTION 'S6 stale source failure';END IF;
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,e.source,e.import_id,p.created_at,p.max_age_days,false)->'receipt';
   row_data:=CASE e.kind WHEN 'PAGE' THEN data->'pages'->(e.ordinal-1) WHEN 'ISSUE' THEN data->'issues'->(e.ordinal-1) ELSE NULL END;
   IF NEW.rule_id='M-05' THEN
    IF e.source<>'OPENSEO' OR e.kind<>'ISSUE' OR row_data->>'sameDomain'<>'true' OR row_data->>'issueType' NOT IN ('redirect-chain','redirect-loop') THEN RAISE EXCEPTION 'S6 missing redirect witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-06' THEN
    IF e.source NOT IN ('CANONRY','OPENSEO') OR e.kind<>'PAGE' OR row_data->>'sameDomain'<>'true' OR NOT p.important_url_sha256 ? (row_data->>'urlSha256') OR NOT (coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) IN (404,410,429) OR coalesce((CASE e.source WHEN 'CANONRY' THEN row_data->>'httpStatus' ELSE row_data->>'statusCode' END)::int,0) BETWEEN 500 AND 599) THEN RAISE EXCEPTION 'S6 missing important URL HTTP error witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='M-33' THEN
    IF e.source<>'OPENSEO' OR row_data->>'sameDomain'<>'true' THEN RAISE EXCEPTION 'S6 missing H1 witness';END IF;
    IF e.kind='PAGE' AND row_data->>'fetchClass'='OK' AND (row_data->>'statusCode')::int=200 AND (row_data->>'h1Count')::int=0 THEN page_hashes:=array_append(page_hashes,row_data->>'urlSha256');
    ELSIF e.kind='ISSUE' AND row_data->>'issueType'='missing-h1' THEN issue_hashes:=array_append(issue_hashes,row_data->>'urlSha256');
    ELSE RAISE EXCEPTION 'S6 invalid H1 witness';END IF;
   ELSIF NEW.rule_id='M-77' THEN
    IF e.source<>'CANONRY' OR e.kind<>'CRAWL' OR data#>>'{crawl,hasCrawlData}'<>'true' OR data#>>'{crawl,complete}'<>'false' THEN RAISE EXCEPTION 'S6 missing incomplete crawl witness';END IF;
    witnessed:=true;
   ELSIF NEW.rule_id='A-16' THEN
    IF e.source NOT IN ('CRAWLSEO','CANONRY','OPENSEO') OR e.kind<>'CRAWL' THEN RAISE EXCEPTION 'S6 invalid source coverage witness';END IF;
    IF (NEW.reason_codes ? 'SOURCE_STALE' AND src->>'freshness'='STALE') OR (NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT' AND
      (CASE e.source WHEN 'CRAWLSEO' THEN data->>'coverage' IN ('PARTIAL_LIMIT','PARTIAL_INCONSISTENT_COUNTS')
       WHEN 'OPENSEO' THEN jsonb_array_length(data->'crawlStopTypes')>0 OR data#>>'{pagesCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issuesCoverage,state}'='PARTIAL_LIMIT'
       ELSE (data#>>'{crawl,hasCrawlData}'='true' AND data#>>'{crawl,complete}'='false') OR data#>>'{pageCoverage,state}'='PARTIAL_LIMIT' OR data#>>'{issueListCoverage,state}'='PARTIAL_LIMIT' END)) THEN witnessed:=true;
    ELSE RAISE EXCEPTION 'S6 source not stale or limited';END IF;
   END IF;
  END IF;
 END LOOP;
 IF legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-07' THEN
  SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GSC_QUERY_CSV';
  compatible:=src IS NOT NULL AND src->>'freshness'='FRESH' AND src->>'searchType'='WEB' AND src->>'scope'='OVERALL'
    AND src->'ownerDeclaredFinal'='true'::jsonb AND (src->>'endDate')::date-(src->>'startDate')::date=27;
  IF compatible IS TRUE THEN
   data:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GSC_QUERY_CSV',(src->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   SELECT count(*)::int INTO eligible_count FROM jsonb_array_elements(data->'rows') j WHERE j->'n07Candidate'='true'::jsonb AND coalesce((j->>'impressions')::numeric,0)>=100;
   IF NEW.verdict<>'PARTIAL' OR NOT query_present OR NEW.matched_evidence_count<>greatest(1,eligible_count) OR n<>least(100,greatest(1,eligible_count))
    OR (eligible_count>0 AND NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_OPPORTUNITY') OR (eligible_count=0 AND NOT NEW.reason_codes ? 'OWNER_DECLARED_QUERY_SAMPLE_ONLY') THEN
    RAISE EXCEPTION 'S6c exact retained query aggregate required';END IF;
  ELSIF NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S6c query declaration is not eligible';END IF;
 END IF;
 IF legacy_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-11' THEN
  SELECT j INTO curr FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GA4_LANDING_CURRENT_CSV';
  SELECT j INTO base FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='GA4_LANDING_BASELINE_CSV';
  compatible:=NOT (curr IS NULL OR base IS NULL OR curr->>'importId'=base->>'importId' OR curr->>'freshness'<>'FRESH' OR base->>'freshness' NOT IN ('FRESH','STALE')
   OR (curr->>'endDate')::date-(curr->>'startDate')::date<>27 OR (base->>'endDate')::date-(base->>'startDate')::date<>27
   OR (base->>'endDate')::date+1<>(curr->>'startDate')::date
   OR curr->>'propertyIdSha256' IS DISTINCT FROM base->>'propertyIdSha256' OR curr->>'originSha256' IS DISTINCT FROM base->>'originSha256'
   OR curr->>'expectedOrigin' IS DISTINCT FROM base->>'expectedOrigin' OR curr->>'propertyTimezone' IS DISTINCT FROM base->>'propertyTimezone'
   OR curr->>'configVersionId' IS DISTINCT FROM base->>'configVersionId'
   OR curr->>'thresholding' IS DISTINCT FROM 'NOT_APPLIED' OR curr->>'sampling' IS DISTINCT FROM 'NOT_APPLIED'
   OR base->>'thresholding' IS DISTINCT FROM 'NOT_APPLIED' OR base->>'sampling' IS DISTINCT FROM 'NOT_APPLIED'
   OR curr->>'sessionSource' IS DISTINCT FROM 'google' OR base->>'sessionSource' IS DISTINCT FROM 'google'
   OR curr->>'sessionMedium' IS DISTINCT FROM 'organic' OR base->>'sessionMedium' IS DISTINCT FROM 'organic'
   OR curr->'confirmSingleWebHostname' IS DISTINCT FROM 'true'::jsonb OR base->'confirmSingleWebHostname' IS DISTINCT FROM 'true'::jsonb
   OR curr->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb OR base->'confirmOnlyDeclaredFilters' IS DISTINCT FROM 'true'::jsonb);
  IF compatible IS TRUE THEN
   current_payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GA4_LANDING_CURRENT_CSV',(curr->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   baseline_payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,'GA4_LANDING_BASELINE_CSV',(base->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   -- Bounded exact intersection of retained positive PATH rows, not unseen report population.
   SELECT count(*)::int,count(*) FILTER (WHERE (a.value->>'sessions')::numeric<(b.value->>'sessions')::numeric)::int INTO eligible_count,lower_count
    FROM jsonb_array_elements(current_payload->'rows') a(value) JOIN jsonb_array_elements(baseline_payload->'rows') b(value)
     ON a.value->>'landingPathSha256'=b.value->>'landingPathSha256'
    WHERE a.value->>'landingKind'='PATH' AND b.value->>'landingKind'='PATH' AND (a.value->>'sessions')::numeric>0 AND (b.value->>'sessions')::numeric>0;
  ELSE eligible_count:=0;END IF;
  IF eligible_count=0 THEN
   IF NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S6c no compatible positive retained GA4 pairs';END IF;
  ELSE
   IF NEW.verdict<>'PARTIAL' OR current_rows='{}'::jsonb OR (SELECT array_agg(key ORDER BY key) FROM jsonb_each(current_rows)) IS DISTINCT FROM (SELECT array_agg(key ORDER BY key) FROM jsonb_each(baseline_rows))
    OR NEW.matched_evidence_count<>2*eligible_count OR n<>least(100,2*eligible_count) THEN RAISE EXCEPTION 'S6c exact retained GA4 pair aggregate required';END IF;
   FOR k IN SELECT key FROM jsonb_each(current_rows) LOOP
    IF (current_rows->>k)::numeric<(baseline_rows->>k)::numeric THEN kept_lower_count:=kept_lower_count+1;END IF;
   END LOOP;
   IF kept_lower_count<>least(50,lower_count) THEN RAISE EXCEPTION 'S6c lower retained GA4 pairs must be prioritized';END IF;
   IF lower_count>0 THEN
    IF NOT NEW.reason_codes ? 'OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS' OR NEW.reason_codes ? 'OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS' THEN RAISE EXCEPTION 'S6c lower retained mismatch';END IF;
   ELSIF NOT NEW.reason_codes ? 'OWNER_DECLARED_GA4_COMPARABLE_RETAINED_SESSIONS' OR NEW.reason_codes ? 'OWNER_DECLARED_GA4_LOWER_RETAINED_SESSIONS' THEN RAISE EXCEPTION 'S6c comparable retained mismatch';END IF;
  END IF;
 END IF;
 IF NEW.rule_id='M-X7' AND NEW.verdict='PARTIAL' AND NOT manual_present THEN RAISE EXCEPTION 'S6b opportunity requires manual evidence';END IF;
 IF cardinality(manual_hashes)>0 AND NOT (manual_hashes<@candidate_hashes) THEN RAISE EXCEPTION 'S6b manual candidate requires matching retained issue';END IF;
 IF NEW.rule_id='M-33' AND page_hashes&&issue_hashes THEN witnessed:=true;END IF;
 IF NEW.verdict='FAIL' AND (NOT witnessed OR NOT ((NEW.rule_id='M-05' AND NEW.reason_codes ? 'REDIRECT_CHAIN_OR_LOOP') OR (NEW.rule_id='M-06' AND NEW.reason_codes ? 'IMPORTANT_URL_HTTP_ERROR') OR (NEW.rule_id='M-33' AND NEW.reason_codes ? 'MISSING_H1_ON_LOADED_PAGE') OR (NEW.rule_id='M-77' AND NEW.reason_codes ? 'CANONRY_CRAWL_INCOMPLETE') OR (NEW.rule_id='A-16' AND (NEW.reason_codes ? 'SOURCE_STALE' OR NEW.reason_codes ? 'SOURCE_COVERAGE_LIMIT')))) THEN RAISE EXCEPTION 'S6 unsupported failure reason';END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s6_run_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;
BEGIN
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF (SELECT count(*) FROM s6_stored_rule_result WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))<>jsonb_array_length(p.rule_ids)
 OR EXISTS(SELECT 1 FROM s6_stored_evidence e WHERE (e.workspace_id,e.project_id,e.run_id)=(NEW.workspace_id,NEW.project_id,NEW.id) AND NOT EXISTS(SELECT 1 FROM s6_stored_rule_result rr WHERE (rr.workspace_id,rr.project_id,rr.run_id)=(e.workspace_id,e.project_id,e.run_id) AND rr.evidence_ids ? e.id::text))
 OR (p.evaluator_revision='stored-import-evaluator-v9' AND (SELECT count(*) FROM s6_stored_evidence WHERE (workspace_id,project_id,run_id)=(NEW.workspace_id,NEW.project_id,NEW.id))>3600)
 THEN RAISE EXCEPTION 'S6 incomplete atomic run';END IF;RETURN NULL;
END $$;
