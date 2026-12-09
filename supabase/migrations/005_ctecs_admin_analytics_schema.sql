-- ============================================================================
-- CTECS Production Admin Dashboard & Anonymous Device/Location Analytics Schema
-- Migration: 005_ctecs_admin_analytics_schema.sql
--
-- Security Architecture:
-- - Zero user registration or accounts for normal CTECS users.
-- - Zero admin user accounts or plaintext passcodes in database tables.
-- - Passcode validation uses CTECS_ADMIN_PASSCODE strictly inside Edge Functions.
-- - All tables enable strict Row Level Security (RLS) with default-deny for
--   anon/authenticated roles; privileged reads/writes execute exclusively inside
--   validated server-side Edge Functions using SUPABASE_SECRET_KEY.
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ----------------------------------------------------------------------------
-- 1. admin_sessions (hashed opaque bearer tokens + sliding inactivity expiry)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.admin_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    token_hash TEXT NOT NULL UNIQUE,
    client_fingerprint TEXT NOT NULL DEFAULT 'unknown',
    device_label TEXT NOT NULL DEFAULT 'CTECS Android',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_activity_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    absolute_expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ NULL
);

CREATE INDEX IF NOT EXISTS idx_admin_sessions_token_hash ON public.admin_sessions (token_hash);
CREATE INDEX IF NOT EXISTS idx_admin_sessions_expires_at ON public.admin_sessions (expires_at);

-- Server-side brute-force protection & temporary lockout tracking
CREATE TABLE IF NOT EXISTS public.admin_login_attempts (
    client_key TEXT PRIMARY KEY,
    failed_count INTEGER NOT NULL DEFAULT 0,
    first_failed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_failed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    locked_until TIMESTAMPTZ NULL
);

