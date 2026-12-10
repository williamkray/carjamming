package be.bendardenne.jellyfin.aaos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResumePositionsTest {

    @Test
    fun unknownItemHasNoPosition() {
        assertNull(ResumePositions().known("a"))
    }

    @Test
    fun keepsTheLatestPosition() {
        val positions = ResumePositions()
        positions.record("a", 10_000L, 600_000L)
        positions.record("a", 20_000L, 600_000L)
        assertEquals(20_000L, positions.known("a"))
    }

    @Test
    fun finishedItemsResetToZero() {
        val positions = ResumePositions()
        positions.record("a", 590_000L, 600_000L)
        assertEquals(0L, positions.known("a"))
    }

    @Test
    fun resetByRecordingZero() {
        val positions = ResumePositions()
        positions.record("a", 10_000L, null)
        positions.record("a", 0, null)
        assertEquals(0L, positions.known("a"))
    }
}
