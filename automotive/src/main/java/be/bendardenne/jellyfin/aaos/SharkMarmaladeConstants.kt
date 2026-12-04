package be.bendardenne.jellyfin.aaos

object SharkMarmaladeConstants {
    const val LOG_MARKER = "SharkMarmalade"

    const val PREF_BITRATE = "bitrate"
    // See arrays.xml
    const val DIRECT_STREAM = "Direct stream"

    const val PREF_TRANSCODE = "transcode"
    // See arrays.xml
    const val TRANSCODE_AAC = "AAC"
    const val TRANSCODE_OPUS = "Opus"

    const val PREF_ALBUM_BEHAVIOUR = "album_behaviour"

    const val EXPAND = "Expand"
    const val PLAY = "Play"

    val PREF_TABS = listOf(
        "tab_1",
        "tab_2",
        "tab_3",
        "tab_4"
    )

    const val TAB_NONE = "none"
    const val TAB_LATEST = "latest"
    const val TAB_RANDOM = "random"
    const val TAB_FAVOURITES = "favourites"
    const val TAB_PLAYLISTS = "playlists"
    const val TAB_ARTISTS_AZ = "artists_az"
    const val TAB_ALBUMS_AZ = "albums_az"
    const val TAB_RECENTLY_PLAYED = "recently_played"
    const val TAB_GENRES = "genres"

    val TAB_DEFAULTS = listOf(
        TAB_LATEST,
        TAB_RANDOM,
        TAB_FAVOURITES,
        TAB_PLAYLISTS
    )
}
