package be.bendardenne.jellyfin.aaos

const val BOOK_QUEUE_MAX = 300

object QueueOrder {

    /** The tapped episode, then the newer unplayed ones oldest first, at most [BOOK_QUEUE_MAX]. [children] is newest first. */
    fun <T> newest(children: List<T>, tapped: Int, isPlayed: (T) -> Boolean): List<T> =
        (listOf(children[tapped]) + children.subList(0, tapped).filterNot(isPlayed).asReversed())
            .take(BOOK_QUEUE_MAX)

    fun <T> ordered(flat: List<T>, tapped: Int): List<T> = flat.drop(tapped).take(BOOK_QUEUE_MAX)
}
