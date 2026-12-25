-- S6u V054: read-only comparison from a single immutable V031 sample.
-- No tables, source admission, provider calls, mutable reads, or new acquisition.
CREATE FUNCTION s6u_geo_comparison_epoch_ns(v text) RETURNS numeric LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE d date;
BEGIN
 IF v !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}T([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9](\.[0-9]{1,9})?Z$' OR left(v,4)='0000' THEN RAISE EXCEPTION 'S6u invalid original UTC timestamp';END IF;
 d:=make_date(substring(v,1,4)::int,substring(v,6,2)::int,substring(v,9,2)::int);
 IF to_char(d,'YYYY-MM-DD')<>left(v,10) THEN RAISE EXCEPTION 'S6u invalid calendar';END IF;
 RETURN s6_geo_epoch_ns(v);
END $$;

CREATE FUNCTION s6u_geo_comparison_selection_valid(sel jsonb) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE d date;left_key jsonb;right_key jsonb;
BEGIN
 IF s3d_shape(sel,ARRAY['leftModel','rightModel','provider','country','webSearchEnabled','utcDay','metric']) IS NOT TRUE
 OR jsonb_typeof(sel->'leftModel') IS DISTINCT FROM 'string' OR jsonb_typeof(sel->'rightModel') IS DISTINCT FROM 'string'
 OR jsonb_typeof(sel->'provider') IS DISTINCT FROM 'string' OR jsonb_typeof(sel->'country') IS DISTINCT FROM 'string'
 OR jsonb_typeof(sel->'webSearchEnabled') IS DISTINCT FROM 'boolean' OR jsonb_typeof(sel->'utcDay') IS DISTINCT FROM 'string'
 OR jsonb_typeof(sel->'metric') IS DISTINCT FROM 'string'
 OR (sel->>'leftModel') COLLATE "C">=(sel->>'rightModel') COLLATE "C"
 OR sel->>'metric' NOT IN ('REPORTED_BRAND_MENTION','REPORTED_OWN_DOMAIN_CITATION')
 OR sel->>'utcDay' !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$' OR left(sel->>'utcDay',4)<'1970' THEN RETURN false;END IF;
 d:=make_date(substring(sel->>'utcDay',1,4)::int,substring(sel->>'utcDay',6,2)::int,substring(sel->>'utcDay',9,2)::int);
 IF to_char(d,'YYYY-MM-DD')<>sel->>'utcDay' OR d>=date '9999-12-31' THEN RETURN false;END IF;
 left_key:=jsonb_build_object('model',sel->'leftModel','provider',sel->'provider','country',sel->'country','webSearchEnabled',sel->'webSearchEnabled');
 right_key:=left_key||jsonb_build_object('model',sel->'rightModel');
 RETURN s6_geo_key_valid(left_key) IS TRUE AND s6_geo_key_valid(right_key) IS TRUE;
EXCEPTION WHEN OTHERS THEN RETURN false;
END $$;

-- Existing V031 commitment expressions are reproduced verbatim; original V031 API and hashes are unchanged.
CREATE FUNCTION s6u_geo_comparison_original(ws uuid,p uuid,sample_id uuid) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE sm s6_geo_sample%ROWTYPE;pl s6_geo_sample_plan%ROWTYPE;derived jsonb;digest text;raw jsonb;obs jsonb;src jsonb;ref jsonb;cell jsonb;
DECLARE source_count int;state text;chars bigint;answer_sha text;
BEGIN
 SELECT * INTO sm FROM s6_geo_sample x WHERE (x.workspace_id,x.project_id,x.id)=(ws,p,sample_id);
 IF NOT FOUND THEN RAISE EXCEPTION USING ERRCODE='P0002',MESSAGE='GEO_SAMPLE_NOT_FOUND';END IF;
 BEGIN
  SELECT * INTO pl FROM s6_geo_sample_plan x WHERE (x.workspace_id,x.project_id,x.id)=(ws,p,sm.plan_id);
  IF NOT FOUND OR sm.owner_principal IS DISTINCT FROM pl.owner_principal OR sm.plan_sha256 IS DISTINCT FROM pl.plan_sha256
   OR pl.catalog_version_id IS DISTINCT FROM '2026-12-23-v1' OR NOT isfinite(pl.window_start) OR NOT isfinite(pl.window_end) OR NOT isfinite(pl.planned_at) OR NOT isfinite(pl.expires_at) OR NOT isfinite(sm.created_at)
   OR pl.window_start>=pl.window_end OR pl.window_end-pl.window_start>interval '90 days' OR pl.window_end>pl.planned_at OR pl.expires_at<>pl.planned_at+interval '900 seconds'
   OR sm.created_at<pl.planned_at
   OR extract(year FROM pl.window_start AT TIME ZONE 'UTC') NOT BETWEEN 1 AND 9999
   OR extract(year FROM pl.window_end AT TIME ZONE 'UTC') NOT BETWEEN 1 AND 9999
   OR extract(year FROM pl.planned_at AT TIME ZONE 'UTC') NOT BETWEEN 1 AND 9999
   OR extract(year FROM sm.created_at AT TIME ZONE 'UTC') NOT BETWEEN 1 AND 9999 THEN RAISE EXCEPTION 'S6u frozen scope/chronology';END IF;
  PERFORM s6u_geo_comparison_epoch_ns(s6_geo_iso(pl.window_start));PERFORM s6u_geo_comparison_epoch_ns(s6_geo_iso(pl.window_end));PERFORM s6u_geo_comparison_epoch_ns(s6_geo_iso(pl.planned_at));PERFORM s6u_geo_comparison_epoch_ns(s6_geo_iso(sm.created_at));
  -- Never call s6_geo_current or s2_lock_project: they would reinterpret historical scope.
  derived:=s6_geo_derive(pl);
  IF derived IS DISTINCT FROM pl.preview_result OR derived IS DISTINCT FROM sm.result THEN RAISE EXCEPTION 'S6u original derivation mismatch';END IF;
  digest:=s6_geo_sha((jsonb_build_object('revision','elmo-local-observed-sample-plan-v1','workspaceId',pl.workspace_id,'projectId',pl.project_id,'planId',pl.id,'owner',pl.owner_principal,'configVersionId',pl.config_version_id,'catalogVersionId',pl.catalog_version_id,'bindingRevision',pl.binding_sha256,'selection',pl.cells,'declarations',pl.declarations,'windowStart',s6_geo_iso(pl.window_start),'windowEnd',s6_geo_iso(pl.window_end),'plannedAt',s6_geo_iso(pl.planned_at),'expiresAt',s6_geo_iso(pl.expires_at),'result',derived))::text);
  IF digest IS DISTINCT FROM pl.plan_sha256 THEN RAISE EXCEPTION 'S6u original plan digest';END IF;
  digest:=s6_geo_sha(jsonb_build_object('revision','elmo-local-observed-sample-v1','sampleId',sm.id,'planId',sm.plan_id,'planSha256',sm.plan_sha256,'createdAt',s6_geo_iso(sm.created_at),'result',derived)::text);
  IF digest IS DISTINCT FROM sm.result_sha256 THEN RAISE EXCEPTION 'S6u original sample digest';END IF;
  -- Exact full child-set equality, with canonical positions and source identities, not counts alone.
  IF EXISTS(
    WITH expected AS (SELECT c.ordinality::int AS cell_position,(r.j->>'importId')::uuid AS import_id,(r.j->>'providerRunId')::uuid AS provider_run_id,r.j->>'normalizedSha256' AS normalized_sha256,r.j AS selected FROM jsonb_array_elements(derived->'cells') WITH ORDINALITY c(j,ordinality) CROSS JOIN LATERAL jsonb_array_elements(c.j->'selected') r(j)),
    actual AS (SELECT x.cell_position,x.import_id,x.provider_run_id,x.normalized_sha256::text,x.selected FROM s6_geo_sample_selection x WHERE (x.workspace_id,x.project_id,x.plan_id)=(ws,p,pl.id))
    (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual) UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
  ) OR EXISTS(
    WITH expected AS (SELECT c.ordinality::int AS cell_position,c.j AS cell_result FROM jsonb_array_elements(derived->'cells') WITH ORDINALITY c(j,ordinality)),
    actual AS (SELECT x.cell_position,x.cell_result FROM s6_geo_sample_cell x WHERE (x.workspace_id,x.project_id,x.sample_id)=(ws,p,sm.id))
    (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual) UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
  ) OR EXISTS(
    WITH expected AS (SELECT c.ordinality::int AS cell_position,(r.j->>'importId')::uuid AS import_id,(r.j->>'providerRunId')::uuid AS provider_run_id,r.j->>'normalizedSha256' AS normalized_sha256,r.j AS selected FROM jsonb_array_elements(derived->'cells') WITH ORDINALITY c(j,ordinality) CROSS JOIN LATERAL jsonb_array_elements(c.j->'selected') r(j)),
    actual AS (SELECT x.cell_position,x.import_id,x.provider_run_id,x.normalized_sha256::text,x.selected FROM s6_geo_sample_ref x WHERE (x.workspace_id,x.project_id,x.sample_id)=(ws,p,sm.id))
    (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual) UNION ALL (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
  ) THEN RAISE EXCEPTION 'S6u original child set mismatch';END IF;
  FOR cell IN SELECT value FROM jsonb_array_elements(derived->'cells') LOOP
   FOR ref IN SELECT value FROM jsonb_array_elements(cell->'selected') LOOP
    PERFORM s6u_geo_comparison_epoch_ns(ref->>'observedAt');PERFORM s6u_geo_comparison_epoch_ns(ref->>'fetchedAt');
    IF jsonb_typeof(ref->'eligible') IS DISTINCT FROM 'boolean' OR
     (ref->'eligible'='true'::jsonb AND (jsonb_typeof(ref->'reportedBrandMentioned') IS DISTINCT FROM 'boolean' OR jsonb_typeof(ref->'withOwnDomainCitation') IS DISTINCT FROM 'boolean'))
     OR (ref->'eligible'='false'::jsonb AND (ref->'reportedBrandMentioned' IS DISTINCT FROM 'null'::jsonb OR ref->'withOwnDomainCitation' IS DISTINCT FROM 'null'::jsonb)) THEN RAISE EXCEPTION 'S6u original typed labels';END IF;
    SELECT v.receipt INTO raw FROM s3_elmo_result v WHERE (v.workspace_id,v.project_id,v.import_id,v.normalized_sha256)=(ws,p,(ref->>'importId')::uuid,ref->>'normalizedSha256');
    IF NOT FOUND THEN RAISE EXCEPTION 'S6u missing original receipt';END IF;
    obs:=raw->'observation';state:=s3d_token(obs,'answerState',32);chars:=s3d_count(obs,'answerChars',true);answer_sha:=s3d_sha(obs,'answerSha256',true);
    IF jsonb_typeof(obs->'observedAt') IS DISTINCT FROM 'string' OR obs->>'observedAt' IS DISTINCT FROM ref->>'observedAt'
     OR (state='TEXT_RETAINED' AND (chars IS NULL OR chars<0 OR chars>524288 OR answer_sha IS NULL OR ((chars=0) IS DISTINCT FROM (answer_sha=s6_geo_sha('')))))
     OR (state='NO_EXTRACTED_TEXT' AND (chars IS NOT NULL OR answer_sha IS NOT NULL)) OR state NOT IN ('TEXT_RETAINED','NO_EXTRACTED_TEXT')
     OR (ref->'eligible' IS DISTINCT FROM to_jsonb(state='TEXT_RETAINED' AND coalesce(chars>0,false))) THEN RAISE EXCEPTION 'S6u inconsistent original answer metadata';END IF;
    PERFORM s6u_geo_comparison_epoch_ns(obs->>'observedAt');PERFORM s3d_bool(obs,'brandMentioned');
    IF jsonb_typeof(raw->'sources') IS DISTINCT FROM 'array' OR jsonb_array_length(raw->'sources')<>4 THEN RAISE EXCEPTION 'S6u original sources';END IF;
    FOR src IN SELECT value FROM jsonb_array_elements(raw->'sources') LOOP
     IF jsonb_typeof(src->'fetchedAt') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S6u original source UTC';END IF;
     PERFORM s6u_geo_comparison_epoch_ns(src->>'fetchedAt');
    END LOOP;
   END LOOP;
  END LOOP;
  RETURN jsonb_build_object('sampleId',sm.id,'planId',pl.id,'planSha256',pl.plan_sha256,'resultSha256',sm.result_sha256,'sampleCreatedAt',s6_geo_iso(sm.created_at),'result',derived);
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_GEO_COMPARISON_SOURCE';END;
END $$;

CREATE FUNCTION s6u_geo_comparison_side(cell jsonb,day_start numeric,day_end numeric,metric text) RETURNS jsonb LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE ref jsonb;at_ns numeric;selected_n int:=0;eligible_n int:=0;positive_n int:=0;label jsonb;refs jsonb:='[]';
BEGIN
 FOR ref IN SELECT value FROM jsonb_array_elements(cell->'selected') LOOP
  at_ns:=s6u_geo_comparison_epoch_ns(ref->>'observedAt');
  IF at_ns<day_start OR at_ns>=day_end THEN CONTINUE;END IF;
  selected_n:=selected_n+1;
  IF ref->'eligible'='true'::jsonb THEN
   eligible_n:=eligible_n+1;
   label:=CASE metric WHEN 'REPORTED_BRAND_MENTION' THEN ref->'reportedBrandMentioned' WHEN 'REPORTED_OWN_DOMAIN_CITATION' THEN ref->'withOwnDomainCitation' ELSE NULL END;
   IF jsonb_typeof(label) IS DISTINCT FROM 'boolean' THEN RAISE EXCEPTION 'S6u invalid selected label';END IF;
   IF label='true'::jsonb THEN positive_n:=positive_n+1;END IF;
   refs:=refs||jsonb_build_array(jsonb_build_object('importId',ref->'importId','normalizedSha256',ref->'normalizedSha256','observedAt',ref->'observedAt','fetchedAt',ref->'fetchedAt','reportedLabel',label));
  END IF;
 END LOOP;
 RETURN jsonb_build_object('model',cell->'key'->'model','selectedCountInDay',selected_n,'eligibleCount',eligible_n,'ineligibleCount',selected_n-eligible_n,'reportedPositiveCount',positive_n,'observedRate',s6_geo_ratio(positive_n,eligible_n),'refs',refs);
END $$;

-- Exact ordered typed token grammar. Reuse existing V052 UTF8 scalar encoding only.
CREATE FUNCTION s6u_geo_comparison_tokens(j jsonb,kind text) RETURNS bytea LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE out_bytes bytea;fields text[];k text;sub text;v jsonb;
BEGIN
 IF j IS NULL OR j='null'::jsonb THEN RETURN s3r_canonry_traffic_events_token(NULL);END IF;
 IF right(kind,2)='[]' THEN
  IF jsonb_typeof(j) IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S6u digest array';END IF;
  out_bytes:=s3r_canonry_traffic_events_token(jsonb_array_length(j)::text);
  FOR v IN SELECT value FROM jsonb_array_elements(j) LOOP out_bytes:=out_bytes||s6u_geo_comparison_tokens(v,left(kind,length(kind)-2));END LOOP;
  RETURN out_bytes;
 END IF;
 IF kind='scalar' THEN RETURN s3r_canonry_traffic_events_scalar(j);END IF;
 fields:=CASE kind
  WHEN 'root' THEN ARRAY['comparisonRevision','ruleId','sampleId','planId','planSha256','resultSha256','configVersionId','catalogVersionId','bindingRevision','sourceTrust','declarationTrust','declaredMetadataPresent','windowStart','windowEnd','sampleCreatedAt','plannedAt','selection','limitations','verdict','reason','missingSources','sides','absoluteDifference','complete','authorizesMetricPass']
  WHEN 'declaredMetadataPresent' THEN ARRAY['promptText','language','brandDictionary']
  WHEN 'selection' THEN ARRAY['leftModel','rightModel','provider','country','webSearchEnabled','utcDay','metric']
  WHEN 'limitations' THEN ARRAY['sampleCoverageKnown','historicalBrandDomainVerified','historicalPromptVersionVerified','historicalLanguageVerified','modelVersionVerified']
  WHEN 'side' THEN ARRAY['model','selectedCountInDay','eligibleCount','ineligibleCount','reportedPositiveCount','observedRate','refs']
  WHEN 'ref' THEN ARRAY['importId','normalizedSha256','observedAt','fetchedAt','reportedLabel']
  WHEN 'ratio' THEN ARRAY['numerator','denominator']
  ELSE NULL END;
 IF fields IS NULL OR s3d_shape(j,fields) IS NOT TRUE THEN RAISE EXCEPTION 'S6u digest object';END IF;
 out_bytes:=CASE WHEN kind='root' THEN ''::bytea ELSE s3r_canonry_traffic_events_token('1') END;
 FOREACH k IN ARRAY fields LOOP
  sub:=CASE k WHEN 'declaredMetadataPresent' THEN k WHEN 'selection' THEN k WHEN 'limitations' THEN k WHEN 'missingSources' THEN 'scalar[]' WHEN 'sides' THEN 'side[]' WHEN 'refs' THEN 'ref[]' WHEN 'observedRate' THEN 'ratio' WHEN 'absoluteDifference' THEN 'ratio' ELSE 'scalar' END;
  out_bytes:=out_bytes||s6u_geo_comparison_tokens(j->k,sub);
 END LOOP;
 RETURN out_bytes;
END $$;

CREATE FUNCTION s6u_geo_comparison_digest(ws uuid,p uuid,j jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT encode(sha256(s3r_canonry_traffic_events_token('elmo-local-observed-model-comparison-proof-v1')||s3r_canonry_traffic_events_token(ws::text)||s3r_canonry_traffic_events_token(p::text)||s6u_geo_comparison_tokens(j-'comparisonSha256','root')),'hex')
$$;

CREATE FUNCTION s6u_geo_comparison_proof(ws uuid,p uuid,sample_id uuid,selection jsonb) RETURNS jsonb LANGUAGE plpgsql STABLE AS $$
DECLARE orig jsonb;result jsonb;out_json jsonb;decl jsonb;presence jsonb;limits jsonb;left_key jsonb;right_key jsonb;lc jsonb;rc jsonb;ls jsonb;rs jsonb;day_start numeric;day_end numeric;metric text;
DECLARE reason text;extra text;missing text[]:=ARRAY['ACTUAL_MODEL_VERSION_VERIFICATION','HISTORICAL_BRAND_DOMAIN_VERIFICATION','HISTORICAL_LANGUAGE_VERIFICATION','HISTORICAL_PROMPT_VERSION_VERIFICATION','INDEPENDENT_ACQUISITION_CHANNEL_VERIFICATION','RECOMMENDATION_LABEL_EVIDENCE','REPRESENTATIVE_SAMPLE_COVERAGE'];
DECLARE side_list jsonb:='[]';delta jsonb:='null';nl int;nr int;dl int;dr int;
BEGIN
 IF s6u_geo_comparison_selection_valid(selection) IS NOT TRUE THEN RAISE EXCEPTION USING ERRCODE='22023',MESSAGE='INVALID_GEO_COMPARISON_SELECTION';END IF;
 orig:=s6u_geo_comparison_original(ws,p,sample_id);
 BEGIN
  result:=orig->'result';decl:=result->'declarations';
  IF (result->'binding'->>'workspaceId',result->'binding'->>'projectId') IS DISTINCT FROM (ws::text,p::text) THEN RAISE EXCEPTION 'S6u original scope';END IF;
  presence:=jsonb_build_object('promptText',coalesce(decl->>'declaredPromptTextSha256'<>s6_geo_sha(''),false),'language',decl->>'declaredLanguage' IS NOT NULL,'brandDictionary',coalesce(decl->>'declaredBrandDictionarySha256'<>s6_geo_sha(''),false));
  limits:=jsonb_build_object('sampleCoverageKnown',false,'historicalBrandDomainVerified',false,'historicalPromptVersionVerified',false,'historicalLanguageVerified',false,'modelVersionVerified',false);
  day_start:=s6u_geo_comparison_epoch_ns((selection->>'utcDay')||'T00:00:00Z');day_end:=day_start+86400000000000;metric:=selection->>'metric';
  IF presence IS DISTINCT FROM '{"promptText":true,"language":true,"brandDictionary":true}'::jsonb THEN reason:='GEO_COMPARISON_DECLARATIONS_REQUIRED';extra:='GEO_COMPARISON_DECLARED_PROMPT_LANGUAGE_DICTIONARY';
  ELSIF day_start<s6u_geo_comparison_epoch_ns(result->>'windowStart') OR day_end>s6u_geo_comparison_epoch_ns(result->>'windowEnd') THEN reason:='GEO_COMPARISON_DAY_UNAVAILABLE';extra:='FULL_DECLARED_DAY_WINDOW';
  ELSE
   left_key:=jsonb_build_object('model',selection->'leftModel','provider',selection->'provider','country',selection->'country','webSearchEnabled',selection->'webSearchEnabled');
   right_key:=left_key||jsonb_build_object('model',selection->'rightModel');
   SELECT c.j INTO lc FROM jsonb_array_elements(result->'cells') c(j) WHERE c.j->'key'=left_key;
   SELECT c.j INTO rc FROM jsonb_array_elements(result->'cells') c(j) WHERE c.j->'key'=right_key;
   IF lc IS NULL OR rc IS NULL THEN reason:='GEO_COMPARISON_MATCHED_CELLS_REQUIRED';extra:='MATCHED_REPORTED_MODEL_CELLS';
   ELSE
    ls:=s6u_geo_comparison_side(lc,day_start,day_end,metric);rs:=s6u_geo_comparison_side(rc,day_start,day_end,metric);
    dl:=(ls->>'eligibleCount')::int;dr:=(rs->>'eligibleCount')::int;nl:=(ls->>'reportedPositiveCount')::int;nr:=(rs->>'reportedPositiveCount')::int;
    IF dl<2 OR dr<2 THEN reason:='GEO_COMPARISON_REPEATS_REQUIRED';extra:='TWO_ELIGIBLE_REPEATS_PER_CELL';
    ELSIF nl=0 OR nr=0 OR nl::bigint*dr=nr::bigint*dl THEN reason:='NO_RETAINED_POSITIVE_MODEL_LABEL_CONTRAST';extra:='BOTH_POSITIVE_UNEQUAL_REPORTED_LABEL_FRACTIONS';
    ELSE reason:='RETAINED_SAME_DAY_MODEL_LABEL_CONTRAST_CANDIDATE';side_list:=jsonb_build_array(ls,rs);
     delta:=jsonb_build_object('numerator',abs(nl::bigint*dr-nr::bigint*dl),'denominator',dl::bigint*dr);
    END IF;
   END IF;
  END IF;
  IF extra IS NOT NULL THEN missing:=array_append(missing,extra);END IF;
  out_json:=jsonb_build_object('comparisonRevision','elmo-local-observed-model-comparison-v1','ruleId','N-49','sampleId',orig->'sampleId','planId',orig->'planId','planSha256',orig->'planSha256','resultSha256',orig->'resultSha256','configVersionId',result->'binding'->'configVersionId','catalogVersionId',result->'binding'->'catalogVersionId','bindingRevision',result->'binding'->'bindingRevision','sourceTrust','STORED_GEO_SAMPLE_ONLY','declarationTrust','OWNER_DECLARED_HISTORICAL_METADATA_UNVERIFIED','declaredMetadataPresent',presence,'windowStart',result->'windowStart','windowEnd',result->'windowEnd','sampleCreatedAt',orig->'sampleCreatedAt','plannedAt',result->'plannedAt','selection',selection,'limitations',limits,'verdict',CASE WHEN extra IS NULL THEN 'PARTIAL' ELSE 'NO_DATA' END,'reason',reason,'missingSources',(SELECT jsonb_agg(x ORDER BY x COLLATE "C") FROM unnest(missing) x),'sides',side_list,'absoluteDifference',delta,'complete',false,'authorizesMetricPass',false);
  out_json:=out_json||jsonb_build_object('comparisonSha256',s6u_geo_comparison_digest(ws,p,out_json));
  RETURN jsonb_build_object('original',orig,'comparison',out_json);
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION USING ERRCODE='XX000',MESSAGE='INVALID_STORED_GEO_COMPARISON_SOURCE';END;
END $$;

REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_epoch_ns(text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_selection_valid(jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_original(uuid,uuid,uuid) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_side(jsonb,numeric,numeric,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_tokens(jsonb,text) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_digest(uuid,uuid,jsonb) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION s6u_geo_comparison_proof(uuid,uuid,uuid,jsonb) FROM PUBLIC;
