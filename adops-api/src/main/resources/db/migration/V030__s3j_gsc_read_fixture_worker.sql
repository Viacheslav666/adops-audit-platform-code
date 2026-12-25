-- S3j-B: immutable bounded local fixture GSC read control plane. No real provider authority.
CREATE TABLE s3_gsc_fixture_worker_binding(
 role_name text PRIMARY KEY CHECK(role_name IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2')),
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,read_descriptor_sha256 text NOT NULL CHECK(read_descriptor_sha256~'^[0-9a-f]{64}$'),
 grant_descriptor_sha256 text NOT NULL CHECK(grant_descriptor_sha256~'^[0-9a-f]{64}$'),property_sha256 text NOT NULL CHECK(property_sha256~'^[0-9a-f]{64}$'),
 client_sha256 text NOT NULL CHECK(client_sha256~'^[0-9a-f]{64}$'),FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id));
ALTER TABLE s3_gsc_fixture_worker_binding ENABLE ROW LEVEL SECURITY;
ALTER TABLE s3_gsc_fixture_worker_binding FORCE ROW LEVEL SECURITY;
CREATE POLICY s3j_worker_binding_scope ON s3_gsc_fixture_worker_binding USING(current_user='adops_owner' OR current_user=session_user AND role_name=current_user::text)
WITH CHECK(current_user='adops_owner');
CREATE TRIGGER s3j_worker_binding_immutable BEFORE UPDATE OR DELETE ON s3_gsc_fixture_worker_binding FOR EACH ROW EXECUTE FUNCTION s2_immutable();
CREATE TRIGGER s3j_worker_binding_no_truncate BEFORE TRUNCATE ON s3_gsc_fixture_worker_binding FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable();
CREATE FUNCTION s3j_read_is_worker() RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT current_user=session_user AND current_user IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2')
 AND EXISTS(SELECT 1 FROM pg_roles r WHERE rolname=current_user AND rolcanlogin AND NOT rolsuper AND NOT rolbypassrls AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolinherit AND NOT rolreplication
 AND NOT EXISTS(SELECT 1 FROM pg_auth_members m WHERE m.member=r.oid))
$$;
CREATE FUNCTION s3j_read_pair(w uuid,p uuid) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
BEGIN
 IF current_user NOT IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2') THEN RETURN true; END IF;
 RETURN s3j_read_is_worker() AND EXISTS(SELECT 1 FROM s3_gsc_fixture_worker_binding b WHERE b.role_name=current_user::text AND b.workspace_id=w AND (p IS NULL OR b.project_id=p));
END $$;
CREATE FUNCTION s3j_read_worker_gate(w uuid,p uuid,g text,r text,h text,c text) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT s3j_read_is_worker() AND coalesce(current_setting('adops.gsc_read_fixture_enabled',true)='on',false)
 AND EXISTS(SELECT 1 FROM s3_gsc_fixture_worker_binding b WHERE b.role_name=current_user::text AND (b.workspace_id,b.project_id,b.grant_descriptor_sha256,b.read_descriptor_sha256,b.property_sha256,b.client_sha256)=(w,p,g,r,h,c))
 AND current_setting('adops.gsc_read_descriptor_sha256',true)=r AND current_setting('adops.gsc_oauth_descriptor_sha256',true)=g
$$;
-- Existing tenant RLS is further restricted for the dedicated worker, even if it supplies a different tenant GUC.
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s1_workspace','s1_member'] LOOP
 EXECUTE format('CREATE POLICY s3j_worker_pair ON %I AS RESTRICTIVE USING (s3j_read_pair(workspace_id,NULL)) WITH CHECK (s3j_read_pair(workspace_id,NULL))',t);END LOOP;
 EXECUTE 'CREATE POLICY s3j_worker_pair ON s1_project AS RESTRICTIVE USING(s3j_read_pair(workspace_id,id)) WITH CHECK(s3j_read_pair(workspace_id,id))';
 FOREACH t IN ARRAY ARRAY['s1_config','s2_scope_version','s2_domain_claim','s2_domain_proof','s2_domain_revocation','s2_controlled_txt_proof','s3_gsc_grant','s3_gsc_grant_secret','s3_gsc_grant_event','s3_gsc_grant_nonce'] LOOP
  EXECUTE format('CREATE POLICY s3j_worker_pair ON %I AS RESTRICTIVE USING(s3j_read_pair(workspace_id,project_id)) WITH CHECK(s3j_read_pair(workspace_id,project_id))',t);
 END LOOP;
END $$;
CREATE TABLE s3_gsc_read_plan(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,owner_principal text NOT NULL CHECK(owner_principal~'^oidc:[0-9a-f]{64}$'),
 config_version_id uuid NOT NULL,scope_version_id uuid NOT NULL,scope_sha256 text NOT NULL CHECK(scope_sha256~'^[0-9a-f]{64}$'),
 catalog_version_id text NOT NULL REFERENCES catalog_version(version),grant_id uuid NOT NULL,generation bigint NOT NULL CHECK(generation BETWEEN 1 AND 1000),
 permission_level text NOT NULL CHECK(permission_level IN ('SITE_OWNER','SITE_FULL_USER','SITE_RESTRICTED_USER')),
 grant_descriptor_sha256 text NOT NULL CHECK(grant_descriptor_sha256~'^[0-9a-f]{64}$'),read_descriptor_sha256 text NOT NULL CHECK(read_descriptor_sha256~'^[0-9a-f]{64}$'),
 client_sha256 text NOT NULL CHECK(client_sha256~'^[0-9a-f]{64}$'),property_sha256 text NOT NULL CHECK(property_sha256~'^[0-9a-f]{64}$'),property_type text NOT NULL CHECK(property_type IN ('DOMAIN','URL_PREFIX')),
 inventory_sha256 text NOT NULL CHECK(inventory_sha256~'^[0-9a-f]{64}$'),selection_sha256 text NOT NULL CHECK(selection_sha256~'^[0-9a-f]{64}$'),
 inspection_targets jsonb NOT NULL,sitemap_targets jsonb NOT NULL,include_list boolean NOT NULL,requests jsonb NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL DEFAULT clock_timestamp(),grant_expires_at timestamptz NOT NULL,
 plan_sha256 text NOT NULL CHECK(plan_sha256~'^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,grant_id) REFERENCES s3_gsc_grant(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal),
 CHECK(expires_at=created_at+interval '15 minutes'),CHECK(jsonb_typeof(requests)='array' AND jsonb_array_length(requests) BETWEEN 3 AND 28),
 CHECK(jsonb_typeof(inspection_targets)='array' AND jsonb_array_length(inspection_targets)<=20 AND jsonb_typeof(sitemap_targets)='array' AND jsonb_array_length(sitemap_targets)<=5),
 CHECK(jsonb_array_length(requests)=2+jsonb_array_length(inspection_targets)+jsonb_array_length(sitemap_targets)+(include_list::int))
);
CREATE TABLE s3_gsc_read_job(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,plan_id uuid NOT NULL,plan_sha256 text NOT NULL CHECK(plan_sha256~'^[0-9a-f]{64}$'),
 owner_principal text NOT NULL,idempotency_key text NOT NULL CHECK(idempotency_key~'^[A-Za-z0-9._:-]{16,128}$'),
 status text NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','FAILED','UNKNOWN_OUTCOME','CANCELLED')),reason text,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),queue_until timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,lease_id uuid,lease_until timestamptz,secret_version bigint,
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,plan_id),UNIQUE(workspace_id,project_id,idempotency_key),
 FOREIGN KEY(workspace_id,project_id,plan_id) REFERENCES s3_gsc_read_plan(workspace_id,project_id,id),FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal),
 CHECK((status IN ('QUEUED','RUNNING','COMPLETED'))=(reason IS NULL)),
 CHECK((started_at IS NULL)=(lease_id IS NULL) AND (started_at IS NULL)=(lease_until IS NULL) AND (started_at IS NULL)=(secret_version IS NULL)),
 CHECK((status IN ('QUEUED','RUNNING'))=(finished_at IS NULL)),CHECK(status<>'RUNNING' OR started_at IS NOT NULL),
 CHECK(secret_version IS NULL OR secret_version BETWEEN 1 AND 1001)
);
CREATE UNIQUE INDEX s3j_read_one_active ON s3_gsc_read_job(workspace_id,project_id) WHERE status IN ('QUEUED','RUNNING');
CREATE TABLE s3_gsc_read_event(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,job_id uuid NOT NULL,status text NOT NULL,reason text,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,job_id,status),FOREIGN KEY(workspace_id,project_id,job_id) REFERENCES s3_gsc_read_job(workspace_id,project_id,id));
CREATE TABLE s3_gsc_read_intent(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,job_id uuid NOT NULL,id uuid NOT NULL,position int NOT NULL CHECK(position BETWEEN 0 AND 28),
 endpoint text NOT NULL CHECK(endpoint IN ('REFRESH','PROPERTY','INSPECT','SITEMAPS_LIST','SITEMAP_GET','PROPERTY_RECHECK')),
 request_sha256 text NOT NULL CHECK(request_sha256~'^[0-9a-f]{64}$'),lease_id uuid NOT NULL,secret_version bigint NOT NULL CHECK(secret_version BETWEEN 1 AND 1001),
 reserved_at timestamptz NOT NULL DEFAULT clock_timestamp(),quota_key text,quota_day date,quota_slot int,
 PRIMARY KEY(workspace_id,project_id,job_id,id),UNIQUE(workspace_id,project_id,job_id,position),
 FOREIGN KEY(workspace_id,project_id,job_id) REFERENCES s3_gsc_read_job(workspace_id,project_id,id),
 CHECK((position=0)=(endpoint='REFRESH')),CHECK((endpoint='INSPECT')=(quota_key IS NOT NULL AND quota_day IS NOT NULL AND quota_slot IS NOT NULL)),
 CHECK(quota_slot IS NULL OR quota_slot BETWEEN 1 AND 100));
CREATE TABLE s3_gsc_read_dispatch(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,job_id uuid NOT NULL,intent_id uuid NOT NULL,dispatched_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,job_id,intent_id),FOREIGN KEY(workspace_id,project_id,job_id,intent_id) REFERENCES s3_gsc_read_intent(workspace_id,project_id,job_id,id));
CREATE TABLE s3_gsc_read_completion(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,job_id uuid NOT NULL,intent_id uuid NOT NULL,outcome text NOT NULL,
 http_status int,body_bytes int,body_sha256 text,fetched_at timestamptz,completed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 before_version bigint,after_version bigint,refresh_valid_until timestamptz,property_permission text,
 PRIMARY KEY(workspace_id,project_id,job_id,intent_id),FOREIGN KEY(workspace_id,project_id,job_id,intent_id) REFERENCES s3_gsc_read_dispatch(workspace_id,project_id,job_id,intent_id),
 CHECK(http_status IS NULL OR http_status BETWEEN 100 AND 599),CHECK(body_bytes IS NULL OR body_bytes BETWEEN 0 AND 1048576),
 CHECK(body_sha256 IS NULL OR body_sha256~'^[0-9a-f]{64}$'),CHECK(property_permission IS NULL OR property_permission IN ('SITE_OWNER','SITE_FULL_USER','SITE_RESTRICTED_USER')));
