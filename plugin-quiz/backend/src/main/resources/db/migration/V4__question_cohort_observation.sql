ALTER TABLE question ADD COLUMN cohort_basis varchar(24) NOT NULL DEFAULT 'RECOVERY_LAST_KNOWN'
    CHECK (cohort_basis IN ('OBSERVED','RECOVERY_LAST_KNOWN'));
ALTER TABLE question ADD COLUMN cohort_observed_at timestamptz;
