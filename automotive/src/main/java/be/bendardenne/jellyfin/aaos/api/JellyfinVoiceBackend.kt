package be.bendardenne.jellyfin.aaos.api

import androidx.media3.common.MediaItem
import be.bendardenne.jellyfin.aaos.LibraryMode
import be.bendardenne.jellyfin.aaos.LibraryTab
import be.bendardenne.jellyfin.aaos.voice.SpokenMode
import be.bendardenne.jellyfin.aaos.voice.VoiceCandidate
import be.bendardenne.jellyfin.aaos.voice.VoiceFocus
import be.bendardenne.jellyfin.aaos.voice.VoicePlan
import be.bendardenne.jellyfin.aaos.voice.VoiceRanker
import be.bendardenne.jellyfin.aaos.voice.VoiceSearchBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistApi
import org.jellyfin.sdk.api.client.extensions.get
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.serializer.toUUID
import java.time.LocalDateTime

/**
 * One per request: the Books libraries and their shows or books are fetched once.
 * [toItem] maps and caches tracks; [children] is the tree's getChildren; [perLibrary] runs a query
 * over the enabled Music libraries; [bookTabs] are the selected Books tabs.
 */
class JellyfinVoiceBackend(
    private val api: ApiClient,
    private val toItem: (BaseItemDto) -> MediaItem,
    private val children: suspend (String) -> List<MediaItem>,
    private val perLibrary: suspend (suspend (UUID?) -> List<BaseItemDto>) -> List<BaseItemDto>,
    private val bookTabs: () -> List<LibraryTab>,
) : VoiceSearchBackend {

    companion object {
        private const val SEARCH_LIMIT = 15
        private const val GENRE_SEARCH_LIMIT = 100
    }

    private val listsLock = Mutex()
    private var libraries: List<LibraryInfo>? = null
    private var bookRoots: List<VoiceCandidate>? = null

    override suspend fun search(term: String, kind: VoiceFocus): List<VoiceCandidate> =
        withContext(Dispatchers.IO) {
            when (kind) {
                VoiceFocus.PLAYLIST -> items(term, BaseItemKind.PLAYLIST)
                VoiceFocus.ARTIST -> artists(term)
                VoiceFocus.ALBUM -> items(term, BaseItemKind.MUSIC_ALBUM)
                VoiceFocus.TRACK -> items(term, BaseItemKind.AUDIO)
                VoiceFocus.GENRE -> genres(term)
                VoiceFocus.SPOKEN -> allBookRoots().filter { VoiceRanker.matchScore(term, it.name) > 0 }
                VoiceFocus.ANY, VoiceFocus.FAVOURITES, VoiceFocus.CONTINUE -> emptyList()
            }
        }

    private suspend fun allLibraries(): List<LibraryInfo> =
        listsLock.withLock { libraries ?: loadLibraries(api).also { libraries = it } }

    // The shows and books: the direct children of each Books library, as in the Books tabs.
    private suspend fun allBookRoots(): List<VoiceCandidate> {
        val books = allLibraries().filter { it.type == CollectionType.BOOKS }
        return listsLock.withLock {
            bookRoots ?: coroutineScope {
                books.map { lib ->
                    async {
                        api.libraryApi.getItems(
                            parentId = lib.id.toUUID(),
                            recursive = false,
                            includeItemTypes = listOf(BaseItemKind.FOLDER, BaseItemKind.AUDIO_BOOK),
                            enableImages = false,
                            enableUserData = false,
                        ).content.items.mapNotNull { dto ->
                            // The folder name as artist: "the martian by andy weir" finds "Andy Weir - The Martian".
                            dto.name?.let {
                                VoiceCandidate(dto.id.toString(), VoiceFocus.SPOKEN, it, listOf(it), libraryId = lib.id)
                            }
                        }
                    }
                }.awaitAll().flatten()
            }.also { bookRoots = it }
        }
    }

    override suspend fun spokenMode(libraryId: String, hint: LibraryMode?): LibraryMode =
        SpokenMode.resolve(tabModes(libraryId), hint, allLibraries().find { it.id == libraryId }?.name)

    private fun tabModes(libraryId: String) = bookTabs().filter { it.libraryId == libraryId }.map { it.mode }

    override suspend fun resumeTarget(hint: LibraryMode?): VoicePlan.Spoken? = withContext(Dispatchers.IO) {
        // A library without tabs plays as its name says.
        fun modes(lib: LibraryInfo) =
            tabModes(lib.id).ifEmpty { listOf(SpokenMode.resolve(emptyList(), null, lib.name)) }
        val libraries = allLibraries().filter { it.type == CollectionType.BOOKS && (hint == null || hint in modes(it)) }
        val (lib, item) = coroutineScope {
            libraries.map { lib ->
                async {
                    api.libraryApi.getResumeItems(
                        parentId = lib.id.toUUID(),
                        limit = 1,
                        mediaTypes = listOf(MediaType.AUDIO),
                        includeItemTypes = listOf(BaseItemKind.AUDIO_BOOK, BaseItemKind.AUDIO),
                        enableUserData = true,
                        fields = listOf(ItemFields.PARENT_ID),
                    ).content.items.firstOrNull()?.let { lib to it }
                }
            }.awaitAll()
        }.filterNotNull().maxByOrNull { it.second.userData?.lastPlayedDate ?: LocalDateTime.MIN }
            ?: return@withContext null

        val ancestors = api.libraryApi.getAncestors(item.id).content.map { it.id.toString() }
        val itemId = item.id.toString()
        // A single-file book at the top level is its own root.
        val root = pickBookRoot(ancestors, lib.id) ?: return@withContext VoicePlan.Spoken(lib.id, itemId, hint, false)
        VoicePlan.Spoken(lib.id, root, hint, false, startId = itemId, folderId = item.parentId?.toString() ?: root)
    }

    // Playlists are not in a Music library.
    private suspend fun items(term: String, kind: BaseItemKind): List<VoiceCandidate> {
        suspend fun query(parentId: UUID?) = api.libraryApi.getItems(
            parentId = parentId,
            recursive = true,
            searchTerm = term,
            includeItemTypes = listOf(kind),
            limit = if (kind == BaseItemKind.AUDIO) 2 * SEARCH_LIMIT else SEARCH_LIMIT,
            enableImages = false,
            enableUserData = false,
        ).content.items
        val items = if (kind == BaseItemKind.PLAYLIST) query(null) else perLibrary(::query)
        return items.mapNotNull { it.toCandidate() }
    }

    private suspend fun artists(term: String): List<VoiceCandidate> =
        perLibrary { parentId ->
            api.artistApi.getArtists(
                parentId = parentId,
                searchTerm = term, limit = SEARCH_LIMIT, enableImages = false, enableUserData = false,
            ).content.items
        }.distinctBy { it.id }.mapNotNull { it.toCandidate() }

    // Not in the SDK; /Genres misses music-only genres.
    private suspend fun genres(term: String): List<VoiceCandidate> =
        perLibrary { parentId ->
            api.get<BaseItemDtoQueryResult>(
                "/MusicGenres",
                queryParameters = mapOf(
                    "parentId" to parentId,
                    "searchTerm" to term,
                    "includeItemTypes" to listOf(BaseItemKind.AUDIO),
                    "limit" to GENRE_SEARCH_LIMIT,
                    "enableImages" to false,
                )
            ).content.items
        }.distinctBy { it.id }.mapNotNull { it.toCandidate() }

    private fun BaseItemDto.toCandidate(): VoiceCandidate? {
        val kind = when (type) {
            BaseItemKind.PLAYLIST -> VoiceFocus.PLAYLIST
            BaseItemKind.MUSIC_ARTIST -> VoiceFocus.ARTIST
            BaseItemKind.MUSIC_ALBUM -> VoiceFocus.ALBUM
            BaseItemKind.AUDIO -> VoiceFocus.TRACK
            BaseItemKind.MUSIC_GENRE -> VoiceFocus.GENRE
            else -> return null
        }
        val artistNames = (artists.orEmpty() + listOfNotNull(albumArtist)).distinct()
        return VoiceCandidate(
            id = id.toString(),
            kind = kind,
            name = name ?: return null,
            artists = if (kind == VoiceFocus.ARTIST) listOfNotNull(name) else artistNames,
            albumId = albumId?.toString(),
        )
    }

    override suspend fun albumTracks(albumId: String): List<MediaItem> = children(albumId)

    override suspend fun playlistTracks(playlistId: String): List<MediaItem> = children(playlistId)

    override suspend fun artistTracks(artistId: String, limit: Int): List<MediaItem> =
        queryTracks(limit, artistIds = listOf(artistId.toUUID()))

    override suspend fun genreTracks(genreId: String, limit: Int, decade: Int?): List<MediaItem> =
        queryTracks(limit, genreIds = listOf(genreId.toUUID()), years = decade?.let(::decadeYears))

    override suspend fun decadeTracks(decade: Int, limit: Int): List<MediaItem> =
        queryTracks(limit, years = decadeYears(decade))

    private fun decadeYears(decade: Int) = (decade..decade + 9).toList()

    override suspend fun randomTracks(limit: Int): List<MediaItem> = queryTracks(limit)

    private suspend fun queryTracks(
        limit: Int,
        artistIds: List<UUID>? = null,
        genreIds: List<UUID>? = null,
        years: List<Int>? = null,
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        perLibrary { parentId ->
            api.libraryApi.getItems(
                parentId = parentId,
                recursive = true,
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                artistIds = artistIds,
                genreIds = genreIds,
                years = years,
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = limit,
            ).content.items
        }.shuffled().take(limit).map(toItem)
    }
}
