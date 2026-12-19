package com.example.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BorderStyle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.OverlayConfig
import com.example.overlay.DeviceFontOption
import com.example.overlay.LogoProvider
import com.example.ui.components.LogoAndCustomTextWatermarkOverlay
import com.example.ui.theme.CtecsTheme
import kotlin.math.roundToInt

/**
 * Independent Custom Text Watermark settings section placed directly under
 * existing Camera Watermark/Logo settings without modifying existing logo controls.
 *
 * All customisation groups use AMOLED-minimal expandable cards with live preview and
 * an isolated "Reset Text Style" button that never resets or alters logo preferences.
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

    val availableFonts = remember { LogoProvider.getAvailableCustomTextFonts() }
    val coreFonts = remember(availableFonts) { availableFonts.filter { it.isBuiltIn } }
    val extraDeviceFonts = remember(availableFonts) { availableFonts.filter { !it.isBuiltIn } }

    val weightOptions = remember {
        listOf(
            400 to "Normal",
            500 to "Medium",
            600 to "Semi-Bold",
            700 to "Bold",
            800 to "Extra-Bold"
        )
    }
    val alignmentOptions = remember { listOf("Left", "Center", "Right") }
    val overallAlignmentOptions = remember { listOf("Auto", "Left", "Center", "Right") }
    val positionOptions = remember { listOf("Below", "Above", "Left", "Right") }
    val borderStyleOptions = remember {
        listOf(
            "None" to "No Border",
            "Thin" to "Thin",
            "Medium" to "Medium",
            "Thick" to "Thick",
            "Custom" to "Custom"
        )
    }
    val joinStyleOptions = remember { listOf("Rounded", "Square") }

    val textColorPalette = remember {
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
    val surfaceColorPalette = remember {
        listOf(
            "#000000" to "Black",
            "#0F172A" to "Slate",
            "#1E3A8A" to "Navy",
            "#FFFFFF" to "White",
            "#FACC15" to "Yellow",
            "#EF4444" to "Red"
        )
    }

    // Expandable sections: Font & Appearance open by default for fast reach; advanced groups collapsible
    var fontSectionExpanded by rememberSaveable { mutableStateOf(true) }
    var deviceFontsDrawerOpen by rememberSaveable { mutableStateOf(false) }
    var appearanceExpanded by rememberSaveable { mutableStateOf(true) }
    var borderExpanded by rememberSaveable { mutableStateOf(false) }
    var backgroundShadowExpanded by rememberSaveable { mutableStateOf(false) }
    var positionExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(durationMillis = 180))
            .testTag("logo_custom_text_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Section header + isolated Reset Text Style button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "CUSTOM TEXT WATERMARK",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = primaryAccent,
                letterSpacing = 0.6.sp
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = c.secondarySurface,
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onUpdateConfig(config.resetCustomTextWatermarkOnly()) }
                    .testTag("reset_logo_custom_text_style_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = "Reset Text Style",
                        tint = primaryAccent,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Reset Text Style",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary
                    )
                }
            }
        }

        // Compact Live Watermark Preview (renders exact same shared renderer as Camera & OverlayRenderer)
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
                            colors = listOf(Color(0xFF0A0F1D), Color(0xFF172235))
                        )
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                if (config.showLogo || config.logoCustomTextEnabled) {
                    LogoAndCustomTextWatermarkOverlay(
                        config = config,
                        logoTestTag = "logo_custom_text_preview_logo",
                        textTestTag = "logo_custom_text_preview_text",
                        maxLogoSizeDp = 72
                    )
                } else {
                    Text(
                        text = "Logo & custom text both disabled",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                }
            }
        }

        // Enable / Disable Custom Text toggle (independent of logo)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Enable Custom Text",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
                Text(
                    text = "Independent of logo · default \"CTECS\"",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textMuted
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

        AnimatedVisibility(
            visible = config.logoCustomTextEnabled,
            enter = expandVertically(tween(180)) + fadeIn(tween(140)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // A. Text Content Input
                OutlinedTextField(
                    value = config.logoCustomText,
                    onValueChange = { updated ->
                        onUpdateConfig(config.copy(logoCustomText = updated.take(96)))
                    },
                    label = { Text("Custom Text", fontSize = 12.sp) },
                    placeholder = { Text(OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT, fontSize = 12.sp) },
                    supportingText = {
                        Text(
                            text = if (config.logoCustomText.isBlank()) {
                                "Blank defaults automatically to \"CTECS\""
                            } else {
                                "Applied live to Camera, Photos & Videos"
                            },
                            fontSize = 10.5.sp
                        )
                    },
                    maxLines = 3,
                    trailingIcon = if (config.logoCustomText.isNotEmpty() && config.logoCustomText != OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT) {
                        {
                            IconButton(
                                onClick = { onUpdateConfig(config.copy(logoCustomText = OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT)) },
                                modifier = Modifier.testTag("reset_logo_custom_text_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Restore default CTECS",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_logo_custom_text")
                )

                // B. Font Family – Device Fonts (with rendered font preview per option)
                ExpandableWatermarkGroup(
                    title = "Font Family",
                    summary = config.logoCustomTextFontFamily,
                    icon = Icons.Outlined.FontDownload,
                    expanded = fontSectionExpanded,
                    onToggle = { fontSectionExpanded = !fontSectionExpanded },
                    accent = primaryAccent,
                    headerTag = "watermark_section_font_family"
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        coreFonts.forEach { fontOpt ->
                            FontPreviewChip(
                                option = fontOpt,
                                selected = config.logoCustomTextFontFamily.equals(fontOpt.id, ignoreCase = true),
                                accent = primaryAccent,
                                accentContent = primaryAccentContent,
                                onClick = { onUpdateConfig(config.copy(logoCustomTextFontFamily = fontOpt.id)) }
                            )
                        }
                    }

                    if (extraDeviceFonts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.secondarySurface.copy(alpha = 0.6f))
                                .clickable { deviceFontsDrawerOpen = !deviceFontsDrawerOpen }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                                .testTag("watermark_device_fonts_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Device Fonts (${extraDeviceFonts.size})",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textSecondary
                            )
                            Icon(
                                imageVector = if (deviceFontsDrawerOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = primaryAccent,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        AnimatedVisibility(
                            visible = deviceFontsDrawerOpen,
                            enter = expandVertically(tween(160)) + fadeIn(tween(120)),
                            exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                extraDeviceFonts.forEach { fontOpt ->
                                    DeviceFontPreviewRow(
                                        option = fontOpt,
                                        previewSample = config.resolvedLogoCustomText().lines().firstOrNull().orEmpty().take(18),
                                        selected = config.logoCustomTextFontFamily.equals(fontOpt.id, ignoreCase = true),
                                        accent = primaryAccent,
                                        onClick = { onUpdateConfig(config.copy(logoCustomTextFontFamily = fontOpt.id)) }
                                    )
                                }
                            }
                        }
                    }
                }

                // C. Font Appearance & Independent Weight
                val activeWeightLabel = weightOptions.firstOrNull { it.first == config.logoCustomTextWeight }?.second ?: "Bold"
                ExpandableWatermarkGroup(
                    title = "Appearance & Weight",
                    summary = "${config.logoCustomTextSizeSp.roundToInt()}sp · $activeWeightLabel" +
                        if (config.logoCustomTextItalic) " · Italic" else "",
                    icon = Icons.Outlined.FormatColorText,
                    expanded = appearanceExpanded,
                    onToggle = { appearanceExpanded = !appearanceExpanded },
                    accent = primaryAccent,
                    headerTag = "watermark_section_appearance"
                ) {
                    // Text Alignment (compact quick selector at top of Appearance)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Alignment",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            alignmentOptions.forEach { alignOpt ->
                                CompactOptionPill(
                                    label = alignOpt,
                                    selected = config.logoCustomTextAlignment.equals(alignOpt, ignoreCase = true),
                                    accent = primaryAccent,
                                    accentContent = primaryAccentContent,
                                    onClick = { onUpdateConfig(config.copy(logoCustomTextAlignment = alignOpt)) },
                                    tag = "logo_custom_text_align_${alignOpt.lowercase()}"
                                )
                            }
                        }
                    }

                    // Independent Font Size (never alters weight)
                    CompactTextSliderRow(
                        title = "Font Size",
                        value = config.logoCustomTextSizeSp.coerceIn(10f, 48f),
                        valueRange = 10f..48f,
                        valueText = "${config.logoCustomTextSizeSp.roundToInt()} sp",
                        accent = primaryAccent,
                        onValueChange = { newSize ->
                            onUpdateConfig(config.copy(logoCustomTextSizeSp = newSize.roundToInt().toFloat()))
                        },
                        tag = "slider_logo_custom_text_size"
                    )

                    // Independent Font Weight
                    Text(
                        text = "Font Weight",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        weightOptions.forEach { (weightValue, label) ->
                            val chipWeight = when (weightValue) {
                                400 -> FontWeight.Normal
                                500 -> FontWeight.Medium
                                600 -> FontWeight.SemiBold
                                700 -> FontWeight.Bold
                                else -> FontWeight.ExtraBold
                            }
                            CompactOptionPill(
                                label = label,
                                selected = config.logoCustomTextWeight == weightValue,
                                accent = primaryAccent,
                                accentContent = primaryAccentContent,
                                fontWeight = chipWeight,
                                onClick = { onUpdateConfig(config.copy(logoCustomTextWeight = weightValue)) },
                                tag = "logo_custom_text_weight_$weightValue"
                            )
                        }
                    }

                    // Italic Toggle
                    CompactInlineSwitchRow(
                        label = "Italic Style",
                        checked = config.logoCustomTextItalic,
                        onCheckedChange = { onUpdateConfig(config.copy(logoCustomTextItalic = it)) },
                        accent = primaryAccent,
                        accentContent = primaryAccentContent,
                        tag = "switch_logo_custom_text_italic"
                    )

                    // Text Colour
                    ColorSwatchRow(
                        label = "Text Colour",
                        palette = textColorPalette,
                        selectedHex = config.logoCustomTextColorHex,
                        accent = primaryAccent,
                        tagPrefix = "logo_custom_text_color",
                        onSelect = { hex -> onUpdateConfig(config.copy(logoCustomTextColorHex = hex)) }
                    )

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

                    // Letter Spacing
                    CompactTextSliderRow(
                        title = "Letter Spacing",
                        value = config.logoCustomTextLetterSpacingEm.coerceIn(-0.05f, 0.30f),
                        valueRange = -0.05f..0.30f,
                        valueText = String.format("%+.2f em", config.logoCustomTextLetterSpacingEm),
                        accent = primaryAccent,
                        onValueChange = {
                            val snapped = (it * 100f).roundToInt() / 100f
                            onUpdateConfig(config.copy(logoCustomTextLetterSpacingEm = snapped))
                        },
                        tag = "slider_logo_custom_text_letter_spacing"
                    )

                    // Line Spacing
                    CompactTextSliderRow(
                        title = "Line Spacing",
                        value = config.logoCustomTextLineSpacingMultiplier.coerceIn(0.90f, 2.00f),
                        valueRange = 0.90f..2.00f,
                        valueText = String.format("%.2fx", config.logoCustomTextLineSpacingMultiplier),
                        accent = primaryAccent,
                        onValueChange = {
                            val snapped = (it * 20f).roundToInt() / 20f
                            onUpdateConfig(config.copy(logoCustomTextLineSpacingMultiplier = snapped))
                        },
                        tag = "slider_logo_custom_text_line_spacing"
                    )
                }

                // D. Text Border / Outline
                val borderSummary = if (!config.logoCustomTextBorderEnabled || config.effectiveLogoCustomTextBorderWidthDp() <= 0f) {
                    "None"
                } else {
                    "${config.logoCustomTextBorderStyle} · ${config.logoCustomTextBorderJoinStyle}"
                }
                ExpandableWatermarkGroup(
                    title = "Text Border / Outline",
                    summary = borderSummary,
                    icon = Icons.Outlined.BorderStyle,
                    expanded = borderExpanded,
                    onToggle = { borderExpanded = !borderExpanded },
                    accent = primaryAccent,
                    headerTag = "watermark_section_border"
                ) {
                    CompactInlineSwitchRow(
                        label = "Enable Text Outline",
                        checked = config.logoCustomTextBorderEnabled,
                        onCheckedChange = { enabled ->
                            val nextStyle = if (enabled && config.logoCustomTextBorderStyle.equals("None", true)) {
                                "Thin"
                            } else if (!enabled) {
                                "None"
                            } else {
                                config.logoCustomTextBorderStyle
                            }
                            onUpdateConfig(
                                config.copy(
                                    logoCustomTextBorderEnabled = enabled,
                                    logoCustomTextBorderStyle = nextStyle
                                )
                            )
                        },
                        accent = primaryAccent,
                        accentContent = primaryAccentContent,
                        tag = "switch_logo_custom_text_border_enabled"
                    )

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        borderStyleOptions.forEach { (styleId, label) ->
                            val isSelected = if (styleId == "None") {
                                !config.logoCustomTextBorderEnabled || config.logoCustomTextBorderStyle.equals("None", true)
                            } else {
                                config.logoCustomTextBorderEnabled && config.logoCustomTextBorderStyle.equals(styleId, true)
                            }
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    onUpdateConfig(
                                        config.copy(
                                            logoCustomTextBorderEnabled = styleId != "None",
                                            logoCustomTextBorderStyle = styleId
                                        )
                                    )
                                },
                                label = { Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("logo_custom_text_border_${styleId.lowercase()}")
                            )
                        }
                    }

                    if (config.logoCustomTextBorderEnabled && config.effectiveLogoCustomTextBorderWidthDp() > 0f) {
                        if (config.logoCustomTextBorderStyle.equals("Custom", ignoreCase = true)) {
                            CompactTextSliderRow(
                                title = "Custom Border Width",
                                value = config.logoCustomTextBorderWidthDp.coerceIn(0.5f, 8.0f),
                                valueRange = 0.5f..8.0f,
                                valueText = String.format("%.1f dp", config.logoCustomTextBorderWidthDp),
                                accent = primaryAccent,
                                onValueChange = {
                                    val snapped = (it * 2f).roundToInt() / 2f
                                    onUpdateConfig(config.copy(logoCustomTextBorderWidthDp = snapped))
                                },
                                tag = "slider_logo_custom_text_border_width"
                            )
                        }

                        ColorSwatchRow(
                            label = "Border Colour",
                            palette = surfaceColorPalette,
                            selectedHex = config.logoCustomTextBorderColorHex,
                            accent = primaryAccent,
                            tagPrefix = "logo_custom_text_border_color",
                            onSelect = { hex -> onUpdateConfig(config.copy(logoCustomTextBorderColorHex = hex)) }
                        )

                        CompactTextSliderRow(
                            title = "Border Opacity",
                            value = config.logoCustomTextBorderOpacity.coerceIn(0.10f, 1.0f),
                            valueRange = 0.10f..1.0f,
                            valueText = "${(config.logoCustomTextBorderOpacity * 100f).roundToInt()}%",
                            accent = primaryAccent,
                            onValueChange = { onUpdateConfig(config.copy(logoCustomTextBorderOpacity = it)) },
                            tag = "slider_logo_custom_text_border_opacity"
                        )

                        Text(
                            text = "Outline Style",
                            style = MaterialTheme.typography.labelSmall,
                            color = c.textSecondary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            joinStyleOptions.forEach { joinOpt ->
                                FilterChip(
                                    selected = config.logoCustomTextBorderJoinStyle.equals(joinOpt, ignoreCase = true),
                                    onClick = { onUpdateConfig(config.copy(logoCustomTextBorderJoinStyle = joinOpt)) },
                                    label = { Text(joinOpt, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                                    border = null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = primaryAccent,
                                        selectedLabelColor = primaryAccentContent,
                                        containerColor = c.secondarySurface,
                                        labelColor = c.textSecondary
                                    ),
                                    modifier = Modifier.testTag("logo_custom_text_border_join_${joinOpt.lowercase()}")
                                )
                            }
                        }
                    }
                }

                // E. Text Background & Shadow Effects
                val bgShadowSummary = buildString {
                    append(if (config.logoCustomTextBgEnabled) "Solid" else "Transparent")
                    append(" · ")
                    append(if (config.logoCustomTextShadowEnabled) "Shadow On" else "No Shadow")
                }
                ExpandableWatermarkGroup(
                    title = "Background & Shadow",
                    summary = bgShadowSummary,
                    icon = Icons.Outlined.Layers,
                    expanded = backgroundShadowExpanded,
                    onToggle = { backgroundShadowExpanded = !backgroundShadowExpanded },
                    accent = primaryAccent,
                    headerTag = "watermark_section_bg_shadow"
                ) {
                    Text(
                        text = "Text Background",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = !config.logoCustomTextBgEnabled,
                            onClick = { onUpdateConfig(config.copy(logoCustomTextBgEnabled = false)) },
                            label = { Text("Transparent", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = primaryAccent,
                                selectedLabelColor = primaryAccentContent,
                                containerColor = c.secondarySurface,
                                labelColor = c.textSecondary
                            ),
                            modifier = Modifier.testTag("logo_custom_text_bg_transparent")
                        )
                        FilterChip(
                            selected = config.logoCustomTextBgEnabled,
                            onClick = { onUpdateConfig(config.copy(logoCustomTextBgEnabled = true)) },
                            label = { Text("Solid", fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = primaryAccent,
                                selectedLabelColor = primaryAccentContent,
                                containerColor = c.secondarySurface,
                                labelColor = c.textSecondary
                            ),
                            modifier = Modifier.testTag("logo_custom_text_bg_solid")
                        )
                    }

                    if (config.logoCustomTextBgEnabled) {
                        ColorSwatchRow(
                            label = "Background Colour",
                            palette = surfaceColorPalette,
                            selectedHex = config.logoCustomTextBgColorHex,
                            accent = primaryAccent,
                            tagPrefix = "logo_custom_text_bg_color",
                            onSelect = { hex -> onUpdateConfig(config.copy(logoCustomTextBgColorHex = hex)) }
                        )
                        CompactTextSliderRow(
                            title = "Background Opacity",
                            value = config.logoCustomTextBgOpacity.coerceIn(0.05f, 1.0f),
                            valueRange = 0.05f..1.0f,
                            valueText = "${(config.logoCustomTextBgOpacity * 100f).roundToInt()}%",
                            accent = primaryAccent,
                            onValueChange = { onUpdateConfig(config.copy(logoCustomTextBgOpacity = it)) },
                            tag = "slider_logo_custom_text_bg_opacity"
                        )
                        CompactTextSliderRow(
                            title = "Rounded Corners",
                            value = config.logoCustomTextBgCornerRadiusDp.coerceIn(0, 24).toFloat(),
                            valueRange = 0f..24f,
                            valueText = "${config.logoCustomTextBgCornerRadiusDp} dp",
                            accent = primaryAccent,
                            onValueChange = { onUpdateConfig(config.copy(logoCustomTextBgCornerRadiusDp = it.roundToInt())) },
                            tag = "slider_logo_custom_text_bg_radius"
                        )
                    }

                    HorizontalDivider(
                        color = c.subtleSeparator,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )

                    CompactInlineSwitchRow(
                        label = "Text Shadow",
                        checked = config.logoCustomTextShadowEnabled,
                        onCheckedChange = { onUpdateConfig(config.copy(logoCustomTextShadowEnabled = it)) },
                        accent = primaryAccent,
                        accentContent = primaryAccentContent,
                        tag = "switch_logo_custom_text_shadow_enabled"
                    )

                    if (config.logoCustomTextShadowEnabled) {
                        ColorSwatchRow(
                            label = "Shadow Colour",
                            palette = surfaceColorPalette,
                            selectedHex = config.logoCustomTextShadowColorHex,
                            accent = primaryAccent,
                            tagPrefix = "logo_custom_text_shadow_color",
                            onSelect = { hex -> onUpdateConfig(config.copy(logoCustomTextShadowColorHex = hex)) }
                        )
                        CompactTextSliderRow(
                            title = "Shadow Blur",
                            value = config.logoCustomTextShadowBlurDp.coerceIn(0f, 16f),
                            valueRange = 0f..16f,
                            valueText = String.format("%.1f dp", config.logoCustomTextShadowBlurDp),
                            accent = primaryAccent,
                            onValueChange = {
                                val snapped = (it * 2f).roundToInt() / 2f
                                onUpdateConfig(config.copy(logoCustomTextShadowBlurDp = snapped))
                            },
                            tag = "slider_logo_custom_text_shadow_blur"
                        )
                        CompactTextSliderRow(
                            title = "Shadow Opacity",
                            value = config.logoCustomTextShadowOpacity.coerceIn(0.05f, 1.0f),
                            valueRange = 0.05f..1.0f,
                            valueText = "${(config.logoCustomTextShadowOpacity * 100f).roundToInt()}%",
                            accent = primaryAccent,
                            onValueChange = { onUpdateConfig(config.copy(logoCustomTextShadowOpacity = it)) },
                            tag = "slider_logo_custom_text_shadow_opacity"
                        )
                    }
                }

                // F. Position & Spacing
                ExpandableWatermarkGroup(
                    title = "Position & Spacing",
                    summary = "${config.logoCustomTextPosition} · ${config.logoCustomTextSpacingDp} dp · ${config.logoCustomTextOverallAlignment}",
                    icon = Icons.Outlined.OpenWith,
                    expanded = positionExpanded,
                    onToggle = { positionExpanded = !positionExpanded },
                    accent = primaryAccent,
                    headerTag = "watermark_section_position"
                ) {
                    Text(
                        text = "Text Position Relative to Logo",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        positionOptions.forEach { posOpt ->
                            FilterChip(
                                selected = config.logoCustomTextPosition.equals(posOpt, ignoreCase = true),
                                onClick = { onUpdateConfig(config.copy(logoCustomTextPosition = posOpt)) },
                                label = { Text(posOpt, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("logo_custom_text_position_${posOpt.lowercase()}")
                            )
                        }
                    }

                    CompactTextSliderRow(
                        title = "Distance from Logo",
                        value = config.logoCustomTextSpacingDp.coerceIn(0, 32).toFloat(),
                        valueRange = 0f..32f,
                        valueText = "${config.logoCustomTextSpacingDp} dp",
                        accent = primaryAccent,
                        onValueChange = { onUpdateConfig(config.copy(logoCustomTextSpacingDp = it.roundToInt())) },
                        tag = "slider_logo_custom_text_spacing"
                    )

                    Text(
                        text = "Overall Watermark Alignment",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textSecondary,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        overallAlignmentOptions.forEach { alignOpt ->
                            FilterChip(
                                selected = config.logoCustomTextOverallAlignment.equals(alignOpt, ignoreCase = true),
                                onClick = { onUpdateConfig(config.copy(logoCustomTextOverallAlignment = alignOpt)) },
                                label = { Text(alignOpt, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("logo_custom_text_overall_align_${alignOpt.lowercase()}")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpandableWatermarkGroup(
    title: String,
    summary: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
    accent: Color,
    headerTag: String,
    content: @Composable () -> Unit
) {
    val c = CtecsTheme.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.subtleSeparator),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 10.dp, vertical = 9.dp)
                    .testTag(headerTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = title,
                        color = c.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = summary,
                        color = c.textMuted,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(160)) + fadeIn(tween(120)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    HorizontalDivider(color = c.subtleSeparator)
                    content()
                }
            }
        }
    }
}

@Composable
private fun CompactOptionPill(
    label: String,
    selected: Boolean,
    accent: Color,
    accentContent: Color,
    onClick: () -> Unit,
    tag: String,
    fontWeight: FontWeight = FontWeight.SemiBold,
    fontFamily: FontFamily? = null
) {
    val c = CtecsTheme.colors
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) accent else c.secondarySurface,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
    ) {
        Text(
            text = label,
            color = if (selected) accentContent else c.textSecondary,
            fontSize = 10.5.sp,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun FontPreviewChip(
    option: DeviceFontOption,
    selected: Boolean,
    accent: Color,
    accentContent: Color,
    onClick: () -> Unit
) {
    val previewFamily = remember(option.id) {
        FontFamily(LogoProvider.resolveCustomTextTypeface(option.id, weight = 500, italic = false))
    }
    CompactOptionPill(
        label = option.displayName,
        selected = selected,
        accent = accent,
        accentContent = accentContent,
        onClick = onClick,
        fontWeight = FontWeight.Medium,
        fontFamily = previewFamily,
        tag = "logo_custom_text_font_${option.id.lowercase().replace(" ", "_")}"
    )
}

@Composable
private fun DeviceFontPreviewRow(
    option: DeviceFontOption,
    previewSample: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    val previewFamily = remember(option.id) {
        FontFamily(LogoProvider.resolveCustomTextTypeface(option.id, weight = 500, italic = false))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accent.copy(alpha = 0.14f) else c.secondarySurface.copy(alpha = 0.5f))
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) accent else c.subtleSeparator,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .testTag("logo_custom_text_font_${option.id.lowercase().replace(" ", "_")}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = option.displayName,
            color = if (selected) accent else c.textPrimary,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = previewSample.ifBlank { OverlayConfig.DEFAULT_LOGO_CUSTOM_TEXT },
            color = c.textSecondary,
            fontSize = 12.sp,
            fontFamily = previewFamily,
            maxLines = 1
        )
    }
}

@Composable
private fun CompactInlineSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accent: Color,
    accentContent: Color,
    tag: String
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = accentContent,
                checkedTrackColor = accent
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun ColorSwatchRow(
    label: String,
    palette: List<Pair<String, String>>,
    selectedHex: String,
    accent: Color,
    tagPrefix: String,
    onSelect: (String) -> Unit
) {
    val c = CtecsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = c.textSecondary,
            fontWeight = FontWeight.SemiBold
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 1.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            palette.forEach { (hex, name) ->
                val swatchColor = remember(hex) { Color(android.graphics.Color.parseColor(hex)) }
                val isSelected = selectedHex.equals(hex, ignoreCase = true)
                val checkTint = if (hex.equals("#FFFFFF", true) || hex.equals("#FACC15", true)) Color.Black else Color.White
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(
                            width = if (isSelected) 2.2.dp else 1.dp,
                            color = if (isSelected) accent else c.subtleSeparator,
                            shape = CircleShape
                        )
                        .clickable { onSelect(hex) }
                        .testTag("${tagPrefix}_${name.lowercase().replace(" ", "_")}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "$name selected",
                            tint = checkTint,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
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
    val c = CtecsTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = c.textSecondary,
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
