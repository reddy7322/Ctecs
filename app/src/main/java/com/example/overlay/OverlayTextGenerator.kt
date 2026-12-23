package com.example.overlay

import com.example.model.CameraMode
import com.example.model.CaptureSnapshot
import com.example.model.CoordinateFormat
import com.example.model.OverlayConfig
import com.example.model.OverlayTemplate
import com.example.model.ProjectProfile
import com.example.model.GeoPoint
import com.example.model.WeatherObservation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

object OverlayTextGenerator {

    /**
     * Single authoritative resolver for displaying or stamping road side across:
     * - Camera Portrait & Landscape live preview
     * - Captured photos, recorded videos, and EXIF metadata
     * - Mini Maps & HUD panels
     *
     * Rules:
     * - Manual LHS -> "LHS"
     * - Manual RHS -> "RHS"
     * - Manual BHS / BOTH -> "BHS"
     * - Manual NONE -> null (omitted cleanly)
     * - Automatic mode -> ONLY confirmed "LHS" or "RHS", or null when uncertain/weak GPS (never "AUTO", never "BHS").
     */
    fun resolveAuthoritativeDisplaySide(
        smartDirectionState: com.example.model.SmartDirectionState?,
        projectProfile: ProjectProfile
    ): String? {
        if (smartDirectionState != null) {
            if (smartDirectionState.isManualOverride) {
                return when (smartDirectionState.confirmedSide?.trim()?.uppercase(Locale.ROOT)) {
                    "LHS" -> "LHS"
                    "RHS" -> "RHS"
                    "BHS", "BOTH" -> "BHS"
                    "MEDIAN" -> "MEDIAN"
                    "NONE", null, "" -> null
                    else -> null
                }
            }
            return smartDirectionState.confirmedBinarySide
        }
        return when (projectProfile.roadSide) {
            com.example.model.RoadSide.LHS -> "LHS"
            com.example.model.RoadSide.RHS -> "RHS"
            com.example.model.RoadSide.BOTH -> "BHS"
            com.example.model.RoadSide.MEDIAN -> "MEDIAN"
            com.example.model.RoadSide.NONE -> null
        }
    }

    /**
     * Resolves the authoritative road side for camera overlays, video stamps, EXIF, and gallery metadata.
     * Returns `(sideLabelOrNull, useOverride)`. When [com.example.model.SmartDirectionState] is attached
     * to the capture snapshot, only a confirmed or manually overridden side is stamped—uncertain,
     * weak-GPS, or explicit NONE states intentionally omit any side token.
     */
    fun resolveAuthoritativeCaptureSide(snapshot: CaptureSnapshot): Pair<String?, Boolean> {
        val smartDir = snapshot.matchResult.smartDirectionState
        if (smartDir != null) {
            return resolveAuthoritativeDisplaySide(smartDir, snapshot.projectProfile) to true
        }
        val resolved = resolveAuthoritativeDisplaySide(null, snapshot.projectProfile)
        val forceOverride = snapshot.projectProfile.roadSide == com.example.model.RoadSide.BOTH ||
            snapshot.projectProfile.roadSide == com.example.model.RoadSide.NONE
        return resolved to forceOverride
    }

