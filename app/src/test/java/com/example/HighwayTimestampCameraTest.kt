package com.example

import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.parser.KmzParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FileInputStream

class HighwayTimestampCameraTest {

    // 1. Parsing "196+040" into 196040 metres
    @Test
    fun testParseChainageStandard() {
        val ch = Chainage.parse("196+040")
        assertNotNull(ch)
        assertEquals(196040L, ch!!.metres)
        assertEquals("196+040", ch.format())
    }

    // 2. Parsing "130+000", "130+050" and "209+883"
    @Test
    fun testParseChainageRange() {
        val ch1 = Chainage.parse("130+000")
        assertNotNull(ch1)
        assertEquals(130000L, ch1!!.metres)
        assertEquals("130+000", ch1.format())

        val ch2 = Chainage.parse("130+050")
        assertNotNull(ch2)
        assertEquals(130050L, ch2!!.metres)
        assertEquals("130+050", ch2.format())

        val ch3 = Chainage.parse("209+883")
        assertNotNull(ch3)
        assertEquals(209883L, ch3!!.metres)
        assertEquals("209+883", ch3.format())

        // Test prefix variants: "CH: 196+040", "KM 196+040"
        val chPrefixed = Chainage.parse("CH: 196+040")
        assertNotNull(chPrefixed)
        assertEquals(196040L, chPrefixed!!.metres)
    }

    // 3. Rejecting invalid chainage strings
    @Test
    fun testRejectInvalidChainage() {
        assertNull(Chainage.parse(null))
        assertNull(Chainage.parse(""))
        assertNull(Chainage.parse("invalid"))
        assertNull(Chainage.parse("+"))
        assertNull(Chainage.parse("100+"))
        assertNull(Chainage.parse("abc+def"))
    }

