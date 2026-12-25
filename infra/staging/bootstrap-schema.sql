-- Run only against the newly created adops_staging database as provisioning admin.
DO $$ BEGIN
 IF current_database()<>'adops_staging' OR NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=current_user AND rolsuper) OR NOT EXISTS(SELECT 1 FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba WHERE d.datname=current_database() AND r.rolname='adops_owner') THEN
   RAISE EXCEPTION 'Wrong staging database or owner';
 END IF;
END $$;
REVOKE ALL ON DATABASE adops_staging FROM PUBLIC;
REVOKE ALL ON DATABASE adops_staging FROM adops_runtime,adops_migrator,adops_gsc_fixture_worker;
GRANT CONNECT ON DATABASE adops_staging TO adops_migrator,adops_runtime,adops_gsc_fixture_worker;
ALTER SCHEMA public OWNER TO adops_owner;
REVOKE ALL ON SCHEMA public FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
GRANT USAGE ON SCHEMA public TO adops_runtime,adops_gsc_fixture_worker;
ALTER ROLE adops_runtime IN DATABASE adops_staging SET search_path = pg_catalog, public;
ALTER ROLE adops_runtime IN DATABASE adops_staging SET lock_timeout = '3s';
ALTER ROLE adops_runtime IN DATABASE adops_staging SET idle_in_transaction_session_timeout = '15s';
ALTER ROLE adops_gsc_fixture_worker IN DATABASE adops_staging SET search_path = pg_catalog, public;
ALTER ROLE adops_gsc_fixture_worker IN DATABASE adops_staging SET lock_timeout = '3s';
ALTER ROLE adops_gsc_fixture_worker IN DATABASE adops_staging SET idle_in_transaction_session_timeout = '15s';
ALTER ROLE adops_migrator IN DATABASE adops_staging SET search_path = public, pg_catalog;
-- Future functions are not PUBLIC-executable before explicit reviewed grants.
SET ROLE adops_owner;
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE ALL ON TABLES FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
ALTER DEFAULT PRIVILEGES FOR ROLE adops_owner REVOKE ALL ON SEQUENCES FROM PUBLIC,adops_runtime,adops_gsc_fixture_worker;
RESET ROLE;
