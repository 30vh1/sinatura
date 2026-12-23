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
import app.pdfsigner.ui.ChainItem
import app.pdfsigner.ui.RevocationItem
import app.pdfsigner.ui.SignatureItem
import app.pdfsigner.ui.TimestampItem
import app.pdfsigner.ui.VerificationUiState
import app.pdfsigner.core.verify.ChainStatus
import app.pdfsigner.core.verify.Integrity
import app.pdfsigner.core.verify.LaterChanges
import app.pdfsigner.core.verify.RevocationStatus
import app.pdfsigner.core.verify.SignatureKind
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.core.verify.VerificationStatus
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

    private fun sig(lang: String, name: String, later: LaterChanges) = SignatureItem(
        name = name, kind = SignatureKind.SIGNATURE, status = VerificationStatus.VALID, certification = false,
        signedAt = mapOf("en" to "30 Nov 2026, 17:31", "es" to "30 nov 2026, 17:31", "gl" to "30 nov. 2026, 17:31")[lang]!!, timeProven = true,
        reason = null, location = null, page = 0, integrity = Integrity.INTACT, laterChanges = later, chainStatus = ChainStatus.TRUSTED,
        issuer = "AC FNMT Usuarios", rootTrust = TrustSource.SYSTEM, expired = false, notYetValid = false,
        timestamp = TimestampItem("DigiCert SHA256 RSA4096 Timestamp Responder 2025 1", "30 Nov 2026, 17:31", valid = true, trusted = true),
        revocation = RevocationItem(RevocationStatus.GOOD, "OCSP", "30 Nov 2026, 17:32", false, ltv = true),
        chain = listOf(
            ChainItem(name, "AC FNMT Usuarios", "12 Jan 2025", "12 Jan 2029", null),
            ChainItem("AC FNMT Usuarios", "AC RAIZ FNMT-RCM", "28 Oct 2015", "28 Oct 2030", null),
            ChainItem("AC RAIZ FNMT-RCM", "AC RAIZ FNMT-RCM", "29 Oct 2008", "1 Jan 2030", TrustSource.SYSTEM),
        ),
    )

    private fun verified(lang: String) = state(lang).copy(
        verification = VerificationUiState(items = listOf(
            sig(lang, "Marta López Varela", LaterChanges.SIGNATURES_ONLY),
            sig(lang, "Xoán Pereira Souto", LaterChanges.NONE),
        )),
        showVerification = true,
    )

    private fun shoot(lang: String, dir: String = lang) {
        val shots = listOf(
            "1-place" to (state(lang) to false),
            "2-signed" to (state(lang, signed = true) to false),
            "3-welcome" to (SignerUiState() to false),
            "4-dark" to (state(lang, accent = 0x059669) to true),
            "5-verify" to (verified(lang) to false),
        )
        val current = androidx.compose.runtime.mutableStateOf(shots.first().second)
        compose.setContent { val (st, dark) = current.value; PdfSignerTheme(dark = dark) { SignerScreen(st, object : SignerActions {}) } }
        for ((name, s) in shots) {
            current.value = s
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/store/$dir/$name.png")
        }
    }

    @Config(qualifiers = "en-w400dp-h800dp-xxhdpi") @Test fun english() = shoot("en")
    @Config(qualifiers = "es-w400dp-h800dp-xxhdpi") @Test fun spanish() = shoot("es")
    @Config(qualifiers = "gl-w400dp-h800dp-xxhdpi") @Test fun galician() = shoot("gl")

    // Tablets, 9:16 portrait: 7" = 1200x2134, 10" = 1600x2844.
    @Config(qualifiers = "en-w600dp-h1067dp-xhdpi") @Test fun english7() = shoot("en", "tablet7/en")
    @Config(qualifiers = "es-w600dp-h1067dp-xhdpi") @Test fun spanish7() = shoot("es", "tablet7/es")
    @Config(qualifiers = "gl-w600dp-h1067dp-xhdpi") @Test fun galician7() = shoot("gl", "tablet7/gl")
    @Config(qualifiers = "en-w800dp-h1422dp-xhdpi") @Test fun english10() = shoot("en", "tablet10/en")
    @Config(qualifiers = "es-w800dp-h1422dp-xhdpi") @Test fun spanish10() = shoot("es", "tablet10/es")
    @Config(qualifiers = "gl-w800dp-h1422dp-xhdpi") @Test fun galician10() = shoot("gl", "tablet10/gl")
}
