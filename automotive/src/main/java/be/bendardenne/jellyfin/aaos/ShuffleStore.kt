package be.bendardenne.jellyfin.aaos

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.preference.PreferenceManager

/**
 * Saves shuffle mode and the shuffled order next to the saved queue, so a resumed queue carries
 * on in the same order (a fresh random order would skip or repeat tracks).
 */
@OptIn(UnstableApi::class)
object ShuffleStore {
    const val ENABLED_PREF = "playlistShuffle"
    const val ORDER_PREF = "playlistShuffleOrder"

    fun save(context: Context, player: ExoPlayer) {
        val order = player.shuffleOrder
        val indices = generateSequence(order.firstIndex.takeIf { it != C.INDEX_UNSET }) {
            order.getNextIndex(it).takeIf { next -> next != C.INDEX_UNSET }
        }
        PreferenceManager.getDefaultSharedPreferences(context).edit {
            putBoolean(ENABLED_PREF, player.shuffleModeEnabled)
            putString(ORDER_PREF, indices.joinToString(","))
        }
    }

    /** Call when restoring a saved queue of [size] items; applies once the player has loaded it. */
    fun restoreWhenLoaded(context: Context, player: ExoPlayer, size: Int, onRestored: () -> Unit) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val enabled = prefs.getBoolean(ENABLED_PREF, false)
        val order = prefs.getString(ORDER_PREF, "")!!.split(",").mapNotNull { it.toIntOrNull() }
        val valid = order.size == size && order.sorted() == (0 until size).toList()

        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason != Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) return
                // One shot: the next queue change is the resumed queue (or something replaced it).
                player.removeListener(this)
                if (timeline.windowCount != size) return
                if (valid) player.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
                player.shuffleModeEnabled = enabled
                onRestored()
            }
        })
    }
}
