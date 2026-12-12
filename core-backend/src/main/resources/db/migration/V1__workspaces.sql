-- Workspace tables, agreed with PR #1 (feature/foundation, Vejkam).
-- Added in PR #3 because the channel tables depend on them.
-- Enums are VARCHAR + CHECK so JPA @Enumerated(EnumType.STRING) maps them directly.

CREATE TABLE users (
    id                  UUID PRIMARY KEY,
    email               VARCHAR(320) NOT NULL,
    display_name        VARCHAR(100) NOT NULL,
    password_hash       TEXT         NOT NULL,
    failed_login_count  INTEGER      NOT NULL DEFAULT 0,
    locked_until        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
-- BR-19: one account per email in the whole system.
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE workspace (
    id                  UUID PRIMARY KEY,
    name                VARCHAR(150) NOT NULL CHECK (char_length(btrim(name)) >= 1),
    created_by_user_id  UUID         NOT NULL REFERENCES users (id),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE workspace_membership (
    id              UUID PRIMARY KEY,
    workspace_id    UUID        NOT NULL REFERENCES workspace (id),
    user_id         UUID        NOT NULL REFERENCES users (id),
    role            VARCHAR(20) NOT NULL DEFAULT 'MEMBER'
                    CHECK (role IN ('MEMBER', 'ADMINISTRATOR')),
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
                    CHECK (status IN ('ACTIVE', 'DEACTIVATED')),
    joined_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    deactivated_at  TIMESTAMPTZ,
    CONSTRAINT ux_workspace_membership UNIQUE (workspace_id, user_id),
    CONSTRAINT ck_workspace_membership_deactivated
        CHECK ((status = 'DEACTIVATED') = (deactivated_at IS NOT NULL))
);
CREATE INDEX ix_workspace_membership_user ON workspace_membership (user_id);
-- Fast "is there another active admin?" check (BR-17).
CREATE INDEX ix_workspace_membership_active_admins
    ON workspace_membership (workspace_id)
    WHERE role = 'ADMINISTRATOR' AND status = 'ACTIVE';

CREATE TABLE workspace_settings (
    workspace_id           UUID PRIMARY KEY REFERENCES workspace (id),
    audit_retention_days   INTEGER     NOT NULL DEFAULT 90
                           CHECK (audit_retention_days BETWEEN 30 AND 3650),
    max_channels_per_user  INTEGER     CHECK (max_channels_per_user >= 1), -- NULL = no limit
    fallback_admin_id      UUID        REFERENCES users (id),               -- FR-ADM-05
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- The fallback admin must belong to this workspace.
    CONSTRAINT fk_workspace_settings_fallback_admin
        FOREIGN KEY (workspace_id, fallback_admin_id)
        REFERENCES workspace_membership (workspace_id, user_id)
);
