-- =============================================================================
-- CTECS – Reset & Clear All Historical Installation Statistics (Start From Now Only)
-- Migration: 20261128000009_ctecs_reset_all_installation_stats_from_now.sql
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Persistent Installation Tracking Reset State Table
--    Stores the authoritative UTC timestamp ("reset_at") when all historical
--    installation statistics were cleared so only installations and updates
--    occurring from this point onward are tracked and displayed.
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.installation_tracking_state (
    state_key TEXT PRIMARY KEY DEFAULT 'global',
    reset_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    reset_by_admin_id UUID,
    reset_count INTEGER NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

ALTER TABLE public.installation_tracking_state ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.installation_tracking_state FROM anon, authenticated;
GRANT ALL ON TABLE public.installation_tracking_state TO service_role;

-- -----------------------------------------------------------------------------
-- 2. Record all existing installation_ids in deleted_installations tombstones
--    before wiping historical records so stale pre-reset installation IDs
--    are rejected with HTTP 410 (INSTALLATION_DELETED) or rotated on launch,
--    guaranteeing that pre-reset statistics never silently repopulate.
-- -----------------------------------------------------------------------------
INSERT INTO public.deleted_installations (
    installation_id,
    install_token_hash,
    device_manufacturer,
    device_model,
    app_version,
    release_channel,
    installation_source,
    deleted_at,
    reason
)
SELECT
    i.installation_id,
    i.install_token_hash,
    d.manufacturer,
    d.model,
    i.app_version,
    i.release_channel,
    i.installation_source,
    NOW(),
    'global_stats_reset'
FROM public.app_installations i
LEFT JOIN public.device_information d
    ON d.installation_id = i.installation_id
ON CONFLICT (installation_id) DO UPDATE SET
    deleted_at = EXCLUDED.deleted_at,
    reason = 'global_stats_reset';

-- -----------------------------------------------------------------------------
-- 3. Wipe 100% of historical installation statistics, device records,
--    location snapshots, and installation activity logs so stats start at 0
--    from now only.
-- -----------------------------------------------------------------------------
DELETE FROM public.device_locations;
DELETE FROM public.installation_activity;
DELETE FROM public.device_information;
DELETE FROM public.app_installations;

-- -----------------------------------------------------------------------------
-- 4. Record the fresh reset epoch timestamp ("Start From Now Only")
-- -----------------------------------------------------------------------------
INSERT INTO public.installation_tracking_state (
    state_key,
    reset_at,
    reset_count,
    updated_at
)
VALUES (
    'global',
    NOW(),
    1,
    NOW()
)
ON CONFLICT (state_key) DO UPDATE SET
    reset_at = NOW(),
    reset_count = public.installation_tracking_state.reset_count + 1,
    updated_at = NOW();
