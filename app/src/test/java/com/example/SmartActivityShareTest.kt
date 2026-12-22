package com.example

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.SmartActivityEntity
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.ManagedProject
import com.example.model.MatchConfidence
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.ui.MainViewModel
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.ActivityShareCategory
import com.example.ui.tools.ShareDispatchResult
import com.example.ui.tools.SmartActivityShareGenerator
import com.example.ui.tools.SmartActivityShareHelper
import com.example.ui.tools.SmartActivityShareInput
import com.example.ui.tools.SmartHighwayToolsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SmartActivityShareTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleProject(): ManagedProject = ManagedProject(
        id = "MH-01",
        projectCode = "MH",
        name = "MH Corridor",
        location = "Bypass Stretch",
        workType = "MM – Major Maintenance",
        natureOfWork = "PMC",
        isActive = true,
        cameraConfig = ProjectCameraConfig(
            defaultRoadSide = "LHS",
            defaultLane = "O/L",
            defaultActivity = "DBM Laying"
        )
    )

    @Test
    fun generator_createsTailoredMessagesPerActivityCategory() {
        val project = sampleProject()
        val profile = project.toProjectProfile()
        val gps = LocationState(
            point = GeoPoint(19.12345, 72.98765),
            accuracy = 4f,
            status = LocationStatus.READY,
            lastFixTime = 1000L
        )

        // 1. DBM Laying
        val dbmRecord = SmartActivityEntity(
            id = 1L,
            projectId = project.id,
            projectName = project.name,
            dateString = "2026-12-21",
            timestamp = 1_766_300_000_000L,
            activityLayer = "DBM Laying",
            side = "LHS",
            roadSection = "O/L",
            fromChainage = "142+100",
            toChainage = "142+300",
            completedLengthM = 200.0,
            widthM = 4.30,
            thicknessMm = 40.0,
            siteObservations = "Proper compaction achieved"
        )
        val dbmPreview = SmartActivityShareGenerator.generate(
            SmartActivityShareInput(project, profile, activityRecord = dbmRecord, locationState = gps, locationName = "NH-48 Site")
        )
        assertEquals(ActivityShareCategory.DBM_LAYING, dbmPreview.category)
        assertTrue(dbmPreview.message.contains("HIGHWAY WORK UPDATE – DBM LAYING"))
        assertTrue(dbmPreview.message.contains("Project: MH"))
        assertTrue(dbmPreview.message.contains("Work Type: MM – Major Maintenance"))
        assertTrue(dbmPreview.message.contains("Nature of Work: PMC"))
        assertTrue(dbmPreview.message.contains("Chainage: 142+100 to 142+300"))
        assertTrue(dbmPreview.message.contains("Length: 200 m"))
        assertTrue(dbmPreview.message.contains("Width: 4.30 m"))
        assertTrue(dbmPreview.message.contains("Thickness: 40 mm"))
        assertTrue(dbmPreview.message.contains("Observations: Proper compaction achieved"))
        assertTrue(dbmPreview.message.contains("19.12345, 72.98765"))
        assertTrue(dbmPreview.message.contains("CTECS – Highway Activity Report"))

        // 2. BC Laying includes quantity
        val bcRecord = dbmRecord.copy(
            id = 2L,
            activityLayer = "BC Laying",
            quantity = 185.5,
            unit = "MT",
            thicknessMm = 30.0
        )
        val bcPreview = SmartActivityShareGenerator.generate(
            SmartActivityShareInput(project, profile, activityRecord = bcRecord, includeGps = false)
        )
        assertEquals(ActivityShareCategory.BC_LAYING, bcPreview.category)
        assertTrue(bcPreview.message.contains("Quantity: 185.5 MT"))
        assertFalse("GPS must be omitted when includeGps=false", bcPreview.message.contains("GPS:"))

        // 3. Milling uses Chainage Range & Milling Depth
        val millingRecord = dbmRecord.copy(
            id = 3L,
            activityLayer = "Milling",
            workDescription = "Surface scarification completed",
            thicknessMm = 50.0
        )
        val millingPreview = SmartActivityShareGenerator.generate(
            SmartActivityShareInput(project, profile, activityRecord = millingRecord)
        )
        assertEquals(ActivityShareCategory.MILLING, millingPreview.category)
        assertTrue(millingPreview.message.contains("Chainage Range: 142+100 to 142+300"))
        assertTrue(millingPreview.message.contains("Milling Details: Surface scarification completed"))
        assertTrue(millingPreview.message.contains("Milling Depth: 50 mm"))

        // 4. Glass Grid
        val ggPreview = SmartActivityShareGenerator.generate(
            SmartActivityShareInput(project, profile, activityOverride = "Glass Grid")
        )
        assertEquals(ActivityShareCategory.GLASS_GRID, ggPreview.category)
        assertTrue(ggPreview.message.contains("Activity: Glass Grid"))
        // No fabricated measurements when no record exists
        assertFalse(ggPreview.message.contains("Length:"))
        assertFalse(ggPreview.message.contains("Width:"))
        assertFalse(ggPreview.message.contains("Thickness:"))
    }

    @Test
    fun generator_strictlyOmitsNoneEmptyNullUndefinedAndZeroValues() {
        val sparseProject = ManagedProject(
            id = "PRJ-X",
            projectCode = "PRJ-X",
            name = "PRJ-X",
            workType = "",
            natureOfWork = "null",
            location = "undefined",
            cameraConfig = ProjectCameraConfig(
                defaultRoadSide = "NONE",
                defaultLane = "NONE",
                defaultActivity = "NONE"
            )
        )
        val profile = ProjectProfile(
            projectId = "PRJ-X",
            highwayId = "PRJ-X",
            roadSide = RoadSide.NONE,
            lane = "NONE",
            activity = "NONE"
        )
        val match = ChainageMatchResult(
            chainage = Chainage.fromMetres(105_250L),
            source = ChainageSource.KMZ,
            confidence = MatchConfidence.HIGH
        )
        val preview = SmartActivityShareGenerator.generate(
            SmartActivityShareInput(
                managedProject = sparseProject,
                projectProfile = profile,
                liveMatchResult = match,
                includeGps = false
            )
        )
        assertFalse(preview.message.contains("Road Side:"))
        assertFalse(preview.message.contains("Lane:"))
        assertFalse(preview.message.contains("Activity:"))
        assertFalse(preview.message.contains("NONE"))
        assertFalse(preview.message.contains("null", ignoreCase = true))
        assertFalse(preview.message.contains("undefined", ignoreCase = true))
        assertFalse(preview.message.contains("Work Type:"))
        assertFalse(preview.message.contains("Stretch:"))
        assertFalse(preview.message.contains("Nature of Work:"))
        assertTrue(preview.message.contains("Chainage: 105+250"))
    }

    @Test
    fun shareHelper_copyIntentAndWhatsAppFallbackWorkSafely() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val text = "HIGHWAY WORK UPDATE\nProject: MH\nCTECS – Highway Activity Report"

        assertTrue(SmartActivityShareHelper.copyToClipboard(app, text))
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals(text, clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        val shareIntent = SmartActivityShareHelper.buildShareIntent(text, "Highway Work Update – MH")
        assertEquals(Intent.ACTION_SEND, shareIntent.action)
        assertEquals("text/plain", shareIntent.type)
        assertEquals(text, shareIntent.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("Highway Work Update – MH", shareIntent.getStringExtra(Intent.EXTRA_SUBJECT))

        val waIntent = SmartActivityShareHelper.buildWhatsAppIntent(text, "com.whatsapp")
        assertEquals("com.whatsapp", waIntent.`package`)
        assertEquals(text, waIntent.getStringExtra(Intent.EXTRA_TEXT))

        // On Robolectric (WhatsApp not installed), falls back safely without throwing
        val result = SmartActivityShareHelper.shareViaWhatsAppOrFallback(app, text, "Highway Work Update – MH")
        assertNotNull(result)
        assertTrue(
            result == ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK ||
                result == ShareDispatchResult.FAILED_NO_APP
        )
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-port")
    fun toolsShareButton_opensPreview_editRegenerateCopyAndBackWork_inPortrait() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        // Share button appears in Highway Tools header
        composeRule.onNodeWithTag("tools_share_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("smart_activity_share_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_message_editor").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_copy_button").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_native_button").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_whatsapp_button").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_more_apps_button").assertIsDisplayed()

        // Edit message and verify Copy puts edited text in clipboard
        composeRule.onNodeWithTag("smart_share_message_editor").performTextReplacement("Custom edited site report")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("smart_share_copy_button").performClick()
        composeRule.waitForIdle()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("Custom edited site report", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Regenerate rebuilds the message from current project data
        composeRule.onNodeWithTag("smart_share_regenerate_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("smart_share_copy_button").performClick()
        composeRule.waitForIdle()
        val regenerated = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(regenerated.contains("HIGHWAY WORK UPDATE"))
        assertTrue(regenerated.contains("CTECS – Highway Activity Report"))

        // Back button returns cleanly to Highway Tools
        composeRule.onNodeWithTag("tools_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tools_share_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun smartShareScreen_rendersTwoPaneCleanlyInLandscape() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = MainViewModel(app)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SmartHighwayToolsScreen(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tools_share_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("smart_activity_share_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_message_editor").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_copy_button").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_share_whatsapp_button").assertIsDisplayed()
    }
}
