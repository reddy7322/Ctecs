package com.example.ui.camera

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.model.CameraSettings
import com.example.model.CaptureAnimationStyle
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Detects system reduced-motion / 0x animator duration scale preference.
 */
fun isReducedMotion(context: Context): Boolean {
    return try {
        android.provider.Settings.Global.getFloat(
            context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f
        ) == 0f
    } catch (_: Throwable) {
        false
    }
}

/**
 * Lightweight immutable token representing a single photo capture visual event.
 * Keeps rapid consecutive captures completely independent without ever delaying the shutter
 * or mutating the full-resolution bitmap being saved to disk.
 */
@Stable
data class CaptureVisualToken(
    val id: Long,
    val thumbnail: Bitmap? = null,
    val filePath: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * Produces a small, safe UI preview thumbnail (<220px) in ~2ms before background EXIF/timestamp
 * encoding runs, so the original full-resolution capture bitmap is never retained or modified.
 */
fun createCapturePreviewThumbnail(source: Bitmap, maxEdgePx: Int = 220): Bitmap? {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
    return try {
        val longest = max(source.width, source.height)
        val scale = if (longest > maxEdgePx) maxEdgePx.toFloat() / longest.toFloat() else 1f
        val dstW = max(1, (source.width * scale).roundToInt())
        val dstH = max(1, (source.height * scale).roundToInt())
        if (dstW == source.width && dstH == source.height) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            Bitmap.createScaledBitmap(source, dstW, dstH, true)
        }
    } catch (_: Throwable) {
        null
    }
}

@Stable
class SmartCaptureEffectsState {
    private var nextTokenId: Long = 1L

    var shutterFlashToken by mutableLongStateOf(0L)
        private set

    var activePreviewToken by mutableStateOf<CaptureVisualToken?>(null)
        private set

    val flyingTokens = mutableStateListOf<CaptureVisualToken>()

    var galleryIconPulseToken by mutableLongStateOf(0L)
        private set

    var captureSuccessConfirmationToken by mutableLongStateOf(0L)
        private set

    /**
     * Fires shutter flash animation immediately on capture trigger (never delays shutter).
     */
    fun triggerShutterFlash(enabled: Boolean) {
        if (enabled) {
            shutterFlashToken++
        }
    }

    /**
     * Enqueues instant photo preview and/or fly-to-gallery animation right after capture succeeds.
     * Supports rapid consecutive captures cleanly by capping active fly tokens to 4.
     */
    fun onCaptureSucceeded(
        thumbnail: Bitmap?,
        filePath: String?,
        settings: CameraSettings
    ) {
        captureSuccessConfirmationToken++
        val id = nextTokenId++
        val token = CaptureVisualToken(
            id = id,
            thumbnail = thumbnail,
            filePath = filePath
        )

        if (settings.photoPreviewEnabled) {
            val previousPreview = activePreviewToken
            activePreviewToken = token
            if (previousPreview != null && flyingTokens.none { it.id == previousPreview.id }) {
                recycleQuietly(previousPreview.thumbnail)
            }
        }

        if (settings.galleryAddAnimationEnabled) {
            // Bound queue for rapid burst shots without dropping the newest capture
            while (flyingTokens.size >= 4) {
                val evicted = flyingTokens.removeAt(0)
                if (activePreviewToken?.id != evicted.id) {
                    recycleQuietly(evicted.thumbnail)
                }
            }
            flyingTokens.add(token)
        } else {
            if (settings.galleryIconAnimationEnabled) {
                galleryIconPulseToken++
            }
            if (!settings.photoPreviewEnabled) {
                recycleQuietly(thumbnail)
            }
        }
    }

    fun onFlyAnimationCompleted(tokenId: Long, galleryIconAnimationEnabled: Boolean) {
        val idx = flyingTokens.indexOfFirst { it.id == tokenId }
        if (idx >= 0) {
            val removed = flyingTokens.removeAt(idx)
            if (activePreviewToken?.id != removed.id) {
                recycleQuietly(removed.thumbnail)
            }
        }
        if (galleryIconAnimationEnabled) {
            galleryIconPulseToken++
        }
    }

    fun dismissPreview(tokenId: Long? = null) {
        val current = activePreviewToken ?: return
        if (tokenId != null && current.id != tokenId) return
        activePreviewToken = null
        if (flyingTokens.none { it.id == current.id }) {
            recycleQuietly(current.thumbnail)
        }
    }

