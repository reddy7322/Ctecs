package com.example.backup.unified

import android.net.Uri
import android.util.Base64
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Official OAuth 2.0 Authorization Code + PKCE (S256) manager for Google Drive, Microsoft OneDrive,
 * and Dropbox.
 *
 * Security guarantees:
 * - Never asks users for cloud account passwords.
 * - Uses minimal required app/backup scopes (`drive.file`, `Files.ReadWrite.AppFolder`, Dropbox app folder).
 * - Uses PKCE S256 + cryptographically random `state` token to protect against authorization code interception and CSRF.
 * - Persists all tokens strictly inside [SecureCloudTokenStore] (AndroidKeyStore AES-256-GCM).
 * - Client IDs are injected from BuildConfig / environment variables (never hardcoded secrets).
 */
class CloudOAuthPkceManager(
    private val tokenStore: SecureCloudTokenStore,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val clientIdProvider: (CloudProviderType) -> String = ::defaultClientIdFor
) {

    companion object {
        const val OAUTH_REDIRECT_URI = "com.aistudio.ctecshighwaycam.pqzrt:/oauth2redirect"
        const val OAUTH_REDIRECT_SCHEME = "com.aistudio.ctecshighwaycam.pqzrt"
        const val OAUTH_REDIRECT_HOST = "oauth2redirect"

        private val secureRandom = SecureRandom()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()

        fun defaultClientIdFor(type: CloudProviderType): String = when (type) {
            CloudProviderType.GOOGLE_DRIVE -> BuildConfig.GOOGLE_DRIVE_OAUTH_CLIENT_ID.trim()
            CloudProviderType.ONEDRIVE -> BuildConfig.ONEDRIVE_OAUTH_CLIENT_ID.trim()
            CloudProviderType.DROPBOX -> BuildConfig.DROPBOX_OAUTH_CLIENT_ID.trim()
            else -> ""
        }
    }

    fun isProviderOAuthConfigured(providerType: CloudProviderType): Boolean {
        if (!providerType.supportsOAuth) return true
        return clientIdProvider(providerType).isNotBlank()
    }

    fun buildAuthorizationRequest(
        providerType: CloudProviderType,
        forceAccountSelection: Boolean = true
    ): OAuthAuthorizationRequest {
        require(providerType.supportsOAuth) { "${providerType.displayName} does not use OAuth 2.0." }
        val clientId = clientIdProvider(providerType)
        require(clientId.isNotBlank()) {
            "${providerType.displayName} OAuth Client ID is not configured in this build. " +
                "Configure ${providerType.name}_OAUTH_CLIENT_ID in .env or use WebDAV."
        }

        val state = generateRandomUrlSafe(24)
        val codeVerifier = generateRandomUrlSafe(48)
        val codeChallenge = sha256Base64Url(codeVerifier)

        tokenStore.savePendingOAuthPkce(
            providerType = providerType,
            state = state,
            codeVerifier = codeVerifier,
            redirectUri = OAUTH_REDIRECT_URI
        )

        val authUrl = when (providerType) {
            CloudProviderType.GOOGLE_DRIVE -> Uri.parse("https://accounts.google.com/o/oauth2/v2/auth")
                .buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", "https://www.googleapis.com/auth/drive.file email profile")
                .appendQueryParameter("access_type", "offline")
                .appendQueryParameter("prompt", if (forceAccountSelection) "select_account consent" else "consent")
                .appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .build()
                .toString()

            CloudProviderType.ONEDRIVE -> Uri.parse("https://login.microsoftonline.com/common/oauth2/v2.0/authorize")
                .buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("scope", "offline_access Files.ReadWrite.AppFolder User.Read")
                .apply {
                    if (forceAccountSelection) {
                        appendQueryParameter("prompt", "select_account")
                    }
                }
                .appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .build()
                .toString()

            CloudProviderType.DROPBOX -> Uri.parse("https://www.dropbox.com/oauth2/authorize")
                .buildUpon()
                .appendQueryParameter("client_id", clientId)
                .appendQueryParameter("redirect_uri", OAUTH_REDIRECT_URI)
                .appendQueryParameter("response_type", "code")
                .appendQueryParameter("token_access_type", "offline")
                .appendQueryParameter("scope", "files.content.write files.content.read account_info.read")
                .apply {
                    if (forceAccountSelection) {
                        appendQueryParameter("force_reapprove", "true")
                    }
                }
                .appendQueryParameter("code_challenge", codeChallenge)
                .appendQueryParameter("code_challenge_method", "S256")
                .appendQueryParameter("state", state)
                .build()
                .toString()

            else -> throw IllegalArgumentException("Unsupported OAuth provider: $providerType")
        }

        return OAuthAuthorizationRequest(
            providerType = providerType,
            authorizationUrl = authUrl,
            state = state,
            redirectUri = OAUTH_REDIRECT_URI
        )
    }

    /**
     * Completes an OAuth 2.0 PKCE redirect callback URI (`com.aistudio.ctecshighwaycam.pqzrt:/oauth2redirect?code=...&state=...`).
     */
    suspend fun handleOAuthRedirectUri(callbackUri: Uri): Result<CloudAccountInfo> = withContext(Dispatchers.IO) {
        try {
            val error = callbackUri.getQueryParameter("error")
            if (!error.isNullOrBlank()) {
                val desc = callbackUri.getQueryParameter("error_description") ?: error
                return@withContext Result.failure(IllegalStateException("Authorization cancelled or denied: $desc"))
            }
            val code = callbackUri.getQueryParameter("code")
                ?: return@withContext Result.failure(IllegalArgumentException("Missing authorization code in redirect."))
            val returnedState = callbackUri.getQueryParameter("state").orEmpty()

            val pending = tokenStore.consumePendingOAuthPkce()
                ?: return@withContext Result.failure(IllegalStateException("No pending OAuth sign-in session found."))
            val expectedState = pending.optString("state", "")
            if (expectedState.isBlank() || expectedState != returnedState) {
                return@withContext Result.failure(SecurityException("OAuth state verification failed. Please retry."))
            }

            val providerType = CloudProviderType.fromKey(pending.optString("providerType"))
            val codeVerifier = pending.optString("codeVerifier", "")
            val redirectUri = pending.optString("redirectUri", OAUTH_REDIRECT_URI)
            val clientId = clientIdProvider(providerType)

            val tokenUrl = tokenEndpointFor(providerType)
            val form = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("client_id", clientId)
                .add("code", code)
                .add("redirect_uri", redirectUri)
                .add("code_verifier", codeVerifier)
                .build()

            val responseJson = executeTokenRequest(tokenUrl, form)
            val accessToken = responseJson.optString("access_token", "")
            if (accessToken.isBlank()) {
                return@withContext Result.failure(IllegalStateException("Provider did not return an access token."))
            }
            val refreshToken = responseJson.optString("refresh_token", "")
            val expiresInSec = responseJson.optLong("expires_in", 3600L)
            val expiresAt = System.currentTimeMillis() + (expiresInSec * 1000L)

            val (email, name) = fetchAccountIdentity(providerType, accessToken)
            val session = CloudSessionTokens(
                providerType = providerType,
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtEpochMs = expiresAt,
                accountEmail = email,
                displayName = name.ifBlank { email.ifBlank { providerType.displayName } }
            )
            tokenStore.saveSession(session)

            Result.success(
                CloudAccountInfo(
                    providerType = providerType,
                    accountEmail = session.accountEmail,
                    displayName = session.displayName,
                    connectedAtEpochMs = System.currentTimeMillis()
                )
            )
        } catch (e: Throwable) {
            Result.failure(e)
        }
    }

    /**
     * Returns a valid access token for [providerType], automatically refreshing via refresh_token
     * if expired. Throws [CloudAuthExpiredException] if not connected or if refresh fails/revoked.
     */
    suspend fun requireValidAccessToken(providerType: CloudProviderType): String = withContext(Dispatchers.IO) {
        val current = tokenStore.loadSession(providerType)
            ?: throw CloudAuthExpiredException(providerType, "${providerType.displayName} is not connected.")
        if (!current.isExpired()) {
            return@withContext current.accessToken
        }
        if (current.refreshToken.isBlank()) {
            throw CloudAuthExpiredException(providerType, "${providerType.displayName} session expired. Please reconnect.")
        }
        val clientId = clientIdProvider(providerType)
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", clientId)
            .add("refresh_token", current.refreshToken)
            .build()
        try {
            val refreshed = executeTokenRequest(tokenEndpointFor(providerType), form)
            val newAccess = refreshed.optString("access_token", "")
            if (newAccess.isBlank()) {
                throw CloudAuthExpiredException(providerType)
            }
            val newRefresh = refreshed.optString("refresh_token", "").ifBlank { current.refreshToken }
            val expiresInSec = refreshed.optLong("expires_in", 3600L)
            val updated = current.copy(
                accessToken = newAccess,
                refreshToken = newRefresh,
                expiresAtEpochMs = System.currentTimeMillis() + (expiresInSec * 1000L)
            )
            tokenStore.saveSession(updated)
            newAccess
        } catch (e: CloudAuthExpiredException) {
            throw e
        } catch (e: Throwable) {
            throw CloudAuthExpiredException(
                providerType,
                "${providerType.displayName} token refresh failed: ${e.message ?: "authorization revoked"}"
            )
        }
    }

    /**
     * Safely revokes the user's OAuth token with the provider (best-effort) and clears all
     * locally encrypted tokens and resumable upload sessions for [providerType].
     * NEVER deletes any backup files stored in the user's personal cloud account.
     *
     * @return true if remote revocation succeeded or was not required; local credentials are always cleared.
     */
    suspend fun revokeAndClearSession(providerType: CloudProviderType): Boolean = withContext(Dispatchers.IO) {
        val current = tokenStore.loadSession(providerType)
        var remoteRevoked = false
        try {
            if (current != null) {
                when (providerType) {
                    CloudProviderType.GOOGLE_DRIVE -> {
                        val tokenToRevoke = current.refreshToken.ifBlank { current.accessToken }
                        if (tokenToRevoke.isNotBlank()) {
                            val form = FormBody.Builder().add("token", tokenToRevoke).build()
                            val req = Request.Builder()
                                .url("https://oauth2.googleapis.com/revoke")
                                .post(form)
                                .build()
                            remoteRevoked = runCatching {
                                httpClient.newCall(req).execute().use { it.isSuccessful }
                            }.getOrDefault(false)
                        }
                    }
                    CloudProviderType.DROPBOX -> {
                        if (current.accessToken.isNotBlank()) {
                            val req = Request.Builder()
                                .url("https://api.dropboxapi.com/2/auth/token/revoke")
                                .header("Authorization", "Bearer ${current.accessToken}")
                                .post(okhttp3.RequestBody.create(null, ByteArray(0)))
                                .build()
                            remoteRevoked = runCatching {
                                httpClient.newCall(req).execute().use { it.isSuccessful }
                            }.getOrDefault(false)
                        }
                    }
                    else -> {
                        // Microsoft OneDrive public-client OAuth tokens are revoked locally by clearing
                        // encrypted access/refresh tokens and forcing prompt=select_account on reconnect.
                        remoteRevoked = true
                    }
                }
            }
        } finally {
            tokenStore.clearSession(providerType)
        }
        remoteRevoked
    }

    private fun tokenEndpointFor(providerType: CloudProviderType): String = when (providerType) {
        CloudProviderType.GOOGLE_DRIVE -> "https://oauth2.googleapis.com/token"
        CloudProviderType.ONEDRIVE -> "https://login.microsoftonline.com/common/oauth2/v2.0/token"
        CloudProviderType.DROPBOX -> "https://api.dropboxapi.com/oauth2/token"
        else -> throw IllegalArgumentException("No OAuth token endpoint for $providerType")
    }

    private fun executeTokenRequest(url: String, body: FormBody): JSONObject {
        val req = Request.Builder().url(url).post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OAuth token endpoint returned HTTP ${resp.code}")
            }
            return JSONObject(raw)
        }
    }

    private fun fetchAccountIdentity(providerType: CloudProviderType, accessToken: String): Pair<String, String> {
        return runCatching {
            when (providerType) {
                CloudProviderType.GOOGLE_DRIVE -> {
                    val req = Request.Builder()
                        .url("https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)")
                        .header("Authorization", "Bearer $accessToken")
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val user = JSONObject(resp.body?.string().orEmpty()).optJSONObject("user")
                        Pair(user?.optString("emailAddress", "").orEmpty(), user?.optString("displayName", "").orEmpty())
                    }
                }
                CloudProviderType.ONEDRIVE -> {
                    val req = Request.Builder()
                        .url("https://graph.microsoft.com/v1.0/me")
                        .header("Authorization", "Bearer $accessToken")
                        .get()
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val obj = JSONObject(resp.body?.string().orEmpty())
                        val email = obj.optString("mail", "").ifBlank { obj.optString("userPrincipalName", "") }
                        Pair(email, obj.optString("displayName", ""))
                    }
                }
                CloudProviderType.DROPBOX -> {
                    val req = Request.Builder()
                        .url("https://api.dropboxapi.com/2/users/get_current_account")
                        .header("Authorization", "Bearer $accessToken")
                        .post(okhttp3.RequestBody.create(null, ByteArray(0)))
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val obj = JSONObject(resp.body?.string().orEmpty())
                        val email = obj.optString("email", "")
                        val name = obj.optJSONObject("name")?.optString("display_name", "").orEmpty()
                        Pair(email, name)
                    }
                }
                else -> Pair("", "")
            }
        }.getOrDefault(Pair("", ""))
    }

    private fun generateRandomUrlSafe(byteCount: Int): String {
        val bytes = ByteArray(byteCount).also { secureRandom.nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}
