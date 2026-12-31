-- Telefam Broadcast Channels, Role-Based Membership, and Hashed Invite Links
-- with Strict PostgreSQL Row-Level Security (RLS).

-- 1. Broadcast Channels
CREATE TABLE IF NOT EXISTS telefam_channels (
    channel_id          TEXT PRIMARY KEY,
    owner_user_id       TEXT NOT NULL,
    name                TEXT NOT NULL CHECK (char_length(btrim(name)) BETWEEN 1 AND 80),
    username            TEXT NOT NULL CHECK (username ~ '^[a-z][a-z0-9_]{4,31}$'),
    username_lower      TEXT GENERATED ALWAYS AS (lower(username)) STORED,
    description         TEXT NOT NULL DEFAULT '' CHECK (char_length(description) <= 255),
    avatar_media_id     TEXT,
    visibility          TEXT NOT NULL DEFAULT 'public'
                        CHECK (visibility IN ('public', 'private')),
    invite_enabled      BOOLEAN NOT NULL DEFAULT FALSE,
    member_count        INTEGER NOT NULL DEFAULT 1 CHECK (member_count >= 1),
    client_op_id        TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_private_channel_has_invite CHECK (visibility <> 'private' OR invite_enabled = TRUE)
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_telefam_channels_username_lower
    ON telefam_channels (username_lower);

CREATE UNIQUE INDEX IF NOT EXISTS idx_telefam_channels_owner_op
    ON telefam_channels (owner_user_id, client_op_id)
    WHERE client_op_id IS NOT NULL AND client_op_id <> '';

CREATE INDEX IF NOT EXISTS idx_telefam_channels_owner_created
    ON telefam_channels (owner_user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_telefam_channels_public_discovery
    ON telefam_channels (visibility, member_count DESC, created_at DESC)
    WHERE visibility = 'public';

-- 2. Channel Membership & Roles (owner | admin | subscriber)
CREATE TABLE IF NOT EXISTS telefam_channel_members (
    channel_id          TEXT NOT NULL REFERENCES telefam_channels(channel_id) ON DELETE CASCADE,
    user_id             TEXT NOT NULL,
    role                TEXT NOT NULL CHECK (role IN ('owner', 'admin', 'subscriber')),
    joined_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (channel_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_telefam_channel_members_user
    ON telefam_channel_members (user_id, joined_at DESC);

CREATE INDEX IF NOT EXISTS idx_telefam_channel_members_role
    ON telefam_channel_members (channel_id, role);

-- 3. Channel Invite Links (raw 128-bit CSPRNG token is NEVER stored; only SHA-256 hash)
CREATE TABLE IF NOT EXISTS telefam_channel_invites (
    invite_id           TEXT PRIMARY KEY,
    channel_id          TEXT NOT NULL REFERENCES telefam_channels(channel_id) ON DELETE CASCADE,
    token_hash          TEXT NOT NULL UNIQUE,
    created_by          TEXT NOT NULL,
    is_revoked          BOOLEAN NOT NULL DEFAULT FALSE,
    expires_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_telefam_channel_invites_channel_active
    ON telefam_channel_invites (channel_id, created_at DESC)
    WHERE is_revoked = FALSE;

-- Enable & Force Row-Level Security on all three tables
ALTER TABLE telefam_channels         ENABLE ROW LEVEL SECURITY;
ALTER TABLE telefam_channels         FORCE ROW LEVEL SECURITY;

ALTER TABLE telefam_channel_members  ENABLE ROW LEVEL SECURITY;
ALTER TABLE telefam_channel_members  FORCE ROW LEVEL SECURITY;

ALTER TABLE telefam_channel_invites  ENABLE ROW LEVEL SECURITY;
ALTER TABLE telefam_channel_invites  FORCE ROW LEVEL SECURITY;

-- Policies: telefam_channels
DROP POLICY IF EXISTS channels_select_visible ON telefam_channels;
CREATE POLICY channels_select_visible
    ON telefam_channels
    FOR SELECT
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR visibility = 'public'
        OR owner_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channels.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
        )
    );

DROP POLICY IF EXISTS channels_owner_insert ON telefam_channels;
CREATE POLICY channels_owner_insert
    ON telefam_channels
    FOR INSERT
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR (
            current_setting('app.current_user_id', true) <> ''
            AND owner_user_id = current_setting('app.current_user_id', true)
            AND member_count = 1
        )
    );

DROP POLICY IF EXISTS channels_admin_update ON telefam_channels;
CREATE POLICY channels_admin_update
    ON telefam_channels
    FOR UPDATE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR owner_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channels.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    )
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR owner_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channels.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    );

DROP POLICY IF EXISTS channels_owner_delete ON telefam_channels;
CREATE POLICY channels_owner_delete
    ON telefam_channels
    FOR DELETE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR owner_user_id = current_setting('app.current_user_id', true)
    );

-- Policies: telefam_channel_members
DROP POLICY IF EXISTS channel_members_select_authorized ON telefam_channel_members;
CREATE POLICY channel_members_select_authorized
    ON telefam_channel_members
    FOR SELECT
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members self_m
            WHERE self_m.channel_id = telefam_channel_members.channel_id
              AND self_m.user_id = current_setting('app.current_user_id', true)
        )
    );

DROP POLICY IF EXISTS channel_members_self_join_public ON telefam_channel_members;
CREATE POLICY channel_members_self_join_public
    ON telefam_channel_members
    FOR INSERT
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR (
            user_id = current_setting('app.current_user_id', true)
            AND role = 'subscriber'
            AND EXISTS (
                SELECT 1
                FROM telefam_channels c
                WHERE c.channel_id = telefam_channel_members.channel_id
                  AND c.visibility = 'public'
            )
        )
    );

DROP POLICY IF EXISTS channel_members_owner_manage_roles ON telefam_channel_members;
CREATE POLICY channel_members_owner_manage_roles
    ON telefam_channel_members
    FOR UPDATE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR EXISTS (
            SELECT 1
            FROM telefam_channels c
            WHERE c.channel_id = telefam_channel_members.channel_id
              AND c.owner_user_id = current_setting('app.current_user_id', true)
        )
    )
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR EXISTS (
            SELECT 1
            FROM telefam_channels c
            WHERE c.channel_id = telefam_channel_members.channel_id
              AND c.owner_user_id = current_setting('app.current_user_id', true)
        )
    );

DROP POLICY IF EXISTS channel_members_self_leave_or_owner_remove ON telefam_channel_members;
CREATE POLICY channel_members_self_leave_or_owner_remove
    ON telefam_channel_members
    FOR DELETE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR (user_id = current_setting('app.current_user_id', true) AND role <> 'owner')
        OR EXISTS (
            SELECT 1
            FROM telefam_channels c
            WHERE c.channel_id = telefam_channel_members.channel_id
              AND c.owner_user_id = current_setting('app.current_user_id', true)
        )
    );

-- Policies: telefam_channel_invites (strictly owner/admin or service role)
DROP POLICY IF EXISTS channel_invites_admin_all ON telefam_channel_invites;
CREATE POLICY channel_invites_admin_all
    ON telefam_channel_invites
    FOR ALL
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channel_invites.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    )
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channel_invites.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    );
