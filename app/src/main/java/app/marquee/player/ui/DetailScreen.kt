package app.marquee.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import kotlinx.coroutines.launch

/** Title page: artwork, Play/Resume, My List, overview; seasons and episodes for shows; More Like This. */
@Composable
fun DetailScreen(item: Item, onOpen: (Item) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Episodes open their show's page.
    val titleId = if (item.isEpisode) item.seriesId ?: item.id else item.id
    var full by remember(titleId) { mutableStateOf<Item?>(null) }
    var seasons by remember(titleId) { mutableStateOf<List<Item>>(emptyList()) }
    var seasonId by remember(titleId) { mutableStateOf<String?>(null) }
    var episodes by remember(titleId) { mutableStateOf<List<Item>>(emptyList()) }
    var playTarget by remember(titleId) { mutableStateOf<Item?>(null) }
    var similar by remember(titleId) { mutableStateOf<List<Item>>(emptyList()) }
    var isFavorite by remember(titleId) { mutableStateOf(false) }
    var error by remember(titleId) { mutableStateOf<String?>(null) }
    var moreMenu by remember { mutableStateOf(false) }
    var seasonMenu by remember { mutableStateOf(false) }
    val shown = full ?: item

    LaunchedEffect(titleId, Session.libraryVersion) {
        val client = Session.client
        runCatching {
            val loaded = client.item(titleId)
            full = loaded
            isFavorite = loaded.userData?.isFavorite ?: false
            if (loaded.isSeries) {
                val list = client.seasons(loaded.id)
                seasons = list
                val next = runCatching { client.playableItem(loaded) }.getOrNull()
                playTarget = next
                if (seasonId == null) {
                    seasonId = next?.seasonId ?: list.firstOrNull { (it.indexNumber ?: 0) > 0 }?.id ?: list.firstOrNull()?.id
                }
            } else {
                playTarget = loaded
            }
            error = null
        }.onFailure { error = Session.message(it) }
        similar = runCatching { client.similar(titleId) }.getOrDefault(similar)
    }

    LaunchedEffect(seasonId, Session.libraryVersion) {
        val id = seasonId ?: return@LaunchedEffect
        val list = runCatching { Session.client.episodes(titleId, id) }.getOrDefault(emptyList())
        if (seasonId == id) episodes = list // ignore answers for a season no longer picked
    }

    fun toggleFavorite() {
        val next = !isFavorite
        isFavorite = next
        scope.launch {
            runCatching { Session.client.setFavorite(shown.id, next) }
                .onSuccess { Session.libraryChanged() }
                .onFailure { isFavorite = !next; error = Session.message(it) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item(key = "header") { Header(shown) }
            item(key = "info") {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(Format.meta(shown), fontSize = 14.sp, color = Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val target = playTarget
                        if (target != null) {
                            Button(
                                onClick = { play(context, target) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.weight(1f),
                            ) { Text(if (Format.resumeSeconds(target) > 0) "▶\uFE0E  Resume" else "▶\uFE0E  Play", fontWeight = FontWeight.Bold) }
                        } else if (error == null) {
                            CircularProgressIndicator(Modifier.size(32.dp))
                        }
                        CircleButton(if (isFavorite) "✓" else "+", if (isFavorite) "Remove from My List" else "Add to My List") { toggleFavorite() }
                        DownloadButton(shown)
                        Box {
                            CircleButton("⋯", "More") { moreMenu = true }
                            WatchActionsMenu(shown, moreMenu, { moreMenu = false }, resumeItem = playTarget)
                        }
                    }
                    val next = playTarget
                    if (next != null && next.isEpisode) {
                        Format.episodeLabel(next)?.let { Text("$it “${next.name.orEmpty()}”", fontSize = 13.sp, color = Muted) }
                    }
                    shown.overview?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 15.sp) }
                    shown.genres?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(" · "), fontSize = 13.sp, color = Muted) }
                    error?.let { Text(it, fontSize = 13.sp, color = Accent) }
                }
            }
            if (shown.isSeries) {
                item(key = "episodes-head") {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Episodes", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                        val current = seasons.firstOrNull { it.id == seasonId }
                        if (seasons.size > 1) {
                            Box {
                                TextButton(onClick = { seasonMenu = true }) { Text("${current?.name ?: "Season"}  ▾") }
                                DropdownMenu(seasonMenu, { seasonMenu = false }) {
                                    seasons.forEach { s ->
                                        DropdownMenuItem(text = { Text(s.name ?: "Season") }, onClick = { seasonMenu = false; seasonId = s.id })
                                    }
                                }
                            }
                        } else if (current != null) {
                            Text(current.name.orEmpty(), color = Muted)
                        }
                    }
                }
                items(episodes, key = { it.id }) { ep -> EpisodeRow(ep, highlighted = ep.id == playTarget?.id) { play(context, ep) } }
            }
            if (similar.isNotEmpty()) {
                item(key = "similar") { Shelf("More Like This", similar, ShelfStyle.POSTER, onOpen) }
            }
            item(key = "end") { Box(Modifier.height(24.dp)) }
        }
        Box(
            Modifier.statusBarsPadding().padding(8.dp).size(40.dp).clip(CircleShape).background(Color(0x99000000)).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Text("←", fontSize = 22.sp) }
    }
}

@Composable
private fun Header(item: Item) {
    val client = Session.client
    Box(Modifier.fillMaxWidth().height(300.dp)) {
        RemoteImage(client.backdropUrl(item), Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Background)))
        val logo = client.logoUrl(item)
        Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            if (logo != null) {
                RemoteImage(logo, Modifier.width(240.dp).height(90.dp), ContentScale.Fit)
            } else {
                Text(item.name.orEmpty(), fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun CircleButton(symbol: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color(0x26FFFFFF)).clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(symbol, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun EpisodeRow(episode: Item, highlighted: Boolean, onPlay: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(if (highlighted) Color(0x14FFFFFF) else Color.Transparent)
                .clickable(onClick = onPlay)
                .padding(8.dp)
                .alpha(if (episode.userData?.played == true) 0.7f else 1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.width(140.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(5.dp))) {
                RemoteImage(Session.client.landscapeUrl(episode, 400), Modifier.fillMaxSize())
                Text("▶\uFE0E", Modifier.align(Alignment.Center), fontSize = 22.sp)
                val progress = Format.progress(episode)
                if (progress > 0 && progress < 1) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("${episode.indexNumber?.let { "$it. " }.orEmpty()}${episode.name.orEmpty()}", fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2)
                Format.runtime(episode.runTimeTicks)?.let { Text(it, fontSize = 12.sp, color = Muted) }
                episode.overview?.let { Text(it, fontSize = 12.sp, color = Muted, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
            Text("⋯", Modifier.clickable { menu = true }.padding(4.dp), fontSize = 18.sp, color = Muted)
        }
        WatchActionsMenu(episode, menu, { menu = false })
    }
}
