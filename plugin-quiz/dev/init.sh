#!/bin/sh
set -eu
# Do not enable shell tracing: psql variables contain a local development secret.
psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set=ON_ERROR_STOP=1 \
  --set=app_password="$(cat /run/secrets/app_password)" <<'SQL'
CREATE ROLE quiz_app LOGIN PASSWORD :'app_password';
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT CONNECT ON DATABASE plugin_quiz TO quiz_app;
GRANT USAGE ON SCHEMA public TO quiz_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO quiz_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO quiz_app;
SQL
