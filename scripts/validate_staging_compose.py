"""CI-only topology assertion for rendered compose.staging.yaml (no secrets read)."""
import json
import os
import sys
doc = json.load(sys.stdin)
services = doc["services"]
assert set(services) == {"db", "migrate", "grants", "api", "web"}
for name, service in services.items():
    assert float(service["cpus"]) > 0 and int(service["mem_limit"]) > 0, name
    assert "network_mode" not in service, name
    if name != "web":
        assert not service.get("ports"), name
ports = services["web"]["ports"]
assert len(ports) == 1 and ports[0]["host_ip"] == "127.0.0.1" and int(ports[0]["target"]) == 80
assert doc["networks"]["private"]["internal"] is True
for name in ("db", "migrate", "grants", "web"):
    assert set(services[name]["networks"]) == {"private"}, name
assert set(services["api"]["networks"]) == {"private", "oidc_egress"}
assert services["migrate"]["depends_on"]["db"]["condition"] == "service_healthy"
assert services["grants"]["depends_on"]["migrate"]["condition"] == "service_completed_successfully"
assert services["api"]["depends_on"]["grants"]["condition"] == "service_completed_successfully"
assert services["migrate"]["command"] == ["--adops-migrate-only"]
env = services["api"]["environment"]
assert env["SPRING_PROFILES_ACTIVE"] == "staging" and env["SPRING_FLYWAY_ENABLED"] == "false"
assert env["SPRING_DATASOURCE_USERNAME"] == "adops_runtime"
assert env["SPRING_DATASOURCE_URL"].endswith("/adops_staging")
assert not any(k.startswith("ADOPS_DEV_") for k in env)
assert all(env[k] == "false" for k in (
    "ADOPS_FIXTURE_ENABLED", "ADOPS_SCOPE_SETUP_ENABLED", "ADOPS_REAL_PROOF_ENABLED",
    "ADOPS_LIVE_HTTP_ENABLED", "ADOPS_LIVE_HTTP_WORKER_ENABLED", "ADOPS_LIVE_EGRESS_APPROVED",
    "ADOPS_CRAWLSEO_ENABLED", "ADOPS_CRAWLSEO_WORKER_ENABLED", "ADOPS_CRAWLSEO_EGRESS_APPROVED",
    "ADOPS_CANONRY_ENABLED", "ADOPS_CANONRY_WORKER_ENABLED", "ADOPS_CANONRY_EGRESS_APPROVED",
    "ADOPS_OPENSEO_ENABLED", "ADOPS_OPENSEO_WORKER_ENABLED", "ADOPS_OPENSEO_EGRESS_APPROVED",
    "ADOPS_ELMO_ENABLED", "ADOPS_ELMO_WORKER_ENABLED", "ADOPS_ELMO_EGRESS_APPROVED"))
assert "ADOPS_OIDC_CLIENT_SECRET" not in env and "SPRING_DATASOURCE_PASSWORD" not in env
assert {os.path.basename(s["target"]) for s in services["api"]["secrets"]} == {"SPRING_DATASOURCE_PASSWORD", "ADOPS_OIDC_CLIENT_SECRET"}
assert "staging_pgdata" in doc["volumes"]
print("Staging topology: isolated DB, fixed migration/grants/runtime ordering, secrets and caps PASS")
