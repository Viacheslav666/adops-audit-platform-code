\set ON_ERROR_STOP on
BEGIN;
SET LOCAL ROLE adops_owner;
SELECT set_config('adops.workspace_id', :'workspace_id', true) AS _ws,
 set_config('adops.provision.principal', :'principal', true) AS _principal,
 set_config('adops.provision.role', :'role', true) AS _role,
 set_config('adops.provision.workspace_name', :'workspace_name', true) AS _name \gset
DO $$
DECLARE w uuid:=current_setting('adops.workspace_id')::uuid;
DECLARE p text:=current_setting('adops.provision.principal');
DECLARE requested text:=current_setting('adops.provision.role');
DECLARE name_input text:=current_setting('adops.provision.workspace_name');
DECLARE existing_name text;
DECLARE existing_role text;
BEGIN
 IF current_database()<>'adops_staging' OR current_user<>'adops_owner' THEN RAISE EXCEPTION 'Wrong provisioning database/role'; END IF;
 IF p !~ '^oidc:[0-9a-f]{64}$' OR requested NOT IN ('OWNER','VIEWER') THEN RAISE EXCEPTION 'Invalid hashed principal or role'; END IF;
 SELECT name INTO existing_name FROM s1_workspace WHERE workspace_id=w FOR UPDATE;
 IF NOT FOUND THEN
   IF name_input='' OR requested<>'OWNER' THEN RAISE EXCEPTION 'Workspace absent; explicit OWNER and workspace creation required'; END IF;
   INSERT INTO s1_workspace(workspace_id,name) VALUES(w,name_input);
 ELSIF name_input<>'' AND existing_name<>name_input THEN RAISE EXCEPTION 'Existing workspace name differs'; END IF;
 SELECT role INTO existing_role FROM s1_member WHERE workspace_id=w AND principal=p;
 IF FOUND AND existing_role<>requested THEN RAISE EXCEPTION 'Existing membership role differs; no implicit privilege change'; END IF;
 INSERT INTO s1_member(workspace_id,principal,role) VALUES(w,p,requested) ON CONFLICT DO NOTHING;
END $$;
COMMIT;
