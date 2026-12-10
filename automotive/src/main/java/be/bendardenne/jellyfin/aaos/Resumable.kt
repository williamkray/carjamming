package be.bendardenne.jellyfin.aaos

import androidx.media3.common.C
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

object ResumePolicy {
    private const val MIN_REMAINING_MS = 30_000L
    private const val RESTORE_MARGIN_MS = 5_000L

    fun isFinished(positionMs: Long, durationMs: Long?): Boolean {
        if (durationMs == null) return false
        return durationMs - positionMs <= maxOf(MIN_REMAINING_MS, durationMs / 50)
    }

    /** C.TIME_UNSET means start at 0. Only spoken items resume, others keep the requested position. */
    fun startPositionMs(item: MediaItem, requestedMs: Long, known: ResumePositions): Long {
        if (!Resumable.isResumable(item)) return requestedMs
        return startPositionMs(
            requestedMs, known.positionFor(item), item.mediaMetadata.durationMs, Resumable.isPlayed(item)
        )
    }

    fun startPositionMs(requestedMs: Long, knownMs: Long, durationMs: Long?, played: Boolean): Long = when {
        requestedMs != C.TIME_UNSET && requestedMs > 0 -> requestedMs
        played || knownMs <= 0 || isFinished(knownMs, durationMs) -> C.TIME_UNSET
        else -> knownMs
    }

    /** Media3 drops the start position when the index is unset, as in Car Media's playFromMediaId. */
    fun startIndex(requested: Int, firstIsResumable: Boolean): Int =
        if (requested == C.INDEX_UNSET && firstIsResumable) 0 else requested

    fun restorePositionMs(localMs: Long, serverMs: Long): Long =
        if (serverMs > localMs + RESTORE_MARGIN_MS) serverMs else localMs
}
