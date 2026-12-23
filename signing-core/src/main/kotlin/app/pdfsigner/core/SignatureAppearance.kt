package app.pdfsigner.core

import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Fonts used to draw the visible signature. Each opener returns a fresh TrueType stream. */
class SignatureFonts(
    val regular: () -> InputStream,
    val semiBold: () -> InputStream,
)

/** Text shown inside the signature box. */
internal data class AppearanceText(
    val signerName: String,
    val signingTime: Calendar,
    val reason: String?,
    val location: String?,
    val label: String,
    val locale: Locale,
    val accentColor: Int,
    val showBadge: Boolean,
    val outlineColor: Int?,
)

/**
 * Draws a card-style signature stamp: white rounded card with an optional hairline border, an optional
 * check badge on the left (dropped when the box is too narrow), and three tiers of text:
 * a small translated label (e.g. "DIGITALLY SIGNED"), the signer's name, and the date plus reason/location.
 */
internal object SignatureAppearance {
    private val NAME = rgb(0x0F, 0x17, 0x2A)
    private val MUTED = rgb(0x64, 0x74, 0x8B)

    fun draw(cs: PDPageContentStream, regular: PDFont, semiBold: PDFont, text: AppearanceText, w: Float, h: Float) {
        val accent = rgb((text.accentColor shr 16) and 0xFF, (text.accentColor shr 8) and 0xFF, text.accentColor and 0xFF)
        val inset = 0.5f
        val radius = minOf(h * 0.14f, w * 0.14f, 10f)

        // Card
        cs.setNonStrokingColor(1f, 1f, 1f)
        roundedRect(cs, inset, inset, w - 2 * inset, h - 2 * inset, radius)
        cs.fill()
        if (text.outlineColor != null) {
            val outline = rgb((text.outlineColor shr 16) and 0xFF, (text.outlineColor shr 8) and 0xFF, text.outlineColor and 0xFF)
            cs.setStrokingColor(outline[0], outline[1], outline[2])
            cs.setLineWidth(0.75f)
            roundedRect(cs, inset, inset, w - 2 * inset, h - 2 * inset, radius)
            cs.stroke()
        }

        val pad = minOf(h * 0.16f, 12f).coerceAtLeast(2f)

        // Badge, if wanted and there is room for it beside the text.
        val badge = (h - 2 * pad).coerceAtMost(h * 0.42f).coerceAtMost(26f)
        val showBadge = text.showBadge && w >= h * 1.8f && badge >= 6f
        var textX = pad
        if (showBadge) {
            val cx = pad + badge / 2
            val cy = h / 2
            cs.setNonStrokingColor(accent[0], accent[1], accent[2])
            circle(cs, cx, cy, badge / 2)
            cs.fill()
            cs.setStrokingColor(1f, 1f, 1f)
            cs.setLineWidth(badge * 0.1f)
            cs.setLineCapStyle(1)
            cs.setLineJoinStyle(1)
            cs.moveTo(cx - badge * 0.22f, cy + badge * 0.01f)
            cs.lineTo(cx - badge * 0.06f, cy - badge * 0.15f)
            cs.lineTo(cx + badge * 0.23f, cy + badge * 0.15f)
            cs.stroke()
            textX = pad + badge + pad * 0.8f
        }

        // Text tiers
        val label = sanitize(semiBold, text.label.uppercase(text.locale))
        val name = sanitize(semiBold, text.signerName)
        val date = sanitize(regular, SimpleDateFormat("d MMM yyyy, HH:mm:ss z", text.locale)
            .apply { timeZone = text.signingTime.timeZone }.format(text.signingTime.time))
        val extra = listOfNotNull(text.reason?.takeIf { it.isNotBlank() }, text.location?.takeIf { it.isNotBlank() })
            .joinToString("  ·  ").takeIf { it.isNotEmpty() }?.let { sanitize(regular, it) }

        // Relative sizes: label 0.62, name 1.0, details 0.72, with line gaps.
        val labelK = 0.62f; val nameK = 1f; val metaK = 0.72f
        val labelTracking = 0.08f // em
        val heightUnits = labelK * 1.25f + nameK * 1.3f + metaK * 1.3f * (if (extra != null) 2 else 1)
        val availW = w - textX - pad
        val availH = h - 2 * pad
        fun widthUnits(font: PDFont, s: String, k: Float, tracking: Float = 0f) =
            (font.getStringWidth(s) / 1000f + tracking * s.length) * k
        val widest = maxOf(
            widthUnits(semiBold, label, labelK, labelTracking),
            widthUnits(semiBold, name, nameK),
            widthUnits(regular, date, metaK),
            extra?.let { widthUnits(regular, it, metaK) } ?: 0f,
        ).coerceAtLeast(0.001f)
        val size = minOf(availW / widest, availH / heightUnits, 15f).coerceAtLeast(1f)

        val blockH = size * heightUnits
        var baseline = h / 2 + blockH / 2

        fun line(font: PDFont, s: String, k: Float, lineK: Float, color: FloatArray, tracking: Float = 0f) {
            val fs = size * k
            baseline -= fs * lineK
            cs.beginText()
            cs.setFont(font, fs)
            cs.setNonStrokingColor(color[0], color[1], color[2])
            cs.setCharacterSpacing(tracking * fs)
            cs.newLineAtOffset(textX, baseline + fs * (lineK - 1f) * 0.5f + fs * 0.22f)
            cs.showText(s)
            cs.endText()
        }
        line(semiBold, label, labelK, 1.25f, accent, labelTracking)
        line(semiBold, name, nameK, 1.3f, NAME)
        line(regular, date, metaK, 1.3f, MUTED)
        extra?.let { line(regular, it, metaK, 1.3f, MUTED) }
    }

    /** Replaces characters the font cannot draw, so unusual names never break signing. */
    fun sanitize(font: PDFont, text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            append(try { font.encode(s); s } catch (e: Exception) { "?" })
            i += Character.charCount(cp)
        }
    }

    private const val K = 0.5523f // Bézier circle constant

    private fun roundedRect(cs: PDPageContentStream, x: Float, y: Float, w: Float, h: Float, r: Float) {
        val c = r * K
        cs.moveTo(x + r, y)
        cs.lineTo(x + w - r, y)
        cs.curveTo(x + w - r + c, y, x + w, y + r - c, x + w, y + r)
        cs.lineTo(x + w, y + h - r)
        cs.curveTo(x + w, y + h - r + c, x + w - r + c, y + h, x + w - r, y + h)
        cs.lineTo(x + r, y + h)
        cs.curveTo(x + r - c, y + h, x, y + h - r + c, x, y + h - r)
        cs.lineTo(x, y + r)
        cs.curveTo(x, y + r - c, x + r - c, y, x + r, y)
        cs.closePath()
    }

    private fun circle(cs: PDPageContentStream, cx: Float, cy: Float, r: Float) {
        val c = r * K
        cs.moveTo(cx + r, cy)
        cs.curveTo(cx + r, cy + c, cx + c, cy + r, cx, cy + r)
        cs.curveTo(cx - c, cy + r, cx - r, cy + c, cx - r, cy)
        cs.curveTo(cx - r, cy - c, cx - c, cy - r, cx, cy - r)
        cs.curveTo(cx + c, cy - r, cx + r, cy - c, cx + r, cy)
        cs.closePath()
    }

    private fun rgb(r: Int, g: Int, b: Int) = floatArrayOf(r / 255f, g / 255f, b / 255f)
}
