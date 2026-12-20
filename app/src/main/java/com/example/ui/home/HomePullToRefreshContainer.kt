package com.example.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.HomeGlobalRefreshPhase
import com.example.model.HomeGlobalRefreshState
import com.example.ui.theme.CtecsTheme
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Unified Home Page Swipe-Down-to-Refresh-All container.
 *
 * Design & Performance guarantees:
 * - Tracks vertical downward gestures cleanly without interfering with MiniMap pinch/pan,
 *   horizontal hourly weather scrolling, normal card taps, or bottom swipe-up to Tools.
 * - Uses GPU-accelerated [graphicsLayer] translation on the child content so cards never re-measure.
 * - Isolates infinite orbital ring animations inside dedicated leaf draw blocks so the Home screen
 *   never recomposes at 60 FPS during refresh.
 * - Supports interactive pull threshold feedback, smooth orbital loading, animated emerald checkmark
 *   completion, subtle partial/failure status, and automatic spring collapse.
 */
@Composable
fun HomePullToRefreshContainer(
    refreshState: HomeGlobalRefreshState,
    onRefreshTriggered: () -> Unit,
    isDark: Boolean,
    enabled: Boolean,
    isBlockingGesture: Boolean,
    excludedMiniMapBoundsInRoot: Rect?,
    homeRootTopLeftInRoot: Offset,
    animationsEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(contentShiftPx: Float) -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val triggerThresholdPx = remember(density) { with(density) { 78.dp.toPx() } }
    val maxVisualOffsetPx = remember(density) { with(density) { 96.dp.toPx() } }
    val settledRefreshingOffsetPx = remember(density) { with(density) { 40.dp.toPx() } }

    var isActivelyDragging by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableFloatStateOf(0f) }
    var hasTriggeredThresholdHaptic by remember { mutableStateOf(false) }
    val pullOffsetAnimatable = remember { Animatable(0f) }

    val latestEnabled by rememberUpdatedState(enabled)
    val latestBlocking by rememberUpdatedState(isBlockingGesture)
    val latestPhase by rememberUpdatedState(refreshState.phase)
    val latestInProgress by rememberUpdatedState(refreshState.isInProgress)
    val latestMiniMapBounds by rememberUpdatedState(excludedMiniMapBoundsInRoot)
    val latestRootTopLeft by rememberUpdatedState(homeRootTopLeftInRoot)
    val latestOnRefresh by rememberUpdatedState(onRefreshTriggered)

    // Coordinate resting offset across active refresh, completion dwell, and smooth collapse
    LaunchedEffect(refreshState.phase, isActivelyDragging) {
        if (!isActivelyDragging) {
            when (refreshState.phase) {
                HomeGlobalRefreshPhase.REFRESHING -> {
                    pullOffsetAnimatable.animateTo(
                        targetValue = settledRefreshingOffsetPx,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                HomeGlobalRefreshPhase.COMPLETED,
                HomeGlobalRefreshPhase.PARTIAL_FAILURE,
                HomeGlobalRefreshPhase.FAILED -> {
                    pullOffsetAnimatable.animateTo(
                        targetValue = settledRefreshingOffsetPx * 0.88f,
                        animationSpec = spring(
                            dampingRatio = 0.82f,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                HomeGlobalRefreshPhase.IDLE -> {
                    dragProgress = 0f
                    pullOffsetAnimatable.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            }
        }
    }

    val currentOffsetPx = pullOffsetAnimatable.value
    val contentShiftPx = (currentOffsetPx * 0.25f).coerceAtLeast(0f)
    val showIndicator = currentOffsetPx > 2.5f ||
        isActivelyDragging ||
        refreshState.phase != HomeGlobalRefreshPhase.IDLE

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(triggerThresholdPx, maxVisualOffsetPx, settledRefreshingOffsetPx) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (!latestEnabled || latestBlocking || latestInProgress ||
                        latestPhase == HomeGlobalRefreshPhase.REFRESHING
                    ) {
                        return@awaitEachGesture
                    }

                    val startPos = down.position
                    // Never hijack touches inside the interactive KMZ mini-map (preserves pinch/zoom/pan)
                    if (latestMiniMapBounds?.contains(latestRootTopLeft + startPos) == true) {
                        return@awaitEachGesture
                    }

                    // Keep bottom swipe-up-to-Tools zone safe from unintended capture unless dragging clearly down
                    var trackingPull = false
                    var latestProgress = 0f
                    hasTriggeredThresholdHaptic = false

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val activePointers = event.changes.count { it.pressed }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                        if (change == null) {
                            if (trackingPull) {
                                isActivelyDragging = false
                                dragProgress = 0f
                                scope.launch {
                                    pullOffsetAnimatable.animateTo(
                                        0f,
                                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                                    )
                                }
                            }
                            break
                        }

                        // Multi-touch gesture (e.g. accidental 2nd finger): cancel pull cleanly
                        if (activePointers > 1) {
                            if (trackingPull) {
                                isActivelyDragging = false
                                dragProgress = 0f
                                scope.launch {
                                    pullOffsetAnimatable.animateTo(
                                        0f,
                                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                                    )
                                }
                            }
                            break
                        }

                        if (!change.pressed) {
                            if (trackingPull) {
                                change.consume()
                                isActivelyDragging = false
                                if (latestProgress >= 1.0f && !latestInProgress) {
                                    dragProgress = 1f
                                    latestOnRefresh()
                                    scope.launch {
                                        pullOffsetAnimatable.animateTo(
                                            targetValue = settledRefreshingOffsetPx,
                                            animationSpec = spring(
                                                dampingRatio = 0.85f,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    }
                                } else {
                                    dragProgress = 0f
                                    scope.launch {
                                        pullOffsetAnimatable.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    }
                                }
                            }
                            break
                        }

                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y

                        if (!trackingPull) {
                            if (dy > touchSlop && dy > abs(dx) * 1.35f) {
                                trackingPull = true
                                isActivelyDragging = true
                            } else if (dy < -touchSlop || abs(dx) > touchSlop) {
                                // Horizontal weather strip scroll or upward Tools swipe
                                break
                            }
                        }

                        if (trackingPull) {
                            change.consume()
                            val rawDownPx = dy.coerceAtLeast(0f)
                            latestProgress = (rawDownPx / triggerThresholdPx).coerceIn(0f, 1.35f)
                            dragProgress = latestProgress

                            // Smooth rubber-band asymptotic displacement curve
                            val rubberBandOffset = maxVisualOffsetPx * (1f - exp(-rawDownPx / (maxVisualOffsetPx * 1.35f)))
                            scope.launch {
                                pullOffsetAnimatable.snapTo(rubberBandOffset)
                            }

                            if (latestProgress >= 1.0f && !hasTriggeredThresholdHaptic) {
                                hasTriggeredThresholdHaptic = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (latestProgress < 0.85f) {
                                hasTriggeredThresholdHaptic = false
                            }
                        }
                    }
                }
            }
            .testTag("home_pull_to_refresh_container")
    ) {
        // Underlying Home Page dashboard shifted gently downward via GPU layer
        content(contentShiftPx)

        // Floating Top Minimalist Glass Status Pill
        AnimatedVisibility(
            visible = showIndicator,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 3 },
            exit = fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { -it / 3 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 4.dp)
        ) {
            HomeGlobalRefreshCapsuleIndicator(
                refreshState = refreshState,
                pullProgress = dragProgress,
                pullOffsetPx = currentOffsetPx,
                settledOffsetPx = settledRefreshingOffsetPx,
                isDragging = isActivelyDragging,
                isDark = isDark,
                animationsEnabled = animationsEnabled
            )
        }
    }
}

@Composable
private fun HomeGlobalRefreshCapsuleIndicator(
    refreshState: HomeGlobalRefreshState,
    pullProgress: Float,
    pullOffsetPx: Float,
    settledOffsetPx: Float,
    isDragging: Boolean,
    isDark: Boolean,
    animationsEnabled: Boolean
) {
    val c = CtecsTheme.colors
    val phase = refreshState.phase
    val isArmed = pullProgress >= 1f

    val accentColor by animateColorAsState(
        targetValue = when (phase) {
            HomeGlobalRefreshPhase.COMPLETED -> c.success
            HomeGlobalRefreshPhase.PARTIAL_FAILURE -> c.warning
            HomeGlobalRefreshPhase.FAILED -> c.error
            HomeGlobalRefreshPhase.REFRESHING -> c.accent
            HomeGlobalRefreshPhase.IDLE -> if (isArmed) c.accent else c.accentSecondary
        },
        animationSpec = tween(220),
        label = "home_pull_refresh_accent"
    )

    val capsuleBg = if (isDark) {
        c.surface.copy(alpha = 0.88f)
    } else {
        c.surface.copy(alpha = 0.94f)
    }
    val borderColor = accentColor.copy(alpha = if (phase != HomeGlobalRefreshPhase.IDLE || isArmed) 0.36f else 0.18f)

    val visualFraction = when {
        phase != HomeGlobalRefreshPhase.IDLE -> 1f
        settledOffsetPx > 0f -> (pullOffsetPx / settledOffsetPx).coerceIn(0f, 1.1f)
        else -> 0f
    }
    val targetScale = when {
        phase == HomeGlobalRefreshPhase.COMPLETED -> 1.0f
        isDragging && isArmed -> 1.02f
        phase != HomeGlobalRefreshPhase.IDLE -> 1f
        else -> (0.90f + 0.10f * visualFraction.coerceIn(0f, 1f))
    }
    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "home_pull_refresh_scale"
    )
    val animatedAlpha by animateFloatAsState(
        targetValue = if (phase != HomeGlobalRefreshPhase.IDLE) 1f else (visualFraction * 1.15f).coerceIn(0.2f, 1f),
        animationSpec = tween(140),
        label = "home_pull_refresh_alpha"
    )
    val dropY = if (isDragging) {
        (pullOffsetPx * 0.18f).coerceIn(0f, 14f)
    } else {
        2f
    }

    val titleText = when (phase) {
        HomeGlobalRefreshPhase.REFRESHING -> refreshState.statusLabel.ifBlank { "Refreshing Home…" }
        HomeGlobalRefreshPhase.COMPLETED -> refreshState.statusLabel.ifBlank { "Updated" }
        HomeGlobalRefreshPhase.PARTIAL_FAILURE -> refreshState.statusLabel.ifBlank { "Partially updated" }
        HomeGlobalRefreshPhase.FAILED -> refreshState.statusLabel.ifBlank { "Refresh failed" }
        HomeGlobalRefreshPhase.IDLE -> if (isArmed) "Release to refresh" else "Pull to refresh"
    }
    val subtitleText = when (phase) {
        HomeGlobalRefreshPhase.REFRESHING -> refreshState.detailLabel.ifBlank { "GPS, Chainage & Weather" }
        HomeGlobalRefreshPhase.COMPLETED -> refreshState.detailLabel
        HomeGlobalRefreshPhase.PARTIAL_FAILURE,
        HomeGlobalRefreshPhase.FAILED -> refreshState.detailLabel
        HomeGlobalRefreshPhase.IDLE -> if (isArmed) "GPS, Chainage & Weather" else ""
    }

    val pillShape = RoundedCornerShape(999.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .widthIn(max = 264.dp)
            .graphicsLayer {
                translationY = dropY
                scaleX = animatedScale
                scaleY = animatedScale
                alpha = animatedAlpha
            }
            .shadow(
                elevation = 4.dp,
                shape = pillShape,
                clip = false,
                ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.12f),
                spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.14f)
            )
            .clip(pillShape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        capsuleBg,
                        accentColor.copy(alpha = if (isDark) 0.10f else 0.06f),
                        capsuleBg
                    )
                )
            )
            .border(width = 0.75.dp, color = borderColor, shape = pillShape)
            .padding(horizontal = 10.dp, vertical = 4.5.dp)
            .testTag("home_global_pull_refresh_indicator")
    ) {
        AnimatedContent(
            targetState = phase,
            transitionSpec = {
                (fadeIn(tween(180)) + scaleIn(initialScale = 0.72f, animationSpec = tween(220)))
                    .togetherWith(fadeOut(tween(130)) + scaleOut(targetScale = 0.72f, animationSpec = tween(130)))
            },
            label = "home_pull_refresh_glyph"
        ) { currentPhase ->
            when (currentPhase) {
                HomeGlobalRefreshPhase.IDLE -> {
                    HomePullProgressRing(
                        progress = pullProgress,
                        isArmed = isArmed,
                        accentColor = accentColor,
                        trackColor = c.textSecondary.copy(alpha = 0.22f)
                    )
                }
                HomeGlobalRefreshPhase.REFRESHING -> {
                    HomeRefreshOrbitalSpinner(
                        primaryColor = c.accent,
                        secondaryColor = c.accentSecondary,
                        isAnimating = animationsEnabled
                    )
                }
                HomeGlobalRefreshPhase.COMPLETED -> {
                    HomeRefreshCompletedCheckmark(
                        successColor = c.success,
                        animateDraw = animationsEnabled
                    )
                }
                HomeGlobalRefreshPhase.PARTIAL_FAILURE,
                HomeGlobalRefreshPhase.FAILED -> {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.16f))
                            .testTag("home_global_refresh_warning_icon")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "Refresh status warning",
                            tint = accentColor,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.Center) {
            Text(
                text = titleText,
                color = c.textPrimary,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("home_global_refresh_status_text")
            )
            if (subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    color = if (phase == HomeGlobalRefreshPhase.PARTIAL_FAILURE || phase == HomeGlobalRefreshPhase.FAILED) {
                        accentColor.copy(alpha = 0.92f)
                    } else {
                        c.textSecondary
                    },
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("home_global_refresh_detail_text")
                )
            }
        }
    }
}

