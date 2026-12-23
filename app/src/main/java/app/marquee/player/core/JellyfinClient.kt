package app.marquee.player.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Minimal Jellyfin API client (10.9+ routes). Immutable: use [copy] to set token/userId after sign-in. */
data class JellyfinClient(
    /** Base address, e.g. http://192.168.1.10:8096 or https://example.com/jellyfin (no trailing slash). */
    val server: String,
    val deviceId: String,
    val deviceName: String,
    val token: String? = null,
    val userId: String? = null,
) {
    companion object {
        const val CLIENT_NAME = "Marquee Android"
        const val VERSION = "1.0"
        private const val CARD_FIELDS = "Overview,Genres,OfficialRating,CommunityRating,ProductionYear,RunTimeTicks,ChildCount"
        private const val IMAGE_TYPES = "Primary,Backdrop,Thumb,Logo"

        val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            namingStrategy = object : JsonNamingStrategy {
                override fun serialNameForJson(descriptor: SerialDescriptor, elementIndex: Int, serialName: String) =
                    serialName.replaceFirstChar { it.uppercaseChar() }
            }
        }

        val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        /**
         * Turns what someone types into a server address: trims spaces, adds `http://` when no scheme is given,
         * drops trailing slashes. Null unless it's an http(s) URL with a host.
         */
        fun serverUrl(text: String): String? {
            var s = text.trim()
            if (s.isEmpty()) return null
            if (!s.contains("://")) s = "http://$s"
            s = s.trimEnd('/')
            val url = s.toHttpUrlOrNull() ?: return null
            if (url.host.isEmpty() || !s.lowercase().startsWith(url.scheme)) return null
            return s
        }
    }

    val authorizationHeader: String
        get() = buildString {
            append("MediaBrowser Client=\"$CLIENT_NAME\", Device=\"${deviceName.replace("\"", "")}\", ")
            append("DeviceId=\"$deviceId\", Version=\"$VERSION\"")
            token?.let { append(", Token=\"$it\"") }
        }

    /** Absolute URL for an API path; null query values are dropped. */
    fun url(path: String, query: Map<String, String?> = emptyMap()): String {
        val builder: HttpUrl.Builder = ("$server$path").toHttpUrlOrNull()?.newBuilder()
            ?: throw JellyfinException(null, "Invalid server address: $server")
        query.toSortedMap().forEach { (k, v) -> if (v != null) builder.addQueryParameter(k, v) }
        return builder.build().toString()
    }

    private suspend fun send(method: String, path: String, query: Map<String, String?> = emptyMap(), body: JsonObject? = null): String =
        withContext(Dispatchers.IO) {
            val requestBody = when {
                body != null -> body.toString().toRequestBody("application/json".toMediaType())
                method == "POST" -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val request = Request.Builder()
                .url(url(path, query))
                .header("Authorization", authorizationHeader)
                .method(method, requestBody)
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw JellyfinException.http(response.code)
                response.body?.string().orEmpty()
            }
        }

    private suspend inline fun <reified T> get(path: String, query: Map<String, String?> = emptyMap()): T =
        json.decodeFromString(send("GET", path, query))

    private val cardQuery: Map<String, String?>
        get() = mapOf("userId" to userId, "fields" to CARD_FIELDS, "enableImageTypes" to IMAGE_TYPES, "imageTypeLimit" to "1")

    // ---- Server and sign-in

    suspend fun publicInfo(): PublicSystemInfo = get("/System/Info/Public")
    suspend fun publicUsers(): List<UserDto> = get("/Users/Public")

    suspend fun authenticate(username: String, password: String): AuthResult {
        val body = buildJsonObject { put("Username", username); put("Pw", password) }
        return json.decodeFromString(send("POST", "/Users/AuthenticateByName", body = body))
    }

    suspend fun logout() {
        runCatching { send("POST", "/Sessions/Logout") }
    }

    // ---- Library

    suspend fun views(): List<Item> = get<ItemsResult>("/UserViews", mapOf("userId" to userId)).items

    suspend fun items(query: Map<String, String?>): List<Item> =
        get<ItemsResult>("/Items", cardQuery + ("recursive" to "true") + query).items

    suspend fun item(id: String): Item = get("/Items/$id", mapOf("userId" to userId, "fields" to "$CARD_FIELDS,Taglines,People"))

    suspend fun latest(parentId: String, limit: Int = 24): List<Item> =
        get("/Items/Latest", cardQuery + mapOf("parentId" to parentId, "limit" to "$limit", "groupItems" to "true"))

    suspend fun resume(limit: Int = 20): List<Item> =
        get<ItemsResult>("/UserItems/Resume", cardQuery + mapOf("limit" to "$limit", "mediaTypes" to "Video")).items

    suspend fun nextUp(seriesId: String? = null, limit: Int = 20): List<Item> =
        get<ItemsResult>("/Shows/NextUp", cardQuery + mapOf("limit" to "$limit", "seriesId" to seriesId, "enableResumable" to "false")).items

    suspend fun seasons(seriesId: String): List<Item> =
        get<ItemsResult>("/Shows/$seriesId/Seasons", mapOf("userId" to userId, "fields" to "ChildCount")).items

    suspend fun episodes(seriesId: String, seasonId: String?): List<Item> =
        get<ItemsResult>("/Shows/$seriesId/Episodes", mapOf(
            "userId" to userId, "seasonId" to seasonId, "fields" to "Overview,RunTimeTicks",
            "enableImageTypes" to "Primary,Backdrop,Thumb", "imageTypeLimit" to "1",
        )).items

    suspend fun nextEpisode(after: Item): Item? {
        val seriesId = after.seriesId ?: return null
        return get<ItemsResult>("/Shows/$seriesId/Episodes", mapOf(
            "userId" to userId, "startItemId" to after.id, "limit" to "2", "fields" to "Overview,RunTimeTicks",
        )).items.firstOrNull { it.id != after.id }
    }

    suspend fun similar(id: String, limit: Int = 12): List<Item> =
        get<ItemsResult>("/Items/$id/Similar", cardQuery + ("limit" to "$limit")).items

    suspend fun search(term: String): List<Item> =
        items(mapOf("searchTerm" to term, "includeItemTypes" to "Movie,Series,BoxSet", "limit" to "50", "sortBy" to "SortName"))

    suspend fun favorites(): List<Item> = items(mapOf(
        "isFavorite" to "true", "includeItemTypes" to "Movie,Series,BoxSet",
        "sortBy" to "DateCreated", "sortOrder" to "Descending", "limit" to "100",
    ))

    suspend fun setFavorite(id: String, favorite: Boolean) {
        send(if (favorite) "POST" else "DELETE", "/UserFavoriteItems/$id", mapOf("userId" to userId))
    }

    /** Marks a movie, episode, season or whole show as watched (or not). Unwatching also clears the resume point. */
    suspend fun setPlayed(id: String, played: Boolean) {
        send(if (played) "POST" else "DELETE", "/UserPlayedItems/$id", mapOf("userId" to userId))
    }

    /** Drops the resume point, which takes the title off "Continue Watching" without marking it watched. */
    suspend fun clearResume(id: String) = setPosition(id, 0)

    private suspend fun setPosition(id: String, ticks: Long) {
        send("POST", "/UserItems/$id/UserData", mapOf("userId" to userId), buildJsonObject { put("PlaybackPositionTicks", ticks) })
    }

    /** Where someone stopped watching offline: the resume point, or watched once they reached the end. */
    suspend fun syncPosition(id: String, seconds: Double, item: Item?) {
        val runtime = item?.runTimeTicks ?: 0
        val ticks = (seconds * Format.TICKS_PER_SECOND).toLong()
        if (runtime > 0 && ticks >= runtime * 95 / 100) {
            setPlayed(id, true)
            setPosition(id, 0)
        } else {
            setPosition(id, ticks)
        }
    }

    /** The episode (or first collection title) to start when someone presses Play on a show or collection. */
    suspend fun playableItem(item: Item): Item = when (item.type) {
        "Series" -> nextUp(item.id, 1).firstOrNull()
            ?: items(mapOf("parentId" to item.id, "includeItemTypes" to "Episode", "sortBy" to "ParentIndexNumber,IndexNumber", "limit" to "1")).firstOrNull()
            ?: throw JellyfinException.noPlayableSource
        "Season" -> items(mapOf("parentId" to item.id, "includeItemTypes" to "Episode", "sortBy" to "IndexNumber", "limit" to "1")).firstOrNull()
            ?: throw JellyfinException.noPlayableSource
        "BoxSet" -> items(mapOf("parentId" to item.id, "recursive" to "false", "sortBy" to "ProductionYear,SortName", "limit" to "1"))
            .firstOrNull()?.let { item(it.id) } ?: throw JellyfinException.noPlayableSource
        else -> item
    }

    // ---- Images (Jellyfin serves these without a sign-in)

    fun imageUrl(itemId: String, type: String, tag: String?, maxWidth: Int, index: Int? = null): String {
        val path = if (index != null) "/Items/$itemId/Images/$type/$index" else "/Items/$itemId/Images/$type"
        return url(path, mapOf("maxWidth" to "$maxWidth", "quality" to "90", "tag" to tag))
    }

    fun userImageUrl(user: UserDto, size: Int = 240): String? = user.primaryImageTag?.let {
        url("/Users/${user.id}/Images/Primary", mapOf("fillWidth" to "$size", "fillHeight" to "$size", "tag" to it))
    }

    /** Best 16:9 artwork for a card. */
    fun landscapeUrl(item: Item, width: Int = 560): String? {
        if (item.isEpisode) {
            item.imageTags?.get("Primary")?.let { return imageUrl(item.id, "Primary", it, width) }
            item.parentThumbItemId?.let { return imageUrl(it, "Thumb", item.parentThumbImageTag, width) }
        }
        item.imageTags?.get("Thumb")?.let { return imageUrl(item.id, "Thumb", it, width) }
        item.backdropImageTags?.firstOrNull()?.let { return imageUrl(item.id, "Backdrop", it, width, 0) }
        item.parentBackdropItemId?.let { return imageUrl(it, "Backdrop", item.parentBackdropImageTags?.firstOrNull(), width, 0) }
        item.imageTags?.get("Primary")?.let { return imageUrl(item.id, "Primary", it, width) }
        return null
    }

    /** Portrait art. An episode's own image is a wide still, so episodes use their show's poster. */
    fun posterUrl(item: Item, width: Int = 360): String? {
        if (item.isEpisode && item.seriesId != null && item.seriesPrimaryImageTag != null) {
            return imageUrl(item.seriesId, "Primary", item.seriesPrimaryImageTag, width)
        }
        item.imageTags?.get("Primary")?.let { return imageUrl(item.id, "Primary", it, width) }
        return null
    }

    fun backdropUrl(item: Item, width: Int = 1280): String? {
        item.backdropImageTags?.firstOrNull()?.let { return imageUrl(item.id, "Backdrop", it, width, 0) }
        item.parentBackdropItemId?.let { return imageUrl(it, "Backdrop", item.parentBackdropImageTags?.firstOrNull(), width, 0) }
        return landscapeUrl(item, width)
    }

    fun logoUrl(item: Item, width: Int = 600): String? {
        item.imageTags?.get("Logo")?.let { return imageUrl(item.id, "Logo", it, width) }
        item.parentLogoItemId?.let { return imageUrl(it, "Logo", item.parentLogoImageTag, width) }
        return null
    }

    // ---- Playback

    /**
     * Asks Jellyfin how to stream. The stream always starts at 0 (the player seeks itself), and no subtitle is
     * burned in (-1): ExoPlayer shows subtitles inside the file and the text ones Jellyfin hands over as files.
     * `allowDirectPlay = false` makes Jellyfin answer with HLS (copying the video/audio when the device can play them).
     */
    suspend fun playbackInfo(
        itemId: String, profile: JsonObject, maxBitrate: Int = 120_000_000, allowDirectPlay: Boolean = true,
    ): PlaybackInfoResponse {
        val body = buildJsonObject {
            put("UserId", userId.orEmpty())
            put("DeviceProfile", profile)
            put("MaxStreamingBitrate", maxBitrate)
            put("StartTimeTicks", 0)
            put("SubtitleStreamIndex", -1)
            put("EnableDirectPlay", allowDirectPlay); put("EnableDirectStream", allowDirectPlay); put("EnableTranscoding", true)
            put("AllowVideoStreamCopy", true); put("AllowAudioStreamCopy", true); put("AutoOpenLiveStream", true)
        }
        return json.decodeFromString(send("POST", "/Items/$itemId/PlaybackInfo", mapOf("userId" to userId), body))
    }

    /** Turns Jellyfin's PlaybackInfo answer into what the player opens. */
    fun plan(itemId: String, info: PlaybackInfoResponse): PlaybackPlan {
        info.errorCode?.let { throw JellyfinException.server(it) }
        val source = info.mediaSources?.firstOrNull() ?: throw JellyfinException.noPlayableSource
        val subtitles = source.mediaStreams.orEmpty()
            .filter { it.type == "Subtitle" && it.deliveryMethod == "External" && it.isTextSubtitleStream == true }
            .map {
                ExternalSubtitle(
                    url = url("/Videos/$itemId/${source.id}/Subtitles/${it.index}/0/Stream.vtt", mapOf("api_key" to token)),
                    mimeType = "text/vtt",
                    language = it.language,
                    label = it.displayTitle ?: it.language ?: "Subtitles",
                )
            }
        if (source.supportsDirectPlay == true) {
            val ext = source.container?.split(",")?.firstOrNull() ?: "mp4"
            val streamUrl = url("/Videos/$itemId/stream.$ext", mapOf(
                "static" to "true", "mediaSourceId" to source.id, "deviceId" to deviceId,
                "api_key" to token, "Tag" to source.eTag, "PlaySessionId" to info.playSessionId,
            ))
            return PlaybackPlan(streamUrl, "DirectPlay", info.playSessionId, source.id, isHls = false, subtitles)
        }
        val path = source.transcodingUrl ?: throw JellyfinException.noPlayableSource
        var full = if (path.startsWith("http")) path else server + path
        val lower = full.lowercase()
        if (!lower.contains("api_key=") && !lower.contains("apikey=") && token != null) {
            full += (if ("?" in full) "&" else "?") + "api_key=" + token
        }
        val method = if ("TranscodeReasons=" in path) "Transcode" else "DirectStream"
        return PlaybackPlan(full, method, info.playSessionId, source.id, isHls = true, subtitles)
    }

    /** Start / progress / stop reports, so Jellyfin keeps resume points and "Continue Watching" up to date. */
    suspend fun report(event: PlaybackEvent, itemId: String, plan: PlaybackPlan, positionSeconds: Double, isPaused: Boolean) {
        val body = buildJsonObject {
            put("ItemId", itemId)
            put("MediaSourceId", plan.mediaSourceId)
            put("PositionTicks", (maxOf(0.0, positionSeconds) * Format.TICKS_PER_SECOND).toLong())
            put("IsPaused", isPaused)
            put("PlayMethod", plan.playMethod)
            put("CanSeek", true)
            plan.playSessionId?.let { put("PlaySessionId", it) }
        }
        runCatching { send("POST", event.path, body = body) }
    }

    suspend fun stopEncoding(playSessionId: String) {
        runCatching { send("DELETE", "/Videos/ActiveEncodings", mapOf("deviceId" to deviceId, "playSessionId" to playSessionId)) }
    }
}
