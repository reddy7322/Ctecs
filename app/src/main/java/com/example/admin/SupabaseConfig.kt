package com.example.admin

import com.example.BuildConfig

/**
 * Public Supabase client configuration injected via Secrets Gradle Plugin (.env / AI Studio Secrets).
 *
 * Security invariants:
 * - Only non-privileged public values (SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY) are read here.
 * - Privileged backend secret keys and administrator passcodes are strictly excluded from Android builds.
 */
object SupabaseConfig {
    private const val DEFAULT_PROJECT_URL = "https://ytrolykqyjqwjwtifxmi.supabase.co"
    private const val DEFAULT_PUBLISHABLE_KEY = "sb_publishable_b_zpOWPQSOPMtXDlaN3g7A_Ov5MElxg"
    private const val PLACEHOLDER_KEY = "YOUR_SUPABASE_PUBLISHABLE_KEY"

    val projectUrl: String
        get() {
            val raw = runCatching { BuildConfig.SUPABASE_URL }.getOrDefault("").trim()
            return if (raw.startsWith("https://")) raw.trimEnd('/') else DEFAULT_PROJECT_URL
        }

    val publishableKey: String
        get() {
            val raw = runCatching { BuildConfig.SUPABASE_PUBLISHABLE_KEY }.getOrDefault("").trim()
            return if (raw.isBlank() || raw.equals(PLACEHOLDER_KEY, ignoreCase = true)) {
                DEFAULT_PUBLISHABLE_KEY
            } else {
                raw
            }
        }

    val isConfigured: Boolean
        get() = projectUrl.startsWith("https://") && publishableKey.isNotBlank()

    val telemetryFunctionUrl: String
        get() = "$projectUrl/functions/v1/ctecs-telemetry"

    val adminFunctionUrl: String
        get() = "$projectUrl/functions/v1/ctecs-admin"

    val chatFunctionUrl: String
        get() = "$projectUrl/functions/v1/ctecs-chat"
}
