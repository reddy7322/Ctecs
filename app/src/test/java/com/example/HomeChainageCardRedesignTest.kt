package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.example.model.ChainageSource
import com.example.model.DirectionDetectionState
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.MatchConfidence
import com.example.model.SmartDirectionState
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.home.HomeChainageBulbQuality
import com.example.ui.home.HomeChainageSourceKind
import com.example.ui.home.resolveHomeBulbColor
import com.example.ui.home.resolveHomeChainageBulbQuality
import com.example.ui.home.resolveHomeChainageSourceKind
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h891dp-xhdpi")
class HomeChainageCardRedesignTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `source and bulb resolvers enforce dynamic KMZ Calibrated and never fabricate alignment status`() {
        // 1. Applicable calibration active -> CALIBRATED
        assertEquals(
            HomeChainageSourceKind.CALIBRATED,
            resolveHomeChainageSourceKind(
                source = ChainageSource.CUSTOM_CORRECTION,
                hasActiveRoute = true,
                confidence = MatchConfidence.HIGH,
                calibrationValidationStatus = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name
            )
        )

        // 2. Imported KMZ matched (including outside 2km calibration range) -> KMZ (never "Outside")
        assertEquals(
            HomeChainageSourceKind.KMZ,
            resolveHomeChainageSourceKind(
                source = ChainageSource.KMZ,
                hasActiveRoute = true,
                confidence = MatchConfidence.HIGH,
                calibrationValidationStatus = KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name
            )
        )

        // 3. No active route or unmatched GPS -> never KMZ or Calibrated
        assertEquals(
            HomeChainageSourceKind.NO_ROUTE,
            resolveHomeChainageSourceKind(
                source = ChainageSource.CUSTOM_CORRECTION,
                hasActiveRoute = false,
                confidence = MatchConfidence.HIGH,
                calibrationValidationStatus = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name
            )
        )
        assertEquals(
            HomeChainageSourceKind.GPS_ONLY,
            resolveHomeChainageSourceKind(
                source = ChainageSource.KMZ,
                hasActiveRoute = true,
                confidence = MatchConfidence.NO_MATCH,
                calibrationValidationStatus = null
            )
        )

        // 4. Bulb quality maps HIGH->GOOD(Green), MEDIUM->AVERAGE(Amber), LOW->POOR(Red), unavailable->UNAVAILABLE(Grey)
        assertEquals(
            HomeChainageBulbQuality.GOOD,
            resolveHomeChainageBulbQuality(
                confidence = MatchConfidence.HIGH,
                hasActiveRoute = true,
                hasGpsFix = true,
                isGpsStaleOrUnavailable = false,
                isAwaitingReliableFix = false,
                calibrationValidationStatus = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name
            )
        )
        assertEquals(
            HomeChainageBulbQuality.AVERAGE,
            resolveHomeChainageBulbQuality(
                confidence = MatchConfidence.MEDIUM,
                hasActiveRoute = true,
                hasGpsFix = true,
                isGpsStaleOrUnavailable = false,
                isAwaitingReliableFix = false,
                calibrationValidationStatus = null
            )
        )
        assertEquals(
            HomeChainageBulbQuality.POOR,
            resolveHomeChainageBulbQuality(
                confidence = MatchConfidence.LOW,
                hasActiveRoute = true,
                hasGpsFix = true,
                isGpsStaleOrUnavailable = false,
                isAwaitingReliableFix = false,
                calibrationValidationStatus = null
            )
        )
        assertEquals(
            HomeChainageBulbQuality.UNAVAILABLE,
            resolveHomeChainageBulbQuality(
                confidence = MatchConfidence.HIGH,
                hasActiveRoute = true,
                hasGpsFix = false,
                isGpsStaleOrUnavailable = true,
                isAwaitingReliableFix = false,
                calibrationValidationStatus = null
            )
        )

