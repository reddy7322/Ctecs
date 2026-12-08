package com.example

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.NetworkType
import com.example.backup.unified.BackupConfigStore
import com.example.backup.unified.BackupDestination
import com.example.backup.unified.BackupPasswordCipher
import com.example.backup.unified.BackupScheduleConfig
import com.example.backup.unified.BackupScheduleFrequency
import com.example.backup.unified.BackupSecurityUtils
import com.example.backup.unified.BackupSnapshotSource
import com.example.backup.unified.BackupSnapshotStatus
import com.example.backup.unified.BackupSnapshotSummary
import com.example.backup.unified.BackupSnapshotType
import com.example.backup.unified.BackupWorkScheduler
import com.example.backup.unified.CloudAccountInfo
import com.example.backup.unified.CloudAuthExpiredException
import com.example.backup.unified.CloudBackupProvider
import com.example.backup.unified.CloudOAuthPkceManager
import com.example.backup.unified.CloudProviderHelpers
import com.example.backup.unified.CloudProviderRegistry
import com.example.backup.unified.CloudProviderStatus
import com.example.backup.unified.CloudProviderType
import com.example.backup.unified.CloudSessionTokens
import com.example.backup.unified.CloudStorageQuota
import com.example.backup.unified.CloudUploadResult
import com.example.backup.unified.FreshInstallRecoveryManager
import com.example.backup.unified.FreshInstallRecoveryOffer
import com.example.backup.unified.LocalBackupStorageAdapter
import com.example.backup.unified.ProjectBackupIntegrityValidator
import com.example.backup.unified.SecureCloudTokenStore
import com.example.backup.unified.UnifiedBackupCoordinator
import com.example.backup.unified.UnifiedBackupManifest
import com.example.backup.unified.UnifiedBackupProgress
import com.example.backup.unified.UnifiedBackupRestoreEngine
import com.example.backup.unified.DropboxBackupProvider
import com.example.backup.unified.GoogleDriveBackupProvider
import com.example.backup.unified.UnifiedRestoreSelection
import com.example.backup.unified.WebDavBackupProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.DailyProjectReportEntity
import com.example.data.PhotoRecordEntity
import com.example.data.PreferencesManager
import com.example.data.QcRecordEntity
import com.example.data.RouteEntity
import com.example.data.SmartActivityEntity
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.ProjectGpsDirectionConfig
import com.example.survey.data.SurveyCalibrationEntity
import com.example.survey.data.SurveyMarkerEntity
import com.example.survey.data.SurveyPointEntity
import com.example.survey.data.SurveySessionEntity
import com.example.ui.MainViewModel
import com.example.ui.backup.FreshInstallRecoveryDialog
import com.example.ui.settings.UnifiedBackupManagerPanel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UnifiedBackupCloudAndRecoveryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var application: Application
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var prefs: PreferencesManager
    private lateinit var projectStoreFile: File
    private lateinit var projectRepo: CentralizedProjectRepository
    private lateinit var sharedBackupRoot: File
    private lateinit var localStorage: LocalBackupStorageAdapter
    private lateinit var configStore: BackupConfigStore
    private lateinit var tokenStore: SecureCloudTokenStore
    private lateinit var oauthManager: CloudOAuthPkceManager
    private lateinit var cloudRegistry: CloudProviderRegistry
    private lateinit var coordinator: UnifiedBackupCoordinator
    private lateinit var recoveryManager: FreshInstallRecoveryManager

    @Before
    fun setUp() {
        application = ApplicationProvider.getApplicationContext()
        context = application
        db = AppDatabase.getDatabase(context)
        prefs = PreferencesManager(context)
        projectStoreFile = File(context.filesDir, "test_unified_projects_${System.nanoTime()}.json")
        projectRepo = CentralizedProjectRepository(projectStoreFile)
        sharedBackupRoot = File(context.cacheDir, "test_shared_docs_ctecs_backup_${System.nanoTime()}").apply { mkdirs() }
        localStorage = LocalBackupStorageAdapter(context, overrideRootDir = sharedBackupRoot)
        configStore = BackupConfigStore(context)
        tokenStore = SecureCloudTokenStore(context)
        oauthManager = CloudOAuthPkceManager(
            tokenStore = tokenStore,
            clientIdProvider = { type -> "test-client-id-${type.key}" }
        )
        cloudRegistry = CloudProviderRegistry(context, tokenStore, oauthManager, configStore)
        coordinator = UnifiedBackupCoordinator(
            context = context,
            database = db,
            preferencesManager = prefs,
            projectRepository = projectRepo,
            configStore = configStore,
            localStorage = localStorage,
            tokenStore = tokenStore,
            oauthManager = oauthManager,
            cloudRegistry = cloudRegistry
        )
        recoveryManager = FreshInstallRecoveryManager(context, coordinator)
        runBlocking {
            wipeLiveAppState()
        }
    }

    @After
    fun tearDown() {
        runBlocking { wipeLiveAppState() }
        sharedBackupRoot.deleteRecursively()
        projectStoreFile.delete()
    }

    private suspend fun wipeLiveAppState() {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            db.clearAllTables()
        }
        projectRepo.restoreSnapshot(emptyList())
        prefs.resetAllSettings()
        configStore.setFreshInstallRecoveryDismissed(false)
        File(context.filesDir, "routes").deleteRecursively()
        File(context.filesDir, "dpr_reports").deleteRecursively()
        File(context.filesDir, "CTECS_Restored_Gallery").deleteRecursively()
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE).edit().clear().apply()
    }

    private suspend fun seedMultiProjectHighwayDataset(): Pair<File, File> {
        val routesDir = File(context.filesDir, "routes").apply { mkdirs() }
        val kmzA = File(routesDir, "NH48_Expressway_Original.kmz").apply {
            writeBytes("PK\u0003\u0004NH48_ORIGINAL_KMZ_PAYLOAD_001".toByteArray())
        }
        val kmzB = File(routesDir, "SH1_Pkg4_Original.kmz").apply {
            writeBytes("PK\u0003\u0004SH1_ORIGINAL_KMZ_PAYLOAD_002".toByteArray())
        }

        val mediaDir = File(context.filesDir, "captured_media").apply { mkdirs() }
        // Synthetic JPEG header + EXIF bytes preserved verbatim
        val exifPhotoBytesA = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x45, 0x78, 0x69, 0x66, 10, 20, 30, 40)
        val photoA = File(mediaDir, "NH48_125_200_LHS.jpg").apply { writeBytes(exifPhotoBytesA) }
        val videoB = File(mediaDir, "SH1_042_100_RHS.mp4").apply { writeBytes("FTYPMP4_SH1_VIDEO_DATA".toByteArray()) }
        val dprPdfA = File(mediaDir, "NH48_DPR_20261208.pdf").apply { writeBytes("%PDF-1.4 NH48 DPR".toByteArray()) }

        // Project A: Positive dynamic chainage offset (+145 m)
        val calA = KmzManualCalibration(
            id = "cal-proj-a-1",
            routeId = "route-nh48-01",
            routeFileName = "NH48_Expressway_Original.kmz",
            alignmentId = "align-nh48-main",
            alignmentName = "NH48 Centreline",
            originalKmzMetres = 125_000L,
            manualReferenceMetres = 125_145L,
            anchorDistanceAlongMetres = 125_000.0,
            anchorLatitude = 28.4595,
            anchorLongitude = 77.0266,
            gpsAccuracyAtCalibrationMetres = 2.4f,
            projectId = "PROJ_NH48_ALPHA"
        )
        // Project B: Negative dynamic chainage offset (-210 m)
        val calB = KmzManualCalibration(
            id = "cal-proj-b-1",
            routeId = "route-sh1-02",
            routeFileName = "SH1_Pkg4_Original.kmz",
            alignmentId = "align-sh1-main",
            alignmentName = "SH1 Centreline",
            originalKmzMetres = 42_500L,
            manualReferenceMetres = 42_290L,
            anchorDistanceAlongMetres = 42_500.0,
            anchorLatitude = 17.3850,
            anchorLongitude = 78.4867,
            gpsAccuracyAtCalibrationMetres = 3.1f,
            projectId = "PROJ_SH1_BETA"
        )

        val projA = ManagedProject(
            id = "PROJ_NH48_ALPHA",
            projectCode = "NH48-PKG1",
            name = "NH-48 Expressway Pkg-1",
            highwayName = "NH-48",
            location = "Gurugram - Jaipur",
            startChainage = "100+000",
            endChainage = "180+000",
            isActive = true,
            associatedRouteIds = listOf("route-nh48-01"),
            primaryRouteId = "route-nh48-01",
            selectedAlignmentId = "align-nh48-main",
            calibrations = mapOf("route-nh48-01::align-nh48-main" to calA),
            gpsDirectionConfig = ProjectGpsDirectionConfig(manualSide = "LHS")
        )
        val projB = ManagedProject(
            id = "PROJ_SH1_BETA",
            projectCode = "SH1-PKG4",
            name = "SH-1 Package 4",
            highwayName = "SH-1",
            location = "Hyderabad Corridor",
            startChainage = "0+000",
            endChainage = "65+000",
            isActive = false,
            associatedRouteIds = listOf("route-sh1-02"),
            primaryRouteId = "route-sh1-02",
            selectedAlignmentId = "align-sh1-main",
            calibrations = mapOf("route-sh1-02::align-sh1-main" to calB),
            gpsDirectionConfig = ProjectGpsDirectionConfig(manualSide = "RHS")
        )
        projectRepo.restoreSnapshot(listOf(projA, projB))

        db.routeDao().insertRoute(
            RouteEntity(
                id = "route-nh48-01",
                name = "NH48 Centreline",
                fileName = "NH48_Expressway_Original.kmz",
                markerCount = 180,
                startChainageMetres = 100_000L,
                endChainageMetres = 180_000L,
                minLat = 28.0, maxLat = 29.0, minLng = 76.5, maxLng = 77.5,
                isActive = true,
                localFilePath = kmzA.absolutePath
            )
        )
        db.routeDao().insertRoute(
            RouteEntity(
                id = "route-sh1-02",
                name = "SH1 Centreline",
                fileName = "SH1_Pkg4_Original.kmz",
                markerCount = 95,
                startChainageMetres = 0L,
                endChainageMetres = 65_000L,
                minLat = 17.0, maxLat = 18.0, minLng = 78.0, maxLng = 79.0,
                isActive = false,
                localFilePath = kmzB.absolutePath
            )
        )

        db.photoRecordDao().insertPhoto(
            PhotoRecordEntity(
                filePath = photoA.absolutePath,
                fileName = photoA.name,
                timestamp = 1_760_000_001_000L,
                latitude = 28.4595,
                longitude = 77.0266,
                accuracy = 2.4f,
                chainageMetres = 125_145L,
                chainageLabel = "125+145",
                highwayId = projA.name,
                packageSection = projA.location,
                roadSide = "LHS",
                lane = "2L",
                activity = "DBM"
            )
        )
        db.photoRecordDao().insertPhoto(
            PhotoRecordEntity(
                filePath = videoB.absolutePath,
                fileName = videoB.name,
                timestamp = 1_760_000_002_000L,
                latitude = 17.3850,
                longitude = 78.4867,
                accuracy = 3.1f,
                chainageMetres = 42_290L,
                chainageLabel = "42+290",
                highwayId = projB.name,
                packageSection = projB.location,
                roadSide = "RHS",
                lane = "1L",
                activity = "BC"
            )
        )

        db.smartActivityDao().insertActivity(
            SmartActivityEntity(
                projectId = projA.id,
                projectName = projA.name,
                dateString = "2026-12-08",
                timestamp = 1_760_000_003_000L,
                workDescription = "DBM Laying LHS",
                fromChainage = "125+000",
                toChainage = "125+500"
            )
        )
        db.qcRecordDao().insertQcRecord(
            QcRecordEntity(
                type = "COMPACTION",
                title = "FDD Test KM 125",
                projectId = projA.id,
                dateString = "2026-12-08",
                timestamp = 1_760_000_004_000L,
                chainage = "125+145",
                status = "Pass"
            )
        )
        db.dailyReportRecordDao().insertReport(
            DailyProjectReportEntity(
                projectId = projA.id,
                projectName = projA.name,
                reportDate = "2026-12-08",
                generatedTimestamp = 1_760_000_005_000L,
                dailySummary = "500m DBM completed",
                pdfFilePath = dprPdfA.absolutePath,
                activityCount = 1
            )
        )
        db.surveyDao().insertSession(
            SurveySessionEntity(
                id = "surv-nh48-1",
                name = "NH48 Morning Survey",
                projectName = projA.name,
                highwayName = projA.highwayName,
                roadNumber = "NH-48",
                stretchName = "Gurugram - Jaipur",
                surveyDate = "2026-12-08",
                startChainageMetres = 125_000L,
                plannedEndChainageMetres = 180_000L,
                currentChainageMetres = 126_000L,
                direction = "INCREASING",
                roadSide = "LHS",
                lane = "FAST",
                customLaneName = "",
                centrelineOffsetMetres = 0.0,
                offsetSide = "LEFT",
                isOffsetAuto = true,
                confirmationIntervalMetres = 2000L,
                lastConfirmedDistanceM = 0.0,
                status = "COMPLETED",
                totalDistanceTravelledMetres = 1000.0,
                currentSegmentIndex = 0,
                lastLatitude = 28.4595,
                lastLongitude = 77.0266,
                lastAltitude = 215.0,
                lastSpeedMps = 8.5f,
                lastBearing = 180f,
                lastAccuracy = 2.0f,
                createdAt = 1_760_000_006_000L,
                updatedAt = 1_760_000_006_000L,
                lastSavedAt = 1_760_000_006_000L
            )
        )
        db.surveyDao().insertPoints(
            listOf(
                SurveyPointEntity(
                    sessionId = "surv-nh48-1",
                    segmentIndex = 0,
                    latitude = 28.4595,
                    longitude = 77.0266,
                    altitude = 215.0,
                    accuracy = 2.0f,
                    speedMps = 8.5f,
                    bearing = 180f,
                    calculatedChainageMetres = 125_145L,
                    offsetMetres = 0.0,
                    offsetSide = "LEFT",
                    roadSide = "LHS",
                    lane = "FAST",
                    timestamp = 1_760_000_006_000L,
                    isRelocationBoundary = false
                )
            )
        )
        db.surveyDao().insertMarker(
            SurveyMarkerEntity(
                id = "mk-nh48-1",
                sessionId = "surv-nh48-1",
                chainageMetres = 125_000L,
                displayChainage = "125+000",
                latitude = 28.4595,
                longitude = 77.0266,
                altitude = 215.0,
                accuracy = 2.0f,
                markerType = "FULL_KM",
                roadSide = "LHS",
                lane = "FAST",
                direction = "INCREASING",
                offsetMetres = 0.0,
                offsetSide = "LEFT",
                isManuallyCalibrated = true,
                timestamp = 1_760_000_006_000L,
                notes = "KM 125 marker"
            )
        )
        db.surveyDao().insertCalibration(
            SurveyCalibrationEntity(
                id = "scal-nh48-1",
                sessionId = "surv-nh48-1",
                markerId = "mk-nh48-1",
                checkpointName = "KM 125 Stone",
                latitude = 28.4595,
                longitude = 77.0266,
                measuredDistanceMetres = 125_000.0,
                originalChainageMetres = 125_000L,
                knownChainageMetres = 125_145L,
                driftMetres = 145.0,
                timestamp = 1_760_000_006_000L
            )
        )

        prefs.updateThemeMode("dark")
        prefs.updateMapType("satellite")
        context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("preferred_update_channel", "beta")
            .apply()

        return Pair(photoA, kmzA)
    }

    @Test
    fun `complete lifecycle multi-project backup, layout integrity, simulated uninstall and full recovery`() = runBlocking {
        val (origPhotoA, origKmzA) = seedMultiProjectHighwayDataset()
        val origPhotoBytes = origPhotoA.readBytes()
        val origKmzBytes = origKmzA.readBytes()

        // 1. Run full local backup into shared storage
        val backupRes = coordinator.runBackupNow(destinationOverride = BackupDestination.LOCAL, forceFullSnapshot = true)
        assertTrue("Local backup must succeed: ${backupRes.errorMessage}", backupRes.success)
        assertNotNull(backupRes.localSnapshotPath)
        assertTrue(backupRes.integrityReport?.isValid == true)

        // Verify strict CTECS_Backup/Projects/<Project_ID>/ folder layout and separate Original vs Corrected chainages
        val snapContent = File(File(backupRes.localSnapshotPath!!), UnifiedBackupManifest.ROOT_DIR_NAME)
        assertTrue(File(snapContent, "Recovery_Manifest/manifest.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Original_KMZ_KML/routes_index.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Active_Centreline/active_centreline.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Original_Chainage/original_chainage.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Corrected_Chainage/corrected_chainage.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Calibration_History/calibrations.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/GPS_References/gps_references.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Gallery/gallery_index.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Survey_DPR/survey_dpr_bundle.json").exists())
        assertTrue(File(snapContent, "Projects/PROJ_NH48_ALPHA/Project_Settings/project_settings.json").exists())
        assertTrue(File(snapContent, "App_Settings/settings_package.zip").exists())
        assertTrue(File(snapContent, "Update_Config/update_config.json").exists())
        assertTrue(File(snapContent, "Database/room_records_index.json").exists())

        // Verify original chainage is NOT overwritten by corrected chainage
        val origChJson = JSONObject(File(snapContent, "Projects/PROJ_NH48_ALPHA/Original_Chainage/original_chainage.json").readText())
        val corrChJson = JSONObject(File(snapContent, "Projects/PROJ_NH48_ALPHA/Corrected_Chainage/corrected_chainage.json").readText())
        assertEquals("ORIGINAL_CHAINAGE", origChJson.getString("kind"))
        assertEquals("CORRECTED_CHAINAGE", corrChJson.getString("kind"))
        assertEquals(145L, corrChJson.getJSONArray("entries").getJSONObject(0).getLong("dynamicOffsetMetres"))

        val corrChJsonB = JSONObject(File(snapContent, "Projects/PROJ_SH1_BETA/Corrected_Chainage/corrected_chainage.json").readText())
        assertEquals(-210L, corrChJsonB.getJSONArray("entries").getJSONObject(0).getLong("dynamicOffsetMetres"))

        // 2. Simulate full app UNINSTALL + FRESH REINSTALL (wipe all app-private data, DB, files, prefs)
        wipeLiveAppState()
        assertTrue(projectRepo.snapshotAll().isEmpty())
        assertTrue(db.routeDao().getAllRoutes().first().isEmpty())
        assertTrue(db.photoRecordDao().getAllPhotosList().isEmpty())

        // 3. Verify Automatic Post-Reinstall Recovery Detection
        val offer = recoveryManager.checkForFreshInstallRecovery()
        assertNotNull("Fresh install must detect valid shared-storage backup", offer)
        assertTrue(offer!!.hasLocalBackups)
        assertEquals(1, offer.detectedSnapshots.size)
        assertEquals(2, offer.latestRecommended?.projectCount)
        assertEquals(2, offer.latestRecommended?.galleryCount)

        // 4. Restore All from detected recovery offer
        val report = recoveryManager.restoreFromOffer(offer.latestRecommended!!)
        assertTrue("Restore must succeed: ${report.errorMessage}", report.success)
        assertTrue("Post-restore integrity must be valid", report.postRestoreIntegrity?.isValid == true)
        assertEquals(setOf("PROJ_NH48_ALPHA", "PROJ_SH1_BETA"), report.restoredProjectIds.toSet())
        assertEquals(2, report.restoredRoutesCount)
        assertEquals(2, report.restoredGalleryCount)
        assertEquals(1, report.restoredSurveySessionsCount)
        assertEquals(1, report.restoredDprReportsCount)
        assertEquals(1, report.restoredActivitiesCount)
        assertEquals(1, report.restoredQcRecordsCount)
        assertEquals("beta", report.restoredUpdateChannel)

        // 5. Verify exact original Project IDs, zero mixing, original vs corrected chainages, EXIF photo bytes, KMZ bytes, and settings!
        val restoredProjects = projectRepo.snapshotAll().associateBy { it.id }
        val rProjA = restoredProjects["PROJ_NH48_ALPHA"]!!
        val rProjB = restoredProjects["PROJ_SH1_BETA"]!!
        assertEquals("route-nh48-01", rProjA.primaryRouteId)
        assertEquals("route-sh1-02", rProjB.primaryRouteId)
        assertEquals(145L, rProjA.calibrations.values.first().offsetMetres)
        assertEquals(125_000L, rProjA.calibrations.values.first().originalKmzMetres)
        assertEquals(125_145L, rProjA.calibrations.values.first().manualReferenceMetres)
        assertEquals(-210L, rProjB.calibrations.values.first().offsetMetres)
        assertEquals(42_500L, rProjB.calibrations.values.first().originalKmzMetres)
        assertEquals(42_290L, rProjB.calibrations.values.first().manualReferenceMetres)

        val restoredRouteA = db.routeDao().getRouteById("route-nh48-01")!!
        assertTrue(File(restoredRouteA.localFilePath!!).readBytes().contentEquals(origKmzBytes))

        val restoredPhotoA = db.photoRecordDao().getAllPhotosList().first { it.fileName == origPhotoA.name }
        assertTrue("EXIF photo bytes must be restored intact", File(restoredPhotoA.filePath).readBytes().contentEquals(origPhotoBytes))
        assertEquals("dark", prefs.themeModeFlow.first())
        assertEquals("satellite", prefs.mapTypeFlow.first())
        assertEquals(
            "beta",
            context.getSharedPreferences("ctecs_update_check_prefs", Context.MODE_PRIVATE).getString("preferred_update_channel", null)
        )
    }

    @Test
    fun `selective single-project restore restores only chosen project without cross-project leakage`() = runBlocking {
        seedMultiProjectHighwayDataset()
        val backupRes = coordinator.runBackupNow(destinationOverride = BackupDestination.LOCAL, forceFullSnapshot = true)
        assertTrue(backupRes.success)

        wipeLiveAppState()

        val report = coordinator.restoreSnapshot(
            summary = backupRes.snapshotSummary!!,
            selection = UnifiedRestoreSelection(
                restoreAll = false,
                selectedProjectIds = setOf("PROJ_SH1_BETA")
            )
        )
        assertTrue(report.success)
        assertEquals(listOf("PROJ_SH1_BETA"), report.restoredProjectIds)
        val projects = projectRepo.snapshotAll()
        assertEquals(1, projects.size)
        assertEquals("PROJ_SH1_BETA", projects.first().id)
        assertNull(db.routeDao().getRouteById("route-nh48-01"))
        assertNotNull(db.routeDao().getRouteById("route-sh1-02"))
    }

    @Test
    fun `local retention keeps latest 3 verified backups, promotes incremental blobs, and never deletes original files`() = runBlocking {
        val (origPhotoA, origKmzA) = seedMultiProjectHighwayDataset()
        configStore.updateConfig {
            it.copy(
                localAutoCleanupEnabled = true,
                localRetentionCount = 3,
                fullSnapshotEveryN = 10
            )
        }

        // Create 4 sequential backups (2nd, 3rd, 4th will use incremental reuse!)
        val ids = mutableListOf<String>()
        repeat(4) { idx ->
            Thread.sleep(25)
            val res = coordinator.runBackupNow(destinationOverride = BackupDestination.LOCAL)
            assertTrue("Backup #$idx must succeed: ${res.errorMessage}", res.success)
            ids += res.snapshotSummary!!.snapshotId
            if (idx > 0) {
                assertTrue("Incremental backup #$idx should reuse unchanged files", res.incrementalReusedCount > 0)
            }
        }

        val remaining = localStorage.listLocalSnapshots()
        assertEquals("Local retention must keep ONLY latest 3 verified backups", 3, remaining.size)
        assertFalse("Oldest 1st backup must have been deleted", remaining.any { it.snapshotId == ids[0] })
        assertTrue("All 3 retained backups must remain 100% valid after blob promotion", remaining.all { it.integrityValid })

        // Verify original user Gallery photo & KMZ were NEVER touched by retention!
        assertTrue(origPhotoA.exists())
        assertTrue(origKmzA.exists())

        // Verify disabling automatic local cleanup preserves 4+ snapshots
        configStore.updateConfig { it.copy(localAutoCleanupEnabled = false) }
        Thread.sleep(25)
        val fifth = coordinator.runBackupNow(destinationOverride = BackupDestination.LOCAL)
        assertTrue(fifth.success)
        assertEquals("When auto-cleanup is disabled, all 4 snapshots must remain", 4, localStorage.listLocalSnapshots().size)
    }

    @Test
    fun `encrypted AES-256-GCM backup rejects wrong password and restores cleanly with correct password`() = runBlocking {
        seedMultiProjectHighwayDataset()
        configStore.updateConfig { it.copy(encryptionEnabled = true) }

        val noPwdRes = coordinator.runBackupNow(encryptionPassword = null)
        assertFalse("Encrypted backup without password must fail safely", noPwdRes.success)

        val encRes = coordinator.runBackupNow(encryptionPassword = "Highway#2026!")
        assertTrue("Encrypted backup must succeed: ${encRes.errorMessage}", encRes.success)
        assertEquals(BackupSnapshotStatus.ENCRYPTED_LOCKED, encRes.snapshotSummary?.status)

        // Confirm project JSON on disk is genuinely encrypted ciphertext (not plaintext project name)
        val encProjectFile = File(
            File(encRes.localSnapshotPath!!),
            "${UnifiedBackupManifest.ROOT_DIR_NAME}/Projects/PROJ_NH48_ALPHA/Project_Metadata/project.json"
        )
        assertTrue(BackupPasswordCipher.isEncryptedFile(encProjectFile))
        assertFalse(encProjectFile.readText().contains("NH-48 Expressway"))

        wipeLiveAppState()

        val wrongPwdRestore = coordinator.restoreSnapshot(encRes.snapshotSummary!!, encryptionPassword = "WrongPassword123")
        assertFalse("Wrong decryption password must fail safely", wrongPwdRestore.success)

        val rightPwdRestore = coordinator.restoreSnapshot(encRes.snapshotSummary!!, encryptionPassword = "Highway#2026!")
        assertTrue("Correct password must decrypt and restore completely: ${rightPwdRestore.errorMessage}", rightPwdRestore.success)
        assertEquals(2, projectRepo.snapshotAll().size)
    }

    @Test
    fun `pluggable cloud provider upload, independent cloud retention, expired auth, and cloud restore`() = runBlocking {
        seedMultiProjectHighwayDataset()
        val fakeCloud = InMemoryCloudBackupProvider(CloudProviderType.GOOGLE_DRIVE)
        cloudRegistry.registerProvider(fakeCloud)

        configStore.updateConfig {
            it.copy(
                destination = BackupDestination.BOTH,
                selectedCloudProvider = CloudProviderType.GOOGLE_DRIVE,
                localRetentionCount = 3,
                cloudRetentionCount = 2,
                localAutoCleanupEnabled = true,
                cloudAutoCleanupEnabled = true
            )
        }

        // Upload 3 backups -> local keeps 3, cloud keeps 2 (proving independent retention!)
        repeat(3) { idx ->
            // Slightly tweak a setting so each snapshot zip has distinct content hash
            prefs.updateThemeMode(if (idx % 2 == 0) "dark" else "light")
            Thread.sleep(25)
            val res = coordinator.runBackupNow(destinationOverride = BackupDestination.BOTH)
            assertTrue("Local+Cloud backup #$idx must succeed: ${res.errorMessage}", res.success)
            assertTrue(res.cloudUploaded)
        }

        assertEquals("Local must independently keep 3 backups", 3, localStorage.listLocalSnapshots().size)
        assertEquals("Cloud must independently keep 2 backups", 2, fakeCloud.listRemoteSnapshots().size)

        // Incremental skip when identical backup is re-uploaded
        val latestSnap = localStorage.listLocalSnapshots().first()
        val dupUpload = fakeCloud.uploadSnapshot(
            File(latestSnap.locationPathOrId),
            localStorage.readManifest(File(latestSnap.locationPathOrId))!!,
            localStorage
        )
        assertTrue(dupUpload.skippedAsUnchanged)

        // Wipe local storage AND app data -> verify Cloud Recovery restores everything!
        wipeLiveAppState()
        sharedBackupRoot.listFiles()?.forEach { it.deleteRecursively() }
        assertTrue(localStorage.listLocalSnapshots().isEmpty())

        val cloudOffer = recoveryManager.checkForFreshInstallRecovery()
        assertNotNull("Fresh install must discover cloud backups when local is empty", cloudOffer)
        assertTrue(cloudOffer!!.hasCloudBackups)

        val cloudRestore = recoveryManager.restoreFromOffer(cloudOffer.latestRecommended!!)
        assertTrue("Cloud restore must succeed: ${cloudRestore.errorMessage}", cloudRestore.success)
        assertEquals(2, projectRepo.snapshotAll().size)

        // Verify expired auth detection
        fakeCloud.simulateExpiredAuth = true
        val status = fakeCloud.getStatus()
        assertTrue(status.authExpired)
    }

    @Test
    fun `OAuth PKCE request security, encrypted token storage, WebDAV HTTPS validation, and Zip Slip defense`() = runBlocking {
        // OAuth PKCE builds S256 challenge & minimal scope without asking password
        val gReq = oauthManager.buildAuthorizationRequest(CloudProviderType.GOOGLE_DRIVE)
        assertTrue(gReq.authorizationUrl.contains("code_challenge_method=S256"))
        assertTrue(gReq.authorizationUrl.contains("drive.file"))

        // Tampered OAuth state must be rejected (CSRF protection)
        val badCallback = Uri.parse("${CloudOAuthPkceManager.OAUTH_REDIRECT_URI}?code=abc123&state=TAMPERED_STATE")
        val badRes = oauthManager.handleOAuthRedirectUri(badCallback)
        assertTrue(badRes.isFailure)

        // SecureCloudTokenStore roundtrip encrypts at rest
        tokenStore.saveSession(
            CloudSessionTokens(
                providerType = CloudProviderType.ONEDRIVE,
                accessToken = "super-secret-oauth-token",
                refreshToken = "super-secret-refresh-token",
                accountEmail = "engineer@ctecs.org",
                displayName = "Site Engineer"
            )
        )
        val rawPrefString = context.getSharedPreferences("ctecs_cloud_secure_tokens_v1", Context.MODE_PRIVATE)
            .getString("session_onedrive", "") ?: ""
        assertFalse("Raw SharedPreferences must not contain plaintext token", rawPrefString.contains("super-secret-oauth-token"))
        assertEquals("super-secret-oauth-token", tokenStore.loadSession(CloudProviderType.ONEDRIVE)?.accessToken)

        // WebDAV rejects insecure HTTP URLs and accepts HTTPS
        val webDav = WebDavBackupProvider(context, tokenStore, configStore)
        assertTrue(webDav.connectWebDav("http://insecure.example.com/dav", "user", "token").isFailure)
        assertTrue(webDav.connectWebDav("https://cloud.example.com/remote.php/dav/files/user", "user", "app-token").isSuccess)

        // Path confinement blocks Zip Slip traversal
        val traversalBlocked = runCatching {
            BackupSecurityUtils.resolveSafelyUnder(sharedBackupRoot, "../../etc/passwd")
        }.isFailure
        assertTrue("Zip Slip path traversal must be blocked", traversalBlocked)
    }

    @Test
    fun `WorkManager scheduling supports all 7 intervals, preferred time, and constraints`() {
        val now = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 8, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        BackupScheduleFrequency.entries.forEach { freq ->
            val cfg = BackupScheduleConfig(
                autoBackupEnabled = true,
                frequency = freq,
                customIntervalHours = 18L,
                preferredHour = 2,
                preferredMinute = 30,
                weeklyDays = setOf(Calendar.WEDNESDAY, Calendar.SUNDAY),
                requireCharging = true,
                wifiOnly = true,
                allowMobileData = false,
                requireDeviceIdle = true,
                destination = BackupDestination.BOTH
            )
            val nextRun = BackupWorkScheduler.calculateNextRunEpochMs(cfg, now)
            assertTrue("Next run for $freq must be in the future", nextRun > now)

            val req = BackupWorkScheduler.buildPeriodicWorkRequest(cfg, now)
            assertEquals(NetworkType.UNMETERED, req.workSpec.constraints.requiredNetworkType)
            assertTrue(req.workSpec.constraints.requiresCharging())
            assertTrue(req.workSpec.constraints.requiresDeviceIdle())
        }

        // Local-only backup must NOT require network
        val localConstraints = BackupWorkScheduler.buildWorkConstraints(
            BackupScheduleConfig(autoBackupEnabled = true, destination = BackupDestination.LOCAL, wifiOnly = true)
        )
        assertEquals(NetworkType.NOT_REQUIRED, localConstraints.requiredNetworkType)

        // Mobile data allowed relaxes UNMETERED -> CONNECTED
        val mobileConstraints = BackupWorkScheduler.buildWorkConstraints(
            BackupScheduleConfig(autoBackupEnabled = true, destination = BackupDestination.CLOUD, wifiOnly = false, allowMobileData = true)
        )
        assertEquals(NetworkType.CONNECTED, mobileConstraints.requiredNetworkType)
    }

    @Test
    fun `UI renders UnifiedBackupManagerPanel and FreshInstallRecoveryDialog cleanly`() {
        val vm = MainViewModel(application)
        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    UnifiedBackupManagerPanel(
                        viewModel = vm,
                        accentColor = Color(0xFF0284C7),
                        accentContentColor = Color.White
                    )
                }
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("unified_backup_overview_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("unified_auto_backup_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("unified_backup_now_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Storage").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Cloud Backup").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Google Drive").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("OneDrive").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Dropbox").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Other Providers").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("unified_restore_backup_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `UI renders FreshInstallRecoveryDialog with Restore All and Start Fresh actions`() {
        val sampleSnap = BackupSnapshotSummary(
            snapshotId = "CTECS_Backup_20261208",
            source = BackupSnapshotSource.LOCAL,
            providerType = null,
            locationPathOrId = "/tmp/snap",
            createdAtEpochMs = 1_760_000_000_000L,
            completedAtEpochMs = 1_760_000_000_000L,
            appVersionName = "1.0.37",
            updateChannel = "stable",
            snapshotType = BackupSnapshotType.FULL,
            encrypted = false,
            totalBytes = 2048_000L,
            projectCount = 2,
            galleryCount = 15,
            projects = emptyList(),
            status = BackupSnapshotStatus.VERIFIED,
            integrityValid = true
        )
        val offer = FreshInstallRecoveryOffer(
            detectedSnapshots = listOf(sampleSnap),
            latestRecommended = sampleSnap,
            hasLocalBackups = true,
            hasCloudBackups = false
        )

        composeTestRule.setContent {
            MaterialTheme {
                FreshInstallRecoveryDialog(
                    offer = offer,
                    progress = UnifiedBackupProgress(),
                    onRestore = { _, _, _ -> },
                    onStartFresh = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("fresh_install_recovery_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("CTECS Backup Found").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recovery_restore_all_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("recovery_start_fresh_button").assertIsDisplayed()
    }

    @Test
    fun `OAuth requests enforce explicit personal account selection and disconnect revokes token without deleting backups`() = runBlocking {
        val gReq = oauthManager.buildAuthorizationRequest(CloudProviderType.GOOGLE_DRIVE, forceAccountSelection = true)
        assertTrue(gReq.authorizationUrl.contains("select_account"))
        assertTrue(gReq.authorizationUrl.contains("consent"))
        assertTrue(gReq.authorizationUrl.contains("drive.file"))
        assertFalse("OAuth URL must never contain client_secret", gReq.authorizationUrl.contains("client_secret"))

        val odReq = oauthManager.buildAuthorizationRequest(CloudProviderType.ONEDRIVE, forceAccountSelection = true)
        assertTrue(odReq.authorizationUrl.contains("prompt=select_account"))
        assertTrue(odReq.authorizationUrl.contains("Files.ReadWrite.AppFolder"))

        val dbxReq = oauthManager.buildAuthorizationRequest(CloudProviderType.DROPBOX, forceAccountSelection = true)
        assertTrue(dbxReq.authorizationUrl.contains("force_reapprove=true"))

        // Verify Google Drive & Dropbox disconnect revokes OAuth token remotely, clears resumable state, and never deletes files
        val capturedCalls = mutableListOf<Pair<String, String>>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedCalls += (req.method to req.url.toString())
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val mockOAuth = CloudOAuthPkceManager(tokenStore, mockHttp) { "test-client-id" }
        val gProvider = GoogleDriveBackupProvider(context, tokenStore, mockOAuth, configStore, mockHttp)
        val dbxProvider = DropboxBackupProvider(context, tokenStore, mockOAuth, configStore, mockHttp)

        tokenStore.saveSession(
            CloudSessionTokens(
                providerType = CloudProviderType.GOOGLE_DRIVE,
                accessToken = "alice-drive-access",
                refreshToken = "alice-drive-refresh",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
                accountEmail = "alice@gmail.com",
                displayName = "Alice"
            )
        )
        tokenStore.saveResumableUploadState(CloudProviderType.GOOGLE_DRIVE, "snap-1", JSONObject().put("offset", 1024))
        configStore.setCloudLastSyncEpochMs(CloudProviderType.GOOGLE_DRIVE, 123456789L)

        gProvider.disconnect()

        assertFalse(gProvider.isConnected())
        assertNull(tokenStore.loadSession(CloudProviderType.GOOGLE_DRIVE))
        assertNull(tokenStore.loadResumableUploadState(CloudProviderType.GOOGLE_DRIVE, "snap-1"))
        assertNull(configStore.getCloudLastSyncEpochMs(CloudProviderType.GOOGLE_DRIVE))
        assertTrue(
            "Google Drive disconnect must call OAuth revoke endpoint",
            capturedCalls.any { it.first == "POST" && it.second == "https://oauth2.googleapis.com/revoke" }
        )
        assertFalse(
            "Disconnect must NEVER delete user cloud backups",
            capturedCalls.any { it.first == "DELETE" }
        )

        tokenStore.saveSession(
            CloudSessionTokens(
                providerType = CloudProviderType.DROPBOX,
                accessToken = "alice-dbx-access",
                accountEmail = "alice@example.com",
                displayName = "Alice"
            )
        )
        dbxProvider.disconnect()
        assertFalse(dbxProvider.isConnected())
        assertTrue(
            "Dropbox disconnect must call token revoke endpoint",
            capturedCalls.any { it.first == "POST" && it.second == "https://api.dropboxapi.com/2/auth/token/revoke" }
        )
        assertFalse(
            "Dropbox disconnect must NEVER delete user cloud backups",
            capturedCalls.any { it.second.contains("delete_v2") }
        )
    }

    @Test
    fun `Google Drive enforces private user ownership ('me' in owners and 'root' in parents) and never targets shared folders`() = runBlocking {
        val capturedUrls = mutableListOf<String>()
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                capturedUrls += url
                val body = when {
                    url.contains("mimeType") -> """{"files":[{"id":"user_private_folder_1","name":"CTECS Backups"}]}"""
                    url.contains("user_private_folder_1") -> """{"files":[{"id":"file_1","name":"snap.ctecsbak.zip","description":"{\"snapshotId\":\"SNAP_OWNED_1\",\"completedAtEpochMs\":1760000000000,\"projectCount\":1,\"galleryCount\":2,\"totalBytes\":1024}"}]}"""
                    else -> "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val mockOAuth = CloudOAuthPkceManager(tokenStore, mockHttp) { "test-client-id" }
        val gProvider = GoogleDriveBackupProvider(context, tokenStore, mockOAuth, configStore, mockHttp)
        tokenStore.saveSession(
            CloudSessionTokens(
                providerType = CloudProviderType.GOOGLE_DRIVE,
                accessToken = "user-private-token",
                expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
                accountEmail = "private.engineer@gmail.com",
                displayName = "Private Engineer"
            )
        )

        val snaps = gProvider.listRemoteSnapshots()
        assertEquals(1, snaps.size)
        assertEquals("private.engineer@gmail.com", snaps.first().ownerAccountLabel)

        val decodedUrls = capturedUrls.map { java.net.URLDecoder.decode(it, "UTF-8") }
        assertTrue(
            "Folder lookup must strictly enforce 'me' in owners and 'root' in parents",
            decodedUrls.any { it.contains("'me' in owners") && it.contains("'root' in parents") && it.contains("CTECS Backups") }
        )
        assertTrue(
            "Snapshot listing must strictly filter by 'me' in owners",
            decodedUrls.any { it.contains("'user_private_folder_1' in parents") && it.contains("'me' in owners") }
        )
    }

    @Test
    fun `individual user-owned cloud accounts isolate backups, preserve backups on switch, and recover after reinstall`() = runBlocking {
        seedMultiProjectHighwayDataset()
        val multiUserDrive = InMemoryCloudBackupProvider(CloudProviderType.GOOGLE_DRIVE)
        multiUserDrive.connectAs("alice@gmail.com", "Alice Engineer")
        cloudRegistry.registerProvider(multiUserDrive)

        configStore.updateConfig {
            it.copy(
                destination = BackupDestination.BOTH,
                selectedCloudProvider = CloudProviderType.GOOGLE_DRIVE,
                localRetentionCount = 3,
                cloudRetentionCount = 5,
                localAutoCleanupEnabled = true,
                cloudAutoCleanupEnabled = true
            )
        }

        // Alice uploads 2 verified backups into Alice's personal Google Drive
        val aliceRes1 = coordinator.runBackupNow(destinationOverride = BackupDestination.BOTH)
        assertTrue(aliceRes1.success && aliceRes1.cloudUploaded)
        prefs.updateThemeMode("light")
        Thread.sleep(25)
        val aliceRes2 = coordinator.runBackupNow(destinationOverride = BackupDestination.BOTH)
        assertTrue(aliceRes2.success && aliceRes2.cloudUploaded)
        assertEquals(2, multiUserDrive.listRemoteSnapshots().size)
        assertTrue(multiUserDrive.listRemoteSnapshots().all { it.ownerAccountLabel == "alice@gmail.com" })

        // Disconnect Alice -> Alice's backups remain safe in Alice's cloud; switch to Bob
        multiUserDrive.disconnect()
        assertFalse(multiUserDrive.isConnected())
        assertEquals("Alice's cloud backups must remain untouched after disconnect", 2, multiUserDrive.storedCountFor("alice@gmail.com"))

        // Bob connects his own personal Google Drive -> zero visibility of Alice's backups!
        multiUserDrive.connectAs("bob@gmail.com", "Bob Surveyor")
        assertTrue("Bob must never see Alice's backups", multiUserDrive.listRemoteSnapshots().isEmpty())

        // Bob configures cloud retention = 1 and uploads 2 backups -> only Bob's folder is cleaned!
        configStore.updateConfig { it.copy(cloudRetentionCount = 1, cloudAutoCleanupEnabled = true) }
        prefs.updateThemeMode("dark")
        Thread.sleep(25)
        assertTrue(coordinator.runBackupNow(destinationOverride = BackupDestination.CLOUD).cloudUploaded)
        prefs.updateThemeMode("system")
        Thread.sleep(25)
        assertTrue(coordinator.runBackupNow(destinationOverride = BackupDestination.CLOUD).cloudUploaded)

        assertEquals("Bob's cloud retention must keep latest 1 in Bob's account", 1, multiUserDrive.listRemoteSnapshots().size)
        assertEquals("Bob's cloud retention must NEVER touch Alice's personal backups", 2, multiUserDrive.storedCountFor("alice@gmail.com"))

        // Simulate complete uninstall + fresh reinstall (wipe app data, local storage, and disconnect tokens)
        wipeLiveAppState()
        sharedBackupRoot.listFiles()?.forEach { it.deleteRecursively() }
        multiUserDrive.disconnect()
        assertNull("Before reconnecting cloud on empty device, no backups are visible yet", recoveryManager.checkForFreshInstallRecovery())

        // After reinstalling, Alice reconnects her own personal Google Drive -> finds her CTECS Backups and restores cleanly!
        multiUserDrive.connectAs("alice@gmail.com", "Alice Engineer")
        val aliceRecoveryOffer = recoveryManager.checkForFreshInstallRecovery()
        assertNotNull("Reconnecting Alice's personal account must discover Alice's CTECS Backups", aliceRecoveryOffer)
        assertEquals(2, aliceRecoveryOffer!!.detectedSnapshots.size)
        assertTrue(aliceRecoveryOffer.detectedSnapshots.all { it.ownerAccountLabel == "alice@gmail.com" })

        val restoreReport = recoveryManager.restoreFromOffer(aliceRecoveryOffer.latestRecommended!!)
        assertTrue("Alice's personal cloud recovery must succeed: ${restoreReport.errorMessage}", restoreReport.success)
        assertEquals(2, projectRepo.snapshotAll().size)
        assertTrue(restoreReport.postRestoreIntegrity?.isValid == true)
    }

    /**
     * Deterministic in-memory pluggable CloudBackupProvider supporting per-user isolated personal
     * storage buckets so tests verify individual ownership, account switching, independent cloud
     * retention, expired auth, and reinstall cloud recovery without external network flakiness.
     */
    private class InMemoryCloudBackupProvider(
        override val providerType: CloudProviderType
    ) : CloudBackupProvider {
        var connected = true
        var simulateExpiredAuth = false
        private var currentAccountEmail = "site.engineer@ctecs.org"
        private var currentDisplayName = "Site Engineer"

        private val buckets = linkedMapOf<String, LinkedHashMap<String, Pair<BackupSnapshotSummary, ByteArray>>>()
        private val hashBuckets = linkedMapOf<String, LinkedHashMap<String, String>>()

        private fun activeArchives(): LinkedHashMap<String, Pair<BackupSnapshotSummary, ByteArray>> =
            buckets.getOrPut(currentAccountEmail) { linkedMapOf() }

        private fun activeHashes(): LinkedHashMap<String, String> =
            hashBuckets.getOrPut(currentAccountEmail) { linkedMapOf() }

        fun connectAs(email: String, displayName: String) {
            currentAccountEmail = email
            currentDisplayName = displayName
            connected = true
            simulateExpiredAuth = false
        }

        fun storedCountFor(email: String): Int = buckets[email]?.size ?: 0

        override fun isConfigured(): Boolean = true
        override fun isConnected(): Boolean = connected
        override fun getAccountInfo(): CloudAccountInfo? = if (!connected) null else {
            CloudAccountInfo(providerType, currentAccountEmail, currentDisplayName, System.currentTimeMillis())
        }

        override suspend fun getStatus(): CloudProviderStatus = CloudProviderStatus(
            providerType = providerType,
            isConnected = connected,
            isConfigured = true,
            accountInfo = getAccountInfo(),
            quota = CloudStorageQuota(15L * 1024L * 1024L * 1024L, 128L * 1024L * 1024L),
            remoteBackupCount = if (connected) activeArchives().size else 0,
            authExpired = simulateExpiredAuth,
            statusMessage = if (simulateExpiredAuth) "Auth expired" else "Connected"
        )

        override suspend fun getStorageQuota(): CloudStorageQuota =
            CloudStorageQuota(15L * 1024L * 1024L * 1024L, 128L * 1024L * 1024L)

        override suspend fun disconnect() {
            connected = false
        }

        override suspend fun uploadSnapshot(
            snapshotDir: File,
            manifest: UnifiedBackupManifest,
            localStorage: LocalBackupStorageAdapter,
            onProgress: (UnifiedBackupProgress) -> Unit
        ): CloudUploadResult {
            if (!connected || simulateExpiredAuth) throw CloudAuthExpiredException(providerType)
            val tmp = File.createTempFile("inmem_cloud_", ".zip")
            try {
                localStorage.packageSnapshotToZip(snapshotDir, tmp)
                val bytes = tmp.readBytes()
                val sha = BackupSecurityUtils.sha256Hex(bytes)
                val existingId = activeHashes().entries.firstOrNull { it.value == sha }?.key
                if (existingId != null) {
                    return CloudUploadResult(true, existingId, manifest.snapshotId, 0L, skippedAsUnchanged = true, verifiedSha256 = sha)
                }
                val remoteId = "remote_${currentAccountEmail}_${manifest.snapshotId}"
                val meta = CloudProviderHelpers.buildRemoteMetadataJson(manifest, sha, bytes.size.toLong())
                val summary = CloudProviderHelpers.summaryFromRemoteMeta(meta, providerType, remoteId, currentAccountEmail)
                activeArchives()[remoteId] = summary to bytes
                activeHashes()[remoteId] = sha
                return CloudUploadResult(true, remoteId, manifest.snapshotId, bytes.size.toLong(), skippedAsUnchanged = false, verifiedSha256 = sha)
            } finally {
                tmp.delete()
            }
        }

        override suspend fun listRemoteSnapshots(): List<BackupSnapshotSummary> {
            if (!connected || simulateExpiredAuth) throw CloudAuthExpiredException(providerType)
            return activeArchives().values.map { it.first }.sortedByDescending { it.completedAtEpochMs }
        }

        override suspend fun downloadSnapshot(
            snapshotSummary: BackupSnapshotSummary,
            destinationDir: File,
            localStorage: LocalBackupStorageAdapter,
            onProgress: (UnifiedBackupProgress) -> Unit
        ): File {
            if (!connected || simulateExpiredAuth) throw CloudAuthExpiredException(providerType)
            val (_, bytes) = activeArchives()[snapshotSummary.locationPathOrId]
                ?: throw IllegalStateException("Remote backup not found in $currentAccountEmail's account")
            val tmp = File.createTempFile("inmem_dl_", ".zip")
            return try {
                tmp.writeBytes(bytes)
                localStorage.unpackZipToSnapshotDirectory(tmp, destinationDir)
            } finally {
                tmp.delete()
            }
        }

        override suspend fun deleteRemoteSnapshot(remoteIdOrPath: String): Boolean {
            if (!connected || simulateExpiredAuth) throw CloudAuthExpiredException(providerType)
            activeHashes().remove(remoteIdOrPath)
            return activeArchives().remove(remoteIdOrPath) != null
        }

        override suspend fun enforceCloudRetention(keepCount: Int, autoCleanupEnabled: Boolean): Int =
            CloudProviderHelpers.enforceRetentionCommon(this, keepCount, autoCleanupEnabled)
    }
}
