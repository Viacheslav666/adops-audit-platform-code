-- S2a setup only: owner challenges, SYNTHETIC proof and immutable pending scopes.
-- No live proof/dispatch or external acquisition. V001–V005 are not changed.
CREATE FUNCTION s2_public_name_shape(h text) RETURNS boolean IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT octet_length(h)<=239 AND octet_length('_adops-verify.'||h)<=253 AND h ~ '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?(\.[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?)+$'
 AND h ~ '\.[a-z][a-z0-9-]+$' AND h !~ '(^|\.)0x[0-9a-f]+(\.|$)'
 AND h !~ '\.(home\.arpa|localhost|local|internal|lan|test|invalid|example|onion|arpa|home|corp|localdomain|intranet|private)$';
$$;

CREATE TABLE s2_domain_claim (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 id uuid NOT NULL,
 host varchar(253) NOT NULL CHECK(s2_public_name_shape(host)),
 method varchar(12) NOT NULL DEFAULT 'DNS_TXT' CHECK(method='DNS_TXT'),
 challenge_hash varchar(64) NOT NULL CHECK(challenge_hash ~ '^[0-9a-f]{64}$'),
 challenge_value varchar(64) NOT NULL CHECK(challenge_value ~ '^[A-Za-z0-9_-]{43}$'),
 created_by text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 expires_at timestamptz NOT NULL,
 PRIMARY KEY(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK(challenge_hash=encode(sha256(convert_to(challenge_value,'UTF8')),'hex')),
 CHECK(expires_at=created_at+interval '24 hours')
);
CREATE INDEX s2_claim_project_host ON s2_domain_claim(workspace_id,project_id,host,created_at,id);
CREATE TABLE s2_domain_proof (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 claim_id uuid NOT NULL,
 id uuid NOT NULL,
 source varchar(20) NOT NULL DEFAULT 'FIXTURE_ONLY' CHECK(source='FIXTURE_ONLY'),
 observed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 valid_until timestamptz NOT NULL,
 evidence_sha256 varchar(64) NOT NULL CHECK(evidence_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,claim_id,id),
 FOREIGN KEY(workspace_id,project_id,claim_id) REFERENCES s2_domain_claim(workspace_id,project_id,id),
 CHECK(isfinite(observed_at) AND isfinite(valid_until) AND observed_at<valid_until)
);
CREATE INDEX s2_proof_latest ON s2_domain_proof(workspace_id,project_id,claim_id,observed_at DESC,id);
CREATE TABLE s2_domain_revocation (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 claim_id uuid NOT NULL,
 revoked_by text NOT NULL,
 revoked_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,claim_id),
 FOREIGN KEY(workspace_id,project_id,claim_id) REFERENCES s2_domain_claim(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,revoked_by) REFERENCES s1_member(workspace_id,principal)
);

-- A single canonical JSONB array freezes targets atomically. Digest includes exact
-- order/URLs, UUIDs incl nullable synthetic proof, workspace/project and all
-- fixed policy revisions/limits. Version number is a separate immutable ordinal.
CREATE FUNCTION s2_scope_digest(w uuid,p uuid,t jsonb) RETURNS text IMMUTABLE STRICT LANGUAGE sql AS $$
 SELECT encode(sha256(convert_to(jsonb_build_object(
   'workspaceId',w::text,'projectId',p::text,'targets',t,
   'canonicalPolicyRevision','scope-url-v1','quotaPolicyRevision','s2a-fixed-v1',
   'maxRequests',10,'maxDnsQueries',10,'maxBodyBytes',1048576,'maxHeaderBytes',32768,
   'maxRedirects',3,'maxConcurrency',1,'totalTimeoutMs',30000)::text,'UTF8')),'hex');
