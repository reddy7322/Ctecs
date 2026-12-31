package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PencilActionChip
import com.example.ui.theme.PencilArtActionIcons
import com.example.ui.theme.PencilArtToolIcons
import com.example.ui.theme.PencilCheckbox
import com.example.ui.theme.PencilDropdown
import com.example.ui.theme.PencilIconButton
import com.example.ui.theme.PencilOutlinedButton
import com.example.ui.theme.PencilPrimaryButton
import com.example.ui.theme.PencilQuickToolCard
import com.example.ui.theme.PencilRadioButton
import com.example.ui.theme.PencilResultCard
import com.example.ui.theme.PencilSearchField
import com.example.ui.theme.PencilSecondaryButton
import com.example.ui.theme.PencilSectionPanel
import com.example.ui.theme.PencilSwitch
import com.example.ui.theme.PencilTextButton
import com.example.ui.theme.PencilToolCard
import com.example.ui.theme.pencilIconForMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class EngineeringPencilArtToolsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val all33ToolIds = listOf(
        // Quick Access (8)
        "kmz_kml_converter",
        "survey",
        "notes",
        "simple_calculator",
        "scientific_calculator",
        "animated_smart_compass",
        "camera_tools",
        "chainage_alarm",
        // Highway Tools (25)
        "chainage_calc",
        "distance_gradient_calc",
        "curve_calc",
        "level_calc",
        "area_calc",
        "volume_calc",
        "earthwork_eng",
        "pavement_layers",
        "tack_coat_test",
        "prime_coat_test",
        "concrete_calc",
        "steel_calc",
        "joint_calc",
        "drainage_culverts",
        "soil_lab_tests",
        "aggregate_tests",
        "bitumen_tests",
        "asphalt_plant_qc",
        "safety_inspection",
        "qc_register",
        "road_furniture",
        "equipment_prod",
        "unit_converter",
        "site_utilities",
        "standards_library"
    )

    @Test
    fun all33ToolsMapToBespokePencilArtToolIcons() {
        val names = all33ToolIds.map { id ->
            val icon = PencilArtToolIcons.iconForToolId(id)
            assertNotNull("Expected custom icon for $id", icon)
            assertTrue(
                "Icon for $id should be bespoke PT_ graphite vector, got ${icon.name}",
                icon.name.startsWith("PT_")
            )
            icon.name
        }
        assertEquals(33, names.size)
        assertTrue(
            "Expected at least 30 unique bespoke tool icons, got ${names.toSet().size}",
            names.toSet().size >= 30
        )
    }

    @Test
    fun materialIconsMapToCustomGraphiteVectors() {
        val sample = listOf(
            Icons.AutoMirrored.Filled.ArrowBack,
            Icons.Default.Search,
            Icons.Default.Add,
            Icons.Default.Edit,
            Icons.Default.Delete,
            Icons.Default.Save,
            Icons.Default.Share,
            Icons.Default.ContentCopy,
            Icons.Default.Refresh,
            Icons.Default.CheckCircle,
            Icons.Default.Warning,
            Icons.Default.MenuBook,
            Icons.Default.Calculate,
            Icons.Default.Explore,
            Icons.Default.CameraAlt,
            Icons.Default.Alarm,
            Icons.Default.Straighten
        )
        sample.forEach { materialIcon ->
            val mapped = pencilIconForMaterial(materialIcon)
            assertTrue(
                "Expected ${materialIcon.name} to map to custom graphite vector (P_/PT_/Pencil), got ${mapped.name}",
                mapped.name.startsWith("P_") || mapped.name.startsWith("PT_") || mapped.name.startsWith("Pencil")
            )
        }
    }

    @Test
    fun pencilArtButtonsCardsAndInputsWorkInLightAndDarkGraphite() {
        var primaryClicks = 0
        var secondaryClicks = 0
        var outlinedClicks = 0
        var textClicks = 0
        var iconClicks = 0
        var chipSelected by mutableStateOf(false)
        var checked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var switched by mutableStateOf(false)
        var query by mutableStateOf("")
        var themeMode by mutableStateOf("pencil_art")

        composeTestRule.setContent {
            MyApplicationTheme(themeMode = themeMode) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    PencilSectionPanel(title = "Drafting Panel", subtitle = "MoRTH Section 300") {
                        PencilPrimaryButton(
                            text = "Save Entry",
                            icon = PencilArtActionIcons.Save,
                            onClick = { primaryClicks++ },
                            modifier = Modifier.testTag("p_primary")
                        )
                        PencilSecondaryButton(
                            text = "Reset",
                            onClick = { secondaryClicks++ },
                            modifier = Modifier.testTag("p_secondary")
                        )
                        PencilOutlinedButton(
                            text = "Export",
                            onClick = { outlinedClicks++ },
                            modifier = Modifier.testTag("p_outlined")
                        )
                        PencilTextButton(
                            text = "Clear",
                            onClick = { textClicks++ },
                            modifier = Modifier.testTag("p_text")
                        )
                        PencilIconButton(
                            icon = PencilArtActionIcons.Refresh,
                            contentDescription = "Refresh",
                            onClick = { iconClicks++ },
                            modifier = Modifier.testTag("p_icon")
                        )
                        PencilActionChip(
                            label = "LHS",
                            selected = chipSelected,
                            onClick = { chipSelected = !chipSelected },
                            modifier = Modifier.testTag("p_chip")
                        )
                        PencilQuickToolCard(
                            title = "Survey",
                            icon = PencilArtToolIcons.SurveyTool,
                            accentColor = Color(0xFF3E6650),
                            onClick = {},
                            modifier = Modifier.testTag("p_quick")
                        )
                        PencilToolCard(
                            title = "Curve Calculator",
                            icon = PencilArtToolIcons.iconForToolId("curve_calc"),
                            accentColor = Color(0xFF4F5D75),
                            onClick = {},
                            modifier = Modifier.testTag("p_tool")
                        )
                        PencilResultCard {
                            Text("Result: 120.5 m³")
                        }
                        PencilSearchField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = "Search",
                            modifier = Modifier.testTag("p_search")
                        )
                        PencilCheckbox(
                            checked = checked,
                            onCheckedChange = { checked = it },
                            label = "Verified",
                            modifier = Modifier.testTag("p_check")
                        )
                        PencilRadioButton(
                            selected = radioSelected,
                            onClick = { radioSelected = true },
                            label = "Circular",
                            modifier = Modifier.testTag("p_radio")
                        )
                        PencilSwitch(
                            checked = switched,
                            onCheckedChange = { switched = it },
                            modifier = Modifier.testTag("p_switch")
                        )
                        PencilDropdown(
                            label = "Grade",
                            options = listOf("M20", "M25"),
                            selectedOption = "M25",
                            onOptionSelected = {}
                        )
                    }
                }
            }
        }

        // Light Ivory Paper assertions & interactions
        composeTestRule.onNodeWithText("Drafting Panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("p_primary").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_secondary").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_outlined").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_text").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_icon").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_chip").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_check").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_radio").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_switch").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("p_search").performScrollTo().performTextInput("BC")

        composeTestRule.runOnIdle {
            assertEquals(1, primaryClicks)
            assertEquals(1, secondaryClicks)
            assertEquals(1, outlinedClicks)
            assertEquals(1, textClicks)
            assertEquals(1, iconClicks)
            assertTrue(chipSelected)
            assertTrue(checked)
            assertTrue(radioSelected)
            assertTrue(switched)
            assertEquals("BC", query)
        }

        // Switch to Dark Graphite theme and verify clean recomposition
        composeTestRule.runOnUiThread { themeMode = "pencil_art_dark" }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Drafting Panel").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Result: 120.5 m³").performScrollTo().assertIsDisplayed()
    }
}
