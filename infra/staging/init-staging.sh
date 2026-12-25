#!/bin/sh
# For first initialization of a fresh dedicated postgres:17-alpine staging volume.
# Mount this script only into /docker-entrypoint-initdb.d; mount sibling SQL in /opt/adops-staging.
set +x
set -eu
sql_dir=${ADOPS_STAGING_SQL_DIR:-/opt/adops-staging}
admin=${POSTGRES_USER:?POSTGRES_USER must name dedicated cluster administrator}
migrator_file=${ADOPS_MIGRATOR_PASSWORD_FILE:-/run/secrets/adops_migrator_password}
runtime_file=${ADOPS_RUNTIME_PASSWORD_FILE:-/run/secrets/adops_runtime_password}
read_secret() {
    [ -r "$1" ] || { printf '%s\n' 'Required staging password file is not readable' >&2; exit 1; }
    value=$(cat "$1")
    [ -n "$value" ] || { printf '%s\n' 'Empty staging password is forbidden' >&2; exit 1; }
    [ "$(printf '%s' "$value" | tr -d '\r')" = "$value" ] || { printf '%s\n' 'Carriage return in staging password is forbidden' >&2; exit 1; }
    [ "$(printf '%s' "$value" | wc -l | tr -d ' ')" = 0 ] || { printf '%s\n' 'Multiline staging password is forbidden' >&2; exit 1; }
}
# Validate both secret files before creating roles/database. No secret is logged or put in argv.
read_secret "$migrator_file"; migrator_password=$value
read_secret "$runtime_file"; runtime_password=$value
unset value
[ "$migrator_password" != "$runtime_password" ] || { printf '%s\n' 'Use distinct staging role passwords' >&2; exit 1; }
psql -X --no-password --username "$admin" --dbname postgres --file "$sql_dir/bootstrap.sql"
# psql \password hashes the password client-side; plaintext never enters SQL or argv.
printf '%s\n%s\n' "$migrator_password" "$migrator_password" | psql -X -q --no-password --username "$admin" --dbname postgres -c '\password adops_migrator'
printf '%s\n%s\n' "$runtime_password" "$runtime_password" | psql -X -q --no-password --username "$admin" --dbname postgres -c '\password adops_runtime'
unset migrator_password runtime_password
