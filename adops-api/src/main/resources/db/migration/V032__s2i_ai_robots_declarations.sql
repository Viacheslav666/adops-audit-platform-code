-- S2i v6 additive AI robots declarations; frozen V1-V5 data/digests unchanged.
ALTER TABLE s2_live_preview DROP CONSTRAINT s2e_preview_revision,
 ADD CONSTRAINT s2e_preview_revision CHECK((quota_revision='live-http-pilot-v1' AND acquisition_roots IS NULL AND missing_url IS NOT NULL AND expected_missing) OR
 (quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') AND acquisition_roots IS NOT NULL AND jsonb_typeof(acquisition_roots)='array' AND jsonb_array_length(acquisition_roots) BETWEEN 1 AND 8));
ALTER TABLE s2_live_result DROP CONSTRAINT s2e_result_verdict,
 ADD CONSTRAINT s2e_result_verdict CHECK((result_revision='http-live-m08-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND (verdict='NO_DATA' OR evidence_id IS NOT NULL)) OR
 (result_revision='acquired-audit-v1' AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA','NOT_APPLICABLE') AND evidence_id IS NULL) OR
 (result_revision IN ('static-http-v3','static-content-http-v4','static-structure-http-v5') AND verdict IN ('FAIL','PARTIAL','NO_DATA') AND NOT complete AND evidence_id IS NULL) OR
 (result_revision='ai-robots-declaration-http-v6' AND verdict IN ('PARTIAL','NO_DATA') AND NOT complete AND evidence_id IS NULL));
CREATE FUNCTION s2i_live_gate() RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 IF current_setting('adops.live_v6_enabled',true) IS DISTINCT FROM 'on' THEN RAISE EXCEPTION 'S2i exact v6 live gate required';END IF;
END $$;
CREATE FUNCTION s2i_ai_rule(r text) RETURNS boolean LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT r IN ('M-61','M-62','F-01') $$;
CREATE FUNCTION s2i_required_sources(r text) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT CASE r WHEN 'M-61' THEN '["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","HTTP","SERVER_ACCESS","VERIFIED_TRAFFIC"]'::jsonb
 WHEN 'M-62' THEN '["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","HTTP","OWNER_POLICY_INDEPENDENT_VERIFICATION","TRAINING_COMPLIANCE"]'::jsonb
 WHEN 'F-01' THEN '["AGENT_READINESS","BOT_PURPOSE_VERIFICATION","CDN_WAF_POLICY","HTTP","SERVER_ACCESS","TRAINING_COMPLIANCE","USER_REQUEST_AGENT_POLICY","VERIFIED_TRAFFIC"]'::jsonb END
$$;
CREATE FUNCTION s2i_iso(v timestamptz) RETURNS text LANGUAGE sql STABLE STRICT AS $$
 SELECT to_char(v AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS')||
 CASE WHEN extract(microseconds FROM v)::int%1000000=0 THEN '' WHEN extract(microseconds FROM v)::int%1000=0 THEN '.'||to_char(v AT TIME ZONE 'UTC','MS') ELSE '.'||to_char(v AT TIME ZONE 'UTC','US') END||'Z'
$$;
CREATE FUNCTION s2i_cell_order(x jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT (x->>'robotsUrl')||chr(1)||(x->>'targetUrl')||chr(1)||(x->>'purpose')||chr(1)||(x->>'agent')
$$;
CREATE FUNCTION s2i_pair_order(x jsonb) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT (x->>'robotsUrl')||chr(1)||(x->>'targetUrl')||chr(1)||(x->>'searchAgent')||chr(1)||(x->>'trainingAgent')
$$;
CREATE FUNCTION s2i_sha(s text) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$SELECT encode(sha256(convert_to(s,'UTF8')),'hex')$$;
-- Exact base-v5 acquisition source/destination inventory. AI comparison paths never enter it.
CREATE FUNCTION s2i_base_roots(policy_rows jsonb) RETURNS jsonb LANGUAGE plpgsql AS $$
DECLARE result jsonb;conflict boolean;BEGIN
 WITH base AS (SELECT value->>'ruleId' AS rid,value->>'evaluatorRevision' AS rev,value->'policy' AS p,value->'targetUrls' AS urls FROM jsonb_array_elements(policy_rows) WHERE value->'policy'<>'null'::jsonb),
 src AS (
  SELECT p->>'canonicalUrl' AS url,NULL::text AS dest,false AS missing FROM base WHERE rid='M-01'
  UNION ALL SELECT x.value,p->>'canonicalUrl',false FROM base CROSS JOIN LATERAL jsonb_array_elements_text(CASE WHEN rid='M-01' THEN p->'mirrorUrls' ELSE '[]'::jsonb END) x(value)
  UNION ALL SELECT x->>'from',x->>'to',false FROM base CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN rid IN ('M-02','M-03','M-04') THEN p->'pairs' ELSE '[]'::jsonb END) x
  UNION ALL SELECT p->>'missingUrl',NULL,true FROM base WHERE rid='M-08'
  UNION ALL SELECT p->>'tlsUrl',NULL,false FROM base WHERE rid='M-10'
  UNION ALL SELECT x->>'robotsUrl',NULL,false FROM base CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN rid='M-26' THEN p->'robotsPaths' ELSE '[]'::jsonb END) x
  UNION ALL SELECT x.value,NULL,false FROM base CROSS JOIN LATERAL jsonb_array_elements_text(CASE WHEN rid='M-27' THEN p->'sitemap'->'documentUrls' ELSE '[]'::jsonb END) x(value)
  UNION ALL SELECT x.value,NULL,false FROM base CROSS JOIN LATERAL jsonb_array_elements_text(CASE WHEN rid='M-27' THEN p->'sitemap'->'pageUrls' ELSE '[]'::jsonb END) x(value)
  UNION ALL SELECT x->>'url',NULL,false FROM base CROSS JOIN LATERAL jsonb_array_elements(CASE WHEN rid='M-28' THEN p->'metaPages' ELSE '[]'::jsonb END) x
  UNION ALL SELECT x.value,NULL,false FROM base CROSS JOIN LATERAL jsonb_array_elements_text(CASE WHEN rev IN ('static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1') THEN urls ELSE '[]'::jsonb END) x(value)
 ), grouped AS (SELECT url,min(dest) AS dest,count(DISTINCT dest) AS destinations,bool_or(missing) AS missing FROM src GROUP BY url),
 ordered AS (SELECT row_number() OVER(ORDER BY url COLLATE "C") AS ord,url,dest FROM grouped)
 SELECT coalesce(jsonb_agg(jsonb_build_object('ordinal',ord,'rootUrl',url,'allowedUrls',CASE WHEN dest IS NULL THEN jsonb_build_array(url) ELSE (SELECT jsonb_agg(a ORDER BY a COLLATE "C") FROM unnest(ARRAY[url,dest]) a) END,'maxRedirects',CASE WHEN dest IS NULL THEN 0 ELSE 3 END) ORDER BY ord),'[]'::jsonb),
 EXISTS(SELECT 1 FROM grouped g WHERE g.url IS NULL OR g.destinations>1 OR g.dest=g.url OR (g.missing AND (g.dest IS NOT NULL OR EXISTS(SELECT 1 FROM grouped z WHERE z.dest=g.url))))
 INTO result,conflict FROM ordered;
 IF conflict OR jsonb_array_length(result) NOT BETWEEN 1 AND 8 THEN RAISE EXCEPTION 'S2i incompatible base acquisition roots';END IF;RETURN result;
END $$;
-- V1-V5 validator retained verbatim under an explicit compatibility name.
ALTER FUNCTION s2e_validate_preview(s2_live_preview,s2_future_audit_draft) RENAME TO s2i_validate_preview_v5;
CREATE FUNCTION s2e_validate_preview(v s2_live_preview,d s2_future_audit_draft) RETURNS void LANGUAGE plpgsql AS $$
DECLARE old_v s2_live_preview%ROWTYPE;old_d s2_future_audit_draft%ROWTYPE;scope_row s2_scope_version%ROWTYPE;
DECLARE base jsonb;all_cells jsonb:='[]';all_pairs jsonb:='[]';cells jsonb;pairs jsonb;row_policy jsonb;pp jsonb;c jsonb;p jsonb;rid text;
DECLARE version text;declared text;prior_rule text;prior_cell text;prior_pair text;actual_order text;root text;target text;path text;roots jsonb;expected_cells jsonb;expected_pairs jsonb;expected_urls jsonb;
BEGIN
 IF v.quota_revision<>'live-http-audit-v6' THEN PERFORM s2i_validate_preview_v5(v,d);RETURN;END IF;
 SELECT * INTO scope_row FROM s2_scope_version WHERE (workspace_id,project_id,id)=(d.workspace_id,d.project_id,d.scope_version_id);
 IF NOT FOUND OR jsonb_typeof(v.rule_policy) IS DISTINCT FROM 'array' OR jsonb_array_length(v.rule_policy)<>jsonb_array_length(d.selected_rule_ids)
 OR octet_length(v.rule_policy::text)>65536 OR octet_length(v.acquisition_roots::text)>65536 THEN RAISE EXCEPTION 'S2i invalid policy inventory';END IF;
 FOR row_policy IN SELECT value FROM jsonb_array_elements(v.rule_policy) LOOP
  IF NOT s3f_shape(row_policy,ARRAY['ruleId','targetUrls','evaluatorRevision','requiredSources','policy']) OR jsonb_typeof(row_policy->'ruleId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'S2i policy row shape';END IF;
  rid:=row_policy->>'ruleId';IF NOT d.selected_rule_ids ? rid OR (prior_rule IS NOT NULL AND prior_rule COLLATE "C">=rid COLLATE "C") THEN RAISE EXCEPTION 'S2i selected rule mismatch';END IF;prior_rule:=rid;
  IF NOT s2i_ai_rule(rid) THEN CONTINUE;END IF;
  IF row_policy->>'evaluatorRevision' IS DISTINCT FROM 'ai-robots-declaration-evidence-v1' OR row_policy->'requiredSources' IS DISTINCT FROM s2i_required_sources(rid) OR jsonb_typeof(row_policy->'targetUrls') IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'S2i exact rule revision/sources';END IF;
  pp:=row_policy->'policy';
  IF pp='null'::jsonb THEN IF row_policy->'targetUrls'<>'[]'::jsonb THEN RAISE EXCEPTION 'S2i omitted policy shape';END IF;CONTINUE;END IF;
  IF NOT s3f_shape(pp,ARRAY['ruleId','ownerDecisionVersion','ownerDeclaredAt','confirmOwnerPolicy','cells','separationPairs']) OR pp->>'ruleId' IS DISTINCT FROM rid
  OR jsonb_typeof(pp->'ownerDecisionVersion') IS DISTINCT FROM 'string' OR (pp->>'ownerDecisionVersion')!~'^[A-Za-z0-9._:-]{1,64}$'
  OR jsonb_typeof(pp->'ownerDeclaredAt') IS DISTINCT FROM 'string' OR (pp->>'ownerDeclaredAt')!~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{3}([0-9]{3})?)?Z$'
  OR pp->'confirmOwnerPolicy' IS DISTINCT FROM 'true'::jsonb OR jsonb_typeof(pp->'cells') IS DISTINCT FROM 'array' OR jsonb_array_length(pp->'cells') NOT BETWEEN 1 AND 64
  OR jsonb_typeof(pp->'separationPairs') IS DISTINCT FROM 'array' OR jsonb_array_length(pp->'separationPairs')>16 THEN RAISE EXCEPTION 'S2i explicit owner policy shape';END IF;
  IF s2i_iso((pp->>'ownerDeclaredAt')::timestamptz) IS DISTINCT FROM pp->>'ownerDeclaredAt' OR (pp->>'ownerDeclaredAt')::timestamptz>v.created_at THEN RAISE EXCEPTION 'S2i owner declaration timestamp';END IF;
  IF version IS NULL THEN version:=pp->>'ownerDecisionVersion';declared:=pp->>'ownerDeclaredAt';ELSIF version IS DISTINCT FROM pp->>'ownerDecisionVersion' OR declared IS DISTINCT FROM pp->>'ownerDeclaredAt' THEN RAISE EXCEPTION 'S2i owner declaration revision mismatch';END IF;
  IF rid<>'F-01' AND pp->'separationPairs'<>'[]'::jsonb OR rid='F-01' AND pp->'separationPairs'='[]'::jsonb THEN RAISE EXCEPTION 'S2i exact pair projection required';END IF;
  prior_cell:=NULL;
  FOR c IN SELECT value FROM jsonb_array_elements(pp->'cells') LOOP
   IF NOT s3f_shape(c,ARRAY['robotsUrl','targetUrl','purpose','agent','expectedDecision']) OR jsonb_typeof(c->'robotsUrl') IS DISTINCT FROM 'string' OR jsonb_typeof(c->'targetUrl') IS DISTINCT FROM 'string'
   OR jsonb_typeof(c->'agent') IS DISTINCT FROM 'string' OR (c->>'agent')!~'^[a-z_-][a-z0-9_-]{0,63}$'
   OR NOT s2f_enum(c->'purpose',ARRAY['SEARCH','TRAINING']) OR NOT s2f_enum(c->'expectedDecision',ARRAY['ALLOW','DISALLOW'])
   OR (rid='M-61' AND c->>'purpose'<>'SEARCH') OR (rid='M-62' AND c->>'purpose'<>'TRAINING') THEN RAISE EXCEPTION 'S2i cell shape/purpose';END IF;
   root:=c->>'robotsUrl';target:=c->>'targetUrl';path:=substring(target FROM '^https?://[^/]+(/.*)$');
   IF length(root)>4096 OR length(target)>4096 OR root!~'^https?://[a-z0-9.-]+/robots\.txt$' OR path IS NULL
   OR substring(root FROM '^https?://[^/]+') IS DISTINCT FROM substring(target FROM '^https?://[^/]+')
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(scope_row.targets) z WHERE z->>'url'=root)
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(scope_row.targets) z WHERE z->>'url'=target)
   OR path~'%([01][0-9a-fA-F]|7[fF])' OR regexp_replace(path,'%[0-9a-fA-F]{2}','','g')!~'^[A-Za-z0-9._~!$&''()*+,;=:@/?-]+$' THEN RAISE EXCEPTION 'S2i target outside exact same-origin scope/subset';END IF;
   actual_order:=s2i_cell_order(c);IF prior_cell IS NOT NULL AND prior_cell COLLATE "C">=actual_order COLLATE "C" THEN RAISE EXCEPTION 'S2i cell order/duplicate mismatch';END IF;prior_cell:=actual_order;
   IF NOT all_cells @> jsonb_build_array(c) THEN
    IF EXISTS(SELECT 1 FROM jsonb_array_elements(all_cells) x WHERE (x->>'robotsUrl',x->>'targetUrl',x->>'agent')=(root,target,c->>'agent')) THEN RAISE EXCEPTION 'S2i conflicting cell';END IF;
    all_cells:=all_cells||jsonb_build_array(c);
   END IF;
  END LOOP;
  prior_pair:=NULL;
  FOR p IN SELECT value FROM jsonb_array_elements(pp->'separationPairs') LOOP
   IF NOT s3f_shape(p,ARRAY['robotsUrl','targetUrl','searchAgent','trainingAgent']) OR jsonb_typeof(p->'robotsUrl') IS DISTINCT FROM 'string' OR jsonb_typeof(p->'targetUrl') IS DISTINCT FROM 'string'
   OR jsonb_typeof(p->'searchAgent') IS DISTINCT FROM 'string' OR jsonb_typeof(p->'trainingAgent') IS DISTINCT FROM 'string' OR p->>'searchAgent'=p->>'trainingAgent'
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(pp->'cells') x CROSS JOIN jsonb_array_elements(pp->'cells') y WHERE x->>'purpose'='SEARCH' AND y->>'purpose'='TRAINING'
     AND (x->>'robotsUrl',x->>'targetUrl',x->>'agent')=(p->>'robotsUrl',p->>'targetUrl',p->>'searchAgent')
     AND (y->>'robotsUrl',y->>'targetUrl',y->>'agent')=(p->>'robotsUrl',p->>'targetUrl',p->>'trainingAgent') AND x->>'expectedDecision'<>y->>'expectedDecision')
   THEN RAISE EXCEPTION 'S2i exact opposite separation pair required';END IF;
   actual_order:=s2i_pair_order(p);IF prior_pair IS NOT NULL AND prior_pair COLLATE "C">=actual_order COLLATE "C" THEN RAISE EXCEPTION 'S2i pair order/duplicate mismatch';END IF;prior_pair:=actual_order;all_pairs:=all_pairs||jsonb_build_array(p);
  END LOOP;
 END LOOP;
 IF version IS NULL OR jsonb_array_length(all_cells) NOT BETWEEN 1 AND 64 OR jsonb_array_length(all_pairs)>16
 OR EXISTS(SELECT 1 FROM jsonb_array_elements(all_cells) x GROUP BY x->>'robotsUrl' HAVING count(*)>32)
 OR EXISTS(SELECT 1 FROM jsonb_array_elements(all_pairs) x GROUP BY x->>'robotsUrl' HAVING count(*)>8) THEN RAISE EXCEPTION 'S2i owner policy inventory cap';END IF;
 -- Canonical reconstruct every selected projection, including null rows and unused cells.
 FOR row_policy IN SELECT value FROM jsonb_array_elements(v.rule_policy) WHERE s2i_ai_rule(value->>'ruleId') LOOP
  rid:=row_policy->>'ruleId';
  SELECT coalesce(jsonb_agg(x ORDER BY s2i_cell_order(x) COLLATE "C"),'[]'::jsonb) INTO expected_cells
   FROM jsonb_array_elements(all_cells) x WHERE (rid='M-61' AND x->>'purpose'='SEARCH') OR (rid='M-62' AND x->>'purpose'='TRAINING')
   OR (rid='F-01' AND EXISTS(SELECT 1 FROM jsonb_array_elements(all_pairs) y WHERE (x->>'robotsUrl',x->>'targetUrl')=(y->>'robotsUrl',y->>'targetUrl') AND (x->>'purpose'='SEARCH' AND x->>'agent'=y->>'searchAgent' OR x->>'purpose'='TRAINING' AND x->>'agent'=y->>'trainingAgent')));
  expected_pairs:=CASE WHEN rid='F-01' THEN all_pairs ELSE '[]'::jsonb END;
  SELECT coalesce(jsonb_agg(u ORDER BY u COLLATE "C"),'[]'::jsonb) INTO expected_urls FROM (SELECT DISTINCT x->>'robotsUrl' AS u FROM jsonb_array_elements(expected_cells) x) z;
  IF row_policy->'targetUrls' IS DISTINCT FROM expected_urls OR
    row_policy->'policy' IS DISTINCT FROM (CASE WHEN expected_cells='[]'::jsonb THEN 'null'::jsonb ELSE jsonb_build_object('ruleId',rid,'ownerDecisionVersion',version,'ownerDeclaredAt',declared,'confirmOwnerPolicy',true,'cells',expected_cells,'separationPairs',expected_pairs) END)
  THEN RAISE EXCEPTION 'S2i projection differs from exact union';END IF;
 END LOOP;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(all_cells) x WHERE NOT (d.selected_rule_ids ? (CASE WHEN x->>'purpose'='SEARCH' THEN 'M-61' ELSE 'M-62' END)) AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(all_pairs) y WHERE (x->>'robotsUrl',x->>'targetUrl')=(y->>'robotsUrl',y->>'targetUrl') AND (x->>'purpose'='SEARCH' AND x->>'agent'=y->>'searchAgent' OR x->>'purpose'='TRAINING' AND x->>'agent'=y->>'trainingAgent'))) THEN RAISE EXCEPTION 'S2i unused cell';END IF;
 SELECT coalesce(jsonb_agg(value ORDER BY ordinality),'[]'::jsonb) INTO base FROM jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE NOT s2i_ai_rule(value->>'ruleId');
 old_v:=v;old_v.quota_revision:='live-http-audit-v5';old_v.rule_policy:=base;old_d:=d;
 SELECT coalesce(jsonb_agg(value ORDER BY ordinality),'[]'::jsonb) INTO old_d.selected_rule_ids FROM jsonb_array_elements(d.selected_rule_ids) WITH ORDINALITY t(value,ordinality) WHERE NOT s2i_ai_rule(value#>>'{}');
 PERFORM s2i_validate_preview_v5(old_v,old_d);
 roots:=s2i_base_roots(base);IF roots IS DISTINCT FROM v.acquisition_roots THEN RAISE EXCEPTION 'S2i AI policy may not extend base acquisition';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(all_cells) x WHERE NOT EXISTS(SELECT 1 FROM jsonb_array_elements(roots) r WHERE r->>'rootUrl'=x->>'robotsUrl')
 OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(base) b WHERE b->'policy'<>'null'::jsonb AND (
   b->>'ruleId'='M-26' AND EXISTS(SELECT 1 FROM jsonb_array_elements(b->'policy'->'robotsPaths') rp(value) WHERE rp.value->>'robotsUrl'=x->>'robotsUrl')
   OR b->>'ruleId'='M-71' AND EXISTS(SELECT 1 FROM jsonb_array_elements(b->'policy'->'targets') st(value) WHERE st.value->>'url'=x->>'robotsUrl')))) THEN RAISE EXCEPTION 'S2i explicit existing robots root required';END IF;
