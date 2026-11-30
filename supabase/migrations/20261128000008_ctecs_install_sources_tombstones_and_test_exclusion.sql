-- =============================================================================
-- CTECS – Complete Installation & Update Tracking, Testing Device Exclusion
-- and Admin Device Deletion
-- Migration: 20261128000008_ctecs_install_sources_tombstones_and_test_exclusion.sql
-- =============================================================================

-- -----------------------------------------------------------------------------
-- 1. Extend app_installations with installation source & update history tracking
-- -----------------------------------------------------------------------------
ALTER TABLE public.app_installations
    ADD COLUMN IF NOT EXISTS installation_source TEXT NOT NULL DEFAULT 'Unknown / Sideloaded',
    ADD COLUMN IF NOT EXISTS previous_installation_source TEXT,
    ADD COLUMN IF NOT EXISTS installer_package TEXT,
    ADD COLUMN IF NOT EXISTS previous_app_version_code INTEGER,
    ADD COLUMN IF NOT EXISTS update_count INTEGER NOT NULL DEFAULT 0 CHECK (update_count >= 0),
    ADD COLUMN IF NOT EXISTS update_history JSONB NOT NULL DEFAULT '[]'::jsonb,
    ADD COLUMN IF NOT EXISTS is_testing_device BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX IF NOT EXISTS idx_app_installations_source
    ON public.app_installations (installation_source);

CREATE INDEX IF NOT EXISTS idx_app_installations_testing
    ON public.app_installations (is_testing_device);

-- -----------------------------------------------------------------------------
-- 2. Extend device_information with physical device & build environment metadata
-- -----------------------------------------------------------------------------
ALTER TABLE public.device_information
    ADD COLUMN IF NOT EXISTS brand TEXT NOT NULL DEFAULT 'Unknown',
    ADD COLUMN IF NOT EXISTS device TEXT NOT NULL DEFAULT 'Unknown',
    ADD COLUMN IF NOT EXISTS product TEXT NOT NULL DEFAULT 'Unknown',
    ADD COLUMN IF NOT EXISTS hardware TEXT NOT NULL DEFAULT 'Unknown',
    ADD COLUMN IF NOT EXISTS is_physical_device BOOLEAN NOT NULL DEFAULT TRUE;

-- -----------------------------------------------------------------------------
-- 3. Extend installation_activity with source & previous version tracking
-- -----------------------------------------------------------------------------
ALTER TABLE public.installation_activity
    ADD COLUMN IF NOT EXISTS installation_source TEXT,
    ADD COLUMN IF NOT EXISTS previous_app_version TEXT;

-- -----------------------------------------------------------------------------
-- 4. Deleted Installations Tombstone Table
--    Prevents admin-deleted installation IDs from automatically reappearing
--    via background synchronization while allowing genuine fresh reinstalls
--    (which generate a brand-new installation_id UUID).
-- -----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS public.deleted_installations (
    installation_id UUID PRIMARY KEY,
    install_token_hash TEXT,
    device_manufacturer TEXT,
    device_model TEXT,
    app_version TEXT,
    release_channel TEXT,
    installation_source TEXT,
    deleted_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_by_admin_id UUID,
    reason TEXT NOT NULL DEFAULT 'admin_deleted'
);

CREATE INDEX IF NOT EXISTS idx_deleted_installations_deleted_at
    ON public.deleted_installations (deleted_at DESC);

ALTER TABLE public.deleted_installations ENABLE ROW LEVEL SECURITY;

REVOKE ALL ON TABLE public.deleted_installations FROM anon, authenticated;
GRANT ALL ON TABLE public.deleted_installations TO service_role;

-- -----------------------------------------------------------------------------
-- 5. Clean up any existing testing / emulator records (Robolectric, sdk_gphone,
--    Android SDK emulators) so they are permanently excluded from statistics
-- -----------------------------------------------------------------------------
DELETE FROM public.app_installations
WHERE is_testing_device = TRUE
   OR installation_id IN (
       SELECT d.installation_id
       FROM public.device_information d
       WHERE LOWER(COALESCE(d.manufacturer, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.model, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.brand, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.device, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.product, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.hardware, '')) LIKE '%robolectric%'
          OR LOWER(COALESCE(d.model, '')) LIKE '%sdk_gphone%'
          OR LOWER(COALESCE(d.model, '')) LIKE '%google_sdk%'
          OR LOWER(COALESCE(d.model, '')) LIKE '%android sdk built for%'
          OR LOWER(COALESCE(d.model, '')) = 'emulator'
          OR LOWER(COALESCE(d.product, '')) LIKE '%sdk_gphone%'
          OR LOWER(COALESCE(d.product, '')) IN ('sdk', 'sdk_x86', 'google_sdk', 'vbox86p', 'emulator', 'simulator')
          OR LOWER(COALESCE(d.hardware, '')) IN ('goldfish', 'ranchu', 'vbox86')
          OR LOWER(COALESCE(d.manufacturer, '')) = 'genymotion'
          OR d.is_physical_device = FALSE
   );
