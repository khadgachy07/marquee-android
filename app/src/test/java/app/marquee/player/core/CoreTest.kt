package app.marquee.player.core

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ServerUrlTest {
    @Test fun addsSchemeAndTrimsSlashes() {
        assertEquals("http://192.168.1.10:8096", JellyfinClient.serverUrl("  192.168.1.10:8096/ "))
        assertEquals("https://example.com/jellyfin", JellyfinClient.serverUrl("https://example.com/jellyfin//"))
    }

    @Test fun rejectsNonsense() {
        assertNull(JellyfinClient.serverUrl(""))
        assertNull(JellyfinClient.serverUrl("ftp://example.com"))
        assertNull(JellyfinClient.serverUrl("http://"))
    }
}

class FormatTest {
    private val tenMin = 600L * 10_000_000

    @Test fun runtime() {
        assertEquals("52m", Format.runtime(52L * 60 * 10_000_000))
        assertEquals("1h 52m", Format.runtime(112L * 60 * 10_000_000))
        assertNull(Format.runtime(0))
    }

    @Test fun resumeSecondsIgnoresAlmostFinished() {
        assertEquals(300.0, Format.resumeSeconds(Item("a", runTimeTicks = tenMin, userData = UserData(playbackPositionTicks = tenMin / 2))), 0.001)
        assertEquals(0.0, Format.resumeSeconds(Item("a", runTimeTicks = tenMin, userData = UserData(playbackPositionTicks = tenMin * 96 / 100))), 0.001)
        assertEquals(0.0, Format.resumeSeconds(Item("a", runTimeTicks = tenMin)), 0.001)
    }

    @Test fun metaAndTitle() {
        assertEquals("2019 · TV-MA · 3 Seasons", Format.meta(Item("s", type = "Series", productionYear = 2019, officialRating = "TV-MA", childCount = 3)))
        val ep = Item("e", name = "Pilot", type = "Episode", seriesName = "Show", parentIndexNumber = 1, indexNumber = 2)
        assertEquals("Show: S1:E2 “Pilot”", Format.title(ep))
        assertEquals("Movie", Format.title(Item("m", name = "Movie", type = "Movie")))
    }
}

class DecodingTest {
    @Test fun decodesPascalCaseJellyfinJson() {
        val json = """{"Items":[{"Id":"x1","Name":"Film","Type":"Movie","RunTimeTicks":100,"ImageTags":{"Primary":"tag1"},
            "BackdropImageTags":["b1"],"UserData":{"PlaybackPositionTicks":40,"IsFavorite":true,"Played":false},"Unknown":1}],
            "TotalRecordCount":1}"""
        val result = JellyfinClient.json.decodeFromString<ItemsResult>(json)
        val item = result.items.single()
        assertEquals("Film", item.name)
        assertEquals("tag1", item.imageTags?.get("Primary"))
        assertEquals(40L, item.userData?.playbackPositionTicks)
        assertEquals(true, item.userData?.isFavorite)
    }
}

class PlanTest {
    private val client = JellyfinClient("http://srv:8096", "dev1", "Phone", token = "tok", userId = "u1")
    private fun info(source: MediaSource, error: String? = null) =
        PlaybackInfoResponse(mediaSources = listOf(source), playSessionId = "ps1", errorCode = error)

    @Test fun directPlayUsesStaticFileWithToken() {
        val plan = client.plan("i1", info(MediaSource("ms1", container = "mkv,webm", supportsDirectPlay = true, eTag = "e")))
        assertEquals("DirectPlay", plan.playMethod)
        assertFalse(plan.isHls)
        assertTrue(plan.url.startsWith("http://srv:8096/Videos/i1/stream.mkv?"))
        assertTrue("static=true" in plan.url && "api_key=tok" in plan.url && "mediaSourceId=ms1" in plan.url)
    }

    @Test fun transcodeMakesRelativeUrlAbsoluteAndAddsToken() {
        val plan = client.plan("i1", info(MediaSource("ms1", supportsDirectPlay = false,
            transcodingUrl = "/videos/i1/master.m3u8?MediaSourceId=ms1&TranscodeReasons=VideoCodecNotSupported")))
        assertEquals("Transcode", plan.playMethod)
        assertTrue(plan.isHls)
        assertEquals("http://srv:8096/videos/i1/master.m3u8?MediaSourceId=ms1&TranscodeReasons=VideoCodecNotSupported&api_key=tok", plan.url)
    }

    @Test fun keepsServerTokenAndMarksRemuxAsDirectStream() {
        val plan = client.plan("i1", info(MediaSource("ms1", transcodingUrl = "/videos/i1/master.m3u8?ApiKey=abc")))
        assertEquals("DirectStream", plan.playMethod)
        assertFalse("api_key=tok" in plan.url)
    }

    @Test fun externalTextSubtitlesBecomeVttFiles() {
        val streams = listOf(
            MediaStream(2, type = "Subtitle", language = "eng", displayTitle = "English", isTextSubtitleStream = true, deliveryMethod = "External"),
            MediaStream(3, type = "Subtitle", language = "fre", isTextSubtitleStream = true, deliveryMethod = "Embed"),
            MediaStream(4, type = "Subtitle", isTextSubtitleStream = false, deliveryMethod = "External"),
        )
        val plan = client.plan("i1", info(MediaSource("ms1", supportsDirectPlay = true, mediaStreams = streams)))
        val sub = plan.subtitles.single()
        assertEquals("English", sub.label)
        assertEquals("http://srv:8096/Videos/i1/ms1/Subtitles/2/0/Stream.vtt?api_key=tok", sub.url)
    }

