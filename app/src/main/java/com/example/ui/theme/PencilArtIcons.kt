package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Consistent thin hand-sketched line-art icon family for Pencil Art – Graphite Sketch.
 * All icons share a 24x24 viewport, 1.55f stroke width, rounded caps/joins, and subtle
 * organic imperfections so they read like an architect's fine mechanical pencil icons.
 */
object PencilArtIcons {

    private fun sketchIcon(
        name: String,
        builder: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply(builder).build()

    private fun ImageVector.Builder.stroke(
        strokeWidth: Float = 1.55f,
        pathData: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            fillAlpha = 1f,
            stroke = SolidColor(Color.Black),
            strokeAlpha = 1f,
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathFillType = PathFillType.NonZero,
            pathBuilder = pathData
        )
    }

    val Home: ImageVector by lazy {
        sketchIcon("PencilHome") {
            stroke {
                moveTo(3.2f, 10.6f)
                lineTo(11.9f, 3.3f)
                lineTo(20.8f, 10.4f)
            }
            stroke {
                moveTo(5.5f, 9.8f)
                lineTo(5.7f, 20.1f)
                lineTo(18.4f, 20.0f)
                lineTo(18.6f, 9.7f)
            }
            stroke(1.4f) {
                moveTo(9.8f, 20.0f)
                lineTo(9.9f, 13.7f)
                lineTo(14.3f, 13.8f)
                lineTo(14.2f, 20.0f)
            }
        }
    }

    val Camera: ImageVector by lazy {
        sketchIcon("PencilCamera") {
            stroke {
                moveTo(3.2f, 8.2f)
                lineTo(7.4f, 8.0f)
                lineTo(9.2f, 5.2f)
                lineTo(14.8f, 5.3f)
                lineTo(16.6f, 8.0f)
                lineTo(20.8f, 8.2f)
                lineTo(20.6f, 19.0f)
                lineTo(3.4f, 18.9f)
                close()
            }
            stroke {
                moveTo(12.0f, 9.9f)
                curveTo(14.2f, 9.8f, 15.9f, 11.4f, 15.8f, 13.6f)
                curveTo(15.7f, 15.6f, 14.1f, 17.1f, 12.0f, 17.0f)
                curveTo(9.8f, 17.1f, 8.3f, 15.5f, 8.4f, 13.4f)
                curveTo(8.5f, 11.4f, 10.0f, 9.9f, 12.0f, 9.9f)
            }
            stroke(1.3f) {
                moveTo(17.8f, 10.6f)
                lineTo(18.2f, 10.6f)
            }
        }
    }

    val Gallery: ImageVector by lazy {
        sketchIcon("PencilGallery") {
            stroke {
                moveTo(3.6f, 5.2f)
                lineTo(20.5f, 5.0f)
                lineTo(20.3f, 18.8f)
                lineTo(3.5f, 18.9f)
                close()
            }
            stroke(1.4f) {
                moveTo(4.5f, 16.5f)
                lineTo(9.3f, 11.4f)
                lineTo(13.0f, 15.0f)
                lineTo(15.8f, 12.6f)
                lineTo(19.6f, 16.6f)
            }
            stroke(1.4f) {
                moveTo(8.2f, 8.1f)
                curveTo(9.1f, 8.1f, 9.7f, 8.8f, 9.6f, 9.6f)
                curveTo(9.6f, 10.4f, 8.9f, 11.0f, 8.1f, 10.9f)
                curveTo(7.3f, 10.9f, 6.8f, 10.2f, 6.8f, 9.4f)
                curveTo(6.9f, 8.6f, 7.5f, 8.1f, 8.2f, 8.1f)
            }
        }
    }

