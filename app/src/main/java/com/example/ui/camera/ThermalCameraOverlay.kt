package com.example.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeviceThermostat
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.camera.thermal.ThermalCoordinateMapper
import com.example.camera.thermal.ThermalRangeMode
import com.example.camera.thermal.ThermalScaleType
import com.example.camera.thermal.ThermalSensorStatus
import com.example.camera.thermal.ThermalUiState

private val ThermalAccentAmber = Color(0xFFFF7A2F)
private val ThermalWarningAmber = Color(0xFFFBBF24)
private val ThermalGlassBg = Color(0xA6080B12)

internal const val THERMAL_CAUTION_MESSAGE = "Attach a thermal device for accurate data"

/**
 * Resolves whether the dynamic hardware caution message should be visible based on genuine
 * sensor state and temperature reading validity/freshness.
 *
 * - Hidden when streaming valid, fresh temperature data.
 * - Hidden while actively connecting / warming up (shows compact connecting status instead).
 * - Shown when offline, unavailable, permission/SDK required, errored, or readings become invalid/stale.
 */
internal fun shouldShowThermalHardwareCaution(
    thermalState: ThermalUiState,
    nowMs: Long = System.currentTimeMillis()
): Boolean {
    if (thermalState.status == ThermalSensorStatus.CONNECTING) {
        return false
    }
    if (thermalState.isStreaming) {
        val fresh = thermalState.getFreshMeasurement(nowMs)
        return fresh == null || !fresh.isValid
    }
    return true
}

/**
 * Minimalist Thermal Camera viewfinder overlay.
 *
 * - When a genuine thermal camera/SDK adapter is actively streaming radiometric frames:
 *   renders the live false-color bitmap, interactive tap/drag target crosshair, hot/cold markers,
 *   continuous spot/min/max/avg readout, and tiny °C/°F, palette, and range controls.
 * - When offline, awaiting USB permission, missing a vendor SDK adapter, or receiving invalid/stale
 *   temperature readings: displays a tiny unobtrusive caution indicator near the temperature readout
 *   slot without covering preview aiming, timestamp, metadata, or camera controls.
 */
