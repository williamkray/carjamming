package be.bendardenne.jellyfin.aaos.api

import android.content.Context
import android.util.Log
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_ARTIST
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_GENRE
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_PLAYLIST
import androidx.media3.common.MimeTypes
import androidx.media3.common.Rating
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.BookOrder
import be.bendardenne.jellyfin.aaos.BrowseTabs
import be.bendardenne.jellyfin.aaos.JellyfinAccountManager
import be.bendardenne.jellyfin.aaos.MediaItemFactory
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ALBUMS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ALBUMS_AZ_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ARTISTS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ARTISTS_AZ_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRE_DECADE_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRE_DECADE_SHUFFLE_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRE_SHUFFLE_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RECENTLY_PLAYED
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.LibraryMode
import be.bendardenne.jellyfin.aaos.LibraryTab
import be.bendardenne.jellyfin.aaos.R
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LIBRARY_TAB_PREFIX
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.auth
import be.bendardenne.jellyfin.aaos.disabledLibraryIds
import be.bendardenne.jellyfin.aaos.parseLibraryTab
import be.bendardenne.jellyfin.aaos.voice.VoiceSearchBackend
import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistApi
import org.jellyfin.sdk.api.client.extensions.get
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.MediaType
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.RepeatMode
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.serializer.toUUID
import java.util.UUID

