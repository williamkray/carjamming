package be.bendardenne.jellyfin.aaos

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo

/**
 * Keeps retrying (every 5s, up to 120 times) when the server can't be reached, so playback
 * resumes after the connection drops (tunnels, the car waking up) instead of stopping with an
 * error. Other errors (401, 404, ...) fail after the default number of retries, as before.
 */
@OptIn(UnstableApi::class)
class NetworkTolerantLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy() {

    private val maxRetries = 120

    override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
        val defaultRetries = super.getMinimumLoadableRetryCount(info.mediaLoadData.dataType)
        return when {
            isConnectionError(info.exception) -> if (info.errorCount <= maxRetries) 5_000 else C.TIME_UNSET
            // The default policy retries anyway and relies on the retry count below to fail.
            info.errorCount > defaultRetries -> C.TIME_UNSET
            else -> super.getRetryDelayMsFor(info)
        }
    }

    // Errors become fatal after this many failures, so it has to allow for the retries above.
    override fun getMinimumLoadableRetryCount(dataType: Int) = maxRetries

    private fun isConnectionError(error: Throwable) = generateSequence(error) { it.cause }.any {
        it is DataSourceException && it.reason in listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
    }
}
