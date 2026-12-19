package com.example

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.geo.OsmTileManager
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.DirectionControlMode
import com.example.model.DirectionDetectionState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.MiniMapOrientationMode
import com.example.model.ProjectGpsDirectionConfig
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionPreferences
import com.example.model.SmartDirectionState
import com.example.model.TravelChainageDirection
import com.example.navigation.SmartDirectionManager
import com.example.ui.camera.MiniMapPreview
import com.example.ui.home.HomeRouteSideSelectorBar
import com.example.ui.home.NextChainageCard
import com.example.ui.home.NextKmStoneTracker
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.map.MiniMapViewportMath
import com.example.ui.weather.LiveHighwayLocationSnapshot
import com.example.ui.weather.WeatherLiveMiniMapCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Mandatory 18-Scenario Automated Verification Suite for:
 * "CTECS – Advanced Home Page Mini Map Upgrade: Open-Source Maps, Satellite View,
 *  Two-Finger Zoom and Direct LHS/RHS Selection"
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AdvancedHomeMiniMapAndSideSelectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ChainageMatcher.clearCache()
    }

    private fun buildCommonCentrelineRoute(
        id: String = "route-common-1",
        startLat: Double = 28.6000,
        startLng: Double = 77.2000,
        pointCount: Int = 25,
        stepMetres: Double = 100.0
    ): RouteData {
        // Northbound straight alignment (bearing = 0° North; West = LHS, East = RHS)
        val latStep = stepMetres / 111_194.92664455873
        val pts = (0 until pointCount).map { idx ->
            GeoPoint(startLat + idx * latStep, startLng)
        }
        val markers = listOf(0, 10, 20).filter { it < pts.size }.map { idx ->
            RouteMarker(
                id = "km-$idx",
                label = Chainage.fromMetres((idx * stepMetres).toLong()).format(),
                point = pts[idx],
                chainage = Chainage.fromMetres((idx * stepMetres).toLong()),
                folderName = "KM Stones"
            )
        }
        val alignment = RouteAlignment(
            id = "main-cl",
            name = "NH-48 Common Centreline",
            points = pts,
            direction = "INCREASING",
            carriagewayType = "MAIN"
        )
        return RouteData(
            id = id,
            name = "NH-48 Corridor",
            fileName = "nh48_corridor.kmz",
            markers = markers,
            alignments = listOf(alignment),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage.fromMetres(0L),
            endChainage = Chainage.fromMetres(((pointCount - 1) * stepMetres).toLong())
        )
    }

    private fun buildSeparateLhsRhsCarriagewayRoute(): RouteData {
        val startLat = 28.6000
        val baseLng = 77.2000
        val metresPerDeg = 111_194.92664455873
        val cosLat = kotlin.math.cos(Math.toRadians(startLat))
        val latStep = 100.0 / metresPerDeg
        val offset12mLng = 12.0 / (metresPerDeg * cosLat)

        // Separate LHS alignment (12 m West of median, chainage starts at 100+000)
        val lhsPts = (0..20).map { idx ->
            GeoPoint(startLat + idx * latStep, baseLng - offset12mLng)
        }
        // Separate RHS alignment (12 m East of median, chainage starts at 200+000)
        val rhsPts = (0..20).map { idx ->
            GeoPoint(startLat + idx * latStep, baseLng + offset12mLng)
        }
        val markers = listOf(
            RouteMarker("m-start", "100+000", Chainage.fromMetres(100_000L), lhsPts.first(), "LHS"),
            RouteMarker("m-end", "102+000", Chainage.fromMetres(102_000L), lhsPts.last(), "LHS")
        )
        val lhsAlign = RouteAlignment(
            id = "align-lhs",
            name = "NH-48 LHS Carriageway",
            points = lhsPts,
            direction = "INCREASING",
            carriagewayType = "LHS"
        )
        val rhsAlign = RouteAlignment(
            id = "align-rhs",
            name = "NH-48 RHS Carriageway",
            points = rhsPts,
            direction = "INCREASING",
            carriagewayType = "RHS"
        )
        val allPts = lhsPts + rhsPts
        return RouteData(
            id = "route-dual-cw",
            name = "NH-48 Dual Carriageway",
            fileName = "nh48_dual.kmz",
            markers = markers,
            alignments = listOf(lhsAlign, rhsAlign),
            bounds = GeoBounds.fromPoints(allPts),
            startChainage = Chainage.fromMetres(100_000L),
            endChainage = Chainage.fromMetres(102_000L)
        )
    }

    private fun extractZoomFromSemantics(nodeTag: String = "home_kmz_centreline_canvas"): Float {
        val node = composeRule.onNodeWithTag(nodeTag).fetchSemanticsNode()
        val desc = node.config[SemanticsProperties.ContentDescription].firstOrNull().orEmpty()
        val match = Regex("""zoom=([0-9]+\.[0-9]+)""").find(desc)
        return match?.groupValues?.get(1)?.toFloatOrNull()
            ?: error("Zoom not found in semantics description: '$desc'")
    }

    // =========================================================================
    // Scenario 1: Normal OpenStreetMap view loads and displays KMZ/KML route
    // =========================================================================
    @Test
    fun scenario01_normalOpenStreetMapViewLoadsWithAttributionAndRoute() {
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[5]

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    mapType = "standard",
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").assertIsDisplayed()
        composeRule.onNodeWithText("MAP").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_attribution").assertIsDisplayed()
        composeRule.onNodeWithText(OsmTileManager.ATTRIBUTION_STANDARD).assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 2: Satellite view loads and displays KMZ/KML route clearly
    // =========================================================================
    @Test
    fun scenario02_satelliteViewLoadsWithEsriAttributionAndRoute() {
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[5]

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    mapType = "satellite",
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithText("SAT").assertIsDisplayed()
        composeRule.onNodeWithText(OsmTileManager.ATTRIBUTION_SATELLITE).assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 3: Smooth switching between Normal and Satellite views
    // =========================================================================
    @Test
    fun scenario03_smoothLayerToggleSwitchesNormalToSatelliteAndBack() {
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[6]
        val toggledLayers = mutableListOf<String>()

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    mapType = "standard",
                    onToggleMapLayer = { toggledLayers.add(it) },
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }

        composeRule.onNodeWithText("MAP").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_layer_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("SAT").assertIsDisplayed()
        composeRule.onNodeWithText(OsmTileManager.ATTRIBUTION_SATELLITE).assertIsDisplayed()
        assertEquals(listOf("satellite"), toggledLayers)

        composeRule.onNodeWithTag("home_minimap_layer_toggle").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("MAP").assertIsDisplayed()
        composeRule.onNodeWithText(OsmTileManager.ATTRIBUTION_STANDARD).assertIsDisplayed()
        assertEquals(listOf("satellite", "standard"), toggledLayers)
    }

    // =========================================================================
    // Scenario 4: Default 1 km top-down framing around current GPS location
    // =========================================================================
    @Test
    fun scenario04_defaultTopDownViewFramesApproximatelyOneKilometreAroundGps() {
        assertEquals(1_000.0, MiniMapViewportMath.DEFAULT_TOP_VIEW_GROUND_RANGE_METRES, 0.001)
        val lat = 28.6050
        val zoom = MiniMapViewportMath.computeZoomForGroundRangeMetres(
            latitude = lat,
            viewportWidthPx = 800f,
            viewportHeightPx = 500f,
            groundRangeMetres = MiniMapViewportMath.DEFAULT_TOP_VIEW_GROUND_RANGE_METRES
        )
        val roundTripRangeM = MiniMapViewportMath.computeGroundRangeMetres(
            continuousZoom = zoom,
            latitude = lat,
            viewportWidthPx = 800f,
            viewportHeightPx = 500f
        )
        assertEquals(1_000.0, roundTripRangeM, 2.0)

        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[8]
        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }
        val desc = composeRule.onNodeWithTag("home_kmz_centreline_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .first()
        val rangeM = Regex("""rangeM=(\d+)""").find(desc)?.groupValues?.get(1)?.toIntOrNull()
        assertNotNull("Expected rangeM in semantics: $desc", rangeM)
        assertTrue("Expected ~1000 m default top-view range, got $rangeM", rangeM!! in 950..1050)
    }

    // =========================================================================
    // Scenario 5: Two-finger pinch-to-zoom in & out around pinch midpoint
    // =========================================================================
    @Test
    fun scenario05_twoFingerPinchZoomInAndOutAroundMidpointWithLimits() {
        val center = GeoPoint(28.6050, 77.2000)
        // Pure focal-point math check
        val (zoomedInCenter, zoomedInLevel) = MiniMapViewportMath.applyTwoFingerPinchZoom(
            currentCenter = center,
            currentZoom = 15.0f,
            zoomFactor = 2.0f,
            focalX = 600f,
            focalY = 200f,
            viewportWidthPx = 800f,
            viewportHeightPx = 400f
        )
        assertEquals(16.0f, zoomedInLevel, 0.01f)
        // Focal point was top-right (east & north of center), so center shifts toward focal point
        assertTrue(zoomedInCenter.longitude > center.longitude)
        assertTrue(zoomedInCenter.latitude > center.latitude)

        // Min & max zoom limit clamping
        val (_, clampedMax) = MiniMapViewportMath.applyTwoFingerPinchZoom(
            currentCenter = center,
            currentZoom = 19.0f,
            zoomFactor = 10.0f,
            focalX = 400f,
            focalY = 200f,
            viewportWidthPx = 800f,
            viewportHeightPx = 400f
        )
        assertEquals(MiniMapViewportMath.MAX_MINI_MAP_PINCH_ZOOM, clampedMax, 0.001f)

        val (_, clampedMin) = MiniMapViewportMath.applyTwoFingerPinchZoom(
            currentCenter = center,
            currentZoom = 11.0f,
            zoomFactor = 0.05f,
            focalX = 400f,
            focalY = 200f,
            viewportWidthPx = 800f,
            viewportHeightPx = 400f
        )
        assertEquals(MiniMapViewportMath.MIN_MINI_MAP_PINCH_ZOOM, clampedMin, 0.001f)

        // Live Compose UI two-finger pinch-out (zoom in) & pinch-in (zoom out)
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[8]
        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 220.dp)
                )
            }
        }

        val initialZoom = extractZoomFromSemantics()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            pinch(
                start0 = Offset(centerX - 30f, centerY),
                end0 = Offset(centerX - 110f, centerY),
                start1 = Offset(centerX + 30f, centerY),
                end1 = Offset(centerX + 110f, centerY)
            )
        }
        composeRule.waitForIdle()
        val afterZoomIn = extractZoomFromSemantics()
        assertTrue(
            "Two-finger pinch-out should zoom IN (initial=$initialZoom, after=$afterZoomIn)",
            afterZoomIn > initialZoom + 0.2f
        )

        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            pinch(
                start0 = Offset(centerX - 110f, centerY),
                end0 = Offset(centerX - 25f, centerY),
                start1 = Offset(centerX + 110f, centerY),
                end1 = Offset(centerX + 25f, centerY)
            )
        }
        composeRule.waitForIdle()
        val afterZoomOut = extractZoomFromSemantics()
        assertTrue(
            "Two-finger pinch-in should zoom OUT (before=$afterZoomIn, after=$afterZoomOut)",
            afterZoomOut < afterZoomIn - 0.2f
        )
    }

    // =========================================================================
    // Scenario 6: Google Maps-style single-finger drag pans freely + Recenter
    // =========================================================================
    @Test
    fun scenario06_singleFingerDragPansFreelyAndRecenterReturnsToGpsWithoutZoomChange() {
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[8]
        var layerToggleCount = 0
        var orientationToggleCount = 0

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    onToggleMapLayer = { layerToggleCount++ },
                    onToggleOrientation = { orientationToggleCount++ },
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 220.dp)
                )
            }
        }

        val initialZoom = extractZoomFromSemantics()
        val initialDesc = composeRule.onNodeWithTag("home_kmz_centreline_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .first()
        assertTrue(initialDesc.contains("tracking=true"))
        composeRule.onNodeWithTag("home_minimap_recenter_button").assertDoesNotExist()

        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            swipeLeft()
            swipeUp()
        }
        composeRule.waitForIdle()

        val afterDragZoom = extractZoomFromSemantics()
        val afterDragDesc = composeRule.onNodeWithTag("home_kmz_centreline_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .first()
        assertEquals("Single-finger drag must NOT change zoom", initialZoom, afterDragZoom, 0.001f)
        assertTrue("Expected tracking=false after single-finger drag: $afterDragDesc", afterDragDesc.contains("tracking=false"))
        assertEquals("Single-finger drag must NOT trigger layer toggle", 0, layerToggleCount)
        assertEquals("Single-finger drag must NOT trigger compass toggle", 0, orientationToggleCount)

        composeRule.onNodeWithTag("home_minimap_recenter_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val recenteredDesc = composeRule.onNodeWithTag("home_kmz_centreline_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .first()
        assertTrue("Expected tracking=true after recenter: $recenteredDesc", recenteredDesc.contains("tracking=true"))
        composeRule.onNodeWithTag("home_minimap_recenter_button").assertDoesNotExist()
    }

    // =========================================================================
    // Scenario 7: Consistent two-finger pinch zoom across ALL mini maps
    // =========================================================================
    @Test
    fun scenario07_consistentTwoFingerPinchZoomAcrossHomeWeatherAndPreviewMiniMaps() {
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[8]

        // Weather Mini Map delegates to shared HomeKmzCentrelineMiniMap & supports two-finger pinch zoom
        composeRule.setContent {
            MaterialTheme {
                WeatherLiveMiniMapCard(
                    activeRoute = route,
                    liveHighwayLocation = LiveHighwayLocationSnapshot(
                        currentChainageText = "0+800",
                        sideOfRoad = "LHS",
                        latitude = gps.latitude,
                        longitude = gps.longitude,
                        isGpsLive = true
                    ),
                    vehicleBearingDegrees = 0f,
                    shouldAnimate = false,
                    mapType = "standard"
                )
            }
        }
        val weatherZoomBefore = extractZoomFromSemantics()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            pinch(
                start0 = Offset(centerX - 28f, centerY),
                end0 = Offset(centerX - 105f, centerY),
                start1 = Offset(centerX + 28f, centerY),
                end1 = Offset(centerX + 105f, centerY)
            )
        }
        composeRule.waitForIdle()
        val weatherZoomAfter = extractZoomFromSemantics()
        assertTrue(
            "Weather mini map must support consistent two-finger pinch zoom ($weatherZoomBefore -> $weatherZoomAfter)",
            weatherZoomAfter > weatherZoomBefore + 0.2f
        )
    }

    // =========================================================================
    // Scenario 8: Layer switch, orientation switch & pinch zoom NEVER mutate
    //             chainage, GPS, calibration, route geometry, or Survey state
    // =========================================================================
    @Test
    fun scenario08_miniMapVisualActionsNeverModifyChainageCalibrationOrRouteData() {
        val route = buildCommonCentrelineRoute()
        val originalPointsSnapshot = route.alignments.first().points.toList()
        val gps = route.alignments.first().points[10]

        val matchBefore = ChainageMatcher.match(
            gpsPoint = gps,
            gpsAccuracy = 5f,
            bearing = 0f,
            routeData = route
        )

        var visualLayer by mutableStateOf("standard")
        var visualOrientation by mutableStateOf(MiniMapOrientationMode.DIRECTION_UP)
        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 5f,
                    bearing = 0f,
                    mapType = visualLayer,
                    onToggleMapLayer = { visualLayer = it },
                    orientationMode = visualOrientation,
                    onToggleOrientation = {
                        visualOrientation = if (visualOrientation == MiniMapOrientationMode.DIRECTION_UP) {
                            MiniMapOrientationMode.NORTH_UP
                        } else {
                            MiniMapOrientationMode.DIRECTION_UP
                        }
                    },
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 220.dp)
                )
            }
        }

        // Trigger every visual mini map interaction
        composeRule.onNodeWithTag("home_minimap_layer_toggle").performClick()
        composeRule.onNodeWithTag("home_minimap_compass_toggle").performClick()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").performTouchInput {
            pinch(
                start0 = Offset(centerX - 25f, centerY),
                end0 = Offset(centerX - 95f, centerY),
                start1 = Offset(centerX + 25f, centerY),
                end1 = Offset(centerX + 95f, centerY)
            )
        }
        composeRule.waitForIdle()

        assertEquals("satellite", visualLayer)
        assertEquals(MiniMapOrientationMode.NORTH_UP, visualOrientation)

        // Verify source KMZ geometry & central chainage match are 100% untouched
        assertEquals(originalPointsSnapshot, route.alignments.first().points)
        val matchAfter = ChainageMatcher.match(
            gpsPoint = gps,
            gpsAccuracy = 5f,
            bearing = 0f,
            routeData = route
        )
        assertEquals(matchBefore.chainage?.metres, matchAfter.chainage?.metres)
        assertEquals(matchBefore.effectivePreciseMillimetres, matchAfter.effectivePreciseMillimetres)
    }

    // =========================================================================
    // Scenario 9: Accurate KMZ/KML centreline display + Route Ahead vs Behind
    // =========================================================================
    @Test
    fun scenario09_routeAheadAndBehindSplitPreservesExactGeometryWithoutMutation() {
        val route = buildCommonCentrelineRoute(pointCount = 11, stepMetres = 100.0)
        val pts = route.alignments.first().points
        val originalCopy = pts.toList()
        // Midpoint between vertex 4 and vertex 5 (450 m along 1000 m route)
        val midGps = GeoPoint(
            (pts[4].latitude + pts[5].latitude) / 2.0,
            (pts[4].longitude + pts[5].longitude) / 2.0
        )

        val splitForward = KmzCentrelineMiniMapEngine.splitCentrelineAheadBehind(
            points = pts,
            currentLocation = midGps,
            isIncreasingTravel = true
        )
        assertEquals(originalCopy, pts)
        assertNotNull(splitForward.projectedPoint)
        assertEquals(4, splitForward.splitSegmentIndex)
        assertEquals(6, splitForward.behindPoints.size) // vertices 0..4 + projected mid
        assertEquals(7, splitForward.aheadPoints.size)  // projected mid + vertices 5..10

        val splitReverse = KmzCentrelineMiniMapEngine.splitCentrelineAheadBehind(
            points = pts,
            currentLocation = midGps,
            isIncreasingTravel = false
        )
        assertEquals(splitForward.behindPoints, splitReverse.aheadPoints)
        assertEquals(splitForward.aheadPoints, splitReverse.behindPoints)
    }

    // =========================================================================
    // Scenario 10: Live GPS marker movement & stationary bearing stability
    // =========================================================================
    @Test
    fun scenario10_liveGpsMovementAndStationaryStability() {
        val route = buildCommonCentrelineRoute()
        var currentGps by mutableStateOf(route.alignments.first().points[4])
        var currentBearing by mutableStateOf<Float?>(0f)
        var stationary by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = currentGps,
                    gpsAccuracy = 4f,
                    bearing = currentBearing,
                    speedMps = if (stationary) 0f else 8f,
                    isStationary = stationary,
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        // Move live GPS forward and become stationary with noisy bearing — UI stays stable
        currentGps = route.alignments.first().points[7]
        stationary = true
        currentBearing = 145f
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 11 & 12: Direct selection of LHS and RHS
    // =========================================================================
    @Test
    fun scenario11And12_directLhsAndRhsSelectionControlsLockAndFeedMatching() {
        val route = buildCommonCentrelineRoute()
        val gpsPt = route.alignments.first().points[5]
        var selectedMode by mutableStateOf("AUTO")
        val directionManager = SmartDirectionManager()
        var prefs = SmartDirectionPreferences()

        composeRule.setContent {
            MaterialTheme {
                HomeRouteSideSelectorBar(
                    selectedMode = selectedMode,
                    resolvedAutoSide = null,
                    isManualLocked = selectedMode != "AUTO",
                    isDirectionUncertain = selectedMode == "AUTO",
                    onSelectAuto = {
                        selectedMode = "AUTO"
                        prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)
                        directionManager.onAutoModeSelected()
                    },
                    onSelectLhs = {
                        selectedMode = "LHS"
                        prefs = SmartDirectionPreferences(
                            controlMode = DirectionControlMode.MANUAL_OVERRIDE,
                            manualOverrideSide = "LHS",
                            manualSelectedAtMs = 1_000L
                        )
                        directionManager.onManualDirectionSelected("LHS", 1_000L)
                    },
                    onSelectRhs = {
                        selectedMode = "RHS"
                        prefs = SmartDirectionPreferences(
                            controlMode = DirectionControlMode.MANUAL_OVERRIDE,
                            manualOverrideSide = "RHS",
                            manualSelectedAtMs = 2_000L
                        )
                        directionManager.onManualDirectionSelected("RHS", 2_000L)
                    },
                    cardBgColor = Color.Black,
                    cardBorderColor = Color.DarkGray,
                    isDark = true
                )
            }
        }

        // Initially AUTO + Direction Uncertain
        composeRule.onNodeWithText("Direction Uncertain").assertIsDisplayed()

        // Tap direct LHS
        composeRule.onNodeWithTag("home_side_selector_lhs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("LOCKED · LHS").assertIsDisplayed()
        val lhsState = directionManager.evaluate(
            locationState = LocationState(
                point = gpsPt,
                accuracy = 5f,
                bearing = null,
                speed = 0f,
                status = LocationStatus.READY,
                lastFixTime = 1_500L
            ),
            matchResult = ChainageMatcher.match(gpsPt, 5f, routeData = route, preferredCarriagewaySide = "LHS"),
            routeData = route,
            preferences = prefs,
            nowMs = 1_500L
        )
        assertEquals("LHS", lhsState.confirmedBinarySide)
        assertTrue(lhsState.isManualOverride)

        // Tap direct RHS
        composeRule.onNodeWithTag("home_side_selector_rhs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("LOCKED · RHS").assertIsDisplayed()
        val rhsState = directionManager.evaluate(
            locationState = LocationState(
                point = gpsPt,
                accuracy = 5f,
                bearing = null,
                speed = 0f,
                status = LocationStatus.READY,
                lastFixTime = 2_500L
            ),
            matchResult = ChainageMatcher.match(gpsPt, 5f, routeData = route, preferredCarriagewaySide = "RHS"),
            routeData = route,
            preferences = prefs,
            nowMs = 2_500L
        )
        assertEquals("RHS", rhsState.confirmedBinarySide)
        assertTrue(rhsState.isManualOverride)
    }

    // =========================================================================
    // Scenario 13: Automatic detection in AUTO mode
    // =========================================================================
    @Test
    fun scenario13_autoModeDetectsDirectionAutomaticallyAndShowsUncertainWhenUnreliable() {
        var selectedMode by mutableStateOf("LHS")
        var resolvedAutoSide by mutableStateOf<String?>("LHS")
        var uncertain by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                HomeRouteSideSelectorBar(
                    selectedMode = selectedMode,
                    resolvedAutoSide = resolvedAutoSide,
                    isManualLocked = selectedMode != "AUTO",
                    isDirectionUncertain = uncertain,
                    onSelectAuto = { selectedMode = "AUTO" },
                    onSelectLhs = { selectedMode = "LHS" },
                    onSelectRhs = { selectedMode = "RHS" },
                    cardBgColor = Color.Black,
                    cardBorderColor = Color.DarkGray,
                    isDark = true
                )
            }
        }

        composeRule.onNodeWithTag("home_side_selector_auto").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("AUTO · LHS").assertIsDisplayed()

        // When GPS/movement becomes unreliable in AUTO mode, clearly show Direction Uncertain
        resolvedAutoSide = null
        uncertain = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Direction Uncertain").assertIsDisplayed()
    }

    // =========================================================================
    // Scenario 14: Separate LHS/RHS carriageway matching using actual KMZ/KML
    // =========================================================================
    @Test
    fun scenario14_separateLhsRhsCarriagewayGeometryTakesPriorityOnDirectSelection() {
        val dualRoute = buildSeparateLhsRhsCarriagewayRoute()
        // Place GPS right on the median (equidistant between LHS 12m West and RHS 12m East)
        val metresPerDeg = 111_194.92664455873
        val medianGps = GeoPoint(28.6000 + 500.0 / metresPerDeg, 77.2000)

        val lhsMatch = ChainageMatcher.match(
            gpsPoint = medianGps,
            gpsAccuracy = 5f,
            routeData = dualRoute,
            preferredCarriagewaySide = "LHS",
            configuredLhsOffsetMetres = 20.0, // Actual LHS KMZ carriageway polyline takes priority
            configuredRhsOffsetMetres = 20.0
        )
        assertEquals("align-lhs", lhsMatch.matchedAlignmentId)
        assertEquals("LHS", lhsMatch.detectedSide)
        assertEquals(100_500L, lhsMatch.chainage?.metres ?: -1L)

        val rhsMatch = ChainageMatcher.match(
            gpsPoint = medianGps,
            gpsAccuracy = 5f,
            routeData = dualRoute,
            preferredCarriagewaySide = "RHS",
            configuredLhsOffsetMetres = 20.0, // Actual RHS KMZ carriageway polyline takes priority
            configuredRhsOffsetMetres = 20.0
        )
        assertEquals("align-rhs", rhsMatch.matchedAlignmentId)
        assertEquals("RHS", rhsMatch.detectedSide)
        assertEquals(100_500L, rhsMatch.chainage?.metres ?: -1L)
    }

    // =========================================================================
    // Scenario 15: Offset-based LHS/RHS matching when only common centreline exists
    // =========================================================================
    @Test
    fun scenario15_offsetBasedCarriagewayMatchingWhenOnlyCommonCentrelineExists() {
        val commonRoute = buildCommonCentrelineRoute()
        val originalPts = commonRoute.alignments.first().points.toList()
        val metresPerDeg = 111_194.92664455873
        val lat500m = 28.6000 + 500.0 / metresPerDeg
        val cosLat = kotlin.math.cos(Math.toRadians(lat500m))
        // User is standing 10 m WEST of the northbound centreline (exact LHS carriageway lane!)
        val lhsLaneGps = GeoPoint(lat500m, 77.2000 - 10.0 / (metresPerDeg * cosLat))

        // With 10 m configured LHS offset, GPS on the LHS lane should report near-zero carriageway offset (~0 m)
        val matchedLhs = ChainageMatcher.match(
            gpsPoint = lhsLaneGps,
            gpsAccuracy = 5f,
            routeData = commonRoute,
            preferredCarriagewaySide = "LHS",
            configuredLhsOffsetMetres = 10.0,
            configuredRhsOffsetMetres = 10.0
        )
        assertEquals(500L, matchedLhs.chainage?.metres ?: -1L)
        assertTrue(
            "Expected near-zero carriageway offset on configured 10m LHS lane, got ${matchedLhs.offsetMetres}m",
            matchedLhs.offsetMetres < 1.5
        )

        // Switching to RHS with 10 m RHS offset measures ~20 m away from RHS carriageway lane
        val matchedRhs = ChainageMatcher.match(
            gpsPoint = lhsLaneGps,
            gpsAccuracy = 5f,
            routeData = commonRoute,
            preferredCarriagewaySide = "RHS",
            configuredLhsOffsetMetres = 10.0,
            configuredRhsOffsetMetres = 10.0
        )
        assertEquals(500L, matchedRhs.chainage?.metres ?: -1L)
        assertTrue(
            "Expected ~20m offset when GPS is on LHS lane but RHS (10m East) selected, got ${matchedRhs.offsetMetres}m",
            abs(matchedRhs.offsetMetres - 20.0) < 1.5
        )

        // Original KMZ/KML centreline coordinates must NEVER be modified!
        assertEquals(originalPts, commonRoute.alignments.first().points)
    }

    // =========================================================================
    // Scenario 16: Next 500 m marker, next 1 km milestone, mode & direction
    // =========================================================================
    @Test
    fun scenario16_nextKmPanelUpdates500mMarker1KmMilestoneModeAndDirectionAccurately() {
        val route = buildCommonCentrelineRoute(pointCount = 30, stepMetres = 100.0)
        val tracker = NextKmStoneTracker()

        // Moving increasing (AUTO LHS) at 1+240 -> next 500m = 1+500 (260 m), next 1km = 2+000 (760 m)
        val smartInc = SmartDirectionState(
            detectionState = DirectionDetectionState.LHS_CONFIRMED,
            confirmedSide = "LHS",
            isIncreasingChainage = true,
            directionArrow = "↑",
            isManualOverride = false
        )
        val match1240 = ChainageMatchResult(
            chainage = Chainage.fromMetres(1_240L),
            preciseChainageMillimetres = 1_240L * Chainage.MILLIMETRES_PER_METRE,
            offsetMetres = 2.0,
            confidence = MatchConfidence.HIGH,
            travelDirection = TravelChainageDirection.FORWARD,
            smartDirectionState = smartInc
        )
        val stateInc = tracker.evaluate(
            matchResult = match1240,
            route = route,
            detectedSide = "LHS",
            isAutoDetectedSide = true,
            smartDirectionState = smartInc
        )
        assertTrue(stateInc.isReliable)
        assertEquals("2+000", stateInc.nextChainage)
        assertEquals(760L, stateInc.distanceMetres)
        assertEquals("1+500", stateInc.next500mChainage)
        assertEquals(260L, stateInc.next500mDistanceMetres)
        assertEquals("AUTO", stateInc.selectedModeLabel)
        assertEquals("Increasing", stateInc.travelDirectionLabel)

        // Render NextChainageCard and verify all elements display cleanly
        composeRule.setContent {
            MaterialTheme {
                NextChainageCard(
                    nextChainage = stateInc.nextChainage,
                    distanceText = stateInc.distanceText,
                    detectedSide = stateInc.directionSide,
                    directionArrow = stateInc.directionArrow,
                    distanceMetres = stateInc.distanceMetres,
                    intervalMetres = stateInc.intervalMetres,
                    isReliable = stateInc.isReliable,
                    next500mChainage = stateInc.next500mChainage,
                    next500mDistanceMetres = stateInc.next500mDistanceMetres,
                    selectedModeLabel = stateInc.selectedModeLabel,
                    travelDirectionLabel = stateInc.travelDirectionLabel,
                    cardBgColor = Color.Black,
                    cardBorderColor = Color.DarkGray,
                    mainTextColor = Color.White,
                    subTextColor = Color.LightGray,
                    isDark = true
                )
            }
        }
        composeRule.onNodeWithTag("next_km_stone_value").assertIsDisplayed()
        composeRule.onNodeWithTag("next_500m_marker_info").assertIsDisplayed()
        composeRule.onNodeWithText("500m: 1+500 · 260m").assertIsDisplayed()
        composeRule.onNodeWithTag("next_km_stone_side").assertIsDisplayed()
        composeRule.onNodeWithText("AUTO ↑ LHS").assertIsDisplayed()

        // Reverse direction (Manual RHS) at 1+240 -> next 500m = 1+000 (240 m), next 1km = 1+000 (240 m)
        val smartDec = SmartDirectionState(
            detectionState = DirectionDetectionState.RHS_CONFIRMED,
            confirmedSide = "RHS",
            isIncreasingChainage = false,
            directionArrow = "↓",
            isManualOverride = true
        )
        val stateDec = tracker.evaluate(
            matchResult = match1240.copy(
                travelDirection = TravelChainageDirection.REVERSE,
                smartDirectionState = smartDec
            ),
            route = route,
            detectedSide = "RHS",
            isAutoDetectedSide = false,
            smartDirectionState = smartDec
        )
        assertEquals("1+000", stateDec.nextChainage)
        assertEquals("1+000", stateDec.next500mChainage)
        assertEquals(240L, stateDec.next500mDistanceMetres)
        assertEquals("RHS", stateDec.selectedModeLabel)
        assertEquals("Decreasing", stateDec.travelDirectionLabel)
    }

    // =========================================================================
    // Scenario 17: Weak GPS, unavailable GPS, and offline map fallback
    // =========================================================================
    @Test
    fun scenario17_weakGpsUnavailableGpsAndOfflineTileFallbackBehaveGracefully() {
        val route = buildCommonCentrelineRoute()

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = null,
                    gpsAccuracy = 0f,
                    bearing = null,
                    isGpsWeakOrUnavailable = true,
                    gpsStatusLabel = "GPS Unavailable",
                    animationsEnabled = false,
                    modifier = Modifier.size(320.dp, 200.dp)
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_gps_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("GPS Unavailable").assertIsDisplayed()
        // Offline coverage fallback badge appears clearly when no tiles are cached locally
        composeRule.onNodeWithTag("minimap_offline_coverage_badge").assertIsDisplayed()

        // NextKmStoneTracker must NEVER invent 500 m or 1 km markers when GPS is unavailable
        val tracker = NextKmStoneTracker()
        val unavailableState = tracker.evaluate(
            matchResult = ChainageMatchResult.noRoute(),
            route = route,
            detectedSide = "---",
            isAutoDetectedSide = true
        )
        assertFalse(unavailableState.isReliable)
        assertNull(unavailableState.next500mChainage)
        assertNull(unavailableState.next500mDistanceMetres)
    }

    // =========================================================================
    // Scenario 18: Regression check — project config persistence, calibration
    //              priority & preview mini map intact
    // =========================================================================
    @Test
    fun scenario18_appWideRegressionProjectConfigSerializationAndCalibrationPriority() {
        // 1. ProjectGpsDirectionConfig JSON round-trip preserves LHS/RHS offsets & per-project map layer
        val cfg = ProjectGpsDirectionConfig(
            lhsLateralOffsetMetres = 11.5,
            rhsLateralOffsetMetres = 12.0,
            preferredMapLayer = "satellite"
        )
        val restored = ProjectGpsDirectionConfig.fromJson(cfg.toJson())
        assertEquals(11.5, restored.lhsLateralOffsetMetres, 0.0001)
        assertEquals(12.0, restored.rhsLateralOffsetMetres, 0.0001)
        assertEquals("satellite", restored.preferredMapLayer)

        // 2. Verified chainage correction calibration still holds highest priority over raw KMZ
        val route = buildCommonCentrelineRoute()
        val gps = route.alignments.first().points[5] // 500 m raw KMZ
        val rawMatch = ChainageMatcher.match(
            gpsPoint = gps,
            gpsAccuracy = 5f,
            routeData = route,
            preferredCarriagewaySide = "LHS",
            configuredLhsOffsetMetres = 0.0
        )
        val verifiedCal = KmzManualCalibration(
            routeId = route.id,
            alignmentId = rawMatch.matchedAlignmentId,
            alignmentName = rawMatch.matchedAlignmentName,
            originalKmzMetres = 500L,
            manualReferenceMetres = 545L, // +45 m verified correction
            anchorDistanceAlongMetres = rawMatch.distanceAlongAlignmentMetres,
            anchorLatitude = gps.latitude,
            anchorLongitude = gps.longitude,
            coverageRadiusMetres = 500.0
        )
        val calMatch = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = rawMatch,
            routeData = route,
            calibrations = mapOf("cal-1" to verifiedCal)
        )
        assertEquals(ChainageSource.CUSTOM_CORRECTION, calMatch.source)
        assertEquals(545L, calMatch.chainage?.metres ?: -1L)

        // 3. Embedded MiniMapPreview renders cleanly with compliant provider attribution
        composeRule.setContent {
            MaterialTheme {
                MiniMapPreview(
                    location = gps,
                    bearing = 0f,
                    routeData = route,
                    highwayTag = "NH-48",
                    mapTypePreference = "satellite",
                    modifier = Modifier.size(220.dp, 160.dp)
                )
            }
        }
        composeRule.onNodeWithText(OsmTileManager.ATTRIBUTION_SATELLITE).assertIsDisplayed()
    }
}
