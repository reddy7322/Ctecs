-- =============================================================================
-- CTECS Supabase Migration: Admin Passcode Reset & Emergency Unlock Procedures
-- Allows administrators to unlock their account and reset their admin passcode
-- directly from the Supabase SQL Editor or automated maintenance routines.
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 1. Helper function to immediately unlock an admin account and reset failed attempt count
CREATE OR REPLACE FUNCTION public.admin_unlock_account()
RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    UPDATE public.admin_accounts
    SET locked_until = NULL,
        failed_attempts = 0,
        updated_at = NOW()
    WHERE username = 'admin';

    IF NOT FOUND THEN
        RETURN 'Admin account not found.';
    END IF;

    RETURN 'Admin account unlocked successfully. Failed attempt counter reset.';
END;
$$;

-- 2. Helper function to reset the admin passcode to any new string directly in SQL
-- Stores the passcode as 'sha256:<hex>' which ctecs-admin Edge Function validates
-- and automatically re-hashes to full PBKDF2-SHA256 (210,000 iterations) on first login.
CREATE OR REPLACE FUNCTION public.admin_reset_passcode(p_new_passcode TEXT)
RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, extensions
AS $$
DECLARE
    cleaned_passcode TEXT;
    sha256_hash TEXT;
BEGIN
    cleaned_passcode := trim(COALESCE(p_new_passcode, ''));
    IF length(cleaned_passcode) < 6 THEN
        RAISE EXCEPTION 'New passcode must be at least 6 characters.';
    END IF;

    sha256_hash := 'sha256:' || encode(digest(cleaned_passcode, 'sha256'), 'hex');

    UPDATE public.admin_accounts
    SET passcode_hash = sha256_hash,
        must_change_passcode = FALSE,
        failed_attempts = 0,
        locked_until = NULL,
        passcode_changed_at = NOW(),
        updated_at = NOW()
    WHERE username = 'admin';

    IF NOT FOUND THEN
        INSERT INTO public.admin_accounts (
            username,
            passcode_hash,
            must_change_passcode,
            failed_attempts,
            locked_until,
            passcode_changed_at,
            created_at,
            updated_at
        ) VALUES (
            'admin',
            sha256_hash,
            FALSE,
            0,
            NULL,
            NOW(),
            NOW(),
            NOW()
        );
        RETURN 'Admin account created and passcode set successfully.';
    END IF;

    RETURN 'Admin passcode reset successfully and account unlocked.';
END;
$$;

-- 3. Helper function to allow the very next login attempt in the app to set the new admin passcode
CREATE OR REPLACE FUNCTION public.admin_allow_first_login_passcode()
RETURNS TEXT
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    UPDATE public.admin_accounts
    SET passcode_hash = 'RESET',
        must_change_passcode = TRUE,
        failed_attempts = 0,
        locked_until = NULL,
        updated_at = NOW()
    WHERE username = 'admin';

    IF NOT FOUND THEN
        INSERT INTO public.admin_accounts (
            username,
            passcode_hash,
            must_change_passcode,
            failed_attempts,
            locked_until,
            created_at,
            updated_at
        ) VALUES (
            'admin',
            'RESET',
            TRUE,
            0,
            NULL,
            NOW(),
            NOW()
        );
    END IF;

    RETURN 'Account reset to initial claim mode. Enter any 6+ character passcode in the CTECS app to set your new passcode.';
END;
$$;

REVOKE ALL ON FUNCTION public.admin_unlock_account() FROM anon, authenticated;
REVOKE ALL ON FUNCTION public.admin_reset_passcode(TEXT) FROM anon, authenticated;
REVOKE ALL ON FUNCTION public.admin_allow_first_login_passcode() FROM anon, authenticated;
