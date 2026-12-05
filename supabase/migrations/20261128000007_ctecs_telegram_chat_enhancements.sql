-- ============================================================================
-- CTECS Telegram-Style Chat Enhancements
-- Adds real server-backed read receipts (read_at), message forwarding metadata
-- (forwarded_from_sender), real-time typing status (chat_typing_status), and
-- expanded document attachment MIME types (KML/KMZ/ZIP).
-- Safe & idempotent to run repeatedly via `supabase db push --remote`.
-- ============================================================================

ALTER TABLE public.chat_private_messages
    ADD COLUMN IF NOT EXISTS read_at TIMESTAMPTZ;

ALTER TABLE public.chat_public_messages
    ADD COLUMN IF NOT EXISTS forwarded_from_sender TEXT;

ALTER TABLE public.chat_private_messages
    ADD COLUMN IF NOT EXISTS forwarded_from_sender TEXT;

CREATE TABLE IF NOT EXISTS public.chat_typing_status (
    typer_key TEXT PRIMARY KEY,
    scope TEXT NOT NULL CHECK (scope IN ('public', 'private')),
    conversation_id UUID REFERENCES public.chat_private_conversations(id) ON DELETE CASCADE,
    display_name TEXT NOT NULL,
    sender_role TEXT NOT NULL CHECK (sender_role IN ('user', 'admin')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_chat_typing_status_scope_updated
    ON public.chat_typing_status (scope, conversation_id, updated_at DESC);

ALTER TABLE public.chat_typing_status ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.chat_typing_status FROM anon, authenticated;

-- Expand allowed MIME types on private chat-attachments bucket to include KML/KMZ/ZIP
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.tables
        WHERE table_schema = 'storage' AND table_name = 'buckets'
    ) THEN
        UPDATE storage.buckets
        SET allowed_mime_types = ARRAY[
            'image/jpeg',
            'image/png',
            'image/webp',
            'application/pdf',
            'text/plain',
            'application/vnd.google-earth.kml+xml',
            'application/vnd.google-earth.kmz',
            'application/zip',
            'application/x-zip-compressed'
        ]
        WHERE id = 'chat-attachments';
    END IF;
EXCEPTION WHEN insufficient_privilege THEN
    NULL;
END $$;
