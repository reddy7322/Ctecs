package com.example

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.AlignmentDirectionConvention
import com.example.model.CaptureSnapshot
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.DirectionControlMode
import com.example.model.DirectionDetectionState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionPreferences
import com.example.model.SmartDirectionState
import com.example.navigation.SmartDirectionManager
import com.example.overlay.OverlayTextGenerator
import com.example.parser.KmzParser
import com.example.ui.camera.MiniMapPreview
import com.example.ui.home.NextKmStoneTracker
import com.example.ui.home.ScreensaverChainageStateHolder
import com.example.ui.map.CentrelineMarkerKind
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.map.KmzCentrelineMiniMapEngine
import com.example.ui.weather.LiveHighwayLocationSnapshot
import com.example.ui.weather.WeatherLiveMiniMapCard
import com.example.ui.weather.buildLiveHighwayLocationSnapshot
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
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import kotlin.math.cos

/**
 * Mandatory 10-scenario verification suite covering:
 * - Home Page Display-Only AMOLED KMZ/KML Centreline Mini Map (geodesic 500 m / 1 km markers,
 *   genuine source km/mile stones without fabrication, zero interactive controls/mutations)
 * - App-Wide Display-Only Mini Map Enforcement
 * - Automatic KMZ/KML LHS/RHS Detection (travel-direction relative forward & reverse, parallel
 *   carriageways, closely spaced roads, inner/outer lanes, slow walking 1-5 km/h & highway speeds,
 *   GPS drift/weak signal/loss, and app-wide consistency across all modules).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeMiniMapAndLhsRhsDetectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ChainageMatcher.clearCache()
    }

    private fun metresToLatDeg(m: Double): Double = m / 111_111.0
    private fun metresToLngDeg(m: Double, latDeg: Double): Double =
        m / (111_111.0 * cos(Math.toRadians(latDeg)))

    private fun parseKml(kmlXml: String, fileName: String = "test_route.kml"): RouteData {
        val stream = ByteArrayInputStream(kmlXml.toByteArray(StandardCharsets.UTF_8))
        return KmzParser.parseKmlStream(stream, fileName)
    }

    private fun buildStraightEastWestRoute(routeId: String = "ew_route"): RouteData {
        val lat = 19.1000
        val startLng = 72.9000
        val pts = (0..20).map { i ->
            GeoPoint(lat, startLng + metresToLngDeg(i * 100.0, lat))
        }
        return RouteData(
            id = routeId,
            name = "NH-48 East-West Corridor",
            fileName = "$routeId.kmz",
            markers = listOf(
                RouteMarker("m0", "KM 0+000", Chainage.fromMetres(0L), pts.first()),
                RouteMarker("m2", "KM 2+000", Chainage.fromMetres(2_000L), pts.last())
            ),
            alignments = listOf(
                RouteAlignment("ew_main", "NH-48 Centreline", pts, direction = "INCREASING", carriagewayType = "MAIN")
            ),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage.fromMetres(0L),
            endChainage = Chainage.fromMetres(2_000L)
        )
    }

    // -------------------------------------------------------------------------
    // Scenario 1 & 2: Actual KMZ/KML Centreline Geometry, Geodesic 500 m & 1 km
    // Markers (NOT Straight-Line), and Genuine Source KM/Mile Stones Only
    // -------------------------------------------------------------------------
    @Test
    fun scenario1And2_centrelineGeometryGeodesicMarkersAndNoInventedPhysicalStones() {
        // Build a U-shaped KML polyline (~2,200 m route length, straight-line endpoint distance only ~200 m!)
        // Leg 1: North 1,000 m; Leg 2: East 200 m; Leg 3: South 1,000 m.
        val baseLat = 20.0000
        val baseLng = 73.0000
        val northLat = baseLat + metresToLatDeg(1_000.0)
        val eastLng = baseLng + metresToLngDeg(200.0, baseLat)

        // KML without any physical km/mile stones
        val purePolylineKml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>U-Turn Bypass Project</name>
                <Placemark>
                  <name>Main Centreline</name>
                  <LineString>
                    <coordinates>
                      $baseLng,$baseLat,0
                      $baseLng,$northLat,0
                      $eastLng,$northLat,0
                      $eastLng,$baseLat,0
                    </coordinates>
                  </LineString>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()

        val pureRoute = parseKml(purePolylineKml, "uturn_no_stones.kml")
        val modelNoStones = KmzCentrelineMiniMapEngine.buildModel(pureRoute)

        // 1. Exact geometry preserved
        assertTrue(modelNoStones.hasCentreline)
        assertEquals(4, modelNoStones.primaryCentrelinePoints.size)
        val straightLineEndpointDistM = GeoUtils.distanceMetres(
            modelNoStones.primaryCentrelinePoints.first(),
            modelNoStones.primaryCentrelinePoints.last()
        )
        assertTrue("Straight-line endpoint distance should be ~200m, was $straightLineEndpointDistM", straightLineEndpointDistM < 250.0)
        assertTrue("Actual route length must be ~2200m, was ${modelNoStones.totalRouteLengthMetres}", modelNoStones.totalRouteLengthMetres in 2150.0..2250.0)

        // 2. Geodesic 500 m markers (500 m, 1500 m) and 1 km milestones (1 km, 2 km)
        assertEquals(2, modelNoStones.calculated500mMarkers.size)
        assertEquals(2, modelNoStones.calculated1kmMarkers.size)
        assertEquals(500.0, modelNoStones.calculated500mMarkers[0].distanceAlongRouteMetres, 0.1)
        assertEquals(1500.0, modelNoStones.calculated500mMarkers[1].distanceAlongRouteMetres, 0.1)
        assertEquals(1000.0, modelNoStones.calculated1kmMarkers[0].distanceAlongRouteMetres, 0.1)
        assertEquals(2000.0, modelNoStones.calculated1kmMarkers[1].distanceAlongRouteMetres, 0.1)

        // Verify 1 km marker is right near the top-left corner (northLat, baseLng) along the route, NOT straight-line!
        val dist1kmToCorner = GeoUtils.distanceMetres(
            modelNoStones.calculated1kmMarkers[0].point,
            GeoPoint(northLat, baseLng)
        )
        assertTrue("1 km marker must follow actual route corner within 10m, was $dist1kmToCorner", dist1kmToCorner < 10.0)

        // Verify 2 km marker is 200m north of bottom-right endpoint along Leg 3 (geodesic route distance = 2000m!)
        val expected2kmPt = GeoPoint(baseLat + metresToLatDeg(200.0), eastLng)
        val dist2kmToExpected = GeoUtils.distanceMetres(modelNoStones.calculated1kmMarkers[1].point, expected2kmPt)
        assertTrue("2 km marker must sit along Leg 3 at 2000m route distance, error=$dist2kmToExpected", dist2kmToExpected < 15.0)

        // CRITICAL: ZERO invented physical kilometre or mile stones when absent from source KML!
        assertTrue("Must NEVER invent physical km/mile stones when absent", modelNoStones.sourcePhysicalStones.isEmpty())
        assertTrue(modelNoStones.calculated500mMarkers.all { !it.isFromSourceData && it.kind == CentrelineMarkerKind.CALCULATED_500M })
        assertTrue(modelNoStones.calculated1kmMarkers.all { !it.isFromSourceData && it.kind == CentrelineMarkerKind.CALCULATED_1KM })

        // Now verify a KML that DOES contain real physical KM stones & Mile stones distinguishes them cleanly!
        val withStonesKml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>NH-48 With Physical Stones</name>
                <Placemark>
                  <name>Main Centreline</name>
                  <LineString>
                    <coordinates>
                      $baseLng,$baseLat,0
                      $baseLng,$northLat,0
                    </coordinates>
                  </LineString>
                </Placemark>
                <Placemark>
                  <name>KM Stone 12</name>
                  <Point><coordinates>$baseLng,$baseLat,0</coordinates></Point>
                </Placemark>
                <Placemark>
                  <name>Mile Stone 8</name>
                  <Point><coordinates>$baseLng,$northLat,0</coordinates></Point>
                </Placemark>
              </Document>
            </kml>
        """.trimIndent()
        val stonesRoute = parseKml(withStonesKml, "with_stones.kml")
        val modelWithStones = KmzCentrelineMiniMapEngine.buildModel(stonesRoute)
        assertEquals(1, modelWithStones.sourceKmStones.size)
        assertEquals(1, modelWithStones.sourceMileStones.size)
        assertTrue(modelWithStones.sourcePhysicalStones.all { it.isFromSourceData })
    }

    // -------------------------------------------------------------------------
    // Scenario 3 & 10: GPS Location Display Only & App-Wide Non-Interactive Rule
    // -------------------------------------------------------------------------
    @Test
    fun scenario3And10_miniMapsDisplayGpsWithoutInteractiveControlsOrAppMutations() {
        val route = buildStraightEastWestRoute()
        val gps = route.alignments.first().points[5]

        composeRule.setContent {
            MaterialTheme {
                HomeKmzCentrelineMiniMap(
                    routeData = route,
                    location = gps,
                    gpsAccuracy = 4.5f,
                    bearing = 90f,
                    isVisible = true,
                    animationsEnabled = false
                )
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("home_kmz_centreline_canvas").assertIsDisplayed()
        // Only the two strictly visual controls (compass orientation & Normal/Satellite switch) are allowed
        composeRule.onNodeWithTag("home_minimap_layer_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("home_minimap_compass_toggle").assertIsDisplayed()
        composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).assertCountEquals(2)
        // Zero zoom/recenter/calibration buttons
        composeRule.onNodeWithTag("home_map_zoom_in").assertDoesNotExist()
        composeRule.onNodeWithTag("home_map_zoom_out").assertDoesNotExist()
        composeRule.onNodeWithTag("home_map_recenter").assertDoesNotExist()
        composeRule.onNodeWithTag("home_calibration_bulb").assertDoesNotExist()
    }

    @Test
    fun scenario10b_weatherAndPreviewMiniMapsEnforceDisplayOnlyNoControls() {
        val route = buildStraightEastWestRoute()
        val gps = route.alignments.first().points[4]

        composeRule.setContent {
            MaterialTheme {
                WeatherLiveMiniMapCard(
                    activeRoute = route,
                    liveHighwayLocation = LiveHighwayLocationSnapshot(
                        currentChainageText = "0+400",
                        sideOfRoad = "LHS",
                        latitude = gps.latitude,
                        longitude = gps.longitude,
                        isGpsLive = true
                    ),
                    vehicleBearingDegrees = 90f,
                    shouldAnimate = false
                )
                MiniMapPreview(
                    location = gps,
                    bearing = 90f,
                    routeData = route,
                    highwayTag = "NH-48",
                    interactive = true // even if legacy caller passes interactive=true, display-only is strictly enforced
                )
            }
        }

        composeRule.onNodeWithTag("weather_live_mini_map_card").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_minimap_zoom_in").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_minimap_zoom_out").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_minimap_recenter").assertDoesNotExist()
        composeRule.onNodeWithTag("preview_map_zoom_in").assertDoesNotExist()
        composeRule.onNodeWithTag("preview_map_zoom_out").assertDoesNotExist()
        composeRule.onNodeWithTag("preview_map_recenter").assertDoesNotExist()
    }

    // -------------------------------------------------------------------------
    // Scenario 4: Forward & Reverse Travel LHS/RHS Detection (Travel-Relative!)
    // -------------------------------------------------------------------------
    @Test
    fun scenario4_forwardAndReverseTravelInterpretsLhsRhsRelativeToTravelDirection() {
        // East-West highway (90° East = Forward). North edge (+8m North) is:
        // - LEFT (LHS) when travelling East (90°, FORWARD)
        // - RIGHT (RHS) when travel direction reverses to West (270°, REVERSE)!
        val ewRoute = buildStraightEastWestRoute()
        val baseLat = 19.1000
        val startLng = 72.9000
        val north8mLat = baseLat + metresToLatDeg(8.0)
        val manager = SmartDirectionManager()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        // 1. Travel FORWARD (East, 90°) along the North edge (+8m) -> LHS!
        var t = 100_000L
        var state = SmartDirectionState.alignmentUnavailable()
        for (xMetres in listOf(200.0, 220.0, 240.0)) {
            val pt = GeoPoint(north8mLat, startLng + metresToLngDeg(xMetres, baseLat))
            val loc = LocationState(
                status = LocationStatus.READY,
                point = pt,
                accuracy = 4f,
                speed = 12f,
                bearing = 90f,
                lastFixTime = t
            )
            val match = ChainageMatcher.match(pt, 4f, 90f, ewRoute, fixTimeMs = t)
            state = manager.evaluate(loc, match, ewRoute, prefs, nowMs = t)
            t += 2_000L
        }
        assertEquals(DirectionDetectionState.LHS_CONFIRMED, state.detectionState)
        assertEquals("LHS", state.confirmedSide)
        assertEquals("FORWARD", state.travelDirectionRelativeToRoute)
        assertEquals(true, state.isIncreasingChainage)

        // 2. Turn around and travel REVERSE (West, 270°) along the SAME North edge (+8m) -> flips to RHS!
        for (xMetres in listOf(225.0, 205.0, 185.0)) {
            val pt = GeoPoint(north8mLat, startLng + metresToLngDeg(xMetres, baseLat))
            val loc = LocationState(
                status = LocationStatus.READY,
                point = pt,
                accuracy = 4f,
                speed = 12f,
                bearing = 270f,
                lastFixTime = t
            )
            val match = ChainageMatcher.match(pt, 4f, 270f, ewRoute, fixTimeMs = t)
            state = manager.evaluate(loc, match, ewRoute, prefs, nowMs = t)
            t += 2_000L
        }
        assertEquals(DirectionDetectionState.RHS_CONFIRMED, state.detectionState)
        assertEquals("RHS", state.confirmedSide)
        assertEquals("REVERSE", state.travelDirectionRelativeToRoute)
        assertEquals(false, state.isIncreasingChainage)
    }

    // -------------------------------------------------------------------------
    // Scenario 5: Parallel Carriageways & Closely Spaced Roads
    // -------------------------------------------------------------------------
    @Test
    fun scenario5_parallelCarriagewaysAndCloselySpacedRoadsPreventFalseSwitching() {
        val baseLat = 28.5000
        val baseLng = 77.2000
        val dLng10m = metresToLngDeg(10.0, baseLat)
        val stepLat = metresToLatDeg(50.0)

        // Opposite-direction dual carriageways separated by 10m: LHS Northbound (0°), RHS Southbound (180°)
        val lhsPts = (0..10).map { i -> GeoPoint(baseLat + i * stepLat, baseLng) }
        val rhsPts = (0..10).map { i -> GeoPoint(baseLat + (10 - i) * stepLat, baseLng + dLng10m) }
        val dualRoute = RouteData(
            id = "dual_parallel",
            name = "Expressway Parallel",
            fileName = "dual_parallel.kmz",
            markers = listOf(
                RouteMarker("m0", "KM 0+000", Chainage(0L), lhsPts.first()),
                RouteMarker("m1", "KM 0+500", Chainage(500L), lhsPts.last())
            ),
            alignments = listOf(
                RouteAlignment("align_lhs", "Expressway LHS", lhsPts, direction = "INCREASING", carriagewayType = "LHS"),
                RouteAlignment("align_rhs", "Expressway RHS", rhsPts, direction = "DECREASING", carriagewayType = "RHS")
            ),
            bounds = GeoBounds.fromPoints(lhsPts + rhsPts),
            startChainage = Chainage(0L),
            endChainage = Chainage(500L)
        )

        val manager = SmartDirectionManager()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        // 5a. Stationary exactly equidistant between LHS & RHS (5m each) on cold start -> UNCERTAIN (never guesses!)
        val midPt = GeoPoint(baseLat + 5 * stepLat, baseLng + dLng10m * 0.5)
        val stationaryMid = manager.evaluate(
            LocationState(status = LocationStatus.READY, point = midPt, accuracy = 5f, speed = 0f, bearing = null, lastFixTime = 10_000L),
            ChainageMatcher.match(midPt, 5f, null, dualRoute, fixTimeMs = 10_000L),
            dualRoute,
            prefs,
            nowMs = 10_000L
        )
        assertEquals(DirectionDetectionState.DIRECTION_UNCERTAIN, stationaryMid.detectionState)
        assertNull("Equidistant stationary position must never guess LHS/RHS", stationaryMid.confirmedSide)

        // 5b. Vehicle moving South (180°) on RHS, then GPS drifts 2m closer to LHS (only 3m from LHS, 7m from RHS):
        // Heading alignment + continuity hysteresis MUST keep RHS locked!
        var t = 20_000L
        var state = stationaryMid
        val southTrack = listOf(
            GeoPoint(baseLat + 8 * stepLat, baseLng + dLng10m), // directly on RHS
            GeoPoint(baseLat + 7 * stepLat, baseLng + dLng10m), // directly on RHS
            GeoPoint(baseLat + 6 * stepLat, baseLng + metresToLngDeg(3.0, baseLat)) // drifted 2m closer to LHS!
        )
        for (pt in southTrack) {
            val loc = LocationState(status = LocationStatus.READY, point = pt, accuracy = 5f, speed = 20f, bearing = 180f, lastFixTime = t)
            state = manager.evaluate(loc, ChainageMatcher.match(pt, 5f, 180f, dualRoute, fixTimeMs = t), dualRoute, prefs, nowMs = t)
            t += 2_000L
        }
        assertEquals(DirectionDetectionState.RHS_CONFIRMED, state.detectionState)
        assertEquals("RHS", state.confirmedSide)
        assertEquals("RHS Carriageway", state.carriagewayLabel)
    }

    // -------------------------------------------------------------------------
    // Scenario 6: Inner Lane & Outer Lane Classification From Source KMZ/KML
    // -------------------------------------------------------------------------
    @Test
    fun scenario6_innerAndOuterLaneClassificationWhereSourceDataProvidesInfo() {
        val baseLat = 19.2000
        val endLat = baseLat + metresToLatDeg(1_000.0)
        val medianLng = 72.8500
        val lhsInnerLng = medianLng - metresToLngDeg(4.0, baseLat)
        val lhsOuterLng = medianLng - metresToLngDeg(9.0, baseLat)
        val rhsInnerLng = medianLng + metresToLngDeg(4.0, baseLat)
        val rhsOuterLng = medianLng + metresToLngDeg(9.0, baseLat)

        val multiLaneKml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>4-Lane Multi-Lane Expressway</name>
                <Folder>
                  <name>LHS</name>
                  <Placemark>
                    <name>Inner Lane</name>
                    <LineString><coordinates>$lhsInnerLng,$baseLat,0 $lhsInnerLng,$endLat,0</coordinates></LineString>
                  </Placemark>
                  <Placemark>
                    <name>Outer Lane</name>
                    <LineString><coordinates>$lhsOuterLng,$baseLat,0 $lhsOuterLng,$endLat,0</coordinates></LineString>
                  </Placemark>
                </Folder>
                <Folder>
                  <name>RHS</name>
                  <Placemark>
                    <name>Inner Lane</name>
                    <LineString><coordinates>$rhsInnerLng,$baseLat,0 $rhsInnerLng,$endLat,0</coordinates></LineString>
                  </Placemark>
                  <Placemark>
                    <name>Outer Lane</name>
                    <LineString><coordinates>$rhsOuterLng,$baseLat,0 $rhsOuterLng,$endLat,0</coordinates></LineString>
                  </Placemark>
                </Folder>
              </Document>
            </kml>
        """.trimIndent()

        val multiLaneRoute = parseKml(multiLaneKml, "multilane.kml")
        assertEquals(4, multiLaneRoute.alignments.size)

        val manager = SmartDirectionManager()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        // Position on LHS Inner Lane going North (0°)
        val ptInner = GeoPoint(baseLat + metresToLatDeg(200.0), lhsInnerLng)
        val innerState = manager.evaluate(
            LocationState(status = LocationStatus.READY, point = ptInner, accuracy = 3f, speed = 15f, bearing = 0f, lastFixTime = 50_000L),
            ChainageMatcher.match(ptInner, 3f, 0f, multiLaneRoute, fixTimeMs = 50_000L),
            multiLaneRoute,
            prefs,
            nowMs = 50_000L
        )
        assertEquals("LHS", innerState.confirmedSide)
        assertEquals("Inner Lane", innerState.laneLabel)

        // Move cleanly onto LHS Outer Lane (beyond continuity hysteresis)
        val ptOuter = GeoPoint(baseLat + metresToLatDeg(250.0), lhsOuterLng)
        val outerState = manager.evaluate(
            LocationState(status = LocationStatus.READY, point = ptOuter, accuracy = 3f, speed = 15f, bearing = 0f, lastFixTime = 52_000L),
            ChainageMatcher.match(ptOuter, 3f, 0f, multiLaneRoute, fixTimeMs = 52_000L),
            multiLaneRoute,
            prefs,
            nowMs = 52_000L
        )
        assertEquals("LHS", outerState.confirmedSide)
        assertEquals("Outer Lane", outerState.laneLabel)

        // Single unmarked centreline must NOT invent lane metadata
        val plainManager = SmartDirectionManager()
        val plainRoute = buildStraightEastWestRoute("plain_no_lanes")
        val plainPt = GeoPoint(19.1000 + metresToLatDeg(7.0), 72.9000 + metresToLngDeg(300.0, 19.1000))
        val plainState = plainManager.evaluate(
            LocationState(status = LocationStatus.READY, point = plainPt, accuracy = 4f, speed = 10f, bearing = 90f, lastFixTime = 60_000L),
            ChainageMatcher.match(plainPt, 4f, 90f, plainRoute, fixTimeMs = 60_000L),
            plainRoute,
            prefs,
            nowMs = 60_000L
        )
        assertEquals("LHS", plainState.confirmedSide)
        assertNull("Single centreline without lane data must not invent laneLabel", plainState.laneLabel)
    }

    // -------------------------------------------------------------------------
    // Scenario 7: Stable Detection During Slow Walking (1-5 km/h) & High Speed
    // -------------------------------------------------------------------------
    @Test
    fun scenario7_stableDetectionDuringSlowWalkingWithoutBearingAndHighSpeedDriving() {
        val ewRoute = buildStraightEastWestRoute("speed_route")
        val baseLat = 19.1000
        val startLng = 72.9000
        val manager = SmartDirectionManager()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        // 7a. Slow walking at ~1.2 km/h (0.33 m/s) with bearing = null and subtle ±1.2m GPS lateral wobble
        var t = 200_000L
        var xM = 100.0
        val wobbleOffsets = listOf(6.5, 5.4, 7.2, 5.8, 6.9, 5.5, 6.4, 7.0)
        var lastWalkState = SmartDirectionState.alignmentUnavailable()
        for (northOffsetM in wobbleOffsets) {
            xM += 1.0 // 1 m every 3 s = 0.33 m/s = 1.2 km/h walking
            val pt = GeoPoint(baseLat + metresToLatDeg(northOffsetM), startLng + metresToLngDeg(xM, baseLat))
            val loc = LocationState(
                status = LocationStatus.READY,
                point = pt,
                accuracy = 5f,
                speed = 0.33f,
                bearing = null, // no sensor bearing during slow walking!
                lastFixTime = t
            )
            lastWalkState = manager.evaluate(loc, ChainageMatcher.match(pt, 5f, null, ewRoute, fixTimeMs = t), ewRoute, prefs, nowMs = t)
            assertEquals("Slow walking must stay stably locked on LHS without flicker", "LHS", lastWalkState.confirmedSide)
            t += 3_000L
        }
        assertEquals("FORWARD", lastWalkState.travelDirectionRelativeToRoute)

        // 7b. High-speed driving at 108 km/h (30 m/s) heading East on South edge (-8m) -> cleanly flips & stays RHS
        val hsManager = SmartDirectionManager()
        var hsState = SmartDirectionState.alignmentUnavailable()
        var hsTime = 300_000L
        for (step in 0..5) {
            val pt = GeoPoint(baseLat - metresToLatDeg(8.0), startLng + metresToLngDeg(100.0 + step * 30.0, baseLat))
            val loc = LocationState(
                status = LocationStatus.READY,
                point = pt,
                accuracy = 4f,
                speed = 30f, // 108 km/h
                bearing = 90f,
                lastFixTime = hsTime
            )
            hsState = hsManager.evaluate(loc, ChainageMatcher.match(pt, 4f, 90f, ewRoute, fixTimeMs = hsTime), ewRoute, prefs, nowMs = hsTime)
            assertEquals("High-speed highway driving must hold RHS steadily", "RHS", hsState.confirmedSide)
            hsTime += 1_000L
        }
        assertEquals(DirectionDetectionState.RHS_CONFIRMED, hsState.detectionState)
    }

    // -------------------------------------------------------------------------
    // Scenario 8: GPS Drift, Poor Accuracy & Temporary/Prolonged Signal Loss
    // -------------------------------------------------------------------------
    @Test
    fun scenario8_gpsDriftPoorAccuracyAndSignalLossNeverGuess() {
        val ewRoute = buildStraightEastWestRoute("drift_route")
        val baseLat = 19.1000
        val startLng = 72.9000
        val manager = SmartDirectionManager()
        val prefs = SmartDirectionPreferences(controlMode = DirectionControlMode.AUTO)

        // Cold start with poor accuracy (45 m) -> GPS_SIGNAL_WEAK with null side
        val ptLhs = GeoPoint(baseLat + metresToLatDeg(7.0), startLng + metresToLngDeg(200.0, baseLat))
        val coldWeak = manager.evaluate(
            LocationState(status = LocationStatus.POOR_ACCURACY, point = ptLhs, accuracy = 45f, speed = 5f, bearing = 90f, lastFixTime = 10_000L),
            ChainageMatcher.match(ptLhs, 45f, 90f, ewRoute, fixTimeMs = 10_000L),
            ewRoute,
            prefs,
            nowMs = 10_000L
        )
        assertEquals(DirectionDetectionState.GPS_SIGNAL_WEAK, coldWeak.detectionState)
        assertNull(coldWeak.confirmedSide)

        // Confirm LHS with reliable GPS
        val confirmed = manager.evaluate(
            LocationState(status = LocationStatus.READY, point = ptLhs, accuracy = 4f, speed = 10f, bearing = 90f, lastFixTime = 12_000L),
            ChainageMatcher.match(ptLhs, 4f, 90f, ewRoute, fixTimeMs = 12_000L),
            ewRoute,
            prefs,
            nowMs = 12_000L
        )
        assertEquals("LHS", confirmed.confirmedSide)

        // Single noisy GPS drift spike to opposite side (-8m South) -> MUST NOT flip!
        val spikePt = GeoPoint(baseLat - metresToLatDeg(8.0), startLng + metresToLngDeg(220.0, baseLat))
        val afterSpike = manager.evaluate(
            LocationState(status = LocationStatus.READY, point = spikePt, accuracy = 6f, speed = 10f, bearing = 90f, lastFixTime = 14_000L),
            ChainageMatcher.match(spikePt, 6f, 90f, ewRoute, fixTimeMs = 14_000L),
            ewRoute,
            prefs,
            nowMs = 14_000L
        )
        assertEquals("Single GPS spike must be rejected by hysteresis", "LHS", afterSpike.confirmedSide)

        // Brief signal loss (3 seconds) -> retains last reliable LHS
        val briefLoss = manager.evaluate(
            LocationState(status = LocationStatus.STALE, point = ptLhs, accuracy = 60f, speed = null, bearing = null, lastFixTime = 14_000L),
            ChainageMatcher.match(ptLhs, 60f, null, ewRoute, fixTimeMs = 14_000L),
            ewRoute,
            prefs,
            nowMs = 17_000L
        )
        assertEquals("Brief 3s GPS drop should retain last reliable LHS", "LHS", briefLoss.confirmedSide)

        // Prolonged signal loss (35 seconds) -> expires stale retention and reports GPS_SIGNAL_WEAK (never guesses!)
        val prolongedLoss = manager.evaluate(
            LocationState(status = LocationStatus.STALE, point = ptLhs, accuracy = 60f, speed = null, bearing = null, lastFixTime = 14_000L),
            ChainageMatcher.match(ptLhs, 60f, null, ewRoute, fixTimeMs = 14_000L),
            ewRoute,
            prefs,
            nowMs = 50_000L
        )
        assertEquals(DirectionDetectionState.GPS_SIGNAL_WEAK, prolongedLoss.detectionState)
        assertNull("Prolonged GPS loss must report GPS_SIGNAL_WEAK rather than guessing stale side", prolongedLoss.confirmedSide)
    }

    // -------------------------------------------------------------------------
    // Scenario 9: Consistent LHS/RHS Across All App Modules
    // -------------------------------------------------------------------------
    @Test
    fun scenario9_consistentLhsRhsAcrossHomeCameraWeatherScreensaverAndNavigation() {
        val route = buildStraightEastWestRoute("consistency_route")
        val pt = GeoPoint(19.1000 + metresToLatDeg(8.0), 72.9000 + metresToLngDeg(500.0, 19.1000))
        val loc = LocationState(status = LocationStatus.READY, point = pt, accuracy = 4f, speed = 15f, bearing = 90f, lastFixTime = 50_000L)
        val manager = SmartDirectionManager()
        val matchBase = ChainageMatcher.match(pt, 4f, 90f, route, fixTimeMs = 50_000L)
        val dirState = manager.evaluate(loc, matchBase, route, SmartDirectionPreferences(), nowMs = 50_000L)
        assertEquals("LHS", dirState.confirmedSide)

        val enrichedMatch = matchBase.copy(detectedSide = dirState.confirmedSide ?: "Unknown", smartDirectionState = dirState)
        val opposingProfile = ProjectProfile(highwayId = "NH-48", roadSide = RoadSide.RHS) // intentionally opposite!

        // 1. Camera / EXIF Overlay
        val snap = CaptureSnapshot(
            timestamp = 50_000L,
            location = pt,
            gpsAccuracy = 4f,
            matchResult = enrichedMatch,
            projectProfile = opposingProfile,
            overlayConfig = OverlayConfig(showChainage = true, showProjectInfo = true)
        )
        val (cameraSide, useOverride) = OverlayTextGenerator.resolveAuthoritativeCaptureSide(snap)
        assertTrue(useOverride)
        assertEquals("LHS", cameraSide)

        // 2. Weather Highway Snapshot
        val weatherSnap = buildLiveHighwayLocationSnapshot(
            matchResult = enrichedMatch,
            locationState = loc,
            activeRoute = route,
            projectProfile = opposingProfile,
            resolvedLocationName = "NH-48 Bypass",
            lastKnownValid = null,
            nowMs = 50_000L
        )
        assertEquals("LHS", weatherSnap.sideOfRoad)

        // 3. Home Next KM Stone Tracker
        val nextKm = NextKmStoneTracker().evaluate(enrichedMatch, route, enrichedMatch.detectedSide, true, dirState)
        assertEquals("LHS", nextKm.directionSide)

        // 4. Screensaver / AOD State Holder
        val screensaverState = ScreensaverChainageStateHolder().resolve(
            matchResult = enrichedMatch,
            route = route,
            hasGpsFix = true,
            projectRoadSide = RoadSide.RHS,
            locationState = loc,
            nowMs = 50_000L
        )
        assertEquals("LHS", screensaverState.reliableSide)

        // 5. Uncertain state consistency: ALL modules omit/report uncertain rather than falling back to opposingProfile RHS!
        val uncertainDir = SmartDirectionState(
            detectionState = DirectionDetectionState.DIRECTION_UNCERTAIN,
            confirmedSide = null,
            isIncreasingChainage = null
        )
        val uncertainMatch = enrichedMatch.copy(detectedSide = "Unknown", smartDirectionState = uncertainDir)
        val (camUncertainSide, _) = OverlayTextGenerator.resolveAuthoritativeCaptureSide(snap.copy(matchResult = uncertainMatch))
        assertNull("Camera must omit side when uncertain", camUncertainSide)

        val weatherUncertain = buildLiveHighwayLocationSnapshot(
            matchResult = uncertainMatch,
            locationState = loc,
            activeRoute = route,
            projectProfile = opposingProfile,
            resolvedLocationName = "NH-48 Bypass",
            lastKnownValid = weatherSnap,
            nowMs = 52_000L
        )
        assertEquals("Weather must not invent RHS when SmartDirectionState is uncertain", "", weatherUncertain.sideOfRoad)

        val screensaverUncertain = ScreensaverChainageStateHolder().resolve(
            matchResult = uncertainMatch,
            route = route,
            hasGpsFix = true,
            projectRoadSide = RoadSide.RHS,
            locationState = loc,
            nowMs = 52_000L
        )
        assertNull("Screensaver must not fall back to RHS when uncertain", screensaverUncertain.reliableSide)
    }
}
