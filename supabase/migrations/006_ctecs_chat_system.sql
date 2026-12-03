-- Migration 006: CTECS Built-in Public & Private Chat System with 48-Hour Retention
-- Target Supabase Project: https://ytrolykqyjqwjwtifxmi.supabase.co
-- Security: Strict Row Level Security (RLS) enabled on ALL chat tables with zero direct
-- anon/authenticated table access. All user chat and Admin moderation operations flow
-- strictly through validated Edge Functions (ctecs-chat and ctecs-admin).

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Chat Users (Background random installation_id + simple display name; no complex signup)
CREATE TABLE IF NOT EXISTS public.chat_users (
    installation_id UUID PRIMARY KEY,
    chat_token_hash TEXT NOT NULL,
    display_name TEXT NOT NULL CHECK (char_length(trim(display_name)) BETWEEN 2 AND 40),
    is_muted BOOLEAN NOT NULL DEFAULT FALSE,
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_chat_users_last_seen
    ON public.chat_users (last_seen_at DESC);

-- 2. Public Chat Messages (Visible to all CTECS chat participants; NEVER mixes private chats)
CREATE TABLE IF NOT EXISTS public.chat_public_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_message_id UUID UNIQUE,
    sender_installation_id UUID
        REFERENCES public.chat_users(installation_id) ON DELETE SET NULL,
    sender_name TEXT NOT NULL CHECK (char_length(trim(sender_name)) BETWEEN 1 AND 60),
    sender_role TEXT NOT NULL DEFAULT 'user' CHECK (sender_role IN ('user', 'admin')),
    content TEXT NOT NULL CHECK (char_length(content) <= 2000),
    reply_to_id UUID REFERENCES public.chat_public_messages(id) ON DELETE SET NULL,
    reply_preview_sender TEXT,
    reply_preview_text TEXT,
    is_announcement BOOLEAN NOT NULL DEFAULT FALSE,
    is_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    pinned_at TIMESTAMPTZ,
    is_edited BOOLEAN NOT NULL DEFAULT FALSE,
    edited_at TIMESTAMPTZ,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,
    deleted_by_role TEXT CHECK (deleted_by_role IS NULL OR deleted_by_role IN ('user', 'admin')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Immutable 48-hour expiry anchored strictly to original creation timestamp.
    -- Unpinning a message NEVER restarts this timestamp.
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '48 hours')
);

CREATE INDEX IF NOT EXISTS idx_chat_public_messages_created
    ON public.chat_public_messages (created_at DESC);

CREATE INDEX IF NOT EXISTS idx_chat_public_messages_expiry
    ON public.chat_public_messages (expires_at)
    WHERE is_pinned = FALSE;

CREATE INDEX IF NOT EXISTS idx_chat_public_messages_pinned
    ON public.chat_public_messages (is_pinned, pinned_at DESC)
    WHERE is_pinned = TRUE;

-- 3. Private Conversations (1:1 isolated thread between each CTECS user and Admin)
CREATE TABLE IF NOT EXISTS public.chat_private_conversations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_installation_id UUID NOT NULL UNIQUE
        REFERENCES public.chat_users(installation_id) ON DELETE CASCADE,
    user_display_name TEXT NOT NULL CHECK (char_length(trim(user_display_name)) BETWEEN 1 AND 60),
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'in_progress', 'resolved')),
    is_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    pinned_at TIMESTAMPTZ,
    unread_by_user INTEGER NOT NULL DEFAULT 0 CHECK (unread_by_user >= 0),
    unread_by_admin INTEGER NOT NULL DEFAULT 0 CHECK (unread_by_admin >= 0),
    last_message_preview TEXT,
    last_message_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_chat_private_conversations_last_msg
    ON public.chat_private_conversations (is_pinned DESC, last_message_at DESC);

CREATE INDEX IF NOT EXISTS idx_chat_private_conversations_status
    ON public.chat_private_conversations (status, unread_by_admin DESC);