    fun generateLines(
        config: OverlayConfig,
        project: ProjectProfile,
        location: GeoPoint?,
        accuracy: Float,
        compassHeading: String,
        speedMps: Float?,
        bearing: Float?,
        chainageStr: String,
        cameraMode: CameraMode,
        coordinateFormat: CoordinateFormat,
        is24HourFormat: Boolean,
        timestamp: Long = System.currentTimeMillis(),
        isForCapture: Boolean = false,
        locationName: String = "",
        authoritativeSideOverride: String? = null,
        useAuthoritativeSide: Boolean = false,
        weatherObservation: WeatherObservation? = null,
        timeZone: TimeZone = TimeZone.getDefault(),
        thermalMetadata: com.example.camera.thermal.ThermalMeasurement? = null
    ): List<String> {
        // When Weather Information is enabled, use the centralized 4-line SmartTimestampComposer.
        // When OFF (default), preserve the exact existing timestamp pipeline untouched.
        if (config.showWeatherInfo &&
            config.template != OverlayTemplate.MINIMAL_TIMESTAMP &&
            config.template != OverlayTemplate.NONE
        ) {
            val composed = SmartTimestampComposer.composeLines(
                config = config,
                project = project,
                location = location,
                chainageStr = chainageStr,
                coordinateFormat = coordinateFormat,
                is24HourFormat = is24HourFormat,
                timestampMs = timestamp,
                locationName = locationName,
                weatherObservation = weatherObservation,
                authoritativeSideOverride = authoritativeSideOverride,
                useAuthoritativeSide = useAuthoritativeSide,
                timeZone = timeZone
            )
            val freshThermal = thermalMetadata?.takeIf { it.isFresh(timestamp) }
            return if (freshThermal != null) {
                val thermalLine = freshThermal.formatOverlayLine()
                if (thermalLine.isNotBlank()) composed + thermalLine else composed
            } else {
                composed
            }
        }

        val lines = mutableListOf<String>()

        when (config.template) {
            OverlayTemplate.GPS_COORDINATES_ONLY -> {
                if (config.showTimestamp) {
                    val pattern = if (is24HourFormat) "dd MMMM yyyy HH:mm" else config.timestampFormat
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    lines.add(sdf.format(Date(timestamp)))
                }
                if (config.showCoordinates && location != null) {
                    lines.add(location.formatReference(config.coordinatePrecision))
                }
                if (config.showLocationName) {
                    val locStr = locationName.ifBlank { config.lastDetectedLocationName }.trim()
                    if (locStr.isNotBlank() && !locStr.equals("None", ignoreCase = true)) {
                        lines.add(locStr)
                    }
                }
            }
            OverlayTemplate.MINIMAL_TIMESTAMP -> {
                if (config.showTimestamp) {
                    val pattern = if (is24HourFormat) "dd MMMM yyyy HH:mm" else config.timestampFormat
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    lines.add(sdf.format(Date(timestamp)))
                }
            }
            else -> {
                val timestampStr = if (config.showTimestamp) {
                    val pattern = if (is24HourFormat) "dd MMMM yyyy HH:mm" else config.timestampFormat
                    val sdf = SimpleDateFormat(pattern, Locale.US)
                    sdf.format(Date(timestamp))
                } else null

                val isTimeAbove = config.timePosition.equals("Time in above", ignoreCase = true)

                // 1. Timestamp (if above)
                if (isTimeAbove && timestampStr != null) {
                    lines.add(timestampStr)
                }

                // 2. Coordinates, Altitude, Accuracy
                if (config.showCoordinates && location != null) {
                    val coordText = when (coordinateFormat) {
                        CoordinateFormat.DMS -> {
                            val latDms = toDmsStatic(location.latitude, true)
                            val lngDms = toDmsStatic(location.longitude, false)
                            "$latDms $lngDms"
                        }
                        else -> {
                            String.format(Locale.US, "%.4f°N %.4f°E", location.latitude, location.longitude)
                        }
                    }
                    var coordLine = coordText
                    if (config.showAltitude && location.altitude != 0.0) {
                        coordLine += " Alt: ${location.altitude.toInt()}m"
                    }
                    if (config.showAccuracy && accuracy > 0f) {
                        val accMargin = if (config.gpsAccuracyMarginPreset != "Off") " (${config.gpsAccuracyMarginPreset})" else " (±${accuracy.toInt()}m)"
                        coordLine += accMargin
                    }
                    lines.add(coordLine)
                }

                // 3. Dynamic Location Name (Independently toggled & rendered)
                if (config.showLocationName) {
                    val locStr = locationName.ifBlank { config.lastDetectedLocationName }.trim()
                    if (locStr.isNotBlank() && !locStr.equals("None", ignoreCase = true)) {
                        lines.add(locStr)
                    }
                }

                // 4. Custom Address breakdown (if configured)
                val displayAddr = if (config.customAddressText.isNotBlank()) {
                    config.customAddressText
                } else {
                    config.locationAddressOption
                }
                if (displayAddr.isNotBlank() && !displayAddr.equals("None", ignoreCase = true) && !displayAddr.equals("Null", ignoreCase = true) && (!config.showLocationName || !displayAddr.equals(locationName, ignoreCase = true))) {
                    lines.add(displayAddr.trim())
                }

                // 5. Compass
                if (config.showCompass && compassHeading.isNotBlank() && compassHeading != "---") {
                    lines.add("Compass: $compassHeading")
                }

                // 5. Speed & Direction (STRICTLY governed by user settings; OFF by default for preview & capture)
                val shouldShowSpeed = if (isForCapture) config.includeSpeedInCapture else config.showSpeedOnPreview
                val shouldShowDirection = if (isForCapture) config.includeDirectionInCapture else config.showDirectionOnPreview

                val speedValid = speedMps != null && speedMps >= 0f
                val bearingValid = bearing != null

                val speedStr = if (shouldShowSpeed && speedValid) {
                    val speedKmh = speedMps!! * 3.6f
                    String.format(Locale.US, "Speed: %.1f km/h", speedKmh)
                } else null

                val directionStr = if (shouldShowDirection && bearingValid) {
                    val b = bearing!!
                    val directions = arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
                    val index = (((b + 11.25) % 360) / 22.5).toInt()
                    String.format(Locale.US, "Dir: %.0f° %s", b, directions[index % 16])
                } else null

                val telemetryParts = listOfNotNull(speedStr, directionStr)
                if (telemetryParts.isNotEmpty()) {
                    lines.add(telemetryParts.joinToString("  |  "))
                }

                // 6. Project Info / Chainage / Activity / Lane / Side
                // Line 1: Project Name | Stretch | Work Type | {Chainage} { RHS } { I/L} {DBM}
                // Line 2: { Custom Comment } (if user added only, on next line)
                if (config.showProjectInfo || config.showChainage) {
                    val highwayLine = project.buildHighwayText(
                        chainageFormatted = if (config.showChainage) chainageStr else "",
                        includeProjectName = config.showProjectInfo,
                        sideOverride = authoritativeSideOverride,
                        useSideOverride = useAuthoritativeSide,
                        includeProjectId = config.showTimestampProjectId,
                        includeWorkType = config.showTimestampWorkType,
                        includeStretchName = config.showTimestampStretchName,
                        includeNatureOfWork = config.showTimestampNatureOfWork
                    )
                    if (highwayLine.isNotBlank()) {
                        lines.add(highwayLine)
                    }
                    val customComment = project.getCustomCommentLine()
                    if (customComment != null) {
                        lines.add(customComment)
                    }
                }

                // 7. Timestamp (if below)
                if (!isTimeAbove && timestampStr != null) {
                    lines.add(timestampStr)
                }
            }
        }

        val freshThermal = thermalMetadata?.takeIf { it.isFresh(timestamp) }
        if (freshThermal != null) {
            val thermalLine = freshThermal.formatOverlayLine()
            if (thermalLine.isNotBlank()) {
                lines.add(thermalLine)
            }
        }

        return lines.filter { it.isNotBlank() }
    }

    private fun toDmsStatic(coord: Double, isLat: Boolean): String {
        val abs = abs(coord)
        val degrees = abs.toInt()
        val minutes = ((abs - degrees) * 60.0).toInt()
        val seconds = (((abs - degrees) * 60.0 - minutes) * 60.0).toInt()
        val ref = if (isLat) {
            if (coord >= 0) "N" else "S"
        } else {
            if (coord >= 0) "E" else "W"
        }
        return String.format(Locale.US, "%d°%d'%d\"%s", degrees, minutes, seconds, ref)
    }
}