    val Settings: ImageVector by lazy {
        sketchIcon("PencilSettings") {
            stroke {
                moveTo(12.0f, 8.8f)
                curveTo(13.9f, 8.7f, 15.3f, 10.2f, 15.2f, 12.0f)
                curveTo(15.2f, 13.8f, 13.8f, 15.3f, 12.0f, 15.2f)
                curveTo(10.1f, 15.2f, 8.7f, 13.8f, 8.8f, 12.0f)
                curveTo(8.8f, 10.2f, 10.2f, 8.8f, 12.0f, 8.8f)
            }
            stroke(1.45f) {
                moveTo(12.0f, 3.2f)
                lineTo(12.1f, 5.9f)
                moveTo(12.0f, 18.1f)
                lineTo(11.9f, 20.8f)
                moveTo(3.2f, 12.0f)
                lineTo(5.9f, 11.9f)
                moveTo(18.1f, 12.1f)
                lineTo(20.8f, 12.0f)
                moveTo(5.8f, 5.8f)
                lineTo(7.7f, 7.7f)
                moveTo(16.3f, 16.3f)
                lineTo(18.2f, 18.2f)
                moveTo(18.2f, 5.8f)
                lineTo(16.3f, 7.7f)
                moveTo(7.7f, 16.3f)
                lineTo(5.8f, 18.2f)
            }
        }
    }

    val Pencil: ImageVector by lazy {
        sketchIcon("PencilTip") {
            stroke {
                moveTo(4.2f, 19.8f)
                lineTo(5.3f, 15.4f)
                lineTo(16.6f, 4.1f)
                lineTo(19.9f, 7.4f)
                lineTo(8.6f, 18.7f)
                close()
            }
            stroke(1.35f) {
                moveTo(14.3f, 6.4f)
                lineTo(17.6f, 9.7f)
                moveTo(5.5f, 15.4f)
                lineTo(8.6f, 18.5f)
            }
        }
    }

    val NavigationArrow: ImageVector by lazy {
        sketchIcon("PencilNavigation") {
            stroke {
                moveTo(12.1f, 3.1f)
                lineTo(19.4f, 19.8f)
                lineTo(12.0f, 16.2f)
                lineTo(4.6f, 19.7f)
                close()
            }
        }
    }

    val GpsCrosshair: ImageVector by lazy {
        sketchIcon("PencilGps") {
            stroke {
                moveTo(12.0f, 6.2f)
                curveTo(15.2f, 6.1f, 17.9f, 8.8f, 17.8f, 12.0f)
                curveTo(17.8f, 15.2f, 15.2f, 17.9f, 12.0f, 17.8f)
                curveTo(8.8f, 17.8f, 6.1f, 15.2f, 6.2f, 12.0f)
                curveTo(6.2f, 8.8f, 8.8f, 6.2f, 12.0f, 6.2f)
            }
            stroke(1.45f) {
                moveTo(12.0f, 2.8f)
                lineTo(12.0f, 6.2f)
                moveTo(12.0f, 17.8f)
                lineTo(12.0f, 21.2f)
                moveTo(2.8f, 12.0f)
                lineTo(6.2f, 12.0f)
                moveTo(17.8f, 12.0f)
                lineTo(21.2f, 12.0f)
            }
            stroke(1.7f) {
                moveTo(11.6f, 12.0f)
                lineTo(12.4f, 12.0f)
            }
        }
    }

    val Satellite: ImageVector by lazy {
        sketchIcon("PencilSatellite") {
            stroke {
                moveTo(9.2f, 9.2f)
                lineTo(14.8f, 14.8f)
                moveTo(5.0f, 14.2f)
                lineTo(9.8f, 9.4f)
                lineTo(7.4f, 7.0f)
                lineTo(2.8f, 11.8f)
                close()
                moveTo(16.6f, 17.0f)
                lineTo(21.2f, 12.2f)
                lineTo(18.8f, 9.8f)
                lineTo(14.2f, 14.4f)
                close()
            }
            stroke(1.3f) {
                moveTo(10.8f, 4.0f)
                curveTo(14.0f, 3.8f, 16.9f, 5.2f, 19.0f, 7.4f)
                moveTo(11.8f, 7.0f)
                curveTo(13.6f, 7.0f, 15.2f, 7.8f, 16.4f, 9.0f)
            }
        }
    }

