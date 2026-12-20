package com.example.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.example.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class AppReleaseChannel(val key: String, val label: String) {
    STABLE("stable", "Stable"),
    BETA("beta", "Beta");

    companion object {
        fun fromKey(raw: String?): AppReleaseChannel? = when (raw?.trim()?.lowercase(Locale.ROOT)) {
            "beta" -> BETA
            "stable" -> STABLE
            else -> null
        }

        fun current(): AppReleaseChannel {
            val buildChannel = try {
                BuildConfig.BUILD_CHANNEL
            } catch (_: Throwable) {
                "stable"
            }
            val versionName = BuildConfig.VERSION_NAME
            return if (buildChannel.equals("beta", ignoreCase = true) ||
                versionName.contains("beta", ignoreCase = true)
            ) {
                BETA
            } else {
                STABLE
            }
        }
    }
}

/**
 * Full Semantic Version 2.0 representation supporting:
 * - Major, minor, patch (plus arbitrary extra numeric core segments)
 * - Numeric & alphanumeric prerelease tokens (e.g. 1.0.40-beta.11 > 1.0.40-beta.10 > 1.0.40-beta.9)
 * - Stable > prerelease precedence for equal base versions (1.0.40 > 1.0.40-beta.11)
 * - Optional leading 'v'/'V' and optional '+build' metadata
 */
data class ParsedVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val isBeta: Boolean,
    val betaRev: Int,
    val isPrerelease: Boolean = isBeta,
    val prereleaseTokens: List<String> = if (isBeta) listOf("beta", betaRev.toString()) else emptyList(),
    val extraCoreParts: List<Int> = emptyList(),
    val buildMetadata: String = ""
) : Comparable<ParsedVersion> {

    private fun coreParts(): List<Int> = listOf(major, minor, patch) + extraCoreParts

    override fun compareTo(other: ParsedVersion): Int {
        val leftCore = this.coreParts()
        val rightCore = other.coreParts()
        val maxCore = maxOf(leftCore.size, rightCore.size)
        for (i in 0 until maxCore) {
            val l = leftCore.getOrElse(i) { 0 }
            val r = rightCore.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }

        val leftPre = this.isPrerelease || this.isBeta
        val rightPre = other.isPrerelease || other.isBeta

        // Equal base version: stable release > prerelease
        if (!leftPre && !rightPre) return 0
        if (!leftPre && rightPre) return 1
        if (leftPre && !rightPre) return -1

        // Both are prereleases: compare token by token per SemVer 2.0 (numeric tokens numerically)
        val leftTokens = this.prereleaseTokens.ifEmpty {
            if (this.isBeta) listOf("beta", this.betaRev.toString()) else emptyList()
        }
        val rightTokens = other.prereleaseTokens.ifEmpty {
            if (other.isBeta) listOf("beta", other.betaRev.toString()) else emptyList()
        }

        val minLen = minOf(leftTokens.size, rightTokens.size)
        for (i in 0 until minLen) {
            val lt = leftTokens[i]
            val rt = rightTokens[i]
            val lNum = lt.toLongOrNull()
            val rNum = rt.toLongOrNull()
            val cmp = when {
                lNum != null && rNum != null -> lNum.compareTo(rNum)
                lNum != null -> -1 // SemVer 2.0: numeric identifiers have lower precedence than non-numeric
                rNum != null -> 1
                else -> lt.lowercase(Locale.ROOT).compareTo(rt.lowercase(Locale.ROOT))
            }
            if (cmp != 0) return cmp
        }
        if (leftTokens.size != rightTokens.size) {
            return leftTokens.size.compareTo(rightTokens.size)
        }
        return this.betaRev.compareTo(other.betaRev)
    }
}

enum class InstallLaunchResult {
    LAUNCHED_INSTALLER,
    REQUIRES_UNKNOWN_SOURCES_PERMISSION,
    FILE_MISSING,
    LAUNCH_FAILED
}

/**
 * Lightweight abstraction for HTTP responses so the updater can be tested deterministically
 * across all 12 GitHub API, pagination, ETag/304, rate-limit, retry, and error scenarios.
 */
