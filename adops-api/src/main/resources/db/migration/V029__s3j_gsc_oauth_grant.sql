-- S3j-A local fixture OAuth control plane. No real provider or refresh dispatch.
CREATE TABLE s3_gsc_grant_attempt (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,owner_principal text NOT NULL CHECK(owner_principal ~ '^oidc:[0-9a-f]{64}$'),
 config_version_id uuid NOT NULL,scope_version_id uuid NOT NULL,property_sha256 varchar(64) NOT NULL CHECK(property_sha256 ~ '^[0-9a-f]{64}$'),
 descriptor_sha256 varchar(64) NOT NULL CHECK(descriptor_sha256 ~ '^[0-9a-f]{64}$'),session_binding_sha256 varchar(64) NOT NULL CHECK(session_binding_sha256 ~ '^[0-9a-f]{64}$'),
 state_sha256 varchar(64) NOT NULL UNIQUE CHECK(state_sha256 ~ '^[0-9a-f]{64}$'),
 created_at timestamptz NOT NULL,expires_at timestamptz NOT NULL CHECK(expires_at=created_at+interval '5 minutes'),
 status varchar(12) NOT NULL CHECK(status IN ('PENDING','EXCHANGING','CONSUMED','FAILED','EXPIRED','CANCELLED')),
 reason varchar(50),key_id varchar(128),nonce bytea,ciphertext bytea,secret_revision varchar(24),secret_version bigint,
 exchange_at timestamptz,finished_at timestamptz,
 source_trust varchar(12) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(source_trust='FIXTURE_ONLY'),production_eligible boolean NOT NULL DEFAULT false CHECK(NOT production_eligible),
 PRIMARY KEY(workspace_id,project_id,id),FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 CHECK((status IN ('PENDING','EXCHANGING') AND key_id IS NOT NULL AND key_id ~ '^[A-Za-z0-9._:-]{1,128}$' AND nonce IS NOT NULL AND octet_length(nonce)=12 AND ciphertext IS NOT NULL AND octet_length(ciphertext) BETWEEN 17 AND 16384 AND secret_revision='gsc-aes256-gcm-v1' AND secret_version=1 AND finished_at IS NULL AND reason IS NULL)
 OR (status IN ('CONSUMED','FAILED','EXPIRED','CANCELLED') AND key_id IS NULL AND nonce IS NULL AND ciphertext IS NULL AND secret_revision IS NULL AND secret_version IS NULL AND finished_at IS NOT NULL AND (status='CONSUMED')=(reason IS NULL))),
 CHECK(status<>'PENDING' OR exchange_at IS NULL),CHECK(status NOT IN ('EXCHANGING','CONSUMED') OR exchange_at IS NOT NULL),
 CHECK(reason IS NULL OR reason ~ '^[A-Z_]{1,50}$')
);
CREATE UNIQUE INDEX s3j_one_active_attempt ON s3_gsc_grant_attempt(workspace_id,project_id) WHERE status IN ('PENDING','EXCHANGING');
CREATE INDEX s3j_attempt_rate ON s3_gsc_grant_attempt(workspace_id,project_id,created_at);
CREATE TABLE s3_gsc_grant (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,attempt_id uuid NOT NULL,owner_principal text NOT NULL,
 config_version_id uuid NOT NULL,scope_version_id uuid NOT NULL,property_sha256 varchar(64) NOT NULL CHECK(property_sha256 ~ '^[0-9a-f]{64}$'),
 descriptor_sha256 varchar(64) NOT NULL CHECK(descriptor_sha256 ~ '^[0-9a-f]{64}$'),generation bigint NOT NULL CHECK(generation BETWEEN 1 AND 1000),
 provider varchar(3) NOT NULL DEFAULT 'GSC' CHECK(provider='GSC'),oauth_scope text NOT NULL DEFAULT 'https://www.googleapis.com/auth/webmasters.readonly' CHECK(oauth_scope='https://www.googleapis.com/auth/webmasters.readonly'),
 permission_level varchar(24) NOT NULL CHECK(permission_level IN ('SITE_OWNER','SITE_FULL_USER','SITE_RESTRICTED_USER')),
 verified_at timestamptz NOT NULL,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),expires_at timestamptz NOT NULL,
 status varchar(16) NOT NULL CHECK(status IN ('ACTIVE','BLOCKED_STALE','REAUTH_REQUIRED','REVOKED','EXPIRED')),status_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 source_trust varchar(12) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(source_trust='FIXTURE_ONLY'),production_eligible boolean NOT NULL DEFAULT false CHECK(NOT production_eligible),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,attempt_id),UNIQUE(workspace_id,project_id,generation),
 FOREIGN KEY(workspace_id,project_id,attempt_id) REFERENCES s3_gsc_grant_attempt(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,owner_principal) REFERENCES s1_member(workspace_id,principal),
 FOREIGN KEY(workspace_id,project_id,config_version_id) REFERENCES s1_config(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,scope_version_id) REFERENCES s2_scope_version(workspace_id,project_id,id),
 CHECK(expires_at>verified_at AND expires_at<=verified_at+interval '30 days')
);
CREATE UNIQUE INDEX s3j_one_active_grant ON s3_gsc_grant(workspace_id,project_id) WHERE status='ACTIVE';
CREATE TABLE s3_gsc_grant_secret (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,grant_id uuid NOT NULL,
 key_id varchar(128) NOT NULL CHECK(key_id ~ '^[A-Za-z0-9._:-]{1,128}$'),nonce bytea NOT NULL CHECK(octet_length(nonce)=12),
 ciphertext bytea NOT NULL CHECK(octet_length(ciphertext) BETWEEN 17 AND 16384),secret_revision varchar(24) NOT NULL CHECK(secret_revision='gsc-aes256-gcm-v1'),
 secret_version bigint NOT NULL CHECK(secret_version=1),updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,grant_id),FOREIGN KEY(workspace_id,project_id,grant_id) REFERENCES s3_gsc_grant(workspace_id,project_id,id)
);
-- Permanent nonce registry across both purposes and every tenant; never removes a used nonce.
CREATE TABLE s3_gsc_grant_nonce (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,entity_id uuid NOT NULL,purpose varchar(16) NOT NULL CHECK(purpose IN ('ATTEMPT_PKCE','GRANT_REFRESH')),
 key_id varchar(128) NOT NULL CHECK(key_id ~ '^[A-Za-z0-9._:-]{1,128}$'),nonce bytea NOT NULL CHECK(octet_length(nonce)=12),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(key_id,nonce),UNIQUE(workspace_id,project_id,entity_id,purpose),FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id)
);
CREATE TABLE s3_gsc_grant_event (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL DEFAULT gen_random_uuid(),attempt_id uuid,grant_id uuid,
 status varchar(16) NOT NULL,reason varchar(50),recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,attempt_id,status),UNIQUE(workspace_id,project_id,grant_id,status),
 FOREIGN KEY(workspace_id,project_id,attempt_id) REFERENCES s3_gsc_grant_attempt(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,grant_id) REFERENCES s3_gsc_grant(workspace_id,project_id,id),
 CHECK((attempt_id IS NULL)<>(grant_id IS NULL)),CHECK(reason IS NULL OR reason ~ '^[A-Z_]{1,50}$')
);
DO $$ DECLARE t text;BEGIN
 FOREACH t IN ARRAY ARRAY['s3_gsc_grant_attempt','s3_gsc_grant','s3_gsc_grant_secret','s3_gsc_grant_nonce','s3_gsc_grant_event'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s3j_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t IN ('s3_gsc_grant_nonce','s3_gsc_grant_event') THEN EXECUTE format('CREATE TRIGGER s3j_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSIF t='s3_gsc_grant_secret' THEN EXECUTE format('CREATE TRIGGER s3j_no_update BEFORE UPDATE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s3j_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END $$;
CREATE FUNCTION s3j_current_scope(w uuid,p uuid,c uuid,s uuid) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE v s2_scope_version%ROWTYPE;
BEGIN
 IF c IS NULL OR c IS DISTINCT FROM (SELECT current_config_id FROM s1_project WHERE (workspace_id,id)=(w,p)) THEN RETURN false;END IF;
 SELECT * INTO v FROM s2_scope_version WHERE (workspace_id,project_id,id)=(w,p,s);
 IF NOT FOUND THEN RETURN false;END IF;
 BEGIN PERFORM s2_require_current_fixture_scope(w,p,s,v.scope_sha256);EXCEPTION WHEN raise_exception THEN RETURN false;END;
 RETURN true;
END $$;
CREATE FUNCTION s3j_gate(w uuid,p uuid,actor text,c uuid,s uuid,property_hash text,descriptor_hash text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 PERFORM s2_lock_project(w,p,actor,true);
 IF current_setting('adops.gsc_oauth_fixture_enabled',true) IS DISTINCT FROM 'on'
 OR current_setting('adops.gsc_oauth_descriptor_sha256',true) IS DISTINCT FROM descriptor_hash
 OR current_setting('adops.gsc_oauth_property_sha256',true) IS DISTINCT FROM property_hash
 OR NOT s3j_current_scope(w,p,c,s) THEN RAISE EXCEPTION 'S3j fixture binding unavailable';END IF;
END $$;
CREATE FUNCTION s3j_attempt_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_OP='INSERT' THEN
  PERFORM s3j_gate(NEW.workspace_id,NEW.project_id,NEW.owner_principal,NEW.config_version_id,NEW.scope_version_id,NEW.property_sha256,NEW.descriptor_sha256);
  IF current_setting('adops.gsc_oauth_session_sha256',true) IS DISTINCT FROM NEW.session_binding_sha256
    OR NEW.status<>'PENDING' OR NEW.created_at>clock_timestamp()+interval '1 second' OR NEW.created_at<clock_timestamp()-interval '30 seconds'
    OR NEW.exchange_at IS NOT NULL OR NEW.finished_at IS NOT NULL
    OR (SELECT count(*) FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000
    OR (SELECT count(*) FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id) AND created_at>=clock_timestamp()-interval '1 hour')>=3
    THEN RAISE EXCEPTION 'S3j attempt rejected or rate limit';END IF;
  RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,OLD.owner_principal,false);
 IF (to_jsonb(NEW)-ARRAY['status','reason']) IS DISTINCT FROM (to_jsonb(OLD)-ARRAY['status','reason'])
 OR OLD.status NOT IN ('PENDING','EXCHANGING') THEN RAISE EXCEPTION 'S3j immutable attempt';END IF;
 IF NEW.status='EXPIRED' THEN
  IF OLD.expires_at>clock_timestamp() OR NEW.reason IS DISTINCT FROM 'EXPIRED' THEN RAISE EXCEPTION 'S3j attempt expiry not reached';END IF;
 ELSIF NEW.status='CANCELLED' AND NEW.reason='CANCELLED' AND current_setting('adops.gsc_oauth_disconnect',true)='on' THEN
  PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,current_setting('adops.gsc_oauth_actor',true),true);
 ELSIF current_setting('adops.gsc_oauth_session_sha256',true) IS DISTINCT FROM OLD.session_binding_sha256
    OR current_setting('adops.gsc_oauth_actor',true) IS DISTINCT FROM OLD.owner_principal THEN RAISE EXCEPTION 'S3j attempt session mismatch';
 END IF;
 IF NEW.status='EXCHANGING' THEN
  IF OLD.status<>'PENDING' OR OLD.expires_at<=clock_timestamp() OR NEW.reason IS NOT NULL THEN RAISE EXCEPTION 'S3j attempt consumption rejected';END IF;
  PERFORM s3j_gate(OLD.workspace_id,OLD.project_id,OLD.owner_principal,OLD.config_version_id,OLD.scope_version_id,OLD.property_sha256,OLD.descriptor_sha256);
  NEW.exchange_at:=clock_timestamp();RETURN NEW;
 ELSIF NEW.status='CONSUMED' THEN
  IF OLD.status<>'EXCHANGING' OR OLD.expires_at<=clock_timestamp() OR NEW.reason IS NOT NULL OR NOT EXISTS(
   SELECT 1 FROM s3_gsc_grant g JOIN s3_gsc_grant_secret x ON (g.workspace_id,g.project_id,g.id)=(x.workspace_id,x.project_id,x.grant_id)
    WHERE (g.workspace_id,g.project_id,g.attempt_id)=(OLD.workspace_id,OLD.project_id,OLD.id) AND g.status='ACTIVE')
   THEN RAISE EXCEPTION 'S3j consumed attempt requires active grant secret';END IF;
  PERFORM s3j_gate(OLD.workspace_id,OLD.project_id,OLD.owner_principal,OLD.config_version_id,OLD.scope_version_id,OLD.property_sha256,OLD.descriptor_sha256);
 ELSIF NEW.status IN ('FAILED','CANCELLED') THEN
  IF NEW.reason IS NULL OR NEW.reason NOT IN ('DENIED','INVALID_INPUT','INVALID_STATE','INVALID_TOKEN_RESPONSE','MISSING_REFRESH','SCOPE_DENIED','TOKEN_EXPIRED','CRYPTO_REJECTED','PROPERTY_DENIED','PROPERTY_MISMATCH','SOURCE_UNAVAILABLE','CONFIG_STALE','SCOPE_STALE','DESCRIPTOR_STALE','OWNER_REVOKED','SESSION_STALE','CANCELLED','INTERNAL_ERROR','EXPIRED') THEN RAISE EXCEPTION 'S3j bounded failure reason required';END IF;
 ELSIF NEW.status<>'EXPIRED' THEN RAISE EXCEPTION 'S3j invalid attempt transition';END IF;
 NEW.key_id:=NULL;NEW.nonce:=NULL;NEW.ciphertext:=NULL;NEW.secret_revision:=NULL;NEW.secret_version:=NULL;NEW.finished_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_grant_guard() RETURNS trigger LANGUAGE plpgsql AS $$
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
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,actor,NEW.status='REVOKED');
 IF (to_jsonb(NEW)-'status') IS DISTINCT FROM (to_jsonb(OLD)-'status') OR OLD.status NOT IN ('ACTIVE','BLOCKED_STALE','REAUTH_REQUIRED') OR NEW.status NOT IN ('REVOKED','EXPIRED','BLOCKED_STALE','REAUTH_REQUIRED') OR NEW.status=OLD.status THEN RAISE EXCEPTION 'S3j immutable grant transition';END IF;
 IF NEW.status='EXPIRED' AND OLD.expires_at>clock_timestamp() THEN RAISE EXCEPTION 'S3j grant expiry not reached';END IF;
 IF NEW.status='BLOCKED_STALE' AND EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=OLD.owner_principal AND role='OWNER')
   AND s3j_current_scope(OLD.workspace_id,OLD.project_id,OLD.config_version_id,OLD.scope_version_id)
   AND current_setting('adops.gsc_oauth_descriptor_sha256',true) IS NOT DISTINCT FROM OLD.descriptor_sha256 THEN RAISE EXCEPTION 'S3j grant still current';END IF;
 IF NEW.status='REAUTH_REQUIRED' THEN RAISE EXCEPTION 'S3j refresh unavailable in grant-only revision';END IF;
 NEW.status_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_secret_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE g s3_gsc_grant%ROWTYPE;DECLARE a s3_gsc_grant_attempt%ROWTYPE;
