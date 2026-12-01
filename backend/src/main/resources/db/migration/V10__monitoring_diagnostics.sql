ALTER TABLE monitoring_samples ADD COLUMN failure_reason VARCHAR(32);
ALTER TABLE monitoring_cycles ADD COLUMN last_failure_reason VARCHAR(32);
