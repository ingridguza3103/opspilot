CREATE TABLE monitored_services (
    id UUID PRIMARY KEY,
    workspace_id UUID NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    name VARCHAR(100) NOT NULL,
    endpoint VARCHAR(2048) NOT NULL,
    environment VARCHAR(16) NOT NULL CHECK (environment IN ('PRODUCTION', 'STAGING', 'DEVELOPMENT')),
    service_type VARCHAR(16) NOT NULL CHECK (service_type IN ('HTTP', 'API', 'WEBSITE')),
    enabled BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workspace_id, name)
);
