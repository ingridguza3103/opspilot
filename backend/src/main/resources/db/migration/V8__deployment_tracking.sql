CREATE TABLE github_integrations (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    repository VARCHAR(200) NOT NULL,
    secret_ciphertext BYTEA NOT NULL,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_received_at TIMESTAMPTZ,
    UNIQUE (workspace_id, repository)
);
CREATE TABLE github_deliveries (
    integration_id UUID NOT NULL REFERENCES github_integrations(id) ON DELETE CASCADE,
    delivery_id UUID NOT NULL,
    payload_digest VARCHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (integration_id, delivery_id),
    UNIQUE (integration_id, payload_digest)
);
CREATE INDEX github_deliveries_received_idx ON github_deliveries(received_at);
CREATE TABLE deployment_records (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    service_id UUID REFERENCES monitored_services(id) ON DELETE SET NULL,
    service_name VARCHAR(100) NOT NULL,
    integration_id UUID REFERENCES github_integrations(id) ON DELETE CASCADE,
    source VARCHAR(12) NOT NULL CHECK (source IN ('GITHUB', 'MANUAL')),
    kind VARCHAR(16) NOT NULL CHECK (kind IN ('WORKFLOW', 'DEPLOYMENT')),
    external_id VARCHAR(80),
    repository VARCHAR(200),
    title VARCHAR(200) NOT NULL,
    branch VARCHAR(200),
    commit_sha VARCHAR(64),
    environment VARCHAR(100),
    status VARCHAR(32) NOT NULL,
    conclusion VARCHAR(32),
    occurred_at TIMESTAMPTZ NOT NULL,
    UNIQUE (integration_id, kind, external_id)
);
CREATE INDEX deployment_records_workspace_idx ON deployment_records(workspace_id, occurred_at DESC);
CREATE INDEX deployment_records_service_idx ON deployment_records(service_id, occurred_at DESC);