@Composable
private fun HomePullProgressRing(
    progress: Float,
    isArmed: Boolean,
    accentColor: Color,
    trackColor: Color
) {
    val sweepFraction = progress.coerceIn(0f, 1f)
    Canvas(
        modifier = Modifier
            .size(16.dp)
            .testTag("home_global_refresh_pull_ring")
    ) {
        val strokePx = 2.4.dp.toPx()
        val inset = strokePx / 2f + 1.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)

        drawCircle(
            color = trackColor,
            radius = arcSize.width / 2f,
            style = Stroke(width = strokePx)
        )

        val sweepAngle = 310f * sweepFraction
        val startAngle = -90f + (sweepFraction * 40f)
        if (sweepAngle > 2f) {
            drawArc(
                color = accentColor,
                startAngle = startAngle,
                sweepAngle = sweepAngle,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            // Leading orbital dot for tactile drag feedback
            val rad = (startAngle + sweepAngle) * (PI / 180.0)
            val cx = center.x + (arcSize.width / 2f) * cos(rad).toFloat()
            val cy = center.y + (arcSize.height / 2f) * sin(rad).toFloat()
            drawCircle(
                color = accentColor,
                radius = if (isArmed) 2.8.dp.toPx() else 2.0.dp.toPx(),
                center = Offset(cx, cy)
            )
        }
    }
}

