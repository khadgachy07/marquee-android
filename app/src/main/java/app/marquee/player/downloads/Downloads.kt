package app.marquee.player.downloads

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import app.marquee.player.R
import app.marquee.player.Session
import app.marquee.player.core.DeviceProfile
import app.marquee.player.core.Format
import app.marquee.player.core.Item
import app.marquee.player.core.JellyfinClient
import app.marquee.player.player.detectCodecs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

/** What a download needs to be listed and played with no connection. Stored inside the download request. */
@Serializable
data class DownloadMeta(
    val item: Item,
    val isHls: Boolean,
    val playMethod: String,
    val mediaSourceId: String? = null,
    val playSessionId: String? = null,
    val subtitles: List<SubtitleFile> = emptyList(),
)

@Serializable
data class SubtitleFile(val url: String, val language: String? = null, val label: String)

/** A download as the screens show it. */
data class DownloadEntry(val meta: DownloadMeta, val state: Int, val percent: Float, val bytes: Long) {
    val isDone get() = state == Download.STATE_COMPLETED
    val isFailed get() = state == Download.STATE_FAILED
}

/**
 * Downloads for offline viewing (design: docs/DOWNLOADS.md). Media3's DownloadManager fetches the original file
 * or Jellyfin's converted HLS stream into app-private storage; the player reads them through [playbackDataSource].
 */
object Downloads {
    private const val SUB = ":sub:"
    private lateinit var appContext: Context

    /** Main downloads by item id, kept current for Compose (progress is polled while something downloads). */
    val entries = mutableStateMapOf<String, DownloadEntry>()

    private val database by lazy { StandaloneDatabaseProvider(appContext) }
    private val cache by lazy { SimpleCache(File(appContext.filesDir, "downloads"), NoOpCacheEvictor(), database) }

    // Jellyfin holds a request open until the answer exists (subtitles being extracted, a segment being converted).
    private val http by lazy { DefaultHttpDataSource.Factory().setReadTimeoutMs(120_000).setConnectTimeoutMs(15_000) }

