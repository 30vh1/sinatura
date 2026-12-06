package app.pdfsigner.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** A few line icons not in material-icons-core, drawn on a 24×24 grid with 2px rounded strokes. */
object AppIcons {
    private fun icon(name: String, block: ImageVector.Builder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

    private fun ImageVector.Builder.stroke(pathBuilder: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = pathBuilder)

    val Document: ImageVector by lazy {
        icon("Document") {
            stroke {
                moveTo(14f, 3f); lineTo(7f, 3f); arcToRelative(2f, 2f, 0f, false, false, -2f, 2f); lineTo(5f, 19f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f); lineTo(17f, 21f); arcToRelative(2f, 2f, 0f, false, false, 2f, -2f)
                lineTo(19f, 8f); close()
            }
            stroke { moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f) }
            stroke { moveTo(9f, 13f); lineTo(15f, 13f); moveTo(9f, 17f); lineTo(13f, 17f) }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            stroke { moveTo(12f, 4f); lineTo(12f, 15f); moveTo(7.5f, 10.5f); lineTo(12f, 15f); lineTo(16.5f, 10.5f) }
            stroke { moveTo(5f, 19f); lineTo(19f, 19f) }
        }
    }

    val Key: ImageVector by lazy {
        icon("Key") {
            stroke {
                moveTo(10.5f, 13.5f); arcToRelative(4.5f, 4.5f, 0f, true, true, 3f, -3f)
                lineTo(21f, 3f); moveTo(17f, 7f); lineTo(19.5f, 9.5f); moveTo(14.5f, 9.5f); lineTo(16.5f, 11.5f)
            }
            stroke { moveTo(7f, 17f); arcToRelative(0.5f, 0.5f, 0f, true, true, 0.01f, 0f) }
        }
    }

    val Clock: ImageVector by lazy {
        icon("Clock") {
            stroke { moveTo(21f, 12f); arcToRelative(9f, 9f, 0f, true, true, -18f, 0f); arcToRelative(9f, 9f, 0f, true, true, 18f, 0f) }
            stroke { moveTo(12f, 7f); lineTo(12f, 12f); lineTo(15f, 14f) }
        }
    }

    val Palette: ImageVector by lazy {
        icon("Palette") {
            stroke {
                moveTo(12f, 3f); arcToRelative(9f, 9f, 0f, false, false, 0f, 18f); arcToRelative(1.8f, 1.8f, 0f, false, false, 1.3f, -3f)
                arcToRelative(1.8f, 1.8f, 0f, false, true, 1.3f, -3f); lineTo(17f, 15f); arcToRelative(4f, 4f, 0f, false, false, 4f, -4f)
                curveTo(21f, 6.6f, 17f, 3f, 12f, 3f); close()
            }
            stroke { moveTo(7.5f, 11f); lineTo(7.5f, 11.01f); moveTo(10.5f, 7.5f); lineTo(10.5f, 7.51f); moveTo(15f, 8f); lineTo(15f, 8.01f) }
        }
    }

    val Shield: ImageVector by lazy {
        icon("Shield") {
            stroke {
                moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 11.5f); curveTo(19f, 16f, 16f, 19.5f, 12f, 21f)
                curveTo(8f, 19.5f, 5f, 16f, 5f, 11.5f); lineTo(5f, 6f); close()
            }
            stroke { moveTo(9f, 12f); lineTo(11f, 14f); lineTo(15f, 10f) }
        }
    }

    val ZoomOut: ImageVector by lazy {
        icon("ZoomOut") {
            stroke {
                moveTo(11f, 4f); arcToRelative(7f, 7f, 0f, true, true, 0f, 14f); arcToRelative(7f, 7f, 0f, true, true, 0f, -14f); close()
            }
            stroke { moveTo(16f, 16f); lineTo(20.5f, 20.5f); moveTo(8f, 11f); lineTo(14f, 11f) }
        }
    }

    /** A page with an arrow out of it: "open in another app". */
    val OpenExternal: ImageVector by lazy {
        icon("OpenExternal") {
            stroke {
                moveTo(11f, 5f); lineTo(7f, 5f); arcToRelative(2f, 2f, 0f, false, false, -2f, 2f); lineTo(5f, 17f)
                arcToRelative(2f, 2f, 0f, false, false, 2f, 2f); lineTo(17f, 19f); arcToRelative(2f, 2f, 0f, false, false, 2f, -2f); lineTo(19f, 13f)
            }
            stroke { moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); moveTo(20f, 4f); lineTo(11f, 13f) }
        }
    }
}