/**
 * Isolated draw-phase orbital loading indicator so parent HomeScreen cards never recompose at 60 FPS.
 */
@Composable
private fun HomeRefreshOrbitalSpinner(
    primaryColor: Color,
    secondaryColor: Color,
    isAnimating: Boolean
) {
    val infiniteTransition = rememberInfiniteTransition(label = "home_global_refresh_orbital")
    val primaryRotation = if (isAnimating) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "orbital_primary_angle"
        )
    } else null
    val corePulse = if (isAnimating) {
        infiniteTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "orbital_core_pulse"
        )
    } else null

    Canvas(
        modifier = Modifier
            .size(16.dp)
            .testTag("home_global_refresh_spinner")
    ) {
        val angle = primaryRotation?.value ?: 45f
        val pulse = corePulse?.value ?: 0.85f
        val strokePx = 2.4.dp.toPx()
        val inset = strokePx / 2f + 1.dp.toPx()
        val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
        val topLeft = Offset(inset, inset)

        // Subtle outer glow track
        drawCircle(
            color = primaryColor.copy(alpha = 0.16f),
            radius = arcSize.width / 2f,
            style = Stroke(width = strokePx)
        )

        // Primary swept arc
        drawArc(
            brush = Brush.sweepGradient(
                0f to primaryColor.copy(alpha = 0.12f),
                0.5f to primaryColor,
                1f to secondaryColor
            ),
            startAngle = angle,
            sweepAngle = 215f,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )

        // Secondary counter-rotating micro arc
        drawArc(
            color = secondaryColor.copy(alpha = 0.72f),
            startAngle = -angle * 1.4f + 120f,
            sweepAngle = 70f,
            useCenter = false,
            topLeft = Offset(inset + 3.dp.toPx(), inset + 3.dp.toPx()),
            size = Size((arcSize.width - 6.dp.toPx()).coerceAtLeast(4f), (arcSize.height - 6.dp.toPx()).coerceAtLeast(4f)),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )

        // Glowing center node
        drawCircle(
            color = primaryColor.copy(alpha = 0.28f * pulse),
            radius = 4.2.dp.toPx() * pulse,
            center = center
        )
        drawCircle(
            color = primaryColor,
            radius = 2.1.dp.toPx(),
            center = center
        )
    }
}

