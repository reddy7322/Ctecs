package com.example.backup.unified

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Security utilities for CTECS unified backup:
 * - SHA-256 content hashing for integrity verification & incremental deduplication
 * - Canonical path confinement to prevent Zip Slip / directory traversal
 * - HTTPS URL validation for cloud endpoints
 */
object BackupSecurityUtils {
    private val SAFE_SEGMENT_REGEX = Regex("[^A-Za-z0-9._-]")

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    /**
     * Resolves [relativePath] strictly within [baseDir], blocking any path traversal (`..`),
     * null bytes, or symlink/canonical escapes.
     */
    fun resolveSafelyUnder(baseDir: File, relativePath: String): File {
        val normalized = relativePath.replace('\\', '/').trimStart('/')
        require(normalized.isNotBlank() && !normalized.contains('\u0000')) {
            "Invalid backup relative path"
        }
        val segments = normalized.split('/')
        require(segments.none { it == ".." || it == "." || it.isBlank() }) {
            "Path traversal rejected: $relativePath"
        }
        val canonicalBase = baseDir.canonicalFile
        val candidate = File(canonicalBase, normalized).canonicalFile
        val basePath = canonicalBase.path.let { if (it.endsWith(File.separator)) it else "$it${File.separator}" }
        require(candidate.path == canonicalBase.path || candidate.path.startsWith(basePath)) {
            "Resolved path escaped backup root: $relativePath"
        }
        return candidate
    }

    fun sanitizeFolderSegment(raw: String, fallback: String = "item"): String {
        val cleaned = raw.trim().replace(SAFE_SEGMENT_REGEX, "_").trim('_')
        return if (cleaned.isBlank()) fallback else cleaned.take(96)
    }

    fun isSafeCloudEndpointUrl(url: String, allowLocalhostForTests: Boolean = false): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("https://")) return true
        if (allowLocalhostForTests &&
            (lower.startsWith("http://127.0.0.1") || lower.startsWith("http://localhost"))
        ) {
            return true
        }
        return false
    }
}

/**
 * Optional user-controlled backup file encryption using AES-256-GCM + PBKDF2WithHmacSHA256.
 * Header layout:
 * [0..6]   ASCII magic "CTECSE1" (7 bytes)
 * [7..22]  Random 16-byte PBKDF2 salt
 * [23..34] Random 12-byte GCM IV
 * [35..]   AES-256-GCM ciphertext + 128-bit auth tag
 */
object BackupPasswordCipher {
    private val MAGIC = "CTECSE1".toByteArray(Charsets.US_ASCII)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private val secureRandom = SecureRandom()

    fun isEncryptedBytes(bytes: ByteArray): Boolean {
        if (bytes.size < MAGIC.size + SALT_BYTES + IV_BYTES + 16) return false
        for (i in MAGIC.indices) {
            if (bytes[i] != MAGIC[i]) return false
        }
        return true
    }

    fun isEncryptedFile(file: File): Boolean {
        if (!file.exists() || file.length() < MAGIC.size + SALT_BYTES + IV_BYTES + 16) return false
        return try {
            val header = ByteArray(MAGIC.size)
            FileInputStream(file).use { it.read(header) }
            header.contentEquals(MAGIC)
        } catch (_: Exception) {
            false
        }
    }

