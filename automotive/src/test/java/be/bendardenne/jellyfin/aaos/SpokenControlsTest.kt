package be.bendardenne.jellyfin.aaos

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenControlsTest {

    @Test
    fun backSkips15Seconds() {
        assertEquals(45_000L, SpokenControls.back(60_000))
    }

    @Test
    fun backClampsAtStart() {
        assertEquals(0L, SpokenControls.back(10_000))
    }

    @Test
    fun forwardSkips30Seconds() {
        assertEquals(90_000L, SpokenControls.forward(60_000, 600_000))
    }

    @Test
    fun forwardClampsAtDuration() {
        assertEquals(600_000L, SpokenControls.forward(590_000, 600_000))
    }

    @Test
    fun forwardWithUnknownDuration() {
        assertEquals(90_000L, SpokenControls.forward(60_000, C.TIME_UNSET))
    }
}