CREATE TABLE s3_gsc_read_result(
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,job_id uuid NOT NULL,receipt jsonb NOT NULL,result jsonb,
 PRIMARY KEY(workspace_id,project_id,job_id),FOREIGN KEY(workspace_id,project_id,job_id) REFERENCES s3_gsc_read_job(workspace_id,project_id,id),
 CHECK(octet_length(receipt::text)<=2097152),CHECK(result IS NOT NULL AND jsonb_typeof(result)='object'));
-- Cross-workspace quota registry contains only opaque reservation hashes and slots, never provider property or tenant IDs.
CREATE TABLE s3_gsc_fixture_inspection_quota_slot(
 quota_key text NOT NULL CHECK(quota_key~'^[0-9a-f]{64}$'),utc_day date NOT NULL,slot int NOT NULL CHECK(slot BETWEEN 1 AND 100),
 reservation_sha256 text UNIQUE NOT NULL CHECK(reservation_sha256~'^[0-9a-f]{64}$'),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(quota_key,utc_day,slot));
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_gsc_read_plan','s3_gsc_read_job','s3_gsc_read_event','s3_gsc_read_intent','s3_gsc_read_dispatch','s3_gsc_read_completion','s3_gsc_read_result','s3_gsc_fixture_inspection_quota_slot'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  IF t<>'s3_gsc_fixture_inspection_quota_slot' THEN
   EXECUTE format('CREATE POLICY tenant_scope ON %I USING(workspace_id=nullif(current_setting(''adops.workspace_id'',true),'''')::uuid AND s3j_read_pair(workspace_id,project_id)) WITH CHECK(workspace_id=nullif(current_setting(''adops.workspace_id'',true),'''')::uuid AND s3j_read_pair(workspace_id,project_id))',t);
  END IF;
  EXECUTE format('CREATE TRIGGER s3j_read_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t<>'s3_gsc_read_job' THEN EXECUTE format('CREATE TRIGGER s3j_read_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3j_read_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END $$;
CREATE FUNCTION s3j_read_sha(s text) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$ SELECT encode(sha256(convert_to(s,'UTF8')),'hex') $$;
CREATE FUNCTION s3j_read_records(v text[]) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE s text; output bytea:=''::bytea;BEGIN FOREACH s IN ARRAY v LOOP IF s IS NULL THEN RAISE EXCEPTION 'S3j null record';END IF;
 output:=output||int4send(octet_length(convert_to(s,'UTF8')))||convert_to(s,'UTF8');END LOOP;RETURN encode(sha256(output),'hex');END $$;
CREATE FUNCTION s3j_read_encode(s text) RETURNS text LANGUAGE plpgsql IMMUTABLE STRICT AS $$
DECLARE b bytea:=convert_to(s,'UTF8');i int;n int;out text:='';BEGIN
 FOR i IN 0..octet_length(b)-1 LOOP n:=get_byte(b,i);IF n BETWEEN 48 AND 57 OR n BETWEEN 65 AND 90 OR n BETWEEN 97 AND 122 OR n IN(45,46,95,126) THEN out:=out||chr(n);
 ELSE out:=out||'%'||upper(lpad(to_hex(n),2,'0'));END IF;END LOOP;RETURN out;END $$;
CREATE FUNCTION s3j_read_shape(n jsonb,keys text[]) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT coalesce(jsonb_typeof(n)='object' AND n ?& keys AND NOT EXISTS(SELECT 1 FROM jsonb_object_keys(CASE WHEN jsonb_typeof(n)='object' THEN n ELSE '{}'::jsonb END) k WHERE NOT k=ANY(keys)),false)
$$;
CREATE FUNCTION s3j_read_hash(n jsonb) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$SELECT coalesce(jsonb_typeof(n)='string' AND (n #>> '{}')~'^[0-9a-f]{64}$',false)$$;
CREATE FUNCTION s3j_read_effective_expiry(w uuid,p uuid,g uuid,base timestamptz) RETURNS timestamptz LANGUAGE sql STABLE AS $$
 SELECT least(base,min(c.refresh_valid_until)) FROM s3_gsc_read_completion c JOIN s3_gsc_read_job j ON (j.workspace_id,j.project_id,j.id)=(c.workspace_id,c.project_id,c.job_id)
 JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(w,p,g) AND c.outcome='VALID_ROTATED'
$$;
CREATE FUNCTION s3j_read_version(w uuid,p uuid,g uuid) RETURNS bigint LANGUAGE sql STABLE AS $$
 SELECT coalesce(max(c.after_version),1) FROM s3_gsc_read_completion c JOIN s3_gsc_read_job j ON (j.workspace_id,j.project_id,j.id)=(c.workspace_id,c.project_id,c.job_id)
 JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(w,p,g) AND c.outcome IN ('VALID_ROTATED','VALID_UNCHANGED')
$$;
CREATE FUNCTION s3j_read_plan_current(pl s3_gsc_read_plan) RETURNS boolean LANGUAGE sql AS $$
 SELECT coalesce(current_setting('adops.gsc_read_fixture_enabled',true)='on',false)
 AND current_setting('adops.gsc_read_descriptor_sha256',true)=pl.read_descriptor_sha256
 AND current_setting('adops.gsc_oauth_descriptor_sha256',true)=pl.grant_descriptor_sha256
 AND s3j_current_scope(pl.workspace_id,pl.project_id,pl.config_version_id,pl.scope_version_id)
 AND EXISTS(SELECT 1 FROM s2_scope_version s WHERE (s.workspace_id,s.project_id,s.id,s.scope_sha256)=(pl.workspace_id,pl.project_id,pl.scope_version_id,pl.scope_sha256))
 AND EXISTS(SELECT 1 FROM s1_member m WHERE m.workspace_id=pl.workspace_id AND m.principal=pl.owner_principal AND m.role='OWNER')
 AND EXISTS(SELECT 1 FROM s3_gsc_grant g WHERE (g.workspace_id,g.project_id,g.id,g.generation,g.owner_principal,g.config_version_id,g.scope_version_id,g.property_sha256,g.descriptor_sha256,g.permission_level)=
 (pl.workspace_id,pl.project_id,pl.grant_id,pl.generation,pl.owner_principal,pl.config_version_id,pl.scope_version_id,pl.property_sha256,pl.grant_descriptor_sha256,pl.permission_level)
 AND g.status='ACTIVE' AND s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at)>clock_timestamp())
$$;
CREATE FUNCTION s3j_read_request(endpoint text,pos int,method text,uri text,body text,selected text) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
 SELECT jsonb_build_object('position',pos,'endpoint',endpoint,'method',method,'requestSha256',s3j_read_sha(method||chr(10)||uri||chr(10)||s3j_read_sha(body)),'selectedUrlSha256',selected)
$$;
CREATE FUNCTION s3j_read_validate_plan(pl s3_gsc_read_plan,property text) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE urls text[]; ins text[]:=ARRAY[]::text[];det text[]:=ARRAY[]::text[]; t jsonb;idx int;last_idx int;u text;domain text;base text;
 expected jsonb:='[]'::jsonb;pos int:=1;begin
 SELECT substring(payload->>'siteUrl' FROM '^https?://([^/:?#]+)') INTO domain FROM s1_config WHERE (workspace_id,project_id,id)=(pl.workspace_id,pl.project_id,pl.config_version_id);
 SELECT array_agg(x->>'url' ORDER BY (x->>'url') COLLATE "C") INTO urls FROM s2_scope_version s CROSS JOIN jsonb_array_elements(s.targets) x WHERE (s.workspace_id,s.project_id,s.id)=(pl.workspace_id,pl.project_id,pl.scope_version_id);
 IF domain IS NULL OR urls IS NULL OR cardinality(urls) NOT BETWEEN 1 AND 100 OR property IS NULL OR length(property)>4096 OR property~'[^!-~]' OR s3j_read_sha(property)<>pl.property_sha256
 OR (pl.property_type='DOMAIN' AND property<>'sc-domain:'||domain) OR (pl.property_type='URL_PREFIX' AND (property!~'^https?://[^/?#]+/[^?#]*$' OR right(property,1)<>'/' OR substring(property FROM '^https?://([^/:?#]+)') IS DISTINCT FROM domain)) THEN RETURN false;END IF;
 FOREACH u IN ARRAY urls LOOP
 IF length(u)>4096 OR u!~'^https?://[^/?#]+/[^?#]*$' OR u~'[^!-~]' OR substring(u FROM '^https?://([^/:?#]+)') IS DISTINCT FROM domain OR (pl.property_type='URL_PREFIX' AND left(u,length(property))<>property) THEN RETURN false;END IF;
 END LOOP;
 IF pl.inventory_sha256<>s3j_read_records(ARRAY['gsc-index-sitemaps-v1:inventory',cardinality(urls)::text]||urls) THEN RETURN false;END IF;
 last_idx:=0;
 FOR t IN SELECT value FROM jsonb_array_elements(pl.inspection_targets) LOOP
 IF NOT s3j_read_shape(t,ARRAY['scopeOrdinal','urlSha256']) OR jsonb_typeof(t->'scopeOrdinal')<>'number' OR (t->>'scopeOrdinal')!~'^[0-9]{1,3}$' THEN RETURN false;END IF;
 idx:=(t->>'scopeOrdinal')::int;IF idx<=last_idx OR idx>cardinality(urls) OR t->>'urlSha256' IS DISTINCT FROM s3j_read_sha(urls[idx]) THEN RETURN false;END IF;
 ins:=array_append(ins,urls[idx]);last_idx:=idx;END LOOP;
 last_idx:=0;
 FOR t IN SELECT value FROM jsonb_array_elements(pl.sitemap_targets) LOOP
 IF NOT s3j_read_shape(t,ARRAY['scopeOrdinal','urlSha256']) OR jsonb_typeof(t->'scopeOrdinal')<>'number' OR (t->>'scopeOrdinal')!~'^[0-9]{1,3}$' THEN RETURN false;END IF;
 idx:=(t->>'scopeOrdinal')::int;IF idx<=last_idx OR idx>cardinality(urls) OR t->>'urlSha256' IS DISTINCT FROM s3j_read_sha(urls[idx]) THEN RETURN false;END IF;
 det:=array_append(det,urls[idx]);last_idx:=idx;END LOOP;
 IF pl.selection_sha256<>s3j_read_records(ARRAY['gsc-index-sitemaps-v1:selection','inspect',cardinality(ins)::text]||ins||ARRAY['list',pl.include_list::text,'detail',cardinality(det)::text]||det) THEN RETURN false;END IF;
 base:='https://www.googleapis.com/webmasters/v3/sites/'||s3j_read_encode(property);
 expected:=expected||s3j_read_request('PROPERTY',pos,'GET',base,'',NULL);pos:=pos+1;
 FOREACH u IN ARRAY ins LOOP
 expected:=expected||s3j_read_request('INSPECT',pos,'POST','https://searchconsole.googleapis.com/v1/urlInspection/index:inspect','{"inspectionUrl":'||to_json(u)::text||',"siteUrl":'||to_json(property)::text||',"languageCode":"en-US"}',s3j_read_sha(u));pos:=pos+1;END LOOP;
 IF pl.include_list THEN expected:=expected||s3j_read_request('SITEMAPS_LIST',pos,'GET',base||'/sitemaps','',NULL);pos:=pos+1;END IF;
 FOREACH u IN ARRAY det LOOP expected:=expected||s3j_read_request('SITEMAP_GET',pos,'GET',base||'/sitemaps/'||s3j_read_encode(u),'',s3j_read_sha(u));pos:=pos+1;END LOOP;
 expected:=expected||s3j_read_request('PROPERTY_RECHECK',pos,'GET',base,'',NULL);
 RETURN pl.requests=expected;
END $$;
CREATE FUNCTION s3j_read_plan_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE g s3_gsc_grant%ROWTYPE; BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.owner_principal,true);
 IF current_setting('adops.gsc_oauth_actor',true) IS DISTINCT FROM NEW.owner_principal OR s3j_read_plan_current(NEW) IS NOT TRUE OR s3j_read_validate_plan(NEW,current_setting('adops.gsc_read_admin_property',true)) IS NOT TRUE
 OR (SELECT count(*) FROM s3_gsc_read_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000
 OR (SELECT count(*) FROM s3_gsc_read_plan WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>=clock_timestamp()-interval '1 hour')>=20 THEN RAISE EXCEPTION 'S3j read plan rejected';END IF;
 SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.grant_id);
 NEW.grant_expires_at:=s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at);
 NEW.created_at:=clock_timestamp();NEW.expires_at:=NEW.created_at+interval '15 minutes';
 NEW.plan_sha256:=s3j_read_sha((to_jsonb(NEW)-ARRAY['plan_sha256','created_at','expires_at','grant_expires_at']||jsonb_build_object('revision','gsc-index-read-fixture-plan-v1','created_at',to_char(NEW.created_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),'expires_at',to_char(NEW.expires_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),'grant_expires_at',to_char(NEW.grant_expires_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),'caps',jsonb_build_array(100,20,5,28,1,29,4194304,1048576,16384,120,10,100,10,1000,900)))::text);RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_plan_guard BEFORE INSERT ON s3_gsc_read_plan FOR EACH ROW EXECUTE FUNCTION s3j_read_plan_guard();
