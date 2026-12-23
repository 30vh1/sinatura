package app.pdfsigner.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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

/** Escape and the platform's "back" shortcut run the innermost active handler. */
object BackDispatcher {
    private val handlers = ArrayDeque<() -> Unit>()
    fun add(handler: () -> Unit) { handlers.addLast(handler) }
    fun remove(handler: () -> Unit) { handlers.remove(handler) }
    fun back(): Boolean { handlers.lastOrNull()?.invoke() ?: return false; return true }
}

@Composable
fun BackHandler(onBack: () -> Unit) {
    val current = rememberUpdatedState(onBack)
    DisposableEffect(Unit) {
        val handler: () -> Unit = { current.value() }
        BackDispatcher.add(handler)
        onDispose { BackDispatcher.remove(handler) }
    }
}
