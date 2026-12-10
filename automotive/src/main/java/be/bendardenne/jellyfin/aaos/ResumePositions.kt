package be.bendardenne.jellyfin.aaos

import androidx.media3.common.MediaItem
import java.util.concurrent.ConcurrentHashMap

/** Latest known position of spoken items in this session, which can be newer than the item cache. */
class ResumePositions {
    private val positions = ConcurrentHashMap<String, Long>()

    fun record(mediaId: String, positionMs: Long, durationMs: Long?) {
        positions[mediaId] = if (ResumePolicy.isFinished(positionMs, durationMs)) 0L else positionMs
    }

    fun known(mediaId: String): Long? = positions[mediaId]

    fun positionFor(item: MediaItem): Long = known(item.mediaId) ?: Resumable.resumePositionMs(item)
}
