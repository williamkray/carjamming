package be.bendardenne.jellyfin.aaos

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYED
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RESUME_POSITION_MS

object Resumable {

    fun isResumable(mediaType: Int?): Boolean =
        mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE ||
                mediaType == MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER

    fun isResumable(item: MediaItem?): Boolean = isResumable(item?.mediaMetadata?.mediaType)

    fun resumePositionMs(item: MediaItem): Long =
        item.mediaMetadata.extras?.getLong(RESUME_POSITION_MS, 0L) ?: 0L

    fun isPlayed(item: MediaItem): Boolean =
        item.mediaMetadata.extras?.getBoolean(PLAYED, false) ?: false
}
