package be.bendardenne.jellyfin.aaos

import org.junit.Assert.assertEquals
import org.junit.Test

class QueueOrderTest {

    // Newest first, like the folder listing.
    private val episodes = listOf("e5", "e4", "e3", "e2", "e1")

    @Test
    fun newestPlaysTappedThenNewerOldestFirst() {
        assertEquals(listOf("e3", "e4", "e5"), QueueOrder.newest(episodes, 2) { false })
    }

    @Test
    fun newestSkipsPlayedNewerEpisodes() {
        assertEquals(listOf("e3", "e5"), QueueOrder.newest(episodes, 2) { it == "e4" })
    }

    @Test
    fun newestAlwaysPlaysTappedEvenWhenPlayed() {
        assertEquals(listOf("e3", "e5"), QueueOrder.newest(episodes, 2) { it == "e4" || it == "e3" })
    }

    @Test
    fun newestIsCapped() {
        val many = (BOOK_QUEUE_MAX + 50 downTo 0).toList()
        assertEquals(BOOK_QUEUE_MAX, QueueOrder.newest(many, many.size - 1) { false }.size)
    }

    @Test
    fun newestOfTheLatestIsAlone() {
        assertEquals(listOf("e5"), QueueOrder.newest(episodes, 0) { false })
    }

    @Test
    fun orderedStartsAtTapped() {
        assertEquals(listOf("c", "d"), QueueOrder.ordered(listOf("a", "b", "c", "d"), 2))
    }

    @Test
    fun orderedIsCapped() {
        val flat = (0 until 500).toList()
        val queue = QueueOrder.ordered(flat, 100)
        assertEquals(BOOK_QUEUE_MAX, queue.size)
        assertEquals(100, queue.first())
        assertEquals(399, queue.last())
    }
}
