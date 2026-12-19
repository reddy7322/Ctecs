package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasTestTag
import com.example.model.ActualSiteMeasurements
import com.example.model.Chainage
import com.example.model.GeoBounds
import com.example.model.GeoPoint
import com.example.model.HighwayWorkActivity
import com.example.model.HourlyWeatherPoint
import com.example.model.ManagedProject
import com.example.model.MoRTHRevision
import com.example.model.RouteAlignment
import com.example.model.RouteData
import com.example.model.RouteMarker
import com.example.model.SurfaceMoistureCondition
import com.example.model.WeatherConditionType
import com.example.model.WeatherForecastBundle
import com.example.model.WeatherIntelligenceSettings
import com.example.model.WeatherObservation
import com.example.model.WeatherUiState
import com.example.morth.MorthCircularConstants
import com.example.morth.MorthComplianceEngine
import com.example.morth.MorthWorkActivity
import com.example.morth.ProjectMorthSpecProfile
import com.example.morth.ProjectRoadAuthority
import com.example.morth.WorkCautionStatus
import com.example.ui.projects.ProjectMorthSettingsSection
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.weather.LiveHighwayLocationSnapshot
import com.example.ui.weather.WeatherDashboardScreen
import com.example.weather.WeatherDelayRiskAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class WeatherRedesignAndMorthComplianceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleObservation(
        tempC: Double = 28.0,
        condition: WeatherConditionType = WeatherConditionType.PARTLY_CLOUDY,
        conditionLabel: String = "Partly Cloudy",
        rainProb: Int? = 84,
        precipMm: Double? = 0.0,
        windKmh: Double = 14.0,
        humidity: Int = 62,
        nowMs: Long = 1_800_000_000_000L
    ): WeatherObservation = WeatherObservation(
        temperatureC = tempC,
        feelsLikeC = tempC + 1.5,
        humidityPercent = humidity,
        windSpeedKmh = windKmh,
        windDirectionDegrees = 210,
        condition = condition,
        conditionLabel = conditionLabel,
        locationName = "NH-48 Corridor",
        latitude = 19.0760,
        longitude = 72.8777,
        observedAtMs = nowMs,
        isDay = true,
        precipitationMm = precipMm,
        rainProbabilityPercent = rainProb,
        uvIndex = 5.4,
        visibilityKm = 9.0
    )

    private fun sampleBundle(
        observation: WeatherObservation,
        rainProb: Int = 84,
        precipMm: Double = 1.8,
        nowMs: Long = observation.observedAtMs
    ): WeatherForecastBundle {
        val hourly = (0 until 12).map { idx ->
            HourlyWeatherPoint(
                epochMs = nowMs + idx * 3_600_000L,
                localHourOfDay = (8 + idx) % 24,
                temperatureC = observation.temperatureC - (idx % 3),
                feelsLikeC = observation.feelsLikeC,
                humidityPercent = observation.humidityPercent,
                windSpeedKmh = observation.windSpeedKmh,
                windDirectionDegrees = 210,
                rainProbabilityPercent = if (idx in 1..3) rainProb else 15,
                precipitationMm = if (idx in 1..3) precipMm else 0.0,
                condition = if (idx in 1..3) WeatherConditionType.CLOUDY else WeatherConditionType.PARTLY_CLOUDY,
                conditionLabel = if (idx in 1..3) "Overcast" else "Partly Cloudy",
                isDay = true
            )
        }
        return WeatherForecastBundle(
            current = observation,
            hourly = hourly,
            daily = emptyList(),
            alerts = emptyList(),
            fetchedAtMs = nowMs
        )
    }

    private fun sampleRoute(): RouteData {
        val pts = listOf(
            GeoPoint(19.0700, 72.8750),
            GeoPoint(19.0760, 72.8777),
            GeoPoint(19.0830, 72.8810),
            GeoPoint(19.0900, 72.8840)
        )
        return RouteData(
            id = "route_mh",
            name = "MH-48 Alignment",
            fileName = "mh48.kmz",
            markers = listOf(
                RouteMarker("m164", "164+000", Chainage(164_000L), pts[0]),
                RouteMarker("m165", "165+000", Chainage(165_000L), pts[2])
            ),
            alignments = listOf(RouteAlignment("al_1", "Main Centreline", pts)),
            bounds = GeoBounds.fromPoints(pts),
            startChainage = Chainage(164_000L),
            endChainage = Chainage(166_000L)
        )
    }

    @Test
    fun circular40729_neverSilentlySwitchesFifthRevision_andEvaluatesNhSeparatelyFromStatePwd() {
        val beforeEffectiveMs = MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_EPOCH_MS - 86_400_000L
        val afterEffectiveMs = MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_EPOCH_MS + 86_400_000L

        val nhProject = ProjectMorthSpecProfile(
            selectedRevision = MoRTHRevision.FIFTH_REVISION_2013,
            roadAuthority = ProjectRoadAuthority.NATIONAL_HIGHWAY
        )

        val preRes = MorthComplianceEngine.evaluateRevisionApplicability(nhProject, beforeEffectiveMs)
        assertFalse(preRes.isEffectiveDateReached)
        assertFalse(preRes.requiresAuthorisedConfirmation)
        assertEquals(MoRTHRevision.FIFTH_REVISION_2013, preRes.activeRevision)

        val postRes = MorthComplianceEngine.evaluateRevisionApplicability(nhProject, afterEffectiveMs)
        assertTrue(postRes.isEffectiveDateReached)
        assertTrue(postRes.isSixthRevisionApplicableToProject)
        assertTrue(postRes.requiresAuthorisedConfirmation)
        // Must NEVER silently switch existing project away from Fifth Revision
        assertEquals(MoRTHRevision.FIFTH_REVISION_2013, postRes.activeRevision)
        assertTrue(postRes.circularReference.contains("407.29"))

        // State PWD evaluated independently of NH 1 Jan 2027 mandate
        val statePwdProject = nhProject.copy(roadAuthority = ProjectRoadAuthority.STATE_PWD)
        val pwdRes = MorthComplianceEngine.evaluateRevisionApplicability(statePwdProject, afterEffectiveMs)
        assertFalse(pwdRes.isSixthRevisionApplicableToProject)
        assertFalse(pwdRes.requiresAuthorisedConfirmation)
    }

    @Test
    fun airTemperatureNeverTriggersSurfaceTempFailure_andForecastRainNeverProhibitsWorkAlone() {
        val coolAirObs = sampleObservation(
            tempC = 8.0, // Below 10C air temp, but surface temp NOT measured!
            rainProb = 84,
            precipMm = 0.0,
            windKmh = 12.0
        )
        val bundle = sampleBundle(coolAirObs, rainProb = 84, precipMm = 1.2)

        // Rain advisory must separate forecast probability from active rain
        val advisory = MorthComplianceEngine.buildRainAdvisory(bundle, nowMs = coolAirObs.observedAtMs)
        assertNotNull(advisory)
        assertFalse(advisory!!.isActiveRainfall)
        assertEquals("RAIN EXPECTED – 84%", advisory.headline)

        // Unmeasured surface temp must emit CAUTION + SITE MEASUREMENT REQUIRED, NEVER NOT_RECOMMENDED
        val unmeasuredCaution = MorthComplianceEngine.evaluateSingleActivityCaution(
            activity = MorthWorkActivity.BC_LAYING,
            observation = coolAirObs,
            upcomingHours = bundle.hourly,
            siteMeasurements = ActualSiteMeasurements(
                pavementSurfaceTempC = null,
                baseMoistureCondition = SurfaceMoistureCondition.DRY
            )
        )
        assertEquals(WorkCautionStatus.CAUTION, unmeasuredCaution.status)
        assertTrue(unmeasuredCaution.shortCaution.contains("Verify actual surface temperature at site"))
        assertEquals(MorthCircularConstants.FLAG_SITE_MEASUREMENT_REQUIRED, unmeasuredCaution.siteMeasurementFlag)

        // Forecast rain 84% + measured warm dry surface must remain CAUTION (not prohibited solely by forecast %)
        val measuredDryWarmCaution = MorthComplianceEngine.evaluateSingleActivityCaution(
            activity = MorthWorkActivity.BC_LAYING,
            observation = coolAirObs.copy(temperatureC = 25.0),
            upcomingHours = bundle.hourly,
            siteMeasurements = ActualSiteMeasurements(
                pavementSurfaceTempC = 28.0,
                baseMoistureCondition = SurfaceMoistureCondition.DRY
            )
        )
        assertEquals(WorkCautionStatus.CAUTION, measuredDryWarmCaution.status)
        assertNull(measuredDryWarmCaution.siteMeasurementFlag)

        // Actual measured pavement surface temp below 10C DOES prohibit BC laying
        val measuredColdFailure = MorthComplianceEngine.evaluateSingleActivityCaution(
            activity = MorthWorkActivity.BC_LAYING,
            observation = coolAirObs,
            upcomingHours = bundle.hourly,
            siteMeasurements = ActualSiteMeasurements(
                pavementSurfaceTempC = 7.5,
                baseMoistureCondition = SurfaceMoistureCondition.DRY
            )
        )
        assertEquals(WorkCautionStatus.NOT_RECOMMENDED, measuredColdFailure.status)

        // Unconfirmed Sixth Revision flags REFERENCE VERIFICATION REQUIRED
        val unverifiedSixth = ProjectMorthSpecProfile(
            selectedRevision = MoRTHRevision.SIXTH_REVISION_2026,
            sixthRevisionConfirmedByAuthority = false
        )
        val refCaution = MorthComplianceEngine.evaluateSingleActivityCaution(
            activity = MorthWorkActivity.BC_LAYING,
            observation = coolAirObs.copy(rainProbabilityPercent = 0),
            siteMeasurements = ActualSiteMeasurements(
                pavementSurfaceTempC = 25.0,
                baseMoistureCondition = SurfaceMoistureCondition.DRY
            ),
            profile = unverifiedSixth
        )
        assertEquals(MorthCircularConstants.FLAG_REFERENCE_VERIFICATION_REQUIRED, refCaution.referenceVerificationFlag)
    }

    @Test
    fun managedProject_persistsMorthSpecProfileAcrossJsonRoundTrip() {
        val profile = ProjectMorthSpecProfile(
            selectedRevision = MoRTHRevision.SIXTH_REVISION_2026,
            roadAuthority = ProjectRoadAuthority.STATE_PWD,
            contractSpecification = "State Highway EPC Contract Schedule-D",
            amendments = "Circular 407.29 + Addendum-01",
            ircAndIsReferences = "IRC:105-2019, IRC:35-2015",
            projectSpecificRequirements = "PMB-40 surface min 15C",
            approvedDeviations = "Night milling approved",
            engineerApprovedInstructions = "Verify IR surface temp every 250m",
            lastVerifiedDate = "2027-01-15",
            verifiedByAuthority = "Independent Engineer",
            sixthRevisionConfirmedByAuthority = true
        )
        val project = ManagedProject(
            id = "proj_morth_1",
            name = "MH-48 Corridor",
            morthSpecProfile = profile
        )
        val restored = ManagedProject.fromJson(project.toJson())
        assertNotNull(restored)
        assertEquals(profile, restored!!.morthSpecProfile)
    }

    @Test
    fun weatherDashboardScreen_displaysProminentChainage_rainAdvisory_miniMap_andExpandableCautions() {
        val nowMs = 1_800_000_000_000L
        val obs = sampleObservation(nowMs = nowMs)
        val bundle = sampleBundle(obs, rainProb = 84, precipMm = 1.6, nowMs = nowMs)
        val snapshot = LiveHighwayLocationSnapshot(
            roadOrProjectName = "MH",
            currentChainageText = "164+944",
            sideOfRoad = "RHS",
            gpsLocationName = "NH-48 Corridor",
            latitude = 19.0760,
            longitude = 72.8777,
            isGpsLive = true
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "amoled") {
                WeatherDashboardScreen(
                    weatherUiState = WeatherUiState.Available(obs),
                    forecastBundle = bundle,
                    resolvedLocationName = "NH-48 Corridor",
                    is24HourFormat = false,
                    settings = WeatherIntelligenceSettings(animationsEnabled = false),
                    assessments = emptyList(),
                    selectedActivity = HighwayWorkActivity.BC_LAYING,
                    hourlyWorkTimeline = emptyList(),
                    siteMeasurements = ActualSiteMeasurements(),
                    delayRiskSummary = WeatherDelayRiskAnalyzer.analyzeDelayRisks(
                        HighwayWorkActivity.BC_LAYING,
                        emptyList()
                    ),
                    actionableAlerts = emptyList(),
                    onSelectActivity = {},
                    onUpdateContractSpec = {},
                    onUpdateSiteMeasurements = {},
                    onRefreshWeather = {},
                    onNavigateBack = {},
                    nowMs = nowMs,
                    liveHighwayLocation = snapshot,
                    activeRoute = sampleRoute(),
                    vehicleBearingDegrees = 42f,
                    projectMorthProfile = ProjectMorthSpecProfile(),
                    activeProjectName = "MH"
                )
            }
        }

        // 1. Prominent project chainage visible directly under location
        composeRule.onNodeWithTag("weather_live_chainage_line").assertIsDisplayed()
        composeRule.onNodeWithText("MH | 164+944 | RHS", substring = true).assertIsDisplayed()

        // 2. Rain Advisory Card visible with forecast probability headline
        composeRule.onNodeWithTag("weather_rain_advisory_card").assertIsDisplayed()
        composeRule.onNodeWithText("RAIN EXPECTED – 84%", substring = true).assertIsDisplayed()

        // 3. Compact Live 2D Mini Map is strictly display-only (no interactive zoom/recenter controls)
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("weather_live_mini_map_card"))
        composeRule.onNodeWithTag("weather_live_mini_map_card").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_minimap_zoom_in").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_minimap_zoom_out").assertDoesNotExist()
        composeRule.onNodeWithTag("weather_minimap_recenter").assertDoesNotExist()

        // 4. Activity-based Work Cautions + tap-to-expand MoRTH Technical Details panel
        composeRule.onNodeWithTag("weather_forecast_tab_list")
            .performScrollToNode(hasTestTag("weather_activity_cautions_section"))
        composeRule.onNodeWithTag("weather_activity_cautions_section").assertIsDisplayed()
        composeRule.onNodeWithTag("weather_caution_row_bc_laying").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_caution_details_bc_laying", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText("SITE MEASUREMENT REQUIRED", substring = true, useUnmergedTree = true).assertExists()

        // Collapse BC details and expand all 9 activities (Milling, Glass Grid, Road Marking, Kerb Painting, Shoulder Work)
        composeRule.onNodeWithTag("weather_caution_row_bc_laying").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_cautions_toggle_all")
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weather_caution_row_kerb_painting").assertExists()
        composeRule.onNodeWithTag("weather_caution_row_shoulder_work").assertExists()
    }

    @Test
    fun projectMorthSettingsSection_requiresAuthorisedConfirmationBeforeSwitchingToSixthRevision() {
        var savedProfile: ProjectMorthSpecProfile? = null
        val project = ManagedProject(
            id = "proj_nh_confirm",
            name = "NH-66 Package-2",
            morthSpecProfile = ProjectMorthSpecProfile(
                selectedRevision = MoRTHRevision.FIFTH_REVISION_2013,
                roadAuthority = ProjectRoadAuthority.NATIONAL_HIGHWAY
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                ProjectMorthSettingsSection(
                    project = project,
                    onSaveProfile = { savedProfile = it },
                    nowMs = MorthCircularConstants.SIXTH_REVISION_NH_EFFECTIVE_EPOCH_MS + 10_000L
                )
            }
        }

        // Clicking 6th Revision opens confirmation card rather than silently switching
        composeRule.onNodeWithTag("morth_rev_sixth").performClick()
        composeRule.onNodeWithTag("project_morth_sixth_rev_confirm_card").assertIsDisplayed()

        // Confirming & saving records authorised Sixth Revision adoption
        composeRule.onNodeWithTag("project_morth_confirm_sixth_btn").performScrollTo().performClick()
        composeRule.onNodeWithTag("project_morth_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNotNull(savedProfile)
        assertEquals(MoRTHRevision.SIXTH_REVISION_2026, savedProfile!!.selectedRevision)
        assertTrue(savedProfile!!.sixthRevisionConfirmedByAuthority)
    }
}
