package be.bendardenne.jellyfin.aaos

import androidx.media3.common.Player

/** −15 s / +30 s, which replace previous/next while a resumable item plays. */
object SpokenControls {

    private const val BACK_MS = 15_000L
    private const val FORWARD_MS = 30_000L

    val REMOVED_PLAYER_COMMANDS = intArrayOf(
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT,
        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
    )

    fun back(posMs: Long): Long = maxOf(0, posMs - BACK_MS)

    // A negative duration is C.TIME_UNSET: not known yet.
    fun forward(posMs: Long, durMs: Long): Long =
        if (durMs < 0) posMs + FORWARD_MS else minOf(durMs, posMs + FORWARD_MS)
}