    val SpeedGauge: ImageVector by lazy {
        sketchIcon("PencilSpeed") {
            stroke {
                moveTo(4.0f, 17.6f)
                curveTo(3.3f, 13.0f, 5.5f, 8.2f, 9.8f, 6.4f)
                curveTo(14.1f, 4.6f, 19.2f, 6.6f, 20.5f, 11.2f)
                curveTo(21.0f, 13.3f, 20.7f, 15.6f, 20.0f, 17.6f)
            }
            stroke(1.6f) {
                moveTo(12.0f, 15.4f)
                lineTo(16.3f, 10.6f)
            }
            stroke(1.5f) {
                moveTo(11.2f, 15.8f)
                curveTo(11.2f, 15.2f, 12.8f, 15.2f, 12.8f, 15.8f)
                curveTo(12.8f, 16.6f, 11.2f, 16.6f, 11.2f, 15.8f)
            }
        }
    }

    val Menu: ImageVector by lazy {
        sketchIcon("PencilMenu") {
            stroke {
                moveTo(3.8f, 6.5f)
                lineTo(20.1f, 6.3f)
                moveTo(3.9f, 12.0f)
                lineTo(17.8f, 12.2f)
                moveTo(3.7f, 17.6f)
                lineTo(20.2f, 17.4f)
            }
        }
    }

    val MapFold: ImageVector by lazy {
        sketchIcon("PencilMap") {
            stroke {
                moveTo(3.4f, 6.2f)
                lineTo(8.9f, 4.2f)
                lineTo(15.1f, 6.6f)
                lineTo(20.6f, 4.6f)
                lineTo(20.5f, 17.9f)
                lineTo(15.0f, 19.8f)
                lineTo(9.0f, 17.4f)
                lineTo(3.5f, 19.5f)
                close()
            }
            stroke(1.3f) {
                moveTo(9.0f, 4.5f)
                lineTo(9.0f, 17.2f)
                moveTo(15.0f, 6.8f)
                lineTo(15.0f, 19.5f)
            }
        }
    }

    val ChainageMarker: ImageVector by lazy {
        sketchIcon("PencilChainage") {
            stroke {
                moveTo(4.0f, 12.0f)
                lineTo(20.0f, 11.9f)
                moveTo(7.4f, 8.2f)
                lineTo(7.5f, 15.8f)
                moveTo(12.0f, 6.0f)
                lineTo(12.0f, 18.0f)
                moveTo(16.6f, 8.4f)
                lineTo(16.5f, 15.6f)
            }
        }
    }

    val Survey: ImageVector by lazy {
        sketchIcon("PencilSurvey") {
            stroke {
                moveTo(5.0f, 4.2f)
                lineTo(19.0f, 4.4f)
                lineTo(18.8f, 19.8f)
                lineTo(5.2f, 19.7f)
                close()
            }
            stroke(1.35f) {
                moveTo(8.4f, 9.0f)
                lineTo(15.8f, 9.0f)
                moveTo(8.4f, 12.6f)
                lineTo(14.5f, 12.7f)
                moveTo(8.4f, 16.0f)
                lineTo(12.2f, 16.1f)
            }
        }
    }

    val Projects: ImageVector by lazy {
        sketchIcon("PencilProjects") {
            stroke {
                moveTo(3.4f, 6.4f)
                lineTo(9.8f, 6.4f)
                lineTo(11.6f, 8.4f)
                lineTo(20.6f, 8.5f)
                lineTo(20.4f, 19.0f)
                lineTo(3.5f, 18.9f)
                close()
            }
        }
    }

    val Calibration: ImageVector by lazy {
        sketchIcon("PencilCalibration") {
            stroke {
                moveTo(4.0f, 16.4f)
                lineTo(16.4f, 4.0f)
                lineTo(20.0f, 7.6f)
                lineTo(7.6f, 20.0f)
                close()
            }
            stroke(1.3f) {
                moveTo(8.5f, 11.9f)
                lineTo(10.6f, 14.0f)
                moveTo(11.5f, 8.9f)
                lineTo(13.6f, 11.0f)
                moveTo(14.3f, 6.1f)
                lineTo(16.2f, 8.0f)
            }
        }
    }

