package be.bendardenne.jellyfin.aaos

import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.api.MediaTree

const val PROGRESS_INTERVAL_MS = 15_000L
const val SEEK_DEBOUNCE_MS = 2_000L

class ProgressSchedule(
    private val intervalMs: Long = PROGRESS_INTERVAL_MS,
    private val seekDebounceMs: Long = SEEK_DEBOUNCE_MS
) {
    private var lastReportMs = 0L
    private var seekMs: Long? = null

    fun onReported(nowMs: Long) {
        lastReportMs = nowMs
        seekMs = null
    }

    fun onSeek(nowMs: Long) {
        seekMs = nowMs
    }

    fun onTick(nowMs: Long, isPlaying: Boolean): Boolean {
        val seekDue = seekMs?.let { nowMs - it >= seekDebounceMs } ?: false
        return seekDue || (isPlaying && nowMs - lastReportMs >= intervalMs)
    }
}

class PlaybackReporter(private val treeProvider: () -> MediaTree) {
    private val schedule = ProgressSchedule()
    private var currentPlaybackTime: Long = 0
    private var currentTrack: MediaItem? = null

    fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            schedule.onReported(SystemClock.elapsedRealtime())
            SuspendToFutureAdapter.launchFuture { onTransition(player) }
        } else if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
            && player.playbackState == Player.STATE_ENDED
        ) {
            onEnded(player)
        } else if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
            reportProgress(player)
        }
    }

    fun onSeek() = schedule.onSeek(SystemClock.elapsedRealtime())

    fun onTick(player: Player) {
        if (player.playbackState == Player.STATE_READY) {
            currentPlaybackTime = player.currentPosition
            currentTrack = player.currentMediaItem
        }
        if (schedule.onTick(SystemClock.elapsedRealtime(), player.isPlaying)) {
            reportProgress(player)
        }
    }

    private fun reportProgress(player: Player) {
        val item = player.currentMediaItem ?: return
        if (player.playbackState != Player.STATE_READY && player.playbackState != Player.STATE_BUFFERING) return
        val positionMs = player.currentPosition
        val isPaused = !player.playWhenReady
        schedule.onReported(SystemClock.elapsedRealtime())
        SuspendToFutureAdapter.launchFuture {
            treeProvider().reportPlaybackProgress(item, positionMs, isPaused)
        }
    }

    private fun onEnded(player: Player) {
        val item = currentTrack ?: return
        val positionMs = player.currentPosition
        currentTrack = null
        SuspendToFutureAdapter.launchFuture {
            Log.i(LOG_MARKER, "Reporting playback stopped: $positionMs")
            treeProvider().reportPlaybackStopped(item, positionMs)
        }
    }

    private suspend fun onTransition(player: Player) {
        val exoPlayer = player as ExoPlayer
        val mediaTree = treeProvider()

        if (currentTrack != null) {
            Log.i(LOG_MARKER, "Reporting playback stopped: ${currentPlaybackTime}")
            mediaTree.reportPlaybackStopped(currentTrack!!, currentPlaybackTime)
        }

        if (player.currentMediaItem != null) {
            val format = exoPlayer.audioFormat
            val formatString = "${format?.containerMimeType} at ${format?.averageBitrate} bps"

            Log.i(
                LOG_MARKER,
                "Playing $formatString: ${exoPlayer.currentMediaItem?.localConfiguration?.uri}"
            )
            mediaTree.reportPlaybackStart(player.currentMediaItem!!)
        }
    }

    fun reset() {
        currentTrack = null
        currentPlaybackTime = 0
    }
}
