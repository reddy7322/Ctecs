package com.example.ui.guide

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.guide.GuideCategoryId
import com.example.guide.GuideScreenId
import com.example.guide.GuideStep
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.pencilNotebookSurface

// ============================================================================
// 1. TINY CONTEXTUAL "?" HELP ICON BUTTON
// ============================================================================
@Composable
fun ContextualHelpIconButton(
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  tag: String = "contextual_help_button",
) {
  val c = CtecsTheme.colors
  IconButton(
    onClick = onClick,
    modifier = modifier
      .size(34.dp)
      .testTag(tag),
  ) {
    Icon(
      imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
      contentDescription = "Screen Help",
      tint = c.textSecondary,
      modifier = Modifier.size(18.dp),
    )
  }
}

// ============================================================================
// 2. FIRST-LAUNCH COMPACT WELCOME INTRODUCTION
// ============================================================================
@Composable
fun FirstLaunchWelcomeDialog(
  onStartGuide: () -> Unit,
  onSkip: () -> Unit,
) {
  val c = CtecsTheme.colors
  Dialog(
    onDismissRequest = onSkip,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = c.surface,
      border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
      modifier = Modifier
        .fillMaxWidth(0.9f)
        .widthIn(max = 380.dp)
        .testTag("guide_welcome_dialog"),
    ) {
      Column(
        modifier = Modifier.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.School,
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Welcome to CTECS",
            color = c.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
        Text(
          text = "Take a quick interactive tour of live chainage, KMZ calibration, geo-tagged camera, weather cautions and highway tools.",
          color = c.textSecondary,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
        Text(
          text = "Optional — replay anytime from Settings → Beginner Guide.",
          color = c.textMuted,
          fontSize = 11.sp,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = onSkip,
            modifier = Modifier.testTag("guide_welcome_skip"),
          ) {
            Text("Skip", color = c.textSecondary, fontSize = 12.sp)
          }
          Button(
            onClick = onStartGuide,
            shape = RoundedCornerShape(9.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = c.accent,
              contentColor = c.onAccent,
            ),
            modifier = Modifier
              .height(38.dp)
              .testTag("guide_welcome_start"),
          ) {
            Text("Start Guide", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

// ============================================================================
// 3. WHAT'S NEW IN THIS VERSION INTRODUCTION (Dynamic App Update Guide)
// ============================================================================
@Composable
fun WhatsNewGuideDialog(
  installedVersion: String,
  installedChannel: String,
  changedSteps: List<GuideStep>,
  onShowMe: (GuideStep) -> Unit,
  onExploreUpdates: () -> Unit,
  onMaybeLater: () -> Unit,
) {
  val c = CtecsTheme.colors
  Dialog(
    onDismissRequest = onMaybeLater,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = c.surface,
      border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
      modifier = Modifier
        .fillMaxWidth(0.92f)
        .widthIn(max = 400.dp)
        .testTag("guide_whats_new_dialog"),
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(19.dp),
          )
          Column {
            Text(
              text = "What's New in This Version",
              color = c.textPrimary,
              fontSize = 15.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Text(
              text = "CTECS v$installedVersion • ${installedChannel.uppercase()}",
              color = c.textMuted,
              fontSize = 10.sp,
            )
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          changedSteps.take(5).forEach { step ->
            Surface(
              shape = RoundedCornerShape(9.dp),
              color = c.background,
              border = BorderStroke(1.dp, c.subtleSeparator),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector = resolveGuideIcon(step.iconKey),
                  contentDescription = null,
                  tint = c.accent,
                  modifier = Modifier.size(16.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    text = step.title,
                    color = c.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    text = step.description,
                    color = c.textSecondary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                TextButton(
                  onClick = { onShowMe(step) },
                  modifier = Modifier.testTag("guide_whats_new_show_${step.stepId}"),
                ) {
                  Text("Show Me", color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
              }
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = onMaybeLater,
            modifier = Modifier.testTag("guide_whats_new_later"),
          ) {
            Text("Maybe Later", color = c.textSecondary, fontSize = 12.sp)
          }
          Button(
            onClick = onExploreUpdates,
            shape = RoundedCornerShape(9.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = c.accent,
              contentColor = c.onAccent,
            ),
            modifier = Modifier
              .height(36.dp)
              .testTag("guide_whats_new_explore"),
          ) {
            Text("Explore Updates", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

// ============================================================================
// 4. CONTEXTUAL "?" HELP SHEET FOR CURRENT SCREEN
// ============================================================================
@Composable
fun ScreenContextualHelpDialog(
  screenId: GuideScreenId,
  steps: List<GuideStep>,
  onStartScreenWalkthrough: () -> Unit,
  onOpenFullGuide: () -> Unit,
  onDismiss: () -> Unit,
) {
  val c = CtecsTheme.colors
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = c.surface,
      border = BorderStroke(1.dp, c.subtleSeparator),
      modifier = Modifier
        .fillMaxWidth(0.92f)
        .widthIn(max = 400.dp)
        .testTag("guide_contextual_help_dialog"),
    ) {
      Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(19.dp),
          )
          Text(
            text = "${screenId.label} Help",
            color = c.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          steps.take(5).forEach { step ->
            Row(
              verticalAlignment = Alignment.Top,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = resolveGuideIcon(step.iconKey),
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier
                  .padding(top = 2.dp)
                  .size(14.dp),
              )
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = step.title,
                  color = c.textPrimary,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                )
                Text(
                  text = step.description,
                  color = c.textSecondary,
                  fontSize = 11.sp,
                  lineHeight = 15.sp,
                )
              }
            }
          }
        }

        HorizontalDivider(color = c.subtleSeparator, thickness = 0.5.dp)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = onOpenFullGuide,
            modifier = Modifier.testTag("guide_help_open_full"),
          ) {
            Text("Full Guide", color = c.textSecondary, fontSize = 12.sp)
          }
          Button(
            onClick = onStartScreenWalkthrough,
            enabled = steps.isNotEmpty(),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = c.accent,
              contentColor = c.onAccent,
            ),
            modifier = Modifier
              .height(36.dp)
              .testTag("guide_help_start_walkthrough"),
          ) {
            Text("Start Walkthrough", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

// ============================================================================
// 5. BEGINNER GUIDE MAIN HUB SCREEN (7 Minimalist Categories)
// ============================================================================
@Composable
fun BeginnerGuideHubScreen(
  uiState: BeginnerGuideUiState,
  categoryCompletion: (GuideCategoryId) -> Pair<Int, Int>,
  onStartCategory: (GuideCategoryId, Boolean) -> Unit,
  onRestartAll: () -> Unit,
  onResetProgress: () -> Unit,
  onToggleAutoHints: (Boolean) -> Unit,
  onToggleUpdateIntro: (Boolean) -> Unit,
  onCheckUpdates: () -> Unit,
  onClose: () -> Unit,
) {
  val c = CtecsTheme.colors
  val completionAnim by animateFloatAsState(
    targetValue = uiState.overallCompletionFraction.coerceIn(0f, 1f),
    animationSpec = tween(320),
    label = "guide_overall_completion",
  )

  Column(
    modifier = Modifier
      .fillMaxSize()
      .then(
        if (c.isPencilArt) {
          Modifier.pencilNotebookSurface(enabled = true, isDark = c.isDark)
        } else {
          Modifier.background(c.background)
        }
      )
      .statusBarsPadding()
      .navigationBarsPadding()
      .testTag("beginner_guide_hub_screen"),
  ) {
    // Minimal header
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
          onClick = onClose,
          modifier = Modifier.testTag("beginner_guide_back"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Back",
            tint = c.textPrimary,
            modifier = Modifier.size(19.dp),
          )
        }
        Column {
          Text(
            text = "Beginner Guide",
            color = c.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "Guide v${uiState.catalog.catalogVersion} • ${uiState.catalog.source.displayLabel} • App v${BuildConfig.VERSION_NAME}",
            color = c.textMuted,
            fontSize = 10.sp,
          )
        }
      }
      IconButton(
        onClick = onCheckUpdates,
        enabled = !uiState.isSyncingRemote,
        modifier = Modifier.testTag("beginner_guide_sync_button"),
      ) {
        Icon(
          imageVector = Icons.Outlined.Refresh,
          contentDescription = "Check Guide Updates",
          tint = if (uiState.isSyncingRemote) c.accent else c.textSecondary,
          modifier = Modifier.size(18.dp),
        )
      }
    }

    HorizontalDivider(color = c.subtleSeparator, thickness = 0.5.dp)

    LazyColumn(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      // Compact overall completion card
      item {
        Surface(
          shape = RoundedCornerShape(11.dp),
          color = c.surface,
          border = BorderStroke(1.dp, c.subtleSeparator),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Overall Progress",
                color = c.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                text = "${uiState.completedStepCount} / ${uiState.totalStepCount} steps",
                color = c.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("beginner_guide_progress_label"),
              )
            }
            Box(
              modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(c.subtleSeparator),
            ) {
              Box(
                modifier = Modifier
                  .fillMaxWidth(completionAnim)
                  .height(5.dp)
                  .background(c.accent),
              )
            }
            if (!uiState.syncStatusMessage.isNullOrBlank()) {
              Text(
                text = uiState.syncStatusMessage,
                color = c.textMuted,
                fontSize = 10.sp,
              )
            }
          }
        }
      }

      // 7 compact categories
      items(GuideCategoryId.entries, key = { it.name }) { category ->
        val (done, total) = categoryCompletion(category)
        if (total > 0) {
          val isComplete = done >= total
          Surface(
            shape = RoundedCornerShape(11.dp),
            color = c.surface,
            border = BorderStroke(
              1.dp,
              if (isComplete) c.success.copy(alpha = 0.4f) else c.subtleSeparator,
            ),
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(11.dp))
              .clickable { onStartCategory(category, isComplete) }
              .testTag("guide_category_${category.name.lowercase()}"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(32.dp)
                  .clip(RoundedCornerShape(9.dp))
                  .background(c.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = resolveGuideIcon(category.iconKey),
                  contentDescription = null,
                  tint = if (isComplete) c.success else c.accent,
                  modifier = Modifier.size(17.dp),
                )
              }
              Column(modifier = Modifier.weight(1f)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = category.title,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                  if (isComplete) {
                    Icon(
                      imageVector = Icons.Outlined.CheckCircle,
                      contentDescription = "Completed",
                      tint = c.success,
                      modifier = Modifier.size(13.dp),
                    )
                  }
                }
                Text(
                  text = category.subtitle,
                  color = c.textSecondary,
                  fontSize = 11.sp,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                Text(
                  text = if (isComplete) "Completed ($done/$total)" else "$done / $total completed",
                  color = c.textMuted,
                  fontSize = 10.sp,
                )
              }
              Surface(
                shape = RoundedCornerShape(8.dp),
                color = c.accent.copy(alpha = 0.14f),
                modifier = Modifier
                  .clip(RoundedCornerShape(8.dp))
                  .clickable { onStartCategory(category, isComplete) }
                  .testTag("guide_category_action_${category.name.lowercase()}"),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  Icon(
                    imageVector = if (isComplete) Icons.Outlined.Replay else Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(13.dp),
                  )
                  Text(
                    text = if (isComplete) "Replay" else "Start",
                    color = c.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                  )
                }
              }
            }
          }
        }
      }

      // Guide Preferences & Actions
      item {
        Surface(
          shape = RoundedCornerShape(11.dp),
          color = c.surface,
          border = BorderStroke(1.dp, c.subtleSeparator),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(
              text = "Guide Preferences",
              color = c.textSecondary,
              fontSize = 11.sp,
              fontWeight = FontWeight.SemiBold,
            )
            GuideToggleRow(
              title = "Automatic Beginner Hints",
              subtitle = "Offer contextual tips when opening screens for the first time",
              checked = uiState.progress.autoHintsEnabled,
              onCheckedChange = onToggleAutoHints,
              tag = "guide_toggle_auto_hints",
            )
            HorizontalDivider(color = c.subtleSeparator, thickness = 0.5.dp)
            GuideToggleRow(
              title = "Version Update Introduction",
              subtitle = if (com.example.update.AppReleaseChannel.current() == com.example.update.AppReleaseChannel.BETA) {
                "Show What's New highlights after Beta or Stable app updates"
              } else {
                "Show What's New highlights after app updates"
              },
              checked = uiState.progress.updateIntroEnabled,
              onCheckedChange = onToggleUpdateIntro,
              tag = "guide_toggle_update_intro",
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Button(
                onClick = onRestartAll,
                shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(
                  containerColor = c.accent,
                  contentColor = c.onAccent,
                ),
                modifier = Modifier
                  .weight(1f)
                  .height(36.dp)
                  .testTag("guide_restart_all_button"),
              ) {
                Text("Restart All", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
              }
              OutlinedButton(
                onClick = onResetProgress,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                  .weight(1f)
                  .height(36.dp)
                  .testTag("guide_reset_progress_button"),
              ) {
                Text("Reset Progress", fontSize = 11.sp, color = c.textPrimary)
              }
            }
          }
        }
      }

      item { Spacer(modifier = Modifier.height(16.dp)) }
    }
  }
}

@Composable
private fun GuideToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  tag: String,
) {
  val c = CtecsTheme.colors
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
      Text(title, color = c.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
      Text(subtitle, color = c.textMuted, fontSize = 10.sp, lineHeight = 14.sp)
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      modifier = Modifier.testTag(tag),
      colors = SwitchDefaults.colors(
        checkedThumbColor = c.onAccent,
        checkedTrackColor = c.accent,
      ),
    )
  }
}
