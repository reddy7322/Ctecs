package com.example.ui.guide

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BrandingWatermark
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * Live layout registry mapping stable UI anchor IDs to their current [Rect] bounds in root
 * coordinates. Automatically adapts to scrolling, rotation, screen size, and layout changes.
 */
@Stable
class GuideAnchorRegistry {
  private val boundsMap = mutableStateMapOf<String, Rect>()

  fun register(anchorId: String, rect: Rect) {
    if (rect.width > 0f && rect.height > 0f) {
      boundsMap[anchorId] = rect
    }
  }

  fun unregister(anchorId: String) {
    boundsMap.remove(anchorId)
  }

  fun getBounds(anchorId: String?): Rect? =
    if (anchorId.isNullOrBlank()) null else boundsMap[anchorId]
}

val LocalGuideAnchorRegistry = compositionLocalOf { GuideAnchorRegistry() }

/**
 * Attaches a stable Beginner Guide highlight identifier to any real Compose UI element.
 */
fun Modifier.guideAnchor(anchorId: String): Modifier = composed {
  val registry = LocalGuideAnchorRegistry.current
  DisposableEffect(registry, anchorId) {
    onDispose { registry.unregister(anchorId) }
  }
  this.onGloballyPositioned { coords ->
    if (coords.isAttached) {
      registry.register(anchorId, coords.boundsInRoot())
    }
  }
}

fun resolveGuideIcon(iconKey: String): ImageVector = when (iconKey.trim().lowercase()) {
  "home" -> Icons.Outlined.Home
  "folder" -> Icons.Outlined.Folder
  "tune" -> Icons.Outlined.Tune
  "camera" -> Icons.Outlined.CameraAlt
  "assignment" -> Icons.AutoMirrored.Outlined.Assignment
  "weather" -> Icons.Outlined.Cloud
  "build" -> Icons.Outlined.Build
  "route" -> Icons.Outlined.AltRoute
  "gps" -> Icons.Outlined.GpsFixed
  "map" -> Icons.Outlined.Map
  "flag" -> Icons.Outlined.Flag
  "apps" -> Icons.Outlined.Apps
  "navigation" -> Icons.Outlined.Explore
  "add" -> Icons.Outlined.AddCircleOutline
  "upload" -> Icons.Outlined.UploadFile
  "check" -> Icons.Outlined.CheckCircle
  "settings" -> Icons.Outlined.Settings
  "edit" -> Icons.Outlined.Edit
  "compare" -> Icons.Outlined.CompareArrows
  "download" -> Icons.Outlined.Download
  "videocam" -> Icons.Outlined.Videocam
  "layers" -> Icons.Outlined.Layers
  "branding" -> Icons.Outlined.BrandingWatermark
  "photo" -> Icons.Outlined.PhotoLibrary
  "share" -> Icons.Outlined.Share
  "verified" -> Icons.Outlined.Verified
  "schedule" -> Icons.Outlined.Schedule
  "menu_book" -> Icons.AutoMirrored.Outlined.MenuBook
  "help" -> Icons.AutoMirrored.Outlined.HelpOutline
  else -> Icons.Outlined.Info
}
