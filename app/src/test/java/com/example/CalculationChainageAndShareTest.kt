package com.example

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.model.ManagedProject
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.tools.CalculationReportData
import com.example.ui.tools.CalculationReportImageGenerator
import com.example.ui.tools.CalculationReportRequest
import com.example.ui.tools.CalculationReportShareHelper
import com.example.ui.tools.ChainageRangeStatus
import com.example.ui.tools.ChainageRangeUtils
import com.example.ui.tools.LocalCalculationShareLauncher
import com.example.ui.tools.LocalCalculatorProjectInfo
import com.example.ui.tools.PavementLayersCalculatorScreen
import com.example.ui.tools.ProjectReportInfo
import com.example.ui.tools.ReportField
import com.example.ui.tools.ShareDispatchResult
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
@Config(sdk = [33])
class CalculationChainageAndShareTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chainageUtils_validatesStandardFormatsAndZeroPads() {
        val validCases = listOf(
            "0+000" to 0.0,
            "1+250" to 1250.0,
            "25+500" to 25500.0,
            "142+100" to 142100.0,
            "200+000" to 200000.0,
            "142+100.5" to 142100.5
        )
        validCases.forEach { (input, expected) ->
            val result = ChainageRangeUtils.parseStrictMeters(input)
            assertTrue("Expected valid chainage for '$input'", result.isSuccess)
            assertEquals(expected, result.getOrThrow(), 0.001)
        }

        // Zero padding normalization
        assertEquals("1+050", ChainageRangeUtils.formatOnComplete("1+50"))
        assertEquals("0+000", ChainageRangeUtils.formatOnComplete("0+0"))
        assertEquals("142+100", ChainageRangeUtils.formatMeters(142100.0))
        assertEquals("142+100.5", ChainageRangeUtils.formatMeters(142100.5))

