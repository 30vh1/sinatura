package app.pdfsigner

import androidx.compose.ui.graphics.Color
import app.pdfsigner.desktop.Settings

/** Accent colours offered for the stamp. Same as Android's AccentColors, on desktop APIs. */
object AccentColors {
    val presets: List<Int> = listOf(0x2563EB, 0x4F46E5, 0x7C3AED, 0x0891B2, 0x059669, 0xD97706, 0xDC2626, 0x334155)

    fun load(): Int = Settings.accent ?: presets.first()

    fun save(rgb: Int) { Settings.accent = rgb }

    fun toColor(rgb: Int) = Color(0xFF000000.toInt() or rgb)

    fun fromHue(hue: Float): Int = java.awt.Color.HSBtoRGB(hue / 360f, 0.78f, 0.78f) and 0xFFFFFF

    fun hueOf(rgb: Int): Float =
        java.awt.Color.RGBtoHSB((rgb shr 16) and 0xFF, (rgb shr 8) and 0xFF, rgb and 0xFF, null)[0] * 360f
}
