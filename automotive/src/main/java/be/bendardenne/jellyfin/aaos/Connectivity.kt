package be.bendardenne.jellyfin.aaos

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.exception.InvalidContentException
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.exception.SecureConnectionException
import org.jellyfin.sdk.api.client.exception.TimeoutException
import java.io.IOException

/**
 * Helps API calls survive a flaky connection: wait for a network (e.g. right after the car wakes
 * up), and retry when the server can't be reached. HTTP and certificate errors are not retried.
 */
class Connectivity(context: Context, private val onReconnect: () -> Unit) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val online = MutableStateFlow(
        cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    )

    // One long-lived callback (apps may only register about 100).
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (!online.getAndUpdate { true }) onReconnect()
        }

        override fun onLost(network: Network) {
            online.value = false
        }
    }

    init {
        cm.registerDefaultNetworkCallback(callback)
    }

    fun release() = cm.unregisterNetworkCallback(callback)

    fun isOnline() = online.value

    suspend fun <T> retrying(block: suspend () -> T): T {
        if (!online.value) {
            Log.i(LOG_MARKER, "Waiting for a network")
            withTimeoutOrNull(15_000) { online.first { it } }
        }
        for (attempt in 1..2) {
            try {
                return block()
            } catch (e: Exception) {
                if (!isConnectivityError(e)) throw e
                Log.w(LOG_MARKER, "Server unreachable (attempt $attempt), retrying: ${e.message}")
                delay(attempt * 2_000L)
            }
        }
        return block()
    }

    companion object {
        /** True for "couldn't reach the server" failures, as opposed to HTTP or parsing errors. */
        fun isConnectivityError(e: Throwable) = e is TimeoutException ||
                (e is ApiClientException && e !is InvalidStatusException &&
                        e !is InvalidContentException && e !is SecureConnectionException &&
                        e.cause is IOException)
    }
}