@Composable
fun ThermalCameraOverlay(
    thermalState: ThermalUiState,
    onMoveTarget: (Float, Float) -> Unit,
    onToggleUnit: () -> Unit,
    onCyclePalette: () -> Unit,
    onToggleRangeMode: () -> Unit,
    onRequestPermissionOrScan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val freshMeasurement = thermalState.getFreshMeasurement()
    val hasValidReading = thermalState.isStreaming && freshMeasurement != null && freshMeasurement.isValid
    val showCaution = shouldShowThermalHardwareCaution(thermalState)
    val isConnecting = thermalState.status == ThermalSensorStatus.CONNECTING
    val liveBitmap = thermalState.latestBitmap

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val cautionMaxWidth = (maxWidth * 0.46f).coerceIn(112.dp, 240.dp)
        if (thermalState.isStreaming && liveBitmap != null && !liveBitmap.isRecycled) {
            val imageBitmap = remember(liveBitmap, thermalState.frameSequence) {
                liveBitmap.asImageBitmap()
            }

            // Live genuine thermal preview surface with tap & drag crosshair placement
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(
                        thermalState.frameWidth,
                        thermalState.frameHeight,
                        thermalState.frameRotationDegrees
                    ) {
                        detectTapGestures { offset ->
                            val target = ThermalCoordinateMapper.viewToDisplayedNormalized(
                                viewX = offset.x,
                                viewY = offset.y,
                                viewWidth = size.width.toFloat(),
                                viewHeight = size.height.toFloat(),
                                frameWidth = thermalState.frameWidth,
                                frameHeight = thermalState.frameHeight,
                                rotationDegrees = thermalState.frameRotationDegrees,
                                scaleType = ThermalScaleType.FIT_CENTER
                            )
                            onMoveTarget(target.x, target.y)
                        }
                    }
                    .pointerInput(
                        thermalState.frameWidth,
                        thermalState.frameHeight,
                        thermalState.frameRotationDegrees
                    ) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val target = ThermalCoordinateMapper.viewToDisplayedNormalized(
                                viewX = change.position.x,
                                viewY = change.position.y,
                                viewWidth = size.width.toFloat(),
                                viewHeight = size.height.toFloat(),
                                frameWidth = thermalState.frameWidth,
                                frameHeight = thermalState.frameHeight,
                                rotationDegrees = thermalState.frameRotationDegrees,
                                scaleType = ThermalScaleType.FIT_CENTER
                            )
                            onMoveTarget(target.x, target.y)
                        }
                    }
                    .testTag("thermal_live_preview_surface")
            ) {
                Image(
                    bitmap = imageBitmap,
                    contentDescription = "Live Thermal Camera Feed",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )

                // Crisp minimalist target crosshair + optional min/max markers
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width * thermalState.targetPoint.x.coerceIn(0f, 1f)
                    val cy = size.height * thermalState.targetPoint.y.coerceIn(0f, 1f)
                    val outerR = 12.dp.toPx()
                    val arm = 18.dp.toPx()
                    val strokeW = 1.6.dp.toPx()

                    // Dark outline for high contrast on both bright white-hot & dark pixels
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.65f),
                        radius = outerR,
                        center = Offset(cx, cy),
                        style = Stroke(width = strokeW + 1.4.dp.toPx())
                    )
                    drawCircle(
                        color = ThermalAccentAmber,
                        radius = outerR,
                        center = Offset(cx, cy),
                        style = Stroke(width = strokeW)
                    )
                    // Crosshair ticks
                    drawLine(ThermalAccentAmber, Offset(cx - arm, cy), Offset(cx - outerR + 3.dp.toPx(), cy), strokeW)
                    drawLine(ThermalAccentAmber, Offset(cx + outerR - 3.dp.toPx(), cy), Offset(cx + arm, cy), strokeW)
                    drawLine(ThermalAccentAmber, Offset(cx, cy - arm), Offset(cx, cy - outerR + 3.dp.toPx()), strokeW)
                    drawLine(ThermalAccentAmber, Offset(cx, cy + outerR - 3.dp.toPx()), Offset(cx, cy + arm), strokeW)
                    drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(cx, cy))

                    freshMeasurement?.maxPoint?.let { maxPt ->
                        val mx = size.width * maxPt.x.coerceIn(0f, 1f)
                        val my = size.height * maxPt.y.coerceIn(0f, 1f)
                        drawCircle(Color(0xFFFF3B30), radius = 3.5.dp.toPx(), center = Offset(mx, my))
                    }
                    freshMeasurement?.minPoint?.let { minPt ->
                        val nx = size.width * minPt.x.coerceIn(0f, 1f)
                        val ny = size.height * minPt.y.coerceIn(0f, 1f)
                        drawCircle(Color(0xFF38BDF8), radius = 3.5.dp.toPx(), center = Offset(nx, ny))
                    }
                }
            }

            // Compact live temperature readout (top-left of thermal viewport)
            if (hasValidReading && freshMeasurement != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ThermalGlassBg,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .testTag("thermal_live_readout")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(ThermalAccentAmber)
                            )
                            Text(
                                text = freshMeasurement.spotTempC?.let { thermalState.unit.format(it) }
                                    ?: "--${thermalState.unit.symbol}",
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.testTag("thermal_spot_temp_value")
                            )
                        }
                        val stats = buildList {
                            freshMeasurement.maxTempC?.let { add("H ${thermalState.unit.format(it)}") }
                            freshMeasurement.minTempC?.let { add("L ${thermalState.unit.format(it)}") }
                            freshMeasurement.avgTempC?.let { add("A ${thermalState.unit.format(it)}") }
                        }.joinToString(" · ")
                        if (stats.isNotBlank()) {
                            Text(
                                text = stats,
                                color = Color.White.copy(alpha = 0.80f),
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Compact thermal controls strip (bottom-left of preview area)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ThermalGlassBg,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onToggleUnit)
                        .testTag("thermal_unit_toggle")
                ) {
                    Text(
                        text = thermalState.unit.symbol,
                        color = ThermalAccentAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ThermalGlassBg,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onCyclePalette)
                        .semantics { contentDescription = "Thermal palette ${thermalState.palette.label}" }
                        .testTag("thermal_palette_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.9f),
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = thermalState.palette.shortLabel,
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (thermalState.rangeMode == ThermalRangeMode.MANUAL) Color(0x40FF7A2F) else ThermalGlassBg,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = onToggleRangeMode)
                        .testTag("thermal_range_toggle")
                ) {
                    Text(
                        text = thermalState.rangeMode.label.uppercase(),
                        color = if (thermalState.rangeMode == ThermalRangeMode.MANUAL) ThermalAccentAmber else Color.White.copy(alpha = 0.85f),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp)
                    )
                }
            }
        } else {
            // Honest, ultra-minimalist offline / permission / SDK-required badge (ZERO fake readings)
            val actionNeeded = thermalState.status == ThermalSensorStatus.PERMISSION_REQUIRED ||
                thermalState.status == ThermalSensorStatus.OFFLINE ||
                thermalState.status == ThermalSensorStatus.ERROR
            val badgeIcon = when (thermalState.status) {
                ThermalSensorStatus.PERMISSION_REQUIRED,
                ThermalSensorStatus.DETECTED,
                ThermalSensorStatus.SDK_REQUIRED -> Icons.Rounded.Usb
                else -> Icons.Rounded.DeviceThermostat
            }

            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ThermalGlassBg,
                modifier = Modifier
                    .align(Alignment.Center)
                    .wrapContentSize()
                    .border(
                        width = 0.7.dp,
                        color = if (thermalState.status == ThermalSensorStatus.PERMISSION_REQUIRED) {
                            ThermalAccentAmber.copy(alpha = 0.7f)
                        } else {
                            Color.White.copy(alpha = 0.16f)
                        },
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = actionNeeded, role = Role.Button, onClick = onRequestPermissionOrScan)
                    .testTag("thermal_status_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = if (thermalState.status == ThermalSensorStatus.OFFLINE) {
                            Color.White.copy(alpha = 0.65f)
                        } else {
                            ThermalAccentAmber
                        },
                        modifier = Modifier.size(14.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = thermalState.status.badgeText,
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp,
                            modifier = Modifier.testTag("thermal_offline_badge_text")
                        )
                        thermalState.statusDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                            Text(
                                text = detail,
                                color = Color.White.copy(alpha = 0.58f),
                                fontSize = 8.sp,
                                maxLines = 1
                            )
                        }
                    }
                    if (thermalState.status == ThermalSensorStatus.OFFLINE) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Rescan Thermal USB",
                            tint = Color.White.copy(alpha = 0.55f),
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }

        // Dynamic tiny hardware caution indicator positioned cleanly at the thermal readout anchor (TopStart),
        // keeping preview center, target crosshair, timestamp, metadata, and camera controls unobstructed.
        if (showCaution) {
            val actionNeeded = thermalState.status == ThermalSensorStatus.PERMISSION_REQUIRED ||
                thermalState.status == ThermalSensorStatus.OFFLINE ||
                thermalState.status == ThermalSensorStatus.ERROR
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ThermalGlassBg,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 6.dp, start = 8.dp)
                    .widthIn(max = cautionMaxWidth)
                    .border(
                        width = 0.6.dp,
                        color = ThermalWarningAmber.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clip(RoundedCornerShape(8.dp))
                    .then(
                        if (actionNeeded) {
                            Modifier.clickable(role = Role.Button, onClick = onRequestPermissionOrScan)
                        } else {
                            Modifier
                        }
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Warning: $THERMAL_CAUTION_MESSAGE"
                    }
                    .testTag("thermal_hardware_caution_indicator")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = ThermalWarningAmber.copy(alpha = 0.92f),
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = THERMAL_CAUTION_MESSAGE,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("thermal_hardware_caution_text")
                    )
                }
            }
        } else if (isConnecting) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ThermalGlassBg,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 6.dp, start = 8.dp)
                    .widthIn(max = cautionMaxWidth)
                    .testTag("thermal_connecting_status_indicator")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeviceThermostat,
                        contentDescription = null,
                        tint = ThermalAccentAmber.copy(alpha = 0.9f),
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = thermalState.statusDetail?.takeIf { it.isNotBlank() }
                            ?: thermalState.status.badgeText,
                        color = Color.White.copy(alpha = 0.82f),
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
