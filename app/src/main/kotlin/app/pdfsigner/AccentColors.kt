package app.pdfsigner

import android.content.Context
import androidx.compose.ui.graphics.Color

/** Accent colours offered for the stamp, plus the user's last choice. */
object AccentColors {
    val presets: List<Int> = listOf(
        0x2563EB, // blue
        0x4F46E5, // indigo
        0x7C3AED, // violet
        0x0891B2, // cyan
        0x059669, // green
        0xD97706, // amber
        0xDC2626, // red
        0x334155, // slate
    )

    private const val PREFS = "settings"
    private const val KEY = "accent"

    fun load(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, presets.first())

    fun save(context: Context, rgb: Int) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, rgb).apply()

    fun toColor(rgb: Int) = Color(0xFF000000.toInt() or rgb)

    /** 0xRRGGBB from hue (0..360), fixed saturation/brightness that read well on white. */
    fun fromHue(hue: Float): Int = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.78f, 0.78f)) and 0xFFFFFF

    fun hueOf(rgb: Int): Float = FloatArray(3).also { android.graphics.Color.colorToHSV(rgb, it) }[0]
}
