-- SYNTHETIC TEST FIXTURE ONLY. Run exclusively in disposable local CI PostgreSQL.
-- No provider requests, no disabled guards, no role grants. Caller owns project named V044 Synthetic Fixture*
-- with siteUrl https://example.com/; explicit IDs and owner are derived from local test API.
\set ON_ERROR_STOP on
\if :{?fixture_variant}
\else
\set fixture_variant fresh
\endif
BEGIN;
SELECT set_config('adops.workspace_id', :'workspace', true) AS w,
 set_config('adops.canonry_enabled','on',true) AS g,
 set_config('adops.canonry_binding_sha256',repeat('a',64),true) AS b,
 set_config('adops.v044_fixture_project',:'project',true) AS p,
 set_config('adops.v044_fixture_config',:'config',true) AS c,
 set_config('adops.v044_fixture_owner',:'owner',true) AS o,
 set_config('adops.v044_fixture_import',:'import_id',true) AS i,
 set_config('adops.v044_fixture_token',:'fixture_token',true) AS t,
 set_config('adops.v044_fixture_variant',:'fixture_variant',true) AS v \gset
DO $fixture$
DECLARE w uuid:=current_setting('adops.workspace_id')::uuid;p uuid:=current_setting('adops.v044_fixture_project')::uuid;c uuid:=current_setting('adops.v044_fixture_config')::uuid;
 actor text:=current_setting('adops.v044_fixture_owner'); variant text:=current_setting('adops.v044_fixture_variant'); i uuid:=current_setting('adops.v044_fixture_import')::uuid;conn uuid:=gen_random_uuid();binding text:=repeat('a',64); provider_run text:=CASE WHEN variant='forged-numeric' THEN '789' ELSE 'fixture-run-'||i::text END; fixture_project_id text:=CASE WHEN variant='forged-numeric' THEN '123' ELSE 'fixture-project' END; fixture_project_name text:=CASE WHEN variant='forged-numeric' THEN '456' ELSE 'fixture-project' END;
 endpoints text[]:=ARRAY['PROJECT','SCORE','CRAWL','PAGES','ISSUES','PROJECT_RECHECK'];idx int:=0; ep text;ri uuid;request_sha text;raw_sha text;captured timestamptz;
 fetched text;observation text;
 sources jsonb:='[]';issues jsonb:='[]';receipt jsonb;factors text[]:=ARRAY['agent-skill-exposure','eeat-signals','content-extractability'];
 codes text[]:=ARRAY['agent-skill-exposure.forms.weak','eeat-signals.author.missing','content-extractability.direct-answer.none'];types text[]:=ARRAY['MISSING','MISSING','INFO'];
 code text;factor text;typ text;disp text;issue_sha text;page_sha text:=encode(sha256(convert_to('https://example.com/','UTF8')),'hex');
