package com.example

import android.location.Address
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.location.LocationNameResolver
import com.example.model.Chainage
import com.example.model.ChainageCardRefreshState
import com.example.model.ChainageSource
import com.example.model.DirectionDetectionState
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SmartDirectionState
import com.example.ui.home.CentralChainageDisplay
import com.example.ui.home.NextChainageCard
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HomeLocationAndAnimationEnhancementTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        LocationNameResolver.invalidateCache()
    }

    @Test
    fun formatShortLocationName_prefersLocalityOrVillageWithDistrictOrCityAndOmitsPostalAddress() {
        val villageAndDistrict = Address(Locale.US).apply {
            subLocality = "Barla"
            locality = null
            subAdminArea = "Muzaffarnagar District"
            adminArea = "Uttar Pradesh"
            thoroughfare = "NH-58 Delhi Haridwar Highway"
            postalCode = "251307"
            featureName = "Plot 42"
        }
        assertEquals("Barla, Muzaffarnagar", LocationNameResolver.formatShortLocationName(villageAndDistrict))

        val townAndDistrict = Address(Locale.US).apply {
            subLocality = null
            locality = "Chhapar"
            subAdminArea = "Muzaffarnagar District"
            adminArea = "Uttar Pradesh"
        }
        assertEquals("Chhapar, Muzaffarnagar", LocationNameResolver.formatShortLocationName(townAndDistrict))

        val cityAndStateWhenDistrictMatches = Address(Locale.US).apply {
            subLocality = null
            locality = "Haridwar"
            subAdminArea = "Haridwar District"
            adminArea = "Uttarakhand"
        }
        assertEquals("Haridwar, Uttarakhand", LocationNameResolver.formatShortLocationName(cityAndStateWhenDistrictMatches))

        val cityAndStateWithoutDistrict = Address(Locale.US).apply {
            locality = "Roorkee"
            adminArea = "Uttarakhand"
        }
        assertEquals("Roorkee, Uttarakhand", LocationNameResolver.formatShortLocationName(cityAndStateWithoutDistrict))
    }

    @Test
    fun shouldTriggerLookup_enforcesValidFreshCoordinatesMovementThresholdAndDebounce() {
        val baseLat = 29.4727
        val baseLng = 77.7085
        val t0 = 1_000_000L

        // Rejects invalid / stale coordinates
        assertFalse(
            LocationNameResolver.shouldTriggerLookup(
                latitude = 0.0,
                longitude = 0.0,
                isGpsValidAndFresh = true,
                lastGeocodedLat = null,
                lastGeocodedLng = null,
                lastAttemptTimeMs = 0L,
                currentLocationName = "",
                nowMs = t0
            )
        )
        assertFalse(
            LocationNameResolver.shouldTriggerLookup(
                latitude = baseLat,
                longitude = baseLng,
                isGpsValidAndFresh = false,
                lastGeocodedLat = null,
                lastGeocodedLng = null,
                lastAttemptTimeMs = 0L,
                currentLocationName = "",
                nowMs = t0
            )
        )

        // Triggers immediately on first valid fix when name is blank
        assertTrue(
            LocationNameResolver.shouldTriggerLookup(
                latitude = baseLat,
                longitude = baseLng,
                isGpsValidAndFresh = true,
                lastGeocodedLat = null,
                lastGeocodedLng = null,
                lastAttemptTimeMs = 0L,
                currentLocationName = "",
                nowMs = t0
            )
        )

        // Does NOT re-geocode when stationary or moved < 120 m even after 30 seconds
        assertFalse(
            LocationNameResolver.shouldTriggerLookup(
                latitude = baseLat + 0.0004, // ~44 m
                longitude = baseLng,
                isGpsValidAndFresh = true,
                lastGeocodedLat = baseLat,
                lastGeocodedLng = baseLng,
                lastAttemptTimeMs = t0,
                currentLocationName = "Muzaffarnagar, Barla",
                nowMs = t0 + 30_000L
            )
        )

        // Debounces rapid movement within < 5s
        assertFalse(
            LocationNameResolver.shouldTriggerLookup(
                latitude = baseLat + 0.0020, // ~222 m
                longitude = baseLng,
                isGpsValidAndFresh = true,
                lastGeocodedLat = baseLat,
                lastGeocodedLng = baseLng,
                lastAttemptTimeMs = t0,
                currentLocationName = "Muzaffarnagar, Barla",
                nowMs = t0 + 2_000L
            )
        )

        // Triggers cleanly once moved >= 120 m and debounce elapsed
        assertTrue(
            LocationNameResolver.shouldTriggerLookup(
                latitude = baseLat + 0.0015, // ~167 m
                longitude = baseLng,
                isGpsValidAndFresh = true,
                lastGeocodedLat = baseLat,
                lastGeocodedLng = baseLng,
                lastAttemptTimeMs = t0,
                currentLocationName = "Muzaffarnagar, Barla",
                nowMs = t0 + 6_000L
            )
        )
    }

    @Test
    fun monotonicCommitGuard_preventsOlderSlowGeocodingResponseFromOverwritingNewerLocation() {
        val olderSeq = LocationNameResolver.allocateRequestSequence()
        val newerSeq = LocationNameResolver.allocateRequestSequence()

        // Newer request finishes first
        val committedNewer = LocationNameResolver.commitResolvedLocationIfLatest(
            requestSeq = newerSeq,
            latitude = 29.5500,
            longitude = 77.7800,
            resolvedName = "Chhapar, Muzaffarnagar"
        )
        assertEquals("Chhapar, Muzaffarnagar", committedNewer)

        // Older request finishes late -> MUST NOT overwrite newer location
        val afterStaleResponse = LocationNameResolver.commitResolvedLocationIfLatest(
            requestSeq = olderSeq,
            latitude = 29.4700,
            longitude = 77.7000,
            resolvedName = "Old Point, Meerut"
        )
        assertEquals("Chhapar, Muzaffarnagar", afterStaleResponse)
        assertEquals("Chhapar, Muzaffarnagar", LocationNameResolver.getLastResolvedName())
    }

    @Test
    fun resolveLocationName_retainsLastValidLocationDuringInvalidCoordinatesAndOfflineBackoff() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val seq = LocationNameResolver.allocateRequestSequence()
        LocationNameResolver.commitResolvedLocationIfLatest(
            requestSeq = seq,
            latitude = 29.4727,
            longitude = 77.7085,
            resolvedName = "Muzaffarnagar, Barla"
        )
        LocationNameResolver.recordFailureBackoff()

        // Invalid coordinate (0,0) keeps last valid location rather than wiping it
        assertEquals(
            "Muzaffarnagar, Barla",
            LocationNameResolver.resolveLocationName(context, 0.0, 0.0)
        )

        // During offline backoff at a new uncached location, last valid location is retained
        assertEquals(
            "Muzaffarnagar, Barla",
            LocationNameResolver.resolveLocationName(context, 29.8543, 77.8880)
        )
    }

    @Test
    fun centralChainageDisplay_showsLocationImmediatelyAfterKmAndUpdatesInLightAndDarkThemes() {
        var locationName by mutableStateOf("")
        var isDark by mutableStateOf(false)
        var isGpsStale by mutableStateOf(false)

        composeRule.setContent {
            MyApplicationTheme(themeMode = if (isDark) "dark" else "light") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    CentralChainageDisplay(
                        chainageText = "173+720",
                        detectedSide = "RHS",
                        confidence = MatchConfidence.HIGH,
                        offsetMetres = 0.8,
                        hasActiveRoute = true,
                        source = ChainageSource.KMZ,
                        smartDirectionState = SmartDirectionState(
                            detectionState = DirectionDetectionState.RHS_CONFIRMED,
                            confirmedSide = "RHS",
                            isIncreasingChainage = false
                        ),
                        cardBgColor = if (isDark) Color(0xFF0A0F1A) else Color.White,
                        cardBorderColor = Color.Transparent,
                        mainTextColor = if (isDark) Color.White else Color(0xFF0F172A),
                        subTextColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B),
                        isDark = isDark,
                        refreshState = ChainageCardRefreshState.IDLE,
                        isGpsStaleOrUnavailable = isGpsStale,
                        currentLocationName = locationName,
                        showLocationAfterKm = true,
                        onClick = {}
                    )
                }
            }
        }

        // Before any location resolves, compact neutral placeholder is shown next to KM
        composeRule.onNodeWithTag("home_chainage_km_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_location_name", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_location_name", useUnmergedTree = true).assertTextEquals("Locating…")

        // Dynamic location updates cleanly
        composeRule.runOnIdle {
            locationName = "Muzaffarnagar, Barla"
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_location_name", useUnmergedTree = true)
            .assertTextEquals("Muzaffarnagar, Barla")

        // Switch to Dark theme + update location + simulate temporary GPS loss while retaining last valid location
        composeRule.runOnIdle {
            isDark = true
            locationName = "Roorkee, Uttarakhand"
            isGpsStale = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_chainage_km_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("home_chainage_location_name", useUnmergedTree = true)
            .assertTextEquals("Roorkee, Uttarakhand")
    }

    @Test
    fun homeMiniMapAndNextChainageCard_renderSmoothlyAcrossAnimatedAndStaticStates() {
        val startLat = 29.4727
        val latStep = 100.0 / 111_194.92664455873
        val pts = (0..15).map { idx -> GeoPoint(startLat + idx * latStep, 77.7085) }
        val route = RouteData(
            id = "route-smooth-anim",
            name = "NH-58",
            fileName = "nh58.kmz",
            markers = listOf(
                RouteMarker("m0", "173+000", Chainage.fromMetres(173_000L), pts.first(), "KM"),
                RouteMarker("m1", "174+000", Chainage.fromMetres(174_000L), pts[10], "KM")
            ),
            alignments = listOf(RouteAlignment("a1", "Main", pts, "INCREASING", "MAIN")),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage.fromMetres(173_000L),
            endChainage = Chainage.fromMetres(174_500L)
        )

        var gpsPoint by mutableStateOf(pts[3])
        var isStationary by mutableStateOf(true)
        var distanceMetres by mutableStateOf(280L)

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                Box(modifier = Modifier.size(360.dp, 260.dp)) {
                    HomeKmzCentrelineMiniMap(
                        routeData = route,
                        location = gpsPoint,
                        gpsAccuracy = 3.5f,
                        bearing = 18f,
                        isVisible = true,
                        animationsEnabled = true,
                        isStationary = isStationary,
                        modifier = Modifier.size(340.dp, 180.dp)
                    )
                    NextChainageCard(
                        nextChainage = "174+000",
                        distanceText = "$distanceMetres m",
                        detectedSide = "RHS",
                        distanceMetres = distanceMetres,
                        isReliable = true,
                        cardBgColor = Color(0xFF0A0F1A),
                        cardBorderColor = Color.Transparent,
                        mainTextColor = Color.White,
                        subTextColor = Color(0xFF94A3B8),
                        isDark = true,
                        isAnimating = true
                    )
                }
            }
        }

        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("next_chainage_card").assertIsDisplayed()
        composeRule.onNodeWithTag("next_km_stone_value").assertTextEquals("174+000")

        // Simulate smooth driving GPS progression
        composeRule.runOnIdle {
            isStationary = false
            gpsPoint = pts[5]
            distanceMetres = 80L
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("home_kmz_centreline_mini_map").assertIsDisplayed()
        composeRule.onNodeWithTag("next_km_stone_value").assertTextEquals("174+000")
    }
}
