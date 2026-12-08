package be.bendardenne.jellyfin.aaos

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.datadog.android.Datadog
import com.datadog.android.DatadogSite
import com.datadog.android.core.configuration.Configuration
import com.datadog.android.okhttp.DatadogInterceptor
import com.datadog.android.privacy.TrackingConsent
import com.datadog.android.rum.GlobalRumMonitor
import com.datadog.android.rum.Rum
import com.datadog.android.rum.RumConfiguration
import com.datadog.android.rum.RumErrorSource
import okhttp3.OkHttpClient

/**
 * Datadog RUM for CarJamming builds. Credentials come from datadog.properties at build time;
 * without them every function here does nothing.
 */
object Telemetry {
    private val enabled = BuildConfig.DD_CLIENT_TOKEN.isNotEmpty()

    fun init(app: Application) {
        if (!enabled) return
        val config = Configuration.Builder(BuildConfig.DD_CLIENT_TOKEN, "car", service = "carjamming")
            .useSite(runCatching { DatadogSite.valueOf(BuildConfig.DD_SITE) }.getOrDefault(DatadogSite.US1))
            .apply {
                if (BuildConfig.DD_REMOTE_CONFIG_ID.isNotEmpty()) {
                    setRemoteConfigurationId(BuildConfig.DD_REMOTE_CONFIG_ID)
                }
            }
            .build()
        Datadog.initialize(app, config, TrackingConsent.GRANTED)
        Rum.enable(
            RumConfiguration.Builder(BuildConfig.DD_APPLICATION_ID)
                // Almost everything happens in the media service, with no activity on screen.
                .trackBackgroundEvents(true)
                .trackNonFatalAnrs(true)
                // Never record credentials that end up in request URLs (QuickConnect secrets,
                // api keys in stream URLs, Subsonic auth parameters).
                .setResourceEventMapper { it.apply { resource.url = redact(resource.url) } }
                .setErrorEventMapper {
                    it.apply {
                        error.message = redact(error.message)
                        // RUM builds the stack and causes from the throwable, URLs included.
                        error.stack = error.stack?.let(::redact)
                        error.handlingStack = error.handlingStack?.let(::redact)
                        error.causes?.forEach { c ->
                            c.message = redact(c.message)
                            c.stack = c.stack?.let(::redact)
                        }
                        error.resource?.let { r -> r.url = redact(r.url) }
                    }
                }
                .build()
        )
    }

    /** Records every request made through this client as a RUM resource. */
    fun instrument(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        if (enabled) builder.addInterceptor(DatadogInterceptor.Builder(emptyList()).build()) else builder

    /** ExoPlayer's HTTP source, going through an instrumented OkHttp client. */
    @OptIn(UnstableApi::class)
    fun httpDataSourceFactory(
        userAgent: String,
        headers: Map<String, String> = emptyMap(),
    ): HttpDataSource.Factory =
        OkHttpDataSource.Factory(instrument(OkHttpClient.Builder()).build())
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(headers)

    fun error(message: String, throwable: Throwable?, attributes: Map<String, Any?> = emptyMap()) {
        if (enabled) GlobalRumMonitor.get().addError(message, RumErrorSource.SOURCE, throwable, attributes)
    }

    // Parameter names (not substrings) in URLs: Jellyfin tokens plus Subsonic's u, p, t, s.
    private val sensitiveParam = Regex(
        """(?i)([?&](?:secret|api_?key|(?:access_?)?token|pw|password|t|s|p|u)=)[^&\s]*"""
    )

    internal fun redact(text: String) = sensitiveParam.replace(text, "$1[redacted]")

    fun setServer(url: String?, type: String?) {
        if (!enabled) return
        GlobalRumMonitor.get().addAttribute("jellyfin.server", url)
        GlobalRumMonitor.get().addAttribute("server.type", type)
    }
}
