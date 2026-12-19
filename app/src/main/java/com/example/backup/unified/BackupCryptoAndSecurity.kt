package com.example.backup.unified

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Security utilities for CTECS local backup:
 * - SHA-256 content hashing for integrity verification & incremental deduplication
 * - Canonical path confinement to prevent Zip Slip / directory traversal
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
}

/**
 * Optional user-controlled local backup file encryption using AES-256-GCM + PBKDF2WithHmacSHA256.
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
 * Safely clears any legacy on-device cloud backup OAuth/WebDAV tokens left over from earlier versions
 * without touching user data, local backup archives, or any previously uploaded remote files.
 */
object LegacyCloudCredentialCleaner {
    private const val LEGACY_CLOUD_TOKEN_PREFS = "ctecs_cloud_secure_tokens_v1"
    private const val LEGACY_KEYSTORE_ALIAS = "ctecs_cloud_backup_master_key_v1"
    private const val LEGACY_CLOUD_LAST_SYNC_PREFIX = "cloud_last_sync_"

    fun purgeLegacyCloudCredentials(context: Context) {
        val appCtx = context.applicationContext
        runCatching {
            val legacyTokenPrefs = appCtx.getSharedPreferences(LEGACY_CLOUD_TOKEN_PREFS, Context.MODE_PRIVATE)
            if (legacyTokenPrefs.all.isNotEmpty()) {
                legacyTokenPrefs.edit().clear().apply()
            }
        }
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(LEGACY_KEYSTORE_ALIAS)) {
                ks.deleteEntry(LEGACY_KEYSTORE_ALIAS)
            }
        }
        runCatching {
            val backupPrefs = appCtx.getSharedPreferences("ctecs_unified_backup_config_v1", Context.MODE_PRIVATE)
            val staleKeys = backupPrefs.all.keys.filter { it.startsWith(LEGACY_CLOUD_LAST_SYNC_PREFIX) }
            if (staleKeys.isNotEmpty()) {
                val editor = backupPrefs.edit()
                staleKeys.forEach { editor.remove(it) }
                editor.apply()
            }
        }
    }
}
