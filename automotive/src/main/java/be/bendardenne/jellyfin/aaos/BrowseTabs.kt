package be.bendardenne.jellyfin.aaos

import android.content.Context
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ALBUMS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ARTISTS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RECENTLY_PLAYED
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LIBRARY_PREF_PREFIX
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LIBRARY_TAB_PREFIX
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TAB_LABELS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TABS
import java.util.UUID

enum class LibraryMode(val key: String) {
    ALBUMS("albums"),
    NEWEST("newest"),
    ORDERED("ordered")
}

data class LibraryTab(val libraryId: String, val mode: LibraryMode) {
    val mediaId get() = "$LIBRARY_TAB_PREFIX$libraryId:${mode.key}"
    val prefValue get() = "$LIBRARY_PREF_PREFIX$libraryId:${mode.key}"
}

/** Parses a tab preference value (`library:<uuid>:<mode>`) or a media id (`LIBRARY_TAB:<uuid>:<mode>`). */
fun parseLibraryTab(value: String): LibraryTab? {
    val prefix = listOf(LIBRARY_PREF_PREFIX, LIBRARY_TAB_PREFIX).find { value.startsWith(it) } ?: return null
    val parts = value.removePrefix(prefix).split(':')
    if (parts.size != 2 || runCatching { UUID.fromString(parts[0]) }.isFailure) return null
    val mode = LibraryMode.entries.find { it.key == parts[1] } ?: return null
    return LibraryTab(parts[0], mode)
}

/** The root tabs chosen in Settings → Browse tabs. */
object BrowseTabs {

    // Keys are the values of @array/tabViewValues.
    private val TABS = mapOf(
        "latest" to LATEST_ALBUMS,
        "random" to RANDOM_ALBUMS,
        "favourites" to FAVOURITES,
        "playlists" to PLAYLISTS,
        "genres" to GENRES,
        "artists_az" to ARTISTS_AZ,
        "albums_az" to ALBUMS_AZ,
        "recently_played" to RECENTLY_PLAYED,
    )

    // Same as the defaults in preferences.xml.
    private val DEFAULTS = listOf("latest", "random", "favourites", "playlists")

    val ALL_IDS: Collection<String> = TABS.values

    fun selected(context: Context, allowLibraries: Boolean): List<String> {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return resolve(
            PREF_TABS.mapIndexed { i, key -> prefs.getString(key, DEFAULTS[i]) },
            allowLibraries
        )
    }

    /** The name saved with the library tab [mediaId] when it was picked. */
    fun libraryLabel(context: Context, mediaId: String): String? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val i = PREF_TABS.indexOfFirst { parseLibraryTab(prefs.getString(it, "").orEmpty())?.mediaId == mediaId }
        return if (i < 0) null else prefs.getString(PREF_TAB_LABELS[i], null)
    }

    /** Skips None, unknown and repeated tabs; falls back to the defaults if none are left. */
    fun resolve(values: List<String?>, allowLibraries: Boolean): List<String> {
        fun ids(values: List<String?>) = values.mapNotNull { value ->
            TABS[value] ?: value?.let(::parseLibraryTab)?.takeIf { allowLibraries }?.mediaId
        }.distinct()
        return ids(values).ifEmpty { ids(DEFAULTS) }
    }
}
