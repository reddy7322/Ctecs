package com.example.ui.weather

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.GeoPoint
import com.example.model.MiniMapOrientationMode
import com.example.model.RouteData
import com.example.ui.guide.guideAnchor
import com.example.ui.map.HomeKmzCentrelineMiniMap
import com.example.ui.map.MiniMapViewportMath
import com.example.ui.theme.CtecsTheme

/**
 * Compact Smart Navigation Mini Map Card for the CTECS Weather Page.
 *
 * Shares the unified [HomeKmzCentrelineMiniMap] component & engine with the Home Page:
 * - Real OpenStreetMap (Normal) and Esri Satellite tile layers with provider attribution & offline fallback
 * - Default ~1 km top-down view around live GPS location with actual imported KMZ/KML route geometry
 * - Tiny animated Normal / Satellite toggle and North-Up / Direction-Up compass toggle
 * - Strict two-finger-only pinch-to-zoom (single-finger touches never pan, zoom, or trigger actions)
 * - Display-only wrt application logic: never modifies GPS, chainage, calibration, or route data
 */
@Composable
fun WeatherLiveMiniMapCard(
    activeRoute: RouteData?,
    liveHighwayLocation: LiveHighwayLocationSnapshot,
    vehicleBearingDegrees: Float?,
    shouldAnimate: Boolean,
    mapType: String = "standard",
    onToggleMapLayer: ((String) -> Unit)? = null,
    orientationMode: MiniMapOrientationMode = MiniMapOrientationMode.DIRECTION_UP,
    onToggleOrientation: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val isDark = c.isDark
    val cardBg = if (isDark) Color(0xFF000000) else c.surface
    val blueAccent = c.accent
    val subtleBorder = if (isDark) Color(0xFF1A2230) else c.subtleSeparator

    val liveLocationPoint = remember(liveHighwayLocation.latitude, liveHighwayLocation.longitude) {
        val lat = liveHighwayLocation.latitude
        val lng = liveHighwayLocation.longitude
        if (lat != null && lng != null) GeoPoint(lat, lng) else null
    }
    val hasAlignment = (activeRoute?.activeAlignment?.points?.size ?: 0) >= 2
    val hasGps = liveLocationPoint != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(cardBg)
            .border(0.75.dp, subtleBorder, RoundedCornerShape(14.dp))
            .testTag("weather_live_mini_map_card")
            .guideAnchor("weather_minimap_card")
    ) {
        // Minimal top strip: Route icon + chainage/LHS-RHS + alignment badge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Route,
                    contentDescription = null,
                    tint = blueAccent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = when {
                        liveHighwayLocation.currentChainageText.isNotBlank() -> {
                            val side = liveHighwayLocation.sideOfRoad.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                            "CH ${liveHighwayLocation.currentChainageText}$side"
                        }
                        !activeRoute?.name.isNullOrBlank() -> activeRoute!!.name
                        else -> "Live Highway Line Map"
                    },
                    color = c.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("weather_minimap_chainage_header")
                )
            }

            Text(
                text = when {
                    hasAlignment && hasGps -> "LIVE MAP"
                    hasAlignment -> "KMZ MAP"
                    hasGps -> "GPS ONLY"
                    else -> "NO KMZ"
                },
                color = if (hasAlignment && hasGps) blueAccent else c.textMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background((if (hasAlignment && hasGps) blueAccent else c.textMuted).copy(alpha = 0.14f))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            )
        }

        // Shared Smart Navigation Mini Map Canvas (OSM / Satellite + Two-Finger Pinch Zoom + 1 km Top View)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp)
                .testTag("weather_live_mini_map_canvas")
        ) {
            HomeKmzCentrelineMiniMap(
                routeData = activeRoute,
                location = liveLocationPoint,
                gpsAccuracy = if (liveHighwayLocation.isGpsLive) 8f else 35f,
                bearing = vehicleBearingDegrees,
                isVisible = true,
                animationsEnabled = shouldAnimate,
                isGpsWeakOrUnavailable = !liveHighwayLocation.isGpsLive && hasGps,
                gpsStatusLabel = if (!hasGps) "GPS Unavailable" else null,
                orientationMode = orientationMode,
                sideLabel = liveHighwayLocation.sideOfRoad.takeIf { it.isNotBlank() },
                mapType = mapType,
                onToggleMapLayer = onToggleMapLayer,
                onToggleOrientation = onToggleOrientation,
                defaultGroundRangeMetres = MiniMapViewportMath.DEFAULT_TOP_VIEW_GROUND_RANGE_METRES,
                enablePinchZoom = true,
                showLayerSwitch = true,
                showCompassSwitch = true,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