END $$;
CREATE OR REPLACE FUNCTION s2d_preview_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE d s2_future_audit_draft%ROWTYPE;DECLARE s s2_scope_version%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner,true);
 d:=s2d_current_draft(NEW.workspace_id,NEW.project_id,NEW.draft_id);
 IF (SELECT count(*) FROM s2_live_preview WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 THEN RAISE EXCEPTION 'S2d preview limit'; END IF;
 IF NEW.quota_revision='live-http-audit-v6' THEN
   NEW.created_at=clock_timestamp();PERFORM s2e_validate_preview(NEW,d);NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
 END IF;
 IF NEW.quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5') THEN
   PERFORM s2e_validate_preview(NEW,d);NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
 END IF;
 IF NOT d.selected_rule_ids ? 'M-08' OR NOT NEW.expected_missing THEN RAISE EXCEPTION 'S2d M-08 explicit missing assertion required'; END IF;
 SELECT * INTO s FROM s2_scope_version WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,d.scope_version_id);
 IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(s.targets) t WHERE t->>'url'=NEW.missing_url) THEN RAISE EXCEPTION 'S2d target outside exact scope'; END IF;
 NEW.draft_sha256=d.draft_sha256;NEW.scope_version_id=d.scope_version_id;NEW.scope_sha256=d.scope_sha256;NEW.config_id=d.config_id;NEW.catalog_version=d.catalog_version;
 NEW.proof_bindings=s2d_current_proofs(NEW.workspace_id,NEW.project_id,d.scope_version_id);NEW.rule_policy=s2d_pilot_policy(d.selected_rule_ids,NEW.missing_url);
 NEW.created_at=clock_timestamp();NEW.expires_at=least(d.expires_at,s2d_proof_expiry(NEW.proof_bindings),NEW.created_at+interval '5 minutes');NEW.preview_sha256=s2d_preview_digest(NEW);RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2d_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_live_consent%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;
BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2d_live_gate();PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);c:=s2d_current_consent(NEW.workspace_id,NEW.project_id,NEW.consent_id);
   IF c.approved_by<>NEW.created_by OR c.consent_sha256<>NEW.consent_sha256 OR NEW.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d run consent mismatch'; END IF;
   v:=s2d_preview_current(NEW.workspace_id,NEW.project_id,c.preview_id);
   IF v.quota_revision='live-http-audit-v6' THEN PERFORM s2i_live_gate();END IF;
   NEW.preview_id=v.id;NEW.preview_sha256=v.preview_sha256;NEW.scope_sha256=v.scope_sha256;NEW.selected=jsonb_array_length(v.rule_policy);
   NEW.body_sha256=encode(sha256(convert_to(NEW.consent_id::text||':'||NEW.consent_sha256,'UTF8')),'hex');NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.consent_id,NEW.consent_sha256,NEW.preview_id,NEW.preview_sha256,NEW.scope_sha256,NEW.created_by,NEW.idem_key,NEW.body_sha256,NEW.mode,NEW.selected,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.consent_id,OLD.consent_sha256,OLD.preview_id,OLD.preview_sha256,OLD.scope_sha256,OLD.created_by,OLD.idem_key,OLD.body_sha256,OLD.mode,OLD.selected,OLD.created_at) THEN RAISE EXCEPTION 'S2d immutable run binding'; END IF;
 IF OLD.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal run immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' THEN PERFORM s2d_live_gate();PERFORM s2d_current_consent(OLD.workspace_id,OLD.project_id,OLD.consent_id);IF EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id,quota_revision)=(OLD.workspace_id,OLD.project_id,OLD.preview_id,'live-http-audit-v6')) THEN PERFORM s2i_live_gate();END IF;NEW.started_at=clock_timestamp();NEW.finished_at=NULL;
 ELSIF NEW.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN
   IF EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND status IN ('QUEUED','RUNNING')) THEN RAISE EXCEPTION 'S2d run still has active jobs'; END IF;
   IF NEW.status='CANCELLED' AND NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2d cancellation requires OWNER'; END IF;
   IF NEW.status='COMPLETED' AND EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND (status<>'COMPLETED' OR verdict NOT IN ('PASS','FAIL','NOT_APPLICABLE') OR NOT EXISTS(SELECT 1 FROM s2_live_result r WHERE r.workspace_id=s2_live_job.workspace_id AND r.job_id=s2_live_job.id AND r.complete))) THEN RAISE EXCEPTION 'S2d complete run has partial jobs'; END IF;
   NEW.started_at=OLD.started_at;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S2d invalid run transition'; END IF;RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2d_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE policy jsonb;DECLARE ord int;DECLARE res s2_live_result%ROWTYPE;DECLARE v2 boolean;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d run missing'; END IF;
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF TG_OP='INSERT' THEN
   IF rr.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d frozen job set'; END IF;
   SELECT t.value,t.ordinality::int INTO policy,ord FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND t.value->>'ruleId'=NEW.rule_id;
   IF NOT FOUND OR NEW.ordinal<>ord THEN RAISE EXCEPTION 'S2d job rule not in preview'; END IF;
   NEW.target_url=policy->'targetUrls'->>0;NEW.evaluator_revision=policy->>'evaluatorRevision';NEW.attempt=0;NEW.lease_until=NULL;
   IF (NOT v2 AND NEW.rule_id='M-08') OR (v2 AND NEW.evaluator_revision IN ('acquired-audit-v1','static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1','ai-robots-declaration-evidence-v1') AND policy->'policy'<>'null'::jsonb) THEN NEW.status='QUEUED';NEW.verdict=NULL;NEW.reason=NULL; ELSE NEW.status='SKIPPED';NEW.verdict='NO_DATA';NEW.reason=CASE WHEN v2 AND (NEW.rule_id IN ('M-01','M-02','M-03','M-04','M-08','M-10','M-26','M-27','M-28') OR NEW.evaluator_revision IN ('static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1','ai-robots-declaration-evidence-v1')) THEN 'POLICY_MISSING' ELSE 'LIVE_RULE_UNSUPPORTED' END; END IF;RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,NEW.rule_id,NEW.ordinal,NEW.target_url,NEW.evaluator_revision) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.run_id,OLD.id,OLD.rule_id,OLD.ordinal,OLD.target_url,OLD.evaluator_revision) THEN RAISE EXCEPTION 'S2d immutable job binding'; END IF;
 IF OLD.status IN ('SKIPPED','COMPLETED','ERROR','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal job immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' AND rr.status='RUNNING' THEN
   PERFORM s2d_live_gate();PERFORM s2d_current_consent(rr.workspace_id,rr.project_id,rr.consent_id);NEW.attempt=1;NEW.lease_until=least(rr.started_at+interval '120 seconds',clock_timestamp()+CASE WHEN v2 THEN interval '120 seconds' ELSE interval '60 seconds' END);NEW.verdict=NULL;NEW.reason=NULL;
 ELSIF NEW.status IN ('COMPLETED','ERROR','CANCELLED') THEN
   SELECT * INTO res FROM s2_live_result WHERE workspace_id=OLD.workspace_id AND job_id=OLD.id;
   IF NOT FOUND OR ROW(res.attempt,res.status,res.verdict,res.reason) IS DISTINCT FROM ROW(OLD.attempt,NEW.status,NEW.verdict,NEW.reason) THEN RAISE EXCEPTION 'S2d matching terminal result required'; END IF;
   NEW.attempt=OLD.attempt;NEW.lease_until=NULL;
 ELSE RAISE EXCEPTION 'S2d invalid job transition'; END IF;RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2e_claim(w uuid,p uuid,r uuid) RETURNS s2_live_run LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE; BEGIN
 PERFORM s2d_live_gate();PERFORM s2_lock_project(w,p,NULL,false);SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(w,p,r) FOR UPDATE;
 IF NOT FOUND OR rr.status<>'RUNNING' OR rr.started_at IS NULL OR rr.started_at+interval '120 seconds'<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(w,p,rr.preview_id) AND quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5','live-http-audit-v6')) THEN RAISE EXCEPTION 'S2e active v2 run required'; END IF;
 IF NOT EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status='RUNNING' AND attempt=1 AND lease_until>clock_timestamp()) OR EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=w AND run_id=r AND status IN ('QUEUED','RUNNING') AND (status<>'RUNNING' OR attempt<>1 OR lease_until IS NULL OR lease_until<=clock_timestamp())) THEN RAISE EXCEPTION 'S2e stale attempts'; END IF;
 IF EXISTS(SELECT 1 FROM s2_live_preview WHERE (workspace_id,project_id,id,quota_revision)=(w,p,rr.preview_id,'live-http-audit-v6')) THEN PERFORM s2i_live_gate();END IF;
 PERFORM s2d_current_consent(w,p,rr.consent_id);RETURN rr;
