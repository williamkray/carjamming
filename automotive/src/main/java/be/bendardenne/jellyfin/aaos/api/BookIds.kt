package be.bendardenne.jellyfin.aaos.api

import be.bendardenne.jellyfin.aaos.LibraryMode

const val BOOK_FOLDER_PREFIX = "BOOK_FOLDER:"
const val BOOK_QUEUE_PREFIX = "BOOK_QUEUE:"

/** A folder inside a Books tab. [rootId] is the book or show, the library's direct child. */
data class BookFolderId(val mode: LibraryMode, val rootId: String, val folderId: String) {
    val mediaId get() = "$BOOK_FOLDER_PREFIX${mode.key}:$rootId:$folderId"
}

fun parseBookFolder(id: String): BookFolderId? {
    if (!id.startsWith(BOOK_FOLDER_PREFIX)) return null
    val parts = id.removePrefix(BOOK_FOLDER_PREFIX).split(':')
    val mode = LibraryMode.entries.find { it.key == parts[0] }
    return if (parts.size == 3 && mode != null) BookFolderId(mode, parts[1], parts[2]) else null
}

fun bookQueueId(rootId: String) = "$BOOK_QUEUE_PREFIX$rootId"

data class BookContext(val mode: LibraryMode, val rootId: String?, val parentName: String?)
