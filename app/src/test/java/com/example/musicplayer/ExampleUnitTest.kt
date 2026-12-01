package com.example.musicplayer

import org.junit.Test

import org.junit.Assert.assertEquals

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
    @Test
    fun trackMetadataIsStoredWithoutPlaceholderArtwork() {
        val track = Track("First", "Artist", 120, null, null)

        assertEquals("First", track.title)
        assertEquals("Artist", track.artist)
        assertEquals(120, track.durationSeconds)
        assertEquals(null, track.artwork)
    }
}
