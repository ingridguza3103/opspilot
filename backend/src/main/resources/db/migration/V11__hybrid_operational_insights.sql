-- Historical rule reports are independent of optional AI enrichment.
ALTER TABLE monitored_services ADD CONSTRAINT monitored_services_workspace_id_unique UNIQUE (workspace_id, id);
CREATE TABLE operational_insights (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    service_id UUID NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    report JSONB NOT NULL,
    CONSTRAINT insight_service_scope FOREIGN KEY (workspace_id, service_id)
        REFERENCES monitored_services(workspace_id, id) ON DELETE CASCADE
);
CREATE INDEX operational_insights_workspace_history_idx ON operational_insights(workspace_id, id DESC);
CREATE INDEX operational_insights_service_history_idx ON operational_insights(service_id, id DESC);
CREATE INDEX operational_insights_retention_idx ON operational_insights(created_at);

-- A single durable lock serializes quota reservations across rolling deployments.
CREATE TABLE ai_budget_lock (id INTEGER PRIMARY KEY CHECK (id = 1));
INSERT INTO ai_budget_lock(id) VALUES (1);
-- Deliberately no tenant/service FK: deletion must not refund account-wide usage or deduplication.
-- Contains only internal identifiers, model metadata and accounting; no prompts or model content.
CREATE TABLE ai_usage (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL,
    service_id UUID NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    provider VARCHAR(32) NOT NULL CHECK (provider = 'cloudflare'),
    model VARCHAR(80) NOT NULL,
    usage_day DATE NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    reserved_neurons INTEGER NOT NULL CHECK (reserved_neurons > 0),
    charged_neurons DOUBLE PRECISION NOT NULL CHECK (charged_neurons >= 0),
    reported_neurons DOUBLE PRECISION CHECK (reported_neurons >= 0),
    input_tokens BIGINT CHECK (input_tokens >= 0),
    output_tokens BIGINT CHECK (output_tokens >= 0),
    latency_ms BIGINT CHECK (latency_ms >= 0),
    failure_code VARCHAR(32),
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    lease_until TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    UNIQUE (workspace_id, service_id, fingerprint)
);
CREATE INDEX ai_usage_daily_idx ON ai_usage(usage_day, workspace_id);
CREATE INDEX ai_usage_running_idx ON ai_usage(lease_until) WHERE status = 'RUNNING';
CREATE TABLE ai_enrichments (
    id UUID PRIMARY KEY REFERENCES ai_usage(id),
    insight_id BIGINT NOT NULL UNIQUE REFERENCES operational_insights(id) ON DELETE CASCADE,
    analysis JSONB
);
