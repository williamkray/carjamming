package be.bendardenne.jellyfin.aaos.api

import be.bendardenne.jellyfin.aaos.LibraryMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookIdsTest {

    @Test
    fun roundTrip() {
        for (mode in listOf(LibraryMode.NEWEST, LibraryMode.ORDERED)) {
            val id = BookFolderId(mode, "root-id", "folder-id")
            assertEquals(id, parseBookFolder(id.mediaId))
        }
    }

    @Test
    fun format() {
        assertEquals(
            "BOOK_FOLDER:ordered:r:f",
            BookFolderId(LibraryMode.ORDERED, "r", "f").mediaId
        )
        assertEquals("BOOK_QUEUE:r", bookQueueId("r"))
    }

    @Test
    fun rejectsOtherIds() {
        assertNull(parseBookFolder("b92070badbc8266259275f4579b55c53"))
        assertNull(parseBookFolder("BOOK_QUEUE:r"))
        assertNull(parseBookFolder("BOOK_FOLDER:bogus:r:f"))
        assertNull(parseBookFolder("BOOK_FOLDER:newest:r"))
    }
}
