package app.pdfsigner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.pdfsigner.ui.CertInfo
import app.pdfsigner.ui.Notice
import app.pdfsigner.ui.NoticeKind
import app.pdfsigner.ui.PdfSignerTheme
import app.pdfsigner.ui.SignerActions
import app.pdfsigner.ui.SignerScreen
import app.pdfsigner.ui.SignerUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Raw phone screenshots for the Play Store listing, one set per language (1200×2400). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StoreScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun str(id: Int, vararg args: Any) = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun fakePage(): Bitmap {
        val w = 1000; val h = 1414
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
            val c = Canvas(bmp); c.drawColor(Color.WHITE)
            val title = Paint().apply { color = 0xFF1E293B.toInt() }
            val line = Paint().apply { color = 0xFFCBD5E1.toInt() }
            c.drawRect(90f, 110f, 560f, 150f, title)
            var y = 230f
            repeat(22) { i ->
                c.drawRect(90f, y, if (i % 5 == 4) 600f else 910f, y + 14f, line); y += 36f
                if (i % 7 == 6) y += 30f
            }
        }
    }

    private fun state(lang: String, signed: Boolean = false, accent: Int = AccentColors.presets.first()) = SignerUiState(
        docName = mapOf("en" to "Service agreement 2026.pdf", "es" to "Contrato de servicios 2026.pdf", "gl" to "Contrato de servizos 2026.pdf")[lang],
        pageIndex = 0, pageCount = 3, pageAspect = 1000f / 1414f, page = fakePage(),
        placement = BoxPlacement.default(1000f / 1414f),
        cert = CertInfo("Marta López Varela", "AC FNMT Usuarios", mapOf("en" to "12 Mar 2028", "es" to "12 mar 2028", "gl" to "12 mar. 2028")[lang]!!),
        accent = accent, signed = signed, stampLabel = str(R.string.stamp_label),
        stampDate = mapOf("en" to "30 Nov 2026, 17:31:05 CET", "es" to "30 nov 2026, 17:31:05 CET", "gl" to "30 nov. 2026, 17:31:05 CET")[lang]!!,
        notice = if (signed) Notice(str(R.string.status_saved, mapOf("en" to "Service agreement-signed.pdf", "es" to "Contrato-firmado.pdf", "gl" to "Contrato-asinado.pdf")[lang]!!), NoticeKind.Success) else null,
    )

    private fun shoot(lang: String) {
        val shots = listOf(
            "1-place" to (state(lang) to false),
            "2-signed" to (state(lang, signed = true) to false),
            "3-welcome" to (SignerUiState() to false),
            "4-dark" to (state(lang, accent = 0x059669) to true),
        )
        val current = androidx.compose.runtime.mutableStateOf(shots.first().second)
        compose.setContent { val (st, dark) = current.value; PdfSignerTheme(dark = dark) { SignerScreen(st, object : SignerActions {}) } }
        for ((name, s) in shots) {
            current.value = s
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/store/$lang/$name.png")
        }
    }

    @Config(qualifiers = "en-w400dp-h800dp-xxhdpi") @Test fun english() = shoot("en")
    @Config(qualifiers = "es-w400dp-h800dp-xxhdpi") @Test fun spanish() = shoot("es")
    @Config(qualifiers = "gl-w400dp-h800dp-xxhdpi") @Test fun galician() = shoot("gl")
}