END; $$;
CREATE OR REPLACE FUNCTION s2d_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_evidence%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE v2 boolean;DECLARE policy jsonb;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) FOR UPDATE;
 IF NOT FOUND OR j.attempt<>NEW.attempt THEN RAISE EXCEPTION 'S2d result attempt mismatch'; END IF;
 SELECT quota_revision IN ('live-http-audit-v2','live-http-audit-v3','live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') INTO v2 FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v2 THEN
   NEW.result_revision=CASE WHEN j.evaluator_revision='ai-robots-declaration-evidence-v1' THEN 'ai-robots-declaration-http-v6' WHEN j.evaluator_revision='static-html-evidence-v1' THEN 'static-http-v3' WHEN j.evaluator_revision='static-content-evidence-v1' THEN 'static-content-http-v4' WHEN j.evaluator_revision='static-structure-evidence-v1' THEN 'static-structure-http-v5' ELSE 'acquired-audit-v1' END;
   IF NEW.result_revision='ai-robots-declaration-http-v6' AND (NEW.complete OR NEW.verdict NOT IN ('PARTIAL','NO_DATA')) THEN RAISE EXCEPTION 'S2i incomplete declaration result only';END IF;
   IF NEW.result_revision IN ('static-http-v3','static-content-http-v4','static-structure-http-v5') AND (NEW.complete OR NEW.verdict NOT IN ('FAIL','PARTIAL','NO_DATA')) THEN RAISE EXCEPTION 'S2f static result incomplete only';END IF;IF NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2e legacy evidence forbidden'; END IF;
   SELECT value INTO policy FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND value->>'ruleId'=j.rule_id;
   IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason IS DISTINCT FROM j.reason THEN RAISE EXCEPTION 'S2e unsupported result mismatch'; END IF;
   ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2e cancel unauthorized'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e consent stale invalid'; END IF;
   ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2e lease stale invalid'; END IF;
   ELSE
     PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
     IF NEW.result_revision='ai-robots-declaration-http-v6' THEN PERFORM s2i_live_gate();END IF;
     IF NEW.status<>'COMPLETED' OR j.evaluator_revision NOT IN ('acquired-audit-v1','static-html-evidence-v1','static-content-evidence-v1','static-structure-evidence-v1','ai-robots-declaration-evidence-v1') THEN RAISE EXCEPTION 'S2e typed completed result required'; END IF;
     IF NEW.verdict='PASS' AND (NOT NEW.complete OR NEW.missing_sources<>'[]'::jsonb OR j.rule_id IN ('M-02','M-03','M-10','M-26','M-27','M-28')) THEN RAISE EXCEPTION 'S2e unsupported complete PASS'; END IF;
     IF NEW.verdict='NOT_APPLICABLE' AND (j.rule_id<>'M-04' OR policy->'policy'->'pairs' IS DISTINCT FROM '[]'::jsonb OR NOT NEW.complete OR NEW.reason<>'NO_LEGACY_ALIAS_POLICY') THEN RAISE EXCEPTION 'S2e N/A requires explicit empty alias policy'; END IF;
   END IF;
   IF EXISTS(SELECT 1 FROM jsonb_array_elements(NEW.reason_codes||NEW.missing_sources) x WHERE jsonb_typeof(x)<>'string' OR length(x#>>'{}')>64 OR (x#>>'{}') !~ '^[A-Za-z0-9._:-]+$') THEN RAISE EXCEPTION 'S2e result code shape'; END IF;
   IF NEW.reason_codes='[]'::jsonb THEN NEW.reason_codes=jsonb_build_array(NEW.reason); END IF;
   NEW.created_at=clock_timestamp();RETURN NEW;
 END IF;
 IF NEW.result_revision<>'http-live-m08-v1' OR NEW.verdict='NOT_APPLICABLE' THEN RAISE EXCEPTION 'S2e V1 result protected'; END IF;

 IF NEW.status='SKIPPED' THEN IF j.status<>'SKIPPED' OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'LIVE_RULE_UNSUPPORTED' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d unsupported result mismatch'; END IF;
 ELSIF NEW.status='CANCELLED' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR NEW.verdict<>'NO_DATA' OR NEW.reason<>'CANCELLED' OR NEW.evidence_id IS NOT NULL OR NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=NEW.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2d cancel result unauthorized'; END IF;
 ELSIF NEW.status='ERROR' AND NEW.reason='CONSENT_STALE' THEN IF j.status NOT IN ('QUEUED','RUNNING') OR s2d_consent_is_current(rr.workspace_id,rr.project_id,rr.consent_id) OR NEW.verdict<>'NO_DATA' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d consent stale result invalid'; END IF;
 ELSIF NEW.status='ERROR' AND NEW.reason='LEASE_EXPIRED' THEN IF j.status<>'RUNNING' OR j.lease_until>clock_timestamp() OR NEW.verdict<>'NO_DATA' OR NEW.evidence_id IS NOT NULL THEN RAISE EXCEPTION 'S2d stale lease result invalid'; END IF;
 ELSE
   PERFORM s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
   IF NEW.evidence_id IS NULL THEN IF NEW.status<>'ERROR' OR NEW.verdict<>'NO_DATA' THEN RAISE EXCEPTION 'S2d non-observed result invalid'; END IF;
   ELSE
     SELECT * INTO e FROM s2_live_evidence WHERE (workspace_id,project_id,run_id,job_id,attempt,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt,NEW.evidence_id);
     IF NOT FOUND THEN RAISE EXCEPTION 'S2d evidence missing'; END IF;
     IF e.http_status IN (401,403,429) OR e.http_status>=500 OR e.http_status<200 THEN NEW.verdict='NO_DATA';NEW.complete=false;NEW.reason='HTTP_RESPONSE_UNAVAILABLE';NEW.status='COMPLETED';
     ELSIF e.http_status IN (404,410) AND e.complete_body THEN NEW.verdict='PASS';NEW.complete=true;NEW.reason='MISSING_STATUS_CORRECT';NEW.status='COMPLETED';
     ELSIF e.http_status IN (404,410) THEN NEW.verdict='PARTIAL';NEW.complete=false;NEW.reason='HTTP_TRACE_INCOMPLETE';NEW.status='COMPLETED';
     ELSE NEW.verdict='FAIL';NEW.complete=e.complete_body;NEW.reason='MISSING_STATUS_WRONG';NEW.status='COMPLETED';END IF;
   END IF;
 END IF;NEW.created_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE OR REPLACE FUNCTION s2f_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision NOT IN ('live-http-audit-v3','live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') THEN RAISE EXCEPTION 'S2f v3 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2f exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2f committed DIAL before finalized walk required';END IF;
 policies:=s2f_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2f static policy target missing';END IF;
 IF v.quota_revision IN ('live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') AND EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-html-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2g v4 static evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2f normalized evidence cap';END IF;
 PERFORM s2f_validate_facts(NEW.normalized_payload,policies,c,i.target_url LIKE 'https://%');
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-html-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v3_static_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v3_static_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2f artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s2g_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision NOT IN ('live-http-audit-v4','live-http-audit-v5','live-http-audit-v6') THEN RAISE EXCEPTION 'S2g v4 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2g exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2g committed DIAL before finalized walk required';END IF;
 policies:=s2g_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2g static policy target missing';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-content-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2g content evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2g normalized evidence cap';END IF;
 PERFORM s2g_validate_facts(NEW.normalized_payload,policies,c,i.target_url);
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-content-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v4_content_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v4_content_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2g artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s2h_static_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policies jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision NOT IN ('live-http-audit-v5','live-http-audit-v6') THEN RAISE EXCEPTION 'S2h v5 required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2h exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status<200 OR w.root_url IS DISTINCT FROM i.target_url OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2h committed DIAL before finalized walk required';END IF;
 policies:=s2h_target_policies(v.rule_policy,i.target_url);IF policies='[]'::jsonb THEN RAISE EXCEPTION 'S2h static policy target missing';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(policies) t WHERE NOT EXISTS(
   SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id)
    AND j.rule_id=t->>'ruleId' AND j.evaluator_revision='static-structure-evidence-v1' AND j.status='RUNNING' AND j.attempt=1)) THEN RAISE EXCEPTION 'S2h structure evidence requires every targeted job active';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2h normalized evidence cap';END IF;
 PERFORM s2h_validate_facts(NEW.normalized_payload,policies,c,i.target_url);
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=encode(sha256(convert_to(i.target_url,'UTF8')),'hex');NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=encode(sha256(convert_to(policies::text,'UTF8')),'hex');NEW.normalizer_revision:='static-structure-evidence-v1';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewSha256',NEW.preview_sha256,'consentSha256',NEW.consent_sha256,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'facts',NEW.normalized_payload)::text,'UTF8');
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v5_structure_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v5_structure_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2h artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE TABLE s2_live_v6_ai_robots_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,walk_id uuid NOT NULL,dial_intent_id uuid NOT NULL,id uuid NOT NULL,
 consent_id uuid NOT NULL,consent_sha256 varchar(64) NOT NULL,preview_id uuid NOT NULL,preview_sha256 varchar(64) NOT NULL,
 scope_version_id uuid NOT NULL,scope_sha256 varchar(64) NOT NULL,config_id uuid NOT NULL,catalog_version varchar(64) NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 root_ordinal int NOT NULL CHECK(root_ordinal BETWEEN 1 AND 8),hop_index int NOT NULL CHECK(hop_index=0),
 target_sha256 varchar(64) NOT NULL CHECK(target_sha256~'^[0-9a-f]{64}$'),body_sha256 varchar(64) NOT NULL CHECK(body_sha256~'^[0-9a-f]{64}$'),
 body_bytes int NOT NULL CHECK(body_bytes BETWEEN 0 AND 1048576),http_status int NOT NULL CHECK(http_status BETWEEN 100 AND 599),tls_verified boolean NOT NULL,body_complete boolean NOT NULL,
 observed_at timestamptz NOT NULL,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 policy_sha256 varchar(64) NOT NULL CHECK(policy_sha256~'^[0-9a-f]{64}$'),normalizer_revision varchar(40) NOT NULL CHECK(normalizer_revision='ai-robots-declaration-evidence-v1'),
 owner_decision_version varchar(64) NOT NULL CHECK(owner_decision_version~'^[A-Za-z0-9._:-]{1,64}$'),owner_declared_at timestamptz NOT NULL,
 owner_policy_trust varchar(32) NOT NULL CHECK(owner_policy_trust='OWNER_DECLARED_POLICY'),authorizes_metric_pass boolean NOT NULL DEFAULT false CHECK(NOT authorizes_metric_pass),
 normalized_payload jsonb NOT NULL,artifact_sha256 varchar(64) NOT NULL CHECK(artifact_sha256~'^[0-9a-f]{64}$'),artifact_bytes int NOT NULL CHECK(artifact_bytes BETWEEN 1 AND 65536),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,dial_intent_id),UNIQUE(workspace_id,run_id,walk_id),UNIQUE(workspace_id,run_id,root_ordinal),
 FOREIGN KEY(workspace_id,project_id,run_id,walk_id) REFERENCES s2_live_v2_walk(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,dial_intent_id) REFERENCES s2_live_v2_intent(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,dial_intent_id) REFERENCES s2_live_v2_completion(workspace_id,intent_id),
 FOREIGN KEY(workspace_id,project_id,config_id) REFERENCES s1_config(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 CHECK(isfinite(observed_at) AND isfinite(recorded_at) AND isfinite(owner_declared_at) AND observed_at<=recorded_at)
);
CREATE TABLE s2_live_v6_rule_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,evidence_id uuid NOT NULL,
 PRIMARY KEY(workspace_id,job_id,evidence_id),
 FOREIGN KEY(workspace_id,job_id) REFERENCES s2_live_result(workspace_id,job_id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,evidence_id) REFERENCES s2_live_v6_ai_robots_evidence(workspace_id,project_id,run_id,id)
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_v6_ai_robots_evidence','s2_live_v6_rule_evidence'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2i_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2i_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END $$;
CREATE FUNCTION s2i_root_policy(policy_rows jsonb,target text) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
 WITH projected AS (SELECT value->>'ruleId' AS rid,value->'policy' AS p FROM jsonb_array_elements(policy_rows)
  WHERE value->>'evaluatorRevision'='ai-robots-declaration-evidence-v1' AND value->'policy'<>'null'::jsonb AND value->'targetUrls' ? target),
 cells AS (SELECT DISTINCT c FROM projected CROSS JOIN LATERAL jsonb_array_elements(p->'cells') c WHERE c->>'robotsUrl'=target),
 pairs AS (SELECT DISTINCT x FROM projected CROSS JOIN LATERAL jsonb_array_elements(p->'separationPairs') x WHERE x->>'robotsUrl'=target)
 SELECT CASE WHEN NOT EXISTS(SELECT 1 FROM projected) THEN NULL ELSE jsonb_build_object(
 'ownerDecisionVersion',(SELECT min(p->>'ownerDecisionVersion') FROM projected),'ownerDeclaredAt',(SELECT min(p->>'ownerDeclaredAt') FROM projected),
 'ruleIds',(SELECT jsonb_agg(rid ORDER BY rid COLLATE "C") FROM projected),
 'cells',(SELECT coalesce(jsonb_agg(c ORDER BY s2i_cell_order(c) COLLATE "C"),'[]'::jsonb) FROM cells),
 'pairs',(SELECT coalesce(jsonb_agg(x ORDER BY s2i_pair_order(x) COLLATE "C"),'[]'::jsonb) FROM pairs)) END
