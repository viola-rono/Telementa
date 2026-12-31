-- Telefam Broadcast Channel Messages, Deduplicated Views, and Per-User Mute Flag
-- Device-to-server encryption only (no E2EE) with Strict PostgreSQL Row-Level Security (RLS).

-- 1. Add per-user notification mute flag to telefam_channel_members
ALTER TABLE telefam_channel_members
    ADD COLUMN IF NOT EXISTS is_muted BOOLEAN NOT NULL DEFAULT FALSE;

-- 2. Channel Messages (device-to-server encrypted transport; server-managed delivery & view counts)
CREATE TABLE IF NOT EXISTS telefam_channel_messages (
    message_id          TEXT PRIMARY KEY,
    channel_id          TEXT NOT NULL REFERENCES telefam_channels(channel_id) ON DELETE CASCADE,
    sender_user_id      TEXT NOT NULL,
    sender_name         TEXT NOT NULL DEFAULT '',
    sender_avatar_url   TEXT NOT NULL DEFAULT '',
    client_op_id        TEXT NOT NULL DEFAULT '',
    message_type        TEXT NOT NULL
                        CHECK (message_type IN ('system', 'text', 'gif', 'sticker', 'clip', 'voice', 'voice_once')),
    body_text           TEXT NOT NULL DEFAULT '' CHECK (char_length(body_text) <= 4000),
    media_url           TEXT NOT NULL DEFAULT '',
    media_id            TEXT NOT NULL DEFAULT '',
    voice_duration_ms   BIGINT NOT NULL DEFAULT 0 CHECK (voice_duration_ms >= 0),
    view_once_ttl_sec   INTEGER NOT NULL DEFAULT 0 CHECK (view_once_ttl_sec >= 0 AND view_once_ttl_sec <= 60),
    delivery_status     TEXT NOT NULL DEFAULT 'delivered'
                        CHECK (delivery_status IN ('delivered', 'seen')),
    view_count          INTEGER NOT NULL DEFAULT 1 CHECK (view_count >= 0),
    created_at_ms       BIGINT NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_telefam_channel_msgs_sender_op
    ON telefam_channel_messages (channel_id, sender_user_id, client_op_id)
    WHERE client_op_id <> '';

CREATE INDEX IF NOT EXISTS idx_telefam_channel_msgs_history
    ON telefam_channel_messages (channel_id, created_at_ms DESC, message_id DESC);

-- 3. Deduplicated Message View Impressions (one row per unique user per message)
CREATE TABLE IF NOT EXISTS telefam_channel_message_views (
    message_id          TEXT NOT NULL REFERENCES telefam_channel_messages(message_id) ON DELETE CASCADE,
    channel_id          TEXT NOT NULL REFERENCES telefam_channels(channel_id) ON DELETE CASCADE,
    user_id             TEXT NOT NULL,
    viewed_at_ms        BIGINT NOT NULL,
    PRIMARY KEY (message_id, user_id)
);

CREATE INDEX IF NOT EXISTS idx_telefam_channel_views_channel_user
    ON telefam_channel_message_views (channel_id, user_id);

-- Enable & Force Row-Level Security
ALTER TABLE telefam_channel_messages       ENABLE ROW LEVEL SECURITY;
ALTER TABLE telefam_channel_messages       FORCE ROW LEVEL SECURITY;

ALTER TABLE telefam_channel_message_views  ENABLE ROW LEVEL SECURITY;
ALTER TABLE telefam_channel_message_views  FORCE ROW LEVEL SECURITY;

-- Policies: telefam_channel_messages
DROP POLICY IF EXISTS channel_messages_select_visible ON telefam_channel_messages;
CREATE POLICY channel_messages_select_visible
    ON telefam_channel_messages
    FOR SELECT
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR EXISTS (
            SELECT 1
            FROM telefam_channels c
            WHERE c.channel_id = telefam_channel_messages.channel_id
              AND (
                  c.visibility = 'public'
                  OR c.owner_user_id = current_setting('app.current_user_id', true)
                  OR EXISTS (
                      SELECT 1
                      FROM telefam_channel_members m
                      WHERE m.channel_id = c.channel_id
                        AND m.user_id = current_setting('app.current_user_id', true)
                  )
              )
        )
    );

DROP POLICY IF EXISTS channel_messages_member_insert ON telefam_channel_messages;
CREATE POLICY channel_messages_member_insert
    ON telefam_channel_messages
    FOR INSERT
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR (
            current_setting('app.current_user_id', true) <> ''
            AND sender_user_id = current_setting('app.current_user_id', true)
            AND message_type <> 'system'
            AND view_count = 1
            AND delivery_status = 'delivered'
            AND EXISTS (
                SELECT 1
                FROM telefam_channel_members m
                WHERE m.channel_id = telefam_channel_messages.channel_id
                  AND m.user_id = current_setting('app.current_user_id', true)
            )
        )
    );

DROP POLICY IF EXISTS channel_messages_owner_or_admin_update ON telefam_channel_messages;
CREATE POLICY channel_messages_owner_or_admin_update
    ON telefam_channel_messages
    FOR UPDATE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR sender_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channel_messages.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    )
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR sender_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channel_messages.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    );

DROP POLICY IF EXISTS channel_messages_owner_or_admin_delete ON telefam_channel_messages;
CREATE POLICY channel_messages_owner_or_admin_delete
    ON telefam_channel_messages
    FOR DELETE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR sender_user_id = current_setting('app.current_user_id', true)
        OR EXISTS (
            SELECT 1
            FROM telefam_channel_members m
            WHERE m.channel_id = telefam_channel_messages.channel_id
              AND m.user_id = current_setting('app.current_user_id', true)
              AND m.role IN ('owner', 'admin')
        )
    );

-- Policies: telefam_channel_message_views (insert own unique view; never mutate/delete others)
DROP POLICY IF EXISTS channel_views_self_select ON telefam_channel_message_views;
CREATE POLICY channel_views_self_select
    ON telefam_channel_message_views
    FOR SELECT
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR user_id = current_setting('app.current_user_id', true)
    );

DROP POLICY IF EXISTS channel_views_self_insert ON telefam_channel_message_views;
CREATE POLICY channel_views_self_insert
    ON telefam_channel_message_views
    FOR INSERT
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR (
            current_setting('app.current_user_id', true) <> ''
            AND user_id = current_setting('app.current_user_id', true)
            AND EXISTS (
                SELECT 1
                FROM telefam_channels c
                WHERE c.channel_id = telefam_channel_message_views.channel_id
                  AND (
                      c.visibility = 'public'
                      OR EXISTS (
                          SELECT 1
                          FROM telefam_channel_members m
                          WHERE m.channel_id = c.channel_id
                            AND m.user_id = current_setting('app.current_user_id', true)
                      )
                  )
            )
        )
    );

-- Allow members to update ONLY their own mute preference (role changes remain owner/service only)
DROP POLICY IF EXISTS channel_members_self_mute_update ON telefam_channel_members;
CREATE POLICY channel_members_self_mute_update
    ON telefam_channel_members
    FOR UPDATE
    USING (
        current_setting('app.is_service_role', true) = 'true'
        OR user_id = current_setting('app.current_user_id', true)
    )
    WITH CHECK (
        current_setting('app.is_service_role', true) = 'true'
        OR (
            user_id = current_setting('app.current_user_id', true)
            AND role = (
                SELECT existing.role
                FROM telefam_channel_members existing
                WHERE existing.channel_id = telefam_channel_members.channel_id
                  AND existing.user_id = current_setting('app.current_user_id', true)
            )
        )
    );
