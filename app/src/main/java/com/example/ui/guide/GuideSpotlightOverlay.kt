package com.example.ui.guide

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.guide.ActiveWalkthroughSession
import com.example.guide.GuideStep
import com.example.ui.theme.CtecsTheme
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Adaptive interactive spotlight walkthrough overlay.
 *
 * Features:
 * - Highlights the actual live UI element via [GuideAnchorRegistry].
 * - Dims surrounding interface cleanly in 4 bands around the target rect (safe across all GPUs
 *   and allows direct interaction with the highlighted element when permitted).
 * - Automatically places the compact tooltip card above or below the element based on screen space,
 *   adapting smoothly to portrait, landscape, scrolling, and different device sizes.
 * - Respects system reduced-motion settings and avoids idle battery/CPU drain.
 */
@Composable
fun GuideSpotlightOverlay(
  session: ActiveWalkthroughSession,
  anchorRegistry: GuideAnchorRegistry = LocalGuideAnchorRegistry.current,
  onNext: () -> Unit,
  onBack: () -> Unit,
  onSkip: () -> Unit,
) {
  val step = session.currentStep ?: return
  val c = CtecsTheme.colors
  val context = LocalContext.current
  val density = LocalDensity.current

  val reducedMotion = remember(context) {
    runCatching {
      Settings.Global.getFloat(
        context.contentResolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
      ) == 0f
    }.getOrDefault(false)
  }

  val animDuration = if (reducedMotion) 0 else 220
  val progressTarget = (session.currentIndex + 1).toFloat() / session.totalSteps.coerceAtLeast(1).toFloat()
  val animatedProgress by animateFloatAsState(
    targetValue = progressTarget,
    animationSpec = tween(durationMillis = animDuration),
    label = "guide_step_progress",
  )

  val rawBounds = anchorRegistry.getBounds(step.targetAnchorId)

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .testTag("guide_spotlight_overlay"),
  ) {
    val rootWidthPx = with(density) { maxWidth.toPx() }
    val rootHeightPx = with(density) { maxHeight.toPx() }
    val padPx = with(density) { 6.dp.toPx() }

    val highlightRect: Rect? = rawBounds?.let { b ->
      val l = (b.left - padPx).coerceIn(0f, rootWidthPx)
      val t = (b.top - padPx).coerceIn(0f, rootHeightPx)
      val r = (b.right + padPx).coerceIn(l, rootWidthPx)
      val bt = (b.bottom + padPx).coerceIn(t, rootHeightPx)
      if (r - l >= 12f && bt - t >= 12f && t < rootHeightPx && bt > 0f) {
        Rect(l, t, r, bt)
      } else {
        null
      }
    }

    val scrimColor = Color.Black.copy(alpha = 0.62f)
    val accentColor = c.accent

    // 4-band dimming scrim + crisp spotlight border around the real UI element
    Canvas(modifier = Modifier.fillMaxSize()) {
      if (highlightRect != null) {
        // Top band
        if (highlightRect.top > 0f) {
          drawRect(scrimColor, Offset.Zero, Size(size.width, highlightRect.top))
        }
        // Bottom band
        if (highlightRect.bottom < size.height) {
          drawRect(
            scrimColor,
            Offset(0f, highlightRect.bottom),
            Size(size.width, size.height - highlightRect.bottom),
          )
        }
        // Left band
        if (highlightRect.left > 0f) {
          drawRect(
            scrimColor,
            Offset(0f, highlightRect.top),
            Size(highlightRect.left, highlightRect.height),
          )
        }
        // Right band
        if (highlightRect.right < size.width) {
          drawRect(
            scrimColor,
            Offset(highlightRect.right, highlightRect.top),
            Size(size.width - highlightRect.right, highlightRect.height),
          )
        }

        // Subtle outer glow & crisp blue spotlight ring
        drawRoundRect(
          color = accentColor.copy(alpha = 0.28f),
          topLeft = Offset(highlightRect.left - 4f, highlightRect.top - 4f),
          size = Size(highlightRect.width + 8f, highlightRect.height + 8f),
          cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
          style = Stroke(width = 4.dp.toPx()),
        )
        drawRoundRect(
          color = accentColor,
          topLeft = Offset(highlightRect.left, highlightRect.top),
          size = Size(highlightRect.width, highlightRect.height),
          cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
          style = Stroke(width = 2.dp.toPx()),
        )
      } else {
        drawRect(scrimColor, Offset.Zero, size)
      }
    }

    // Animated pointer indicator next to the highlighted element
    val placeCardBelow = highlightRect == null || highlightRect.center.y < rootHeightPx * 0.52f
    if (highlightRect != null) {
      val pointerSizePx = with(density) { 26.dp.toPx() }
      val pointerX = (highlightRect.center.x - pointerSizePx / 2f)
        .coerceIn(with(density) { 12.dp.toPx() }, rootWidthPx - pointerSizePx - with(density) { 12.dp.toPx() })
      val pointerY = if (placeCardBelow) {
        (highlightRect.bottom + with(density) { 6.dp.toPx() }).coerceAtMost(rootHeightPx - pointerSizePx)
      } else {
        (highlightRect.top - pointerSizePx - with(density) { 6.dp.toPx() }).coerceAtLeast(0f)
      }
      Surface(
        shape = CircleShape,
        color = c.accent,
        modifier = Modifier
          .offset { IntOffset(pointerX.roundToInt(), pointerY.roundToInt()) }
          .size(26.dp),
      ) {
        Box(contentAlignment = Alignment.Center) {
          Icon(
            imageVector = if (step.allowDirectInteraction) {
              Icons.Outlined.TouchApp
            } else if (placeCardBelow) {
              Icons.Outlined.ArrowUpward
            } else {
              Icons.Outlined.ArrowDownward
            },
            contentDescription = null,
            tint = c.onAccent,
            modifier = Modifier.size(15.dp),
          )
        }
      }
    }

    // Instruction tooltip card placed cleanly without covering the highlighted button
    val cardAlignment = when {
      highlightRect == null -> Alignment.Center
      placeCardBelow -> Alignment.BottomCenter
      else -> Alignment.TopCenter
    }

    Box(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .padding(horizontal = 14.dp, vertical = 14.dp),
      contentAlignment = cardAlignment,
    ) {
      Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.55f)),
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 420.dp)
          .testTag("guide_step_card"),
      ) {
        AnimatedContent(
          targetState = step,
          transitionSpec = { fadeIn(tween(animDuration)) togetherWith fadeOut(tween(animDuration)) },
          label = "guide_step_transition",
        ) { currentStep ->
          GuideStepCardContent(
            session = session,
            step = currentStep,
            animatedProgress = animatedProgress,
            onNext = onNext,
            onBack = onBack,
            onSkip = onSkip,
          )
        }
      }
    }
  }
}

