package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.navigation.ActiveChainageNavigationTarget
import com.example.navigation.ChainageNavigationResolver
import com.example.navigation.ChainageTravelDirection
import com.example.navigation.DestinationResolutionStatus
import com.example.ui.dialogs.NavigateToChainageDialog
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
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class NavigateToChainageDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildHighwayAlignmentRoute(): RouteData {
        val markers = (195..205).map { km ->
            val lat = 19.000 + (km - 195) * 0.009
            RouteMarker(
                id = "km_$km",
                label = "KM $km+000",
                chainage = Chainage.fromMetres(km * 1000L),
                point = GeoPoint(lat, 72.870)
            )
        }
        val alignmentPts = markers.map { it.point }
        return RouteData(
            id = "route_nh48_nav",
            name = "NH-48 Mumbai-Pune",
            fileName = "nh48_nav.kmz",
            markers = markers,
            alignments = listOf(RouteAlignment("align_main", "NH-48 Main", alignmentPts)),
            bounds = GeoBounds(19.000, 19.090, 72.870, 72.870),
            startChainage = Chainage.fromMetres(195_000L),
            endChainage = Chainage.fromMetres(205_000L)
        )
    }

    private fun buildMatchAt(metres: Long, side: String = "LHS"): ChainageMatchResult {
        val lat = 19.000 + ((metres - 195_000L) / 1000.0) * 0.009
        return ChainageMatchResult(
            chainage = Chainage.fromMetres(metres),
            confidence = MatchConfidence.HIGH,
            gpsAccuracy = 4.5f,
            statusMessage = "Calibrated KMZ Match",
            detectedSide = side,
            source = ChainageSource.CUSTOM_CORRECTION,
            projectedPoint = GeoPoint(lat, 72.870),
            distanceAlongAlignmentMetres = (metres - 195_000L).toDouble().coerceAtLeast(0.0),
            isManual = false,
            isUncertain = false
        )
    }

    @Test
    fun distanceDirectionCalculationWorksInIncreasingAndDecreasingAndRejectsOutOfAlignment() {
        val route = buildHighwayAlignmentRoute()

        val inc = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "201+500",
            matchResult = buildMatchAt(196_494L, "LHS"),
            activeRoute = route,
            projectRoadSide = RoadSide.LHS
        )
        assertTrue(inc.canStartNavigation)
        assertEquals("5.006 km", inc.formattedChainageDifference)
        assertEquals(5006L, inc.chainageDifferenceMetres)
        assertEquals(ChainageTravelDirection.INCREASING, inc.travelDirection)

        val dec = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "196+494",
            matchResult = buildMatchAt(201_500L, "RHS"),
            activeRoute = route,
            projectRoadSide = RoadSide.RHS
        )
        assertTrue(dec.canStartNavigation)
        assertEquals("5.006 km", dec.formattedChainageDifference)
        assertEquals(ChainageTravelDirection.DECREASING, dec.travelDirection)

        val invalid = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "-12+9999",
            matchResult = buildMatchAt(196_494L, "LHS"),
            activeRoute = route
        )
        assertFalse(invalid.isValidChainageInput)
        assertFalse(invalid.canStartNavigation)

        val outOfRange = ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = "250+000",
            matchResult = buildMatchAt(196_494L, "LHS"),
            activeRoute = route
        )
        assertTrue(outOfRange.isValidChainageInput)
        assertFalse(outOfRange.isLocationResolved)
        assertFalse(outOfRange.canStartNavigation)
        assertEquals(DestinationResolutionStatus.UNAVAILABLE_OUT_OF_RANGE, outOfRange.resolutionStatus)
        assertTrue(outOfRange.unavailableReason.orEmpty().contains("outside the active alignment"))
    }

    @Test
    fun navigateDialogSupportsManualEntryLightAndDarkThemesAndPortraitLandscapeWithoutVoiceUi() {
        val route = buildHighwayAlignmentRoute()
        val match = buildMatchAt(196_494L, "LHS")
        var isDarkMode by mutableStateOf(false)
        var isLandscapeBox by mutableStateOf(false)
        var startedTarget: ActiveChainageNavigationTarget? = null

        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier.size(
                        width = if (isLandscapeBox) 760.dp else 390.dp,
                        height = if (isLandscapeBox) 380.dp else 820.dp
                    )
                ) {
                    NavigateToChainageDialog(
                        matchResult = match,
                        activeRoute = route,
                        currentGpsPoint = match.projectedPoint,
                        activeCalibration = null,
                        projectRoadSide = RoadSide.LHS,
                        detectedSideLabel = "LHS",
                        nextKmStoneSuggestion = null,
                        activeTarget = null,
                        preferredExternalAppId = "google_maps",
                        onSavePreferredExternalAppId = {},
                        onStartInAppTarget = { startedTarget = it },
                        onClearActiveTarget = {},
                        onFeedbackMessage = {},
                        isDark = isDarkMode,
                        onDismiss = {}
                    )
                }
            }
        }

        // Light Portrait layout + Manual entry of 201+500 (zero voice mic button)
        composeRule.onNodeWithTag("navigate_to_chainage_dialog").assertIsDisplayed()
        composeRule.onAllNodesWithTag("navigate_chainage_mic_btn").let { nodes ->
            assertEquals(0, nodes.fetchSemanticsNodes().size)
        }
        composeRule.onNodeWithTag("navigate_chainage_input").performTextReplacement("201+500")
        composeRule.onNodeWithTag("navigate_chainage_calculate_btn").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("navigate_chainage_destination_value").assertTextContains("201+500")
        composeRule.onNodeWithTag("navigate_chainage_distance_value").assertTextContains("5.006 km")
        composeRule.onNodeWithTag("navigate_chainage_start_btn").assertIsEnabled()

        // Out-of-alignment destination 250+000 disables Start Navigation and shows clear explanation
        composeRule.onNodeWithTag("navigate_chainage_input").performTextReplacement("250+000")
        composeRule.onNodeWithTag("navigate_chainage_calculate_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("navigate_chainage_unavailable_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("navigate_chainage_start_btn").assertIsNotEnabled()

        // Switch to Dark + Landscape layout
        isDarkMode = true
        isLandscapeBox = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("navigate_chainage_input").performTextReplacement("198+000")
        composeRule.onNodeWithTag("navigate_chainage_calculate_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("navigate_chainage_start_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertNotNull(startedTarget)
        assertEquals("198+000", startedTarget?.destinationChainage?.format())
    }
}
