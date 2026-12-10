package be.bendardenne.jellyfin.aaos.voice

import be.bendardenne.jellyfin.aaos.LibraryMode.NEWEST
import be.bendardenne.jellyfin.aaos.LibraryMode.ORDERED
import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenModeTest {

    @Test
    fun singleTabWins() {
        assertEquals(ORDERED, SpokenMode.resolve(listOf(ORDERED), NEWEST, "Podcasts"))
    }

    @Test
    fun hintPicksAmongTabs() {
        assertEquals(NEWEST, SpokenMode.resolve(listOf(ORDERED, NEWEST), NEWEST, null))
    }

    @Test
    fun firstTabWithoutAMatchingHint() {
        assertEquals(ORDERED, SpokenMode.resolve(listOf(ORDERED, NEWEST), null, "Podcasts"))
    }

    @Test
    fun noTabs_hint() {
        assertEquals(NEWEST, SpokenMode.resolve(emptyList(), NEWEST, "Audiobooks"))
    }

    @Test
    fun noTabs_libraryName() {
        assertEquals(NEWEST, SpokenMode.resolve(emptyList(), null, "My Podcasts"))
        assertEquals(ORDERED, SpokenMode.resolve(emptyList(), null, "Audiobooks"))
        assertEquals(ORDERED, SpokenMode.resolve(emptyList(), null, null))
    }
}
