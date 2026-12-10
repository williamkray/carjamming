package be.bendardenne.jellyfin.aaos.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceTest {

    @Test
    fun directPlaysSupportedContainerWithoutCap() {
        assertTrue(StreamChoice.directPlays("mp3", 192_000, null))
        assertTrue(StreamChoice.directPlays("flac", null, null))
    }

    @Test
    fun directPlaysMatchesAnyPartOfCommaSeparatedContainer() {
        assertTrue(StreamChoice.directPlays("mov,mp4,m4a,3gp,3g2,mj2", 64_000, null))
    }

    @Test
    fun doesNotDirectPlayUnsupportedOrMissingContainer() {
        assertFalse(StreamChoice.directPlays("asf", 128_000, null))
        assertFalse(StreamChoice.directPlays("mpegts", 128_000, null))
        assertFalse(StreamChoice.directPlays(null, 128_000, null))
        assertFalse(StreamChoice.directPlays("", 128_000, null))
    }

    @Test
    fun capIsInclusive() {
        assertTrue(StreamChoice.directPlays("mp3", 192_000, 192_000))
        assertFalse(StreamChoice.directPlays("mp3", 192_001, 192_000))
    }

    @Test
    fun unknownBitrateWithCapIsTranscoded() {
        assertFalse(StreamChoice.directPlays("mp3", null, 320_000))
        assertTrue(StreamChoice.directPlays("mp3", null, StreamChoice.UNKNOWN_BITRATE))
    }

    @Test
    fun fallbackBitrateIsAppCapUpToSourceBitrate() {
        assertEquals(64_000, StreamChoice.fallbackBitrate(128_000, 64_000))
        assertEquals(128_000, StreamChoice.fallbackBitrate(128_000, 900_000))
        assertEquals(96_000, StreamChoice.fallbackBitrate(96_000, null))
    }

    @Test
    fun fallbackBitrateWithoutCapFollowsSourceUpTo256k() {
        assertEquals(64_000, StreamChoice.fallbackBitrate(null, 64_000))
        assertEquals(256_000, StreamChoice.fallbackBitrate(null, 900_000))
        assertEquals(256_000, StreamChoice.fallbackBitrate(null, null))
    }
}