    fun triggerGalleryIconPulse(enabled: Boolean) {
        if (enabled) {
            galleryIconPulseToken++
        }
    }

    fun releaseAll() {
        val preview = activePreviewToken
        activePreviewToken = null
        val flySnapshot = flyingTokens.toList()
        flyingTokens.clear()
        val seen = HashSet<Bitmap>()
        preview?.thumbnail?.let { seen.add(it) }
        flySnapshot.forEach { it.thumbnail?.let { bmp -> seen.add(bmp) } }
        seen.forEach { recycleQuietly(it) }
    }

    private fun recycleQuietly(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            try {
                bitmap.recycle()
            } catch (_: Throwable) {
            }
        }
    }
}

@Composable
fun rememberSmartCaptureEffectsState(): SmartCaptureEffectsState {
    val state = remember { SmartCaptureEffectsState() }
    DisposableEffect(state) {
        onDispose { state.releaseAll() }
    }
    return state
}

/**
 * Elegant, premium shutter flash veil + subtle aperture frame animation.
 * Completely skipped when [CameraSettings.shutterAnimationEnabled] is false.
 */
@Composable
fun SmartShutterFlashOverlay(
    flashToken: Long,
    enabled: Boolean,
    animationStyle: CaptureAnimationStyle,
    modifier: Modifier = Modifier
) {
    if (!enabled || flashToken <= 0L) return

    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotion(context) }
    val flashAlpha = remember { Animatable(0f) }
    val frameAlpha = remember { Animatable(0f) }

    LaunchedEffect(flashToken, animationStyle, reducedMotion) {
        if (reducedMotion) {
            flashAlpha.snapTo(0.18f)
            frameAlpha.snapTo(0.35f)
            flashAlpha.animateTo(0f, tween(40))
            frameAlpha.animateTo(0f, tween(40))
            return@LaunchedEffect
        }
        val isSmooth = animationStyle == CaptureAnimationStyle.SMOOTH
        flashAlpha.snapTo(if (isSmooth) 0.38f else 0.24f)
        frameAlpha.snapTo(if (isSmooth) 0.72f else 0.42f)
        flashAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = if (isSmooth) 150 else 90,
                easing = FastOutSlowInEasing
            )
        )
        frameAlpha.animateTo(
            targetValue = 0f,
            animationSpec = tween(
                durationMillis = if (isSmooth) 120 else 70,
                easing = FastOutLinearInEasing
            )
        )
    }

    if (flashAlpha.value > 0.005f || frameAlpha.value > 0.005f) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.White.copy(alpha = flashAlpha.value))
                .border(
                    width = if (animationStyle == CaptureAnimationStyle.SMOOTH) 2.dp else 1.2.dp,
                    color = Color.White.copy(alpha = frameAlpha.value)
                )
                .testTag("smart_shutter_flash_overlay")
        )
    }
}

/**
 * Renders:
 * 1. Instant floating Smart Photo Preview card (auto-dismissing after [CameraSettings.capturePreviewDurationMs], tap opens Gallery).
 * 2. Smooth curved fly-to-gallery thumbnail animations for rapid consecutive captures.
 */
