package app.marquee.player.core

import kotlinx.serialization.Serializable

// Jellyfin JSON is PascalCase; JellyfinClient.json maps it onto these camelCase names.

@Serializable
data class PublicSystemInfo(val serverName: String? = null, val version: String? = null, val id: String? = null)

@Serializable
data class UserDto(
    val id: String,
    val name: String,
    val primaryImageTag: String? = null,
    val hasPassword: Boolean? = null,
    val hasConfiguredPassword: Boolean? = null,
) {
    val needsPassword: Boolean get() = (hasPassword ?: true) || (hasConfiguredPassword ?: false)
}

@Serializable
data class AuthResult(val accessToken: String, val user: UserDto)

@Serializable
data class UserData(
    val playbackPositionTicks: Long? = null,
    val playedPercentage: Double? = null,
    val played: Boolean? = null,
    val isFavorite: Boolean? = null,
)

@Serializable
data class Item(
    val id: String,
    val name: String? = null,
    val type: String? = null,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val parentIndexNumber: Int? = null,
    val indexNumber: Int? = null,
    val overview: String? = null,
    val productionYear: Int? = null,
    val officialRating: String? = null,
    val communityRating: Double? = null,
    val runTimeTicks: Long? = null,
    val imageTags: Map<String, String>? = null,
    val backdropImageTags: List<String>? = null,
    val parentBackdropItemId: String? = null,
    val parentBackdropImageTags: List<String>? = null,
    val parentThumbItemId: String? = null,
    val parentThumbImageTag: String? = null,
    val parentLogoItemId: String? = null,
    val parentLogoImageTag: String? = null,
    val seriesPrimaryImageTag: String? = null,
    val genres: List<String>? = null,
    val childCount: Int? = null,
    val collectionType: String? = null,
    val userData: UserData? = null,
) {
    val isEpisode: Boolean get() = type == "Episode"
    val isSeries: Boolean get() = type == "Series"
}

@Serializable
data class ItemsResult(val items: List<Item> = emptyList(), val totalRecordCount: Int? = null)

@Serializable
data class MediaStream(
    val index: Int,
    val type: String? = null,
    val codec: String? = null,
    val language: String? = null,
    val displayTitle: String? = null,
    val isExternal: Boolean? = null,
    val isTextSubtitleStream: Boolean? = null,
    val deliveryMethod: String? = null,
    val deliveryUrl: String? = null,
)

@Serializable
data class MediaSource(
    val id: String,
    val container: String? = null,
    val supportsDirectPlay: Boolean? = null,
    val supportsDirectStream: Boolean? = null,
    val transcodingUrl: String? = null,
    val eTag: String? = null,
    val mediaStreams: List<MediaStream>? = null,
)

@Serializable
data class PlaybackInfoResponse(
    val mediaSources: List<MediaSource>? = null,
    val playSessionId: String? = null,
    val errorCode: String? = null,
)

/** An external subtitle file the player adds next to the video. */
data class ExternalSubtitle(val url: String, val mimeType: String, val language: String?, val label: String)

/** What the player opens, and what to tell Jellyfin about it. */
data class PlaybackPlan(
    val url: String,
    val playMethod: String,
    val playSessionId: String?,
    val mediaSourceId: String,
    val isHls: Boolean,
    val subtitles: List<ExternalSubtitle>,
)

enum class PlaybackEvent(val path: String) {
    START("/Sessions/Playing"),
    PROGRESS("/Sessions/Playing/Progress"),
    STOPPED("/Sessions/Playing/Stopped"),
}

class JellyfinException(val status: Int?, message: String) : Exception(message) {
    companion object {
        fun http(code: Int) = JellyfinException(
            code,
            if (code == 401) "Wrong username or password, or your sign-in has expired." else "The server answered with error $code.",
        )
        val noPlayableSource = JellyfinException(null, "This title has no playable version.")
        fun server(code: String) = JellyfinException(null, "Jellyfin couldn't play this ($code).")
    }
}
