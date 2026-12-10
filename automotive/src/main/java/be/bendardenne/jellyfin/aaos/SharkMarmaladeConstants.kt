package be.bendardenne.jellyfin.aaos

object SharkMarmaladeConstants {
    const val LOG_MARKER = "SharkMarmalade"
    const val USER_AGENT = "SharkMarmalade/${BuildConfig.VERSION_NAME}"

    const val PREF_BITRATE = "bitrate"
    // See arrays.xml
    const val DIRECT_STREAM = "Direct stream"

    const val PREF_TRANSCODE = "transcode"
    // See arrays.xml
    const val TRANSCODE_AAC = "AAC"
    const val TRANSCODE_OPUS = "Opus"

    const val PREF_ALBUM_BEHAVIOUR = "album_behaviour"

    const val PREF_SPOKEN_SPEED = "spoken_playback_speed"

    const val EXPAND = "Expand"
    const val PLAY = "Play"

    val PREF_TABS = listOf("tab_1", "tab_2", "tab_3", "tab_4")
    val PREF_TAB_LABELS = listOf("tab_1_label", "tab_2_label", "tab_3_label", "tab_4_label")

    const val LIBRARY_PREF_PREFIX = "library:"
    const val LIBRARY_TAB_PREFIX = "LIBRARY_TAB:"
}
