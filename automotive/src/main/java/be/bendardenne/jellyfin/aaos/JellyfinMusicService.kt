package be.bendardenne.jellyfin.aaos

import android.accounts.AccountManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.JellyfinMediaLibrarySessionCallback.Companion.PLAYLIST_INDEX_PREF
import be.bendardenne.jellyfin.aaos.JellyfinMediaLibrarySessionCallback.Companion.PLAYLIST_TRACK_POSITION_MS_PREF
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LIBRARY_TAB_PREFIX
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.api.JellyfinTree
import be.bendardenne.jellyfin.aaos.api.MediaTreeFactory
import dagger.hilt.android.AndroidEntryPoint
import org.jellyfin.sdk.Jellyfin
import javax.inject.Inject

@AndroidEntryPoint
@OptIn(UnstableApi::class)
class JellyfinMusicService : MediaLibraryService() {

    @Inject
    lateinit var jellyfin: Jellyfin

    @Inject
    lateinit var mediaTreeFactory: MediaTreeFactory

    private lateinit var accountManager: JellyfinAccountManager
    private lateinit var mediaSourceFactory: DefaultMediaSourceFactory
    private lateinit var mediaLibrarySession: MediaLibrarySession
    private lateinit var callback: JellyfinMediaLibrarySessionCallback

    private val handler: Handler = Handler(Looper.getMainLooper())
    val resumePositions = ResumePositions()
    private val reporter = PlaybackReporter(
        resumePositions,
        { mediaTreeFactory.getTree() },
        ::refreshLibraryTabs,
        { callback.refreshBookFolders() }
    )

    private lateinit var playbackPoll: Runnable;


    private val playerListener = object : Player.Listener {
        override fun onPlayerError(error: PlaybackException) {
            Log.e(LOG_MARKER, "Playback error ${error.errorCodeName}", error)
            Telemetry.error("Playback error ${error.errorCodeName}", error)
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                // Persist the current index of the queue in the preferences.
                // This is restored in onPlaybackResumption
                PreferenceManager.getDefaultSharedPreferences(this@JellyfinMusicService).edit {
                    putInt(PLAYLIST_INDEX_PREF, player.currentMediaItemIndex)
                }
                callback.applyControls(mediaLibrarySession)
            }
            if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) {
                ShuffleStore.save(this@JellyfinMusicService, player as ExoPlayer)
            }
            reporter.onEvents(player, events)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (mediaItem == null || (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                        reason != Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
            ) return
            val start = ResumePolicy.startPositionMs(mediaItem, C.TIME_UNSET, resumePositions)
            if (start != C.TIME_UNSET) {
                mediaLibrarySession.player.seekTo(start)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                mediaLibrarySession.player.currentMediaItem?.let(::resetIfResumable)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                oldPosition.mediaItem?.let(::resetIfResumable)
            }
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                reporter.onSeek()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        Log.i(LOG_MARKER, "onCreate")

        accountManager = JellyfinAccountManager(AccountManager.get(applicationContext))
        mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setLoadErrorHandlingPolicy(NetworkTolerantLoadErrorHandlingPolicy())
            .setDataSourceFactory(
                DefaultDataSource.Factory(
                    this,
                    Telemetry.httpDataSourceFactory(SharkMarmaladeConstants.USER_AGENT)
                )
            )

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.DEFAULT, true)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        player.addListener(playerListener)

        // Start in no repeat & no shuffle by default
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.shuffleModeEnabled = false
        // TODO  double check if we can't get events for this
        // https://proandroiddev.com/mastering-playback-state-with-exo-player-977016aa5003
        pollForPlaybackStatus(player)

        callback = JellyfinMediaLibrarySessionCallback(this, accountManager, mediaTreeFactory)

        mediaLibrarySession = MediaLibrarySession.Builder(this, player, callback)
            .setMediaButtonPreferences(CommandButtons.createButtons(player))
            .build()

