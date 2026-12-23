package app.marquee.player.player

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Bundle
import android.os.Looper
import android.util.Log
import android.util.Rational
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import app.marquee.player.downloads.DownloadMeta
import app.marquee.player.downloads.Downloads
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import androidx.media3.session.MediaSession
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.marquee.player.Session
import app.marquee.player.core.Codecs
import app.marquee.player.core.DeviceProfile
import app.marquee.player.core.Format
import app.marquee.player.core.Item
import app.marquee.player.core.JellyfinException
import app.marquee.player.core.PlaybackEvent
import app.marquee.player.core.PlaybackPlan
import app.marquee.player.ui.MarqueeTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One playback: asks Jellyfin how to stream, plays with ExoPlayer, resumes, reports progress, and rolls on to
 * the next episode. ExoPlayer's own controls give seeking, audio tracks, subtitles and playback speed; this adds
 * the title, Fill/Fit, Next Episode and Picture in Picture.
 */
class PlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ITEM_ID = "itemId"
        private const val TAG = "MarqueePlayer"
        /** Play method of a title played from the phone's downloads. */
        private const val DOWNLOADED = "Downloaded"
    }

    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private var mediaSession: MediaSession? = null
    private val codecs by lazy { detectCodecs() }
    private val profile by lazy { DeviceProfile.build(codecs) }

    private var item: Item? = null
    private var plan: PlaybackPlan? = null
    private var nextEpisode: Item? = null
    private var loadJob: Job? = null
    private var progressJob: Job? = null
    private var directPlayFailed = false
    private var closed = false

    // Overlay state.
    private var title by mutableStateOf("")
    private var controlsVisible by mutableStateOf(true)
    private var hasNext by mutableStateOf(false)
    private var fill by mutableStateOf(false)
    private var inPip by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)

    private val position: Double get() = player.currentPosition.coerceAtLeast(0) / 1000.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(this)
        val itemId = intent.getStringExtra(EXTRA_ITEM_ID)
        if (itemId == null || !Session.isSignedIn) { finish(); return }

        // Subtitles load as one side file that never holds back the video. With Media3's default
        // (parse during extraction) playback waits until Jellyfin answers the subtitle request, which
        // takes as long as it needs to extract them from the file the first time (48 s seen on a 1080p MKV).
        // Both calls are deprecated in Media3 1.5: recheck them when upgrading Media3.
        val renderers = object : DefaultRenderersFactory(this) {
            override fun buildTextRenderers(context: Context, output: TextOutput, looper: Looper, mode: Int, out: ArrayList<Renderer>) {
                out.add(TextRenderer(output, looper).apply { experimentalSetLegacyDecodingEnabled(true) })
            }
        }
        // Jellyfin holds a request open until the answer exists: subtitles it is extracting (87 s seen) or a
        // segment it is still converting. Media3's 8 s read timeout dropped those subtitles for the whole session.
        val jellyfinHttp = DefaultHttpDataSource.Factory().setReadTimeoutMs(120_000)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(Downloads.playbackDataSource(DefaultDataSource.Factory(this, jellyfinHttp))).experimentalParseSubtitlesDuringExtraction(false))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(listener)
        mediaSession = MediaSession.Builder(this, player).build()

        playerView = PlayerView(this).apply {
            player = this@PlayerActivity.player
            keepScreenOn = true
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { controlsVisible = it == View.VISIBLE })
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = close()
        })

        setContent { MarqueeTheme { Content() } }
        load(itemId, startSeconds = null)
    }

    @androidx.compose.runtime.Composable
    private fun Content() {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView({ playerView }, Modifier.fillMaxSize()) {
                it.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                it.useController = !inPip
            }
            if (controlsVisible && !inPip) {
                Row(
                    Modifier.fillMaxWidth().safeDrawingPadding().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OverlayButton("←", "Close") { close() }
                    Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (hasNext) OverlayButton("Next Episode ▶\uFE0E▶\uFE0E", "Next Episode") { playNext() }
                    OverlayButton(if (fill) "Fit" else "Fill", if (fill) "Fit to screen" else "Fill screen") { fill = !fill }
                }
            }
            error?.let { message ->
                AlertDialog(
                    onDismissRequest = { close() },
                    title = { Text("Can’t play this") },
                    text = { Text(message) },
                    confirmButton = { TextButton(onClick = { close() }) { Text("Close") } },
                )
            }
        }
    }

    @androidx.compose.runtime.Composable
    private fun OverlayButton(text: String, label: String, onClick: () -> Unit) {
        Text(
            text,
            Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0x99000000))
                .clickable(onClickLabel = label, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 15.sp, fontWeight = FontWeight.Bold,
        )
    }

    // ---- Loading

    /** `startSeconds` null = the saved resume point. `allowDirectPlay = false`: ask for a converted (HLS) stream. */
    private fun load(requestedId: String, startSeconds: Double?, allowDirectPlay: Boolean = true) {
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val client = Session.client
                Downloads.completed(requestedId)?.let { playDownloaded(it, startSeconds); return@launch }
                // Fresh copy for the latest resume point; shows/collections become their episode/title.
                val playable = client.playableItem(client.item(requestedId))
                val info = client.playbackInfo(playable.id, profile, allowDirectPlay = allowDirectPlay)
                val newPlan = client.plan(playable.id, info)
                item = playable
                plan = newPlan
                title = Format.title(playable)
                findNextEpisode(playable)

                val mediaItem = MediaItem.Builder()
                    .setUri(newPlan.url)
                    .setMediaId(playable.id)
                    .setMimeType(if (newPlan.isHls) MimeTypes.APPLICATION_M3U8 else null)
                    .setSubtitleConfigurations(newPlan.subtitles.map {
                        MediaItem.SubtitleConfiguration.Builder(it.url.toUri())
                            .setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage(it.language)
                            .setLabel(it.label)
                            .build()
                    })
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
                    .build()
                applySubtitlePreference()
                val start = startSeconds ?: Format.resumeSeconds(playable)
                Log.i(TAG, "play ${playable.id} method=${newPlan.playMethod} hls=${newPlan.isHls} start=$start subs=${newPlan.subtitles.size} $codecs")
                player.setMediaItem(mediaItem, (start * 1000).toLong())
                player.prepare()
                player.play()
                client.report(PlaybackEvent.START, playable.id, newPlan, start, isPaused = false)
                startProgressReports()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "load failed", e)
                error = Session.message(e)
            }
        }
    }

    /** A title saved on this phone: plays from the phone, online or not. Its position is sent to Jellyfin later. */
    private suspend fun playDownloaded(meta: DownloadMeta, startSeconds: Double?) {
        val saved = Downloads.mediaItem(meta.item.id) ?: throw JellyfinException.noPlayableSource
        // The latest resume point when the server answers quickly; otherwise what was saved with the download.
        val playable = withTimeoutOrNull(3_000) { runCatching { Session.client.item(meta.item.id) }.getOrNull() } ?: meta.item
        item = playable
        plan = PlaybackPlan(saved.localConfiguration?.uri.toString(), DOWNLOADED, null, meta.mediaSourceId.orEmpty(), meta.isHls, emptyList())
        title = Format.title(playable)
        findNextEpisode(playable)
        val mediaItem = saved.buildUpon()
            .setMediaId(playable.id)
            .setSubtitleConfigurations(meta.subtitles.map {
                MediaItem.SubtitleConfiguration.Builder(it.url.toUri())
                    .setMimeType(MimeTypes.TEXT_VTT)
                    .setLanguage(it.language)
                    .setLabel(it.label)
                    .build()
            })
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()
        applySubtitlePreference()
        val start = startSeconds ?: Downloads.savedPosition(playable.id) ?: Format.resumeSeconds(playable)
        Log.i(TAG, "play ${playable.id} method=$DOWNLOADED hls=${meta.isHls} start=$start subs=${meta.subtitles.size}")
        player.setMediaItem(mediaItem, (start * 1000).toLong())
        player.prepare()
        player.play()
        startProgressReports()
    }

    private fun findNextEpisode(current: Item) {
        nextEpisode = null
        hasNext = false
        if (!current.isEpisode) return
        lifecycleScope.launch {
            val next = runCatching { Session.client.nextEpisode(current) }.getOrNull()
            if (item?.id != current.id) return@launch // moved on meanwhile
            nextEpisode = next
            hasNext = next != null
        }
    }

    private fun playNext() {
        val next = nextEpisode ?: return
        endStream()
        directPlayFailed = false
        load(next.id, startSeconds = 0.0)
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) playedToEnd()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) = reportProgress()

        override fun onPlayerError(e: PlaybackException) {
            val current = item
            val p = plan
            Log.w(TAG, "player error ${e.errorCodeName} method=${p?.playMethod}", e)
            // The device said it could decode this but couldn't: ask Jellyfin for a converted stream instead.
            if (current != null && p?.playMethod == "DirectPlay" && !directPlayFailed) {
                directPlayFailed = true
                val at = position
                endStream()
                load(current.id, at, allowDirectPlay = false)
            } else {
                error = "Playback failed (${e.errorCodeName})."
            }
        }
    }

    private fun playedToEnd() {
        val finished = item ?: return close()
        endStream()
        lifecycleScope.launch {
            val next = if (finished.isEpisode) runCatching { Session.client.nextEpisode(finished) }.getOrNull() else null
            if (next == null) close() else { directPlayFailed = false; load(next.id, startSeconds = 0.0) }
        }
    }

    // ---- Progress

    private fun startProgressReports() {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch {
            while (isActive) {
                delay(10_000)
                reportProgress()
            }
        }
    }

    private fun reportProgress() {
        val p = plan ?: return
        val id = item?.id ?: return
        val pos = position
        if (p.playMethod == DOWNLOADED) { Downloads.savePosition(id, pos); return }
        val paused = !player.isPlaying
        lifecycleScope.launch { Session.client.report(PlaybackEvent.PROGRESS, id, p, pos, paused) }
    }

    /** Tells Jellyfin this stream stopped (it saves the resume point) and frees any conversion. Runs to completion
     *  even when the activity is gone. */
    private fun endStream(): Job? {
        progressJob?.cancel()
        val p = plan ?: return null
        val id = item?.id ?: return null
        plan = null
        rememberSubtitleChoice()
        val pos = position
        player.pause()
        if (p.playMethod == DOWNLOADED) {
            Downloads.savePosition(id, pos)
            return Session.appScope.launch { Downloads.syncProgress() }
        }
        val client = Session.client
        return Session.appScope.launch {
            client.report(PlaybackEvent.STOPPED, id, p, pos, isPaused = true)
            if (p.playMethod != "DirectPlay" && p.playSessionId != null) client.stopEncoding(p.playSessionId)
        }
    }

    // ---- Subtitles: remembered by language, so the next title starts the same way.

    private fun rememberSubtitleChoice() {
        val textGroups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (textGroups.isEmpty()) return
        val selected = textGroups.firstOrNull { it.isSelected } ?: run { Session.subtitleLanguage = "off"; return }
        val format = (0 until selected.length).firstOrNull { selected.isTrackSelected(it) }?.let { selected.getTrackFormat(it) }
        format?.language?.let { Session.subtitleLanguage = it }
    }

    private fun applySubtitlePreference() {
        val language = Session.subtitleLanguage
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .apply {
                when (language) {
                    null -> {} // first time: the file's default/forced subtitles, as ExoPlayer picks them
                    "off" -> setPreferredTextLanguage(null).setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    else -> setPreferredTextLanguage(language).setIgnoredTextSelectionFlags(0)
                }
            }
            .build()
    }

    // ---- Picture in Picture and closing

    /** Another title picked while this one plays in PiP (the activity is single-task): switch to it. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val id = intent.getStringExtra(EXTRA_ITEM_ID) ?: return
        if (!::player.isInitialized || closed || id == item?.id) return
        endStream()
        directPlayFailed = false
        error = null
        load(id, startSeconds = null)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (::player.isInitialized && player.isPlaying && !closed) {
            val size = player.videoSize
            val ratio = if (size.width > 0 && size.height > 0) (size.width * size.pixelWidthHeightRatio / size.height) else 16f / 9f
            val clamped = ratio.coerceIn(1f / 2.39f, 2.39f)
            runCatching {
                enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((clamped * 1000).toInt(), 1000)).build())
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        // Leaving PiP while stopped means the PiP window was dismissed.
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) close()
    }

    override fun onStop() {
        super.onStop()
        if (::player.isInitialized && !inPip) {
            player.pause()
            reportProgress()
        }
    }

    private fun close() {
        if (closed) return
        closed = true
        loadJob?.cancel()
        val stop = if (::player.isInitialized) endStream() else null
        // Screens reload once the stop report has saved the resume point.
        Session.appScope.launch {
            stop?.join()
            withContext(Dispatchers.Main) { Session.libraryChanged() }
        }
        finish()
    }

    override fun onDestroy() {
        if (::player.isInitialized) {
            if (!closed) close()
            mediaSession?.release()
            player.release()
        }
        super.onDestroy()
    }
}

/** Which of Jellyfin's codec names this device has decoders for. */
fun detectCodecs(): Codecs {
    val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
    val types = decoders.flatMap { it.supportedTypes.map(String::lowercase) }.toSet()
    // Many phones decode only 8-bit HEVC; given 10-bit they stall without an error, so ask for 8-bit only.
    val hevcMain10 = decoders.any { info ->
        val type = info.supportedTypes.firstOrNull { it.equals("video/hevc", ignoreCase = true) } ?: return@any false
        info.getCapabilitiesForType(type).profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }
    }
    val video = buildSet {
        add("h264")
        if ("video/hevc" in types) add("hevc")
        if ("video/x-vnd.on2.vp9" in types) add("vp9")
        if ("video/av01" in types) add("av1")
    }
    // AAC, MP3, Opus, Vorbis and FLAC decoders ship with every Android version this app supports.
    val audio = buildSet {
        addAll(listOf("aac", "mp3", "opus", "vorbis", "flac"))
        if ("audio/ac3" in types) add("ac3")
        if ("audio/eac3" in types) add("eac3")
        if ("audio/vnd.dts" in types) add("dts")
        if ("audio/true-hd" in types) add("truehd")
    }
    return Codecs(video, audio, hevcMain10)
}
