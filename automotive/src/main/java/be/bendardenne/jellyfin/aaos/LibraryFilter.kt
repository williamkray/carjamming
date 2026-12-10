package be.bendardenne.jellyfin.aaos

const val PREF_LIBRARY_ENABLED_PREFIX = "library_enabled_"

fun libraryEnabledKey(libraryId: String) = PREF_LIBRARY_ENABLED_PREFIX + libraryId

/** The ids of the libraries switched off in [prefs], a preferences dump. */
fun disabledLibraryIds(prefs: Map<String, *>): Set<String> =
    prefs.filter { (key, value) -> key.startsWith(PREF_LIBRARY_ENABLED_PREFIX) && value == false }
        .keys
        .map { it.removePrefix(PREF_LIBRARY_ENABLED_PREFIX) }
        .toSet()
