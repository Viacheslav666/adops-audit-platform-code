# AdOps Audit Platform — public code / CI

**CI-only synthetic snapshot. Not a production release or an audit catalog.**

This repository contains application code and generated test data. The real audit catalog, original input documents, private development history, credentials and customer evidence are not included. The catalog fixture has a compatible shape for testing, but its labels, classifications and surplus identifiers are invented. The version string in the fixture is a test compatibility value, not evidence that the actual catalog was validated.

## Technology

- Java 21, Spring Boot, Maven, PostgreSQL and Flyway
- React and TypeScript
- Docker Compose for isolated local regression testing

## Checks

```sh
python3 catalog/generate_ci_fixture.py --check
python3 catalog/import_catalog.py --check
python3 -m unittest discover -s catalog -p 'test_*.py'
./mvnw -B -ntp verify
cd web && npm ci && npm test && npm run build
```

Java integration tests require Docker with Testcontainers. GitHub Actions also run isolated Compose, Chromium and staging smoke checks with synthetic credentials only. No live-service credentials are configured by this repository. Do not deploy this fixture or use it to assess real websites.

The code's public visibility does not grant an additional open-source license. Existing third-party notices remain applicable.
