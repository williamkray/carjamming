package be.bendardenne.jellyfin.aaos.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenPickTest {

    // Newest first.
    @Test
    fun show_newerInProgressEpisodeResumes() {
        assertEquals(1, SpokenPick.showStart(listOf(0, 600_000, 0), listOf(false, false, true)))
    }

    @Test
    fun show_inProgressOlderThanAPlayedOneIsIgnored() {
        assertEquals(0, SpokenPick.showStart(listOf(0, 0, 600_000), listOf(false, true, false)))
    }

    @Test
    fun show_newestUnplayed() {
        assertEquals(1, SpokenPick.showStart(listOf(0, 0, 0), listOf(true, false, false)))
    }

    @Test
    fun show_allPlayedIsTheNewest() {
        assertEquals(0, SpokenPick.showStart(listOf(0, 0), listOf(true, true)))
    }

    @Test
    fun show_nothingPlayed() {
        assertEquals(0, SpokenPick.showStart(listOf(0, 0), listOf(false, false)))
    }

    // Book order.
    @Test
    fun book_lastInProgressChapter() {
        assertEquals(3, SpokenPick.bookStart(listOf(0, 5_000, 0, 9_000, 0), listOf(true, false, true, false, false)))
    }

    @Test
    fun book_firstUnplayedAfterTheLastPlayed() {
        assertEquals(3, SpokenPick.bookStart(listOf(0, 0, 0, 0), listOf(true, false, true, false)))
    }

    @Test
    fun book_nothingPlayedIsChapterOne() {
        assertEquals(0, SpokenPick.bookStart(listOf(0, 0, 0), listOf(false, false, false)))
    }

    @Test
    fun book_allPlayedIsChapterOne() {
        assertEquals(0, SpokenPick.bookStart(listOf(0, 0), listOf(true, true)))
    }

    @Test
    fun emptyIsZero() {
        assertEquals(0, SpokenPick.showStart(emptyList(), emptyList()))
        assertEquals(0, SpokenPick.bookStart(emptyList(), emptyList()))
    }
}
