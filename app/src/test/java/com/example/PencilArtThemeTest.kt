package com.example

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.ui.MainViewModel
import com.example.ui.home.HomeScreen
import com.example.ui.map.MapThemeConfig
import com.example.ui.settings.MinimalistThemeSelectorBar
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.PencilArtDarkCtecsColorTokens
import com.example.ui.theme.PencilArtLightCtecsColorTokens
import com.example.ui.theme.PencilCalibrationGreen
import com.example.ui.theme.PencilGraphite
import com.example.ui.theme.PencilLightGraphite
import com.example.ui.theme.PencilNavigationBlue
import com.example.ui.theme.PencilPaperIvory
import com.example.ui.theme.PencilPaperTextureCache
import com.example.ui.theme.PencilSketchOrange
import com.example.ui.theme.PencilSoftWhite
import com.example.ui.theme.PencilGrey
import com.example.ui.theme.isAppDarkTheme
import com.example.ui.theme.isAppPencilArtTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class PencilArtThemeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun pencilArtPalette_matchesExactSpecificationHexValues() {
        assertEquals(Color(0xFFF7F3EA), PencilPaperIvory)
        assertEquals(Color(0xFFFFFDF8), PencilSoftWhite)
        assertEquals(Color(0xFF343434), PencilGraphite)
        assertEquals(Color(0xFF77736D), PencilGrey)
        assertEquals(Color(0xFFC8C1B6), PencilLightGraphite)
        assertEquals(Color(0xFFE58A42), PencilSketchOrange)
        assertEquals(Color(0xFF39945C), PencilCalibrationGreen)
        assertEquals(Color(0xFF3989B8), PencilNavigationBlue)

        assertTrue(PencilArtLightCtecsColorTokens.isPencilArt)
        assertFalse(PencilArtLightCtecsColorTokens.isDark)
        assertTrue(PencilArtDarkCtecsColorTokens.isPencilArt)
        assertTrue(PencilArtDarkCtecsColorTokens.isDark)
    }

    @Test
    fun paperTextureCache_reusesCachedTileForBothLightAndDarkGraphiteModes() {
        val light1 = PencilPaperTextureCache.getPaperTile(isDarkGraphite = false)
        val light2 = PencilPaperTextureCache.getPaperTile(isDarkGraphite = false)
        val dark1 = PencilPaperTextureCache.getPaperTile(isDarkGraphite = true)
        val dark2 = PencilPaperTextureCache.getPaperTile(isDarkGraphite = true)

        assertSame(light1, light2)
        assertSame(dark1, dark2)
        assertTrue(light1.width > 0 && light1.height > 0)
        assertTrue(dark1.width > 0 && dark1.height > 0)
    }

    @Test
    fun mapThemeConfig_resolvesPencilArtLightAndDarkPalettes() {
        val lightMap = MapThemeConfig.getColors(isDark = false, isPencilArt = true)
        val darkMap = MapThemeConfig.getColors(isDark = true, isPencilArt = true)

        assertFalse(lightMap.isDark)
        assertEquals(PencilPaperIvory, lightMap.mapBackground)
        assertEquals(PencilSketchOrange, lightMap.markerDotColor)

        assertTrue(darkMap.isDark)
        assertEquals(PencilArtDarkCtecsColorTokens.background, darkMap.mapBackground)
        assertEquals(PencilArtDarkCtecsColorTokens.accent, darkMap.markerDotColor)
    }

    @Test
    fun themeSelector_exposesAllFourThemesAndDarkGraphite_andUpdatesStateImmediately() {
        val vm = MainViewModel(app)
        vm.setThemeMode("light")
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                MinimalistThemeSelectorBar(
                    themeMode = mode,
                    isCurrentlyDark = isAppDarkTheme(),
                    onSelectThemeMode = { vm.setThemeMode(it) }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("theme_mode_dropdown_trigger").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_mode_system").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_light").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_dark").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_pencil_art").assertIsDisplayed().performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "pencil_art" }
        assertEquals("pencil_art", vm.themeMode.value)

        composeRule.onNodeWithTag("theme_mode_dropdown_trigger").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_mode_pencil_art_dark").assertIsDisplayed().performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "pencil_art_dark" }
        assertEquals("pencil_art_dark", vm.themeMode.value)

        // Switching themes must not alter unrelated settings such as map type
        vm.setThemeMode("system")
        composeRule.waitUntil(3000L) { vm.themeMode.value == "system" }
        assertEquals("standard", vm.mapTypePreference.value)
    }

    @Test
    fun myApplicationTheme_activatesPencilArtCompositionLocalsAndRestoresNormalThemes() {
        var isPencil = false
        var isDark = false
        var bg = Color.Unspecified

        composeRule.setContent {
            MyApplicationTheme(themeMode = "pencil_art") {
                isPencil = isAppPencilArtTheme()
                isDark = isAppDarkTheme()
                bg = CtecsTheme.colors.background
            }
        }
        composeRule.waitForIdle()
        assertTrue(isPencil)
        assertFalse(isDark)
        assertEquals(PencilPaperIvory, bg)
    }

    @Test
    fun homeScreen_rendersCleanlyInPencilArtAndTogglesBetweenIvoryAndDarkGraphite() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        vm.setThemeMode("pencil_art")
        idleMain()

        composeRule.setContent {
            val mode by vm.themeMode.collectAsStateWithLifecycle()
            MyApplicationTheme(themeMode = mode) {
                HomeScreen(
                    viewModel = vm,
                    onNavigateToCamera = {},
                    onNavigateToPhotos = {},
                    onNavigateToRoutes = {},
                    onNavigateToSettings = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("central_chainage_card").assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_digits_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_theme_switcher_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "pencil_art_dark" }
        composeRule.waitForIdle()
        assertEquals("pencil_art_dark", vm.themeMode.value)

        // Tap again returns to Ivory Paper Pencil Art
        composeRule.onNodeWithTag("home_theme_switcher_button").performClick()
        composeRule.waitUntil(3000L) { vm.themeMode.value == "pencil_art" }
        assertEquals("pencil_art", vm.themeMode.value)
    }
}
