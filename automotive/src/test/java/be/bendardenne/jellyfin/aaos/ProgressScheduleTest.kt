package be.bendardenne.jellyfin.aaos

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressScheduleTest {
    private fun schedule() = ProgressSchedule(intervalMs = 15_000, seekDebounceMs = 2_000)

    @Test
    fun reportsEveryIntervalWhilePlaying() {
        val s = schedule()
        s.onReported(0)
        assertFalse(s.onTick(14_999, isPlaying = true))
        assertTrue(s.onTick(15_000, isPlaying = true))
        s.onReported(15_000)
        assertFalse(s.onTick(29_999, isPlaying = true))
        assertTrue(s.onTick(30_000, isPlaying = true))
    }

    @Test
    fun immediateReportRestartsTheInterval() {
        val s = schedule()
        s.onReported(0)
        s.onReported(10_000)
        assertFalse(s.onTick(15_000, isPlaying = true))
        assertTrue(s.onTick(25_000, isPlaying = true))
    }

    @Test
    fun noPeriodicReportsWhileNotPlaying() {
        val s = schedule()
        s.onReported(0)
        assertFalse(s.onTick(60_000, isPlaying = false))
    }

    @Test
    fun seekIsDebouncedAndReportedEvenWhenPaused() {
        val s = schedule()
        s.onReported(0)
        s.onSeek(1_000)
        assertFalse(s.onTick(2_999, isPlaying = false))
        s.onSeek(2_500)
        assertFalse(s.onTick(4_499, isPlaying = false))
        assertTrue(s.onTick(4_500, isPlaying = false))
        s.onReported(4_500)
        assertFalse(s.onTick(5_000, isPlaying = false))
    }
}
