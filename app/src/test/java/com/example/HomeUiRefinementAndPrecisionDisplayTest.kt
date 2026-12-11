package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.model.Chainage
import com.example.model.ChainageCardRefreshState
import com.example.model.ChainageSource
import com.example.model.DirectionDetectionState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionState
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeUiRefinementAndPrecisionDisplayTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ChainageMatcher.clearCache()
    }

    private fun buildSampleRoute(): RouteData {
        val startLat = 28.6000
        val latStep = 100.0 / 111_194.92664455873
        val pts = (0..20).map { idx -> GeoPoint(startLat + idx * latStep, 77.2000) }
        val markers = listOf(
            RouteMarker("m0", "133+000", Chainage.fromMetres(133_000L), pts.first(), "KM"),
            RouteMarker("m1", "134+000", Chainage.fromMetres(134_000L), pts[10], "KM")
        )
        val alignment = RouteAlignment(
            id = "align-main",
            name = "NH-48 Main",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = "route-ui-refine",
            name = "NH-48",
            fileName = "nh48.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage.fromMetres(133_000L),
            endChainage = Chainage.fromMetres(135_000L)
        )
    }

    @Test
    fun precisionSplitter_formatsTruncatedMetresAndMillimetresAccurately() {
        val (metrePart, mmPart) = Chainage.splitMetreAndMillimetreParts(133_067_681L)
        assertEquals("133+067", metrePart)
        assertEquals(".681", mmPart)
        // Standard rounded primary hero display rounds .681 up to 133+068
        assertEquals("133+068", Chainage.formatStandardFromMillimetres(133_067_681L))

        val (zeroM, zeroMm) = Chainage.splitMetreAndMillimetreParts(0L)
        assertEquals("0+000", zeroM)
        assertEquals(".000", zeroMm)

        val (padM, padMm) = Chainage.splitMetreAndMillimetreParts(196_040_005L)
        assertEquals("196+040", padM)
        assertEquals(".005", padMm)

        val (negM, negMm) = Chainage.splitMetreAndMillimetreParts(-5_200_125L)
        assertEquals("-5+200", negM)
        assertEquals(".125", negMm)
    }

    @Test
    fun calibrationPriority_updatesBottomRightPrecisionMillimetres() {
        val route = buildSampleRoute()
        val gps = route.alignments.first().points[5] // 500 m along route
        val rawMatch = ChainageMatcher.match(
            gpsPoint = gps,
            gpsAccuracy = 4f,
            routeData = route,
            preferredCarriagewaySide = "LHS",
            configuredLhsOffsetMetres = 0.0
        )
        val cal = KmzManualCalibration(
            routeId = route.id,
            alignmentId = rawMatch.matchedAlignmentId,
            alignmentName = rawMatch.matchedAlignmentName,
            originalKmzMetres = rawMatch.chainage?.metres ?: 0L,
            manualReferenceMetres = 133_067L,
            manualReferenceMillimetres = 133_067_681L,
            anchorDistanceAlongMetres = rawMatch.distanceAlongAlignmentMetres,
            anchorLatitude = gps.latitude,
            anchorLongitude = gps.longitude,
            coverageRadiusMetres = 500.0
        )
        val calibratedMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = rawMatch,
            routeData = route,
            calibrations = mapOf("cal-1" to cal)
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, calibratedMatch.source)
        assertEquals("133+068", calibratedMatch.displayChainage)
        val preciseMm = calibratedMatch.effectivePreciseMillimetres
        assertNotNull(preciseMm)
        val (metrePart, mmPart) = Chainage.splitMetreAndMillimetreParts(preciseMm!!)
        assertEquals("133+067", metrePart)
        assertEquals(".681", mmPart)
    }

    @Test
    fun centralChainageDisplay_rendersBottomRightPrecisionInLightAndDarkAndUpdatesLive() {
        var isDarkTheme by mutableStateOf(false)
        var preciseMm by mutableLongStateOf(133_067_681L)

        composeRule.setContent {
            MyApplicationTheme(themeMode = if (isDarkTheme) "dark" else "light") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    CentralChainageDisplay(
                        chainageText = Chainage.formatStandardFromMillimetres(preciseMm),
                        detectedSide = "LHS",
                        confidence = MatchConfidence.HIGH,
                        offsetMetres = 1.4,
                        hasActiveRoute = true,
                        source = ChainageSource.CUSTOM_CORRECTION,
                        rawChainage = "133+037",
                        smartDirectionState = SmartDirectionState(
                            detectionState = DirectionDetectionState.LHS_CONFIRMED,
                            confirmedSide = "LHS",
                            isIncreasingChainage = true
                        ),
                        cardBgColor = if (isDarkTheme) Color(0xFF0A0F1A) else Color.White,
                        cardBorderColor = Color.Transparent,
                        mainTextColor = if (isDarkTheme) Color.White else Color(0xFF0F172A),
                        subTextColor = if (isDarkTheme) Color(0xFF94A3B8) else Color(0xFF64748B),
                        isDark = isDarkTheme,
                        refreshState = ChainageCardRefreshState.IDLE,
                        preciseChainageMillimetres = preciseMm,
                        showPrecisionIndicator = true,
                        onClick = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("home_chainage_card_mm_indicator").assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_precision_metres", useUnmergedTree = true)
            .assertTextEquals("133+067")
        composeRule.onNodeWithTag("home_chainage_precision_fraction", useUnmergedTree = true)
            .assertTextEquals(".681")

        // Simulate slow walking movement and theme switch to AMOLED Dark
        composeRule.runOnIdle {
            isDarkTheme = true
            preciseMm = 133_068_245L
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("home_chainage_precision_metres", useUnmergedTree = true)
            .assertTextEquals("133+068")
        composeRule.onNodeWithTag("home_chainage_precision_fraction", useUnmergedTree = true)
            .assertTextEquals(".245")
    }

    @Test
    fun centralChainageDisplay_hidesPrecisionIndicatorWhenGpsStaleOrUnavailable() {
        var gpsStale by mutableStateOf(true)
        var showPrecision by mutableStateOf(false)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                CentralChainageDisplay(
                    chainageText = "--+---",
                    detectedSide = "GPS LOST",
                    confidence = MatchConfidence.NO_MATCH,
                    offsetMetres = 0.0,
                    hasActiveRoute = true,
                    source = ChainageSource.KMZ,
                    cardBgColor = Color.White,
                    cardBorderColor = Color.Transparent,
                    mainTextColor = Color.Black,
                    subTextColor = Color.Gray,
                    isDark = false,
                    isGpsStaleOrUnavailable = gpsStale,
                    gpsAvailabilityStatus = "GPS Unavailable",
                    preciseChainageMillimetres = null,
                    showPrecisionIndicator = showPrecision,
                    onClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("home_chainage_card_mm_indicator").assertDoesNotExist()

        // Even if stale precise value was left around accidentally, showPrecisionIndicator=false keeps it hidden
        composeRule.runOnIdle {
            gpsStale = true
            showPrecision = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_card_mm_indicator").assertDoesNotExist()
    }

    @Test
    fun homeMiniMap_integratesTopSideSelectorWithoutDuplicateBelow() {
        val route = buildSampleRoute()
        val gps = route.alignments.first().points[5]
        var selectedMode by mutableStateOf("AUTO")

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 4f,
                    bearing = 0f,
                    animationsEnabled = false,
                    showSideSelector = true,
                    selectedSideMode = selectedMode,
                    resolvedAutoSide = "LHS",
                    isDirectionUncertain = false,
                    onSelectSideAuto = { selectedMode = "AUTO" },
                    onSelectSideLhs = { selectedMode = "LHS" },
                    onSelectSideRhs = { selectedMode = "RHS" },
                    modifier = Modifier.size(340.dp, 210.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_auto").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_lhs").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_rhs").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_status").assertIsDisplayed()
        composeRule.onNodeWithTag("home_side_selector_status").assertTextEquals("LHS")
        composeRule.onNodeWithTag("home_minimap_layer_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_compass_toggle").assertIsDisplayed()

        // Interactive switching inside mini map top controls
        composeRule.onNodeWithTag("home_side_selector_lhs").performClick()
        composeRule.waitForIdle()
        assertEquals("LHS", selectedMode)
        composeRule.onNodeWithText("LOCKED · LHS").assertIsDisplayed()

        composeRule.onNodeWithTag("home_side_selector_rhs").performClick()
        composeRule.waitForIdle()
        assertEquals("RHS", selectedMode)
        composeRule.onNodeWithText("LOCKED · RHS").assertIsDisplayed()

        composeRule.onNodeWithTag("home_side_selector_auto").performClick()
        composeRule.waitForIdle()
        assertEquals("AUTO", selectedMode)
        composeRule.onNodeWithTag("home_side_selector_status").assertTextEquals("LHS")
    }
}
