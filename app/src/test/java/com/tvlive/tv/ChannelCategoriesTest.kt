package com.tvlive.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelCategoriesTest {
    @Test
    fun classifiesGroupTitlesAndPreservesStableOrder() {
        val channels = listOf(
            channel("Sports", "https://example.com/sport"),
            channel("News", "https://example.com/news"),
            channel("Movie", "https://example.com/movie"),
            channel("Animation;Kids", "https://example.com/kids")
        )

        val grouped = ChannelCategories.group(channels)

        assertEquals(listOf("News", "Sports", "Kids & Animation", "Movies"), grouped.keys.toList())
        assertEquals(channels[0], grouped.getValue("Sports").single())
    }

    @Test
    fun selectedCategoryContainsOnlyItsOwnChannels() {
        val channels = listOf(
            channel("Music", "https://example.com/music-one"),
            channel("News", "https://example.com/news"),
            channel("Music;Entertainment", "https://example.com/music-two"),
            channel("Sports", "https://example.com/sports")
        )

        val grouped = ChannelCategories.group(channels)

        assertEquals(
            listOf("https://example.com/music-one", "https://example.com/music-two"),
            grouped.getValue("Music").map { it.url }
        )
        grouped.forEach { (category, categoryChannels) ->
            assertTrue(categoryChannels.all { ChannelCategories.of(it) == category })
        }
    }

    @Test
    fun fallsBackToSourceAndOtherCategory() {
        val channels = listOf(
            channel(null, "https://example.com/one", source = "Indian Working"),
            channel("Unknown Group", "https://example.com/two")
        )

        val grouped = ChannelCategories.group(channels)

        assertEquals(listOf("General", "Other"), grouped.keys.toList())
        assertTrue(grouped.getValue("General").single().source.contains("Indian"))
    }

    private fun channel(group: String?, url: String, source: String = "") = Channel(
        id = url,
        name = url,
        url = url,
        groupTitle = group,
        source = source
    )
}
