package app.marquee.player

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import app.marquee.player.core.Item
import app.marquee.player.downloads.Downloads
import app.marquee.player.ui.Accent
import app.marquee.player.ui.Background
import app.marquee.player.ui.DetailScreen
import app.marquee.player.ui.HomeScreen
import app.marquee.player.ui.LoginScreen
import app.marquee.player.ui.MarqueeTheme
import app.marquee.player.ui.MyListScreen
import app.marquee.player.ui.SearchScreen
import app.marquee.player.ui.DownloadsScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(this)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MarqueeTheme {
                Box(Modifier.fillMaxSize().background(Background)) {
                    if (Session.isSignedIn) MainTabs() else LoginScreen()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Back from the player or another app: watch state may have changed.
        if (started) Session.libraryChanged()
        started = true
        // Positions watched offline reach Jellyfin once it's reachable again.
        Session.appScope.launch { if (Downloads.syncProgress()) Session.libraryChanged() }
    }
}

private enum class Tab(val label: String, val symbol: String) { HOME("Home", "⌂"), SEARCH("Search", "⌕"), LIST("My List", "＋"), DOWNLOADS("Downloads", "⤓") }

@Composable
private fun MainTabs() {
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    // Title pages opened from any tab, newest last. Back pops them before leaving the app.
    val stack = remember { mutableStateListOf<Item>() }
    val open: (Item) -> Unit = { stack.add(it) }
    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.isEmpty() && tab != Tab.HOME) { tab = Tab.HOME }

    Scaffold(
        containerColor = Background,
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF0B0B0B)) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t && stack.isEmpty(),
                        onClick = { stack.clear(); tab = t },
                        icon = { Text(t.symbol, fontSize = 20.sp) },
                        label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(indicatorColor = Accent.copy(alpha = 0.25f)),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding())) {
            // The tab stays composed under title pages, so going back keeps its rows and scroll position.
            when (tab) {
                Tab.HOME -> HomeScreen(open)
                Tab.SEARCH -> SearchScreen(open)
                Tab.LIST -> MyListScreen(open)
                Tab.DOWNLOADS -> DownloadsScreen()
            }
            stack.lastOrNull()?.let { top ->
                // Opaque, and takes every touch so nothing reaches the tab underneath.
                Box(Modifier.fillMaxSize().background(Background).clickable(interactionSource = null, indication = null) {}) {
                    key(top.id, stack.size) { DetailScreen(top, open, onBack = { stack.removeAt(stack.lastIndex) }) }
                }
            }
        }
    }
}
