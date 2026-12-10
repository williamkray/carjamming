package be.bendardenne.jellyfin.aaos

import androidx.media3.session.CommandButton
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackSpeedTest {

    @Test
    fun stepsCycleAndWrap() {
        assertEquals(1.2f, PlaybackSpeed.next(1f))
        assertEquals(1.5f, PlaybackSpeed.next(1.2f))
        assertEquals(2f, PlaybackSpeed.next(1.5f))
        assertEquals(1f, PlaybackSpeed.next(2f))
    }

    @Test
    fun offStepSnapsToNearest() {
        assertEquals(1.5f, PlaybackSpeed.next(1.25f))
        assertEquals(1.2f, PlaybackSpeed.next(0.9f))
        assertEquals(1f, PlaybackSpeed.next(3f))
    }

    @Test
    fun iconMatchesStep() {
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_0, PlaybackSpeed.icon(1f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_2, PlaybackSpeed.icon(1.2f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_1_5, PlaybackSpeed.icon(1.5f))
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED_2_0, PlaybackSpeed.icon(2f))
    }

    @Test
    fun iconFallsBackForOtherSpeeds() {
        assertEquals(CommandButton.ICON_PLAYBACK_SPEED, PlaybackSpeed.icon(1.25f))
    }

    @Test
    fun labels() {
        assertEquals("Speed 1×", PlaybackSpeed.label(1f))
        assertEquals("Speed 1.5×", PlaybackSpeed.label(1.5f))
        assertEquals("Speed 2×", PlaybackSpeed.label(2f))
    }
}
