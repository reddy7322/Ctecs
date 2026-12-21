package com.example.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraEffect
import androidx.camera.effects.Frame
import androidx.camera.effects.OverlayEffect
import androidx.core.util.Consumer
import com.example.model.CaptureSnapshot

/**
 * High-performance real-time video overlay manager for CTECS.
 *
 * Utilizes CameraX [OverlayEffect] (OpenGL ES 2.0/3.0 SurfaceProcessor pipeline) targeting
 * [CameraEffect.VIDEO_CAPTURE] to render dynamic timestamps, GPS coordinates, chainage,
 * highway details, and logos directly into video frames in real time during active recording.
 *
 * Key Optimizations:
 * 1. Offloads all OpenGL surface composition and canvas drawing to a dedicated [HandlerThread].
 * 2. Decouples GPS/weather/chainage snapshot creation from the GL render thread via
 *    [pushSnapshot]; when [snapshotProvider] is used as a fallback, refreshes are throttled
 *    so the video frame loop never blocks on ViewModel state reads.
 * 3. Uses [VideoChainageSmoother] for bounded, timestamp-based continuous chainage & coordinate
 *    interpolation between reliable GPS fixes while snapping immediately on real equation jumps
 *    and holding steady through temporary GPS loss.
 * 4. Uses allocation-free primitive dirty checks (Long/Int hashes) so idle frames return
 *    immediately with zero Canvas redraw, zero String.format, and zero list allocations.
 * 5. Supports dynamic 4-way orientation (0°, 90°, 180°, 270°) during active recording
 *    without restarting the camera or recording session.
 */
