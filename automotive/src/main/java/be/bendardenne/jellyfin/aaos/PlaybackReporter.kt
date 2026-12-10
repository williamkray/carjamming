package be.bendardenne.jellyfin.aaos

import android.os.SystemClock
import android.util.Log
import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.api.MediaTree

const val PROGRESS_INTERVAL_MS = 15_000L
const val SEEK_DEBOUNCE_MS = 2_000L
const val SEEK_FAILED_MARGIN_MS = 10_000L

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

class PlaybackReporter(
    private val positions: ResumePositions,
    private val treeProvider: () -> MediaTree,
    private val onResumeChanged: () -> Unit,
    private val onMarkedPlayed: () -> Unit
) {
    private val schedule = ProgressSchedule()
    private var currentPlaybackTime: Long = 0
    private var currentTrack: MediaItem? = null

    // A failed seek leaves the player near 0, which would overwrite the server's resume point.
    private var intendedStartMs = 0L
    private var startChecked = true
    private var suppressed = false

    fun onEvents(player: Player, events: Player.Events) {
        checkStart(player)
        if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            schedule.onReported(SystemClock.elapsedRealtime())
            val skipStop = suppressed
            beginGuard(player)
            SuspendToFutureAdapter.launchFuture { onTransition(player, skipStop) }
        } else if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
            && player.playbackState == Player.STATE_ENDED
        ) {
            onEnded(player)
        } else if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED)) {
            reportProgress(player)
        }
    }

    val isSuppressed get() = suppressed

    // The player's position here is the start that was requested, if there was one.
    private fun beginGuard(player: Player) {
        suppressed = false
        val requested = player.currentPosition.takeIf { it > 0 } ?: C.TIME_UNSET
        val start = player.currentMediaItem?.let { ResumePolicy.startPositionMs(it, requested, positions) }
        intendedStartMs = if (start == null || start == C.TIME_UNSET) 0 else start
        startChecked = intendedStartMs <= 0
    }

    private fun checkStart(player: Player) {
        if (startChecked || player.playbackState != Player.STATE_READY) return
        startChecked = true
        if (!player.isCurrentMediaItemSeekable ||
            player.currentPosition < intendedStartMs - SEEK_FAILED_MARGIN_MS
        ) {
            suppressed = true
            Log.w(
                LOG_MARKER,
                "Cannot resume at $intendedStartMs, not reporting progress for this item"
            )
        }
    }

    fun markPlayed(item: MediaItem) {
        suppressed = true
        SuspendToFutureAdapter.launchFuture {
            val tree = treeProvider()
            tree.reportPlaybackStopped(item, 0)
            tree.markPlayed(item)
            onResumeChanged()
            onMarkedPlayed()
        }
    }

    fun onSeek() = schedule.onSeek(SystemClock.elapsedRealtime())

    fun onTick(player: Player) {
        checkStart(player)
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
        if (suppressed) return
        if (player.playbackState != Player.STATE_READY && player.playbackState != Player.STATE_BUFFERING) return
        val positionMs = player.currentPosition
        val isPaused = !player.playWhenReady
        schedule.onReported(SystemClock.elapsedRealtime())
        SuspendToFutureAdapter.launchFuture {
            treeProvider().reportPlaybackProgress(item, positionMs, isPaused)
            if (isPaused) notifyIfResumable(item)
        }
    }

    private fun onEnded(player: Player) {
        val item = currentTrack ?: return
        val positionMs = player.currentPosition
        currentTrack = null
        if (suppressed) return
        SuspendToFutureAdapter.launchFuture {
            Log.i(LOG_MARKER, "Reporting playback stopped: $positionMs")
            treeProvider().reportPlaybackStopped(item, positionMs)
            notifyIfResumable(item)
        }
    }

    private suspend fun onTransition(player: Player, skipStop: Boolean) {
        val exoPlayer = player as ExoPlayer
        val mediaTree = treeProvider()

        if (currentTrack != null && !skipStop) {
            Log.i(LOG_MARKER, "Reporting playback stopped: ${currentPlaybackTime}")
            mediaTree.reportPlaybackStopped(currentTrack!!, currentPlaybackTime)
            notifyIfResumable(currentTrack!!)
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

    private fun notifyIfResumable(item: MediaItem) {
        if (Resumable.isResumable(item)) onResumeChanged()
    }

    fun reset() {
        currentTrack = null
        currentPlaybackTime = 0
    }
}
