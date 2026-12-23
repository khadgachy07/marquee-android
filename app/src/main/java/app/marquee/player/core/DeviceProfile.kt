package app.marquee.player.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What ExoPlayer on this device can play, so Jellyfin sends files as-is when it can and otherwise
 * repackages or converts them into HLS. Codec names are Jellyfin's ("hevc", "eac3", ...).
 */
data class Codecs(val video: Set<String>, val audio: Set<String>, val hevcMain10: Boolean = true)

object DeviceProfile {
    /** ExoPlayer's own extractors handle these containers; the device's decoders decide the codecs. */
    private const val CONTAINERS = "mp4,m4v,mov,mkv,webm,ts,mpegts"

    fun build(codecs: Codecs, maxBitrate: Int = 120_000_000): JsonObject {
        val video = listOf("h264", "hevc", "vp9", "av1").filter { it in codecs.video }.joinToString(",")
        val audio = listOf("aac", "mp3", "opus", "vorbis", "flac", "ac3", "eac3", "dts", "truehd")
            .filter { it in codecs.audio }.joinToString(",")
        val hlsVideo = listOf("hevc", "h264").filter { it in codecs.video }.joinToString(",")
        val hlsAudio = listOf("aac", "ac3", "eac3", "mp3").filter { it in codecs.audio }.joinToString(",")
        return buildJsonObject {
            put("Name", "Marquee Android")
            put("MaxStreamingBitrate", maxBitrate)
            put("MaxStaticBitrate", maxBitrate)
            put("MusicStreamingTranscodingBitrate", 384_000)
            put("DirectPlayProfiles", buildJsonArray {
                add(obj("Container" to CONTAINERS, "Type" to "Video", "VideoCodec" to video, "AudioCodec" to audio))
                add(obj("Container" to "mp3,aac,m4a,flac,ogg", "Type" to "Audio"))
            })
            put("TranscodingProfiles", buildJsonArray {
                // MPEG-TS, not fMP4: ExoPlayer rejects Jellyfin's fMP4 segments ("Top bit not zero" in the trun box,
                // seen with copied HEVC), while TS carries HEVC and H.264 fine and still lets Jellyfin copy the video.
                add(obj("Container" to "ts", "Type" to "Video", "Protocol" to "hls", "Context" to "Streaming",
                    "VideoCodec" to hlsVideo, "AudioCodec" to hlsAudio, "MaxAudioChannels" to "6", "MinSegments" to 1,
                    "BreakOnNonKeyFrames" to true))
                add(obj("Container" to "mp3", "Type" to "Audio", "AudioCodec" to "mp3", "Context" to "Streaming",
                    "Protocol" to "http", "MaxAudioChannels" to "2"))
            })
            put("ContainerProfiles", JsonArray(emptyList()))
            put("CodecProfiles", buildJsonArray {
                add(buildJsonObject {
                    put("Type", "Video"); put("Codec", "h264")
                    put("Conditions", buildJsonArray {
                        add(condition("EqualsAny", "VideoProfile", "high|main|baseline|constrained baseline"))
                        add(condition("NotEquals", "IsInterlaced", "true"))
                    })
                })
                if ("hevc" in codecs.video && !codecs.hevcMain10) {
                    // Jellyfin then converts 10-bit HEVC instead of sending or copying it as-is.
                    add(buildJsonObject {
                        put("Type", "Video"); put("Codec", "hevc")
                        put("Conditions", buildJsonArray { add(condition("EqualsAny", "VideoProfile", "main")) })
                    })
                }
            })
            put("SubtitleProfiles", buildJsonArray {
                // Direct play: ExoPlayer reads subtitles inside the file itself (text and picture).
                for (f in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt", "mov_text", "pgssub", "dvdsub", "dvbsub")) {
                    add(obj("Format" to f, "Method" to "Embed"))
                }
                // Separate files, and text subtitles of a converted (HLS) stream: fetched as WebVTT by the app.
                for (f in listOf("srt", "subrip", "ass", "ssa", "vtt", "webvtt")) {
                    add(obj("Format" to f, "Method" to "External"))
                }
            })
            put("ResponseProfiles", buildJsonArray {
                add(obj("Type" to "Video", "Container" to "m4v", "MimeType" to "video/mp4"))
            })
        }
    }

    private fun condition(cond: String, property: String, value: String) =
        obj("Condition" to cond, "Property" to property, "Value" to value, "IsRequired" to false)

    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) {
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            else -> error("unsupported $v")
        }
    })
}
