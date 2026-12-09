package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.OverlayConfig
import com.example.overlay.LogoProvider
import com.example.ui.theme.CtecsTheme
import kotlin.math.roundToInt

/**
 * Independent Custom Text Watermark settings section placed directly under
 * existing Camera Watermark/Logo settings without modifying existing logo controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogoCustomTextWatermarkSection(
    config: OverlayConfig,
    primaryAccent: Color,
    primaryAccentContent: Color,
    onUpdateConfig: (OverlayConfig) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current

    val fontOptions = remember {
        listOf("Default", "Sans Serif", "Serif", "Monospace", "Condensed", "Cursive")
    }
    val alignmentOptions = remember {
        listOf("Left", "Center", "Right")
    }
    val colorPalette = remember {
        listOf(
            "#FFFFFF" to "White",
            "#FACC15" to "Yellow",
            "#38BDF8" to "Sky Blue",
            "#22C55E" to "Green",
            "#F97316" to "Orange",
            "#EF4444" to "Red",
            "#000000" to "Black"
        )
    }

    val previewLogoSizeDp = config.logoSizeDp.coerceIn(36, 96)
    val previewLogoPx = with(density) { previewLogoSizeDp.dp.roundToPx() }.coerceAtLeast(64)
    val previewLogoBitmap = remember(
        config.showLogo,
        config.logoPreset,
        config.logoUri,
        config.logoShape,
        config.logoBorderWidthDp,
        config.logoBorderColorHex,
        config.logoCornerRadiusDp,
        previewLogoPx
    ) {
        if (config.showLogo) {
            LogoProvider.getProcessedLogo(context, config, previewLogoPx)
        } else {
            null
        }
    }

    val textColor = remember(config.logoCustomTextColorHex) {
        try {
            Color(android.graphics.Color.parseColor(config.logoCustomTextColorHex))
        } catch (_: Exception) {
            Color.White
        }
    }
    val previewFontFamily = remember(config.logoCustomTextFontFamily) {
        when (config.logoCustomTextFontFamily.trim().lowercase()) {
            "serif" -> FontFamily.Serif
            "monospace" -> FontFamily.Monospace
            "sans serif", "sans-serif" -> FontFamily.SansSerif
            "cursive" -> FontFamily.Cursive
            "condensed" -> FontFamily(LogoProvider.resolveCustomTextTypeface("Condensed"))
            else -> FontFamily.Default
        }
    }
    val previewHorizAlign = when (config.logoCustomTextAlignment.trim().lowercase()) {
        "left" -> Alignment.Start
        "right" -> Alignment.End
        else -> Alignment.CenterHorizontally
    }
    val previewTextAlign = when (config.logoCustomTextAlignment.trim().lowercase()) {
        "left" -> TextAlign.Left
        "right" -> TextAlign.Right
        else -> TextAlign.Center
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("logo_custom_text_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "CUSTOM TEXT WATERMARK (BELOW LOGO)",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = primaryAccent
        )

        // Live preview of logo + custom text below logo
        Surface(
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, c.subtleSeparator),
            color = Color.Transparent,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("logo_custom_text_live_preview")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                        )
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = previewHorizAlign,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (config.showLogo && previewLogoBitmap != null) {
                        Image(
                            bitmap = previewLogoBitmap.asImageBitmap(),
                            contentDescription = "Watermark Logo Preview",
                            modifier = Modifier
                                .alpha(config.logoOpacity.coerceIn(0.1f, 1f))
                                .testTag("logo_custom_text_preview_logo")
                        )
                    }
                    if (config.logoCustomTextEnabled) {
                        if (config.showLogo && previewLogoBitmap != null && config.logoCustomTextSpacingDp > 0) {
                            Spacer(modifier = Modifier.height(config.logoCustomTextSpacingDp.coerceIn(0, 24).dp))
                        }
                        Text(
                            text = config.resolvedLogoCustomText(),
                            color = textColor.copy(alpha = config.logoCustomTextOpacity.coerceIn(0.10f, 1.0f)),
                            fontSize = config.logoCustomTextSizeSp.coerceIn(10f, 36f).sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = previewFontFamily,
                            textAlign = previewTextAlign,
                            style = TextStyle(
                                shadow = Shadow(
                                    color = Color.Black.copy(alpha = 0.72f * config.logoCustomTextOpacity.coerceIn(0.10f, 1.0f)),
                                    offset = Offset(0f, 1.5f),
                                    blurRadius = 4f
                                )
                            ),
                            modifier = Modifier.testTag("logo_custom_text_preview_text")
                        )
                    }
                    if (!config.showLogo && !config.logoCustomTextEnabled) {
                        Text(
                            text = "Logo & custom text both disabled",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.6f)
                        )
                    }
                }
            }
        }

        // Enable / Disable Custom Text toggle (independent of logo)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Enable Custom Text",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Independent of logo · default \"CTECS\"",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = config.logoCustomTextEnabled,
                onCheckedChange = { enabled ->
                    onUpdateConfig(config.copy(logoCustomTextEnabled = enabled))
                },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = primaryAccentContent,
                    checkedTrackColor = primaryAccent
                ),
                modifier = Modifier.testTag("switch_logo_custom_text_enabled")
            )
        }

        if (config.logoCustomTextEnabled) {
            // Custom Text Input
            OutlinedTextField(
                value = config.logoCustomText,
                onValueChange = { updated ->
                    onUpdateConfig(config.copy(logoCustomText = updated.take(64)))
                },
                label = { Text("Custom Text") },
                placeholder = { Text(OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT) },
                supportingText = {
                    Text(
                        text = if (config.logoCustomText.isBlank()) {
                            "Blank input defaults automatically to \"CTECS\""
                        } else {
                            "Displayed below logo on photos & videos"
                        },
                        fontSize = 11.sp
                    )
                },
                singleLine = true,
                trailingIcon = if (config.logoCustomText.isNotEmpty() && config.logoCustomText != OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT) {
                    {
                        IconButton(
                            onClick = { onUpdateConfig(config.copy(logoCustomText = OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT)) },
                            modifier = Modifier.testTag("reset_logo_custom_text_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Reset to default CTECS",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_logo_custom_text")
            )

            // Font Family
            Text(
                text = "Font Family",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                fontOptions.forEach { family ->
                    FilterChip(
                        selected = config.logoCustomTextFontFamily.equals(family, ignoreCase = true),
                        onClick = { onUpdateConfig(config.copy(logoCustomTextFontFamily = family)) },
                        label = { Text(family, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = primaryAccent,
                            selectedLabelColor = primaryAccentContent,
                            containerColor = c.secondarySurface,
                            labelColor = c.textSecondary
                        ),
                        modifier = Modifier.testTag("logo_custom_text_font_${family.lowercase().replace(" ", "_")}")
                    )
                }
            }

            // Font Size
            CompactTextSliderRow(
                title = "Font Size",
                value = config.logoCustomTextSizeSp.coerceIn(10f, 36f),
                valueRange = 10f..36f,
                valueText = "${config.logoCustomTextSizeSp.roundToInt()} sp",
                accent = primaryAccent,
                onValueChange = { onUpdateConfig(config.copy(logoCustomTextSizeSp = it.roundToInt().toFloat())) },
                tag = "slider_logo_custom_text_size"
            )

            // Text Colour
            Text(
                text = "Text Colour",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                colorPalette.forEach { (hex, label) ->
                    val swatchColor = remember(hex) { Color(android.graphics.Color.parseColor(hex)) }
                    val isSelected = config.logoCustomTextColorHex.equals(hex, ignoreCase = true)
                    val checkTint = if (hex.equals("#FFFFFF", true) || hex.equals("#FACC15", true)) Color.Black else Color.White
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) primaryAccent else c.subtleSeparator,
                                shape = CircleShape
                            )
                            .clickable { onUpdateConfig(config.copy(logoCustomTextColorHex = hex)) }
                            .testTag("logo_custom_text_color_${label.lowercase().replace(" ", "_")}"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "$label selected",
                                tint = checkTint,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Text Opacity
            CompactTextSliderRow(
                title = "Text Opacity",
                value = config.logoCustomTextOpacity.coerceIn(0.10f, 1.0f),
                valueRange = 0.10f..1.0f,
                valueText = "${(config.logoCustomTextOpacity * 100f).roundToInt()}%",
                accent = primaryAccent,
                onValueChange = { onUpdateConfig(config.copy(logoCustomTextOpacity = it)) },
                tag = "slider_logo_custom_text_opacity"
            )

            // Text Alignment
            Text(
                text = "Text Alignment",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                alignmentOptions.forEach { alignOpt ->
                    FilterChip(
                        selected = config.logoCustomTextAlignment.equals(alignOpt, ignoreCase = true),
                        onClick = { onUpdateConfig(config.copy(logoCustomTextAlignment = alignOpt)) },
                        label = { Text(alignOpt, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = primaryAccent,
                            selectedLabelColor = primaryAccentContent,
                            containerColor = c.secondarySurface,
                            labelColor = c.textSecondary
                        ),
                        modifier = Modifier.testTag("logo_custom_text_align_${alignOpt.lowercase()}")
                    )
                }
            }

            // Spacing Below Logo
            CompactTextSliderRow(
                title = "Spacing Below Logo",
                value = config.logoCustomTextSpacingDp.coerceIn(0, 24).toFloat(),
                valueRange = 0f..24f,
                valueText = "${config.logoCustomTextSpacingDp} dp",
                accent = primaryAccent,
                onValueChange = { onUpdateConfig(config.copy(logoCustomTextSpacingDp = it.roundToInt())) },
                tag = "slider_logo_custom_text_spacing"
            )
        }
    }
}

@Composable
private fun CompactTextSliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    accent: Color,
    onValueChange: (Float) -> Unit,
    tag: String
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
        )
    }
}