@Composable
private fun HomeRefreshCompletedCheckmark(
    successColor: Color,
    animateDraw: Boolean
) {
    val drawFraction = remember { Animatable(if (animateDraw) 0f else 1f) }
    LaunchedEffect(animateDraw) {
        if (animateDraw) {
            drawFraction.snapTo(0f)
            drawFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing)
            )
        } else {
            drawFraction.snapTo(1f)
        }
    }

    Canvas(
        modifier = Modifier
            .size(16.dp)
            .testTag("home_global_refresh_success_icon")
    ) {
        val f = drawFraction.value
        drawCircle(
            color = successColor.copy(alpha = 0.18f),
            radius = size.minDimension / 2f
        )
        drawCircle(
            color = successColor.copy(alpha = 0.65f),
            radius = (size.minDimension / 2f) - 1.dp.toPx(),
            style = Stroke(width = 1.5.dp.toPx())
        )

        val p1 = Offset(size.width * 0.28f, size.height * 0.52f)
        val p2 = Offset(size.width * 0.45f, size.height * 0.68f)
        val p3 = Offset(size.width * 0.73f, size.height * 0.35f)

        val path = Path().apply {
            moveTo(p1.x, p1.y)
            val seg1 = (f * 2f).coerceIn(0f, 1f)
            val mid1 = Offset(p1.x + (p2.x - p1.x) * seg1, p1.y + (p2.y - p1.y) * seg1)
            lineTo(mid1.x, mid1.y)
            if (f > 0.5f) {
                val seg2 = ((f - 0.5f) * 2f).coerceIn(0f, 1f)
                val mid2 = Offset(p2.x + (p3.x - p2.x) * seg2, p2.y + (p3.y - p2.y) * seg2)
                lineTo(mid2.x, mid2.y)
            }
        }
        drawPath(
            path = path,
            color = successColor,
            style = Stroke(
                width = 2.2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}
