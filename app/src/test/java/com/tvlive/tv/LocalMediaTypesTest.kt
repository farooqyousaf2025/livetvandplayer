package com.tvlive.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMediaTypesTest {
    @Test
    fun detectsMediaByExtensionCaseInsensitively() {
        assertTrue(LocalMediaTypes.isVideo("Movie.MKV", null))
        assertTrue(LocalMediaTypes.isAudio("Song.FLAC", null))
        assertFalse(LocalMediaTypes.isMedia("notes.txt", null))
    }

    @Test
    fun detectsMediaByMimeType() {
        assertTrue(LocalMediaTypes.isVideo("recording", "video/mp4"))
        assertTrue(LocalMediaTypes.isAudio("recording", "audio/mpeg"))
    }
}
