package com.tvlive.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackQualityTest {

    @Test
    fun missingOrUnknownProfileFallsBackToBalanced() {
        assertEquals(PlaybackProfile.BALANCED, PlaybackProfile.fromName(null))
        assertEquals(PlaybackProfile.BALANCED, PlaybackProfile.fromName("unknown"))
    }

    @Test
    fun dataSaverHasTheLowestBitrateAndBufferLimits() {
        val dataSaver = PlaybackProfile.DATA_SAVER
        val balanced = PlaybackProfile.BALANCED

        assertEquals(600_000, dataSaver.maxVideoBitrate)
        assertEquals(96_000, dataSaver.maxAudioBitrate)
        assertEquals(15_000, dataSaver.minBufferMs)
        assertEquals(30_000, dataSaver.maxBufferMs)
        assertTrue(dataSaver.maxVideoBitrate < balanced.maxVideoBitrate)
        assertTrue(dataSaver.maxAudioBitrate < balanced.maxAudioBitrate)
        assertTrue(dataSaver.maxBufferMs < balanced.maxBufferMs)
    }

    @Test
    fun highQualityRemovesBitrateCapsAndAllowsLargerBuffers() {
        val highQuality = PlaybackProfile.HIGH_QUALITY

        assertEquals(Int.MAX_VALUE, highQuality.maxVideoBitrate)
        assertEquals(Int.MAX_VALUE, highQuality.maxAudioBitrate)
        assertEquals(60_000, highQuality.minBufferMs)
        assertEquals(120_000, highQuality.maxBufferMs)
    }

    @Test
    fun everyProfileHasValidLoadControlDurations() {
        PlaybackProfile.entries.forEach { profile ->
            assertTrue(profile.minBufferMs <= profile.maxBufferMs)
            assertTrue(profile.bufferForPlaybackMs <= profile.minBufferMs)
            assertTrue(profile.bufferForRebufferMs <= profile.minBufferMs)
            assertTrue(profile.minBufferMs > 0)
            assertTrue(profile.maxBufferMs > 0)
        }
    }
}
