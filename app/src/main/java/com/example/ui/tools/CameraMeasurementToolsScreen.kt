package com.example.ui.tools

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

enum class CameraMeasurementUtility(val title: String) {
    HEIGHT("Height Calculator"),
    DISTANCE("Distance Calculator"),
    CLINOMETER("Slope & Level"),
    WIDTH_SPAN("Width Sweep")
}

data class CameraHeightResult(
    val heightMeters: Double,
    val slantRangeMeters: Double
)

data class CameraDistanceResult(
    val horizontalDistanceMeters: Double,
    val slantDistanceMeters: Double
)

data class ClinometerResult(
    val angleDegrees: Double,
    val gradePercent: Double,
    val ratioN: Double?,
    val isLevel: Boolean
)

/**
 * Pure trigonometric and optical calculation engine for Camera Tools
 * (Height Calculator, Distance Calculator, Slope & Level Clinometer, Width Sweep).
 */
object CameraMeasurementEngine {

    fun calculateHeightSingleAngle(
        horizontalDistanceM: Double,
        cameraHeightM: Double,
        topAngleDeg: Double
    ): CameraHeightResult {
        val d = horizontalDistanceM.coerceAtLeast(0.0)
        val h0 = cameraHeightM.coerceAtLeast(0.0)
        val clampedDeg = topAngleDeg.coerceIn(-85.0, 85.0)
        val rad = Math.toRadians(clampedDeg)
        val totalHeight = (h0 + d * tan(rad)).coerceAtLeast(0.0)
        val slant = if (cos(rad) > 0.01) d / cos(rad) else d
        return CameraHeightResult(totalHeight, slant)
    }

    fun calculateHeightTwoAngles(
        horizontalDistanceM: Double,
        baseAngleDeg: Double,
        topAngleDeg: Double
    ): CameraHeightResult {
        val d = horizontalDistanceM.coerceAtLeast(0.0)
        val baseRad = Math.toRadians(baseAngleDeg.coerceIn(-85.0, 85.0))
        val topRad = Math.toRadians(topAngleDeg.coerceIn(-85.0, 85.0))
        val height = abs(d * (tan(topRad) - tan(baseRad)))
        val slant = if (cos(topRad) > 0.01) d / cos(topRad) else d
        return CameraHeightResult(height, slant)
    }

    fun calculateDistanceFromDepressionAngle(
        cameraHeightM: Double,
        depressionAngleDeg: Double
    ): CameraDistanceResult {
        val h = cameraHeightM.coerceAtLeast(0.0)
        val clamped = depressionAngleDeg.coerceIn(0.5, 89.0)
        val rad = Math.toRadians(clamped)
        val horizontal = h / tan(rad)
        val slant = h / sin(rad)
        return CameraDistanceResult(horizontal, slant)
    }

    fun calculateDistanceFromOpticalScale(
        knownTargetHeightM: Double,
        frameCoveragePercent: Double,
        verticalFovDeg: Double = 54.0
    ): Double {
        val h = knownTargetHeightM.coerceAtLeast(0.0)
        val cov = (frameCoveragePercent / 100.0).coerceIn(0.02, 1.0)
        val halfFovRad = Math.toRadians((verticalFovDeg.coerceIn(10.0, 140.0)) / 2.0)
        val denom = 2.0 * cov * tan(halfFovRad)
        return if (denom > 1e-6) h / denom else 0.0
    }

    fun calculateClinometer(angleDeg: Double): ClinometerResult {
        val clamped = angleDeg.coerceIn(-85.0, 85.0)
        val tanAbs = abs(tan(Math.toRadians(clamped)))
        val gradePct = tanAbs * 100.0
        val ratio = if (tanAbs > 1e-4) 1.0 / tanAbs else null
        return ClinometerResult(
            angleDegrees = clamped,
            gradePercent = gradePct,
            ratioN = ratio,
            isLevel = abs(clamped) <= 1.5
        )
    }

