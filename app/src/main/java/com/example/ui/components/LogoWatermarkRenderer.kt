package com.example.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.LogoPosition
import com.example.model.OverlayConfig
import com.example.overlay.LogoProvider

/**
 * Shared lightweight renderer for Logo + independent Custom Text Watermark.
 * Used identically in Camera viewfinder preview (`LiveLogoOverlay`) and Settings live preview
 * (`LogoCustomTextWatermarkSection`), matching `OverlayRenderer.drawLogoOverlay` for photos & videos.
 */
@Composable
fun LogoAndCustomTextWatermarkOverlay(
    config: OverlayConfig,
    modifier: Modifier = Modifier,
    logoTestTag: String = "camera_live_logo_overlay",
    textTestTag: String = "camera_live_logo_custom_text",
    maxLogoSizeDp: Int? = null
) {
    if (!config.showLogo && !config.logoCustomTextEnabled) return

    val context = LocalContext.current
    val density = LocalDensity.current
    val effectiveLogoDp = if (maxLogoSizeDp != null) {
        config.logoSizeDp.coerceIn(32, maxLogoSizeDp)
    } else {
        config.logoSizeDp.coerceIn(32, 140)
    }
    val targetWidthPx = with(density) { effectiveLogoDp.dp.roundToPx() }.coerceAtLeast(60)

    val logoBitmap = remember(
        config.showLogo,
        config.logoPreset,
        config.logoUri,
        config.logoShape,
        config.logoBorderWidthDp,
        config.logoBorderColorHex,
        config.logoCornerRadiusDp,
        targetWidthPx
    ) {
        if (config.showLogo) {
            LogoProvider.getProcessedLogo(context, config, targetWidthPx)
        } else {
            null
        }
    }

    val effectiveOverallAlign = remember(config.logoCustomTextOverallAlignment, config.logoPosition) {
        when (config.logoCustomTextOverallAlignment.trim().lowercase()) {
            "left" -> Alignment.Start
            "right" -> Alignment.End
            "center" -> Alignment.CenterHorizontally
            else -> when (config.logoPosition) {
                LogoPosition.TOP_LEFT, LogoPosition.BOTTOM_LEFT -> Alignment.Start
                LogoPosition.TOP_RIGHT, LogoPosition.BOTTOM_RIGHT, LogoPosition.ABOVE_TEXT -> Alignment.End
                LogoPosition.TOP_CENTER, LogoPosition.BOTTOM_CENTER, LogoPosition.CENTER -> Alignment.CenterHorizontally
            }
        }
    }

    val textBlockAlign = when (config.logoCustomTextAlignment.trim().lowercase()) {
        "left" -> Alignment.Start
        "right" -> Alignment.End
        else -> Alignment.CenterHorizontally
    }
    val columnHorizontalAlign = if (config.logoCustomTextOverallAlignment.equals("Auto", ignoreCase = true)) {
        textBlockAlign
    } else {
        effectiveOverallAlign
    }

    val spacingDp = config.logoCustomTextSpacingDp.coerceIn(0, 32).dp
    val positionMode = config.logoCustomTextPosition.trim().lowercase()

    val logoSlot: @Composable () -> Unit = {
        if (logoBitmap != null) {
            Image(
                bitmap = logoBitmap.asImageBitmap(),
                contentDescription = "Watermark Logo",
                modifier = Modifier
                    .alpha(config.logoOpacity.coerceIn(0.1f, 1f))
                    .testTag(logoTestTag)
            )
        }
    }

    val textSlot: @Composable () -> Unit = {
        if (config.logoCustomTextEnabled) {
            StyledCustomWatermarkText(
                config = config,
                textTestTag = textTestTag
            )
        }
    }

    when (positionMode) {
        "above" -> {
            Column(
                horizontalAlignment = columnHorizontalAlign,
                verticalArrangement = Arrangement.Center,
                modifier = modifier
            ) {
                textSlot()
                if (logoBitmap != null && config.logoCustomTextEnabled && config.logoCustomTextSpacingDp > 0) {
                    Spacer(modifier = Modifier.height(spacingDp))
                }
                logoSlot()
            }
        }
        "left" -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = modifier
            ) {
                textSlot()
                if (logoBitmap != null && config.logoCustomTextEnabled && config.logoCustomTextSpacingDp > 0) {
                    Spacer(modifier = Modifier.width(spacingDp))
                }
                logoSlot()
            }
        }
        "right" -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = modifier
            ) {
                logoSlot()
                if (logoBitmap != null && config.logoCustomTextEnabled && config.logoCustomTextSpacingDp > 0) {
                    Spacer(modifier = Modifier.width(spacingDp))
                }
                textSlot()
            }
        }
        else -> {
            // Default: Below logo
            Column(
                horizontalAlignment = columnHorizontalAlign,
                verticalArrangement = Arrangement.Center,
                modifier = modifier
            ) {
                logoSlot()
                if (logoBitmap != null && config.logoCustomTextEnabled && config.logoCustomTextSpacingDp > 0) {
                    Spacer(modifier = Modifier.height(spacingDp))
                }
                textSlot()
            }
        }
    }
}

