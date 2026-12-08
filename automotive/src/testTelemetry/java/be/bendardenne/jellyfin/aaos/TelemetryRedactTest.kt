package be.bendardenne.jellyfin.aaos

import org.junit.Assert.assertEquals
import org.junit.Test

class TelemetryRedactTest {
    @Test
    fun redactsJellyfinSecrets() {
        assertEquals(
            "/Audio/1/stream?api_key=[redacted]&static=true",
            Telemetry.redact("/Audio/1/stream?api_key=abc123&static=true")
        )
        assertEquals(
            "GET /QuickConnect/Connect?secret=[redacted]",
            Telemetry.redact("GET /QuickConnect/Connect?secret=deadbeef")
        )
        assertEquals("x?ApiKey=[redacted]", Telemetry.redact("x?ApiKey=k"))
        assertEquals("x?access_token=[redacted]&y=1", Telemetry.redact("x?access_token=k&y=1"))
    }

    @Test
    fun redactsSubsonicAuthParameters() {
        assertEquals(
            "https://h/rest/ping?u=[redacted]&t=[redacted]&s=[redacted]&v=1.16.1&c=app",
            Telemetry.redact("https://h/rest/ping?u=bob&t=0123abcd&s=salt&v=1.16.1&c=app")
        )
        assertEquals(
            "https://h/rest/ping?p=[redacted]&pw=[redacted]&password=[redacted]",
            Telemetry.redact("https://h/rest/ping?p=enc:70&pw=a&password=b")
        )
    }

    @Test
    fun redactsUrlsInKtorTimeoutMessages() {
        assertEquals(
            "Request timeout has expired [url=https://h/rest/getAlbum?u=[redacted]&t=[redacted]&s=[redacted]&v=1.16.1, request_timeout=10000 ms]",
            Telemetry.redact(
                "Request timeout has expired [url=https://h/rest/getAlbum?u=x&t=abc&s=def&v=1.16.1, request_timeout=10000 ms]"
            )
        )
    }

    @Test
    fun leavesOtherParametersAlone() {
        val url = "https://h/rest/getAlbumList2?type=newest&list=1&format=json&size=5&test=1&id=al-1"
        assertEquals(url, Telemetry.redact(url))
        assertEquals("secret= in prose, not a URL param", Telemetry.redact("secret= in prose, not a URL param"))
    }
}