$$;
CREATE TABLE s2_scope_version (
 workspace_id uuid NOT NULL,
 project_id uuid NOT NULL,
 id uuid NOT NULL,
 version int NOT NULL CHECK(version BETWEEN 1 AND 1000),
 created_by text NOT NULL,
 created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 canonical_policy_revision varchar(32) NOT NULL DEFAULT 'scope-url-v1' CHECK(canonical_policy_revision='scope-url-v1'),
 quota_policy_revision varchar(32) NOT NULL DEFAULT 's2a-fixed-v1' CHECK(quota_policy_revision='s2a-fixed-v1'),
 max_requests int NOT NULL DEFAULT 10 CHECK(max_requests=10),
 max_dns_queries int NOT NULL DEFAULT 10 CHECK(max_dns_queries=10),
 max_body_bytes int NOT NULL DEFAULT 1048576 CHECK(max_body_bytes=1048576),
 max_header_bytes int NOT NULL DEFAULT 32768 CHECK(max_header_bytes=32768),
 max_redirects int NOT NULL DEFAULT 3 CHECK(max_redirects=3),
 max_concurrency int NOT NULL DEFAULT 1 CHECK(max_concurrency=1),
 total_timeout_ms int NOT NULL DEFAULT 30000 CHECK(total_timeout_ms=30000),
 targets jsonb NOT NULL CHECK(jsonb_typeof(targets)='array' AND jsonb_array_length(targets) BETWEEN 1 AND 100),
 scope_sha256 varchar(64) NOT NULL CHECK(scope_sha256 ~ '^[0-9a-f]{64}$'),
 PRIMARY KEY(workspace_id,project_id,id),
 UNIQUE(workspace_id,project_id,version),
 FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id),
 FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK(scope_sha256=s2_scope_digest(workspace_id,project_id,targets))
);

CREATE FUNCTION s2_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'S2a setup snapshots are immutable';
END;
$$;
DO $$
DECLARE t text;
BEGIN
 FOREACH t IN ARRAY ARRAY['s2_domain_claim','s2_domain_proof','s2_domain_revocation','s2_scope_version'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);
  EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2_setup_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  EXECUTE format('CREATE TRIGGER s2_setup_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
 END LOOP;
END;
$$;

-- All setup mutations lock the project first, then any claims. This protects
-- caps, version allocation and revoke/proof/scope races, including direct SQL.
CREATE FUNCTION s2_lock_project(w uuid,p uuid,actor text,require_owner boolean) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
 IF w IS DISTINCT FROM nullif(current_setting('adops.workspace_id', true), '')::uuid THEN
   RAISE EXCEPTION 'S2a scoped workspace required';
 END IF;
 PERFORM 1 FROM s1_project WHERE workspace_id=w AND id=p FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2a project not found'; END IF;
 IF require_owner AND NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=w AND principal=actor AND role='OWNER') THEN
   RAISE EXCEPTION 'S2a mutation requires workspace OWNER';
 END IF;
END;
$$;
CREATE FUNCTION s2_claim_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 IF (SELECT count(*) FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id)>=100 THEN
   RAISE EXCEPTION 'S2a project claim limit';
 END IF;
 NEW.created_at=clock_timestamp();
 NEW.expires_at=NEW.created_at+interval '24 hours';
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_claim_guard BEFORE INSERT ON s2_domain_claim FOR EACH ROW EXECUTE FUNCTION s2_claim_insert_guard();

CREATE FUNCTION s2_proof_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_domain_claim%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND id=NEW.claim_id FOR UPDATE;
 IF NOT FOUND OR c.expires_at<=clock_timestamp() OR EXISTS(SELECT 1 FROM s2_domain_revocation
    WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id) THEN
   RAISE EXCEPTION 'S2a proof requires active scoped claim';
 END IF;
 IF (SELECT count(*) FROM s2_domain_proof WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=NEW.claim_id)>=100 THEN
   RAISE EXCEPTION 'S2a fixture proof limit';
 END IF;
 -- Source is immutable FIXTURE_ONLY by CHECK; no live proof accepted.
 NEW.observed_at=clock_timestamp();
 IF NEW.valid_until IS NULL OR NEW.valid_until<=NEW.observed_at OR NEW.valid_until>c.expires_at THEN
   RAISE EXCEPTION 'S2a fixture proof validity outside claim lifetime';
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_proof_guard BEFORE INSERT ON s2_domain_proof FOR EACH ROW EXECUTE FUNCTION s2_proof_insert_guard();

CREATE FUNCTION s2_revocation_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.revoked_by,true);
 PERFORM 1 FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND id=NEW.claim_id FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2a revocation claim not found'; END IF;
 NEW.revoked_at=clock_timestamp();
 RETURN NEW;
END;
$$;
CREATE TRIGGER s2_revocation_guard BEFORE INSERT ON s2_domain_revocation FOR EACH ROW EXECUTE FUNCTION s2_revocation_insert_guard();

