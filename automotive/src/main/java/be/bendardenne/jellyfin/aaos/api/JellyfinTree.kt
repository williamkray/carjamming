package be.bendardenne.jellyfin.aaos.api

import android.content.Context
import android.util.Log
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_ARTIST
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_PLAYLIST
import androidx.media3.common.Rating
import be.bendardenne.jellyfin.aaos.BookOrder
import be.bendardenne.jellyfin.aaos.BrowseTabs
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.JellyfinAccountManager
import be.bendardenne.jellyfin.aaos.MediaItemFactory
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.LibraryMode
import be.bendardenne.jellyfin.aaos.LibraryTab
import be.bendardenne.jellyfin.aaos.R
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LIBRARY_TAB_PREFIX
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.auth
import be.bendardenne.jellyfin.aaos.parseLibraryTab
import be.bendardenne.jellyfin.aaos.disabledLibraryIds
import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.userDataApi
import org.jellyfin.sdk.model.api.BaseItemDto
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

    private val mediaItems: Cache<String, MediaItem> = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .build()

    override fun onLogin() {
        jellyfinApi.auth(accountManager)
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
                else -> if (id.startsWith(LIBRARY_TAB_PREFIX)) {
                    itemFactory.libraryTab(id, BrowseTabs.libraryLabel(context, id) ?: context.getString(R.string.library))
                } else {
                    val folder = parseBookFolder(id)
                    val response = jellyfinApi.libraryApi.getItem((folder?.folderId ?: id).toUUID())
                    mapper.create(
                        response.content,
                        book = folder?.let { BookContext(it.mode, it.rootId, null) }
                    )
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
            else -> {
                val libraryTab = parseLibraryTab(id)
                val bookFolder = parseBookFolder(id)
                when {
                    libraryTab != null -> getLibraryTab(libraryTab)
                    bookFolder != null -> getBookFolder(bookFolder)
                    id.startsWith(BOOK_QUEUE_PREFIX) -> getBookQueue(id.removePrefix(BOOK_QUEUE_PREFIX))
                    else -> getItemChildren(id)
                }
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

    /** Runs [block] once with no parent if every library is enabled, else once per enabled Music library. */
    private suspend fun <T> perLibrary(block: suspend (parentId: UUID?) -> List<T>): List<T> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context).all
        val disabled = disabledLibraryIds(prefs)
        if (disabled.isEmpty()) {
            return block(null)
        }

        val known = try {
            libraries ?: loadLibraries(jellyfinApi).also { libraries = it }
        } catch (e: Exception) {
            Log.w(LOG_MARKER, "Could not load the libraries", e)
            return block(null)
        }

        return known
            .filter { it.type == CollectionType.MUSIC && it.id !in disabled }
            .flatMap { block(it.id.toUUID()) }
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

    /**
     * Clears the cached MediaItems.
     */
    override fun evictCache() {
        mediaItems.invalidateAll()
        libraries = null
    }
}
