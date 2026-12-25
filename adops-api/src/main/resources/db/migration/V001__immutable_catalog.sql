CREATE TABLE catalog_version (
 version varchar(64) PRIMARY KEY,
 source_sha256 varchar(64) NOT NULL CHECK (source_sha256 ~ '^[0-9a-f]{64}$'),
 rule_count integer NOT NULL CHECK (rule_count = 184),
 imported_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE catalog_rule (
 version varchar(64) NOT NULL REFERENCES catalog_version(version),
 rule_id varchar(64) NOT NULL,
 ordinal integer NOT NULL CHECK (ordinal BETWEEN 1 AND 184),
 mode varchar(20) NOT NULL CHECK (mode IN ('AUTO','PARTIAL','MANUAL','UNCLASSIFIED')),
 readiness varchar(20) NOT NULL CHECK (readiness = 'UNIMPLEMENTED'),
 payload jsonb NOT NULL CHECK (jsonb_typeof(payload)='object'),
 PRIMARY KEY(version,rule_id),
 UNIQUE(version,ordinal),
 CHECK ((payload->>'id') IS NOT NULL AND payload->>'id'=rule_id),
 CHECK ((payload->>'mode') IS NOT NULL AND payload->>'mode'=mode),
 CHECK ((payload->>'readiness') IS NOT NULL AND payload->>'readiness'=readiness)
);

CREATE FUNCTION reject_catalog_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'Catalog versions and rules are immutable';
END; $$;
CREATE TRIGGER catalog_version_immutable BEFORE UPDATE OR DELETE ON catalog_version
 FOR EACH ROW EXECUTE FUNCTION reject_catalog_mutation();
CREATE TRIGGER catalog_rule_immutable BEFORE UPDATE OR DELETE ON catalog_rule
 FOR EACH ROW EXECUTE FUNCTION reject_catalog_mutation();
-- S0 uses a global read-only baseline; future tenant-specific catalogs will use workspace-scoped roles and RLS.
