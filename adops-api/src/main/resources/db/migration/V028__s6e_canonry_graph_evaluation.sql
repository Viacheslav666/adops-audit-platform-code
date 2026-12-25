-- S6e positive-only historical Canonry graph witnesses, no new network.
ALTER TABLE s6_stored_plan ADD COLUMN graph_policies jsonb NOT NULL DEFAULT '[]'::jsonb CHECK(jsonb_typeof(graph_policies)='array' AND jsonb_array_length(graph_policies)<=3);
ALTER TABLE s6_stored_plan DROP CONSTRAINT s6_stored_plan_evaluator_revision_check;
ALTER TABLE s6_stored_plan ADD CONSTRAINT s6_stored_plan_evaluator_revision_check CHECK(evaluator_revision IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND (evaluator_revision='stored-import-evaluator-v5' OR graph_policies='[]'::jsonb));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_source_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_source_check CHECK(source IN ('CRAWLSEO','CANONRY','OPENSEO','ELMO','GSC_PAGE_CSV','GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV','CANONRY_GRAPH'));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_kind_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_kind_check CHECK(kind IN ('PAGE','ISSUE','SUMMARY','CRAWL','OBSERVATION','QUERY','LANDING','EDGE') AND (kind<>'EDGE' OR source='CANONRY_GRAPH'));
ALTER TABLE s6_stored_evidence DROP CONSTRAINT s6_stored_evidence_ordinal_check;
ALTER TABLE s6_stored_evidence ADD CONSTRAINT s6_stored_evidence_ordinal_check CHECK(ordinal BETWEEN 1 AND CASE WHEN (source,kind) IN (('GSC_PAGE_CSV','PAGE'),('GSC_QUERY_CSV','QUERY'),('GA4_LANDING_CURRENT_CSV','LANDING'),('GA4_LANDING_BASELINE_CSV','LANDING'),('CANONRY_GRAPH','EDGE')) THEN 1000 ELSE 500 END);
CREATE FUNCTION s6e_new_rule(rule text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT rule IN ('M-31','M-38','M-46');
$$;
CREATE FUNCTION s6e_policies(policies jsonb,rules jsonb) RETURNS jsonb LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE item jsonb;DECLARE vals jsonb;DECLARE canonical jsonb;DECLARE key_name text;DECLARE rid text;DECLARE res jsonb:='[]';DECLARE n int;
BEGIN
 IF jsonb_typeof(policies) IS DISTINCT FROM 'array' OR jsonb_array_length(policies)>3 THEN RAISE EXCEPTION 'S6e invalid graph policies';END IF;
 IF (SELECT count(DISTINCT j->>'ruleId') FROM jsonb_array_elements(policies) j)<>jsonb_array_length(policies) THEN RAISE EXCEPTION 'S6e duplicate graph policy';END IF;
 FOR item IN SELECT j FROM jsonb_array_elements(policies) j ORDER BY (j->>'ruleId') COLLATE "C" LOOP
  rid:=item->>'ruleId';
  IF s6e_new_rule(rid) IS DISTINCT FROM true OR NOT rules ? rid THEN RAISE EXCEPTION 'S6e graph policy rule not selected';END IF;
  key_name:=CASE rid WHEN 'M-31' THEN 'targets' WHEN 'M-38' THEN 'importantTargetUrlSha256' ELSE 'pairs' END;
  IF NOT s3b_shape(item,ARRAY['ruleId',key_name]) THEN RAISE EXCEPTION 'S6e invalid graph policy shape';END IF;
  vals:=item->key_name;
  IF jsonb_typeof(vals) IS DISTINCT FROM 'array' OR jsonb_array_length(vals) NOT BETWEEN 1 AND (CASE WHEN rid='M-38' THEN 5 ELSE 20 END) THEN RAISE EXCEPTION 'S6e graph policy bound';END IF;
  IF rid='M-31' THEN
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(vals) j WHERE NOT s3b_shape(j,ARRAY['urlSha256','expectedParentPathSha256']) OR NOT s3f_sha(j->'urlSha256') OR NOT s3f_sha(j->'expectedParentPathSha256')) OR (SELECT count(DISTINCT j->>'urlSha256') FROM jsonb_array_elements(vals) j)<>jsonb_array_length(vals) THEN RAISE EXCEPTION 'S6e invalid hierarchy targets';END IF;
   SELECT jsonb_agg(j ORDER BY (j->>'urlSha256') COLLATE "C") INTO canonical FROM jsonb_array_elements(vals) j;
  ELSIF rid='M-38' THEN
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(vals) j WHERE NOT s3f_sha(j)) OR (SELECT count(DISTINCT j) FROM jsonb_array_elements(vals) j)<>jsonb_array_length(vals) THEN RAISE EXCEPTION 'S6e invalid important graph targets';END IF;
   SELECT jsonb_agg(j ORDER BY (j#>>'{}') COLLATE "C") INTO canonical FROM jsonb_array_elements(vals) j;
  ELSE
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(vals) j WHERE NOT s3b_shape(j,ARRAY['fromUrlSha256','toUrlSha256']) OR NOT s3f_sha(j->'fromUrlSha256') OR NOT s3f_sha(j->'toUrlSha256') OR j->>'fromUrlSha256'=j->>'toUrlSha256') OR (SELECT count(DISTINCT j) FROM jsonb_array_elements(vals) j)<>jsonb_array_length(vals) THEN RAISE EXCEPTION 'S6e invalid pagination pairs';END IF;
   SELECT jsonb_agg(j ORDER BY (j->>'fromUrlSha256') COLLATE "C",(j->>'toUrlSha256') COLLATE "C") INTO canonical FROM jsonb_array_elements(vals) j;
  END IF;
  res:=res||jsonb_build_array(jsonb_build_object('ruleId',rid,key_name,canonical));
 END LOOP;RETURN res;
END $$;
CREATE OR REPLACE FUNCTION s6_source_data(w uuid,p uuid,c uuid,src text,i uuid,at_time timestamptz,max_age int,verify_digest boolean) RETURNS jsonb
LANGUAGE plpgsql STABLE AS $$
DECLARE data jsonb;DECLARE meta jsonb;DECLARE observed timestamptz;DECLARE imported timestamptz;DECLARE sv text;DECLARE rev text;DECLARE binding text;DECLARE sha text;DECLARE cfg uuid;DECLARE domain text;DECLARE origin text;DECLARE basis text:='UNKNOWN';DECLARE fresh text;DECLARE score_at timestamptz;DECLARE issue_at timestamptz;
BEGIN
 IF src='CANONRY_GRAPH' THEN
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
-- Independent exact positive-witness calculation. The adjacency is constructed once from
-- <=1000 original edges; each target uses a bounded visited FIFO and one predecessor per node.
CREATE FUNCTION s6e_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;DECLARE pol jsonb;DECLARE src jsonb;DECLARE data jsonb;
DECLARE urls jsonb;DECLARE nodes jsonb;DECLARE links jsonb;DECLARE adjacency jsonb;DECLARE incoming jsonb;
DECLARE item jsonb;DECLARE link jsonb;DECLARE page jsonb;DECLARE target int;DECLARE from_page int;DECLARE to_page int;DECLARE root_page int;
DECLARE refs jsonb:='[]';DECLARE reasons text[]:='{}';DECLARE missing text[];DECLARE no_data text;
DECLARE visited boolean[];DECLARE previous_page int[];DECLARE previous_edge int[];DECLARE distances int[];
DECLARE queue int[];DECLARE head int;DECLARE here int;DECLARE next_page int;DECLARE examined int;DECLARE found_target boolean;
DECLARE cursor_page int;DECLARE total int;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p OR p.evaluator_revision<>'stored-import-evaluator-v5' OR NOT p.rule_ids ? rid OR s6e_new_rule(rid) IS DISTINCT FROM true THEN RAISE EXCEPTION 'S6e plan/rule binding';END IF;
 missing:=CASE rid WHEN 'M-31' THEN ARRAY['EDITOR_REVIEW','LANGUAGE_CONTEXT','TEMPLATE_INVENTORY'] WHEN 'M-38' THEN ARRAY['FULL_LINK_INVENTORY','GSC','SITEMAP_XML','TEMPLATE_CLASSIFICATION'] ELSE ARRAY['PAGINATION_INTENT','RENDERED_DOM','TARGET_HTTP_CURRENT'] END;
 SELECT j INTO pol FROM jsonb_array_elements(p.graph_policies) j WHERE j->>'ruleId'=rid;
 IF pol IS NULL THEN no_data:='GRAPH_POLICY_REQUIRED';
 ELSE
  SELECT j INTO src FROM jsonb_array_elements(p.sources) j WHERE j->>'source'='CANONRY_GRAPH' AND j->>'freshness'='FRESH' AND j->>'ageBasis'='SELECTED_RUN_CREATED_AT';
  IF src IS NULL THEN no_data:='FRESH_COMPATIBLE_GRAPH_REQUIRED';
  ELSE
   data:=s6_source_data(p.workspace_id,p.project_id,p.config_version_id,'CANONRY_GRAPH',(src->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt';
   IF data IS NULL OR data->>'runStatus' NOT IN ('COMPLETED','PARTIAL') OR (data->>'fetchedAt')::timestamptz>p.created_at THEN no_data:='FRESH_COMPATIBLE_GRAPH_REQUIRED';END IF;
  END IF;
 END IF;
 IF no_data IS NULL THEN
  -- Duplicate URL hashes are ambiguous and removed for all endpoints/intermediates.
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
  SELECT coalesce(jsonb_object_agg(b,j),'{}'::jsonb) INTO incoming FROM (SELECT DISTINCT ON (j->>'b') j->>'b' AS b,j FROM jsonb_array_elements(links) j ORDER BY j->>'b',(j->>'e')::int) t;
  root_page:=(urls->>(data#>>'{crawl,rootUrlSha256}'))::int;
  IF root_page IS NOT NULL AND data->'pages'->(root_page-1)->>'nodeKeySha256' IS DISTINCT FROM data#>>'{crawl,rootNodeSha256}' THEN root_page:=NULL;END IF;
  IF rid='M-31' THEN
   FOR item IN SELECT j FROM jsonb_array_elements(pol->'targets') j LOOP
    target:=(urls->>(item->>'urlSha256'))::int;IF target IS NULL THEN CONTINUE;END IF;
    page:=data->'pages'->(target-1);
    IF NOT s3f_sha(page->'pathSha256') OR NOT s3f_sha(page->'parentPathSha256') OR page->>'pathDepth' IS NULL OR (page->>'pathDepth')::int<0 THEN CONTINUE;END IF;
    reasons:=array_append(reasons,CASE WHEN page->>'parentPathSha256'=item->>'expectedParentPathSha256' THEN 'RETAINED_HIERARCHY_MATCH' ELSE 'RETAINED_HIERARCHY_MISMATCH_CANDIDATE' END);
    refs:=refs||jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',target));
   END LOOP;
  ELSIF rid='M-38' THEN
   FOR item IN SELECT j FROM jsonb_array_elements(pol->'importantTargetUrlSha256') j LOOP
    target:=(urls->>(item#>>'{}'))::int;IF target IS NULL THEN CONTINUE;END IF;
    found_target:=false;
    IF root_page IS NOT NULL AND root_page<>target THEN
     visited:=array_fill(false,ARRAY[500]);previous_page:=array_fill(NULL::int,ARRAY[500]);previous_edge:=array_fill(NULL::int,ARRAY[500]);distances:=array_fill(0,ARRAY[500]);
     queue:=ARRAY[root_page];visited[root_page]:=true;head:=1;examined:=0;
     <<bfs>> WHILE head<=cardinality(queue) LOOP
      here:=queue[head];head:=head+1;
      IF distances[here]>=8 THEN CONTINUE;END IF;
      FOR link IN SELECT j FROM jsonb_array_elements(coalesce(adjacency->(here::text),'[]')) j LOOP
       examined:=examined+1;IF examined>1000 THEN EXIT bfs;END IF;
       next_page:=(link->>'b')::int;IF visited[next_page] THEN CONTINUE;END IF;
       IF cardinality(queue)>=500 THEN EXIT bfs;END IF;
       visited[next_page]:=true;previous_page[next_page]:=here;previous_edge[next_page]:=(link->>'e')::int;distances[next_page]:=distances[here]+1;
       IF next_page=target THEN found_target:=true;EXIT bfs;END IF;
       queue:=array_append(queue,next_page);
      END LOOP;
     END LOOP bfs;
    END IF;
    IF found_target THEN
     reasons:=array_append(reasons,'RETAINED_FOLLOWABLE_PATH');cursor_page:=target;
     WHILE cursor_page<>root_page LOOP
      refs:=refs||jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',cursor_page),jsonb_build_object('kind','EDGE','ordinal',previous_edge[cursor_page]));
      cursor_page:=previous_page[cursor_page];
     END LOOP;
     refs:=refs||jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',root_page));
    ELSE
     link:=incoming->(target::text);IF link IS NOT NULL THEN
      reasons:=array_append(reasons,'RETAINED_INBOUND_ANCHOR');
      refs:=refs||jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',link->'a'),jsonb_build_object('kind','PAGE','ordinal',link->'b'),jsonb_build_object('kind','EDGE','ordinal',link->'e'));
     END IF;
    END IF;
   END LOOP;
  ELSE
   FOR item IN SELECT j FROM jsonb_array_elements(pol->'pairs') j LOOP
    from_page:=(urls->>(item->>'fromUrlSha256'))::int;to_page:=(urls->>(item->>'toUrlSha256'))::int;
    IF from_page IS NULL OR to_page IS NULL OR coalesce((data->'pages'->(from_page-1)->>'httpStatus')::int,0) NOT BETWEEN 200 AND 599 OR coalesce((data->'pages'->(to_page-1)->>'httpStatus')::int,0) NOT BETWEEN 200 AND 599 THEN CONTINUE;END IF;
    SELECT j INTO link FROM jsonb_array_elements(coalesce(adjacency->(from_page::text),'[]')) j WHERE (j->>'b')::int=to_page LIMIT 1;
    IF NOT FOUND THEN CONTINUE;END IF;
    reasons:=array_append(reasons,'RETAINED_PAGINATION_ANCHOR');
    page:=data->'pages'->(to_page-1);
    IF s3f_sha(page->'canonicalUrlSha256') AND page->>'canonicalUrlSha256'<>page->>'urlSha256' THEN reasons:=array_append(reasons,'RETAINED_PAGINATION_CANONICAL_OTHER');END IF;
    refs:=refs||jsonb_build_array(jsonb_build_object('kind','PAGE','ordinal',link->'a'),jsonb_build_object('kind','PAGE','ordinal',link->'b'),jsonb_build_object('kind','EDGE','ordinal',link->'e'));
   END LOOP;
  END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('source','CANONRY_GRAPH','importId',src->>'importId','kind',kind,'ordinal',ordinal) ORDER BY kind COLLATE "C",ordinal),'[]'::jsonb) INTO refs FROM (SELECT DISTINCT j->>'kind' AS kind,(j->>'ordinal')::int AS ordinal FROM jsonb_array_elements(refs) j) t;
  IF jsonb_array_length(refs)=0 THEN no_data:='NO_RETAINED_GRAPH_WITNESS';END IF;
 END IF;
 IF no_data IS NOT NULL THEN reasons:=ARRAY[no_data];IF no_data='FRESH_COMPATIBLE_GRAPH_REQUIRED' THEN missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');END IF;END IF;
 total:=jsonb_array_length(refs);IF total>100 THEN RAISE EXCEPTION 'S6e graph witness cap';END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN total=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',(SELECT jsonb_agg(v ORDER BY v COLLATE "C") FROM (SELECT DISTINCT unnest(reasons) AS v) t),'missingSources',(SELECT jsonb_agg(v ORDER BY v COLLATE "C") FROM unnest(missing) v),'matched',total,'omitted',0,'refs',refs);
END $$;
CREATE OR REPLACE FUNCTION s6d_expected(p s6_stored_plan,rid text) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE actual s6_stored_plan%ROWTYPE;DECLARE total int;DECLARE missing text[];DECLARE rs jsonb;DECLARE selected jsonb;
BEGIN
 SELECT * INTO actual FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(p.workspace_id,p.project_id,p.id);
 IF NOT FOUND OR actual IS DISTINCT FROM p THEN RAISE EXCEPTION 'S6d plan binding mismatch';END IF;
 IF NOT s6d_new_rule(rid) OR p.evaluator_revision NOT IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') OR NOT p.rule_ids ? rid THEN RAISE EXCEPTION 'S6d invalid v4 rule';END IF;
 missing:=CASE rid
  WHEN 'M-12' THEN ARRAY['PARAMETER_POLICY','USER_CANONICAL','GOOGLE_CANONICAL','URL_INSPECTION']
  WHEN 'M-16' THEN ARRAY['CRUX_P75','DEVICE_CONTEXT','LIGHTHOUSE','VITALS_HISTORY']
  WHEN 'M-X2' THEN ARRAY['GSC_INDEX_STATUS','URL_INSPECTION','APPROVED_SITEMAP']
  WHEN 'F-03' THEN ARRAY['SCHEMA_VALIDATOR','LLMS_CONTENT','API_INVENTORY','VISIBLE_CONTENT','RELEASE_MATCH']
  WHEN 'M-V3' THEN ARRAY['CITATION_TEXT','REPEATED_RUNS','MARKET_FILTERS','CITATION_CLASSIFICATION']
  WHEN 'M-V4' THEN ARRAY['RESPONSE_TEXT','HUMAN_VERIFICATION','REPEATED_RUNS','MARKET_FILTERS']
  WHEN 'N-36' THEN ARRAY['RESPONSE_TEXT','RECOMMENDATION_REVIEW','PROMPT_CLASSIFICATION','REPEATED_RUNS']
  WHEN 'N-40' THEN ARRAY['RESPONSE_TEXT','FACT_VERIFICATION','HUMAN_VERIFICATION','REPEATED_RUNS']
  WHEN 'N-42' THEN ARRAY['RESPONSE_TEXT','PROMPT_CLASSIFICATION','BRAND_DICTIONARY','REPEATED_RUNS']
  WHEN 'A-10' THEN ARRAY['PROMPT_PLAN','EXPECTED_RUNS','LANGUAGE_CONTEXT','FAILURE_INVENTORY','REPEATED_RUNS']
  WHEN 'S-09' THEN ARRAY['CONFIGURED_MODELS','PROVIDER_AVAILABILITY','MATCHED_PROMPT','REPEATED_RUNS'] END;
 WITH data AS MATERIALIZED(
  SELECT j->>'source' AS source,(j->>'importId')::uuid AS import_id,
    s6_source_data(p.workspace_id,p.project_id,p.config_version_id,j->>'source',(j->>'importId')::uuid,p.created_at,p.max_age_days,false)->'receipt' AS receipt
  FROM jsonb_array_elements(p.sources) j
  WHERE j->>'freshness'='FRESH' AND (
   rid='M-12' AND j->>'source' IN ('CANONRY','CRAWLSEO') OR
   rid='M-16' AND j->>'source' IN ('CRAWLSEO','OPENSEO') OR
   rid='M-X2' AND j->>'source'='OPENSEO' OR rid='F-03' AND j->>'source'='CRAWLSEO' OR
   rid IN ('M-V3','M-V4','N-36','N-40','N-42','A-10','S-09') AND j->>'source'='ELMO')
 ), witnesses AS (
  SELECT d.source,d.import_id,'PAGE'::text AS kind,x.ordinality::int AS ordinal,
   CASE rid WHEN 'M-12' THEN 'RETAINED_CANONICAL_DIFFERS' WHEN 'M-16' THEN 'RETAINED_HTTP_RESPONSE_TIME' ELSE 'IMPORTANT_URL_TECHNICAL_INDEXABILITY_CANDIDATE' END AS reason
  FROM data d CROSS JOIN LATERAL jsonb_array_elements(d.receipt->'pages') WITH ORDINALITY x(row,ordinality)
  WHERE x.row->'sameDomain'='true'::jsonb AND (
   rid='M-12' AND d.source='CANONRY' AND x.row->>'httpStatus'='200' AND x.row->'canonicalSameUrl'='false'::jsonb OR
   rid='M-16' AND d.source='OPENSEO' AND x.row->>'statusCode'='200' AND x.row->>'fetchClass'='OK' AND coalesce((x.row->>'responseTimeMs')::numeric,0)>0 OR
   rid='M-X2' AND d.source='OPENSEO' AND x.row->>'statusCode'='200' AND x.row->>'fetchClass'='OK' AND x.row->'indexable'='false'::jsonb AND p.important_url_sha256 ? (x.row->>'urlSha256'))
  UNION ALL
  SELECT d.source,d.import_id,'ISSUE',x.ordinality::int,
   CASE rid WHEN 'M-12' THEN 'PROVIDER_CANONICAL_MISSING' WHEN 'M-16' THEN 'PROVIDER_SLOW_PAGE_CANDIDATE' ELSE CASE WHEN x.row->>'type'='MISSING_SCHEMA' THEN 'PROVIDER_SCHEMA_CANDIDATE' ELSE 'PROVIDER_LLMS_CANDIDATE' END END
  FROM data d CROSS JOIN LATERAL jsonb_array_elements(d.receipt->'issues') WITH ORDINALITY x(row,ordinality)
  WHERE d.source='CRAWLSEO' AND x.row->'sameDomain'='true'::jsonb AND (
   rid='M-12' AND x.row->>'type'='MISSING_CANONICAL' OR rid='M-16' AND x.row->>'type'='SLOW_PAGE' OR
   rid='F-03' AND x.row->>'type' IN ('MISSING_SCHEMA','LLMS_TXT_INVALID','LLMS_TXT_INCOMPLETE','LLMS_FULL_DUPLICATE'))
  UNION ALL
  SELECT d.source,d.import_id,'OBSERVATION',NULL::int,
   CASE rid WHEN 'M-V3' THEN 'RETAINED_CITATION_OBSERVATION' WHEN 'M-V4' THEN 'EXPERIMENTAL_SENTIMENT_OBSERVATION' WHEN 'N-36' THEN 'RETAINED_MENTION_AND_CITATION_FLAGS'
    WHEN 'N-40' THEN 'EXPERIMENTAL_NEGATIVE_SENTIMENT_CANDIDATE' WHEN 'N-42' THEN 'PROVIDER_REPORTED_MENTION_ABSENT_CANDIDATE'
    WHEN 'A-10' THEN 'RETAINED_SAMPLE_METADATA' WHEN 'S-09' THEN 'RETAINED_MODEL_EXECUTION_OBSERVATION' END
  FROM data d CROSS JOIN LATERAL (SELECT d.receipt->'observation' AS o) a
  WHERE d.source='ELMO' AND jsonb_typeof(a.o)='object' AND (rid='A-10' OR (
   a.o->>'answerState'='TEXT_RETAINED' AND coalesce((a.o->>'answerChars')::numeric,0)>0 AND s3f_sha(a.o->'answerSha256') AND (
    rid='M-V3' AND jsonb_array_length(a.o->'citations')>0 OR
    rid='M-V4' AND a.o->>'judgeState'='RETAINED_EXPERIMENTAL' AND a.o#>'{brandAssessment,mentioned}'='true'::jsonb AND a.o#>>'{brandAssessment,sentiment}' IN ('POSITIVE','NEUTRAL','NEGATIVE','MIXED') OR
    rid='N-36' OR
    rid='N-40' AND a.o->>'judgeState'='RETAINED_EXPERIMENTAL' AND a.o#>'{brandAssessment,mentioned}'='true'::jsonb AND a.o#>>'{brandAssessment,sentiment}' IN ('NEGATIVE','MIXED') OR
    rid='N-42' AND a.o->'brandMentioned'='false'::jsonb OR
    rid='S-09' AND a.o->>'model' IN ('claude','perplexity') AND a.o->>'provider' IN ('searchapi','olostep','brightdata','oxylabs','cloro','openai-api','anthropic-api','mistral-api','gemini-api','zai-api','dataforseo','openrouter') AND jsonb_array_length(a.o->'citations')>0)))
 ), ranked AS (
  SELECT *,row_number() OVER(PARTITION BY reason ORDER BY source COLLATE "C",import_id,kind COLLATE "C",ordinal NULLS FIRST) AS category_rank FROM witnesses
 ), limited AS (
  SELECT * FROM ranked ORDER BY (category_rank=1) DESC,source COLLATE "C",import_id,kind COLLATE "C",ordinal NULLS FIRST LIMIT 100
 )
 SELECT (SELECT count(*)::int FROM witnesses),
        (SELECT coalesce(jsonb_agg(reason ORDER BY reason COLLATE "C"),'[]'::jsonb) FROM (SELECT DISTINCT reason FROM witnesses) t),
        (SELECT coalesce(jsonb_agg(jsonb_build_object('source',source,'importId',import_id,'kind',kind,'ordinal',ordinal) ORDER BY source COLLATE "C",import_id,kind COLLATE "C",ordinal NULLS FIRST),'[]'::jsonb) FROM limited)
 INTO total,rs,selected;
 IF total=0 THEN missing:=array_append(missing,'FRESH_COMPATIBLE_IMPORT');rs:='["SOURCE_MISSING_OR_STALE"]'::jsonb;END IF;
 RETURN jsonb_build_object('verdict',CASE WHEN total=0 THEN 'NO_DATA' ELSE 'PARTIAL' END,'reasonCodes',rs,'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'matched',total,'omitted',greatest(0,total-100),'refs',selected);
END $$;
CREATE OR REPLACE FUNCTION s6_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE item jsonb;DECLARE snapshots jsonb:='[]';DECLARE rule text;DECLARE n int;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF NEW.catalog_version<>'2026-12-23-v1' OR NEW.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale config';END IF;
 IF (SELECT count(*) FROM s6_stored_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S6 plan capacity';END IF;
 IF jsonb_typeof(NEW.rule_ids)<>'array' OR jsonb_array_length(NEW.rule_ids) NOT BETWEEN 1 AND 184 OR jsonb_typeof(NEW.sources)<>'array' OR jsonb_array_length(NEW.sources) NOT BETWEEN 1 AND 9 OR jsonb_typeof(NEW.important_url_sha256)<>'array' OR jsonb_array_length(NEW.important_url_sha256)>100 THEN RAISE EXCEPTION 'S6 invalid plan shape'; END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.rule_ids))<>jsonb_array_length(NEW.rule_ids) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.rule_ids) j WHERE jsonb_typeof(j)<>'string' OR NOT EXISTS(SELECT 1 FROM catalog_rule WHERE version=NEW.catalog_version AND rule_id=j#>>'{}')) THEN RAISE EXCEPTION 'S6 invalid catalog rules';END IF;
 IF (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.important_url_sha256))<>jsonb_array_length(NEW.important_url_sha256) OR EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.important_url_sha256) j WHERE jsonb_typeof(j)<>'string' OR j#>>'{}' !~ '^[0-9a-f]{64}$') THEN RAISE EXCEPTION 'S6 invalid important URL hash';END IF;
 IF (SELECT count(DISTINCT j->>'source') FROM jsonb_array_elements(NEW.sources) j)<>jsonb_array_length(NEW.sources) THEN RAISE EXCEPTION 'S6 duplicate source';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.sources) a JOIN jsonb_array_elements(NEW.sources) b ON (a->>'importId')::uuid=(b->>'importId')::uuid WHERE a->>'source'='GA4_LANDING_CURRENT_CSV' AND b->>'source'='GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c distinct GA4 imports required';END IF;
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 FOR item IN SELECT j FROM jsonb_array_elements(NEW.sources) j ORDER BY j->>'source' LOOP
  IF jsonb_typeof(item)<>'object' OR (SELECT count(*) FROM jsonb_object_keys(item))<>2 OR NOT item ?& ARRAY['source','importId'] OR jsonb_typeof(item->'source')<>'string' OR jsonb_typeof(item->'importId')<>'string' THEN RAISE EXCEPTION 'S6 invalid source selection';END IF;
  snapshots:=snapshots||jsonb_build_array(s6_source_data(NEW.workspace_id,NEW.project_id,NEW.config_version_id,item->>'source',(item->>'importId')::uuid,NEW.created_at,NEW.max_age_days)->'source');
 END LOOP;
 NEW.sources:=snapshots;
 NEW.evaluator_revision:=CASE WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6e_new_rule(j)) OR EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source'='CANONRY_GRAPH') THEN 'stored-import-evaluator-v5' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements_text(NEW.rule_ids) j WHERE s6d_new_rule(j)) THEN 'stored-import-evaluator-v4' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source' IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV')) THEN 'stored-import-evaluator-v3' WHEN EXISTS(SELECT 1 FROM jsonb_array_elements(snapshots) j WHERE j->>'source'='GSC_PAGE_CSV') THEN 'stored-import-evaluator-v2' ELSE 'stored-import-evaluator-v1' END;
 SELECT jsonb_agg(j ORDER BY j#>>'{}') INTO NEW.rule_ids FROM jsonb_array_elements(NEW.rule_ids) j;
 SELECT coalesce(jsonb_agg(j ORDER BY j#>>'{}'),'[]') INTO NEW.important_url_sha256 FROM jsonb_array_elements(NEW.important_url_sha256) j;
 IF NEW.evaluator_revision='stored-import-evaluator-v5' THEN NEW.graph_policies:=s6e_policies(NEW.graph_policies,NEW.rule_ids);
 ELSIF NEW.graph_policies<>'[]'::jsonb OR jsonb_array_length(NEW.sources)>8 THEN RAISE EXCEPTION 'S6e graph-only policy revision required';END IF;
 NEW.plan_hash:=encode(sha256(convert_to((jsonb_build_object('mode','STORED_IMPORT_ONLY','evaluatorRevision',NEW.evaluator_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'planId',NEW.id,'createdBy',NEW.created_by,'configVersionId',NEW.config_version_id,'catalogVersionId',NEW.catalog_version,'createdEpoch',extract(epoch FROM NEW.created_at),'expiresEpoch',extract(epoch FROM NEW.expires_at),'ruleIds',NEW.rule_ids,'sources',NEW.sources,'maxAgeDays',NEW.max_age_days,'importantUrlSha256',NEW.important_url_sha256)||CASE WHEN NEW.evaluator_revision='stored-import-evaluator-v5' THEN jsonb_build_object('graphPolicies',NEW.graph_policies) ELSE '{}'::jsonb END)::text,'UTF8')),'hex');
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s6_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE src jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT * INTO p FROM s6_stored_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR p.evaluator_revision NOT IN ('stored-import-evaluator-v1','stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.created_by<>p.created_by OR NEW.plan_hash<>p.plan_hash OR p.expires_at<=clock_timestamp() OR p.config_version_id IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(NEW.workspace_id,NEW.project_id)) THEN RAISE EXCEPTION 'S6 stale/unapproved plan';END IF;
 IF p.evaluator_revision='stored-import-evaluator-v5' THEN
  FOR src IN SELECT j FROM jsonb_array_elements(p.sources) j LOOP
   IF s6_source_data(p.workspace_id,p.project_id,p.config_version_id,src->>'source',(src->>'importId')::uuid,p.created_at,p.max_age_days)->'source' IS DISTINCT FROM src THEN RAISE EXCEPTION 'S6e immutable source mismatch';END IF;
  END LOOP;
 END IF;
 NEW.created_at:=clock_timestamp();NEW.finished_at:=NEW.created_at;NEW.creation_txid:=pg_current_xact_id();
 NEW.request_sha256:=encode(sha256(convert_to(jsonb_build_object('planId',p.id,'planHash',p.plan_hash)::text,'UTF8')),'hex');RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s6_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE p s6_stored_plan%ROWTYPE;DECLARE s jsonb;DECLARE payload jsonb;DECLARE arr jsonb;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT j INTO s FROM jsonb_array_elements(p.sources) j WHERE j->>'source'=NEW.source AND (j->>'importId')::uuid=NEW.import_id;
 IF NOT FOUND OR NEW.normalized_sha256<>s->>'normalizedSha256' THEN RAISE EXCEPTION 'S6 unbound evidence';END IF;
 payload:=s6_source_data(NEW.workspace_id,NEW.project_id,p.config_version_id,NEW.source,NEW.import_id,p.created_at,p.max_age_days,false)->'receipt';
 IF NEW.source='CANONRY_GRAPH' THEN
  IF p.evaluator_revision<>'stored-import-evaluator-v5' OR s->>'freshness'<>'FRESH' OR NEW.kind NOT IN ('PAGE','EDGE') THEN RAISE EXCEPTION 'S6e invalid graph evidence';END IF;
  arr:=CASE NEW.kind WHEN 'PAGE' THEN payload->'pages' ELSE payload->'edges' END;
 ELSIF NEW.source='GSC_PAGE_CSV' THEN
  IF p.evaluator_revision NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6b manual evidence requires v2';END IF;
  IF NEW.kind='SUMMARY' AND NEW.ordinal IS NULL THEN RETURN NEW;
  ELSIF NEW.kind='PAGE' THEN arr:=payload->'rows';
  ELSE RAISE EXCEPTION 'S6b invalid manual evidence kind';END IF;
 ELSIF NEW.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
  IF p.evaluator_revision NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') THEN RAISE EXCEPTION 'S6c manual evidence requires v3';END IF;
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
DECLARE p s6_stored_plan%ROWTYPE;DECLARE ev jsonb;DECLARE n int;DECLARE e s6_stored_evidence%ROWTYPE;DECLARE src jsonb;DECLARE data jsonb;DECLARE row_data jsonb;DECLARE page_hashes text[]:='{}';DECLARE issue_hashes text[]:='{}';DECLARE witnessed boolean:=false;DECLARE manual_hashes text[]:='{}';DECLARE candidate_hashes text[]:='{}';DECLARE manual_present boolean:=false;DECLARE current_rows jsonb:='{}';DECLARE baseline_rows jsonb:='{}';DECLARE curr jsonb;DECLARE base jsonb;DECLARE k text;DECLARE lower_found boolean:=false;DECLARE query_present boolean:=false;DECLARE eligible_count int:=0;DECLARE lower_count int:=0;DECLARE kept_lower_count int:=0;DECLARE current_payload jsonb;DECLARE baseline_payload jsonb;DECLARE compatible boolean:=false;DECLARE expected jsonb;DECLARE actual_refs jsonb;
BEGIN
 p:=s6_child_plan(NEW.workspace_id,NEW.project_id,NEW.run_id);
 IF NEW.catalog_version<>p.catalog_version OR NOT p.rule_ids ? NEW.rule_id THEN RAISE EXCEPTION 'S6 rule not selected';END IF;
 IF NOT s1_fixture_code_list_valid(NEW.reason_codes,1,32,'^[A-Z0-9_]{1,64}$') OR NOT s1_fixture_code_list_valid(NEW.missing_sources,0,32,'^[A-Z0-9_.-]{1,64}$') OR jsonb_array_length(NEW.reason_codes)<1 OR jsonb_typeof(NEW.evidence_ids)<>'array' OR jsonb_array_length(NEW.evidence_ids)>100 OR (SELECT count(DISTINCT value) FROM jsonb_array_elements_text(NEW.evidence_ids))<>jsonb_array_length(NEW.evidence_ids) OR NEW.matched_evidence_count<>jsonb_array_length(NEW.evidence_ids)+NEW.omitted_evidence_count THEN RAISE EXCEPTION 'S6 invalid result shape';END IF;
 n:=jsonb_array_length(NEW.evidence_ids);
 IF NOT (s6_supported_rule(NEW.rule_id) OR (p.evaluator_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='M-X7') OR (p.evaluator_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id IN ('N-07','N-11')) OR (p.evaluator_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id)) OR (p.evaluator_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id))) THEN
  IF NEW.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR n<>0 OR NEW.matched_evidence_count<>0 THEN RAISE EXCEPTION 'S6 unsupported verdict';END IF;
 ELSIF NEW.status<>'COMPLETED' THEN RAISE EXCEPTION 'S6 supported result status';END IF;
 IF NEW.verdict IN ('FAIL','PARTIAL') AND n=0 OR NEW.verdict='NO_DATA' AND (n<>0 OR NEW.matched_evidence_count<>0) THEN RAISE EXCEPTION 'S6 evidence completeness';END IF;
 IF p.evaluator_revision='stored-import-evaluator-v5' AND s6e_new_rule(NEW.rule_id) THEN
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v4','stored-import-evaluator-v5') AND s6d_new_rule(NEW.rule_id) THEN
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
  IF e.source='CANONRY_GRAPH' THEN RAISE EXCEPTION 'S6e graph evidence isolated to selected graph rule';END IF;
  IF NEW.rule_id='N-07' AND e.source<>'GSC_QUERY_CSV' OR NEW.rule_id='N-11' AND e.source NOT IN ('GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN RAISE EXCEPTION 'S6c incompatible rule evidence';END IF;
  IF e.source IN ('GSC_QUERY_CSV','GA4_LANDING_CURRENT_CSV','GA4_LANDING_BASELINE_CSV') THEN
   IF p.evaluator_revision NOT IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('A-16','N-07','N-11') THEN RAISE EXCEPTION 'S6c unverified manual evidence cannot support this result';END IF;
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
   IF p.evaluator_revision NOT IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') OR NEW.verdict<>'PARTIAL' OR NEW.rule_id NOT IN ('M-X7','M-06','M-34','M-35','A-16') THEN RAISE EXCEPTION 'S6b unverified manual evidence cannot support this result';END IF;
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
  ELSIF p.evaluator_revision IN ('stored-import-evaluator-v2','stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.verdict='PARTIAL' AND NEW.rule_id IN ('M-34','M-35') AND e.kind='ISSUE' AND e.source IN ('CRAWLSEO','OPENSEO') THEN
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-07' THEN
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
 IF p.evaluator_revision IN ('stored-import-evaluator-v3','stored-import-evaluator-v4','stored-import-evaluator-v5') AND NEW.rule_id='N-11' THEN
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