BEGIN
 IF TG_OP='DELETE' THEN
  SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(OLD.workspace_id,OLD.project_id,OLD.grant_id);
  IF NOT FOUND OR g.status='ACTIVE' THEN RAISE EXCEPTION 'S3j active grant secret cannot be removed independently';END IF;RETURN OLD;
 END IF;
 SELECT * INTO g FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.grant_id);
 IF NOT FOUND OR g.status<>'ACTIVE' THEN RAISE EXCEPTION 'S3j grant secret binding';END IF;
 PERFORM s3j_gate(g.workspace_id,g.project_id,g.owner_principal,g.config_version_id,g.scope_version_id,g.property_sha256,g.descriptor_sha256);
 SELECT * INTO a FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(g.workspace_id,g.project_id,g.attempt_id);
 IF NOT FOUND OR a.status<>'EXCHANGING' OR a.expires_at<=clock_timestamp() OR current_setting('adops.gsc_oauth_session_sha256',true) IS DISTINCT FROM a.session_binding_sha256 THEN RAISE EXCEPTION 'S3j secret attempt fence';END IF;
 NEW.updated_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_nonce_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.purpose='ATTEMPT_PKCE' THEN
  IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.entity_id) AND status='PENDING' AND key_id=NEW.key_id AND nonce=NEW.nonce) THEN RAISE EXCEPTION 'S3j nonce attempt binding';END IF;
 ELSE
  IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(NEW.workspace_id,NEW.project_id,NEW.entity_id) AND key_id=NEW.key_id AND nonce=NEW.nonce) THEN RAISE EXCEPTION 'S3j nonce grant binding';END IF;
 END IF;NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_nonce_register() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s3_gsc_grant_attempt' THEN
  INSERT INTO s3_gsc_grant_nonce(workspace_id,project_id,entity_id,purpose,key_id,nonce) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,'ATTEMPT_PKCE',NEW.key_id,NEW.nonce);
 ELSE
  INSERT INTO s3_gsc_grant_nonce(workspace_id,project_id,entity_id,purpose,key_id,nonce) VALUES(NEW.workspace_id,NEW.project_id,NEW.grant_id,'GRANT_REFRESH',NEW.key_id,NEW.nonce);
 END IF;RETURN NEW;
