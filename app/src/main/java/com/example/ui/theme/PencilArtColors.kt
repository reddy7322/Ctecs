package com.example.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// ============================================================================
// PENCIL ART – GRAPHITE SKETCH PALETTE (LIGHT IVORY PAPER)
// ============================================================================
val PencilPaperIvory = Color(0xFFF7F3EA)
val PencilSoftWhite = Color(0xFFFFFDF8)
val PencilPaperCream = Color(0xFFEFE9DC)
val PencilPaperShade = Color(0xFFE7E0D1)
val PencilGraphite = Color(0xFF343434)
val PencilGrey = Color(0xFF77736D)
val PencilLightGraphite = Color(0xFFC8C1B6)
val PencilMutedGraphite = Color(0xFF9A948A)
val PencilOutlineInk = Color(0xFF5D5953)

// Accents
val PencilSketchOrange = Color(0xFFE58A42)
val PencilCalibrationGreen = Color(0xFF39945C)
val PencilNavigationBlue = Color(0xFF3989B8)
val PencilErrorCrimson = Color(0xFFB8443A)
val PencilWarningAmber = Color(0xFFC97B29)

// ============================================================================
// PENCIL ART – DARK GRAPHITE MODE PALETTE (CHARCOAL PAPER)
// ============================================================================
val PencilDarkCharcoalPaper = Color(0xFF1E1D1A)
val PencilDarkSecondaryPaper = Color(0xFF252420)
val PencilDarkSurface = Color(0xFF2A2824)
val PencilDarkSecondarySurface = Color(0xFF33312C)
val PencilDarkElevatedSurface = Color(0xFF3C3933)
val PencilDarkOutline = Color(0xFF6B655D)
val PencilDarkSeparator = Color(0xFF47433D)

val PencilDarkWhiteText = Color(0xFFF1ECE3)
val PencilDarkSecondaryText = Color(0xFFC2BBB0)
val PencilDarkMutedText = Color(0xFF8E887E)

val PencilDarkSketchOrange = Color(0xFFE58A42)
val PencilDarkCalibrationGreen = Color(0xFF4EAD72)
val PencilDarkNavigationBlue = Color(0xFF5BA3CE)
val PencilDarkErrorCrimson = Color(0xFFD6685E)
val PencilDarkWarningAmber = Color(0xFFD99445)

@Immutable
data class PencilArtColorTokens(
    val isDarkGraphite: Boolean,
    val paperBackground: Color,
    val paperSurface: Color,
    val paperElevated: Color,
    val graphiteInk: Color,
    val pencilGrey: Color,
    val lightGraphite: Color,
    val outlineStroke: Color,
    val subtleShading: Color,
    val sketchOrange: Color,
    val calibrationGreen: Color,
    val navigationBlue: Color,
    val warningInk: Color,
    val errorInk: Color,
    val paperGrainTint: Color,
    val paperFibreTint: Color
)

val PencilArtLightPalette = PencilArtColorTokens(
    isDarkGraphite = false,
    paperBackground = PencilPaperIvory,
    paperSurface = PencilSoftWhite,
    paperElevated = PencilPaperCream,
    graphiteInk = PencilGraphite,
    pencilGrey = PencilGrey,
    lightGraphite = PencilLightGraphite,
    outlineStroke = PencilOutlineInk.copy(alpha = 0.62f),
    subtleShading = PencilPaperShade.copy(alpha = 0.65f),
    sketchOrange = PencilSketchOrange,
    calibrationGreen = PencilCalibrationGreen,
    navigationBlue = PencilNavigationBlue,
    warningInk = PencilWarningAmber,
    errorInk = PencilErrorCrimson,
    paperGrainTint = Color(0xFF6E6557),
    paperFibreTint = Color(0xFFFFFFFF)
)

val PencilArtDarkPalette = PencilArtColorTokens(
    isDarkGraphite = true,
    paperBackground = PencilDarkCharcoalPaper,
    paperSurface = PencilDarkSurface,
    paperElevated = PencilDarkElevatedSurface,
    graphiteInk = PencilDarkWhiteText,
    pencilGrey = PencilDarkSecondaryText,
    lightGraphite = PencilDarkSeparator,
    outlineStroke = PencilDarkOutline.copy(alpha = 0.72f),
    subtleShading = Color(0xFF141311).copy(alpha = 0.50f),
    sketchOrange = PencilDarkSketchOrange,
    calibrationGreen = PencilDarkCalibrationGreen,
    navigationBlue = PencilDarkNavigationBlue,
    warningInk = PencilDarkWarningAmber,
    errorInk = PencilDarkErrorCrimson,
    paperGrainTint = Color(0xFFE8E2D6),
    paperFibreTint = Color(0xFF000000)
)

