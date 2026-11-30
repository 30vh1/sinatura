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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.min

/**
 * On-screen approximation of the stamp the core draws into the PDF, so users see the result
 * while placing it. Proportions match SignatureAppearance.
 */
@Composable
fun StampPreview(label: String, name: String, date: String, accent: Color, fontFamily: FontFamily, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier) {
        val w = maxWidth; val h = maxHeight
        val pad = min(h.value * 0.16f, 12f * (w.value / 200f).coerceAtLeast(0.5f)).dp.coerceAtLeast(2.dp)
        val radius = min(h.value * 0.14f, w.value * 0.14f).dp
        val badge: Dp = min((h - pad * 2).value, h.value * 0.42f).dp
        val showBadge = w >= h * 1.8f && badge >= 6.dp
        // Text block is 4.21 "units" tall in the core layout; size so it fits height and width.
        val unitByHeight = (h - pad * 2).value / 4.21f
        val textWidth = (w - pad * 2 - if (showBadge) badge + pad * 0.8f else 0.dp).value
        val longest = maxOf(label.length * 0.62f * 1.08f, name.length * 1f, date.length * 0.72f) * 0.56f
        val unit = min(unitByHeight, textWidth / longest.coerceAtLeast(1f)).coerceAtLeast(1f)
        val density = LocalDensity.current
        fun sz(k: Float) = with(density) { (unit * k).dp.toSp() }

        Row(
            Modifier.fillMaxSize()
                .background(Color.White, RoundedCornerShape(radius))
                .border(0.75.dp, Color(0xFFD5DDE8), RoundedCornerShape(radius))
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
                    fontSize = sz(0.62f), letterSpacing = 0.08.em, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(0.8f))
                Text(name, color = Color(0xFF0F172A), fontFamily = fontFamily, fontWeight = FontWeight.SemiBold,
                    fontSize = sz(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(1.3f))
                Text(date, color = Color(0xFF64748B), fontFamily = fontFamily,
                    fontSize = sz(0.72f), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, lineHeight = sz(0.95f))
            }
        }
    }
}
