-- Fabula data model (system description, section 6), limited to the implemented scope.
-- Identifiers are UUIDs, timestamps are TIMESTAMPTZ (UTC), all stored tokens are hashed.

CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ---------- Identity and workspace ----------

CREATE TABLE app_user (
    id                 UUID PRIMARY KEY,
    email              VARCHAR(320) NOT NULL UNIQUE, -- stored lower-case, globally unique (BR-19)
    display_name       VARCHAR(100) NOT NULL,
    password_hash      TEXT         NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    locked_until       TIMESTAMPTZ,
    failed_login_count INTEGER      NOT NULL DEFAULT 0
);

CREATE TABLE workspace (
    id                 UUID PRIMARY KEY,
    name               VARCHAR(150) NOT NULL,
    created_by_user_id UUID         NOT NULL REFERENCES app_user (id),
    created_at         TIMESTAMPTZ  NOT NULL
);

CREATE TABLE workspace_membership (
    id             UUID PRIMARY KEY,
    workspace_id   UUID        NOT NULL REFERENCES workspace (id),
    user_id        UUID        NOT NULL REFERENCES app_user (id),
    role           VARCHAR(20) NOT NULL CHECK (role IN ('MEMBER', 'ADMINISTRATOR')),
    status         VARCHAR(20) NOT NULL CHECK (status IN ('ACTIVE', 'DEACTIVATED')),
    joined_at      TIMESTAMPTZ NOT NULL,
    deactivated_at TIMESTAMPTZ,
    UNIQUE (workspace_id, user_id)
);
CREATE INDEX workspace_membership_user_idx ON workspace_membership (user_id);

CREATE TABLE workspace_settings (
    workspace_id          UUID PRIMARY KEY REFERENCES workspace (id),
    audit_retention_days  INTEGER     NOT NULL DEFAULT 90 CHECK (audit_retention_days BETWEEN 30 AND 3650),
    max_channels_per_user INTEGER CHECK (max_channels_per_user IS NULL OR max_channels_per_user >= 0),
    updated_at            TIMESTAMPTZ NOT NULL
);

CREATE TABLE invitation (
    id                 UUID PRIMARY KEY,
    workspace_id       UUID         NOT NULL REFERENCES workspace (id),
    created_by_user_id UUID         NOT NULL REFERENCES app_user (id),
    type               VARCHAR(20)  NOT NULL CHECK (type IN ('INDIVIDUAL')),
    email              VARCHAR(320),
    token_hash         TEXT         NOT NULL UNIQUE,
    expires_at         TIMESTAMPTZ,
    used_by_user_id    UUID REFERENCES app_user (id),
    used_at            TIMESTAMPTZ,
    revoked_at         TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL
);
CREATE INDEX invitation_workspace_email_idx ON invitation (workspace_id, email);

CREATE TABLE auth_session (
    id               UUID PRIMARY KEY,
    user_id          UUID        NOT NULL REFERENCES app_user (id),
    workspace_id     UUID        NOT NULL REFERENCES workspace (id),
    token_hash       TEXT        NOT NULL UNIQUE,
    client_type      VARCHAR(20) NOT NULL CHECK (client_type IN ('WEB', 'ANDROID', 'IOS')),
    last_activity_at TIMESTAMPTZ NOT NULL,
    expires_at       TIMESTAMPTZ NOT NULL,
    revoked_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL
);
CREATE INDEX auth_session_user_idx ON auth_session (user_id, workspace_id);

CREATE TABLE password_reset_token (
    id         UUID PRIMARY KEY,
    user_id    UUID        NOT NULL REFERENCES app_user (id),
    token_hash TEXT        NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at    TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL
);

-- ---------- Channels and messaging ----------

CREATE TABLE channel (
    id                 UUID PRIMARY KEY,
    workspace_id       UUID         NOT NULL REFERENCES workspace (id),
    created_by_user_id UUID         NOT NULL REFERENCES app_user (id),
    name               VARCHAR(80)  NOT NULL,
    description        VARCHAR(250),
    visibility         VARCHAR(20)  NOT NULL CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
    created_at         TIMESTAMPTZ  NOT NULL,
    archived_at        TIMESTAMPTZ,
    deleted_at         TIMESTAMPTZ
);
CREATE INDEX channel_workspace_idx ON channel (workspace_id);
-- BR-12: unique per workspace, case-insensitive, among non-deleted channels.
CREATE UNIQUE INDEX channel_workspace_lower_name_key ON channel (workspace_id, lower(name)) WHERE deleted_at IS NULL;

