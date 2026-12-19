package com.example.navigation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.geo.ChainageMatcher
import com.example.geo.GeoUtils
import com.example.geo.KmzCalibrationEngine
import com.example.location.LocationTracker
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteAlignment
import com.example.model.RouteData
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Simple, deterministic live navigation status shown during active Navigate to Chainage sessions.
 */
enum class LiveNavStatus(val label: String) {
    READY("Ready"),
    NAVIGATING("Navigating"),
    GPS_UNCERTAIN("GPS Uncertain"),
    OFF_ROUTE("Off Route"),
    DESTINATION_REACHED("Destination Reached")
}

/**
 * Internal alignment route slice generated from the current matched position to the destination
 * along the selected KMZ/KML alignment geometry.
 */
data class ChainageNavigationRoute(
    val alignmentId: String,
    val alignmentName: String,
    val points: List<GeoPoint>,
    val startDistanceAlongM: Double,
    val endDistanceAlongM: Double,
    val totalPhysicalDistanceMetres: Double,
    val nominalChainageDiffMetres: Long?,
    val equationSpans: List<KmzCalibrationEngine.SpanEquationInfo> = emptyList(),
    val isContinuous: Boolean = true,
    val discontinuityNote: String? = null,
    val isValid: Boolean = true,
    val validationMessage: String? = null
)

/**
 * Live progress snapshot for an active in-app Navigate to Chainage session.
 */
data class ChainageLiveNavigationState(
    val status: LiveNavStatus,
    val target: ActiveChainageNavigationTarget,
    val currentChainage: Chainage? = null,
    val remainingAlignmentDistanceMetres: Long? = null,
    val initialDistanceMetres: Long? = null,
    val progressFraction: Float = 0f,
    val offRouteOffsetMetres: Double? = null,
    val gpsAccuracyMetres: Float? = null,
    val travelDirectionLabel: String = "",
    val consecutiveArrivalHits: Int = 0,
    val reachedAtMs: Long? = null,
    val statusMessage: String = ""
) {
    val isArrived: Boolean get() = status == LiveNavStatus.DESTINATION_REACHED
}

/**
 * Builds validated polyline route slices along a KMZ/KML alignment between two cumulative distances.
 * Never fabricates straight-line GPS routes when alignment geometry is missing or invalid.
 */
object ChainageNavigationRouteBuilder {

    private const val MAX_VERTEX_DISCONNECT_METRES = 12_000.0
    private const val MAX_SAMPLE_POINTS_FOR_PREVIEW = 180

    fun buildRouteSlice(
        cached: ChainageMatcher.CachedAlignmentGeometry,
        startDistAlongM: Double,
        endDistAlongM: Double,
        nominalChainageDiffMetres: Long?,
        equationSpans: List<KmzCalibrationEngine.SpanEquationInfo>
    ): ChainageNavigationRoute {
        if (cached.points.size < 2 || cached.totalLengthM <= 0.0 || !startDistAlongM.isFinite() || !endDistAlongM.isFinite()) {
            return ChainageNavigationRoute(
                alignmentId = cached.alignmentId,
                alignmentName = cached.alignmentName,
                points = emptyList(),
                startDistanceAlongM = 0.0,
                endDistanceAlongM = 0.0,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpans,
                isContinuous = false,
                discontinuityNote = "Alignment geometry has fewer than 2 valid coordinates.",
                isValid = false,
                validationMessage = "Cannot generate alignment route: missing geometry on ${cached.alignmentName}."
            )
        }

        val clampedStart = startDistAlongM.coerceIn(0.0, cached.totalLengthM)
        val clampedEnd = endDistAlongM.coerceIn(0.0, cached.totalLengthM)
        val lo = minOf(clampedStart, clampedEnd)
        val hi = maxOf(clampedStart, clampedEnd)
        val forward = clampedEnd >= clampedStart

        val startPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedStart)
        val endPt = ChainageMatcher.interpolatePointAtDistanceAlongAlignment(cached, clampedEnd)

