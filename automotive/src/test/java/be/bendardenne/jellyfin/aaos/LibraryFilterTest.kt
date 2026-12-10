package be.bendardenne.jellyfin.aaos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterTest {
    @Test
    fun keyIsPrefixedWithTheLibraryId() {
        assertEquals("library_enabled_abc", libraryEnabledKey("abc"))
    }

    @Test
    fun nothingIsDisabledByDefault() {
        assertTrue(disabledLibraryIds(emptyMap<String, Any>()).isEmpty())
    }

    @Test
    fun onlySwitchedOffLibrariesAreDisabled() {
        val prefs = mapOf(
            "library_enabled_a" to false,
            "library_enabled_b" to true,
            "bitrate" to false,
            "album_behaviour" to "Play"
        )
        assertEquals(setOf("a"), disabledLibraryIds(prefs))
    }
}