@Composable
fun SmartPhotoPreviewAndFlyOverlay(
    state: SmartCaptureEffectsState,
    cameraSettings: CameraSettings,
    isLandscape: Boolean,
    galleryIconCenterInRoot: Offset?,
    onOpenGallery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activePreview = state.activePreviewToken
    val isSmooth = cameraSettings.captureAnimationStyle == CaptureAnimationStyle.SMOOTH

    // Auto-dismiss instant photo preview after configurable Preview Duration
    LaunchedEffect(activePreview?.id, cameraSettings.capturePreviewDurationMs, cameraSettings.photoPreviewEnabled) {
        if (!cameraSettings.photoPreviewEnabled) {
            state.dismissPreview()
            return@LaunchedEffect
        }
        val currentId = activePreview?.id ?: return@LaunchedEffect
        delay(cameraSettings.capturePreviewDurationMs.coerceIn(600, 3500).toLong())
        state.dismissPreview(currentId)
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        // 1. Instant Smart Photo Preview Card (clean floating card above bottom-start in portrait, top-start in landscape)
        AnimatedVisibility(
            visible = cameraSettings.photoPreviewEnabled && activePreview != null,
            enter = if (isSmooth) {
                fadeIn(tween(180)) +
                    scaleIn(
                        animationSpec = spring(dampingRatio = 0.72f, stiffness = 460f),
                        initialScale = 0.76f
                    ) +
                    slideInVertically(tween(200)) { it / 4 }
            } else {
                fadeIn(tween(110)) + scaleIn(tween(110), initialScale = 0.92f)
            },
            exit = if (isSmooth) {
                fadeOut(tween(180)) +
                    scaleOut(tween(180), targetScale = 0.82f) +
                    slideOutVertically(tween(180)) { it / 5 }
            } else {
                fadeOut(tween(110))
            },
            modifier = Modifier
                .align(if (isLandscape) Alignment.BottomStart else Alignment.BottomStart)
                .padding(
                    start = if (isLandscape) 20.dp else 16.dp,
                    bottom = if (isLandscape) 20.dp else 118.dp
                )
        ) {
            val token = activePreview
            if (token != null) {
                Box(
                    modifier = Modifier
                        .size(width = 68.dp, height = 88.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xDD0B0E14))
                        .border(1.2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
                        .clickable {
                            state.dismissPreview(token.id)
                            onOpenGallery()
                        }
                        .testTag("smart_photo_preview_card")
                ) {
                    CaptureTokenImage(token = token, modifier = Modifier.fillMaxSize())

                    // Compact "Saved" pill overlay at bottom of preview
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xB8090C12))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color(0xFF4ADE80),
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "Saved",
                                color = Color.White,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // 2. Rapid-Safe Fly-to-Gallery Thumbnail Animations
        if (cameraSettings.galleryAddAnimationEnabled && state.flyingTokens.isNotEmpty()) {
            val startCenter = if (isLandscape) {
                Offset(widthPx * 0.45f, heightPx * 0.50f)
            } else {
                Offset(widthPx * 0.50f, heightPx * 0.58f)
            }
            val fallbackGalleryTarget = if (isLandscape) {
                Offset(widthPx - with(density) { 46.dp.toPx() }, with(density) { 54.dp.toPx() })
            } else {
                Offset(with(density) { 46.dp.toPx() }, heightPx - with(density) { 52.dp.toPx() })
            }
            val targetCenter = galleryIconCenterInRoot ?: fallbackGalleryTarget

            state.flyingTokens.forEach { token ->
                FlyToGalleryThumbnailItem(
                    token = token,
                    startCenter = startCenter,
                    targetCenter = targetCenter,
                    animationStyle = cameraSettings.captureAnimationStyle,
                    onFinished = {
                        state.onFlyAnimationCompleted(
                            tokenId = token.id,
                            galleryIconAnimationEnabled = cameraSettings.galleryIconAnimationEnabled
                        )
                    }
                )
            }
        }

        // 3. Small Animated Capture Confirmation Indicator (starts strictly after capture succeeds)
        SmartCaptureConfirmationBadge(
            confirmationToken = state.captureSuccessConfirmationToken,
            isLandscape = isLandscape,
            animationStyle = cameraSettings.captureAnimationStyle
        )
    }
}

/**
 * Small animated confirmation indicator shown briefly upon verified capture success.
 * Starts strictly after capture succeeds and never on failure.
 */
@Composable
fun SmartCaptureConfirmationBadge(
    confirmationToken: Long,
    isLandscape: Boolean,
    animationStyle: CaptureAnimationStyle,
    modifier: Modifier = Modifier
) {
    if (confirmationToken <= 0L) return

    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotion(context) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(confirmationToken) {
        visible = true
        delay(if (animationStyle == CaptureAnimationStyle.SMOOTH && !reducedMotion) 750L else 450L)
        visible = false
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = if (isLandscape) Alignment.BottomCenter else Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = if (reducedMotion) fadeIn(tween(40)) else {
                fadeIn(tween(130)) + scaleIn(
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 550f),
                    initialScale = 0.82f
                ) + slideInVertically(tween(140)) { it / 4 }
            },
            exit = if (reducedMotion) fadeOut(tween(40)) else {
                fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.86f) + slideOutVertically(tween(180)) { it / 4 }
            },
            modifier = Modifier.padding(bottom = if (isLandscape) 24.dp else 116.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xDD0D131F),
                border = BorderStroke(1.dp, Color(0x664ADE80)),
                shadowElevation = 4.dp,
                modifier = Modifier.testTag("capture_confirmation_indicator")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(15.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF16A34A)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.5.dp)
                        )
                    }
                    Text(
                        text = "Captured",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun FlyToGalleryThumbnailItem(
    token: CaptureVisualToken,
    startCenter: Offset,
    targetCenter: Offset,
    animationStyle: CaptureAnimationStyle,
    onFinished: () -> Unit
) {
    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotion(context) }
    val progress = remember(token.id) { Animatable(0f) }
    val density = LocalDensity.current
    val thumbSizePx = with(density) { 56.dp.toPx() }
    val isSmooth = animationStyle == CaptureAnimationStyle.SMOOTH && !reducedMotion

    LaunchedEffect(token.id) {
        if (reducedMotion) {
            progress.snapTo(1f)
            onFinished()
            return@LaunchedEffect
        }
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = if (isSmooth) 360 else 220,
                easing = FastOutSlowInEasing
            )
        )
        onFinished()
    }

    val t = progress.value
    val oneMinusT = 1f - t
    // Smooth natural arc to gallery target without excessive bouncing
    val controlX = (startCenter.x + targetCenter.x) * 0.5f
    val controlY = if (isSmooth) {
        kotlin.math.min(startCenter.y, targetCenter.y) - with(density) { 46.dp.toPx() }
    } else {
        (startCenter.y + targetCenter.y) * 0.5f
    }

    val curX = (oneMinusT * oneMinusT * startCenter.x) +
        (2f * oneMinusT * t * controlX) +
        (t * t * targetCenter.x)
    val curY = (oneMinusT * oneMinusT * startCenter.y) +
        (2f * oneMinusT * t * controlY) +
        (t * t * targetCenter.y)

    // Smooth scaling from preview size down to thumbnail size without tilting or spinning
    val scale = 1.0f - (0.66f * t)
    val alpha = if (t < 0.76f) 0.98f else ((1f - t) / 0.24f).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .offset {
                IntOffset(
                    x = (curX - thumbSizePx * 0.5f).roundToInt(),
                    y = (curY - thumbSizePx * 0.5f).roundToInt()
                )
            }
            .size(56.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                rotationZ = 0f // No spinning or tilting for clean professional appearance
            }
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xDD0B0E14))
            .border(1.2.dp, Color.White.copy(alpha = 0.92f), RoundedCornerShape(10.dp))
            .testTag("smart_gallery_fly_thumbnail")
    ) {
        CaptureTokenImage(token = token, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun CaptureTokenImage(
    token: CaptureVisualToken,
    modifier: Modifier = Modifier
) {
    val bmp = token.thumbnail
    when {
        bmp != null && !bmp.isRecycled -> {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Captured Photo Preview",
                contentScale = ContentScale.Crop,
                modifier = modifier
            )
        }
        !token.filePath.isNullOrBlank() && File(token.filePath).exists() -> {
            AsyncImage(
                model = File(token.filePath),
                contentDescription = "Captured Photo Preview",
                contentScale = ContentScale.Crop,
                modifier = modifier
            )
        }
        else -> {
            Box(
                modifier = modifier.background(Color(0xFF1E293B)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Photo,
                    contentDescription = "Captured Photo Preview",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

/**
 * Reusable subtle scale + ring highlight pulse state for Gallery icons (on Camera & Bottom Nav).
 */
@Composable
fun rememberGalleryIconPulseScale(
    pulseToken: Long,
    enabled: Boolean,
    animationStyle: CaptureAnimationStyle
): Float {
    val context = LocalContext.current
    val reducedMotion = remember(context) { isReducedMotion(context) }
    var pulsing by remember { mutableStateOf(false) }

    LaunchedEffect(pulseToken, enabled) {
        if (enabled && pulseToken > 0L && !reducedMotion) {
            pulsing = true
            delay(if (animationStyle == CaptureAnimationStyle.SMOOTH) 160L else 100L)
            pulsing = false
        }
    }

    val targetScale = when {
        !pulsing || reducedMotion -> 1.0f
        animationStyle == CaptureAnimationStyle.SMOOTH -> 1.08f
        else -> 1.05f
    }

    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (animationStyle == CaptureAnimationStyle.SMOOTH && !reducedMotion) {
            spring(
                dampingRatio = Spring.DampingRatioLowBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        } else {
            tween(durationMillis = 90, easing = FastOutSlowInEasing)
        },
        label = "gallery_icon_pulse_scale"
    )
    return animatedScale
}