-- 4. Private Messages (Strictly scoped to conversation owner and authenticated Admin)
CREATE TABLE IF NOT EXISTS public.chat_private_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    client_message_id UUID UNIQUE,
    conversation_id UUID NOT NULL
        REFERENCES public.chat_private_conversations(id) ON DELETE CASCADE,
    sender_installation_id UUID,
    sender_name TEXT NOT NULL CHECK (char_length(trim(sender_name)) BETWEEN 1 AND 60),
    sender_role TEXT NOT NULL CHECK (sender_role IN ('user', 'admin')),
    content TEXT NOT NULL CHECK (char_length(content) <= 2000),
    reply_to_id UUID REFERENCES public.chat_private_messages(id) ON DELETE SET NULL,
    reply_preview_sender TEXT,
    reply_preview_text TEXT,
    is_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    pinned_at TIMESTAMPTZ,
    is_edited BOOLEAN NOT NULL DEFAULT FALSE,
    edited_at TIMESTAMPTZ,
    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,
    deleted_by_role TEXT CHECK (deleted_by_role IS NULL OR deleted_by_role IN ('user', 'admin')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    -- Immutable 48-hour expiry anchored strictly to original creation timestamp.
    -- Unpinning a message or conversation NEVER restarts this timestamp.
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '48 hours')
);

CREATE INDEX IF NOT EXISTS idx_chat_private_messages_conv_created
    ON public.chat_private_messages (conversation_id, created_at ASC);

CREATE INDEX IF NOT EXISTS idx_chat_private_messages_expiry
    ON public.chat_private_messages (expires_at)
    WHERE is_pinned = FALSE;

-- 5. Chat Attachments (Deleted automatically along with parent messages & storage objects)
CREATE TABLE IF NOT EXISTS public.chat_attachments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    scope TEXT NOT NULL CHECK (scope IN ('public', 'private')),
    public_message_id UUID REFERENCES public.chat_public_messages(id) ON DELETE CASCADE,
    private_message_id UUID REFERENCES public.chat_private_messages(id) ON DELETE CASCADE,
    storage_bucket TEXT NOT NULL DEFAULT 'chat-attachments',
    storage_path TEXT NOT NULL UNIQUE,
    file_name TEXT NOT NULL,
    mime_type TEXT NOT NULL,
    size_bytes INTEGER NOT NULL DEFAULT 0 CHECK (size_bytes >= 0 AND size_bytes <= 5242880),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '48 hours'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_chat_attachment_parent CHECK (
        (scope = 'public' AND public_message_id IS NOT NULL AND private_message_id IS NULL) OR
        (scope = 'private' AND private_message_id IS NOT NULL AND public_message_id IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS idx_chat_attachments_public_msg
    ON public.chat_attachments (public_message_id) WHERE public_message_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_chat_attachments_private_msg
    ON public.chat_attachments (private_message_id) WHERE private_message_id IS NOT NULL;

-- 6. Chat Reports & Moderation (Spam / Abuse Reporting)
CREATE TABLE IF NOT EXISTS public.chat_reports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    scope TEXT NOT NULL CHECK (scope IN ('public', 'private')),
    message_id UUID NOT NULL,
    reporter_installation_id UUID NOT NULL
        REFERENCES public.chat_users(installation_id) ON DELETE CASCADE,
    reason TEXT NOT NULL CHECK (char_length(trim(reason)) BETWEEN 3 AND 400),
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'reviewed', 'dismissed', 'actioned')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    resolved_at TIMESTAMPTZ,
    CONSTRAINT uq_chat_report_per_user_message UNIQUE (message_id, reporter_installation_id)
);

CREATE INDEX IF NOT EXISTS idx_chat_reports_status_created
    ON public.chat_reports (status, created_at DESC);

-- Private Storage Bucket for Chat Attachments (non-public; served only via short-lived signed URLs)
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.tables
        WHERE table_schema = 'storage' AND table_name = 'buckets'
    ) THEN
        INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
        VALUES (
            'chat-attachments',
            'chat-attachments',
            FALSE,
            5242880,
            ARRAY['image/jpeg', 'image/png', 'image/webp', 'application/pdf', 'text/plain']
        )
        ON CONFLICT (id) DO NOTHING;
    END IF;
END $$;

-- 7. Automatic 48-Hour Server-Side Retention Purge Function
-- Protects pinned public messages, pinned private messages, and all messages inside pinned conversations.
-- Returns storage paths of removed attachments so the calling backend/cron deletes them from Storage.
CREATE OR REPLACE FUNCTION public.purge_expired_chat_data()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_storage_paths TEXT[] := ARRAY[]::TEXT[];
    v_deleted_public INTEGER := 0;
    v_deleted_private INTEGER := 0;
    v_deleted_conversations INTEGER := 0;
