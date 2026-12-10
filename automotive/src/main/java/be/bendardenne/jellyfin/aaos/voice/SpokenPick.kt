package be.bendardenne.jellyfin.aaos.voice

/** Where "play X" starts in a show or book, from each item's resume position and played flag. */
object SpokenPick {

    /** Episodes newest first: a recent in-progress episode, else the newest unplayed, else the newest. */
    fun showStart(resumeMs: List<Long>, played: List<Boolean>): Int {
        val inProgress = resumeMs.indices.firstOrNull { resumeMs[it] > 0 && !played[it] }
        val newestPlayed = played.indexOf(true).takeIf { it >= 0 } ?: played.size
        if (inProgress != null && inProgress < newestPlayed) return inProgress
        return played.indexOf(false).coerceAtLeast(0)
    }

    /** Chapters in order: the last in-progress one, else the first unplayed after the last played, else the first. */
    fun bookStart(resumeMs: List<Long>, played: List<Boolean>): Int {
        resumeMs.indices.lastOrNull { resumeMs[it] > 0 && !played[it] }?.let { return it }
        val next = played.lastIndexOf(true) + 1
        return if (next in 1..played.lastIndex) next else 0
    }
}
