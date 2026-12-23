package app.marquee.player.downloads

import app.marquee.player.core.Item
import app.marquee.player.core.JellyfinClient
import app.marquee.player.core.UserData
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadMetaTest {
    /** The details stored with a download are all the Downloads tab and the player have when offline. */
    @Test fun survivesBeingStoredWithTheDownload() {
        val meta = DownloadMeta(
            item = Item("e1", name = "Pilot", type = "Episode", seriesName = "Show", runTimeTicks = 100, userData = UserData(playbackPositionTicks = 40)),
            isHls = true, playMethod = "Transcode", mediaSourceId = "ms1", playSessionId = "ps1",
            subtitles = listOf(SubtitleFile("http://srv/Videos/e1/ms1/Subtitles/3/0/Stream.vtt?api_key=t", "eng", "English")),
        )
        val bytes = JellyfinClient.json.encodeToString(DownloadMeta.serializer(), meta).toByteArray()
        assertEquals(meta, JellyfinClient.json.decodeFromString(DownloadMeta.serializer(), String(bytes)))
    }
}
