package app.pdfsigner.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.pdfsigner.R
import app.pdfsigner.desktop.AppController
import app.pdfsigner.platform.stringResource
import java.io.File

/** No document open: a place to drop one, and the last ones used. */
@Composable
internal fun StartScreen(state: SignerUiState, app: AppController) {
    val c = MaterialTheme.colorScheme
    val lift by animateFloatAsState(if (app.dropping) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
    val frame by animateColorAsState(if (app.dropping) c.primary else c.outlineVariant)
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(start = 8.dp, end = 8.dp, bottom = 8.dp).clip(RoundedCornerShape(12.dp)).background(c.primaryContainer.copy(alpha = 0.5f * lift).compositeOver(c.surfaceDim))
            .border(1.dp, frame, RoundedCornerShape(12.dp)),
    ) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 440.dp).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.graphicsLayer { translationY = -8.dp.toPx() * lift; scaleX = 1 + 0.06f * lift; scaleY = 1 + 0.06f * lift }) { AppMark(60.dp) }
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.drop_hint), style = MaterialTheme.typography.headlineSmall, color = c.onBackground)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PushButton(stringResource(R.string.open_pdf), DesktopIcons.Folder, primary = true, busy = state.busy, onClick = app::openPdf)
                    PushButton(stringResource(R.string.check_signatures), AppIcons.Shield, enabled = !state.busy, onClick = app::checkPdfSignatures)
                }
                state.notice?.let { Spacer(Modifier.height(20.dp)); DesktopNotice(it) }
                if (app.recentDocuments.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 36.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.recent_documents), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        LinkText(stringResource(R.string.clear_recent), onClick = app::clearRecentDocuments)
                    }
                    Card { Column(Modifier.padding(6.dp)) { app.recentDocuments.take(5).forEach { RecentRow(it, enabled = !state.busy) { app.open(it) } } } }
                }
            }
        }
    }
}

@Composable
private fun RecentRow(file: File, enabled: Boolean, onClick: () -> Unit) {
    val home = System.getProperty("user.home")
    val folder = file.parent.orEmpty().let { if (it.startsWith(home)) "~" + it.removePrefix(home) else it }
    Row(
        Modifier.fillMaxWidth().quietClickable(RoundedCornerShape(8.dp), enabled, press = false, onClick = onClick).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Document, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Column { OneLine(file.name); OneLine(folder, small = true) }
    }
}
