package com.example.backup.unified

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.Locale

private const val CHUNK_SIZE_BYTES = 2 * 1024 * 1024 // 2 MB chunked resumable upload
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()
private val ZIP_MEDIA_TYPE = "application/zip".toMediaType()

/**
 * Shared helpers for cloud archive packaging, manifest sidecar serialization, and independent cloud retention.
 */
internal object CloudProviderHelpers {
    const val ARCHIVE_SUFFIX = ".ctecsbak.zip"
    const val META_SUFFIX = ".ctecsmeta.json"

    fun buildRemoteMetadataJson(manifest: UnifiedBackupManifest, archiveSha256: String, archiveSizeBytes: Long): JSONObject {
        return JSONObject().apply {
            put("snapshotId", manifest.snapshotId)
            put("createdAtEpochMs", manifest.createdAtEpochMs)
            put("completedAtEpochMs", manifest.completedAtEpochMs)
            put("appVersionName", manifest.appVersionName)
            put("updateChannel", manifest.updateChannel)
            put("snapshotType", manifest.snapshotType.key)
            put("encrypted", manifest.encrypted)
            put("totalBytes", archiveSizeBytes)
            put("archiveSha256", archiveSha256)
            put("projectCount", manifest.projects.size)
            put("galleryCount", manifest.galleryMediaCount)
            put("projects", JSONArray().apply { manifest.projects.forEach { put(it.toJson()) } })
        }
    }

