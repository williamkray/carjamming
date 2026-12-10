package be.bendardenne.jellyfin.aaos

import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BrowseTabsTest {
    private val defaults = listOf(LATEST_ALBUMS, RANDOM_ALBUMS, FAVOURITES, PLAYLISTS)

    private val music = "11111111-2222-3333-4444-555555555555"

    @Test
    fun keepsTheChosenOrder() {
        assertEquals(
            listOf(PLAYLISTS, LATEST_ALBUMS, FAVOURITES, RANDOM_ALBUMS),
            BrowseTabs.resolve(listOf("playlists", "latest", "favourites", "random"), false)
        )
    }

    @Test
    fun skipsNoneAndUnknownValues() {
        assertEquals(
            listOf(FAVOURITES, PLAYLISTS),
            BrowseTabs.resolve(listOf("none", "favourites", "no_such_tab", "playlists"), false)
        )
    }

    @Test
    fun showsATabChosenTwiceOnce() {
        assertEquals(
            listOf(RANDOM_ALBUMS, LATEST_ALBUMS),
            BrowseTabs.resolve(listOf("random", "latest", "random", null), false)
        )
    }

    @Test
    fun fallsBackToTheDefaultsWhenNothingIsChosen() {
        assertEquals(defaults, BrowseTabs.resolve(listOf("none", "none", "none", "none"), false))
        assertEquals(defaults, BrowseTabs.resolve(listOf(null, null, null, null), false))
    }

    @Test
    fun resolvesLibraryTabsToMediaIds() {
        assertEquals(
            listOf("LIBRARY_TAB:$music:albums", FAVOURITES),
            BrowseTabs.resolve(listOf("library:$music:albums", "favourites", "none", "none"), true)
        )
    }

    @Test
    fun skipsLibraryTabsWhenNotAllowed() {
        assertEquals(
            listOf(FAVOURITES),
            BrowseTabs.resolve(listOf("library:$music:albums", "favourites", "none", "none"), false)
        )
        assertEquals(defaults, BrowseTabs.resolve(listOf("library:$music:albums", null, null, null), false))
    }

    @Test
    fun parsesPrefValuesAndMediaIds() {
        val tab = LibraryTab(music, LibraryMode.NEWEST)
        assertEquals(tab, parseLibraryTab("library:$music:newest"))
        assertEquals(tab, parseLibraryTab("LIBRARY_TAB:$music:newest"))
        assertEquals("library:$music:newest", tab.prefValue)
        assertEquals("LIBRARY_TAB:$music:newest", tab.mediaId)
    }

    @Test
    fun rejectsMalformedLibraryTabs() {
        assertNull(parseLibraryTab("latest"))
        assertNull(parseLibraryTab("library:$music"))
        assertNull(parseLibraryTab("library:$music:shuffled"))
        assertNull(parseLibraryTab("library:not-a-uuid:albums"))
        assertNull(parseLibraryTab("library:$music:albums:extra"))
        assertNull(parseLibraryTab("other:$music:albums"))
    }
}