ALTER TABLE s3_gsc_grant_secret ADD COLUMN refresh_valid_until timestamptz;
ALTER TABLE s3_gsc_grant_secret DROP CONSTRAINT s3_gsc_grant_secret_secret_version_check;
ALTER TABLE s3_gsc_grant_secret ADD CHECK(secret_version BETWEEN 1 AND 1001);
ALTER TABLE s3_gsc_grant_nonce ADD COLUMN secret_version bigint NOT NULL DEFAULT 1 CHECK(secret_version BETWEEN 1 AND 1001 AND (purpose<>'ATTEMPT_PKCE' OR secret_version=1));
DO $$ DECLARE n text;BEGIN
 SELECT conname INTO STRICT n FROM pg_constraint WHERE conrelid='s3_gsc_grant_nonce'::regclass AND contype='u';
 EXECUTE format('ALTER TABLE s3_gsc_grant_nonce DROP CONSTRAINT %I',n);
END $$;
ALTER TABLE s3_gsc_grant_nonce ADD UNIQUE(workspace_id,project_id,entity_id,purpose,secret_version);
DROP TRIGGER s3j_no_update ON s3_gsc_grant_secret;
DROP TRIGGER s3j_secret_guard ON s3_gsc_grant_secret;
DROP TRIGGER s3j_secret_nonce ON s3_gsc_grant_secret;
CREATE FUNCTION s3j_read_reason(s text) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$SELECT coalesce(s IN (
'USER_CANCELLED','GRANT_REVOKED','GRANT_EXPIRED','GRANT_STALE','GRANT_REAUTH_REQUIRED','OWNER_STALE','READ_DESCRIPTOR_STALE','QUEUE_EXPIRED','LEASE_EXPIRED_BEFORE_DISPATCH','DISPATCH_NOT_STARTED','REFRESH_UNKNOWN_OUTCOME','REFRESH_INVALID_GRANT','REFRESH_INVALID_RESPONSE','REFRESH_SCOPE_DENIED','REFRESH_CRYPTO_REJECTED','TOKEN_LIFETIME_INSUFFICIENT','PROPERTY_MISMATCH','PROPERTY_DENIED','PERMISSION_CHANGED','AUTH_OR_QUOTA_DENIED','HTTP_401','QUOTA_LIMIT','HTTP_429','REDIRECT_DENIED','PROVIDER_ERROR','INVALID_RESPONSE','BODY_LIMIT','DEADLINE','READ_UNKNOWN_OUTCOME','INTERNAL_ERROR'),false)$$;
CREATE FUNCTION s3j_read_active(w uuid,p uuid,jid uuid,lease uuid) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 WHERE (j.workspace_id,j.project_id,j.id,j.lease_id)=(w,p,jid,lease) AND j.status='RUNNING' AND j.lease_until>clock_timestamp()
 AND s3j_read_worker_gate(w,p,pl.grant_descriptor_sha256,pl.read_descriptor_sha256,pl.property_sha256,pl.client_sha256) IS TRUE
 AND s3j_read_plan_current(pl) IS TRUE)
$$;
CREATE FUNCTION s3j_read_context_job() RETURNS uuid LANGUAGE sql STABLE AS $$SELECT nullif(current_setting('adops.gsc_read_job_id',true),'')::uuid$$;
CREATE FUNCTION s3j_read_context_lease() RETURNS uuid LANGUAGE sql STABLE AS $$SELECT nullif(current_setting('adops.gsc_read_lease_id',true),'')::uuid$$;
CREATE FUNCTION s3j_read_refresh_uncertain(w uuid,p uuid,jid uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_intent i JOIN s3_gsc_read_dispatch d ON (d.workspace_id,d.project_id,d.job_id,d.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
 WHERE (i.workspace_id,i.project_id,i.job_id)=(w,p,jid) AND i.position=0 AND NOT EXISTS(SELECT 1 FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id) AND c.outcome IN ('VALID_ROTATED','VALID_UNCHANGED')))
$$;
CREATE FUNCTION s3j_read_permission_bad(w uuid,p uuid,jid uuid) RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_completion c JOIN s3_gsc_read_intent i ON (i.workspace_id,i.project_id,i.job_id,i.id)=(c.workspace_id,c.project_id,c.job_id,c.intent_id)
 WHERE (c.workspace_id,c.project_id,c.job_id)=(w,p,jid) AND i.position>0 AND (c.http_status=401 OR (i.endpoint IN ('PROPERTY','PROPERTY_RECHECK') AND c.outcome IN ('PROPERTY_MISMATCH','PROPERTY_DENIED','PERMISSION_CHANGED'))))
$$;
CREATE FUNCTION s3j_read_reauth_causal(w uuid,p uuid,gid uuid) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(w,p,gid) AND j.id=s3j_read_context_job()
 AND ((s3j_read_is_worker() AND j.status IN ('FAILED','UNKNOWN_OUTCOME','CANCELLED') AND (s3j_read_refresh_uncertain(w,p,j.id) OR s3j_read_permission_bad(w,p,j.id)))
 OR (current_user='adops_runtime' AND j.status='CANCELLED' AND j.reason='USER_CANCELLED' AND current_setting('adops.gsc_read_cancel',true)='on'
 AND EXISTS(SELECT 1 FROM s1_member m WHERE m.workspace_id=w AND m.principal=current_setting('adops.gsc_oauth_actor',true) AND m.role='OWNER') AND s3j_read_refresh_uncertain(w,p,j.id))))