$$;
CREATE FUNCTION s2i_validate_facts(q jsonb,policy jsonb,c s2_live_v2_completion,target text) RETURNS void LANGUAGE plpgsql AS $$
DECLARE ready boolean;state text;cell jsonb;f jsonb;p jsonb;sf jsonb;tf jsonb;
DECLARE pos int:=0;search_ord int;training_ord int;pair_ord int:=0;expected_comparison text;
BEGIN
 IF NOT s3f_shape(q,ARRAY['bodyState','cells','pairs']) OR NOT s2f_enum(q->'bodyState',ARRAY['READY_200_UTF8_TEXT','NON_SUCCESS','BODY_INCOMPLETE','UNSUPPORTED_MEDIA','NON_IDENTITY','INVALID_ENCODING','PARSER_LIMIT','UNSUPPORTED_SYNTAX'])
 OR jsonb_typeof(q->'cells') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'cells') IS DISTINCT FROM jsonb_array_length(policy->'cells')
 OR jsonb_typeof(q->'pairs') IS DISTINCT FROM 'array' OR jsonb_array_length(q->'pairs') IS DISTINCT FROM jsonb_array_length(policy->'pairs')
 OR target LIKE 'https://%' AND c.tls_verified IS NOT TRUE THEN RAISE EXCEPTION 'S2i receipt shape/source';END IF;
 state:=q->>'bodyState';ready:=state='READY_200_UTF8_TEXT';
 IF (state='NON_SUCCESS' AND c.http_status=200) OR (state='BODY_INCOMPLETE' AND (c.http_status<>200 OR c.complete_body))
 OR (state NOT IN ('NON_SUCCESS','BODY_INCOMPLETE') AND (c.http_status<>200 OR NOT c.complete_body))
 OR (ready AND c.body_bytes>512000) THEN RAISE EXCEPTION 'S2i incompatible body state';END IF;
 FOR cell IN SELECT value FROM jsonb_array_elements(policy->'cells') LOOP
  f:=q->'cells'->pos;pos:=pos+1;
  IF NOT s3f_shape(f,ARRAY['cellOrdinal','targetUrlSha256','purpose','agent','expectedDecision','observedDecision','decisionSource','group','winningLineOrdinal','winningSpecificity','winningRuleSha256','comparison'])
  OR f->'cellOrdinal' IS DISTINCT FROM to_jsonb(pos) OR f->'targetUrlSha256' IS DISTINCT FROM to_jsonb(s2i_sha(cell->>'targetUrl'))
  OR (f->'purpose',f->'agent',f->'expectedDecision') IS DISTINCT FROM (cell->'purpose',cell->'agent',cell->'expectedDecision') THEN RAISE EXCEPTION 'S2i exact cell identity/order';END IF;
  IF NOT ready THEN
   IF (f->'observedDecision',f->'decisionSource',f->'group',f->'winningLineOrdinal',f->'winningSpecificity',f->'winningRuleSha256',f->'comparison') IS DISTINCT FROM
    ('null'::jsonb,'null'::jsonb,'null'::jsonb,'null'::jsonb,'null'::jsonb,'null'::jsonb,'null'::jsonb) THEN RAISE EXCEPTION 'S2i unknown source cannot assert decision';END IF;
   CONTINUE;
  END IF;
  IF NOT s2f_enum(f->'observedDecision',ARRAY['ALLOW','DISALLOW']) OR NOT s2f_enum(f->'decisionSource',ARRAY['MATCHED_RULE','DEFAULT_NO_MATCH_ALLOW'])
  OR f->>'comparison' IS DISTINCT FROM (CASE WHEN f->'observedDecision'=f->'expectedDecision' THEN 'MATCH' ELSE 'CONFLICT' END) THEN RAISE EXCEPTION 'S2i decision/comparison';END IF;
  IF f->>'decisionSource'='DEFAULT_NO_MATCH_ALLOW' THEN
   IF (f->>'observedDecision',f->>'group',f->'winningLineOrdinal',f->'winningSpecificity',f->'winningRuleSha256') IS DISTINCT FROM ('ALLOW','NO_MATCH','null'::jsonb,'null'::jsonb,'null'::jsonb) THEN RAISE EXCEPTION 'S2i invalid default decision';END IF;
  ELSIF NOT s2f_enum(f->'group',ARRAY['EXACT','WILDCARD']) OR NOT s2f_int(f->'winningLineOrdinal',1,20000) OR NOT s2f_int(f->'winningSpecificity',1,1024)
  OR jsonb_typeof(f->'winningRuleSha256') IS DISTINCT FROM 'string' OR (f->>'winningRuleSha256')!~'^[0-9a-f]{64}$' THEN RAISE EXCEPTION 'S2i matched rule metadata';END IF;
 END LOOP;
 FOR p IN SELECT value FROM jsonb_array_elements(policy->'pairs') LOOP
  SELECT ordinality::int INTO STRICT search_ord FROM jsonb_array_elements(policy->'cells') WITH ORDINALITY t(value,ordinality) WHERE (value->>'targetUrl',value->>'purpose',value->>'agent')=(p->>'targetUrl','SEARCH',p->>'searchAgent');
  SELECT ordinality::int INTO STRICT training_ord FROM jsonb_array_elements(policy->'cells') WITH ORDINALITY t(value,ordinality) WHERE (value->>'targetUrl',value->>'purpose',value->>'agent')=(p->>'targetUrl','TRAINING',p->>'trainingAgent');
  f:=q->'pairs'->pair_ord;pair_ord:=pair_ord+1;sf:=q->'cells'->(search_ord-1);tf:=q->'cells'->(training_ord-1);
  expected_comparison:=CASE WHEN NOT ready THEN NULL WHEN sf->>'comparison'='MATCH' AND tf->>'comparison'='MATCH' THEN 'SEPARATION_MATCH' ELSE 'SEPARATION_CONFLICT' END;
  IF NOT s3f_shape(f,ARRAY['searchCellOrdinal','trainingCellOrdinal','comparison']) OR f->'searchCellOrdinal' IS DISTINCT FROM to_jsonb(search_ord)
  OR f->'trainingCellOrdinal' IS DISTINCT FROM to_jsonb(training_ord) OR sf->'expectedDecision'=tf->'expectedDecision'
  OR f->'comparison' IS DISTINCT FROM coalesce(to_jsonb(expected_comparison),'null'::jsonb) THEN RAISE EXCEPTION 'S2i paired contrast mismatch';END IF;
 END LOOP;
