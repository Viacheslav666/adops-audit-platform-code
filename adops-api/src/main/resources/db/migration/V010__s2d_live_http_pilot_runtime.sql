-- Separate LIVE_HTTP_ONLY graph; S1 plan/fixture queues and V004/V007 evidence are unchanged.
CREATE TABLE s2_live_run (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,id uuid NOT NULL,consent_id uuid NOT NULL,consent_sha256 varchar(64) NOT NULL,
 preview_id uuid NOT NULL,preview_sha256 varchar(64) NOT NULL,scope_sha256 varchar(64) NOT NULL,created_by text NOT NULL,
 idem_key varchar(128) NOT NULL CHECK(idem_key ~ '^[A-Za-z0-9._:-]{16,128}$'),body_sha256 varchar(64) NOT NULL,
 mode varchar(20) NOT NULL DEFAULT 'LIVE_HTTP_ONLY' CHECK(mode='LIVE_HTTP_ONLY'),status varchar(24) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','COMPLETED_PARTIAL','CANCELLED')),
 selected int NOT NULL CHECK(selected BETWEEN 1 AND 184),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),started_at timestamptz,finished_at timestamptz,
 PRIMARY KEY(workspace_id,id), UNIQUE(workspace_id,project_id,id),UNIQUE(workspace_id,project_id,consent_id),UNIQUE(workspace_id,project_id,idem_key),
 FOREIGN KEY(workspace_id,project_id,consent_id) REFERENCES s2_live_consent(workspace_id,project_id,id),FOREIGN KEY(workspace_id,project_id,preview_id) REFERENCES s2_live_preview(workspace_id,project_id,id),FOREIGN KEY(workspace_id,created_by) REFERENCES s1_member(workspace_id,principal),
 CHECK((status='QUEUED' AND started_at IS NULL AND finished_at IS NULL) OR (status='RUNNING' AND started_at IS NOT NULL AND finished_at IS NULL) OR (status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') AND finished_at IS NOT NULL))
);
CREATE INDEX s2d_run_queue ON s2_live_run(workspace_id,status,created_at,id);
CREATE TABLE s2_live_job (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,id uuid NOT NULL,rule_id varchar(64) NOT NULL,ordinal int NOT NULL CHECK(ordinal BETWEEN 1 AND 184),
 target_url varchar(4096),evaluator_revision varchar(64) NOT NULL,status varchar(12) NOT NULL CHECK(status IN ('QUEUED','RUNNING','COMPLETED','SKIPPED','ERROR','CANCELLED')),
 attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),lease_until timestamptz,verdict varchar(12),reason varchar(64),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,rule_id),UNIQUE(workspace_id,run_id,ordinal),
 FOREIGN KEY(workspace_id,project_id,run_id) REFERENCES s2_live_run(workspace_id,project_id,id),
 CHECK((status IN ('QUEUED','RUNNING') AND verdict IS NULL AND reason IS NULL) OR (status IN ('COMPLETED','SKIPPED','ERROR','CANCELLED') AND verdict IN ('PASS','FAIL','PARTIAL','NO_DATA') AND reason IS NOT NULL)),
 CHECK((status='RUNNING')=(lease_until IS NOT NULL)),CHECK((status='QUEUED' AND attempt=0) OR status<>'QUEUED')
);
CREATE TABLE s2_live_job_attempt (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),
 event varchar(12) NOT NULL CHECK(event IN ('CLAIMED','COMPLETED','ERROR','CANCELLED')),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,job_id,attempt,event),FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id)
);
CREATE TABLE s2_live_intent (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),id uuid NOT NULL,consent_id uuid NOT NULL,
 phase varchar(4) NOT NULL CHECK(phase IN ('DNS','DIAL')),target_url varchar(4096) NOT NULL,operation_key varchar(128) NOT NULL CHECK(operation_key ~ '^[A-Za-z0-9._:-]{16,128}$'),dns_intent_id uuid,
 payload_sha256 varchar(64) NOT NULL,reserved_dns_questions int NOT NULL,reserved_http_requests int NOT NULL,reserved_body_bytes int NOT NULL,issued_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,id),UNIQUE(workspace_id,run_id,operation_key),UNIQUE(workspace_id,run_id,phase),UNIQUE(workspace_id,run_id,dns_intent_id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),FOREIGN KEY(workspace_id,project_id,consent_id) REFERENCES s2_live_consent(workspace_id,project_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,dns_intent_id) REFERENCES s2_live_intent(workspace_id,project_id,run_id,id),
 CHECK((phase='DNS' AND dns_intent_id IS NULL AND reserved_dns_questions=2 AND reserved_http_requests=0 AND reserved_body_bytes=0) OR (phase='DIAL' AND dns_intent_id IS NOT NULL AND reserved_dns_questions=0 AND reserved_http_requests=1 AND reserved_body_bytes BETWEEN 0 AND 1048576))
);
CREATE TABLE s2_live_intent_completion (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,intent_id uuid NOT NULL,
 outcome varchar(12) NOT NULL CHECK(outcome IN ('COMPLETE','UNAVAILABLE','UNKNOWN')),actual_dns_questions int CHECK(actual_dns_questions BETWEEN 0 AND 2),actual_body_bytes int CHECK(actual_body_bytes BETWEEN 0 AND 1048576),receipt_sha256 varchar(64) CHECK(receipt_sha256 ~ '^[0-9a-f]{64}$'),completed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,intent_id),FOREIGN KEY(workspace_id,project_id,run_id,intent_id) REFERENCES s2_live_intent(workspace_id,project_id,run_id,id),CHECK((outcome='COMPLETE' AND receipt_sha256 IS NOT NULL AND actual_dns_questions IS NOT NULL AND actual_body_bytes IS NOT NULL) OR (outcome<>'COMPLETE' AND actual_dns_questions IS NULL AND actual_body_bytes IS NULL AND receipt_sha256 IS NULL))
);
CREATE TABLE s2_live_artifact (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,sha256 varchar(64) NOT NULL CHECK(sha256 ~ '^[0-9a-f]{64}$'),artifact_bytes bytea NOT NULL,byte_count int NOT NULL CHECK(byte_count BETWEEN 1 AND 1048576),content_type varchar(32) NOT NULL CHECK(content_type='application/json'),created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,project_id,sha256),FOREIGN KEY(workspace_id,project_id) REFERENCES s1_project(workspace_id,id),CHECK(byte_count=octet_length(artifact_bytes)),CHECK(sha256=encode(sha256(artifact_bytes),'hex'))
);
CREATE TABLE s2_live_evidence (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt=1),id uuid NOT NULL,intent_id uuid NOT NULL,
 rule_id varchar(64) NOT NULL CHECK(rule_id='M-08'),source varchar(10) NOT NULL CHECK(source='HTTP'),target_url varchar(4096) NOT NULL,scope_sha256 varchar(64) NOT NULL,args_sha256 varchar(64) NOT NULL,
 observed_at timestamptz NOT NULL,recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),normalizer_revision varchar(32) NOT NULL CHECK(normalizer_revision='http-live-m08-v1'),
 http_status int NOT NULL CHECK(http_status BETWEEN 100 AND 599),complete_body boolean NOT NULL,tls_verified boolean NOT NULL,body_bytes int NOT NULL CHECK(body_bytes BETWEEN 0 AND 1048576),raw_response_sha256 varchar(64) NOT NULL CHECK(raw_response_sha256 ~ '^[0-9a-f]{64}$'),artifact_sha256 varchar(64) NOT NULL,
 PRIMARY KEY(workspace_id,id),UNIQUE(workspace_id,project_id,run_id,job_id,attempt,id),UNIQUE(workspace_id,intent_id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),FOREIGN KEY(workspace_id,project_id,run_id,intent_id) REFERENCES s2_live_intent(workspace_id,project_id,run_id,id),FOREIGN KEY(workspace_id,project_id,artifact_sha256) REFERENCES s2_live_artifact(workspace_id,project_id,sha256)
);
CREATE TABLE s2_live_result (
 workspace_id uuid NOT NULL,project_id uuid NOT NULL,run_id uuid NOT NULL,job_id uuid NOT NULL,attempt bigint NOT NULL CHECK(attempt BETWEEN 0 AND 1),
 status varchar(12) NOT NULL CHECK(status IN ('COMPLETED','SKIPPED','ERROR','CANCELLED')),verdict varchar(12) NOT NULL CHECK(verdict IN ('PASS','FAIL','PARTIAL','NO_DATA')),complete boolean NOT NULL,reason varchar(64) NOT NULL CHECK(reason ~ '^[A-Z0-9_]{1,64}$'),evidence_id uuid,created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
 PRIMARY KEY(workspace_id,job_id),FOREIGN KEY(workspace_id,project_id,run_id,job_id) REFERENCES s2_live_job(workspace_id,project_id,run_id,id),
 FOREIGN KEY(workspace_id,project_id,run_id,job_id,attempt,evidence_id) REFERENCES s2_live_evidence(workspace_id,project_id,run_id,job_id,attempt,id),CHECK(verdict NOT IN ('PASS','FAIL','PARTIAL') OR evidence_id IS NOT NULL),CHECK(verdict<>'PASS' OR complete),CHECK(verdict<>'NO_DATA' OR NOT complete)
);
DO $$ DECLARE t text; BEGIN
 FOREACH t IN ARRAY ARRAY['s2_live_run','s2_live_job','s2_live_job_attempt','s2_live_intent','s2_live_intent_completion','s2_live_artifact','s2_live_evidence','s2_live_result'] LOOP
  EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY',t);EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY',t);
  EXECUTE format('CREATE POLICY tenant_scope ON %I USING (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid) WITH CHECK (workspace_id = nullif(current_setting(''adops.workspace_id'', true), '''')::uuid)',t);
  EXECUTE format('CREATE TRIGGER s2d_no_truncate BEFORE TRUNCATE ON %I FOR EACH STATEMENT EXECUTE FUNCTION s2_immutable()',t);
  IF t IN ('s2_live_run','s2_live_job') THEN EXECUTE format('CREATE TRIGGER s2d_no_delete BEFORE DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);
  ELSE EXECUTE format('CREATE TRIGGER s2d_immutable BEFORE UPDATE OR DELETE ON %I FOR EACH ROW EXECUTE FUNCTION s2_immutable()',t);END IF;
 END LOOP;
END; $$;
CREATE FUNCTION s2d_live_gate() RETURNS void LANGUAGE plpgsql AS $$ BEGIN IF current_setting('adops.live_http_enabled',true) IS DISTINCT FROM 'on' THEN RAISE EXCEPTION 'S2d live HTTP gate required'; END IF; END; $$;
CREATE FUNCTION s2d_run_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE c s2_live_consent%ROWTYPE;DECLARE v s2_live_preview%ROWTYPE;
BEGIN
 IF TG_OP='INSERT' THEN
   PERFORM s2d_live_gate();PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NEW.created_by,true);c:=s2d_current_consent(NEW.workspace_id,NEW.project_id,NEW.consent_id);
   IF c.approved_by<>NEW.created_by OR c.consent_sha256<>NEW.consent_sha256 OR NEW.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d run consent mismatch'; END IF;
   v:=s2d_preview_current(NEW.workspace_id,NEW.project_id,c.preview_id);
   NEW.preview_id=v.id;NEW.preview_sha256=v.preview_sha256;NEW.scope_sha256=v.scope_sha256;NEW.selected=jsonb_array_length(v.rule_policy);
   NEW.body_sha256=encode(sha256(convert_to(NEW.consent_id::text||':'||NEW.consent_sha256,'UTF8')),'hex');NEW.created_at=clock_timestamp();NEW.started_at=NULL;NEW.finished_at=NULL;RETURN NEW;
 END IF;
 PERFORM s2_lock_project(OLD.workspace_id,OLD.project_id,NULL,false);
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.id,NEW.consent_id,NEW.consent_sha256,NEW.preview_id,NEW.preview_sha256,NEW.scope_sha256,NEW.created_by,NEW.idem_key,NEW.body_sha256,NEW.mode,NEW.selected,NEW.created_at) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.id,OLD.consent_id,OLD.consent_sha256,OLD.preview_id,OLD.preview_sha256,OLD.scope_sha256,OLD.created_by,OLD.idem_key,OLD.body_sha256,OLD.mode,OLD.selected,OLD.created_at) THEN RAISE EXCEPTION 'S2d immutable run binding'; END IF;
 IF OLD.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal run immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' THEN PERFORM s2d_live_gate();PERFORM s2d_current_consent(OLD.workspace_id,OLD.project_id,OLD.consent_id);NEW.started_at=clock_timestamp();NEW.finished_at=NULL;
 ELSIF NEW.status IN ('COMPLETED','COMPLETED_PARTIAL','CANCELLED') THEN
   IF EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND status IN ('QUEUED','RUNNING')) THEN RAISE EXCEPTION 'S2d run still has active jobs'; END IF;
   IF NEW.status='CANCELLED' AND NOT EXISTS(SELECT 1 FROM s1_member WHERE workspace_id=OLD.workspace_id AND principal=current_setting('adops.live_actor',true) AND role='OWNER') THEN RAISE EXCEPTION 'S2d cancellation requires OWNER'; END IF;
   IF NEW.status='COMPLETED' AND EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=OLD.workspace_id AND run_id=OLD.id AND (status<>'COMPLETED' OR verdict NOT IN ('PASS','FAIL') OR NOT EXISTS(SELECT 1 FROM s2_live_result r WHERE r.workspace_id=s2_live_job.workspace_id AND r.job_id=s2_live_job.id AND r.complete))) THEN RAISE EXCEPTION 'S2d complete run has partial jobs'; END IF;
   NEW.started_at=OLD.started_at;NEW.finished_at=clock_timestamp();
 ELSE RAISE EXCEPTION 'S2d invalid run transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s2d_live_run_guard BEFORE INSERT OR UPDATE ON s2_live_run FOR EACH ROW EXECUTE FUNCTION s2d_run_guard();
CREATE FUNCTION s2d_claim(w uuid,p uuid,r uuid,j uuid,a bigint) RETURNS s2_live_job LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE jj s2_live_job%ROWTYPE;
BEGIN
 PERFORM s2d_live_gate();PERFORM s2_lock_project(w,p,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(w,p,r) FOR UPDATE;
 IF NOT FOUND OR rr.status<>'RUNNING' OR rr.started_at IS NULL OR rr.started_at+interval '120 seconds'<=clock_timestamp() THEN RAISE EXCEPTION 'S2d run inactive/deadline'; END IF;
 SELECT * INTO jj FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(w,p,r,j) FOR UPDATE;
 IF NOT FOUND OR jj.status<>'RUNNING' OR jj.attempt<>a OR jj.lease_until IS NULL OR jj.lease_until<=clock_timestamp() OR NOT EXISTS(SELECT 1 FROM s2_live_job_attempt WHERE workspace_id=w AND job_id=j AND attempt=a AND event='CLAIMED') THEN RAISE EXCEPTION 'S2d stale live attempt'; END IF;
 PERFORM s2d_current_consent(w,p,rr.consent_id);RETURN jj;
END; $$;
CREATE FUNCTION s2d_job_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE rr s2_live_run%ROWTYPE;DECLARE policy jsonb;DECLARE ord int;DECLARE res s2_live_result%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE (workspace_id,project_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id) FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d run missing'; END IF;
 IF TG_OP='INSERT' THEN
   IF rr.status<>'QUEUED' THEN RAISE EXCEPTION 'S2d frozen job set'; END IF;
   SELECT t.value,t.ordinality::int INTO policy,ord FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(rr.workspace_id,rr.project_id,rr.preview_id) AND t.value->>'ruleId'=NEW.rule_id;
   IF NOT FOUND OR NEW.ordinal<>ord THEN RAISE EXCEPTION 'S2d job rule not in preview'; END IF;
   NEW.target_url=policy->'targetUrls'->>0;NEW.evaluator_revision=policy->>'evaluatorRevision';NEW.attempt=0;NEW.lease_until=NULL;
   IF NEW.rule_id='M-08' THEN NEW.status='QUEUED';NEW.verdict=NULL;NEW.reason=NULL; ELSE NEW.status='SKIPPED';NEW.verdict='NO_DATA';NEW.reason='LIVE_RULE_UNSUPPORTED'; END IF;RETURN NEW;
 END IF;
 IF ROW(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,NEW.rule_id,NEW.ordinal,NEW.target_url,NEW.evaluator_revision) IS DISTINCT FROM ROW(OLD.workspace_id,OLD.project_id,OLD.run_id,OLD.id,OLD.rule_id,OLD.ordinal,OLD.target_url,OLD.evaluator_revision) THEN RAISE EXCEPTION 'S2d immutable job binding'; END IF;
 IF OLD.status IN ('SKIPPED','COMPLETED','ERROR','CANCELLED') THEN RAISE EXCEPTION 'S2d terminal job immutable'; END IF;
 IF NEW.status='RUNNING' AND OLD.status='QUEUED' AND rr.status='RUNNING' THEN
   PERFORM s2d_live_gate();PERFORM s2d_current_consent(rr.workspace_id,rr.project_id,rr.consent_id);NEW.attempt=1;NEW.lease_until=least(rr.started_at+interval '120 seconds',clock_timestamp()+interval '60 seconds');NEW.verdict=NULL;NEW.reason=NULL;
 ELSIF NEW.status IN ('COMPLETED','ERROR','CANCELLED') THEN
   SELECT * INTO res FROM s2_live_result WHERE workspace_id=OLD.workspace_id AND job_id=OLD.id;
   IF NOT FOUND OR ROW(res.attempt,res.status,res.verdict,res.reason) IS DISTINCT FROM ROW(OLD.attempt,NEW.status,NEW.verdict,NEW.reason) THEN RAISE EXCEPTION 'S2d matching terminal result required'; END IF;
   NEW.attempt=OLD.attempt;NEW.lease_until=NULL;
 ELSE RAISE EXCEPTION 'S2d invalid job transition'; END IF;RETURN NEW;
END; $$;
CREATE TRIGGER s2d_live_job_guard BEFORE INSERT OR UPDATE ON s2_live_job FOR EACH ROW EXECUTE FUNCTION s2d_job_guard();
CREATE FUNCTION s2d_seed_jobs() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 INSERT INTO s2_live_job(workspace_id,project_id,run_id,id,rule_id,ordinal,evaluator_revision,status,attempt)
 SELECT NEW.workspace_id,NEW.project_id,NEW.id,gen_random_uuid(),t.value->>'ruleId',t.ordinality,'UNIMPLEMENTED','QUEUED',0 FROM s2_live_preview v CROSS JOIN LATERAL jsonb_array_elements(v.rule_policy) WITH ORDINALITY t(value,ordinality) WHERE (v.workspace_id,v.project_id,v.id)=(NEW.workspace_id,NEW.project_id,NEW.preview_id);
 RETURN NULL;END; $$;
CREATE FUNCTION s2d_job_event() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF TG_OP='INSERT' AND NEW.status='SKIPPED' THEN INSERT INTO s2_live_result(workspace_id,project_id,run_id,job_id,attempt,status,verdict,complete,reason) VALUES(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,0,'SKIPPED','NO_DATA',false,'LIVE_RULE_UNSUPPORTED');
 ELSIF TG_OP='UPDATE' AND NEW.attempt=1 THEN INSERT INTO s2_live_job_attempt(workspace_id,project_id,run_id,job_id,attempt,event) VALUES(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.id,1,CASE WHEN NEW.status='RUNNING' THEN 'CLAIMED' ELSE NEW.status END); END IF;
 RETURN NULL;END; $$;
CREATE TRIGGER s2d_run_seed AFTER INSERT ON s2_live_run FOR EACH ROW EXECUTE FUNCTION s2d_seed_jobs();
CREATE TRIGGER s2d_job_attempt_event AFTER INSERT OR UPDATE ON s2_live_job FOR EACH ROW EXECUTE FUNCTION s2d_job_event();
CREATE FUNCTION s2d_intent_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE dns s2_live_intent%ROWTYPE;
BEGIN
 j:=s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id;
 IF j.rule_id<>'M-08' OR j.target_url IS DISTINCT FROM NEW.target_url OR rr.consent_id<>NEW.consent_id THEN RAISE EXCEPTION 'S2d intent scope mismatch'; END IF;
 IF NEW.phase='DIAL' THEN
   SELECT * INTO dns FROM s2_live_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.dns_intent_id);
   IF NOT FOUND OR dns.phase<>'DNS' OR (dns.job_id,dns.attempt,dns.target_url) IS DISTINCT FROM (NEW.job_id,NEW.attempt,NEW.target_url) OR NOT EXISTS(SELECT 1 FROM s2_live_intent_completion c WHERE c.workspace_id=NEW.workspace_id AND c.intent_id=dns.id AND c.outcome='COMPLETE' AND c.actual_dns_questions=2) THEN RAISE EXCEPTION 'S2d completed DNS required'; END IF;
 END IF;
 NEW.payload_sha256=encode(sha256(convert_to(jsonb_build_object('runId',NEW.run_id,'jobId',NEW.job_id,'attempt',NEW.attempt,'consentId',NEW.consent_id,'phase',NEW.phase,'url',NEW.target_url,'operationKey',NEW.operation_key,'dnsIntentId',NEW.dns_intent_id,'body',NEW.reserved_body_bytes)::text,'UTF8')),'hex');NEW.issued_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2d_live_intent_guard BEFORE INSERT ON s2_live_intent FOR EACH ROW EXECUTE FUNCTION s2d_intent_guard();
CREATE FUNCTION s2d_completion_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE i s2_live_intent%ROWTYPE;
BEGIN
 SELECT * INTO i FROM s2_live_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.intent_id);
 IF NOT FOUND THEN RAISE EXCEPTION 'S2d intent missing'; END IF;
 PERFORM s2d_claim(i.workspace_id,i.project_id,i.run_id,i.job_id,i.attempt);
 IF NEW.actual_dns_questions>i.reserved_dns_questions OR NEW.actual_body_bytes>i.reserved_body_bytes OR (i.phase='DNS' AND NEW.outcome='COMPLETE' AND NEW.actual_dns_questions<>2) THEN RAISE EXCEPTION 'S2d completion exceeds reservation'; END IF;
 NEW.completed_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2d_live_completion_guard BEFORE INSERT ON s2_live_intent_completion FOR EACH ROW EXECUTE FUNCTION s2d_completion_guard();
CREATE FUNCTION s2d_live_artifact_guard() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 PERFORM s2d_live_gate();PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 IF (SELECT count(*) FROM s2_live_artifact WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id))>=1000 OR coalesce((SELECT sum(byte_count) FROM s2_live_artifact WHERE (workspace_id,project_id)=(NEW.workspace_id,NEW.project_id)),0)+NEW.byte_count>16777216 THEN RAISE EXCEPTION 'S2d live artifact quota'; END IF;NEW.created_at=clock_timestamp();RETURN NEW;END; $$;
CREATE TRIGGER s2d_live_artifact_insert BEFORE INSERT ON s2_live_artifact FOR EACH ROW EXECUTE FUNCTION s2d_live_artifact_guard();
CREATE FUNCTION s2d_live_artifact_bytes(status int,complete boolean,tls boolean,bytes int,response_hash text) RETURNS bytea IMMUTABLE STRICT LANGUAGE sql AS $$ SELECT convert_to(jsonb_build_object('revision','http-live-m08-v1','httpStatus',status,'completeBody',complete,'tlsVerified',tls,'bodyBytes',bytes,'responseBodySha256',response_hash)::text,'UTF8'); $$;
CREATE FUNCTION s2d_evidence_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;DECLARE i s2_live_intent%ROWTYPE;DECLARE c s2_live_intent_completion%ROWTYPE;DECLARE b s2_live_artifact%ROWTYPE;
BEGIN
 j:=s2d_claim(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id,NEW.attempt);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id;
 SELECT * INTO i FROM s2_live_intent WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.intent_id);
 IF NOT FOUND OR i.phase<>'DIAL' OR (i.job_id,i.attempt,i.target_url) IS DISTINCT FROM (NEW.job_id,NEW.attempt,NEW.target_url) OR j.target_url<>NEW.target_url OR rr.scope_sha256<>NEW.scope_sha256 THEN RAISE EXCEPTION 'S2d evidence binding mismatch'; END IF;
 SELECT * INTO c FROM s2_live_intent_completion WHERE workspace_id=NEW.workspace_id AND intent_id=i.id;
 IF NOT FOUND OR c.outcome<>'COMPLETE' OR c.receipt_sha256<>NEW.raw_response_sha256 OR c.actual_body_bytes<>NEW.body_bytes OR NEW.observed_at<i.issued_at OR NEW.observed_at>c.completed_at OR NEW.observed_at>clock_timestamp() THEN RAISE EXCEPTION 'S2d evidence receipt mismatch'; END IF;
 IF NEW.target_url LIKE 'https://%' AND NOT NEW.tls_verified THEN RAISE EXCEPTION 'S2d HTTPS evidence requires verified TLS'; END IF;
 SELECT * INTO b FROM s2_live_artifact WHERE (workspace_id,project_id,sha256)=(NEW.workspace_id,NEW.project_id,NEW.artifact_sha256);
 IF NOT FOUND OR b.artifact_bytes IS DISTINCT FROM s2d_live_artifact_bytes(NEW.http_status,NEW.complete_body,NEW.tls_verified,NEW.body_bytes,NEW.raw_response_sha256) THEN RAISE EXCEPTION 'S2d normalized artifact mismatch'; END IF;
 NEW.args_sha256=i.payload_sha256;NEW.recorded_at=clock_timestamp();RETURN NEW;
END; $$;
CREATE TRIGGER s2d_live_evidence_insert BEFORE INSERT ON s2_live_evidence FOR EACH ROW EXECUTE FUNCTION s2d_evidence_guard();
CREATE FUNCTION s2d_consent_is_current(w uuid,p uuid,c uuid) RETURNS boolean LANGUAGE plpgsql AS $$ BEGIN PERFORM s2d_current_consent(w,p,c);RETURN true;EXCEPTION WHEN OTHERS THEN RETURN false;END; $$;
CREATE FUNCTION s2d_result_guard() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE j s2_live_job%ROWTYPE;DECLARE e s2_live_evidence%ROWTYPE;DECLARE rr s2_live_run%ROWTYPE;
BEGIN
 PERFORM s2_lock_project(NEW.workspace_id,NEW.project_id,NULL,false);
 SELECT * INTO rr FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id FOR UPDATE;
 SELECT * INTO j FROM s2_live_job WHERE (workspace_id,project_id,run_id,id)=(NEW.workspace_id,NEW.project_id,NEW.run_id,NEW.job_id) FOR UPDATE;
 IF NOT FOUND OR j.attempt<>NEW.attempt THEN RAISE EXCEPTION 'S2d result attempt mismatch'; END IF;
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
CREATE TRIGGER s2d_result_insert BEFORE INSERT ON s2_live_result FOR EACH ROW EXECUTE FUNCTION s2d_result_guard();
CREATE FUNCTION s2d_artifact_reference() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN IF NOT EXISTS(SELECT 1 FROM s2_live_evidence WHERE (workspace_id,project_id,artifact_sha256)=(NEW.workspace_id,NEW.project_id,NEW.sha256)) THEN RAISE EXCEPTION 'S2d orphan artifact'; END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s2d_artifact_ref_commit AFTER INSERT ON s2_live_artifact DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2d_artifact_reference();
CREATE FUNCTION s2d_result_terminal_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
 IF NOT EXISTS(SELECT 1 FROM s2_live_job WHERE workspace_id=NEW.workspace_id AND id=NEW.job_id AND (attempt,status,verdict,reason)=(NEW.attempt,NEW.status,NEW.verdict,NEW.reason)) THEN RAISE EXCEPTION 'S2d result must finalize job atomically'; END IF;
 IF NEW.status<>'SKIPPED' AND EXISTS(SELECT 1 FROM s2_live_run WHERE workspace_id=NEW.workspace_id AND id=NEW.run_id AND status IN ('RUNNING','QUEUED')) THEN RAISE EXCEPTION 'S2d pilot result must finalize run atomically'; END IF;RETURN NULL;END; $$;
CREATE CONSTRAINT TRIGGER s2d_result_commit AFTER INSERT ON s2_live_result DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION s2d_result_terminal_commit();
