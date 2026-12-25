package app.duet.mobile.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Crisp 24dp Material-style player icons with zero extra library dependencies. */
internal object PlayerIcons {
    val Pause: ImageVector by lazy {
        icon("Pause") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 5f)
                horizontalLineTo(10f)
                verticalLineTo(19f)
                horizontalLineTo(6f)
                close()
                moveTo(14f, 5f)
                horizontalLineTo(18f)
                verticalLineTo(19f)
                horizontalLineTo(14f)
                close()
            }
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 18f)
                lineTo(14.5f, 12f)
                lineTo(6f, 6f)
                close()
                moveTo(16f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(18f)
                horizontalLineTo(16f)
                close()
            }
        }
    }

    val SkipPrevious: ImageVector by lazy {
        icon("SkipPrevious") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 6f)
                horizontalLineTo(8f)
                verticalLineTo(18f)
                horizontalLineTo(6f)
                close()
                moveTo(9.5f, 12f)
                lineTo(18f, 18f)
                verticalLineTo(6f)
                close()
            }
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(10.59f, 9.17f)
                lineTo(5.41f, 4f)
                lineTo(4f, 5.41f)
                lineTo(9.17f, 10.58f)
                close()
                moveTo(14.5f, 4f)
                lineTo(16.54f, 6.04f)
                lineTo(4f, 18.59f)
                lineTo(5.41f, 20f)
                lineTo(17.96f, 7.46f)
                lineTo(20f, 9.5f)
                verticalLineTo(4f)
                close()
                moveTo(14.83f, 13.41f)
                lineTo(13.42f, 14.82f)
                lineTo(16.55f, 17.95f)
                lineTo(14.5f, 20f)
                horizontalLineTo(20f)
                verticalLineTo(14.5f)
                lineTo(17.96f, 16.54f)
                close()
            }
        }
    }

    val Repeat: ImageVector by lazy {
        icon("Repeat") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 7f)
                horizontalLineTo(17f)
                verticalLineTo(10f)
                lineTo(21f, 6f)
                lineTo(17f, 2f)
                verticalLineTo(5f)
                horizontalLineTo(5f)
                verticalLineTo(11f)
                horizontalLineTo(7f)
                close()
                moveTo(17f, 17f)
                horizontalLineTo(7f)
                verticalLineTo(14f)
                lineTo(3f, 18f)
                lineTo(7f, 22f)
                verticalLineTo(19f)
                horizontalLineTo(19f)
                verticalLineTo(13f)
                horizontalLineTo(17f)
                close()
            }
        }
    }

    val RepeatOne: ImageVector by lazy {
        icon("RepeatOne") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 7f)
                horizontalLineTo(17f)
                verticalLineTo(10f)
                lineTo(21f, 6f)
                lineTo(17f, 2f)
                verticalLineTo(5f)
                horizontalLineTo(5f)
                verticalLineTo(11f)
                horizontalLineTo(7f)
                close()
                moveTo(17f, 17f)
                horizontalLineTo(7f)
                verticalLineTo(14f)
                lineTo(3f, 18f)
                lineTo(7f, 22f)
                verticalLineTo(19f)
                horizontalLineTo(19f)
                verticalLineTo(13f)
                horizontalLineTo(17f)
                close()
                moveTo(13f, 15f)
                verticalLineTo(9f)
                horizontalLineTo(12f)
                lineTo(10f, 10f)
                verticalLineTo(11f)
                horizontalLineTo(11.5f)
                verticalLineTo(15f)
                close()
            }
        }
    }

    val QueueMusic: ImageVector by lazy {
        icon("QueueMusic") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 6f)
                horizontalLineTo(15f)
                verticalLineTo(8f)
                horizontalLineTo(3f)
                close()
                moveTo(3f, 10f)
                horizontalLineTo(15f)
                verticalLineTo(12f)
                horizontalLineTo(3f)
                close()
                moveTo(3f, 14f)
                horizontalLineTo(11f)
                verticalLineTo(16f)
                horizontalLineTo(3f)
                close()
                moveTo(17f, 6f)
                verticalLineTo(14.18f)
                curveTo(16.69f, 14.07f, 16.35f, 14f, 16f, 14f)
                curveTo(14.34f, 14f, 13f, 15.34f, 13f, 17f)
                curveTo(13f, 18.66f, 14.34f, 20f, 16f, 20f)
                curveTo(17.66f, 20f, 19f, 18.66f, 19f, 17f)
                verticalLineTo(8f)
                horizontalLineTo(22f)
                verticalLineTo(6f)
                close()
            }
        }
    }

    val Timer: ImageVector by lazy {
        icon("Timer") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(9f, 1f)
                horizontalLineTo(15f)
                verticalLineTo(3f)
                horizontalLineTo(9f)
                close()
                moveTo(11f, 8f)
                horizontalLineTo(13f)
                verticalLineTo(14f)
                horizontalLineTo(11f)
                close()
                moveTo(19.03f, 7.39f)
                lineTo(20.45f, 5.97f)
                curveTo(20.02f, 5.46f, 19.55f, 4.98f, 19.04f, 4.56f)
                lineTo(17.62f, 5.98f)
                curveTo(16.07f, 4.74f, 14.12f, 4f, 12f, 4f)
                curveTo(7.03f, 4f, 3f, 8.03f, 3f, 13f)
                curveTo(3f, 17.97f, 7.02f, 22f, 12f, 22f)
                curveTo(16.98f, 22f, 21f, 17.97f, 21f, 13f)
                curveTo(21f, 10.88f, 20.26f, 8.93f, 19.03f, 7.39f)
                close()
                moveTo(12f, 20f)
                curveTo(8.13f, 20f, 5f, 16.87f, 5f, 13f)
                curveTo(5f, 9.13f, 8.13f, 6f, 12f, 6f)
                curveTo(15.87f, 6f, 19f, 9.13f, 19f, 13f)
                curveTo(19f, 16.87f, 15.87f, 20f, 12f, 20f)
                close()
            }
        }
    }

    val ExpandMore: ImageVector by lazy {
        icon("ExpandMore") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(16.59f, 8.59f)
                lineTo(12f, 13.17f)
                lineTo(7.41f, 8.59f)
                lineTo(6f, 10f)
                lineTo(12f, 16f)
                lineTo(18f, 10f)
                close()
            }
        }
    }

    val HeartFilled: ImageVector by lazy {
        icon("HeartFilled") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 21.35f)
                lineTo(10.55f, 20.03f)
                curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
                curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
                curveTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
                curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
                curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
                curveTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
                close()
            }
        }
    }

    val HeartOutline: ImageVector by lazy {
        icon("HeartOutline") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(16.5f, 3f)
                curveTo(14.76f, 3f, 13.09f, 3.81f, 12f, 5.09f)
                curveTo(10.91f, 3.81f, 9.24f, 3f, 7.5f, 3f)
                curveTo(4.42f, 3f, 2f, 5.42f, 2f, 8.5f)
                curveTo(2f, 12.28f, 5.4f, 15.36f, 10.55f, 20.04f)
                lineTo(12f, 21.35f)
                lineTo(13.45f, 20.03f)
                curveTo(18.6f, 15.36f, 22f, 12.28f, 22f, 8.5f)
                curveTo(22f, 5.42f, 19.58f, 3f, 16.5f, 3f)
                close()
                moveTo(12.1f, 18.55f)
                lineTo(12f, 18.65f)
                lineTo(11.9f, 18.55f)
                curveTo(7.14f, 14.24f, 4f, 11.39f, 4f, 8.5f)
                curveTo(4f, 6.5f, 5.5f, 5f, 7.5f, 5f)
                curveTo(9.04f, 5f, 10.54f, 5.99f, 11.07f, 7.36f)
                horizontalLineTo(12.94f)
                curveTo(13.46f, 5.99f, 14.96f, 5f, 16.5f, 5f)
                curveTo(18.5f, 5f, 20f, 6.5f, 20f, 8.5f)
                curveTo(20f, 11.39f, 16.86f, 14.24f, 12.1f, 18.55f)
                close()
            }
        }
    }

    /** Crossed-out heart icon for Dislike ("Не нравится"). */
    val HeartOff: ImageVector by lazy {
        icon("HeartOff") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(2.81f, 2.81f)
                lineTo(1.39f, 4.22f)
                lineTo(3.43f, 6.26f)
                curveTo(2.53f, 7.21f, 2f, 8.47f, 2f, 9.85f)
                curveTo(2f, 13.4f, 5.4f, 16.45f, 10.55f, 21.1f)
                lineTo(12f, 22.4f)
                lineTo(13.45f, 21.08f)
                curveTo(14.8f, 19.85f, 16.03f, 18.73f, 17.1f, 17.65f)
                lineTo(19.78f, 20.33f)
                lineTo(21.19f, 18.92f)
                close()
                moveTo(12f, 19.7f)
                lineTo(11.9f, 19.6f)
                curveTo(7.14f, 15.3f, 4f, 12.45f, 4f, 9.55f)
                curveTo(4f, 8.85f, 4.24f, 8.18f, 4.68f, 7.64f)
                lineTo(15.65f, 18.61f)
                curveTo(14.58f, 19.65f, 13.38f, 20.7f, 12f, 19.7f)
                close()
                moveTo(16.5f, 4f)
                curveTo(14.76f, 4f, 13.09f, 4.81f, 12f, 6.09f)
                curveTo(11.15f, 5.1f, 9.93f, 4.35f, 8.58f, 4.1f)
                lineTo(10.35f, 5.87f)
                curveTo(10.67f, 6.13f, 10.92f, 6.46f, 11.07f, 6.86f)
                horizontalLineTo(12.94f)
                curveTo(13.46f, 5.49f, 14.96f, 4.5f, 16.5f, 4.5f)
                curveTo(18.5f, 4.5f, 20f, 6f, 20f, 8f)
                curveTo(20f, 10.22f, 18.42f, 12.23f, 15.62f, 14.84f)
                lineTo(17.04f, 16.26f)
                curveTo(20.17f, 13.34f, 22f, 10.97f, 22f, 8f)
                curveTo(22f, 5.42f, 19.58f, 4f, 16.5f, 4f)
                close()
            }
        }
    }

    /** Wave / audio spectrum icon for the leftmost "Волна" tab. */
    val Wave: ImageVector by lazy {
        icon("Wave") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 10f)
                horizontalLineTo(5f)
                verticalLineTo(14f)
                horizontalLineTo(3f)
                close()
                moveTo(7f, 6f)
                horizontalLineTo(9f)
                verticalLineTo(18f)
                horizontalLineTo(7f)
                close()
                moveTo(11f, 3f)
                horizontalLineTo(13f)
                verticalLineTo(21f)
                horizontalLineTo(11f)
                close()
                moveTo(15f, 7f)
                horizontalLineTo(17f)
                verticalLineTo(17f)
                horizontalLineTo(15f)
                close()
                moveTo(19f, 10f)
                horizontalLineTo(21f)
                verticalLineTo(14f)
                horizontalLineTo(19f)
                close()
            }
        }
    }

    val Tune: ImageVector by lazy {
        icon("Tune") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 17f)
                verticalLineTo(19f)
                horizontalLineTo(9f)
                verticalLineTo(17f)
                close()
                moveTo(3f, 5f)
                verticalLineTo(7f)
                horizontalLineTo(13f)
                verticalLineTo(5f)
                close()
                moveTo(13f, 21f)
                verticalLineTo(19f)
                horizontalLineTo(21f)
                verticalLineTo(17f)
                horizontalLineTo(13f)
                verticalLineTo(15f)
                horizontalLineTo(11f)
                verticalLineTo(21f)
                close()
                moveTo(7f, 9f)
                verticalLineTo(11f)
                horizontalLineTo(3f)
                verticalLineTo(13f)
                horizontalLineTo(7f)
                verticalLineTo(15f)
                horizontalLineTo(9f)
                verticalLineTo(9f)
                close()
                moveTo(21f, 13f)
                verticalLineTo(11f)
                horizontalLineTo(11f)
                verticalLineTo(13f)
                close()
                moveTo(15f, 9f)
                horizontalLineTo(17f)
                verticalLineTo(7f)
                horizontalLineTo(21f)
                verticalLineTo(5f)
                horizontalLineTo(17f)
                verticalLineTo(3f)
                horizontalLineTo(15f)
                close()
            }
        }
    }

    val Palette: ImageVector by lazy {
        icon("Palette") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f)
                curveTo(7.03f, 3f, 3f, 7.03f, 3f, 12f)
                reflectiveCurveTo(7.03f, 21f, 12f, 21f)
                curveTo(12.83f, 21f, 13.5f, 20.33f, 13.5f, 19.5f)
                curveTo(13.5f, 19.11f, 13.35f, 18.76f, 13.11f, 18.49f)
                curveTo(12.88f, 18.23f, 12.73f, 17.88f, 12.73f, 17.5f)
                curveTo(12.73f, 16.67f, 13.4f, 16f, 14.23f, 16f)
                horizontalLineTo(16f)
                curveTo(18.76f, 16f, 21f, 13.76f, 21f, 11f)
                curveTo(21f, 6.58f, 16.97f, 3f, 12f, 3f)
                close()
                moveTo(6.5f, 12f)
                curveTo(5.67f, 12f, 5f, 11.33f, 5f, 10.5f)
                reflectiveCurveTo(5.67f, 9f, 6.5f, 9f)
                reflectiveCurveTo(8f, 9.67f, 8f, 10.5f)
                reflectiveCurveTo(7.33f, 12f, 6.5f, 12f)
                close()
                moveTo(9.5f, 8f)
                curveTo(8.67f, 8f, 8f, 7.33f, 8f, 6.5f)
                reflectiveCurveTo(8.67f, 5f, 9.5f, 5f)
                reflectiveCurveTo(11f, 5.67f, 11f, 6.5f)
                reflectiveCurveTo(10.33f, 8f, 9.5f, 8f)
                close()
                moveTo(14.5f, 8f)
                curveTo(13.67f, 8f, 13f, 7.33f, 13f, 6.5f)
                reflectiveCurveTo(13.67f, 5f, 14.5f, 5f)
                reflectiveCurveTo(16f, 5.67f, 16f, 6.5f)
                reflectiveCurveTo(15.33f, 8f, 14.5f, 8f)
                close()
                moveTo(17.5f, 12f)
                curveTo(16.67f, 12f, 16f, 11.33f, 16f, 10.5f)
                reflectiveCurveTo(16.67f, 9f, 17.5f, 9f)
                reflectiveCurveTo(19f, 9.67f, 19f, 10.5f)
                reflectiveCurveTo(18.33f, 12f, 17.5f, 12f)
                close()
            }
        }
    }

    val Lyrics: ImageVector by lazy {
        icon("Lyrics") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(14f, 2f)
                horizontalLineTo(4f)
                curveTo(2.9f, 2f, 2f, 2.9f, 2f, 4f)
                verticalLineTo(20f)
                lineTo(6f, 16f)
                horizontalLineTo(14f)
                curveTo(15.1f, 16f, 16f, 15.1f, 16f, 14f)
                verticalLineTo(4f)
                curveTo(16f, 2.9f, 15.1f, 2f, 14f, 2f)
                close()
                moveTo(14f, 14f)
                horizontalLineTo(5.17f)
                lineTo(4f, 15.17f)
                verticalLineTo(4f)
                horizontalLineTo(14f)
                close()
                moveTo(6f, 7f)
                horizontalLineTo(12f)
                verticalLineTo(8.5f)
                horizontalLineTo(6f)
                close()
                moveTo(6f, 10f)
                horizontalLineTo(10f)
                verticalLineTo(11.5f)
                horizontalLineTo(6f)
                close()
                moveTo(20f, 6f)
                verticalLineTo(14.55f)
                curveTo(19.41f, 14.21f, 18.73f, 14f, 18f, 14f)
                curveTo(15.79f, 14f, 14f, 15.79f, 14f, 18f)
                reflectiveCurveTo(15.79f, 22f, 18f, 22f)
                reflectiveCurveTo(22f, 20.21f, 22f, 18f)
                verticalLineTo(8f)
                horizontalLineTo(24f)
                verticalLineTo(6f)
                close()
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 20f)
                horizontalLineTo(19f)
                verticalLineTo(18f)
                horizontalLineTo(5f)
                close()
                moveTo(19f, 9f)
                horizontalLineTo(15f)
                verticalLineTo(3f)
                horizontalLineTo(9f)
                verticalLineTo(9f)
                horizontalLineTo(5f)
                lineTo(12f, 16f)
                close()
            }
        }
    }

    val DownloadDone: ImageVector by lazy {
        icon("DownloadDone") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5f, 18f)
                horizontalLineTo(19f)
                verticalLineTo(20f)
                horizontalLineTo(5f)
                close()
                moveTo(9.6f, 15.3f)
                lineTo(5f, 10.7f)
                lineTo(7f, 8.8f)
                lineTo(9.6f, 11.4f)
                lineTo(17f, 4f)
                lineTo(19f, 6f)
                close()
            }
        }
    }

    val PlaylistAdd: ImageVector by lazy {
        icon("PlaylistAdd") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(14f, 10f)
                horizontalLineTo(3f)
                verticalLineTo(12f)
                horizontalLineTo(14f)
                close()
                moveTo(14f, 6f)
                horizontalLineTo(3f)
                verticalLineTo(8f)
                horizontalLineTo(14f)
                close()
                moveTo(18f, 14f)
                verticalLineTo(10f)
                horizontalLineTo(16f)
                verticalLineTo(14f)
                horizontalLineTo(12f)
                verticalLineTo(16f)
                horizontalLineTo(16f)
                verticalLineTo(20f)
                horizontalLineTo(18f)
                verticalLineTo(16f)
                horizontalLineTo(22f)
                verticalLineTo(14f)
                close()
                moveTo(3f, 16f)
                horizontalLineTo(10f)
                verticalLineTo(14f)
                horizontalLineTo(3f)
                close()
            }
        }
    }

    val CloudOff: ImageVector by lazy {
        icon("CloudOff") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(2.4f, 3.8f)
                lineTo(3.8f, 2.4f)
                lineTo(21.6f, 20.2f)
                lineTo(20.2f, 21.6f)
                lineTo(17.7f, 19.1f)
                horizontalLineTo(6f)
                curveTo(3.24f, 19.1f, 1f, 16.86f, 1f, 14.1f)
                curveTo(1f, 11.54f, 2.94f, 9.43f, 5.44f, 9.14f)
                lineTo(5.7f, 8.6f)
                lineTo(2.4f, 3.8f)
                close()
                moveTo(19.35f, 10.04f)
                curveTo(18.67f, 6.59f, 15.64f, 4f, 12f, 4f)
                curveTo(10.52f, 4f, 9.15f, 4.43f, 8f, 5.17f)
                lineTo(9.45f, 6.62f)
                curveTo(10.22f, 6.23f, 11.08f, 6f, 12f, 6f)
                curveTo(15.04f, 6f, 17.5f, 8.46f, 17.5f, 11.5f)
                verticalLineTo(12f)
                horizontalLineTo(19f)
                curveTo(20.66f, 12f, 22f, 13.34f, 22f, 15f)
                curveTo(22f, 16.13f, 21.37f, 17.11f, 20.44f, 17.62f)
                lineTo(21.9f, 19.08f)
                curveTo(23.19f, 18.17f, 24f, 16.68f, 24f, 15f)
                curveTo(24f, 12.36f, 21.95f, 10.22f, 19.35f, 10.04f)
                close()
            }
        }
    }

    val Folder: ImageVector by lazy {
        icon("Folder") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(10f, 4f)
                horizontalLineTo(4f)
                curveTo(2.9f, 4f, 2f, 4.9f, 2f, 6f)
                verticalLineTo(18f)
                curveTo(2f, 19.1f, 2.9f, 20f, 4f, 20f)
                horizontalLineTo(20f)
                curveTo(21.1f, 20f, 22f, 19.1f, 22f, 18f)
                verticalLineTo(8f)
                curveTo(22f, 6.9f, 21.1f, 6f, 20f, 6f)
                horizontalLineTo(12f)
                close()
            }
        }
    }

    val Sort: ImageVector by lazy {
        icon("Sort") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(3f, 18f)
                horizontalLineTo(9f)
                verticalLineTo(16f)
                horizontalLineTo(3f)
                close()
                moveTo(3f, 6f)
                verticalLineTo(8f)
                horizontalLineTo(21f)
                verticalLineTo(6f)
                close()
                moveTo(3f, 13f)
                horizontalLineTo(15f)
                verticalLineTo(11f)
                horizontalLineTo(3f)
                close()
            }
        }
    }

    private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
}