END $$;
CREATE FUNCTION s2i_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;DECLARE w s2_live_v2_walk%ROWTYPE;DECLARE i s2_live_v2_intent%ROWTYPE;DECLARE c s2_live_v2_completion%ROWTYPE;DECLARE policy jsonb;DECLARE bytes bytea;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO v FROM s2_live_preview WHERE (workspace_id,project_id,id)=(rr.workspace_id,rr.project_id,rr.preview_id);
 IF v.quota_revision<>'live-http-audit-v6' OR NEW.authorizes_metric_pass THEN RAISE EXCEPTION 'S2i v6 declaration source required';END IF;
 SELECT * INTO i FROM s2_live_v2_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dial_intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR i.hop<>0 OR i.walk_id<>NEW.walk_id THEN RAISE EXCEPTION 'S2i exact first-hop DIAL required';END IF;
 SELECT * INTO w FROM s2_live_v2_walk WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.walk_id);
 SELECT * INTO c FROM s2_live_v2_completion WHERE (workspace_id,project_id,run_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,i.id);
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.http_status IS NULL OR c.receipt_sha256 IS NULL OR c.observed_at IS NULL OR w.root_url IS DISTINCT FROM i.target_url
 OR EXISTS(SELECT 1 FROM s2_live_v2_walk_evidence x WHERE x.workspace_id=NEW.workspace_id AND x.walk_id=w.id) THEN RAISE EXCEPTION 'S2i committed DIAL before finalized walk required';END IF;
 policy:=s2i_root_policy(v.rule_policy,i.target_url);IF policy IS NULL OR policy->'cells'='[]'::jsonb THEN RAISE EXCEPTION 'S2i exact root policy required';END IF;
 IF EXISTS(SELECT 1 FROM jsonb_array_elements_text(policy->'ruleIds') t(rid) WHERE NOT EXISTS(SELECT 1 FROM s2_live_job j WHERE (j.workspace_id,j.project_id,j.run_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) AND j.rule_id=t.rid AND j.evaluator_revision='ai-robots-declaration-evidence-v1' AND j.status='RUNNING' AND j.attempt=1 AND j.lease_until>clock_timestamp())) THEN RAISE EXCEPTION 'S2i active targeted attempts required';END IF;
 IF octet_length(NEW.normalized_payload::text)>65536 THEN RAISE EXCEPTION 'S2i normalized evidence cap';END IF;
 PERFORM s2i_validate_facts(NEW.normalized_payload,policy,c,i.target_url);
 -- The normalizer supplies facts only. If a persistence caller additionally supplies identity
 -- or artifact metadata, reject mismatches rather than silently accepting a forged claim.
 IF NEW.consent_id IS NOT NULL AND NEW.consent_id IS DISTINCT FROM rr.consent_id
 OR NEW.consent_sha256 IS NOT NULL AND NEW.consent_sha256 IS DISTINCT FROM rr.consent_sha256
 OR NEW.preview_id IS NOT NULL AND NEW.preview_id IS DISTINCT FROM rr.preview_id
 OR NEW.preview_sha256 IS NOT NULL AND NEW.preview_sha256 IS DISTINCT FROM rr.preview_sha256
 OR NEW.scope_version_id IS NOT NULL AND NEW.scope_version_id IS DISTINCT FROM v.scope_version_id
 OR NEW.scope_sha256 IS NOT NULL AND NEW.scope_sha256 IS DISTINCT FROM rr.scope_sha256
 OR NEW.config_id IS NOT NULL AND NEW.config_id IS DISTINCT FROM v.config_id
 OR NEW.catalog_version IS NOT NULL AND NEW.catalog_version IS DISTINCT FROM v.catalog_version
 OR NEW.attempt IS NOT NULL AND NEW.attempt<>1 OR NEW.root_ordinal IS NOT NULL AND NEW.root_ordinal<>w.ordinal OR NEW.hop_index IS NOT NULL AND NEW.hop_index<>i.hop
 OR NEW.target_sha256 IS NOT NULL AND NEW.target_sha256 IS DISTINCT FROM s2i_sha(i.target_url)
 OR NEW.body_sha256 IS NOT NULL AND NEW.body_sha256 IS DISTINCT FROM c.receipt_sha256
 OR NEW.body_bytes IS NOT NULL AND NEW.body_bytes IS DISTINCT FROM c.body_bytes OR NEW.http_status IS NOT NULL AND NEW.http_status IS DISTINCT FROM c.http_status
 OR NEW.tls_verified IS NOT NULL AND NEW.tls_verified IS DISTINCT FROM c.tls_verified OR NEW.body_complete IS NOT NULL AND NEW.body_complete IS DISTINCT FROM c.complete_body
 OR NEW.observed_at IS NOT NULL AND NEW.observed_at IS DISTINCT FROM c.observed_at
 OR NEW.policy_sha256 IS NOT NULL AND NEW.policy_sha256 IS DISTINCT FROM s2i_sha(policy::text)
 OR NEW.normalizer_revision IS NOT NULL AND NEW.normalizer_revision<>'ai-robots-declaration-evidence-v1'
 OR NEW.owner_decision_version IS NOT NULL AND NEW.owner_decision_version IS DISTINCT FROM policy->>'ownerDecisionVersion'
 OR NEW.owner_declared_at IS NOT NULL AND NEW.owner_declared_at IS DISTINCT FROM (policy->>'ownerDeclaredAt')::timestamptz
 OR NEW.owner_policy_trust IS NOT NULL AND NEW.owner_policy_trust<>'OWNER_DECLARED_POLICY'
 THEN RAISE EXCEPTION 'S2i forged source binding';END IF;
 NEW.consent_id:=rr.consent_id;NEW.consent_sha256:=rr.consent_sha256;NEW.preview_id:=rr.preview_id;NEW.preview_sha256:=rr.preview_sha256;
 NEW.scope_version_id:=v.scope_version_id;NEW.scope_sha256:=rr.scope_sha256;NEW.config_id:=v.config_id;NEW.catalog_version:=v.catalog_version;NEW.attempt:=1;
 NEW.root_ordinal:=w.ordinal;NEW.hop_index:=i.hop;NEW.target_sha256:=s2i_sha(i.target_url);NEW.body_sha256:=c.receipt_sha256;NEW.body_bytes:=c.body_bytes;NEW.http_status:=c.http_status;NEW.tls_verified:=c.tls_verified;NEW.body_complete:=c.complete_body;NEW.observed_at:=c.observed_at;
 NEW.policy_sha256:=s2i_sha(policy::text);NEW.normalizer_revision:='ai-robots-declaration-evidence-v1';NEW.owner_decision_version:=policy->>'ownerDecisionVersion';NEW.owner_declared_at:=(policy->>'ownerDeclaredAt')::timestamptz;NEW.owner_policy_trust:='OWNER_DECLARED_POLICY';
 bytes:=convert_to(jsonb_build_object('normalizerRevision',NEW.normalizer_revision,'workspaceId',NEW.workspace_id,'projectId',NEW.project_id,'runId',NEW.run_id,'walkId',NEW.walk_id,'dialIntentId',NEW.dial_intent_id,'attempt',NEW.attempt,'rootOrdinal',NEW.root_ordinal,'hopIndex',NEW.hop_index,'previewId',NEW.preview_id,'previewSha256',NEW.preview_sha256,'consentId',NEW.consent_id,'consentSha256',NEW.consent_sha256,'scopeVersionId',NEW.scope_version_id,'scopeSha256',NEW.scope_sha256,'configId',NEW.config_id,'catalogVersion',NEW.catalog_version,'targetSha256',NEW.target_sha256,'bodySha256',NEW.body_sha256,'bodyBytes',NEW.body_bytes,'status',NEW.http_status,'tlsVerified',NEW.tls_verified,'bodyComplete',NEW.body_complete,'observedEpoch',extract(epoch FROM NEW.observed_at),'policySha256',NEW.policy_sha256,'ownerDecisionVersion',NEW.owner_decision_version,'ownerDeclaredAt',s2i_iso(NEW.owner_declared_at),'ownerPolicyTrust',NEW.owner_policy_trust,'authorizesMetricPass',false,'facts',NEW.normalized_payload)::text,'UTF8');
 IF NEW.artifact_bytes IS NOT NULL AND NEW.artifact_bytes IS DISTINCT FROM octet_length(bytes)
 OR NEW.artifact_sha256 IS NOT NULL AND NEW.artifact_sha256 IS DISTINCT FROM encode(sha256(bytes),'hex') THEN RAISE EXCEPTION 'S2i forged artifact digest';END IF;
 NEW.artifact_bytes:=octet_length(bytes);NEW.artifact_sha256:=encode(sha256(bytes),'hex');NEW.recorded_at:=clock_timestamp();
 IF (SELECT count(*) FROM s2_live_v6_ai_robots_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(artifact_bytes) FROM s2_live_v6_ai_robots_evidence WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.artifact_bytes>16777216 THEN RAISE EXCEPTION 'S2i artifact quota';END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER s2i_evidence_insert BEFORE INSERT ON s2_live_v6_ai_robots_evidence FOR EACH ROW EXECUTE FUNCTION s2i_evidence_guard();
-- Derive root outcomes from typed facts independently; no worker-supplied assessment or PASS/FAIL.
CREATE FUNCTION s2i_root_outcome(q jsonb,rid text) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
 WITH comps AS (
 SELECT x->>'comparison' AS comp FROM jsonb_array_elements(q->'cells') x WHERE (rid='M-61' AND x->>'purpose'='SEARCH') OR (rid='M-62' AND x->>'purpose'='TRAINING')
 UNION ALL SELECT x->>'comparison' FROM jsonb_array_elements(q->'pairs') x WHERE rid='F-01'
 )
 SELECT jsonb_build_object('informative',coalesce(bool_or(comp IS NOT NULL),false),'conflict',coalesce(bool_or(comp IN ('CONFLICT','SEPARATION_CONFLICT')),false),'match',coalesce(bool_or(comp IN ('MATCH','SEPARATION_MATCH')),false),'unavailable',CASE WHEN coalesce(bool_or(comp IS NOT NULL),false) THEN NULL ELSE coalesce(q->>'bodyState','SOURCE_UNAVAILABLE') END) FROM comps
$$;
CREATE FUNCTION s2i_link_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_v6_ai_robots_evidence%ROWTYPE;DECLARE r s2_live_result%ROWTYPE;
BEGIN
 rr:=s2e_claim(NEW.workspace_id,NEW.project_id,NEW.run_id);
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 IF NOT FOUND OR j.status<>'RUNNING' OR j.attempt<>1 OR j.evaluator_revision<>'ai-robots-declaration-evidence-v1' THEN RAISE EXCEPTION 'S2i exact declaration attempt';END IF;
 SELECT * INTO r FROM s2_live_result WHERE (workspace_id,project_id,run_id,job_id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id);
 SELECT * INTO e FROM s2_live_v6_ai_robots_evidence WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.evidence_id);
 IF NOT FOUND OR r.result_revision IS DISTINCT FROM 'ai-robots-declaration-http-v6' OR r.attempt<>j.attempt OR r.verdict<>'PARTIAL' OR e.attempt<>j.attempt OR s2i_root_outcome(e.normalized_payload,j.rule_id)->'informative' IS DISTINCT FROM 'true'::jsonb
 OR NOT EXISTS(SELECT 1 FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) pr CROSS JOIN LATERAL jsonb_array_elements_text(pr->'targetUrls') t(url)
   WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND pr->>'ruleId'=j.rule_id AND s2i_sha(t.url)=e.target_sha256)
 THEN RAISE EXCEPTION 'S2i exact informative root link required';END IF;RETURN NEW;
