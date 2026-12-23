package app.pdfsigner.desktop

import java.lang.reflect.Proxy
import javax.swing.JComponent

/**
 * Pinching on a Mac trackpad. Java reports it through an Apple-only class that isn't part of its public
 * API, hence the reflection, and the --add-exports option in build.gradle.kts and package.sh. Windows
 * needs none of this: there, a pinch arrives as Ctrl + wheel.
 */
internal object PinchZoom {
    /** Calls [onPinch] with how much the fingers moved apart: 0.1 is 10% larger. Does nothing if unavailable. */
    fun listen(root: JComponent, onPinch: (Float) -> Unit) {
        runCatching {
            val listener = Class.forName("com.apple.eawt.event.MagnificationListener")
            val amount = Class.forName("com.apple.eawt.event.MagnificationEvent").getMethod("getMagnification")
            val proxy = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(listener)) { self, method, args ->
                when (method.name) {
                    "magnify" -> { onPinch((amount.invoke(args[0]) as Double).toFloat()); null }
                    "equals" -> self === args[0]
                    "hashCode" -> System.identityHashCode(self)
                    else -> "PinchZoom"
                }
            }
            Class.forName("com.apple.eawt.event.GestureUtilities")
                .getMethod("addGestureListenerTo", JComponent::class.java, Class.forName("com.apple.eawt.event.GestureListener"))
                .invoke(null, root, proxy)
        }
    }
}
