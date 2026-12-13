-- Bridge from the Core Backend to the Socket Service (system description 4.5.3).
-- The API inserts a row in the same transaction as the change and sends NOTIFY with its id;
-- the Socket Service listens, reads the row and delivers it.
CREATE TABLE realtime_outbox (
    id         BIGSERIAL PRIMARY KEY,
    payload    JSONB       NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Presence (FR-MSG-11), written by the Socket Service, read by the member list.
CREATE TABLE user_presence (
    workspace_id UUID        NOT NULL REFERENCES workspace (id),
    user_id      UUID        NOT NULL REFERENCES app_user (id),
    status       VARCHAR(10) NOT NULL CHECK (status IN ('ONLINE', 'AWAY')),
    changed_at   TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (workspace_id, user_id)
);
