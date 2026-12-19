package com.example.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.GeoPoint
import com.example.model.KmzManualCalibration
import com.example.model.RoadSide
import com.example.model.RouteData
import com.example.navigation.ActiveChainageNavigationTarget
import com.example.navigation.ChainageDestinationCalculation
import com.example.navigation.ChainageLiveNavigationState
import com.example.navigation.ChainageNavigationResolver
import com.example.navigation.ExternalNavApp
import com.example.navigation.ExternalNavigationLauncher
import com.example.navigation.LiveNavStatus
import com.example.ui.theme.CtecsTheme
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sanitizes live typing while supporting KM+MMM, decimal km (`196.494`), slash (`196/400`),
 * and raw numeric entries up to 5 km digits.
 */
private fun sanitizeChainageTypingInput(raw: String): String {
    val cleaned = raw.filter { it.isDigit() || it == '+' || it == '.' || it == '/' }
    return when {
        cleaned.contains('+') -> {
            val plusIdx = cleaned.indexOf('+')
            val kmPart = cleaned.substring(0, plusIdx).filter { it.isDigit() }.take(5)
            val mPart = cleaned.substring(plusIdx + 1).filter { it.isDigit() || it == '.' }.take(6)
            "$kmPart+$mPart"
        }
        cleaned.contains('/') -> {
            val slashIdx = cleaned.indexOf('/')
            val kmPart = cleaned.substring(0, slashIdx).filter { it.isDigit() }.take(5)
            val mPart = cleaned.substring(slashIdx + 1).filter { it.isDigit() }.take(3)
            "$kmPart/$mPart"
        }
        cleaned.contains('.') -> {
            val dotIdx = cleaned.indexOf('.')
            val kmPart = cleaned.substring(0, dotIdx).filter { it.isDigit() }.take(5)
            val mPart = cleaned.substring(dotIdx + 1).filter { it.isDigit() }.take(3)
            "$kmPart.$mPart"
        }
        else -> cleaned.take(7)
    }
}

/**
 * Compact, minimalist Home Page shortcut button placed immediately to the right of the Next KM Stone card.
 */
