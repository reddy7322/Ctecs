package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.example.backup.unified.FreshInstallRecoveryManager
import com.example.backup.unified.FreshInstallRecoveryOffer
import com.example.backup.unified.LegacyCloudCredentialCleaner
import com.example.backup.unified.LocalBackupStorageAdapter
import com.example.backup.unified.UnifiedBackupCoordinator
import com.example.backup.unified.UnifiedBackupManifest
import com.example.backup.unified.UnifiedBackupProgress
import com.example.backup.unified.UnifiedRestoreSelection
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
        coordinator = UnifiedBackupCoordinator(
            context = context,
            database = db,
            preferencesManager = prefs,
            projectRepository = projectRepo,
            configStore = configStore,
            localStorage = localStorage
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
        val exifPhotoBytesA = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x45, 0x78, 0x69, 0x66, 10, 20, 30, 40)
        val photoA = File(mediaDir, "NH48_125_200_LHS.jpg").apply { writeBytes(exifPhotoBytesA) }
        val videoB = File(mediaDir, "SH1_042_100_RHS.mp4").apply { writeBytes("FTYPMP4_SH1_VIDEO_DATA".toByteArray()) }
        val dprPdfA = File(mediaDir, "NH48_DPR_20261208.pdf").apply { writeBytes("%PDF-1.4 NH48 DPR".toByteArray()) }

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
    fun `complete lifecycle multi-project local backup, layout integrity, simulated uninstall and full recovery`() = runBlocking {
        val (origPhotoA, origKmzA) = seedMultiProjectHighwayDataset()
        val origPhotoBytes = origPhotoA.readBytes()
        val origKmzBytes = origKmzA.readBytes()

        val backupRes = coordinator.runBackupNow(forceFullSnapshot = true)
        assertTrue("Local backup must succeed: ${backupRes.errorMessage}", backupRes.success)
        assertNotNull(backupRes.localSnapshotPath)
        assertTrue(backupRes.integrityReport?.isValid == true)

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

        val origChJson = JSONObject(File(snapContent, "Projects/PROJ_NH48_ALPHA/Original_Chainage/original_chainage.json").readText())
        val corrChJson = JSONObject(File(snapContent, "Projects/PROJ_NH48_ALPHA/Corrected_Chainage/corrected_chainage.json").readText())
        assertEquals("ORIGINAL_CHAINAGE", origChJson.getString("kind"))
        assertEquals("CORRECTED_CHAINAGE", corrChJson.getString("kind"))
        assertEquals(145L, corrChJson.getJSONArray("entries").getJSONObject(0).getLong("dynamicOffsetMetres"))

        wipeLiveAppState()
        assertTrue(projectRepo.snapshotAll().isEmpty())

        val offer = recoveryManager.checkForFreshInstallRecovery()
        assertNotNull("Fresh install must detect valid local backup", offer)
        assertTrue(offer!!.hasLocalBackups)
        assertEquals(1, offer.detectedSnapshots.size)

        val report = recoveryManager.restoreFromOffer(offer.latestRecommended!!)
        assertTrue("Restore must succeed: ${report.errorMessage}", report.success)
        assertEquals(setOf("PROJ_NH48_ALPHA", "PROJ_SH1_BETA"), report.restoredProjectIds.toSet())
        assertEquals(2, report.restoredRoutesCount)
        assertEquals(2, report.restoredGalleryCount)

        val restoredRouteA = db.routeDao().getRouteById("route-nh48-01")!!
        assertTrue(File(restoredRouteA.localFilePath!!).readBytes().contentEquals(origKmzBytes))
        val restoredPhotoA = db.photoRecordDao().getAllPhotosList().first { it.fileName == origPhotoA.name }
        assertTrue(File(restoredPhotoA.filePath).readBytes().contentEquals(origPhotoBytes))
        assertEquals("dark", prefs.themeModeFlow.first())
    }

    @Test
    fun `selective single-project restore restores only chosen project without cross-project leakage`() = runBlocking {
        seedMultiProjectHighwayDataset()
        val backupRes = coordinator.runBackupNow(forceFullSnapshot = true)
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
        assertNull(db.routeDao().getRouteById("route-nh48-01"))
        assertNotNull(db.routeDao().getRouteById("route-sh1-02"))
    }

    @Test
    fun `local retention keeps latest 3 verified backups and never deletes original files`() = runBlocking {
        val (origPhotoA, origKmzA) = seedMultiProjectHighwayDataset()
        configStore.updateConfig {
            it.copy(
                localAutoCleanupEnabled = true,
                localRetentionCount = 3,
                fullSnapshotEveryN = 10
            )
        }

        val ids = mutableListOf<String>()
        repeat(4) { idx ->
            Thread.sleep(25)
            val res = coordinator.runBackupNow()
            assertTrue("Backup #$idx must succeed: ${res.errorMessage}", res.success)
            ids += res.snapshotSummary!!.snapshotId
            if (idx > 0) {
                assertTrue("Incremental backup #$idx should reuse unchanged files", res.incrementalReusedCount > 0)
            }
        }

        val remaining = localStorage.listLocalSnapshots()
        assertEquals(3, remaining.size)
        assertFalse(remaining.any { it.snapshotId == ids[0] })
        assertTrue(remaining.all { it.integrityValid })
        assertTrue(origPhotoA.exists())
        assertTrue(origKmzA.exists())
    }

    @Test
    fun `encrypted AES-256-GCM local backup rejects wrong password and restores cleanly with correct password`() = runBlocking {
        seedMultiProjectHighwayDataset()
        configStore.updateConfig { it.copy(encryptionEnabled = true) }

        val noPwdRes = coordinator.runBackupNow(encryptionPassword = null)
        assertFalse(noPwdRes.success)

        val encRes = coordinator.runBackupNow(encryptionPassword = "Highway#2026!")
        assertTrue(encRes.success)
        assertEquals(BackupSnapshotStatus.ENCRYPTED_LOCKED, encRes.snapshotSummary?.status)

        val encProjectFile = File(
            File(encRes.localSnapshotPath!!),
            "${UnifiedBackupManifest.ROOT_DIR_NAME}/Projects/PROJ_NH48_ALPHA/Project_Metadata/project.json"
        )
        assertTrue(BackupPasswordCipher.isEncryptedFile(encProjectFile))
        assertFalse(encProjectFile.readText().contains("NH-48 Expressway"))

        wipeLiveAppState()

        val wrongPwdRestore = coordinator.restoreSnapshot(encRes.snapshotSummary!!, encryptionPassword = "WrongPassword123")
        assertFalse(wrongPwdRestore.success)

        val rightPwdRestore = coordinator.restoreSnapshot(encRes.snapshotSummary!!, encryptionPassword = "Highway#2026!")
        assertTrue(rightPwdRestore.success)
        assertEquals(2, projectRepo.snapshotAll().size)
    }

    @Test
    fun `legacy cloud tokens are securely cleared and Zip Slip path traversal is blocked`() {
        val legacyTokenPrefs = context.getSharedPreferences("ctecs_cloud_secure_tokens_v1", Context.MODE_PRIVATE)
        legacyTokenPrefs.edit().putString("session_google_drive", "legacy-encrypted-token").apply()
        val backupPrefs = context.getSharedPreferences("ctecs_unified_backup_config_v1", Context.MODE_PRIVATE)
        backupPrefs.edit().putLong("cloud_last_sync_google_drive", 1_760_000_000_000L).apply()

        LegacyCloudCredentialCleaner.purgeLegacyCloudCredentials(context)

        assertTrue(legacyTokenPrefs.all.isEmpty())
        assertFalse(backupPrefs.contains("cloud_last_sync_google_drive"))

        val traversalBlocked = runCatching {
            BackupSecurityUtils.resolveSafelyUnder(sharedBackupRoot, "../../etc/passwd")
        }.isFailure
        assertTrue(traversalBlocked)
    }

    @Test
    fun `WorkManager scheduling supports all 7 intervals with local-only NetworkType NOT_REQUIRED`() {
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
                requireDeviceIdle = true,
                destination = BackupDestination.LOCAL
            )
            val nextRun = BackupWorkScheduler.calculateNextRunEpochMs(cfg, now)
            assertTrue(nextRun > now)

            val req = BackupWorkScheduler.buildPeriodicWorkRequest(cfg, now)
            assertEquals(NetworkType.NOT_REQUIRED, req.workSpec.constraints.requiredNetworkType)
            assertTrue(req.workSpec.constraints.requiresCharging())
            assertTrue(req.workSpec.constraints.requiresDeviceIdle())
        }
    }

    @Test
    fun `UI renders local-only UnifiedBackupManagerPanel with zero cloud backup options`() {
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
        composeTestRule.onNodeWithTag("unified_restore_backup_button").performScrollTo().assertIsDisplayed()

        // Verify ZERO cloud backup sections or provider entries exist
        assertEquals(0, composeTestRule.onAllNodesWithText("Cloud Backup").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("Google Drive").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("OneDrive").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("Dropbox").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithText("Other Providers").fetchSemanticsNodes().size)
    }

    @Test
    fun `UI renders local-only FreshInstallRecoveryDialog with Restore All and Start Fresh actions`() {
        val sampleSnap = BackupSnapshotSummary(
            snapshotId = "CTECS_Backup_20261208",
            source = BackupSnapshotSource.LOCAL,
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
            hasLocalBackups = true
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
        assertEquals(0, composeTestRule.onAllNodesWithText("Google Drive").fetchSemanticsNodes().size)
    }
}