    fun encryptBytes(plainBytes: ByteArray, password: String): ByteArray {
        require(password.length >= 6) { "Encryption password must be at least 6 characters." }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val passwordChars = password.toCharArray()
        return try {
            val key = deriveKey(passwordChars, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val encrypted = cipher.doFinal(plainBytes)
            ByteArray(MAGIC.size + SALT_BYTES + IV_BYTES + encrypted.size).apply {
                System.arraycopy(MAGIC, 0, this, 0, MAGIC.size)
                System.arraycopy(salt, 0, this, MAGIC.size, SALT_BYTES)
                System.arraycopy(iv, 0, this, MAGIC.size + SALT_BYTES, IV_BYTES)
                System.arraycopy(encrypted, 0, this, MAGIC.size + SALT_BYTES + IV_BYTES, encrypted.size)
            }
        } finally {
            passwordChars.fill('\u0000')
        }
    }

    fun decryptBytes(payload: ByteArray, password: String): ByteArray {
        require(isEncryptedBytes(payload)) { "Payload is not a valid CTECS encrypted backup blob." }
        val salt = payload.copyOfRange(MAGIC.size, MAGIC.size + SALT_BYTES)
        val iv = payload.copyOfRange(MAGIC.size + SALT_BYTES, MAGIC.size + SALT_BYTES + IV_BYTES)
        val ciphertext = payload.copyOfRange(MAGIC.size + SALT_BYTES + IV_BYTES, payload.size)
        val passwordChars = password.toCharArray()
        return try {
            val key = deriveKey(passwordChars, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw SecurityException("Incorrect backup password or corrupted encrypted data.", e)
        } finally {
            passwordChars.fill('\u0000')
        }
    }

    fun encryptFile(source: File, destination: File, password: String) {
        val plain = source.readBytes()
        val encrypted = encryptBytes(plain, password)
        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { it.write(encrypted) }
    }

    fun decryptFile(source: File, destination: File, password: String) {
        val payload = source.readBytes()
        val plain = decryptBytes(payload, password)
        destination.parentFile?.mkdirs()
        FileOutputStream(destination).use { it.write(plain) }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_BITS)
        return try {
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}

/**
 * OAuth / WebDAV token payload kept exclusively in encrypted app-private storage.
 * NEVER exported into any backup file or written to public shared storage.
 */
data class CloudSessionTokens(
    val providerType: CloudProviderType,
    val accessToken: String,
    val refreshToken: String = "",
    val expiresAtEpochMs: Long = 0L,
    val accountEmail: String = "",
    val displayName: String = "",
    val endpointUrl: String = "",
    val username: String = ""
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis(), skewMs: Long = 60_000L): Boolean {
        return expiresAtEpochMs > 0L && nowMs >= (expiresAtEpochMs - skewMs)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("providerType", providerType.key)
        put("accessToken", accessToken)
        put("refreshToken", refreshToken)
        put("expiresAtEpochMs", expiresAtEpochMs)
        put("accountEmail", accountEmail)
        put("displayName", displayName)
        put("endpointUrl", endpointUrl)
        put("username", username)
    }

    companion object {
        fun fromJson(obj: JSONObject?): CloudSessionTokens? {
            if (obj == null) return null
            val token = obj.optString("accessToken", "")
            if (token.isBlank()) return null
            return CloudSessionTokens(
                providerType = CloudProviderType.fromKey(obj.optString("providerType")),
                accessToken = token,
                refreshToken = obj.optString("refreshToken", ""),
                expiresAtEpochMs = obj.optLong("expiresAtEpochMs", 0L),
                accountEmail = obj.optString("accountEmail", ""),
                displayName = obj.optString("displayName", ""),
                endpointUrl = obj.optString("endpointUrl", ""),
                username = obj.optString("username", "")
            )
        }
    }
}

/**
 * App-private AndroidKeyStore AES-256-GCM encrypted token & credential store.
 * Automatically falls back to app-private per-install key in JVM/Robolectric unit tests where
 * AndroidKeyStore is unavailable.
 */
class SecureCloudTokenStore(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "ctecs_cloud_secure_tokens_v1"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "ctecs_cloud_backup_master_key_v1"
        private const val FALLBACK_KEY_PREF = "_internal_test_key_material"
        private const val GCM_TAG_BITS = 128
        private const val IV_BYTES = 12
    }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getOrCreateMasterKey(): SecretKey {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
            ks.load(null)
            val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) {
                existing
            } else {
                val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGen.init(spec)
                keyGen.generateKey()
            }
        } catch (_: Throwable) {
            // Robolectric / JVM fallback: per-install random 256-bit AES key in MODE_PRIVATE prefs
            val stored = prefs.getString(FALLBACK_KEY_PREF, null)
            val raw = if (!stored.isNullOrBlank()) {
                Base64.decode(stored, Base64.NO_WRAP)
            } else {
                ByteArray(32).also {
                    SecureRandom().nextBytes(it)
                    prefs.edit().putString(FALLBACK_KEY_PREF, Base64.encodeToString(it, Base64.NO_WRAP)).apply()
                }
            }
            SecretKeySpec(raw, "AES")
        }
    }

    private fun encryptString(plain: String): String {
        val key = getOrCreateMasterKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decryptString(encoded: String): String? {
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= IV_BYTES + 16) return null
            val iv = combined.copyOfRange(0, IV_BYTES)
            val ct = combined.copyOfRange(IV_BYTES, combined.size)
            val key = getOrCreateMasterKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveSession(tokens: CloudSessionTokens) {
        val encrypted = encryptString(tokens.toJson().toString())
        prefs.edit().putString("session_${tokens.providerType.key}", encrypted).apply()
    }

    fun loadSession(providerType: CloudProviderType): CloudSessionTokens? {
        val encrypted = prefs.getString("session_${providerType.key}", null) ?: return null
        val json = decryptString(encrypted) ?: return null
        return try {
            CloudSessionTokens.fromJson(JSONObject(json))
        } catch (_: Throwable) {
            null
        }
    }

    fun clearSession(providerType: CloudProviderType) {
        val resumePrefix = "resume_${providerType.key}_"
        val editor = prefs.edit().remove("session_${providerType.key}")
        prefs.all.keys
            .filter { it.startsWith(resumePrefix) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun savePendingOAuthPkce(
        providerType: CloudProviderType,
        state: String,
        codeVerifier: String,
        redirectUri: String
    ) {
        val payload = JSONObject().apply {
            put("providerType", providerType.key)
            put("state", state)
            put("codeVerifier", codeVerifier)
            put("redirectUri", redirectUri)
            put("createdAtMs", System.currentTimeMillis())
        }
        prefs.edit().putString("pkce_pending", encryptString(payload.toString())).apply()
    }

    fun consumePendingOAuthPkce(): JSONObject? {
        val encrypted = prefs.getString("pkce_pending", null) ?: return null
        prefs.edit().remove("pkce_pending").apply()
        val json = decryptString(encrypted) ?: return null
        return try {
            JSONObject(json)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveResumableUploadState(providerType: CloudProviderType, snapshotId: String, stateJson: JSONObject) {
        prefs.edit()
            .putString("resume_${providerType.key}_$snapshotId", encryptString(stateJson.toString()))
            .apply()
    }

    fun loadResumableUploadState(providerType: CloudProviderType, snapshotId: String): JSONObject? {
        val encrypted = prefs.getString("resume_${providerType.key}_$snapshotId", null) ?: return null
        val json = decryptString(encrypted) ?: return null
        return try {
            JSONObject(json)
        } catch (_: Throwable) {
            null
        }
    }

    fun clearResumableUploadState(providerType: CloudProviderType, snapshotId: String) {
        prefs.edit().remove("resume_${providerType.key}_$snapshotId").apply()
    }
}