    fun calculateWidthFromAzimuthSweep(
        distanceM: Double,
        leftAzimuthDeg: Float,
        rightAzimuthDeg: Float
    ): Pair<Double, Double> {
        val sweepDeg = abs(SmartCompassMath.shortestAngleDelta(leftAzimuthDeg, rightAzimuthDeg)).toDouble()
        val width = 2.0 * distanceM.coerceAtLeast(0.0) * sin(Math.toRadians(sweepDeg / 2.0))
        return width to sweepDeg
    }

    fun resolveRearCameraVerticalFovDeg(context: Context): Double {
        return try {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return 54.0
            for (id in manager.cameraIdList) {
                val chars = manager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                    val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val f = focalLengths?.firstOrNull()?.toDouble() ?: 0.0
                    val sensorShort = sensorSize?.let { minOf(it.width, it.height).toDouble() } ?: 0.0
                    if (f > 0.1 && sensorShort > 0.1) {
                        val fovDeg = Math.toDegrees(2.0 * atan(sensorShort / (2.0 * f)))
                        if (fovDeg in 15.0..120.0) return fovDeg
                    }
                }
            }
            54.0
        } catch (_: Throwable) {
            54.0
        }
    }
}

/**
 * Single dedicated Quick Access "Camera Tools" hub exposing:
 * - Height Calculator
 * - Distance Calculator
 * - Slope & Level Clinometer
 * - Width Sweep Estimator (reuses MainViewModel.compassState)
 *
 * Uses live device tilt sensors and optional read-only aiming viewfinder without duplicating
 * CameraScreen capture, video recording, timestamp, metadata, GPS, or chainage features.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CameraToolsHubScreen(
    viewModel: MainViewModel,
    context: Context
) {
    val c = CtecsTheme.colors
    var selectedUtility by remember { mutableStateOf(CameraMeasurementUtility.HEIGHT) }
    var useLiveCameraAim by remember { mutableStateOf(false) }

    val compassState by viewModel.compassState.collectAsStateWithLifecycle()
    DisposableEffect(viewModel, selectedUtility) {
        val needsCompass = selectedUtility == CameraMeasurementUtility.WIDTH_SPAN
        viewModel.setCompassToolActive(needsCompass)
        onDispose {
            viewModel.setCompassToolActive(false)
        }
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        useLiveCameraAim = granted
    }

    // Live device tilt pitch (elevation angle above/below horizon when aiming camera forward)
    var liveElevationDeg by remember { mutableFloatStateOf(15.0f) }
    var liveRollDeg by remember { mutableFloatStateOf(0.0f) }
    DisposableEffect(context) {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val vals = event?.values ?: return
                if (vals.size < 3) return
                val x = vals[0].toDouble()
                val y = vals[1].toDouble()
                val z = vals[2].toDouble()
                val mag = hypot(hypot(x, y), z)
                if (mag < 1.5) return
                // When holding phone upright to sight target: z < 0 tilts upward (+elevation), z > 0 tilts downward (-elevation)
                val pitchFromHorizontal = Math.toDegrees(atan2(-z, hypot(x, y))).toFloat()
                val roll = Math.toDegrees(atan2(x, y)).toFloat()
                liveElevationDeg = pitchFromHorizontal.coerceIn(-85f, 85f)
                liveRollDeg = roll.coerceIn(-45f, 45f)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensorManager != null && sensor != null) {
            try {
                sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
            } catch (_: Throwable) {}
        }
        onDispose {
            try {
                sensorManager?.unregisterListener(listener)
            } catch (_: Throwable) {}
        }
    }

    val deviceVerticalFovDeg = remember(context) {
        CameraMeasurementEngine.resolveRearCameraVerticalFovDeg(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("camera_tools_hub_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Dedicated Camera Measurement Utility Selector
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Camera Measurement Utilities",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (useLiveCameraAim && hasCameraPermission) {
                            c.accent.copy(alpha = 0.18f)
                        } else {
                            c.secondarySurface
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                if (useLiveCameraAim) {
                                    useLiveCameraAim = false
                                } else if (hasCameraPermission) {
                                    useLiveCameraAim = true
                                } else {
                                    cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                            .testTag("camera_tools_live_aim_toggle")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (useLiveCameraAim && hasCameraPermission) Icons.Default.VideocamOff else Icons.Default.CameraAlt,
                                contentDescription = "Toggle Camera Aim",
                                tint = if (useLiveCameraAim && hasCameraPermission) c.accent else c.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = if (useLiveCameraAim && hasCameraPermission) "Aim On" else "Camera Aim",
                                color = if (useLiveCameraAim && hasCameraPermission) c.accent else c.textPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CameraMeasurementUtility.entries.forEach { util ->
                        ToolChoiceChip(
                            selected = selectedUtility == util,
                            label = util.title,
                            onClick = { selectedUtility = util },
                            modifier = Modifier.testTag("camera_util_tab_${util.name.lowercase(Locale.US)}")
                        )
                    }
                }

                // Read-only lightweight Camera Aiming Reticle (no capture/video/recording/timestamp)
                if (useLiveCameraAim && hasCameraPermission) {
                    CameraAimReticlePreview(
                        liveElevationDeg = liveElevationDeg,
                        liveRollDeg = liveRollDeg
                    )
                }
            }
        }

        // Utility Panel Content
        when (selectedUtility) {
            CameraMeasurementUtility.HEIGHT -> CameraHeightCalculatorPanel(
                liveElevationDeg = liveElevationDeg,
                context = context
            )
            CameraMeasurementUtility.DISTANCE -> CameraDistanceCalculatorPanel(
                liveElevationDeg = liveElevationDeg,
                verticalFovDeg = deviceVerticalFovDeg,
                context = context
            )
            CameraMeasurementUtility.CLINOMETER -> CameraClinometerPanel(
                liveElevationDeg = liveElevationDeg,
                liveRollDeg = liveRollDeg,
                context = context
            )
            CameraMeasurementUtility.WIDTH_SPAN -> CameraWidthSweepPanel(
                currentAzimuthDeg = compassState.azimuthDegrees,
                isCompassAvailable = compassState.isAvailable,
                context = context
            )
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

@Composable
private fun CameraAimReticlePreview(
    liveElevationDeg: Float,
    liveRollDeg: Float
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val c = CtecsTheme.colors

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black)
            .testTag("camera_tools_aim_preview"),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            factory = { ctx ->
                PreviewView(ctx).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    val controller = LifecycleCameraController(ctx).apply {
                        setEnabledUseCases(0)
                    }
                    try {
                        controller.bindToLifecycle(lifecycleOwner)
                    } catch (_: Throwable) {}
                    this.controller = controller
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Aiming Crosshair
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.25f)),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(22.dp)
                    .height(2.dp)
                    .background(c.accent)
            )
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(22.dp)
                    .background(c.accent)
            )
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = Color(0xB3000000),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(8.dp)
        ) {
            Text(
                text = String.format(
                    Locale.US,
                    "Live Tilt: %+.1f°  •  Roll: %.1f°",
                    liveElevationDeg,
                    liveRollDeg
                ),
                color = Color.White,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun CameraHeightCalculatorPanel(
    liveElevationDeg: Float,
    context: Context
) {
    var useTwoAngleMethod by remember { mutableStateOf(false) }
    var distanceM by remember { mutableStateOf("25.0") }
    var cameraHeightM by remember { mutableStateOf("1.60") }
    var baseAngleDeg by remember { mutableStateOf("-3.5") }
    var topAngleDeg by remember { mutableStateOf("26.0") }

    val d = distanceM.toDoubleOrNull() ?: 0.0
    val h0 = cameraHeightM.toDoubleOrNull() ?: 1.6
    val baseA = baseAngleDeg.toDoubleOrNull() ?: 0.0
    val topA = topAngleDeg.toDoubleOrNull() ?: 0.0

    val result = remember(useTwoAngleMethod, d, h0, baseA, topA) {
        if (useTwoAngleMethod) {
            CameraMeasurementEngine.calculateHeightTwoAngles(d, baseA, topA)
        } else {
            CameraMeasurementEngine.calculateHeightSingleAngle(d, h0, topA)
        }
    }

    ToolSectionCard(
        title = "Height Calculator",
        subtitle = "Measure pole, bridge pier, signboard or building height via camera tilt angle",
        icon = Icons.Default.Height
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChoiceChip(
                selected = !useTwoAngleMethod,
                label = "Eye Height + Top",
                onClick = { useTwoAngleMethod = false },
                modifier = Modifier.weight(1f)
            )
            ToolChoiceChip(
                selected = useTwoAngleMethod,
                label = "Base + Top Angles",
                onClick = { useTwoAngleMethod = true },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ToolTextField(
                value = distanceM,
                onValueChange = { distanceM = it },
                label = "Horizontal Distance (m)",
                modifier = Modifier.weight(1f)
            )
            if (!useTwoAngleMethod) {
                ToolTextField(
                    value = cameraHeightM,
                    onValueChange = { cameraHeightM = it },
                    label = "Camera Height (m)",
                    modifier = Modifier.weight(1f)
                )
            } else {
                ToolTextField(
                    value = baseAngleDeg,
                    onValueChange = { baseAngleDeg = it },
                    label = "Base Angle (°)",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolTextField(
                value = topAngleDeg,
                onValueChange = { topAngleDeg = it },
                label = "Top Elevation Angle (°)",
                modifier = Modifier.weight(1f)
            )
            if (useTwoAngleMethod) {
                Button(
                    onClick = {
                        baseAngleDeg = String.format(Locale.US, "%.1f", liveElevationDeg)
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ToolColors.cardBgElevated)
                ) {
                    Text("Set Base", color = ToolColors.textPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            Button(
                onClick = {
                    topAngleDeg = String.format(Locale.US, "%.1f", liveElevationDeg)
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ToolColors.accentBlue)
            ) {
                Text("Aim Top", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        ResultBox(
            onCopy = {
                copyToolResult(
                    context,
                    String.format(
                        Locale.US,
                        "Measured Height: %.2f m | Slant Range: %.2f m (D=%.1fm, Top=%.1f°)",
                        result.heightMeters,
                        result.slantRangeMeters,
                        d,
                        topA
                    )
                )
            }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("camera_height_result_box"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Estimated Object Height", color = ToolColors.textSecondary, fontSize = 11.sp)
                    Text(
                        text = String.format(Locale.US, "%.2f m", result.heightMeters),
                        color = ToolColors.accentGreen,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Slant Line of Sight", color = ToolColors.textSecondary, fontSize = 11.sp)
                    Text(
                        text = String.format(Locale.US, "%.2f m", result.slantRangeMeters),
                        color = ToolColors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraDistanceCalculatorPanel(
    liveElevationDeg: Float,
    verticalFovDeg: Double,
    context: Context
) {
    var useOpticalScaleMethod by remember { mutableStateOf(false) }
    var cameraHeightM by remember { mutableStateOf("1.60") }
    var depressionAngleDeg by remember { mutableStateOf("12.0") }
    var targetHeightM by remember { mutableStateOf("2.0") }
    var frameCoveragePct by remember { mutableFloatStateOf(30f) }

    val camH = cameraHeightM.toDoubleOrNull() ?: 1.6
    val depDeg = depressionAngleDeg.toDoubleOrNull() ?: 12.0
    val refH = targetHeightM.toDoubleOrNull() ?: 2.0

    val depResult = remember(camH, depDeg) {
        CameraMeasurementEngine.calculateDistanceFromDepressionAngle(camH, depDeg)
    }
    val opticalDistanceM = remember(refH, frameCoveragePct, verticalFovDeg) {
        CameraMeasurementEngine.calculateDistanceFromOpticalScale(refH, frameCoveragePct.toDouble(), verticalFovDeg)
    }

    ToolSectionCard(
        title = "Distance Calculator",
        subtitle = "Calculate ground distance by depression angle or optical FOV reference scale",
        icon = Icons.Default.Straighten
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ToolChoiceChip(
                selected = !useOpticalScaleMethod,
                label = "Ground Tilt Angle",
                onClick = { useOpticalScaleMethod = false },
                modifier = Modifier.weight(1f)
            )
            ToolChoiceChip(
                selected = useOpticalScaleMethod,
                label = "Optical Object Scale",
                onClick = { useOpticalScaleMethod = true },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (!useOpticalScaleMethod) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolTextField(
                    value = cameraHeightM,
                    onValueChange = { cameraHeightM = it },
                    label = "Camera Height (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = depressionAngleDeg,
                    onValueChange = { depressionAngleDeg = it },
                    label = "Downward Tilt (°)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    val downAngle = abs(liveElevationDeg).coerceIn(1f, 85f)
                    depressionAngleDeg = String.format(Locale.US, "%.1f", downAngle)
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ToolColors.accentBlue)
            ) {
                Text(
                    text = String.format(Locale.US, "Capture Live Downward Tilt (%.1f°)", abs(liveElevationDeg)),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Horizontal Distance: %.2f m | Slant Distance: %.2f m (Camera H=%.2fm, Tilt=%.1f°)",
                            depResult.horizontalDistanceMeters,
                            depResult.slantDistanceMeters,
                            camH,
                            depDeg
                        )
                    )
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("camera_distance_result_box"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Ground Distance", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%.2f m", depResult.horizontalDistanceMeters),
                            color = ToolColors.accentBlue,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Slant Distance", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%.2f m", depResult.slantDistanceMeters),
                            color = ToolColors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            ToolTextField(
                value = targetHeightM,
                onValueChange = { targetHeightM = it },
                label = "Known Target Height (m) e.g. Pole/Staff",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Frame Height Coverage", color = ToolColors.textSecondary, fontSize = 12.sp)
                Text(
                    text = "${frameCoveragePct.toInt()}% (VFOV ${String.format(Locale.US, "%.0f°", verticalFovDeg)})",
                    color = ToolColors.accentBlue,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Slider(
                value = frameCoveragePct,
                onValueChange = { frameCoveragePct = it },
                valueRange = 5f..95f,
                colors = SliderDefaults.colors(
                    thumbColor = ToolColors.accentBlue,
                    activeTrackColor = ToolColors.accentBlue
                )
            )
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(Locale.US, "Optical Distance: %.2f m (Target %.2fm at %d%% frame)", opticalDistanceM, refH, frameCoveragePct.toInt())
                    )
                }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("camera_distance_result_box"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Optical Target Distance", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%.2f m", opticalDistanceM),
                            color = ToolColors.accentGreen,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraClinometerPanel(
    liveElevationDeg: Float,
    liveRollDeg: Float,
    context: Context
) {
    var frozenPitchDeg by remember { mutableStateOf<Float?>(null) }
    val activePitch = (frozenPitchDeg ?: liveElevationDeg).toDouble()
    val metrics = remember(activePitch) {
        CameraMeasurementEngine.calculateClinometer(activePitch)
    }

    ToolSectionCard(
        title = "Slope, Grade & Horizon Clinometer",
        subtitle = "Live sensor tilt angle, grade %, 1:N slope ratio & cross-fall level check",
        icon = Icons.Default.Terrain
    ) {
        ResultBox(
            onCopy = {
                copyToolResult(
                    context,
                    String.format(
                        Locale.US,
                        "Slope Angle: %+.1f° | Grade: %.2f%% | Ratio: %s",
                        metrics.angleDegrees,
                        metrics.gradePercent,
                        metrics.ratioN?.let { String.format(Locale.US, "1:%.1f", it) } ?: "Flat"
                    )
                )
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Inclination Angle", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%+.1f°", metrics.angleDegrees),
                            color = if (metrics.isLevel) ToolColors.accentGreen else ToolColors.accentBlue,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Grade (%)", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = String.format(Locale.US, "%.2f%%", metrics.gradePercent),
                            color = ToolColors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Slope Ratio", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            text = metrics.ratioN?.let { String.format(Locale.US, "1 : %.1f", it) } ?: "Level",
                            color = ToolColors.accentOrange,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                SmartFadeDivider()
                Text(
                    text = String.format(
                        Locale.US,
                        "Horizon Roll: %.1f° • %s",
                        liveRollDeg,
                        if (metrics.isLevel) "Level within ±1.5°" else "Tilted"
                    ),
                    color = ToolColors.textSecondary,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Button(
            onClick = {
                frozenPitchDeg = if (frozenPitchDeg == null) liveElevationDeg else null
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (frozenPitchDeg != null) ToolColors.accentOrange else ToolColors.accentBlue
            )
        ) {
            Text(
                text = if (frozenPitchDeg != null) "Resume Live Clinometer" else "Hold Current Reading",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun CameraWidthSweepPanel(
    currentAzimuthDeg: Float,
    isCompassAvailable: Boolean,
    context: Context
) {
    var distanceM by remember { mutableStateOf("20.0") }
    var leftAzimuth by remember { mutableStateOf(0f) }
    var rightAzimuth by remember { mutableStateOf(30f) }

    val d = distanceM.toDoubleOrNull() ?: 0.0
    val (widthM, sweepDeg) = remember(d, leftAzimuth, rightAzimuth) {
        CameraMeasurementEngine.calculateWidthFromAzimuthSweep(d, leftAzimuth, rightAzimuth)
    }

    ToolSectionCard(
        title = "Horizontal Width & Span Sweep",
        subtitle = "Aim Left & Right edges using existing compass bearing to estimate width",
        icon = Icons.Default.Explore
    ) {
        ToolTextField(
            value = distanceM,
            onValueChange = { distanceM = it },
            label = "Distance to Target Plane (m)",
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { leftAzimuth = currentAzimuthDeg },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ToolColors.cardBgElevated)
            ) {
                Text(
                    text = String.format(Locale.US, "Lock Left (%.0f°)", leftAzimuth),
                    color = ToolColors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = { rightAzimuth = currentAzimuthDeg },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ToolColors.accentBlue)
            ) {
                Text(
                    text = String.format(Locale.US, "Lock Right (%.0f°)", rightAzimuth),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = if (isCompassAvailable) {
                String.format(Locale.US, "Live Bearing: %.1f° • Sweep Angle: %.1f°", currentAzimuthDeg, sweepDeg)
            } else {
                String.format(Locale.US, "Sweep Angle: %.1f° (Waiting for compass sensor)", sweepDeg)
            },
            color = ToolColors.textSecondary,
            fontSize = 11.5.sp
        )
        Spacer(modifier = Modifier.height(10.dp))
        ResultBox(
            onCopy = {
                copyToolResult(
                    context,
                    String.format(Locale.US, "Estimated Width: %.2f m (Distance: %.1fm, Sweep: %.1f°)", widthM, d, sweepDeg)
                )
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Estimated Horizontal Span", color = ToolColors.textSecondary, fontSize = 11.sp)
                    Text(
                        text = String.format(Locale.US, "%.2f m", widthM),
                        color = ToolColors.accentGreen,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Text(
                    text = String.format(Locale.US, "Δ %.1f°", sweepDeg),
                    color = ToolColors.accentBlue,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