$$;
CREATE FUNCTION s3j_read_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pl s3_gsc_read_plan%ROWTYPE;g s3_gsc_grant%ROWTYPE; actor text; worker boolean:=s3j_read_is_worker(); pending boolean;
BEGIN
 SELECT * INTO pl FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S3j read plan missing';END IF;
 actor:=current_setting('adops.gsc_oauth_actor',true);
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,CASE WHEN worker THEN pl.owner_principal ELSE actor END,false);
 SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(pl.workspace_id,pl.project_id,pl.grant_id);
 IF TG_OP='INSERT' THEN
  IF worker OR current_setting('adops.gsc_read_confirm',true) IS DISTINCT FROM 'on' OR actor IS DISTINCT FROM pl.owner_principal OR NEW.owner_principal IS DISTINCT FROM actor OR NEW.plan_sha256<>pl.plan_sha256
  OR NEW.status<>'QUEUED' OR NEW.reason IS NOT NULL OR NEW.started_at IS NOT NULL OR NEW.finished_at IS NOT NULL OR NEW.lease_id IS NOT NULL OR NEW.secret_version IS NOT NULL
  OR pl.expires_at<=clock_timestamp() OR s3j_read_plan_current(pl) IS NOT TRUE
  OR (SELECT count(*) FROM s3_gsc_read_job WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000
  OR (SELECT count(*) FROM s3_gsc_read_job WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>=clock_timestamp()-interval '1 hour')>=10 THEN RAISE EXCEPTION 'S3j job registration rejected';END IF;
  NEW.created_at:=clock_timestamp();NEW.queue_until:=least(NEW.created_at+interval '5 minutes',pl.expires_at,pl.grant_expires_at,s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at));
  IF NEW.queue_until<=NEW.created_at THEN RAISE EXCEPTION 'S3j stale registration';END IF;
  RETURN NEW;
 END IF;
 IF (to_jsonb(NEW)-ARRAY['status','reason','started_at','finished_at','lease_id','lease_until','secret_version']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['status','reason','started_at','finished_at','lease_id','lease_until','secret_version'])
 OR OLD.status NOT IN ('QUEUED','RUNNING') THEN RAISE EXCEPTION 'S3j immutable job';END IF;
 IF NEW.status='RUNNING' THEN
  IF OLD.status<>'QUEUED' OR NOT worker OR s3j_read_worker_gate(pl.workspace_id,pl.project_id,pl.grant_descriptor_sha256,pl.read_descriptor_sha256,pl.property_sha256,pl.client_sha256) IS NOT TRUE
  OR s3j_read_plan_current(pl) IS NOT TRUE OR OLD.queue_until<=clock_timestamp() OR s3j_read_validate_plan(pl,current_setting('adops.gsc_read_admin_property',true)) IS NOT TRUE THEN RAISE EXCEPTION 'S3j claim rejected';END IF;
  NEW.lease_id:=gen_random_uuid();NEW.started_at:=clock_timestamp();NEW.lease_until:=least(NEW.started_at+interval '120 seconds',pl.grant_expires_at,s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at));
  NEW.secret_version:=s3j_read_version(pl.workspace_id,pl.project_id,pl.grant_id);NEW.reason:=NULL;NEW.finished_at:=NULL;RETURN NEW;
 END IF;
 IF NEW.status NOT IN ('COMPLETED','FAILED','UNKNOWN_OUTCOME','CANCELLED') OR (NEW.status<>'COMPLETED' AND NOT s3j_read_reason(NEW.reason)) THEN RAISE EXCEPTION 'S3j terminal status invalid';END IF;
 IF NEW.status='COMPLETED' THEN
  IF NOT worker OR s3j_read_active(OLD.workspace_id,OLD.project_id,OLD.id,OLD.lease_id) IS NOT TRUE OR s3j_read_context_job() IS DISTINCT FROM OLD.id OR s3j_read_context_lease() IS DISTINCT FROM OLD.lease_id
  OR NOT EXISTS(SELECT 1 FROM s3_gsc_read_result r WHERE (r.workspace_id,r.project_id,r.job_id)=(OLD.workspace_id,OLD.project_id,OLD.id)) THEN RAISE EXCEPTION 'S3j completed job missing result';END IF;
 ELSIF g.status<>'ACTIVE' AND NEW.status='CANCELLED' AND NEW.reason=(CASE g.status WHEN 'REVOKED' THEN 'GRANT_REVOKED' WHEN 'EXPIRED' THEN 'GRANT_EXPIRED' WHEN 'REAUTH_REQUIRED' THEN 'GRANT_REAUTH_REQUIRED' ELSE 'GRANT_STALE' END) THEN
  NULL; -- exact terminal grant trigger; same project lock, no network/reauth.
 ELSIF worker THEN
  IF NOT s3j_read_pair(OLD.workspace_id,OLD.project_id) OR s3j_read_context_job() IS DISTINCT FROM OLD.id OR (OLD.status='RUNNING' AND s3j_read_context_lease() IS DISTINCT FROM OLD.lease_id) THEN RAISE EXCEPTION 'S3j stale worker lease';END IF;
  IF OLD.status='QUEUED' AND (OLD.queue_until>clock_timestamp() AND s3j_read_plan_current(pl) IS TRUE) THEN RAISE EXCEPTION 'S3j queued job still current';END IF;
  pending:=EXISTS(SELECT 1 FROM s3_gsc_read_dispatch d WHERE (d.workspace_id,d.project_id,d.job_id)=(OLD.workspace_id,OLD.project_id,OLD.id) AND NOT EXISTS(SELECT 1 FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(d.workspace_id,d.project_id,d.job_id,d.intent_id)));
  IF pending THEN NEW.status:='UNKNOWN_OUTCOME';NEW.reason:=CASE WHEN s3j_read_refresh_uncertain(OLD.workspace_id,OLD.project_id,OLD.id) THEN 'REFRESH_UNKNOWN_OUTCOME' ELSE 'READ_UNKNOWN_OUTCOME' END;ELSIF NEW.status='UNKNOWN_OUTCOME' THEN NEW.status:='FAILED';NEW.reason:='DISPATCH_NOT_STARTED';END IF;
 ELSE
  IF NEW.status<>'CANCELLED' OR NEW.reason<>'USER_CANCELLED' OR current_setting('adops.gsc_read_cancel',true) IS DISTINCT FROM 'on'
  OR s3j_read_context_job() IS DISTINCT FROM OLD.id THEN RAISE EXCEPTION 'S3j explicit cancellation required';END IF;
  PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,actor,true);
 END IF;
 NEW.started_at:=OLD.started_at;NEW.lease_until:=OLD.lease_until;NEW.lease_id:=OLD.lease_id;NEW.secret_version:=OLD.secret_version;NEW.finished_at:=clock_timestamp();
 RETURN NEW;
END $$;
CREATE FUNCTION s3j_read_event_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_gsc_read_job j WHERE (j.workspace_id,j.project_id,j.id,j.status)=(NEW.workspace_id,NEW.project_id,NEW.job_id,NEW.status) AND j.reason IS NOT DISTINCT FROM NEW.reason) THEN RAISE EXCEPTION 'S3j event not current';END IF;
 NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_read_job_event() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE pl s3_gsc_read_plan%ROWTYPE;BEGIN
 INSERT INTO s3_gsc_read_event(workspace_id,project_id,job_id,status,reason) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,NEW.status,NEW.reason);
 IF NEW.status IN ('FAILED','UNKNOWN_OUTCOME','CANCELLED') THEN
  SELECT * INTO pl FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.plan_id);
  IF s3j_read_reauth_causal(NEW.workspace_id,NEW.project_id,pl.grant_id) THEN
   UPDATE s3_gsc_grant g SET status=CASE WHEN s3j_read_effective_expiry(g.workspace_id,g.project_id,g.id,g.expires_at)<=clock_timestamp() THEN 'EXPIRED' ELSE 'REAUTH_REQUIRED' END WHERE (workspace_id,project_id,id,generation)=(pl.workspace_id,pl.project_id,pl.grant_id,pl.generation) AND status='ACTIVE';
  END IF;
 END IF;RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_job_guard BEFORE INSERT OR UPDATE ON s3_gsc_read_job FOR EACH ROW EXECUTE FUNCTION s3j_read_job_guard();
CREATE TRIGGER s3j_read_event_guard BEFORE INSERT ON s3_gsc_read_event FOR EACH ROW EXECUTE FUNCTION s3j_read_event_guard();
CREATE TRIGGER s3j_read_job_event AFTER INSERT OR UPDATE ON s3_gsc_read_job FOR EACH ROW EXECUTE FUNCTION s3j_read_job_event();
CREATE FUNCTION s3j_read_quota_key(pl s3_gsc_read_plan) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT s3j_read_records(ARRAY['gsc-s3j-fixture-inspection-quota-v1',pl.property_sha256,pl.client_sha256])
$$;
CREATE FUNCTION s3j_read_quota_context(k text,d date) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 WHERE j.id=s3j_read_context_job() AND j.lease_id=s3j_read_context_lease() AND s3j_read_active(j.workspace_id,j.project_id,j.id,j.lease_id) IS TRUE
 AND s3j_read_quota_key(pl)=k AND d=(clock_timestamp() AT TIME ZONE 'UTC')::date
 AND (pl.requests->(SELECT count(*)::int - 1 FROM s3_gsc_read_intent i WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id))->>'endpoint'='INSPECT'
 OR EXISTS(SELECT 1 FROM s3_gsc_read_intent i WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.quota_key=k AND i.quota_day=d AND i.id::text=current_setting('adops.gsc_read_reserving_intent',true))))
$$;
CREATE POLICY s3j_quota_scope ON s3_gsc_fixture_inspection_quota_slot USING(s3j_read_is_worker() AND s3j_read_quota_context(quota_key,utc_day))
WITH CHECK(s3j_read_is_worker() AND s3j_read_quota_context(quota_key,utc_day));
CREATE FUNCTION s3j_read_quota_reservation(i s3_gsc_read_intent) RETURNS text LANGUAGE sql IMMUTABLE STRICT AS $$
 SELECT s3j_read_records(ARRAY['gsc-s3j-fixture-inspection-reservation-v1',i.workspace_id::text,i.project_id::text,i.job_id::text,i.id::text,i.position::text])
$$;
CREATE FUNCTION s3j_read_quota_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_gsc_read_intent i WHERE i.id::text=current_setting('adops.gsc_read_reserving_intent',true) AND i.job_id=s3j_read_context_job()
 AND i.endpoint='INSPECT' AND (i.quota_key,i.quota_day,i.quota_slot)=(NEW.quota_key,NEW.utc_day,NEW.slot) AND s3j_read_quota_reservation(i)=NEW.reservation_sha256) THEN RAISE EXCEPTION 'S3j quota slot lacks exact intent';END IF;
 NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_quota_guard BEFORE INSERT ON s3_gsc_fixture_inspection_quota_slot FOR EACH ROW EXECUTE FUNCTION s3j_read_quota_guard();
CREATE FUNCTION s3j_read_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s3_gsc_read_job%ROWTYPE;pl s3_gsc_read_plan%ROWTYPE;n int;prev int;expected text;BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 IF NEW.job_id IS DISTINCT FROM s3j_read_context_job() OR NEW.lease_id IS DISTINCT FROM s3j_read_context_lease() OR s3j_read_active(NEW.workspace_id,NEW.project_id,NEW.job_id,NEW.lease_id) IS NOT TRUE THEN RAISE EXCEPTION 'S3j reservation stale';END IF;
 SELECT * INTO j FROM s3_gsc_read_job WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.job_id);
 SELECT * INTO pl FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(j.workspace_id,j.project_id,j.plan_id);
 SELECT count(*) INTO n FROM s3_gsc_read_intent i WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id);
 SELECT count(*) INTO prev FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id)=(j.workspace_id,j.project_id,j.id) AND c.outcome IN ('VALID','VALID_ROTATED','VALID_UNCHANGED');
 IF n<>NEW.position OR prev<>n OR n>jsonb_array_length(pl.requests) OR coalesce((SELECT sum(body_bytes) FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id)=(j.workspace_id,j.project_id,j.id)),0)>=4194304 THEN RAISE EXCEPTION 'S3j read order or budget';END IF;
 NEW.secret_version:=s3j_read_version(pl.workspace_id,pl.project_id,pl.grant_id);
 IF n=0 THEN
 expected:=s3j_read_records(ARRAY['gsc-s3j-fixture-refresh-v1',j.workspace_id::text,j.project_id::text,j.id::text,j.lease_id::text,pl.grant_id::text,pl.generation::text,pl.read_descriptor_sha256,j.secret_version::text]);
 IF NEW.endpoint<>'REFRESH' OR NEW.request_sha256<>expected OR NEW.secret_version<>j.secret_version THEN RAISE EXCEPTION 'S3j refresh binding mismatch';END IF;
 ELSE
 IF NEW.endpoint IS DISTINCT FROM pl.requests->(n-1)->>'endpoint' OR NEW.request_sha256 IS DISTINCT FROM pl.requests->(n-1)->>'requestSha256' THEN RAISE EXCEPTION 'S3j read digest mismatch';END IF;
 END IF;
 NEW.reserved_at:=clock_timestamp();
 IF NEW.endpoint='INSPECT' THEN
  NEW.quota_key:=s3j_read_quota_key(pl);NEW.quota_day:=(NEW.reserved_at AT TIME ZONE 'UTC')::date;
  PERFORM pg_advisory_xact_lock(hashtextextended(NEW.quota_key||NEW.quota_day::text,0));
  SELECT coalesce(max(slot),0)+1 INTO NEW.quota_slot FROM s3_gsc_fixture_inspection_quota_slot q WHERE (q.quota_key,q.utc_day)=(NEW.quota_key,NEW.quota_day);
  IF NEW.quota_slot>100 THEN RAISE EXCEPTION 'S3j QUOTA_LIMIT';END IF;
 ELSE NEW.quota_key:=NULL;NEW.quota_day:=NULL;NEW.quota_slot:=NULL;END IF;
 RETURN NEW;
