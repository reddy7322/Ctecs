package com.example.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddRoad
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.Factory
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatPaint
import androidx.compose.material.icons.filled.Foundation
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Opacity
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PrecisionManufacturing
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Shared builder helpers for authentic HB/2B/4B graphite hand-drawn engineering icons.
 * Uses multi-pass stroke weights (1.8f primary 2B, 1.35f HB detail, 0.9f faint construction guide)
 * and slight intentional drafting irregularities so every icon reads like real pencil artwork.
 */
internal fun draftVectorIcon(
    name: String,
    builder: ImageVector.Builder.() -> Unit
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply(builder).build()

/** Primary 2B/4B graphite stroke. */
internal fun ImageVector.Builder.pencil2B(
    width: Float = 1.65f,
    alpha: Float = 1f,
    block: PathBuilder.() -> Unit
) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeAlpha = alpha,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero,
        pathBuilder = block
    )
}

/** Light HB drafting / detail stroke. */
internal fun ImageVector.Builder.pencilHB(
    width: Float = 1.2f,
    alpha: Float = 0.72f,
    block: PathBuilder.() -> Unit
) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeAlpha = alpha,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero,
        pathBuilder = block
    )
}

/** Faint construction / shading hatch stroke. */
internal fun ImageVector.Builder.pencilGuide(
    width: Float = 0.85f,
    alpha: Float = 0.36f,
    block: PathBuilder.() -> Unit
) {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeAlpha = alpha,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero,
        pathBuilder = block
    )
}

/** Soft graphite smudge/dot fill (used sparingly for pivots, bolts, dots). */
internal fun ImageVector.Builder.pencilDot(
    cx: Float,
    cy: Float,
    r: Float = 1.0f,
    alpha: Float = 0.85f
) {
    path(
        fill = SolidColor(Color.Black),
        fillAlpha = alpha,
        stroke = null
    ) {
        moveTo(cx - r, cy)
        curveTo(cx - r, cy - r * 0.6f, cx - r * 0.6f, cy - r, cx, cy - r)
        curveTo(cx + r * 0.6f, cy - r, cx + r, cy - r * 0.6f, cx + r, cy)
        curveTo(cx + r, cy + r * 0.6f, cx + r * 0.6f, cy + r, cx, cy + r)
        curveTo(cx - r * 0.6f, cy + r, cx - r, cy + r * 0.6f, cx - r, cy)
        close()
    }
}

/**
 * Comprehensive hand-drawn graphite action, navigation, camera, KML/KMZ, and status icons.
 */
object PencilArtActionIcons {

    val ArrowBack: ImageVector by lazy {
        draftVectorIcon("P_ArrowBack") {
            pencil2B {
                moveTo(19.6f, 12.1f)
                lineTo(4.8f, 11.9f)
                moveTo(10.8f, 5.8f)
                lineTo(4.6f, 12.0f)
                lineTo(10.9f, 18.2f)
            }
            pencilGuide {
                moveTo(19.0f, 12.9f)
                lineTo(6.5f, 12.8f)
            }
        }
    }

