package be.bendardenne.jellyfin.aaos.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookRootTest {

    @Test
    fun rootIsBelowTheLibrary() {
        assertEquals("book", pickBookRoot(listOf("disc", "book", "lib", "root"), "lib"))
    }

    @Test
    fun itemDirectlyInTheLibraryHasNoRoot() {
        assertNull(pickBookRoot(listOf("lib", "root"), "lib"))
    }

    @Test
    fun unknownLibraryHasNoRoot() {
        assertNull(pickBookRoot(listOf("book", "other"), "lib"))
    }
}