END $$;
CREATE TRIGGER s2i_link_insert BEFORE INSERT ON s2_live_v6_rule_evidence FOR EACH ROW EXECUTE FUNCTION s2i_link_guard();
CREATE FUNCTION s2i_result_evidence_commit() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rid text;DECLARE policy jsonb;DECLARE expected_ids uuid[];DECLARE actual_ids uuid[];DECLARE expected_verdict text;DECLARE expected_reasons jsonb;DECLARE expected_missing jsonb;DECLARE conflict_reason text;DECLARE match_reason text;DECLARE any_known boolean;
BEGIN
 IF NEW.result_revision<>'ai-robots-declaration-http-v6' THEN RETURN NULL;END IF;
 SELECT j.rule_id,pr.value INTO rid,policy FROM s2_live_job j JOIN s2_live_run r ON (r.workspace_id,r.project_id,r.id)=(j.workspace_id,j.project_id,j.run_id)
 JOIN s2_live_preview v ON (v.workspace_id,v.project_id,v.id)=(r.workspace_id,r.project_id,r.preview_id)
 CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) pr(value)
 WHERE (j.workspace_id,j.project_id,j.run_id,j.id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) AND pr.value->>'ruleId'=j.rule_id AND v.quota_revision='live-http-audit-v6';
 IF NOT FOUND OR NOT s2i_ai_rule(rid) THEN RAISE EXCEPTION 'S2i result policy missing';END IF;
 IF EXISTS(SELECT 1 FROM s2_live_v2_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id)
 OR EXISTS(SELECT 1 FROM s2_live_v3_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id)
 OR EXISTS(SELECT 1 FROM s2_live_v4_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id)
 OR EXISTS(SELECT 1 FROM s2_live_v5_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id) THEN RAISE EXCEPTION 'S2i incompatible evidence family';END IF;
 SELECT coalesce(array_agg(evidence_id ORDER BY evidence_id),ARRAY[]::uuid[]) INTO actual_ids FROM s2_live_v6_rule_evidence WHERE workspace_id=NEW.workspace_id AND job_id=NEW.job_id;
 IF NEW.status<>'COMPLETED' THEN
  IF cardinality(actual_ids)<>0 OR NEW.verdict<>'NO_DATA' OR NEW.complete THEN RAISE EXCEPTION 'S2i noncompleted result cannot link facts';END IF;RETURN NULL;
 END IF;
 conflict_reason:=CASE rid WHEN 'M-61' THEN 'AI_SEARCH_DECLARATION_CONFLICT_CANDIDATE' WHEN 'M-62' THEN 'AI_TRAINING_DECLARATION_CONFLICT_CANDIDATE' ELSE 'AI_SEARCH_TRAINING_SEPARATION_CONFLICT_CANDIDATE' END;
 match_reason:=CASE rid WHEN 'M-61' THEN 'AI_SEARCH_DECLARATION_MATCH' WHEN 'M-62' THEN 'AI_TRAINING_DECLARATION_MATCH' ELSE 'AI_SEARCH_TRAINING_SEPARATION_MATCH' END;
 WITH facts AS MATERIALIZED(
  SELECT e.id,s2i_root_outcome(e.normalized_payload,rid) AS outcome
  FROM jsonb_array_elements_text(policy->'targetUrls') t(url)
  LEFT JOIN s2_live_v6_ai_robots_evidence e ON (e.workspace_id,e.project_id,e.run_id,e.target_sha256)=(NEW.workspace_id,NEW.project_id,NEW.run_id,s2i_sha(t.url))
 ), reasons AS (
  SELECT conflict_reason AS reason,0 AS priority WHERE EXISTS(SELECT 1 FROM facts WHERE outcome->'conflict'='true'::jsonb)
  UNION ALL SELECT match_reason,1 WHERE EXISTS(SELECT 1 FROM facts WHERE outcome->'match'='true'::jsonb)
  UNION ALL SELECT DISTINCT coalesce(outcome->>'unavailable','SOURCE_UNAVAILABLE'),2 FROM facts WHERE outcome->'informative' IS DISTINCT FROM 'true'::jsonb
 ), missing AS (
  SELECT value FROM jsonb_array_elements_text(policy->'requiredSources') WHERE value<>'HTTP'
  UNION SELECT 'HTTP' WHERE EXISTS(SELECT 1 FROM facts WHERE outcome->'informative' IS DISTINCT FROM 'true'::jsonb)
 )
 SELECT (SELECT coalesce(array_agg(id ORDER BY id) FILTER(WHERE outcome->'informative'='true'::jsonb),ARRAY[]::uuid[]) FROM facts),
 (SELECT EXISTS(SELECT 1 FROM facts WHERE outcome->'informative'='true'::jsonb)),
 (SELECT coalesce(jsonb_agg(reason ORDER BY priority,reason COLLATE "C"),'["SOURCE_UNAVAILABLE"]'::jsonb) FROM reasons),
 (SELECT coalesce(jsonb_agg(value ORDER BY value COLLATE "C"),'[]'::jsonb) FROM missing)
 INTO expected_ids,any_known,expected_reasons,expected_missing;
 expected_verdict:=CASE WHEN any_known THEN 'PARTIAL' ELSE 'NO_DATA' END;
 IF policy->'policy'='null'::jsonb OR actual_ids IS DISTINCT FROM expected_ids OR NEW.verdict<>expected_verdict OR NEW.complete
 OR NEW.attempt<>1 OR NEW.reason_codes IS DISTINCT FROM expected_reasons OR NEW.reason IS DISTINCT FROM expected_reasons->>0 OR NEW.missing_sources IS DISTINCT FROM expected_missing THEN RAISE EXCEPTION 'S2i exact declaration aggregate requires all informative scoped roots';END IF;RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s2i_result_evidence_commit AFTER INSERT ON s2_live_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2i_result_evidence_commit();