    val Voice: ImageVector by lazy {
        sketchIcon("PencilVoice") {
            stroke {
                moveTo(9.4f, 6.4f)
                curveTo(9.4f, 4.2f, 14.6f, 4.2f, 14.6f, 6.4f)
                lineTo(14.5f, 12.2f)
                curveTo(14.5f, 14.4f, 9.5f, 14.4f, 9.5f, 12.2f)
                close()
            }
            stroke {
                moveTo(6.5f, 11.6f)
                curveTo(6.5f, 16.8f, 17.5f, 16.8f, 17.5f, 11.6f)
                moveTo(12.0f, 16.4f)
                lineTo(12.0f, 20.2f)
                moveTo(8.8f, 20.2f)
                lineTo(15.2f, 20.1f)
            }
        }
    }

    val Alarm: ImageVector by lazy {
        sketchIcon("PencilAlarm") {
            stroke {
                moveTo(12.0f, 5.2f)
                curveTo(8.6f, 5.2f, 6.4f, 7.8f, 6.4f, 11.5f)
                lineTo(5.8f, 16.8f)
                lineTo(18.2f, 16.8f)
                lineTo(17.6f, 11.5f)
                curveTo(17.6f, 7.8f, 15.4f, 5.2f, 12.0f, 5.2f)
            }
            stroke(1.45f) {
                moveTo(10.0f, 18.6f)
                curveTo(10.4f, 20.2f, 13.6f, 20.2f, 14.0f, 18.6f)
                moveTo(12.0f, 3.0f)
                lineTo(12.0f, 5.0f)
            }
        }
    }

    val Storage: ImageVector by lazy {
        sketchIcon("PencilStorage") {
            stroke {
                moveTo(5.0f, 6.8f)
                curveTo(5.0f, 4.4f, 19.0f, 4.4f, 19.0f, 6.8f)
                curveTo(19.0f, 9.2f, 5.0f, 9.2f, 5.0f, 6.8f)
                moveTo(5.0f, 6.8f)
                lineTo(5.0f, 17.2f)
                curveTo(5.0f, 19.6f, 19.0f, 19.6f, 19.0f, 17.2f)
                lineTo(19.0f, 6.8f)
            }
            stroke(1.3f) {
                moveTo(5.1f, 12.0f)
                curveTo(5.1f, 14.4f, 18.9f, 14.4f, 18.9f, 12.0f)
            }
        }
    }

    val Update: ImageVector by lazy {
        sketchIcon("PencilUpdate") {
            stroke {
                moveTo(19.2f, 10.6f)
                curveTo(18.5f, 6.6f, 14.9f, 3.8f, 10.8f, 4.3f)
                curveTo(6.9f, 4.8f, 4.1f, 8.2f, 4.3f, 12.1f)
                curveTo(4.5f, 16.0f, 7.8f, 19.4f, 12.0f, 19.6f)
                curveTo(15.2f, 19.7f, 17.8f, 17.8f, 18.8f, 15.2f)
            }
            stroke(1.45f) {
                moveTo(15.6f, 10.5f)
                lineTo(19.4f, 10.8f)
                lineTo(19.6f, 6.8f)
            }
        }
    }

    val WeatherSunCloud: ImageVector by lazy {
        sketchIcon("PencilWeather") {
            stroke(1.35f) {
                moveTo(8.4f, 5.4f)
                curveTo(10.6f, 5.4f, 12.0f, 6.8f, 12.0f, 8.8f)
                moveTo(8.4f, 3.0f)
                lineTo(8.4f, 4.1f)
                moveTo(4.2f, 8.8f)
                lineTo(3.0f, 8.8f)
                moveTo(5.2f, 5.2f)
                lineTo(4.4f, 4.4f)
            }
            stroke {
                moveTo(7.4f, 18.0f)
                lineTo(17.8f, 18.0f)
                curveTo(19.8f, 18.0f, 20.6f, 15.0f, 18.4f, 14.2f)
                curveTo(18.6f, 11.4f, 15.2f, 10.0f, 13.0f, 11.8f)
                curveTo(11.4f, 9.8f, 7.6f, 10.6f, 7.0f, 13.6f)
                curveTo(4.6f, 14.0f, 4.8f, 18.0f, 7.4f, 18.0f)
            }
        }
    }
}
