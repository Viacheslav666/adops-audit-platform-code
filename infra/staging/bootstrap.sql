\set ON_ERROR_STOP on
-- Intentional one-shot only. Connect to postgres as the staging cluster admin.
\ir bootstrap-roles.sql
CREATE DATABASE adops_staging OWNER adops_owner;
\connect adops_staging
\ir bootstrap-schema.sql
-- Set SCRAM passwords for adops_migrator and adops_runtime via operator secret tooling
-- or interactive psql \password; neither role has a password until explicitly provisioned.