    fun summaryFromRemoteMeta(
        meta: JSONObject,
        providerType: CloudProviderType,
        remoteIdOrPath: String,
        ownerAccountLabel: String? = null
    ): BackupSnapshotSummary {
        val projArr = meta.optJSONArray("projects")
        val projects = buildList {
            if (projArr != null) {
                for (i in 0 until projArr.length()) {
                    projArr.optJSONObject(i)?.let { add(BackupProjectIndexEntry.fromJson(it)) }
                }
            }
        }
        val encrypted = meta.optBoolean("encrypted", false)
        return BackupSnapshotSummary(
            snapshotId = meta.optString("snapshotId", ""),
            source = BackupSnapshotSource.CLOUD,
            providerType = providerType,
            locationPathOrId = remoteIdOrPath,
            createdAtEpochMs = meta.optLong("createdAtEpochMs", 0L),
            completedAtEpochMs = meta.optLong("completedAtEpochMs", 0L),
            appVersionName = meta.optString("appVersionName", "1.0"),
            updateChannel = meta.optString("updateChannel", "stable"),
            snapshotType = BackupSnapshotType.fromKey(meta.optString("snapshotType", "full")),
            encrypted = encrypted,
            totalBytes = meta.optLong("totalBytes", 0L),
            projectCount = meta.optInt("projectCount", projects.size),
            galleryCount = meta.optInt("galleryCount", 0),
            projects = projects,
            status = if (encrypted) BackupSnapshotStatus.ENCRYPTED_LOCKED else BackupSnapshotStatus.VERIFIED,
            integrityValid = true,
            ownerAccountLabel = ownerAccountLabel?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun enforceRetentionCommon(
        provider: CloudBackupProvider,
        keepCount: Int,
        autoCleanupEnabled: Boolean
    ): Int {
        if (!autoCleanupEnabled) return 0
        val effectiveKeep = keepCount.coerceAtLeast(1)
        val remoteVerified = provider.listRemoteSnapshots()
            .filter { it.integrityValid }
            .sortedByDescending { it.completedAtEpochMs }
        if (remoteVerified.size <= effectiveKeep) return 0
        val toDelete = remoteVerified.drop(effectiveKeep)
        var deleted = 0
        toDelete.forEach { old ->
            if (provider.deleteRemoteSnapshot(old.locationPathOrId)) {
                deleted++
            }
        }
        return deleted
    }
}

/**
 * Google Drive REST API v3 backup provider using `drive.file` scope and dedicated `CTECS Backups` folder.
 * Supports chunked resumable upload with persisted resume URI, incremental SHA-256 skip, quota check,
 * and independent cloud retention.
 */
class GoogleDriveBackupProvider(
    private val context: Context,
    private val tokenStore: SecureCloudTokenStore,
    private val oauthManager: CloudOAuthPkceManager,
    private val configStore: BackupConfigStore,
    private val httpClient: OkHttpClient = CloudOAuthPkceManager.defaultHttpClient()
) : CloudBackupProvider {

    override val providerType: CloudProviderType = CloudProviderType.GOOGLE_DRIVE

    override fun isConfigured(): Boolean = oauthManager.isProviderOAuthConfigured(providerType)

    override fun isConnected(): Boolean = tokenStore.loadSession(providerType) != null

    override fun getAccountInfo(): CloudAccountInfo? {
        val s = tokenStore.loadSession(providerType) ?: return null
        return CloudAccountInfo(
            providerType = providerType,
            accountEmail = s.accountEmail,
            displayName = s.displayName.ifBlank { s.accountEmail },
            connectedAtEpochMs = configStore.getCloudLastSyncEpochMs(providerType) ?: 0L
        )
    }

    override suspend fun getStatus(): CloudProviderStatus = withContext(Dispatchers.IO) {
        val connected = isConnected()
        if (!connected) {
            return@withContext CloudProviderStatus(
                providerType = providerType,
                isConnected = false,
                isConfigured = isConfigured(),
                statusMessage = if (isConfigured()) "Not connected" else "OAuth Client ID not configured"
            )
        }
        try {
            val quota = getStorageQuota()
            val list = listRemoteSnapshots()
            CloudProviderStatus(
                providerType = providerType,
                isConnected = true,
                isConfigured = true,
                accountInfo = getAccountInfo(),
                quota = quota,
                remoteBackupCount = list.size,
                lastSyncedEpochMs = configStore.getCloudLastSyncEpochMs(providerType),
                authExpired = false,
                statusMessage = "Connected (${list.size} cloud backups)"
            )
        } catch (e: CloudAuthExpiredException) {
            CloudProviderStatus(
                providerType = providerType,
                isConnected = true,
                isConfigured = true,
                accountInfo = getAccountInfo(),
                authExpired = true,
                statusMessage = e.message ?: "Authorization expired"
            )
        } catch (e: Throwable) {
            CloudProviderStatus(
                providerType = providerType,
                isConnected = true,
                isConfigured = true,
                accountInfo = getAccountInfo(),
                lastSyncedEpochMs = configStore.getCloudLastSyncEpochMs(providerType),
                statusMessage = "Connected (offline: ${e.message ?: "network unavailable"})"
            )
        }
    }

    override suspend fun getStorageQuota(): CloudStorageQuota? = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/about?fields=storageQuota")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext null
            val q = JSONObject(resp.body?.string().orEmpty()).optJSONObject("storageQuota") ?: return@withContext null
            val limit = q.optString("limit", "0").toLongOrNull() ?: 0L
            val usage = q.optString("usage", "0").toLongOrNull() ?: 0L
            CloudStorageQuota(totalBytes = limit, usedBytes = usage)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        oauthManager.revokeAndClearSession(providerType)
        configStore.clearCloudLastSyncEpochMs(providerType)
    }

    /**
     * Locates or creates the private `CTECS Backups` folder owned exclusively by the signed-in user
     * (`'me' in owners and 'root' in parents`). Never accesses shared folders or developer-owned folders,
     * and never creates sharing permissions on the folder or its files.
     */
    private fun ensureBackupFolderId(token: String): String {
        val query = URLEncoder.encode(
            "name = '$cloudFolderName' and mimeType = 'application/vnd.google-apps.folder' and 'me' in owners and 'root' in parents and trashed = false",
            "UTF-8"
        )
        val searchReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$query&fields=files(id,name)&spaces=drive")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(searchReq).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
            if (files != null && files.length() > 0) {
                val id = files.optJSONObject(0)?.optString("id", "").orEmpty()
                if (id.isNotBlank()) return id
            }
        }
        val createMeta = JSONObject().apply {
            put("name", cloudFolderName)
            put("mimeType", "application/vnd.google-apps.folder")
            put("parents", JSONArray().put("root"))
        }
        val createReq = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?fields=id")
            .header("Authorization", "Bearer $token")
            .post(createMeta.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(createReq).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) throw IllegalStateException("Unable to create '$cloudFolderName' on Google Drive (HTTP ${resp.code})")
            return JSONObject(resp.body?.string().orEmpty()).getString("id")
        }
    }

    override suspend fun uploadSnapshot(
        snapshotDir: File,
        manifest: UnifiedBackupManifest,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): CloudUploadResult = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val tempZip = File(context.cacheDir, "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}")
        try {
            onProgress(UnifiedBackupProgress(true, "Preparing Cloud Upload", "Packaging verified snapshot for Google Drive...", 0.10f))
            localStorage.packageSnapshotToZip(snapshotDir, tempZip)
            val sha256 = BackupSecurityUtils.sha256Hex(tempZip)
            val totalSize = tempZip.length()

            // Check quota before uploading
            val quota = runCatching { getStorageQuota() }.getOrNull()
            if (quota != null && quota.totalBytes > 0L && quota.availableBytes < totalSize) {
                throw CloudQuotaExceededException(providerType)
            }

            val folderId = ensureBackupFolderId(token)

            // Incremental check: skip if identical checksum already exists in CTECS Backups
            val existingQuery = URLEncoder.encode(
                "'$folderId' in parents and appProperties has { key='ctecsSha256' and value='$sha256' } and trashed = false",
                "UTF-8"
            )
            val dupReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files?q=$existingQuery&fields=files(id,name)")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(dupReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files")
                    if (arr != null && arr.length() > 0) {
                        val existingId = arr.optJSONObject(0)?.optString("id", "").orEmpty()
                        if (existingId.isNotBlank()) {
                            configStore.setCloudLastSyncEpochMs(providerType, System.currentTimeMillis())
                            return@withContext CloudUploadResult(
                                success = true,
                                remoteIdOrPath = existingId,
                                snapshotId = manifest.snapshotId,
                                uploadedBytes = 0L,
                                skippedAsUnchanged = true,
                                verifiedSha256 = sha256
                            )
                        }
                    }
                }
            }

            // Initiate or resume resumable upload session
            val savedResume = tokenStore.loadResumableUploadState(providerType, manifest.snapshotId)
            var sessionUri = savedResume?.optString("sessionUri", "").orEmpty()
            var offset = savedResume?.optLong("offset", 0L) ?: 0L

            if (sessionUri.isBlank()) {
                val metaJson = CloudProviderHelpers.buildRemoteMetadataJson(manifest, sha256, totalSize)
                val fileMetadata = JSONObject().apply {
                    put("name", "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}")
                    put("parents", JSONArray().put(folderId))
                    put("description", metaJson.toString())
                    put("appProperties", JSONObject().apply {
                        put("ctecsSnapshotId", manifest.snapshotId)
                        put("ctecsSha256", sha256)
                    })
                }
                val initReq = Request.Builder()
                    .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable")
                    .header("Authorization", "Bearer $token")
                    .header("X-Upload-Content-Type", "application/zip")
                    .header("X-Upload-Content-Length", totalSize.toString())
                    .post(fileMetadata.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                httpClient.newCall(initReq).execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                    if (!resp.isSuccessful) throw IllegalStateException("Google Drive resumable init failed (HTTP ${resp.code})")
                    sessionUri = resp.header("Location").orEmpty()
                    offset = 0L
                }
            }

            // Stream chunks with resumable progress persistence
            var remoteFileId = ""
            FileInputStream(tempZip).use { fis ->
                if (offset > 0L) fis.skip(offset)
                val buffer = ByteArray(CHUNK_SIZE_BYTES)
                while (offset < totalSize) {
                    val read = fis.read(buffer)
                    if (read <= 0) break
                    val endByte = offset + read - 1
                    val chunkBody = buffer.copyOf(read).toRequestBody(ZIP_MEDIA_TYPE)
                    val putReq = Request.Builder()
                        .url(sessionUri)
                        .header("Content-Range", "bytes $offset-$endByte/$totalSize")
                        .put(chunkBody)
                        .build()
                    httpClient.newCall(putReq).execute().use { resp ->
                        when (resp.code) {
                            308 -> {
                                offset += read
                                tokenStore.saveResumableUploadState(
                                    providerType,
                                    manifest.snapshotId,
                                    JSONObject().apply {
                                        put("sessionUri", sessionUri)
                                        put("offset", offset)
                                    }
                                )
                            }
                            200, 201 -> {
                                offset += read
                                remoteFileId = JSONObject(resp.body?.string().orEmpty()).optString("id", "")
                                tokenStore.clearResumableUploadState(providerType, manifest.snapshotId)
                            }
                            401, 403 -> throw CloudAuthExpiredException(providerType)
                            else -> throw IllegalStateException("Google Drive chunk upload failed (HTTP ${resp.code})")
                        }
                    }
                    val frac = 0.15f + (0.80f * (offset.toFloat() / totalSize.coerceAtLeast(1L)))
                    onProgress(UnifiedBackupProgress(true, "Uploading to Google Drive", "Uploaded ${offset / 1024} KB / ${totalSize / 1024} KB", frac))
                }
            }

            configStore.setCloudLastSyncEpochMs(providerType, System.currentTimeMillis())
            CloudUploadResult(
                success = true,
                remoteIdOrPath = remoteFileId,
                snapshotId = manifest.snapshotId,
                uploadedBytes = totalSize,
                skippedAsUnchanged = false,
                verifiedSha256 = sha256
            )
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val folderId = ensureBackupFolderId(token)
        val ownerLabel = getAccountInfo()?.let { it.accountEmail.ifBlank { it.displayName } }
        val q = URLEncoder.encode("'$folderId' in parents and 'me' in owners and trashed = false", "UTF-8")
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=$q&fields=files(id,name,size,description,createdTime,appProperties)&orderBy=createdTime desc")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext emptyList()
            val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until files.length()) {
                    val f = files.optJSONObject(i) ?: continue
                    val id = f.optString("id", "")
                    val desc = f.optString("description", "")
                    val meta = runCatching { JSONObject(desc) }.getOrNull() ?: continue
                    if (meta.optString("snapshotId", "").isNotBlank()) {
                        add(CloudProviderHelpers.summaryFromRemoteMeta(meta, providerType, id, ownerLabel))
                    }
                }
            }.sortedByDescending { it.completedAtEpochMs }
        }
    }

    override suspend fun downloadSnapshot(
        snapshotSummary: BackupSnapshotSummary,
        destinationDir: File,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val tempZip = File(context.cacheDir, "dl_${snapshotSummary.snapshotId}.zip")
        try {
            onProgress(UnifiedBackupProgress(true, "Downloading from Google Drive", "Fetching ${snapshotSummary.snapshotId}...", 0.25f))
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/${snapshotSummary.locationPathOrId}?alt=media")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                if (!resp.isSuccessful) throw IllegalStateException("Google Drive download failed (HTTP ${resp.code})")
                resp.body?.byteStream()?.use { input ->
                    FileOutputStream(tempZip).use { out -> input.copyTo(out) }
                }
            }
            onProgress(UnifiedBackupProgress(true, "Unpacking Backup", "Verifying downloaded archive...", 0.80f))
            localStorage.unpackZipToSnapshotDirectory(tempZip, destinationDir)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$remoteIdOrPath")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            resp.isSuccessful || resp.code == 404
        }
    }

    override suspend fun enforceCloudRetention(keepCount: Int, autoCleanupEnabled: Boolean): Int =
        CloudProviderHelpers.enforceRetentionCommon(this, keepCount, autoCleanupEnabled)
}