@Composable
private fun GuideStepCardContent(
  session: ActiveWalkthroughSession,
  step: GuideStep,
  animatedProgress: Float,
  onNext: () -> Unit,
  onBack: () -> Unit,
  onSkip: () -> Unit,
) {
  val c = CtecsTheme.colors
  Column(
    modifier = Modifier.padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Header row: icon + feature name + step counter
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
      ) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.accent.copy(alpha = 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = resolveGuideIcon(step.iconKey),
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(16.dp),
          )
        }
        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              text = step.title,
              color = c.textPrimary,
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier
                .weight(1f, fill = false)
                .testTag("guide_step_title"),
            )
            step.changeType?.let { change ->
              Surface(
                shape = RoundedCornerShape(5.dp),
                color = c.accent.copy(alpha = 0.16f),
              ) {
                Text(
                  text = change.badgeLabel,
                  color = c.accent,
                  fontSize = 9.sp,
                  fontWeight = FontWeight.SemiBold,
                  modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                )
              }
            }
          }
          Text(
            text = "${session.title} • ${session.currentIndex + 1} / ${session.totalSteps}",
            color = c.textMuted,
            fontSize = 10.sp,
            maxLines = 1,
          )
        }
      }
    }

    // Animated real step progress bar
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(3.dp)
        .clip(RoundedCornerShape(2.dp))
        .background(c.subtleSeparator),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(animatedProgress.coerceIn(0.05f, 1f))
          .height(3.dp)
          .background(c.accent),
      )
    }

    // Simple 1-sentence description
    Text(
      text = step.description,
      color = c.textPrimary,
      fontSize = 12.sp,
      lineHeight = 17.sp,
      modifier = Modifier.testTag("guide_step_description"),
    )

    // Short "How to use" bullets
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(c.background.copy(alpha = 0.7f))
        .padding(horizontal = 10.dp, vertical = 7.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Text(
        text = "How to use",
        color = c.accent,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
      )
      step.howToUse.forEachIndexed { idx, line ->
        Text(
          text = "${idx + 1}. $line",
          color = c.textSecondary,
          fontSize = 11.sp,
          lineHeight = 15.sp,
        )
      }
      if (step.isSafePreviewOnly) {
        Text(
          text = "Safe preview — your project data will not be modified.",
          color = c.textMuted,
          fontSize = 10.sp,
        )
      }
    }

    // Action row: Skip | Back | Next/Done
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      TextButton(
        onClick = onSkip,
        modifier = Modifier.testTag("guide_skip_button"),
      ) {
        Text("Skip", color = c.textMuted, fontSize = 12.sp)
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (session.hasPrevious) {
          TextButton(
            onClick = onBack,
            modifier = Modifier.testTag("guide_back_button"),
          ) {
            Text("Back", color = c.textSecondary, fontSize = 12.sp)
          }
        }
        Button(
          onClick = onNext,
          shape = RoundedCornerShape(8.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = c.accent,
            contentColor = c.onAccent,
          ),
          modifier = Modifier
            .height(34.dp)
            .testTag("guide_next_button"),
        ) {
          Text(
            text = if (session.hasNext) "Next" else "Done",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

/**
 * Lightweight tutorial completion celebration banner that auto-dismisses cleanly.
 */
@Composable
fun GuideCompletionBanner(
  completedTitle: String?,
  onDismiss: () -> Unit,
) {
  val c = CtecsTheme.colors
  LaunchedEffect(completedTitle) {
    if (!completedTitle.isNullOrBlank()) {
      delay(2800L)
      onDismiss()
    }
  }

  AnimatedVisibility(
    visible = !completedTitle.isNullOrBlank(),
    enter = fadeIn(tween(200)),
    exit = fadeOut(tween(200)),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding()
        .padding(top = 12.dp, start = 16.dp, end = 16.dp),
      contentAlignment = Alignment.TopCenter,
    ) {
      Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.success.copy(alpha = 0.65f)),
        modifier = Modifier.testTag("guide_completion_banner"),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = c.success,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "${completedTitle.orEmpty()} completed",
            color = c.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
          )
          Spacer(modifier = Modifier.width(4.dp))
        }
      }
    }
  }
}
