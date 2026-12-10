package be.bendardenne.jellyfin.aaos.voice

import be.bendardenne.jellyfin.aaos.LibraryMode

object SpokenMode {

    /** How to play a Books library: its tabs first, then the request's hint, then its name. */
    fun resolve(tabModes: List<LibraryMode>, hint: LibraryMode?, libraryName: String?): LibraryMode = when {
        tabModes.size == 1 -> tabModes[0]
        hint != null && hint in tabModes -> hint
        tabModes.isNotEmpty() -> tabModes[0]
        hint != null -> hint
        libraryName?.contains("podcast", ignoreCase = true) == true -> LibraryMode.NEWEST
        else -> LibraryMode.ORDERED
    }
}
