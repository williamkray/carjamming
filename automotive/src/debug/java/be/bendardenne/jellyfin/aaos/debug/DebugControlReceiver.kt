package be.bendardenne.jellyfin.aaos.debug

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import be.bendardenne.jellyfin.aaos.JellyfinMusicService
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER

/**
 * Debug-only test driver. Goes through the platform MediaBrowser / MediaController, i.e. the same
 * legacy path (Media3 MediaSessionLegacyStub) the car's media host uses.
 *
 *   adb shell am broadcast -n <pkg>/be.bendardenne.jellyfin.aaos.debug.DebugControlReceiver \
 *       --es query "play christmas" [--es android.intent.extra.focus vnd.android.cursor.item/artist ...]
 *   adb shell am broadcast -n <pkg>/... --es action "<custom action>"
 */
class DebugControlReceiver : BroadcastReceiver() {

    override fun onReceive(receiverContext: Context, intent: Intent) {
        // A receiver's own context cannot bind services; the application context can.
        val context = receiverContext.applicationContext
        val query = intent.getStringExtra("query")
        val action = intent.getStringExtra("action")
        if (query == null && action == null) {
            Log.w(LOG_MARKER, "DebugControlReceiver: need --es query or --es action")
            return
        }

        val extras = Bundle()
        for (key in FORWARDED) intent.getStringExtra(key)?.let { extras.putString(key, it) }

        val pending = goAsync()
        val handler = Handler(Looper.getMainLooper())
        var browser: MediaBrowser? = null
        var done = false
        fun finish(why: String) {
            if (done) return
            done = true
            handler.removeCallbacksAndMessages(null)
            Log.i(LOG_MARKER, "DebugControlReceiver: finish ($why)")
            try {
                browser?.disconnect()
            } catch (e: Exception) {
                Log.w(LOG_MARKER, "DebugControlReceiver: disconnect failed", e)
            }
            pending.finish()
        }

        browser = MediaBrowser(
            context, ComponentName(context, JellyfinMusicService::class.java),
            object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    try {
                        val controls = MediaController(context, browser!!.sessionToken).transportControls
                        if (query != null) {
                            Log.i(LOG_MARKER, "DebugControlReceiver: playFromSearch('$query', $extras)")
                            controls.playFromSearch(query, extras)
                        } else {
                            Log.i(LOG_MARKER, "DebugControlReceiver: sendCustomAction('$action')")
                            controls.sendCustomAction(action!!, null)
                        }
                    } catch (e: Exception) {
                        Log.e(LOG_MARKER, "DebugControlReceiver: command failed", e)
                    }
                    // Let the command reach the service before disconnecting.
                    handler.postDelayed({ finish("sent") }, 1000)
                }

                override fun onConnectionFailed() = finish("connection failed")
                override fun onConnectionSuspended() = finish("connection suspended")
            }, null
        )
        handler.postDelayed({ finish("timeout") }, TIMEOUT_MS)
        Log.i(LOG_MARKER, "DebugControlReceiver: connecting")
        browser.connect()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        val FORWARDED = listOf(
            "android.intent.extra.focus", "android.intent.extra.artist", "android.intent.extra.album",
            "android.intent.extra.title", "android.intent.extra.genre", "android.intent.extra.playlist"
        )
    }
}
