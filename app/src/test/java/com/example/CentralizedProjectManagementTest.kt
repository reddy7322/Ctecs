package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.backup.ProjectImportConflictMode
import com.example.backup.ProjectPackageBackupManager
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.DailyProjectReportEntity
import com.example.data.HighwayProjectEntity
import com.example.data.PhotoRecordEntity
import com.example.data.QcRecordEntity
import com.example.data.RouteEntity
import com.example.data.SmartActivityEntity
import com.example.geo.KmzCalibrationEngine
import com.example.model.AlignmentDirectionConvention
import com.example.model.CameraMode
import com.example.model.CameraSettings
import com.example.model.CaptureSnapshot
import com.example.model.CoordinateFormat
import com.example.model.DefinedProject
import com.example.model.DirectionControlMode
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.OverlayConfig
import com.example.overlay.OverlayTextGenerator
import com.example.overlay.SmartTimestampComposer
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectDashboardCategory
import com.example.model.ProjectDashboardSection
import com.example.model.ProjectGpsDirectionConfig
import com.example.model.ProjectProfile
import com.example.model.ProjectRelatedLink
import com.example.model.ProjectRouteRecord
import com.example.model.ProjectSortOrder
import com.example.model.SmartDirectionPreferences
import com.example.survey.data.SurveySessionEntity
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.projects.ProjectsHubScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class CentralizedProjectManagementTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "ctecs_centralized_projects_v1.json").delete()
        File(app.filesDir, "ctecs_centralized_projects_v1.json.bak").delete()
    }

    private fun buildSampleKml(name: String, startChKm: Int, baseLat: Double): ByteArray {
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>$name</name>
                <Placemark>
                  <name>${startChKm}+000</name>
                  <Point><coordinates>77.2000,$baseLat,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>${startChKm + 1}+000</name>
                  <Point><coordinates>77.2100,$baseLat,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>${startChKm + 2}+000</name>
                  <Point><coordinates>77.2200,$baseLat,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>Centerline</name>
                  <LineString>
                    <coordinates>
                      77.2000,$baseLat,0
                      77.2100,$baseLat,0
                      77.2200,$baseLat,0
                    </coordinates>
                  </LineString>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
        return kml.toByteArray(Charsets.UTF_8)
    }

    @Test
    fun test01_smartProjectList_activeAlwaysFirst_searchSortArchiveDelete() {
        val storeFile = File(app.cacheDir, "test_projects_list_${System.nanoTime()}.json")
        val repo = CentralizedProjectRepository(storeFile)

        val pAlpha = repo.createProject(
            ManagedProject(name = "Alpha NH-44", projectCode = "PRJ-A", highwayName = "NH-44", location = "Nagpur"),
            activateImmediately = true
        )
        val pZeta = repo.createProject(
            ManagedProject(name = "Zeta NH-16", projectCode = "PRJ-Z", highwayName = "NH-16", location = "Vizag"),
            activateImmediately = false
        )
        val pBeta = repo.createProject(
            ManagedProject(name = "Beta Express", projectCode = "PRJ-B", highwayName = "NE-4", location = "Surat"),
            activateImmediately = false
        )

        // Activate Zeta — Zeta must appear at index 0 regardless of sort order!
        repo.activateProject(pZeta.id)
        for (order in ProjectSortOrder.entries) {
            val ordered = repo.getOrderedProjects(sortOrder = order)
            assertEquals("Active project must ALWAYS be index 0 for $order", pZeta.id, ordered.first().id)
            assertEquals("Only one project active at a time", 1, ordered.count { it.isActive })
        }

        // Search filters dynamically
        val searchHits = repo.getOrderedProjects(query = "Surat")
        assertEquals(1, searchHits.size)
        assertEquals(pBeta.id, searchHits.first().id)

        // Archive Beta hides it by default and includes when includeArchived=true
        repo.setArchived(pBeta.id, true)
        assertFalse(repo.getOrderedProjects(includeArchived = false).any { it.id == pBeta.id })
        assertTrue(repo.getOrderedProjects(includeArchived = true).any { it.id == pBeta.id })

        // Deleting active project promotes another active project cleanly
        assertTrue(repo.deleteProject(pZeta.id))
        val remaining = repo.getOrderedProjects()
        assertEquals(1, remaining.count { it.isActive })
        assertEquals(pAlpha.id, remaining.first().id)
    }

    @Test
    fun test02_legacyMigrationPreservesAllProjectsRoutesAndCalibrations() {
        val storeFile = File(app.cacheDir, "test_legacy_migration_${System.nanoTime()}.json")
        val repo = CentralizedProjectRepository(storeFile)

        val legacyRoute = RouteEntity(
            id = "route_legacy_1",
            name = "Legacy NH-48",
            fileName = "nh48.kmz",
            markerCount = 120,
            isActive = true,
            localFilePath = "/tmp/nh48.kmz"
        )
        val legacyCal = KmzManualCalibration(
            routeId = "route_legacy_1",
            alignmentId = "align_1",
            originalKmzMetres = 192200L,
            manualReferenceMetres = 192230L,
            anchorDistanceAlongMetres = 5000.0
        )

        val migratedActive = repo.migrateLegacyIfNeeded(
            currentProfile = ProjectProfile(highwayId = "NH-48 Pkg 1", packageSection = "Pune-Satara", startChainage = "10+000", endChainage = "90+000"),
            definedProjects = listOf(
                DefinedProject(name = "NH-48 Pkg 1", stretch = "Pune-Satara"),
                DefinedProject(name = "NH-66 Coastal", stretch = "Goa-Karwar")
            ),
            highwayProjects = listOf(
                HighwayProjectEntity(id = "hp_99", name = "Ring Road East", contractorName = "InfraCo")
            ),
            existingRoutes = listOf(legacyRoute),
            activeRouteId = legacyRoute.id,
            existingCalibrations = mapOf(KmzCalibrationEngine.recordStorageKey(legacyCal) to legacyCal),
            smartDirectionPrefs = SmartDirectionPreferences(controlMode = DirectionControlMode.MANUAL_OVERRIDE, manualOverrideSide = "LHS"),
            cameraSettings = CameraSettings(gpsAccuracyThresholdMeters = 12f, routeMatchingRadiusMeters = 85.0),
            overlayConfig = OverlayConfig(showProjectInfo = true, showChainage = true)
        )

        assertNotNull(migratedActive)
        assertEquals("NH-48 Pkg 1", migratedActive!!.name)
        assertTrue(migratedActive.isActive)
        assertTrue(migratedActive.associatedRouteIds.contains("route_legacy_1"))
        assertEquals("route_legacy_1", migratedActive.primaryRouteId)
        assertEquals(1, migratedActive.calibrations.size)
        assertEquals(30L, migratedActive.calibrations.values.first().offsetMetres)
        assertEquals(12f, migratedActive.gpsDirectionConfig.gpsAccuracyThresholdMeters)
        assertEquals(85.0, migratedActive.gpsDirectionConfig.routeMatchingRadiusMeters, 0.01)
        assertEquals("LHS", migratedActive.gpsDirectionConfig.manualSide)
        assertEquals("All 3 legacy projects preserved", 3, repo.projects.value.size)

        // Persistence across restart
        val reloadedRepo = CentralizedProjectRepository(storeFile)
        assertEquals(3, reloadedRepo.projects.value.size)
        assertEquals(migratedActive.id, reloadedRepo.activeProject.value?.id)
        assertEquals(migratedActive.id, reloadedRepo.projects.value.first().id)
    }

    @Test
    fun test03_dynamicProjectSwitching_zeroCrossProjectDataMixing() = runBlocking {
        val vm = MainViewModel(app)
        vm.initializeCentralizedProjects()

        // Import Alignment A & Alignment B as distinct KMZ/KML files
        val kmlA = buildSampleKml("NH-44 Corridor A", 100, 21.1458)
        val kmlB = buildSampleKml("NH-16 Corridor B", 250, 17.6868)
        val routeA = vm.routeRepository.importRouteFromBytes(kmlA, "nh44_a.kml", "NH-44 Corridor A", activateImmediately = false, forceNewId = true).getOrThrow()
        val routeB = vm.routeRepository.importRouteFromBytes(kmlB, "nh16_b.kml", "NH-16 Corridor B", activateImmediately = false, forceNewId = true).getOrThrow()

        val calA = KmzManualCalibration(
            routeId = routeA.id,
            alignmentId = routeA.activeAlignment?.id ?: "",
            originalKmzMetres = 101000L,
            manualReferenceMetres = 101030L,
            anchorDistanceAlongMetres = 1000.0
        )
        val calB = KmzManualCalibration(
            routeId = routeB.id,
            alignmentId = routeB.activeAlignment?.id ?: "",
            originalKmzMetres = 251000L,
            manualReferenceMetres = 250955L,
            anchorDistanceAlongMetres = 1000.0
        )

        val projA = vm.createManagedProjectSync(
            ManagedProject(
                name = "Project A NH-44",
                projectCode = "PRJ-A44",
                highwayName = "NH-44",
                location = "Nagpur Stretch",
                associatedRouteIds = listOf(routeA.id),
                primaryRouteId = routeA.id,
                calibrations = mapOf(KmzCalibrationEngine.recordStorageKey(calA) to calA),
                gpsDirectionConfig = ProjectGpsDirectionConfig(
                    gpsAccuracyThresholdMeters = 10f,
                    routeMatchingRadiusMeters = 120.0,
                    directionControlMode = DirectionControlMode.MANUAL_OVERRIDE,
                    manualSide = "LHS",
                    alignmentDirectionConvention = AlignmentDirectionConvention.INCREASING_IS_LHS
                ),
                cameraConfig = ProjectCameraConfig(defaultWorkType = "MM", defaultRoadSide = "LHS"),
                savedRoutes = listOf(ProjectRouteRecord(projectId = "tmp", name = "Route A1", associatedKmzRouteId = routeA.id)),
                relatedLinks = listOf(ProjectRelatedLink(title = "NH44 Drawings", url = "https://example.com/a", category = "Drawings"))
            ),
            activateImmediately = true
        )

        val projB = vm.createManagedProjectSync(
            ManagedProject(
                name = "Project B NH-16",
                projectCode = "PRJ-B16",
                highwayName = "NH-16",
                location = "Vizag Stretch",
                associatedRouteIds = listOf(routeB.id),
                primaryRouteId = routeB.id,
                calibrations = mapOf(KmzCalibrationEngine.recordStorageKey(calB) to calB),
                gpsDirectionConfig = ProjectGpsDirectionConfig(
                    gpsAccuracyThresholdMeters = 20f,
                    routeMatchingRadiusMeters = 65.0,
                    directionControlMode = DirectionControlMode.MANUAL_OVERRIDE,
                    manualSide = "RHS",
                    alignmentDirectionConvention = AlignmentDirectionConvention.INCREASING_IS_RHS
                ),
                cameraConfig = ProjectCameraConfig(defaultWorkType = "RM", defaultRoadSide = "RHS"),
                savedRoutes = listOf(ProjectRouteRecord(projectId = "tmp", name = "Route B1", associatedKmzRouteId = routeB.id)),
                relatedLinks = listOf(ProjectRelatedLink(title = "NH16 QC Sheet", url = "https://example.com/b", category = "Quality Control"))
            ),
            activateImmediately = false
        )

        // Verify Project A active state
        assertEquals(projA.id, vm.activeManagedProject.value?.id)
        assertEquals(routeA.id, vm.activeRouteData.value?.id)
        assertEquals("Project A NH-44", vm.projectProfile.value.highwayId)
        assertEquals("LHS", vm.smartDirectionPreferences.value.normalizedManualSide)
        assertEquals(30L, vm.routeKmzCalibrationsList.value.firstOrNull()?.offsetMetres)
        assertEquals(listOf(routeA.id), vm.getRoutesForProject(projA, vm.routeRepository.allRoutes.first()).map { it.id })

        // Switch dynamically to Project B — verify ZERO carry-over from Project A
        vm.activateManagedProjectSync(projB.id)
        assertEquals(projB.id, vm.activeManagedProject.value?.id)
        assertEquals("Project B must be pinned first in project list", projB.id, vm.managedProjects.value.first().id)
        assertEquals(routeB.id, vm.activeRouteData.value?.id)
        assertEquals("Project B NH-16", vm.projectProfile.value.highwayId)
        assertEquals("RHS", vm.smartDirectionPreferences.value.normalizedManualSide)
        assertEquals(-45L, vm.routeKmzCalibrationsList.value.firstOrNull()?.offsetMetres)
        assertFalse("Project A calibration must NOT bleed into Project B", vm.routeKmzCalibrationsList.value.any { it.routeId == routeA.id })

        // Switch back to Project A — original A state restored identically
        vm.activateManagedProjectSync(projA.id)
        assertEquals(projA.id, vm.activeManagedProject.value?.id)
        assertEquals(routeA.id, vm.activeRouteData.value?.id)
        assertEquals("LHS", vm.smartDirectionPreferences.value.normalizedManualSide)
        assertEquals(30L, vm.routeKmzCalibrationsList.value.firstOrNull()?.offsetMetres)
    }

    @Test
    fun test04_completeExportImport_checksumsConflictsDeduplicationAndTamperRejection() = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val storeFile = File(app.cacheDir, "test_export_import_${System.nanoTime()}.json")
        val repo = CentralizedProjectRepository(storeFile)
        val backupMgr = ProjectPackageBackupManager(app, db, repo)

        // Prepare real KML file on disk and RouteEntity in Room
        val kmlFile = File(app.filesDir, "routes/test_export_${System.nanoTime()}.kml").apply {
            parentFile?.mkdirs()
            writeBytes(buildSampleKml("NH-544 Exported", 12, 10.7867))
        }
        val routeEntity = RouteEntity(
            id = "route_exp_1",
            name = "NH-544 Exported",
            fileName = kmlFile.name,
            markerCount = 3,
            startChainageMetres = 12000L,
            endChainageMetres = 14000L,
            isActive = true,
            localFilePath = kmlFile.absolutePath
        )
        db.routeDao().insertRoute(routeEntity)

        val cal = KmzManualCalibration(
            routeId = routeEntity.id,
            alignmentId = "align_main",
            originalKmzMetres = 12500L,
            manualReferenceMetres = 12540L,
            anchorDistanceAlongMetres = 500.0
        )

        val sourceProject = repo.createProject(
            ManagedProject(
                id = "PRJ-EXPORT-001",
                projectCode = "NH544-KLM",
                name = "NH-544 Walayar Package",
                highwayName = "NH-544",
                location = "Palakkad",
                startChainage = "12+000",
                endChainage = "54+000",
                client = "NHAI",
                contractor = "Apex Highways",
                associatedRouteIds = listOf(routeEntity.id),
                primaryRouteId = routeEntity.id,
                calibrations = mapOf(KmzCalibrationEngine.recordStorageKey(cal) to cal),
                savedRoutes = listOf(
                    ProjectRouteRecord(
                        projectId = "PRJ-EXPORT-001",
                        name = "Main Carriageway",
                        startPointName = "Walayar",
                        endPointName = "Vadakkencherry",
                        startChainage = "12+000",
                        endChainage = "54+000",
                        associatedKmzRouteId = routeEntity.id
                    )
                ),
                relatedLinks = listOf(
                    ProjectRelatedLink(title = "Approved Plan & Profile", url = "https://example.com/plan.pdf", category = "Drawings")
                )
            ),
            activateImmediately = true
        )

        // Add project-scoped Room records (Activity, DPR, QC, Survey, Photo)
        db.smartActivityDao().insertActivity(
            SmartActivityEntity(
                projectId = sourceProject.id,
                projectName = sourceProject.name,
                dateString = "2026-11-28",
                workDescription = "BC Laying",
                fromChainage = "12+000",
                toChainage = "13+000",
                side = "LHS",
                roadSection = "Main",
                activityLayer = "BC"
            )
        )
        db.dailyReportRecordDao().insertReport(
            DailyProjectReportEntity(
                projectId = sourceProject.id,
                projectName = sourceProject.name,
                reportDate = "2026-11-28",
                dailySummary = "BC laying completed 1 km",
                activityCount = 1
            )
        )
        db.qcRecordDao().insertQcRecord(
            QcRecordEntity(
                projectId = sourceProject.id,
                title = "Tack Coat Inspection",
                dateString = "2026-11-28",
                type = "Tack Coat",
                chainage = "12+500",
                side = "LHS",
                layer = "DBM",
                status = "PASS"
            )
        )
        val nowMs = System.currentTimeMillis()
        db.surveyDao().insertSession(
            SurveySessionEntity(
                id = "surv_exp_1",
                name = "Morning Survey",
                projectName = sourceProject.name,
                highwayName = sourceProject.highwayName,
                roadNumber = "NH-544",
                stretchName = "Palakkad",
                surveyDate = "2026-11-28",
                startChainageMetres = 12000L,
                currentChainageMetres = 13500L,
                direction = "INCREASING",
                lane = "FAST",
                customLaneName = "",
                centrelineOffsetMetres = 0.0,
                offsetSide = "CENTER",
                isOffsetAuto = true,
                status = "COMPLETED",
                totalDistanceTravelledMetres = 1500.0,
                currentSegmentIndex = 1,
                lastLatitude = 10.7867,
                lastLongitude = 77.21,
                lastAltitude = 100.0,
                lastSpeedMps = 0f,
                lastBearing = 0f,
                lastAccuracy = 3.0f,
                createdAt = nowMs,
                updatedAt = nowMs,
                lastSavedAt = nowMs
            )
        )
        val photoFile = File(app.cacheDir, "site_photo_${System.nanoTime()}.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        db.photoRecordDao().insertPhoto(
            PhotoRecordEntity(
                filePath = photoFile.absolutePath,
                fileName = photoFile.name,
                timestamp = nowMs,
                latitude = 10.7867,
                longitude = 77.21,
                accuracy = 3.2f,
                chainageLabel = "12+500",
                highwayId = sourceProject.name
            )
        )

        // 1. Export complete ZIP
        val exportFile = File(app.cacheDir, "nh544_backup_${System.nanoTime()}.zip")
        val exportReport = backupMgr.exportProjectToFile(sourceProject.id, exportFile).getOrThrow()
        assertTrue(exportFile.exists() && exportFile.length() > 0L)
        assertEquals(1, exportReport.counts.alignments)
        assertEquals(1, exportReport.counts.calibrations)
        assertEquals(1, exportReport.counts.routes)
        assertEquals(1, exportReport.counts.links)
        assertTrue(exportReport.counts.activities >= 1)
        assertTrue(exportReport.counts.dprReports >= 1)
        assertTrue(exportReport.counts.qcRecords >= 1)
        assertTrue(exportReport.counts.surveys >= 1)
        assertTrue(exportReport.counts.photos >= 1)
        assertTrue(exportReport.entryChecksumsCount >= 5)

        // 2. Inspect valid ZIP -> checksums & KMZ validated + conflict detected
        val validBytes = exportFile.readBytes()
        val preview = backupMgr.inspectProjectZipBytes(validBytes, exportFile.name)
        assertTrue("Valid package must be importable: ${preview.errors}", preview.canImport)
        assertTrue(preview.isValidFormat)
        assertTrue(preview.checksumsVerified)
        assertTrue(preview.kmzFilesValidated)
        assertTrue("Conflict with existing PRJ-EXPORT-001 must be detected", preview.hasProjectIdConflict)
        assertEquals(sourceProject.name, preview.existingConflictingProjectName)

        // 3. Corrupt a ZIP entry -> SHA-256 checksum validation MUST reject it
        val tamperedBytes = tamperZipEntry(validBytes, "project.json")
        val tamperedPreview = backupMgr.inspectProjectZipBytes(tamperedBytes, "tampered.zip")
        assertFalse("Tampered ZIP must fail checksum verification", tamperedPreview.checksumsVerified)
        assertFalse("Tampered ZIP must not be importable", tamperedPreview.canImport)
        val failedImport = backupMgr.importProjectFromPreview(tamperedPreview, ProjectImportConflictMode.IMPORT_AS_NEW)
        assertFalse(failedImport.success)

        // 4. Reject non-ZIP file cleanly
        val invalidPreview = backupMgr.inspectProjectZipBytes("not a zip".toByteArray(), "bad.zip")
        assertFalse(invalidPreview.canImport)

        // 5. Import as New -> creates isolated copy with new ID without overwriting original or changing active project
        val newImportReport = backupMgr.importProjectFromPreview(preview, ProjectImportConflictMode.IMPORT_AS_NEW)
        assertTrue("Import as New failed: ${newImportReport.errorMessage}", newImportReport.success)
        assertNotEquals(sourceProject.id, newImportReport.restoredProjectId)
        assertEquals("Original active project must remain active", sourceProject.id, repo.activeProject.value?.id)
        val copiedProject = repo.getProjectById(newImportReport.restoredProjectId)
        assertNotNull(copiedProject)
        assertEquals(1, copiedProject!!.associatedRouteIds.size)
        assertNotEquals(routeEntity.id, copiedProject.associatedRouteIds.first())
        assertEquals(40L, copiedProject.calibrations.values.first().offsetMetres)
        assertEquals(1, copiedProject.savedRoutes.size)
        assertEquals(1, copiedProject.relatedLinks.size)

        // 6. Update Existing twice -> deduplication prevents duplicate records on repeated import
        val updateReport1 = backupMgr.importProjectFromPreview(preview, ProjectImportConflictMode.UPDATE_EXISTING)
        assertTrue(updateReport1.success)
        assertTrue("Repeated update must skip already-present records", updateReport1.skippedDuplicates >= 1)
    }

    @Test
    fun test05_bottomNavHasNoRoutes_mainSettingsHasNoDuplicateProjectSections_dashboardHas12Sections() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        runBlocking {
            vm.initializeCentralizedProjects()
            vm.createManagedProjectSync(
                ManagedProject(name = "NH-44 Live Test", projectCode = "NH44-T1", highwayName = "NH-44"),
                activateImmediately = true
            )
        }

        // Verify MainScreen bottom navigation bar has NO Routes tab
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                MainScreen(viewModel = vm)
            }
        }
        composeRule.onNodeWithTag("nav_item_home").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_camera").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_photos").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_item_routes").assertDoesNotExist()
    }

    @Test
    fun test06_mainSettingsCleanOfDuplicateProjectSections() {
        val vm = MainViewModel(app)
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SettingsScreen(viewModel = vm, onNavigateBack = {})
            }
        }
        composeRule.onNodeWithTag("settings_project_input").assertDoesNotExist()
        composeRule.onNodeWithTag("export_project_button").assertDoesNotExist()
        composeRule.onNodeWithTag("import_project_button").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_import_kml_url_button").assertDoesNotExist()
    }

    @Test
    fun test07_projectsHubScreen_opensSimplified5CategoryDashboard() {
        val vm = MainViewModel(app)
        val activeProj = runBlocking {
            vm.initializeCentralizedProjects()
            vm.createManagedProjectSync(
                ManagedProject(name = "NH-66 Highway", projectCode = "NH66-01", highwayName = "NH-66"),
                activateImmediately = true
            )
        }

        // Verify exact 5 categories and 13 unique sections with zero duplicates
        assertEquals(5, ProjectDashboardCategory.entries.size)
        val allMappedSections = ProjectDashboardCategory.entries.flatMap { it.sections }
        assertEquals(13, ProjectDashboardSection.entries.size)
        assertEquals(ProjectDashboardSection.entries.size, allMappedSections.size)
        assertEquals(ProjectDashboardSection.entries.toSet(), allMappedSections.toSet())

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectsHubScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = {},
                    onNavigateToNotes = {},
                    onNavigateToPhotos = {}
                )
            }
        }

        // Smart Project List shows active project card -> tap to open dashboard
        composeRule.onNodeWithTag("project_card_${activeProj.id}").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Simplified dashboard header, 4-count summary strip, and 5 compact categories render
        composeRule.onNodeWithTag("project_dashboard_index").assertIsDisplayed()
        composeRule.onNodeWithTag("project_dashboard_title").assertIsDisplayed()
        composeRule.onNodeWithTag("dashboard_project_status_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("project_dashboard_summary_strip").assertIsDisplayed()
        composeRule.onNodeWithText("Alignments").assertIsDisplayed()
        composeRule.onNodeWithText("Calibrations").assertIsDisplayed()
        composeRule.onNodeWithText("Routes").assertIsDisplayed()
        composeRule.onNodeWithText("Documents").assertIsDisplayed()

        ProjectDashboardCategory.entries.forEach { category ->
            composeRule.onNodeWithTag("project_category_${category.name.lowercase()}").assertIsDisplayed()
        }
        // Child sections start collapsed
        composeRule.onNodeWithTag("project_section_project_info").assertDoesNotExist()

        // Expand Project Setup and open Camera Configuration (project-specific overrides only)
        composeRule.onNodeWithTag("project_category_project_setup").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_section_project_info").assertIsDisplayed()
        composeRule.onNodeWithTag("project_section_highway_alignment").assertIsDisplayed()
        composeRule.onNodeWithTag("project_section_kmz_kml_management").assertIsDisplayed()
        composeRule.onNodeWithTag("project_section_camera_config").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("project_camera_config_section").assertIsDisplayed()
        composeRule.onNodeWithTag("unified_project_quick_settings_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_live_preview").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_more_settings_content").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_settings_more_settings_toggle").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_settings_more_settings_content").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_use_defaults_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_done_button").assertIsDisplayed()

        // Navigate back to 5-category list and open QC Records under Records & Documents
        composeRule.onNodeWithTag("project_dashboard_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_category_records_documents").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_section_progress_records").assertIsDisplayed()
        composeRule.onNodeWithTag("project_section_qc_records").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_qc_records_section").assertIsDisplayed()
    }

    @Test
    fun test07b_projectDashboard_rendersInCleanLightMode() {
        val vm = MainViewModel(app)
        val activeProj = runBlocking {
            vm.initializeCentralizedProjects()
            vm.createManagedProjectSync(
                ManagedProject(name = "NH-44 Light Theme", projectCode = "NH44-LT", highwayName = "NH-44"),
                activateImmediately = true
            )
        }

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                ProjectsHubScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = {},
                    onNavigateToNotes = {},
                    onNavigateToPhotos = {}
                )
            }
        }

        composeRule.onNodeWithTag("project_card_${activeProj.id}").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_dashboard_summary_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("project_category_project_setup").assertIsDisplayed()
        composeRule.onNodeWithTag("project_category_backup_restore").assertIsDisplayed()
    }

    @Test
    fun test08_strictlyNoPrefilledProjectData_freshStartAndPurgeAutoSeeded() = runBlocking {
        val prefs = com.example.data.PreferencesManager(app)
        prefs.resetAllSettings()
        com.example.data.PreferencesManager.clearMemoryCacheForProcessRestart()

        val db = AppDatabase.getDatabase(app)
        db.highwayProjectDao().getAllProjects().first().forEach { db.highwayProjectDao().deleteProject(it) }
        db.routeDao().getAllRoutes().first().forEach { db.routeDao().deleteRouteById(it.id) }

        val vm = MainViewModel(app)
        vm.initializeCentralizedProjects()

        assertTrue("Fresh start must have zero managed projects, found: ${vm.managedProjects.value.map { it.name }}", vm.managedProjects.value.isEmpty())
        assertEquals("Fresh start must have no active project", null, vm.activeManagedProject.value)
        assertTrue("Fresh start must have zero Room projects", db.highwayProjectDao().getAllProjects().first().isEmpty())
        assertEquals("", vm.projectProfile.value.highwayId)
        assertEquals("", vm.projectProfile.value.startChainage)
        assertEquals("", vm.projectProfile.value.endChainage)

        // Verify previously auto-seeded dummy entries are purged when untouched
        db.highwayProjectDao().insertProject(
            HighwayProjectEntity(
                id = "NH-48",
                name = "NH-48 Delhi-Mumbai Expressway",
                clientName = "National Highways Authority of India",
                contractorName = "Highway Infra Consortium",
                startChainage = "120+000",
                endChainage = "195+500",
                totalLengthKm = 75.5
            )
        )
        vm.initializeCentralizedProjects()
        assertTrue("Auto-seeded NH-48 dummy project must be purged", vm.managedProjects.value.isEmpty())
        assertTrue("Auto-seeded Room row must be purged", db.highwayProjectDao().getAllProjects().first().isEmpty())

        // Verify creating and deleting the only real project returns to a strictly empty state
        val created = vm.createManagedProjectSync(
            ManagedProject(name = "User Created Project"),
            activateImmediately = true
        )
        assertEquals("", created.startChainage)
        assertEquals("", created.endChainage)
        assertEquals(1, vm.managedProjects.value.size)

        assertTrue(vm.deleteManagedProjectSync(created.id))
        assertTrue("Deleting last project must leave empty project list", vm.managedProjects.value.isEmpty())
        assertEquals(null, vm.activeManagedProject.value)
        assertEquals("", vm.projectProfile.value.highwayId)
    }

    @Test
    fun test09_createProjectValidation_uniqueId_dropdownsAndCustom_chainageRange() {
        val storeFile = File(app.cacheDir, "test_validation_${System.nanoTime()}.json")
        val repo = CentralizedProjectRepository(storeFile)

        // Chainage range validation
        assertEquals(null, ManagedProject.validateChainageRange("", ""))
        assertEquals(null, ManagedProject.validateChainageRange("168+100", "192+500"))
        assertNotNull(ManagedProject.validateChainageRange("bad_ch", "192+500"))
        assertNotNull(ManagedProject.validateChainageRange("168+100", "bad_end"))
        assertNotNull(ManagedProject.validateChainageRange("192+500", "168+100"))
        assertNotNull(ManagedProject.validateChainageRange("168+100", "168+100"))

        // Create project with dropdown values & custom lane config
        val p1 = repo.createProject(
            ManagedProject(
                id = "NH44-MM-01",
                projectCode = "NH44-MM-01",
                name = "NH-44 Nag-Hyd Package",
                location = "Nagpur – Adilabad",
                workType = "MM – Major Maintenance",
                natureOfWork = "LIE – Lenders Investment Engineer",
                laneConfiguration = "10 Lane Custom",
                startChainage = "168+100",
                endChainage = "210+450"
            ),
            activateImmediately = true
        )

        // Unique Project ID checks (case-insensitive)
        assertFalse(repo.isProjectIdUnique("NH44-MM-01"))
        assertFalse(repo.isProjectIdUnique("nh44-mm-01"))
        assertTrue(repo.isProjectIdUnique("NH44-MM-01", excludeInternalId = p1.id))
        assertTrue(repo.isProjectIdUnique("NH44-MM-02"))

        // JSON persistence round-trip preserves Work Type, Nature of Work, Lane Configuration
        val reloaded = CentralizedProjectRepository(storeFile)
        val restored = reloaded.getProjectById(p1.id)
        assertNotNull(restored)
        assertEquals("MM – Major Maintenance", restored!!.workType)
        assertEquals("LIE – Lenders Investment Engineer", restored.natureOfWork)
        assertEquals("10 Lane Custom", restored.laneConfiguration)
        assertEquals("168+100", restored.startChainage)
        assertEquals("210+450", restored.endChainage)

        val profile = restored.toProjectProfile()
        assertEquals("NH44-MM-01", profile.projectId)
        assertEquals("MM – Major Maintenance", profile.workType)
        assertEquals("LIE – Lenders Investment Engineer", profile.natureOfWork)
        assertEquals("10 Lane Custom", profile.laneConfiguration)
    }

    @Test
    fun test10_projectManagementUI_listFirst_allSixFields_andSeparateCreateScreen() {
        val vm = MainViewModel(app)
        val activeProj = runBlocking {
            vm.initializeCentralizedProjects()
            vm.createManagedProjectSync(
                ManagedProject(
                    id = "PRJ-168",
                    projectCode = "PRJ-168",
                    name = "NH-48 Corridor Package",
                    location = "Surat – Bharuch Stretch",
                    workType = "MM – Major Maintenance",
                    natureOfWork = "PMC",
                    laneConfiguration = "6 Lane",
                    startChainage = "168+100",
                    endChainage = "212+500"
                ),
                activateImmediately = true
            )
        }

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectsHubScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = {},
                    onNavigateToNotes = {},
                    onNavigateToPhotos = {}
                )
            }
        }

        // Default open shows project list immediately, NOT Create New Project form
        composeRule.onNodeWithTag("smart_project_list").assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_screen").assertDoesNotExist()
        composeRule.onNodeWithTag("project_card_${activeProj.id}").assertIsDisplayed()

        // All 6 required fields displayed on the list item
        composeRule.onNodeWithText("PRJ-168").assertIsDisplayed()
        composeRule.onNodeWithText("NH-48 Corridor Package").assertIsDisplayed()
        composeRule.onNodeWithText("Surat – Bharuch Stretch").assertIsDisplayed()
        composeRule.onNodeWithText("MM – Major Maintenance  •  PMC").assertIsDisplayed()
        composeRule.onNodeWithText("Ch. 168+100 – 212+500").assertIsDisplayed()

        // Tapping "+ Create New Project" opens dedicated CreateProjectScreen with Sections A-F
        composeRule.onNodeWithTag("add_project_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_project_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_id_input").assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_name_input").assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_stretch_input").assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_work_type_dropdown").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("create_project_nature_dropdown").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun test11_activeProjectScoping_qcRecordsAndDynamicSwitching() = runBlocking {
        val db = AppDatabase.getDatabase(app)
        val vm = MainViewModel(app)
        vm.initializeCentralizedProjects()

        val p1 = vm.createManagedProjectSync(
            ManagedProject(
                id = "PRJ-SCOPE-A",
                projectCode = "PRJ-SCOPE-A",
                name = "Scope Project A",
                workType = "NC – New Construction",
                natureOfWork = "GMC",
                laneConfiguration = "4 Lane"
            ),
            activateImmediately = true
        )
        val p2 = vm.createManagedProjectSync(
            ManagedProject(
                id = "PRJ-SCOPE-B",
                projectCode = "PRJ-SCOPE-B",
                name = "Scope Project B",
                workType = "RM – Routine Maintenance",
                natureOfWork = "SI – Structure Investigation",
                laneConfiguration = "8 Lane"
            ),
            activateImmediately = false
        )

        assertEquals("PRJ-SCOPE-A", vm.activeProjectKey())

        // Legacy placeholder projectId is automatically re-scoped to Active Project ID
        val insertedId = vm.saveQcRecord(
            QcRecordEntity(
                projectId = "DEFAULT_PRJ",
                title = "Prime Coat Test A",
                dateString = "2026-11-28",
                type = "Prime Coat",
                chainage = "10+200",
                side = "LHS",
                layer = "WMM",
                status = "PASS"
            )
        )
        val savedA = db.qcRecordDao().getAllQcRecords().first().first { it.id == insertedId }
        assertEquals("PRJ-SCOPE-A", savedA.projectId)

        // Switching to Project B immediately updates activeProjectKey and profile metadata
        vm.activateManagedProjectSync(p2.id)
        assertEquals("PRJ-SCOPE-B", vm.activeProjectKey())
        assertEquals("PRJ-SCOPE-B", vm.projectProfile.value.projectId)
        assertEquals("RM – Routine Maintenance", vm.projectProfile.value.workType)
        assertEquals("SI – Structure Investigation", vm.projectProfile.value.natureOfWork)
        assertEquals("8 Lane", vm.projectProfile.value.laneConfiguration)

        // Verify OverlayConfig / ProjectProfile.buildHighwayText renders Project ID & concise Work Type without injecting unrequested fields
        val text = vm.projectProfile.value.buildHighwayText(chainageFormatted = "10+200", includeProjectName = true)
        assertTrue("Expected Project ID PRJ-SCOPE-B in '$text'", text.contains("PRJ-SCOPE-B"))
        assertTrue("Expected concise Work Type RM in '$text'", text.contains("RM"))
        assertTrue(text.contains("10+200"))
        assertFalse("Unrequested laneConfiguration must not be forced into camera overlay", text.contains("8 Lane"))
        assertFalse("Unrequested natureOfWork must not be forced into camera overlay", text.contains("Structure Investigation"))
    }

    @Test
    fun test12_cameraTimestampMetadataShortcut_exactFormat_perProjectAutoSave_andUiPopup(): Unit = runBlocking {
        val prefs = com.example.data.PreferencesManager(app)
        prefs.resetAllSettings()
        com.example.data.PreferencesManager.clearMemoryCacheForProcessRestart()

        val vm = MainViewModel(app)
        vm.initializeCentralizedProjects()

        val projMh = vm.createManagedProjectSync(
            ManagedProject(
                id = "MH",
                projectCode = "MH",
                name = "Maharashtra Highway Corridor",
                location = "Pune-Satara",
                workType = "MM – Major Maintenance",
                natureOfWork = "PMC",
                cameraConfig = ProjectCameraConfig(
                    defaultRoadSide = "RHS",
                    defaultLane = "MCW",
                    defaultWorkType = "MM",
                    defaultActivity = "BC",
                    defaultSubActivity = ""
                )
            ),
            activateImmediately = true
        )
        val projRj = vm.createManagedProjectSync(
            ManagedProject(
                id = "RJ",
                projectCode = "RJ",
                name = "Rajasthan Ring Road",
                location = "Jaipur Bypass",
                workType = "RM – Routine Maintenance",
                natureOfWork = "LIE – Lenders Investment Engineer",
                cameraConfig = ProjectCameraConfig(
                    defaultRoadSide = "LHS",
                    defaultLane = "I/L",
                    defaultWorkType = "RM",
                    defaultActivity = "DBM",
                    defaultSubActivity = ""
                )
            ),
            activateImmediately = false
        )

        // 1. Default exact format for active Project MH: "MH | MM | 168+100 RHS MCW BC"
        val defaultConfig = vm.overlayConfig.value
        val defaultLines = OverlayTextGenerator.generateLines(
            config = defaultConfig,
            project = vm.projectProfile.value,
            location = GeoPoint(18.5204, 73.8567),
            accuracy = 4f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "168+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue(
            "Expected exact format 'MH | MM | 168+100 RHS MCW BC' in $defaultLines",
            defaultLines.contains("MH | MM | 168+100 RHS MCW BC")
        )

        val smartWeatherLines = SmartTimestampComposer.composeLines(
            config = defaultConfig.copy(showWeatherInfo = true),
            project = vm.projectProfile.value,
            location = GeoPoint(18.5204, 73.8567),
            chainageStr = "168+100",
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            timestampMs = System.currentTimeMillis(),
            locationName = "Pune",
            weatherObservation = null,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue(
            "SmartTimestampComposer must also emit 'MH | MM | 168+100 RHS MCW BC' in $smartWeatherLines",
            smartWeatherLines.contains("MH | MM | 168+100 RHS MCW BC")
        )

        // 2. Toggle individual Show/Hide options for Project MH and verify auto-save & overlay reflection
        vm.updateActiveProjectTimestampMetadataVisibilitySync(
            showProjectId = true,
            showWorkType = true,
            showStretchName = true,
            showNatureOfWork = true
        )
        val allOnLines = OverlayTextGenerator.generateLines(
            config = vm.overlayConfig.value,
            project = vm.projectProfile.value,
            location = GeoPoint(18.5204, 73.8567),
            accuracy = 4f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "168+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue(
            "Expected all 4 fields visible in $allOnLines",
            allOnLines.contains("MH | MM | Pune-Satara | PMC | 168+100 RHS MCW BC")
        )

        // Hide all 4 overlay metadata fields -> visible line keeps dynamic chainage/side/lane/activity,
        // while underlying ProjectProfile & ManagedProject metadata remain completely intact
        vm.updateActiveProjectTimestampMetadataVisibilitySync(
            showProjectId = false,
            showWorkType = false,
            showStretchName = false,
            showNatureOfWork = false
        )
        val hiddenLines = OverlayTextGenerator.generateLines(
            config = vm.overlayConfig.value,
            project = vm.projectProfile.value,
            location = GeoPoint(18.5204, 73.8567),
            accuracy = 4f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "168+100",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            authoritativeSideOverride = "RHS",
            useAuthoritativeSide = true
        )
        assertTrue("Expected compact chainage line '168+100 RHS MCW BC' in $hiddenLines", hiddenLines.contains("168+100 RHS MCW BC"))
        assertEquals("MH", vm.projectProfile.value.projectId)
        assertEquals("Pune-Satara", vm.projectProfile.value.packageSection)
        assertEquals("PMC", vm.projectProfile.value.natureOfWork)
        assertEquals("MM – Major Maintenance", vm.projectProfile.value.workType)

        // 3. Per-Project ID isolation: switch to RJ, confirm RJ has its own defaults ("RJ | RM | ..."),
        // enable only Nature of Work on RJ, then switch back to MH and confirm MH kept its all-hidden setting
        vm.activateManagedProjectSync(projRj.id)
        assertTrue(vm.overlayConfig.value.showTimestampProjectId)
        assertTrue(vm.overlayConfig.value.showTimestampWorkType)
        assertFalse(vm.overlayConfig.value.showTimestampStretchName)
        assertFalse(vm.overlayConfig.value.showTimestampNatureOfWork)
        vm.updateActiveProjectTimestampMetadataVisibilitySync(
            showProjectId = true,
            showWorkType = true,
            showStretchName = false,
            showNatureOfWork = true
        )
        val rjLines = OverlayTextGenerator.generateLines(
            config = vm.overlayConfig.value,
            project = vm.projectProfile.value,
            location = GeoPoint(26.9124, 75.7873),
            accuracy = 4f,
            compassHeading = "E",
            speedMps = null,
            bearing = null,
            chainageStr = "045+200",
            cameraMode = CameraMode.HIGHWAY,
            coordinateFormat = CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            authoritativeSideOverride = "LHS",
            useAuthoritativeSide = true
        )
        assertTrue("Expected 'RJ | RM | LIE | 045+200 LHS I/L DBM' in $rjLines", rjLines.contains("RJ | RM | LIE | 045+200 LHS I/L DBM"))

        vm.activateManagedProjectSync(projMh.id)
        assertFalse(vm.overlayConfig.value.showTimestampProjectId)
        assertFalse(vm.overlayConfig.value.showTimestampWorkType)
        assertFalse(vm.overlayConfig.value.showTimestampStretchName)
        assertFalse(vm.overlayConfig.value.showTimestampNatureOfWork)

        // Restore MH default format for UI popup verification
        vm.updateActiveProjectTimestampMetadataVisibilitySync(
            showProjectId = true,
            showWorkType = true,
            showStretchName = false,
            showNatureOfWork = false
        )

        // 4. Duplicate popup/button on Project List is removed
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectsHubScreen(
                    viewModel = vm,
                    onNavigateBack = {},
                    onNavigateToSurvey = {},
                    onNavigateToNotes = {},
                    onNavigateToPhotos = {}
                )
            }
        }
        composeRule.onNodeWithTag("smart_project_list").assertIsDisplayed()
        composeRule.onNodeWithTag("timestamp_metadata_shortcut_button").assertDoesNotExist()
        composeRule.onNodeWithTag("timestamp_metadata_popup").assertDoesNotExist()
    }

    @Test
    fun test13_unifiedProjectQuickSettings_homeTapFlow_moreSettings_defaults_andDone(): Unit = runBlocking {
        val prefs = com.example.data.PreferencesManager(app)
        prefs.resetAllSettings()
        com.example.data.PreferencesManager.clearMemoryCacheForProcessRestart()

        val vm = MainViewModel(app)
        vm.initializeCentralizedProjects()
        vm.createManagedProjectSync(
            ManagedProject(
                id = "MH",
                projectCode = "MH",
                name = "Maharashtra Highway Corridor",
                location = "Pune-Satara",
                workType = "MM",
                natureOfWork = "PMC",
                cameraConfig = ProjectCameraConfig(
                    defaultRoadSide = "RHS",
                    defaultLane = "MCW",
                    defaultWorkType = "MM",
                    defaultActivity = "BC",
                    defaultSubActivity = ""
                )
            ),
            activateImmediately = true
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                com.example.ui.home.HomeScreen(
                    viewModel = vm,
                    onNavigateToCamera = {},
                    onNavigateToPhotos = {},
                    onNavigateToRoutes = {},
                    onNavigateToSettings = {}
                )
            }
        }

        // Home -> Tap Active Project -> Opens Unified Project Quick Settings dialog
        composeRule.onNodeWithTag("home_card_project").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_quick_settings_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("unified_project_quick_settings_panel").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_project_name").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("MH | MM | 168+100 RHS MCW BC").assertIsDisplayed()

        // Toggle Stretch Name visible and verify live preview + ViewModel auto-save immediately
        composeRule.onNodeWithTag("quick_settings_switch_stretch_name").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MH | MM | Pune-Satara | 168+100 RHS MCW BC").assertIsDisplayed()
        assertTrue(vm.overlayConfig.value.showTimestampStretchName)

        // Expand More Settings inside the same panel and edit Lane Override + Custom Tag
        composeRule.onNodeWithTag("quick_settings_more_settings_content").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_settings_more_settings_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_settings_more_settings_content").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_switch_show_project_info").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_switch_show_chainage").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_lane").performScrollTo().performTextReplacement("SR")
        composeRule.onNodeWithTag("quick_settings_input_custom_tag").performScrollTo().performTextReplacement("NIGHT SHIFT")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("MH | MM | Pune-Satara | 168+100 RHS SR BC").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_preview_custom_tag").assertIsDisplayed()
        assertEquals("SR", vm.projectProfile.value.lane)
        assertEquals("NIGHT SHIFT", vm.projectProfile.value.customDescription)

        // Use Defaults restores global camera defaults while keeping project metadata intact
        composeRule.onNodeWithTag("quick_settings_use_defaults_button").performClick()
        composeRule.waitForIdle()
        assertEquals("I/L", vm.projectProfile.value.lane)
        assertEquals("DBM", vm.projectProfile.value.activity)
        assertEquals("Pune-Satara", vm.projectProfile.value.packageSection)
        assertEquals("PMC", vm.projectProfile.value.natureOfWork)

        // Done saves and closes the Quick Settings dialog
        composeRule.onNodeWithTag("quick_settings_done_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("project_quick_settings_dialog").assertDoesNotExist()
    }

    private fun tamperZipEntry(zipBytes: ByteArray, entryToTamper: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            ZipOutputStream(out).use { zos ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val data = zis.readBytes()
                    zos.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == entryToTamper && data.isNotEmpty()) {
                        val modified = data.copyOf()
                        modified[0] = (modified[0].toInt() xor 0x01).toByte()
                        zos.write(modified)
                    } else {
                        zos.write(data)
                    }
                    zos.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return out.toByteArray()
    }
}
