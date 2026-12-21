package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.example.model.ManagedProject
import com.example.model.ProjectCameraConfig
import com.example.ui.projects.ProjectQuickSettingsDialog
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h915dp-xxhdpi")
class ProjectConfigPopupTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleProject(): ManagedProject = ManagedProject(
        id = "NH48-P1",
        projectCode = "NH48-P1",
        name = "NH-48 Mumbai Pune Corridor",
        highwayName = "NH-48",
        location = "Lonavala-Khopoli",
        workType = "MM – Major Maintenance",
        natureOfWork = "PMC",
        isActive = true,
        cameraConfig = ProjectCameraConfig(
            showProjectInfo = false,
            showChainage = false,
            showTimestampProjectId = true,
            showTimestampWorkType = true,
            showTimestampStretchName = true,
            showTimestampNatureOfWork = true,
            defaultRoadSide = "RHS",
            defaultLane = "MCW",
            defaultWorkType = "MM",
            defaultActivity = "DBM",
            defaultSubActivity = "Binder Course",
            customDescription = "KEEP_HIDDEN_TAG",
            separator = " / "
        )
    )

    @Test
    fun compactPopup_displaysOnly8EssentialFields_inTwoColumnLayout_withoutMoreSettings() {
        val project = sampleProject()
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectQuickSettingsDialog(
                    project = project,
                    onAutoSave = { _, _ -> },
                    onUseDefaults = {},
                    onDone = {},
                    onOpenAllProjects = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("project_quick_settings_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_project_id").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_work_type").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_stretch_name").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_nature_of_work").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_road_side_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_lane").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_activity").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_input_sub_activity").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_use_defaults_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_done_button").assertIsDisplayed()

        // More Settings and legacy extra controls must not appear in the popup
        composeRule.onNodeWithTag("quick_settings_more_settings_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_settings_more_settings_content").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_settings_input_separator").assertDoesNotExist()
        composeRule.onNodeWithTag("quick_settings_switch_stretch_name").assertDoesNotExist()

        // Verify 2-column side-by-side placement
        val projectIdBounds = composeRule.onNodeWithTag("quick_settings_input_project_id").getUnclippedBoundsInRoot()
        val workTypeBounds = composeRule.onNodeWithTag("quick_settings_input_work_type").getUnclippedBoundsInRoot()
        assertTrue("Project ID should be to the left of Work Type", projectIdBounds.right <= workTypeBounds.left)
        assertEquals(projectIdBounds.top.value, workTypeBounds.top.value, 2f)

        val stretchBounds = composeRule.onNodeWithTag("quick_settings_input_stretch_name").getUnclippedBoundsInRoot()
        val natureBounds = composeRule.onNodeWithTag("quick_settings_input_nature_of_work").getUnclippedBoundsInRoot()
        assertTrue("Stretch Name should be to the left of Nature of Work", stretchBounds.right <= natureBounds.left)

        val laneBounds = composeRule.onNodeWithTag("quick_settings_input_lane").getUnclippedBoundsInRoot()
        val activityBounds = composeRule.onNodeWithTag("quick_settings_input_activity").getUnclippedBoundsInRoot()
        assertTrue("Lane should be to the left of Activity", laneBounds.right <= activityBounds.left)
        assertEquals(laneBounds.top.value, activityBounds.top.value, 2f)

        // Verify all 5 Road Side segments sit on a single horizontal row without overlap
        val sides = listOf("rhs", "lhs", "bhs", "median", "none").map {
            composeRule.onNodeWithTag("quick_settings_side_$it").assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        for (i in 0 until sides.lastIndex) {
            assertTrue("Road Side segments must sit horizontally side-by-side", sides[i].right <= sides[i + 1].left + androidx.compose.ui.unit.Dp(0.5f))
            assertEquals("Road Side segments must align on one row", sides[i].top.value, sides[i + 1].top.value, 2f)
        }
    }

    @Test
    fun compactPopup_dropdownsSearchableActivityRoadSideAndPreservedHiddenConfig() {
        val project = sampleProject()
        var lastAutoSaved: ManagedProject? = null
        var lastRoadSideChanged = false
        var doneProject: ManagedProject? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectQuickSettingsDialog(
                    project = project,
                    onAutoSave = { updated, rsChanged ->
                        lastAutoSaved = updated
                        lastRoadSideChanged = rsChanged
                    },
                    onUseDefaults = {},
                    onDone = { doneProject = it },
                    onOpenAllProjects = {},
                    onDismiss = {}
                )
            }
        }

        // Work Type dropdown updates dependent cameraConfig.defaultWorkType via shortWorkTypeTag
        composeRule.onNodeWithTag("quick_settings_input_work_type").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NC – New Construction").performClick()
        composeRule.waitForIdle()
        assertEquals("NC – New Construction", lastAutoSaved?.workType)
        assertEquals("NC", lastAutoSaved?.cameraConfig?.defaultWorkType)

        // Nature of Work dropdown
        composeRule.onNodeWithTag("quick_settings_input_nature_of_work").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GMC").performClick()
        composeRule.waitForIdle()
        assertEquals("GMC", lastAutoSaved?.natureOfWork)

        // Road Side segmented selector emits roadSideChanged = true
        composeRule.onNodeWithTag("quick_settings_side_median").performClick()
        composeRule.waitForIdle()
        assertEquals("MEDIAN", lastAutoSaved?.cameraConfig?.defaultRoadSide)
        assertTrue(lastRoadSideChanged)

        // Lane dropdown
        composeRule.onNodeWithTag("quick_settings_input_lane").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Service Rd").performClick()
        composeRule.waitForIdle()
        assertEquals("Service Rd", lastAutoSaved?.cameraConfig?.defaultLane)

        // Searchable Activity picker
        composeRule.onNodeWithTag("quick_settings_input_activity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_settings_activity_picker").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_activity_search").performTextInput("Mill")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Milling").performClick()
        composeRule.waitForIdle()
        assertEquals("Milling", lastAutoSaved?.cameraConfig?.defaultActivity)

        // Direct borderless Stretch Name & Sub-Activity input
        composeRule.onNodeWithTag("quick_settings_input_stretch_name").performTextReplacement("Expressway Bypass")
        composeRule.onNodeWithTag("quick_settings_input_sub_activity").performTextReplacement("Box Cell 2")
        composeRule.waitForIdle()

        // Done preserves hidden cameraConfig fields untouched
        composeRule.onNodeWithTag("quick_settings_done_button").performClick()
        composeRule.waitForIdle()
        assertNotNull(doneProject)
        assertEquals("Expressway Bypass", doneProject?.location)
        assertEquals("Box Cell 2", doneProject?.cameraConfig?.defaultSubActivity)
        assertEquals("MEDIAN", doneProject?.cameraConfig?.defaultRoadSide)
        assertFalse(doneProject!!.cameraConfig.showProjectInfo)
        assertFalse(doneProject!!.cameraConfig.showChainage)
        assertTrue(doneProject!!.cameraConfig.showTimestampStretchName)
        assertEquals("KEEP_HIDDEN_TAG", doneProject!!.cameraConfig.customDescription)
        assertEquals(" / ", doneProject!!.cameraConfig.separator)
    }

    @Test
    fun compactPopup_customProjectIdValidationAndUseDefaults() {
        val project = sampleProject()
        var doneProject: ManagedProject? = null
        var defaultsProject: ManagedProject? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                ProjectQuickSettingsDialog(
                    project = project,
                    isProjectIdAvailable = { candidate -> !candidate.equals("TAKEN-99", ignoreCase = true) },
                    onAutoSave = { _, _ -> },
                    onUseDefaults = { defaultsProject = it },
                    onDone = { doneProject = it },
                    onOpenAllProjects = {},
                    onDismiss = {}
                )
            }
        }

        // Switch Project ID to custom manual input and enter duplicate ID
        composeRule.onNodeWithTag("quick_settings_input_project_id").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Custom…").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_settings_custom_project_id").performTextReplacement("TAKEN-99")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_settings_validation_error").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_done_button").performClick()
        composeRule.waitForIdle()
        assertNull("Done must be blocked while duplicate Project ID error is active", doneProject)

        // Fix custom Project ID -> Done succeeds
        composeRule.onNodeWithTag("quick_settings_custom_project_id").performTextReplacement("NH48-NEW")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_settings_validation_error").assertDoesNotExist()

        // Use Defaults resets Road Side, Lane, and Activity to NONE while preserving custom Project ID
        composeRule.onNodeWithTag("quick_settings_use_defaults_button").performClick()
        composeRule.waitForIdle()
        assertNotNull(defaultsProject)
        assertEquals("NH48-NEW", defaultsProject?.projectCode)
        assertEquals("NONE", defaultsProject?.cameraConfig?.defaultRoadSide)
        assertEquals("NONE", defaultsProject?.cameraConfig?.defaultLane)
        assertEquals("NONE", defaultsProject?.cameraConfig?.defaultActivity)

        composeRule.onNodeWithTag("quick_settings_done_button").performClick()
        composeRule.waitForIdle()
        assertEquals("NH48-NEW", doneProject?.projectCode)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultRoadSide)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultLane)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultActivity)
    }

    @Test
    fun newProjectDefaults_areNone_andSaveAndOmitFromTimestampMetadata() {
        val newProject = ManagedProject(
            id = "NH99-NEW",
            projectCode = "NH99-NEW",
            name = "New Test Corridor",
            workType = "MM – Major Maintenance",
            natureOfWork = "PMC"
        )
        assertEquals("NONE", newProject.cameraConfig.defaultRoadSide)
        assertEquals("NONE", newProject.cameraConfig.defaultLane)
        assertEquals("NONE", newProject.cameraConfig.defaultActivity)

        var doneProject: ManagedProject? = null
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectQuickSettingsDialog(
                    project = newProject,
                    onAutoSave = { _, _ -> },
                    onUseDefaults = {},
                    onDone = { doneProject = it },
                    onOpenAllProjects = {},
                    onDismiss = {}
                )
            }
        }

        // Initial popup displays NONE for Lane and Activity and allows saving with all three NONE
        composeRule.onNodeWithTag("quick_settings_done_button").performClick()
        composeRule.waitForIdle()
        assertNotNull(doneProject)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultRoadSide)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultLane)
        assertEquals("NONE", doneProject?.cameraConfig?.defaultActivity)

        // Timestamp/metadata generation omits NONE values cleanly
        val profile = doneProject!!.toProjectProfile()
        assertEquals(com.example.model.RoadSide.NONE, profile.roadSide)
        assertFalse(profile.hasActiveLane())
        assertFalse(profile.hasActiveActivity())
        val text = profile.buildHighwayText(chainageFormatted = "120+500")
        assertFalse("NONE must not appear in timestamp metadata: $text", text.contains("NONE", ignoreCase = true))
        assertTrue(text.contains("120+500"))

        // Existing saved JSON values remain preserved; missing keys default to NONE
        val preserved = ProjectCameraConfig.fromJson(
            ProjectCameraConfig(
                defaultRoadSide = "LHS",
                defaultLane = "MCW",
                defaultActivity = "BC"
            ).toJson()
        )
        assertEquals("LHS", preserved.defaultRoadSide)
        assertEquals("MCW", preserved.defaultLane)
        assertEquals("BC", preserved.defaultActivity)

        val missingKeys = ProjectCameraConfig.fromJson(org.json.JSONObject("{}"))
        assertEquals("NONE", missingKeys.defaultRoadSide)
        assertEquals("NONE", missingKeys.defaultLane)
        assertEquals("NONE", missingKeys.defaultActivity)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w260dp-h640dp-xxhdpi")
    fun compactPopup_narrowScreen_stacksCleanlyWithoutClipping() {
        val project = sampleProject()
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ProjectQuickSettingsDialog(
                    project = project,
                    onAutoSave = { _, _ -> },
                    onUseDefaults = {},
                    onDone = {},
                    onOpenAllProjects = {},
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("project_quick_settings_dialog").assertIsDisplayed()
        val projectIdBounds = composeRule.onNodeWithTag("quick_settings_input_project_id").getUnclippedBoundsInRoot()
        val workTypeBounds = composeRule.onNodeWithTag("quick_settings_input_work_type").getUnclippedBoundsInRoot()
        assertTrue("On very narrow widths, paired fields stack cleanly", workTypeBounds.top >= projectIdBounds.bottom)
        composeRule.onNodeWithTag("quick_settings_use_defaults_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_settings_done_button").assertIsDisplayed()
    }
}