END $$;
CREATE FUNCTION s3j_event_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.attempt_id IS NOT NULL THEN
  IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.attempt_id) AND status=NEW.status AND reason IS NOT DISTINCT FROM NEW.reason) THEN RAISE EXCEPTION 'S3j event attempt binding';END IF;
 ELSE
  IF NEW.reason IS NOT NULL OR NOT EXISTS(SELECT 1 FROM s3_gsc_grant WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.grant_id) AND status=NEW.status) THEN RAISE EXCEPTION 'S3j event grant binding';END IF;
 END IF;NEW.recorded_at:=clock_timestamp();RETURN NEW;
END $$;
CREATE FUNCTION s3j_status_event() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF TG_TABLE_NAME='s3_gsc_grant_attempt' THEN
  INSERT INTO s3_gsc_grant_event(workspace_id,project_id,attempt_id,status,reason) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,NEW.status,NEW.reason);
 ELSE
  INSERT INTO s3_gsc_grant_event(workspace_id,project_id,grant_id,status) VALUES(NEW.workspace_id,NEW.project_id,NEW.id,NEW.status);
  IF NEW.status<>'ACTIVE' THEN DELETE FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(NEW.workspace_id,NEW.project_id,NEW.id);END IF;
 END IF;RETURN NEW;
END $$;
CREATE FUNCTION s3j_grant_commit() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NOT EXISTS(SELECT 1 FROM s3_gsc_grant_attempt WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.attempt_id) AND status='CONSUMED')
 OR NOT EXISTS(SELECT 1 FROM s3_gsc_grant_secret WHERE (workspace_id,project_id,grant_id)=(NEW.workspace_id,NEW.project_id,NEW.id))
 THEN RAISE EXCEPTION 'S3j activation must consume attempt and retain encrypted secret atomically';END IF;
 RETURN NULL;