-- Configurable retention policies for analytics & location data
CREATE TABLE IF NOT EXISTS public.admin_retention_config (
    id SMALLINT PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    analytics_retention_days INTEGER NOT NULL DEFAULT 180 CHECK (analytics_retention_days BETWEEN 7 AND 1095),
    location_retention_days INTEGER NOT NULL DEFAULT 90 CHECK (location_retention_days BETWEEN 7 AND 365),
    error_log_retention_days INTEGER NOT NULL DEFAULT 90 CHECK (error_log_retention_days BETWEEN 7 AND 365),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO public.admin_retention_config (id, analytics_retention_days, location_retention_days, error_log_retention_days)
VALUES (1, 180, 90, 90)
ON CONFLICT (id) DO NOTHING;

-- ----------------------------------------------------------------------------
-- 2. app_installations (anonymous installation registry — Stable & Beta separate)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_installations (
    installation_id TEXT PRIMARY KEY,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    build_number INTEGER NOT NULL CHECK (build_number >= 0),
    first_installed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_active_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_sync_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    installation_status TEXT NOT NULL DEFAULT 'ACTIVE'
        CHECK (installation_status IN ('ACTIVE', 'INACTIVE', 'POTENTIALLY_UNINSTALLED', 'SYNC_PENDING')),
    android_version TEXT NOT NULL DEFAULT 'Unknown',
    android_api_level INTEGER NOT NULL DEFAULT 0,
    device_manufacturer TEXT NOT NULL DEFAULT 'Unknown',
    device_brand TEXT NOT NULL DEFAULT 'Unknown',
    device_model TEXT NOT NULL DEFAULT 'Unknown',
    cpu_architecture TEXT NOT NULL DEFAULT 'Unknown',
    screen_resolution_category TEXT NOT NULL DEFAULT 'Standard',
    update_available BOOLEAN NOT NULL DEFAULT FALSE,
    location_permission_status TEXT NOT NULL DEFAULT 'LOCATION_NOT_UPDATED'
        CHECK (location_permission_status IN (
            'LOCATION_ENABLED',
            'LOCATION_PERMISSION_DENIED',
            'LOCATION_UNAVAILABLE',
            'LOCATION_NOT_UPDATED'
        )),
    approx_country TEXT NULL,
    approx_state TEXT NULL,
    approx_city TEXT NULL,
    last_location_updated_at TIMESTAMPTZ NULL,
    session_count INTEGER NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_installations_channel ON public.app_installations (app_channel);
CREATE INDEX IF NOT EXISTS idx_app_installations_status ON public.app_installations (installation_status);
CREATE INDEX IF NOT EXISTS idx_app_installations_last_active ON public.app_installations (last_active_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_installations_first_installed ON public.app_installations (first_installed_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_installations_version ON public.app_installations (app_version, build_number);
CREATE INDEX IF NOT EXISTS idx_app_installations_device ON public.app_installations (device_manufacturer, device_model);
CREATE INDEX IF NOT EXISTS idx_app_installations_android ON public.app_installations (android_version);
CREATE INDEX IF NOT EXISTS idx_app_installations_region ON public.app_installations (approx_country, approx_state, approx_city);

-- ----------------------------------------------------------------------------
-- 3. app_sessions (foreground session history per anonymous installation)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    installation_id TEXT NOT NULL REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    build_number INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    ended_at TIMESTAMPTZ NULL,
    duration_seconds INTEGER NOT NULL DEFAULT 0 CHECK (duration_seconds >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_sessions_installation ON public.app_sessions (installation_id, started_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_sessions_started_at ON public.app_sessions (started_at DESC);

-- ----------------------------------------------------------------------------
-- 4. app_events (privacy-safe feature usage & lifecycle events only)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    installation_id TEXT NOT NULL REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    build_number INTEGER NOT NULL DEFAULT 0,
    event_name TEXT NOT NULL,
    feature_area TEXT NOT NULL DEFAULT 'general',
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    client_timestamp TIMESTAMPTZ NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_events_installation ON public.app_events (installation_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_events_created_at ON public.app_events (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_events_feature ON public.app_events (feature_area, event_name);

-- ----------------------------------------------------------------------------
-- 5. device_analytics (normalized hardware & OS telemetry snapshot per install)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.device_analytics (
    installation_id TEXT PRIMARY KEY REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    device_manufacturer TEXT NOT NULL,
    device_brand TEXT NOT NULL,
    device_model TEXT NOT NULL,
    android_version TEXT NOT NULL,
    android_api_level INTEGER NOT NULL DEFAULT 0,
    cpu_architecture TEXT NOT NULL DEFAULT 'Unknown',
    screen_resolution_category TEXT NOT NULL DEFAULT 'Standard',
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    build_number INTEGER NOT NULL DEFAULT 0,
    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_active_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_device_analytics_mfg_model ON public.device_analytics (device_manufacturer, device_model);
CREATE INDEX IF NOT EXISTS idx_device_analytics_android ON public.device_analytics (android_version, android_api_level);
CREATE INDEX IF NOT EXISTS idx_device_analytics_channel ON public.device_analytics (app_channel);

-- ----------------------------------------------------------------------------
-- 6. installation_locations (permission-based coarse location analytics)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.installation_locations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    installation_id TEXT NOT NULL REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    permission_status TEXT NOT NULL CHECK (permission_status IN (
        'LOCATION_ENABLED',
        'LOCATION_PERMISSION_DENIED',
        'LOCATION_UNAVAILABLE',
        'LOCATION_NOT_UPDATED'
    )),
    country TEXT NULL,
    state_region TEXT NULL,
    city_district TEXT NULL,
    -- Coarse coordinates rounded to ~1.1km precision by default
    approx_latitude DOUBLE PRECISION NULL,
    approx_longitude DOUBLE PRECISION NULL,
    location_accuracy_meters REAL NULL,
    captured_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_installation_locations_install ON public.installation_locations (installation_id, captured_at DESC);
CREATE INDEX IF NOT EXISTS idx_installation_locations_geo ON public.installation_locations (country, state_region, city_district);
CREATE INDEX IF NOT EXISTS idx_installation_locations_channel ON public.installation_locations (app_channel);
CREATE INDEX IF NOT EXISTS idx_installation_locations_captured ON public.installation_locations (captured_at DESC);

-- ----------------------------------------------------------------------------
-- 7. app_releases (canonical Stable & Beta release catalog updated by CI)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_releases (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    version_name TEXT NOT NULL,
    build_number INTEGER NOT NULL CHECK (build_number >= 0),
    release_tag TEXT NOT NULL,
    release_title TEXT NOT NULL DEFAULT '',
    is_latest BOOLEAN NOT NULL DEFAULT FALSE,
    released_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (app_channel, version_name, build_number)
);

CREATE INDEX IF NOT EXISTS idx_app_releases_channel_latest ON public.app_releases (app_channel, is_latest, released_at DESC);

-- ----------------------------------------------------------------------------
-- 8. app_version_history (per-installation upgrade & adoption audit trail)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_version_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    installation_id TEXT NOT NULL REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    previous_version TEXT NULL,
    previous_build_number INTEGER NULL,
    new_version TEXT NOT NULL,
    new_build_number INTEGER NOT NULL,
    detected_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_version_history_install ON public.app_version_history (installation_id, detected_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_version_history_channel ON public.app_version_history (app_channel, new_version);

-- ----------------------------------------------------------------------------
-- 9. app_analytics_daily (server-aggregated daily rollups per channel)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_analytics_daily (
    metric_date DATE NOT NULL,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    total_installations INTEGER NOT NULL DEFAULT 0,
    active_installations INTEGER NOT NULL DEFAULT 0,
    new_installations INTEGER NOT NULL DEFAULT 0,
    returning_installations INTEGER NOT NULL DEFAULT 0,
    location_enabled_installations INTEGER NOT NULL DEFAULT 0,
    error_count INTEGER NOT NULL DEFAULT 0,
    crash_count INTEGER NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (metric_date, app_channel)
);

-- ----------------------------------------------------------------------------
-- 10. app_error_logs (sanitized non-PII errors & crashes for health monitoring)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.app_error_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    installation_id TEXT NOT NULL REFERENCES public.app_installations (installation_id) ON DELETE CASCADE,
    app_channel TEXT NOT NULL CHECK (app_channel IN ('stable', 'beta')),
    app_version TEXT NOT NULL,
    build_number INTEGER NOT NULL DEFAULT 0,
    severity TEXT NOT NULL DEFAULT 'ERROR' CHECK (severity IN ('WARNING', 'ERROR', 'CRASH')),
    error_type TEXT NOT NULL,
    error_message TEXT NOT NULL,
    stack_summary TEXT NULL,
    device_model TEXT NOT NULL DEFAULT 'Unknown',
    android_version TEXT NOT NULL DEFAULT 'Unknown',
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_app_error_logs_created ON public.app_error_logs (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_app_error_logs_channel ON public.app_error_logs (app_channel, severity);
CREATE INDEX IF NOT EXISTS idx_app_error_logs_install ON public.app_error_logs (installation_id);

-- ----------------------------------------------------------------------------
-- 11. admin_audit_logs (immutable log of every admin login & sensitive access)
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.admin_audit_logs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    session_id UUID NULL REFERENCES public.admin_sessions (id) ON DELETE SET NULL,
    action TEXT NOT NULL,
    target_resource TEXT NULL,
    client_fingerprint TEXT NOT NULL DEFAULT 'unknown',
    details JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_created ON public.admin_audit_logs (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_logs_action ON public.admin_audit_logs (action);

-- ============================================================================
-- Strict Row Level Security (RLS)
-- Default-deny for anon & authenticated roles. Only service_role (Edge Functions
-- authenticated via SUPABASE_SECRET_KEY) may access these tables.
-- ============================================================================
ALTER TABLE public.admin_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_login_attempts ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_retention_config ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_installations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.device_analytics ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.installation_locations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_releases ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_version_history ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_analytics_daily ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_error_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_audit_logs ENABLE ROW LEVEL SECURITY;

-- Explicitly revoke direct table privileges from anon/authenticated roles
REVOKE ALL ON TABLE public.admin_sessions FROM anon, authenticated;
REVOKE ALL ON TABLE public.admin_login_attempts FROM anon, authenticated;
REVOKE ALL ON TABLE public.admin_retention_config FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_installations FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_sessions FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_events FROM anon, authenticated;
REVOKE ALL ON TABLE public.device_analytics FROM anon, authenticated;
REVOKE ALL ON TABLE public.installation_locations FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_releases FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_version_history FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_analytics_daily FROM anon, authenticated;
REVOKE ALL ON TABLE public.app_error_logs FROM anon, authenticated;
REVOKE ALL ON TABLE public.admin_audit_logs FROM anon, authenticated;

-- ============================================================================
-- Server-Side Maintenance Functions (invoked exclusively by service_role)
-- ============================================================================

-- Recompute non-destructive installation statuses:
-- ACTIVE (seen <= 7d), INACTIVE (8-30d), POTENTIALLY_UNINSTALLED (>30d).
-- Never marks an uninstall as confirmed solely from inactivity.
CREATE OR REPLACE FUNCTION public.ctecs_refresh_installation_statuses()
RETURNS INTEGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    updated_rows INTEGER := 0;
BEGIN
    UPDATE public.app_installations
    SET installation_status = CASE
            WHEN last_active_at >= NOW() - INTERVAL '7 days' THEN 'ACTIVE'
            WHEN last_active_at >= NOW() - INTERVAL '30 days' THEN 'INACTIVE'
            ELSE 'POTENTIALLY_UNINSTALLED'
        END,
        updated_at = NOW()
    WHERE installation_status <> 'SYNC_PENDING'
      AND installation_status IS DISTINCT FROM CASE
            WHEN last_active_at >= NOW() - INTERVAL '7 days' THEN 'ACTIVE'
            WHEN last_active_at >= NOW() - INTERVAL '30 days' THEN 'INACTIVE'
            ELSE 'POTENTIALLY_UNINSTALLED'
        END;
    GET DIAGNOSTICS updated_rows = ROW_COUNT;
    RETURN updated_rows;
END;
$$;

-- Apply configured analytics & location retention policies safely
CREATE OR REPLACE FUNCTION public.ctecs_apply_retention_policies()
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    cfg public.admin_retention_config%ROWTYPE;
    deleted_events INTEGER := 0;
    deleted_sessions INTEGER := 0;
    deleted_locations INTEGER := 0;
    deleted_errors INTEGER := 0;
    deleted_admin_sessions INTEGER := 0;
BEGIN
    SELECT * INTO cfg FROM public.admin_retention_config WHERE id = 1;

    DELETE FROM public.app_events
    WHERE created_at < NOW() - make_interval(days => COALESCE(cfg.analytics_retention_days, 180));
    GET DIAGNOSTICS deleted_events = ROW_COUNT;

    DELETE FROM public.app_sessions
    WHERE started_at < NOW() - make_interval(days => COALESCE(cfg.analytics_retention_days, 180));
    GET DIAGNOSTICS deleted_sessions = ROW_COUNT;

    DELETE FROM public.installation_locations
    WHERE captured_at < NOW() - make_interval(days => COALESCE(cfg.location_retention_days, 90));
    GET DIAGNOSTICS deleted_locations = ROW_COUNT;

    DELETE FROM public.app_error_logs
    WHERE created_at < NOW() - make_interval(days => COALESCE(cfg.error_log_retention_days, 90));
    GET DIAGNOSTICS deleted_errors = ROW_COUNT;

    DELETE FROM public.admin_sessions
    WHERE expires_at < NOW() - INTERVAL '1 day' OR revoked_at < NOW() - INTERVAL '7 days';
    GET DIAGNOSTICS deleted_admin_sessions = ROW_COUNT;

    RETURN jsonb_build_object(
        'deleted_events', deleted_events,
        'deleted_sessions', deleted_sessions,
        'deleted_locations', deleted_locations,
        'deleted_errors', deleted_errors,
        'deleted_admin_sessions', deleted_admin_sessions,
        'executed_at', NOW()
    );
END;
$$;

-- Refresh today's daily analytics rollup per channel
CREATE OR REPLACE FUNCTION public.ctecs_refresh_daily_analytics(p_date DATE DEFAULT CURRENT_DATE)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    INSERT INTO public.app_analytics_daily (
        metric_date,
        app_channel,
        total_installations,
        active_installations,
        new_installations,
        returning_installations,
        location_enabled_installations,
        error_count,
        crash_count,
        updated_at
    )
    SELECT
        p_date,
        ch.app_channel,
        COALESCE((SELECT COUNT(*) FROM public.app_installations i WHERE i.app_channel = ch.app_channel), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_installations i WHERE i.app_channel = ch.app_channel AND i.last_active_at::date = p_date), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_installations i WHERE i.app_channel = ch.app_channel AND i.first_installed_at::date = p_date), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_installations i WHERE i.app_channel = ch.app_channel AND i.last_active_at::date = p_date AND i.first_installed_at::date < p_date), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_installations i WHERE i.app_channel = ch.app_channel AND i.location_permission_status = 'LOCATION_ENABLED'), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_error_logs e WHERE e.app_channel = ch.app_channel AND e.created_at::date = p_date AND e.severity = 'ERROR'), 0),
        COALESCE((SELECT COUNT(*) FROM public.app_error_logs e WHERE e.app_channel = ch.app_channel AND e.created_at::date = p_date AND e.severity = 'CRASH'), 0),
        NOW()
    FROM (VALUES ('stable'), ('beta')) AS ch(app_channel)
    ON CONFLICT (metric_date, app_channel) DO UPDATE SET
        total_installations = EXCLUDED.total_installations,
        active_installations = EXCLUDED.active_installations,
        new_installations = EXCLUDED.new_installations,
        returning_installations = EXCLUDED.returning_installations,
        location_enabled_installations = EXCLUDED.location_enabled_installations,
        error_count = EXCLUDED.error_count,
        crash_count = EXCLUDED.crash_count,
        updated_at = NOW();
END;
$$;

REVOKE ALL ON FUNCTION public.ctecs_refresh_installation_statuses() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.ctecs_apply_retention_policies() FROM PUBLIC, anon, authenticated;
REVOKE ALL ON FUNCTION public.ctecs_refresh_daily_analytics(DATE) FROM PUBLIC, anon, authenticated;
