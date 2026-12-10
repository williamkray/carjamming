package be.bendardenne.jellyfin.aaos.settings

import be.bendardenne.jellyfin.aaos.api.LibraryInfo
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Test

class TabEntriesTest {
    private val names = TabEntryNames("%s (newest first)", "%s (in order)", "%s (offline)", "%s (not found)")
    private val music = "11111111-2222-3333-4444-555555555555"
    private val books = "66666666-7777-8888-9999-000000000000"
    private val loaded = LibrariesState.Loaded(
        listOf(
            LibraryInfo(music, "Music", CollectionType.MUSIC),
            LibraryInfo(books, "Podcasts", CollectionType.BOOKS)
        )
    )

    private fun build(state: LibrariesState, saved: String? = null, label: String? = null) =
        TabEntries.build(listOf("Latest"), listOf("latest"), state, saved, label, names)

    @Test
    fun addsOneEntryPerMusicLibraryAndTwoPerBooksLibrary() {
        assertEquals(
            listOf("Latest", "Music", "Podcasts (newest first)", "Podcasts (in order)") to
                    listOf("latest", "library:$music:albums", "library:$books:newest", "library:$books:ordered"),
            build(loaded)
        )
    }

    @Test
    fun offersOnlyTheFixedTabsUntilLoaded() {
        assertEquals(listOf("Latest") to listOf("latest"), build(LibrariesState.Loading))
        assertEquals(listOf("Latest") to listOf("latest"), build(LibrariesState.Error))
    }

    @Test
    fun keepsASavedLibraryThatIsNotLoaded() {
        val saved = "library:$music:albums"
        assertEquals(
            listOf("Latest", "Music (offline)") to listOf("latest", saved),
            build(LibrariesState.Error, saved, "Music")
        )
        assertEquals(
            listOf("Latest", "Music (not found)") to listOf("latest", saved),
            build(LibrariesState.Loaded(emptyList()), saved, "Music")
        )
    }

    @Test
    fun doesNotDuplicateALoadedSavedLibrary() {
        assertEquals(4, build(loaded, "library:$music:albums", "Music").first.size)
    }
}
