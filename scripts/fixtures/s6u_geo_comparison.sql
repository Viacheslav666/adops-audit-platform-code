-- SYNTHETIC TEST FIXTURE ONLY. Disposable loopback Compose test database, never production.
-- No transport, raw provider responses, role grants, trigger/RLS disabling, or runtime changes.
-- V016 synthetic normalized receipts go through normal queue/claim/intents/responses/result/completion.
-- V031 plan and sample use the same scoped independent derive/proof/triggers as normal registration.
\set ON_ERROR_STOP on
BEGIN;
SELECT set_config('adops.workspace_id', :'workspace', true) AS w,
 set_config('adops.s6u_fixture_project', :'project', true) AS p,
 set_config('adops.s6u_fixture_config', :'config', true) AS c,
 set_config('adops.s6u_fixture_owner', :'owner', true) AS o,
 set_config('adops.s6u_fixture_token', :'fixture_token', true) AS t,
 set_config('adops.s6u_fixture_sample', :'sample_id', true) AS s,
 set_config('adops.s6u_fixture_equal_sample', :'equal_sample_id', true) AS se,
 set_config('adops.s6u_fixture_zero_sample', :'zero_sample_id', true) AS sz,
 set_config('adops.s6u_fixture_missing_sample', :'missing_sample_id', true) AS sm \gset
DO $fixture$
DECLARE
 w uuid:=current_setting('adops.workspace_id')::uuid;
 p uuid:=current_setting('adops.s6u_fixture_project')::uuid;
 cfg uuid:=current_setting('adops.s6u_fixture_config')::uuid;
 actor text:=current_setting('adops.s6u_fixture_owner');
 sample1 uuid:=current_setting('adops.s6u_fixture_sample')::uuid;
 sample2 uuid:=current_setting('adops.s6u_fixture_equal_sample')::uuid;
 sample3 uuid:=current_setting('adops.s6u_fixture_zero_sample')::uuid;
 sample4 uuid:=current_setting('adops.s6u_fixture_missing_sample')::uuid;
 conn uuid:=gen_random_uuid(); prompt uuid:=gen_random_uuid();
 binding text:=s6_geo_sha('S6U synthetic fixture binding '||conn::text);
 org text:='s6u-fixture-org'; brand text:='s6u-fixture-brand';
 i uuid; run_id uuid; ri uuid; ids uuid[]:='{}';
 ep text; idx int; source_no int; sample_no int;
 request_sha text; raw_text text; raw_sha text; fetched timestamptz;
 day_start timestamptz:=((date_trunc('day',clock_timestamp() AT TIME ZONE 'UTC')-interval '1 day') AT TIME ZONE 'UTC');
 observed timestamptz:=day_start+interval '12 hours';
 age_seconds bigint; sources jsonb; receipt jsonb; citations jsonb;
 known_country text; model_name text; provider_name text; text_retained boolean; mention boolean;
 pl s6_geo_sample_plan%ROWTYPE; actual_plan s6_geo_sample_plan%ROWTYPE;
 sample_id uuid; left_ids jsonb; right_ids jsonb; right_n int; right_d int;
