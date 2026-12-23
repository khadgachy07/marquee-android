package app.marquee.player.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.marquee.player.Session
import app.marquee.player.core.Format
import app.marquee.player.core.Item
import app.marquee.player.player.PlayerActivity
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

val Accent = Color(0xFFE53935)
val Background = Color(0xFF141414)
val Muted = Color(0xFFB3B3B3)

@Composable
fun MarqueeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Accent, onPrimary = Color.White, background = Background, surface = Color(0xFF1F1F1F)),
    ) {
        // Screens aren't inside a Material Surface, so set the default text color here (it would be black).
        CompositionLocalProvider(LocalContentColor provides Color.White, content = content)
    }
}

@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Text("MARQUEE", modifier = modifier, color = Accent, fontWeight = FontWeight.Black, fontSize = 22.sp, letterSpacing = 1.sp)
}

@Composable
fun RemoteImage(url: String?, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    // Fit is used for logos, which are transparent: no grey placeholder behind them.
    val placeholder = if (contentScale == ContentScale.Fit) Color.Transparent else Color(0xFF2A2A2A)
    AsyncImage(model = url, contentDescription = null, contentScale = contentScale, modifier = modifier.background(placeholder))
}

fun play(context: Context, item: Item) {
    context.startActivity(Intent(context, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_ITEM_ID, item.id))
}

@Composable
fun ProgressLine(value: Double, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(3.dp).background(Color(0x66FFFFFF))) {
        Box(Modifier.fillMaxWidth(value.toFloat().coerceIn(0f, 1f)).height(3.dp).background(Accent))
    }
}

enum class ShelfStyle { LANDSCAPE, POSTER }

/** A titled horizontal row of cards. Tap opens the title; long-press offers watch actions. */
@Composable
fun Shelf(title: String, items: List<Item>, style: ShelfStyle, onOpen: (Item) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 16.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.id }) { item -> ItemCard(item, style, onOpen) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemCard(item: Item, style: ShelfStyle, onOpen: (Item) -> Unit, modifier: Modifier = Modifier) {
    val client = Session.client
    var menu by remember { mutableStateOf(false) }
    val width = if (style == ShelfStyle.POSTER) 112.dp else 220.dp
    Column(modifier.width(width)) {
        Box(
            Modifier
                .aspectRatio(if (style == ShelfStyle.POSTER) 2f / 3f else 16f / 9f)
                .clip(RoundedCornerShape(4.dp))
                .combinedClickable(onClick = { onOpen(item) }, onLongClick = { menu = true }),
        ) {
            val url = if (style == ShelfStyle.POSTER) client.posterUrl(item) ?: client.landscapeUrl(item) else client.landscapeUrl(item)
            RemoteImage(url, Modifier.fillMaxSize())
            if (url == null) {
                Text(item.name.orEmpty(), Modifier.align(Alignment.Center).padding(8.dp), fontSize = 13.sp)
            }
            val progress = Format.progress(item)
            if (progress > 0 && progress < 1) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            WatchActionsMenu(item, expanded = menu, onDismiss = { menu = false })
        }
        if (style == ShelfStyle.LANDSCAPE) {
            val caption = if (item.isEpisode) listOfNotNull(item.seriesName, Format.episodeLabel(item)).joinToString(" · ") else item.name.orEmpty()
            Text(caption, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/**
 * "Mark as Watched" and "Remove from Continue Watching", for long-press menus and the title page's ⋯ menu.
 * `resumeItem` is the episode holding the resume point when `item` is a show.
 */
@Composable
fun WatchActionsMenu(item: Item, expanded: Boolean, onDismiss: () -> Unit, resumeItem: Item? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun change(done: String, action: suspend () -> Unit) {
        onDismiss()
        scope.launch {
            runCatching { action() }
                .onSuccess { toast(context, done); Session.libraryChanged() }
                .onFailure { toast(context, Session.message(it)) }
        }
    }
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val played = item.userData?.played == true
        DropdownMenuItem(
            text = { Text(if (played) "Mark as Unwatched" else "Mark as Watched") },
            onClick = { change(if (played) "Marked as unwatched" else "Marked as watched") { Session.client.setPlayed(item.id, !played) } },
        )
        val resumable = resumeItem ?: item
        if (Format.resumeSeconds(resumable) > 0) {
            DropdownMenuItem(
                text = { Text("Remove from Continue Watching") },
                onClick = { change("Removed from Continue Watching") { Session.client.clearResume(resumable.id) } },
            )
        }
        DownloadMenuItems(item, onDismiss)
    }
}

fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

/** The billboard at the top of Home: backdrop, logo or title, Play and More Info. */
@Composable
fun Hero(item: Item, onOpen: (Item) -> Unit) {
    val client = Session.client
    val context = LocalContext.current
    Box(Modifier.fillMaxWidth().aspectRatio(0.8f)) {
        RemoteImage(client.posterUrl(item, 900) ?: client.backdropUrl(item), Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Background)))
        Column(
            Modifier.align(Alignment.BottomCenter).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val logo = client.logoUrl(item)
            if (logo != null) {
                RemoteImage(logo, Modifier.width(240.dp).height(80.dp), ContentScale.Fit)
            } else {
                Text(item.name.orEmpty(), fontWeight = FontWeight.Black, fontSize = 30.sp)
            }
            item.genres?.take(3)?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), fontSize = 13.sp, color = Muted) }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { play(context, item) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                    shape = RoundedCornerShape(4.dp),
                ) { Text("▶\uFE0E  Play", fontWeight = FontWeight.Bold) }
                Button(
                    onClick = { onOpen(item) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0x66808080), contentColor = Color.White),
                    shape = RoundedCornerShape(4.dp),
                ) { Text("ⓘ  More Info", fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
fun CenteredMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(top = 96.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = Muted)
        if (action != null) {
            Spacer(Modifier.height(12.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}