BEGIN
    -- Collect storage paths for all attachments tied to expiring unpinned messages
    SELECT COALESCE(ARRAY_AGG(a.storage_path), ARRAY[]::TEXT[])
    INTO v_storage_paths
    FROM public.chat_attachments a
    LEFT JOIN public.chat_public_messages pm ON a.public_message_id = pm.id
    LEFT JOIN public.chat_private_messages prm ON a.private_message_id = prm.id
    LEFT JOIN public.chat_private_conversations conv ON prm.conversation_id = conv.id
    WHERE
        (a.public_message_id IS NOT NULL AND pm.is_pinned = FALSE AND pm.expires_at <= NOW())
        OR
        (a.private_message_id IS NOT NULL AND prm.is_pinned = FALSE AND COALESCE(conv.is_pinned, FALSE) = FALSE AND prm.expires_at <= NOW());

    -- Permanently delete expired unpinned public messages (cascades chat_attachments)
    DELETE FROM public.chat_public_messages
    WHERE is_pinned = FALSE
      AND expires_at <= NOW();
    GET DIAGNOSTICS v_deleted_public = ROW_COUNT;

    -- Permanently delete expired unpinned private messages in unpinned conversations (cascades chat_attachments)
    DELETE FROM public.chat_private_messages m
    USING public.chat_private_conversations c
    WHERE m.conversation_id = c.id
      AND m.is_pinned = FALSE
      AND c.is_pinned = FALSE
      AND m.expires_at <= NOW();
    GET DIAGNOSTICS v_deleted_private = ROW_COUNT;

    -- Clean up reports pointing to permanently deleted messages
    DELETE FROM public.chat_reports r
    WHERE (r.scope = 'public' AND NOT EXISTS (SELECT 1 FROM public.chat_public_messages m WHERE m.id = r.message_id))
       OR (r.scope = 'private' AND NOT EXISTS (SELECT 1 FROM public.chat_private_messages m WHERE m.id = r.message_id));

    -- Remove empty unpinned private conversations whose messages have all expired (>48h inactive)
    DELETE FROM public.chat_private_conversations c
    WHERE c.is_pinned = FALSE
      AND NOT EXISTS (SELECT 1 FROM public.chat_private_messages m WHERE m.conversation_id = c.id)
      AND c.last_message_at <= (NOW() - INTERVAL '48 hours');
    GET DIAGNOSTICS v_deleted_conversations = ROW_COUNT;

    RETURN jsonb_build_object(
        'deleted_public_messages', v_deleted_public,
        'deleted_private_messages', v_deleted_private,
        'deleted_conversations', v_deleted_conversations,
        'deleted_storage_paths', to_jsonb(v_storage_paths),
        'purged_at', NOW()
    );
END;
$$;

-- Schedule pg_cron automatic hourly purge if pg_cron extension is enabled in the Supabase project
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_cron') THEN
        IF NOT EXISTS (SELECT 1 FROM cron.job WHERE jobname = 'ctecs_chat_48h_retention_purge') THEN
            PERFORM cron.schedule(
                'ctecs_chat_48h_retention_purge',
                '*/30 * * * *',
                'SELECT public.purge_expired_chat_data();'
            );
        END IF;
    END IF;
EXCEPTION WHEN OTHERS THEN
    -- Ignore if pg_cron is unavailable; GitHub Actions hourly schedule also invokes cleanup.
    NULL;
END $$;

-- Strict Row Level Security (RLS) on ALL chat tables
ALTER TABLE public.chat_users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_public_messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_private_conversations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_private_messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_attachments ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chat_reports ENABLE ROW LEVEL SECURITY;

-- Zero-trust default: revoke all direct anon & authenticated access.
-- All authorized reads/writes flow strictly through ctecs-chat and ctecs-admin Edge Functions.
REVOKE ALL ON TABLE public.chat_users FROM anon, authenticated;
REVOKE ALL ON TABLE public.chat_public_messages FROM anon, authenticated;
REVOKE ALL ON TABLE public.chat_private_conversations FROM anon, authenticated;
REVOKE ALL ON TABLE public.chat_private_messages FROM anon, authenticated;
REVOKE ALL ON TABLE public.chat_attachments FROM anon, authenticated;
REVOKE ALL ON TABLE public.chat_reports FROM anon, authenticated;

REVOKE ALL ON FUNCTION public.purge_expired_chat_data() FROM PUBLIC, anon, authenticated;
