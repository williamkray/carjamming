package be.bendardenne.jellyfin.aaos

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import okhttp3.OkHttpClient

/** Public builds collect no telemetry; the telemetry flavor has the Datadog RUM implementation. */
object Telemetry {
    fun init(app: Application) {}

    fun instrument(builder: OkHttpClient.Builder): OkHttpClient.Builder = builder

    @OptIn(UnstableApi::class)
    fun httpDataSourceFactory(
        userAgent: String,
        headers: Map<String, String> = emptyMap(),
    ): HttpDataSource.Factory =
        DefaultHttpDataSource.Factory().setUserAgent(userAgent).setDefaultRequestProperties(headers)

    fun error(message: String, throwable: Throwable?, attributes: Map<String, Any?> = emptyMap()) {}

    fun setServer(url: String?, type: String?) {}
}
