package com.example.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.ui.theme.DarkCtecsColorTokens
import com.example.ui.theme.LightCtecsColorTokens
import com.example.ui.theme.PencilArtDarkCtecsColorTokens
import com.example.ui.theme.PencilArtLightCtecsColorTokens
import com.example.ui.theme.isAppDarkTheme
import com.example.ui.theme.isAppPencilArtTheme

/**
 * Supported map display types.
 */
enum class MapType(
    val id: String,
    val label: String,
    val attribution: String
) {
    STANDARD("standard", "Standard", "© OpenStreetMap contributors"),
    SATELLITE("satellite", "Satellite", "© Esri, Maxar, Earthstar Geographics");

    companion object {
        fun fromId(id: String?): MapType {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: STANDARD
        }
    }
}

/**
 * User preference options for map theme appearance.
 */
enum class MapThemeMode(
    val id: String,
    val label: String
) {
    SYSTEM("system", "System Default"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark"),
    PENCIL_ART("pencil_art", "Pencil Art");

    companion object {
        fun fromId(id: String?): MapThemeMode {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: SYSTEM
        }
    }
}

/**
 * Centralized theme colors and styling for all map components throughout the CTECS app.
 * Synchronized with AMOLED Deep Black Dark Mode, Professional Light Mode, and Pencil Art – Graphite Sketch.
 */
data class MapThemeColors(
    val isDark: Boolean,

    // Background & Canvas
    val mapBackground: Color,
    val gridLineColor: Color,
    val containerBorder: Color,
    val containerBackground: Color,

    // Route alignments
    val routeCasingColor: Color,
    val routeCenterColor: Color,
    val routeArrowColor: Color,

    // Markers & Chainage
    val markerDotColor: Color,
    val markerBorderColor: Color,
    val markerTextColor: Color,
    val markerBadgeBg: Color,

    // Live Location & Heading
    val userPinColor: Color,
    val userPinInnerColor: Color,
    val userPulseColor: Color,
    val userBearingColor: Color,

    // Controls & Overlays
    val mapControlBg: Color,
    val mapControlIconColor: Color,
    val mapControlBorder: Color,
    val compassBorderColor: Color,

    // Badges & Attribution
    val badgeBg: Color,
    val badgeTextColor: Color,
    val badgeBorderColor: Color,
    val attributionTextColor: Color,
    val attributionBg: Color
) {
    val mapBackgroundArgb: Int get() = mapBackground.toArgb()
    val routeCasingArgb: Int get() = routeCasingColor.toArgb()
    val routeCenterArgb: Int get() = routeCenterColor.toArgb()
    val markerDotArgb: Int get() = markerDotColor.toArgb()
    val markerBorderArgb: Int get() = markerBorderColor.toArgb()
    val userPinArgb: Int get() = userPinColor.toArgb()
    val userPinInnerArgb: Int get() = userPinInnerColor.toArgb()
    val userPulseArgb: Int get() = userPulseColor.toArgb()
    val userBearingArgb: Int get() = userBearingColor.toArgb()
    val badgeBgArgb: Int get() = badgeBg.toArgb()
    val badgeTextArgb: Int get() = badgeTextColor.toArgb()
    val attributionTextArgb: Int get() = attributionTextColor.toArgb()
    val attributionBgArgb: Int get() = attributionBg.toArgb()
}

object MapThemeConfig {
    val DarkColors = MapThemeColors(
        isDark = true,
        mapBackground = DarkCtecsColorTokens.secondaryBackground, // #080B12
        gridLineColor = Color.White.copy(alpha = 0.06f),
        containerBorder = Color.Transparent,
        containerBackground = DarkCtecsColorTokens.surface.copy(alpha = 0.94f),
        routeCasingColor = DarkCtecsColorTokens.accent,           // #1685FF
        routeCenterColor = DarkCtecsColorTokens.accentSecondary,  // #20B8F0
        routeArrowColor = DarkCtecsColorTokens.accentSecondary,
        markerDotColor = DarkCtecsColorTokens.warning,            // #FFB52E
        markerBorderColor = DarkCtecsColorTokens.background,
        markerTextColor = DarkCtecsColorTokens.textPrimary,
        markerBadgeBg = DarkCtecsColorTokens.surface.copy(alpha = 0.90f),
        userPinColor = DarkCtecsColorTokens.accent,               // Electric Blue live pin
        userPinInnerColor = Color.White,
        userPulseColor = DarkCtecsColorTokens.accent.copy(alpha = 0.35f),
        userBearingColor = DarkCtecsColorTokens.accentSecondary,
        mapControlBg = DarkCtecsColorTokens.surface.copy(alpha = 0.92f),
        mapControlIconColor = DarkCtecsColorTokens.textPrimary,
        mapControlBorder = Color.Transparent,
        compassBorderColor = DarkCtecsColorTokens.elevatedSurface,
        badgeBg = DarkCtecsColorTokens.surface.copy(alpha = 0.90f),
        badgeTextColor = DarkCtecsColorTokens.textPrimary,
        badgeBorderColor = Color.Transparent,
        attributionTextColor = DarkCtecsColorTokens.textMuted,
        attributionBg = DarkCtecsColorTokens.background.copy(alpha = 0.72f)
    )

    val LightColors = MapThemeColors(
        isDark = false,
        mapBackground = LightCtecsColorTokens.secondaryBackground, // #F7F9FC
        gridLineColor = LightCtecsColorTokens.textMuted.copy(alpha = 0.14f),
        containerBorder = Color.Transparent,
        containerBackground = LightCtecsColorTokens.background.copy(alpha = 0.94f),
        routeCasingColor = LightCtecsColorTokens.accent,           // #1677F2
        routeCenterColor = LightCtecsColorTokens.accentSecondary,  // #159FD5
        routeArrowColor = LightCtecsColorTokens.accent,
        markerDotColor = LightCtecsColorTokens.warning,            // #D99A20
        markerBorderColor = Color.White,
        markerTextColor = LightCtecsColorTokens.textPrimary,
        markerBadgeBg = LightCtecsColorTokens.background.copy(alpha = 0.92f),
        userPinColor = LightCtecsColorTokens.accent,
        userPinInnerColor = Color.White,
        userPulseColor = LightCtecsColorTokens.accent.copy(alpha = 0.28f),
        userBearingColor = LightCtecsColorTokens.accentSecondary,
        mapControlBg = LightCtecsColorTokens.background.copy(alpha = 0.94f),
        mapControlIconColor = LightCtecsColorTokens.textPrimary,
        mapControlBorder = Color.Transparent,
        compassBorderColor = LightCtecsColorTokens.secondarySurface,
        badgeBg = LightCtecsColorTokens.background.copy(alpha = 0.92f),
        badgeTextColor = LightCtecsColorTokens.textPrimary,
        badgeBorderColor = Color.Transparent,
        attributionTextColor = LightCtecsColorTokens.textSecondary,
        attributionBg = LightCtecsColorTokens.background.copy(alpha = 0.80f)
    )

    val PencilArtLightColors = MapThemeColors(
        isDark = false,
        mapBackground = PencilArtLightCtecsColorTokens.background,
        gridLineColor = PencilArtLightCtecsColorTokens.textPrimary.copy(alpha = 0.12f),
        containerBorder = PencilArtLightCtecsColorTokens.outline,
        containerBackground = PencilArtLightCtecsColorTokens.surface.copy(alpha = 0.96f),
        routeCasingColor = PencilArtLightCtecsColorTokens.textPrimary,
        routeCenterColor = PencilArtLightCtecsColorTokens.accentSecondary,
        routeArrowColor = PencilArtLightCtecsColorTokens.accent,
        markerDotColor = PencilArtLightCtecsColorTokens.accent,
        markerBorderColor = PencilArtLightCtecsColorTokens.surface,
        markerTextColor = PencilArtLightCtecsColorTokens.textPrimary,
        markerBadgeBg = PencilArtLightCtecsColorTokens.surface.copy(alpha = 0.94f),
        userPinColor = PencilArtLightCtecsColorTokens.accentSecondary,
        userPinInnerColor = PencilArtLightCtecsColorTokens.surface,
        userPulseColor = PencilArtLightCtecsColorTokens.accent.copy(alpha = 0.24f),
        userBearingColor = PencilArtLightCtecsColorTokens.textPrimary,
        mapControlBg = PencilArtLightCtecsColorTokens.surface.copy(alpha = 0.95f),
        mapControlIconColor = PencilArtLightCtecsColorTokens.textPrimary,
        mapControlBorder = PencilArtLightCtecsColorTokens.outline,
        compassBorderColor = PencilArtLightCtecsColorTokens.outline,
        badgeBg = PencilArtLightCtecsColorTokens.surface.copy(alpha = 0.94f),
        badgeTextColor = PencilArtLightCtecsColorTokens.textPrimary,
        badgeBorderColor = PencilArtLightCtecsColorTokens.outline,
        attributionTextColor = PencilArtLightCtecsColorTokens.textSecondary,
        attributionBg = PencilArtLightCtecsColorTokens.background.copy(alpha = 0.88f)
    )

    val PencilArtDarkColors = MapThemeColors(
        isDark = true,
        mapBackground = PencilArtDarkCtecsColorTokens.background,
        gridLineColor = PencilArtDarkCtecsColorTokens.textPrimary.copy(alpha = 0.08f),
        containerBorder = PencilArtDarkCtecsColorTokens.outline,
        containerBackground = PencilArtDarkCtecsColorTokens.surface.copy(alpha = 0.95f),
        routeCasingColor = PencilArtDarkCtecsColorTokens.textPrimary.copy(alpha = 0.85f),
        routeCenterColor = PencilArtDarkCtecsColorTokens.accentSecondary,
        routeArrowColor = PencilArtDarkCtecsColorTokens.accent,
        markerDotColor = PencilArtDarkCtecsColorTokens.accent,
        markerBorderColor = PencilArtDarkCtecsColorTokens.background,
        markerTextColor = PencilArtDarkCtecsColorTokens.textPrimary,
        markerBadgeBg = PencilArtDarkCtecsColorTokens.surface.copy(alpha = 0.92f),
        userPinColor = PencilArtDarkCtecsColorTokens.accentSecondary,
        userPinInnerColor = PencilArtDarkCtecsColorTokens.textPrimary,
        userPulseColor = PencilArtDarkCtecsColorTokens.accent.copy(alpha = 0.28f),
        userBearingColor = PencilArtDarkCtecsColorTokens.accent,
        mapControlBg = PencilArtDarkCtecsColorTokens.surface.copy(alpha = 0.94f),
        mapControlIconColor = PencilArtDarkCtecsColorTokens.textPrimary,
        mapControlBorder = PencilArtDarkCtecsColorTokens.outline,
        compassBorderColor = PencilArtDarkCtecsColorTokens.outline,
        badgeBg = PencilArtDarkCtecsColorTokens.surface.copy(alpha = 0.92f),
        badgeTextColor = PencilArtDarkCtecsColorTokens.textPrimary,
        badgeBorderColor = PencilArtDarkCtecsColorTokens.outline,
        attributionTextColor = PencilArtDarkCtecsColorTokens.textSecondary,
        attributionBg = PencilArtDarkCtecsColorTokens.background.copy(alpha = 0.84f)
    )

    fun getColors(isDark: Boolean, isPencilArt: Boolean = false): MapThemeColors = when {
        isPencilArt && isDark -> PencilArtDarkColors
        isPencilArt -> PencilArtLightColors
        isDark -> DarkColors
        else -> LightColors
    }

    fun resolveIsDark(mapThemePreference: String, appIsDark: Boolean): Boolean {
        return when (mapThemePreference.lowercase()) {
            "light" -> false
            "dark" -> true
            else -> appIsDark
        }
    }
}

@Composable
@ReadOnlyComposable
fun rememberMapThemeColors(isDark: Boolean = isAppDarkTheme()): MapThemeColors {
    return MapThemeConfig.getColors(isDark = isDark, isPencilArt = isAppPencilArtTheme())
}

@Composable
@ReadOnlyComposable
fun rememberResolvedMapColors(mapThemePreference: String = "system"): MapThemeColors {
    val isAppDark = isAppDarkTheme()
    val isPencil = isAppPencilArtTheme() || mapThemePreference.equals("pencil_art", ignoreCase = true)
    val isDark = MapThemeConfig.resolveIsDark(mapThemePreference, isAppDark)
    return MapThemeConfig.getColors(isDark = isDark, isPencilArt = isPencil)
}
