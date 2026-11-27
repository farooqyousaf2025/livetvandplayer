package com.tvlive.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class M3U8ParserTest {
    @Test
    fun parsesCommasInsideAttributesAndTitle() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="news.one" group-title="News, Top" tvg-logo="https://example.com/logo,one.png",My, Channel
            https://example.com/live/one
        """.trimIndent()

        val channel = M3U8Parser.parse(playlist, "Test").single()

        assertEquals("My, Channel", channel.name)
        assertEquals("News, Top", channel.groupTitle)
        assertEquals("news.one", channel.tvgId)
        assertEquals("https://example.com/logo,one.png", channel.tvgLogo)
    }

    @Test
    fun parsesEscapedAttributeAndVlcOptions() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 tvg-id="one\"two" group-title="News",Channel
            #EXTVLCOPT:http-user-agent=TestAgent
            #EXTVLCOPT:http-referrer=https://example.com/
            https://example.com/live
        """.trimIndent()

        val channel = M3U8Parser.parse(playlist).single()

        assertEquals("one\"two", channel.tvgId)
        assertEquals("TestAgent", channel.userAgent)
        assertEquals("https://example.com/", channel.referrer)
    }

    @Test
    fun rejectsPlaylistsOverChannelLimit() {
        val playlist = buildString {
            append("#EXTM3U\n")
            repeat(50_001) { index ->
                append("#EXTINF:-1,Channel $index\n")
                append("https://example.com/$index\n")
            }
        }

        val error = runCatching { M3U8Parser.parse(playlist) }.exceptionOrNull()

        assertEquals("Playlist has too many channels", error?.message)
    }

    @Test
    fun ignoresNonStreamLinesWithoutLeakingPendingMetadata() {
        val playlist = """
            #EXTM3U
            #EXTINF:-1 group-title="News",First
            https://example.com/first
            #EXTINF:-1 group-title="Sports",No URL
            #EXTINF:-1,Second
            https://example.com/second
        """.trimIndent()

        val channels = M3U8Parser.parse(playlist)

        assertEquals(listOf("First", "Second"), channels.map { it.name })
        assertNull(channels[1].groupTitle)
    }
}