data class UpdateHttpResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap()
) {
    val isSuccessful: Boolean get() = code in 200..299
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

fun interface UpdateHttpTransport {
    fun get(url: String, headers: Map<String, String>): UpdateHttpResponse
}

fun interface ApkCompatibilityValidator {
    fun validate(apkFile: File, expectedApkSize: Long, installedVersionCode: Int): ApkValidationResult
}

class AppUpdateManager(
    private val context: Context,
    private val httpTransportOverride: UpdateHttpTransport? = null,
    private val installedVersionNameProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val installedVersionCodeProvider: () -> Int = { BuildConfig.VERSION_CODE },
    private val installedBuildChannelProvider: () -> AppReleaseChannel = { AppReleaseChannel.current() },
    private val supportedAbisProvider: () -> Array<String> = { Build.SUPPORTED_ABIS ?: emptyArray() },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val retryDelayMs: Long = 1_500L,
    private val maxNetworkRetries: Int = 2,
    private val maxAssetRetries: Int = 2,
    private val apkValidatorOverride: ApkCompatibilityValidator? = null,
    private val apkArchiveInfoProvider: ((File, Int) -> PackageInfo?)? = null
) {

    companion object {
        private const val LOG_TAG = "CtecsUpdater"
        const val GITHUB_REPO = "reddy7322/Ctecs"
        const val CHANGELOG_RAW_URL = "https://raw.githubusercontent.com/$GITHUB_REPO/main/changelog.json"
        const val RELEASES_LIST_URL = "https://api.github.com/repos/$GITHUB_REPO/releases?per_page=100"
        const val LATEST_STABLE_API_URL = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"
        const val REPO_URL = "https://github.com/$GITHUB_REPO"
        const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12 hours
        const val CACHE_TTL_MS = 10L * 60L * 1000L // 10 minutes soft cache TTL
        const val MAX_RELEASE_PAGES = 10

        private const val UPDATE_PREFS_NAME = "ctecs_update_check_prefs"
        private const val KEY_PREFERRED_CHANNEL = "preferred_update_channel"
        private const val KEY_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
        // Beta-channel paginated releases cache keys (NEVER read or written by Stable builds)
        private const val KEY_RELEASES_ETAG = "releases_etag"
        private const val KEY_RELEASES_LAST_MODIFIED = "releases_last_modified"
        private const val KEY_CACHED_RELEASES_JSON = "cached_releases_json_v2"
        private const val KEY_CACHE_SAVED_AT_MS = "cached_releases_saved_at_ms"
        private const val KEY_CACHE_APP_VERSION_SIG = "cached_releases_app_version_sig"
        // Dedicated Stable-only cache keys (strictly isolated from Beta cache)
        private const val KEY_STABLE_RELEASE_ETAG = "stable_latest_etag"
        private const val KEY_STABLE_RELEASE_LAST_MODIFIED = "stable_latest_last_modified"
        private const val KEY_STABLE_CACHED_RELEASE_JSON = "stable_latest_release_json_v1"
        private const val KEY_STABLE_CACHE_SAVED_AT_MS = "stable_latest_cache_saved_at_ms"
        private const val KEY_STABLE_CACHE_APP_VERSION_SIG = "stable_latest_app_version_sig"
        private const val KEY_LAST_CHECK_FAILED = "last_update_check_failed"
        private const val KEY_LAST_VALID_RELEASE_PREFIX = "last_valid_release_v2_"
        private const val KEY_ACKNOWLEDGED_UPDATE_KEY = "acknowledged_update_version_key"
        private const val KEY_REJECTED_INCOMPATIBLE_TAGS = "rejected_incompatible_release_tags_v1"
        private const val KEY_REJECTED_TAGS_APP_SIG = "rejected_incompatible_tags_app_sig"

        private val SEMVER_VALIDATION_REGEX = Regex("""^\d+\.\d+(?:\.\d+)?(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$""")
        private val PRERELEASE_TOKEN_SPLIT_REGEX = Regex("""(?<=\D)(?=\d)|(?<=\d)(?=\D)""")
        private val LINK_NEXT_REGEX = Regex("""<([^>]+)>;\s*rel="next"""")
        private val BODY_VERSION_CODE_REGEX = Regex(
            """(?i)\b(?:version\s*code|versionCode|build\s*(?:number|code)?)\s*[:=#-]?\s*(\d{3,10})\b"""
        )
        private val SHA256_BODY_REGEX = Regex(
            """(?i)\bsha-?256(?:\s+checksum|\s+hash|\s+digest)?\s*[:=#-]?\s*`?([0-9a-f]{64})`?"""
        )
        private val SHA256_HEX_REGEX = Regex("""(?i)\b([0-9a-f]{64})\b""")

        private val ALLOWED_APK_HOSTS = setOf(
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun parseVersion(raw: String): ParsedVersion {
            val cleanedFull = raw.trim().removePrefix("v").removePrefix("V").trim()
            if (cleanedFull.isBlank()) {
                return ParsedVersion(0, 0, 0, isBeta = false, betaRev = 0, isPrerelease = false)
            }

            val withoutBuild = cleanedFull.substringBefore("+").trim()
            val buildMetadata = cleanedFull.substringAfter("+", "").trim()

            // Split core vs prerelease on the first '-'
            val dashIndex = withoutBuild.indexOf('-')
            val basePart: String
            val rawPrePart: String
            if (dashIndex >= 0) {
                basePart = withoutBuild.substring(0, dashIndex).trim()
                rawPrePart = withoutBuild.substring(dashIndex + 1).trim()
            } else {
                // Handle compact forms without hyphen like "1.0.40beta11" or "1.0.40rc2"
                val alphaStart = withoutBuild.indexOfFirst { it.isLetter() }
                if (alphaStart > 0) {
                    basePart = withoutBuild.substring(0, alphaStart).trimEnd('.', '_')
                    rawPrePart = withoutBuild.substring(alphaStart).trim()
                } else {
                    basePart = withoutBuild
                    rawPrePart = ""
                }
            }

            val coreDigits = basePart.split(".")
                .mapNotNull { seg ->
                    seg.trim().takeWhile { it.isDigit() }.toIntOrNull()
                }
            val major = coreDigits.getOrElse(0) { 0 }
            val minor = coreDigits.getOrElse(1) { 0 }
            val patch = coreDigits.getOrElse(2) { 0 }
            val extraCore = if (coreDigits.size > 3) coreDigits.drop(3) else emptyList()

            val preTokens = if (rawPrePart.isNotBlank()) {
                rawPrePart
                    .split('.', '-', '_')
                    .flatMap { part ->
                        if (part.isBlank()) emptyList()
                        else PRERELEASE_TOKEN_SPLIT_REGEX.split(part).filter { it.isNotBlank() }
                    }
            } else {
                emptyList()
            }

            val isPrerelease = preTokens.isNotEmpty()
            val isBeta = rawPrePart.contains("beta", ignoreCase = true) ||
                cleanedFull.contains("beta", ignoreCase = true)

            var betaRev = 0
            if (isBeta) {
                val betaTokenIdx = preTokens.indexOfFirst { it.equals("beta", ignoreCase = true) }
                betaRev = if (betaTokenIdx >= 0 && betaTokenIdx + 1 < preTokens.size) {
                    preTokens[betaTokenIdx + 1].toIntOrNull() ?: 1
                } else {
                    val betaIdx = withoutBuild.indexOf("beta", ignoreCase = true)
                    if (betaIdx != -1) {
                        val afterBeta = withoutBuild.substring(betaIdx + 4).trimStart('.', '-', '_')
                        afterBeta.takeWhile { it.isDigit() }.toIntOrNull() ?: 1
                    } else {
                        1
                    }
                }
            }

            return ParsedVersion(
                major = major,
                minor = minor,
                patch = patch,
                isBeta = isBeta,
                betaRev = betaRev,
                isPrerelease = isPrerelease,
                prereleaseTokens = preTokens,
                extraCoreParts = extraCore,
                buildMetadata = buildMetadata
            )
        }

        /**
         * Semantic version comparator supporting full SemVer 2.0 & multi-digit beta sequences.
         * Returns true if remoteVersion > currentVersion.
         * e.g. "1.0.40-beta.11" > "1.0.40-beta.10" > "1.0.40-beta.9", "1.0.40" > "1.0.40-beta.11"
         */
        fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
            return try {
                parseVersion(remoteVersion) > parseVersion(currentVersion)
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Primary Android update eligibility check combining:
         * - Channel isolation (Stable NEVER gets Beta; Stable NEVER downgrades to Beta)
         * - VersionCode primary check (when reliable remoteVersionCode is available)
         * - Semantic VersionName validation
         *
         * Returns a Pair(isEligible, diagnosticReason).
         * If `isIncompatibleCode` is true, the release is newer semantically but has an incompatible lower versionCode.
         */
        data class EligibilityDecision(
            val isEligible: Boolean,
            val isIncompatibleVersionCode: Boolean = false,
            val requiresApkVersionVerification: Boolean = false,
            val reason: String
        )

        fun evaluateUpdateEligibility(
            installedVersionName: String,
            installedVersionCode: Int,
            installedChannel: AppReleaseChannel,
            targetChannel: AppReleaseChannel,
            remoteVersionName: String,
            remoteVersionCode: Int?,
            remoteIsPrerelease: Boolean
        ): EligibilityDecision {
            // 1. Strict channel classification guard
            if (targetChannel == AppReleaseChannel.STABLE && remoteIsPrerelease) {
                return EligibilityDecision(
                    isEligible = false,
                    reason = "Rejected prerelease '$remoteVersionName' on Stable channel"
                )
            }
            if (targetChannel == AppReleaseChannel.BETA && !remoteIsPrerelease) {
                return EligibilityDecision(
                    isEligible = false,
                    reason = "Ignored non-prerelease '$remoteVersionName' while checking Beta channel"
                )
            }

            // 2. Never downgrade a Stable installation to a Beta build automatically
            if (installedChannel == AppReleaseChannel.STABLE && remoteIsPrerelease) {
                val installedParsed = parseVersion(installedVersionName)
                val remoteParsed = parseVersion(remoteVersionName)
                if (remoteParsed <= installedParsed) {
                    return EligibilityDecision(
                        isEligible = false,
                        reason = "Blocked automatic downgrade from Stable $installedVersionName to Beta $remoteVersionName"
                    )
                }
            }

            val remoteParsed = parseVersion(remoteVersionName)
            val installedParsed = parseVersion(installedVersionName)
            val semverCompare = remoteParsed.compareTo(installedParsed)

            // 3. Primary Android versionCode eligibility check when reliable remoteVersionCode is provided.
            // A higher versionName must NEVER override a lower or equal versionCode.
            if (installedVersionCode > 1 && remoteVersionCode != null && remoteVersionCode > 0) {
                if (remoteVersionCode < installedVersionCode) {
                    return EligibilityDecision(
                        isEligible = false,
                        isIncompatibleVersionCode = semverCompare > 0,
                        reason = "Remote versionCode ($remoteVersionCode) < installed ($installedVersionCode); Android would reject downgrade"
                    )
                }
                if (remoteVersionCode == installedVersionCode) {
                    return EligibilityDecision(
                        isEligible = false,
                        isIncompatibleVersionCode = false,
                        reason = "Remote versionCode ($remoteVersionCode) equals installed ($installedVersionCode); not an update"
                    )
                }
                // remoteVersionCode > installedVersionCode: validate with parsed versionName
                if (semverCompare < 0) {
                    return EligibilityDecision(
                        isEligible = false,
                        reason = "Remote versionName ($remoteVersionName) is older than installed ($installedVersionName) despite higher versionCode ($remoteVersionCode)"
                    )
                }
                return EligibilityDecision(
                    isEligible = true,
                    reason = "Eligible: versionCode $remoteVersionCode > $installedVersionCode and semver $remoteVersionName >= $installedVersionName"
                )
            }

            // 4. Safe fallback when remote versionCode metadata is missing in GitHub release body:
            // Never assume compatibility — require strict post-download APK versionCode & signature verification.
            return if (semverCompare > 0) {
                EligibilityDecision(
                    isEligible = true,
                    requiresApkVersionVerification = true,
                    reason = "Candidate by semver ($remoteVersionName > $installedVersionName); requires APK versionCode verification"
                )
            } else if (semverCompare == 0) {
                EligibilityDecision(
                    isEligible = false,
                    reason = "Up to date: $remoteVersionName == $installedVersionName"
                )
            } else {
                EligibilityDecision(
                    isEligible = false,
                    reason = "Remote $remoteVersionName < installed $installedVersionName"
                )
            }
        }

        fun normalizeVersion(raw: String): String {
            return raw.trim().removePrefix("v").removePrefix("V").trim()
        }

        fun canonicalVersionKey(raw: String): String {
            val cleaned = normalizeVersion(raw)
            if (cleaned.isBlank()) return ""
            return try {
                val parsed = parseVersion(cleaned)
                val core = (listOf(parsed.major, parsed.minor, parsed.patch) + parsed.extraCoreParts)
                    .joinToString(".")
                when {
                    parsed.isBeta -> "$core-beta.${parsed.betaRev}"
                    parsed.isPrerelease && parsed.prereleaseTokens.isNotEmpty() ->
                        "$core-${parsed.prereleaseTokens.joinToString(".")}"
                    else -> core
                }
            } catch (_: Exception) {
                cleaned.lowercase(Locale.ROOT)
            }
        }

        fun versionsMatch(v1: String, v2: String): Boolean {
            val k1 = canonicalVersionKey(v1)
            val k2 = canonicalVersionKey(v2)
            return k1.isNotBlank() && k1 == k2
        }

        fun formatReleaseDate(publishedAtIso: String): String {
            val raw = publishedAtIso.trim()
            if (raw.isBlank()) return ""
            val formatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
            return try {
                OffsetDateTime.parse(raw)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDate()
                    .format(formatter)
            } catch (_: Exception) {
                try {
                    Instant.parse(raw)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate()
                        .format(formatter)
                } catch (_: Exception) {
                    try {
                        LocalDate.parse(raw.take(10)).format(formatter)
                    } catch (_: Exception) {
                        raw.take(10)
                    }
                }
            }
        }

        fun isPrereleaseGitHubRelease(rel: JSONObject): Boolean {
            if (rel.optBoolean("prerelease", false)) return true
            val tag = rel.optString("tag_name", "")
            val name = rel.optString("name", "")
            val parsed = parseVersion(tag.ifBlank { name })
            return parsed.isPrerelease ||
                tag.contains("beta", ignoreCase = true) ||
                name.contains("beta", ignoreCase = true) ||
                tag.contains("alpha", ignoreCase = true) ||
                tag.contains("-rc", ignoreCase = true)
        }

        fun isStableGitHubRelease(rel: JSONObject): Boolean {
            if (rel.optBoolean("draft", false)) return false
            if (isPrereleaseGitHubRelease(rel)) return false
            val tag = rel.optString("tag_name", "")
            val name = rel.optString("name", "")
            return tag.isNotBlank() || name.isNotBlank()
        }

        fun extractNextPageUrl(linkHeader: String?): String? {
            if (linkHeader.isNullOrBlank()) return null
            return LINK_NEXT_REGEX.find(linkHeader)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        }

        fun extractRemoteVersionCode(rel: JSONObject): Int? {
            val direct = rel.optInt("version_code", -1)
            if (direct > 0) return direct
            val body = rel.optString("body", "")
            val name = rel.optString("name", "")
            val match = BODY_VERSION_CODE_REGEX.find("$name\n$body")
            return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }
        }

        fun normalizeSha256(raw: String?): String? {
            val cleaned = raw?.trim()?.removePrefix("sha256:")?.removePrefix("SHA256:")?.trim()
                ?.lowercase(Locale.ROOT).orEmpty()
            return cleaned.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        }

        fun extractSha256FromReleaseBody(body: String?): String? {
            if (body.isNullOrBlank()) return null
            return SHA256_BODY_REGEX.find(body)?.groupValues?.getOrNull(1)?.let { normalizeSha256(it) }
        }

        fun parseSha256FromText(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            return SHA256_HEX_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { normalizeSha256(it) }
        }

        fun selectSha256AssetUrl(rel: JSONObject, apkAssetName: String?): String? {
            val assetsArray = rel.optJSONArray("assets") ?: return null
            val lowerApk = apkAssetName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            var fallbackUrl: String? = null
            for (i in 0 until assetsArray.length()) {
                val asset = assetsArray.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val lower = name.lowercase(Locale.ROOT)
                if (!lower.endsWith(".sha256") && !lower.endsWith(".sha256sum") && !lower.contains("sha256")) continue
                val url = asset.optString("browser_download_url", "").trim()
                if (!url.startsWith("https://", ignoreCase = true)) continue
                val uri = try { Uri.parse(url) } catch (_: Exception) { continue }
                val host = uri.host?.lowercase(Locale.ROOT) ?: continue
                if (host !in ALLOWED_APK_HOSTS) continue
                if (host == "github.com" && !(uri.path ?: "").startsWith("/$GITHUB_REPO/releases/download/", ignoreCase = true)) {
                    continue
                }
                if (lowerApk.isNotBlank() && lower.contains(lowerApk)) return url
                if (fallbackUrl == null) fallbackUrl = url
            }
            return fallbackUrl
        }

        fun computeFileSha256(file: File): String? {
            if (!file.exists() || !file.canRead()) return null
            return try {
                val md = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(32 * 1024)
                FileInputStream(file).use { input ->
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        md.update(buffer, 0, read)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Validates that an APK download URL belongs strictly to the official CTECS GitHub repository.
         * Never accepts HTTP URLs or APKs hosted on unrelated repositories or third-party domains.
         */
        fun isValidOfficialApkDownloadUrl(rawUrl: String): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) return false
            val uri = try {
                Uri.parse(trimmed)
            } catch (_: Exception) {
                return false
            }
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            if (host !in ALLOWED_APK_HOSTS) return false
            val path = uri.path ?: return false
            return when (host) {
                "github.com" -> path.startsWith("/$GITHUB_REPO/releases/download/", ignoreCase = true)
                "api.github.com" -> path.startsWith("/repos/$GITHUB_REPO/releases/assets/", ignoreCase = true)
                else -> path.contains(".apk", ignoreCase = true) ||
                    path.contains("github-production-release-asset", ignoreCase = true)
            }
        }

        /**
         * Selects the best compatible APK asset from a GitHub release using:
         * - Strict `.apk` suffix and official repository URL verification
         * - Non-zero size and completed upload state verification
         * - Project naming convention (`Ctecs-` / `CTECS-`) & tag/channel alignment
         * - Device ABI compatibility (universal + matching ABI; rejects conflicting ABIs)
         */
        fun selectBestCompatibleApkAsset(
            rel: JSONObject,
            targetChannel: AppReleaseChannel,
            supportedAbis: Array<String>
        ): ApkAssetCandidate? {
            val assetsArray = rel.optJSONArray("assets") ?: return null
            val releaseTag = rel.optString("tag_name", "").trim()
            val normalizedAbis = supportedAbis.map { it.lowercase(Locale.ROOT) }
            val knownAbiMarkers = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            val candidates = mutableListOf<ApkAssetCandidate>()

            for (i in 0 until assetsArray.length()) {
                val asset = assetsArray.optJSONObject(i) ?: continue
                val assetName = asset.optString("name", "").trim()
                if (!assetName.endsWith(".apk", ignoreCase = true)) continue

                val assetState = asset.optString("state", "uploaded").trim()
                if (assetState.isNotBlank() && !assetState.equals("uploaded", ignoreCase = true)) continue

                val downloadUrl = asset.optString("browser_download_url", "").trim()
                if (!isValidOfficialApkDownloadUrl(downloadUrl)) continue

                val hasSizeField = asset.has("size") && !asset.isNull("size")
                val sizeBytes = asset.optLong("size", 0L)
                // If GitHub reports an explicit 0-byte size, upload is incomplete or broken
                if (hasSizeField && sizeBytes <= 0L) continue

                val lowerName = assetName.lowercase(Locale.ROOT)
                val contentType = asset.optString("content_type", "").trim()

                // Architecture compatibility check
                val matchedAbi = knownAbiMarkers.firstOrNull { lowerName.contains(it) }
                if (matchedAbi != null && normalizedAbis.isNotEmpty() && matchedAbi !in normalizedAbis) {
                    // Explicitly built for an incompatible CPU architecture
                    continue
                }

                var score = 0
                // Prefer official CTECS naming conventions
                if (lowerName.startsWith("ctecs")) score += 40
                if (releaseTag.isNotBlank() && lowerName.contains(releaseTag.lowercase(Locale.ROOT))) score += 30
                val isBetaAsset = lowerName.contains("beta")
                if (targetChannel == AppReleaseChannel.BETA && isBetaAsset) score += 20
                if (targetChannel == AppReleaseChannel.STABLE && !isBetaAsset) score += 20

                // Prefer exact primary device ABI or universal APK
                val primaryAbi = normalizedAbis.firstOrNull()
                when {
                    matchedAbi != null && matchedAbi == primaryAbi -> score += 25
                    matchedAbi == null || lowerName.contains("universal") -> score += 18
                    else -> score += 10
                }
                // Avoid debug APKs when a release APK is present
                if (lowerName.contains("debug")) score -= 35
                if (lowerName.contains("unsigned")) score -= 40

                val rawDigest = if (asset.has("digest") && !asset.isNull("digest")) {
                    asset.optString("digest", "")
                } else ""
                candidates.add(
                    ApkAssetCandidate(
                        name = assetName,
                        downloadUrl = downloadUrl,
                        sizeBytes = sizeBytes,
                        state = assetState,
                        contentType = contentType,
                        score = score,
                        digestSha256 = normalizeSha256(rawDigest)
                    )
                )
            }

            return candidates.maxByOrNull { it.score }
        }

        fun parseSingleStableReleaseJsonObject(
            rel: JSONObject,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            if (!isStableGitHubRelease(rel)) return null
            val tagName = if (rel.isNull("tag_name")) "" else rel.optString("tag_name", "").trim()
            val versionName = normalizeVersion(tagName)
            if (versionName.isBlank()) return null
            val rawName = if (rel.isNull("name")) "" else rel.optString("name", "").trim()
            val releaseName = rawName.ifBlank { "CTECS v$versionName" }
            val rawBody = if (rel.isNull("body")) "" else rel.optString("body", "").trim()
            val publishedAt = if (rel.isNull("published_at")) "" else rel.optString("published_at", "").trim()
            val htmlUrl = if (rel.isNull("html_url")) REPO_URL else rel.optString("html_url", REPO_URL).trim()
            val structured = WhatsNewManager.parseStructuredReleaseNotes(rawBody)

            return StableReleaseNoteEntry(
                versionName = versionName,
                tagName = tagName.ifBlank { "v$versionName" },
                releaseName = releaseName,
                publishedAt = publishedAt,
                formattedDate = formatReleaseDate(publishedAt),
                rawNotes = rawBody,
                newFeatures = structured.newFeatures,
                improvements = structured.improvements,
                bugFixes = structured.bugFixes,
                htmlUrl = htmlUrl,
                fetchedAtMs = fetchedAtMs
            )
        }

        fun parseStableReleasesJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): List<StableReleaseNoteEntry> {
            val releasesArray = JSONArray(bodyStr)
            val result = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()
            for (i in 0 until releasesArray.length()) {
                val rel = releasesArray.optJSONObject(i) ?: continue
                val entry = parseSingleStableReleaseJsonObject(rel, fetchedAtMs) ?: continue
                val key = canonicalVersionKey(entry.versionName).ifBlank { entry.versionName.lowercase(Locale.ROOT) }
                if (seenKeys.add(key)) {
                    result.add(entry)
                }
            }
            return result
                .sortedWith { a, b ->
                    val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                    if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
                }
                .take(WhatsNewManager.MAX_STABLE_RELEASES)
        }

        fun parseSingleStableReleaseJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            return parseSingleStableReleaseJsonObject(JSONObject(bodyStr), fetchedAtMs)
        }

        fun toStableReleaseNoteEntry(
            releaseInfo: AppReleaseInfo,
            fetchedAtMs: Long = System.currentTimeMillis()
        ): StableReleaseNoteEntry? {
            if (releaseInfo.isBeta || !releaseInfo.channel.equals("stable", ignoreCase = true)) {
                return null
            }
            val versionName = normalizeVersion(
                releaseInfo.versionName.ifBlank { releaseInfo.tagName }
            )
            if (versionName.isBlank()) return null
            val rawNotes = releaseInfo.releaseNotes.trim()
            val structured = WhatsNewManager.parseStructuredReleaseNotes(rawNotes)
            return StableReleaseNoteEntry(
                versionName = versionName,
                tagName = releaseInfo.tagName.ifBlank { "v$versionName" },
                releaseName = releaseInfo.releaseName.ifBlank { "CTECS v$versionName" },
                publishedAt = releaseInfo.publishedAt,
                formattedDate = formatReleaseDate(releaseInfo.publishedAt),
                rawNotes = rawNotes,
                newFeatures = structured.newFeatures,
                improvements = structured.improvements,
                bugFixes = structured.bugFixes,
                htmlUrl = releaseInfo.htmlUrl,
                fetchedAtMs = fetchedAtMs,
                releaseType = if (releaseInfo.isBeta) "beta" else "stable",
                categories = releaseInfo.changelogCategories,
                sourceStatus = releaseInfo.changelogSourceStatus
            )
        }

        fun isValidSemanticVersion(raw: String): Boolean {
            val normalized = normalizeVersion(raw)
            return normalized.isNotBlank() && SEMVER_VALIDATION_REGEX.matches(normalized)
        }

        fun parseChangelogJson(
            bodyStr: String,
            fetchedAtMs: Long = System.currentTimeMillis(),
            sourceStatus: ChangelogSourceStatus = ChangelogSourceStatus.LIVE,
            includeBeta: Boolean = true
        ): List<StableReleaseNoteEntry> {
            val trimmed = bodyStr.trim()
            if (trimmed.isBlank()) throw IllegalArgumentException("Empty changelog JSON")
            val root = JSONObject(trimmed)
            val appName = root.optString("app", "").trim()
            if (appName.isNotBlank() && !appName.equals("CTECS", ignoreCase = true)) {
                throw IllegalArgumentException("Unexpected changelog app identifier: $appName")
            }

            val buckets = mutableListOf<Pair<String?, JSONArray>>()
            root.optJSONObject("stable")?.optJSONArray("releases")?.let { buckets.add("stable" to it) }
            if (includeBeta) {
                root.optJSONObject("beta")?.optJSONArray("releases")?.let { buckets.add("beta" to it) }
            }
            if (buckets.isEmpty()) {
                val legacyReleases = root.optJSONArray("releases")
                    ?: throw IllegalArgumentException("Missing 'stable' or 'releases' array in changelog.json")
                buckets.add(null to legacyReleases)
            }

            val result = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()

            for ((forcedChannel, releasesArray) in buckets) {
                for (i in 0 until releasesArray.length()) {
                    val relObj = releasesArray.optJSONObject(i) ?: continue
                    val rawVersion = relObj.optString("version", "").trim()
                    val versionName = normalizeVersion(rawVersion)
                    if (!isValidSemanticVersion(versionName)) continue

                    val rawType = forcedChannel
                        ?: relObj.optString("channel", "").trim().ifBlank {
                            relObj.optString("release_type", "").trim()
                        }.lowercase(Locale.ROOT)
                    val releaseType = when {
                        rawType == "beta" || rawType == "stable" -> rawType
                        versionName.contains("beta", ignoreCase = true) -> "beta"
                        else -> "stable"
                    }
                    if (!includeBeta && (releaseType == "beta" || versionName.contains("beta", ignoreCase = true))) {
                        continue
                    }

                    val canonicalVer = canonicalVersionKey(versionName).ifBlank { versionName.lowercase(Locale.ROOT) }
                    val key = "$releaseType|$canonicalVer"
                    if (!seenKeys.add(key)) continue

                    val releaseDate = relObj.optString("date", "").trim().ifBlank {
                        relObj.optString("release_date", "").trim()
                    }
                    val buildNumber = relObj.optString("build", "").trim()
                    val previousVersion = normalizeVersion(relObj.optString("previous_version", "").trim())
                    val previousBuild = relObj.optString("previous_build", "").trim()

                    val changesArr = relObj.optJSONArray("changes")
                    val categoryGroups = mutableListOf<ChangelogCategoryGroup>()
                    val newFeatures = mutableListOf<WhatsNewFeature>()
                    val bugFixes = mutableListOf<WhatsNewFeature>()
                    val seenItemKeys = mutableSetOf<String>()

                    if (changesArr != null) {
                        for (cIdx in 0 until changesArr.length()) {
                            val groupObj = changesArr.optJSONObject(cIdx) ?: continue
                            val categoryName = groupObj.optString("category", "").trim().ifBlank { "Enhancements" }
                            val itemsArr = groupObj.optJSONArray("items") ?: continue
                            val cleanedItems = mutableListOf<String>()
                            for (itemIdx in 0 until itemsArr.length()) {
                                val rawItem = itemsArr.optString(itemIdx, "").trim()
                                if (rawItem.isBlank()) continue
                                val itemDedupe = rawItem.lowercase(Locale.ROOT).trimEnd('.')
                                if (!seenItemKeys.add(itemDedupe)) continue
                                cleanedItems.add(rawItem)

                                val lowerCat = categoryName.lowercase(Locale.ROOT)
                                val mappedCat = if (
                                    lowerCat.contains("fix") ||
                                    lowerCat.contains("perf") ||
                                    lowerCat.contains("enhanc") ||
                                    lowerCat.contains("improv") ||
                                    lowerCat.contains("ui") ||
                                    lowerCat.contains("ux")
                                ) {
                                    ReleaseChangeCategory.BUG_FIXES.key
                                } else {
                                    ReleaseChangeCategory.NEW_FEATURES.key
                                }
                                val feature = WhatsNewFeature(
                                    title = rawItem,
                                    description = "",
                                    category = mappedCat
                                )
                                if (mappedCat == ReleaseChangeCategory.BUG_FIXES.key) {
                                    bugFixes.add(feature)
                                } else {
                                    newFeatures.add(feature)
                                }
                            }
                            if (cleanedItems.isNotEmpty()) {
                                categoryGroups.add(
                                    ChangelogCategoryGroup(
                                        category = categoryName,
                                        items = cleanedItems
                                    )
                                )
                            }
                        }
                    }

                    val effectiveCategories = if (categoryGroups.isNotEmpty()) {
                        categoryGroups
                    } else {
                        WhatsNewManager.buildDefaultCategoryGroups()
                    }
                    val effectiveSource = if (categoryGroups.isNotEmpty()) {
                        sourceStatus
                    } else {
                        ChangelogSourceStatus.DEFAULT
                    }

                    result.add(
                        StableReleaseNoteEntry(
                            versionName = versionName,
                            tagName = "v$versionName",
                            releaseName = "CTECS v$versionName",
                            publishedAt = releaseDate,
                            formattedDate = formatReleaseDate(releaseDate),
                            rawNotes = "",
                            newFeatures = newFeatures,
                            improvements = emptyList(),
                            bugFixes = bugFixes,
                            htmlUrl = "$REPO_URL/releases/tag/v$versionName",
                            fetchedAtMs = fetchedAtMs,
                            releaseType = releaseType,
                            categories = effectiveCategories,
                            sourceStatus = effectiveSource,
                            buildNumber = buildNumber,
                            previousVersion = previousVersion,
                            previousBuild = previousBuild
                        )
                    )
                }
            }

            if (result.isEmpty()) {
                throw IllegalArgumentException("No valid release entries in changelog.json")
            }

            return result.sortedWith { a, b ->
                val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
            }
        }

        fun enrichReleaseInfoWithChangelog(
            releaseInfo: AppReleaseInfo,
            changelogEntries: List<StableReleaseNoteEntry>,
            sourceStatus: ChangelogSourceStatus
        ): AppReleaseInfo {
            val targetIsBeta = releaseInfo.isBeta ||
                releaseInfo.channel.equals("beta", ignoreCase = true) ||
                releaseInfo.versionName.contains("beta", ignoreCase = true) ||
                releaseInfo.tagName.contains("beta", ignoreCase = true)
            val channelPool = changelogEntries.filter { it.isBeta == targetIsBeta }
            val matched = channelPool.firstOrNull { entry ->
                versionsMatch(entry.versionName, releaseInfo.versionName) ||
                    versionsMatch(entry.tagName, releaseInfo.tagName)
            }
            if (matched != null && matched.hasNotesContent) {
                val groups = matched.resolvedCategoryGroups()
                val formattedBody = formatCategoriesToText(groups)
                return releaseInfo.copy(
                    publishedAt = releaseInfo.publishedAt.ifBlank { matched.publishedAt },
                    releaseNotes = formattedBody.ifBlank { releaseInfo.releaseNotes },
                    changelogCategories = groups,
                    changelogSourceStatus = if (matched.sourceStatus == ChangelogSourceStatus.DEFAULT) {
                        ChangelogSourceStatus.DEFAULT
                    } else {
                        sourceStatus
                    }
                )
            }

            val structured = WhatsNewManager.parseStructuredReleaseNotes(releaseInfo.releaseNotes)
            if (!structured.isEmpty) {
                val groups = mutableListOf<ChangelogCategoryGroup>()
                if (structured.newFeatures.isNotEmpty()) {
                    groups.add(
                        ChangelogCategoryGroup(
                            category = "New Features",
                            items = structured.newFeatures.map { f ->
                                if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                            }
                        )
                    )
                }
                val fixes = structured.bugFixes + structured.improvements
                if (fixes.isNotEmpty()) {
                    groups.add(
                        ChangelogCategoryGroup(
                            category = "Bug Fixes",
                            items = fixes.map { f ->
                                if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                            }
                        )
                    )
                }
                return releaseInfo.copy(
                    releaseNotes = formatCategoriesToText(groups),
                    changelogCategories = groups,
                    changelogSourceStatus = ChangelogSourceStatus.LIVE
                )
            }

            val defaultGroups = WhatsNewManager.buildDefaultCategoryGroups()
            return releaseInfo.copy(
                releaseNotes = formatCategoriesToText(defaultGroups),
                changelogCategories = defaultGroups,
                changelogSourceStatus = ChangelogSourceStatus.DEFAULT
            )
        }

        fun formatCategoriesToText(groups: List<ChangelogCategoryGroup>): String {
            return groups.joinToString("\n\n") { group ->
                val header = group.category
                val bullets = group.items.joinToString("\n") { "• $it" }
                "$header\n$bullets"
            }.trim()
        }

        private fun serializeReleaseInfo(info: AppReleaseInfo): String {
            return JSONObject().apply {
                put("tagName", info.tagName)
                put("versionName", info.versionName)
                put("releaseName", info.releaseName)
                put("releaseNotes", info.releaseNotes)
                put("publishedAt", info.publishedAt)
                put("apkDownloadUrl", info.apkDownloadUrl ?: JSONObject.NULL)
                put("apkSize", info.apkSize)
                put("htmlUrl", info.htmlUrl)
                put("isUpdateAvailable", info.isUpdateAvailable)
                put("channel", info.channel)
                put("isBeta", info.isBeta)
                put("apkFileName", info.apkFileName)
                put("remoteVersionCode", info.remoteVersionCode ?: JSONObject.NULL)
                put("isPrerelease", info.isPrerelease)
                put("hasValidApk", info.hasValidApk)
                put("expectedSha256", info.expectedSha256 ?: JSONObject.NULL)
                put("sha256AssetUrl", info.sha256AssetUrl ?: JSONObject.NULL)
            }.toString()
        }

        private fun deserializeReleaseInfo(raw: String?): AppReleaseInfo? {
            if (raw.isNullOrBlank()) return null
            return try {
                val o = JSONObject(raw)
                val url = if (o.isNull("apkDownloadUrl")) null else o.optString("apkDownloadUrl", "").takeIf { it.isNotBlank() }
                val remoteCode = if (o.isNull("remoteVersionCode")) null else o.optInt("remoteVersionCode", -1).takeIf { it > 0 }
                val sha = if (o.has("expectedSha256") && !o.isNull("expectedSha256")) {
                    normalizeSha256(o.optString("expectedSha256", ""))
                } else null
                val shaUrl = if (o.has("sha256AssetUrl") && !o.isNull("sha256AssetUrl")) {
                    o.optString("sha256AssetUrl", "").takeIf { it.isNotBlank() }
                } else null
                AppReleaseInfo(
                    tagName = o.optString("tagName", ""),
                    versionName = o.optString("versionName", ""),
                    releaseName = o.optString("releaseName", ""),
                    releaseNotes = o.optString("releaseNotes", ""),
                    publishedAt = o.optString("publishedAt", ""),
                    apkDownloadUrl = url,
                    apkSize = o.optLong("apkSize", 0L),
                    htmlUrl = o.optString("htmlUrl", REPO_URL),
                    isUpdateAvailable = o.optBoolean("isUpdateAvailable", false),
                    channel = o.optString("channel", "stable"),
                    isBeta = o.optBoolean("isBeta", false),
                    apkFileName = o.optString("apkFileName", ""),
                    remoteVersionCode = remoteCode,
                    isPrerelease = o.optBoolean("isPrerelease", o.optBoolean("isBeta", false)),
                    hasValidApk = o.optBoolean("hasValidApk", !url.isNullOrBlank()),
                    expectedSha256 = sha,
                    sha256AssetUrl = shaUrl
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    private val appContext = context.applicationContext

    private val httpClient = com.example.network.SharedHttpClient.newClientBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    // Dedicated APK download client WITHOUT a 35s total callTimeout so large APKs never abort mid-transfer.
    private val downloadHttpClient = com.example.network.SharedHttpClient.newClientBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val defaultHttpTransport = UpdateHttpTransport { url, headers ->
        val reqBuilder = Request.Builder().url(url)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val headerMap = mutableMapOf<String, String>()
            for (i in 0 until response.headers.size) {
                headerMap[response.headers.name(i)] = response.headers.value(i)
            }
            UpdateHttpResponse(
                code = response.code,
                body = response.body?.string().orEmpty(),
                headers = headerMap
            )
        }
    }

    private val transport: UpdateHttpTransport
        get() = httpTransportOverride ?: defaultHttpTransport

    private val inFlightMutex = Mutex()
    private val inFlightChecks = mutableMapOf<AppReleaseChannel, CompletableDeferred<UpdateCheckOutcome>>()

    private fun updatePrefs() = appContext.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)

    private fun installedVersionSig(): String =
        "${installedVersionNameProvider()}|${installedVersionCodeProvider()}|${installedBuildChannelProvider().key}"

    /**
     * True when the installed application build metadata is Stable.
     * Stable builds are strictly isolated and locked to the Stable channel at the application level.
     */
    fun isStableBuild(): Boolean = installedBuildChannelProvider() == AppReleaseChannel.STABLE

    /**
     * Determines the active update channel from trusted build metadata.
     * - Stable builds ALWAYS return [AppReleaseChannel.STABLE] regardless of any stored preference.
     * - Beta builds respect explicit user channel selection, defaulting to Beta.
     */
    fun getSelectedUpdateChannel(): AppReleaseChannel {
        if (isStableBuild()) {
            return AppReleaseChannel.STABLE
        }
        val saved = try {
            updatePrefs().getString(KEY_PREFERRED_CHANNEL, null)
        } catch (_: Exception) {
            null
        }
        return AppReleaseChannel.fromKey(saved) ?: installedBuildChannelProvider()
    }

    /**
     * Updates the user's explicit update channel preference on Beta builds.
     * On Stable builds, cross-channel switching is permanently disabled to guarantee strict isolation.
     */
    fun setSelectedUpdateChannel(channel: AppReleaseChannel) {
        if (isStableBuild()) {
            invalidateStableReleaseCache(reason = "stable_channel_locked")
            return
        }
        try {
            updatePrefs().edit()
                .putString(KEY_PREFERRED_CHANNEL, channel.key)
                .apply()
        } catch (_: Exception) {}
        invalidateReleaseCache(reason = "channel_changed_${channel.key}")
    }

    fun invalidateStableReleaseCache(reason: String = "manual_invalidation") {
        logInfo("Stable cache invalidated (reason=$reason)")
        try {
            updatePrefs().edit()
                .remove(KEY_STABLE_RELEASE_ETAG)
                .remove(KEY_STABLE_RELEASE_LAST_MODIFIED)
                .remove(KEY_STABLE_CACHED_RELEASE_JSON)
                .remove(KEY_STABLE_CACHE_SAVED_AT_MS)
                .remove(KEY_STABLE_CACHE_APP_VERSION_SIG)
                .apply()
        } catch (_: Exception) {}
    }

    fun invalidateBetaReleaseCache(reason: String = "manual_invalidation") {
        if (isStableBuild()) return
        logInfo("Beta cache invalidated (reason=$reason)")
        try {
            updatePrefs().edit()
                .remove(KEY_RELEASES_ETAG)
                .remove(KEY_RELEASES_LAST_MODIFIED)
                .remove(KEY_CACHED_RELEASES_JSON)
                .remove(KEY_CACHE_SAVED_AT_MS)
                .remove(KEY_CACHE_APP_VERSION_SIG)
                .apply()
        } catch (_: Exception) {}
    }

    fun invalidateReleaseCache(reason: String = "manual_invalidation") {
        invalidateStableReleaseCache(reason)
        if (!isStableBuild()) {
            invalidateBetaReleaseCache(reason)
        }
    }

    fun getLastKnownValidRelease(channel: AppReleaseChannel): AppReleaseInfo? {
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else channel
        return try {
            val key = "$KEY_LAST_VALID_RELEASE_PREFIX${effectiveChannel.key}"
            val raw = updatePrefs().getString(key, null)
            val parsed = deserializeReleaseInfo(raw) ?: return null
            if (effectiveChannel == AppReleaseChannel.STABLE && !isStrictlyStableReleaseInfo(parsed)) {
                updatePrefs().edit().remove(key).apply()
                return null
            }
            if (effectiveChannel == AppReleaseChannel.BETA && !parsed.isBeta && !parsed.isPrerelease) {
                updatePrefs().edit().remove(key).apply()
                return null
            }
            if (isReleaseTagMarkedIncompatible(parsed.tagName)) {
                updatePrefs().edit().remove(key).apply()
                return null
            }
            val installedCode = installedVersionCodeProvider()
            val installedVer = installedVersionNameProvider()
            val installedCh = installedBuildChannelProvider()
            if (parsed.remoteVersionCode != null && installedCode > 1 && parsed.remoteVersionCode <= installedCode) {
                // Evict stale or incompatible cached candidate whose versionCode <= installed build
                updatePrefs().edit().remove(key).apply()
                return null
            }
            if (parsed.isUpdateAvailable) {
                val decision = evaluateUpdateEligibility(
                    installedVersionName = installedVer,
                    installedVersionCode = installedCode,
                    installedChannel = installedCh,
                    targetChannel = effectiveChannel,
                    remoteVersionName = parsed.versionName.ifBlank { normalizeVersion(parsed.tagName) },
                    remoteVersionCode = parsed.remoteVersionCode,
                    remoteIsPrerelease = parsed.isPrerelease || parsed.isBeta
                )
                if (!decision.isEligible) {
                    updatePrefs().edit().remove(key).apply()
                    return null
                }
            }
            parsed
        } catch (_: Exception) {
            null
        }
    }

    private fun isStrictlyStableReleaseInfo(info: AppReleaseInfo): Boolean {
        if (info.isBeta || info.isPrerelease) return false
        if (!info.channel.equals("stable", ignoreCase = true)) return false
        if (info.tagName.contains("beta", ignoreCase = true)) return false
        if (info.versionName.contains("beta", ignoreCase = true)) return false
        val parsed = parseVersion(info.versionName.ifBlank { info.tagName })
        return !parsed.isPrerelease && !parsed.isBeta
    }

    private fun saveLastKnownValidRelease(channel: AppReleaseChannel, info: AppReleaseInfo) {
        if (!info.hasValidApk || info.apkDownloadUrl.isNullOrBlank()) return
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else channel
        if (effectiveChannel == AppReleaseChannel.STABLE && !isStrictlyStableReleaseInfo(info)) return
        if (effectiveChannel == AppReleaseChannel.BETA && !info.isBeta && !info.isPrerelease) return
        val installedCode = installedVersionCodeProvider()
        if (info.isUpdateAvailable && info.remoteVersionCode != null && installedCode > 1 && info.remoteVersionCode <= installedCode) {
            // Never cache an older or duplicate versionCode release as an available update
            return
        }
        try {
            val key = "$KEY_LAST_VALID_RELEASE_PREFIX${effectiveChannel.key}"
            val existing = deserializeReleaseInfo(updatePrefs().getString(key, null))
            // Never let an older candidate overwrite a valid newer cached update
            if (existing != null && existing.isUpdateAvailable && info.isUpdateAvailable) {
                val existingCode = existing.remoteVersionCode ?: 0
                val incomingCode = info.remoteVersionCode ?: 0
                if (existingCode > 0 && incomingCode > 0 && incomingCode < existingCode) {
                    return
                }
            }
            updatePrefs().edit()
                .putString(key, serializeReleaseInfo(info))
                .apply()
        } catch (_: Exception) {}
    }

    private fun clearLastKnownValidRelease(channel: AppReleaseChannel) {
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else channel
        try {
            updatePrefs().edit()
                .remove("$KEY_LAST_VALID_RELEASE_PREFIX${effectiveChannel.key}")
                .apply()
        } catch (_: Exception) {}
    }

    fun markReleaseTagIncompatible(tagOrVersion: String) {
        val canonical = canonicalVersionKey(tagOrVersion).ifBlank { tagOrVersion.trim().lowercase(Locale.ROOT) }
        if (canonical.isBlank()) return
        try {
            val prefs = updatePrefs()
            val sig = installedVersionSig()
            val currentSig = prefs.getString(KEY_REJECTED_TAGS_APP_SIG, null)
            val existing = if (currentSig == sig) {
                prefs.getStringSet(KEY_REJECTED_INCOMPATIBLE_TAGS, emptySet())?.toMutableSet() ?: mutableSetOf()
            } else {
                mutableSetOf()
            }
            existing.add(canonical)
            prefs.edit()
                .putString(KEY_REJECTED_TAGS_APP_SIG, sig)
                .putStringSet(KEY_REJECTED_INCOMPATIBLE_TAGS, existing)
                .apply()
            clearLastKnownValidRelease(getSelectedUpdateChannel())
        } catch (_: Exception) {}
    }

    fun isReleaseTagMarkedIncompatible(tagOrVersion: String): Boolean {
        val canonical = canonicalVersionKey(tagOrVersion).ifBlank { tagOrVersion.trim().lowercase(Locale.ROOT) }
        if (canonical.isBlank()) return false
        return try {
            val prefs = updatePrefs()
            val currentSig = prefs.getString(KEY_REJECTED_TAGS_APP_SIG, null)
            if (currentSig != installedVersionSig()) return false
            val set = prefs.getStringSet(KEY_REJECTED_INCOMPATIBLE_TAGS, emptySet()) ?: emptySet()
            canonical in set
        } catch (_: Exception) {
            false
        }
    }

    fun wasLastCheckFailed(): Boolean {
        return try {
            updatePrefs().getBoolean(KEY_LAST_CHECK_FAILED, false)
        } catch (_: Exception) {
            false
        }
    }

    private fun setLastCheckFailed(failed: Boolean) {
        try {
            updatePrefs().edit().putBoolean(KEY_LAST_CHECK_FAILED, failed).apply()
        } catch (_: Exception) {}
    }

    /**
     * Returns true if an automatic check should run (never checked, interval elapsed, or prior check failed).
     */
    fun shouldRunAutomaticCheck(nowMs: Long = clockMs()): Boolean {
        if (wasLastCheckFailed()) return true
        val lastCheck = try {
            updatePrefs().getLong(KEY_LAST_AUTO_CHECK_MS, 0L)
        } catch (_: Exception) {
            0L
        }
        return lastCheck <= 0L || (nowMs - lastCheck) >= AUTO_CHECK_INTERVAL_MS
    }

    fun recordAutomaticCheck(nowMs: Long = clockMs()) {
        try {
            updatePrefs().edit().putLong(KEY_LAST_AUTO_CHECK_MS, nowMs).apply()
        } catch (_: Exception) {}
    }

    fun isUpdateVersionAcknowledged(versionOrTag: String): Boolean {
        val canonical = canonicalVersionKey(versionOrTag)
        if (canonical.isBlank()) return false
        return try {
            val saved = updatePrefs().getString(KEY_ACKNOWLEDGED_UPDATE_KEY, null)
            !saved.isNullOrBlank() && saved.equals(canonical, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    fun acknowledgeUpdateVersion(versionOrTag: String) {
        val canonical = canonicalVersionKey(versionOrTag)
        if (canonical.isBlank()) return
        try {
            updatePrefs().edit().putString(KEY_ACKNOWLEDGED_UPDATE_KEY, canonical).apply()
        } catch (_: Exception) {}
    }

    fun clearAcknowledgedUpdateVersion() {
        try {
            updatePrefs().edit().remove(KEY_ACKNOWLEDGED_UPDATE_KEY).apply()
        } catch (_: Exception) {}
    }

    /**
     * Seeds cached releases in tests to verify cache revalidation / invalidation behavior.
     */
    internal fun seedCachedReleasesForTesting(
        releasesJson: String,
        etag: String? = null,
        lastModified: String? = null,
        savedAtMs: Long = clockMs()
    ) {
        updatePrefs().edit()
            .putString(KEY_CACHED_RELEASES_JSON, releasesJson)
            .putString(KEY_RELEASES_ETAG, etag)
            .putString(KEY_RELEASES_LAST_MODIFIED, lastModified)
            .putLong(KEY_CACHE_SAVED_AT_MS, savedAtMs)
            .putString(KEY_CACHE_APP_VERSION_SIG, installedVersionSig())
            .commit()
    }

    internal fun seedCachedStableReleaseForTesting(
        releaseJson: String,
        etag: String? = null,
        lastModified: String? = null,
        savedAtMs: Long = clockMs()
    ) {
        updatePrefs().edit()
            .putString(KEY_STABLE_CACHED_RELEASE_JSON, releaseJson)
            .putString(KEY_STABLE_RELEASE_ETAG, etag)
            .putString(KEY_STABLE_RELEASE_LAST_MODIFIED, lastModified)
            .putLong(KEY_STABLE_CACHE_SAVED_AT_MS, savedAtMs)
            .putString(KEY_STABLE_CACHE_APP_VERSION_SIG, installedVersionSig())
            .commit()
    }

    /**
     * Fetches the unified dynamic `changelog.json` over HTTPS from GitHub raw content.
     * On Stable builds, strictly excludes Beta entries and NEVER falls back to the multi-channel releases list.
     */
    suspend fun fetchRemoteChangelog(
        changelogUrl: String = CHANGELOG_RAW_URL,
        fallbackReleasesUrl: String = RELEASES_LIST_URL,
        fallbackLatestStableUrl: String = LATEST_STABLE_API_URL,
        allowGitHubReleasesFallback: Boolean = true,
        channel: AppReleaseChannel = getSelectedUpdateChannel()
    ): Result<List<StableReleaseNoteEntry>> = withContext(Dispatchers.IO) {
        val nowMs = clockMs()
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else channel
        val includeBetaEntries = effectiveChannel == AppReleaseChannel.BETA
        var primaryError: Exception? = null
        try {
            val response = transport.get(
                url = changelogUrl,
                headers = mapOf(
                    "Accept" to "application/json",
                    "Cache-Control" to "no-cache",
                    "User-Agent" to "Ctecs-Android-App"
                )
            )
            if (response.isSuccessful) {
                val parsed = parseChangelogJson(
                    bodyStr = response.body,
                    fetchedAtMs = nowMs,
                    sourceStatus = ChangelogSourceStatus.LIVE,
                    includeBeta = includeBetaEntries
                )
                return@withContext Result.success(parsed)
            } else {
                primaryError = Exception("Unable to load What's New right now.")
            }
        } catch (e: Exception) {
            primaryError = e
        }

        if (allowGitHubReleasesFallback) {
            if (effectiveChannel == AppReleaseChannel.STABLE) {
                // Stable-only fallback: ONLY query /releases/latest (NEVER /releases list containing prereleases)
                val latestStable = fetchLatestStableEntryDirect(fallbackLatestStableUrl, nowMs)
                if (latestStable != null && !latestStable.isBeta) {
                    return@withContext Result.success(listOf(latestStable))
                }
            } else {
                val fallback = fetchStableReleaseHistory(
                    maxPages = 2,
                    releasesListBaseUrl = fallbackReleasesUrl,
                    latestStableUrl = fallbackLatestStableUrl
                )
                if (fallback.isSuccess && fallback.getOrDefault(emptyList()).isNotEmpty()) {
                    return@withContext fallback
                }
            }
        }

        Result.failure(primaryError ?: Exception("Unable to fetch remote changelog"))
    }

    /**
     * Backward-compatible wrapper returning `Result<AppReleaseInfo>`.
     * Internally executes the full upgraded `checkForUpdateDetailed(...)` pipeline.
     */
    suspend fun checkForUpdate(
        targetChannel: AppReleaseChannel = getSelectedUpdateChannel(),
        isManual: Boolean = true
    ): Result<AppReleaseInfo> {
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else targetChannel
        return when (val outcome = checkForUpdateDetailed(targetChannel = effectiveChannel, isManual = isManual)) {
            is UpdateCheckOutcome.UpdateAvailable -> Result.success(outcome.release)
            is UpdateCheckOutcome.UpToDate -> {
                val fallbackVer = installedVersionNameProvider()
                val upToDateMessage = if (effectiveChannel == AppReleaseChannel.STABLE) {
                    "You're using the latest version."
                } else {
                    "You're up to date on ${effectiveChannel.label}."
                }
                val info = outcome.latestCheckedRelease?.copy(isUpdateAvailable = false) ?: AppReleaseInfo(
                    tagName = "v${normalizeVersion(fallbackVer)}",
                    versionName = normalizeVersion(fallbackVer),
                    releaseName = "Ctecs v${normalizeVersion(fallbackVer)}",
                    releaseNotes = upToDateMessage,
                    publishedAt = "",
                    apkDownloadUrl = null,
                    apkSize = 0L,
                    htmlUrl = REPO_URL,
                    isUpdateAvailable = false,
                    channel = effectiveChannel.key,
                    isBeta = effectiveChannel == AppReleaseChannel.BETA,
                    isPrerelease = effectiveChannel == AppReleaseChannel.BETA,
                    hasValidApk = false
                )
                Result.success(info)
            }
            is UpdateCheckOutcome.ApkUnavailable -> Result.failure(Exception(outcome.message))
            is UpdateCheckOutcome.IncompatibleUpdate -> Result.failure(Exception(outcome.reason))
            is UpdateCheckOutcome.RateLimited -> Result.failure(Exception(outcome.message))
            is UpdateCheckOutcome.NetworkError -> Result.failure(Exception(outcome.message))
        }
    }

    /**
     * Full, deduplicated, strictly channel-isolated GitHub Releases update check:
     * - Stable builds ALWAYS use the dedicated Stable-only pipeline (`GET /releases/latest` + isolated Stable cache)
     *   and NEVER request, parse, or cache prerelease data.
     * - Beta builds use the full paginated `/releases?per_page=100` pipeline with SemVer 2.0 ordering.
     */
    suspend fun checkForUpdateDetailed(
        targetChannel: AppReleaseChannel = getSelectedUpdateChannel(),
        isManual: Boolean = true,
        forceBypassCache: Boolean = false
    ): UpdateCheckOutcome {
        val effectiveChannel = if (isStableBuild()) AppReleaseChannel.STABLE else targetChannel
        val existingDeferred: CompletableDeferred<UpdateCheckOutcome>?
        val ownedDeferred: CompletableDeferred<UpdateCheckOutcome>?
        inFlightMutex.withLock {
            val active = inFlightChecks[effectiveChannel]
            if (active != null && active.isActive) {
                existingDeferred = active
                ownedDeferred = null
            } else {
                val fresh = CompletableDeferred<UpdateCheckOutcome>()
                inFlightChecks[effectiveChannel] = fresh
                existingDeferred = null
                ownedDeferred = fresh
            }
        }
        if (existingDeferred != null) {
            logInfo("Coalesced duplicate in-flight update check for channel=${effectiveChannel.key}")
            return existingDeferred.await()
        }

        val deferred = ownedDeferred!!
        return try {
            val outcome = if (effectiveChannel == AppReleaseChannel.STABLE) {
                executeStableOnlyUpdateCheck(
                    isManual = isManual,
                    forceBypassCache = forceBypassCache
                )
            } else {
                executeUpdateCheckInternal(
                    targetChannel = effectiveChannel,
                    isManual = isManual,
                    forceBypassCache = forceBypassCache
                )
            }
            deferred.complete(outcome)
            outcome
        } catch (t: Throwable) {
            val installedVer = installedVersionNameProvider()
            val installedCode = installedVersionCodeProvider()
            val errorMsg = if (effectiveChannel == AppReleaseChannel.STABLE) {
                "Unable to check for Stable updates right now."
            } else {
                t.message ?: "Unexpected error while checking for updates"
            }
            val fallbackOutcome = UpdateCheckOutcome.NetworkError(
                message = errorMsg,
                httpCode = null,
                lastKnownValidRelease = getLastKnownValidRelease(effectiveChannel),
                diagnostics = UpdateCheckDiagnostics(
                    selectedChannel = effectiveChannel.key,
                    installedVersionName = installedVer,
                    installedVersionCode = installedCode,
                    errorSummary = t.message
                )
            )
            deferred.complete(fallbackOutcome)
            fallbackOutcome
        } finally {
            inFlightMutex.withLock {
                if (inFlightChecks[effectiveChannel] === deferred) {
                    inFlightChecks.remove(effectiveChannel)
                }
            }
        }
    }

    private data class PaginatedReleasesFetchResult(
        val releases: List<JSONObject> = emptyList(),
        val httpStatusCode: Int? = null,
        val pagesFetched: Int = 0,
        val cacheStatus: String = "miss",
        val fromCache: Boolean = false,
        val rateLimited: Boolean = false,
        val retryAfterMs: Long? = null,
        val rateLimitResetAtMs: Long? = null,
        val errorMessage: String? = null
    )

    private data class SingleStableReleaseFetchResult(
        val release: JSONObject? = null,
        val noPublishedStableRelease: Boolean = false,
        val httpStatusCode: Int? = null,
        val cacheStatus: String = "miss",
        val fromCache: Boolean = false,
        val rateLimited: Boolean = false,
        val retryAfterMs: Long? = null,
        val rateLimitResetAtMs: Long? = null,
        val errorMessage: String? = null
    )

    /**
     * Dedicated, strictly isolated Stable-only update check:
     * - Queries ONLY `GET /repos/reddy7322/Ctecs/releases/latest` (published, non-draft, non-prerelease Stable releases).
     * - NEVER queries `/releases?per_page=100` and NEVER reads or writes Beta cache keys.
     * - Defensively rejects any draft or prerelease payload so Beta data can never enter Stable state.
     */
    private suspend fun executeStableOnlyUpdateCheck(
        isManual: Boolean,
        forceBypassCache: Boolean
    ): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        val nowMs = clockMs()
        val installedVer = installedVersionNameProvider()
        val installedCode = installedVersionCodeProvider()
        val installedChannel = installedBuildChannelProvider()
        val lastKnownValid = getLastKnownValidRelease(AppReleaseChannel.STABLE)

        val cachedSig = try {
            updatePrefs().getString(KEY_STABLE_CACHE_APP_VERSION_SIG, null)
        } catch (_: Exception) {
            null
        }
        if (cachedSig != null && cachedSig != installedVersionSig()) {
            invalidateStableReleaseCache(reason = "installed_version_changed")
        }

        val bypassCache = forceBypassCache || isManual
        var fetchResult = fetchLatestStableReleaseWithConditionalCache(bypassCache = bypassCache)

        if (fetchResult.rateLimited) {
            setLastCheckFailed(true)
            val diag = UpdateCheckDiagnostics(
                selectedChannel = AppReleaseChannel.STABLE.key,
                installedVersionName = installedVer,
                installedVersionCode = installedCode,
                httpStatusCode = fetchResult.httpStatusCode,
                pagesFetched = 1,
                cacheStatus = fetchResult.cacheStatus,
                errorSummary = fetchResult.errorMessage
            )
            logDiagnostics(diag, "RATE_LIMITED")
            return@withContext UpdateCheckOutcome.RateLimited(
                message = fetchResult.errorMessage
                    ?: "Update service is temporarily busy. Please try again shortly.",
                retryAfterMs = fetchResult.retryAfterMs,
                resetAtMs = fetchResult.rateLimitResetAtMs,
                lastKnownValidRelease = lastKnownValid,
                diagnostics = diag
            )
        }

        if (fetchResult.errorMessage != null) {
            setLastCheckFailed(true)
            val diag = UpdateCheckDiagnostics(
                selectedChannel = AppReleaseChannel.STABLE.key,
                installedVersionName = installedVer,
                installedVersionCode = installedCode,
                httpStatusCode = fetchResult.httpStatusCode,
                pagesFetched = if (fetchResult.httpStatusCode != null) 1 else 0,
                cacheStatus = fetchResult.cacheStatus,
                errorSummary = fetchResult.errorMessage
            )
            logDiagnostics(diag, "NETWORK_ERROR")
            return@withContext UpdateCheckOutcome.NetworkError(
                message = fetchResult.errorMessage,
                httpCode = fetchResult.httpStatusCode,
                lastKnownValidRelease = lastKnownValid,
                diagnostics = diag
            )
        }

        var evaluated = evaluateSingleStableRelease(
            release = fetchResult.release,
            installedVersionName = installedVer,
            installedVersionCode = installedCode,
            installedChannel = installedChannel,
            fetchResult = fetchResult
        )

        // Retry Stable /releases/latest directly if the newest Stable release's APK upload is still in progress
        if (evaluated is UpdateCheckOutcome.ApkUnavailable) {
            var assetRetryAttempt = 0
            while (assetRetryAttempt < maxAssetRetries && evaluated is UpdateCheckOutcome.ApkUnavailable) {
                assetRetryAttempt++
                logInfo(
                    "Stable release ${evaluated.release.tagName} missing compatible APK asset; retrying /releases/latest ($assetRetryAttempt/$maxAssetRetries)"
                )
                if (retryDelayMs > 0L) {
                    delay(retryDelayMs * assetRetryAttempt)
                }
                invalidateStableReleaseCache(reason = "stable_apk_upload_retry_$assetRetryAttempt")
                fetchResult = fetchLatestStableReleaseWithConditionalCache(bypassCache = true)
                if (fetchResult.rateLimited || fetchResult.errorMessage != null) {
                    break
                }
                evaluated = evaluateSingleStableRelease(
                    release = fetchResult.release,
                    installedVersionName = installedVer,
                    installedVersionCode = installedCode,
                    installedChannel = installedChannel,
                    fetchResult = fetchResult
                )
            }
            if (evaluated is UpdateCheckOutcome.ApkUnavailable) {
                invalidateStableReleaseCache(reason = "stable_apk_still_unavailable")
            }
        }

        when (evaluated) {
            is UpdateCheckOutcome.UpdateAvailable -> {
                setLastCheckFailed(false)
                if (!isManual) recordAutomaticCheck(nowMs)
                saveLastKnownValidRelease(AppReleaseChannel.STABLE, evaluated.release)
                logDiagnostics(evaluated.diagnostics, "UPDATE_AVAILABLE")
            }
            is UpdateCheckOutcome.UpToDate -> {
                setLastCheckFailed(false)
                if (!isManual) recordAutomaticCheck(nowMs)
                clearLastKnownValidRelease(AppReleaseChannel.STABLE)
                logDiagnostics(evaluated.diagnostics, "UP_TO_DATE")
            }
            is UpdateCheckOutcome.ApkUnavailable -> {
                setLastCheckFailed(true)
                logDiagnostics(evaluated.diagnostics, "APK_UNAVAILABLE")
            }
            is UpdateCheckOutcome.IncompatibleUpdate -> {
                setLastCheckFailed(false)
                clearLastKnownValidRelease(AppReleaseChannel.STABLE)
                logDiagnostics(evaluated.diagnostics, "INCOMPATIBLE_UPDATE")
            }
            is UpdateCheckOutcome.RateLimited, is UpdateCheckOutcome.NetworkError -> {
                setLastCheckFailed(true)
            }
        }

        evaluated
    }

    private suspend fun fetchLatestStableReleaseWithConditionalCache(
        bypassCache: Boolean
    ): SingleStableReleaseFetchResult {
        val prefs = updatePrefs()
        val cachedJson = try { prefs.getString(KEY_STABLE_CACHED_RELEASE_JSON, null) } catch (_: Exception) { null }
        val savedEtag = try { prefs.getString(KEY_STABLE_RELEASE_ETAG, null) } catch (_: Exception) { null }
        val savedLastModified = try { prefs.getString(KEY_STABLE_RELEASE_LAST_MODIFIED, null) } catch (_: Exception) { null }
        val cacheSavedAt = try { prefs.getLong(KEY_STABLE_CACHE_SAVED_AT_MS, 0L) } catch (_: Exception) { 0L }
        val cacheAgeMs = (clockMs() - cacheSavedAt).coerceAtLeast(0L)
        val cachedStableObj = parseSingleStableObjectSafe(cachedJson)

        val useConditionalHeaders = !bypassCache && cachedStableObj != null &&
            (!savedEtag.isNullOrBlank() || !savedLastModified.isNullOrBlank())

        val headers = mutableMapOf(
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to "2022-11-28",
            "User-Agent" to "Ctecs-Android-App"
        )
        if (useConditionalHeaders) {
            savedEtag?.takeIf { it.isNotBlank() }?.let { headers["If-None-Match"] = it }
            savedLastModified?.takeIf { it.isNotBlank() }?.let { headers["If-Modified-Since"] = it }
        } else if (bypassCache) {
            headers["Cache-Control"] = "no-cache"
        }

        val response = executeGetWithRetries(LATEST_STABLE_API_URL, headers)
        if (response.isFailure) {
            val err = response.exceptionOrNull()
            return SingleStableReleaseFetchResult(
                httpStatusCode = null,
                cacheStatus = if (bypassCache) "stable_bypass_error" else "stable_miss_error",
                errorMessage = "Unable to check for updates. Please check your internet connection and try again."
            )
        }

        val httpResp = response.getOrThrow()

        if (httpResp.code == 304) {
            if (cachedStableObj != null) {
                return SingleStableReleaseFetchResult(
                    release = cachedStableObj,
                    httpStatusCode = 304,
                    cacheStatus = "stable_hit_304(age=${cacheAgeMs / 1000}s)",
                    fromCache = true
                )
            }
            invalidateStableReleaseCache(reason = "stable_304_empty_cache_recovery")
            return fetchLatestStableReleaseWithConditionalCache(bypassCache = true)
        }

        if (isRateLimitedResponse(httpResp)) {
            val resetEpochSec = httpResp.header("X-RateLimit-Reset")?.toLongOrNull()
            val resetAtMs = resetEpochSec?.let { it * 1000L }
            val retryAfterSec = httpResp.header("Retry-After")?.toLongOrNull()
            val retryAfterMs = retryAfterSec?.let { it * 1000L }
                ?: resetAtMs?.let { (it - clockMs()).coerceAtLeast(1_000L) }
            val waitHint = retryAfterMs?.let {
                val mins = ((it + 59_999L) / 60_000L).coerceAtLeast(1L)
                " Try again in ~$mins min."
            }.orEmpty()
            return SingleStableReleaseFetchResult(
                httpStatusCode = httpResp.code,
                cacheStatus = "stable_rate_limited",
                rateLimited = true,
                retryAfterMs = retryAfterMs,
                rateLimitResetAtMs = resetAtMs,
                errorMessage = "Update service is temporarily busy.$waitHint"
            )
        }

        // No published Stable release exists yet
        if (httpResp.code == 404) {
            return SingleStableReleaseFetchResult(
                release = null,
                noPublishedStableRelease = true,
                httpStatusCode = 404,
                cacheStatus = "stable_no_published_release"
            )
        }

        if (!httpResp.isSuccessful) {
            val msg = when (httpResp.code) {
                403 -> "Unable to check for updates right now. Please try again later."
                in 500..599 -> "Update service is temporarily unavailable. Please try again shortly."
                else -> "Unable to check for updates right now. Please try again."
            }
            return SingleStableReleaseFetchResult(
                httpStatusCode = httpResp.code,
                cacheStatus = "stable_http_error_${httpResp.code}",
                errorMessage = msg
            )
        }

        val parsedStable = parseSingleStableObjectSafe(httpResp.body)
        if (parsedStable == null) {
            // Defensively ignore any non-stable, draft, or malformed payload without caching it
            return SingleStableReleaseFetchResult(
                release = null,
                noPublishedStableRelease = true,
                httpStatusCode = httpResp.code,
                cacheStatus = "stable_no_valid_payload"
            )
        }

        // Persist ONLY verified Stable release payload into isolated Stable cache keys
        try {
            prefs.edit()
                .putString(KEY_STABLE_CACHED_RELEASE_JSON, parsedStable.toString())
                .putString(KEY_STABLE_RELEASE_ETAG, httpResp.header("ETag")?.takeIf { it.isNotBlank() })
                .putString(KEY_STABLE_RELEASE_LAST_MODIFIED, httpResp.header("Last-Modified")?.takeIf { it.isNotBlank() })
                .putLong(KEY_STABLE_CACHE_SAVED_AT_MS, clockMs())
                .putString(KEY_STABLE_CACHE_APP_VERSION_SIG, installedVersionSig())
                .apply()
        } catch (_: Exception) {}

        return SingleStableReleaseFetchResult(
            release = parsedStable,
            httpStatusCode = httpResp.code,
            cacheStatus = if (bypassCache) "stable_refresh_bypass" else "stable_refresh_live",
            fromCache = false
        )
    }

    private fun parseSingleStableObjectSafe(rawBody: String?): JSONObject? {
        val trimmed = rawBody?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        return try {
            val obj = JSONObject(trimmed)
            // Strict Stable-only guard: NEVER accept draft or prerelease payloads
            if (!isStableGitHubRelease(obj)) return null
            obj
        } catch (_: Exception) {
            null
        }
    }

    private fun evaluateSingleStableRelease(
        release: JSONObject?,
        installedVersionName: String,
        installedVersionCode: Int,
        installedChannel: AppReleaseChannel,
        fetchResult: SingleStableReleaseFetchResult
    ): UpdateCheckOutcome {
        val baseDiag = UpdateCheckDiagnostics(
            selectedChannel = AppReleaseChannel.STABLE.key,
            installedVersionName = installedVersionName,
            installedVersionCode = installedCodeOrZero(installedVersionCode),
            httpStatusCode = fetchResult.httpStatusCode,
            pagesFetched = 1,
            totalReleasesFetched = if (release != null) 1 else 0,
            draftReleasesSkipped = 0,
            betaReleaseCount = 0,
            stableReleaseCount = if (release != null) 1 else 0,
            cacheStatus = fetchResult.cacheStatus
        )

        if (release == null || !isStableGitHubRelease(release)) {
            return UpdateCheckOutcome.UpToDate(
                latestCheckedRelease = null,
                diagnostics = baseDiag.copy(
                    versionComparisonSummary = "No newer Stable release available"
                ),
                fromCache = fetchResult.fromCache
            )
        }

        val tag = release.optString("tag_name", "").trim()
        val versionName = normalizeVersion(tag.ifBlank { release.optString("name", "") })
        val remoteCode = extractRemoteVersionCode(release)
        val supportedAbis = supportedAbisProvider()
        val apkAsset = selectBestCompatibleApkAsset(release, AppReleaseChannel.STABLE, supportedAbis)

        val eligibility = evaluateUpdateEligibility(
            installedVersionName = installedVersionName,
            installedVersionCode = installedVersionCode,
            installedChannel = installedChannel,
            targetChannel = AppReleaseChannel.STABLE,
            remoteVersionName = versionName,
            remoteVersionCode = remoteCode,
            remoteIsPrerelease = false
        )

        val releaseInfo = buildAppReleaseInfo(
            rel = release,
            targetChannel = AppReleaseChannel.STABLE,
            apkAsset = apkAsset,
            remoteVersionCode = remoteCode,
            isUpdateAvailable = eligibility.isEligible && apkAsset != null
        )

        val finalDiag = baseDiag.copy(
            selectedTag = tag,
            versionComparisonSummary = eligibility.reason,
            apkAssetSelectionSummary = apkAsset?.let {
                "Selected ${it.name} (${it.sizeBytes} bytes, score=${it.score})"
            } ?: "No compatible APK asset found in $tag"
        )

        if (eligibility.isIncompatibleVersionCode) {
            // On same-channel Stable checks, ignore older/lower-versionCode candidates cleanly instead of a persistent error.
            // On explicit cross-channel Beta -> Stable switches, report why Stable versionCode cannot downgrade Beta.
            if (installedChannel == AppReleaseChannel.STABLE) {
                return UpdateCheckOutcome.UpToDate(
                    latestCheckedRelease = null,
                    diagnostics = finalDiag.copy(skippedIncompatibleCount = 1),
                    fromCache = fetchResult.fromCache
                )
            }
            return UpdateCheckOutcome.IncompatibleUpdate(
                release = releaseInfo.copy(
                    isUpdateAvailable = false,
                    compatibilityError = eligibility.reason
                ),
                reason = eligibility.reason,
                diagnostics = finalDiag.copy(
                    errorSummary = eligibility.reason,
                    skippedIncompatibleCount = 1
                )
            )
        }

        if (!eligibility.isEligible) {
            return UpdateCheckOutcome.UpToDate(
                latestCheckedRelease = releaseInfo.copy(isUpdateAvailable = false),
                diagnostics = finalDiag,
                fromCache = fetchResult.fromCache
            )
        }

        if (apkAsset == null) {
            return UpdateCheckOutcome.ApkUnavailable(
                release = releaseInfo.copy(isUpdateAvailable = false, hasValidApk = false),
                message = "Stable release $tag is published, but its APK asset is not available yet. Tap Retry shortly.",
                diagnostics = finalDiag.copy(errorSummary = "APK asset not yet uploaded for $tag")
            )
        }

        return UpdateCheckOutcome.UpdateAvailable(
            release = releaseInfo.copy(isUpdateAvailable = true, hasValidApk = true),
            diagnostics = finalDiag,
            fromCache = fetchResult.fromCache
        )
    }

    private suspend fun executeUpdateCheckInternal(
        targetChannel: AppReleaseChannel,
        isManual: Boolean,
        forceBypassCache: Boolean
    ): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        val nowMs = clockMs()
        val installedVer = installedVersionNameProvider()
        val installedCode = installedVersionCodeProvider()
        val installedChannel = installedBuildChannelProvider()
        val lastKnownValid = getLastKnownValidRelease(targetChannel)

        // Invalidate stale cache if app version/build changed since last cache write
        val cachedSig = try { updatePrefs().getString(KEY_CACHE_APP_VERSION_SIG, null) } catch (_: Exception) { null }
        if (cachedSig != null && cachedSig != installedVersionSig()) {
            invalidateReleaseCache(reason = "installed_version_changed")
        }

        val bypassCache = forceBypassCache || isManual
        var fetchResult = fetchAllReleasesWithConditionalCache(bypassCache = bypassCache)

        if (fetchResult.rateLimited) {
            setLastCheckFailed(true)
            val diag = UpdateCheckDiagnostics(
                selectedChannel = targetChannel.key,
                installedVersionName = installedVer,
                installedVersionCode = installedCode,
                httpStatusCode = fetchResult.httpStatusCode,
                pagesFetched = fetchResult.pagesFetched,
                cacheStatus = fetchResult.cacheStatus,
                errorSummary = fetchResult.errorMessage
            )
            logDiagnostics(diag, "RATE_LIMITED")
            return@withContext UpdateCheckOutcome.RateLimited(
                message = fetchResult.errorMessage ?: "Update service is temporarily busy. Please try again shortly.",
                retryAfterMs = fetchResult.retryAfterMs,
                resetAtMs = fetchResult.rateLimitResetAtMs,
                lastKnownValidRelease = lastKnownValid,
                diagnostics = diag
            )
        }

        if (fetchResult.errorMessage != null) {
            setLastCheckFailed(true)
            val diag = UpdateCheckDiagnostics(
                selectedChannel = targetChannel.key,
                installedVersionName = installedVer,
                installedVersionCode = installedCode,
                httpStatusCode = fetchResult.httpStatusCode,
                pagesFetched = fetchResult.pagesFetched,
                cacheStatus = fetchResult.cacheStatus,
                errorSummary = fetchResult.errorMessage
            )
            logDiagnostics(diag, "NETWORK_ERROR")
            return@withContext UpdateCheckOutcome.NetworkError(
                message = fetchResult.errorMessage,
                httpCode = fetchResult.httpStatusCode,
                lastKnownValidRelease = lastKnownValid,
                diagnostics = diag
            )
        }

        var evaluated = evaluateReleaseList(
            releases = fetchResult.releases,
            targetChannel = targetChannel,
            installedVersionName = installedVer,
            installedVersionCode = installedCode,
            installedChannel = installedChannel,
            fetchResult = fetchResult
        )

        // If a cached 304 response only contained skipped lower-versionCode candidates,
        // invalidate stale cache once and perform a fresh bypass fetch so a newly published release is never missed.
        if (fetchResult.fromCache &&
            evaluated is UpdateCheckOutcome.UpToDate &&
            evaluated.diagnostics.skippedIncompatibleCount > 0
        ) {
            invalidateBetaReleaseCache(reason = "stale_cache_only_incompatible_candidates")
            val refreshedFetch = fetchAllReleasesWithConditionalCache(bypassCache = true)
            if (!refreshedFetch.rateLimited && refreshedFetch.errorMessage == null) {
                fetchResult = refreshedFetch
                evaluated = evaluateReleaseList(
                    releases = fetchResult.releases,
                    targetChannel = targetChannel,
                    installedVersionName = installedVer,
                    installedVersionCode = installedCode,
                    installedChannel = installedChannel,
                    fetchResult = fetchResult
                )
            }
        }

        // If a brand-new release was published before CI finished uploading its APK asset,
        // retry live asset detection (bypassing cache/ETag) before marking APK unavailable!
        if (evaluated is UpdateCheckOutcome.ApkUnavailable) {
            var assetRetryAttempt = 0
            while (assetRetryAttempt < maxAssetRetries && evaluated is UpdateCheckOutcome.ApkUnavailable) {
                assetRetryAttempt++
                logInfo(
                    "Release ${evaluated.release.tagName} missing compatible APK asset; retrying live check ($assetRetryAttempt/$maxAssetRetries)"
                )
                if (retryDelayMs > 0L) {
                    delay(retryDelayMs * assetRetryAttempt)
                }
                invalidateBetaReleaseCache(reason = "apk_upload_retry_$assetRetryAttempt")
                fetchResult = fetchAllReleasesWithConditionalCache(bypassCache = true)
                if (fetchResult.rateLimited || fetchResult.errorMessage != null) {
                    break
                }
                evaluated = evaluateReleaseList(
                    releases = fetchResult.releases,
                    targetChannel = targetChannel,
                    installedVersionName = installedVer,
                    installedVersionCode = installedCode,
                    installedChannel = installedChannel,
                    fetchResult = fetchResult
                )
            }
            // Never permanently cache a release list whose newest release is missing its APK asset
            if (evaluated is UpdateCheckOutcome.ApkUnavailable) {
                invalidateBetaReleaseCache(reason = "apk_still_unavailable")
            }
        }

        // Persist check metadata ONLY when check actually succeeded
        when (evaluated) {
            is UpdateCheckOutcome.UpdateAvailable -> {
                setLastCheckFailed(false)
                if (!isManual) recordAutomaticCheck(nowMs)
                saveLastKnownValidRelease(targetChannel, evaluated.release)
                logDiagnostics(evaluated.diagnostics, "UPDATE_AVAILABLE")
            }
            is UpdateCheckOutcome.UpToDate -> {
                setLastCheckFailed(false)
                if (!isManual) recordAutomaticCheck(nowMs)
                clearLastKnownValidRelease(targetChannel)
                logDiagnostics(evaluated.diagnostics, "UP_TO_DATE")
            }
            is UpdateCheckOutcome.ApkUnavailable -> {
                setLastCheckFailed(true)
                logDiagnostics(evaluated.diagnostics, "APK_UNAVAILABLE")
            }
            is UpdateCheckOutcome.IncompatibleUpdate -> {
                setLastCheckFailed(false)
                clearLastKnownValidRelease(targetChannel)
                logDiagnostics(evaluated.diagnostics, "INCOMPATIBLE_UPDATE")
            }
            is UpdateCheckOutcome.RateLimited, is UpdateCheckOutcome.NetworkError -> {
                setLastCheckFailed(true)
            }
        }

        evaluated
    }

    private suspend fun fetchAllReleasesWithConditionalCache(
        bypassCache: Boolean
    ): PaginatedReleasesFetchResult {
        val prefs = updatePrefs()
        val cachedJson = try { prefs.getString(KEY_CACHED_RELEASES_JSON, null) } catch (_: Exception) { null }
        val savedEtag = try { prefs.getString(KEY_RELEASES_ETAG, null) } catch (_: Exception) { null }
        val savedLastModified = try { prefs.getString(KEY_RELEASES_LAST_MODIFIED, null) } catch (_: Exception) { null }
        val cacheSavedAt = try { prefs.getLong(KEY_CACHE_SAVED_AT_MS, 0L) } catch (_: Exception) { 0L }
        val cacheAgeMs = (clockMs() - cacheSavedAt).coerceAtLeast(0L)
        val hasUsableCacheBody = !cachedJson.isNullOrBlank() && parseReleasesJsonSafe(cachedJson).isNotEmpty()

        // Use conditional ETag/Last-Modified ONLY when we actually have a valid cached JSON payload
        // and the caller is not explicitly forcing a full bypass (e.g. manual check or retry).
        val useConditionalHeaders = !bypassCache && hasUsableCacheBody &&
            (!savedEtag.isNullOrBlank() || !savedLastModified.isNullOrBlank())

        val collected = mutableListOf<JSONObject>()
        var nextUrl: String? = RELEASES_LIST_URL
        var pagesFetched = 0
        var firstPageStatus: Int? = null
        var firstPageEtag: String? = null
        var firstPageLastModified: String? = null
        var usedConditionalCacheHit = false

        while (nextUrl != null && pagesFetched < MAX_RELEASE_PAGES) {
            val isFirstPage = pagesFetched == 0
            val headers = mutableMapOf(
                "Accept" to "application/vnd.github+json",
                "X-GitHub-Api-Version" to "2022-11-28",
                "User-Agent" to "Ctecs-Android-App"
            )
            if (isFirstPage && useConditionalHeaders) {
                savedEtag?.takeIf { it.isNotBlank() }?.let { headers["If-None-Match"] = it }
                savedLastModified?.takeIf { it.isNotBlank() }?.let { headers["If-Modified-Since"] = it }
            } else if (bypassCache) {
                headers["Cache-Control"] = "no-cache"
            }

            val response = executeGetWithRetries(nextUrl, headers)
            if (response.isFailure) {
                return PaginatedReleasesFetchResult(
                    httpStatusCode = null,
                    pagesFetched = pagesFetched,
                    cacheStatus = if (bypassCache) "bypass_error" else "miss_error",
                    errorMessage = "Unable to check for updates. Please check your internet connection and try again."
                )
            }

            val httpResp = response.getOrThrow()
            if (isFirstPage) {
                firstPageStatus = httpResp.code
            }

            // Properly handle HTTP 304 Not Modified by loading & re-evaluating the cached payload!
            if (isFirstPage && httpResp.code == 304) {
                val cachedList = parseReleasesJsonSafe(cachedJson)
                if (cachedList.isNotEmpty()) {
                    usedConditionalCacheHit = true
                    collected.addAll(cachedList)
                    pagesFetched = 1
                    break
                } else {
                    // Corrupt/missing cached payload on 304 -> clear ETag & immediately re-fetch full body
                    invalidateReleaseCache(reason = "304_empty_cache_recovery")
                    return fetchAllReleasesWithConditionalCache(bypassCache = true)
                }
            }

            // Detect update service rate limit (HTTP 429 or HTTP 403 with remaining=0 / rate-limit body)
            if (isRateLimitedResponse(httpResp)) {
                val resetEpochSec = httpResp.header("X-RateLimit-Reset")?.toLongOrNull()
                val resetAtMs = resetEpochSec?.let { it * 1000L }
                val retryAfterSec = httpResp.header("Retry-After")?.toLongOrNull()
                val retryAfterMs = retryAfterSec?.let { it * 1000L }
                    ?: resetAtMs?.let { (it - clockMs()).coerceAtLeast(1_000L) }
                val waitHint = retryAfterMs?.let {
                    val mins = ((it + 59_999L) / 60_000L).coerceAtLeast(1L)
                    " Try again in ~$mins min."
                }.orEmpty()
                return PaginatedReleasesFetchResult(
                    httpStatusCode = httpResp.code,
                    pagesFetched = pagesFetched,
                    cacheStatus = "rate_limited",
                    rateLimited = true,
                    retryAfterMs = retryAfterMs,
                    rateLimitResetAtMs = resetAtMs,
                    errorMessage = "Update service is temporarily busy.$waitHint"
                )
            }

            if (!httpResp.isSuccessful) {
                val msg = when (httpResp.code) {
                    403 -> "Unable to check for updates right now. Please try again later."
                    404 -> "Update service endpoint is currently unavailable."
                    in 500..599 -> "Update service is temporarily unavailable. Please try again shortly."
                    else -> "Unable to check for updates right now. Please try again."
                }
                return PaginatedReleasesFetchResult(
                    httpStatusCode = httpResp.code,
                    pagesFetched = pagesFetched,
                    cacheStatus = "http_error_${httpResp.code}",
                    errorMessage = msg
                )
            }

            val pageItems = parseReleasesJsonSafe(httpResp.body)
            if (isFirstPage) {
                firstPageEtag = httpResp.header("ETag")?.takeIf { it.isNotBlank() }
                firstPageLastModified = httpResp.header("Last-Modified")?.takeIf { it.isNotBlank() }
            }
            collected.addAll(pageItems)
            pagesFetched++

            val linkNext = extractNextPageUrl(httpResp.header("Link"))
            nextUrl = if (linkNext != null && pageItems.isNotEmpty()) {
                linkNext
            } else {
                null
            }
        }

        // Cache ONLY non-empty valid release lists (never cache empty responses or failures!)
        val cacheStatusLabel = when {
            usedConditionalCacheHit -> "hit_304_revalidated(age=${cacheAgeMs / 1000}s)"
            bypassCache -> "refresh_bypass"
            else -> "refresh_live"
        }

        if (!usedConditionalCacheHit && collected.isNotEmpty()) {
            val combinedArray = JSONArray()
            collected.forEach { combinedArray.put(it) }
            try {
                prefs.edit()
                    .putString(KEY_CACHED_RELEASES_JSON, combinedArray.toString())
                    .putString(KEY_RELEASES_ETAG, firstPageEtag)
                    .putString(KEY_RELEASES_LAST_MODIFIED, firstPageLastModified)
                    .putLong(KEY_CACHE_SAVED_AT_MS, clockMs())
                    .putString(KEY_CACHE_APP_VERSION_SIG, installedVersionSig())
                    .apply()
            } catch (_: Exception) {}
        }

        return PaginatedReleasesFetchResult(
            releases = collected,
            httpStatusCode = firstPageStatus,
            pagesFetched = pagesFetched,
            cacheStatus = cacheStatusLabel,
            fromCache = usedConditionalCacheHit
        )
    }

    private suspend fun executeGetWithRetries(
        url: String,
        headers: Map<String, String>
    ): Result<UpdateHttpResponse> {
        var lastException: Exception? = null
        var attempt = 0
        val totalAttempts = (maxNetworkRetries + 1).coerceAtLeast(1)

        while (attempt < totalAttempts) {
            attempt++
            try {
                val resp = transport.get(url, headers)
                // Retry transient 5xx responses, but never waste retries on 304 / 403 / 404 / 429
                if (resp.code in 500..599 && attempt < totalAttempts) {
                    logWarn("Transient HTTP ${resp.code} from GitHub (attempt $attempt/$totalAttempts); retrying...")
                    if (retryDelayMs > 0L) delay(retryDelayMs * attempt)
                    continue
                }
                return Result.success(resp)
            } catch (e: IOException) {
                lastException = e
                if (attempt < totalAttempts) {
                    logWarn("Network IOException (attempt $attempt/$totalAttempts): ${e.message}")
                    if (retryDelayMs > 0L) delay(retryDelayMs * attempt)
                }
            } catch (e: Exception) {
                lastException = e
                break
            }
        }
        return Result.failure(lastException ?: IOException("Network request failed"))
    }

    private fun isRateLimitedResponse(response: UpdateHttpResponse): Boolean {
        if (response.code == 429) return true
        if (response.code == 403) {
            val remaining = response.header("X-RateLimit-Remaining")?.trim()
            if (remaining == "0") return true
            if (response.body.contains("rate limit", ignoreCase = true)) return true
        }
        return false
    }

    private fun parseReleasesJsonSafe(rawBody: String?): List<JSONObject> {
        val trimmed = rawBody?.trim().orEmpty()
        if (trimmed.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(trimmed)
            val list = ArrayList<JSONObject>(arr.length())
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { list.add(it) }
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun evaluateReleaseList(
        releases: List<JSONObject>,
        targetChannel: AppReleaseChannel,
        installedVersionName: String,
        installedVersionCode: Int,
        installedChannel: AppReleaseChannel,
        fetchResult: PaginatedReleasesFetchResult
    ): UpdateCheckOutcome {
        var draftCount = 0
        val betaReleases = mutableListOf<JSONObject>()
        val stableReleases = mutableListOf<JSONObject>()

        for (rel in releases) {
            if (rel.optBoolean("draft", false)) {
                draftCount++
                continue
            }
            val tag = rel.optString("tag_name", "").trim()
            val name = rel.optString("name", "").trim()
            if (tag.isBlank() && name.isBlank()) continue

            if (isPrereleaseGitHubRelease(rel)) {
                betaReleases.add(rel)
            } else {
                stableReleases.add(rel)
            }
        }

        val channelCandidates = if (targetChannel == AppReleaseChannel.BETA) betaReleases else stableReleases
        val supportedAbis = supportedAbisProvider()

        // Sort strictly by semantic version descending (NEVER trusting GitHub list order or created_at!)
        val sortedCandidates = channelCandidates.sortedWith { a, b ->
            val verA = normalizeVersion(a.optString("tag_name", "").ifBlank { a.optString("name", "") })
            val verB = normalizeVersion(b.optString("tag_name", "").ifBlank { b.optString("name", "") })
            val semCmp = parseVersion(verB).compareTo(parseVersion(verA))
            if (semCmp != 0) return@sortedWith semCmp
            val codeA = extractRemoteVersionCode(a) ?: 0
            val codeB = extractRemoteVersionCode(b) ?: 0
            if (codeA != codeB) return@sortedWith codeB.compareTo(codeA)
            b.optString("published_at", "").compareTo(a.optString("published_at", ""))
        }

        val baseDiag = UpdateCheckDiagnostics(
            selectedChannel = targetChannel.key,
            installedVersionName = installedVersionName,
            installedVersionCode = installedCodeOrZero(installedVersionCode),
            httpStatusCode = fetchResult.httpStatusCode,
            pagesFetched = fetchResult.pagesFetched,
            totalReleasesFetched = releases.size,
            draftReleasesSkipped = draftCount,
            betaReleaseCount = betaReleases.size,
            stableReleaseCount = stableReleases.size,
            cacheStatus = fetchResult.cacheStatus
        )

        if (sortedCandidates.isEmpty()) {
            return UpdateCheckOutcome.UpToDate(
                latestCheckedRelease = null,
                diagnostics = baseDiag.copy(
                    versionComparisonSummary = "No published ${targetChannel.label} releases found"
                ),
                fromCache = fetchResult.fromCache
            )
        }

        // Evaluate EVERY non-draft candidate in the target channel (NEVER stop at the first release!).
        // Incompatible candidates (lower/equal versionCode or previously rejected builds) are skipped so
        // a newer eligible release with a valid higher versionCode is always selected.
        data class EvaluatedCandidate(
            val rel: JSONObject,
            val tag: String,
            val versionName: String,
            val remoteCode: Int?,
            val isPrerelease: Boolean,
            val eligibility: EligibilityDecision,
            val apkAsset: ApkAssetCandidate?,
            val publishedAt: String
        )

        val eligibleCandidates = mutableListOf<EvaluatedCandidate>()
        val skippedIncompatibleNotes = mutableListOf<String>()
        var latestIneligibleInfo: AppReleaseInfo? = null
        var latestIneligibleReason = ""

        for (candidateJson in sortedCandidates) {
            val tag = candidateJson.optString("tag_name", "").trim()
            val versionName = normalizeVersion(tag.ifBlank { candidateJson.optString("name", "") })
            val remoteCode = extractRemoteVersionCode(candidateJson)
            val isPre = isPrereleaseGitHubRelease(candidateJson)
            val publishedAt = candidateJson.optString("published_at", "").trim()

            // Skip tags previously proven incompatible (e.g., downloaded APK had versionCode <= installed)
            if (isReleaseTagMarkedIncompatible(tag) || isReleaseTagMarkedIncompatible(versionName)) {
                skippedIncompatibleNotes.add("$tag(previously_rejected)")
                continue
            }

            val eligibility = evaluateUpdateEligibility(
                installedVersionName = installedVersionName,
                installedVersionCode = installedVersionCode,
                installedChannel = installedChannel,
                targetChannel = targetChannel,
                remoteVersionName = versionName,
                remoteVersionCode = remoteCode,
                remoteIsPrerelease = isPre
            )

            if (eligibility.isEligible) {
                val apkAsset = selectBestCompatibleApkAsset(candidateJson, targetChannel, supportedAbis)
                eligibleCandidates.add(
                    EvaluatedCandidate(
                        rel = candidateJson,
                        tag = tag,
                        versionName = versionName,
                        remoteCode = remoteCode,
                        isPrerelease = isPre,
                        eligibility = eligibility,
                        apkAsset = apkAsset,
                        publishedAt = publishedAt
                    )
                )
            } else {
                if (eligibility.isIncompatibleVersionCode) {
                    skippedIncompatibleNotes.add("$tag(code=${remoteCode ?: "?"})")
                }
                if (latestIneligibleInfo == null) {
                    latestIneligibleInfo = buildAppReleaseInfo(
                        rel = candidateJson,
                        targetChannel = targetChannel,
                        apkAsset = null,
                        remoteVersionCode = remoteCode,
                        isUpdateAvailable = false
                    )
                    latestIneligibleReason = eligibility.reason
                }
            }
        }

        if (eligibleCandidates.isEmpty()) {
            val summary = if (skippedIncompatibleNotes.isNotEmpty()) {
                "No eligible newer ${targetChannel.label} release (ignored ${skippedIncompatibleNotes.size} lower-versionCode release(s): ${skippedIncompatibleNotes.take(3).joinToString(", ")})"
            } else {
                latestIneligibleReason.ifBlank { "No newer ${targetChannel.label} release available" }
            }
            return UpdateCheckOutcome.UpToDate(
                latestCheckedRelease = if (skippedIncompatibleNotes.isEmpty()) latestIneligibleInfo else null,
                diagnostics = baseDiag.copy(
                    selectedTag = latestIneligibleInfo?.tagName,
                    versionComparisonSummary = summary,
                    skippedIncompatibleCount = skippedIncompatibleNotes.size
                ),
                fromCache = fetchResult.fromCache
            )
        }

        // Rank all eligible candidates:
        // 1. Verified positive remoteVersionCode > installedVersionCode ranked highest-versionCode first
        // 2. Tie-break by SemVer descending, then publishedAt descending
        // 3. Candidates with valid compatible APK assets preferred over missing-asset entries of equal code/version
        val rankedEligible = eligibleCandidates.sortedWith { a, b ->
            val hasCodeA = (a.remoteCode ?: 0) > 0
            val hasCodeB = (b.remoteCode ?: 0) > 0
            if (hasCodeA != hasCodeB) return@sortedWith if (hasCodeB) 1 else -1
            if (hasCodeA && hasCodeB && a.remoteCode != b.remoteCode) {
                return@sortedWith (b.remoteCode ?: 0).compareTo(a.remoteCode ?: 0)
            }
            val semCmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
            if (semCmp != 0) return@sortedWith semCmp
            val apkCmp = (if (b.apkAsset != null) 1 else 0).compareTo(if (a.apkAsset != null) 1 else 0)
            if (apkCmp != 0) return@sortedWith apkCmp
            b.publishedAt.compareTo(a.publishedAt)
        }

        val chosen = rankedEligible.first()
        val chosenInfo = buildAppReleaseInfo(
            rel = chosen.rel,
            targetChannel = targetChannel,
            apkAsset = chosen.apkAsset,
            remoteVersionCode = chosen.remoteCode,
            isUpdateAvailable = chosen.apkAsset != null
        )

        val finalDiag = baseDiag.copy(
            selectedTag = chosen.tag,
            versionComparisonSummary = chosen.eligibility.reason,
            apkAssetSelectionSummary = chosen.apkAsset?.let {
                "Selected ${it.name} (${it.sizeBytes} bytes, score=${it.score})"
            } ?: "No compatible APK asset found in ${chosen.tag}",
            skippedIncompatibleCount = skippedIncompatibleNotes.size
        )

        if (chosen.apkAsset == null) {
            return UpdateCheckOutcome.ApkUnavailable(
                release = chosenInfo.copy(isUpdateAvailable = false, hasValidApk = false),
                message = "Release ${chosen.tag} is published, but its APK asset is not available yet. Tap Retry shortly.",
                diagnostics = finalDiag.copy(errorSummary = "APK asset not yet uploaded for ${chosen.tag}")
            )
        }

        return UpdateCheckOutcome.UpdateAvailable(
            release = chosenInfo.copy(isUpdateAvailable = true, hasValidApk = true),
            diagnostics = finalDiag,
            fromCache = fetchResult.fromCache
        )
    }

    private fun installedCodeOrZero(code: Int): Int = code.coerceAtLeast(0)

    private fun buildAppReleaseInfo(
        rel: JSONObject,
        targetChannel: AppReleaseChannel,
        apkAsset: ApkAssetCandidate?,
        remoteVersionCode: Int?,
        isUpdateAvailable: Boolean
    ): AppReleaseInfo {
        val tagName = rel.optString("tag_name", "").trim()
        val cleanVersion = normalizeVersion(tagName.ifBlank { rel.optString("name", "") })
        val releaseName = rel.optString("name", "").trim().ifBlank { "Ctecs $tagName" }
        val releaseNotes = rel.optString("body", "").trim().ifBlank { "No release notes provided." }
        val publishedAt = rel.optString("published_at", "").trim()
        val htmlUrl = rel.optString("html_url", REPO_URL).trim().ifBlank { REPO_URL }
        val isPre = isPrereleaseGitHubRelease(rel)

        return AppReleaseInfo(
            tagName = tagName.ifBlank { "v$cleanVersion" },
            versionName = cleanVersion,
            releaseName = releaseName,
            releaseNotes = releaseNotes,
            publishedAt = publishedAt,
            apkDownloadUrl = apkAsset?.downloadUrl,
            apkSize = apkAsset?.sizeBytes ?: 0L,
            htmlUrl = htmlUrl,
            isUpdateAvailable = isUpdateAvailable,
            channel = targetChannel.key,
            isBeta = targetChannel == AppReleaseChannel.BETA || isPre,
            apkFileName = apkAsset?.name.orEmpty(),
            remoteVersionCode = remoteVersionCode,
            isPrerelease = isPre,
            hasValidApk = apkAsset != null,
            expectedSha256 = apkAsset?.digestSha256 ?: extractSha256FromReleaseBody(releaseNotes),
            sha256AssetUrl = selectSha256AssetUrl(rel, apkAsset?.name)
        )
    }

    /**
     * Fetches version-wise release notes for every Stable release from the official GitHub source.
     */
    suspend fun fetchStableReleaseHistory(
        maxPages: Int = 2,
        releasesListBaseUrl: String = RELEASES_LIST_URL,
        latestStableUrl: String = LATEST_STABLE_API_URL
    ): Result<List<StableReleaseNoteEntry>> = withContext(Dispatchers.IO) {
        try {
            val collected = mutableListOf<StableReleaseNoteEntry>()
            val seenKeys = mutableSetOf<String>()
            val nowMs = clockMs()
            var lastError: Exception? = null

            val totalPages = maxPages.coerceIn(1, 5)
            for (page in 1..totalPages) {
                val pagedUrl = if (page == 1 && !releasesListBaseUrl.contains("page=")) {
                    releasesListBaseUrl
                } else {
                    val separator = if (releasesListBaseUrl.contains("?")) "&" else "?"
                    "${releasesListBaseUrl}${separator}page=$page"
                }

                var shouldStopPaging = false
                try {
                    val response = transport.get(
                        url = pagedUrl,
                        headers = mapOf(
                            "Accept" to "application/vnd.github+json",
                            "User-Agent" to "Ctecs-Android-App"
                        )
                    )
                    if (!response.isSuccessful) {
                        lastError = Exception("Unable to load What's New right now.")
                        shouldStopPaging = true
                    } else if (response.body.isBlank()) {
                        shouldStopPaging = true
                    } else {
                        val arr = JSONArray(response.body)
                        if (arr.length() == 0) {
                            shouldStopPaging = true
                        } else {
                            val pageEntries = parseStableReleasesJson(response.body, fetchedAtMs = nowMs)
                            for (entry in pageEntries) {
                                val key = canonicalVersionKey(entry.versionName).ifBlank {
                                    entry.versionName.lowercase(Locale.ROOT)
                                }
                                if (seenKeys.add(key)) {
                                    collected.add(entry)
                                }
                            }
                            if (extractNextPageUrl(response.header("Link")) == null ||
                                collected.size >= WhatsNewManager.MAX_STABLE_RELEASES
                            ) {
                                shouldStopPaging = true
                            }
                        }
                    }
                } catch (e: Exception) {
                    lastError = e
                    break
                }
                if (shouldStopPaging) break
            }

            if (collected.isEmpty()) {
                val latestFallback = fetchLatestStableEntryDirect(latestStableUrl, nowMs)
                if (latestFallback != null) {
                    collected.add(latestFallback)
                } else if (lastError != null) {
                    return@withContext Result.failure(lastError!!)
                }
            }

            val sorted = collected
                .sortedWith { a, b ->
                    val cmp = parseVersion(b.versionName).compareTo(parseVersion(a.versionName))
                    if (cmp != 0) cmp else b.publishedAt.compareTo(a.publishedAt)
                }
                .take(WhatsNewManager.MAX_STABLE_RELEASES)
            Result.success(sorted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchLatestStableEntryDirect(
        latestStableUrl: String,
        fetchedAtMs: Long = clockMs()
    ): StableReleaseNoteEntry? {
        return try {
            val response = transport.get(
                url = latestStableUrl,
                headers = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "Ctecs-Android-App"
                )
            )
            if (!response.isSuccessful || response.body.isBlank()) return null
            parseSingleStableReleaseJson(response.body, fetchedAtMs)
        } catch (_: Exception) {
            null
        }
    }

    fun getUpdateDownloadDir(): File {
        val baseDir = appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.cacheDir
        return File(baseDir, "updates").apply { mkdirs() }
    }

    fun getSafeApkFileName(rawName: String): String =
        rawName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "Ctecs-update.apk" }

    fun getPartialApkFile(targetFileName: String): File =
        File(getUpdateDownloadDir(), "${getSafeApkFileName(targetFileName)}.part")

    fun getCompletedApkFile(targetFileName: String): File =
        File(getUpdateDownloadDir(), getSafeApkFileName(targetFileName))

    fun cleanupOldDownloadedApks(keepFileName: String? = null) {
        try {
            val dir = getUpdateDownloadDir()
            val keep = keepFileName?.let { getSafeApkFileName(it) }
            dir.listFiles()?.forEach { file ->
                if (keep == null || (file.name != keep && file.name != "$keep.part")) {
                    runCatching { file.delete() }
                }
            }
        } catch (_: Exception) {}
    }

    fun hasEnoughStorageForDownload(expectedSizeBytes: Long): Boolean {
        if (expectedSizeBytes <= 0L) return true
        return try {
            val dir = getUpdateDownloadDir()
            val stat = android.os.StatFs(dir.absolutePath)
            if (stat.blockCountLong <= 0L) return true
            val available = stat.availableBytes
            val required = (expectedSizeBytes * 1.25).toLong() + (16L * 1024L * 1024L)
            available >= required
        } catch (_: Exception) {
            true
        }
    }

    suspend fun fetchExpectedSha256IfAvailable(releaseInfo: AppReleaseInfo): String? = withContext(Dispatchers.IO) {
        normalizeSha256(releaseInfo.expectedSha256)?.let { return@withContext it }
        val shaUrl = releaseInfo.sha256AssetUrl ?: return@withContext null
        return@withContext try {
            val resp = transport.get(
                url = shaUrl,
                headers = mapOf("User-Agent" to "Ctecs-Android-App")
            )
            if (resp.isSuccessful) parseSha256FromText(resp.body) else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Backward-compatible wrapper calling the resumable download engine.
     */
    suspend fun downloadApk(
        downloadUrl: String,
        targetFileName: String,
        expectedSizeBytes: Long = 0L,
        onProgress: (Float) -> Unit
    ): Result<File> {
        return downloadApkResumable(
            downloadUrl = downloadUrl,
            targetFileName = targetFileName,
            expectedSizeBytes = expectedSizeBytes,
            onProgress = { progress -> onProgress(progress.progress) }
        )
    }

    class DownloadPausedException(val downloadedBytes: Long) : IOException("Download paused")
    class DownloadCancelledException : IOException("Download cancelled")
    class InsufficientStorageException(message: String) : IOException(message)

    /**
     * Resilient resumable APK downloader supporting:
     * - Dedicated OkHttp client without 35s total call timeout
     * - HTTP Range resume (`206 Partial Content` append, `200 OK` clean restart, `416` recovery)
     * - Automatic fresh URL re-resolution when signed GitHub asset URLs expire (HTTP 403/404/410)
     * - Transient network retry with exponential backoff preserving `.part` progress
     * - Cooperative Pause (retains `.part`) & Cancel (deletes `.part`)
     * - Real-time downloaded bytes, total bytes, speed (B/s), and ETA telemetry
     */
    suspend fun downloadApkResumable(
        downloadUrl: String,
        targetFileName: String,
        expectedSizeBytes: Long = 0L,
        maxRetries: Int = 3,
        shouldPause: () -> Boolean = { false },
        shouldCancel: () -> Boolean = { false },
        onRefreshDownloadUrl: (suspend () -> String?)? = null,
        clientOverride: OkHttpClient? = null,
        onProgress: (UpdateDownloadProgress) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isValidOfficialApkDownloadUrl(downloadUrl)) {
            val msg = "Blocked download: unverified CTECS update package source."
            logWarn(msg)
            return@withContext Result.failure(SecurityException(msg))
        }

        val safeName = getSafeApkFileName(targetFileName)
        val apkFile = getCompletedApkFile(safeName)
        val tempFile = getPartialApkFile(safeName)

        // Reuse already-complete file if it matches expected size
        if (expectedSizeBytes > 0L && apkFile.exists() && apkFile.length() == expectedSizeBytes) {
            onProgress(
                UpdateDownloadProgress(
                    downloadedBytes = expectedSizeBytes,
                    totalBytes = expectedSizeBytes,
                    progress = 1f
                )
            )
            return@withContext Result.success(apkFile)
        }

        val remainingNeeded = (expectedSizeBytes - tempFile.length()).coerceAtLeast(0L)
        if (expectedSizeBytes > 0L && !hasEnoughStorageForDownload(remainingNeeded)) {
            val msg = "Insufficient storage space to download this update."
            logWarn(msg)
            return@withContext Result.failure(InsufficientStorageException(msg))
        }

        val activeClient = clientOverride ?: downloadHttpClient
        var currentUrl = downloadUrl
        var attempt = 0
        var lastError: Exception? = null
        var refreshedUrlOnce = false

        while (attempt <= maxRetries) {
            if (shouldCancel()) {
                runCatching { tempFile.delete() }
                return@withContext Result.failure(DownloadCancelledException())
            }
            if (shouldPause()) {
                return@withContext Result.failure(DownloadPausedException(tempFile.length()))
            }

            val existingBytes = if (tempFile.exists()) tempFile.length() else 0L
            // Guard against corrupt oversized partial file
            if (expectedSizeBytes > 0L && existingBytes > expectedSizeBytes) {
                runCatching { tempFile.delete() }
            }
            val resumeOffset = if (tempFile.exists() && tempFile.length() > 0L) tempFile.length() else 0L

            try {
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "Ctecs-Android-App")
                if (resumeOffset > 0L) {
                    reqBuilder.header("Range", "bytes=$resumeOffset-")
                }

                activeClient.newCall(reqBuilder.build()).execute().use { response ->
                    // Handle expired signed asset URLs or missing redirect targets by refreshing once
                    if ((response.code == 403 || response.code == 404 || response.code == 410) &&
                        !refreshedUrlOnce && onRefreshDownloadUrl != null
                    ) {
                        val freshUrl = onRefreshDownloadUrl.invoke()
                        if (!freshUrl.isNullOrBlank() && isValidOfficialApkDownloadUrl(freshUrl)) {
                            refreshedUrlOnce = true
                            currentUrl = freshUrl
                            logInfo("Refreshed expired APK asset download URL")
                            return@use
                        }
                    }

                    // Handle HTTP 416 Range Not Satisfiable (partial may already be complete or mismatched)
                    if (response.code == 416) {
                        if (expectedSizeBytes > 0L && resumeOffset == expectedSizeBytes) {
                            if (apkFile.exists()) apkFile.delete()
                            if (!tempFile.renameTo(apkFile)) {
                                tempFile.copyTo(apkFile, overwrite = true)
                                tempFile.delete()
                            }
                            onProgress(
                                UpdateDownloadProgress(
                                    downloadedBytes = expectedSizeBytes,
                                    totalBytes = expectedSizeBytes,
                                    progress = 1f,
                                    resumedFromBytes = resumeOffset
                                )
                            )
                            return@withContext Result.success(apkFile)
                        }
                        runCatching { tempFile.delete() }
                        attempt++
                        return@use
                    }

                    if (response.code in 500..599) {
                        throw IOException("Update server temporarily unavailable (${response.code}).")
                    }

                    if (!response.isSuccessful) {
                        val msg = "Unable to download update right now. Please try again."
                        logWarn("Download failed with status ${response.code}")
                        return@withContext Result.failure(IOException(msg))
                    }

                    val body = response.body ?: throw IOException("Empty download stream")
                    val isResumed = response.code == 206 && resumeOffset > 0L
                    val effectiveStart = if (isResumed) resumeOffset else 0L
                    if (!isResumed && tempFile.exists()) {
                        tempFile.delete()
                    }

                    val contentRangeTotal = response.header("Content-Range")
                        ?.substringAfter('/', "")
                        ?.trim()
                        ?.toLongOrNull()
                    val serverLength = body.contentLength().takeIf { it > 0L }
                    val totalBytes = when {
                        contentRangeTotal != null && contentRangeTotal > 0L -> contentRangeTotal
                        isResumed && serverLength != null -> effectiveStart + serverLength
                        serverLength != null -> serverLength
                        expectedSizeBytes > 0L -> expectedSizeBytes
                        else -> 0L
                    }

                    var totalRead = effectiveStart
                    var lastEmitMs = 0L
                    val startMs = clockMs()
                    var bytesSinceStart = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(tempFile, isResumed).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                if (shouldCancel()) {
                                    output.flush()
                                    runCatching { tempFile.delete() }
                                    return@withContext Result.failure(DownloadCancelledException())
                                }
                                if (shouldPause()) {
                                    output.flush()
                                    return@withContext Result.failure(DownloadPausedException(totalRead))
                                }
                                output.write(buffer, 0, bytesRead)
                                totalRead += bytesRead
                                bytesSinceStart += bytesRead

                                val now = clockMs()
                                if (now - lastEmitMs >= 150L || (totalBytes > 0L && totalRead >= totalBytes)) {
                                    lastEmitMs = now
                                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                                    val speed = if (elapsedSec >= 0.25) (bytesSinceStart / elapsedSec).toLong() else 0L
                                    val eta = if (speed > 0L && totalBytes > totalRead) {
                                        (totalBytes - totalRead) / speed
                                    } else null
                                    val pct = if (totalBytes > 0L) {
                                        (totalRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                    onProgress(
                                        UpdateDownloadProgress(
                                            downloadedBytes = totalRead,
                                            totalBytes = totalBytes,
                                            progress = pct,
                                            speedBytesPerSec = speed,
                                            etaSeconds = eta,
                                            resumedFromBytes = effectiveStart
                                        )
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    if (totalRead <= 0L) {
                        runCatching { tempFile.delete() }
                        throw IOException("Downloaded APK file is empty.")
                    }
                    if (expectedSizeBytes > 0L && totalRead != expectedSizeBytes) {
                        throw IOException("Download incomplete: expected $expectedSizeBytes bytes, received $totalRead bytes.")
                    }

                    if (apkFile.exists()) apkFile.delete()
                    if (!tempFile.renameTo(apkFile)) {
                        tempFile.copyTo(apkFile, overwrite = true)
                        tempFile.delete()
                    }
                    onProgress(
                        UpdateDownloadProgress(
                            downloadedBytes = totalRead,
                            totalBytes = if (totalBytes > 0L) totalBytes else totalRead,
                            progress = 1f,
                            speedBytesPerSec = 0L,
                            etaSeconds = 0L,
                            resumedFromBytes = effectiveStart
                        )
                    )
                    logInfo("Downloaded APK successfully: ${apkFile.name} ($totalRead bytes, resumedFrom=$effectiveStart)")
                    return@withContext Result.success(apkFile)
                }

                // Loop continues immediately after URL refresh or 416 reset
                if (refreshedUrlOnce) continue
            } catch (e: DownloadPausedException) {
                return@withContext Result.failure(e)
            } catch (e: DownloadCancelledException) {
                runCatching { tempFile.delete() }
                return@withContext Result.failure(e)
            } catch (e: IOException) {
                lastError = e
                attempt++
                if (attempt <= maxRetries) {
                    logWarn("Resumable download transient error ($attempt/$maxRetries): ${e.message}")
                    if (retryDelayMs > 0L) delay(retryDelayMs * attempt)
                }
            } catch (e: Exception) {
                lastError = e
                logWarn("APK download error: ${e.message}")
                break
            }
        }

        // Preserve `.part` file so user can tap Resume / Retry later without losing downloaded bytes!
        Result.failure(lastError ?: IOException("Unable to download update. Please check your connection and try again."))
    }

    /**
     * Validates a downloaded APK file before launching the Android package installer:
     * 1. File integrity & expected byte size check
     * 2. Optional trusted SHA-256 checksum verification
     * 3. Package name (`applicationId`) matches the currently installed CTECS app
     * 4. Signing certificate compatibility check against installed CTECS signing keys
     * 5. Strict Android versionCode upgrade check (`archiveVersionCode > installedVersionCode`)
     * 6. Cross-check downloaded APK metadata against the selected release metadata
     */
    fun validateDownloadedApk(
        apkFile: File,
        expectedApkSize: Long = 0L,
        installedVersionCode: Int = installedVersionCodeProvider(),
        expectedVersionCode: Int? = null,
        expectedVersionName: String? = null,
        expectedSha256: String? = null
    ): ApkValidationResult {
        apkValidatorOverride?.let {
            return it.validate(apkFile, expectedApkSize, installedVersionCode)
        }

        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return ApkValidationResult(
                isCompatible = false,
                errorReason = "Downloaded APK file is missing or corrupted."
            )
        }
        if (expectedApkSize > 0L && apkFile.length() != expectedApkSize) {
            return ApkValidationResult(
                isCompatible = false,
                errorReason = "APK file size mismatch (expected $expectedApkSize bytes, got ${apkFile.length()} bytes)."
            )
        }

        val normalizedExpectedSha = normalizeSha256(expectedSha256)
        val actualSha256 = computeFileSha256(apkFile)
        val sha256Verified: Boolean? = if (normalizedExpectedSha != null) {
            if (actualSha256 == null || !actualSha256.equals(normalizedExpectedSha, ignoreCase = true)) {
                val msg = "APK integrity check failed: SHA-256 checksum does not match the published release."
                logWarn("$msg expected=$normalizedExpectedSha actual=$actualSha256")
                return ApkValidationResult(
                    isCompatible = false,
                    signatureVerified = false,
                    errorReason = msg,
                    sha256Verified = false,
                    actualSha256 = actualSha256
                )
            }
            true
        } else {
            null
        }

        val pm = appContext.packageManager
        val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

        val archiveInfo: PackageInfo = try {
            if (apkArchiveInfoProvider != null) {
                apkArchiveInfoProvider.invoke(apkFile, archiveFlags)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(archiveFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, archiveFlags)
            }
        } catch (e: Exception) {
            logWarn("Failed to parse APK archive: ${e.message}")
            null
        } ?: return ApkValidationResult(
            isCompatible = false,
            errorReason = "Downloaded file is not a valid Android APK package."
        )

        val expectedPackage = appContext.packageName
        if (archiveInfo.packageName != expectedPackage) {
            val msg = "Incompatible APK package ID (${archiveInfo.packageName}); expected $expectedPackage."
            logWarn(msg)
            return ApkValidationResult(
                isCompatible = false,
                packageName = archiveInfo.packageName,
                versionName = archiveInfo.versionName,
                errorReason = msg
            )
        }

        val archiveVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archiveInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.versionCode.toLong()
        }

        val installedCerts = extractSigningCertDigests(getInstalledPackageInfo(pm, expectedPackage, archiveFlags))
        val archiveCerts = extractSigningCertDigests(archiveInfo)

        val signatureVerified = when {
            installedCerts.isNotEmpty() && archiveCerts.isNotEmpty() -> {
                val sharesSigner = installedCerts.any { it in archiveCerts }
                if (!sharesSigner) {
                    val msg = "Incompatible update signature: this APK was signed with a different certificate than the installed CTECS app."
                    logWarn(msg)
                    return ApkValidationResult(
                        isCompatible = false,
                        packageName = archiveInfo.packageName,
                        versionName = archiveInfo.versionName,
                        versionCode = archiveVersionCode,
                        signatureVerified = false,
                        errorReason = msg
                    )
                }
                true
            }
            else -> false
        }

        // Strict Android versionCode compatibility check: reject both lower AND equal versionCode
        if (installedVersionCode > 1 && archiveVersionCode <= installedVersionCode.toLong()) {
            val msg = if (archiveVersionCode < installedVersionCode.toLong()) {
                "APK build ($archiveVersionCode) is older than installed build ($installedVersionCode)."
            } else {
                "APK build ($archiveVersionCode) matches the already installed build ($installedVersionCode)."
            }
            logWarn(msg)
            return ApkValidationResult(
                isCompatible = false,
                packageName = archiveInfo.packageName,
                versionName = archiveInfo.versionName,
                versionCode = archiveVersionCode,
                signatureVerified = signatureVerified,
                errorReason = msg,
                isDowngradeOrSameVersion = true
            )
        }

        // Cross-check downloaded APK metadata against the selected release metadata
        if (expectedVersionCode != null && expectedVersionCode > 0 && archiveVersionCode != expectedVersionCode.toLong()) {
            val msg = "Downloaded APK build ($archiveVersionCode) does not match selected release build ($expectedVersionCode)."
            logWarn(msg)
            return ApkValidationResult(
                isCompatible = false,
                packageName = archiveInfo.packageName,
                versionName = archiveInfo.versionName,
                versionCode = archiveVersionCode,
                signatureVerified = signatureVerified,
                errorReason = msg
            )
        }
        if (!expectedVersionName.isNullOrBlank() &&
            !archiveInfo.versionName.isNullOrBlank() &&
            !versionsMatch(archiveInfo.versionName!!, expectedVersionName)
        ) {
            val msg = "Downloaded APK version (${archiveInfo.versionName}) does not match selected release ($expectedVersionName)."
            logWarn(msg)
            return ApkValidationResult(
                isCompatible = false,
                packageName = archiveInfo.packageName,
                versionName = archiveInfo.versionName,
                versionCode = archiveVersionCode,
                signatureVerified = signatureVerified,
                errorReason = msg
            )
        }

        logInfo(
            "APK validated: pkg=${archiveInfo.packageName}, ver=${archiveInfo.versionName} ($archiveVersionCode), sigVerified=$signatureVerified, sha256Verified=$sha256Verified"
        )
        return ApkValidationResult(
            isCompatible = true,
            packageName = archiveInfo.packageName,
            versionName = archiveInfo.versionName,
            versionCode = archiveVersionCode,
            signatureVerified = signatureVerified,
            sha256Verified = sha256Verified,
            actualSha256 = actualSha256
        )
    }

    private fun getInstalledPackageInfo(
        pm: PackageManager,
        packageName: String,
        flags: Int
    ): PackageInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, flags)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractSigningCertDigests(info: PackageInfo?): Set<String> {
        if (info == null) return emptySet()
        val rawSigs = mutableListOf<ByteArray>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            if (signingInfo != null) {
                signingInfo.apkContentsSigners?.forEach { rawSigs.add(it.toByteArray()) }
                signingInfo.signingCertificateHistory?.forEach { rawSigs.add(it.toByteArray()) }
            }
        }
        if (rawSigs.isEmpty()) {
            @Suppress("DEPRECATION")
            info.signatures?.forEach { rawSigs.add(it.toByteArray()) }
        }
        if (rawSigs.isEmpty()) return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return rawSigs.map { bytes ->
            md.digest(bytes).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                appContext.packageManager.canRequestPackageInstalls()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }
    }

    /**
     * Triggers Android package installer intent for a validated APK, respecting Android 8–16
     * Unknown App Sources permission and NEVER installing silently without user confirmation.
     */
    fun installApk(apkFile: File): InstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            logWarn("Install aborted: APK file not found (${apkFile.name})")
            return InstallLaunchResult.FILE_MISSING
        }

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !appContext.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${appContext.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                logInfo("Requested Android unknown app sources permission before APK installation")
                return InstallLaunchResult.REQUIRES_UNKNOWN_SOURCES_PERMISSION
            }

            val apkUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            logInfo("Launched Android system package installer for ${apkFile.name}")
            InstallLaunchResult.LAUNCHED_INSTALLER
        } catch (e: Exception) {
            logWarn("Failed to launch Android installer: ${e.message}")
            InstallLaunchResult.LAUNCH_FAILED
        }
    }

    private fun logDiagnostics(diag: UpdateCheckDiagnostics, outcomeLabel: String) {
        val releaseCounts = if (diag.selectedChannel.equals(AppReleaseChannel.STABLE.key, ignoreCase = true)) {
            "releases=${diag.stableReleaseCount}(stable=${diag.stableReleaseCount})"
        } else {
            "releases=${diag.totalReleasesFetched}(beta=${diag.betaReleaseCount},stable=${diag.stableReleaseCount},draft=${diag.draftReleasesSkipped})"
        }
        logInfo(
            "Outcome=$outcomeLabel | channel=${diag.selectedChannel} | " +
                "installed=${diag.installedVersionName}(${diag.installedVersionCode}) | " +
                "http=${diag.httpStatusCode} | pages=${diag.pagesFetched} | " +
                "$releaseCounts | " +
                "selected=${diag.selectedTag ?: "none"} | cmp=${diag.versionComparisonSummary} | " +
                "apk=${diag.apkAssetSelectionSummary} | cache=${diag.cacheStatus}" +
                (diag.errorSummary?.let { " | err=$it" } ?: "")
        )
    }

    private fun logInfo(msg: String) {
        try {
            Log.i(LOG_TAG, msg)
        } catch (_: Throwable) {
            // Safe no-op in non-Android unit tests if Log is unmocked
        }
    }

    private fun logWarn(msg: String) {
        try {
            Log.w(LOG_TAG, msg)
        } catch (_: Throwable) {}
    }
}
