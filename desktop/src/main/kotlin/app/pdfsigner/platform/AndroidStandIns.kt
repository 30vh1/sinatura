package app.pdfsigner.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.loadXmlImageVector
import org.xml.sax.InputSource

/*
 * Stand-ins for the few Android APIs the shared UI uses. desktop/build.gradle.kts points the shared
 * sources' imports here.
 */

typealias Bitmap = ImageBitmap

fun ImageBitmap.asImageBitmap(): ImageBitmap = this

@Composable
fun stringResource(id: String, vararg args: Any): String = Strings.get(id, *args)

@Composable
fun pluralStringResource(id: String, count: Int, vararg args: Any): String = Strings.plural(id, count, *args)

@Composable
fun painterResource(name: String): Painter {
    val density = LocalDensity.current
    val vector = remember(name, density) {
        Strings::class.java.getResourceAsStream("/drawable/$name.xml")!!.use { loadXmlImageVector(InputSource(it), density) }
    }
    return rememberVectorPainter(vector)
}

/** Only the phone screens go "back"; the desktop window has no screens to go back from. */
@Composable
fun BackHandler(@Suppress("UNUSED_PARAMETER") onBack: () -> Unit) {}
