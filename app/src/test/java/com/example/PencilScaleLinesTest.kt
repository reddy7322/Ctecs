package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PencilGuideLines
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleBorder
import com.example.ui.theme.PencilScaleColors
import com.example.ui.theme.PencilScaleDivider
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilSketchFrame
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.PencilTechnicalGrid
import com.example.ui.theme.pencilDialogFrame
import com.example.ui.theme.pencilDraftingSheetBackground
import com.example.ui.theme.pencilNoise
import com.example.ui.theme.rememberPencilScaleColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class PencilScaleLinesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allSixStrokeStylesExistAndNoiseIsDeterministic() {
        val styles = PencilStrokeStyle.entries
        assertEquals(6, styles.size)
        assertTrue(styles.contains(PencilStrokeStyle.FINE_GRAPHITE))
        assertTrue(styles.contains(PencilStrokeStyle.MEDIUM_GRAPHITE))
        assertTrue(styles.contains(PencilStrokeStyle.HEAVY_GRAPHITE))
        assertTrue(styles.contains(PencilStrokeStyle.BROKEN_GRAPHITE))
        assertTrue(styles.contains(PencilStrokeStyle.DOUBLE_PENCIL_STROKE))
        assertTrue(styles.contains(PencilStrokeStyle.LIGHT_SKETCH))

        val n1 = pencilNoise(index = 7, seed = 42)
        val n2 = pencilNoise(index = 7, seed = 42)
        assertEquals(n1, n2, 0.0001f)
        assertTrue(n1 in -1f..1f)
    }

    @Test
    fun lightAndDarkScalePalettesAreDistinct() {
        var lightPalette: PencilScaleColors? = null
        var darkPalette: PencilScaleColors? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art") {
                lightPalette = rememberPencilScaleColors(isDark = false)
            }
            MyApplicationTheme(themeMode = "pencil_art_dark") {
                darkPalette = rememberPencilScaleColors(isDark = true)
            }
        }

        val light = requireNotNull(lightPalette)
        val dark = requireNotNull(darkPalette)
        assertEquals(false, light.isDark)
        assertEquals(true, dark.isDark)
        assertNotEquals(light.heavyOutline, dark.heavyOutline)
        assertNotEquals(light.mediumSeparator, dark.mediumSeparator)
        assertNotEquals(light.labelInk, dark.labelInk)
    }

    @Test
    fun scaleComponentsComposeAndStayInteractiveInPencilArtModes() {
        var clickedCount = 0

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art") {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pencilDraftingSheetBackground(enabled = true, isDarkGraphite = false)
                ) {
                    PencilTechnicalGrid(
                        modifier = Modifier.matchParentSize(),
                        parallaxOffsetY = 24f,
                        showCrossMarks = true,
                        showDiagonalHairlines = true
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        PencilScaleRuler(
                            orientation = PencilRulerOrientation.HORIZONTAL,
                            showLabels = true
                        )
                        PencilScaleRuler(
                            orientation = PencilRulerOrientation.VERTICAL,
                            showLabels = false,
                            modifier = Modifier.height(64.dp)
                        )
                        PencilScaleDivider(
                            style = PencilStrokeStyle.DOUBLE_PENCIL_STROKE,
                            showTicks = true,
                            showEndArrows = true,
                            showCenterMark = true
                        )
                        PencilGuideLines(modifier = Modifier.fillMaxWidth()) {
                            Text("Guide Line Header")
                        }
                        PencilScaleBorder(
                            topTicks = true,
                            bottomTicks = true,
                            startTicks = true,
                            endTicks = true,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = { clickedCount++ },
                                modifier = Modifier.testTag("scale_border_button")
                            ) {
                                Text("Action Inside Border")
                            }
                        }
                        PencilSketchFrame(
                            showRulerHeader = true,
                            showSideRuler = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .pencilDialogFrame()
                        ) {
                            Button(
                                onClick = { clickedCount++ },
                                modifier = Modifier.testTag("sketch_frame_button")
                            ) {
                                Text("Action Inside Frame")
                            }
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("scale_border_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("sketch_frame_button").performScrollTo().performClick()
        assertEquals(2, clickedCount)
    }

    @Test
    @Config(sdk = [33], qualifiers = "w900dp-h1200dp")
    fun scaleComponentsComposeOnTabletDarkGraphite() {
        var clicked = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art_dark") {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pencilDraftingSheetBackground(enabled = true, isDarkGraphite = true)
                ) {
                    PencilTechnicalGrid(modifier = Modifier.matchParentSize())
                    PencilSketchFrame(modifier = Modifier.padding(24.dp)) {
                        Button(
                            onClick = { clicked = true },
                            modifier = Modifier.testTag("tablet_frame_button")
                        ) {
                            Text("Tablet Action")
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("tablet_frame_button").performClick()
        assertTrue(clicked)
    }
}
