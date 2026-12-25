-- S6f: immutable local sample of existing Elmo V016 receipts only; no provider dispatch.
CREATE TABLE s6_geo_sample_plan (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,owner_principal text NOT NULL,
 config_version_id uuid NOT NULL,catalog_version_id text NOT NULL REFERENCES catalog_version(version) CHECK(catalog_version_id='2026-12-23-v1'),
 connector_id uuid NOT NULL,binding_sha256 varchar(64) NOT NULL CHECK(binding_sha256~'^[0-9a-f]{64}$'),
 provider_organization_id varchar(128) NOT NULL CHECK(provider_organization_id~'^[A-Za-z0-9_-]{1,128}$'),
 provider_brand_id varchar(128) NOT NULL CHECK(provider_brand_id~'^[A-Za-z0-9_-]{1,128}$'),provider_prompt_id uuid NOT NULL,
 expected_domain varchar(253) NOT NULL CHECK(s2_public_name_shape(expected_domain)),
 window_start timestamptz NOT NULL,window_end timestamptz NOT NULL,planned_at timestamptz NOT NULL,expires_at timestamptz NOT NULL,
 declarations jsonb NOT NULL,cells jsonb NOT NULL,preview_result jsonb NOT NULL,
 plan_sha256 varchar(64) NOT NULL CHECK(plan_sha256~'^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal),
 CHECK(isfinite(window_start) AND isfinite(window_end) AND isfinite(planned_at) AND window_start<window_end AND window_end-window_start<=interval '90 days' AND window_end<=planned_at),
 CHECK(expires_at=planned_at+interval '15 minutes')
);
CREATE TABLE s6_geo_sample_selection (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,plan_id uuid NOT NULL,cell_position int NOT NULL CHECK(cell_position BETWEEN 1 AND 8),
 import_id uuid NOT NULL,provider_run_id uuid NOT NULL,normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256~'^[0-9a-f]{64}$'),
 selected jsonb NOT NULL,
 PRIMARY KEY(workspace_id,plan_id,import_id),UNIQUE(workspace_id,plan_id,provider_run_id),
 FOREIGN KEY(workspace_id,project_id,plan_id) REFERENCES s6_geo_sample_plan(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_elmo_import(workspace_id,project_id,id)
);
CREATE TABLE s6_geo_sample (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,plan_id uuid NOT NULL,owner_principal text NOT NULL,
 plan_sha256 varchar(64) NOT NULL CHECK(plan_sha256~'^[0-9a-f]{64}$'),idem_key varchar(128) NOT NULL CHECK(idem_key~'^[A-Za-z0-9._:-]{16,128}$'),
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),result jsonb NOT NULL,result_sha256 varchar(64) NOT NULL CHECK(result_sha256~'^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,idem_key),UNIQUE(workspace_id,project_id,plan_id),
 FOREIGN KEY(workspace_id,project_id,plan_id) REFERENCES s6_geo_sample_plan(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal)
);
CREATE INDEX s6_geo_sample_history ON s6_geo_sample(workspace_id,project_id,created_at DESC,id);
CREATE TABLE s6_geo_sample_cell (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,sample_id uuid NOT NULL,cell_position int NOT NULL CHECK(cell_position BETWEEN 1 AND 8),
 cell_result jsonb NOT NULL,
 PRIMARY KEY(workspace_id,sample_id,cell_position),UNIQUE(workspace_id,project_id,sample_id,cell_position),
 FOREIGN KEY(workspace_id,project_id,sample_id) REFERENCES s6_geo_sample(workspace_id,project_id,id)
);
CREATE TABLE s6_geo_sample_ref (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,sample_id uuid NOT NULL,cell_position int NOT NULL CHECK(cell_position BETWEEN 1 AND 8),
 import_id uuid NOT NULL,provider_run_id uuid NOT NULL,normalized_sha256 varchar(64) NOT NULL CHECK(normalized_sha256~'^[0-9a-f]{64}$'),
 selected jsonb NOT NULL,
 PRIMARY KEY(workspace_id,sample_id,import_id),UNIQUE(workspace_id,sample_id,provider_run_id),
 FOREIGN KEY(workspace_id,project_id,sample_id,cell_position) REFERENCES s6_geo_sample_cell(workspace_id,project_id,sample_id,cell_position),
 FOREIGN KEY(workspace_id,project_id,import_id) REFERENCES s3_elmo_import(workspace_id,project_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s6_geo_sample_plan','s6_geo_sample_selection','s6_geo_sample','s6_geo_sample_cell','s6_geo_sample_ref'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'',true),'''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'',true),'''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s6_geo_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s6_geo_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
CREATE FUNCTION s6_geo_sha(v text) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT encode(sha256(convert_to(v,'UTF8')),'hex') $$;
CREATE FUNCTION s6_geo_iso(v timestamptz) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT to_char(v AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS')||
 CASE WHEN extract(microseconds FROM v)::int%1000000=0 THEN '' WHEN extract(microseconds FROM v)::int%1000=0 THEN '.'||to_char(v AT TIME ZONE 'UTC','MS') ELSE '.'||to_char(v AT TIME ZONE 'UTC','US') END||'Z'
$$;
-- Preserve exact nanosecond boundary of immutable V016 observation strings; PG timestamptz rounds to micros.
CREATE FUNCTION s6_geo_epoch_ns(v text) RETURNS numeric LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE f text;BEGIN
 IF v!~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,9})?Z$' THEN RAISE EXCEPTION 'S6f invalid stored timestamp';END IF;
 f:=substring(v FROM '\.([0-9]{1,9})Z$');
 RETURN extract(epoch FROM (left(v,19)||'Z')::timestamptz)*1000000000+coalesce(rpad(f,9,'0')::numeric,0);
END $$;
CREATE FUNCTION s6_geo_key_valid(k jsonb) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(s3d_shape(k,ARRAY['model','provider','country','webSearchEnabled'])
 AND jsonb_typeof(k->'model')='string' AND k->>'model'=ANY(ARRAY['chatgpt','claude','google-ai-mode','google-ai-overview','gemini','copilot','bing-ai-mode','perplexity','grok','mistral','deepseek','kimi','qwen','glm','meta'])
 AND jsonb_typeof(k->'provider')='string' AND k->>'provider'=ANY(ARRAY['searchapi','olostep','brightdata','oxylabs','cloro','openai-api','anthropic-api','mistral-api','gemini-api','zai-api','dataforseo','openrouter'])
 AND (k->'country'='null'::jsonb OR (jsonb_typeof(k->'country')='string' AND k->>'country'=ANY(string_to_array('AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW',' '))))
 AND jsonb_typeof(k->'webSearchEnabled')='boolean',false)
$$;
CREATE FUNCTION s6_geo_declarations_valid(d jsonb,p uuid) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(s3d_shape(d,ARRAY['expectedPromptId','declaredPromptTextSha256','declaredLanguage','declaredBrandDictionarySha256'])
 AND d->>'expectedPromptId'=p::text
 AND (d->'declaredPromptTextSha256'='null'::jsonb OR (jsonb_typeof(d->'declaredPromptTextSha256')='string' AND d->>'declaredPromptTextSha256'~'^[0-9a-f]{64}$'))
 AND (d->'declaredBrandDictionarySha256'='null'::jsonb OR (jsonb_typeof(d->'declaredBrandDictionarySha256')='string' AND d->>'declaredBrandDictionarySha256'~'^[0-9a-f]{64}$'))
 AND (d->'declaredLanguage'='null'::jsonb OR (jsonb_typeof(d->'declaredLanguage')='string' AND d->>'declaredLanguage'=ANY(string_to_array('aa ab ae af ak am an ar as av ay az ba be bg bh bi bm bn bo br bs ca ce ch co cr cs cu cv cy da de dv dz ee el en eo es et eu fa ff fi fj fo fr fy ga gd gl gn gu gv ha he hi ho hr ht hu hy hz ia id ie ig ii ik in io is it iu iw ja ji jv ka kg ki kj kk kl km kn ko kr ks ku kv kw ky la lb lg li ln lo lt lu lv mg mh mi mk ml mn mo mr ms mt my na nb nd ne ng nl nn no nr nv ny oc oj om or os pa pi pl ps pt qu rm rn ro ru rw sa sc sd se sg si sk sl sm sn so sq sr ss st su sv sw ta te tg th ti tk tl tn to tr ts tt tw ty ug uk ur uz ve vi vo wa wo xh yi yo za zh zu',' ')))),false)
$$;
CREATE FUNCTION s6_geo_current(pl s6_geo_sample_plan) RETURNS boolean LANGUAGE sql AS $$
 SELECT coalesce(current_setting('adops.geo_actor',true)=pl.owner_principal
 AND nullif(current_setting('adops.geo_binding',true),'')::jsonb=jsonb_build_object('connectorId',pl.connector_id,'bindingRevision',pl.binding_sha256,'providerOrganizationId',pl.provider_organization_id,'providerBrandId',pl.provider_brand_id,'providerPromptId',pl.provider_prompt_id,'expectedDomain',pl.expected_domain)
 AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=pl.workspace_id AND principal=pl.owner_principal AND role='OWNER')
 AND EXISTS(SELECT 1 FROM s1_project p JOIN s1_config c ON (c.workspace_id,c.project_id,c.id)=(p.workspace_id,p.id,p.current_config_id) WHERE (p.workspace_id,p.id,p.current_config_id)=(pl.workspace_id,pl.project_id,pl.config_version_id) AND substring(c.payload->>'siteUrl' FROM '^https?://([a-z0-9.-]+)/')=pl.expected_domain)
 AND EXISTS(SELECT 1 FROM catalog_version WHERE version=pl.catalog_version_id),false)
$$;
-- Source-independent cell derivation from exact completed V016 import/result joins.
CREATE FUNCTION s6_geo_select(pl s6_geo_sample_plan,k jsonb,i uuid) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE src record;q jsonb;o jsonb;f jsonb;eligible boolean;own boolean;BEGIN
 SELECT r.provider_run_id,r.finished_at,v.normalized_sha256,v.recorded_at,v.receipt INTO src
 FROM s3_elmo_import r JOIN s3_elmo_result v ON (v.workspace_id,v.project_id,v.import_id)=(r.workspace_id,r.project_id,r.id)
 JOIN s3_elmo_event e ON (e.workspace_id,e.project_id,e.import_id,e.event,e.attempt)=(r.workspace_id,r.project_id,r.id,'COMPLETED',1)
 WHERE (r.workspace_id,r.project_id,r.id)=(pl.workspace_id,pl.project_id,i)
 AND r.status='COMPLETED' AND r.attempt=1 AND r.source_version='v0.8.2' AND r.config_version_id=pl.config_version_id AND r.connector_id=pl.connector_id
 AND r.binding_sha256=pl.binding_sha256 AND r.provider_organization_id=pl.provider_organization_id AND r.provider_brand_id=pl.provider_brand_id AND r.provider_prompt_id=pl.provider_prompt_id AND r.expected_domain=pl.expected_domain
 AND v.attempt=1 AND v.connector_id=r.connector_id AND v.binding_sha256=r.binding_sha256 AND NOT v.authorizes_metric_pass
 AND v.recorded_at<=pl.planned_at AND r.finished_at<=pl.planned_at;
 IF NOT FOUND THEN RAISE EXCEPTION 'S6f selected source not current completed revision';END IF;
 q:=src.receipt;o:=q->'observation';f:=q->'sources'->2;
 IF s6_geo_sha(jsonb_build_object('bindingSha256',pl.binding_sha256,'receipt',q,'authorizesMetricPass',false)::text)<>src.normalized_sha256
 OR ROW(q->>'workspaceId',q->>'projectId',q->>'runId',q->>'connectorId',q->>'providerOrganizationId',q->>'providerBrandId',q->>'providerPromptId',q->>'sourceVersion',q->>'revision',o->>'providerRunId')
 IS DISTINCT FROM ROW(pl.workspace_id::text,pl.project_id::text,i::text,pl.connector_id::text,pl.provider_organization_id::text,pl.provider_brand_id::text,pl.provider_prompt_id::text,'v0.8.2','elmo-run-v2-relative-sha',src.provider_run_id::text)
 OR k IS DISTINCT FROM jsonb_build_object('model',o->'model','provider',o->'provider','country',o->'country','webSearchEnabled',o->'webSearchEnabled')
 OR o->>'modelSha256'<>s6_geo_sha(k->>'model') OR o->>'providerSha256'<>s6_geo_sha(k->>'provider')
 OR s6_geo_epoch_ns(o->>'observedAt')<extract(epoch FROM pl.window_start)*1000000000
 OR s6_geo_epoch_ns(o->>'observedAt')>=extract(epoch FROM pl.window_end)*1000000000
 OR f->>'endpoint' IS DISTINCT FROM 'RUN' OR s6_geo_epoch_ns(o->>'observedAt')>s6_geo_epoch_ns(f->>'fetchedAt')
 OR EXISTS(SELECT 1 FROM jsonb_array_elements(q->'sources') s WHERE (s->>'rawResponseBytes')::int<1 OR s6_geo_epoch_ns(s->>'fetchedAt')>extract(epoch FROM src.recorded_at)*1000000000)
 OR (SELECT sum((s->>'rawResponseBytes')::int) FROM jsonb_array_elements(q->'sources') s)>4194304 THEN RAISE EXCEPTION 'S6f selected source mismatch';END IF;
 eligible:=o->>'answerState'='TEXT_RETAINED' AND (o->>'answerChars')::int>0 AND o->>'answerSha256'~'^[0-9a-f]{64}$';
 IF o->>'answerState'='TEXT_RETAINED' AND (o->>'answerChars')::int=0 AND o->>'answerSha256'<>s6_geo_sha('') THEN RAISE EXCEPTION 'S6f empty answer digest mismatch';END IF;
 own:=EXISTS(SELECT 1 FROM jsonb_array_elements(o->'citations') c WHERE c->'sameDomain'='true'::jsonb);
 RETURN jsonb_build_object('importId',i,'normalizedSha256',src.normalized_sha256,'providerRunId',src.provider_run_id,'observedAt',o->'observedAt','fetchedAt',f->'fetchedAt','answerState',o->'answerState','eligible',eligible,
 'reportedBrandMentioned',CASE WHEN eligible THEN o->'brandMentioned' ELSE 'null'::jsonb END,'withOwnDomainCitation',CASE WHEN eligible THEN to_jsonb(own) ELSE 'null'::jsonb END);
END $$;
CREATE FUNCTION s6_geo_ratio(n int,d int) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$ SELECT CASE WHEN d=0 THEN 'null'::jsonb ELSE jsonb_build_object('numerator',n,'denominator',d) END $$;
CREATE FUNCTION s6_geo_derive(pl s6_geo_sample_plan) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE cell jsonb;k jsonb;prior text;ord text;source jsonb;ref jsonb;refs jsonb;cells_result jsonb:='[]';qual jsonb:='[]';metric_refs jsonb:='[]';cell_eligible jsonb;
 all_ids uuid[]:='{}';all_runs uuid[]:='{}';i uuid;r uuid;prev_id uuid;exp int;sel int;n int;mentions int;own int;total_expected int:=0;total_selected int:=0;
BEGIN
 IF s6_geo_declarations_valid(pl.declarations,pl.provider_prompt_id) IS NOT TRUE OR jsonb_typeof(pl.cells) IS DISTINCT FROM 'array' OR jsonb_array_length(pl.cells) NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S6f invalid plan selections';END IF;
 FOR cell IN SELECT value FROM jsonb_array_elements(pl.cells) LOOP
  k:=cell->'key';
  IF s3d_shape(cell,ARRAY['key','expectedCount','selectedImportIds']) IS NOT TRUE OR s6_geo_key_valid(k) IS NOT TRUE OR jsonb_typeof(cell->'selectedImportIds') IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S6f invalid cell';END IF;
  ord:=(k->>'model')||chr(1)||(k->>'provider')||chr(1)||coalesce(k->>'country','')||chr(1)||(k->>'webSearchEnabled');
  IF prior IS NOT NULL AND prior COLLATE "C">=ord COLLATE "C" THEN RAISE EXCEPTION 'S6f cells must be unique and canonical';END IF;prior:=ord;
  exp:=s3d_count(cell,'expectedCount');sel:=jsonb_array_length(cell->'selectedImportIds');total_expected:=total_expected+exp;total_selected:=total_selected+sel;
  IF exp NOT BETWEEN 1 AND 60 OR sel>exp OR total_expected>120 OR total_selected>120 THEN RAISE EXCEPTION 'S6f plan bounds exceeded';END IF;
  refs:='[]';cell_eligible:='[]';n:=0;mentions:=0;own:=0;prev_id:=NULL;
  FOR source IN SELECT value FROM jsonb_array_elements(cell->'selectedImportIds') LOOP
   IF jsonb_typeof(source)<>'string' OR source#>>'{}'!~'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' THEN RAISE EXCEPTION 'S6f invalid selected import identifier';END IF;
   i:=(source#>>'{}')::uuid;
   IF i=ANY(all_ids) OR (prev_id IS NOT NULL AND i<=prev_id) THEN RAISE EXCEPTION 'S6f duplicate or unordered source';END IF;prev_id:=i;all_ids:=array_append(all_ids,i);
   ref:=s6_geo_select(pl,k,i);r:=(ref->>'providerRunId')::uuid;
   IF r=ANY(all_runs) THEN RAISE EXCEPTION 'S6f duplicate provider run';END IF;all_runs:=array_append(all_runs,r);
   refs:=refs||jsonb_build_array(ref);
   IF ref->'eligible'='true'::jsonb THEN
    n:=n+1;cell_eligible:=cell_eligible||jsonb_build_array(i);
    IF ref->'reportedBrandMentioned'='true'::jsonb THEN mentions:=mentions+1;END IF;
    IF ref->'withOwnDomainCitation'='true'::jsonb THEN own:=own+1;END IF;
   END IF;
  END LOOP;
  IF k->>'country' IS NOT NULL AND n>=2 THEN qual:=qual||jsonb_build_array(k);metric_refs:=metric_refs||cell_eligible;END IF;
  cells_result:=cells_result||jsonb_build_array(jsonb_build_object('key',k,'expectedCount',exp,'selectedCount',sel,'eligibleCount',n,'noExtractedTextCount',sel-n,'unselectedExpectedCount',exp-sel,'reportedBrandMentions',mentions,'withOwnDomainCitation',own,
  'selectionCoverage',s6_geo_ratio(sel,exp),'observedMentionRate',CASE WHEN k->>'country' IS NULL THEN 'null'::jsonb ELSE s6_geo_ratio(mentions,n) END,'observedOwnDomainCitationRate',CASE WHEN k->>'country' IS NULL THEN 'null'::jsonb ELSE s6_geo_ratio(own,n) END,'selected',refs));
 END LOOP;
 IF total_selected<1 THEN RAISE EXCEPTION 'S6f at least one source required';END IF;
 RETURN jsonb_build_object('normalizerRevision','elmo-local-observed-sample-v1','sourceTrust','STORED_GEO_SAMPLE_ONLY',
 'binding',jsonb_build_object('workspaceId',pl.workspace_id,'projectId',pl.project_id,'configVersionId',pl.config_version_id,'catalogVersionId',pl.catalog_version_id,'connectorId',pl.connector_id,'bindingRevision',pl.binding_sha256,'providerOrganizationId',pl.provider_organization_id,'providerBrandId',pl.provider_brand_id,'providerPromptId',pl.provider_prompt_id,'expectedDomainSha256',s6_geo_sha(pl.expected_domain)),
 'windowStart',s6_geo_iso(pl.window_start),'windowEnd',s6_geo_iso(pl.window_end),'plannedAt',s6_geo_iso(pl.planned_at),'declarations',pl.declarations,'declarationTrust','OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED','cells',cells_result,
 'metric',jsonb_build_object('ruleId','M-V1','verdict',CASE WHEN jsonb_array_length(qual)>0 THEN 'PARTIAL' ELSE 'NO_DATA' END,'reason',CASE WHEN jsonb_array_length(qual)>0 THEN 'REPEATED_OBSERVED_LABEL_SAMPLE' ELSE 'NO_REPEATED_KNOWN_CELL' END,'qualifyingCells',qual,'eligibleSourceImportIds',metric_refs,'complete',false),
 'authorizesMetricPass',false,'sampleCoverageKnown',false,'historicalBrandDomainVerified',false,'historicalPromptVersionVerified',false,'historicalLanguageVerified',false,'modelVersionVerified',false);
END $$;
CREATE FUNCTION s6_geo_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE derived jsonb;digest text;BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner_principal,true);
 IF s6_geo_current(NEW) IS NOT TRUE OR NEW.planned_at>clock_timestamp() OR NEW.planned_at<clock_timestamp()-interval '10 seconds' OR NEW.expires_at<>NEW.planned_at+interval '15 minutes'
 OR NEW.window_end>NEW.planned_at OR NEW.window_start>=NEW.window_end OR NEW.window_end-NEW.window_start>interval '90 days'
 OR (SELECT count(*) FROM s6_geo_sample_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR (SELECT count(*) FROM s6_geo_sample_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND planned_at>=clock_timestamp()-interval '1 hour')>=20 THEN RAISE EXCEPTION 'S6f plan not current or bounded';END IF;
 derived:=s6_geo_derive(NEW);
 IF NEW.preview_result IS DISTINCT FROM derived THEN RAISE EXCEPTION 'S6f forged preview result';END IF;
 digest:=s6_geo_sha((jsonb_build_object('revision','elmo-local-observed-sample-plan-v1','workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'planId',NEW.id,'owner',NEW.owner_principal,'configVersionId',NEW.config_version_id,'catalogVersionId',NEW.catalog_version_id,'bindingRevision',NEW.binding_sha256,'selection',NEW.cells,'declarations',NEW.declarations,'windowStart',s6_geo_iso(NEW.window_start),'windowEnd',s6_geo_iso(NEW.window_end),'plannedAt',s6_geo_iso(NEW.planned_at),'expiresAt',s6_geo_iso(NEW.expires_at),'result',derived))::text);
 IF NEW.plan_sha256 NOT IN (repeat('0',64),digest) THEN RAISE EXCEPTION 'S6f forged plan digest';END IF;NEW.plan_sha256:=digest;
 RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_plan_guard BEFORE INSERT ON s6_geo_sample_plan FOR EACH ROW EXECUTE FUNCTION s6_geo_plan_guard();
CREATE FUNCTION s6_geo_selection_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pl s6_geo_sample_plan%ROWTYPE;BEGIN
 SELECT * INTO pl FROM s6_geo_sample_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pl.preview_result->'cells'->(NEW.cell_position-1)->'selected') x WHERE x=NEW.selected AND x->>'importId'=NEW.import_id::text AND x->>'providerRunId'=NEW.provider_run_id::text AND x->>'normalizedSha256'=NEW.normalized_sha256) THEN RAISE EXCEPTION 'S6f selection not frozen';END IF;RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_selection_guard BEFORE INSERT ON s6_geo_sample_selection FOR EACH ROW EXECUTE FUNCTION s6_geo_selection_guard();
CREATE FUNCTION s6_geo_plan_children() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c record;r jsonb;BEGIN
 FOR c IN SELECT value,ordinality::int AS pos FROM jsonb_array_elements(NEW.preview_result->'cells') WITH ORDINALITY LOOP
  FOR r IN SELECT value FROM jsonb_array_elements(c.value->'selected') LOOP
   INSERT INTO s6_geo_sample_selection(workspace_id,project_id,plan_id,cell_position,import_id,provider_run_id,normalized_sha256,selected) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,c.pos,(r->>'importId')::uuid,(r->>'providerRunId')::uuid,r->>'normalizedSha256',r);
  END LOOP;
 END LOOP;RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_plan_children AFTER INSERT ON s6_geo_sample_plan FOR EACH ROW EXECUTE FUNCTION s6_geo_plan_children();
CREATE FUNCTION s6_geo_sample_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pl s6_geo_sample_plan%ROWTYPE;derived jsonb;digest text;BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner_principal,true);
 SELECT * INTO pl FROM s6_geo_sample_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND OR NEW.owner_principal IS DISTINCT FROM pl.owner_principal OR NEW.plan_sha256<>pl.plan_sha256 OR s6_geo_current(pl) IS NOT TRUE OR pl.expires_at<=clock_timestamp()
 OR (SELECT count(*) FROM s6_geo_sample WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR (SELECT count(*) FROM s6_geo_sample WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>=clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S6f sample not current or bounded';END IF;
 derived:=s6_geo_derive(pl);
 IF derived IS DISTINCT FROM pl.preview_result OR NEW.result IS DISTINCT FROM derived OR (SELECT count(*) FROM s6_geo_sample_selection WHERE (workspace_id,project_id,plan_id)=(pl.workspace_id,pl.project_id,pl.id))<>(SELECT sum((c->>'selectedCount')::int) FROM jsonb_array_elements(derived->'cells') c) THEN RAISE EXCEPTION 'S6f sample differs from plan';END IF;
 NEW.created_at:=clock_timestamp();digest:=s6_geo_sha(jsonb_build_object('revision','elmo-local-observed-sample-v1','sampleId',NEW.id,'planId',NEW.plan_id,'planSha256',NEW.plan_sha256,'createdAt',s6_geo_iso(NEW.created_at),'result',derived)::text);IF NEW.result_sha256 NOT IN (repeat('0',64),digest) THEN RAISE EXCEPTION 'S6f forged sample digest';END IF;NEW.result_sha256:=digest;RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_sample_guard BEFORE INSERT ON s6_geo_sample FOR EACH ROW EXECUTE FUNCTION s6_geo_sample_guard();
CREATE FUNCTION s6_geo_cell_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s6_geo_sample s WHERE (s.workspace_id,s.project_id,s.id)=(NEW.workspace_id,NEW.project_id,NEW.sample_id) AND s.result->'cells'->(NEW.cell_position-1)=NEW.cell_result) THEN RAISE EXCEPTION 'S6f cell differs from checked sample';END IF;RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_cell_guard BEFORE INSERT ON s6_geo_sample_cell FOR EACH ROW EXECUTE FUNCTION s6_geo_cell_guard();
CREATE FUNCTION s6_geo_ref_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s6_geo_sample s JOIN s6_geo_sample_selection x ON (x.workspace_id,x.project_id,x.plan_id)=(s.workspace_id,s.project_id,s.plan_id) WHERE (s.workspace_id,s.project_id,s.id,x.cell_position,x.import_id,x.provider_run_id,x.normalized_sha256,x.selected)=(NEW.workspace_id,NEW.project_id,NEW.sample_id,NEW.cell_position,NEW.import_id,NEW.provider_run_id,NEW.normalized_sha256,NEW.selected)) THEN RAISE EXCEPTION 'S6f ref differs from checked selection';END IF;RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_ref_guard BEFORE INSERT ON s6_geo_sample_ref FOR EACH ROW EXECUTE FUNCTION s6_geo_ref_guard();
CREATE FUNCTION s6_geo_sample_children() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c record;BEGIN
 FOR c IN SELECT value,ordinality::int AS pos FROM jsonb_array_elements(NEW.result->'cells') WITH ORDINALITY LOOP
  INSERT INTO s6_geo_sample_cell(workspace_id,project_id,sample_id,cell_position,cell_result) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,c.pos,c.value);
 END LOOP;
 INSERT INTO s6_geo_sample_ref(workspace_id,project_id,sample_id,cell_position,import_id,provider_run_id,normalized_sha256,selected)
 SELECT NEW.workspace_id,NEW.project_id,NEW.id,cell_position,import_id,provider_run_id,normalized_sha256,selected FROM s6_geo_sample_selection WHERE (workspace_id,project_id,plan_id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 RETURN NEW;
END $$;
CREATE TRIGGER s6_geo_sample_children AFTER INSERT ON s6_geo_sample FOR EACH ROW EXECUTE FUNCTION s6_geo_sample_children();
