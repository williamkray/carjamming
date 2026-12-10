package be.bendardenne.jellyfin.aaos.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForcesHlsTest {

    @Test
    fun originalDoesNotForceHls() {
        assertFalse(forcesHls(null))
        assertFalse(forcesHls("Off"))
    }

    @Test
    fun aacAndOpusForceHls() {
        assertTrue(forcesHls("AAC"))
        assertTrue(forcesHls("Opus"))
    }
}