BEGIN
 IF current_setting('adops.s6u_fixture_token')<>'S6U_LOCAL_SYNTHETIC_ONLY'
 OR (current_database(),current_user) NOT IN (('adops_ci','adops_ci'),('adops','adops_dev'))
 OR inet_client_addr() IS NOT NULL OR actor<>'fixture-owner'
 OR w<>'d5c0b9d8-4a56-37cd-bc1b-6d0c1306575b'::uuid OR cardinality(ARRAY(SELECT DISTINCT x FROM unnest(ARRAY[sample1,sample2,sample3,sample4]) AS t(x)))<>4
 OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=w AND principal=actor AND role='OWNER')
 OR NOT EXISTS(SELECT 1 FROM s1_project a JOIN s1_config b
    ON (b.workspace_id,b.project_id,b.id)=(a.workspace_id,a.id,a.current_config_id)
    WHERE (a.workspace_id,a.id,a.current_config_id)=(w,p,cfg)
    AND a.name ~ '^UI-S6u-[0-9]+$' AND b.payload->>'siteUrl'='https://example.com/')
 OR EXISTS(SELECT 1 FROM s6_geo_sample WHERE workspace_id=w AND project_id=p)
 THEN RAISE EXCEPTION 'S6U fixture scope refused'; END IF;
 PERFORM set_config('adops.elmo_enabled','on',true);
 PERFORM set_config('adops.elmo_binding_sha256',binding,true);
 PERFORM set_config('adops.geo_actor',actor,true);
 PERFORM set_config('adops.geo_binding',jsonb_build_object('connectorId',conn,'bindingRevision',binding,
   'providerOrganizationId',org,'providerBrandId',brand,'providerPromptId',prompt,'expectedDomain','example.com')::text,true);
 FOR source_no IN 1..8 LOOP
  i:=gen_random_uuid(); run_id:=gen_random_uuid(); ids:=array_append(ids,i);
  sources:='[]'; idx:=0; age_seconds:=NULL;
  known_country:='US';
  model_name:=CASE WHEN source_no<4 THEN 'chatgpt' ELSE 'claude' END;
  provider_name:='openai-api'; -- Same reported channel label, not a verified acquisition channel.
  text_retained:=source_no<>3; mention:=source_no IN (1,4,5,6);
  citations:=CASE WHEN mention THEN jsonb_build_array(jsonb_build_object(
   'urlSha256',s6_geo_sha('https://example.com/fixture'),'domainSha256',s6_geo_sha('example.com'),
   'sameDomain',true,'citationIndex',1,'titlePresent',false)) ELSE '[]'::jsonb END;
  INSERT INTO s3_elmo_import(workspace_id,project_id,id,connector_id,binding_sha256,config_version_id,
   provider_organization_id,provider_brand_id,provider_prompt_id,expected_domain,provider_run_id,source_version,
   created_by,idem_key,request_sha256,status,attempt)
  VALUES(w,p,i,conn,binding,cfg,org,brand,prompt,'example.com',run_id,'v0.8.2',actor,gen_random_uuid()::text,repeat('0',64),'QUEUED',0);
  UPDATE s3_elmo_import SET status='RUNNING' WHERE (workspace_id,project_id,id)=(w,p,i);
  FOREACH ep IN ARRAY ARRAY['ME','BRAND','RUN','BRAND_RECHECK'] LOOP
   idx:=idx+1;ri:=gen_random_uuid();
   request_sha:=s6_geo_sha('GET '||(CASE ep WHEN 'ME' THEN '/api/v1/me'
    WHEN 'RUN' THEN '/api/v1/prompts/'||prompt::text||'/runs/'||run_id::text ELSE '/api/v1/brands/'||brand END));
   -- Only deterministic local synthetic bytes; not an actual provider body or native receipt preimage.
   raw_text:='S6U synthetic fixture '||run_id::text||' '||ep;
   raw_sha:=s6_geo_sha(raw_text);
   INSERT INTO s3_elmo_intent(workspace_id,project_id,import_id,id,attempt,sequence,endpoint,connector_id,binding_sha256,
    request_sha256,method,reserved_body_bytes,timeout_ms,deadline_at)
   VALUES(w,p,i,ri,1,idx,ep,conn,binding,request_sha,'GET',4096,10000,clock_timestamp()+interval '10 seconds');
   fetched:=clock_timestamp();
   INSERT INTO s3_elmo_response(workspace_id,project_id,import_id,intent_id,outcome,raw_response_sha256,raw_response_bytes,observed_at)
   VALUES(w,p,i,ri,'COMPLETE',raw_sha,octet_length(raw_text),fetched);
   sources:=sources||jsonb_build_array(jsonb_build_object('endpoint',ep,'requestSha256',request_sha,
    'rawResponseSha256',raw_sha,'rawResponseBytes',octet_length(raw_text),'fetchedAt',s6_geo_iso(fetched)));
   IF ep='RUN' THEN age_seconds:=floor(extract(epoch FROM fetched-observed))::bigint; END IF;
  END LOOP;
  receipt:=jsonb_build_object('workspaceId',w,'projectId',p,'connectorId',conn,'runId',i,
   'sourceVersion','v0.8.2','revision','elmo-run-v2-relative-sha','providerOrganizationId',org,
   'providerBrandId',brand,'providerPromptId',prompt,'sources',sources,
   'observation',jsonb_build_object('providerRunId',run_id,'observedAt',s6_geo_iso(observed),
    'ageSeconds',age_seconds,'model',model_name,'modelSha256',s6_geo_sha(model_name),
    'provider',provider_name,'providerSha256',s6_geo_sha(provider_name),'webSearchEnabled',true,
    'country',known_country,'brandMentioned',mention,'competitorsMentionedSha256','[]'::jsonb,
    'judgeState','UNAVAILABLE_LEGACY','brandAssessment',NULL,'competitorAssessments','[]'::jsonb,
    'answerState',CASE WHEN text_retained THEN 'TEXT_RETAINED' ELSE 'NO_EXTRACTED_TEXT' END,
    'answerSha256',CASE WHEN text_retained THEN s6_geo_sha('synthetic answer') ELSE NULL END,
    'answerChars',CASE WHEN text_retained THEN length('synthetic answer') ELSE NULL END,
    'webQueriesSha256','[]'::jsonb,'citations',citations));
  INSERT INTO s3_elmo_result(workspace_id,project_id,import_id,attempt,connector_id,binding_sha256,receipt,normalized_sha256,authorizes_metric_pass)
  VALUES(w,p,i,1,conn,binding,receipt,repeat('0',64),false);
  UPDATE s3_elmo_import SET status='COMPLETED' WHERE (workspace_id,project_id,id)=(w,p,i);
 END LOOP;
 -- Four independent committed samples with real V031 proofs:
 -- positive (1/2 vs 3/4), equal (1/2 vs 1/2), zero side (1/2 vs 0/2),
 -- and missing declarations (same positive fractions, but metadata absent).
 FOR sample_no IN 1..4 LOOP
  sample_id:=(ARRAY[sample1,sample2,sample3,sample4])[sample_no];
  SELECT jsonb_agg(t.id ORDER BY t.id) INTO left_ids FROM unnest(ids[1:3]) AS t(id);
  SELECT jsonb_agg(t.id ORDER BY t.id) INTO right_ids FROM unnest(
    CASE sample_no WHEN 2 THEN ARRAY[ids[4],ids[7]] WHEN 3 THEN ARRAY[ids[7],ids[8]] ELSE ids[4:7] END) AS t(id);
  right_n:=CASE sample_no WHEN 2 THEN 1 WHEN 3 THEN 0 ELSE 3 END;
  right_d:=CASE WHEN sample_no IN (2,3) THEN 2 ELSE 4 END;
  pl.workspace_id:=w;pl.project_id:=p;pl.id:=gen_random_uuid();pl.owner_principal:=actor;
  pl.config_version_id:=cfg;pl.catalog_version_id:='2026-12-23-v1';pl.connector_id:=conn;pl.binding_sha256:=binding;
  pl.provider_organization_id:=org;pl.provider_brand_id:=brand;pl.provider_prompt_id:=prompt;pl.expected_domain:='example.com';
  pl.window_start:=day_start;pl.window_end:=day_start+interval '24 hours';
  pl.planned_at:=clock_timestamp();pl.expires_at:=pl.planned_at+interval '15 minutes';
  pl.declarations:=jsonb_build_object('expectedPromptId',prompt,
   'declaredPromptTextSha256',CASE WHEN sample_no<>4 THEN s6_geo_sha('S6U synthetic declaration prompt') ELSE NULL END,
   'declaredLanguage',CASE WHEN sample_no<>4 THEN 'en' ELSE NULL END,
   'declaredBrandDictionarySha256',CASE WHEN sample_no<>4 THEN s6_geo_sha('S6U synthetic declaration dictionary') ELSE NULL END);
  pl.cells:=jsonb_build_array(
   jsonb_build_object('key',jsonb_build_object('model','chatgpt','provider','openai-api','country','US','webSearchEnabled',true),
    'expectedCount',3,'selectedImportIds',left_ids),
   jsonb_build_object('key',jsonb_build_object('model','claude','provider','openai-api','country','US','webSearchEnabled',true),
    'expectedCount',right_d,'selectedImportIds',right_ids));
  pl.preview_result:=s6_geo_derive(pl);pl.plan_sha256:=repeat('0',64);
  IF pl.preview_result#>'{cells,0,observedMentionRate}' IS DISTINCT FROM s6_geo_ratio(1,2)
  OR pl.preview_result#>'{cells,1,observedMentionRate}' IS DISTINCT FROM s6_geo_ratio(right_n,right_d)
  OR pl.preview_result#>'{cells,0,observedOwnDomainCitationRate}' IS DISTINCT FROM s6_geo_ratio(1,2)
  OR pl.preview_result#>'{cells,1,observedOwnDomainCitationRate}' IS DISTINCT FROM s6_geo_ratio(right_n,right_d)
  OR pl.preview_result#>'{cells,0,eligibleCount}' IS DISTINCT FROM '2'::jsonb
  OR pl.preview_result#>'{cells,0,selectedCount}' IS DISTINCT FROM '3'::jsonb
  OR pl.preview_result#>'{cells,1,eligibleCount}' IS DISTINCT FROM to_jsonb(right_d)
  THEN RAISE EXCEPTION 'S6U synthetic cohort failed expected proof'; END IF;
  INSERT INTO s6_geo_sample_plan SELECT (pl).* RETURNING * INTO actual_plan;
  INSERT INTO s6_geo_sample(workspace_id,project_id,id,plan_id,owner_principal,plan_sha256,idem_key,result,result_sha256)
  VALUES(w,p,sample_id,actual_plan.id,actor,actual_plan.plan_sha256,gen_random_uuid()::text,actual_plan.preview_result,repeat('0',64));
 END LOOP;
END $fixture$;
-- Deferred V016 result/completion/event constraints still execute at COMMIT.
COMMIT;
\echo :sample_id
\echo :equal_sample_id
\echo :zero_sample_id
\echo :missing_sample_id
