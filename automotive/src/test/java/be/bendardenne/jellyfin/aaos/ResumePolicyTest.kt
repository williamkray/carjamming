package be.bendardenne.jellyfin.aaos

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumePolicyTest {

    private val hour = 3_600_000L

    @Test
    fun finishedWithinThirtySecondsOfTheEnd() {
        assertTrue(ResumePolicy.isFinished(10 * 60_000L - 30_000L, 10 * 60_000L))
        assertFalse(ResumePolicy.isFinished(10 * 60_000L - 31_000L, 10 * 60_000L))
    }

    @Test
    fun finishedScalesWithLongItems() {
        // 2% of 10 hours is 12 minutes.
        assertTrue(ResumePolicy.isFinished(10 * hour - 700_000L, 10 * hour))
        assertFalse(ResumePolicy.isFinished(10 * hour - 800_000L, 10 * hour))
    }

    @Test
    fun unknownDurationIsNeverFinished() {
        assertFalse(ResumePolicy.isFinished(5_000L, null))
    }

    @Test
    fun startsAtTheKnownPosition() {
        assertEquals(120_000L, ResumePolicy.startPositionMs(C.TIME_UNSET, 120_000L, hour, false))
        assertEquals(120_000L, ResumePolicy.startPositionMs(0L, 120_000L, hour, false))
    }

    @Test
    fun explicitRequestWins() {
        assertEquals(5_000L, ResumePolicy.startPositionMs(5_000L, 120_000L, hour, false))
    }

    @Test
    fun playedFinishedOrUnknownStartAtZero() {
        assertEquals(C.TIME_UNSET, ResumePolicy.startPositionMs(C.TIME_UNSET, 120_000L, hour, true))
        assertEquals(C.TIME_UNSET, ResumePolicy.startPositionMs(C.TIME_UNSET, hour - 10_000L, hour, false))
        assertEquals(C.TIME_UNSET, ResumePolicy.startPositionMs(C.TIME_UNSET, 0L, hour, false))
    }

    @Test
    fun serverWinsOnlyWhenMoreThanFiveSecondsAhead() {
        assertEquals(100_000L, ResumePolicy.restorePositionMs(100_000L, 105_000L))
        assertEquals(106_000L, ResumePolicy.restorePositionMs(100_000L, 106_000L))
        assertEquals(100_000L, ResumePolicy.restorePositionMs(100_000L, 50_000L))
    }

    @Test
    fun unsetIndexStartsAtTheFirstItemWhenItResumes() {
        assertEquals(0, ResumePolicy.startIndex(C.INDEX_UNSET, true))
        assertEquals(C.INDEX_UNSET, ResumePolicy.startIndex(C.INDEX_UNSET, false))
        assertEquals(3, ResumePolicy.startIndex(3, true))
    }
}