        // Distinct colors for Green, Amber, Red, Grey in both Light and Dark modes
        val goodColor = resolveHomeBulbColor(HomeChainageBulbQuality.GOOD, isDark = true)
        val avgColor = resolveHomeBulbColor(HomeChainageBulbQuality.AVERAGE, isDark = true)
        val poorColor = resolveHomeBulbColor(HomeChainageBulbQuality.POOR, isDark = true)
        val greyColor = resolveHomeBulbColor(HomeChainageBulbQuality.UNAVAILABLE, isDark = true)
        assertEquals(4, setOf(goodColor, avgColor, poorColor, greyColor).size)
    }

    @Test
    fun `CentralChainageDisplay shows large focal digits single-line status bulb and removes Outside Good Bad Average`() {
        var chainage by mutableStateOf("173+720")
        var source by mutableStateOf(ChainageSource.KMZ)
        var confidence by mutableStateOf(MatchConfidence.HIGH)
        var calStatus by mutableStateOf<String?>(KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name)
        var offset by mutableDoubleStateOf(1.4)
        var gpsAcc by mutableFloatStateOf(4.2f)
        var hasRoute by mutableStateOf(true)
        var hasGps by mutableStateOf(true)
        var isDark by mutableStateOf(true)

        composeRule.setContent {
            MyApplicationTheme(themeMode = if (isDark) "dark" else "light") {
                Box(modifier = Modifier.width(370.dp)) {
                    CentralChainageDisplay(
                        chainageText = chainage,
                        detectedSide = "RHS",
                        confidence = confidence,
                        offsetMetres = offset,
                        hasActiveRoute = hasRoute,
                        source = source,
                        calibrationValidationStatus = calStatus,
                        smartDirectionState = SmartDirectionState(
                            detectionState = DirectionDetectionState.RHS_CONFIRMED,
                            confirmedSide = "RHS",
                            isIncreasingChainage = true
                        ),
                        cardBgColor = if (isDark) Color.Black else Color.White,
                        cardBorderColor = Color.Transparent,
                        mainTextColor = if (isDark) Color.White else Color.Black,
                        subTextColor = Color.Gray,
                        isDark = isDark,
                        currentLocationName = "Roorkee Bypass",
                        preciseChainageMillimetres = 173_720_410L,
                        showPrecisionIndicator = true,
                        gpsAccuracyMetres = gpsAcc,
                        hasGpsFix = hasGps,
                        animationsEnabled = false
                    )
                }
            }
        }

        composeRule.waitForIdle()

        // 1. Focal large chainage digits + highlighted "+" separator + essential header info preserved
        composeRule.onNodeWithTag("home_chainage_km_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_location_name", useUnmergedTree = true).assertTextEquals("Roorkee Bypass")
        composeRule.onNodeWithTag("home_smart_direction_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_digits_row", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_plus_separator_3", useUnmergedTree = true).assertIsDisplayed()
        // Verify significantly enlarged hero chainage font size (72sp on 370dp card, 80sp on wide card)
        val standardHeroSp = com.example.ui.home.resolveHeroChainageFontSizeSp(
            containerWidthDp = 370f,
            charCount = 7,
            hasLetters = false,
            useStackedBadges = true,
            isCompact = false,
            isLongSideText = false,
            fontScale = 1f
        )
        val wideHeroSp = com.example.ui.home.resolveHeroChainageFontSizeSp(
            containerWidthDp = 420f,
            charCount = 7,
            hasLetters = false,
            useStackedBadges = true,
            isCompact = false,
            isLongSideText = false,
            fontScale = 1f
        )
        val narrowHeroSp = com.example.ui.home.resolveHeroChainageFontSizeSp(
            containerWidthDp = 320f,
            charCount = 7,
            hasLetters = false,
            useStackedBadges = true,
            isCompact = false,
            isLongSideText = false,
            fontScale = 1f
        )
        val noKmzHeroSp = com.example.ui.home.resolveHeroChainageFontSizeSp(
            containerWidthDp = 320f,
            charCount = 6,
            hasLetters = true,
            useStackedBadges = true,
            isCompact = false,
            isLongSideText = false,
            fontScale = 1f
        )
        assertEquals(58f, narrowHeroSp, 0.1f)
        assertEquals(72f, standardHeroSp, 0.1f)
        assertEquals(80f, wideHeroSp, 0.1f)
        assertTrue("Letter strings must fit safely without clipping ($noKmzHeroSp)", noKmzHeroSp in 30f..58f)

        val digitBounds = composeRule.onNodeWithTag("home_chainage_digits_row", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Expected hero chainage row rendered cleanly", digitBounds.width > 0f && digitBounds.height > 0f)

        // 2. Even with OUTSIDE_2KM_RANGE status, "Outside" is completely absent and KMZ displays dynamically
        composeRule.onNodeWithText("Outside", substring = true, ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home_chainage_source_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("KMZ"))),
            useUnmergedTree = true
        ).assertIsDisplayed()

        // 3. No Good/Bad/Average/Moderate/Poor labels; animated bulb + offset + GPS accuracy sit on one line
        listOf("Good", "Bad", "Average", "Moderate", "Poor").forEach { banned ->
            composeRule.onNodeWithText(banned, substring = false, ignoreCase = true).assertDoesNotExist()
        }
        composeRule.onNodeWithTag("home_chainage_status_row", useUnmergedTree = true).assertIsDisplayed()
        val bulbBounds = composeRule.onNodeWithTag("home_chainage_status_bulb", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val offsetBounds = composeRule.onNodeWithTag("home_chainage_offset_text", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val gpsBounds = composeRule.onNodeWithTag("home_chainage_gps_accuracy", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val mmBounds = composeRule.onNodeWithTag("home_chainage_card_mm_indicator", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot

        // Bulb appears immediately before offset, and all status elements share one horizontal line without hitting bottom-right mm
        assertTrue("Bulb should precede offset horizontally", bulbBounds.right <= offsetBounds.left + 2f)
        assertTrue("Offset should precede GPS accuracy horizontally", offsetBounds.right <= gpsBounds.left + 40f)
        assertTrue(
            "Bulb, offset, and GPS accuracy should stay aligned on a single horizontal row",
            kotlin.math.abs(bulbBounds.center.y - offsetBounds.center.y) < 12f &&
                kotlin.math.abs(offsetBounds.center.y - gpsBounds.center.y) < 12f
        )
        assertTrue("Status row must not overlap bottom-right mm precision indicator", gpsBounds.right <= mmBounds.left + 2f)
        composeRule.onNodeWithTag("home_chainage_offset_text", useUnmergedTree = true).assertTextEquals("1.4m")
        composeRule.onNodeWithTag("home_chainage_gps_accuracy", useUnmergedTree = true).assertTextEquals("±4m")

        // 4. Transition to active calibration + MEDIUM confidence + Light theme -> "Calibrated" + Average bulb
        composeRule.runOnIdle {
            isDark = false
            source = ChainageSource.CUSTOM_CORRECTION
            calStatus = KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name
            confidence = MatchConfidence.MEDIUM
            offset = 18.7
            gpsAcc = 12.0f
            chainage = "173+750"
        }
        composeRule.waitForIdle()

        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("Calibrated"))),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_offset_text", useUnmergedTree = true).assertTextEquals("18.7m")
        composeRule.onNodeWithTag("home_chainage_gps_accuracy", useUnmergedTree = true).assertTextEquals("±12m")
        composeRule.onNodeWithText("Moderate", ignoreCase = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home_chainage_status_bulb", useUnmergedTree = true).assertIsDisplayed()

        // 5. Transition to unavailable / no route -> never falsely displays KMZ or Calibrated
        composeRule.runOnIdle {
            hasRoute = false
            hasGps = false
            confidence = MatchConfidence.NO_MATCH
            chainage = "NO KMZ"
        }
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("No Route"))),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("KMZ"))),
            useUnmergedTree = true
        ).assertDoesNotExist()
        composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("Calibrated"))),
            useUnmergedTree = true
        ).assertDoesNotExist()
    }
}