        if (accountManager.isAuthenticated) {
            onLogin()
        }
    }

    private fun refreshLibraryTabs() {
        BrowseTabs.selected(this, true)
            .filter { it.startsWith(LIBRARY_TAB_PREFIX) }
            .forEach { mediaLibrarySession.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
    }

    fun markCurrentPlayed() {
        val player = mediaLibrarySession.player
        val item = player.currentMediaItem?.takeIf(Resumable::isResumable) ?: return
        reporter.markPlayed(item)
        resumePositions.record(item.mediaId, 0, null)
        when {
            player.hasNextMediaItem() -> player.seekToNextMediaItem()
            player.isCurrentMediaItemSeekable && player.duration != C.TIME_UNSET &&
                player.repeatMode != Player.REPEAT_MODE_ONE -> player.seekTo(player.duration)
            else -> player.pause()
        }
    }

    private fun resetIfResumable(item: MediaItem) {
        if (Resumable.isResumable(item)) {
            resumePositions.record(item.mediaId, 0, null)
        }
    }

    private fun pollForPlaybackStatus(player: ExoPlayer) {
        // Repeatedly poll the player for current elapsed playback time
        // We need this to report elapsed time on playback stop, which is needed for scrobbling.
        playbackPoll = Runnable {
            reporter.onTick(player)

            if (player.isPlaying) {
                if (!reporter.isSuppressed) {
                    player.currentMediaItem?.takeIf(Resumable::isResumable)?.let {
                        resumePositions.record(it.mediaId, player.currentPosition, it.mediaMetadata.durationMs)
                    }
                }
                PreferenceManager.getDefaultSharedPreferences(this@JellyfinMusicService).edit {
                    putLong(PLAYLIST_TRACK_POSITION_MS_PREF, player.currentPosition)
                }
            }

            handler.postDelayed(playbackPoll, 1000)
        }
        handler.postDelayed(playbackPoll, 1000)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession {
        return mediaLibrarySession
    }

    override fun onDestroy() {
        Log.i(LOG_MARKER, "onDestroy")

        callback.release()
        mediaLibrarySession.release()
        mediaLibrarySession.player.removeListener(playerListener)
        mediaLibrarySession.player.release()
        handler.removeCallbacks(playbackPoll)
        super.onDestroy()
    }

    fun onLogout() {
        // Remove the account first so browsers refetching afterwards see the signed-out state.
        accountManager.deleteAccount()

        val player = mediaLibrarySession.player
        player.stop()
        player.clearMediaItems()
        reporter.reset()

        // Drop the persisted queue so it is not restored for the next user.
        PreferenceManager.getDefaultSharedPreferences(this).edit {
            remove(JellyfinMediaLibrarySessionCallback.PLAYLIST_IDS_PREF)
            remove(PLAYLIST_INDEX_PREF)
            remove(PLAYLIST_TRACK_POSITION_MS_PREF)
            remove(ShuffleStore.ENABLED_PREF)
            remove(ShuffleStore.ORDER_PREF)
        }
    }

    fun onLogin() {
        val mediaTree = mediaTreeFactory.getTree()
        mediaTree.onLogin()

        if (accountManager.serverType == ServerType.JELLYFIN && mediaTree is JellyfinTree) {
            val headers = mediaTree.jellyfinApi.auth(accountManager)
            val authedFactory =
                Telemetry.httpDataSourceFactory(SharkMarmaladeConstants.USER_AGENT, headers)
            mediaSourceFactory.setDataSourceFactory(authedFactory)
        } else {
            mediaSourceFactory.setDataSourceFactory(
                Telemetry.httpDataSourceFactory(SharkMarmaladeConstants.USER_AGENT)
            )
        }
        Telemetry.setServer(accountManager.server, accountManager.serverType.name)

        // Trigger a refresh upon login.
        mediaLibrarySession.notifyChildrenChanged(ROOT_ID, 4, null)
    }
}
