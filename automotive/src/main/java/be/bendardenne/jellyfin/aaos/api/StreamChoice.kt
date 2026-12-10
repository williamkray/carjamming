package be.bendardenne.jellyfin.aaos.api

/** Mirrors Jellyfin's universal audio endpoint: whether it would stream a file as is. */
object StreamChoice {
    /** Containers that have been tested for direct play. Anything else is transcoded. */
    val DIRECT_CONTAINERS = listOf("flac", "mp3", "m4a", "aac", "ogg")

    /** The bitrate Jellyfin assumes for a source that doesn't report one. */
    const val UNKNOWN_BITRATE = 40_000_000

    private const val DEFAULT_BITRATE = 256_000

    /** [container] may be a comma-separated list, e.g. "mov,mp4,m4a,3gp,3g2,mj2". */
    fun directPlays(container: String?, bitrate: Int?, maxBitrate: Int?): Boolean {
        val containerFits = container?.split(',')?.any { it in DIRECT_CONTAINERS } == true
        return containerFits && (maxBitrate == null || (bitrate ?: UNKNOWN_BITRATE) <= maxBitrate)
    }

    /** The AAC target: the app cap if any, never above the source bitrate, 256 kbps by default. */
    fun fallbackBitrate(appCap: Int?, sourceBitrate: Int?): Int =
        minOf(appCap ?: DEFAULT_BITRATE, sourceBitrate ?: DEFAULT_BITRATE)
}
