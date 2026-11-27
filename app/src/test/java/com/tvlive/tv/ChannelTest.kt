package com.tvlive.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ChannelTest {
    @Test
    fun urlNormalizationPreservesPathAndQueryCase() {
        val normalized = Channel.normalizeUrl("https://Example.COM/Path/Case?Token=AbC")

        assertEquals("https://example.com/Path/Case?Token=AbC", normalized)
    }

    @Test
    fun dedupeDoesNotMergeCaseSensitivePaths() {
        val upper = channel("https://example.com/Movie")
        val lower = channel("https://example.com/movie")

        val deduped = ChannelValidator.dedupe(listOf(upper, lower, upper))

        assertEquals(2, deduped.size)
        assertEquals(listOf(upper, lower), deduped)
    }

    @Test
    fun tvgIdentityIsCaseInsensitiveButUrlIdentityIsNot() {
        val first = channel("https://example.com/One", tvgId = "News.UK")
        val second = channel("https://example.com/Two", tvgId = "news.uk")

        assertEquals(Channel.identityKey(first), Channel.identityKey(second))
        assertNotEquals(
            Channel.identityKey(channel("https://example.com/One")),
            Channel.identityKey(channel("https://example.com/one"))
        )
    }

    @Test
    fun invalidUrlFailsValidationWithoutThrowing() {
        assertEquals(ValidationStatus.DEAD, ChannelValidator.validate(channel("not a url")))
    }

    private fun channel(url: String, tvgId: String? = null) = Channel(
        id = "1",
        name = "Channel",
        url = url,
        tvgId = tvgId
    )
}