    @Test fun serverErrorAndMissingSourceThrow() {
        assertThrows(JellyfinException::class.java) { client.plan("i1", info(MediaSource("ms1"), error = "NoCompatibleStream")) }
        assertThrows(JellyfinException::class.java) { client.plan("i1", PlaybackInfoResponse()) }
        assertThrows(JellyfinException::class.java) { client.plan("i1", info(MediaSource("ms1", supportsDirectPlay = false))) }
    }
}

class DeviceProfileTest {
    @Test fun onlyAdvertisesCodecsTheDeviceHas() {
        val profile = DeviceProfile.build(Codecs(video = setOf("h264"), audio = setOf("aac", "mp3")))
        val direct = profile["DirectPlayProfiles"]!!.jsonArray[0].jsonObject
        assertEquals("h264", direct["VideoCodec"]!!.jsonPrimitive.content)
        assertEquals("aac,mp3", direct["AudioCodec"]!!.jsonPrimitive.content)
        val hls = profile["TranscodingProfiles"]!!.jsonArray[0].jsonObject
        assertEquals("h264", hls["VideoCodec"]!!.jsonPrimitive.content)
        assertEquals("hls", hls["Protocol"]!!.jsonPrimitive.content)
        // Regression: ExoPlayer can't parse Jellyfin's fMP4 HLS segments, so conversions must be MPEG-TS.
        assertEquals("ts", hls["Container"]!!.jsonPrimitive.content)
    }

    @Test fun addsHevcAndSurroundWhenSupported() {
        val profile = DeviceProfile.build(Codecs(video = setOf("h264", "hevc"), audio = setOf("aac", "eac3")))
        val hls = profile["TranscodingProfiles"]!!.jsonArray[0].jsonObject
        assertEquals("hevc,h264", hls["VideoCodec"]!!.jsonPrimitive.content)
        assertEquals("aac,eac3", hls["AudioCodec"]!!.jsonPrimitive.content)
        assertTrue(profile["CodecProfiles"]!!.jsonArray.none { it.jsonObject["Codec"]!!.jsonPrimitive.content == "hevc" })
    }

    @Test fun limitsHevcTo8BitWhenTheDecoderLacksMain10() {
        // Regression: a Galaxy A10 was sent 10-bit HEVC as-is and showed a black screen.
        val profile = DeviceProfile.build(Codecs(video = setOf("h264", "hevc"), audio = setOf("aac"), hevcMain10 = false))
        val hevc = profile["CodecProfiles"]!!.jsonArray.single { it.jsonObject["Codec"]!!.jsonPrimitive.content == "hevc" }.jsonObject
        val cond = hevc["Conditions"]!!.jsonArray.single().jsonObject
        assertEquals("VideoProfile", cond["Property"]!!.jsonPrimitive.content)
        assertEquals("main", cond["Value"]!!.jsonPrimitive.content)
    }
}

class ClientHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var client: JellyfinClient

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        client = JellyfinClient(server.url("/jf").toString().trimEnd('/'), "dev1", "Phone", token = "tok", userId = "u1")
    }

    @After fun tearDown() = server.shutdown()

    @Test fun authenticateSendsCredentialsAndClientHeader() = runTest {
        server.enqueue(MockResponse().setBody("""{"AccessToken":"newtok","User":{"Id":"u9","Name":"Ana","HasPassword":true}}"""))
        val result = client.copy(token = null).authenticate("Ana", "pw")
        assertEquals("newtok", result.accessToken)
        assertEquals("Ana", result.user.name)
        val request = server.takeRequest()
        assertEquals("/jf/Users/AuthenticateByName", request.path)
        assertEquals("""{"Username":"Ana","Pw":"pw"}""", request.body.readUtf8())
        val auth = request.getHeader("Authorization")!!
        assertTrue(auth.startsWith("MediaBrowser Client=\"Marquee Android\"") && "DeviceId=\"dev1\"" in auth && "Token" !in auth)
    }

    @Test fun clearResumeZeroesThePosition() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        client.clearResume("i1")
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/jf/UserItems/i1/UserData?userId=u1", request.path)
        assertEquals("""{"PlaybackPositionTicks":0}""", request.body.readUtf8())
        assertTrue("Token=\"tok\"" in request.getHeader("Authorization")!!)
    }

    @Test fun offlinePositionBecomesTheResumePoint() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        client.syncPosition("i1", 300.0, Item("i1", runTimeTicks = 6_000L * 10_000_000))
        val request = server.takeRequest()
        assertEquals("/jf/UserItems/i1/UserData?userId=u1", request.path)
        assertEquals("""{"PlaybackPositionTicks":3000000000}""", request.body.readUtf8())
    }

    @Test fun offlinePositionNearTheEndMarksWatched() = runTest {
        server.enqueue(MockResponse().setBody("{}"))
        server.enqueue(MockResponse().setBody("{}"))
        client.syncPosition("i1", 5_800.0, Item("i1", runTimeTicks = 6_000L * 10_000_000))
        val played = server.takeRequest()
        assertEquals("POST", played.method)
        assertTrue(played.path!!.startsWith("/jf/UserPlayedItems/i1"))
        assertEquals("""{"PlaybackPositionTicks":0}""", server.takeRequest().body.readUtf8())
    }

    @Test fun httpErrorsCarryTheStatus() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val e = runCatching { client.views() }.exceptionOrNull() as JellyfinException
        assertEquals(401, e.status)
    }

    @Test fun playableItemForSeriesIsNextUpEpisode() = runTest {
        server.enqueue(MockResponse().setBody("""{"Items":[{"Id":"ep5","Type":"Episode","SeriesId":"s1"}]}"""))
        val target = client.playableItem(Item("s1", type = "Series"))
        assertEquals("ep5", target.id)
        val path = server.takeRequest().path!!
        assertTrue(path.startsWith("/jf/Shows/NextUp?") && "seriesId=s1" in path && "limit=1" in path)
    }
}
