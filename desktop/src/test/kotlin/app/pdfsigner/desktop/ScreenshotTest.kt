package app.pdfsigner.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.pdfsigner.core.TestPki
import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.DesktopScreen
import app.pdfsigner.ui.PdfSignerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.Test
import java.io.File
import java.util.Locale

/** Draws the window's screens to build/screenshots, for design review. */
class ScreenshotTest {
    private val out = File("../screenshots").apply { mkdirs() }

    @Test fun screens() = runBlocking {
        val pki = TestPki()
        val id = pki.signer("Uxía Castro Vilar")
        val file = File("").absoluteFile.resolve("Rental agreement.pdf").also(::writeSample)
        for ((language, dark) in listOf("en" to false, "gl" to true)) {
            Strings.use(Locale.forLanguageTag(language))
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val entries = listOf(id, pki.signer("Uxía Castro Vilar - 32768541K", validFromDays = -300, validToDays = -20))
                .map { CertificateEntry(CertificateSource.BROWSER, it.signerCertificate, "Firefox") { it } }
            val app = AppController(scope, { entries }, { listOf(TrustAnchor(pki.root, TrustSource.USER)) })
            val scene = ImageComposeScene(1180, 820, Density(1f), coroutineContext) { PdfSignerTheme(dark) { DesktopScreen(app) } }
            suspend fun shot(name: String) {
                repeat(40) { scene.render(it * 16_000_000L); delay(16) }
                out.resolve("$name-$language.png").writeBytes(scene.render(2_000_000_000L).encodeToData()!!.bytes)
            }
            shot("1-welcome")
            app.open(file); shot("2-place")
            app.chooseCertificate(); shot("3-certificates")
            app.askPassword(File("uxia.p12")); shot("4-password")
            app.useCertificate(entries[0]); shot("5-ready")
            app.setTimestamp(false); app.sign(); shot("6-signed")
            app.showSignatures(); shot("7-verify")
            scene.close()
            scope.cancel()
        }
    }

    private fun writeSample(file: File) = PDDocument().use { doc ->
        repeat(2) { n ->
            val page = PDPage(PDRectangle.A4).also(doc::addPage)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText(); cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD), 20f); cs.newLineAtOffset(60f, 760f)
                cs.showText("Rental agreement (${n + 1})"); cs.endText()
                for (i in 0 until 22) {
                    cs.beginText(); cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 11f); cs.newLineAtOffset(60f, 720f - i * 22)
                    cs.showText("${i + 1}. The parties agree to the terms set out in this clause of the agreement."); cs.endText()
                }
            }
        }
        doc.save(file)
    }
}