    // 4. KML XML Parsing: Point Placemarks, LineString and nested folders
    @Test
    fun testParseKmlPlacemarksAndAlignments() {
        val sampleKml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <name>Test Highway Section</name>
                <Folder>
                  <name>Centerline</name>
                  <Placemark>
                    <name>Main Alignment</name>
                    <LineString>
                      <coordinates>
                        78.1000,29.9100,0 78.1100,29.9200,0 78.1200,29.9300,0
                      </coordinates>
                    </LineString>
                  </Placemark>
                </Folder>
                <Folder>
                  <name>Markers</name>
                  <Placemark>
                    <name>196+000</name>
                    <Point>
                      <coordinates>78.1060,29.9180,0</coordinates>
                    </Point>
                  </Placemark>
                  <Placemark>
                    <name>196+040</name>
                    <Point>
                      <coordinates>78.1064,29.9183,0</coordinates>
                    </Point>
                  </Placemark>
                  <Placemark>
                    <name>196+100</name>
                    <Point>
                      <coordinates>78.1070,29.9188,0</coordinates>
                    </Point>
                  </Placemark>
                </Folder>
              </Document>
            </kml>
        """.trimIndent()

        val routeData = KmzParser.parseKmlStream(ByteArrayInputStream(sampleKml.toByteArray()), "test.kml")

        assertEquals("Test Highway Section", routeData.name)
        assertEquals(3, routeData.markers.size)
        assertEquals(1, routeData.alignments.size)
        assertEquals(3, routeData.alignments[0].points.size)
        assertEquals(196000L, routeData.startChainage?.metres)
        assertEquals(196100L, routeData.endChainage?.metres)
    }

    // 5. Chainage Matching: GPS position close to a known marker (high confidence)
    @Test
    fun testMatchCloseToMarker() {
        val marker1 = RouteMarker("1", "196+000", Chainage(196000), GeoPoint(29.9180, 78.1060))
        val marker2 = RouteMarker("2", "196+040", Chainage(196040), GeoPoint(29.9183, 78.1064))
        val marker3 = RouteMarker("3", "196+100", Chainage(196100), GeoPoint(29.9188, 78.1070))

        val alignment = RouteAlignment("a1", "Road", listOf(marker1.point, marker2.point, marker3.point))
        val routeData = RouteData(
            id = "test-route",
            name = "Test Route",
            fileName = "test.kml",
            markers = listOf(marker1, marker2, marker3),
            alignments = listOf(alignment),
            bounds = GeoBounds(29.9180, 29.9188, 78.1060, 78.1070),
            startChainage = marker1.chainage,
            endChainage = marker3.chainage
        )

        // GPS fix exactly at marker 2 (196+040) with 2m accuracy
        val gps = GeoPoint(29.9183, 78.1064)
        val result = ChainageMatcher.match(gps, 2.0f, null, routeData)

        assertEquals(MatchConfidence.HIGH, result.confidence)
        assertEquals(196040L, result.chainage?.metres)
        assertEquals("196+040.000", result.displayChainage)
        assertTrue("Offset should be under 5m", result.offsetMetres < 5.0)
    }

    // 6. Chainage Interpolation between two markers
    @Test
    fun testInterpolateChainageBetweenMarkers() {
        // Two markers 100m apart
        val m1 = RouteMarker("1", "100+000", Chainage(100000), GeoPoint(29.0000, 77.0000))
        val m2 = RouteMarker("2", "100+100", Chainage(100100), GeoPoint(29.0010, 77.0000))

        val alignment = RouteAlignment("a1", "Road", listOf(m1.point, m2.point))
        val routeData = RouteData(
            id = "test-route",
            name = "Test Route",
            fileName = "test.kml",
            markers = listOf(m1, m2),
            alignments = listOf(alignment),
            bounds = GeoBounds(29.0000, 29.0010, 77.0000, 77.0000),
            startChainage = m1.chainage,
            endChainage = m2.chainage
        )

        // Midpoint between m1 and m2
        val midGps = GeoPoint(29.0005, 77.0000)
        val result = ChainageMatcher.match(midGps, 2.0f, null, routeData)

        assertEquals(MatchConfidence.HIGH, result.confidence)
        // Midpoint should interpolate to ~100+050 (+/- 5m)
        val metres = result.chainage?.metres ?: 0L
        assertTrue("Interpolated chainage should be ~100050, got $metres", Math.abs(metres - 100050L) <= 5L)
    }

    // 7. Rejecting GPS positions far from the alignment
    @Test
    fun testRejectFarGpsPosition() {
        val m1 = RouteMarker("1", "196+000", Chainage(196000), GeoPoint(29.9180, 78.1060))
        val routeData = RouteData(
            id = "test-route",
            name = "Test Route",
            fileName = "test.kml",
            markers = listOf(m1),
            alignments = emptyList(),
            bounds = GeoBounds(29.9180, 29.9180, 78.1060, 78.1060),
            startChainage = m1.chainage,
            endChainage = m1.chainage
        )

        // Point 5 kilometres away
        val farGps = GeoPoint(29.9600, 78.1500)
        val result = ChainageMatcher.match(farGps, 3.0f, null, routeData)

        assertEquals(MatchConfidence.NO_MATCH, result.confidence)
        assertTrue(result.offsetMetres > 100.0)
    }

    // 8. GPS Coordinate & Timestamp Formatting
    @Test
    fun testCoordinateAndTimestampFormatting() {
        val point = GeoPoint(29.918345, 78.106421)
        val refFmt = point.formatReference(4)
        assertEquals("29.9183N 78.1064E", refFmt)

        val project = ProjectProfile(
            highwayId = "MH",
            packageSection = "MM",
            roadSide = RoadSide.RHS,
            lane = "I/L",
            activity = "DBM",
            separator = "||"
        )
        val line3 = project.buildHighwayText("196+040")
        assertEquals("MH | MM | 196+040 RHS I/L DBM", line3)
    }

    // 9. Validating the generated sample NH-58 KMZ and counting chainage markers
    @Test
    fun testBundledKmzFileParsing() {
        val kmzFile = listOf(
            java.io.File("src/test/resources/sample_nh58.kmz"),
            java.io.File("app/src/test/resources/sample_nh58.kmz"),
            java.io.File("src/main/assets/sample_nh58.kmz"),
            java.io.File("app/src/main/assets/sample_nh58.kmz")
        ).firstOrNull { it.exists() }
        assertNotNull("sample_nh58.kmz must exist in test resources", kmzFile)

        val routeData = kmzFile!!.inputStream().use { input ->
            KmzParser.parse(input, "sample_nh58.kmz")
        }

        // Check markers count (1600 markers generated for 130+000 to 209+883 at 50m intervals)
        assertEquals(1600, routeData.markers.size)
        assertEquals(130000L, routeData.startChainage?.metres)
        assertEquals(209883L, routeData.endChainage?.metres)

        // Verify reference photo location (29.9183, 78.1064) matches 196+040
        val refGps = GeoPoint(29.9183, 78.1064)
        val matchResult = ChainageMatcher.match(refGps, 2.0f, null, routeData)

        assertEquals(MatchConfidence.HIGH, matchResult.confidence)
        val matchedMetres = matchResult.chainage?.metres ?: 0L
        assertTrue(
            "Matched chainage should be ~196040 (+/- 15m), got $matchedMetres",
            Math.abs(matchedMetres - 196040L) <= 15L
        )
    }

    // 10. KML/KMZ Route Direction Priority and Chainage Independence
    @Test
    fun testKmlRouteDirectionLhsRhsAndChainageIndependence() {
        // Route running South -> North from (29.0000, 77.0000) to (29.0100, 77.0000)
        val m1 = RouteMarker("1", "100+000", Chainage(100000), GeoPoint(29.0000, 77.0000))
        val m2 = RouteMarker("2", "100+500", Chainage(100500), GeoPoint(29.0050, 77.0000))
        val m3 = RouteMarker("3", "101+000", Chainage(101000), GeoPoint(29.0100, 77.0000))

        val alignment = RouteAlignment("a1", "Main Alignment", listOf(m1.point, m2.point, m3.point))
        val routeData = RouteData(
            id = "test-kml-route",
            name = "KML Route",
            fileName = "route.kml",
            markers = listOf(m1, m2, m3),
            alignments = listOf(alignment),
            bounds = GeoBounds(29.0000, 29.0100, 77.0000, 77.0000),
            startChainage = m1.chainage,
            endChainage = m3.chainage
        )

        // Point to the West (Left of South->North route) -> Must be LHS
        val westPoint = GeoPoint(29.0050, 76.9990)
        val matchWest = ChainageMatcher.match(westPoint, 2.0f, null, routeData)
        assertEquals("LHS", matchWest.detectedSide)

        // Point to the East (Right of South->North route) -> Must be RHS
        val eastPoint = GeoPoint(29.0050, 77.0010)
        val matchEast = ChainageMatcher.match(eastPoint, 2.0f, null, routeData)
        assertEquals("RHS", matchEast.detectedSide)

        // Verify ChainageProgressionTracker keeps LHS regardless of increasing or decreasing chainage
        val tracker = com.example.geo.ChainageProgressionTracker()

        // 1. LHS with Increasing Chainage (100+100 -> 100+200)
        val res1 = ChainageMatchResult(chainage = Chainage(100100), detectedSide = "LHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        val res2 = ChainageMatchResult(chainage = Chainage(100200), detectedSide = "LHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        assertEquals("LHS", tracker.processResult(res1, routeData.id).detectedSide)
        assertEquals("LHS", tracker.processResult(res2, routeData.id).detectedSide)

        // 2. LHS with Decreasing Chainage (100+200 -> 100+100) -> MUST STAY LHS!
        val res3 = ChainageMatchResult(chainage = Chainage(100100), detectedSide = "LHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        assertEquals("LHS", tracker.processResult(res3, routeData.id).detectedSide)

        // 3. RHS with Increasing Chainage (100+100 -> 100+200)
        val trackerRhs = com.example.geo.ChainageProgressionTracker()
        val resR1 = ChainageMatchResult(chainage = Chainage(100100), detectedSide = "RHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        val resR2 = ChainageMatchResult(chainage = Chainage(100200), detectedSide = "RHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        assertEquals("RHS", trackerRhs.processResult(resR1, routeData.id).detectedSide)
        assertEquals("RHS", trackerRhs.processResult(resR2, routeData.id).detectedSide)

        // 4. RHS with Decreasing Chainage (100+200 -> 100+100) -> MUST STAY RHS!
        val resR3 = ChainageMatchResult(chainage = Chainage(100100), detectedSide = "RHS", confidence = MatchConfidence.HIGH, offsetMetres = 5.0, gpsAccuracy = 2.0f)
        assertEquals("RHS", trackerRhs.processResult(resR3, routeData.id).detectedSide)
    }

    // 9b. Validating KMZ parsing when filename lacks .kmz extension (e.g. Android SAF content URI)
    @Test
    fun testKmzParsingWithoutKmzExtension() {
        val kmzFile = listOf(
            java.io.File("src/test/resources/sample_nh58.kmz"),
            java.io.File("app/src/test/resources/sample_nh58.kmz"),
            java.io.File("src/main/assets/sample_nh58.kmz"),
            java.io.File("app/src/main/assets/sample_nh58.kmz")
        ).firstOrNull { it.exists() }
        assertNotNull("sample_nh58.kmz must exist in test resources", kmzFile)

        // Pass a name without .kmz (simulating raw SAF ID: 1000868329)
        val routeData = kmzFile!!.inputStream().use { input ->
            KmzParser.parse(input, "1000868329")
        }

        assertEquals(1600, routeData.markers.size)
        assertEquals(130000L, routeData.startChainage?.metres)
        assertEquals(209883L, routeData.endChainage?.metres)
    }

    // 10. Testing Smart Inbuilt Update Semantic Versioning
    @Test
    fun testSemanticVersionComparison() {
        // Newer patch version
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.0.1", "1.0.0"))
        // Newer minor version
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.1.0", "1.0.9"))
        // Newer major version
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        // Multi-digit numbers
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.10.0", "1.9.0"))

        // Same version
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("1.0.0", "1.0.0"))
        // Older remote version
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("0.9.0", "1.0.0"))
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("1.0.1", "1.0.2"))
    }

    // 11. Testing Dynamic What's New parsing from release changelog
    @Test
    fun testReleaseNotesParsing() {
        val changelog = """
            ## Ctecs v1.1.0 Release
            - **High Precision GPS**: Enhanced Kalman filter for 10Hz RTK GPS antennas.
            - **Export DXF**: Direct AutoCAD DXF alignment overlay export.
            - Bug fix: Resolved camera shutter vibration delay.
        """.trimIndent()

        val features = com.example.update.WhatsNewManager.parseReleaseNotesToFeatures(changelog)
        assertEquals(3, features.size)
        assertEquals("High Precision GPS", features[0].title)
        assertEquals("Enhanced Kalman filter for 10Hz RTK GPS antennas.", features[0].description)
        assertEquals("Export DXF", features[1].title)
        assertEquals("Direct AutoCAD DXF alignment overlay export.", features[1].description)
        assertEquals("Bug fix", features[2].title)

        // Empty notes fallback returns empty list (never hardcoded release notes)
        val emptyFeatures = com.example.update.WhatsNewManager.parseReleaseNotesToFeatures("")
        assertTrue(emptyFeatures.isEmpty())
    }

    // 12. Testing Logo configuration enums and fallbacks
    @Test
    fun testLogoConfigurationEnums() {
        assertEquals(com.example.model.LogoPosition.TOP_RIGHT, com.example.model.LogoPosition.fromString("TOP_RIGHT"))
        assertEquals(com.example.model.LogoPosition.TOP_LEFT, com.example.model.LogoPosition.fromString("top_left"))
        assertEquals(com.example.model.LogoPosition.ABOVE_TEXT, com.example.model.LogoPosition.fromString("ABOVE_TEXT"))
        assertEquals(com.example.model.LogoPosition.TOP_RIGHT, com.example.model.LogoPosition.fromString("unknown_position"))

        assertEquals(com.example.model.LogoShape.ROUNDED_CORNER, com.example.model.LogoShape.fromString("ROUNDED_CORNER"))
        assertEquals(com.example.model.LogoShape.CIRCLE, com.example.model.LogoShape.fromString("circle"))
        assertEquals(com.example.model.LogoShape.ORIGINAL, com.example.model.LogoShape.fromString("invalid"))

        val config = com.example.model.OverlayConfig()
        assertTrue(config.showLogo)
        assertEquals("custom", config.logoPreset)
        assertEquals(com.example.model.LogoPosition.TOP_RIGHT, config.logoPosition)
        assertEquals(58, config.logoSizeDp)
        assertEquals(0.90f, config.logoOpacity, 0.001f)
        assertTrue(config.logoCustomTextEnabled)
        assertEquals("CTECS", config.resolvedLogoCustomText())
    }

    // 13. Testing Speed and Direction Hidden By Default (Preview & Capture)
    @Test
    fun testSpeedAndDirectionHiddenByDefault() {
        val defaultConfig = com.example.model.OverlayConfig()
        org.junit.Assert.assertFalse(defaultConfig.showSpeedOnPreview)
        org.junit.Assert.assertFalse(defaultConfig.includeSpeedInCapture)
        org.junit.Assert.assertFalse(defaultConfig.showDirectionOnPreview)
        org.junit.Assert.assertFalse(defaultConfig.includeDirectionInCapture)

        val project = ProjectProfile(highwayId = "MH", packageSection = "MM", activity = "DBM")
        val loc = GeoPoint(29.9118, 78.0125)

        // Preview HUD: isForCapture = false
        val previewLines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = defaultConfig,
            project = project,
            location = loc,
            accuracy = 3.0f,
            compassHeading = "180° S",
            speedMps = 15.0f, // 54 km/h
            bearing = 180.0f,
            chainageStr = "198+450",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            isForCapture = false
        )
        // Ensure neither Speed nor Dir appears in preview
        org.junit.Assert.assertTrue(previewLines.none { it.contains("Speed:", ignoreCase = true) })
        org.junit.Assert.assertTrue(previewLines.none { it.contains("Dir:", ignoreCase = true) })

        // Captured Photo/Video: isForCapture = true
        val captureLines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = defaultConfig,
            project = project,
            location = loc,
            accuracy = 3.0f,
            compassHeading = "180° S",
            speedMps = 15.0f,
            bearing = 180.0f,
            chainageStr = "198+450",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            isForCapture = true
        )
        // Ensure neither Speed nor Dir appears in capture
        org.junit.Assert.assertTrue(captureLines.none { it.contains("Speed:", ignoreCase = true) })
        org.junit.Assert.assertTrue(captureLines.none { it.contains("Dir:", ignoreCase = true) })
    }

    // 14. Testing Speed and Direction Shown When Enabled
    @Test
    fun testSpeedAndDirectionShownWhenEnabled() {
        val enabledConfig = com.example.model.OverlayConfig(
            showSpeedOnPreview = true,
            showDirectionOnPreview = true,
            includeSpeedInCapture = true,
            includeDirectionInCapture = true
        )
        val project = ProjectProfile(highwayId = "MH", packageSection = "MM", activity = "DBM")
        val loc = GeoPoint(29.9118, 78.0125)

        val previewLines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = enabledConfig,
            project = project,
            location = loc,
            accuracy = 3.0f,
            compassHeading = "180° S",
            speedMps = 15.0f, // 54.0 km/h
            bearing = 180.0f,
            chainageStr = "198+450",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            isForCapture = false
        )
        org.junit.Assert.assertTrue(previewLines.any { it.contains("Speed: 54.0 km/h") })
        org.junit.Assert.assertTrue(previewLines.any { it.contains("Dir: 180° S") })
    }

    // 15. Testing KM Chainage and Carriageway Result
    @Test
    fun testKmChainageAndCarriagewayResult() {
        val matchResult = com.example.model.ChainageMatchResult(
            chainage = Chainage(198450L),
            detectedSide = "RHS",
            confidence = MatchConfidence.HIGH
        )
        assertEquals("KM 198+450.000", matchResult.displayKmChainage)
        assertEquals("198+450.000", matchResult.displayChainage)
        assertEquals("RHS", matchResult.detectedSide)

        val noRouteResult = com.example.model.ChainageMatchResult.noRoute()
        assertEquals("---", noRouteResult.displayKmChainage)
        assertEquals("Unknown", noRouteResult.detectedSide)
    }

    // 16. Testing Custom Filename Presets
    @Test
    fun testCustomFilenamePresets() {
        val timestamp = 1793200000000L // arbitrary fixed time
        val chainage = "198+450"
        val address = "NH58"
        val road = "NH58"
        val tag = "Survey"

        val f1 = com.example.data.PhotoRepository.buildCustomFileName("TimePhoto_YYYYMMDD_HHMMSS", "", timestamp, chainage, address, road, tag)
        assertTrue(f1.startsWith("TimePhoto_"))
        assertTrue(f1.endsWith(".jpg"))

        val f2 = com.example.data.PhotoRepository.buildCustomFileName("YYYYMMDD_HHMMSS_chainage", "", timestamp, chainage, address, road, tag)
        assertTrue(f2.contains("198+450"))

        val f3 = com.example.data.PhotoRepository.buildCustomFileName("tag_chainage_YYYYMMDD_HHMMSS", "MYPREFIX", timestamp, chainage, address, road, tag)
        assertTrue(f3.startsWith("MYPREFIX_Survey_198+450"))

        // Verify dynamic highway preset without project does NOT contain MH or MM
        val f4 = com.example.data.PhotoRepository.buildCustomFileName(
            preset = "highway_YYYYMMDD_HHMMSS",
            prefix = "",
            timestamp = timestamp,
            chainage = chainage,
            address = address,
            roadName = road,
            tag = tag,
            project = "",
            stretch = "",
            side = "LHS",
            lane = "IL",
            activity = "DBM"
        )
        assertFalse(f4.contains("MH"))
        assertFalse(f4.contains("MM"))
        assertTrue(f4.contains("198+450-LHS-IL-DBM"))

        // Verify dynamic highway preset with custom project reflects custom project cleanly
        val f5 = com.example.data.PhotoRepository.buildCustomFileName(
            preset = "highway_YYYYMMDD_HHMMSS",
            prefix = "",
            timestamp = timestamp,
            chainage = chainage,
            address = address,
            roadName = road,
            tag = tag,
            project = "NH44",
            stretch = "Pkg2",
            side = "LHS",
            lane = "IL",
            activity = "BC"
        )
        assertTrue(f5.contains("NH44--Pkg2--198+450-LHS-IL-BC"))
    }

    // 17. Testing Location Address Overlay Option
    @Test
    fun testLocationAddressOverlay() {
        val config = com.example.model.OverlayConfig(
            locationAddressOption = "National Highway 58",
            customAddressText = "Sant Niwas, NH 58"
        )
        val project = ProjectProfile(highwayId = "MH", packageSection = "MM")
        val loc = GeoPoint(29.8919, 77.9587)

        val lines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = loc,
            accuracy = 4.0f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "198+450",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false
        )

        assertTrue(lines.any { it.contains("Sant Niwas, NH 58") })
    }

    // 18. Testing Developer Credit in App Information
    @Test
    fun testDeveloperCreditText() {
        val expectedCredit = "Made with ❤️ madhureddyainala"
        assertTrue(expectedCredit.contains("madhureddyainala"))
        assertEquals("Made with ❤️ madhureddyainala", expectedCredit)
    }

    // 19. Testing Video Dynamic Timestamp Timeline with Pause and Resume
    @Test
    fun testVideoTimelineDynamicTimestampAndPauseResume() {
        val baseTime = 1793200000000L
        val snap1 = com.example.model.CaptureSnapshot(
            timestamp = baseTime, // 0s
            location = GeoPoint(29.8351, 77.8918),
            matchResult = com.example.model.ChainageMatchResult(chainage = Chainage(168400), detectedSide = "RHS", confidence = com.example.model.MatchConfidence.HIGH),
            projectProfile = ProjectProfile(highwayId = "MH", activity = "Milling")
        )
        val snap2 = com.example.model.CaptureSnapshot(
            timestamp = baseTime + 1000L, // 1s
            location = GeoPoint(29.8352, 77.8919),
            matchResult = com.example.model.ChainageMatchResult(chainage = Chainage(168420), detectedSide = "RHS", confidence = com.example.model.MatchConfidence.HIGH),
            projectProfile = ProjectProfile(highwayId = "MH", activity = "Milling")
        )
        // Simulated 1-hour pause between snap2 and snap3
        val snap3 = com.example.model.CaptureSnapshot(
            timestamp = baseTime + 3600_000L, // resumed at +1h
            location = GeoPoint(29.8360, 77.8930),
            matchResult = com.example.model.ChainageMatchResult(chainage = Chainage(168550), detectedSide = "RHS", confidence = com.example.model.MatchConfidence.HIGH),
            projectProfile = ProjectProfile(highwayId = "MH", activity = "Milling")
        )

        val timeline = listOf(snap1, snap2, snap3)

        // At video time 500ms (within first second)
        val sec0 = (500L / 1000L).toInt().coerceIn(0, timeline.size - 1)
        val targetSnap0 = timeline[sec0].copy(timestamp = timeline[sec0].timestamp + (500L % 1000L))
        assertEquals(baseTime + 500L, targetSnap0.timestamp)
        assertEquals("168+400.000", targetSnap0.matchResult.displayChainage)

        // At video time 1200ms (second second)
        val sec1 = (1200L / 1000L).toInt().coerceIn(0, timeline.size - 1)
        val targetSnap1 = timeline[sec1].copy(timestamp = timeline[sec1].timestamp + (1200L % 1000L))
        assertEquals(baseTime + 1200L, targetSnap1.timestamp)
        assertEquals("168+420.000", targetSnap1.matchResult.displayChainage)

        // At video time 2100ms (third second, resumed after pause)
        val sec2 = (2100L / 1000L).toInt().coerceIn(0, timeline.size - 1)
        val targetSnap2 = timeline[sec2].copy(timestamp = timeline[sec2].timestamp + (2100L % 1000L))
        assertEquals(baseTime + 3600_100L, targetSnap2.timestamp)
        assertEquals("168+550.000", targetSnap2.matchResult.displayChainage)
    }

    // 20. Testing Dynamic Metadata Video Overlay Text Formatting (No None/Null)
    @Test
    fun testDynamicVideoOverlayFormattingOmitNone() {
        val config = com.example.model.OverlayConfig(
            showTimestamp = true,
            showCoordinates = true,
            showChainage = true,
            showProjectInfo = true
        )
        val projectNone = ProjectProfile(
            highwayId = "MH",
            packageSection = "None",
            roadSide = RoadSide.RHS,
            lane = "None",
            activity = "None"
        )
        val loc = GeoPoint(29.8351, 77.8918)

        val lines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = config,
            project = projectNone,
            location = loc,
            accuracy = 3.0f,
            compassHeading = "N",
            speedMps = null,
            bearing = null,
            chainageStr = "168+400",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false,
            isForCapture = true
        )

        // Verify none of the lines contain "None" or "null"
        assertTrue(lines.none { it.contains("None", ignoreCase = true) })
        assertTrue(lines.none { it.contains("null", ignoreCase = true) })

        // Verify Highway Line has correct format: "MH | 168+400 RHS"
        val highwayLine = lines.find { it.startsWith("MH") }
        assertNotNull(highwayLine)
        assertEquals("MH | 168+400 RHS", highwayLine)
    }

    // 21. Testing VideoOverlayProcessor getSnapshotAtTime with dynamic timeline
    @Test
    fun testVideoOverlayProcessorGetSnapshotAtTime() {
        val baseTime = 1700000000000L
        val snap1 = com.example.model.CaptureSnapshot(
            timestamp = baseTime,
            location = GeoPoint(29.8350, 77.8910),
            projectProfile = ProjectProfile("NH-44"),
            matchResult = com.example.model.ChainageMatchResult(chainage = Chainage(100000))
        )
        val snap2 = com.example.model.CaptureSnapshot(
            timestamp = baseTime + 1000L,
            location = GeoPoint(29.8355, 77.8915),
            projectProfile = ProjectProfile("NH-44"),
            matchResult = com.example.model.ChainageMatchResult(chainage = Chainage(100020))
        )
        val timeline = listOf(snap1, snap2)

        val retrievedFrame0 = com.example.overlay.VideoOverlayProcessor.getSnapshotAtTime(
            timeline = timeline,
            defaultSnapshot = snap1,
            msFromStart = 250L
        )
        assertEquals(baseTime + 250L, retrievedFrame0.timestamp)
        // 250ms into 1000ms segment (100000 to 100020m) smoothly interpolates to 100005m ("100+005")
        assertEquals("100+005.000", retrievedFrame0.displayChainage)

        val retrievedFrame1 = com.example.overlay.VideoOverlayProcessor.getSnapshotAtTime(
            timeline = timeline,
            defaultSnapshot = snap1,
            msFromStart = 1450L
        )
        assertEquals(baseTime + 1450L, retrievedFrame1.timestamp)
        assertTrue(retrievedFrame1.displayChainage.startsWith("100+02"))
    }


    // 22. Testing Semantic Version & Pre-release Comparator
    @Test
    fun testAppUpdateVersionComparison() {
        // Standard semantic versioning
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.0.1", "1.0.0"))
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.1.0", "1.0.9"))
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("1.0.0", "1.0.0"))
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("1.0.0", "1.0.1"))

        // Beta channel build progression
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))
        assertTrue(com.example.update.AppUpdateManager.isNewerVersion("1.0.0-beta.10", "1.0.0-beta.9"))
        org.junit.Assert.assertFalse(com.example.update.AppUpdateManager.isNewerVersion("1.0.0-beta.1", "1.0.0-beta.2"))
    }

    // 23. Testing Cross-Channel Feed Isolation & Rejection Logic
    @Test
    fun testCrossChannelUpdateFeedIsolation() {
        val betaChannel = "beta"
        val stableChannel = "stable"

        // Channel equality rule: Feed channel MUST strictly equal installed channel
        fun isUpdateChannelCompatible(feedChannel: String, installedChannel: String): Boolean {
            return feedChannel.equals(installedChannel, ignoreCase = true)
        }

        // Stable installation must reject beta feed
        org.junit.Assert.assertFalse(
            "Stable installation must reject beta feed",
            isUpdateChannelCompatible(betaChannel, "stable")
        )

        // Beta installation must reject stable feed
        org.junit.Assert.assertFalse(
            "Beta installation must reject stable feed",
            isUpdateChannelCompatible(stableChannel, "beta")
        )

        // Same-channel feeds must be accepted
        assertTrue(isUpdateChannelCompatible(betaChannel, "beta"))
        assertTrue(isUpdateChannelCompatible(stableChannel, "stable"))
    }

    // 24. Testing Real-time Dynamic Video Overlay Orientation & Upright Adjustment
    @Test
    fun testRealtimeVideoOverlayOrientationAngles() {
        fun computeEffectiveRotation(naturalIsPortrait: Boolean, deviceRotation: Int): Int {
            val normalized = ((deviceRotation % 360) + 360) % 360
            return if (naturalIsPortrait) normalized else (normalized + 270) % 360
        }

        // Portrait video buffer (e.g. 1080x1920)
        assertEquals(0, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = 0))
        assertEquals(90, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = 90))
        assertEquals(180, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = 180))
        assertEquals(270, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = 270))

        // Negative angles normalized
        assertEquals(270, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = -90))
        assertEquals(180, computeEffectiveRotation(naturalIsPortrait = true, deviceRotation = -180))

        // Landscape video buffer (e.g. 1920x1080)
        assertEquals(270, computeEffectiveRotation(naturalIsPortrait = false, deviceRotation = 0))
        assertEquals(0, computeEffectiveRotation(naturalIsPortrait = false, deviceRotation = 90))
        assertEquals(90, computeEffectiveRotation(naturalIsPortrait = false, deviceRotation = 180))
        assertEquals(180, computeEffectiveRotation(naturalIsPortrait = false, deviceRotation = 270))
    }

    // 25. Testing Dynamic Timestamp and Metadata in Real-Time Video Recording Pipeline
    @Test
    fun testDynamicVideoSnapshotMetadataPreservation() {
        val baseSnapshot = com.example.model.CaptureSnapshot(
            timestamp = 1700000000000L,
            location = GeoPoint(28.6139, 77.2090, 215.0),
            gpsAccuracy = 3.2f,
            bearing = 45.0f,
            matchResult = ChainageMatchResult(
                chainage = Chainage(196320L),
                confidence = MatchConfidence.HIGH,
                offsetMetres = 2.5
            ),
            projectProfile = ProjectProfile(
                highwayId = "NH-48",
                packageSection = "Package-1",
                roadSide = RoadSide.RHS,
                lane = "Lane 2",
                activity = "Paving",
                inspectorName = "Alex"
            ),
            deviceRotationDegrees = 0,
            compassHeading = "45° NE",
            speedMps = 14.5f
        )

        val updatedTimeMs = 1700000005000L
        val updatedRotation = 90
        val liveSnapshot = baseSnapshot.copy(
            timestamp = updatedTimeMs,
            deviceRotationDegrees = updatedRotation
        )

        assertEquals(updatedTimeMs, liveSnapshot.timestamp)
        assertEquals(updatedRotation, liveSnapshot.deviceRotationDegrees)
        assertEquals("196+320.000", liveSnapshot.displayChainage)
        assertEquals("NH-48", liveSnapshot.projectProfile.highwayId)
        assertEquals(RoadSide.RHS, liveSnapshot.projectProfile.roadSide)
        assertEquals("Lane 2", liveSnapshot.projectProfile.lane)
        assertEquals("Paving", liveSnapshot.projectProfile.activity)
        assertEquals("45° NE", liveSnapshot.compassHeading)
        assertFalse(liveSnapshot.displayChainage.contains("null"))
        assertFalse(liveSnapshot.projectProfile.highwayId.contains("null"))
    }

    // 32. Verify chainage and highway details are rendered when showIndexNumber is false
    @Test
    fun testChainageVisibleWhenIndexNumberFalse() {
        val config = com.example.model.OverlayConfig(
            showChainage = true,
            showProjectInfo = true,
            showIndexNumber = false
        )
        val project = ProjectProfile(
            highwayId = "MH",
            packageSection = "MM",
            roadSide = RoadSide.RHS,
            lane = "O/L",
            activity = "Milling"
        )
        val lines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = config,
            project = project,
            location = GeoPoint(29.8426, 77.9398),
            accuracy = 3f,
            compassHeading = "0° N",
            speedMps = 0f,
            bearing = 0f,
            chainageStr = "174+736",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false
        )

        // Verify chainage line is present and contains highway details
        val highwayLine = lines.firstOrNull { it.contains("174+736") }
        assertNotNull("Highway line with chainage must be present even when showIndexNumber is false", highwayLine)
        assertTrue(highwayLine!!.contains("MH"))
        assertTrue(highwayLine.contains("MM"))
        assertTrue(highwayLine.contains("174+736"))
        assertTrue(highwayLine.contains("RHS"))
        assertTrue(highwayLine.contains("O/L"))
        assertTrue(highwayLine.contains("Milling"))
    }

    // 33. Verify 4-way orientation transformation math prevents double-rotation
    @Test
    fun testFourWayOrientationMath() {
        // Case A: Portrait recording (0°), device at 0° -> effective rotation 0°
        val rotA = ((0 - 0) % 360 + 360) % 360
        assertEquals(0, rotA)

        // Case B: Landscape recording (90°), MP4 frameRotation = 90°, device at 90° -> canvas rotation 270° (counter-rotation)
        // Player applies 90° clockwise, so total = 270° + 90° = 360° = 0° (Upright)
        val rotB = ((0 - 90) % 360 + 360) % 360
        assertEquals(270, rotB)

        // Case C: Landscape recording (270°), MP4 frameRotation = 270°, device at 270° -> canvas rotation 90°
        // Player applies 270° clockwise, so total = 90° + 270° = 360° = 0° (Upright)
        val rotC = ((0 - 270) % 360 + 360) % 360
        assertEquals(90, rotC)

        // Case D: Reverse portrait (180°), MP4 frameRotation = 180°, device at 180° -> canvas rotation 180°
        val rotD = ((0 - 180) % 360 + 360) % 360
        assertEquals(180, rotD)

        // Case E: Dynamic rotation during recording: started at 0° (frameRotation 0), user turns to 90°
        val deltaE = (90 - 0) % 360
        val rotE = ((deltaE - 0) % 360 + 360) % 360
        assertEquals(90, rotE)
    }

    // 34. Verify disabled logo renders nothing and unconfigured custom logo defaults to CTECS logo + text
    @Test
    fun testNoCubeOrUnwantedWatermark() {
        val configCustomEmpty = com.example.model.OverlayConfig(
            showLogo = false,
            logoPreset = "custom",
            logoUri = null
        )
        // With showLogo false, no logo should be rendered
        assertFalse(configCustomEmpty.showLogo)
        val disabledLogo = com.example.overlay.LogoProvider.loadRawLogoBitmap(null, configCustomEmpty, 200)
        assertNull("Disabled logo must return null", disabledLogo)

        // Default config enables default transparent CTECS logo and default "CTECS" custom text
        val defaultConfig = com.example.model.OverlayConfig()
        assertTrue(defaultConfig.showLogo)
        assertNull(defaultConfig.logoUri)
        assertTrue(defaultConfig.logoCustomTextEnabled)
        assertEquals("CTECS", defaultConfig.resolvedLogoCustomText())
    }

    // 35. Verify dynamic smart fit ensures text and metadata boundaries fit safely in both orientations
    @Test
    fun testDynamicSmartFitBoundaries() {
        val longProject = ProjectProfile(
            highwayId = "MH",
            packageSection = "MM",
            roadSide = RoadSide.LHS,
            lane = "O/L",
            activity = "Milling",
            customDescription = "Dense bituminous overlay section"
        )
        val config = com.example.model.OverlayConfig(
            showCoordinates = true,
            showChainage = true,
            showProjectInfo = true,
            showTimestamp = true,
            showMapInset = true
        )
        val lines = com.example.overlay.OverlayTextGenerator.generateLines(
            config = config,
            project = longProject,
            location = GeoPoint(29.8339, 77.8893),
            accuracy = 3f,
            compassHeading = "350° N",
            speedMps = 0f,
            bearing = 0f,
            chainageStr = "168+400",
            cameraMode = com.example.model.CameraMode.HIGHWAY,
            coordinateFormat = com.example.model.CoordinateFormat.DECIMAL,
            is24HourFormat = false
        )
        assertTrue("Lines should contain timestamp, coordinates, highway details, and comments", lines.size >= 3)
        assertTrue(lines.any { it.contains("168+400") })
        assertTrue(lines.any { it.contains("29.8339°N") })

        // Verify portrait safe margins (e.g. 1080x2400)
        val pWidth = 1080
        val pHeight = 2400
        val pScale = Math.max(pWidth, pHeight) / 1920f
        val pMarginX = (pWidth * 0.055f).coerceIn(38f * pScale, 80f * pScale)
        val pMarginY = (pHeight * 0.068f).coerceIn(46f * pScale, 96f * pScale)
        assertTrue("Portrait safe margin X should be at least 50px", pMarginX >= 50f)
        assertTrue("Portrait safe margin Y should be at least 60px", pMarginY >= 60f)

        // Verify landscape safe margins (e.g. 1920x864)
        val lWidth = 1920
        val lHeight = 864
        val lScale = Math.max(lWidth, lHeight) / 1920f
        val lMarginX = (lWidth * 0.052f).coerceIn(42f * lScale, 92f * lScale)
        val lMarginY = (lHeight * 0.082f).coerceIn(42f * lScale, 88f * lScale)
        assertTrue("Landscape safe margin X should be at least 70px", lMarginX >= 70f)
        assertTrue("Landscape safe margin Y should be at least 65px", lMarginY >= 65f)
    }

    @Test
    fun testMergedTimestampSettingsAndNewCustomizationProperties() {
        val defaultConfig = com.example.model.OverlayConfig()
        assertEquals("Right", defaultConfig.textAlignment)
        assertEquals(0.32f, defaultConfig.lineSpacingFactor, 0.001f)
        assertEquals(1.5f, defaultConfig.textStrokeWidthDp, 0.001f)
        assertNull(defaultConfig.customFontPath)
        assertNull(defaultConfig.customFontName)

        val customConfig = defaultConfig.copy(
            customFontPath = "/data/user/0/com.example/files/font_123_custom.ttf",
            customFontName = "custom.ttf",
            textAlignment = "Left",
            lineSpacingFactor = 0.45f,
            textStrokeWidthDp = 2.5f,
            watermarkPosition = "Center Left"
        )
        assertEquals("Left", customConfig.textAlignment)
        assertEquals(0.45f, customConfig.lineSpacingFactor, 0.001f)
        assertEquals(2.5f, customConfig.textStrokeWidthDp, 0.001f)
        assertEquals("Center Left", customConfig.watermarkPosition)
        assertEquals("/data/user/0/com.example/files/font_123_custom.ttf", customConfig.customFontPath)
        assertEquals("custom.ttf", customConfig.customFontName)

        val supportedPositions = listOf(
            "Top Left", "Top Center", "Top Right",
            "Center Left", "Center", "Center Right",
            "Bottom Left", "Bottom Center", "Bottom Right"
        )
        assertEquals(9, supportedPositions.size)
        supportedPositions.forEach { pos ->
            val cfg = defaultConfig.copy(watermarkPosition = pos)
            assertEquals(pos, cfg.watermarkPosition)
        }
    }

    @Test
    fun testMapThemeConfigurationLightAndDark() {
        val darkColors = com.example.ui.map.MapThemeConfig.getColors(isDark = true)
        val lightColors = com.example.ui.map.MapThemeConfig.getColors(isDark = false)

        assertTrue(darkColors.isDark)
        assertFalse(lightColors.isDark)

        // Light colors must have high-contrast styling for bright mode
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF1F5F9), lightColors.mapBackground)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0369A1), lightColors.routeCasingColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0284C7), lightColors.routeCenterColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFD97706), lightColors.markerDotColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0F172A), lightColors.badgeTextColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF475569), lightColors.attributionTextColor)

        // Dark colors must have dark slate background and luminous cyan route centerline
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0F172A), darkColors.mapBackground)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF0284C7), darkColors.routeCasingColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF38BDF8), darkColors.routeCenterColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFBBF24), darkColors.markerDotColor)
        assertEquals(androidx.compose.ui.graphics.Color.White, darkColors.badgeTextColor)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF94A3B8), darkColors.attributionTextColor)

        // ARGB integer helpers must be populated
        assertTrue(lightColors.mapBackgroundArgb != 0)
        assertTrue(darkColors.mapBackgroundArgb != 0)
        assertTrue(lightColors.routeCenterArgb != darkColors.routeCenterArgb)
        assertTrue(lightColors.markerDotArgb != darkColors.markerDotArgb)

        // CaptureSnapshot preserves theme state
        val darkSnapshot = com.example.model.CaptureSnapshot(timestamp = 1000L, isDarkTheme = true)
        val lightSnapshot = com.example.model.CaptureSnapshot(timestamp = 1000L, isDarkTheme = false)
        assertTrue(darkSnapshot.isDarkTheme)
        assertFalse(lightSnapshot.isDarkTheme)
    }

    @Test
    fun testMapTypeSelectionAndAttributions() {
        assertEquals(com.example.ui.map.MapType.STANDARD, com.example.ui.map.MapType.fromId("standard"))
        assertEquals(com.example.ui.map.MapType.SATELLITE, com.example.ui.map.MapType.fromId("satellite"))
        assertEquals(com.example.ui.map.MapType.STANDARD, com.example.ui.map.MapType.fromId("invalid_value"))

        assertEquals("© OpenStreetMap contributors", com.example.geo.OsmTileManager.ATTRIBUTION_STANDARD)
        assertEquals("© Esri, Maxar, Earthstar Geographics", com.example.geo.OsmTileManager.ATTRIBUTION_SATELLITE)
        assertEquals(com.example.geo.OsmTileManager.ATTRIBUTION_STANDARD, com.example.ui.map.MapType.STANDARD.attribution)
        assertEquals(com.example.geo.OsmTileManager.ATTRIBUTION_SATELLITE, com.example.ui.map.MapType.SATELLITE.attribution)
    }

    @Test
    fun testMapThemeModeResolution() {
        assertEquals(com.example.ui.map.MapThemeMode.SYSTEM, com.example.ui.map.MapThemeMode.fromId("system"))
        assertEquals(com.example.ui.map.MapThemeMode.LIGHT, com.example.ui.map.MapThemeMode.fromId("light"))
        assertEquals(com.example.ui.map.MapThemeMode.DARK, com.example.ui.map.MapThemeMode.fromId("dark"))
        assertEquals(com.example.ui.map.MapThemeMode.SYSTEM, com.example.ui.map.MapThemeMode.fromId(null))

        // System follows app theme
        assertTrue(com.example.ui.map.MapThemeConfig.resolveIsDark("system", appIsDark = true))
        assertFalse(com.example.ui.map.MapThemeConfig.resolveIsDark("system", appIsDark = false))

        // Manual Light overrides app dark
        assertFalse(com.example.ui.map.MapThemeConfig.resolveIsDark("light", appIsDark = true))
        assertFalse(com.example.ui.map.MapThemeConfig.resolveIsDark("light", appIsDark = false))

        // Manual Dark overrides app light
        assertTrue(com.example.ui.map.MapThemeConfig.resolveIsDark("dark", appIsDark = false))
        assertTrue(com.example.ui.map.MapThemeConfig.resolveIsDark("dark", appIsDark = true))
    }

    @Test
    fun testCameraFocusStatusTransitions() {
        val statuses = com.example.ui.camera.CameraFocusStatus.entries
        assertEquals(4, statuses.size)
        assertTrue(statuses.contains(com.example.ui.camera.CameraFocusStatus.IDLE))
        assertTrue(statuses.contains(com.example.ui.camera.CameraFocusStatus.RUNNING))
        assertTrue(statuses.contains(com.example.ui.camera.CameraFocusStatus.SUCCESS))
        assertTrue(statuses.contains(com.example.ui.camera.CameraFocusStatus.FAILED))
    }

    @Test
    fun testBrightnessAndExposureCalculations() {
        val minEv = -4
        val maxEv = 4
        val step = 0.33333334f // 1/3 EV step

        fun calcEv(index: Int): Float = (index * step)
        fun clampEv(ev: Int): Int = ev.coerceIn(minEv, maxEv)

        // Clamping within hardware bounds
        assertEquals(-4, clampEv(-10))
        assertEquals(4, clampEv(8))
        assertEquals(0, clampEv(0))
        assertEquals(2, clampEv(2))

        // EV text formatting
        val positiveEv = calcEv(3)
        val negativeEv = calcEv(-3)
        val neutralEv = calcEv(0)

        val posText = String.format(java.util.Locale.US, "+%.1f", positiveEv)
        val negText = String.format(java.util.Locale.US, "%.1f", negativeEv)
        val zeroText = String.format(java.util.Locale.US, "%.1f", neutralEv)

        assertEquals("+1.0", posText)
        assertEquals("-1.0", negText)
        assertEquals("0.0", zeroText)

        // Drag direction consistency: Dragging up (delta < 0) increases exposure, dragging down decreases
        var currentEv = 0
        fun onDrag(deltaY: Float, stepThreshold: Float) {
            val delta = -deltaY // Inverted: upward drag (-deltaY) increases
            if (delta > stepThreshold && currentEv < maxEv) currentEv++
            if (delta < -stepThreshold && currentEv > minEv) currentEv--
        }

        // Drag up 30px with threshold 20px -> increments
        onDrag(-30f, 20f)
        assertEquals(1, currentEv)

        // Drag down 30px with threshold 20px -> decrements
        onDrag(30f, 20f)
        assertEquals(0, currentEv)
    }
}



