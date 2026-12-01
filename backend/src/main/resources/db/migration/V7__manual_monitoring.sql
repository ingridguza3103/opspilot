ALTER TABLE monitoring_samples ADD COLUMN manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE monitoring_cycles ADD COLUMN manual BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE monitoring_cycles ADD COLUMN scheduled_next TIMESTAMPTZ;
ALTER TABLE monitoring_cycles ADD COLUMN last_manual_at TIMESTAMPTZ;
ALTER TABLE monitoring_cycles ADD COLUMN manual_window_start TIMESTAMPTZ;
ALTER TABLE monitoring_cycles ADD COLUMN manual_count INTEGER NOT NULL DEFAULT 0 CHECK (manual_count BETWEEN 0 AND 2);
