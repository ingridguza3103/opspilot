-- Bind authenticated sessions to the account UUID and a monotonic credential revision.
-- Older serialized principals are rejected by the new session guard on protected requests.
ALTER TABLE users ADD COLUMN credential_revision BIGINT NOT NULL DEFAULT 0;
