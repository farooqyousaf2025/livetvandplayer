package com.tvlive.tv

/**
 * Maps a channel's M3U8 group-title (and playlist source) to a small, stable set of
 * display categories. Used by the dashboard rows and the Categories screen.
 */
object ChannelCategories {

    /** Display order of the category rows. */
    val ORDER = listOf(
        "News",
        "Sports",
        "Kids & Animation",
        "Movies",
        "Documentary",
        "Education",
        "Entertainment",
        "Music",
        "Religious",
        "Lifestyle",
        "Business",
        "General",
        "Other"
    )

    /**
     * Returns the category for [channel]. Group titles may contain several values
     * separated by ';' (e.g. "Animation;Kids"), so keyword matching is used.
     */
    fun of(channel: Channel): String {
        val group = (channel.groupTitle ?: "").lowercase()
        if (group.isNotBlank()) {
            when {
                group.contains("news") -> return "News"
                group.contains("sport") -> return "Sports"
                group.contains("animation") || group.contains("kids") ||
                    group.contains("cartoon") -> return "Kids & Animation"
                group.contains("movie") || group.contains("film") -> return "Movies"
                group.contains("document") -> return "Documentary"
                group.contains("educat") || group.contains("culture") -> return "Education"
                group.contains("music") -> return "Music"
                group.contains("religio") || group.contains("islam") ||
                    group.contains("devotion") || group.contains("spiritual") -> return "Religious"
                group.contains("entertain") || group.contains("comedy") ||
                    group.contains("series") -> return "Entertainment"
                group.contains("lifestyle") || group.contains("outdoor") ||
                    group.contains("travel") || group.contains("food") -> return "Lifestyle"
                group.contains("business") || group.contains("finance") -> return "Business"
                group.contains("general") -> return "General"
                group.contains("undefined") -> "General"
                else -> "Other"
            }
        }
        // Fall back to the playlist source for channels without a group title.
        val source = channel.source.lowercase()
        return when {
            source.contains("animation") -> "Kids & Animation"
            source.contains("documentary") -> "Documentary"
            source.contains("education") -> "Education"
            source.contains("indian") || source.contains("pakistani") -> "General"
            else -> "Other"
        }
    }

    /** Groups [channels] by category, deduplicating by URL, preserving ORDER. */
    fun group(channels: List<Channel>): LinkedHashMap<String, List<Channel>> {
        val seen = HashSet<String>()
        val buckets = LinkedHashMap<String, MutableList<Channel>>()
        for (ch in channels) {
            if (!seen.add(Channel.normalizeUrl(ch.url))) continue
            buckets.getOrPut(of(ch)) { mutableListOf() }.add(ch)
        }
        val result = LinkedHashMap<String, List<Channel>>()
        for (category in ORDER) {
            val list = buckets[category] ?: continue
            if (list.isNotEmpty()) result[category] = list
        }
        // Any unexpected bucket (future group names) is appended at the end.
        for ((category, list) in buckets) {
            if (category !in result && list.isNotEmpty()) result[category] = list
        }
        return result
    }
}