        if (!LocationTracker.isValidCoordinate(startPt.latitude, startPt.longitude) ||
            !LocationTracker.isValidCoordinate(endPt.latitude, endPt.longitude)
        ) {
            return ChainageNavigationRoute(
                alignmentId = cached.alignmentId,
                alignmentName = cached.alignmentName,
                points = emptyList(),
                startDistanceAlongM = clampedStart,
                endDistanceAlongM = clampedEnd,
                totalPhysicalDistanceMetres = 0.0,
                nominalChainageDiffMetres = nominalChainageDiffMetres,
                equationSpans = equationSpans,
                isContinuous = false,
                discontinuityNote = "Invalid coordinates found along alignment slice.",
                isValid = false,
                validationMessage = "Cannot generate alignment route: invalid coordinates detected."
            )
        }

        val rawPoints = ArrayList<GeoPoint>()
        rawPoints.add(startPt)

        // Collect interior alignment vertices strictly within (lo, hi)
        if (forward) {
            for (i in cached.points.indices) {
                val d = cached.cumulativeDistances[i]
                if (d > lo + 0.25 && d < hi - 0.25) {
                    val p = cached.points[i]
                    if (LocationTracker.isValidCoordinate(p.latitude, p.longitude)) {
                        rawPoints.add(p)
                    }
                } else if (d >= hi) {
                    break
                }
            }
        } else {
            for (i in cached.points.indices.reversed()) {
                val d = cached.cumulativeDistances[i]
                if (d < hi - 0.25 && d > lo + 0.25) {
                    val p = cached.points[i]
                    if (LocationTracker.isValidCoordinate(p.latitude, p.longitude)) {
                        rawPoints.add(p)
                    }
                } else if (d <= lo) {
                    break
                }
            }
        }
        if (GeoUtils.distanceMetres(rawPoints.last(), endPt) > 0.25 || rawPoints.size == 1) {
            rawPoints.add(endPt)
        }

        // Validate continuity across consecutive points in the sliced route
        var hasDisconnect = false
        var disconnectNote: String? = null
        var computedLen = 0.0
        for (i in 0 until rawPoints.size - 1) {
            val segDist = GeoUtils.distanceMetres(rawPoints[i], rawPoints[i + 1])
            if (!segDist.isFinite()) {
                hasDisconnect = true
                disconnectNote = "Invalid segment distance inside alignment ${cached.alignmentName}."
                break
            }
            if (segDist > MAX_VERTEX_DISCONNECT_METRES) {
                hasDisconnect = true
                disconnectNote = "Disconnected alignment gap (${(segDist / 1000.0).let { String.format(java.util.Locale.US, "%.1f km", it) }}) detected between vertices on ${cached.alignmentName}."
            }
            computedLen += segDist
        }

        // Flag severe chainage-marker inversions / extreme discrepancies as continuity warning
        val inversionSpan = equationSpans.firstOrNull { it.isInversion }
        if (disconnectNote == null && inversionSpan != null) {
            disconnectNote = "Direction inversion on route: ${inversionSpan.summary}"
        }

        val physicalDist = (hi - lo).coerceAtLeast(0.0).let { if (it > 0.0) it else computedLen }

        // Downsample very long slices ONLY for lightweight UI preview while keeping endpoints exact
        val finalPoints = if (rawPoints.size > MAX_SAMPLE_POINTS_FOR_PREVIEW) {
            val step = (rawPoints.size - 1).toDouble() / (MAX_SAMPLE_POINTS_FOR_PREVIEW - 1)
            val sampled = ArrayList<GeoPoint>(MAX_SAMPLE_POINTS_FOR_PREVIEW)
            for (k in 0 until MAX_SAMPLE_POINTS_FOR_PREVIEW - 1) {
                sampled.add(rawPoints[(k * step).toInt().coerceIn(0, rawPoints.lastIndex)])
            }
            sampled.add(rawPoints.last())
            sampled
        } else {
            rawPoints
        }

        return ChainageNavigationRoute(
            alignmentId = cached.alignmentId,
            alignmentName = cached.alignmentName,
            points = finalPoints,
            startDistanceAlongM = clampedStart,
            endDistanceAlongM = clampedEnd,
            totalPhysicalDistanceMetres = physicalDist,
            nominalChainageDiffMetres = nominalChainageDiffMetres,
            equationSpans = equationSpans,
            isContinuous = !hasDisconnect,
            discontinuityNote = disconnectNote,
            isValid = !hasDisconnect,
            validationMessage = if (hasDisconnect) disconnectNote else null
        )
    }
}

/**
 * Stateful, incremental live navigation tracker that reuses the app's existing single GPS &
 * ChainageMatchResult stream (zero duplicate location listeners).
 *
 * Enforces consecutive reliable observations before declaring Destination Reached so a single
 * noisy GPS spike never falsely completes navigation.
 */
