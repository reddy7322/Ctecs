package com.example.network

import java.net.URI
import java.util.Locale

/**
 * Centralized configuration for the official CTECS Cloudflare Worker origin.
 *
 * All Worker-backed links (official website, Settings Share button, tracking endpoints,
 * and Worker download/release references) derive from [BASE_URL] so the host is defined
 * in exactly one place with HTTPS enforced and no duplicate slashes.
 */
object CtecsWorkerConfig {

    const val SCHEME = "https"
    const val HOST = "app.ctecs.workers.dev"
    const val BASE_URL = "https://app.ctecs.workers.dev/"

    // Tracking endpoints (used by WorkerTrackingClient)
    const val PATH_TRACK_INSTALL = "api/track/install"
    const val PATH_TRACK_DEVICE = "api/track/device"
    const val PATH_PING = "api/ping"
    const val PATH_STATS = "api/stats"
    const val PATH_DEVICES = "api/devices"

    // Download & release endpoints (documented Worker paths)
    const val PATH_STABLE = "stable"
    const val PATH_DOWNLOAD = "download"
    const val PATH_RELEASES = "api/releases"
    const val PATH_WHATS_NEW = "api/whats-new"

    val TRACK_INSTALL_URL: String = resolveUrl(PATH_TRACK_INSTALL)
    val TRACK_DEVICE_URL: String = resolveUrl(PATH_TRACK_DEVICE)
    val PING_URL: String = resolveUrl(PATH_PING)
    val STATS_URL: String = resolveUrl(PATH_STATS)
    val DEVICES_API_URL: String = resolveUrl(PATH_DEVICES)

    val STABLE_DOWNLOAD_URL: String = resolveUrl(PATH_STABLE)
    val DOWNLOAD_URL: String = resolveUrl(PATH_DOWNLOAD)
    val RELEASES_API_URL: String = resolveUrl(PATH_RELEASES)
    val WHATS_NEW_API_URL: String = resolveUrl(PATH_WHATS_NEW)

    /**
     * Resolves a relative endpoint [path] against [BASE_URL] while preventing double slashes
     * and rejecting scheme-relative or absolute cross-origin overrides.
     */
    fun resolveUrl(path: String): String {
        val trimmed = path.trim()
        if (trimmed.isEmpty() || trimmed == "/") return BASE_URL
        require(!trimmed.contains("://") && !trimmed.startsWith("//")) {
            "Expected a relative Worker path, got: $trimmed"
        }
        val normalizedBase = BASE_URL.trimEnd('/')
        val normalizedPath = trimmed.trimStart('/')
        return "$normalizedBase/$normalizedPath"
    }

    /**
     * Verifies that [rawUrl] uses HTTPS and points strictly to [HOST].
     */
    fun isOfficialWorkerUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            SCHEME.equals(uri.scheme, ignoreCase = true) &&
                HOST.equals(uri.host, ignoreCase = true) &&
                uri.userInfo == null
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Returns true when [rawUrl] points to the exact official host (case-insensitive)
     * using an explicit HTTPS scheme.
     */
    fun matchesOfficialPath(rawUrl: String, expectedPath: String): Boolean {
        if (!isOfficialWorkerUrl(rawUrl)) return false
        return try {
            val actualPath = (URI(rawUrl.trim()).path ?: "").trimEnd('/').lowercase(Locale.ROOT)
            val targetPath = "/${expectedPath.trim().trimStart('/').trimEnd('/')}".lowercase(Locale.ROOT)
            actualPath == targetPath
        } catch (_: Exception) {
            false
        }
    }
}
