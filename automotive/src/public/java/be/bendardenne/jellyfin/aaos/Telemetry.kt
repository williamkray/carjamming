package be.bendardenne.jellyfin.aaos

import android.app.Application
import okhttp3.OkHttpClient

/** Public builds collect no telemetry; the telemetry flavor has the Datadog RUM implementation. */
object Telemetry {
    fun init(app: Application) {}

    fun instrument(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder

    fun error(message: String, throwable: Throwable?, attributes: Map<String, Any?> = emptyMap()) {}

    fun setServer(url: String?) {}
}
