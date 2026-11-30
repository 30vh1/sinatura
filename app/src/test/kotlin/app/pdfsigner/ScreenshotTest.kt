package app.pdfsigner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.pdfsigner.ui.CertInfo
import app.pdfsigner.ui.Notice
import app.pdfsigner.ui.PdfSignerTheme
import app.pdfsigner.ui.SignerActions
import app.pdfsigner.ui.SignerScreen
import app.pdfsigner.ui.SignerUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the main screens to PNGs under app/build/screenshots for design review. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h890dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val cert = CertInfo("Usuario de Proba", "PDF Signer Test CA", "30 Nov 2029")

    /** A fake A4 page with some "text" so the viewer looks realistic. */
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

    private fun shoot(name: String, state: SignerUiState, dark: Boolean = false) {
        compose.setContent { PdfSignerTheme(dark = dark) { SignerScreen(state, object : SignerActions {}) } }
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    private fun workspace(signed: Boolean = false, cert: CertInfo? = this.cert, accent: Int = AccentColors.presets.first(), notice: Notice? = null) =
        SignerUiState(
            docName = "Contrato de servizos 2026.pdf", pageIndex = 0, pageCount = 3, pageAspect = 1000f / 1414f,
            page = fakePage(), placement = BoxPlacement.default(1000f / 1414f), cert = cert, accent = accent,
            signed = signed, stampLabel = "Digitally signed", stampDate = "30 Nov 2026, 17:31:05 CET", notice = notice,
        )

    @Test fun welcome() = shoot("1-welcome", SignerUiState())
    @Test fun workspaceNoCertificate() = shoot("2-workspace-no-cert", workspace(cert = null))
    @Test fun workspaceReady() = shoot("3-workspace-ready", workspace())
    @Test fun signed() = shoot("4-signed", workspace(signed = true, notice = Notice("Saved Contrato-asinado.pdf.", app.pdfsigner.ui.NoticeKind.Success)))
    @Test fun workspaceDark() = shoot("5-workspace-dark", workspace(accent = 0x059669), dark = true)
    @Test fun welcomeDark() = shoot("6-welcome-dark", SignerUiState(), dark = true)

    @Config(qualifiers = "gl-w400dp-h890dp-xxhdpi")
    @Test fun welcomeGalician() = shoot("7-welcome-gl", SignerUiState())
}