val PencilArtLightCtecsColorTokens = CtecsColorTokens(
    isDark = false,
    isAmoled = false,
    isPencilArt = true,
    background = PencilPaperIvory,
    secondaryBackground = PencilPaperCream,
    surface = PencilSoftWhite,
    secondarySurface = PencilPaperCream,
    elevatedSurface = PencilSoftWhite,
    textPrimary = PencilGraphite,
    textSecondary = PencilGrey,
    textMuted = PencilMutedGraphite,
    accent = PencilSketchOrange,
    accentSecondary = PencilNavigationBlue,
    onAccent = PencilSoftWhite,
    success = PencilCalibrationGreen,
    warning = PencilWarningAmber,
    error = PencilErrorCrimson,
    scrim = Color(0x78343434),
    subtleSeparator = PencilLightGraphite,
    outline = PencilOutlineInk.copy(alpha = 0.56f)
)

val PencilArtDarkCtecsColorTokens = CtecsColorTokens(
    isDark = true,
    isAmoled = false,
    isPencilArt = true,
    background = PencilDarkCharcoalPaper,
    secondaryBackground = PencilDarkSecondaryPaper,
    surface = PencilDarkSurface,
    secondarySurface = PencilDarkSecondarySurface,
    elevatedSurface = PencilDarkElevatedSurface,
    textPrimary = PencilDarkWhiteText,
    textSecondary = PencilDarkSecondaryText,
    textMuted = PencilDarkMutedText,
    accent = PencilDarkSketchOrange,
    accentSecondary = PencilDarkNavigationBlue,
    onAccent = Color(0xFF1B1917),
    success = PencilDarkCalibrationGreen,
    warning = PencilDarkWarningAmber,
    error = PencilDarkErrorCrimson,
    scrim = Color(0xB8141311),
    subtleSeparator = PencilDarkSeparator,
    outline = PencilDarkOutline.copy(alpha = 0.68f)
)

internal val PencilArtLightColorScheme = lightColorScheme(
    primary = PencilSketchOrange,
    onPrimary = PencilSoftWhite,
    primaryContainer = PencilPaperCream,
    onPrimaryContainer = PencilGraphite,
    secondary = PencilNavigationBlue,
    onSecondary = PencilSoftWhite,
    secondaryContainer = PencilPaperShade,
    onSecondaryContainer = PencilGraphite,
    tertiary = PencilCalibrationGreen,
    onTertiary = PencilSoftWhite,
    tertiaryContainer = Color(0xFFE4EFE6),
    onTertiaryContainer = PencilGraphite,
    background = PencilPaperIvory,
    onBackground = PencilGraphite,
    surface = PencilSoftWhite,
    onSurface = PencilGraphite,
    surfaceVariant = PencilPaperCream,
    onSurfaceVariant = PencilGrey,
    surfaceContainerLowest = PencilPaperIvory,
    surfaceContainerLow = PencilPaperCream,
    surfaceContainer = PencilSoftWhite,
    surfaceContainerHigh = PencilPaperCream,
    surfaceContainerHighest = PencilPaperShade,
    outline = PencilOutlineInk.copy(alpha = 0.60f),
    outlineVariant = PencilLightGraphite,
    error = PencilErrorCrimson,
    onError = PencilSoftWhite,
    errorContainer = Color(0xFFF6E6E4),
    onErrorContainer = PencilErrorCrimson,
    scrim = Color(0x78343434)
)

internal val PencilArtDarkColorScheme = darkColorScheme(
    primary = PencilDarkSketchOrange,
    onPrimary = Color(0xFF1B1917),
    primaryContainer = PencilDarkSecondarySurface,
    onPrimaryContainer = PencilDarkWhiteText,
    secondary = PencilDarkNavigationBlue,
    onSecondary = Color(0xFF141311),
    secondaryContainer = PencilDarkElevatedSurface,
    onSecondaryContainer = PencilDarkWhiteText,
    tertiary = PencilDarkCalibrationGreen,
    onTertiary = Color(0xFF141311),
    tertiaryContainer = Color(0xFF233229),
    onTertiaryContainer = PencilDarkWhiteText,
    background = PencilDarkCharcoalPaper,
    onBackground = PencilDarkWhiteText,
    surface = PencilDarkSurface,
    onSurface = PencilDarkWhiteText,
    surfaceVariant = PencilDarkSecondarySurface,
    onSurfaceVariant = PencilDarkSecondaryText,
    surfaceContainerLowest = PencilDarkCharcoalPaper,
    surfaceContainerLow = PencilDarkSecondaryPaper,
    surfaceContainer = PencilDarkSurface,
    surfaceContainerHigh = PencilDarkSecondarySurface,
    surfaceContainerHighest = PencilDarkElevatedSurface,
    outline = PencilDarkOutline.copy(alpha = 0.70f),
    outlineVariant = PencilDarkSeparator,
    error = PencilDarkErrorCrimson,
    onError = Color(0xFF1B1917),
    errorContainer = Color(0xFF3A2422),
    onErrorContainer = PencilDarkErrorCrimson,
    scrim = Color(0xB8141311)
)