class JellyfinTree(
    private val context: Context,
    private val accountManager: JellyfinAccountManager,
    jellyfin: Jellyfin,
    artSize: Int = 512,
    private val maxItemsPerPage: Int = 120
) : MediaTree {

    val jellyfinApi: ApiClient = jellyfin.createApi()
    private val itemFactory = MediaItemFactory(context)
    private val mapper = JellyfinItemMapper(itemFactory, jellyfinApi, artSize)

    private companion object {
        const val SHUFFLE_TRACKS = 200
        const val RECENT_TRACKS_SCANNED = 200
        val BY_NAME: Comparator<BaseItemDto> =
            compareBy(String.CASE_INSENSITIVE_ORDER) { it.sortName ?: it.name.orEmpty() }
    }

    private val mediaItems: Cache<String, MediaItem> = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .build()

    // The user's remote bitrate limit, 0 for none. Null until fetched.
    private var serverBitrateLimit: Int? = null

    override fun onLogin() {
        jellyfinApi.auth(accountManager)
        serverBitrateLimit = null
    }

    override suspend fun getItem(id: String): MediaItem = withContext(Dispatchers.IO) {
        if (mediaItems.getIfPresent(id) == null) {
            // Cache miss
            val newItem = when (id) {
                ROOT_ID -> itemFactory.rootNode()
                LATEST_ALBUMS -> itemFactory.latestAlbums()
                RANDOM_ALBUMS -> itemFactory.randomAlbums()
                FAVOURITES -> itemFactory.favourites()
                PLAYLISTS -> itemFactory.playlists()
                GENRES -> itemFactory.genres()
                ARTISTS_AZ -> itemFactory.artistsAz()
                ALBUMS_AZ -> itemFactory.albumsAz()
                RECENTLY_PLAYED -> itemFactory.recentlyPlayed()
                else -> {
                    if (id.startsWith(LIBRARY_TAB_PREFIX)) {
                        itemFactory.libraryTab(id, BrowseTabs.libraryLabel(context, id) ?: context.getString(R.string.library))
                    } else if (id.startsWith(ARTISTS_AZ_PREFIX) || id.startsWith(ALBUMS_AZ_PREFIX)) {
                        itemFactory.letterFolder(id)
                    } else if (id.startsWith(GENRE_SHUFFLE_PREFIX) ||
                        id.startsWith(GENRE_DECADE_SHUFFLE_PREFIX)
                    ) {
                        itemFactory.shuffle(id)
                    } else if (id.startsWith(GENRE_DECADE_PREFIX)) {
                        val (_, decade) = parseGenreDecadeId(GENRE_DECADE_PREFIX, id)
                        itemFactory.genreDecade(id, decade)
                    } else {
                        val folder = parseBookFolder(id)
                        val response = jellyfinApi.libraryApi.getItem((folder?.folderId ?: id).toUUID())
                        mapper.create(
                            response.content,
                            book = folder?.let { BookContext(it.mode, it.rootId, null) }
                        )
                    }
                }
            }

            mediaItems.put(id, newItem)
        }

        mediaItems.getIfPresent(id)!!
    }

    override suspend fun getChildren(id: String): List<MediaItem> = withContext(Dispatchers.IO) {
        when (id) {
            ROOT_ID -> existingTabs(BrowseTabs.selected(context, true))
                .ifEmpty { BrowseTabs.resolve(emptyList(), false) }
                .map { getItem(it) }

            LATEST_ALBUMS -> getLatestAlbums()
            RANDOM_ALBUMS -> getRandomAlbums()
            FAVOURITES -> getFavourite()
            PLAYLISTS -> getPlaylists()
            GENRES -> getGenres()
            ARTISTS_AZ -> getLetters(ARTISTS_AZ_PREFIX)
            ALBUMS_AZ -> getLetters(ALBUMS_AZ_PREFIX)
            RECENTLY_PLAYED -> getRecentlyPlayedAlbums()
            else -> when {
                id.startsWith(LIBRARY_TAB_PREFIX) -> parseLibraryTab(id)?.let { getLibraryTab(it) } ?: emptyList()
                id.startsWith(BOOK_FOLDER_PREFIX) -> parseBookFolder(id)?.let { getBookFolder(it) } ?: emptyList()
                id.startsWith(BOOK_QUEUE_PREFIX) -> getBookQueue(id.removePrefix(BOOK_QUEUE_PREFIX))
                id.startsWith(ARTISTS_AZ_PREFIX) ->
                    getArtistsByLetter(id.removePrefix(ARTISTS_AZ_PREFIX))

                id.startsWith(ALBUMS_AZ_PREFIX) ->
                    getAlbumsByLetter(id.removePrefix(ALBUMS_AZ_PREFIX))

                id.startsWith(GENRE_SHUFFLE_PREFIX) ->
                    getGenreShuffleTracks(id.removePrefix(GENRE_SHUFFLE_PREFIX))

                id.startsWith(GENRE_DECADE_PREFIX) -> getGenreDecadeChildren(id)
                id.startsWith(GENRE_DECADE_SHUFFLE_PREFIX) -> getGenreDecadeShuffleTracks(id)

                else -> getItemChildren(id)
            }
        }
    }

    // Tabs of deleted libraries are dropped; if the libraries can't be loaded, all tabs are kept.
    private suspend fun existingTabs(tabs: List<String>): List<String> {
        val wanted = tabs.mapNotNull { parseLibraryTab(it)?.libraryId }
        if (wanted.isEmpty()) return tabs

        val known = try {
            libraries?.map { it.id }?.takeIf { it.containsAll(wanted) }
                ?: loadLibraries(jellyfinApi).also { libraries = it }.map { it.id }
        } catch (e: Exception) {
            Log.w(LOG_MARKER, "Could not load the libraries", e)
            return tabs
        }

        return tabs.filter { tab -> parseLibraryTab(tab)?.libraryId.let { it == null || it in known } }
    }

    private suspend fun getLibraryTab(tab: LibraryTab): List<MediaItem> = when (tab.mode) {
        LibraryMode.ALBUMS -> getLibraryAlbums(tab.libraryId)
        LibraryMode.NEWEST, LibraryMode.ORDERED -> {
            val folders = bookDtos(tab.mode, tab.libraryId, topLevel = true)
                .map { cache(it, book = BookContext(tab.mode, null, null)) }
            continueListening(tab) + folders
        }
    }

    private suspend fun continueListening(tab: LibraryTab): List<MediaItem> = try {
        val group = context.getString(R.string.continue_listening)
        val dtos = jellyfinApi.libraryApi.getResumeItems(
            parentId = tab.libraryId.toUUID(),
            mediaTypes = listOf(MediaType.AUDIO),
            includeItemTypes = listOf(BaseItemKind.AUDIO_BOOK, BaseItemKind.AUDIO),
            limit = 10,
            enableUserData = true,
            fields = listOf(ItemFields.PARENT_ID)
        ).content.items

        coroutineScope {
            dtos.map { dto ->
                async {
                    val ancestors = jellyfinApi.libraryApi.getAncestors(dto.id).content
                    val root = pickBookRoot(ancestors.map { it.id.toString() }, tab.libraryId)
                    cache(dto, group, book = BookContext(tab.mode, root, root?.let { ancestors.firstOrNull()?.name }))
                }
            }.awaitAll()
        }
    } catch (e: Exception) {
        Log.w(LOG_MARKER, "Could not load the items to continue", e)
        emptyList()
    }

    private suspend fun bookDtos(mode: LibraryMode, folderId: String, topLevel: Boolean = false): List<BaseItemDto> {
        val response = jellyfinApi.libraryApi.getItems(
            parentId = folderId.toUUID(),
            includeItemTypes = listOf(BaseItemKind.FOLDER, BaseItemKind.AUDIO_BOOK, BaseItemKind.AUDIO),
            recursive = false,
            fields = listOf(ItemFields.PATH, ItemFields.DATE_CREATED, ItemFields.PARENT_ID)
        )

        val newest = mode == LibraryMode.NEWEST && !topLevel
        return response.content.items.sortedWith(if (newest) BookOrder.newestFirst else BookOrder.comparator)
    }

    private suspend fun getBookFolder(folder: BookFolderId): List<MediaItem> {
        val name = getItem(folder.mediaId).mediaMetadata.title?.toString()
        val book = BookContext(folder.mode, folder.rootId, name)
        return bookDtos(folder.mode, folder.folderId).map { cache(it, book = book) }
    }

    private suspend fun getBookQueue(rootId: String): List<MediaItem> {
        val name = getItem(BookFolderId(LibraryMode.ORDERED, rootId, rootId).mediaId)
            .mediaMetadata.title?.toString()
        return flattenBook(rootId, rootId, name)
    }

    private suspend fun flattenBook(rootId: String, folderId: String, name: String?): List<MediaItem> =
        coroutineScope {
            bookDtos(LibraryMode.ORDERED, folderId).map { dto ->
                async {
                    if (dto.type == BaseItemKind.FOLDER) {
                        flattenBook(rootId, dto.id.toString(), dto.name)
                    } else {
                        listOf(cache(dto, book = BookContext(LibraryMode.ORDERED, rootId, name)))
                    }
                }
            }.awaitAll().flatten()
        }

    private suspend fun getLibraryAlbums(libraryId: String): List<MediaItem> {
        val response = jellyfinApi.libraryApi.getItems(
            parentId = libraryId.toUUID(),
            recursive = true,
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            sortBy = listOf(ItemSortBy.SORT_NAME),
            limit = 500
        )

        return response.content.items.map { cache(it) }
    }

    private fun cache(
        dto: BaseItemDto,
        group: String? = null,
        parent: String? = null,
        book: BookContext? = null
    ): MediaItem {
        val item = mapper.create(dto, group, parent, book)
        mediaItems.put(item.mediaId, item)
        return item
    }

    @Volatile
    private var libraries: List<LibraryInfo>? = null
    private val librariesLock = Mutex()

    private suspend fun knownLibraries(): List<LibraryInfo> =
        libraries ?: librariesLock.withLock {
            libraries ?: loadLibraries(jellyfinApi).also { libraries = it }
        }

    /**
     * Runs [block] once with no parent if every library is enabled, else once per enabled Music library.
     * [musicOnly] also queries per Music library when a Books library exists.
     */
    private suspend fun <T> perLibrary(
        musicOnly: Boolean = false,
        block: suspend (parentId: UUID?) -> List<T>,
    ): List<T> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context).all
        val disabled = disabledLibraryIds(prefs)
        if (disabled.isEmpty() && !musicOnly) {
            return block(null)
        }

        val known = try {
            knownLibraries()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_MARKER, "Could not load the libraries", e)
            return block(null)
        }
        if (disabled.isEmpty() && known.none { it.type == CollectionType.BOOKS }) {
            return block(null)
        }

        val music = known.filter { it.type == CollectionType.MUSIC && it.id !in disabled }
        if (music.isEmpty() && musicOnly && disabled.isEmpty()) {
            return block(null)
        }
        return music.flatMap { block(it.id.toUUID()) }
    }

    /** [perLibrary], merged in [order] when several libraries were queried. */
    private suspend fun <T> perLibrary(order: Comparator<in T>, block: suspend (parentId: UUID?) -> List<T>): List<T> {
        var calls = 0
        val items = perLibrary { calls++; block(it) }
        return if (calls > 1) items.sortedWith(order) else items
    }

    private suspend fun getLatestAlbums(): List<MediaItem> {
        val albums = perLibrary { parentId ->
            jellyfinApi.libraryApi.getLatestMedia(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                fields = listOf(ItemFields.DATE_CREATED),
                limit = maxItemsPerPage
            ).content
        }

        return albums.sortedByDescending { it.dateCreated }.take(maxItemsPerPage).map { cache(it) }
    }

    private suspend fun getRandomAlbums(): List<MediaItem> {
        val albums = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                recursive = true,
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = maxItemsPerPage
            ).content.items
        }

        return albums.shuffled().take(maxItemsPerPage).map { cache(it) }
    }

    private suspend fun getGenres(): List<MediaItem> {
        val genres = perLibrary(BY_NAME) { parentId ->
            // Not wrapped by the SDK; /Genres misses some music genres.
            jellyfinApi.get<BaseItemDtoQueryResult>(
                "/MusicGenres",
                queryParameters = mapOf(
                    "parentId" to parentId,
                    "includeItemTypes" to listOf(BaseItemKind.AUDIO),
                    "sortBy" to listOf(ItemSortBy.SORT_NAME),
                    "fields" to listOf(ItemFields.SORT_NAME),
                    "enableImages" to false
                )
            ).content.items
        }

        return genres.distinctBy { it.id }.map { cache(it) }
    }

    private suspend fun getGenreChildren(id: String): List<MediaItem> {
        val albums = perLibrary(BY_NAME) { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                recursive = true,
                genreIds = listOf(id.toUUID()),
                fields = listOf(ItemFields.SORT_NAME),
                sortBy = listOf(ItemSortBy.SORT_NAME)
            ).content.items
        }

        val decades = genreDecades(albums.map { it.productionYear })
        val albumGroup = if (decades.isEmpty()) null else context.getString(R.string.albums)

        return listOf(getItem(GENRE_SHUFFLE_PREFIX + id)) +
                decades.map { getItem(genreDecadeId(GENRE_DECADE_PREFIX, id, it)) } +
                albums.map { cache(it, albumGroup) }
    }

    private suspend fun getGenreDecadeChildren(id: String): List<MediaItem> {
        val (genreId, decade) = parseGenreDecadeId(GENRE_DECADE_PREFIX, id)
        val albums = perLibrary(compareBy<BaseItemDto> { it.productionYear }.then(BY_NAME)) { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                years = (decade..decade + 9).toList(),
                fields = listOf(ItemFields.SORT_NAME),
                sortBy = listOf(ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME)
            ).content.items
        }

        return listOf(getItem(genreDecadeId(GENRE_DECADE_SHUFFLE_PREFIX, genreId, decade))) +
                albums.map { cache(it) }
    }

    private suspend fun getGenreDecadeShuffleTracks(id: String): List<MediaItem> {
        val (genreId, decade) = parseGenreDecadeId(GENRE_DECADE_SHUFFLE_PREFIX, id)
        val tracks = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                years = (decade..decade + 9).toList(),
                fields = listOf(ItemFields.SORT_NAME),
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = SHUFFLE_TRACKS
            ).content.items
        }

        return tracks.shuffled().take(SHUFFLE_TRACKS).map { cache(it) }
    }

    private suspend fun getGenreShuffleTracks(genreId: String): List<MediaItem> {
        val tracks = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = SHUFFLE_TRACKS
            ).content.items
        }

        return tracks.shuffled().take(SHUFFLE_TRACKS).map { cache(it) }
    }

    private suspend fun getLetters(prefix: String): List<MediaItem> = coroutineScope {
        AZ_LETTERS.map { letter ->
            async {
                val count = nameFilters(letter).sumOf { filter ->
                    perLibrary { parentId ->
                        val result = if (prefix == ARTISTS_AZ_PREFIX) albumArtists(filter, parentId, countOnly = true)
                        else albums(filter, parentId, countOnly = true)
                        listOf(result.totalRecordCount)
                    }.sum()
                }
                letter.takeIf { count > 0 }
            }
        }.awaitAll().filterNotNull().map { getItem(prefix + it) }
    }

    private suspend fun getArtistsByLetter(letter: String): List<MediaItem> =
        nameFilters(letter).flatMap { filter ->
            perLibrary(BY_NAME) { albumArtists(filter, it, countOnly = false).items }.distinctBy { it.id }
        }.map { cache(it) }

    private suspend fun getAlbumsByLetter(letter: String): List<MediaItem> =
        nameFilters(letter).flatMap { filter ->
            perLibrary(BY_NAME) { albums(filter, it, countOnly = false).items }
        }.map { cache(it) }

    private suspend fun albumArtists(filter: NameFilter, parentId: UUID?, countOnly: Boolean) =
        jellyfinApi.artistApi.getAlbumArtists(
            parentId = parentId,
            nameStartsWith = filter.startsWith,
            nameLessThan = filter.lessThan,
            nameStartsWithOrGreater = filter.startsWithOrGreater,
            fields = if (countOnly) null else listOf(ItemFields.SORT_NAME),
            sortBy = if (countOnly) null else listOf(ItemSortBy.SORT_NAME),
            limit = if (countOnly) 1 else null,
            enableImages = if (countOnly) false else null,
            enableTotalRecordCount = countOnly
        ).content

    private suspend fun albums(filter: NameFilter, parentId: UUID?, countOnly: Boolean) =
        jellyfinApi.libraryApi.getItems(
            parentId = parentId,
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            recursive = true,
            nameStartsWith = filter.startsWith,
            nameLessThan = filter.lessThan,
            nameStartsWithOrGreater = filter.startsWithOrGreater,
            fields = if (countOnly) null else listOf(ItemFields.SORT_NAME),
            sortBy = if (countOnly) null else listOf(ItemSortBy.SORT_NAME),
            limit = if (countOnly) 1 else null,
            enableImages = if (countOnly) false else null,
            enableTotalRecordCount = countOnly
        ).content

    private suspend fun getRecentlyPlayedAlbums(): List<MediaItem> {
        // Play dates are on tracks, not albums.
        val tracks = perLibrary(compareByDescending { it.userData?.lastPlayedDate }) { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                recursive = true,
                filters = listOf(ItemFilter.IS_PLAYED),
                sortBy = listOf(ItemSortBy.DATE_PLAYED),
                sortOrder = listOf(SortOrder.DESCENDING),
                limit = RECENT_TRACKS_SCANNED,
                enableImages = false
            ).content.items
        }

        val albumIds = tracks.mapNotNull { it.albumId }.distinct().take(maxItemsPerPage)
        if (albumIds.isEmpty()) {
            return emptyList()
        }

        val albums = jellyfinApi.libraryApi.getItems(ids = albumIds).content.items
            .associateBy { it.id }
        return albumIds.mapNotNull { albums[it] }.map { cache(it) }
    }

    private suspend fun getPlaylists(): List<MediaItem> {
        val response = jellyfinApi.libraryApi.getItems(
            includeItemTypes = listOf(BaseItemKind.PLAYLIST),
            recursive = true,
            sortOrder = listOf(SortOrder.DESCENDING),
            sortBy = listOf(ItemSortBy.DATE_CREATED),
            limit = maxItemsPerPage
        )

        return response.content.items.map { cache(it) }
    }

    private suspend fun getItemChildren(id: String): List<MediaItem> {
        if (getItem(id).mediaMetadata.mediaType == MEDIA_TYPE_ARTIST) {
            return getArtistAlbums(id)
        }

        if (getItem(id).mediaMetadata.mediaType == MEDIA_TYPE_GENRE) {
            return getGenreChildren(id)
        }

        var sortBy = listOf(
            ItemSortBy.PARENT_INDEX_NUMBER,
            ItemSortBy.INDEX_NUMBER,
            ItemSortBy.SORT_NAME
        )

        // For playlists, we should respect the default order (user's track order)
        if (getItem(id).mediaMetadata.mediaType == MEDIA_TYPE_PLAYLIST) {
            sortBy = listOf(ItemSortBy.DEFAULT)
        }

        val response = jellyfinApi.libraryApi.getItems(
            sortBy = sortBy,
            parentId = id.toUUID()
        )

        return response.content.items.map { cache(it, parent = id) }
    }

    private suspend fun getArtistAlbums(id: String): List<MediaItem> {
        val albums = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                sortBy = listOf(
                    ItemSortBy.PARENT_INDEX_NUMBER,
                    ItemSortBy.INDEX_NUMBER,
                    ItemSortBy.SORT_NAME
                ),
                recursive = true,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                albumArtistIds = listOf(id.toUUID()),
            ).content.items
        }

        return albums.map { cache(it) }
    }

    private suspend fun getFavourite(): List<MediaItem> {
        val favourites = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                recursive = true,
                filters = listOf(ItemFilter.IS_FAVORITE),
                includeItemTypes = listOf(
                    BaseItemKind.AUDIO,
                    BaseItemKind.MUSIC_ALBUM,
                    BaseItemKind.MUSIC_ARTIST
                )
            ).content.items
        }

        return favourites.map { cache(it, groupForItem(it), parent = FAVOURITES) }
    }

    private fun groupForItem(dto: BaseItemDto): String = (
            if (dto.type == BaseItemKind.MUSIC_ALBUM)
                context.getString(R.string.albums)
            else if (dto.type == BaseItemKind.MUSIC_ARTIST)
                context.getString(R.string.artists)
            else
                context.getString(R.string.tracks)
            )

    override suspend fun search(query: String): List<MediaItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<MediaItem>()

        val artists = perLibrary { parentId ->
            jellyfinApi.artistApi.getAlbumArtists(
                parentId = parentId,
                searchTerm = query,
                limit = 10,
            ).content.items
        }

        items.addAll(artists.take(10).map { cache(it, context.getString(R.string.artists)) })

        val albums = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                recursive = true,
                searchTerm = query,
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                limit = 10
            ).content.items
        }

        items.addAll(albums.take(10).map { cache(it, context.getString(R.string.albums)) })

        var response = jellyfinApi.libraryApi.getItems(
            recursive = true,
            searchTerm = query,
            includeItemTypes = listOf(BaseItemKind.PLAYLIST),
            limit = 10
        )

        items.addAll(response.content.items.map {
            cache(
                it,
                context.getString(R.string.playlists)
            )
        })

        val tracks = perLibrary { parentId ->
            jellyfinApi.libraryApi.getItems(
                parentId = parentId,
                recursive = true,
                searchTerm = query,
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                limit = 20
            ).content.items
        }

        items.addAll(tracks.take(20).map { cache(it, context.getString(R.string.tracks)) })

        items
    }

    override suspend fun setRating(mediaId: String, rating: Rating): Unit = withContext(Dispatchers.IO) {
        try {
            val id = mediaId.toUUID()
            if (rating == HeartRating(true)) {
                Log.i(LOG_MARKER, "Jellyfin: Marking as favorite")
                jellyfinApi.userDataApi.markFavoriteItem(id)
            } else {
                Log.i(LOG_MARKER, "Jellyfin: Unmarking as favorite")
                jellyfinApi.userDataApi.unmarkFavoriteItem(id)
            }
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Error setting rating in Jellyfin", e)
        }
    }

    override suspend fun markPlayed(mediaItem: MediaItem): Unit = withContext(Dispatchers.IO) {
        try {
            jellyfinApi.userDataApi.markPlayedItem(mediaItem.mediaId.toUUID())
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Error marking as played in Jellyfin", e)
        }
    }

    override suspend fun reportPlaybackStart(mediaItem: MediaItem): Unit = withContext(Dispatchers.IO) {
        try {
            jellyfinApi.sessionApi.reportPlaybackStart(
                PlaybackStartInfo(
                    itemId = mediaItem.mediaId.toUUID(),
                    isPaused = false,
                    isMuted = false,
                    playMethod = PlayMethod.DIRECT_PLAY, // Not accurate
                    repeatMode = RepeatMode.REPEAT_NONE, // Not accurate
                    playbackOrder = PlaybackOrder.DEFAULT, // Not accurate
                    canSeek = true,
                )
            )
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Error reporting playback start to Jellyfin", e)
        }
    }

    override suspend fun reportPlaybackStopped(mediaItem: MediaItem, positionMs: Long): Unit = withContext(Dispatchers.IO) {
        try {
            jellyfinApi.sessionApi.reportPlaybackStopped(
                PlaybackStopInfo(
                    itemId = mediaItem.mediaId.toUUID(),
                    positionTicks = 10000 * positionMs,
                    failed = false
                )
            )
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Error reporting playback stopped to Jellyfin", e)
        }
    }

    override fun voiceSearchBackend(): VoiceSearchBackend =
        JellyfinVoiceBackend(
            jellyfinApi,
            toItem = { cache(it) },
            children = { getChildren(it) },
            perLibrary = { perLibrary(musicOnly = true, block = it) },
            bookTabs = { BrowseTabs.selected(context, true).mapNotNull(::parseLibraryTab) },
            allLibraries = { knownLibraries() },
        )

    override suspend fun reportPlaybackProgress(mediaItem: MediaItem, positionMs: Long, isPaused: Boolean): Unit = withContext(Dispatchers.IO) {
        try {
            jellyfinApi.sessionApi.reportPlaybackProgress(
                PlaybackProgressInfo(
                    itemId = mediaItem.mediaId.toUUID(),
                    positionTicks = 10000 * positionMs,
                    isPaused = isPaused,
                    isMuted = false,
                    playMethod = PlayMethod.DIRECT_PLAY, // Not accurate
                    repeatMode = RepeatMode.REPEAT_NONE, // Not accurate
                    playbackOrder = PlaybackOrder.DEFAULT, // Not accurate
                    canSeek = true,
                )
            )
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Error reporting playback progress to Jellyfin", e)
        }
    }

    override suspend fun withPlayableStreams(items: List<MediaItem>): List<MediaItem> {
        // Forced AAC/Opus items are already HLS.
        if (forcesHls(itemFactory.preferredTranscode())) {
            return items
        }

        return withTimeoutOrNull(STREAM_CHECK_TIMEOUT_MS) { checkStreams(items) }
            ?: items.also { Log.w(LOG_MARKER, "Stream check timed out, playing the items as is") }
    }

    private suspend fun checkStreams(items: List<MediaItem>): List<MediaItem> {
        return try {
            val appCap = itemFactory.preferredBitrate()
            val (serverLimit, dtos) = coroutineScope {
                val limit = async { serverBitrateLimit() }
                val sources = async { fetchMediaSources(items.map { it.mediaId }.distinct()) }
                limit.await() to sources.await()
            }
            val maxBitrate = listOfNotNull(appCap, serverLimit).minOrNull()

            items.map { item ->
                val dto = dtos[item.mediaId] ?: return@map item
                val source = dto.mediaSources?.firstOrNull()
                val bitrate = source?.bitrate
                if (StreamChoice.directPlays(source?.container ?: dto.container, bitrate, maxBitrate)) {
                    item
                } else {
                    item.buildUpon()
                        .setUri(mapper.hlsFallbackUri(dto.id, StreamChoice.fallbackBitrate(appCap, bitrate), maxBitrate))
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .build()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Could not check the streams, playing the items as is", e)
            items
        }
    }

    private suspend fun fetchMediaSources(ids: List<String>): Map<String, BaseItemDto> =
        coroutineScope {
            ids.chunked(100)
                .map { chunk ->
                    async(Dispatchers.IO) {
                        jellyfinApi.libraryApi.getItems(
                            ids = chunk.map { it.toUUID() },
                            fields = listOf(ItemFields.MEDIA_SOURCES),
                            enableImages = false,
                            enableUserData = false
                        ).content.items
                    }
                }
                .awaitAll()
                .flatten()
                .associateBy { it.id.toString() }
        }

    private suspend fun serverBitrateLimit(): Int? {
        val limit = serverBitrateLimit ?: try {
            withContext(Dispatchers.IO) {
                jellyfinApi.userApi.getCurrentUser().content.policy?.remoteClientBitrateLimit ?: 0
            }.also { serverBitrateLimit = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(LOG_MARKER, "Could not get the server bitrate limit, assuming none", e)
            0
        }
        return limit.takeIf { it > 0 }
    }

    /**
     * Clears the cached MediaItems.
     */
    override fun evictCache() {
        mediaItems.invalidateAll()
        libraries = null
        serverBitrateLimit = null
    }
}

internal data class NameFilter(
    val startsWith: String? = null,
    val lessThan: String? = null,
    val startsWithOrGreater: String? = null
)

// Sort names are lower case; "{" comes after "z".
internal fun nameFilters(letter: String): List<NameFilter> =
    if (letter == "#") listOf(NameFilter(lessThan = "a"), NameFilter(startsWithOrGreater = "{"))
    else listOf(NameFilter(startsWith = letter.lowercase()))

private const val STREAM_CHECK_TIMEOUT_MS = 4_000L