@Composable
private fun StyledCustomWatermarkText(
    config: OverlayConfig,
    textTestTag: String
) {
    val density = LocalDensity.current
    val textOpacity = config.logoCustomTextOpacity.coerceIn(0.10f, 1.0f)
    val textColor = remember(config.logoCustomTextColorHex) {
        parseColorSafe(config.logoCustomTextColorHex, Color.White)
    }
    val borderColor = remember(config.logoCustomTextBorderColorHex) {
        parseColorSafe(config.logoCustomTextBorderColorHex, Color.Black)
    }
    val bgColor = remember(config.logoCustomTextBgColorHex) {
        parseColorSafe(config.logoCustomTextBgColorHex, Color.Black)
    }
    val shadowColor = remember(config.logoCustomTextShadowColorHex) {
        parseColorSafe(config.logoCustomTextShadowColorHex, Color.Black)
    }

    val fontWeight = remember(config.logoCustomTextWeight) {
        when {
            config.logoCustomTextWeight <= 450 -> FontWeight.Normal
            config.logoCustomTextWeight <= 550 -> FontWeight.Medium
            config.logoCustomTextWeight <= 650 -> FontWeight.SemiBold
            config.logoCustomTextWeight <= 750 -> FontWeight.Bold
            else -> FontWeight.ExtraBold
        }
    }
    val fontStyle = if (config.logoCustomTextItalic) FontStyle.Italic else FontStyle.Normal

    val composeFontFamily = remember(
        config.logoCustomTextFontFamily,
        config.logoCustomTextWeight,
        config.logoCustomTextItalic
    ) {
        val tf = LogoProvider.resolveCustomTextTypeface(
            fontFamily = config.logoCustomTextFontFamily,
            weight = config.logoCustomTextWeight,
            italic = config.logoCustomTextItalic
        )
        FontFamily(tf)
    }

    val textAlign = when (config.logoCustomTextAlignment.trim().lowercase()) {
        "left" -> TextAlign.Left
        "right" -> TextAlign.Right
        else -> TextAlign.Center
    }

    val fontSizeSp = config.logoCustomTextSizeSp.coerceIn(10f, 48f)
    val lineHeightSp = (fontSizeSp * config.logoCustomTextLineSpacingMultiplier.coerceIn(0.90f, 2.00f)).sp
    val letterSpacingEm = config.logoCustomTextLetterSpacingEm.coerceIn(-0.05f, 0.30f).em
    val effectiveBorderDp = config.effectiveLogoCustomTextBorderWidthDp()
    val strokeWidthPx = with(density) { (effectiveBorderDp * 1.4f).dp.toPx() }
    val isSquareJoin = config.logoCustomTextBorderJoinStyle.equals("Square", ignoreCase = true)

    val textShadow = if (config.logoCustomTextShadowEnabled && config.logoCustomTextShadowBlurDp > 0f) {
        Shadow(
            color = shadowColor.copy(
                alpha = (config.logoCustomTextShadowOpacity.coerceIn(0.05f, 1.0f) * textOpacity).coerceIn(0f, 1f)
            ),
            offset = Offset(0f, 1.5f),
            blurRadius = with(density) { config.logoCustomTextShadowBlurDp.coerceIn(0f, 16f).dp.toPx() }
        )
    } else {
        null
    }

    val bgModifier = if (config.logoCustomTextBgEnabled) {
        Modifier
            .background(
                color = bgColor.copy(alpha = config.logoCustomTextBgOpacity.coerceIn(0.05f, 1.0f)),
                shape = RoundedCornerShape(config.logoCustomTextBgCornerRadiusDp.coerceIn(0, 24).dp)
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
    } else {
        Modifier
    }

    val displayText = config.resolvedLogoCustomText()
    val baseStyle = TextStyle(
        fontSize = fontSizeSp.sp,
        lineHeight = lineHeightSp,
        letterSpacing = letterSpacingEm,
        fontWeight = fontWeight,
        fontStyle = fontStyle,
        fontFamily = composeFontFamily,
        textAlign = textAlign
    )

    Box(
        contentAlignment = when (textAlign) {
            TextAlign.Left -> Alignment.CenterStart
            TextAlign.Right -> Alignment.CenterEnd
            else -> Alignment.Center
        },
        modifier = bgModifier
    ) {
        if (effectiveBorderDp > 0f && strokeWidthPx > 0f) {
            Text(
                text = displayText,
                color = borderColor.copy(
                    alpha = (config.logoCustomTextBorderOpacity.coerceIn(0.10f, 1.0f) * textOpacity).coerceIn(0f, 1f)
                ),
                style = baseStyle.copy(
                    drawStyle = Stroke(
                        width = strokeWidthPx,
                        join = if (isSquareJoin) StrokeJoin.Miter else StrokeJoin.Round,
                        cap = if (isSquareJoin) StrokeCap.Square else StrokeCap.Round,
                        miter = 4f
                    )
                ),
                modifier = Modifier.clearAndSetSemantics { }
            )
        }
        Text(
            text = displayText,
            color = textColor.copy(alpha = textOpacity),
            style = baseStyle.copy(shadow = textShadow),
            modifier = Modifier.testTag(textTestTag)
        )
    }
}

private fun parseColorSafe(hex: String, fallback: Color): Color {
    return try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (_: Exception) {
        fallback
    }
}
