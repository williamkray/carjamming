package be.bendardenne.jellyfin.aaos.api

import androidx.media3.common.MediaItem
import androidx.media3.common.Rating

interface MediaTree {
    suspend fun getItem(id: String): MediaItem
    suspend fun getChildren(id: String): List<MediaItem>
    suspend fun search(query: String): List<MediaItem>
    suspend fun setRating(mediaId: String, rating: Rating)
    suspend fun reportPlaybackStart(mediaItem: MediaItem)
    suspend fun reportPlaybackStopped(mediaItem: MediaItem, positionMs: Long)
    /** Returns [items] with streams that the server can't play as is switched to HLS transcodes. */
    suspend fun withPlayableStreams(items: List<MediaItem>): List<MediaItem>
    fun evictCache()
    fun onLogin()
}
