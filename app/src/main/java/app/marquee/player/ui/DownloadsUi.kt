package app.marquee.player.ui

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.marquee.player.Session
import app.marquee.player.core.Format
import app.marquee.player.core.Item
import app.marquee.player.downloads.DownloadEntry
import app.marquee.player.downloads.Downloads
import kotlinx.coroutines.launch
import java.util.Locale

/** The Downloads tab: everything saved on this phone. Works with no connection. */
@Composable
fun DownloadsScreen() {
    val context = LocalContext.current
    val list = Downloads.entries.values.sortedBy { Format.title(it.meta.item) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Downloads", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        if (list.isEmpty()) {
            CenteredMessage("Choose Download on a movie or episode to watch it without a connection.")
            return
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(list, key = { it.meta.item.id }) { entry ->
                DownloadRow(entry) { if (entry.isDone) play(context, entry.meta.item) }
            }
        }
    }
}

@Composable
private fun DownloadRow(entry: DownloadEntry, onPlay: () -> Unit) {
    val item = entry.meta.item
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onPlay).padding(8.dp)
                .alpha(if (entry.isDone) 1f else 0.75f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(140.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(5.dp))) {
                RemoteImage(Session.client.landscapeUrl(item, 400), Modifier.fillMaxSize())
                if (entry.isDone) Text("▶︎", Modifier.align(Alignment.Center), fontSize = 22.sp)
                else ProgressLine(entry.percent / 100.0, Modifier.align(Alignment.BottomCenter))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(Format.title(item), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(status(entry), fontSize = 12.sp, color = if (entry.isFailed) Accent else Muted)
            }
            Text("⋯", Modifier.clickable { menu = true }.padding(4.dp), fontSize = 18.sp, color = Muted)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DownloadMenuItems(item) { menu = false }
        }
    }
}

private fun status(entry: DownloadEntry): String = when {
    entry.isDone -> listOfNotNull(Format.runtime(entry.meta.item.runTimeTicks), size(entry.bytes)).joinToString(" · ")
    entry.isFailed -> "Download failed. Use ⋯ to try again."
    entry.bytes > 0 -> "Downloading · ${entry.percent.toInt()}% · ${size(entry.bytes)}"
    else -> if (entry.meta.isHls) "Waiting for the server to convert it…" else "Waiting…"
}

internal fun size(bytes: Long): String? = when {
    bytes <= 0 -> null
    bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    else -> "${bytes shr 20} MB"
}

/** "Download", "Cancel download" or "Delete download", for movie and episode menus. Nothing for shows. */
@Composable
fun DownloadMenuItems(item: Item, onDismiss: () -> Unit) {
    if (!Downloads.isDownloadable(item)) return
    val action = rememberDownloadAction(item, onDismiss)
    DropdownMenuItem(text = { Text(action.label) }, onClick = action.run)
}

/** The title page's download button: shows progress while downloading. */
@Composable
fun DownloadButton(item: Item) {
    if (!Downloads.isDownloadable(item)) return
    val action = rememberDownloadAction(item) {}
    val entry = Downloads.entries[item.id]
    val symbol = when {
        entry == null || entry.isFailed -> "⤓"
        entry.isDone -> "✓"
        else -> "${entry.percent.toInt()}%"
    }
    CircleButton(symbol, action.label, action.run)
}

class DownloadAction(val label: String, val run: () -> Unit)

@Composable
private fun rememberDownloadAction(item: Item, onDone: () -> Unit): DownloadAction {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val entry = Downloads.entries[item.id]
    return when {
        entry != null && !entry.isFailed -> DownloadAction(if (entry.isDone) "Delete download" else "Cancel download") {
            onDone()
            Downloads.remove(item.id)
            toast(context, if (entry.isDone) "Download deleted" else "Download cancelled")
        }
        else -> DownloadAction(if (entry?.isFailed == true) "Try download again" else "Download") {
            onDone()
            val activity = context as? Activity ?: return@DownloadAction
            scope.launch {
                runCatching { Downloads.start(activity, item) }
                    .onSuccess { toast(context, "Downloading ${Format.title(item)}") }
                    .onFailure { toast(context, Session.message(it)) }
            }
        }
    }
}
