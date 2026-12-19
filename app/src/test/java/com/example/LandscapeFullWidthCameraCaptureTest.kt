package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.util.Size
import androidx.test.core.app.ApplicationProvider
import com.example.camera.CameraOutputFormatEngine
import com.example.camera.CameraResolutionHelper
import com.example.model.CameraCropMode
import com.example.model.CaptureSnapshot
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.MatchConfidence
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.overlay.OverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LandscapeFullWidthCameraCaptureTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `Landscape Full dynamically selects native full-width 20_9 JPEG on Galaxy S21 Ultra class hardware`() {
        // Real Samsung SM-G998B (Galaxy S21 Ultra, 3200x1440 = 20:9 display) Camera2 JPEG sizes
        val s21UltraJpegSizes = listOf(
            Size(12000, 9000), // 108MP (above 24MP cap)
            Size(4000, 3000),  // 12MP 4:3
            Size(4000, 2252),  // 9MP 16:9
            Size(4000, 1800),  // 7.2MP 20:9 native Full landscape
            Size(2400, 1080),  // 2.6MP low-res 20:9 (must NOT beat 4000x1800)
            Size(1920, 1440),
            Size(1920, 1080),
            Size(1920, 864),
            Size(1088, 1088)   // 1:1 square
        )

        val ordered = CameraResolutionHelper.selectOptimalLandscapeFullPhotoSizes(
            supportedSizes = s21UltraJpegSizes,
            targetLandscapeRatio = 3200f / 1440f, // 20:9 = 2.2222
            nativeSensorRatio = 4f / 3f
        )

        assertEquals(
            "Landscape + Full must select native full-width 4000x1800 instead of 4000x3000 4:3",
            Size(4000, 1800),
            ordered.first()
        )
        assertEquals(
            "Second fallback must preserve full 4000px horizontal width (16:9)",
            Size(4000, 2252),
            ordered[1]
        )
        assertFalse(
            "Square 1088x1088 must never be selected",
            ordered.contains(Size(1088, 1088))
        )
        assertNotNull(
            CameraResolutionHelper.buildLandscapeFullPhotoResolutionSelector(
                targetLandscapeRatio = 20f / 9f
            )
        )
    }

    @Test
    fun `Landscape Full never downgrades to low-res 20_9 when only full-width 16_9 and 4_3 exist`() {
        // Device whose HAL only exposes full-width 4000x3000 and 4000x2250, plus a tiny 2400x1080 20:9
        val limitedHalSizes = listOf(
            Size(4000, 3000),
            Size(4000, 2250),
            Size(2400, 1080),
            Size(1920, 864),
            Size(1088, 1088)
        )

        val ordered = CameraResolutionHelper.selectOptimalLandscapeFullPhotoSizes(
            supportedSizes = limitedHalSizes,
            targetLandscapeRatio = 20f / 9f,
            nativeSensorRatio = 4f / 3f
        )

        assertEquals(
            "Must keep full 4000px horizontal width (4000x2250) instead of downgrading to 2400x1080",
            Size(4000, 2250),
            ordered.first()
        )
    }

    @Test
    fun `Landscape Full preview selector picks native wide preview stream to match capture FOV 1 to 1`() {
        val previewSizes = listOf(
            Size(1920, 1080), // 16:9
            Size(1920, 864),  // 20:9 (within CameraX 1920x1080 preview bound)
            Size(1440, 1080), // 4:3
            Size(1088, 1088)  // 1:1
        )
        val ordered = CameraResolutionHelper.selectOptimalLandscapeFullPreviewSizes(
            supportedSizes = previewSizes,
            targetLandscapeRatio = 20f / 9f
        )
        assertEquals(Size(1920, 864), ordered.first())

        // With true 20:9 preview ratio passed to EdgeToEdge transform on 20:9 landscape screen,
        // GPU previewScale must be ~1.0x (ZERO extra horizontal zoom/cropping!)
        val transform = CameraOutputFormatEngine.computeEdgeToEdgePreviewTransform(
            containerWidth = 3200f,
            containerHeight = 1440f,
            sensorLongShortRatio = 1920f / 864f,
            cropMode = CameraCropMode.FULL,
            isLandscape = true
        )
        assertTrue(
            "Wide 20:9 preview on 20:9 screen should have ~1.0x scale (no extra zoom), got ${transform.previewScale}",
            abs(transform.previewScale - 1.0f) < 0.02f
        )
        assertTrue(transform.isEdgeToEdgeFilled)
    }

    @Test
    fun `Landscape Full bitmap processing preserves 100 percent horizontal width with ZERO horizontal crop`() {
        // Case A: Camera2 already captured native 4000x1800 (20:9) -> returned untouched, zero copy
        val nativeWide = Bitmap.createBitmap(400, 180, Bitmap.Config.ARGB_8888).apply {
            setPixel(0, 90, Color.RED)     // Far-left edge pixel
            setPixel(399, 90, Color.BLUE)  // Far-right edge pixel
        }
        val fromNativeWide = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = nativeWide,
            cropMode = CameraCropMode.FULL,
            isLandscape = true,
            landscapeFullTargetAspectRatio = 20f / 9f
        )
        assertSame("Native wide capture must be returned untouched without copying", nativeWide, fromNativeWide)
        assertEquals(400, fromNativeWide.width)
        assertEquals(180, fromNativeWide.height)
        assertEquals(Color.RED, fromNativeWide.getPixel(0, 90))
        assertEquals(Color.BLUE, fromNativeWide.getPixel(399, 90))

        // Case B: Camera2 HAL only exposed 4:3 (400x300) -> preserves 100% width (left=0, width=400), frames to 400x180
        val fallback43 = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.DKGRAY)
            setPixel(0, 150, Color.GREEN)     // Far-left center edge pixel
            setPixel(399, 150, Color.YELLOW)  // Far-right center edge pixel
        }
        val fromFallback43 = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = fallback43,
            cropMode = CameraCropMode.FULL,
            isLandscape = true,
            landscapeFullTargetAspectRatio = 20f / 9f
        )
        assertEquals("Horizontal width must be 100% preserved (zero horizontal crop)", 400, fromFallback43.width)
        assertEquals("Height must match 20:9 wide landscape framing", 180, fromFallback43.height)
        assertEquals("Far-left scene edge must be intact", Color.GREEN, fromFallback43.getPixel(0, 90))
        assertEquals("Far-right scene edge must be intact", Color.YELLOW, fromFallback43.getPixel(399, 90))

        // Case C: Camera2 delivered wider native stream (21:9) than screen (19.5:9) -> NEVER crops horizontally!
        val ultraWide = Bitmap.createBitmap(420, 180, Bitmap.Config.ARGB_8888)
        val fromUltraWide = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = ultraWide,
            cropMode = CameraCropMode.FULL,
            isLandscape = true,
            landscapeFullTargetAspectRatio = 19.5f / 9f
        )
        assertSame("Wider native landscape image must never be cropped horizontally", ultraWide, fromUltraWide)

        nativeWide.recycle()
        fallback43.recycle()
        fromFallback43.recycle()
        ultraWide.recycle()
    }

    @Test
    fun `Portrait Full and other crop modes remain 100 percent unchanged`() {
        // Portrait + Full must remain completely uncropped even if target ratio is non-null
        val portrait = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
        val portraitOut = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = portrait,
            cropMode = CameraCropMode.FULL,
            isLandscape = false,
            landscapeFullTargetAspectRatio = 20f / 9f
        )
        assertSame(portrait, portraitOut)
        assertEquals(300, portraitOut.width)
        assertEquals(400, portraitOut.height)

        // Square crop in Landscape stays exact 1:1
        val landscape43 = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val squareOut = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = landscape43,
            cropMode = CameraCropMode.SQUARE_CROP,
            isLandscape = true,
            landscapeFullTargetAspectRatio = 20f / 9f
        )
        assertEquals(300, squareOut.width)
        assertEquals(300, squareOut.height)

        // Rectangular crop in Landscape stays 16:9
        val rectOut = CameraOutputFormatEngine.applyCropModeToBitmap(
            source = landscape43,
            cropMode = CameraCropMode.RECTANGULAR_CROP,
            isLandscape = true,
            landscapeFullTargetAspectRatio = 20f / 9f
        )
        assertEquals(400, rectOut.width)
        assertEquals(224, rectOut.height)

        portrait.recycle()
        landscape43.recycle()
        squareOut.recycle()
        rectOut.recycle()
    }

    @Test
    fun `OverlayRenderer and EXIF saving preserve wide Landscape Full dimensions without cropping or distortion`() {
        val widePhoto = Bitmap.createBitmap(1536, 691, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(30, 34, 40))
        }
        val snapshot = CaptureSnapshot(
            timestamp = 1796509878000L,
            location = GeoPoint(29.8123, 77.8803),
            locationName = "Narsan, Manglaur",
            gpsAccuracy = 3.5f,
            bearing = 180f,
            matchResult = ChainageMatchResult(
                chainage = Chainage(167420L),
                offsetMetres = 2.0,
                confidence = MatchConfidence.HIGH,
                detectedSide = "LHS",
                isManual = false
            ),
            projectProfile = ProjectProfile(
                highwayId = "MH",
                workType = "MCW BC",
                natureOfWork = "Extra Width"
            ),
            overlayConfig = OverlayConfig(
                showTimestamp = true,
                showCoordinates = true,
                showChainage = true,
                showLocationName = true,
                showProjectInfo = true,
                showMapInset = true
            ),
            deviceRotationDegrees = 90,
            cropMode = CameraCropMode.FULL,
            landscapeFullTargetAspectRatio = 20f / 9f
        )

        val stamped = OverlayRenderer.renderOverlay(context, widePhoto, snapshot)
        val outFile = File(context.cacheDir, "landscape_full_test_${System.currentTimeMillis()}.jpg")
        try {
            assertEquals(1536, stamped.width)
            assertEquals(691, stamped.height)

            val saved = OverlayRenderer.saveBitmapWithExif(
                bitmap = stamped,
                destinationFile = outFile,
                snapshot = snapshot,
                jpegQuality = 98,
                context = context
            )
            assertTrue(saved)
            assertTrue(outFile.exists() && outFile.length() > 0L)

            val exif = ExifInterface(outFile.absolutePath)
            assertEquals(
                ExifInterface.ORIENTATION_NORMAL.toString(),
                exif.getAttribute(ExifInterface.TAG_ORIENTATION)
            )
            assertTrue(exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.contains("167+420") == true)
        } finally {
            outFile.delete()
            if (stamped !== widePhoto) stamped.recycle()
            widePhoto.recycle()
        }
    }
}
