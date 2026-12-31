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
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PencilEngineeringGrid
import com.example.ui.theme.PencilGraphiteTexture
import com.example.ui.theme.PencilHorizontalRuledLines
import com.example.ui.theme.PencilNotebookBackground
import com.example.ui.theme.PencilNotebookPalette
import com.example.ui.theme.PencilNotebookPaper
import com.example.ui.theme.PencilNotebookTextureCache
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilRulerScale
import com.example.ui.theme.PencilSketchCard
import com.example.ui.theme.PencilSketchDivider
import com.example.ui.theme.PencilVerticalMarginLine
import com.example.ui.theme.rememberPencilNotebookPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class PencilNotebookPaperTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun textureCacheReusesBitmapPerMode() {
        val lightA = PencilNotebookTextureCache.getTile(isDark = false)
        val lightB = PencilNotebookTextureCache.getTile(isDark = false)
        val darkA = PencilNotebookTextureCache.getTile(isDark = true)
        val darkB = PencilNotebookTextureCache.getTile(isDark = true)

        assertSame(lightA, lightB)
        assertSame(darkA, darkB)
        assertNotEquals(lightA, darkA)
        assertTrue(lightA.width > 0 && lightA.height > 0)
        assertTrue(darkA.width > 0 && darkA.height > 0)
    }

    @Test
    fun lightAndDarkNotebookPalettesStayIsolatedFromConventionalThemes() {
        var lightNotebook: PencilNotebookPalette? = null
        var darkNotebook: PencilNotebookPalette? = null
        var conventionalLightIsPencil = true
        var conventionalDarkIsPencil = true

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art") {
                lightNotebook = rememberPencilNotebookPalette(isDark = false)
            }
            MyApplicationTheme(themeMode = "pencil_art_dark") {
                darkNotebook = rememberPencilNotebookPalette(isDark = true)
            }
            MyApplicationTheme(themeMode = "light") {
                conventionalLightIsPencil = CtecsTheme.colors.isPencilArt
            }
            MyApplicationTheme(themeMode = "dark") {
                conventionalDarkIsPencil = CtecsTheme.colors.isPencilArt
            }
        }

        val light = requireNotNull(lightNotebook)
        val dark = requireNotNull(darkNotebook)
        assertFalse(light.isDark)
        assertTrue(dark.isDark)
        assertNotEquals(light.paperBase, dark.paperBase)
        assertNotEquals(light.ruledLineBlueGrey, dark.ruledLineBlueGrey)
        assertNotEquals(light.marginLineColor, dark.marginLineColor)
        assertFalse(conventionalLightIsPencil)
        assertFalse(conventionalDarkIsPencil)
    }

    @Test
    fun allNotebookComponentsComposeAndRemainInteractive() {
        var clickCount = 0

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art") {
                PencilNotebookBackground(
                    modifier = Modifier.fillMaxSize(),
                    enabled = true,
                    isDark = false,
                    parallaxOffsetY = 16f
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(36.dp)) {
                            PencilGraphiteTexture(modifier = Modifier.matchParentSize())
                            PencilEngineeringGrid(modifier = Modifier.matchParentSize())
                            PencilHorizontalRuledLines(modifier = Modifier.matchParentSize())
                            PencilVerticalMarginLine(modifier = Modifier.matchParentSize())
                        }
                        PencilRulerScale(
                            orientation = PencilRulerOrientation.HORIZONTAL,
                            showLabels = true
                        )
                        PencilSketchDivider(showTicks = true, showEndArrows = true)
                        PencilNotebookPaper(modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { clickCount++ },
                                modifier = Modifier.testTag("notebook_paper_button")
                            ) {
                                Text("Paper Action")
                            }
                        }
                        PencilSketchCard(
                            modifier = Modifier.fillMaxWidth().testTag("sketch_card_button"),
                            onClick = { clickCount++ }
                        ) {
                            Text("Sketch Card")
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("notebook_paper_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("sketch_card_button").performScrollTo().performClick()
        assertEquals(2, clickCount)
    }

    @Test
    @Config(sdk = [33], qualifiers = "w900dp-h1200dp")
    fun notebookBackgroundRendersCleanlyOnTabletDarkMode() {
        var clicked = false

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art_dark") {
                PencilNotebookBackground(
                    modifier = Modifier.fillMaxSize(),
                    enabled = true,
                    isDark = true
                ) {
                    PencilSketchCard(
                        modifier = Modifier.padding(24.dp).testTag("tablet_notebook_card"),
                        onClick = { clicked = true }
                    ) {
                        Text("Dark Graphite Notebook Tablet")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("tablet_notebook_card").performClick()
        assertTrue(clicked)
    }
}
