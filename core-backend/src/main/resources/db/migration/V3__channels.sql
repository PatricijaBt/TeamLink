-- PR #3 (feature/channels). Owner: PatricijaBt.
-- Covers FR-CH-01, 03, 04, 05, 07, 08, 09 and FR-ADM-09 (ghost mode).
-- Ghost mode is NOT stored: an administrator's channel access is derived at runtime
-- (see design doc, section "Ghost mode").

CREATE TABLE channel (
    id                  UUID PRIMARY KEY,
    workspace_id        UUID         NOT NULL REFERENCES workspace (id),
    created_by_user_id  UUID         NOT NULL REFERENCES users (id),
    name                VARCHAR(80)  NOT NULL CHECK (char_length(btrim(name)) >= 1),  -- BR-12
    description         VARCHAR(250),                                                -- BR-12
    visibility          VARCHAR(20)  NOT NULL CHECK (visibility IN ('PUBLIC', 'PRIVATE')),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    archived_at         TIMESTAMPTZ,  -- FR-CH-08, BR-08
    deleted_at          TIMESTAMPTZ,  -- FR-CH-09: soft delete, purged after the audit period
    -- Target for composite FKs that keep child rows in the same workspace.
    CONSTRAINT ux_channel_id_workspace UNIQUE (id, workspace_id)
);

-- BR-12: names unique per workspace, case-insensitive, among non-deleted channels.
-- A deleted channel frees its name.
CREATE UNIQUE INDEX ux_channel_workspace_name
    ON channel (workspace_id, lower(name))
    WHERE deleted_at IS NULL;

-- FR-CH-03 "Browse channels": non-archived public channels.
CREATE INDEX ix_channel_browse
    ON channel (workspace_id, lower(name))
    WHERE visibility = 'PUBLIC' AND archived_at IS NULL AND deleted_at IS NULL;

-- FR-CH-01 / FR-ADM-08: count channels a user created against the limit.
CREATE INDEX ix_channel_creator
    ON channel (workspace_id, created_by_user_id)
    WHERE deleted_at IS NULL;

CREATE TABLE channel_membership (
    id            UUID PRIMARY KEY,
    channel_id    UUID        NOT NULL,
    workspace_id  UUID        NOT NULL,
    user_id       UUID        NOT NULL,
    role          VARCHAR(20) NOT NULL DEFAULT 'MEMBER'
                  CHECK (role IN ('MEMBER', 'MANAGER')),
    joined_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_read_at  TIMESTAMPTZ,
    -- last_read_message_id is added in PR #6 together with the message table.
    CONSTRAINT ux_channel_membership UNIQUE (channel_id, user_id),
    -- Same workspace as the channel ...
    CONSTRAINT fk_channel_membership_channel
        FOREIGN KEY (channel_id, workspace_id)
        REFERENCES channel (id, workspace_id) ON DELETE CASCADE,
    -- ... and the user must be a member of that workspace.
    CONSTRAINT fk_channel_membership_workspace_member
        FOREIGN KEY (workspace_id, user_id)
        REFERENCES workspace_membership (workspace_id, user_id)
);
-- Sidebar: "my channels" (FR-CH-03).
CREATE INDEX ix_channel_membership_user ON channel_membership (user_id, workspace_id);
-- Manager lookups (BR-03, FR-ADM-09 "managers" column).
CREATE INDEX ix_channel_membership_managers
    ON channel_membership (channel_id) WHERE role = 'MANAGER';

-- BR-03 safety net: every channel keeps at least one MANAGER row.
-- The service enforces this first (with a row lock) and returns 409 LAST_MANAGER;
-- this deferred trigger only catches bugs. It runs at commit, so creating a channel
-- and its first manager in one transaction passes.
CREATE FUNCTION check_channel_has_manager() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    v_channel_id UUID;
BEGIN
    IF TG_TABLE_NAME = 'channel' THEN
        v_channel_id := NEW.id;
    ELSE
        v_channel_id := OLD.channel_id;
    END IF;

    -- Channel gone (hard purge) or soft-deleted: nothing to check.
    IF NOT EXISTS (SELECT 1 FROM channel
                   WHERE id = v_channel_id AND deleted_at IS NULL) THEN
        RETURN NULL;
    END IF;

    IF NOT EXISTS (SELECT 1 FROM channel_membership
                   WHERE channel_id = v_channel_id AND role = 'MANAGER') THEN
        RAISE EXCEPTION 'Channel % has no manager (BR-03)', v_channel_id
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_channel_has_manager_on_create
    AFTER INSERT ON channel
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_channel_has_manager();

CREATE CONSTRAINT TRIGGER trg_channel_has_manager_on_membership
    AFTER UPDATE OR DELETE ON channel_membership
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_channel_has_manager();
