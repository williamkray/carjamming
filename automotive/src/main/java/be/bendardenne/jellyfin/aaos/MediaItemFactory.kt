package be.bendardenne.jellyfin.aaos

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.DIRECT_STREAM
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.EXPAND
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PLAY
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_ALBUM_BEHAVIOUR
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_BITRATE
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.universalAudioApi
import org.jellyfin.sdk.api.operations.ImageApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType

@OptIn(UnstableApi::class)
class MediaItemFactory(
    private val context: Context,
    private val jellyfinApi: ApiClient,
    private val artSize: Int
) {

    companion object {
        const val ROOT_ID = "ROOT_ID"
        const val LATEST_ALBUMS = "LATEST_ALBUMS_ID"
        const val RANDOM_ALBUMS = "RANDOM_ALBUMS_ID"
        const val FAVOURITES = "FAVOURITES_ID"
        const val PLAYLISTS = "PLAYLISTS_ID"
        const val ARTISTS_AZ = "ARTISTS_AZ_ID"
        const val ALBUMS_AZ = "ALBUMS_AZ_ID"
        const val RECENTLY_PLAYED = "RECENTLY_PLAYED_ID"
        const val GENRES = "GENRES_ID"
        const val ARTISTS_AZ_PREFIX = "ARTISTS_AZ:"
        const val ALBUMS_AZ_PREFIX = "ALBUMS_AZ:"
        const val GENRE_SHUFFLE_PREFIX = "GENRE_SHUFFLE:"
        const val GENRE_DECADE_PREFIX = "GENRE_DECADE:"
        const val GENRE_DECADE_SHUFFLE_PREFIX = "GENRE_DECADE_SHUFFLE:"
        const val PARENT_KEY = "PARENT_KEY"
    }

    fun rootNode(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle("Root")
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .build()

        return MediaItem.Builder()
            .setMediaId(ROOT_ID)
            .setMediaMetadata(metadata)
            .build()
    }

    fun latestAlbums(): MediaItem {
        return albumCategory(LATEST_ALBUMS, "Latest", "schedule")
    }

    fun randomAlbums(): MediaItem {
        return albumCategory(RANDOM_ALBUMS, "Random", "casino")
    }


    private fun albumCategory(id: String, label: String, icon: String): MediaItem {
        val extras = Bundle()
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )

        val metadata = MediaMetadata.Builder()
            .setTitle(label)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setArtworkUri("android.resource://be.bendardenne.jellyfin.aaos/drawable/$icon".toUri())
            .setExtras(extras)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
            .build()

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun folder(
        id: String,
        title: String,
        icon: String?,
        mediaType: Int,
        browsableStyle: Int?,
        playableStyle: Int?
    ): MediaItem {
        val extras = Bundle()
        if (playableStyle != null) {
            extras.putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, playableStyle)
        }
        if (browsableStyle != null) {
            extras.putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, browsableStyle)
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setExtras(extras)
            .setMediaType(mediaType)

        if (icon != null) {
            metadata.setArtworkUri("android.resource://${context.packageName}/drawable/$icon".toUri())
        }

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata.build())
            .build()
    }

    fun artistsAz(): MediaItem {
        return folder(
            ARTISTS_AZ, "Artists A–Z", "person", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null
        )
    }

    fun albumsAz(): MediaItem {
        return folder(
            ALBUMS_AZ, "Albums A–Z", "album", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null
        )
    }

    fun letterFolder(id: String, letter: String): MediaItem {
        val mediaType = if (id.startsWith(ARTISTS_AZ_PREFIX))
            MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS
        else
            MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS

        return folder(
            id, letter, null, mediaType,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
    }

    fun recentlyPlayed(): MediaItem {
        return folder(
            RECENTLY_PLAYED, "Recently played", "history", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
    }

    fun genres(): MediaItem {
        return folder(
            GENRES, "Genres", "genres", MediaMetadata.MEDIA_TYPE_FOLDER_GENRES,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM, null
        )
    }

    private fun forGenre(item: BaseItemDto): MediaItem {
        return folder(
            item.id.toString(), item.name ?: "", null, MediaMetadata.MEDIA_TYPE_GENRE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
    }

    /** Small "Decades" tile on a genre page; [id] is a GENRE_DECADE_PREFIX id. */
    fun genreDecadeFolder(id: String, decade: Int): MediaItem {
        val item = folder(
            id, "${decade}s", null, MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )

        val extras = Bundle(item.mediaMetadata.extras!!)
        extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, "Decades")
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )

        return item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setExtras(extras).build())
            .build()
    }

    /** Playable "Shuffle" row; [id] is the full media id (a GENRE_*SHUFFLE_PREFIX id). */
    fun shuffle(id: String): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle("Shuffle")
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setArtworkUri("android.resource://${context.packageName}/drawable/shuffle".toUri())
            .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
            .build()

        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata)
            .build()
    }

    fun favourites(): MediaItem {
        val extras = Bundle()
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
        )

        val metadata = MediaMetadata.Builder()
            .setTitle("Favourites")
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setArtworkUri("android.resource://be.bendardenne.jellyfin.aaos/drawable/star_filled".toUri())
            .setExtras(extras)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
            .build()

        return MediaItem.Builder()
            .setMediaId(FAVOURITES)
            .setMediaMetadata(metadata)
            .build()
    }

    fun playlists(): MediaItem {
        val extras = Bundle()
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )

        val metadata = MediaMetadata.Builder()
            .setTitle("Playlists")
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setArtworkUri("android.resource://be.bendardenne.jellyfin.aaos/drawable/playlists".toUri())
            .setExtras(extras)
            .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
            .build()

        return MediaItem.Builder()
            .setMediaId(PLAYLISTS)
            .setMediaMetadata(metadata)
            .build()
    }

    private fun forArtist(item: BaseItemDto, group: String? = null): MediaItem {
        val extras = Bundle()
        if (group != null) {
            extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        }

        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )
        extras.putInt(
            MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
            MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        )

        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setAlbumArtist(item.albumArtist)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setArtworkUri(artUri(item.id))
            .setMediaType(MediaMetadata.MEDIA_TYPE_ARTIST)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(item.id.toString())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun forAlbum(item: BaseItemDto, group: String? = null): MediaItem {
        val extras = Bundle()
        if (group != null) {
            extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        }

        val preferenceIsExpand = PreferenceManager
            .getDefaultSharedPreferences(context)
            .getString(PREF_ALBUM_BEHAVIOUR, PLAY) == EXPAND

        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setAlbumArtist(item.albumArtist)
            .setIsBrowsable(preferenceIsExpand)
            .setIsPlayable(!preferenceIsExpand)
            .setArtworkUri(artUri(item.id))
            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(item.id.toString())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun forPlaylist(item: BaseItemDto, group: String? = null): MediaItem {
        val extras = Bundle()
        if (group != null) {
            extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setArtworkUri(artUri(item.id))
            .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(item.id.toString())
            .setMediaMetadata(metadata)
            .build()
    }

    private fun forTrack(
        item: BaseItemDto,
        group: String? = null,
        parent: String? = null
    ): MediaItem {
        // Use the album ID for album art, if present.
        // This way, all tracks in an album have the same URI, which saves some downloads.
        // It probably makes sense most of the time, unless someone uses different images for
        // tracks within the same album, which seems weird.
        val artUrl = artUri(item.albumId ?: item.id)

        val preferenceBitrate = PreferenceManager
            .getDefaultSharedPreferences(context)
            .getString(PREF_BITRATE, DIRECT_STREAM)!!

        val bitrate = if (preferenceBitrate == DIRECT_STREAM) null else preferenceBitrate.toInt()

        // Nice-to-have: it would be nice to force transcoding when the codec is not supported
        //  (eg ALAC).
        //  This would require that we know the codec upfront. we currently don't have access to
        //  it because our BaseItemDtos are mostly fetched via getItemChildren, which queries the
        //  /Items endpoint, which does not include the codec (mediaSources/mediaStreams) in its
        //  response.

        // When a file is not in this list of containers, it will always be transcoded.
        // This list are containers that I tested.
        val allowedContainers = listOf("flac", "mp3", "m4a", "aac", "ogg")
        val audioStream =
            jellyfinApi.universalAudioApi.getUniversalAudioStreamUrl(
                item.id,
                container = allowedContainers,
                audioBitRate = bitrate,
                maxStreamingBitrate = bitrate,
                transcodingContainer = "mp3",
                audioCodec = "mp3",
            )

        val extras = Bundle()
        if (group != null) {
            extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, group)
        }

        if (parent != null) {
            extras.putString(PARENT_KEY, parent)
        }

        val metadata = MediaMetadata.Builder()
            .setTitle(item.name)
            .setAlbumArtist(item.albumArtist)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setArtworkUri(artUrl)
            .setUserRating(HeartRating(item.userData?.isFavorite == true))
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setDurationMs(item.runTimeTicks?.div(10_000))
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(item.id.toString())
            .setMediaMetadata(metadata)
            .setUri(audioStream)
            .build()
    }

    private fun artUri(id: UUID): Uri {
        val artUrl = ImageApi(jellyfinApi).getItemImageUrl(
            id,
            ImageType.PRIMARY,
            quality = 90,
            maxWidth = artSize,
            maxHeight = artSize,
        )
        val localUrl = AlbumArtContentProvider.mapUri(artUrl.toUri())
        return localUrl
    }


    fun create(
        baseItemDto: BaseItemDto,
        group: String? = null,
        parent: String? = null
    ): MediaItem {
        return when (baseItemDto.type) {
            BaseItemKind.MUSIC_ARTIST -> forArtist(baseItemDto, group)
            BaseItemKind.MUSIC_ALBUM -> forAlbum(baseItemDto, group)
            BaseItemKind.PLAYLIST -> forPlaylist(baseItemDto, group)
            BaseItemKind.AUDIO -> forTrack(baseItemDto, group, parent)
            BaseItemKind.MUSIC_GENRE -> forGenre(baseItemDto)
            else -> throw UnsupportedOperationException("Can't create mediaItem for ${baseItemDto.type}")
        }
    }
}