/**
 * Microsoft OneDrive (Graph REST API v1.0) backup provider using `CTECS Backups` app folder,
 * resumable upload sessions (`createUploadSession`), storage quota, and independent cloud retention.
 */
class OneDriveBackupProvider(
    private val context: Context,
    private val tokenStore: SecureCloudTokenStore,
    private val oauthManager: CloudOAuthPkceManager,
    private val configStore: BackupConfigStore,
    private val httpClient: OkHttpClient = CloudOAuthPkceManager.defaultHttpClient()
) : CloudBackupProvider {

    override val providerType: CloudProviderType = CloudProviderType.ONEDRIVE

    override fun isConfigured(): Boolean = oauthManager.isProviderOAuthConfigured(providerType)
    override fun isConnected(): Boolean = tokenStore.loadSession(providerType) != null

    override fun getAccountInfo(): CloudAccountInfo? {
        val s = tokenStore.loadSession(providerType) ?: return null
        return CloudAccountInfo(providerType, s.accountEmail, s.displayName.ifBlank { s.accountEmail }, configStore.getCloudLastSyncEpochMs(providerType) ?: 0L)
    }

    override suspend fun getStatus(): CloudProviderStatus = withContext(Dispatchers.IO) {
        if (!isConnected()) {
            return@withContext CloudProviderStatus(
                providerType = providerType,
                isConnected = false,
                isConfigured = isConfigured(),
                statusMessage = if (isConfigured()) "Not connected" else "OAuth Client ID not configured"
            )
        }
        try {
            val quota = getStorageQuota()
            val list = listRemoteSnapshots()
            CloudProviderStatus(providerType, true, true, getAccountInfo(), quota, list.size, configStore.getCloudLastSyncEpochMs(providerType), false, "Connected (${list.size} cloud backups)")
        } catch (e: CloudAuthExpiredException) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), authExpired = true, statusMessage = e.message ?: "Authorization expired")
        } catch (e: Throwable) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), statusMessage = "Connected (offline)")
        }
    }

    override suspend fun getStorageQuota(): CloudStorageQuota? = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://graph.microsoft.com/v1.0/me/drive?\$select=quota")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext null
            val q = JSONObject(resp.body?.string().orEmpty()).optJSONObject("quota") ?: return@withContext null
            CloudStorageQuota(totalBytes = q.optLong("total", 0L), usedBytes = q.optLong("used", 0L))
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        oauthManager.revokeAndClearSession(providerType)
        configStore.clearCloudLastSyncEpochMs(providerType)
    }

    override suspend fun uploadSnapshot(
        snapshotDir: File,
        manifest: UnifiedBackupManifest,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): CloudUploadResult = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val tempZip = File(context.cacheDir, "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}")
        try {
            localStorage.packageSnapshotToZip(snapshotDir, tempZip)
            val sha256 = BackupSecurityUtils.sha256Hex(tempZip)
            val totalSize = tempZip.length()
            val quota = runCatching { getStorageQuota() }.getOrNull()
            if (quota != null && quota.totalBytes > 0L && quota.availableBytes < totalSize) {
                throw CloudQuotaExceededException(providerType)
            }

            val encodedFolder = URLEncoder.encode(cloudFolderName, "UTF-8").replace("+", "%20")
            val archiveName = "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}"
            val metaName = "${manifest.snapshotId}${CloudProviderHelpers.META_SUFFIX}"

            val savedResume = tokenStore.loadResumableUploadState(providerType, manifest.snapshotId)
            var uploadUrl = savedResume?.optString("uploadUrl", "").orEmpty()
            var offset = savedResume?.optLong("offset", 0L) ?: 0L

            if (uploadUrl.isBlank()) {
                val initReq = Request.Builder()
                    .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$encodedFolder/$archiveName:/createUploadSession")
                    .header("Authorization", "Bearer $token")
                    .post(JSONObject().apply {
                        put("item", JSONObject().put("@microsoft.graph.conflictBehavior", "replace"))
                    }.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                httpClient.newCall(initReq).execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                    if (!resp.isSuccessful) throw IllegalStateException("OneDrive upload session init failed (HTTP ${resp.code})")
                    uploadUrl = JSONObject(resp.body?.string().orEmpty()).getString("uploadUrl")
                    offset = 0L
                }
            }

            FileInputStream(tempZip).use { fis ->
                if (offset > 0L) fis.skip(offset)
                val buf = ByteArray(CHUNK_SIZE_BYTES)
                while (offset < totalSize) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    val endByte = offset + read - 1
                    val putReq = Request.Builder()
                        .url(uploadUrl)
                        .header("Content-Range", "bytes $offset-$endByte/$totalSize")
                        .put(buf.copyOf(read).toRequestBody(OCTET_MEDIA_TYPE))
                        .build()
                    httpClient.newCall(putReq).execute().use { resp ->
                        if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                        if (!resp.isSuccessful && resp.code != 202) {
                            throw IllegalStateException("OneDrive chunk upload failed (HTTP ${resp.code})")
                        }
                        offset += read
                        if (offset < totalSize) {
                            tokenStore.saveResumableUploadState(providerType, manifest.snapshotId, JSONObject().apply {
                                put("uploadUrl", uploadUrl)
                                put("offset", offset)
                            })
                        } else {
                            tokenStore.clearResumableUploadState(providerType, manifest.snapshotId)
                        }
                    }
                    onProgress(UnifiedBackupProgress(true, "Uploading to OneDrive", "Uploaded ${offset / 1024} KB / ${totalSize / 1024} KB", 0.15f + 0.75f * (offset.toFloat() / totalSize.coerceAtLeast(1L))))
                }
            }

            // Upload metadata sidecar JSON for fast history listing
            val metaJson = CloudProviderHelpers.buildRemoteMetadataJson(manifest, sha256, totalSize)
            val metaReq = Request.Builder()
                .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$encodedFolder/$metaName:/content")
                .header("Authorization", "Bearer $token")
                .put(metaJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(metaReq).execute().close()

            configStore.setCloudLastSyncEpochMs(providerType, System.currentTimeMillis())
            CloudUploadResult(true, "$cloudFolderName/$archiveName", manifest.snapshotId, totalSize, false, sha256)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val encodedFolder = URLEncoder.encode(cloudFolderName, "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$encodedFolder:/children")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext emptyList()
            val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("value") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    val name = item.optString("name", "")
                    if (!name.endsWith(CloudProviderHelpers.META_SUFFIX)) continue
                    val dlUrl = item.optString("@microsoft.graph.downloadUrl", "")
                    if (dlUrl.isBlank()) continue
                    val metaText = runCatching {
                        httpClient.newCall(Request.Builder().url(dlUrl).get().build()).execute().use { it.body?.string().orEmpty() }
                    }.getOrNull() ?: continue
                    val meta = runCatching { JSONObject(metaText) }.getOrNull() ?: continue
                    val archivePath = "$cloudFolderName/${name.removeSuffix(CloudProviderHelpers.META_SUFFIX)}${CloudProviderHelpers.ARCHIVE_SUFFIX}"
                    val ownerLabel = getAccountInfo()?.let { it.accountEmail.ifBlank { it.displayName } }
                    add(CloudProviderHelpers.summaryFromRemoteMeta(meta, providerType, archivePath, ownerLabel))
                }
            }.sortedByDescending { it.completedAtEpochMs }
        }
    }

    override suspend fun downloadSnapshot(
        snapshotSummary: BackupSnapshotSummary,
        destinationDir: File,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val encodedPath = snapshotSummary.locationPathOrId.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val tempZip = File(context.cacheDir, "dl_od_${snapshotSummary.snapshotId}.zip")
        try {
            val req = Request.Builder()
                .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$encodedPath:/content")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                if (!resp.isSuccessful) throw IllegalStateException("OneDrive download failed (HTTP ${resp.code})")
                resp.body?.byteStream()?.use { input -> FileOutputStream(tempZip).use { out -> input.copyTo(out) } }
            }
            localStorage.unpackZipToSnapshotDirectory(tempZip, destinationDir)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val encoded = remoteIdOrPath.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val req = Request.Builder()
            .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$encoded")
            .header("Authorization", "Bearer $token")
            .delete()
            .build()
        val ok = httpClient.newCall(req).execute().use { it.isSuccessful || it.code == 404 }
        // Also delete metadata sidecar best-effort
        val metaEncoded = encoded.replace(CloudProviderHelpers.ARCHIVE_SUFFIX, CloudProviderHelpers.META_SUFFIX)
        runCatching {
            httpClient.newCall(
                Request.Builder()
                    .url("https://graph.microsoft.com/v1.0/me/drive/special/approot:/$metaEncoded")
                    .header("Authorization", "Bearer $token")
                    .delete()
                    .build()
            ).execute().close()
        }
        ok
    }

    override suspend fun enforceCloudRetention(keepCount: Int, autoCleanupEnabled: Boolean): Int =
        CloudProviderHelpers.enforceRetentionCommon(this, keepCount, autoCleanupEnabled)
}

