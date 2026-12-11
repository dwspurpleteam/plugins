ALTER TABLE activation ADD COLUMN lifecycle_checked_at timestamptz;
ALTER TABLE activation ADD COLUMN recovery_diagnostic varchar(64);
ALTER TABLE activation ADD COLUMN sdk_retry_count integer NOT NULL DEFAULT 0 CHECK (sdk_retry_count>=0);
CREATE INDEX activation_lifecycle_due ON activation(lifecycle_checked_at NULLS FIRST,created_at,id) WHERE call_end_confirmed_at IS NULL;
CREATE INDEX activation_retention_due ON activation(call_end_confirmed_at,id) WHERE status='STOPPED' AND call_end_confirmed_at IS NOT NULL;
