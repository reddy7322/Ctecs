package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.ProjectProfile
import com.example.ui.tools.CoatTestEvaluator
import com.example.ui.tools.CoatTestLocalRepository
import com.example.ui.tools.CoatTestPdfGenerator
import com.example.ui.tools.CoatTestRecord
import com.example.ui.tools.CoatTestSpecifications
import com.example.ui.tools.CoatTestStatus
import com.example.ui.tools.CoatTestType
import com.example.ui.tools.CoatTrayReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CoatTestEngineAndPdfTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun tackCoat_threeValidTraysWithinMorthTable500_4_passesWithExactFormulas() {
        val record = CoatTestRecord(
            testType = CoatTestType.TACK_COAT,
            chainage = "192+230",
            side = "RHS",
            lane = "L1",
            materialType = "RS-1",
            specId = "tack_normal_bituminous", // 0.20 - 0.25 kg/m2
            dateString = "28-11-2026",
            temperatureC = "34",
            trays = listOf(
                // Area 0.09 m2 (300x300mm), Material Wt = 0.020 kg -> 0.2222 kg/m2
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.09", weightBeforeKgText = "0.450", weightAfterKgText = "0.470"),
                // Material Wt = 0.021 kg -> 0.2333 kg/m2
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.09", weightBeforeKgText = "0.452", weightAfterKgText = "0.473"),
                // Material Wt = 0.019 kg -> 0.2111 kg/m2
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.09", weightBeforeKgText = "0.448", weightAfterKgText = "0.467")
            )
        )

        val eval = CoatTestEvaluator.evaluate(record)
        assertEquals(CoatTestStatus.PASS, eval.status)
        assertEquals(3, eval.validTrayCount)
        assertEquals(0.020, eval.trayResults[0].materialWeightKg!!, 1e-6)
        assertEquals(0.020 / 0.09, eval.trayResults[0].rateKgPerSqm!!, 1e-6)
        assertEquals(0.222222, eval.averageRateKgPerSqm!!, 1e-4)
        assertTrue(eval.applicableSpecRangeText.contains("0.20"))
        assertTrue(eval.applicableSpecRangeText.contains("0.25"))
    }

    @Test
    fun tackCoat_fewerThanThreeTrays_neverMarksPass() {
        val record = CoatTestRecord(
            testType = CoatTestType.TACK_COAT,
            specId = "tack_normal_bituminous",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.522"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.523"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "", weightBeforeKgText = "", weightAfterKgText = "")
            )
        )

        val eval = CoatTestEvaluator.evaluate(record)
        assertEquals(CoatTestStatus.REVIEW, eval.status)
        assertEquals(2, eval.validTrayCount)
    }

    @Test
    fun tackCoat_invalidNegativeMaterialWeightOrZeroArea_failsAndNeverPasses() {
        val negativeWeightRecord = CoatTestRecord(
            testType = CoatTestType.TACK_COAT,
            specId = "tack_normal_bituminous",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.490"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.522"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.523")
            )
        )
        val evalNeg = CoatTestEvaluator.evaluate(negativeWeightRecord)
        assertEquals(CoatTestStatus.FAIL, evalNeg.status)
        assertNull(evalNeg.averageRateKgPerSqm)

        val zeroAreaRecord = CoatTestRecord(
            testType = CoatTestType.TACK_COAT,
            specId = "tack_normal_bituminous",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0", weightBeforeKgText = "0.500", weightAfterKgText = "0.522"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.522"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.523")
            )
        )
        val evalZero = CoatTestEvaluator.evaluate(zeroAreaRecord)
        assertEquals(CoatTestStatus.FAIL, evalZero.status)
    }

    @Test
    fun primeCoat_fourTraysWithinMorthTable500_3_passesAndOutOfSpecFails() {
        val passingPrime = CoatTestRecord(
            testType = CoatTestType.PRIME_COAT,
            chainage = "45+100",
            side = "LHS",
            lane = "L2",
            materialType = "SS-1",
            specId = "prime_low_porosity", // 0.70 - 1.00 kg/m2
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.580"), // 0.80
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.585"), // 0.85
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.590"), // 0.90
                CoatTrayReading(trayNumber = "4", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.575")  // 0.75
            )
        )
        val passEval = CoatTestEvaluator.evaluate(passingPrime)
        assertEquals(CoatTestStatus.PASS, passEval.status)
        assertEquals(4, passEval.validTrayCount)
        assertEquals(0.825, passEval.averageRateKgPerSqm!!, 1e-6)

        val underAppliedPrime = passingPrime.copy(
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.550"), // 0.50
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.555"), // 0.55
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.560")  // 0.60
            )
        )
        val failEval = CoatTestEvaluator.evaluate(underAppliedPrime)
        assertEquals(CoatTestStatus.FAIL, failEval.status)
        assertEquals(0.55, failEval.averageRateKgPerSqm!!, 1e-6)
    }

    @Test
    fun approvedProjectSpec_requiresValidUserLimits_andEvaluatesUniformityReview() {
        val missingApprovedSpec = CoatTestRecord(
            testType = CoatTestType.PRIME_COAT,
            specId = CoatTestSpecifications.PRIME_APPROVED_PROJECT_ID,
            approvedMinRateText = "",
            approvedMaxRateText = "",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.580"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.585"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.590")
            )
        )
        assertEquals(CoatTestStatus.REVIEW, CoatTestEvaluator.evaluate(missingApprovedSpec).status)

        val validApprovedSpec = missingApprovedSpec.copy(
            approvedMinRateText = "0.75",
            approvedMaxRateText = "0.95"
        )
        assertEquals(CoatTestStatus.PASS, CoatTestEvaluator.evaluate(validApprovedSpec).status)

        // Average is 0.85 (in 0.75-0.95), but Tray 1 (0.65) and Tray 3 (1.05) fall outside -> REVIEW
        val nonUniform = validApprovedSpec.copy(
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.565"), // 0.65
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.585"), // 0.85
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.605")  // 1.05
            )
        )
        assertEquals(CoatTestStatus.REVIEW, CoatTestEvaluator.evaluate(nonUniform).status)
    }

    @Test
    fun offlineRepository_persistsEditsAndDeletesCleanly() {
        val tempFile = File(context.cacheDir, "test_coat_repo_${System.nanoTime()}.json")
        try {
            val repo1 = CoatTestLocalRepository(tempFile)
            val rec = CoatTestRecord(
                testType = CoatTestType.TACK_COAT,
                chainage = "10+200",
                side = "RHS",
                lane = "L1",
                materialType = "RS-1",
                trays = listOf(
                    CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.09", weightBeforeKgText = "0.400", weightAfterKgText = "0.420"),
                    CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.09", weightBeforeKgText = "0.400", weightAfterKgText = "0.421"),
                    CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.09", weightBeforeKgText = "0.400", weightAfterKgText = "0.419")
                )
            )
            repo1.upsert(rec)

            // Edit same record ID -> must update in-place without duplicating
            val edited = rec.copy(chainage = "10+250", userRemarks = "Verified by RE")
            repo1.upsert(edited)

            val repo2 = CoatTestLocalRepository(tempFile)
            assertEquals(1, repo2.records.value.size)
            assertEquals("10+250", repo2.records.value.first().chainage)
            assertEquals("Verified by RE", repo2.records.value.first().userRemarks)

            repo2.delete(rec.id)
            val repo3 = CoatTestLocalRepository(tempFile)
            assertTrue(repo3.records.value.isEmpty())
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun offlinePdfGenerator_createsValidPdfForTackAndPrimeCoat() {
        val profile = ProjectProfile(highwayId = "NH-44", packageSection = "Pkg-02")

        val tackRecord = CoatTestRecord(
            testType = CoatTestType.TACK_COAT,
            chainage = "192+230",
            side = "RHS",
            lane = "L1",
            materialType = "RS-1",
            temperatureC = "35",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.09", weightBeforeKgText = "0.450", weightAfterKgText = "0.470"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.09", weightBeforeKgText = "0.450", weightAfterKgText = "0.471"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.09", weightBeforeKgText = "0.450", weightAfterKgText = "0.469")
            ),
            userRemarks = "Uniform spray observed"
        )
        val tackEval = CoatTestEvaluator.evaluate(tackRecord)
        val tackFileName = CoatTestPdfGenerator.buildPdfFileName(tackRecord)
        assertTrue(tackFileName.startsWith("TackCoat_Test_192+230_"))
        assertTrue(tackFileName.endsWith(".pdf"))
        val tackBitmap = android.graphics.Bitmap.createBitmap(595, 842, android.graphics.Bitmap.Config.ARGB_8888)
        CoatTestPdfGenerator.drawReportPage(android.graphics.Canvas(tackBitmap), tackRecord, tackEval, profile)
        tackBitmap.recycle()

        val primeRecord = CoatTestRecord(
            testType = CoatTestType.PRIME_COAT,
            chainage = "45+100",
            side = "LHS",
            lane = "L2",
            materialType = "MC-30",
            temperatureC = "30",
            trays = listOf(
                CoatTrayReading(trayNumber = "1", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.580"),
                CoatTrayReading(trayNumber = "2", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.585"),
                CoatTrayReading(trayNumber = "3", trayAreaSqmText = "0.10", weightBeforeKgText = "0.500", weightAfterKgText = "0.590")
            )
        )
        val primeEval = CoatTestEvaluator.evaluate(primeRecord)
        val primeFileName = CoatTestPdfGenerator.buildPdfFileName(primeRecord)
        assertTrue(primeFileName.startsWith("PrimeCoat_Test_45+100_"))
        assertTrue(primeFileName.endsWith(".pdf"))
        val primeBitmap = android.graphics.Bitmap.createBitmap(595, 842, android.graphics.Bitmap.Config.ARGB_8888)
        CoatTestPdfGenerator.drawReportPage(android.graphics.Canvas(primeBitmap), primeRecord, primeEval, profile)
        primeBitmap.recycle()
    }
}
