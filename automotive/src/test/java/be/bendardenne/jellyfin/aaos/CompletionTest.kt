package be.bendardenne.jellyfin.aaos

import be.bendardenne.jellyfin.aaos.Completion.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CompletionTest {

    @Test
    fun playedIsFullyPlayed() {
        assertEquals(Status.FULLY_PLAYED, Completion.of(true, 5_000, 10_000).status)
        assertNull(Completion.of(true, 5_000, 10_000).fraction)
    }

    @Test
    fun resumePositionIsPartiallyPlayed() {
        val completion = Completion.of(false, 2_500, 10_000)
        assertEquals(Status.PARTIALLY_PLAYED, completion.status)
        assertEquals(0.25, completion.fraction!!, 1e-9)
    }

    @Test
    fun fractionIsClamped() {
        assertEquals(1.0, Completion.of(false, 20_000, 10_000).fraction!!, 1e-9)
    }

    @Test
    fun unknownDurationHasNoFraction() {
        assertEquals(Status.PARTIALLY_PLAYED, Completion.of(false, 2_500, null).status)
        assertNull(Completion.of(false, 2_500, null).fraction)
        assertNull(Completion.of(false, 2_500, 0).fraction)
    }

    @Test
    fun otherwiseNotPlayed() {
        assertEquals(Status.NOT_PLAYED, Completion.of(false, 0, 10_000).status)
    }
}
