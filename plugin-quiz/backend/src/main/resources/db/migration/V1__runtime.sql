-- E1 schema marker only. Activation/credential and domain tables belong to E2/E3.
-- Migrator owns this schema; the runtime role receives usage/DML through provisioning.
CREATE TABLE runtime_schema (
    id integer PRIMARY KEY CHECK (id = 1),
    installed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
INSERT INTO runtime_schema (id) VALUES (1);
