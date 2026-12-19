package com.example.ui.weather

import androidx.compose.animation.AnimatedVisibility
import com.example.ui.guide.guideAnchor
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ActualSiteMeasurements
import com.example.model.SurfaceMoistureCondition
import com.example.morth.MorthWorkActivity
import com.example.morth.RainAdvisorySummary
import com.example.morth.RevisionApplicabilityResult
import com.example.morth.WeatherActivityCaution
import com.example.morth.WorkCautionStatus
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import java.util.Locale

/**
 * Compact Rain Advisory Card rendered on the Weather Page whenever rainfall is active or forecasted.
 * Strictly separates forecast probability ("RAIN EXPECTED – 84%") from confirmed active rainfall.
 */
@Composable
fun WeatherRainAdvisoryCard(
    advisory: RainAdvisorySummary,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val tone = if (advisory.isActiveRainfall) c.error else c.accent
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val borderColor = tone.copy(alpha = if (isDark) 0.42f else 0.32f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(0.85.dp, borderColor, RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 9.dp)
            .testTag("weather_rain_advisory_card"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WaterDrop,
                    contentDescription = null,
                    tint = tone,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = advisory.headline,
                    color = tone,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("weather_rain_advisory_headline")
                )
            }

            Text(
                text = if (advisory.isActiveRainfall) "ACTIVE" else "FORECAST",
                color = tone,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(tone.copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        // Compact telemetry row: Expected Rainfall, Probability, Time, Duration
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RainMiniStat(
                label = "Rain",
                value = String.format(Locale.US, "%.1f mm", advisory.expectedRainfallMm)
            )
            RainMiniStat(
                label = "Prob",
                value = "${advisory.probabilityPercent}%"
            )
            RainMiniStat(
                label = "Time",
                value = advisory.expectedTimeLabel,
                modifier = Modifier.weight(1f)
            )
            advisory.durationLabel?.let { dur ->
                RainMiniStat(label = "Duration", value = dur)
            }
        }

        Text(
            text = advisory.workCaution,
            color = c.textPrimary,
            fontSize = 11.sp,
            lineHeight = 14.5.sp,
            modifier = Modifier.testTag("weather_rain_advisory_caution")
        )

        Text(
            text = advisory.morthReference,
            color = c.textMuted,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RainMiniStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(modifier = modifier) {
        Text(
            text = label,
            color = c.textMuted,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
        Text(
            text = value,
            color = c.textPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact Activity-based Work Cautions section powered by the central [com.example.morth.MorthComplianceEngine].
 *
 * Covers BC Laying, DBM Laying, Tack Coat, Prime Coat, Milling, Glass Grid, Road Marking,
 * Kerb Painting, and Shoulder Work. Each item taps to expand full MoRTH technical details.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeatherActivityCautionsSection(
    cautions: List<WeatherActivityCaution>,
    siteMeasurements: ActualSiteMeasurements,
    onUpdateSiteMeasurements: (ActualSiteMeasurements) -> Unit,
    revisionApplicability: RevisionApplicabilityResult,
    onConfirmSixthRevision: (() -> Unit)?,
    shouldAnimate: Boolean,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val subtleBorder = if (isDark) Color(0xFF1A2230) else c.subtleSeparator

    var expandedActivity by remember { mutableStateOf<MorthWorkActivity?>(null) }
    var showSiteCheckEditor by remember { mutableStateOf(false) }
    var surfaceTempInput by remember(siteMeasurements.pavementSurfaceTempC) {
        mutableStateOf(siteMeasurements.pavementSurfaceTempC?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(0.75.dp, subtleBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("weather_activity_cautions_section")
            .guideAnchor("weather_morth_card"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Header row: Section title + MoRTH Revision badge + Site Temp quick check button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Work Cautions",
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = revisionApplicability.statusBadge,
                    color = c.accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("weather_morth_revision_badge")
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.accent.copy(alpha = if (isDark) 0.14f else 0.10f))
                    .clickable { showSiteCheckEditor = !showSiteCheckEditor }
                    .padding(horizontal = 7.dp, vertical = 4.dp)
                    .testTag("weather_site_check_toggle")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Thermostat,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = siteMeasurements.pavementSurfaceTempC?.let {
                        String.format(Locale.US, "Surf %.0f°C", it)
                    } ?: "Site Temp",
                    color = c.accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Non-silent MoRTH Circular No. 407.29 (29 Oct 2026 / NH Effective 1 Jan 2027) Confirmation Strip
        if (revisionApplicability.requiresAuthorisedConfirmation) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.warning.copy(alpha = if (isDark) 0.12f else 0.09f))
                    .border(0.75.dp, c.warning.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("weather_morth_sixth_rev_prompt"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GppMaybe,
                        contentDescription = null,
                        tint = c.warning,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = revisionApplicability.advisoryTitle,
                        color = c.warning,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = revisionApplicability.advisoryMessage,
                    color = c.textSecondary,
                    fontSize = 9.5.sp,
                    lineHeight = 13.sp
                )
                if (onConfirmSixthRevision != null) {
                    Text(
                        text = "Confirm 6th Revision Adoption",
                        color = c.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(c.accent.copy(alpha = 0.14f))
                            .clickable(onClick = onConfirmSixthRevision)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("weather_confirm_sixth_rev_button")
                    )
                }
            }
        }

        // Compact inline Site Measurement Editor (actual pavement surface temp + surface moisture)
        AnimatedVisibility(
            visible = showSiteCheckEditor,
            enter = expandVertically(tween(if (shouldAnimate) 180 else 0)) + fadeIn(),
            exit = shrinkVertically(tween(if (shouldAnimate) 150 else 0)) + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) Color(0xFF0A0E14) else c.elevatedSurface)
                    .border(0.6.dp, subtleBorder, RoundedCornerShape(10.dp))
                    .padding(8.dp)
                    .testTag("weather_site_check_editor"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Actual Site Verification (Air temp ≠ Pavement surface temp)",
                    color = c.textSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Surface °C:",
                        color = c.textPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    BasicTextField(
                        value = surfaceTempInput,
                        onValueChange = { raw ->
                            val clean = raw.filter { it.isDigit() || it == '.' || it == '-' }.take(5)
                            surfaceTempInput = clean
                            val parsed = clean.toDoubleOrNull()
                            onUpdateSiteMeasurements(
                                siteMeasurements.copy(
                                    pavementSurfaceTempC = parsed,
                                    measuredAtMs = System.currentTimeMillis()
                                )
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .width(64.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (isDark) Color(0xFF111827) else Color.White)
                            .border(0.75.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("weather_surface_temp_input")
                    )

                    if (siteMeasurements.pavementSurfaceTempC != null) {
                        Text(
                            text = "Clear",
                            color = c.textMuted,
                            fontSize = 9.5.sp,
                            modifier = Modifier
                                .clickable {
                                    surfaceTempInput = ""
                                    onUpdateSiteMeasurements(siteMeasurements.copy(pavementSurfaceTempC = null))
                                }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val moistureOptions = listOf(
                        SurfaceMoistureCondition.DRY to "Dry",
                        SurfaceMoistureCondition.DAMP to "Damp",
                        SurfaceMoistureCondition.STANDING_WATER to "Standing Water",
                        SurfaceMoistureCondition.UNKNOWN to "Unverified"
                    )
                    moistureOptions.forEach { (cond, label) ->
                        val active = siteMeasurements.baseMoistureCondition == cond
                        val chipColor = when {
                            !active -> c.textMuted
                            cond == SurfaceMoistureCondition.DRY -> c.success
                            cond == SurfaceMoistureCondition.DAMP -> c.warning
                            cond == SurfaceMoistureCondition.STANDING_WATER -> c.error
                            else -> c.accent
                        }
                        Text(
                            text = label,
                            color = if (active) chipColor else c.textSecondary,
                            fontSize = 9.5.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(chipColor.copy(alpha = if (active) 0.18f else 0.07f))
                                .clickable {
                                    onUpdateSiteMeasurements(
                                        siteMeasurements.copy(
                                            baseMoistureCondition = cond,
                                            hasStandingWater = cond == SurfaceMoistureCondition.STANDING_WATER,
                                            measuredAtMs = System.currentTimeMillis()
                                        )
                                    )
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }

        // Activity Caution List (ultra-compact: top 3 by default, 1-tap toggle for all 9 activities)
        var showAllActivities by remember { mutableStateOf(false) }
        val visibleCautions = if (showAllActivities || cautions.size <= 3) cautions else cautions.take(3)

        Column(modifier = Modifier.fillMaxWidth()) {
            visibleCautions.forEachIndexed { idx, caution ->
                val isExpanded = expandedActivity == caution.activity
                WeatherActivityCautionRow(
                    caution = caution,
                    isExpanded = isExpanded,
                    shouldAnimate = shouldAnimate,
                    onClick = {
                        expandedActivity = if (isExpanded) null else caution.activity
                    }
                )
                if (idx < visibleCautions.lastIndex) {
                    SmartFadeDivider()
                }
            }
            if (cautions.size > 3) {
                SmartFadeDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAllActivities = !showAllActivities }
                        .padding(top = 6.dp, bottom = 2.dp)
                        .testTag("weather_cautions_toggle_all"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (showAllActivities) "Show fewer activities" else "Show all ${cautions.size} highway activities",
                        color = c.accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun WeatherActivityCautionRow(
    caution: WeatherActivityCaution,
    isExpanded: Boolean,
    shouldAnimate: Boolean,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val statusColor = when (caution.status) {
        WorkCautionStatus.RECOMMENDED -> c.success
        WorkCautionStatus.CAUTION -> c.warning
        WorkCautionStatus.NOT_RECOMMENDED -> c.error
    }
    val chevronRot by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(if (shouldAnimate) 180 else 0),
        label = "caution_chevron_${caution.activity.name}"
    )
    val key = caution.activity.name.lowercase(Locale.US)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(if (shouldAnimate) 180 else 0))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp)
            .testTag("weather_caution_row_$key")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(statusColor)
            )
            Text(
                text = caution.activity.displayName,
                color = c.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = caution.status.badgeLabel,
                color = statusColor,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.3.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(statusColor.copy(alpha = if (isDark) 0.16f else 0.11f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = "Expand technical details",
                tint = c.textMuted,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(chevronRot)
            )
        }

        Spacer(Modifier.height(3.dp))

        Text(
            text = caution.shortCaution,
            color = c.textSecondary,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            maxLines = if (isExpanded) 4 else 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = caution.applicableReference.compactCitation,
                color = c.textMuted,
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (caution.siteMeasurementFlag != null) {
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "SITE CHECK",
                    color = c.warning,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Expandable Compact Technical Details Panel
        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(if (shouldAnimate) 180 else 0)) + fadeIn(),
            exit = shrinkVertically(tween(if (shouldAnimate) 150 else 0)) + fadeOut()
        ) {
            val ref = caution.applicableReference
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) Color(0xFF0A0F18) else c.elevatedSurface)
                    .border(0.6.dp, if (isDark) Color(0xFF1D293B) else c.subtleSeparator, RoundedCornerShape(10.dp))
                    .padding(horizontal = 9.dp, vertical = 7.dp)
                    .testTag("weather_caution_details_$key"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Transparency flags when unverified or site measurement missing
                caution.referenceVerificationFlag?.let { flag ->
                    Text(
                        text = flag,
                        color = c.error,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.error.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                caution.siteMeasurementFlag?.let { flag ->
                    Text(
                        text = flag,
                        color = c.warning,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.warning.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }

                CautionDetailLine(label = "Activity", value = caution.activity.displayName)
                CautionDetailLine(label = "Weather", value = caution.weatherConditionSummary)
                CautionDetailLine(label = "Site Verification", value = caution.requiredSiteVerification)
                CautionDetailLine(
                    label = "MoRTH Revision",
                    value = "${ref.revisionAndPublicationDate} (Effective: ${ref.effectiveDate})"
                )
                CautionDetailLine(
                    label = "Clause / Table",
                    value = "${ref.sectionClauseNumber} · ${ref.tableNumber}"
                )
                CautionDetailLine(label = "Technical Limit", value = ref.technicalLimit)
                CautionDetailLine(label = "Recommended Action", value = caution.recommendedSiteAction)
                CautionDetailLine(label = "Circular / Source", value = "${ref.amendmentCircularDetails} · ${ref.officialDocumentSource}")
            }
        }
    }
}

@Composable
private fun CautionDetailLine(label: String, value: String) {
    val c = CtecsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(0.5.dp)) {
        Text(
            text = label.uppercase(Locale.US),
            color = c.accent,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp
        )
        Text(
            text = value,
            color = c.textPrimary,
            fontSize = 10.sp,
            lineHeight = 13.5.sp
        )
    }
}
