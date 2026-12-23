package app.pdfsigner.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Quiet on purpose: near-neutral greys with a hint of blue, and one muted accent. The page and the
 * signature are the strongest things in the window. surfaceDim is the area behind the pages.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF52699F), onPrimary = Color.White,
    primaryContainer = Color(0xFFE6EAF3), onPrimaryContainer = Color(0xFF36476F),
    secondary = Color(0xFF6A7185), onSecondary = Color.White,
    tertiary = Color(0xFF4B8068), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE5EFEA), onTertiaryContainer = Color(0xFF2F5745),
    background = Color(0xFFF7F7F9), onBackground = Color(0xFF24272F),
    surface = Color.White, onSurface = Color(0xFF24272F),
    surfaceVariant = Color(0xFFEEEFF2), onSurfaceVariant = Color(0xFF6C7180),
    surfaceDim = Color(0xFFEBECEF), surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF3F4F6),
    surfaceContainerHigh = Color.White, surfaceContainerHighest = Color(0xFFE9EAEE),
    outline = Color(0xFFD5D7DD), outlineVariant = Color(0xFFE7E8EC),
    error = Color(0xFFAE5250), errorContainer = Color(0xFFF6E9E8), onErrorContainer = Color(0xFF7A3432),
    inverseSurface = Color(0xFF3A3D47), inverseOnSurface = Color(0xFFF4F4F6),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF93A5D1), onPrimary = Color(0xFF191D29),
    primaryContainer = Color(0xFF333A4C), onPrimaryContainer = Color(0xFFCAD3EA),
    secondary = Color(0xFFA2A8B8), onSecondary = Color(0xFF1C1E24),
    tertiary = Color(0xFF86B8A0), onTertiary = Color(0xFF16231D),
    tertiaryContainer = Color(0xFF29362F), onTertiaryContainer = Color(0xFFBFDCCE),
    background = Color(0xFF202126), onBackground = Color(0xFFE4E5E9),
    surface = Color(0xFF2A2B31), onSurface = Color(0xFFE4E5E9),
    surfaceVariant = Color(0xFF303138), onSurfaceVariant = Color(0xFF9B9FAC),
    surfaceDim = Color(0xFF18191D), surfaceContainerLow = Color(0xFF2A2B31), surfaceContainer = Color(0xFF303138),
    surfaceContainerHigh = Color(0xFF2A2B31), surfaceContainerHighest = Color(0xFF383A42),
    outline = Color(0xFF43454E), outlineVariant = Color(0xFF35363D),
    error = Color(0xFFD99794), errorContainer = Color(0xFF3D2B2B), onErrorContainer = Color(0xFFEFCFCD),
    inverseSurface = Color(0xFFE4E5E9), inverseOnSurface = Color(0xFF24272F),
)

/** Colours, text, corners and controls for a desktop window. */
@Composable
fun DesktopTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = PdfSignerTheme(dark) {
    val t = MaterialTheme.typography
    fun TextStyle.sized(size: Double, line: Int, weight: FontWeight = fontWeight ?: FontWeight.Normal) =
        copy(fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = t.copy(
            headlineSmall = t.headlineSmall.sized(19.0, 26, FontWeight.Medium),
            titleLarge = t.titleLarge.sized(16.0, 22, FontWeight.Medium),
            titleMedium = t.titleMedium.sized(14.0, 19, FontWeight.Medium),
            titleSmall = t.titleSmall.sized(13.0, 18, FontWeight.Medium),
            bodyLarge = t.bodyLarge.sized(14.0, 20),
            bodyMedium = t.bodyMedium.sized(13.0, 18),
            bodySmall = t.bodySmall.sized(11.5, 16),
            labelLarge = t.labelLarge.sized(13.0, 18, FontWeight.Normal),
            labelMedium = t.labelMedium.sized(11.5, 16, FontWeight.Normal),
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(10.dp),
            large = RoundedCornerShape(12.dp), extraLarge = RoundedCornerShape(14.dp),
        ),
    ) {
        CompositionLocalProvider(
            LocalMinimumInteractiveComponentSize provides Dp.Unspecified,
            LocalWarnColor provides if (dark) Color(0xFFD0B27C) else Color(0xFF9A7434), content = content,
        )
    }
}