@Composable
fun NavigateToChainageQuickButton(
    onClick: () -> Unit,
    hasActiveTarget: Boolean = false,
    activeTargetChainageText: String? = null,
    cardBgColor: Color,
    cardBorderColor: Color,
    mainTextColor: Color,
    isDark: Boolean = false,
    isCompact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "nav_quick_btn_scale"
    )

    val c = CtecsTheme.colors
    val effectiveAccent = if (hasActiveTarget) c.success else c.accent
    val buttonSize = if (isCompact) 54.dp else 58.dp

    Box(
        modifier = modifier
            .size(buttonSize)
            .graphicsLayer {
                val s = scaleState.value
                scaleX = s
                scaleY = s
            }
            .clip(RoundedCornerShape(14.dp))
            .background(effectiveAccent)
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(),
                onClick = onClick
            )
            .semantics {
                contentDescription = "Navigate to Chainage"
            }
            .testTag("home_navigate_to_chainage_button"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp)
        ) {
            Icon(
                imageVector = Icons.Default.AltRoute,
                contentDescription = null,
                tint = c.onAccent,
                modifier = Modifier.size(if (isCompact) 18.dp else 20.dp)
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (hasActiveTarget && !activeTargetChainageText.isNullOrBlank()) {
                    activeTargetChainageText
                } else {
                    "GO KM"
                },
                color = c.onAccent,
                fontSize = 8.5.sp,
                lineHeight = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (hasActiveTarget) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}

/**
 * Clean, ultra-minimalist Navigate to Chainage popup.
 * Uses flat surfaces, subtle hairlines, crisp blue accents, compact two-column telemetry,
 * real curved alignment route preview, and a single bottom action bar with integrated provider choice.
 */
@Composable
fun NavigateToChainageDialog(
    matchResult: ChainageMatchResult,
    activeRoute: RouteData?,
    currentGpsPoint: GeoPoint?,
    activeCalibration: KmzManualCalibration?,
    projectRoadSide: RoadSide,
    detectedSideLabel: String,
    nextKmStoneSuggestion: String?,
    activeTarget: ActiveChainageNavigationTarget?,
    preferredExternalAppId: String?,
    onSavePreferredExternalAppId: (String?) -> Unit,
    onStartInAppTarget: (ActiveChainageNavigationTarget) -> Unit,
    onClearActiveTarget: () -> Unit,
    onFeedbackMessage: (String) -> Unit,
    isDark: Boolean,
    onDismiss: () -> Unit,
    liveNavState: ChainageLiveNavigationState? = null
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // Minimalist flat palette (dark-first with clean light-mode support)
    val surfaceBg = if (isDark) Color(0xFF0E131B) else Color(0xFFFFFFFF)
    val fieldBg = if (isDark) Color(0xFF161C26) else Color(0xFFF3F6FA)
    val dividerColor = if (isDark) Color(0x1EFFFFFF) else Color(0x16000000)
    val textPrimary = if (isDark) Color(0xFFF1F5F9) else Color(0xFF0F172A)
    val textSecondary = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val accentBlue = Color(0xFF3B82F6)
    val successGreen = if (isDark) Color(0xFF22C55E) else Color(0xFF15803D)
    val warningAmber = if (isDark) Color(0xFFF59E0B) else Color(0xFFB45309)
    val errorRed = if (isDark) Color(0xFFEF4444) else Color(0xFFDC2626)

    var chainageInput by remember(activeTarget?.destinationChainage?.metres) {
        mutableStateOf(activeTarget?.destinationChainage?.format().orEmpty())
    }
    var selectedProvider by remember(preferredExternalAppId) {
        mutableStateOf(ExternalNavApp.fromId(preferredExternalAppId) ?: ExternalNavApp.GOOGLE_MAPS)
    }
    var showEquationDetails by remember { mutableStateOf(false) }
    var showRoutePreview by remember { mutableStateOf(true) }
    var inlineFeedback by remember { mutableStateOf<String?>(null) }

    val calculation: ChainageDestinationCalculation? = remember(
        chainageInput,
        matchResult.chainage?.metres,
        matchResult.matchedAlignmentId,
        matchResult.matchedAlignmentName,
        matchResult.distanceAlongAlignmentMetres,
        matchResult.detectedSide,
        matchResult.confidence,
        matchResult.isUncertain,
        matchResult.smartDirectionState?.detectionState,
        matchResult.smartDirectionState?.isIncreasingChainage,
        activeRoute?.id,
        activeRoute?.selectedAlignmentId,
        activeCalibration?.id,
        activeCalibration?.offsetMetres,
        projectRoadSide,
        detectedSideLabel
    ) {
        if (chainageInput.isBlank()) null
        else ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = chainageInput,
            matchResult = matchResult,
            activeRoute = activeRoute,
            activeCalibration = activeCalibration,
            projectRoadSide = projectRoadSide,
            detectedSideOverride = detectedSideLabel
        )
    }

    fun evaluateForInput(raw: String): ChainageDestinationCalculation {
        return ChainageNavigationResolver.calculateAndResolveDestination(
            rawDestinationInput = raw,
            matchResult = matchResult,
            activeRoute = activeRoute,
            activeCalibration = activeCalibration,
            projectRoadSide = projectRoadSide,
            detectedSideOverride = detectedSideLabel
        )
    }

    fun triggerValidate(rawToValidate: String = chainageInput): ChainageDestinationCalculation {
        val formatted = ChainageNavigationResolver.autoFormatChainageInput(rawToValidate)
        if (formatted != rawToValidate && ChainageNavigationResolver.parseAndValidateDestinationChainage(rawToValidate).first != null) {
            chainageInput = formatted
        }
        focusManager.clearFocus()
        keyboardController?.hide()
        inlineFeedback = null
        return evaluateForInput(formatted)
    }

    fun shiftByMetres(deltaMetres: Long) {
        val base = ChainageNavigationResolver.parseAndValidateDestinationChainage(chainageInput).first?.metres
            ?: matchResult.chainage?.metres
            ?: activeRoute?.startChainage?.metres
            ?: 0L
        val next = (base + deltaMetres).coerceAtLeast(0L)
        chainageInput = Chainage.fromMetres(next).format()
        inlineFeedback = null
    }

    fun launchWithProvider(calc: ChainageDestinationCalculation, isStartMode: Boolean) {
        val destPt = calc.destinationPoint ?: return
        val destCh = calc.destinationChainage ?: return

        if (isStartMode && activeRoute != null && calc.travelDirection != null) {
            onStartInAppTarget(
                ActiveChainageNavigationTarget(
                    destinationChainage = destCh,
                    destinationPoint = destPt,
                    alignmentName = calc.alignmentName.ifBlank { activeRoute.name },
                    routeId = activeRoute.id,
                    travelDirection = calc.travelDirection,
                    initialDistanceMetres = calc.alignmentTravelDistanceMetres ?: calc.chainageDifferenceMetres,
                    alignmentId = calc.alignmentId,
                    destinationAlignmentDistanceMetres = calc.destinationAlignmentDistanceMetres,
                    routeSlicePoints = calc.routeSlice?.points.orEmpty(),
                    hasChainageEquationOnSpan = calc.hasChainageEquationOnSpan,
                    equationNote = calc.chainageEquationNote
                )
            )
        }

        val launchResult = ExternalNavigationLauncher.launchExternalNavigation(
            context = context,
            preferredApp = selectedProvider,
            isStartMode = isStartMode,
            originPoint = currentGpsPoint ?: matchResult.projectedPoint,
            destinationPoint = destPt,
            destinationChainageLabel = destCh.format()
        )
        inlineFeedback = launchResult.message
        onFeedbackMessage(launchResult.message)
    }

    val headerAlignmentName = calculation?.alignmentName?.takeIf { it.isNotBlank() }
        ?: activeRoute?.activeAlignment?.name
        ?: activeRoute?.name
        ?: "No KMZ Alignment"

    val isInputValid = calculation?.isValidChainageInput == true
    val canNavigate = calculation?.canStartNavigation == true
    val statusBadgeColor = when {
        calculation == null -> textSecondary
        !calculation.isValidChainageInput || !calculation.isRouteContinuous -> errorRed
        !calculation.isLocationResolved -> errorRed
        calculation.isAlignmentVerified -> successGreen
        else -> warningAmber
    }
    val statusBadgeLabel = when {
        calculation == null -> ""
        !calculation.isRouteContinuous -> "Gap Warning"
        !calculation.isLocationResolved -> "Unavailable"
        calculation.isAlignmentVerified -> "Verified"
        else -> "Uncertain"
    }

    val currentFormatted = matchResult.chainage?.format()?.takeIf {
        matchResult.confidence != com.example.model.MatchConfidence.NO_MATCH
    } ?: "--+---"
    val destinationFormatted = calculation?.formattedDestinationChainage ?: "--+---"
    val primaryRemainingText = when {
        calculation == null -> "--"
        calculation.hasChainageEquationOnSpan && calculation.alignmentTravelDistanceMetres != null ->
            ChainageNavigationResolver.formatChainageDifference(calculation.alignmentTravelDistanceMetres)
        else -> calculation.formattedChainageDifference
    }
    val directionDisplayText = when {
        calculation == null -> "--"
        calculation.directionStatusLabel.isNotBlank() -> calculation.directionStatusLabel
        calculation.travelDirection != null -> calculation.travelDirection.label
        else -> "Direction Uncertain"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            val isLandscape = maxWidth > maxHeight && maxWidth >= 560.dp
            val dialogMaxWidth = if (isLandscape) 720.dp else 440.dp

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = dialogMaxWidth)
                    .testTag("navigate_to_chainage_dialog"),
                shape = RoundedCornerShape(18.dp),
                color = surfaceBg,
                border = BorderStroke(1.dp, dividerColor),
                shadowElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag(
                            if (isLandscape) "navigate_chainage_landscape_layout"
                            else "navigate_chainage_portrait_layout"
                        )
                ) {
                    // 1. Minimalist Header: small nav icon, title, single-line alignment, 48dp close button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(accentBlue.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Navigation,
                                contentDescription = null,
                                tint = accentBlue,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Navigate to Chainage",
                                color = textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = headerAlignmentName,
                                color = textSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("navigate_chainage_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Active live navigation status strip (when target exists)
                    if (activeTarget != null || liveNavState != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val status = liveNavState?.status ?: LiveNavStatus.READY
                        val bannerColor = when (status) {
                            LiveNavStatus.DESTINATION_REACHED -> successGreen
                            LiveNavStatus.OFF_ROUTE -> errorRed
                            LiveNavStatus.GPS_UNCERTAIN -> warningAmber
                            LiveNavStatus.NAVIGATING, LiveNavStatus.READY -> accentBlue
                        }
                        val statusHeadline = when (status) {
                            LiveNavStatus.DESTINATION_REACHED ->
                                "Destination Reached • ${activeTarget?.destinationChainage?.format() ?: liveNavState?.target?.destinationChainage?.format()}"
                            LiveNavStatus.OFF_ROUTE ->
                                liveNavState?.statusMessage ?: "Off Route"
                            LiveNavStatus.GPS_UNCERTAIN ->
                                liveNavState?.statusMessage ?: "GPS Uncertain"
                            LiveNavStatus.NAVIGATING ->
                                "Navigating • ${liveNavState?.remainingAlignmentDistanceMetres?.let { ChainageNavigationResolver.formatChainageDifference(it) } ?: "--"} left"
                            LiveNavStatus.READY ->
                                "Ready • Target ${activeTarget?.destinationChainage?.format().orEmpty()}"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bannerColor.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("navigate_chainage_status_banner")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = statusHeadline,
                                    color = bannerColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        onClearActiveTarget()
                                        inlineFeedback = null
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.testTag("navigate_chainage_reset_target_btn")
                                ) {
                                    Text(
                                        text = "Clear",
                                        color = bannerColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (liveNavState != null && liveNavState.status == LiveNavStatus.NAVIGATING) {
                                LinearProgressIndicator(
                                    progress = { liveNavState.progressFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(CircleShape),
                                    color = bannerColor,
                                    trackColor = bannerColor.copy(alpha = 0.2f)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val inputSection: @Composable () -> Unit = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // 2. Prominent Destination Chainage Input
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(fieldBg)
                                    .padding(start = 14.dp, end = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    if (chainageInput.isEmpty()) {
                                        Text(
                                            text = nextKmStoneSuggestion?.let { "Destination (e.g. $it)" }
                                                ?: "Destination (e.g. 201+500)",
                                            color = textSecondary.copy(alpha = 0.72f),
                                            fontSize = 16.sp,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = chainageInput,
                                        onValueChange = { raw ->
                                            chainageInput = sanitizeChainageTypingInput(raw)
                                            inlineFeedback = null
                                        },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            color = textPrimary,
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        cursorBrush = SolidColor(accentBlue),
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType = KeyboardType.Ascii,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { triggerValidate() }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 10.dp)
                                            .testTag("navigate_chainage_input")
                                    )
                                }
                                if (chainageInput.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            chainageInput = ""
                                            inlineFeedback = null
                                        },
                                        modifier = Modifier.testTag("navigate_chainage_clear_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = "Clear destination",
                                            tint = textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }

                            // 3. Compact inline actions: Validate, +1 km, -1 km
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    onClick = { triggerValidate() },
                                    shape = RoundedCornerShape(9.dp),
                                    color = accentBlue.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("navigate_chainage_calculate_btn")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "Validate",
                                            color = accentBlue,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Surface(
                                    onClick = { shiftByMetres(-1000L) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = fieldBg,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .widthIn(min = 66.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = "-1 km",
                                            color = textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Surface(
                                    onClick = { shiftByMetres(1000L) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = fieldBg,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .widthIn(min = 66.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 10.dp)
                                    ) {
                                        Text(
                                            text = "+1 km",
                                            color = textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            // Inline validation error (if any)
                            if (calculation != null && !calculation.isValidChainageInput && !calculation.inputValidationError.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = calculation.inputValidationError,
                                    color = errorRed,
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.testTag("navigate_chainage_unavailable_banner")
                                )
                            }
                        }
                    }

                    val infoSection: @Composable () -> Unit = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(color = dividerColor, thickness = 0.8.dp)
                            Spacer(modifier = Modifier.height(10.dp))

                            // 4. Compact two-column telemetry layout
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CompactTelemetryItem(
                                    label = "CURRENT",
                                    value = currentFormatted,
                                    valueColor = textPrimary,
                                    labelColor = textSecondary,
                                    isMono = true,
                                    modifier = Modifier.weight(1f),
                                    valueModifier = Modifier.testTag("navigate_chainage_current_value")
                                )
                                CompactTelemetryItem(
                                    label = "DESTINATION",
                                    value = destinationFormatted,
                                    valueColor = if (isInputValid) accentBlue else textSecondary,
                                    labelColor = textSecondary,
                                    isMono = true,
                                    modifier = Modifier.weight(1f),
                                    valueModifier = Modifier.testTag("navigate_chainage_destination_value")
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CompactTelemetryItem(
                                    label = "REMAINING",
                                    value = primaryRemainingText,
                                    valueColor = textPrimary,
                                    labelColor = textSecondary,
                                    isMono = true,
                                    modifier = Modifier.weight(1f),
                                    valueModifier = Modifier.testTag("navigate_chainage_distance_value")
                                )
                                CompactTelemetryItem(
                                    label = "DIRECTION",
                                    value = directionDisplayText,
                                    valueColor = if (directionDisplayText == "Direction Uncertain") warningAmber else textPrimary,
                                    labelColor = textSecondary,
                                    isMono = false,
                                    modifier = Modifier.weight(1f),
                                    valueModifier = Modifier.testTag("navigate_chainage_direction_value")
                                )
                            }

                            // Alignment row + Verified / Uncertain badge
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "ALIGNMENT",
                                    color = textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.6.sp
                                )
                                Text(
                                    text = calculation?.locationDetailsText?.takeIf { it.isNotBlank() }
                                        ?: headerAlignmentName,
                                    color = textPrimary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("navigate_chainage_location_value")
                                )
                                if (statusBadgeLabel.isNotEmpty()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(statusBadgeColor.copy(alpha = 0.14f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (calculation?.isAlignmentVerified == true) {
                                                Icons.Default.CheckCircle
                                            } else {
                                                Icons.Default.WarningAmber
                                            },
                                            contentDescription = null,
                                            tint = statusBadgeColor,
                                            modifier = Modifier.size(11.dp)
                                        )
                                        Text(
                                            text = statusBadgeLabel,
                                            color = statusBadgeColor,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }

                            // Distinct nominal Δ vs physical alignment distance + expandable equation note ONLY when they differ
                            if (calculation != null && calculation.hasChainageEquationOnSpan && calculation.chainageDifferenceMetres != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(warningAmber.copy(alpha = 0.10f))
                                        .clickable { showEquationDetails = !showEquationDetails }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = warningAmber,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Nominal Δ ${calculation.formattedChainageDifference} • Align ${calculation.alignmentTravelDistanceMetres?.let { ChainageNavigationResolver.formatChainageDifference(it) } ?: "--"}",
                                        color = warningAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Icon(
                                        imageVector = if (showEquationDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = "Toggle equation note",
                                        tint = warningAmber,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                AnimatedVisibility(visible = showEquationDetails, enter = fadeIn(), exit = fadeOut()) {
                                    Text(
                                        text = calculation.chainageEquationNote.orEmpty(),
                                        color = textSecondary,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            // Unavailable / out-of-range / discontinuity banner
                            if (calculation != null && calculation.isValidChainageInput && !calculation.unavailableReason.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(errorRed.copy(alpha = 0.10f))
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("navigate_chainage_unavailable_banner"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = errorRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = calculation.unavailableReason,
                                        color = errorRed,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp
                                    )
                                }
                            }

                            // Optional compact real-alignment route preview (curved KMZ slice, NOT straight line)
                            val previewPoints = calculation?.routeSlice?.points.orEmpty()
                            if (previewPoints.size >= 2 && calculation?.isRouteContinuous == true) {
                                Spacer(modifier = Modifier.height(8.dp))
                                AnimatedVisibility(visible = showRoutePreview, enter = fadeIn(), exit = fadeOut()) {
                                    AlignmentSliceRouteMiniPreview(
                                        routePoints = previewPoints,
                                        alignmentName = calculation.alignmentName,
                                        currentLabel = currentFormatted,
                                        destinationLabel = destinationFormatted,
                                        accentColor = accentBlue,
                                        textSecondary = textSecondary,
                                        trackBg = fieldBg,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showRoutePreview = !showRoutePreview }
                                            .testTag("navigate_chainage_route_mini_preview")
                                    )
                                }
                            }
                        }
                    }

                    if (isLandscape) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(modifier = Modifier.weight(0.95f)) { inputSection() }
                            Box(modifier = Modifier.weight(1.15f)) { infoSection() }
                        }
                    } else {
                        inputSection()
                        Spacer(modifier = Modifier.height(10.dp))
                        infoSection()
                    }

                    if (!inlineFeedback.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = inlineFeedback.orEmpty(),
                            color = textSecondary,
                            fontSize = 10.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    HorizontalDivider(color = dividerColor, thickness = 0.8.dp)
                    Spacer(modifier = Modifier.height(8.dp))

                    // 5. Compact Provider Selector (inside bottom action area — no oversized external buttons)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Provider",
                            color = textSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        ExternalNavApp.entries.forEach { app ->
                            val selected = selectedProvider == app
                            val tag = if (app == ExternalNavApp.GOOGLE_MAPS) {
                                "navigate_app_google_maps"
                            } else {
                                "navigate_app_mappls"
                            }
                            Surface(
                                onClick = {
                                    selectedProvider = app
                                    onSavePreferredExternalAppId(app.id)
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) accentBlue.copy(alpha = 0.16f) else Color.Transparent,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) accentBlue.copy(alpha = 0.55f) else dividerColor
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag(tag)
                            ) {
                                Text(
                                    text = if (app == ExternalNavApp.GOOGLE_MAPS) "Google Maps" else "Mappls",
                                    color = if (selected) accentBlue else textSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // 6. Single Simple Bottom Action Bar: Cancel, Direction, Start Navigation
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("navigate_chainage_cancel_btn")
                        ) {
                            Text(
                                text = "Cancel",
                                color = textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Surface(
                            onClick = {
                                val resolved = triggerValidate()
                                if (resolved.canStartNavigation) {
                                    launchWithProvider(resolved, isStartMode = false)
                                }
                            },
                            enabled = canNavigate,
                            shape = RoundedCornerShape(10.dp),
                            color = if (canNavigate) fieldBg else fieldBg.copy(alpha = 0.45f),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("navigate_chainage_direction_btn")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Directions,
                                    contentDescription = "Direction",
                                    tint = if (canNavigate) textPrimary else textSecondary.copy(alpha = 0.4f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Direction",
                                    color = if (canNavigate) textPrimary else textSecondary.copy(alpha = 0.4f),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val resolved = triggerValidate()
                                if (resolved.canStartNavigation) {
                                    launchWithProvider(resolved, isStartMode = true)
                                }
                            },
                            enabled = canNavigate,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentBlue,
                                contentColor = Color.White,
                                disabledContainerColor = accentBlue.copy(alpha = 0.25f),
                                disabledContentColor = Color.White.copy(alpha = 0.45f)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("navigate_chainage_start_btn")
                        ) {
                            Text(
                                text = "Start Nav",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactTelemetryItem(
    label: String,
    value: String,
    valueColor: Color,
    labelColor: Color,
    isMono: Boolean,
    modifier: Modifier = Modifier,
    valueModifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            color = labelColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = if (isMono) 15.sp else 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (isMono) FontFamily.Monospace else FontFamily.Default,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = valueModifier
        )
    }
}

/**
 * Compact route preview rendering the ACTUAL curved KMZ/KML alignment slice points
 * (never a straight line between endpoints), with start dot, destination dot, and direction arrow.
 */
@Composable
private fun AlignmentSliceRouteMiniPreview(
    routePoints: List<GeoPoint>,
    alignmentName: String,
    currentLabel: String,
    destinationLabel: String,
    accentColor: Color,
    textSecondary: Color,
    trackBg: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(trackBg)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
        ) {
            if (routePoints.size < 2) return@Canvas
            val minLat = routePoints.minOf { it.latitude }
            val maxLat = routePoints.maxOf { it.latitude }
            val minLng = routePoints.minOf { it.longitude }
            val maxLng = routePoints.maxOf { it.longitude }
            val latSpan = (maxLat - minLat).coerceAtLeast(1e-6)
            val lngSpan = (maxLng - minLng).coerceAtLeast(1e-6)
            val padX = 12.dp.toPx()
            val padY = 8.dp.toPx()
            val w = (size.width - 2f * padX).coerceAtLeast(1f)
            val h = (size.height - 2f * padY).coerceAtLeast(1f)

            fun mapPt(pt: GeoPoint): Offset {
                val nx = if (lngSpan > latSpan * 0.2) {
                    ((pt.longitude - minLng) / lngSpan).toFloat()
                } else {
                    0.5f
                }
                val ny = if (latSpan > lngSpan * 0.2) {
                    (1.0 - (pt.latitude - minLat) / latSpan).toFloat()
                } else {
                    0.5f
                }
                return Offset(padX + nx * w, padY + ny * h)
            }

            // If route is nearly perfectly vertical (N-S) or horizontal (E-W), spread nicely along X axis
            val isNearlyStraightVertical = lngSpan < latSpan * 0.05
            val mapped = if (isNearlyStraightVertical) {
                routePoints.mapIndexed { idx, _ ->
                    val frac = idx.toFloat() / (routePoints.size - 1).coerceAtLeast(1)
                    Offset(padX + frac * w, size.height * 0.5f)
                }
            } else {
                routePoints.map(::mapPt)
            }

            val path = Path().apply {
                moveTo(mapped.first().x, mapped.first().y)
                for (i in 1 until mapped.size) {
                    lineTo(mapped[i].x, mapped[i].y)
                }
            }
            drawPath(
                path = path,
                color = accentColor.copy(alpha = 0.85f),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // Direction arrowhead near midpoint
            val midIdx = (mapped.size / 2).coerceIn(1, mapped.lastIndex)
            val a = mapped[midIdx - 1]
            val b = mapped[midIdx]
            val angle = atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
            val arrowLen = 6.dp.toPx()
            val pLeft = Offset(
                (b.x - arrowLen * cos(angle - 0.55)).toFloat(),
                (b.y - arrowLen * sin(angle - 0.55)).toFloat()
            )
            val pRight = Offset(
                (b.x - arrowLen * cos(angle + 0.55)).toFloat(),
                (b.y - arrowLen * sin(angle + 0.55)).toFloat()
            )
            drawLine(accentColor, b, pLeft, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(accentColor, b, pRight, strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)

            // Current position dot (green) & Destination dot (blue ring)
            drawCircle(color = Color(0xFF22C55E), radius = 4.dp.toPx(), center = mapped.first())
            drawCircle(color = accentColor, radius = 4.5.dp.toPx(), center = mapped.last())
            drawCircle(color = Color.White, radius = 2.dp.toPx(), center = mapped.last())
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = currentLabel,
                color = textSecondary,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
            Text(
                text = alignmentName,
                color = textSecondary.copy(alpha = 0.7f),
                fontSize = 9.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Text(
                text = destinationLabel,
                color = accentColor,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
