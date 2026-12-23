package app.marquee.player.core

import kotlin.math.roundToInt

object Format {
    const val TICKS_PER_SECOND = 10_000_000.0

    /** "52m" or "1h 52m". */
    fun runtime(ticks: Long?): String? {
        if (ticks == null || ticks <= 0) return null
        val minutes = (ticks / TICKS_PER_SECOND / 60).roundToInt()
        return if (minutes < 60) "${minutes}m" else "${minutes / 60}h ${minutes % 60}m"
    }

    /** "S1:E3". */
    fun episodeLabel(item: Item): String? {
        val season = item.parentIndexNumber ?: return null
        val episode = item.indexNumber ?: return null
        return "S$season:E$episode"
    }

    /** Watched fraction, 0..1. */
    fun progress(item: Item): Double {
        item.userData?.playedPercentage?.let { if (it > 0) return minOf(it / 100, 1.0) }
        val pos = item.userData?.playbackPositionTicks ?: return 0.0
        val total = item.runTimeTicks ?: return 0.0
        if (total <= 0) return 0.0
        return minOf(pos.toDouble() / total, 1.0)
    }

    /** Where to resume, in seconds: 0 when nothing was watched or it's past 95%. */
    fun resumeSeconds(item: Item): Double {
        val ticks = item.userData?.playbackPositionTicks ?: 0
        if (ticks <= 0) return 0.0
        val total = item.runTimeTicks
        if (total != null && total > 0 && ticks.toDouble() / total > 0.95) return 0.0
        return ticks / TICKS_PER_SECOND
    }

    /** "2024 · 16+ · 1h 52m" / "2019 · 3 Seasons". */
    fun meta(item: Item): String {
        val parts = mutableListOf<String>()
        item.productionYear?.let { parts += it.toString() }
        item.officialRating?.let { parts += it }
        val seasons = item.childCount
        if (item.isSeries && seasons != null && seasons > 0) {
            parts += if (seasons == 1) "1 Season" else "$seasons Seasons"
        } else {
            runtime(item.runTimeTicks)?.let { parts += it }
        }
        return parts.joinToString(" · ")
    }

    /** "Show: S1:E3 “Name”" for episodes, else the title. */
    fun title(item: Item): String {
        if (!item.isEpisode) return item.name.orEmpty()
        val episode = listOfNotNull(episodeLabel(item), item.name?.let { "“$it”" }).joinToString(" ")
        return listOfNotNull(item.seriesName, episode.ifEmpty { null }).joinToString(": ")
    }
}
