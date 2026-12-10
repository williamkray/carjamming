package be.bendardenne.jellyfin.aaos

import androidx.media3.session.CommandButton
import kotlin.math.abs

/** Speeds offered for spoken items. Each has a button icon. */
object PlaybackSpeed {

    val STEPS = floatArrayOf(1f, 1.2f, 1.5f, 2f)

    private val ICONS = intArrayOf(
        CommandButton.ICON_PLAYBACK_SPEED_1_0,
        CommandButton.ICON_PLAYBACK_SPEED_1_2,
        CommandButton.ICON_PLAYBACK_SPEED_1_5,
        CommandButton.ICON_PLAYBACK_SPEED_2_0,
    )

    private fun nearest(speed: Float): Int = STEPS.indices.minBy { abs(STEPS[it] - speed) }

    fun next(current: Float): Float = STEPS[(nearest(current) + 1) % STEPS.size]

    fun icon(speed: Float): Int =
        STEPS.indices.firstOrNull { abs(STEPS[it] - speed) < 0.01f }?.let { ICONS[it] }
            ?: CommandButton.ICON_PLAYBACK_SPEED

    fun label(speed: Float): String = "Speed ${if (speed % 1f == 0f) speed.toInt() else speed}×"
}