class ChainageLiveNavigationTracker {

    companion object {
        const val REQUIRED_CONSECUTIVE_ARRIVAL_FIXES = 2
        const val MAX_RELIABLE_GPS_ACCURACY_METRES = 35.0f
        const val OFF_ROUTE_THRESHOLD_METRES = 100.0
        const val BASE_ARRIVAL_RADIUS_METRES = 25.0
        const val MAX_ARRIVAL_RADIUS_METRES = 50.0
    }

    private var activeTarget: ActiveChainageNavigationTarget? = null
    private var currentState: ChainageLiveNavigationState? = null
    private var consecutiveArrivalHits: Int = 0
    private var previousAlignmentDistM: Double? = null
    private var arrivedLatched: Boolean = false
    private var arrivedNotified: Boolean = false
    private var lastProcessedFixTimeMs: Long = -1L

    fun startNavigation(target: ActiveChainageNavigationTarget): ChainageLiveNavigationState {
        activeTarget = target
        consecutiveArrivalHits = 0
        previousAlignmentDistM = null
        arrivedLatched = false
        arrivedNotified = false
        lastProcessedFixTimeMs = -1L
        val initial = ChainageLiveNavigationState(
            status = LiveNavStatus.READY,
            target = target,
            remainingAlignmentDistanceMetres = target.initialDistanceMetres,
            initialDistanceMetres = target.initialDistanceMetres,
            progressFraction = 0f,
            travelDirectionLabel = target.travelDirection.label,
            statusMessage = "Ready to navigate to ${target.destinationChainage.format()}"
        )
        currentState = initial
        return initial
    }

    fun clear() {
        activeTarget = null
        currentState = null
        consecutiveArrivalHits = 0
        previousAlignmentDistM = null
        arrivedLatched = false
        arrivedNotified = false
        lastProcessedFixTimeMs = -1L
    }

    fun getState(): ChainageLiveNavigationState? = currentState

    fun consumeArrivalNotification(): Boolean {
        if (arrivedLatched && !arrivedNotified) {
            arrivedNotified = true
            return true
        }
        return false
    }

