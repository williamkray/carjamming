package be.bendardenne.jellyfin.aaos.voice

import android.app.Activity
import android.app.SearchManager
import android.content.ComponentName
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import be.bendardenne.jellyfin.aaos.JellyfinMusicService
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER

/**
 * Receives MEDIA_PLAY_FROM_SEARCH. Some assistants only send voice requests ("play X on <app>")
 * to media apps that declare this intent, even though the request then arrives through the media
 * session. If this activity is launched with one, it hands the query to the session the same way
 * the assistant would (an item with only a search query) and closes without showing anything.
 */
class VoiceSearchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val query = intent?.getStringExtra(SearchManager.QUERY).orEmpty()
        val extras = intent?.extras?.let { Bundle(it) } ?: Bundle()
        Log.i(LOG_MARKER, "Voice intent: \"$query\"")

        val app = applicationContext
        val token = SessionToken(app, ComponentName(app, JellyfinMusicService::class.java))
        val future = MediaController.Builder(app, token).buildAsync()
        future.addListener({
            try {
                val controller = future.get()
                val request = MediaItem.RequestMetadata.Builder()
                    .setSearchQuery(query)
                    .setExtras(extras)
                    .build()
                controller.setMediaItem(MediaItem.Builder().setRequestMetadata(request).build())
                controller.prepare()
                controller.play()
                // Let the commands reach the session before disconnecting.
                Handler(Looper.getMainLooper()).postDelayed({ controller.release() }, 10_000)
            } catch (e: Exception) {
                Log.e(LOG_MARKER, "Voice intent: couldn't reach the media session", e)
            }
        }, ContextCompat.getMainExecutor(app))

        finish()
    }
}
