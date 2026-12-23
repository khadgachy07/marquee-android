package app.marquee.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.marquee.player.Session
import app.marquee.player.core.Item
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

private data class ShelfData(val id: String, val title: String, val items: List<Item>, val style: ShelfStyle)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(onOpen: (Item) -> Unit) {
    var hero by remember { mutableStateOf<Item?>(null) }
    var shelves by remember { mutableStateOf<List<ShelfData>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var reloadTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Session.libraryVersion, reloadTick) {
        val client = Session.client
        runCatching {
            coroutineScope {
                val views = async { client.views() }
                val resume = async { runCatching { client.resume() }.getOrDefault(emptyList()) }
                val nextUp = async { runCatching { client.nextUp() }.getOrDefault(emptyList()) }
                val favorites = async { runCatching { client.favorites() }.getOrDefault(emptyList()) }
                val heroPick = async {
                    runCatching {
                        client.items(mapOf("includeItemTypes" to "Movie,Series", "imageTypes" to "Backdrop",
                            "sortBy" to "Random", "isPlayed" to "false", "limit" to "1")).firstOrNull()
                    }.getOrNull()
                }
                // The library list doubles as the "is the server reachable" check.
                val libraries = views.await().filter { it.collectionType == "movies" || it.collectionType == "tvshows" }
                val latest = libraries.map { lib -> lib to async { runCatching { client.latest(lib.id) }.getOrDefault(emptyList()) } }
                val rows = buildList {
                    resume.await().takeIf { it.isNotEmpty() }?.let { add(ShelfData("resume", "Continue Watching", it, ShelfStyle.LANDSCAPE)) }
                    nextUp.await().takeIf { it.isNotEmpty() }?.let { add(ShelfData("next", "Next Up", it, ShelfStyle.LANDSCAPE)) }
                    favorites.await().takeIf { it.isNotEmpty() }?.let { add(ShelfData("list", "My List", it, ShelfStyle.POSTER)) }
                    for ((lib, items) in latest) {
                        items.await().takeIf { it.isNotEmpty() }?.let { add(ShelfData("new-${lib.id}", "New in ${lib.name ?: "Library"}", it, ShelfStyle.POSTER)) }
                    }
                }
                hero = heroPick.await() ?: hero
                shelves = rows
                error = if (rows.isEmpty() && hero == null) "Nothing here yet. Your Jellyfin libraries look empty." else null
            }
        }.onFailure { error = Session.message(it) }
        loaded = true
        refreshing = false
    }

    PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; reloadTick++ }, modifier = Modifier.fillMaxSize()) {
        // Without a billboard, keep the first row clear of the top bar.
        val top = if (hero == null) 88.dp else 0.dp
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = top, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            hero?.let { item(key = "hero") { Hero(it, onOpen) } }
            items(shelves, key = { it.id }) { Shelf(it.title, it.items, it.style, onOpen) }
            when {
                error != null -> item { CenteredMessage(error!!, "Try Again") { reloadTick++ } }
                !loaded -> item { Box(Modifier.fillMaxWidth().padding(top = 160.dp), Alignment.Center) { CircularProgressIndicator() } }
            }
        }
        TopBar(Modifier.align(Alignment.TopCenter))
    }
}

/** Wordmark and the profile menu, over the top of Home. */
@Composable
private fun TopBar(modifier: Modifier = Modifier) {
    var menu by remember { mutableStateOf(false) }
    Row(modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Wordmark()
        Spacer(Modifier.weight(1f))
        Box {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Accent).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) { Text(Session.user?.name?.take(1)?.uppercase().orEmpty(), fontWeight = FontWeight.Bold) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Signed in as ${Session.user?.name.orEmpty()}") }, onClick = {}, enabled = false)
                DropdownMenuItem(text = { Text("Sign Out") }, onClick = { menu = false; Session.signOut() })
            }
        }
    }
}

@Composable
fun SearchScreen(onOpen: (Item) -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Item>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val term = query.trim()
        if (term.isEmpty()) { results = emptyList(); error = null; return@LaunchedEffect }
        delay(300) // typing debounce: a new letter restarts this effect
        runCatching { Session.client.search(term) }
            .onSuccess { results = it; error = null }
            .onFailure { error = Session.message(it) }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        OutlinedTextField(
            query, { query = it }, placeholder = { Text("Movies, shows, collections") }, singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        when {
            error != null -> CenteredMessage(error!!)
            query.isNotBlank() && results.isEmpty() -> CenteredMessage("No results for “${query.trim()}”.")
            else -> PosterGrid(results, onOpen)
        }
    }
}

@Composable
fun MyListScreen(onOpen: (Item) -> Unit) {
    var items by remember { mutableStateOf<List<Item>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Session.libraryVersion) {
        runCatching { Session.client.favorites() }
            .onSuccess { items = it; error = null }
            .onFailure { error = Session.message(it) }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("My List", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(16.dp))
        val list = items
        when {
            error != null -> CenteredMessage(error!!)
            list == null -> Box(Modifier.fillMaxWidth().padding(top = 120.dp), Alignment.Center) { CircularProgressIndicator() }
            list.isEmpty() -> CenteredMessage("Tap + on a movie or show to save it here.")
            else -> PosterGrid(list, onOpen)
        }
    }
}

@Composable
private fun PosterGrid(items: List<Item>, onOpen: (Item) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(108.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(items, key = { it.id }) { ItemCard(it, ShelfStyle.POSTER, onOpen, Modifier.fillMaxWidth()) }
    }
}