CREATE FUNCTION s2_scope_insert_guard() RETURNS trigger LANGUAGE plpgsql AS $scope$
DECLARE target jsonb;
DECLARE u text;
DECLARE h text;
DECLARE path text;
DECLARE previous_url text;
DECLARE host_claims jsonb := '{}'::jsonb;
DECLARE claim_uuid uuid;
DECLARE proof_uuid uuid;
DECLARE expected_proof uuid;
DECLARE c s2_domain_claim%ROWTYPE;
DECLARE next_version integer;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);
 SELECT coalesce(max(version),0)+1 INTO next_version FROM s2_scope_version WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id;
 IF NEW.version<>next_version OR next_version>1000 THEN RAISE EXCEPTION 'S2a next scope version invalid'; END IF;
 IF jsonb_typeof(NEW.targets)<>'array' OR jsonb_array_length(NEW.targets) NOT BETWEEN 1 AND 100 THEN
   RAISE EXCEPTION 'S2a scope targets invalid';
 END IF;
 IF NEW.scope_sha256 IS DISTINCT FROM s2_scope_digest(NEW.workspace_id,NEW.project_id,NEW.targets) THEN
   RAISE EXCEPTION 'S2a scope digest mismatch';
 END IF;
 NEW.created_at=clock_timestamp();
 FOR target IN SELECT value FROM jsonb_array_elements(NEW.targets) LOOP
   IF jsonb_typeof(target)<>'object' THEN RAISE EXCEPTION 'S2a target object required'; END IF;
   IF (SELECT count(*) FROM jsonb_object_keys(target))<>3 OR NOT (target ?& ARRAY['url','claimId','proofId'])
     OR jsonb_typeof(target->'url')<>'string' OR jsonb_typeof(target->'claimId')<>'string'
     OR jsonb_typeof(target->'proofId') NOT IN ('string','null') THEN
     RAISE EXCEPTION 'S2a target fields invalid';
   END IF;
   u=target->>'url';
   -- Defensive match of scope-url-v1 subset; actual canonical validation also
   -- occurs in shared pure Java ScopeValidator on every service mutation.
   IF length(u)>4096 OR u !~ $r$^https?://[a-z0-9.-]+/[A-Za-z0-9_~.!$&'()*+,=:@/-]*$$r$ THEN
     RAISE EXCEPTION 'S2a canonical query-free URL required';
   END IF;
   h=substring(u FROM '^https?://([^/]+)/');
   path=substring(u FROM '^https?://[^/]+(/.*)$');
   IF NOT s2_public_name_shape(h) OR length(path)>2048 OR position('//' in path)>0 OR path ~ '(^|/)\.{1,2}(/|$)' THEN
     RAISE EXCEPTION 'S2a canonical host/path invalid';
   END IF;
   IF previous_url IS NOT NULL AND u COLLATE "C"<=previous_url COLLATE "C" THEN
     RAISE EXCEPTION 'S2a targets must be sorted, unique canonical URLs';
   END IF;
   previous_url=u;
   claim_uuid=(target->>'claimId')::uuid;
   proof_uuid=(target->>'proofId')::uuid;
   IF claim_uuid::text<>(target->>'claimId') OR (proof_uuid IS NOT NULL AND proof_uuid::text<>(target->>'proofId')) THEN
     RAISE EXCEPTION 'S2a canonical UUID required';
   END IF;
   IF host_claims ? h AND host_claims->>h<>claim_uuid::text THEN
     RAISE EXCEPTION 'S2a ambiguous claims for same host';
   END IF;
   host_claims=host_claims||jsonb_build_object(h,claim_uuid::text);
   SELECT * INTO c FROM s2_domain_claim WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND id=claim_uuid FOR UPDATE;
   IF NOT FOUND OR c.host<>h OR c.expires_at<=clock_timestamp()
      OR EXISTS(SELECT 1 FROM s2_domain_revocation WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id AND claim_id=claim_uuid) THEN
     RAISE EXCEPTION 'S2a target requires active same-host scoped claim';
   END IF;
   SELECT id INTO expected_proof FROM s2_domain_proof WHERE workspace_id=NEW.workspace_id AND project_id=NEW.project_id
      AND claim_id=claim_uuid AND source='FIXTURE_ONLY' AND observed_at<=NEW.created_at AND valid_until>clock_timestamp()
      ORDER BY observed_at DESC,id DESC LIMIT 1;
   IF proof_uuid IS DISTINCT FROM expected_proof THEN RAISE EXCEPTION 'S2a target proof must be current synthetic or null'; END IF;
 END LOOP;
 RETURN NEW;
END;
$scope$;
CREATE TRIGGER s2_scope_guard BEFORE INSERT ON s2_scope_version FOR EACH ROW EXECUTE FUNCTION s2_scope_insert_guard();