END $$;
CREATE FUNCTION s3j_read_intent_quota() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF NEW.endpoint='INSPECT' THEN
 PERFORM set_config('adops.gsc_read_reserving_intent',NEW.id::text,true);
 INSERT INTO s3_gsc_fixture_inspection_quota_slot(quota_key,utc_day,slot,reservation_sha256) VALUES(NEW.quota_key,NEW.quota_day,NEW.quota_slot,s3j_read_quota_reservation(NEW));
 PERFORM set_config('adops.gsc_read_reserving_intent','',true);
 END IF;RETURN NEW;END $$;
CREATE TRIGGER s3j_read_intent_guard BEFORE INSERT ON s3_gsc_read_intent FOR EACH ROW EXECUTE FUNCTION s3j_read_intent_guard();
CREATE TRIGGER s3j_read_intent_quota AFTER INSERT ON s3_gsc_read_intent FOR EACH ROW EXECUTE FUNCTION s3j_read_intent_quota();
CREATE FUNCTION s3j_read_dispatch_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_gsc_read_intent%ROWTYPE;pl s3_gsc_read_plan%ROWTYPE;BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO i FROM s3_gsc_read_intent WHERE (workspace_id,project_id,job_id,id)=(NEW.workspace_id,NEW.project_id,NEW.job_id,NEW.intent_id);
 IF NOT FOUND OR i.job_id IS DISTINCT FROM s3j_read_context_job() OR i.lease_id IS DISTINCT FROM s3j_read_context_lease() OR s3j_read_active(i.workspace_id,i.project_id,i.job_id,i.lease_id) IS NOT TRUE
 OR (i.endpoint='INSPECT' AND i.quota_day IS DISTINCT FROM (clock_timestamp() AT TIME ZONE 'UTC')::date) THEN RAISE EXCEPTION 'S3j pre-dial fence';END IF;
 SELECT p.* INTO pl FROM s3_gsc_read_job j JOIN s3_gsc_read_plan p ON (p.workspace_id,p.project_id,p.id)=(j.workspace_id,j.project_id,j.plan_id) WHERE (j.workspace_id,j.project_id,j.id)=(i.workspace_id,i.project_id,i.job_id);
 IF i.secret_version<>s3j_read_version(pl.workspace_id,pl.project_id,pl.grant_id) THEN RAISE EXCEPTION 'S3j secret generation stale';END IF;
 NEW.dispatched_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_dispatch_guard BEFORE INSERT ON s3_gsc_read_dispatch FOR EACH ROW EXECUTE FUNCTION s3j_read_dispatch_guard();
CREATE FUNCTION s3j_read_completion_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s3_gsc_read_intent%ROWTYPE;d timestamptz;pl s3_gsc_read_plan%ROWTYPE;j s3_gsc_read_job%ROWTYPE;secret_row s3_gsc_grant_secret%ROWTYPE;BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO i FROM s3_gsc_read_intent WHERE (workspace_id,project_id,job_id,id)=(NEW.workspace_id,NEW.project_id,NEW.job_id,NEW.intent_id);
 SELECT dispatched_at INTO d FROM s3_gsc_read_dispatch WHERE (workspace_id,project_id,job_id,intent_id)=(NEW.workspace_id,NEW.project_id,NEW.job_id,NEW.intent_id);
 IF i.id IS NULL OR d IS NULL OR i.job_id IS DISTINCT FROM s3j_read_context_job() OR i.lease_id IS DISTINCT FROM s3j_read_context_lease() OR s3j_read_active(i.workspace_id,i.project_id,i.job_id,i.lease_id) IS NOT TRUE
 OR NEW.fetched_at IS NULL OR NEW.fetched_at<d OR NEW.fetched_at>clock_timestamp()+interval '1 second' OR NEW.fetched_at>d+interval '10 seconds'
 OR NEW.body_bytes IS NULL OR NEW.http_status IS NULL OR NEW.body_bytes+coalesce((SELECT sum(body_bytes) FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id)=(i.workspace_id,i.project_id,i.job_id)),0)>4194304 THEN RAISE EXCEPTION 'S3j completion fence or budget';END IF;
 SELECT * INTO j FROM s3_gsc_read_job WHERE (workspace_id,project_id,id)=(i.workspace_id,i.project_id,i.job_id);
 SELECT * INTO pl FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(j.workspace_id,j.project_id,j.plan_id);
 IF i.position=0 THEN
  IF NEW.body_sha256 IS NOT NULL OR NEW.body_bytes>16384 OR NEW.before_version IS DISTINCT FROM i.secret_version OR NEW.property_permission IS NOT NULL THEN RAISE EXCEPTION 'S3j refresh metadata shape';END IF;
  IF NEW.outcome IN ('VALID_ROTATED','VALID_UNCHANGED') THEN
   IF NEW.http_status<>200 OR NEW.after_version IS DISTINCT FROM (NEW.before_version+CASE WHEN NEW.outcome='VALID_ROTATED' THEN 1 ELSE 0 END) THEN RAISE EXCEPTION 'S3j invalid refresh completion';END IF;
   SELECT * INTO secret_row FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(pl.workspace_id,pl.project_id,pl.grant_id);
   IF NOT FOUND OR secret_row.secret_version IS DISTINCT FROM NEW.after_version OR (NEW.outcome='VALID_ROTATED' AND NEW.refresh_valid_until IS DISTINCT FROM secret_row.refresh_valid_until)
   OR (NEW.outcome='VALID_UNCHANGED' AND NEW.refresh_valid_until IS NOT NULL) THEN RAISE EXCEPTION 'S3j missing exact refresh version';END IF;
  ELSIF NOT s3j_read_reason(NEW.outcome) OR NEW.after_version IS NOT NULL OR NEW.refresh_valid_until IS NOT NULL THEN RAISE EXCEPTION 'S3j failure metadata invalid';END IF;
 ELSE
  IF NEW.body_sha256 IS NULL OR NEW.before_version IS NOT NULL OR NEW.after_version IS NOT NULL OR NEW.refresh_valid_until IS NOT NULL OR i.secret_version<>s3j_read_version(pl.workspace_id,pl.project_id,pl.grant_id) THEN RAISE EXCEPTION 'S3j read metadata invalid';END IF;
  IF NEW.outcome='VALID' THEN
   IF NEW.http_status<>200 OR (i.endpoint IN ('PROPERTY','PROPERTY_RECHECK') AND NEW.property_permission IS DISTINCT FROM pl.permission_level)
   OR (i.endpoint NOT IN ('PROPERTY','PROPERTY_RECHECK') AND NEW.property_permission IS NOT NULL) THEN RAISE EXCEPTION 'S3j valid read mismatch';END IF;
  ELSIF NOT s3j_read_reason(NEW.outcome) OR (NEW.property_permission IS NOT NULL AND i.endpoint NOT IN ('PROPERTY','PROPERTY_RECHECK')) THEN RAISE EXCEPTION 'S3j read failure shape';END IF;
 END IF;
 NEW.completed_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_completion_guard BEFORE INSERT ON s3_gsc_read_completion FOR EACH ROW EXECUTE FUNCTION s3j_read_completion_guard();
CREATE FUNCTION s3j_read_refresh_access(w uuid,p uuid,gid uuid) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 JOIN s3_gsc_read_intent i ON (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(w,p,gid) AND j.id=s3j_read_context_job() AND j.lease_id=s3j_read_context_lease() AND i.position=0
 AND s3j_read_active(w,p,j.id,j.lease_id) IS TRUE
 AND NOT EXISTS(SELECT 1 FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)))
$$;
CREATE FUNCTION s3j_read_cleanup_access(w uuid,p uuid,gid uuid) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_grant g JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.grant_id)=(g.workspace_id,g.project_id,g.id)
 JOIN s3_gsc_read_job j ON (j.workspace_id,j.project_id,j.plan_id)=(pl.workspace_id,pl.project_id,pl.id)
 WHERE (g.workspace_id,g.project_id,g.id)=(w,p,gid) AND g.status<>'ACTIVE' AND j.id=s3j_read_context_job() AND j.status NOT IN ('QUEUED','RUNNING'))
