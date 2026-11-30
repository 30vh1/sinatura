package app.pdfsigner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Preset swatches plus a hue slider for a custom accent colour. */
@Composable
fun AccentColorPicker(selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.accent_color), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AccentColors.presets.forEach { rgb ->
                val isSelected = rgb == selected
                Box(
                    Modifier.size(32.dp)
                        .border(if (isSelected) 2.dp else 0.dp, if (isSelected) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                        .clickable { onSelect(rgb) },
                ) {
                    Box(Modifier.size(if (isSelected) 24.dp else 32.dp).align(androidx.compose.ui.Alignment.Center).background(AccentColors.toColor(rgb), CircleShape))
                }
            }
        }
        val hues = (0..6).map { Color.hsv(it * 60f % 360f, 0.78f, 0.78f) }
        Box(Modifier.fillMaxWidth().height(28.dp)) {
            Box(Modifier.fillMaxWidth().height(8.dp).align(androidx.compose.ui.Alignment.Center).background(Brush.horizontalGradient(hues), RoundedCornerShape(4.dp)))
            Slider(
                value = AccentColors.hueOf(selected),
                onValueChange = { onSelect(AccentColors.fromHue(it)) },
                valueRange = 0f..360f,
                colors = SliderDefaults.colors(
                    thumbColor = AccentColors.toColor(selected),
                    activeTrackColor = Color.Transparent,
                    inactiveTrackColor = Color.Transparent,
                ),
            )
        }
    }
}
