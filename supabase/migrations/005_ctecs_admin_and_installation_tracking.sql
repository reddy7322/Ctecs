-- Migration 005: CTECS Installation Tracking, Transparent Location & Admin Dashboard
-- Target Supabase Project: https://ytrolykqyjqwjwtifxmi.supabase.co
-- Security: Strict Row Level Security (RLS) enabled on all tables with zero anonymous
-- read/write policies. All client telemetry and admin operations flow exclusively through
-- validated Supabase Edge Functions (ctecs-telemetry and ctecs-admin).

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Release Channels (Published Stable & Beta releases from GitHub Actions)
-- Publishing a release updates this table ONLY and NEVER counts as an installation.
CREATE TABLE IF NOT EXISTS public.release_channels (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    channel TEXT NOT NULL CHECK (channel IN ('stable', 'beta')),
    version_name TEXT NOT NULL,
    version_code INTEGER NOT NULL DEFAULT 0 CHECK (version_code >= 0),
    tag_name TEXT NOT NULL,
    release_url TEXT,
    is_latest BOOLEAN NOT NULL DEFAULT TRUE,
    published_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_release_channels_channel_version UNIQUE (channel, version_name)
);

CREATE INDEX IF NOT EXISTS idx_release_channels_channel_latest
    ON public.release_channels (channel, is_latest, published_at DESC);

