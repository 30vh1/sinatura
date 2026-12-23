package app.pdfsigner.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import app.pdfsigner.core.TestPki
import app.pdfsigner.core.verify.TrustAnchor
import app.pdfsigner.core.verify.TrustSource
import app.pdfsigner.platform.Strings
import app.pdfsigner.ui.DesktopScreen
import app.pdfsigner.ui.DesktopTheme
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
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class ScreenshotTest {
    private val out = File("../screenshots").apply { mkdirs() }

    @Test fun screens() = runBlocking {
        val pki = TestPki()
        val id = pki.signer("Uxía Castro Vilar")
        val file = File("").absoluteFile.resolve("Rental agreement.pdf").also(::writeSample)
        val contract = file.resolveSibling("Employment contract 2027.pdf").also(::writeSample)
        for ((language, dark) in listOf("en" to false, "gl" to true)) {
            Strings.use(Locale.forLanguageTag(language))
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val entries = listOf(id, pki.signer("Uxía Castro Vilar - 32768541K", validFromDays = -300, validToDays = -20))
                .map { CertificateEntry(CertificateSource.BROWSER, it.signerCertificate, "Firefox") { it } }
            Settings.recentDocuments = listOf(file, contract)
            val app = AppController(scope, { entries }, { listOf(TrustAnchor(pki.root, TrustSource.USER)) })
            val scene = ImageComposeScene(1180, 820, Density(1f), coroutineContext) { DesktopTheme(dark) { DesktopScreen(app, appMenus(app) {}) } }
            var time = 0L
            suspend fun shot(name: String) {
                repeat(40) { scene.render(time++ * 16_000_000L); delay(16) }
                out.resolve("$name-$language.png").writeBytes(scene.render(time++ * 16_000_000L).encodeToData()!!.bytes)
            }
            shot("1-start")
            app.clearRecentDocuments(); shot("0-first-start")
            writeSample(file)
            app.open(file); shot("2-place")
            app.chooseCertificate(); shot("3-certificates")
            app.askPassword(File("uxia.p12")); shot("4-password")
            app.useCertificate(entries[0]); shot("5-ready")
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) scene.sendPointerEvent(type, Offset(24f, 24f), buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press))
            shot("5a-menu")
            for (type in listOf(PointerEventType.Press, PointerEventType.Release)) scene.sendPointerEvent(type, Offset(600f, 500f), buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press))
            repeat(11) { for (type in listOf(KeyEventType.KeyDown, KeyEventType.KeyUp)) { scene.sendKeyEvent(KeyEvent(Key.Tab, type)); scene.render(time++ * 16_000_000L); delay(16) } }
            shot("5c-keyboard"); app.showTick(false); app.showOutline(false); app.stampSelected = false; shot("5d-plain"); app.showTick(true); app.showOutline(true)
            app.view!!.fit(ZoomMode.FIT_WIDTH); app.nextPage(); shot("5b-second-page")
            app.view!!.fit(ZoomMode.FIT_PAGE); app.previousPage()
            app.setTimestamp(false); app.sign(); shot("6-signed")
            app.showSignatures(); shot("7-verify")
            app.pointedSignature = 0; shot("7a-pointed")
            app.hideSignatures(); app.overwrite(); shot("8-saved")
            app.signAgain(); shot("9-again")
            app.sign(); shot("9a-signed-again"); app.showSignatures(); shot("9b-two-signatures")
            scene.close()
            scope.cancel()
        }
    }

    /** The smallest window, with long names, in the language with the longest words. */
    @Test fun `small window`() = runBlocking {
        Strings.use(Locale.forLanguageTag("es"))
        val pki = TestPki()
        val id = pki.signer("María de los Ángeles Fernández-Villaverde Castro")
        val file = File("").absoluteFile.resolve("Contrato de arrendamiento de vivienda habitual 2027.pdf").also(::writeSample)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val app = AppController(scope, { listOf(CertificateEntry(CertificateSource.BROWSER, id.signerCertificate, "Firefox") { id }) }, { emptyList() })
        for ((name, titleBar) in listOf("small" to false, "small-mac" to true)) {
            app.closeDocument()
            val scene = ImageComposeScene(900, 592, Density(1f), coroutineContext) {
                DesktopTheme(false) { if (titleBar) DesktopScreen(app, titleBar = { it() }) else DesktopScreen(app, appMenus(app) {}) }
            }
            var time = 0L
            suspend fun shot(step: String) {
                repeat(40) { scene.render(time++ * 16_000_000L); delay(16) }
                out.resolve("$name-$step.png").writeBytes(scene.render(time++ * 16_000_000L).encodeToData()!!.bytes)
            }
            shot("1-start")
            app.open(file); while (app.view == null || app.state.busy) delay(10)
            app.useCertificate(CertificateEntry(CertificateSource.BROWSER, id.signerCertificate, "Firefox") { id }); shot("2-ready")
            app.setTimestamp(false); app.sign(); shot("3-signed")
            app.showSignatures(); shot("4-verify")
            app.overwrite(); while (app.savedTo == null) delay(10)
            scene.close()
        }
        scope.cancel()
    }

    private fun writeSample(file: File) = PDDocument().use { doc ->
        repeat(4) { n ->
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
