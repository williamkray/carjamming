package be.bendardenne.jellyfin.aaos.settings

import be.bendardenne.jellyfin.aaos.LibraryMode
import be.bendardenne.jellyfin.aaos.LibraryTab
import be.bendardenne.jellyfin.aaos.api.LibraryInfo
import be.bendardenne.jellyfin.aaos.parseLibraryTab

/** Entry names with a `%s` for the library name. */
data class TabEntryNames(
    val offline: String,
    val notFound: String
)

object TabEntries {

    /** The picker's (entries, values): the fixed tabs, then the libraries, then the saved library if it is missing. */
    fun build(
        fixedEntries: List<String>,
        fixedValues: List<String>,
        libraries: LibrariesState,
        savedValue: String?,
        savedLabel: String?,
        names: TabEntryNames
    ): Pair<List<String>, List<String>> {
        val entries = fixedEntries.toMutableList()
        val values = fixedValues.toMutableList()

        if (libraries is LibrariesState.Loaded) {
            libraries.libraries.forEach { library ->
                entries.add(library.name)
                values.add(LibraryTab(library.id, LibraryMode.ALBUMS).prefValue)
            }
        }

        if (savedValue != null && parseLibraryTab(savedValue) != null && savedValue !in values) {
            val template = if (libraries is LibrariesState.Loaded) names.notFound else names.offline
            entries.add(template.format(savedLabel ?: savedValue))
            values.add(savedValue)
        }

        return entries to values
    }
}