-- 2. App Installations (Unique random installation UUID; no IMEI/phone/ad IDs)
CREATE TABLE IF NOT EXISTS public.app_installations (
    installation_id UUID PRIMARY KEY,
    install_token_hash TEXT NOT NULL,
    app_version TEXT NOT NULL,
    app_version_code INTEGER NOT NULL DEFAULT 0 CHECK (app_version_code >= 0),
    release_channel TEXT NOT NULL CHECK (release_channel IN ('stable', 'beta')),
    previous_app_version TEXT,
    update_status TEXT NOT NULL DEFAULT 'up_to_date'
        CHECK (update_status IN ('new_install', 'up_to_date', 'update_available', 'updated', 'unknown')),
    installed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_active_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_updated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_installations_channel_active
    ON public.app_installations (release_channel, last_active_at DESC);

CREATE INDEX IF NOT EXISTS idx_app_installations_installed_at
    ON public.app_installations (installed_at DESC);

CREATE INDEX IF NOT EXISTS idx_app_installations_version_channel
    ON public.app_installations (release_channel, app_version);

-- 3. Device Information (Non-invasive hardware/OS metadata linked 1:1 to installation)
CREATE TABLE IF NOT EXISTS public.device_information (
    installation_id UUID PRIMARY KEY
        REFERENCES public.app_installations(installation_id) ON DELETE CASCADE,
    manufacturer TEXT NOT NULL DEFAULT 'Unknown',
    model TEXT NOT NULL DEFAULT 'Unknown',
    android_version TEXT NOT NULL DEFAULT 'Unknown',
    android_sdk_int INTEGER CHECK (android_sdk_int IS NULL OR android_sdk_int > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_device_information_manufacturer_model
    ON public.device_information (manufacturer, model);

-- 4. Installation Activity (Append-only deduplicated telemetry events for safe offline retries)
CREATE TABLE IF NOT EXISTS public.installation_activity (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_id UUID UNIQUE,
    installation_id UUID NOT NULL
        REFERENCES public.app_installations(installation_id) ON DELETE CASCADE,
    event_type TEXT NOT NULL
        CHECK (event_type IN ('install', 'active', 'upgrade', 'channel_change', 'location_opt_in', 'location_deleted')),
    app_version TEXT NOT NULL,
    release_channel TEXT NOT NULL CHECK (release_channel IN ('stable', 'beta')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_installation_activity_installation_occurred
    ON public.installation_activity (installation_id, occurred_at DESC);

CREATE INDEX IF NOT EXISTS idx_installation_activity_occurred_at
    ON public.installation_activity (occurred_at DESC);

-- 5. Device Locations (Optional, transparent permission-based foreground/on-demand location)
-- Never populated without explicit user consent & OS permission; supports retention & deletion.
CREATE TABLE IF NOT EXISTS public.device_locations (
    installation_id UUID PRIMARY KEY
        REFERENCES public.app_installations(installation_id) ON DELETE CASCADE,
    latitude DOUBLE PRECISION NOT NULL CHECK (latitude >= -90.0 AND latitude <= 90.0),
    longitude DOUBLE PRECISION NOT NULL CHECK (longitude >= -180.0 AND longitude <= 180.0),
    approximate_location TEXT,
    accuracy_meters REAL CHECK (accuracy_meters IS NULL OR accuracy_meters >= 0),
    location_captured_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    retention_days INTEGER NOT NULL DEFAULT 30 CHECK (retention_days >= 1 AND retention_days <= 365),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '30 days'),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_device_locations_expires_at
    ON public.device_locations (expires_at);

-- 6. Admin Accounts (Server-side PBKDF2-SHA256 hashed credentials; never stored in plaintext)
CREATE TABLE IF NOT EXISTS public.admin_accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username TEXT NOT NULL UNIQUE DEFAULT 'admin',
    passcode_hash TEXT NOT NULL,
    must_change_passcode BOOLEAN NOT NULL DEFAULT TRUE,
    failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_attempts >= 0),
    locked_until TIMESTAMPTZ,
    passcode_changed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 7. Admin Sessions (Server-side expiring & revocable bearer sessions; SHA-256 token hash only)
CREATE TABLE IF NOT EXISTS public.admin_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_id UUID NOT NULL
        REFERENCES public.admin_accounts(id) ON DELETE CASCADE,
    token_hash TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    last_used_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_admin_sessions_token_hash
    ON public.admin_sessions (token_hash)
    WHERE revoked_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_admin_sessions_expires_at
    ON public.admin_sessions (expires_at);

-- Retention & Session Housekeeping Helper Functions (invoked server-side only)
CREATE OR REPLACE FUNCTION public.purge_expired_device_locations()
RETURNS INTEGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    deleted_count INTEGER;
BEGIN
    DELETE FROM public.device_locations
    WHERE expires_at <= NOW();
    GET DIAGNOSTICS deleted_count = ROW_COUNT;
    RETURN deleted_count;
END;
$$;

CREATE OR REPLACE FUNCTION public.purge_expired_admin_sessions()
RETURNS INTEGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    deleted_count INTEGER;
BEGIN
    DELETE FROM public.admin_sessions
    WHERE expires_at <= NOW() OR revoked_at IS NOT NULL;
    GET DIAGNOSTICS deleted_count = ROW_COUNT;
    RETURN deleted_count;
END;
$$;

-- Strict Row Level Security (RLS) on ALL sensitive tables
ALTER TABLE public.release_channels ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_installations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.device_information ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.installation_activity ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.device_locations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_sessions ENABLE ROW LEVEL SECURITY;

-- Deny all direct anon and authenticated table access (zero-trust default).
-- All reads/writes MUST pass through validated Edge Functions using server-side credentials.
REVOKE ALL ON TABLE public.release_channels FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_installations FROM anon, authenticated;
REVOKE ALL ON TABLE public.device_information FROM anon, authenticated;
REVOKE ALL ON TABLE public.installation_activity FROM anon, authenticated;
REVOKE ALL ON TABLE public.device_locations FROM anon, authenticated;
REVOKE ALL ON TABLE public.admin_accounts FROM anon, authenticated;
REVOKE ALL ON TABLE public.admin_sessions FROM anon, authenticated;

REVOKE ALL ON FUNCTION public.purge_expired_device_locations() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.purge_expired_admin_sessions() FROM PUBLIC, anon, authenticated;