class RealtimeVideoOverlayManager(
    private val context: Context,
    private val snapshotProvider: () -> CaptureSnapshot?,
    private val rotationProvider: () -> Int = { 0 }
) {

    companion object {
        private const val TAG = "RealtimeVideoOverlay"

        /** Minimum interval between fallback snapshotProvider() polls on the GL thread. */
        private const val FALLBACK_PROVIDER_POLL_INTERVAL_MS = 120L

        /** Minimum interval between smooth sub-second chainage redraws during active motion. */
        private const val MIN_CHAINAGE_REDRAW_INTERVAL_MS = 120L
    }

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null
    private var currentEffect: OverlayEffect? = null

    private val chainageSmoother = VideoChainageSmoother()

    // Pre-built snapshot pushed off the GL thread by CameraScreen/ViewModel
    @Volatile
    private var pushedBaseSnapshot: CaptureSnapshot? = null
    @Volatile
    private var lastProviderSnapshot: CaptureSnapshot? = null
    @Volatile
    private var lastProviderPollMs: Long = 0L

    // Primitive state tracking for allocation-free dirty-check caching
    @Volatile
    private var lastRenderedSecond: Long = -1L
    @Volatile
    private var lastRenderedDrawElapsedMs: Long = -1L
    @Volatile
    private var lastRenderedRotation: Int = -1
    @Volatile
    private var lastRenderedChainageMetres: Long = Long.MIN_VALUE
    @Volatile
    private var lastRenderedChainageHash: Int = 0
    @Volatile
    private var lastRenderedCoordsE5: Long = Long.MIN_VALUE
    @Volatile
    private var lastRenderedAccuracy: Int = -1
    @Volatile
    private var lastRenderedSpeed: Int = -1
    @Volatile
    private var lastRenderedHeadingHash: Int = 0
    @Volatile
    private var lastRenderedSideHash: Int = 0
    @Volatile
    private var lastRenderedActivityHash: Int = 0
    @Volatile
    private var lastRenderedLaneHash: Int = 0
    @Volatile
    private var lastRenderedWidth: Int = -1
    @Volatile
    private var lastRenderedHeight: Int = -1
    @Volatile
    private var lastRenderedBearing: Int = Int.MIN_VALUE
    @Volatile
    private var lastRenderedRouteHash: Int = 0
    @Volatile
    private var lastRenderedMiniMapSig: Int = 0
    @Volatile
    private var lastRenderedRetained: Boolean = false
    @Volatile
    private var lastRenderedWeatherHash: Int = 0
    @Volatile
    private var lastRenderedCropMode: com.example.model.CameraCropMode? = null
    @Volatile
    private var lastRenderedProjectOverlayHash: Int = 0

    @Volatile
    private var sessionLastValidLocation: com.example.model.GeoPoint? = null
    @Volatile
    private var sessionLastValidBearing: Float? = null

    @Volatile
    private var isRecordingActive: Boolean = false
    @Volatile
    private var startRecordingRotation: Int = 0

    @Volatile
    private var effectInvalidated: Boolean = false

    // Lightweight overlay rendering diagnostics
    @Volatile
    var overlayRedrawCount: Long = 0L
        private set
    @Volatile
    var overlaySkippedFrameCount: Long = 0L
        private set
    @Volatile
    var lastOverlayDrawDurationMs: Float = 0f
        private set
    @Volatile
    var maxOverlayDrawDurationMs: Float = 0f
        private set

    /**
     * Pushes a fresh pre-built metadata snapshot from a non-GL thread (UI/Coroutine/GPS).
     * Immediately updates [VideoChainageSmoother] so the GL render thread reads pre-computed
     * state with zero blocking or heavy StateFlow work.
     */
    fun pushSnapshot(snapshot: CaptureSnapshot) {
        val nowMs = if (snapshot.timestamp > 0L) snapshot.timestamp else System.currentTimeMillis()
        if (snapshot.location != null) {
            sessionLastValidLocation = snapshot.location
        }
        if (snapshot.bearing != null) {
            sessionLastValidBearing = snapshot.bearing
        }
        pushedBaseSnapshot = snapshot
        chainageSmoother.ingestSnapshot(snapshot, nowMs)
    }

    private fun isRunningOnEmulator(): Boolean {
        val fp = android.os.Build.FINGERPRINT.lowercase()
        val model = android.os.Build.MODEL.lowercase()
        val hw = android.os.Build.HARDWARE.lowercase()
        val product = android.os.Build.PRODUCT.lowercase()
        val brand = android.os.Build.BRAND.lowercase()
        val device = android.os.Build.DEVICE.lowercase()
        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            hw.contains("goldfish") ||
            hw.contains("ranchu") ||
            hw.contains("cutf") ||
            product.contains("sdk") ||
            product.contains("emulator") ||
            product.contains("simulator") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
    }

    @Synchronized
    fun getOrCreateEffect(): OverlayEffect? {
        // On Android emulators (EGL_emulation / SwiftShader), CameraX OverlayEffect spawns a
        // secondary GL context that triggers EGL_BAD_ATTRIBUTE errors. Returning null keeps
        // video recording clean on emulators while real devices retain full real-time GPU overlay.
        if (isRunningOnEmulator()) {
            return null
        }
        if (currentEffect != null && !effectInvalidated) return currentEffect
        if (effectInvalidated) {
            release()
            effectInvalidated = false
        }

        try {
            val thread = HandlerThread("RealtimeVideoOverlayGLThread").apply { start() }
            glThread = thread
            val handler = Handler(thread.looper)
            glHandler = handler

            val errorListener = Consumer<Throwable> { error ->
                Log.e(TAG, "CameraX OverlayEffect error: ${error.message}", error)
                effectInvalidated = true
            }

            val effect = OverlayEffect(
                CameraEffect.VIDEO_CAPTURE,
                1,
                handler,
                errorListener
            )

            effect.setOnDrawListener { frame: Frame ->
                processFrame(frame)
            }

            currentEffect = effect
            Log.i(TAG, "Realtime video overlay effect initialized successfully")
            return effect
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to initialize OverlayEffect: ${e.message}", e)
            release()
            return null
        }
    }

    fun notifyRecordingStarted(initialRotation: Int? = null) {
        isRecordingActive = true
        startRecordingRotation = ((initialRotation ?: rotationProvider()) % 360 + 360) % 360
        // Reset session smoothing and force crisp full draw on first frame
        chainageSmoother.reset()
        sessionLastValidLocation = null
        sessionLastValidBearing = null
        lastProviderPollMs = 0L
        lastRenderedSecond = -1L
        lastRenderedDrawElapsedMs = -1L
        lastRenderedRotation = -1
        lastRenderedChainageMetres = Long.MIN_VALUE
        lastRenderedCoordsE5 = Long.MIN_VALUE
        overlayRedrawCount = 0L
        overlaySkippedFrameCount = 0L
        lastOverlayDrawDurationMs = 0f
        maxOverlayDrawDurationMs = 0f

        pushedBaseSnapshot?.let { snap ->
            if (snap.location != null) sessionLastValidLocation = snap.location
            if (snap.bearing != null) sessionLastValidBearing = snap.bearing
            chainageSmoother.ingestSnapshot(snap, System.currentTimeMillis())
        }
    }

    fun notifyRecordingStopped() {
        isRecordingActive = false
        Log.i(
            TAG,
            "Overlay session stats: redraws=$overlayRedrawCount, skipped=$overlaySkippedFrameCount, " +
                "lastDraw=${String.format(java.util.Locale.US, "%.2f", lastOverlayDrawDurationMs)}ms, " +
                "maxDraw=${String.format(java.util.Locale.US, "%.2f", maxOverlayDrawDurationMs)}ms, " +
                "gpsFixes=${chainageSmoother.totalIngestedFixes}, snaps=${chainageSmoother.totalSnappedCorrections}"
        )
    }

    private fun resolveBaseSnapshotNonBlocking(nowMs: Long, elapsedMs: Long): CaptureSnapshot? {
        val pushed = pushedBaseSnapshot
        if (pushed != null) return pushed

        // Fallback polling path (when caller did not push snapshots from outside GL thread)
        val cached = lastProviderSnapshot
        if (cached != null && (elapsedMs - lastProviderPollMs) < FALLBACK_PROVIDER_POLL_INTERVAL_MS) {
            return cached
        }
        val fresh = snapshotProvider()
        lastProviderPollMs = elapsedMs
        if (fresh != null) {
            lastProviderSnapshot = fresh
            if (fresh.location != null) sessionLastValidLocation = fresh.location
            if (fresh.bearing != null) sessionLastValidBearing = fresh.bearing
            chainageSmoother.ingestSnapshot(fresh, nowMs)
            return fresh
        }
        return cached
    }

    private fun processFrame(frame: Frame): Boolean {
        try {
            val nowMs = System.currentTimeMillis()
            val elapsedMs = SystemClock.elapsedRealtime()
            val baseSnapshot = resolveBaseSnapshotNonBlocking(nowMs, elapsedMs) ?: return true

            val currentSecond = nowMs / 1000L
            val currentRotation = ((rotationProvider() % 360) + 360) % 360
            val frameRotation = ((frame.rotationDegrees % 360) + 360) % 360

            val effectiveLastLoc = baseSnapshot.lastValidLocation ?: sessionLastValidLocation
            val effectiveLastBearing = baseSnapshot.lastValidBearing ?: sessionLastValidBearing
            val isRetained = baseSnapshot.location == null && effectiveLastLoc != null
            val effectiveBearingVal = baseSnapshot.bearing ?: effectiveLastBearing

            // Allocation-free primitive dirty-check values
            val smoothedChainageMetres = chainageSmoother.peekDisplayChainageMetres(nowMs)
            val effectiveChainageHash = baseSnapshot.displayChainage.hashCode()
            val currentCoordsE5 = chainageSmoother.peekLocationE5(nowMs)
            val currentAccuracy = baseSnapshot.gpsAccuracy.toInt()
            val currentSpeed = (baseSnapshot.speedMps ?: -1f).toInt()
            val currentHeadingHash = baseSnapshot.compassHeading.hashCode()

            val smartDir = baseSnapshot.matchResult.smartDirectionState
            val currentSideHash = if (smartDir != null) {
                var h = smartDir.detectionState.ordinal
                h = 31 * h + (smartDir.confirmedSide?.hashCode() ?: 0)
                h = 31 * h + if (smartDir.isManualOverride) 1 else 0
                h
            } else {
                31 * baseSnapshot.projectProfile.roadSide.ordinal + baseSnapshot.matchResult.detectedSide.hashCode()
            }
            val currentActivityHash = baseSnapshot.projectProfile.activity.hashCode()
            val currentLaneHash = baseSnapshot.projectProfile.lane.hashCode()
            val currentBearingInt = effectiveBearingVal?.toInt() ?: Int.MIN_VALUE

            val route = baseSnapshot.activeRoute
            val currentRouteHash = if (route != null) {
                var h = route.name.hashCode()
                h = 31 * h + route.alignments.size
                h = 31 * h + route.markers.size
                h
            } else 0

            val oc = baseSnapshot.overlayConfig
            val currentMiniMapSig = 31 * (if (oc.showMapInset) 1 else 0) +
                oc.getEffectiveMiniMapConfig(isVideo = true).hashCode()

            val wObs = baseSnapshot.weatherObservation
            val currentWeatherHash = if (oc.showWeatherInfo) {
                var h = baseSnapshot.locationName.hashCode()
                h = 31 * h + (wObs?.observedAtMs?.hashCode() ?: 0)
                h = 31 * h + (wObs?.roundedTempC?.hashCode() ?: 0)
                h = 31 * h + (wObs?.conditionLabel?.hashCode() ?: 0)
                h = 31 * h + (wObs?.humidityPercent ?: -1)
                h = 31 * h + (wObs?.windSpeedKmh?.hashCode() ?: 0)
                h = 31 * h + (wObs?.windDirectionDegrees ?: -1)
                h = 31 * h + oc.weatherDisplayFormat.ordinal
                h
            } else 0

            val cropRect = try { frame.cropRect } catch (_: Throwable) { null }
            val hasCrop = cropRect != null && cropRect.width() > 0 && cropRect.height() > 0
            val renderWidth = if (hasCrop) cropRect.width() else frame.size.width
            val renderHeight = if (hasCrop) cropRect.height() else frame.size.height
            val cropLeft = if (hasCrop) cropRect.left.toFloat() else 0f
            val cropTop = if (hasCrop) cropRect.top.toFloat() else 0f

            // Calculate rotation needed on raw buffer canvas to appear upright
            // after the player applies MP4 rotation metadata (frameRotation)
            val delta = if (isRecordingActive) {
                ((currentRotation - startRecordingRotation) % 360 + 360) % 360
            } else 0
            val effectiveCanvasRotation = ((delta - frameRotation) % 360 + 360) % 360

            val currentProjectOverlayHash = computeProjectOverlayHash(baseSnapshot.projectProfile, oc)

            val canRedrawSubSecondChainage = smoothedChainageMetres != lastRenderedChainageMetres &&
                (lastRenderedDrawElapsedMs < 0L || (elapsedMs - lastRenderedDrawElapsedMs) >= MIN_CHAINAGE_REDRAW_INTERVAL_MS)

            val isDirty = (currentSecond != lastRenderedSecond) ||
                (effectiveCanvasRotation != lastRenderedRotation) ||
                canRedrawSubSecondChainage ||
                (effectiveChainageHash != lastRenderedChainageHash && lastRenderedDrawElapsedMs < 0L) ||
                (effectiveChainageHash != lastRenderedChainageHash && smoothedChainageMetres == Long.MIN_VALUE) ||
                (currentCoordsE5 != lastRenderedCoordsE5 && (elapsedMs - lastRenderedDrawElapsedMs) >= MIN_CHAINAGE_REDRAW_INTERVAL_MS) ||
                (currentAccuracy != lastRenderedAccuracy) ||
                (currentSpeed != lastRenderedSpeed) ||
                (currentHeadingHash != lastRenderedHeadingHash) ||
                (currentSideHash != lastRenderedSideHash) ||
                (currentActivityHash != lastRenderedActivityHash) ||
                (currentLaneHash != lastRenderedLaneHash) ||
                (renderWidth != lastRenderedWidth) ||
                (renderHeight != lastRenderedHeight) ||
                (currentBearingInt != lastRenderedBearing) ||
                (currentRouteHash != lastRenderedRouteHash) ||
                (currentMiniMapSig != lastRenderedMiniMapSig) ||
                (isRetained != lastRenderedRetained) ||
                (currentWeatherHash != lastRenderedWeatherHash) ||
                (baseSnapshot.cropMode != lastRenderedCropMode) ||
                (currentProjectOverlayHash != lastRenderedProjectOverlayHash)

            if (!isDirty) {
                overlaySkippedFrameCount++
                return true
            }

            val drawStartNs = System.nanoTime()
            val canvas = frame.overlayCanvas
            // 1. Clear previous canvas buffer
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

            // 2. Sample smoothly interpolated chainage & location (never fabricates during GPS loss)
            val smoothedSnapshot = chainageSmoother.sampleForFrame(baseSnapshot, nowMs)
            val liveSnapshot = smoothedSnapshot.copy(
                timestamp = nowMs,
                deviceRotationDegrees = currentRotation,
                lastValidLocation = smoothedSnapshot.location ?: effectiveLastLoc,
                lastValidBearing = smoothedSnapshot.bearing ?: effectiveLastBearing,
                isGpsRetained = smoothedSnapshot.isGpsRetained || isRetained,
                isVideoCapture = true
            )

            // 3. Render upright overlay adjusted for current dynamic orientation
            renderRotatedOverlay(
                canvas = canvas,
                width = renderWidth,
                height = renderHeight,
                cropLeft = cropLeft,
                cropTop = cropTop,
                effectiveCanvasRotation = effectiveCanvasRotation,
                snapshot = liveSnapshot
            )

            val drawDurationMs = (System.nanoTime() - drawStartNs) / 1_000_000f
            lastOverlayDrawDurationMs = drawDurationMs
            if (drawDurationMs > maxOverlayDrawDurationMs) {
                maxOverlayDrawDurationMs = drawDurationMs
            }
            overlayRedrawCount++

            // Update cached indicators
            lastRenderedSecond = currentSecond
            lastRenderedDrawElapsedMs = elapsedMs
            lastRenderedRotation = effectiveCanvasRotation
            lastRenderedChainageMetres = smoothedChainageMetres
            lastRenderedChainageHash = effectiveChainageHash
            lastRenderedCoordsE5 = currentCoordsE5
            lastRenderedAccuracy = currentAccuracy
            lastRenderedSpeed = currentSpeed
            lastRenderedHeadingHash = currentHeadingHash
            lastRenderedSideHash = currentSideHash
            lastRenderedActivityHash = currentActivityHash
            lastRenderedLaneHash = currentLaneHash
            lastRenderedWidth = renderWidth
            lastRenderedHeight = renderHeight
            lastRenderedBearing = currentBearingInt
            lastRenderedRouteHash = currentRouteHash
            lastRenderedMiniMapSig = currentMiniMapSig
            lastRenderedRetained = isRetained
            lastRenderedWeatherHash = currentWeatherHash
            lastRenderedCropMode = baseSnapshot.cropMode
            lastRenderedProjectOverlayHash = currentProjectOverlayHash
            return true
        } catch (e: Throwable) {
            Log.e(TAG, "Error drawing overlay on frame: ${e.message}", e)
            return true
        }
    }

    private fun computeProjectOverlayHash(
        p: com.example.model.ProjectProfile,
        oc: com.example.model.OverlayConfig
    ): Int {
        var h = p.projectId.hashCode()
        h = 31 * h + p.highwayId.hashCode()
        h = 31 * h + p.packageSection.hashCode()
        h = 31 * h + p.workType.hashCode()
        h = 31 * h + p.natureOfWork.hashCode()
        h = 31 * h + p.subActivity.hashCode()
        h = 31 * h + p.customDescription.hashCode()
        h = 31 * h + p.separator.hashCode()
        h = 31 * h + if (oc.showProjectInfo) 1 else 0
        h = 31 * h + if (oc.showChainage) 1 else 0
        h = 31 * h + if (oc.showTimestampProjectId) 1 else 0
        h = 31 * h + if (oc.showTimestampWorkType) 1 else 0
        h = 31 * h + if (oc.showTimestampStretchName) 1 else 0
        h = 31 * h + if (oc.showTimestampNatureOfWork) 1 else 0
        return h
    }

    /**
     * Renders overlays onto the video frame canvas with mathematically verified orientation mapping.
     * Prevents double-rotation and guarantees that text, map, and logos stay perfectly upright
     * on the final video output across all 4 orientations (Portrait, Landscape Right,
     * Reverse Portrait, Landscape Left).
     */
    private fun renderRotatedOverlay(
        canvas: android.graphics.Canvas,
        width: Int,
        height: Int,
        cropLeft: Float,
        cropTop: Float,
        effectiveCanvasRotation: Int,
        snapshot: CaptureSnapshot
    ) {
        canvas.save()
        if (cropLeft > 0f || cropTop > 0f) {
            canvas.translate(cropLeft, cropTop)
        }
        when (effectiveCanvasRotation) {
            0 -> {
                drawOverlayWithinCropBounds(canvas, width, height, snapshot)
            }
            90 -> {
                canvas.translate(width.toFloat(), 0f)
                canvas.rotate(90f)
                drawOverlayWithinCropBounds(canvas, height, width, snapshot)
            }
            180 -> {
                canvas.translate(width.toFloat(), height.toFloat())
                canvas.rotate(180f)
                drawOverlayWithinCropBounds(canvas, width, height, snapshot)
            }
            270 -> {
                canvas.translate(0f, height.toFloat())
                canvas.rotate(270f)
                drawOverlayWithinCropBounds(canvas, height, width, snapshot)
            }
            else -> {
                drawOverlayWithinCropBounds(canvas, width, height, snapshot)
            }
        }
        canvas.restore()
    }

    /**
     * Positions existing [OverlayRenderer] strictly within the active [com.example.model.CameraCropMode]
     * bounds so timestamps, GPS, chainage, LHS/RHS, weather, watermark, logo, and mini-map are 100% visible
     * and never clipped in both FULL and cropped video outputs.
     */
    private fun drawOverlayWithinCropBounds(
        canvas: android.graphics.Canvas,
        displayWidth: Int,
        displayHeight: Int,
        snapshot: CaptureSnapshot
    ) {
        val isLandscape = displayWidth >= displayHeight
        val cropRect = com.example.camera.CameraOutputFormatEngine.computeCropRectForMode(
            sourceWidth = displayWidth,
            sourceHeight = displayHeight,
            cropMode = snapshot.cropMode,
            isLandscape = isLandscape
        )
        if (cropRect.isCropped) {
            canvas.save()
            canvas.translate(cropRect.left.toFloat(), cropRect.top.toFloat())
            OverlayRenderer.drawOverlayOnCanvas(
                context = context,
                canvas = canvas,
                width = cropRect.width,
                height = cropRect.height,
                snapshot = snapshot,
                isVideoFrame = true
            )
            canvas.restore()
        } else {
            OverlayRenderer.drawOverlayOnCanvas(
                context = context,
                canvas = canvas,
                width = displayWidth,
                height = displayHeight,
                snapshot = snapshot,
                isVideoFrame = true
            )
        }
    }

    @Synchronized
    fun release() {
        try {
            currentEffect?.close()
        } catch (_: Exception) {}
        currentEffect = null

        glThread?.quitSafely()
        glThread = null
        glHandler = null
        pushedBaseSnapshot = null
        lastProviderSnapshot = null
        chainageSmoother.reset()
    }
}
