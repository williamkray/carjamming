package be.bendardenne.jellyfin.aaos

/** How much of an episode or chapter has been played. [fraction] is only set when partly played. */
data class Completion(val status: Status, val fraction: Double? = null) {

    enum class Status { NOT_PLAYED, PARTIALLY_PLAYED, FULLY_PLAYED }

    companion object {
        fun of(played: Boolean, resumeMs: Long, durationMs: Long?): Completion = when {
            played -> Completion(Status.FULLY_PLAYED)
            resumeMs > 0 -> Completion(
                Status.PARTIALLY_PLAYED,
                durationMs?.takeIf { it > 0 }?.let { (resumeMs.toDouble() / it).coerceIn(0.0, 1.0) }
            )
            else -> Completion(Status.NOT_PLAYED)
        }
    }
}