        // Invalid values strictly rejected
        val invalidCases = listOf("", "abc", "-1+200", "-500", "142+1000", "142+100+2", "12+")
        invalidCases.forEach { input ->
            assertTrue(
                "Expected failure for invalid chainage '$input'",
                ChainageRangeUtils.parseStrictMeters(input).isFailure
            )
        }
    }

    @Test
    fun chainageUtils_rangeEvaluationHandlesValidReversedPartialAndFallback() {
        // Valid 500m range
        val valid = ChainageRangeUtils.evaluateRange("142+100", "142+600")
        assertTrue(valid is ChainageRangeStatus.Valid)
        valid as ChainageRangeStatus.Valid
        assertEquals("142+100", valid.fromFormatted)
        assertEquals("142+600", valid.toFormatted)
        assertEquals(500.0, valid.lengthMeters, 0.001)
        assertEquals(500.0, ChainageRangeUtils.resolveEffectiveLength(valid, "250"), 0.001)
        assertEquals("From Chainage", ChainageRangeUtils.resolveLengthSourceLabel(valid))

        // Reversed range never produces negative length
        val reversed = ChainageRangeUtils.evaluateRange("142+600", "142+100")
        assertTrue(reversed is ChainageRangeStatus.Reversed)
        assertEquals(250.0, ChainageRangeUtils.resolveEffectiveLength(reversed, "250"), 0.001)
        assertEquals("Manual", ChainageRangeUtils.resolveLengthSourceLabel(reversed))

        // Partial & Empty fall back cleanly to manual length
        val partial = ChainageRangeUtils.evaluateRange("142+100", "")
        assertTrue(partial is ChainageRangeStatus.Partial)
        assertEquals(320.0, ChainageRangeUtils.resolveEffectiveLength(partial, "320"), 0.001)

        val empty = ChainageRangeUtils.evaluateRange("", "")
        assertEquals(ChainageRangeStatus.Empty, empty)
        assertEquals(500.0, ChainageRangeUtils.resolveEffectiveLength(empty, "500"), 0.001)

        // Invalid range keeps manual length fallback
        val invalid = ChainageRangeUtils.evaluateRange("142+1200", "142+600")
        assertTrue(invalid is ChainageRangeStatus.Invalid)
        assertEquals(400.0, ChainageRangeUtils.resolveEffectiveLength(invalid, "400"), 0.001)
    }

    @Test
    fun reportData_omitsInvalidProjectFieldsAndBuildsExpectedCaption() {
        val sparseProject = ManagedProject(
            id = "NH48",
            projectCode = "NH48",
            name = "NH48",
            workType = "MM – Major Maintenance",
            natureOfWork = "null",
            location = "N/A",
            cameraConfig = ProjectCameraConfig(
                defaultRoadSide = "NONE",
                defaultLane = "undefined",
                defaultActivity = "NONE"
            )
        )
        val sparseProfile = ProjectProfile(
            projectId = "NH48",
            highwayId = "NH48",
            roadSide = RoadSide.NONE,
            lane = "NONE",
            activity = "NONE"
        )
        val info = ProjectReportInfo.from(sparseProject, sparseProfile)
        assertNotNull(info)

        val report = CalculationReportData(
            calculatorId = "bc_quantity",
            calculatorName = "BC Quantity Calculator",
            morthClause = "MoRTH Clause 507",
            projectInfo = info,
            fromChainage = "142+100",
            toChainage = "142+600",
            stretchLengthLabel = "500 m",
            lengthSourceLabel = "From Chainage",
            inputs = listOf(
                ReportField("Paving Width", "7.00 m"),
                ReportField("Blank Input", "NONE"),
                ReportField("Null Input", "null")
            ),
            results = listOf(
                ReportField("Paving Area", "3,500.0 m²"),
                ReportField("Compacted Volume", "140.00 m³"),
                ReportField("Total BC Mix Required", "330.40 MT"),
                ReportField("Empty Result", "   ")
            ),
            primaryResultLabel = "Total BC Mix Required",
            primaryResultValue = "330.40 MT"
        )

        val projectLabels = report.validProjectFields().map { it.label }
        assertTrue(projectLabels.contains("Project ID"))
        assertTrue(projectLabels.contains("Work Type"))
        assertFalse(projectLabels.contains("Road Side"))
        assertFalse(projectLabels.contains("Lane"))
        assertFalse(projectLabels.contains("Nature of Work"))
        assertFalse(projectLabels.contains("Stretch Name"))

        assertEquals(1, report.validInputFields().size)
        assertEquals(3, report.validResultFields().size)
        assertEquals("CTECS | BC Quantity Report | Ch. 142+100 to 142+600", report.buildCaption())
        assertTrue(report.buildShareFilename().startsWith("CTECS_bc_quantity_"))
        assertTrue(report.buildShareFilename().endsWith(".png"))
    }

    @Test
    fun imageGenerator_rendersDynamicHeightPngBitmapsAndSharesSafely() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val compactReport = CalculationReportData(
            calculatorId = "dbm_quantity",
            calculatorName = "DBM Quantity Calculator",
            morthClause = "MoRTH Clause 505",
            fromChainage = "142+100",
            toChainage = "142+600",
            stretchLengthLabel = "500 m",
            lengthSourceLabel = "From Chainage",
            inputs = listOf(
                ReportField("Width", "7.50 m"),
                ReportField("Thickness", "50 mm")
            ),
            results = listOf(
                ReportField("Area", "3,750.0 m²"),
                ReportField("Volume", "187.50 m³")
            ),
            primaryResultLabel = "Total DBM Mix",
            primaryResultValue = "431.25 MT"
        )

        val richReport = compactReport.copy(
            calculatorId = "concrete_quantity",
            calculatorName = "Concrete & PCC Quantity Calculator",
            inputs = (1..12).map { ReportField("Input Field $it", "$it.00 m") },
            results = (1..10).map { ReportField("Calculated Result $it", "$it,000.0 kg") },
            notes = "Ensure M30 mix design complies with MoRTH Section 1700 and IS:456 requirements with adequate curing."
        )

        val compactBitmap = CalculationReportImageGenerator.render(app, compactReport)
        val richBitmap = CalculationReportImageGenerator.render(app, richReport)

        try {
            assertEquals(1080, compactBitmap.width)
            assertEquals(1080, richBitmap.width)
            assertTrue("Expected non-trivial compact report height", compactBitmap.height > 700)
            assertTrue(
                "Expected dynamic height to grow with more fields (${richBitmap.height} vs ${compactBitmap.height})",
                richBitmap.height > compactBitmap.height
            )

            val savedFileResult = CalculationReportShareHelper.saveToCache(
                app,
                compactBitmap,
                compactReport.buildShareFilename()
            )
            assertTrue(savedFileResult.isSuccess)
            val savedFile = savedFileResult.getOrThrow()
            assertTrue(savedFile.exists() && savedFile.length() > 1000L)

            val shareUri = CalculationReportShareHelper.getShareUri(app, savedFile)
            val intent = CalculationReportShareHelper.buildImageShareIntent(
                uri = shareUri,
                caption = compactReport.buildCaption(),
                subject = compactReport.calculatorName
            )
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals("image/png", intent.type)
            assertEquals(shareUri, intent.getParcelableExtra(Intent.EXTRA_STREAM))
            assertEquals(compactReport.buildCaption(), intent.getStringExtra(Intent.EXTRA_TEXT))
            assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // WhatsApp fallback gracefully handles missing package on Robolectric
            val waResult = CalculationReportShareHelper.shareImageViaWhatsAppOrFallback(
                context = app,
                uri = shareUri,
                caption = compactReport.buildCaption(),
                subject = compactReport.calculatorName
            )
            assertTrue(
                waResult == ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK ||
                    waResult == ShareDispatchResult.FAILED_NO_APP
            )
        } finally {
            compactBitmap.recycle()
            richBitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h1200dp-port")
    fun pavementCalculators_chainageSyncSwapClearAndIndependentShareWork() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        var lastRequest: CalculationReportRequest? = null
        val projectInfo = ProjectReportInfo(
            projectId = "MH-01",
            workType = "MM – Major Maintenance",
            roadSide = "LHS",
            lane = "O/L"
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                CompositionLocalProvider(
                    LocalCalculatorProjectInfo provides projectInfo,
                    LocalCalculationShareLauncher provides { req -> lastRequest = req }
                ) {
                    PavementLayersCalculatorScreen(context = app)
                }
            }
        }
        composeRule.waitForIdle()

        // Default BC manual length is 500 -> replace with 300 to confirm Clear restores untouched manual length
        composeRule.onNodeWithTag("bc_length_input").performScrollTo().performTextReplacement("300")
        composeRule.waitForIdle()

        // Enter valid From/To range 142+100 -> 142+600 (500 m)
        composeRule.onNodeWithTag("bc_from_chainage").performScrollTo().performTextInput("142+100")
        composeRule.onNodeWithTag("bc_to_chainage").performScrollTo().performTextInput("142+600")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bc_chainage_status_valid").assertIsDisplayed()
        composeRule.onNodeWithTag("bc_length_input").assertTextContains("500")
        composeRule.onNodeWithText("330.40 MT").assertIsDisplayed()
        composeRule.onNodeWithText("14 Trips").assertIsDisplayed()

        // Share BC report independently
        composeRule.onNodeWithTag("bc_share_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val bcReport = lastRequest?.initialData
        assertNotNull(bcReport)
        assertEquals("bc_quantity", bcReport?.calculatorId)
        assertEquals("142+100", bcReport?.fromChainage)
        assertEquals("142+600", bcReport?.toChainage)
        assertEquals("500 m", bcReport?.stretchLengthLabel)
        assertEquals("330.40 MT", bcReport?.primaryResultValue)
        assertEquals("14 Trips", bcReport?.secondaryResultValue)

        // Reverse To < From -> shows warning, does not auto-reverse
        composeRule.onNodeWithTag("bc_to_chainage").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("bc_to_chainage").performTextInput("142+050")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bc_chainage_status_reversed").assertIsDisplayed()
        // Manual fallback (300) is preserved
        composeRule.onNodeWithTag("bc_length_input").assertTextContains("300")

        // User explicitly taps Swap -> valid 50 m stretch
        composeRule.onNodeWithTag("bc_chainage_swap").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bc_chainage_status_valid").assertIsDisplayed()
        composeRule.onNodeWithTag("bc_length_input").assertTextContains("50")

        // Clear restores untouched manual length (300)
        composeRule.onNodeWithTag("bc_chainage_clear").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bc_length_input").assertTextContains("300")

        // Share DBM independently — must not leak BC chainage or BC-specific labels
        composeRule.onNodeWithTag("dbm_share_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val dbmReport = lastRequest?.initialData
        assertNotNull(dbmReport)
        assertEquals("dbm_quantity", dbmReport?.calculatorId)
        assertFalse(dbmReport?.results?.any { it.label.contains("BC Mix") } == true)
        assertEquals(null, dbmReport?.fromChainage)

        // Share WMM independently
        composeRule.onNodeWithTag("wmm_share_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("wmm_gsb_quantity", lastRequest?.initialData?.calculatorId)
    }
}
