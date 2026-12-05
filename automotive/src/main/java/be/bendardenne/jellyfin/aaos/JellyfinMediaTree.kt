package be.bendardenne.jellyfin.aaos

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_ARTIST
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_GENRE
import androidx.media3.common.MediaMetadata.MEDIA_TYPE_PLAYLIST
import androidx.preference.PreferenceManager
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
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TABS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_ALBUMS_AZ
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_ARTISTS_AZ
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_DEFAULTS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_FAVOURITES
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_GENRES
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_LATEST
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_NONE
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_PLAYLISTS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_RANDOM
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.TAB_RECENTLY_PLAYED
import com.google.common.cache.Cache
import com.google.common.cache.CacheBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistsApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.musicGenresApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFilter
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.serializer.toUUID

class JellyfinMediaTree(
    private val context: Context,
    private val api: ApiClient,
    private val itemFactory: MediaItemFactory,
    private val maxItemsPerPage: Int = 120
) {

    private companion object {
        const val RECENT_TRACK_SCAN = 200
        const val SHUFFLE_LIMIT = 200

        val LETTERS = listOf("#") + ('A'..'Z').map { it.toString() }

        val TAB_TO_ID = mapOf(
            TAB_LATEST to LATEST_ALBUMS,
            TAB_RANDOM to RANDOM_ALBUMS,
            TAB_FAVOURITES to FAVOURITES,
            TAB_PLAYLISTS to PLAYLISTS,
            TAB_ARTISTS_AZ to ARTISTS_AZ,
            TAB_ALBUMS_AZ to ALBUMS_AZ,
            TAB_RECENTLY_PLAYED to RECENTLY_PLAYED,
            TAB_GENRES to GENRES
        )
    }

    /** Maximum number of root tabs the client can display, as hinted at connection. */
    @Volatile
    var rootChildrenLimit: Int = Int.MAX_VALUE

    private val mediaItems: Cache<String, MediaItem> = CacheBuilder.newBuilder()
        .maximumSize(1000)
        .build()

    suspend fun getItem(id: String): MediaItem {
        if (mediaItems.getIfPresent(id) == null) {
            // Cache miss
            val newItem = when (id) {
                ROOT_ID -> itemFactory.rootNode()
                LATEST_ALBUMS -> itemFactory.latestAlbums()
                RANDOM_ALBUMS -> itemFactory.randomAlbums()
                FAVOURITES -> itemFactory.favourites()
                PLAYLISTS -> itemFactory.playlists()
                ARTISTS_AZ -> itemFactory.artistsAz()
                ALBUMS_AZ -> itemFactory.albumsAz()
                RECENTLY_PLAYED -> itemFactory.recentlyPlayed()
                GENRES -> itemFactory.genres()
                else -> {
                    if (id.startsWith(ARTISTS_AZ_PREFIX) || id.startsWith(ALBUMS_AZ_PREFIX)) {
                        itemFactory.letterFolder(id, id.substringAfter(':'))
                    } else if (id.startsWith(GENRE_SHUFFLE_PREFIX)) {
                        itemFactory.shuffle(id)
                    } else if (id.startsWith(GENRE_DECADE_SHUFFLE_PREFIX)) {
                        itemFactory.shuffle(id)
                    } else if (id.startsWith(GENRE_DECADE_PREFIX)) {
                        val (_, decade) = genreDecadeOf(id, GENRE_DECADE_PREFIX)
                        itemFactory.genreDecadeFolder(id, decade)
                    } else {
                        val response = api.userLibraryApi.getItem(id.toUUID())
                        itemFactory.create(response.content)
                    }
                }
            }

            mediaItems.put(id, newItem)
        }

        return mediaItems.getIfPresent(id)!!
    }

    suspend fun getChildren(id: String): List<MediaItem> {
        return when (id) {
            ROOT_ID -> rootChildIds().map { getItem(it) }

            LATEST_ALBUMS -> getLatestAlbums()
            RANDOM_ALBUMS -> getRandomAlbums()
            FAVOURITES -> getFavourite()
            PLAYLISTS -> getPlaylists()
            ARTISTS_AZ -> getLetterIndex(ARTISTS_AZ_PREFIX)
            ALBUMS_AZ -> getLetterIndex(ALBUMS_AZ_PREFIX)
            RECENTLY_PLAYED -> getRecentlyPlayedAlbums()
            GENRES -> getGenres()
            else -> {
                if (id.startsWith(ARTISTS_AZ_PREFIX)) {
                    getArtistsByLetter(id.substringAfter(':'))
                } else if (id.startsWith(ALBUMS_AZ_PREFIX)) {
                    getAlbumsByLetter(id.substringAfter(':'))
                } else if (id.startsWith(GENRE_SHUFFLE_PREFIX)) {
                    getGenreShuffleTracks(id.removePrefix(GENRE_SHUFFLE_PREFIX))
                } else if (id.startsWith(GENRE_DECADE_SHUFFLE_PREFIX)) {
                    getGenreDecadeShuffleTracks(id)
                } else if (id.startsWith(GENRE_DECADE_PREFIX)) {
                    getGenreDecadeChildren(id)
                } else {
                    getItemChildren(id)
                }
            }
        }
    }

    private fun rootChildIds(): List<String> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        fun resolve(tokens: List<String>) = tokens.mapNotNull { TAB_TO_ID[it] }.distinct()
        val chosen = resolve(PREF_TABS.mapIndexed { i, k ->
            prefs.getString(k, TAB_DEFAULTS[i]) ?: TAB_NONE
        })
        return chosen.ifEmpty { resolve(TAB_DEFAULTS) }.take(rootChildrenLimit)
    }

    /** Name filters for a letter bucket; "#" (anything not starting with a-z) needs two queries. */
    private data class NameFilter(
        val startsWith: String? = null,
        val lessThan: String? = null,
        val startsWithOrGreater: String? = null
    )

    private fun nameFilters(letter: String): List<NameFilter> =
        if (letter == "#") listOf(NameFilter(lessThan = "a"), NameFilter(startsWithOrGreater = "{"))
        else listOf(NameFilter(startsWith = letter.lowercase()))

    private suspend fun albumArtists(f: NameFilter, countOnly: Boolean) =
        api.artistsApi.getAlbumArtists(
            nameStartsWith = f.startsWith,
            nameLessThan = f.lessThan,
            nameStartsWithOrGreater = f.startsWithOrGreater,
            sortBy = if (countOnly) null else listOf(ItemSortBy.SORT_NAME),
            limit = if (countOnly) 1 else null,
            enableImages = if (countOnly) false else null,
            enableTotalRecordCount = if (countOnly) true else null
        ).content

    private suspend fun albums(f: NameFilter, countOnly: Boolean) =
        api.itemsApi.getItems(
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            recursive = true,
            nameStartsWith = f.startsWith,
            nameLessThan = f.lessThan,
            nameStartsWithOrGreater = f.startsWithOrGreater,
            sortBy = if (countOnly) null else listOf(ItemSortBy.SORT_NAME),
            limit = if (countOnly) 1 else null,
            enableImages = if (countOnly) false else null,
            enableTotalRecordCount = if (countOnly) true else null
        ).content

    private suspend fun getLetterIndex(prefix: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                LETTERS.map { l ->
                    async {
                        l to nameFilters(l).sumOf { f ->
                            if (prefix == ARTISTS_AZ_PREFIX) albumArtists(f, true).totalRecordCount
                            else albums(f, true).totalRecordCount
                        }
                    }
                }.awaitAll().filter { it.second > 0 }.map { getItem(prefix + it.first) }
            }
        }

    private suspend fun getArtistsByLetter(letter: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            nameFilters(letter).flatMap { albumArtists(it, false).items }.map {
                val item = itemFactory.create(it)
                mediaItems.put(item.mediaId, item)
                item
            }
        }

    private suspend fun getAlbumsByLetter(letter: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            nameFilters(letter).flatMap { albums(it, false).items }.map {
                val item = itemFactory.create(it)
                mediaItems.put(item.mediaId, item)
                item
            }
        }

    private suspend fun getRecentlyPlayedAlbums(): List<MediaItem> = withContext(Dispatchers.IO) {
        // Jellyfin has no "recently played albums" query: find the latest played tracks and
        // derive their albums.
        val tracks = api.itemsApi.getItems(
            includeItemTypes = listOf(BaseItemKind.AUDIO),
            recursive = true,
            filters = listOf(ItemFilter.IS_PLAYED),
            sortBy = listOf(ItemSortBy.DATE_PLAYED),
            sortOrder = listOf(SortOrder.DESCENDING),
            limit = RECENT_TRACK_SCAN,
            enableImages = false
        ).content.items

        val albumIds = tracks.mapNotNull { it.albumId }.distinct().take(maxItemsPerPage)
        if (albumIds.isEmpty()) {
            return@withContext emptyList()
        }

        val byId = api.itemsApi.getItems(ids = albumIds).content.items.associateBy { it.id }
        albumIds.mapNotNull { byId[it] }.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun getGenres(): List<MediaItem> = withContext(Dispatchers.IO) {
        // Only genres of tracks: artists also carry genres (from online metadata providers),
        // which would list genres no track in the library has.
        val response = api.musicGenresApi.getMusicGenres(
            includeItemTypes = listOf(BaseItemKind.AUDIO),
            sortBy = listOf(ItemSortBy.SORT_NAME),
            enableImages = false
        )

        response.content.items.map {
            val item = itemFactory.create(it)
            mediaItems.put(item.mediaId, item)
            item
        }
    }

    private suspend fun getGenreChildren(id: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val response = api.itemsApi.getItems(
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                recursive = true,
                genreIds = listOf(id.toUUID()),
                sortBy = listOf(ItemSortBy.SORT_NAME)
            )

            // Decade tiles are only worth showing when the genre spans several decades.
            val decades = response.content.items
                .mapNotNull { it.productionYear }
                .filter { it > 0 }
                .map { it / 10 * 10 }
                .distinct()
                .sorted()
                .takeIf { it.size >= 2 }
                .orEmpty()
            val albumGroup = if (decades.isEmpty()) null else context.getString(R.string.albums)

            listOf(getItem(GENRE_SHUFFLE_PREFIX + id)) +
                    decades.map { getItem("$GENRE_DECADE_PREFIX$id:$it") } +
                    response.content.items.map {
                        val item = itemFactory.create(it, group = albumGroup)
                        mediaItems.put(item.mediaId, item)
                        item
                    }
        }

    private suspend fun getGenreShuffleTracks(genreId: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val response = api.itemsApi.getItems(
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = SHUFFLE_LIMIT
            )

            response.content.items.map {
                val item = itemFactory.create(it)
                mediaItems.put(item.mediaId, item)
                item
            }
        }

    private fun decadeYears(decade: Int) = (decade..decade + 9).toList()

    /** Parses "<prefix><genreUuid>:<decade>" into the genre id and the decade. */
    private fun genreDecadeOf(id: String, prefix: String): Pair<String, Int> {
        val rest = id.removePrefix(prefix)
        val decade = rest.substringAfterLast(':').toIntOrNull()
        if (!rest.contains(':') || decade == null) {
            throw IllegalArgumentException("Malformed genre decade id: $id")
        }
        return rest.substringBeforeLast(':') to decade
    }

    private suspend fun getGenreDecadeChildren(id: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val (genreId, decade) = genreDecadeOf(id, GENRE_DECADE_PREFIX)
            val response = api.itemsApi.getItems(
                includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                years = decadeYears(decade),
                sortBy = listOf(ItemSortBy.PRODUCTION_YEAR, ItemSortBy.SORT_NAME)
            )

            listOf(getItem(GENRE_DECADE_SHUFFLE_PREFIX + "$genreId:$decade")) +
                    response.content.items.map {
                        val item = itemFactory.create(it)
                        mediaItems.put(item.mediaId, item)
                        item
                    }
        }

    private suspend fun getGenreDecadeShuffleTracks(id: String): List<MediaItem> =
        withContext(Dispatchers.IO) {
            val (genreId, decade) = genreDecadeOf(id, GENRE_DECADE_SHUFFLE_PREFIX)
            val response = api.itemsApi.getItems(
                includeItemTypes = listOf(BaseItemKind.AUDIO),
                recursive = true,
                genreIds = listOf(genreId.toUUID()),
                years = decadeYears(decade),
                sortBy = listOf(ItemSortBy.RANDOM),
                limit = SHUFFLE_LIMIT
            )

            response.content.items.map {
                val item = itemFactory.create(it)
                mediaItems.put(item.mediaId, item)
                item
            }
        }

    private suspend fun getLatestAlbums(): List<MediaItem> {
        val response = api.userLibraryApi.getLatestMedia(
            includeItemTypes = listOf(BaseItemKind.MUSIC_ALBUM),
            limit = maxItemsPerPage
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
        );

        // For playlists, we should respect the default order (user's track order)
        if (getItem(id).mediaMetadata.mediaType == MEDIA_TYPE_PLAYLIST) {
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

    /**
     * Clears the cached MediaItems.
     */
    fun evictCache() {
        mediaItems.invalidateAll()
    }
}