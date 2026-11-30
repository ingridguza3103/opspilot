ALTER TABLE monitoring_samples ADD COLUMN adaptive BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE monitoring_samples ADD COLUMN attempts INTEGER NOT NULL DEFAULT 1 CHECK (attempts > 0);
ALTER TABLE monitoring_samples ADD COLUMN recovery_ms BIGINT CHECK (recovery_ms >= 0);
CREATE TABLE monitoring_cycles (
    target_key VARCHAR(40) PRIMARY KEY,
    started_at TIMESTAMPTZ NOT NULL,
    deadline TIMESTAMPTZ NOT NULL,
    next_attempt TIMESTAMPTZ NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    last_status INTEGER,
    last_latency_ms BIGINT,
    lease_until TIMESTAMPTZ NOT NULL DEFAULT '-infinity',
    lease_token UUID,
    active BOOLEAN NOT NULL DEFAULT TRUE
);
