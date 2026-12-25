# Staging test topology

This directory contains code for disposable integration tests with isolated PostgreSQL and a local mock identity issuer. The public repository uses generated synthetic catalog fixtures only. Do not connect real credentials, production databases or a live identity provider. CI creates temporary credentials and removes the isolated stack on completion. The public fixture is not a production catalog or deployment approval.
