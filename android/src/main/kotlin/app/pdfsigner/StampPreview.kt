package app.pdfsigner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/**
 * The stamp the core draws into the PDF, on screen, so users see the result while placing it.
 * Follows SignatureAppearance's layout. [pointSize] is the size on screen of one PDF point; without
 * it, the box is taken to be 200 points wide. A transparent [outline] draws none.
 */
@Composable
fun StampPreview(
    label: String, name: String, date: String, accent: Color, fontFamily: FontFamily, modifier: Modifier = Modifier, pointSize: Dp = Dp.Unspecified,
    badgeShown: Boolean = true, outline: Color = Color(0xFFD5DDE8),
) {
    val measurer = rememberTextMeasurer()
    // Width of the longest line, relative to the size of the name.
    val widest = remember(measurer, label, name, date, fontFamily) {
        fun width(text: String, k: Float, weight: FontWeight, tracking: Float = 0f) = measurer.measure(
            text, TextStyle(fontFamily = fontFamily, fontWeight = weight, fontSize = 100.sp, letterSpacing = tracking.em), softWrap = false, maxLines = 1,
            density = Density(1f),
        ).size.width / 100f * k
        maxOf(width(label.uppercase(), 0.62f, FontWeight.SemiBold, 0.08f), width(name, 1f, FontWeight.SemiBold), width(date, 0.72f, FontWeight.Normal), 0.001f)
    }
    BoxWithConstraints(modifier) {
        val w = maxWidth; val h = maxHeight
        val point = if (pointSize.isSpecified) pointSize else w / 200
        val pad = minOf(h * 0.16f, point * 12)
        val radius = minOf(h * 0.14f, w * 0.14f, point * 10)
        val badge = minOf(h - pad * 2, h * 0.42f, point * 26)
        val showBadge = badgeShown && w >= h * 1.8f && badge >= point * 6
        val textWidth = w - pad * 2 - if (showBadge) badge + pad * 0.8f else 0.dp
        val unit = minOf(textWidth / widest, (h - pad * 2) / 3.011f, point * 15).coerceAtLeast(1.dp)
        val density = LocalDensity.current
        fun sz(k: Float) = with(density) { (unit * k).toSp() }

        Row(
            Modifier.fillMaxSize()
                .background(Color.White, RoundedCornerShape(radius))
                .border(maxOf(0.75.dp, point * 0.75f), outline, RoundedCornerShape(radius))
                .padding(horizontal = pad),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showBadge) {
                Canvas(Modifier.size(badge)) {
                    drawCircle(accent)
                    val s = size.width
                    val c = Offset(s / 2, s / 2)
                    val path = Path().apply {
                        moveTo(c.x - s * 0.22f, c.y - s * 0.01f)
                        lineTo(c.x - s * 0.06f, c.y + s * 0.15f)
                        lineTo(c.x + s * 0.23f, c.y - s * 0.15f)
                    }
                    drawPath(path, Color.White, style = Stroke(s * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                Spacer(Modifier.width(pad * 0.8f))
            }
            Column(verticalArrangement = Arrangement.Center) {
                Text(label.uppercase(), color = accent, fontFamily = fontFamily, fontWeight = FontWeight.SemiBold,
                    fontSize = sz(0.62f), letterSpacing = 0.08.em, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(0.775f))
                Text(name, color = Color(0xFF0F172A), fontFamily = fontFamily, fontWeight = FontWeight.SemiBold,
                    fontSize = sz(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(1.3f))
                Text(date, color = Color(0xFF64748B), fontFamily = fontFamily,
                    fontSize = sz(0.72f), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(0.936f))
            }
        }
    }
}