    /**
     * Incrementally evaluates a live GPS + chainage match fix against the active target.
     * Safe to call on every `liveMatchResult` emission without recomputing full KMZ routes.
     */
    fun update(
        matchResult: ChainageMatchResult,
        gpsPoint: GeoPoint?,
        gpsAccuracy: Float,
        routeData: RouteData?,
        calibration: KmzManualCalibration? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ChainageLiveNavigationState? {
        val target = activeTarget ?: return null
        val prev = currentState

        // Preserve reached summary until user clears or starts a new destination
        if (arrivedLatched && prev != null) {
            return prev
        }

        // Ignore route mismatch (e.g., user switched to another KMZ project)
        if (routeData != null && routeData.id != target.routeId) {
            val st = ChainageLiveNavigationState(
                status = LiveNavStatus.GPS_UNCERTAIN,
                target = target,
                currentChainage = matchResult.chainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = target.travelDirection.label,
                statusMessage = "Active KMZ changed — clear or recalculate destination."
            )
            currentState = st
            return st
        }

        // Validate GPS quality and reliability
        val hasValidPoint = gpsPoint != null && LocationTracker.isValidCoordinate(gpsPoint.latitude, gpsPoint.longitude)
        val hasPoorAccuracy = !gpsAccuracy.isFinite() || gpsAccuracy <= 0f || gpsAccuracy > MAX_RELIABLE_GPS_ACCURACY_METRES
        val isMatchUncertain = matchResult.isUncertain ||
            matchResult.confidence == MatchConfidence.NO_MATCH ||
            matchResult.chainage == null

        if (!hasValidPoint || hasPoorAccuracy || isMatchUncertain) {
            consecutiveArrivalHits = 0
            val offRouteOffset = matchResult.offsetMetres.takeIf { it.isFinite() && it >= 0.0 }
            val nextStatus = when {
                offRouteOffset != null && offRouteOffset > OFF_ROUTE_THRESHOLD_METRES -> LiveNavStatus.OFF_ROUTE
                else -> LiveNavStatus.GPS_UNCERTAIN
            }
            val msg = when (nextStatus) {
                LiveNavStatus.OFF_ROUTE ->
                    "Off route (${offRouteOffset?.roundToLong() ?: 0} m from alignment)"
                else -> if (!hasValidPoint) "Waiting for valid GPS fix…"
                else "GPS uncertain (±${gpsAccuracy.roundToLong()} m) — holding progress"
            }
            val st = ChainageLiveNavigationState(
                status = nextStatus,
                target = target,
                currentChainage = matchResult.chainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                offRouteOffsetMetres = offRouteOffset,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = matchResult.smartDirectionState?.detectionState?.shortLabel
                    ?: target.travelDirection.label,
                consecutiveArrivalHits = 0,
                statusMessage = msg
            )
            currentState = st
            return st
        }

        // Check off-route condition BEFORE trusting chainage progress or arrival
        val offsetMetres = matchResult.offsetMetres.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        if (offsetMetres > OFF_ROUTE_THRESHOLD_METRES) {
            consecutiveArrivalHits = 0
            val st = ChainageLiveNavigationState(
                status = LiveNavStatus.OFF_ROUTE,
                target = target,
                currentChainage = matchResult.chainage,
                remainingAlignmentDistanceMetres = prev?.remainingAlignmentDistanceMetres,
                initialDistanceMetres = target.initialDistanceMetres,
                progressFraction = prev?.progressFraction ?: 0f,
                offRouteOffsetMetres = offsetMetres,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = target.travelDirection.label,
                consecutiveArrivalHits = 0,
                statusMessage = "Off route (${offsetMetres.roundToLong()} m from ${target.alignmentName})"
            )
            currentState = st
            return st
        }

        // Compute remaining distance strictly along the target alignment geometry whenever available
        val destDistAlongM: Double? = target.destinationAlignmentDistanceMetres
        val alignmentMatched = (target.alignmentId.isNotBlank() && matchResult.matchedAlignmentId == target.alignmentId) ||
            (target.alignmentName.isNotBlank() && matchResult.matchedAlignmentName == target.alignmentName)

        val currentDistAlongM: Double? = when {
            alignmentMatched && matchResult.matchedSegmentIndex >= 0 && matchResult.distanceAlongAlignmentMetres.isFinite() ->
                matchResult.distanceAlongAlignmentMetres
            routeData != null -> {
                val targetAlign: RouteAlignment? = routeData.alignments.firstOrNull {
                    (target.alignmentId.isNotBlank() && it.id == target.alignmentId) ||
                        it.name == target.alignmentName
                }
                if (targetAlign != null && targetAlign.points.size >= 2) {
                    val cal = calibration?.takeIf { it.routeId == routeData.id }
                    val curCh = matchResult.chainage
                    if (curCh != null) {
                        KmzCalibrationEngine.resolveAlignmentDistanceForCalibratedChainage(
                            targetCalibratedMetres = curCh.metres,
                            routeData = routeData,
                            calibration = cal,
                            targetAlignment = targetAlign,
                            preferredDistanceAlongMetres = previousAlignmentDistM ?: destDistAlongM
                        ).first
                    } else null
                } else null
            }
            else -> null
        }

        val currentCh = matchResult.chainage
        val nominalRemainingM = currentCh?.let { abs(target.destinationChainage.metres - it.metres) }
        val remainingAlignmentM: Long = when {
            destDistAlongM != null && currentDistAlongM != null ->
                abs(destDistAlongM - currentDistAlongM).roundToLong()
            nominalRemainingM != null -> nominalRemainingM
            else -> prev?.remainingAlignmentDistanceMetres ?: 0L
        }

        // Compute progress fraction from initial distance (clamped strictly to 0..1)
        val initialM = target.initialDistanceMetres ?: prev?.initialDistanceMetres ?: remainingAlignmentM.coerceAtLeast(1L)
        val progress = if (initialM > 0L) {
            (1.0f - (remainingAlignmentM.toFloat() / initialM.toFloat())).coerceIn(0f, 1f)
        } else {
            if (remainingAlignmentM <= 25L) 1f else 0f
        }

        // Consecutive reliable observation arrival check (accuracy-scaled radius + pass-through check)
        val arrivalThresholdM = (BASE_ARRIVAL_RADIUS_METRES + minOf(gpsAccuracy.toDouble(), 25.0))
            .coerceIn(BASE_ARRIVAL_RADIUS_METRES, MAX_ARRIVAL_RADIUS_METRES)
        val directGeoDistToDest = if (gpsPoint != null) {
            GeoUtils.distanceMetres(gpsPoint, target.destinationPoint)
        } else {
            Double.MAX_VALUE
        }
        val crossedDestAlongAlignment = if (previousAlignmentDistM != null &&
            currentDistAlongM != null &&
            destDistAlongM != null
        ) {
            val prevDelta = previousAlignmentDistM!! - destDistAlongM
            val curDelta = currentDistAlongM - destDistAlongM
            (prevDelta < -1.0 && curDelta >= -arrivalThresholdM) ||
                (prevDelta > 1.0 && curDelta <= arrivalThresholdM)
        } else false

        val isAtDestinationFix = (remainingAlignmentM <= arrivalThresholdM && directGeoDistToDest <= arrivalThresholdM * 2.5) ||
            (crossedDestAlongAlignment && offsetMetres <= 35.0)

        // Only advance consecutive hit count on distinct observations (avoid counting duplicate cached emits twice)
        val fixTime = matchResult.timestamp.takeIf { it > 0L } ?: nowMs
        val isDistinctFix = lastProcessedFixTimeMs < 0L || fixTime != lastProcessedFixTimeMs
        if (isDistinctFix) {
            lastProcessedFixTimeMs = fixTime
            consecutiveArrivalHits = if (isAtDestinationFix) consecutiveArrivalHits + 1 else 0
        }
        if (currentDistAlongM != null && currentDistAlongM.isFinite()) {
            previousAlignmentDistM = currentDistAlongM
        }

        val dirLabel = when {
            matchResult.smartDirectionState?.hasConfirmedDirection == true -> {
                val inc = matchResult.smartDirectionState?.isIncreasingChainage
                when (inc) {
                    true -> "Increasing"
                    false -> "Decreasing"
                    null -> target.travelDirection.label
                }
            }
            matchResult.smartDirectionState != null -> "Direction Uncertain"
            else -> target.travelDirection.label
        }

        if (consecutiveArrivalHits >= REQUIRED_CONSECUTIVE_ARRIVAL_FIXES) {
            arrivedLatched = true
            val reached = ChainageLiveNavigationState(
                status = LiveNavStatus.DESTINATION_REACHED,
                target = target,
                currentChainage = currentCh,
                remainingAlignmentDistanceMetres = 0L,
                initialDistanceMetres = initialM,
                progressFraction = 1f,
                offRouteOffsetMetres = offsetMetres,
                gpsAccuracyMetres = gpsAccuracy,
                travelDirectionLabel = dirLabel,
                consecutiveArrivalHits = consecutiveArrivalHits,
                reachedAtMs = nowMs,
                statusMessage = "Reached destination ${target.destinationChainage.format()}"
            )
            currentState = reached
            return reached
        }

        val distFormatted = ChainageNavigationResolver.formatChainageDifference(remainingAlignmentM)
        val st = ChainageLiveNavigationState(
            status = LiveNavStatus.NAVIGATING,
            target = target,
            currentChainage = currentCh,
            remainingAlignmentDistanceMetres = remainingAlignmentM,
            initialDistanceMetres = initialM,
            progressFraction = progress,
            offRouteOffsetMetres = offsetMetres,
            gpsAccuracyMetres = gpsAccuracy,
            travelDirectionLabel = dirLabel,
            consecutiveArrivalHits = consecutiveArrivalHits,
            statusMessage = "$distFormatted remaining to ${target.destinationChainage.format()}"
        )
        currentState = st
        return st
    }
}

/**
 * Posts a single clean notification when Destination Reached is confirmed.
 * Strictly uses the single monochrome notification icon `R.drawable.ic_stat_ctecs_nav` (NO setLargeIcon).
 */
object ChainageArrivalNotifier {

    private const val CHANNEL_ID = "ctecs_chainage_nav_arrival"
    private const val NOTIFICATION_ID = 4209

    fun notifyDestinationReached(
        context: Context,
        target: ActiveChainageNavigationTarget
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "Chainage Navigation Arrival",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Alerts when you reach an active Navigate to Chainage destination."
                }
                nm.createNotificationChannel(ch)
            }
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val destText = target.destinationChainage.format()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ctecs_nav)
            .setContentTitle("Destination Reached: $destText")
            .setContentText("Arrived on ${target.alignmentName}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching {
            nm.notify(NOTIFICATION_ID, notification)
        }
    }
}