END $$;
CREATE TRIGGER s3j_attempt_guard BEFORE INSERT OR UPDATE ON s3_gsc_grant_attempt FOR EACH ROW EXECUTE FUNCTION s3j_attempt_guard();
CREATE TRIGGER s3j_attempt_nonce AFTER INSERT ON s3_gsc_grant_attempt FOR EACH ROW EXECUTE FUNCTION s3j_nonce_register();
CREATE TRIGGER s3j_attempt_event AFTER INSERT OR UPDATE ON s3_gsc_grant_attempt FOR EACH ROW EXECUTE FUNCTION s3j_status_event();
CREATE TRIGGER s3j_grant_guard BEFORE INSERT OR UPDATE ON s3_gsc_grant FOR EACH ROW EXECUTE FUNCTION s3j_grant_guard();
CREATE TRIGGER s3j_grant_event AFTER INSERT OR UPDATE ON s3_gsc_grant FOR EACH ROW EXECUTE FUNCTION s3j_status_event();
CREATE TRIGGER s3j_secret_guard BEFORE INSERT OR DELETE ON s3_gsc_grant_secret FOR EACH ROW EXECUTE FUNCTION s3j_secret_guard();
CREATE TRIGGER s3j_secret_nonce AFTER INSERT ON s3_gsc_grant_secret FOR EACH ROW EXECUTE FUNCTION s3j_nonce_register();
CREATE TRIGGER s3j_nonce_guard BEFORE INSERT ON s3_gsc_grant_nonce FOR EACH ROW EXECUTE FUNCTION s3j_nonce_guard();
CREATE TRIGGER s3j_event_guard BEFORE INSERT ON s3_gsc_grant_event FOR EACH ROW EXECUTE FUNCTION s3j_event_guard();
CREATE CONSTRAINT TRIGGER s3j_grant_commit AFTER INSERT ON s3_gsc_grant DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s3j_grant_commit();