CREATE TABLE message (
    id                 UUID PRIMARY KEY,
    seq                BIGSERIAL     NOT NULL UNIQUE, -- strict server order (BR-15), used for pagination
    channel_id         UUID          NOT NULL REFERENCES channel (id),
    author_user_id     UUID          NOT NULL REFERENCES app_user (id),
    client_message_id  UUID          NOT NULL,
    body               VARCHAR(4000), -- NULL once purged after the audit period
    is_edited          BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMPTZ   NOT NULL,
    edited_at          TIMESTAMPTZ,
    deleted_at         TIMESTAMPTZ,
    deleted_by_user_id UUID REFERENCES app_user (id),
    pinned_at          TIMESTAMPTZ,
    pinned_by_user_id  UUID REFERENCES app_user (id),
    UNIQUE (channel_id, author_user_id, client_message_id) -- detects retried sends
);
CREATE INDEX message_channel_seq_idx ON message (channel_id, seq);
CREATE INDEX message_body_trgm_idx ON message USING gin (lower(body) gin_trgm_ops); -- FR-MSG-07

CREATE TABLE channel_membership (
    id                   UUID PRIMARY KEY,
    channel_id           UUID        NOT NULL REFERENCES channel (id),
    user_id              UUID        NOT NULL REFERENCES app_user (id),
    role                 VARCHAR(20) NOT NULL CHECK (role IN ('MEMBER', 'MANAGER')),
    joined_at            TIMESTAMPTZ NOT NULL,
    last_read_message_id UUID REFERENCES message (id) ON DELETE SET NULL,
    last_read_at         TIMESTAMPTZ,
    UNIQUE (channel_id, user_id)
);
CREATE INDEX channel_membership_user_idx ON channel_membership (user_id);

CREATE TABLE message_revision (
    id          UUID PRIMARY KEY,
    message_id  UUID          NOT NULL REFERENCES message (id) ON DELETE CASCADE,
    body        VARCHAR(4000) NOT NULL, -- text before the edit
    valid_until TIMESTAMPTZ   NOT NULL, -- purge after this time (audit period)
    replaced_at TIMESTAMPTZ   NOT NULL
);
CREATE INDEX message_revision_message_idx ON message_revision (message_id);

CREATE TABLE message_mention (
    message_id        UUID        NOT NULL REFERENCES message (id) ON DELETE CASCADE,
    mentioned_user_id UUID        NOT NULL REFERENCES app_user (id),
    created_at        TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (message_id, mentioned_user_id)
);
CREATE INDEX message_mention_user_idx ON message_mention (mentioned_user_id);

-- ---------- Notifications and audit ----------

CREATE TABLE notification (
    id                UUID PRIMARY KEY,
    workspace_id      UUID        NOT NULL REFERENCES workspace (id),
    recipient_user_id UUID        NOT NULL REFERENCES app_user (id),
    actor_user_id     UUID REFERENCES app_user (id),
    channel_id        UUID REFERENCES channel (id),
    type              VARCHAR(40) NOT NULL,
    text              TEXT        NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    read_at           TIMESTAMPTZ
);
CREATE INDEX notification_recipient_idx ON notification (recipient_user_id, workspace_id, created_at);

-- Append-only; no foreign keys, so audit history is never lost through cascades.
CREATE TABLE audit_event (
    id             UUID PRIMARY KEY,
    workspace_id   UUID        NOT NULL,
    actor_user_id  UUID,
    target_user_id UUID,
    target_type    VARCHAR(20) NOT NULL,
    target_id      UUID,
    action         VARCHAR(40) NOT NULL,
    details        JSONB,
    occurred_at    TIMESTAMPTZ NOT NULL
);
CREATE INDEX audit_event_workspace_idx ON audit_event (workspace_id, occurred_at);
CREATE INDEX audit_event_target_user_idx ON audit_event (workspace_id, target_user_id);