$$;
CREATE POLICY s3j_read_secret_lease ON s3_gsc_grant_secret AS RESTRICTIVE USING(
 CASE WHEN current_user IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2') THEN s3j_read_refresh_access(workspace_id,project_id,grant_id) OR s3j_read_cleanup_access(workspace_id,project_id,grant_id) ELSE true END)
WITH CHECK(CASE WHEN current_user IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2') THEN s3j_read_refresh_access(workspace_id,project_id,grant_id) ELSE true END);
CREATE FUNCTION s3j_read_rotating(w uuid,p uuid,gid uuid,ver bigint) RETURNS boolean LANGUAGE sql AS $$
 SELECT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 JOIN s3_gsc_read_intent i ON (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id)
 JOIN s3_gsc_read_dispatch d ON (d.workspace_id,d.project_id,d.job_id,d.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(w,p,gid) AND j.id=s3j_read_context_job() AND i.position=0 AND i.secret_version=ver
 AND s3j_read_refresh_access(w,p,gid))
$$;
CREATE FUNCTION s3j_read_rotation_commit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_gsc_read_job j JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.id)=(j.workspace_id,j.project_id,j.plan_id)
 JOIN s3_gsc_read_intent i ON (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) JOIN s3_gsc_read_completion c ON (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
 WHERE (pl.workspace_id,pl.project_id,pl.grant_id)=(NEW.workspace_id,NEW.project_id,NEW.grant_id) AND j.id=s3j_read_context_job() AND i.position=0 AND c.outcome='VALID_ROTATED'
 AND c.before_version=OLD.secret_version AND c.after_version=NEW.secret_version AND c.refresh_valid_until IS NOT DISTINCT FROM NEW.refresh_valid_until)
 THEN RAISE EXCEPTION 'S3j rotation requires matching committed refresh completion';END IF;
 RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER s3j_read_rotation_commit AFTER UPDATE ON s3_gsc_grant_secret DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3j_read_rotation_commit();
CREATE OR REPLACE FUNCTION s3j_grant_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE a s3_gsc_grant_attempt%ROWTYPE;DECLARE actor text;
BEGIN
 IF TG_OP='INSERT' THEN
  PERFORM s3j_gate(NEW.workspace_id,NEW.project_id,NEW.owner_principal,NEW.config_version_id,NEW.scope_version_id,NEW.property_sha256,NEW.descriptor_sha256);
  SELECT * INTO a FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.attempt_id);
  IF NOT FOUND OR a.status<>'EXCHANGING' OR a.expires_at<=clock_timestamp() OR current_setting('adops.gsc_oauth_session_sha256',true) IS DISTINCT FROM a.session_binding_sha256
   OR (NEW.owner_principal,NEW.config_version_id,NEW.scope_version_id,NEW.property_sha256,NEW.descriptor_sha256) IS DISTINCT FROM (a.owner_principal,a.config_version_id,a.scope_version_id,a.property_sha256,a.descriptor_sha256)
   OR NEW.status<>'ACTIVE' OR NEW.verified_at<a.exchange_at OR NEW.verified_at>clock_timestamp()+interval '1 second' OR NEW.expires_at<=clock_timestamp() THEN RAISE EXCEPTION 'S3j grant attempt not current';END IF;
  NEW.created_at:=clock_timestamp();NEW.status_at:=NEW.created_at;
  NEW.generation:=coalesce((SELECT max(generation) FROM s3_gsc_grant WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+1;
  RETURN NEW;
 END IF;
 actor:=current_setting('adops.gsc_oauth_actor',true);
 IF current_user IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2') THEN
  IF NOT s3j_read_is_worker() OR NEW.status='REVOKED' OR NOT EXISTS(
   SELECT 1 FROM s3_gsc_fixture_worker_binding b JOIN s3_gsc_read_plan pl ON (pl.workspace_id,pl.project_id,pl.property_sha256,pl.client_sha256)=(b.workspace_id,b.project_id,b.property_sha256,b.client_sha256)
   JOIN s3_gsc_read_job j ON (j.workspace_id,j.project_id,j.plan_id)=(pl.workspace_id,pl.project_id,pl.id)
   WHERE b.role_name=current_user::text AND (pl.workspace_id,pl.project_id,pl.grant_id,pl.generation)=(OLD.workspace_id,OLD.project_id,OLD.id,OLD.generation)
    AND j.id=s3j_read_context_job() AND j.status IN ('FAILED','UNKNOWN_OUTCOME','CANCELLED')
    AND j.lease_id IS NOT DISTINCT FROM s3j_read_context_lease()
    AND b.grant_descriptor_sha256=current_setting('adops.gsc_oauth_descriptor_sha256',true)
    AND b.read_descriptor_sha256=current_setting('adops.gsc_read_descriptor_sha256',true)
    AND current_setting('adops.gsc_read_fixture_enabled',true)='on'
  ) THEN RAISE EXCEPTION 'S3j worker grant transition not bound to exact terminal read job';END IF;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,actor,NEW.status='REVOKED');
 IF (to_jsonb(NEW)-'status') IS DISTINCT FROM (to_jsonb(OLD)-'status') OR OLD.status NOT IN ('ACTIVE','BLOCKED_STALE','REAUTH_REQUIRED') OR NEW.status NOT IN ('REVOKED','EXPIRED','BLOCKED_STALE','REAUTH_REQUIRED') OR NEW.status=OLD.status THEN RAISE EXCEPTION 'S3j immutable grant transition';END IF;
 IF NEW.status='EXPIRED' AND s3j_read_effective_expiry(OLD.workspace_id,OLD.project_id,OLD.id,OLD.expires_at)>clock_timestamp() THEN RAISE EXCEPTION 'S3j grant expiry not reached';END IF;
 IF NEW.status='BLOCKED_STALE' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.owner_principal AND role='OWNER')
   AND s3j_current_scope(OLD.workspace_id,OLD.project_id,OLD.config_version_id,OLD.scope_version_id)
   AND current_setting('adops.gsc_oauth_descriptor_sha256',true) IS NOT DISTINCT FROM OLD.descriptor_sha256 THEN RAISE EXCEPTION 'S3j grant still current';END IF;
 IF NEW.status='REAUTH_REQUIRED' AND (OLD.status<>'ACTIVE' OR s3j_read_reauth_causal(OLD.workspace_id,OLD.project_id,OLD.id) IS NOT TRUE) THEN RAISE EXCEPTION 'S3j reauth requires exact causal read outcome';END IF;
 NEW.status_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s3j_secret_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE g s3_gsc_grant%ROWTYPE;DECLARE a s3_gsc_grant_attempt%ROWTYPE;
BEGIN
 IF TG_OP='DELETE' THEN
  SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(OLD.workspace_id,OLD.project_id,OLD.grant_id);
  IF NOT FOUND OR g.status='ACTIVE' THEN RAISE EXCEPTION 'S3j active grant secret cannot be removed independently';END IF;RETURN OLD;
 END IF;
 SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.grant_id);
 IF NOT FOUND OR g.status<>'ACTIVE' THEN RAISE EXCEPTION 'S3j grant secret binding';END IF;
 IF TG_OP='UPDATE' THEN
  IF NOT s3j_read_is_worker() OR s3j_read_rotating(OLD.workspace_id,OLD.project_id,OLD.grant_id,OLD.secret_version) IS NOT TRUE
  OR (to_jsonb(NEW)-ARRAY['nonce','ciphertext','secret_version','refresh_valid_until','updated_at']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['nonce','ciphertext','secret_version','refresh_valid_until','updated_at'])
  OR NEW.secret_version<>OLD.secret_version+1 OR NEW.nonce=OLD.nonce OR NEW.refresh_valid_until IS NULL
  OR NEW.refresh_valid_until>least(g.expires_at,OLD.refresh_valid_until)
  OR NEW.refresh_valid_until<(SELECT lease_until FROM s3_gsc_read_job WHERE (workspace_id,project_id,id)=(OLD.workspace_id,OLD.project_id,s3j_read_context_job()))
  THEN RAISE EXCEPTION 'S3j encrypted rotation fence';END IF;
  NEW.updated_at:=clock_timestamp();RETURN NEW;
 END IF;
 IF NEW.secret_version<>1 OR NEW.refresh_valid_until IS NOT NULL THEN RAISE EXCEPTION 'S3j initial secret revision';END IF;
 PERFORM s3j_gate(g.workspace_id,g.project_id,g.owner_principal,g.config_version_id,g.scope_version_id,g.property_sha256,g.descriptor_sha256);
 SELECT * INTO a FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(g.workspace_id,g.project_id,g.attempt_id);
 IF NOT FOUND OR a.status<>'EXCHANGING' OR a.expires_at<=clock_timestamp() OR current_setting('adops.gsc_oauth_session_sha256',true) IS DISTINCT FROM a.session_binding_sha256 THEN RAISE EXCEPTION 'S3j secret attempt fence';END IF;
 NEW.updated_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s3j_nonce_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.purpose='ATTEMPT_PKCE' THEN
  IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.entity_id) AND status='PENDING' AND NEW.secret_version=1 AND key_id=NEW.key_id AND nonce=NEW.nonce) THEN RAISE EXCEPTION 'S3j nonce attempt binding';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(NEW.workspace_id,NEW.project_id,NEW.entity_id) AND secret_version=NEW.secret_version AND key_id=NEW.key_id AND nonce=NEW.nonce) THEN RAISE EXCEPTION 'S3j nonce grant binding';END IF;
 END IF;NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s3j_nonce_register() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s3_gsc_grant_attempt' THEN
  INSERT INTO s3_gsc_grant_nonce(workspace_id,project_id,entity_id,purpose,key_id,nonce,secret_version) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,'ATTEMPT_PKCE',NEW.key_id,NEW.nonce,NEW.secret_version);
 ELSE
  INSERT INTO s3_gsc_grant_nonce(workspace_id,project_id,entity_id,purpose,key_id,nonce,secret_version) VALUES(NEW.workspace_id,NEW.project_id,NEW.grant_id,'GRANT_REFRESH',NEW.key_id,NEW.nonce,NEW.secret_version);
 END IF;RETURN NEW;
END $$;
CREATE OR REPLACE FUNCTION s3j_status_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s3_gsc_grant_attempt' THEN
  INSERT INTO s3_gsc_grant_event(workspace_id,project_id,attempt_id,status,reason) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,NEW.status,NEW.reason);
 ELSE
  INSERT INTO s3_gsc_grant_event(workspace_id,project_id,grant_id,status) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,NEW.status);
  IF NEW.status<>'ACTIVE' THEN
   DELETE FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(NEW.workspace_id,NEW.project_id,NEW.id);
   UPDATE s3_gsc_read_job j SET status='CANCELLED',reason=CASE NEW.status WHEN 'REVOKED' THEN 'GRANT_REVOKED' WHEN 'EXPIRED' THEN 'GRANT_EXPIRED' WHEN 'REAUTH_REQUIRED' THEN 'GRANT_REAUTH_REQUIRED' ELSE 'GRANT_STALE' END
   FROM s3_gsc_read_plan pl WHERE (j.workspace_id,j.project_id,j.plan_id)=(pl.workspace_id,pl.project_id,pl.id)
   AND (pl.workspace_id,pl.project_id,pl.grant_id,pl.generation)=(NEW.workspace_id,NEW.project_id,NEW.id,NEW.generation) AND j.status IN ('QUEUED','RUNNING');
  END IF;
 END IF;RETURN NEW;