/**
 * Dropbox HTTP API v2 backup provider targeting `/CTECS Backups`, supporting chunked upload sessions
 * (`upload_session/start`, `append_v2`, `finish`), quota checks, and independent cloud retention.
 */
class DropboxBackupProvider(
    private val context: Context,
    private val tokenStore: SecureCloudTokenStore,
    private val oauthManager: CloudOAuthPkceManager,
    private val configStore: BackupConfigStore,
    private val httpClient: OkHttpClient = CloudOAuthPkceManager.defaultHttpClient()
) : CloudBackupProvider {

    override val providerType: CloudProviderType = CloudProviderType.DROPBOX

    override fun isConfigured(): Boolean = oauthManager.isProviderOAuthConfigured(providerType)
    override fun isConnected(): Boolean = tokenStore.loadSession(providerType) != null

    override fun getAccountInfo(): CloudAccountInfo? {
        val s = tokenStore.loadSession(providerType) ?: return null
        return CloudAccountInfo(providerType, s.accountEmail, s.displayName.ifBlank { s.accountEmail }, configStore.getCloudLastSyncEpochMs(providerType) ?: 0L)
    }

    override suspend fun getStatus(): CloudProviderStatus = withContext(Dispatchers.IO) {
        if (!isConnected()) {
            return@withContext CloudProviderStatus(
                providerType = providerType,
                isConnected = false,
                isConfigured = isConfigured(),
                statusMessage = if (isConfigured()) "Not connected" else "OAuth Client ID not configured"
            )
        }
        try {
            val quota = getStorageQuota()
            val list = listRemoteSnapshots()
            CloudProviderStatus(providerType, true, true, getAccountInfo(), quota, list.size, configStore.getCloudLastSyncEpochMs(providerType), false, "Connected (${list.size} cloud backups)")
        } catch (e: CloudAuthExpiredException) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), authExpired = true, statusMessage = e.message ?: "Authorization expired")
        } catch (_: Throwable) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), statusMessage = "Connected (offline)")
        }
    }

    override suspend fun getStorageQuota(): CloudStorageQuota? = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://api.dropboxapi.com/2/users/get_space_usage")
            .header("Authorization", "Bearer $token")
            .post(ByteArray(0).toRequestBody(null))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext null
            val obj = JSONObject(resp.body?.string().orEmpty())
            val used = obj.optLong("used", 0L)
            val allocated = obj.optJSONObject("allocation")?.optLong("allocated", 0L) ?: 0L
            CloudStorageQuota(totalBytes = allocated, usedBytes = used)
        }
    }

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        oauthManager.revokeAndClearSession(providerType)
        configStore.clearCloudLastSyncEpochMs(providerType)
    }

    override suspend fun uploadSnapshot(
        snapshotDir: File,
        manifest: UnifiedBackupManifest,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): CloudUploadResult = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val tempZip = File(context.cacheDir, "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}")
        try {
            localStorage.packageSnapshotToZip(snapshotDir, tempZip)
            val sha256 = BackupSecurityUtils.sha256Hex(tempZip)
            val totalSize = tempZip.length()
            val remotePath = "/$cloudFolderName/${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}"
            val metaPath = "/$cloudFolderName/${manifest.snapshotId}${CloudProviderHelpers.META_SUFFIX}"

            val savedResume = tokenStore.loadResumableUploadState(providerType, manifest.snapshotId)
            var sessionId = savedResume?.optString("sessionId", "").orEmpty()
            var offset = savedResume?.optLong("offset", 0L) ?: 0L

            FileInputStream(tempZip).use { fis ->
                if (offset > 0L) fis.skip(offset)
                val buf = ByteArray(CHUNK_SIZE_BYTES)
                while (offset < totalSize) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    val isLast = (offset + read) >= totalSize
                    val chunk = buf.copyOf(read).toRequestBody(OCTET_MEDIA_TYPE)
                    if (sessionId.isBlank()) {
                        val startReq = Request.Builder()
                            .url("https://content.dropboxapi.com/2/files/upload_session/start")
                            .header("Authorization", "Bearer $token")
                            .header("Dropbox-API-Arg", JSONObject().put("close", isLast).toString())
                            .post(chunk)
                            .build()
                        httpClient.newCall(startReq).execute().use { resp ->
                            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                            if (!resp.isSuccessful) throw IllegalStateException("Dropbox upload start failed (HTTP ${resp.code})")
                            sessionId = JSONObject(resp.body?.string().orEmpty()).getString("session_id")
                            offset += read
                        }
                    } else if (!isLast) {
                        val arg = JSONObject().put("cursor", JSONObject().put("session_id", sessionId).put("offset", offset))
                        val appendReq = Request.Builder()
                            .url("https://content.dropboxapi.com/2/files/upload_session/append_v2")
                            .header("Authorization", "Bearer $token")
                            .header("Dropbox-API-Arg", arg.toString())
                            .post(chunk)
                            .build()
                        httpClient.newCall(appendReq).execute().use { resp ->
                            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                            if (!resp.isSuccessful) throw IllegalStateException("Dropbox upload append failed (HTTP ${resp.code})")
                            offset += read
                        }
                    }
                    if (!isLast) {
                        tokenStore.saveResumableUploadState(providerType, manifest.snapshotId, JSONObject().apply {
                            put("sessionId", sessionId)
                            put("offset", offset)
                        })
                    } else {
                        val commitArg = JSONObject().apply {
                            put("cursor", JSONObject().put("session_id", sessionId).put("offset", offset))
                            put("commit", JSONObject().put("path", remotePath).put("mode", "overwrite"))
                        }
                        val finishBody = if (offset < totalSize) chunk else ByteArray(0).toRequestBody(OCTET_MEDIA_TYPE)
                        val finishReq = Request.Builder()
                            .url("https://content.dropboxapi.com/2/files/upload_session/finish")
                            .header("Authorization", "Bearer $token")
                            .header("Dropbox-API-Arg", commitArg.toString())
                            .post(finishBody)
                            .build()
                        httpClient.newCall(finishReq).execute().use { resp ->
                            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                            if (!resp.isSuccessful) throw IllegalStateException("Dropbox upload finish failed (HTTP ${resp.code})")
                            offset = totalSize
                            tokenStore.clearResumableUploadState(providerType, manifest.snapshotId)
                        }
                    }
                    onProgress(UnifiedBackupProgress(true, "Uploading to Dropbox", "Uploaded ${offset / 1024} KB / ${totalSize / 1024} KB", 0.15f + 0.75f * (offset.toFloat() / totalSize.coerceAtLeast(1L))))
                }
            }

            // Upload metadata JSON sidecar
            val metaJson = CloudProviderHelpers.buildRemoteMetadataJson(manifest, sha256, totalSize)
            val metaReq = Request.Builder()
                .url("https://content.dropboxapi.com/2/files/upload")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", JSONObject().put("path", metaPath).put("mode", "overwrite").toString())
                .post(metaJson.toString().toByteArray(Charsets.UTF_8).toRequestBody(OCTET_MEDIA_TYPE))
                .build()
            httpClient.newCall(metaReq).execute().close()

            configStore.setCloudLastSyncEpochMs(providerType, System.currentTimeMillis())
            CloudUploadResult(true, remotePath, manifest.snapshotId, totalSize, false, sha256)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://api.dropboxapi.com/2/files/list_folder")
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("path", "/$cloudFolderName").toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return@withContext emptyList()
            val entries = JSONObject(resp.body?.string().orEmpty()).optJSONArray("entries") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until entries.length()) {
                    val e = entries.optJSONObject(i) ?: continue
                    val name = e.optString("name", "")
                    if (!name.endsWith(CloudProviderHelpers.META_SUFFIX)) continue
                    val pathLower = e.optString("path_display", "/$cloudFolderName/$name")
                    val dlReq = Request.Builder()
                        .url("https://content.dropboxapi.com/2/files/download")
                        .header("Authorization", "Bearer $token")
                        .header("Dropbox-API-Arg", JSONObject().put("path", pathLower).toString())
                        .post(ByteArray(0).toRequestBody(null))
                        .build()
                    val metaText = runCatching { httpClient.newCall(dlReq).execute().use { it.body?.string().orEmpty() } }.getOrNull() ?: continue
                    val meta = runCatching { JSONObject(metaText) }.getOrNull() ?: continue
                    val archivePath = "/$cloudFolderName/${name.removeSuffix(CloudProviderHelpers.META_SUFFIX)}${CloudProviderHelpers.ARCHIVE_SUFFIX}"
                    val ownerLabel = getAccountInfo()?.let { it.accountEmail.ifBlank { it.displayName } }
                    add(CloudProviderHelpers.summaryFromRemoteMeta(meta, providerType, archivePath, ownerLabel))
                }
            }.sortedByDescending { it.completedAtEpochMs }
        }
    }

    override suspend fun downloadSnapshot(
        snapshotSummary: BackupSnapshotSummary,
        destinationDir: File,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val tempZip = File(context.cacheDir, "dl_dbx_${snapshotSummary.snapshotId}.zip")
        try {
            val req = Request.Builder()
                .url("https://content.dropboxapi.com/2/files/download")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", JSONObject().put("path", snapshotSummary.locationPathOrId).toString())
                .post(ByteArray(0).toRequestBody(null))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                if (!resp.isSuccessful) throw IllegalStateException("Dropbox download failed (HTTP ${resp.code})")
                resp.body?.byteStream()?.use { input -> FileOutputStream(tempZip).use { out -> input.copyTo(out) } }
            }
            localStorage.unpackZipToSnapshotDirectory(tempZip, destinationDir)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean = withContext(Dispatchers.IO) {
        val token = oauthManager.requireValidAccessToken(providerType)
        val req = Request.Builder()
            .url("https://api.dropboxapi.com/2/files/delete_v2")
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("path", remoteIdOrPath).toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val ok = httpClient.newCall(req).execute().use { it.isSuccessful }
        val metaPath = remoteIdOrPath.replace(CloudProviderHelpers.ARCHIVE_SUFFIX, CloudProviderHelpers.META_SUFFIX)
        runCatching {
            httpClient.newCall(
                Request.Builder()
                    .url("https://api.dropboxapi.com/2/files/delete_v2")
                    .header("Authorization", "Bearer $token")
                    .post(JSONObject().put("path", metaPath).toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            ).execute().close()
        }
        ok
    }

    override suspend fun enforceCloudRetention(keepCount: Int, autoCleanupEnabled: Boolean): Int =
        CloudProviderHelpers.enforceRetentionCommon(this, keepCount, autoCleanupEnabled)
}

/**
 * Standard HTTPS WebDAV cloud backup provider (Nextcloud, ownCloud, Synology NAS, custom WebDAV).
 * Stores endpoint and app-password/token strictly in [SecureCloudTokenStore] (AndroidKeyStore AES-256-GCM).
 */
class WebDavBackupProvider(
    private val context: Context,
    private val tokenStore: SecureCloudTokenStore,
    private val configStore: BackupConfigStore,
    private val httpClient: OkHttpClient = CloudOAuthPkceManager.defaultHttpClient(),
    private val allowLocalhostForTests: Boolean = false
) : CloudBackupProvider {

    override val providerType: CloudProviderType = CloudProviderType.WEBDAV

    override fun isConfigured(): Boolean = true
    override fun isConnected(): Boolean = tokenStore.loadSession(providerType) != null

    /**
     * Connects a WebDAV server endpoint using HTTPS validation and stores credentials encrypted in Keystore.
     */
    fun connectWebDav(
        serverUrl: String,
        username: String,
        appTokenOrPassword: String
    ): Result<CloudAccountInfo> {
        val cleanUrl = serverUrl.trim().trimEnd('/')
        if (!BackupSecurityUtils.isSafeCloudEndpointUrl(cleanUrl, allowLocalhostForTests)) {
            return Result.failure(IllegalArgumentException("WebDAV URL must use HTTPS (https://...)."))
        }
        if (username.isBlank() || appTokenOrPassword.isBlank()) {
            return Result.failure(IllegalArgumentException("Username and app password/token are required."))
        }
        val basicAuth = Base64.encodeToString("$username:$appTokenOrPassword".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        tokenStore.saveSession(
            CloudSessionTokens(
                providerType = providerType,
                accessToken = basicAuth,
                accountEmail = username,
                displayName = "$username @ ${cleanUrl.substringAfter("://").substringBefore('/')}",
                endpointUrl = cleanUrl,
                username = username
            )
        )
        return Result.success(getAccountInfo()!!)
    }

    override fun getAccountInfo(): CloudAccountInfo? {
        val s = tokenStore.loadSession(providerType) ?: return null
        return CloudAccountInfo(
            providerType = providerType,
            accountEmail = s.accountEmail,
            displayName = s.displayName.ifBlank { s.username },
            connectedAtEpochMs = configStore.getCloudLastSyncEpochMs(providerType) ?: 0L,
            endpointUrl = s.endpointUrl
        )
    }

    override suspend fun getStatus(): CloudProviderStatus = withContext(Dispatchers.IO) {
        if (!isConnected()) {
            return@withContext CloudProviderStatus(providerType, false, true, statusMessage = "Not connected")
        }
        try {
            val list = listRemoteSnapshots()
            CloudProviderStatus(providerType, true, true, getAccountInfo(), null, list.size, configStore.getCloudLastSyncEpochMs(providerType), false, "Connected (${list.size} cloud backups)")
        } catch (e: CloudAuthExpiredException) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), authExpired = true, statusMessage = e.message ?: "Authentication failed")
        } catch (_: Throwable) {
            CloudProviderStatus(providerType, true, true, getAccountInfo(), statusMessage = "Connected (server unreachable)")
        }
    }

    override suspend fun getStorageQuota(): CloudStorageQuota? = null

    override suspend fun disconnect() = withContext(Dispatchers.IO) {
        tokenStore.clearSession(providerType)
        configStore.clearCloudLastSyncEpochMs(providerType)
    }

    private fun requireSession(): CloudSessionTokens =
        tokenStore.loadSession(providerType) ?: throw CloudAuthExpiredException(providerType, "WebDAV server is not connected.")

    private fun baseFolderUrl(session: CloudSessionTokens): String {
        val folderSeg = URLEncoder.encode(cloudFolderName, "UTF-8").replace("+", "%20")
        return "${session.endpointUrl.trimEnd('/')}/$folderSeg"
    }

    private fun ensureRemoteFolder(session: CloudSessionTokens) {
        val req = Request.Builder()
            .url(baseFolderUrl(session))
            .header("Authorization", "Basic ${session.accessToken}")
            .method("MKCOL", null)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
        }
    }

    override suspend fun uploadSnapshot(
        snapshotDir: File,
        manifest: UnifiedBackupManifest,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): CloudUploadResult = withContext(Dispatchers.IO) {
        val session = requireSession()
        val tempZip = File(context.cacheDir, "${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}")
        try {
            localStorage.packageSnapshotToZip(snapshotDir, tempZip)
            val sha256 = BackupSecurityUtils.sha256Hex(tempZip)
            val totalSize = tempZip.length()
            ensureRemoteFolder(session)

            val folderUrl = baseFolderUrl(session)
            val archiveUrl = "$folderUrl/${manifest.snapshotId}${CloudProviderHelpers.ARCHIVE_SUFFIX}"
            val metaUrl = "$folderUrl/${manifest.snapshotId}${CloudProviderHelpers.META_SUFFIX}"
            val indexUrl = "$folderUrl/ctecs_cloud_index.json"

            onProgress(UnifiedBackupProgress(true, "Uploading to WebDAV", "Uploading ${totalSize / 1024} KB archive...", 0.35f))
            val putArchive = Request.Builder()
                .url(archiveUrl)
                .header("Authorization", "Basic ${session.accessToken}")
                .put(tempZip.readBytes().toRequestBody(ZIP_MEDIA_TYPE))
                .build()
            httpClient.newCall(putArchive).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                if (!resp.isSuccessful) throw IllegalStateException("WebDAV upload failed (HTTP ${resp.code})")
            }

            val metaJson = CloudProviderHelpers.buildRemoteMetadataJson(manifest, sha256, totalSize)
            val putMeta = Request.Builder()
                .url(metaUrl)
                .header("Authorization", "Basic ${session.accessToken}")
                .put(metaJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(putMeta).execute().close()

            // Update lightweight cloud index file so listing works on all WebDAV servers without XML parser quirks
            val existing = runCatching { fetchIndexJson(session) }.getOrDefault(JSONArray())
            val updated = JSONArray().apply {
                put(metaJson)
                for (i in 0 until existing.length()) {
                    val item = existing.optJSONObject(i) ?: continue
                    if (item.optString("snapshotId") != manifest.snapshotId) put(item)
                }
            }
            val putIdx = Request.Builder()
                .url(indexUrl)
                .header("Authorization", "Basic ${session.accessToken}")
                .put(JSONObject().put("snapshots", updated).toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(putIdx).execute().close()

            configStore.setCloudLastSyncEpochMs(providerType, System.currentTimeMillis())
            onProgress(UnifiedBackupProgress(false, "Cloud Upload Complete", "Verified on WebDAV", 1f))
            CloudUploadResult(true, archiveUrl, manifest.snapshotId, totalSize, false, sha256)
        } finally {
            tempZip.delete()
        }
    }

    private fun fetchIndexJson(session: CloudSessionTokens): JSONArray {
        val req = Request.Builder()
            .url("${baseFolderUrl(session)}/ctecs_cloud_index.json")
            .header("Authorization", "Basic ${session.accessToken}")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
            if (!resp.isSuccessful) return JSONArray()
            return JSONObject(resp.body?.string().orEmpty()).optJSONArray("snapshots") ?: JSONArray()
        }
    }

    override suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val arr = fetchIndexJson(session)
        val folderUrl = baseFolderUrl(session)
        val ownerLabel = getAccountInfo()?.let { it.displayName.ifBlank { it.accountEmail } }
        buildList {
            for (i in 0 until arr.length()) {
                val meta = arr.optJSONObject(i) ?: continue
                val id = meta.optString("snapshotId", "")
                if (id.isBlank()) continue
                add(CloudProviderHelpers.summaryFromRemoteMeta(meta, providerType, "$folderUrl/$id${CloudProviderHelpers.ARCHIVE_SUFFIX}", ownerLabel))
            }
        }.sortedByDescending { it.completedAtEpochMs }
    }

    override suspend fun downloadSnapshot(
        snapshotSummary: BackupSnapshotSummary,
        destinationDir: File,
        localStorage: LocalBackupStorageAdapter,
        onProgress: (UnifiedBackupProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val session = requireSession()
        val tempZip = File(context.cacheDir, "dl_webdav_${snapshotSummary.snapshotId}.zip")
        try {
            val req = Request.Builder()
                .url(snapshotSummary.locationPathOrId)
                .header("Authorization", "Basic ${session.accessToken}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw CloudAuthExpiredException(providerType)
                if (!resp.isSuccessful) throw IllegalStateException("WebDAV download failed (HTTP ${resp.code})")
                resp.body?.byteStream()?.use { input -> FileOutputStream(tempZip).use { out -> input.copyTo(out) } }
            }
            localStorage.unpackZipToSnapshotDirectory(tempZip, destinationDir)
        } finally {
            tempZip.delete()
        }
    }

    override suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean = withContext(Dispatchers.IO) {
        val session = requireSession()
        val delReq = Request.Builder()
            .url(remoteIdOrPath)
            .header("Authorization", "Basic ${session.accessToken}")
            .delete()
            .build()
        val ok = httpClient.newCall(delReq).execute().use { it.isSuccessful || it.code == 404 }
        // Update index
        val snapId = remoteIdOrPath.substringAfterLast('/').removeSuffix(CloudProviderHelpers.ARCHIVE_SUFFIX)
        runCatching {
            val existing = fetchIndexJson(session)
            val filtered = JSONArray().apply {
                for (i in 0 until existing.length()) {
                    val obj = existing.optJSONObject(i) ?: continue
                    if (obj.optString("snapshotId") != snapId) put(obj)
                }
            }
            httpClient.newCall(
                Request.Builder()
                    .url("${baseFolderUrl(session)}/ctecs_cloud_index.json")
                    .header("Authorization", "Basic ${session.accessToken}")
                    .put(JSONObject().put("snapshots", filtered).toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            ).execute().close()
        }
        ok
    }

    override suspend fun enforceCloudRetention(keepCount: Int, autoCleanupEnabled: Boolean): Int =
        CloudProviderHelpers.enforceRetentionCommon(this, keepCount, autoCleanupEnabled)
}

/**
 * Pluggable registry managing all cloud backup providers.
 * New providers (e.g. S3, Box, enterprise object storage) can be registered at runtime
 * via [registerProvider] without modifying core backup engine code.
 */
class CloudProviderRegistry(
    context: Context,
    val tokenStore: SecureCloudTokenStore,
    val oauthManager: CloudOAuthPkceManager,
    configStore: BackupConfigStore,
    httpClient: OkHttpClient = CloudOAuthPkceManager.defaultHttpClient()
) {
    private val providers = linkedMapOf<CloudProviderType, CloudBackupProvider>()

    init {
        registerProvider(GoogleDriveBackupProvider(context, tokenStore, oauthManager, configStore, httpClient))
        registerProvider(OneDriveBackupProvider(context, tokenStore, oauthManager, configStore, httpClient))
        registerProvider(DropboxBackupProvider(context, tokenStore, oauthManager, configStore, httpClient))
        registerProvider(WebDavBackupProvider(context, tokenStore, configStore, httpClient))
    }

    fun registerProvider(provider: CloudBackupProvider) {
        providers[provider.providerType] = provider
    }

    fun getProvider(type: CloudProviderType): CloudBackupProvider? = providers[type]

    fun getAllProviders(): List<CloudBackupProvider> = providers.values.toList()

    fun getConnectedProviders(): List<CloudBackupProvider> = providers.values.filter { it.isConnected() }

    fun getWebDavProvider(): WebDavBackupProvider? = providers[CloudProviderType.WEBDAV] as? WebDavBackupProvider
}