    val manager: DownloadManager by lazy {
        // Runnable::run: one thread per download, segments in order, so a conversion is never asked to jump ahead.
        DownloadManager(appContext, database, cache, http, Runnable::run).apply {
            maxParallelDownloads = 1
            addListener(object : DownloadManager.Listener {
                override fun onDownloadChanged(manager: DownloadManager, download: Download, finalException: Exception?) {
                    refresh()
                    if (download.state == Download.STATE_COMPLETED || download.state == Download.STATE_FAILED) stopConversion(download)
                }

                override fun onDownloadRemoved(manager: DownloadManager, download: Download) {
                    refresh()
                    stopConversion(download)
                }
            })
        }
    }

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        // DownloadManager is used from the main thread, as Media3 expects.
        Session.appScope.launch(Dispatchers.Main) {
            while (true) {
                refresh()
                delay(if (manager.currentDownloads.isEmpty()) 5_000 else 1_000)
            }
        }
    }

    /** Streams as before, but answers from the phone for anything downloaded. Never writes. */
    fun playbackDataSource(upstream: DataSource.Factory): DataSource.Factory =
        CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(upstream).setCacheWriteDataSinkFactory(null)

    fun isDownloadable(item: Item) = item.type == "Movie" || item.type == "Episode" || item.type == "Video"

    /** Starts downloading [item]: asks Jellyfin for the same file or conversion that playback would use. */
    suspend fun start(activity: Activity, item: Item) {
        askForNotifications(activity)
        val client = Session.client
        val info = client.playbackInfo(item.id, DeviceProfile.build(detectCodecs()))
        val plan = client.plan(item.id, info)
        val meta = DownloadMeta(
            item = item, isHls = plan.isHls, playMethod = plan.playMethod, mediaSourceId = plan.mediaSourceId,
            playSessionId = plan.playSessionId,
            subtitles = plan.subtitles.map { SubtitleFile(it.url, it.language, it.label) },
        )
        meta.subtitles.forEachIndexed { i, sub -> add(DownloadRequest.Builder("${item.id}$SUB$i", sub.url.toUri()).build()) }
        add(
            DownloadRequest.Builder(item.id, plan.url.toUri())
                .setMimeType(if (plan.isHls) MimeTypes.APPLICATION_M3U8 else null)
                .setData(JellyfinClient.json.encodeToString(DownloadMeta.serializer(), meta).toByteArray())
                .build(),
        )
    }

    /** Deletes a download and its subtitle files. */
    fun remove(itemId: String) {
        val subs = entries[itemId]?.meta?.subtitles?.size ?: 0
        (listOf(itemId) + (0 until subs).map { "$itemId$SUB$it" })
            .forEach { DownloadService.sendRemoveDownload(appContext, MarqueeDownloadService::class.java, it, false) }
    }

    /** Signing out: the stored addresses carry the old token. */
    fun removeAll() {
        if (!::appContext.isInitialized) return
        DownloadService.sendRemoveAllDownloads(appContext, MarqueeDownloadService::class.java, false)
        entries.clear()
    }

    /** The finished download of [itemId], ready for the player. */
    fun completed(itemId: String): DownloadMeta? = entries[itemId]?.takeIf { it.isDone }?.meta

    /** The player's item for a finished download: the saved address, read back from the phone. */
    fun mediaItem(itemId: String): MediaItem? =
        manager.downloadIndex.getDownload(itemId)?.takeIf { it.state == Download.STATE_COMPLETED }?.request?.toMediaItem()

    // ---- Watch position of downloaded playback, sent to Jellyfin when online.

    private val prefs get() = appContext.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    fun savePosition(itemId: String, seconds: Double) = prefs.edit().putFloat(itemId, seconds.toFloat()).apply()

    fun savedPosition(itemId: String): Double? = prefs.all[itemId]?.let { (it as? Float)?.toDouble() }

    /** Sends queued positions; each one is kept until Jellyfin accepted it. True when any was sent. */
    suspend fun syncProgress(): Boolean {
        if (!::appContext.isInitialized || !Session.isSignedIn) return false
        var sent = false
        val client = Session.client
        for ((id, value) in prefs.all) {
            val seconds = (value as? Float)?.toDouble() ?: continue
            val item = entries[id]?.meta?.item
            val ok = runCatching { client.syncPosition(id, seconds, item) }.isSuccess
            if (ok) { prefs.edit().remove(id).apply(); sent = true }
        }
        return sent
    }

    // ---- Internals

    private fun add(request: DownloadRequest) =
        DownloadService.sendAddDownload(appContext, MarqueeDownloadService::class.java, request, false)

    private fun refresh() {
        val all = buildList {
            manager.downloadIndex.getDownloads().use { c -> while (c.moveToNext()) add(c.download) }
        }
        val live = manager.currentDownloads.associateBy { it.request.id }
        val fresh = all.filter { SUB !in it.request.id }.mapNotNull { d ->
            val meta = d.meta() ?: return@mapNotNull null
            val current = live[d.request.id] ?: d
            d.request.id to DownloadEntry(meta, current.state, current.percentDownloaded.coerceAtLeast(0f), current.bytesDownloaded)
        }.toMap()
        if (fresh != entries.toMap()) {
            entries.keys.retainAll(fresh.keys)
            entries.putAll(fresh)
        }
    }

    private fun Download.meta(): DownloadMeta? =
        runCatching { JellyfinClient.json.decodeFromString(DownloadMeta.serializer(), String(request.data)) }.getOrNull()

    /** A converted download is done (or gone): free the conversion on the server. */
    private fun stopConversion(download: Download) {
        val meta = download.meta() ?: return
        val session = meta.playSessionId ?: return
        if (!meta.isHls) return
        val client = Session.client
        Session.appScope.launch { client.stopEncoding(session) }
    }

    private fun askForNotifications(activity: Activity) {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
    }
}

/** Keeps downloads running in the background, with a progress notification. */
class MarqueeDownloadService : DownloadService(
    1, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, CHANNEL, R.string.downloads_channel, 0,
) {
    private val notifications by lazy { DownloadNotificationHelper(this, CHANNEL) }

    override fun getDownloadManager(): DownloadManager {
        Downloads.init(this)
        return Downloads.manager
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val titles = downloads.mapNotNull { d ->
            Downloads.entries[d.request.id]?.meta?.item?.let(Format::title)
        }
        return notifications.buildProgressNotification(this, R.drawable.ic_download, null, titles.firstOrNull(), downloads, notMetRequirements)
    }

    private companion object { const val CHANNEL = "downloads" }
}
