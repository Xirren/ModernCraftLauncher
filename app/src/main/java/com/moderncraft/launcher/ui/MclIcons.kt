package com.moderncraft.launcher.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object MclIcons {
    /** Material Symbols Rounded Download icon (zero icon-pack bloat). */
    val Download: ImageVector by lazy {
        ImageVector.Builder(
            name = "Download",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                // Downward arrow
                moveTo(12f, 16f)
                lineTo(7f, 11f)
                lineTo(8.4f, 9.55f)
                lineTo(11f, 12.15f)
                verticalLineTo(4f)
                horizontalLineTo(13f)
                verticalLineTo(12.15f)
                lineTo(15.6f, 9.55f)
                lineTo(17f, 11f)
                close()
                // Bottom tray
                moveTo(6f, 20f)
                curveTo(5.45f, 20f, 4.98f, 19.8f, 4.59f, 19.41f)
                curveTo(4.2f, 19.02f, 4f, 18.55f, 4f, 18f)
                verticalLineTo(15f)
                horizontalLineTo(6f)
                verticalLineTo(18f)
                horizontalLineTo(18f)
                verticalLineTo(15f)
                horizontalLineTo(20f)
                verticalLineTo(18f)
                curveTo(20f, 18.55f, 19.8f, 19.02f, 19.41f, 19.41f)
                curveTo(19.02f, 19.8f, 18.55f, 20f, 18f, 20f)
                close()
            }
        }.build()
    }

    /** Material Symbols Rounded Tune/Sliders icon for Control Editor. */
    val Tune: ImageVector by lazy {
        ImageVector.Builder(
            name = "Tune",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(11f, 21f)
                verticalLineTo(15f)
                horizontalLineTo(13f)
                verticalLineTo(17f)
                horizontalLineTo(21f)
                verticalLineTo(19f)
                horizontalLineTo(13f)
                verticalLineTo(21f)
                close()
                moveTo(3f, 19f)
                verticalLineTo(17f)
                horizontalLineTo(9f)
                verticalLineTo(19f)
                close()
                moveTo(7f, 15f)
                verticalLineTo(13f)
                horizontalLineTo(3f)
                verticalLineTo(11f)
                horizontalLineTo(7f)
                verticalLineTo(9f)
                horizontalLineTo(9f)
                verticalLineTo(15f)
                close()
                moveTo(11f, 13f)
                verticalLineTo(11f)
                horizontalLineTo(21f)
                verticalLineTo(13f)
                close()
                moveTo(15f, 9f)
                verticalLineTo(3f)
                horizontalLineTo(17f)
                verticalLineTo(5f)
                horizontalLineTo(21f)
                verticalLineTo(7f)
                horizontalLineTo(17f)
                verticalLineTo(9f)
                close()
                moveTo(3f, 7f)
                verticalLineTo(5f)
                horizontalLineTo(13f)
                verticalLineTo(7f)
                close()
            }
        }.build()
    }

    /** Material Symbols Rounded Arrow Back icon. */
    val ArrowBack: ImageVector by lazy {
        ImageVector.Builder(
            name = "ArrowBack",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7.825f, 13f)
                lineTo(13.425f, 18.6f)
                lineTo(12f, 20f)
                lineTo(4f, 12f)
                lineTo(12f, 4f)
                lineTo(13.425f, 5.4f)
                lineTo(7.825f, 11f)
                horizontalLineTo(20f)
                verticalLineTo(13f)
                close()
            }
        }.build()
    }

    /** Material Symbols Rounded Chevron Right icon. */
    val ChevronRight: ImageVector by lazy {
        ImageVector.Builder(
            name = "ChevronRight",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12.6f, 12f)
                lineTo(8f, 7.4f)
                lineTo(9.4f, 6f)
                lineTo(15.4f, 12f)
                lineTo(9.4f, 18f)
                lineTo(8f, 16.6f)
                close()
            }
        }.build()
    }

    /** Material Symbols Rounded Delete icon. */
    val Delete: ImageVector by lazy {
        ImageVector.Builder(
            name = "Delete",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 21f)
                curveTo(6.45f, 21f, 5.979f, 20.804f, 5.588f, 20.413f)
                curveTo(5.196f, 20.021f, 5f, 19.55f, 5f, 19f)
                verticalLineTo(6f)
                horizontalLineTo(4f)
                verticalLineTo(4f)
                horizontalLineTo(9f)
                verticalLineTo(3f)
                horizontalLineTo(15f)
                verticalLineTo(4f)
                horizontalLineTo(20f)
                verticalLineTo(6f)
                horizontalLineTo(19f)
                verticalLineTo(19f)
                curveTo(19f, 19.55f, 18.804f, 20.021f, 18.413f, 20.413f)
                curveTo(18.021f, 20.804f, 17.55f, 21f, 17f, 21f)
                close()
                moveTo(17f, 6f)
                horizontalLineTo(7f)
                verticalLineTo(19f)
                horizontalLineTo(17f)
                close()
                moveTo(9f, 17f)
                horizontalLineTo(11f)
                verticalLineTo(8f)
                horizontalLineTo(9f)
                close()
                moveTo(13f, 17f)
                horizontalLineTo(15f)
                verticalLineTo(8f)
                horizontalLineTo(13f)
                close()
            }
        }.build()
    }
}