END $$;
CREATE TRIGGER s3j_secret_guard BEFORE INSERT OR UPDATE OR DELETE ON s3_gsc_grant_secret FOR EACH ROW EXECUTE FUNCTION s3j_secret_guard();
CREATE TRIGGER s3j_secret_nonce AFTER INSERT OR UPDATE ON s3_gsc_grant_secret FOR EACH ROW EXECUTE FUNCTION s3j_nonce_register();
CREATE FUNCTION s3j_read_nullable_hash(n jsonb) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$SELECT coalesce(n='null'::jsonb OR s3j_read_hash(n),false)$$;
CREATE FUNCTION s3j_read_nullable_bool(n jsonb) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$SELECT coalesce(n='null'::jsonb OR jsonb_typeof(n)='boolean',false)$$;
CREATE FUNCTION s3j_read_bounded_int(n jsonb,l int,h int) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN IF jsonb_typeof(n) IS DISTINCT FROM 'number' OR (n#>>'{}')!~'^[0-9]{1,9}$' THEN RETURN false;END IF;
 RETURN (n#>>'{}')::bigint BETWEEN l AND h;END $$;
CREATE FUNCTION s3j_read_time(n jsonb,upper_bound timestamptz,nullable boolean) RETURNS boolean LANGUAGE plpgsql STABLE AS $$
DECLARE v timestamptz;BEGIN IF n='null'::jsonb THEN RETURN nullable;END IF;
 IF jsonb_typeof(n) IS DISTINCT FROM 'string' OR (n#>>'{}')!~'^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-5][0-9](\.[0-9]{1,9})?Z$' THEN RETURN false;END IF;
 BEGIN v:=(n#>>'{}')::timestamptz;EXCEPTION WHEN datetime_field_overflow OR invalid_datetime_format THEN RETURN false;END;
 RETURN isfinite(v) AND v<=upper_bound;END $$;
CREATE FUNCTION s3j_read_decimal(n jsonb) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
BEGIN IF n='null'::jsonb THEN RETURN true;END IF;
 IF jsonb_typeof(n) IS DISTINCT FROM 'string' OR (n#>>'{}')!~'^(0|[1-9][0-9]{0,18})$' THEN RETURN false;END IF;
 RETURN (n#>>'{}')::numeric<=9223372036854775807;END $$;
CREATE FUNCTION s3j_read_enum(n jsonb,allowed text[]) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
 SELECT s3j_read_shape(n,ARRAY['known','unknownSha256']) AND ((n->'known'='null'::jsonb AND s3j_read_nullable_hash(n->'unknownSha256'))
 OR (jsonb_typeof(n->'known')='string' AND n->>'known'=ANY(allowed) AND n->'unknownSha256'='null'::jsonb))
$$;
CREATE FUNCTION s3j_read_canonical_ref(n jsonb,selected text,approved text[]) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE h text;BEGIN IF n='null'::jsonb THEN RETURN true;END IF;
 IF NOT s3j_read_shape(n,ARRAY['urlSha256','sameDomain','sameApprovedUrl','equalInspectedUrl']) OR NOT s3j_read_hash(n->'urlSha256') OR NOT s3j_read_nullable_bool(n->'sameDomain')
 OR NOT s3j_read_nullable_bool(n->'sameApprovedUrl') OR NOT s3j_read_nullable_bool(n->'equalInspectedUrl') THEN RETURN false;END IF;
 h:=n->>'urlSha256';
 IF n->'sameDomain'='null'::jsonb THEN RETURN n->'sameApprovedUrl'='null'::jsonb AND n->'equalInspectedUrl'='null'::jsonb AND NOT h=ANY(approved);END IF;
 RETURN n->'sameApprovedUrl'=to_jsonb(h=ANY(approved)) AND n->'equalInspectedUrl'=to_jsonb(h=selected) AND (NOT h=ANY(approved) OR n->'sameDomain'='true'::jsonb);
END $$;
CREATE FUNCTION s3j_read_url_list(n jsonb) RETURNS boolean LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE e jsonb;cnt int;BEGIN
 IF NOT s3j_read_shape(n,ARRAY['present','reportedCount','retained','omittedCount','exhaustive']) OR jsonb_typeof(n->'retained') IS DISTINCT FROM 'array' OR n->'exhaustive' IS DISTINCT FROM 'false'::jsonb THEN RETURN false;END IF;
 IF n->'present'='false'::jsonb THEN RETURN n->'reportedCount'='null'::jsonb AND n->'omittedCount'='null'::jsonb AND jsonb_array_length(n->'retained')=0;END IF;
 IF n->'present' IS DISTINCT FROM 'true'::jsonb OR NOT s3j_read_bounded_int(n->'reportedCount',0,1000) OR NOT s3j_read_bounded_int(n->'omittedCount',0,1000) THEN RETURN false;END IF;
 cnt:=(n->>'reportedCount')::int;IF jsonb_array_length(n->'retained')<>least(cnt,100) OR (n->>'omittedCount')::int<>cnt-least(cnt,100) THEN RETURN false;END IF;
 FOR e IN SELECT value FROM jsonb_array_elements(n->'retained') LOOP IF NOT s3j_read_shape(e,ARRAY['urlSha256','sameDomain']) OR NOT s3j_read_hash(e->'urlSha256') OR NOT s3j_read_nullable_bool(e->'sameDomain') THEN RETURN false;END IF;END LOOP;RETURN true;
END $$;
CREATE FUNCTION s3j_read_inspection(n jsonb,selected text,approved text[],ord int,source_pos int,observed timestamptz) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE v text[]:=ARRAY['VERDICT_UNSPECIFIED','PASS','PARTIAL','FAIL','NEUTRAL'];BEGIN
 IF NOT s3j_read_shape(n,ARRAY['ordinal','inspectionUrlSha256','sourceOrdinal','inspectionResultPresent','indexStatusPresent','providerVerdict','coverageStateSha256','robotsTxtState','indexingState','pageFetchState','lastCrawlTime','googleCanonical','userCanonical','crawledAs','sitemaps','referrers','richResultsPresent','richResultsProviderVerdict'])
 OR n->'ordinal'<>to_jsonb(ord) OR n->>'inspectionUrlSha256' IS DISTINCT FROM selected OR n->'sourceOrdinal'<>to_jsonb(source_pos) OR n->'inspectionResultPresent' IS DISTINCT FROM 'true'::jsonb
 OR jsonb_typeof(n->'indexStatusPresent') IS DISTINCT FROM 'boolean' OR jsonb_typeof(n->'richResultsPresent') IS DISTINCT FROM 'boolean' THEN RETURN false;END IF;
 IF n->'indexStatusPresent'='false'::jsonb THEN
  IF EXISTS(SELECT 1 FROM unnest(ARRAY['providerVerdict','coverageStateSha256','robotsTxtState','indexingState','pageFetchState','lastCrawlTime','googleCanonical','userCanonical','crawledAs','sitemaps','referrers']) k WHERE n->k IS DISTINCT FROM 'null'::jsonb) THEN RETURN false;END IF;
 ELSE
  IF s3j_read_enum(n->'providerVerdict',v) IS NOT TRUE OR NOT s3j_read_nullable_hash(n->'coverageStateSha256')
  OR s3j_read_enum(n->'robotsTxtState',ARRAY['ROBOTS_TXT_STATE_UNSPECIFIED','ALLOWED','DISALLOWED']) IS NOT TRUE
  OR s3j_read_enum(n->'indexingState',ARRAY['INDEXING_STATE_UNSPECIFIED','INDEXING_ALLOWED','BLOCKED_BY_META_TAG','BLOCKED_BY_HTTP_HEADER','BLOCKED_BY_ROBOTS_TXT']) IS NOT TRUE
  OR s3j_read_enum(n->'pageFetchState',ARRAY['PAGE_FETCH_STATE_UNSPECIFIED','SUCCESSFUL','SOFT_404','BLOCKED_ROBOTS_TXT','NOT_FOUND','ACCESS_DENIED','SERVER_ERROR','REDIRECT_ERROR','ACCESS_FORBIDDEN','BLOCKED_4XX','INTERNAL_CRAWL_ERROR','INVALID_URL']) IS NOT TRUE
  OR s3j_read_enum(n->'crawledAs',ARRAY['CRAWLING_USER_AGENT_UNSPECIFIED','DESKTOP','MOBILE']) IS NOT TRUE
  OR NOT s3j_read_time(n->'lastCrawlTime',observed,true) OR NOT s3j_read_canonical_ref(n->'googleCanonical',selected,approved) OR NOT s3j_read_canonical_ref(n->'userCanonical',selected,approved)
  OR NOT s3j_read_url_list(n->'sitemaps') OR NOT s3j_read_url_list(n->'referrers') THEN RETURN false;END IF;
 END IF;
 RETURN CASE WHEN n->'richResultsPresent'='true'::jsonb THEN s3j_read_enum(n->'richResultsProviderVerdict',v) IS TRUE ELSE n->'richResultsProviderVerdict'='null'::jsonb END;
END $$;
CREATE FUNCTION s3j_read_sitemap(n jsonb,approved text[],source_pos int,observed timestamptz) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE e jsonb;seen jsonb:='[]'::jsonb;BEGIN
 IF NOT s3j_read_shape(n,ARRAY['ordinal','pathSha256','sourceOrdinal','sameDomain','exactApprovedUrl','lastSubmitted','lastDownloaded','isPending','isSitemapsIndex','type','errors','warnings','contentsPresent','contents'])
 OR NOT s3j_read_bounded_int(n->'ordinal',1,1000) OR NOT s3j_read_hash(n->'pathSha256') OR NOT (n->>'pathSha256'=ANY(approved))
 OR n->'sourceOrdinal'<>to_jsonb(source_pos) OR n->'sameDomain' IS DISTINCT FROM 'true'::jsonb OR n->'exactApprovedUrl' IS DISTINCT FROM 'true'::jsonb
 OR NOT s3j_read_time(n->'lastSubmitted',observed,true) OR NOT s3j_read_time(n->'lastDownloaded',observed,true)
 OR NOT s3j_read_nullable_bool(n->'isPending') OR NOT s3j_read_nullable_bool(n->'isSitemapsIndex') OR NOT s3j_read_decimal(n->'errors') OR NOT s3j_read_decimal(n->'warnings')
 OR s3j_read_enum(n->'type',ARRAY['ATOM_FEED','NOT_SITEMAP','PATTERN_SITEMAP','RSS_FEED','SITEMAP','URL_LIST']) IS NOT TRUE
 OR jsonb_typeof(n->'contentsPresent') IS DISTINCT FROM 'boolean' OR jsonb_typeof(n->'contents') IS DISTINCT FROM 'array' OR jsonb_array_length(n->'contents')>32 THEN RETURN false;END IF;
 IF n->'contentsPresent'='false'::jsonb AND jsonb_array_length(n->'contents')<>0 THEN RETURN false;END IF;
 FOR e IN SELECT value FROM jsonb_array_elements(n->'contents') LOOP
  IF NOT s3j_read_shape(e,ARRAY['type','submitted']) OR s3j_read_enum(e->'type',ARRAY['ANDROID_APP','IMAGE','IOS_APP','MOBILE','NEWS','PATTERN','VIDEO','WEB']) IS NOT TRUE OR NOT s3j_read_decimal(e->'submitted')
  OR seen @> jsonb_build_array(e->'type') THEN RETURN false;END IF;
  seen:=seen||jsonb_build_array(e->'type');
 END LOOP;RETURN true;
END $$;
CREATE FUNCTION s3j_read_list(n jsonb,approved text[],source_pos int,observed timestamptz) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE e jsonb;last_ord int:=0;reported int;retained int;seen text[]:=ARRAY[]::text[];BEGIN
 IF NOT s3j_read_shape(n,ARRAY['sourceOrdinal','present','reportedCount','retainedCount','omittedUnapprovedCount','omittedLocalCapCount','rows','contentCoverageKnown'])
 OR n->'sourceOrdinal'<>to_jsonb(source_pos) OR n->'contentCoverageKnown' IS DISTINCT FROM 'false'::jsonb OR jsonb_typeof(n->'rows') IS DISTINCT FROM 'array' THEN RETURN false;END IF;
 IF n->'present'='false'::jsonb THEN RETURN n->'reportedCount'='null'::jsonb AND n->'retainedCount'='null'::jsonb AND n->'omittedUnapprovedCount'='null'::jsonb AND n->'omittedLocalCapCount'='null'::jsonb AND jsonb_array_length(n->'rows')=0;END IF;
 IF n->'present' IS DISTINCT FROM 'true'::jsonb OR NOT s3j_read_bounded_int(n->'reportedCount',0,1000) OR NOT s3j_read_bounded_int(n->'retainedCount',0,100)
 OR NOT s3j_read_bounded_int(n->'omittedUnapprovedCount',0,1000) OR NOT s3j_read_bounded_int(n->'omittedLocalCapCount',0,1000) THEN RETURN false;END IF;
 reported:=(n->>'reportedCount')::int;retained:=(n->>'retainedCount')::int;
 IF jsonb_array_length(n->'rows')<>retained OR reported<>retained+(n->>'omittedUnapprovedCount')::int+(n->>'omittedLocalCapCount')::int THEN RETURN false;END IF;
 FOR e IN SELECT value FROM jsonb_array_elements(n->'rows') LOOP
 IF NOT s3j_read_sitemap(e,approved,source_pos,observed) OR (e->>'ordinal')::int<=last_ord OR (e->>'ordinal')::int>reported OR e->>'pathSha256'=ANY(seen) THEN RETURN false;END IF;
 last_ord:=(e->>'ordinal')::int;seen:=array_append(seen,e->>'pathSha256');END LOOP;RETURN true;
END $$;
CREATE FUNCTION s3j_read_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s3_gsc_read_job%ROWTYPE;pl s3_gsc_read_plan%ROWTYPE; x record;r jsonb:=NEW.receipt; source_json jsonb; row_json jsonb;approved text[];ord int:=0;ins int:=0;det int:=0; fetched timestamptz;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO j FROM s3_gsc_read_job WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.job_id);
 IF NOT FOUND OR j.id IS DISTINCT FROM s3j_read_context_job() OR j.lease_id IS DISTINCT FROM s3j_read_context_lease() OR s3j_read_active(j.workspace_id,j.project_id,j.id,j.lease_id) IS NOT TRUE THEN RAISE EXCEPTION 'S3j result stale';END IF;
 SELECT * INTO pl FROM s3_gsc_read_plan WHERE (workspace_id,project_id,id)=(j.workspace_id,j.project_id,j.plan_id);
 SELECT array_agg(s3j_read_sha(t->>'url')) INTO approved FROM s2_scope_version s CROSS JOIN jsonb_array_elements(s.targets) t WHERE (s.workspace_id,s.project_id,s.id)=(pl.workspace_id,pl.project_id,pl.scope_version_id);
 IF NOT s3j_read_shape(r,ARRAY['mode','normalizerRevision','productionEligible','authorizesMetricPass','workspaceId','projectId','configVersionId','scopeVersionId','propertyType','propertySha256','approvedInventorySha256','selectionSha256','permissionLevel','startedAt','finishedAt','inspectionRows','sitemapList','sitemapDetails','sources'])
 OR (r->>'mode',r->>'normalizerRevision',r->>'workspaceId',r->>'projectId',r->>'configVersionId',r->>'scopeVersionId',r->>'propertyType',r->>'propertySha256',r->>'approvedInventorySha256',r->>'selectionSha256',r->>'permissionLevel')
 IS DISTINCT FROM ('FIXTURE_ONLY','gsc-index-sitemaps-v1',pl.workspace_id::text,pl.project_id::text,pl.config_version_id::text,pl.scope_version_id::text,pl.property_type,pl.property_sha256,pl.inventory_sha256,pl.selection_sha256,pl.permission_level)
 OR r->'productionEligible' IS DISTINCT FROM 'false'::jsonb OR r->'authorizesMetricPass' IS DISTINCT FROM 'false'::jsonb
 OR NOT s3j_read_time(r->'startedAt',j.lease_until,false) OR NOT s3j_read_time(r->'finishedAt',least(j.lease_until,clock_timestamp()+interval '1 second'),false)
 OR (r->>'startedAt')::timestamptz<j.started_at OR (r->>'finishedAt')::timestamptz<(r->>'startedAt')::timestamptz
 OR jsonb_typeof(r->'sources') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'sources')<>jsonb_array_length(pl.requests)
 OR jsonb_typeof(r->'inspectionRows') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'inspectionRows')<>jsonb_array_length(pl.inspection_targets)
 OR jsonb_typeof(r->'sitemapDetails') IS DISTINCT FROM 'array' OR jsonb_array_length(r->'sitemapDetails')<>jsonb_array_length(pl.sitemap_targets) THEN RAISE EXCEPTION 'S3j result binding invalid';END IF;
 IF (SELECT count(*) FROM s3_gsc_read_completion c WHERE (c.workspace_id,c.project_id,c.job_id)=(j.workspace_id,j.project_id,j.id) AND c.outcome IN ('VALID','VALID_ROTATED','VALID_UNCHANGED'))<>jsonb_array_length(pl.requests)+1
 OR (NOT pl.include_list AND r->'sitemapList' IS DISTINCT FROM 'null'::jsonb) THEN RAISE EXCEPTION 'S3j incomplete result';END IF;
 FOR x IN SELECT i.position,i.endpoint,i.request_sha256,c.http_status,c.body_sha256,c.body_bytes,c.fetched_at,c.outcome FROM s3_gsc_read_intent i JOIN s3_gsc_read_completion c ON (c.workspace_id,c.project_id,c.job_id,c.intent_id)=(i.workspace_id,i.project_id,i.job_id,i.id)
 WHERE (i.workspace_id,i.project_id,i.job_id)=(j.workspace_id,j.project_id,j.id) AND i.position>0 ORDER BY i.position LOOP
  ord:=ord+1;source_json:=r->'sources'->(ord-1);
  IF x.position<>ord OR x.outcome<>'VALID' OR x.http_status<>200 OR NOT s3j_read_shape(source_json,ARRAY['position','endpoint','requestSha256','rawResponseSha256','status','rawResponseBytes','fetchedAt'])
  OR source_json->'position'<>to_jsonb(ord) OR (source_json->>'endpoint',source_json->>'requestSha256',source_json->>'rawResponseSha256') IS DISTINCT FROM (x.endpoint,x.request_sha256,x.body_sha256)
  OR source_json->'status'<>'200'::jsonb OR source_json->'rawResponseBytes'<>to_jsonb(x.body_bytes)
  OR NOT s3j_read_time(source_json->'fetchedAt',(r->>'finishedAt')::timestamptz,false) OR (source_json->>'fetchedAt')::timestamptz IS DISTINCT FROM x.fetched_at
  OR x.fetched_at<(r->>'startedAt')::timestamptz OR (fetched IS NOT NULL AND x.fetched_at<fetched) THEN RAISE EXCEPTION 'S3j source receipt mismatch';END IF;
  fetched:=x.fetched_at;
  IF x.endpoint='INSPECT' THEN ins:=ins+1;IF NOT s3j_read_inspection(r->'inspectionRows'->(ins-1),pl.inspection_targets->(ins-1)->>'urlSha256',approved,ins,ord,x.fetched_at) THEN RAISE EXCEPTION 'S3j inspection row invalid';END IF;
  ELSIF x.endpoint='SITEMAPS_LIST' THEN IF NOT s3j_read_list(r->'sitemapList',approved,ord,x.fetched_at) THEN RAISE EXCEPTION 'S3j sitemap list invalid';END IF;
  ELSIF x.endpoint='SITEMAP_GET' THEN det:=det+1;row_json:=r->'sitemapDetails'->(det-1);
   IF NOT s3j_read_sitemap(row_json,approved,ord,x.fetched_at) OR row_json->'ordinal'<>to_jsonb(det) OR row_json->>'pathSha256' IS DISTINCT FROM pl.sitemap_targets->(det-1)->>'urlSha256' THEN RAISE EXCEPTION 'S3j sitemap detail invalid';END IF;
  END IF;
 END LOOP;
 IF ord<>jsonb_array_length(pl.requests) OR ins<>jsonb_array_length(pl.inspection_targets) OR det<>jsonb_array_length(pl.sitemap_targets) THEN RAISE EXCEPTION 'S3j result sequence incomplete';END IF;
 NEW.result:=jsonb_build_object('revision','gsc-index-read-fixture-result-v1','sourceTrust','FIXTURE_ONLY','productionEligible',false,'authorizesMetricPass',false,
 'jobId',j.id,'planId',pl.id,'planSha256',pl.plan_sha256,'workspaceId',pl.workspace_id,'projectId',pl.project_id,'configVersionId',pl.config_version_id,'scopeVersionId',pl.scope_version_id,'scopeSha256',pl.scope_sha256,
 'catalogVersionId',pl.catalog_version_id,'grantId',pl.grant_id,'generation',pl.generation,'grantBindingRevision',pl.grant_descriptor_sha256,'permissionLevel',pl.permission_level,'readBindingRevision',pl.read_descriptor_sha256,'clientIdSha256',pl.client_sha256,
 'propertyType',pl.property_type,'propertySha256',pl.property_sha256,'approvedInventorySha256',pl.inventory_sha256,'selectionSha256',pl.selection_sha256,'logicalReadCount',ord,'receipt',r,'receiptSha256',s3j_read_sha(r::text));
 NEW.result:=NEW.result||jsonb_build_object('resultSha256',s3j_read_sha(NEW.result::text));RETURN NEW;
END $$;
CREATE TRIGGER s3j_read_result_guard BEFORE INSERT ON s3_gsc_read_result FOR EACH ROW EXECUTE FUNCTION s3j_read_result_guard();
CREATE FUNCTION s3j_read_result_commit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN IF NOT EXISTS(SELECT 1 FROM s3_gsc_read_job j WHERE (j.workspace_id,j.project_id,j.id)=(NEW.workspace_id,NEW.project_id,NEW.job_id) AND status='COMPLETED') THEN RAISE EXCEPTION 'S3j result must terminalize atomically';END IF;RETURN NULL;END $$;
CREATE CONSTRAINT TRIGGER s3j_read_result_commit AFTER INSERT ON s3_gsc_read_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3j_read_result_commit();
CREATE FUNCTION s3j_read_worker_lock_only() RETURNS trigger LANGUAGE plpgsql AS $$BEGIN IF current_user IN ('adops_gsc_fixture_worker','adops_gsc_fixture_worker_test2') THEN RAISE EXCEPTION 'S3j worker lock-only';END IF;RETURN NEW;END $$;
CREATE TRIGGER s3j_read_worker_lock_only BEFORE UPDATE ON s1_project FOR EACH ROW EXECUTE FUNCTION s3j_read_worker_lock_only();
