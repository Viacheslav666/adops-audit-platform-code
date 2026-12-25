-- Dedicated NEW staging cluster only. Run as the cluster's provisioning administrator.
-- No passwords in SQL. Existing names deliberately cause an error rather than takeover.
DO $$
BEGIN
 IF current_database()<>'postgres' OR NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=current_user AND rolsuper) THEN
   RAISE EXCEPTION 'Run bootstrap as dedicated cluster administrator on postgres database';
 END IF;
 IF EXISTS(SELECT 1 FROM pg_roles WHERE rolname IN ('adops_owner','adops_migrator','adops_runtime','adops_gsc_fixture_worker')) OR EXISTS(SELECT 1 FROM pg_database WHERE datname='adops_staging') THEN
   RAISE EXCEPTION 'Staging names already exist; refuse implicit role/database changes';
 END IF;
 CREATE ROLE adops_owner NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;
 CREATE ROLE adops_migrator LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;
 CREATE ROLE adops_runtime LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;
 CREATE ROLE adops_gsc_fixture_worker NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEROLE NOCREATEDB NOINHERIT NOREPLICATION;
 GRANT adops_owner TO adops_migrator WITH INHERIT FALSE, SET TRUE, ADMIN FALSE;
END $$;