/** Icons only the desktop app needs, in the style of [AppIcons]. */
internal object DesktopIcons {
    private fun icon(name: String, vararg strokes: PathBuilder.() -> Unit) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        for (s in strokes) path(
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = s,
        )
    }.build()

    val Minus: ImageVector by lazy { icon("Minus", { moveTo(6f, 12f); lineTo(18f, 12f) }) }
    val Thumbnails: ImageVector by lazy {
        icon("Thumbnails",
            { moveTo(5f, 4f); lineTo(19f, 4f); arcToRelative(1f, 1f, 0f, false, true, 1f, 1f); lineTo(20f, 19f); arcToRelative(1f, 1f, 0f, false, true, -1f, 1f)
                lineTo(5f, 20f); arcToRelative(1f, 1f, 0f, false, true, -1f, -1f); lineTo(4f, 5f); arcToRelative(1f, 1f, 0f, false, true, 1f, -1f); close() },
            { moveTo(9.5f, 4f); lineTo(9.5f, 20f) })
    }
    val Menu: ImageVector by lazy { icon("Menu", { moveTo(5f, 8f); lineTo(19f, 8f) }, { moveTo(5f, 12f); lineTo(19f, 12f) }, { moveTo(5f, 16f); lineTo(19f, 16f) }) }
    val Folder: ImageVector by lazy {
        icon("Folder", {
            moveTo(4f, 18f); lineTo(4f, 6f); arcToRelative(1f, 1f, 0f, false, true, 1f, -1f); lineTo(9.5f, 5f); lineTo(11.5f, 8f); lineTo(19f, 8f)
            arcToRelative(1f, 1f, 0f, false, true, 1f, 1f); lineTo(20f, 18f); arcToRelative(1f, 1f, 0f, false, true, -1f, 1f); lineTo(5f, 19f)
            arcToRelative(1f, 1f, 0f, false, true, -1f, -1f); close()
        })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Tip(text: String, show: Boolean = true, content: @Composable () -> Unit) = TooltipArea(
    tooltip = {
        if (show) Surface(color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface, shape = RoundedCornerShape(4.dp)) {
            Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
    },
    content = content,
)

/** Outlines the control that has the focus, once the keyboard is in use. */
@Composable
internal fun Modifier.focusRing(source: InteractionSource, shape: Shape): Modifier {
    val focused by source.collectIsFocusedAsState()
    val shown = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    // Always there, if invisible: adding it only when focused would make the control lose the focus.
    return border(2.dp, if (shown) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else Color.Transparent, shape)
}

/** Background that fades in under the pointer, and a slight give when pressed. */
@Composable
internal fun Modifier.quietClickable(
    shape: Shape = RoundedCornerShape(8.dp), enabled: Boolean = true, role: Role? = Role.Button, label: String? = null,
    rest: Color = Color.Transparent, press: Boolean = true, onClick: () -> Unit,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = ink.copy(alpha = if (!enabled) 0f else if (pressed) 0.10f else if (hovered) 0.055f else 0f)
    val background by animateColorAsState(if (rest == Color.Transparent) tint else tint.compositeOver(rest), tween(130))
    val scale by animateFloatAsState(if (pressed && press) 0.965f else 1f, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.7f))
    return graphicsLayer { scaleX = scale; scaleY = scale }.focusRing(source, shape).clip(shape).background(background)
        .clickable(source, null, enabled, label, role, onClick)
}

/** Icon button for the toolbar. */
@Composable
internal fun ToolButton(icon: ImageVector, label: String, enabled: Boolean = true, selected: Boolean = false, tip: Boolean = true, onClick: () -> Unit) = Tip(label, tip) {
    val c = MaterialTheme.colorScheme
    Box(
        Modifier.size(28.dp).quietClickable(RoundedCornerShape(7.dp), enabled, rest = if (selected) c.surfaceContainerHighest else Color.Transparent, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val tint by animateColorAsState(if (enabled) c.onSurface.copy(alpha = 0.8f) else c.onSurface.copy(alpha = 0.28f))
        Icon(icon, null, Modifier.size(17.dp), tint = tint)
    }
}

/** Push button as wide as its text. */
@Composable
internal fun PushButton(text: String, icon: ImageVector? = null, primary: Boolean = false, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val on = enabled && !busy
    val shape = RoundedCornerShape(8.dp)
    val color = if (primary) c.onPrimary else c.onSurface
    Row(
        Modifier.height(30.dp).alpha(if (enabled) 1f else 0.45f)
            .quietClickable(shape, on, rest = if (primary) c.primary else c.surface, onClick = onClick)
            .then(if (primary) Modifier else Modifier.border(1.dp, c.outline, shape)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(13.dp), color, 1.5.dp)
        else if (icon != null) Icon(icon, null, Modifier.size(15.dp), tint = color)
        Text(text, style = MaterialTheme.typography.labelLarge, color = color, maxLines = 1)
    }
}

@Composable
internal fun LinkText(text: String, enabled: Boolean = true, onClick: () -> Unit) = Text(
    text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.quietClickable(RoundedCornerShape(6.dp), enabled, onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp),
)

/** One-line password box. The label shows inside until something is typed. */
@Composable
internal fun PasswordField(value: String, onChange: (String) -> Unit, label: String, enabled: Boolean, wrong: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val edge by animateColorAsState(if (wrong) c.error else if (focused) c.primary else c.outline)
    val shape = RoundedCornerShape(8.dp)
    BasicTextField(
        value, onChange, modifier.semantics { contentDescription = label }, enabled = enabled, singleLine = true, interactionSource = source,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.onSurface), cursorBrush = SolidColor(c.primary),
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        decorationBox = { text ->
            Box(
                Modifier.fillMaxWidth().height(34.dp).background(c.surfaceContainer, shape).border(if (focused) 1.5.dp else 1.dp, edge, shape).padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) Text(label, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                text()
            }
        },
    )
}

/** Settings that belong together. */
@Composable
internal fun Card(content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.surface).border(1.dp, c.outlineVariant, shape), content = content)
}

@Composable
internal fun CardLine() = HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
internal fun SwitchRow(title: String, body: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f).focusRing(source, RoundedCornerShape(12.dp)).toggleable(checked, source, null, enabled, Role.Switch, onChange).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = c.onSurface)
            if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
        Spacer(Modifier.width(14.dp))
        val track by animateColorAsState(if (checked) c.primary else c.outline)
        val x by animateDpAsState(if (checked) 14.dp else 2.dp, spring(stiffness = Spring.StiffnessMedium, dampingRatio = 0.8f))
        Box(Modifier.size(30.dp, 18.dp).background(track, CircleShape)) {
            Box(Modifier.offset(x, 2.dp).size(14.dp).shadow(1.dp, CircleShape).background(Color.White, CircleShape))
        }
    }
}

@Composable
internal fun OneLine(text: String, modifier: Modifier = Modifier, small: Boolean = false) = Text(
    text, modifier, maxLines = 1, overflow = TextOverflow.Ellipsis,
    style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
    color = if (small) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
)