    val ArrowForward: ImageVector by lazy {
        draftVectorIcon("P_ArrowForward") {
            pencil2B {
                moveTo(4.4f, 11.9f)
                lineTo(19.2f, 12.1f)
                moveTo(13.2f, 5.8f)
                lineTo(19.4f, 12.0f)
                lineTo(13.1f, 18.2f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        draftVectorIcon("P_ChevronRight") {
            pencil2B(1.6f) {
                moveTo(9.2f, 5.6f)
                lineTo(15.4f, 12.0f)
                lineTo(9.0f, 18.4f)
            }
            pencilGuide {
                moveTo(9.9f, 6.4f)
                lineTo(14.8f, 12.1f)
            }
        }
    }

    val Close: ImageVector by lazy {
        draftVectorIcon("P_Close") {
            pencil2B {
                moveTo(5.6f, 5.8f)
                lineTo(18.5f, 18.3f)
                moveTo(18.4f, 5.7f)
                lineTo(5.7f, 18.5f)
            }
            pencilGuide {
                moveTo(6.2f, 6.6f)
                lineTo(17.4f, 17.8f)
            }
        }
    }

    val Search: ImageVector by lazy {
        draftVectorIcon("P_Search") {
            pencil2B {
                moveTo(10.6f, 4.4f)
                curveTo(14.1f, 4.3f, 16.8f, 7.0f, 16.7f, 10.5f)
                curveTo(16.7f, 14.0f, 13.9f, 16.6f, 10.5f, 16.5f)
                curveTo(7.1f, 16.5f, 4.4f, 13.8f, 4.5f, 10.4f)
                curveTo(4.6f, 7.0f, 7.2f, 4.4f, 10.6f, 4.4f)
                moveTo(15.1f, 15.0f)
                lineTo(20.1f, 19.8f)
            }
            pencilGuide {
                moveTo(7.8f, 7.6f)
                curveTo(8.8f, 6.8f, 10.1f, 6.5f, 11.4f, 6.7f)
                moveTo(15.5f, 14.5f)
                lineTo(19.8f, 18.8f)
            }
        }
    }

    val Clear: ImageVector by lazy {
        draftVectorIcon("P_Clear") {
            pencil2B(1.5f) {
                moveTo(12.0f, 4.0f)
                curveTo(16.6f, 4.0f, 20.0f, 7.5f, 20.0f, 12.0f)
                curveTo(20.0f, 16.6f, 16.5f, 20.0f, 12.0f, 20.0f)
                curveTo(7.5f, 20.0f, 4.0f, 16.4f, 4.0f, 12.0f)
                curveTo(4.0f, 7.6f, 7.5f, 4.0f, 12.0f, 4.0f)
                moveTo(9.0f, 9.0f)
                lineTo(15.0f, 15.0f)
                moveTo(15.0f, 9.0f)
                lineTo(9.0f, 15.0f)
            }
        }
    }

    val Add: ImageVector by lazy {
        draftVectorIcon("P_Add") {
            pencil2B(1.75f) {
                moveTo(12.0f, 4.5f)
                lineTo(12.1f, 19.5f)
                moveTo(4.5f, 12.0f)
                lineTo(19.5f, 11.9f)
            }
        }
    }

    val Edit: ImageVector by lazy { PencilArtIcons.Pencil }

    val Delete: ImageVector by lazy {
        draftVectorIcon("P_Delete") {
            pencil2B {
                moveTo(4.8f, 6.8f)
                lineTo(19.2f, 6.7f)
                moveTo(9.2f, 6.6f)
                lineTo(9.6f, 4.1f)
                lineTo(14.4f, 4.2f)
                lineTo(14.8f, 6.6f)
                moveTo(6.6f, 6.9f)
                lineTo(7.5f, 19.8f)
                lineTo(16.5f, 19.7f)
                lineTo(17.4f, 6.8f)
            }
            pencilHB {
                moveTo(10.1f, 10.2f)
                lineTo(10.3f, 16.8f)
                moveTo(13.9f, 10.2f)
                lineTo(13.7f, 16.8f)
            }
        }
    }

    val Save: ImageVector by lazy {
        draftVectorIcon("P_Save") {
            pencil2B {
                moveTo(4.4f, 4.2f)
                lineTo(16.8f, 4.3f)
                lineTo(19.8f, 7.3f)
                lineTo(19.7f, 19.8f)
                lineTo(4.2f, 19.7f)
                close()
            }
            pencilHB {
                moveTo(8.0f, 4.4f)
                lineTo(8.1f, 9.2f)
                lineTo(15.2f, 9.1f)
                lineTo(15.2f, 4.4f)
                moveTo(7.5f, 19.6f)
                lineTo(7.6f, 13.4f)
                lineTo(16.4f, 13.4f)
                lineTo(16.5f, 19.6f)
            }
        }
    }

    val Download: ImageVector by lazy {
        draftVectorIcon("P_Download") {
            pencil2B {
                moveTo(12.0f, 3.8f)
                lineTo(11.9f, 15.2f)
                moveTo(7.4f, 10.8f)
                lineTo(12.0f, 15.6f)
                lineTo(16.6f, 10.7f)
                moveTo(4.4f, 18.8f)
                lineTo(19.6f, 18.7f)
            }
            pencilGuide {
                moveTo(4.6f, 16.2f)
                lineTo(4.5f, 18.8f)
                moveTo(19.4f, 16.2f)
                lineTo(19.5f, 18.8f)
            }
        }
    }

    val Upload: ImageVector by lazy {
        draftVectorIcon("P_Upload") {
            pencil2B {
                moveTo(12.0f, 15.8f)
                lineTo(12.1f, 4.4f)
                moveTo(7.4f, 9.0f)
                lineTo(12.0f, 4.2f)
                lineTo(16.6f, 9.1f)
                moveTo(4.4f, 19.0f)
                lineTo(19.6f, 18.9f)
            }
        }
    }

    val Share: ImageVector by lazy {
        draftVectorIcon("P_Share") {
            pencil2B {
                moveTo(18.0f, 4.2f)
                curveTo(19.3f, 4.2f, 20.1f, 5.1f, 20.0f, 6.3f)
                curveTo(20.0f, 7.5f, 19.1f, 8.3f, 17.9f, 8.3f)
                curveTo(16.7f, 8.3f, 15.9f, 7.4f, 15.9f, 6.2f)
                curveTo(15.9f, 5.0f, 16.8f, 4.2f, 18.0f, 4.2f)
                moveTo(6.1f, 10.0f)
                curveTo(7.3f, 10.0f, 8.1f, 10.9f, 8.1f, 12.1f)
                curveTo(8.1f, 13.3f, 7.2f, 14.1f, 6.0f, 14.1f)
                curveTo(4.8f, 14.1f, 4.0f, 13.2f, 4.0f, 12.0f)
                curveTo(4.0f, 10.8f, 4.9f, 10.0f, 6.1f, 10.0f)
                moveTo(18.0f, 15.8f)
                curveTo(19.2f, 15.8f, 20.0f, 16.7f, 20.0f, 17.9f)
                curveTo(20.0f, 19.1f, 19.1f, 19.9f, 17.9f, 19.9f)
                curveTo(16.7f, 19.9f, 15.9f, 19.0f, 15.9f, 17.8f)
                curveTo(15.9f, 16.6f, 16.8f, 15.8f, 18.0f, 15.8f)
            }
            pencilHB(1.4f) {
                moveTo(7.9f, 11.1f)
                lineTo(16.1f, 7.1f)
                moveTo(7.9f, 13.0f)
                lineTo(16.1f, 16.9f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        draftVectorIcon("P_Copy") {
            pencil2B(1.5f) {
                moveTo(8.5f, 7.6f)
                lineTo(18.5f, 7.7f)
                lineTo(18.4f, 19.6f)
                lineTo(8.4f, 19.5f)
                close()
            }
            pencilHB(1.35f) {
                moveTo(5.6f, 16.4f)
                lineTo(5.5f, 4.4f)
                lineTo(15.4f, 4.5f)
                lineTo(15.4f, 7.4f)
            }
            pencilGuide {
                moveTo(10.8f, 11.6f)
                lineTo(16.1f, 11.6f)
                moveTo(10.8f, 14.8f)
                lineTo(15.2f, 14.8f)
            }
        }
    }

    val Refresh: ImageVector by lazy { PencilArtIcons.Update }

    val Filter: ImageVector by lazy {
        draftVectorIcon("P_Filter") {
            pencil2B {
                moveTo(3.6f, 5.2f)
                lineTo(20.4f, 5.1f)
                lineTo(14.0f, 12.6f)
                lineTo(14.1f, 19.1f)
                lineTo(10.0f, 17.6f)
                lineTo(10.0f, 12.6f)
                close()
            }
        }
    }

    val Sort: ImageVector by lazy {
        draftVectorIcon("P_Sort") {
            pencil2B {
                moveTo(4.0f, 6.8f)
                lineTo(19.8f, 6.7f)
                moveTo(4.2f, 12.0f)
                lineTo(14.8f, 12.1f)
                moveTo(4.0f, 17.2f)
                lineTo(9.8f, 17.1f)
            }
        }
    }

    val MoreVert: ImageVector by lazy {
        draftVectorIcon("P_MoreVert") {
            pencilDot(12f, 6f, 1.4f)
            pencilDot(12f, 12f, 1.4f)
            pencilDot(12f, 18f, 1.4f)
        }
    }

    val Confirm: ImageVector by lazy {
        draftVectorIcon("P_Confirm") {
            pencil2B(1.85f) {
                moveTo(4.4f, 12.4f)
                lineTo(9.4f, 17.5f)
                lineTo(19.8f, 6.4f)
            }
            pencilGuide {
                moveTo(9.4f, 18.2f)
                lineTo(19.4f, 7.4f)
            }
        }
    }

    val Play: ImageVector by lazy {
        draftVectorIcon("P_Play") {
            pencil2B {
                moveTo(7.2f, 4.8f)
                lineTo(18.6f, 12.0f)
                lineTo(7.1f, 19.2f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        draftVectorIcon("P_Pause") {
            pencil2B {
                moveTo(7.0f, 5.0f)
                lineTo(10.0f, 5.0f)
                lineTo(9.9f, 19.0f)
                lineTo(6.9f, 19.0f)
                close()
                moveTo(14.0f, 5.0f)
                lineTo(17.0f, 5.0f)
                lineTo(16.9f, 19.0f)
                lineTo(13.9f, 19.0f)
                close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        draftVectorIcon("P_Stop") {
            pencil2B {
                moveTo(6.0f, 6.1f)
                lineTo(18.1f, 5.9f)
                lineTo(17.9f, 18.0f)
                lineTo(5.9f, 18.1f)
                close()
            }
        }
    }

    val SuccessCircle: ImageVector by lazy {
        draftVectorIcon("P_SuccessCircle") {
            pencil2B(1.5f) {
                moveTo(12.0f, 3.6f)
                curveTo(16.7f, 3.6f, 20.4f, 7.3f, 20.4f, 12.0f)
                curveTo(20.4f, 16.7f, 16.6f, 20.4f, 12.0f, 20.4f)
                curveTo(7.3f, 20.4f, 3.6f, 16.6f, 3.6f, 12.0f)
                curveTo(3.6f, 7.3f, 7.3f, 3.6f, 12.0f, 3.6f)
            }
            pencil2B(1.65f) {
                moveTo(8.0f, 12.2f)
                lineTo(10.8f, 15.1f)
                lineTo(16.2f, 9.2f)
            }
        }
    }

    val ErrorCircle: ImageVector by lazy {
        draftVectorIcon("P_ErrorCircle") {
            pencil2B(1.5f) {
                moveTo(12.0f, 3.6f)
                curveTo(16.8f, 3.5f, 20.4f, 7.3f, 20.4f, 12.0f)
                curveTo(20.4f, 16.7f, 16.7f, 20.4f, 12.0f, 20.4f)
                curveTo(7.3f, 20.4f, 3.6f, 16.7f, 3.6f, 12.0f)
                curveTo(3.6f, 7.3f, 7.3f, 3.6f, 12.0f, 3.6f)
            }
            pencil2B(1.7f) {
                moveTo(12.0f, 7.5f)
                lineTo(12.0f, 13.0f)
            }
            pencilDot(12f, 16.2f, 1.05f)
        }
    }

    val WarningTriangle: ImageVector by lazy {
        draftVectorIcon("P_Warning") {
            pencil2B {
                moveTo(12.0f, 3.8f)
                lineTo(20.6f, 19.2f)
                lineTo(3.4f, 19.1f)
                close()
            }
            pencil2B(1.6f) {
                moveTo(12.0f, 9.6f)
                lineTo(12.0f, 14.0f)
            }
            pencilDot(12f, 16.5f, 0.95f)
        }
    }

    val InfoCircle: ImageVector by lazy {
        draftVectorIcon("P_Info") {
            pencil2B(1.5f) {
                moveTo(12.0f, 3.6f)
                curveTo(16.7f, 3.6f, 20.4f, 7.3f, 20.4f, 12.0f)
                curveTo(20.4f, 16.7f, 16.7f, 20.4f, 12.0f, 20.4f)
                curveTo(7.3f, 20.4f, 3.6f, 16.7f, 3.6f, 12.0f)
                curveTo(3.6f, 7.3f, 7.3f, 3.6f, 12.0f, 3.6f)
            }
            pencil2B(1.6f) {
                moveTo(12.0f, 11.2f)
                lineTo(12.0f, 16.5f)
            }
            pencilDot(12f, 8.1f, 1.0f)
        }
    }

    val History: ImageVector by lazy {
        draftVectorIcon("P_History") {
            pencil2B {
                moveTo(4.6f, 12.0f)
                curveTo(4.6f, 7.6f, 8.0f, 4.2f, 12.2f, 4.2f)
                curveTo(16.5f, 4.2f, 19.8f, 7.6f, 19.8f, 12.0f)
                curveTo(19.8f, 16.4f, 16.4f, 19.8f, 12.1f, 19.8f)
                curveTo(9.4f, 19.8f, 7.0f, 18.4f, 5.7f, 16.2f)
                moveTo(4.3f, 7.8f)
                lineTo(4.6f, 12.1f)
                lineTo(8.8f, 11.4f)
            }
            pencilHB(1.45f) {
                moveTo(12.1f, 8.0f)
                lineTo(12.1f, 12.4f)
                lineTo(15.2f, 14.0f)
            }
        }
    }

    val Star: ImageVector by lazy {
        draftVectorIcon("P_Star") {
            pencil2B(1.5f) {
                moveTo(12.0f, 3.6f)
                lineTo(14.6f, 9.0f)
                lineTo(20.6f, 9.8f)
                lineTo(16.2f, 14.0f)
                lineTo(17.3f, 20.0f)
                lineTo(12.0f, 17.1f)
                lineTo(6.7f, 20.0f)
                lineTo(7.8f, 14.0f)
                lineTo(3.4f, 9.8f)
                lineTo(9.4f, 9.0f)
                close()
            }
        }
    }

    val Lock: ImageVector by lazy {
        draftVectorIcon("P_Lock") {
            pencil2B {
                moveTo(5.6f, 10.6f)
                lineTo(18.4f, 10.7f)
                lineTo(18.3f, 19.8f)
                lineTo(5.7f, 19.7f)
                close()
                moveTo(8.2f, 10.5f)
                lineTo(8.2f, 7.4f)
                curveTo(8.2f, 4.4f, 15.8f, 4.4f, 15.8f, 7.4f)
                lineTo(15.8f, 10.6f)
            }
            pencilDot(12f, 15.0f, 1.15f)
        }
    }

    val Unlock: ImageVector by lazy {
        draftVectorIcon("P_Unlock") {
            pencil2B {
                moveTo(5.6f, 10.8f)
                lineTo(18.4f, 10.9f)
                lineTo(18.3f, 19.8f)
                lineTo(5.7f, 19.7f)
                close()
                moveTo(8.2f, 10.7f)
                lineTo(8.2f, 7.4f)
                curveTo(8.2f, 4.2f, 15.2f, 4.2f, 15.4f, 6.8f)
            }
            pencilDot(12f, 15.1f, 1.15f)
        }
    }

    val GpsOff: ImageVector by lazy {
        draftVectorIcon("P_GpsOff") {
            pencil2B(1.5f) {
                moveTo(4.0f, 4.0f)
                lineTo(20.0f, 20.0f)
            }
            pencilHB {
                moveTo(12.0f, 6.4f)
                curveTo(15.2f, 6.4f, 17.6f, 8.8f, 17.6f, 12.0f)
                curveTo(17.6f, 13.0f, 17.3f, 14.0f, 16.8f, 14.8f)
                moveTo(7.2f, 9.2f)
                curveTo(6.7f, 10.0f, 6.4f, 11.0f, 6.4f, 12.0f)
                curveTo(6.4f, 15.2f, 8.8f, 17.6f, 12.0f, 17.6f)
            }
        }
    }

    val Inbox: ImageVector by lazy {
        draftVectorIcon("P_Inbox") {
            pencil2B {
                moveTo(4.0f, 13.0f)
                lineTo(6.5f, 5.2f)
                lineTo(17.5f, 5.3f)
                lineTo(20.0f, 13.0f)
                lineTo(19.9f, 19.2f)
                lineTo(4.1f, 19.1f)
                close()
            }
            pencilHB {
                moveTo(4.2f, 13.1f)
                lineTo(9.0f, 13.1f)
                lineTo(10.4f, 15.4f)
                lineTo(13.6f, 15.4f)
                lineTo(15.0f, 13.1f)
                lineTo(19.8f, 13.1f)
            }
        }
    }

    val Route: ImageVector by lazy {
        draftVectorIcon("P_Route") {
            pencil2B {
                moveTo(6.5f, 18.6f)
                curveTo(6.5f, 13.8f, 17.5f, 14.2f, 17.5f, 6.8f)
            }
            pencilDot(6.5f, 18.6f, 1.8f)
            pencilDot(17.5f, 6.8f, 1.8f)
            pencilGuide {
                moveTo(4.0f, 12.0f)
                lineTo(7.2f, 12.0f)
                moveTo(16.8f, 12.0f)
                lineTo(20.0f, 12.0f)
            }
        }
    }

    val MenuBook: ImageVector by lazy { PencilArtToolIcons.StandardsLibrary }
    val EditNote: ImageVector by lazy { PencilArtToolIcons.NotesDpr }
}

/**
 * Resolves any standard Material [ImageVector] used by shared cards/dialogs/tool headers
 * into its bespoke hand-drawn engineering pencil illustration when Pencil Art mode is active.
 */
fun pencilIconForMaterial(materialIcon: ImageVector): ImageVector = when (materialIcon) {
    Icons.AutoMirrored.Filled.ArrowBack -> PencilArtActionIcons.ArrowBack
    Icons.AutoMirrored.Filled.ArrowForward -> PencilArtActionIcons.ArrowForward
    Icons.AutoMirrored.Filled.KeyboardArrowRight -> PencilArtActionIcons.ChevronRight
    Icons.Default.Home -> PencilArtIcons.Home
    Icons.Default.CameraAlt -> PencilArtIcons.Camera
    Icons.Default.PhotoLibrary -> PencilArtIcons.Gallery
    Icons.Default.Settings -> PencilArtIcons.Settings
    Icons.Default.Menu -> PencilArtIcons.Menu
    Icons.Default.Close -> PencilArtActionIcons.Close
    Icons.Default.Clear -> PencilArtActionIcons.Clear
    Icons.Default.Search -> PencilArtActionIcons.Search
    Icons.Default.Add -> PencilArtActionIcons.Add
    Icons.Default.Edit -> PencilArtActionIcons.Edit
    Icons.Default.Delete -> PencilArtActionIcons.Delete
    Icons.Default.Save -> PencilArtActionIcons.Save
    Icons.Default.Download -> PencilArtActionIcons.Download
    Icons.Default.Upload -> PencilArtActionIcons.Upload
    Icons.Default.Share -> PencilArtActionIcons.Share
    Icons.Default.ContentCopy -> PencilArtActionIcons.Copy
    Icons.Default.Refresh -> PencilArtActionIcons.Refresh
    Icons.Default.FilterList -> PencilArtActionIcons.Filter
    Icons.Default.Sort -> PencilArtActionIcons.Sort
    Icons.Default.MoreVert -> PencilArtActionIcons.MoreVert
    Icons.Default.Check -> PencilArtActionIcons.Confirm
    Icons.Default.CheckCircle -> PencilArtActionIcons.SuccessCircle
    Icons.Default.ErrorOutline, Icons.Rounded.ErrorOutline -> PencilArtActionIcons.ErrorCircle
    Icons.Default.Warning -> PencilArtActionIcons.WarningTriangle
    Icons.Default.Info -> PencilArtActionIcons.InfoCircle
    Icons.Default.History -> PencilArtActionIcons.History
    Icons.Default.Star -> PencilArtActionIcons.Star
    Icons.Default.Lock -> PencilArtActionIcons.Lock
    Icons.Default.LockOpen -> PencilArtActionIcons.Unlock
    Icons.Default.PlayArrow -> PencilArtActionIcons.Play
    Icons.Default.Pause -> PencilArtActionIcons.Pause
    Icons.Default.Stop -> PencilArtActionIcons.Stop
    Icons.Default.GpsFixed, Icons.Default.MyLocation -> PencilArtIcons.GpsCrosshair
    Icons.Default.GpsOff -> PencilArtActionIcons.GpsOff
    Icons.Default.Map -> PencilArtIcons.MapFold
    Icons.Default.Folder -> PencilArtIcons.Projects
    Icons.Default.AltRoute -> PencilArtActionIcons.Route
    Icons.Rounded.Inbox -> PencilArtActionIcons.Inbox
    Icons.Default.SwapHoriz -> PencilArtToolIcons.KmzConverter
    Icons.Default.Engineering -> PencilArtToolIcons.SurveyTool
    Icons.Default.Description -> PencilArtToolIcons.NotesDpr
    Icons.Default.EditNote -> PencilArtToolIcons.NotesDpr
    Icons.Default.Calculate -> PencilArtToolIcons.Calculator
    Icons.Default.Functions -> PencilArtToolIcons.ScientificCalculator
    Icons.Default.Explore -> PencilArtToolIcons.SmartCompass
    Icons.Default.Alarm -> PencilArtToolIcons.ChainageAlarm
    Icons.Default.Straighten -> PencilArtToolIcons.ChainageCalc
    Icons.Default.Terrain -> PencilArtToolIcons.DistanceGradient
    Icons.Default.TurnRight -> PencilArtToolIcons.CurveCalc
    Icons.Default.Speed -> PencilArtToolIcons.LevelCalc
    Icons.Default.Layers -> PencilArtToolIcons.AreaCalc
    Icons.Default.ViewInAr -> PencilArtToolIcons.VolumeCalc
    Icons.Default.Landscape -> PencilArtToolIcons.EarthworkEmbankment
    Icons.Default.AddRoad -> PencilArtToolIcons.PavementLayers
    Icons.Default.FormatPaint -> PencilArtToolIcons.TackCoat
    Icons.Default.Foundation -> PencilArtToolIcons.ConcreteCalc
    Icons.Default.Architecture -> PencilArtToolIcons.SteelRebar
    Icons.Default.GridOn -> PencilArtToolIcons.JointDowels
    Icons.Default.WaterDrop -> PencilArtToolIcons.DrainageCulvert
    Icons.Default.Science -> PencilArtToolIcons.SoilLab
    Icons.Default.Category -> PencilArtToolIcons.AggregateTests
    Icons.Default.Opacity -> PencilArtToolIcons.BitumenTests
    Icons.Default.Factory -> PencilArtToolIcons.AsphaltPlantQc
    Icons.Default.HealthAndSafety -> PencilArtToolIcons.SafetyAudit
    Icons.Default.FactCheck -> PencilArtToolIcons.QcRegister
    Icons.Default.Traffic -> PencilArtToolIcons.RoadFurniture
    Icons.Default.PrecisionManufacturing -> PencilArtToolIcons.EquipmentProd
    Icons.Default.MenuBook -> PencilArtToolIcons.StandardsLibrary
    else -> materialIcon
}