BEGIN
 observation:=to_char((date_trunc('second',clock_timestamp())-CASE variant WHEN 'stale' THEN interval '40 days' ELSE interval '60 seconds' END) AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS"Z"');
 IF variant NOT IN ('fresh','stale','old-engine','forged-label','forged-numeric') OR current_setting('adops.v044_fixture_token')<>'V044_LOCAL_SYNTHETIC_ONLY' OR NOT EXISTS(
  SELECT 1 FROM s1_project a JOIN s1_config b ON (b.workspace_id,b.project_id,b.id)=(a.workspace_id,a.id,a.current_config_id)
  WHERE (a.workspace_id,a.id,a.current_config_id)=(w,p,c) AND a.name LIKE 'V044 Synthetic Fixture%' AND b.payload->>'siteUrl'='https://example.com/'
 ) THEN RAISE EXCEPTION 'V044 fixture scope refused';END IF;
 INSERT INTO s3_canonry_import(workspace_id,project_id,id,connector_id,binding_sha256,config_version_id,provider_project_id,provider_project_name,expected_domain,provider_run_id,source_version,created_by,idem_key,request_sha256,status,attempt)
 VALUES(w,p,i,conn,binding,c,fixture_project_id,fixture_project_name,'example.com',provider_run,'v7.200.0',actor,gen_random_uuid()::text,binding,'QUEUED',0);
 UPDATE s3_canonry_import SET status='RUNNING' WHERE (workspace_id,project_id,id)=(w,p,i);
 FOREACH ep IN ARRAY endpoints LOOP
  idx:=idx+1;ri:=gen_random_uuid();
  request_sha:=encode(sha256(convert_to('V044 synthetic request '||ep,'UTF8')),'hex');
  raw_sha:=encode(sha256(convert_to('V044 synthetic response '||ep,'UTF8')),'hex');
  INSERT INTO s3_canonry_intent(workspace_id,project_id,import_id,id,attempt,sequence,endpoint,connector_id,binding_sha256,request_sha256,method,reserved_body_bytes,timeout_ms,deadline_at)
  VALUES(w,p,i,ri,1,idx,ep,conn,binding,request_sha,'GET',4096,10000,clock_timestamp()+interval '10 seconds');
  captured:=clock_timestamp();
  INSERT INTO s3_canonry_response(workspace_id,project_id,import_id,intent_id,outcome,raw_response_sha256,raw_response_bytes,observed_at)
  VALUES(w,p,i,ri,'COMPLETE',raw_sha,100,captured);
  fetched:=regexp_replace(regexp_replace(to_char(clock_timestamp() AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US'),'\.000000$',''),'(\.[0-9]{3})000$','\1')||'Z';
  sources:=sources||jsonb_build_array(jsonb_build_object('endpoint',ep,'requestSha256',request_sha,'rawResponseSha256',raw_sha,'rawResponseBytes',100,'fetchedAt',fetched));
 END LOOP;
 FOR idx IN 1..3 LOOP
  code:=codes[idx];factor:=factors[idx];typ:=types[idx];disp:=CASE typ WHEN 'MISSING' THEN 'ACTIONABLE' ELSE 'INFORMATIONAL' END;
  issue_sha:=encode(sha256(convert_to('page-issue:'||encode(sha256(convert_to(format('["page-finding-v1","%s","%s","%s"]',factor,code,lower(typ COLLATE "C")),'UTF8')),'hex'),'UTF8')),'hex');
  IF variant='forged-label' AND idx=1 THEN issue_sha:=repeat('f',64);END IF;
  issues:=issues||jsonb_build_array(jsonb_build_object('idSha256',issue_sha,'stableIdentity',true,'code',code,'source','PAGE_FINDING','severity',NULL,'factorId',factor,'findingType',typ,'disposition',disp,'affectedPages',1,'exampleUrlSha256',jsonb_build_array(page_sha),'examplesTruncated',false));
 END LOOP;
 fetched:=regexp_replace(regexp_replace(to_char(clock_timestamp() AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US'),'\.000000$',''),'(\.[0-9]{3})000$','\1')||'Z';
 receipt:=jsonb_build_object('workspaceId',w,'projectId',p,'connectorId',conn,'runId',i,'sourceVersion','v7.200.0','revision','canonry-readiness-v1','providerProjectId',CASE WHEN variant='forged-numeric' THEN to_jsonb(123) ELSE to_jsonb(fixture_project_id) END,'providerProjectName',CASE WHEN variant='forged-numeric' THEN to_jsonb(456) ELSE to_jsonb(fixture_project_name) END,'providerRunId',CASE WHEN variant='forged-numeric' THEN to_jsonb(789) ELSE to_jsonb(provider_run) END,'runStatus','COMPLETED','fetchedAt',fetched,
  'score',jsonb_build_object('hasData',true,'aggregateScore',30,'auditedAt',observation,'pagesDiscovered',1,'pagesAudited',1,'pagesSkipped',0,'pagesErrored',0,'historicalDomainVerified',true),
  'crawl',jsonb_build_object('hasCrawlData',true,'complete',true,'termination','complete','detailsAvailable',true,'schemaVersion','2.0','engineVersion',CASE variant WHEN 'old-engine' THEN '8.0.0' ELSE '8.2.0' END,'pagesDiscovered',1,'pagesFetched',1,'pagesEligible',1,'findings',3,'inventoryTotal',1),
  'pageCoverage',jsonb_build_object('state','COMPLETE_RETAINED','total',1,'returned',1),
  'pages',jsonb_build_array(jsonb_build_object('nodeKeySha256',encode(sha256(convert_to('fixture-node','UTF8')),'hex'),'urlSha256',page_sha,'sameDomain',true,'fetchState','html','httpStatus',200,'indexabilityState','indexable','auditState','success','auditScore',30,'inventoryEligible',true,'healthState','healthy','healthReason',NULL,'canonicalSameUrl',false)),
  'issueListCoverage',jsonb_build_object('state','COMPLETE_RETAINED','total',3,'returned',3),
  'issueCoverage',jsonb_build_object('state','AVAILABLE','pageFindings','AVAILABLE','crossPage','AVAILABLE','auditedPages',1,'pagesWithFindingEvidence',1,'pagesWithoutFindingEvidence',0,'omittedFindings',0,'attemptIdSha256',encode(sha256(convert_to('fixture-attempt','UTF8')),'hex'),'observedAt',observation),
  'issues',issues,'sources',sources);
 INSERT INTO s3_canonry_result(workspace_id,project_id,import_id,attempt,connector_id,binding_sha256,receipt,normalized_sha256,authorizes_metric_pass)
 VALUES(w,p,i,1,conn,binding,receipt,binding,false);
 UPDATE s3_canonry_import SET status='COMPLETED' WHERE (workspace_id,project_id,id)=(w,p,i);
END $fixture$;
-- Deferred V013 proof fires before the transaction completes.
COMMIT;
\echo :import_id
