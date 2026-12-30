package com.nihar.convoy.feature.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Monochrome 2dp-stroke geometric vector icons for the OLED HUD.
 * Drawn directly so no extra `material-icons-extended` dependency or emoji glyphs are needed.
 */
object ConvoyIcons {
    val Fuel: ImageVector by lazy {
        strokeIcon("Fuel") {
            // Pump body
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5f, 20f)
                lineTo(5f, 5f)
                lineTo(13f, 5f)
                lineTo(13f, 20f)
                moveTo(4f, 20f)
                lineTo(14f, 20f)
                moveTo(5f, 10f)
                lineTo(13f, 10f)
                // Hose & nozzle
                moveTo(13f, 12f)
                lineTo(16f, 12f)
                lineTo(16f, 17f)
                arcToRelative(1.5f, 1.5f, 0f, false, false, 3f, 0f)
                lineTo(19f, 9f)
                lineTo(16f, 6f)
            }
        }
    }

    val Stop: ImageVector by lazy {
        strokeIcon("Stop") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.2f, 3f)
                lineTo(15.8f, 3f)
                lineTo(21f, 8.2f)
                lineTo(21f, 15.8f)
                lineTo(15.8f, 21f)
                lineTo(8.2f, 21f)
                lineTo(3f, 15.8f)
                lineTo(3f, 8.2f)
                close()
                moveTo(9.5f, 9.5f)
                lineTo(14.5f, 9.5f)
                lineTo(14.5f, 14.5f)
                lineTo(9.5f, 14.5f)
                close()
            }
        }
    }

    val Hazard: ImageVector by lazy {
        strokeIcon("Hazard") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.5f)
                lineTo(21f, 19.5f)
                lineTo(3f, 19.5f)
                close()
                moveTo(12f, 9.5f)
                lineTo(12f, 14f)
                moveTo(12f, 16.7f)
                lineTo(12f, 16.8f)
            }
        }
    }

    val Wait: ImageVector by lazy {
        strokeIcon("Wait") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3f)
                arcToRelative(9f, 9f, 0f, true, false, 0.01f, 0f)
                moveTo(9.5f, 9f)
                lineTo(9.5f, 15f)
                moveTo(14.5f, 9f)
                lineTo(14.5f, 15f)
            }
        }
    }

    val VolumeOn: ImageVector by lazy {
        strokeIcon("VolumeOn") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 9.5f)
                lineTo(8f, 9.5f)
                lineTo(12.5f, 5.5f)
                lineTo(12.5f, 18.5f)
                lineTo(8f, 14.5f)
                lineTo(4f, 14.5f)
                close()
                moveTo(16f, 9f)
                quadTo(18.5f, 12f, 16f, 15f)
                moveTo(18.5f, 6.5f)
                quadTo(22.5f, 12f, 18.5f, 17.5f)
            }
        }
    }

    val VolumeOff: ImageVector by lazy {
        strokeIcon("VolumeOff") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 9.5f)
                lineTo(8f, 9.5f)
                lineTo(12.5f, 5.5f)
                lineTo(12.5f, 18.5f)
                lineTo(8f, 14.5f)
                lineTo(4f, 14.5f)
                close()
                moveTo(16f, 9.5f)
                lineTo(20.5f, 14.5f)
                moveTo(20.5f, 9.5f)
                lineTo(16f, 14.5f)
            }
        }
    }

    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 14f)
                lineTo(12f, 4f)
                moveTo(8.5f, 7.5f)
                lineTo(12f, 4f)
                lineTo(15.5f, 7.5f)
                moveTo(5f, 13f)
                lineTo(5f, 19.5f)
                lineTo(19f, 19.5f)
                lineTo(19f, 13f)
            }
        }
    }

    val CameraFollow: ImageVector by lazy {
        strokeIcon("CameraFollow") {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 3.5f)
                lineTo(19f, 19.5f)
                lineTo(12f, 15.8f)
                lineTo(5f, 19.5f)
                close()
            }
        }
    }

    val CameraBounds: ImageVector by lazy {
        strokeIcon("CameraBounds") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(4f, 9f)
                lineTo(4f, 4f)
                lineTo(9f, 4f)
                moveTo(15f, 4f)
                lineTo(20f, 4f)
                lineTo(20f, 9f)
                moveTo(20f, 15f)
                lineTo(20f, 20f)
                lineTo(15f, 20f)
                moveTo(9f, 20f)
                lineTo(4f, 20f)
                lineTo(4f, 15f)
                moveTo(11f, 12f)
                arcToRelative(1f, 1f, 0f, true, false, 2f, 0f)
                arcToRelative(1f, 1f, 0f, true, false, -2f, 0f)
            }
        }
    }

    val Recenter: ImageVector by lazy {
        strokeIcon("Recenter") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 6f)
                arcToRelative(6f, 6f, 0f, true, false, 0.01f, 0f)
                moveTo(12f, 2.5f)
                lineTo(12f, 5.5f)
                moveTo(12f, 18.5f)
                lineTo(12f, 21.5f)
                moveTo(2.5f, 12f)
                lineTo(5.5f, 12f)
                moveTo(18.5f, 12f)
                lineTo(21.5f, 12f)
                moveTo(10.5f, 12f)
                arcToRelative(1.5f, 1.5f, 0f, true, false, 3f, 0f)
                arcToRelative(1.5f, 1.5f, 0f, true, false, -3f, 0f)
            }
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }
    }

    val PointerArrowUp: ImageVector by lazy {
        strokeIcon("PointerArrowUp") {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 4f)
                lineTo(20f, 19f)
                lineTo(12f, 15.2f)
                lineTo(4f, 19f)
                close()
            }
        }
    }

    val BatteryWarn: ImageVector by lazy {
        strokeIcon("BatteryWarn") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(3f, 7f)
                lineTo(18f, 7f)
                lineTo(18f, 17f)
                lineTo(3f, 17f)
                close()
                moveTo(21f, 10f)
                lineTo(21f, 14f)
                moveTo(10.5f, 9.5f)
                lineTo(10.5f, 12.6f)
                moveTo(10.5f, 14.8f)
                lineTo(10.5f, 14.9f)
            }
        }
    }

    val Sun: ImageVector by lazy {
        strokeIcon("Sun") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                // Center sun disc
                moveTo(12f, 8f)
                arcToRelative(4f, 4f, 0f, true, false, 0.01f, 0f)
                // Cardinal & diagonal rays
                moveTo(12f, 2.5f)
                lineTo(12f, 4.8f)
                moveTo(12f, 19.2f)
                lineTo(12f, 21.5f)
                moveTo(2.5f, 12f)
                lineTo(4.8f, 12f)
                moveTo(19.2f, 12f)
                lineTo(21.5f, 12f)
                moveTo(5.3f, 5.3f)
                lineTo(6.9f, 6.9f)
                moveTo(17.1f, 17.1f)
                lineTo(18.7f, 18.7f)
                moveTo(18.7f, 5.3f)
                lineTo(17.1f, 6.9f)
                moveTo(6.9f, 17.1f)
                lineTo(5.3f, 18.7f)
            }
        }
    }

    val Moon: ImageVector by lazy {
        strokeIcon("Moon") {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(20.5f, 13.0f)
                arcTo(
                    horizontalEllipseRadius = 8.5f,
                    verticalEllipseRadius = 8.5f,
                    theta = 0f,
                    isMoreThanHalf = true,
                    isPositiveArc = true,
                    x1 = 11.0f,
                    y1 = 3.5f,
                )
                arcTo(
                    horizontalEllipseRadius = 6.6f,
                    verticalEllipseRadius = 6.6f,
                    theta = 0f,
                    isMoreThanHalf = false,
                    isPositiveArc = false,
                    x1 = 20.5f,
                    y1 = 13.0f,
                )
                close()
            }
        }
    }

    private inline fun strokeIcon(
        name: String,
        builder: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(builder).build()
}
