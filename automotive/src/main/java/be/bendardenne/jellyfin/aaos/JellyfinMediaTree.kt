package be.bendardenne.jellyfin.aaos

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_ALBUM
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_ARTIST
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_PLAYLIST
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parseInList
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parsePlayAll
import be.bendardenne.jellyfin.aaos.MediaItemFactory.InList
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistsApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.serializer.toUUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class JellyfinMediaTree(
    private val context: Context,
    private val api: ApiClient,
    private val itemFactory: MediaItemFactory,
    private val connectivity: Connectivity,
    private val maxItemsPerPage: Int = 120
) {
    // Synthetic nodes built locally, no server request needed.
    private val staticIds = setOf(ROOT_ID, LATEST_ALBUMS, RANDOM_ALBUMS, FAVOURITES, PLAYLISTS)


    private val mediaItems: Cache<String, MediaItem> = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .build()

    suspend fun getItem(id: String): MediaItem {
        parsePlayAll(id)?.let { return itemFactory.playAllRow(it.parentId, it.shuffle) }
        parseInList(id)?.let { return getItem(it.trackId).buildUpon().setMediaId(id).build() }
        return mediaItems.getIfPresent(id)
            ?: if (id in staticIds) loadItem(id) else connectivity.retrying { loadItem(id) }
    }

    // Without retries, for use inside other (retried) operations.
    private suspend fun loadItem(id: String): MediaItem {
        if (mediaItems.getIfPresent(id) == null) {
            // Cache miss
            val newItem = when (id) {
                ROOT_ID -> itemFactory.rootNode()
                LATEST_ALBUMS -> itemFactory.latestAlbums()
                RANDOM_ALBUMS -> itemFactory.randomAlbums()
                FAVOURITES -> itemFactory.favourites()
                PLAYLISTS -> itemFactory.playlists()
                else -> {
                    val response = api.userLibraryApi.getItem(id.toUUID())
                    itemFactory.create(response.content)
                }
            }

            mediaItems.put(id, newItem)
        }

        return mediaItems.getIfPresent(id)!!
    }

    // Last successful result per list, shown if the server can't be reached.
    private val lastChildren: Cache<String, List<MediaItem>> =
        CacheBuilder.newBuilder().maximumSize(100).build()

    /** What a browser shows: albums and playlists get Play and Shuffle rows above their tracks. */
    suspend fun browseChildren(id: String): List<MediaItem> {
        val children = getChildren(id)
        val type = getItem(id).mediaMetadata.mediaType
        if (type != MEDIA_TYPE_ALBUM && type != MEDIA_TYPE_PLAYLIST) return children
        val tracks = children.mapIndexed { index, track ->
            track.buildUpon().setMediaId(InList(id, index, track.mediaId).mediaId).build()
        }
        return listOf(itemFactory.playAllRow(id, false), itemFactory.playAllRow(id, true)) + tracks
    }

    suspend fun getChildren(id: String): List<MediaItem> {
        if (id == ROOT_ID) return fetchChildren(id)
        // Offline: show what we have now, browsers get refreshed when the network is back.
        if (!connectivity.isOnline()) lastChildren.getIfPresent(id)?.let { return it }
        return try {
            connectivity.retrying { fetchChildren(id) }.also { lastChildren.put(id, it) }
        } catch (e: Exception) {
            if (!Connectivity.isConnectivityError(e)) throw e
            lastChildren.getIfPresent(id)?.also { Log.w(LOG_MARKER, "Server unreachable, showing the last $id") }
                ?: throw e
        }
    }

    private suspend fun fetchChildren(id: String): List<MediaItem> {
        return when (id) {
            ROOT_ID -> listOf(
                getItem(LATEST_ALBUMS),
                getItem(RANDOM_ALBUMS),
                getItem(FAVOURITES),
                getItem(PLAYLISTS)
            )

            LATEST_ALBUMS -> getLatestAlbums()
            RANDOM_ALBUMS -> getRandomAlbums()
            FAVOURITES -> getFavourite()
            PLAYLISTS -> getPlaylists()
            else -> getItemChildren(id)
        }
    }

    private suspend fun getLatestAlbums(): List<MediaItem> {
        val response = api.userLibraryApi.getLatestMedia(
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            limit = maxItemsPerPage,
            // Albums have nothing to group, and Jellyfin 10.11 groups music by the (empty) Album
            // field of album items, which collapses the list to the single newest album.
            groupItems = false,
        )

        return response.content.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getRandomAlbums(): List<MediaItem> {
        val response = api.itemsApi.getItems(
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            recursive = true,
            sortBy = listOf(ItemSortBy.RANDOM),
            limit = maxItemsPerPage
        )

        return response.content.items.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getPlaylists(): List<MediaItem> {
        val response = api.itemsApi.getItems(
            includeItemTypes = listOf(BaseItemKind.PLAYLIST),
            recursive = true,
            sortOrder = listOf(SortOrder.DESCENDING),
            sortBy = listOf(ItemSortBy.DATE_CREATED),
            limit = maxItemsPerPage
        )

        return response.content.items.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getItemChildren(id: String): List<MediaItem> {
        if (loadItem(id).mediaMetadata.mediaType == MEDIA_TYPE_ARTIST) {
            return getArtistAlbums(id)
        }

        var sortBy = listOf(
            ItemSortBy.PARENT_INDEX_NUMBER,
            ItemSortBy.INDEX_NUMBER,
            ItemSortBy.SORT_NAME
        );

        // For playlists, we should respect the default order (user's track order)
        if (loadItem(id).mediaMetadata.mediaType == MEDIA_TYPE_PLAYLIST) {
            sortBy = listOf(ItemSortBy.DEFAULT)
        }

        val response = api.itemsApi.getItems(
            sortBy = sortBy,
            parentId = id.toUUID()
        )

        return response.content.items.map {
            val item = itemFactory.create(it, parent = id)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getArtistAlbums(id: String): List<MediaItem> {
        val response = api.itemsApi.getItems(
            sortBy = listOf(
                ItemSortBy.PARENT_INDEX_NUMBER,
                ItemSortBy.INDEX_NUMBER,
                ItemSortBy.SORT_NAME
            ),
            recursive = true,
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            albumArtistIds = listOf(id.toUUID()),
        )

        return response.content.items.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getFavourite(): List<MediaItem> {
        val response = api.itemsApi.getItems(
            recursive = true,
            filters = listOf(ItemFilter.IS_FAVORITE),
            includeItemTypes = listOf(
                BaseItemKind.AUDIO,
                BaseItemKind.MUSIC_ALBUM,
                BaseItemKind.MUSIC_ARTIST
            )
        )

        return response.content.items.map {
            val item = itemFactory.create(
                it,
                groupForItem(it),
                parent = FAVOURITES
            )
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private fun groupForItem(dto: BaseItemDto): String = (
            if (dto.type == BaseItemKind.MUSIC_ALBUM)
                context.getString(R.string.albums)
            else if (dto.type == BaseItemKind.MUSIC_ARTIST)
                context.getString(R.string.artists)
            else
                context.getString(R.string.tracks)
            )


    suspend fun search(query: String): List<MediaItem> {
        val items = mutableListOf<MediaItem>()

        var response = api.artistsApi.getAlbumArtists(
            searchTerm = query,
            limit = 10,
        )

        items.addAll(response.content.items.map {
            val item = itemFactory.create(it, context.getString(R.string.artists))
            mediaItems.put(item.mediaId, item)
            item
        })

        response = api.itemsApi.getItems(
            recursive = true,
            searchTerm = query,
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            limit = 10
        )

        items.addAll(response.content.items.map {
            val item = itemFactory.create(it, context.getString(R.string.albums))
            mediaItems.put(item.mediaId, item)
            item
        })

        response = api.itemsApi.getItems(
            recursive = true,
            searchTerm = query,
            includeItemTypes = listOf(BaseItemKind.PLAYLIST),
            limit = 10
        )

        items.addAll(response.content.items.map {
            val item = itemFactory.create(it, context.getString(R.string.playlists))
            mediaItems.put(item.mediaId, item)
            item
        })


        response = api.itemsApi.getItems(
            recursive = true,
            searchTerm = query,
            includeItemTypes = listOf(BaseItemKind.AUDIO),
            limit = 20
        )

        items.addAll(response.content.items.map {
            val item = itemFactory.create(it, context.getString(R.string.tracks))
            mediaItems.put(item.mediaId, item)
            item
        })

        return items
    }

    /** Up to [limit] tracks by an artist, in random order (so a cap still samples them all). */
    suspend fun getArtistTracks(id: String, limit: Int): List<MediaItem> =
        randomTracks(limit) { artistIds = listOf(id.toUUID()) }

    /** Up to [limit] tracks of a genre (by its ID), in random order. */
    suspend fun getGenreTracks(genreId: String, limit: Int): List<MediaItem> =
        randomTracks(limit) { genreIds = listOf(genreId.toUUID()) }

    /** Up to [limit] tracks from the whole library, in random order. */
    suspend fun getRandomTracks(limit: Int): List<MediaItem> = randomTracks(limit) {}

    private class TrackFilter {
        var artistIds: List<org.jellyfin.sdk.model.UUID>? = null
        var genreIds: List<org.jellyfin.sdk.model.UUID>? = null
    }

    // Off the main thread: the SDK reads response bodies on the caller's thread, and these can be
    // hundreds of tracks.
    private suspend fun randomTracks(limit: Int, filter: TrackFilter.() -> Unit): List<MediaItem> =
        withContext(Dispatchers.IO) {
        val f = TrackFilter().apply(filter)
        val response = api.itemsApi.getItems(
            recursive = true,
            includeItemTypes = listOf(BaseItemKind.AUDIO),
            artistIds = f.artistIds,
            genreIds = f.genreIds,
            sortBy = listOf(ItemSortBy.RANDOM),
            limit = limit,
            enableUserData = false,
        )

        response.content.items.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    /**
     * Items by ID, in that order, with null for those no longer in the library. Fetches the
     * uncached ones in batches rather than one request each (a saved queue can be 500 tracks).
     */
    suspend fun getItems(ids: List<String>): List<MediaItem?> = withContext(Dispatchers.IO) {
        val missing = ids.filter { mediaItems.getIfPresent(it) == null }.distinct()
        for (chunk in missing.chunked(100)) {
            val uuids = chunk.mapNotNull { runCatching { it.toUUID() }.getOrNull() }
            if (uuids.isEmpty()) continue
            api.itemsApi.getItems(ids = uuids, enableUserData = false).content.items.forEach {
                val item = itemFactory.create(it)
                mediaItems.put(item.mediaId, item)
            }
        }
        ids.map { mediaItems.getIfPresent(it) }
    }

    /**
     * Clears the cached MediaItems.
     */
    fun evictCache() {
        mediaItems.invalidateAll()
        lastChildren.invalidateAll()
    }
}