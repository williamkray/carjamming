package be.bendardenne.jellyfin.aaos

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Rating
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_USING_CAR_APP_LIBRARY_INTENT_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_MEDIA_ART_SIZE_PIXELS
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ALBUMS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ARTISTS_AZ
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRE_DECADE_SHUFFLE_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRE_SHUFFLE_PREFIX
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.GENRES
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RECENTLY_PLAYED
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.LATEST_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PARENT_KEY
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PLAYLISTS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.RANDOM_ALBUMS
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parseInList
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parsePlayAll
import be.bendardenne.jellyfin.aaos.MediaItemFactory.PlayAll
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_ALBUM_BEHAVIOUR
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_BITRATE
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TRANSCODE
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TABS
import be.bendardenne.jellyfin.aaos.signin.SignInActivity
import be.bendardenne.jellyfin.aaos.voice.VoiceOutcome
import be.bendardenne.jellyfin.aaos.voice.VoiceResult
import be.bendardenne.jellyfin.aaos.voice.VoiceSearch
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.serializer.toUUID
import kotlin.collections.listOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll


@OptIn(UnstableApi::class)
class JellyfinMediaLibrarySessionCallback(
    private val service: JellyfinMusicService,
    private val accountManager: JellyfinAccountManager,
    private val jellyfinApi: ApiClient
) : MediaLibraryService.MediaLibrarySession.Callback {

    companion object {
        const val LOGIN_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.LOGIN"
        const val LOGOUT_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.LOGOUT"
        const val REPEAT_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.REPEAT"
        const val SHUFFLE_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.SHUFFLE"

        const val PLAYLIST_IDS_PREF = "playlistIds"
        const val PLAYLIST_INDEX_PREF = "playlistIndex"
        const val PLAYLIST_TRACK_POSITON_MS_PREF = "playlistTrackPositionMs"
    }

    private lateinit var tree: JellyfinMediaTree;

    private val subscriptions:
            MutableMap<MediaLibraryService.MediaLibrarySession, MutableSet<String>> = mutableMapOf()

    // Listener must be kept in a field to prevent GC (weak referenced by SharedPref.)
    private val prefListener: SharedPreferences.OnSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
            if (key == PREF_ALBUM_BEHAVIOUR || key == PREF_BITRATE || key == PREF_TRANSCODE) {
                Log.i(LOG_MARKER, "Preferences invalidated")

                // Clear the item cache on any setting impacting the media items.
                tree.evictCache()
                // And force Sessions to refetch the new items.
                subscriptions.forEach { session ->
                    subscriptions[session.key]!!.forEach { item ->
                        session.key.notifyChildrenChanged(item, Int.MAX_VALUE, null)
                    }
                }
            }

            if (key in PREF_TABS) {
                subscriptions.keys.forEach { it.notifyChildrenChanged(ROOT_ID, Int.MAX_VALUE, null) }
            }
        }

    // When the network comes back after being lost, have browsers reload what they show, so an
    // error screen clears by itself.
    private var released = false
    private val connectivity = Connectivity(service) {
        Handler(Looper.getMainLooper()).post {
            if (released) return@post
            Log.i(LOG_MARKER, "Network back, refreshing browsers")
            subscriptions.forEach { (session, ids) ->
                ids.forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
            }
        }
    }

    init {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(service)
        sharedPreferences.registerOnSharedPreferenceChangeListener(prefListener)
    }

    fun release() {
        released = true
        connectivity.release()
    }

    /**
     * Drops all cached items and tells every subscribed/connected browser to refetch its views.
     * A new login may be against a different server, so nothing cached may survive.
     */
    private fun invalidateAll(session: MediaLibraryService.MediaLibrarySession) {
        if (::tree.isInitialized) {
            tree.evictCache()
        }

        val ids = setOf(
            ROOT_ID, LATEST_ALBUMS, RANDOM_ALBUMS, FAVOURITES, PLAYLISTS,
            ARTISTS_AZ, ALBUMS_AZ, RECENTLY_PLAYED, GENRES
        ) +
                subscriptions.values.flatten()
        ids.forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ConnectionResult {
        Log.i(LOG_MARKER, "onConnect")
        val connectionResult = super.onConnect(session, controller)

        val sessionCommands = connectionResult.availableSessionCommands
            .buildUpon()
            .add(SessionCommand(LOGIN_COMMAND, Bundle()))
            .add(SessionCommand(LOGOUT_COMMAND, Bundle()))
            .add(SessionCommand(REPEAT_COMMAND, Bundle()))
            .add(SessionCommand(SHUFFLE_COMMAND, Bundle()))
            .build()

        return ConnectionResult.accept(
            sessionCommands,
            connectionResult.availablePlayerCommands
        )
    }

    override fun onSubscribe(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> {
        Log.i(LOG_MARKER, "OnSubscribe $session - $parentId")
        subscriptions.computeIfAbsent(session) { mutableSetOf() }.add(parentId)
        return super.onSubscribe(session, browser, parentId, params)
    }

    override fun onUnsubscribe(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String
    ): ListenableFuture<LibraryResult<Void>> {
        Log.i(LOG_MARKER, "OnUnsubscribe $session - $parentId")
        subscriptions[session]?.remove(parentId)
        return super.onUnsubscribe(session, browser, parentId)
    }

    @Synchronized
    private fun ensureTree(params: MediaLibraryService.LibraryParams?) {
        if (!::tree.isInitialized) {
            val artSize = params?.extras?.getInt(EXTRAS_KEY_MEDIA_ART_SIZE_PIXELS) ?: 512
            Log.d(LOG_MARKER, "Art size hint from system: $artSize")

            val itemFactory = MediaItemFactory(service, jellyfinApi, artSize)
            tree = JellyfinMediaTree(service, jellyfinApi, itemFactory, connectivity)
        }
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> {
        Log.i(LOG_MARKER, "onGetRoot")

        ensureTree(params)

        params?.extras?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0)
            ?.takeIf { it > 0 }
            ?.let {
                tree.rootChildrenLimit = it
                Log.d(LOG_MARKER, "Root children limit: $it")
            }

        return reported("onGetLibraryRoot") {
            LibraryResult.ofItem(
                tree.getItem(ROOT_ID),
                params
            )
        }
    }

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        Log.i(LOG_MARKER, "onGetChildren $parentId")
        if (!accountManager.isAuthenticated) {
            return Futures.immediateFuture(
                LibraryResult.ofError(
                    SessionError(
                        SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED,
                        service.getString(R.string.sign_in_to_your_jellyfin_server)
                    ),
                    MediaLibraryService.LibraryParams.Builder()
                        .setExtras(authenticationExtras()).build()
                )
            )
        }

        return reported("onGetChildren $parentId") {
            LibraryResult.ofItemList(tree.browseChildren(parentId), params)
        }
    }

    private fun authenticationExtras(): Bundle {
        return Bundle().also {
            it.putString(
                EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT,
                service.getString(R.string.sign_in_to_your_jellyfin_server)
            )

            val signInIntent = Intent(service, SignInActivity::class.java)

            val flags = if (Util.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
            it.putParcelable(
                EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT,
                PendingIntent.getActivity(service, 0, signInIntent, flags)
            )

            it.putParcelable(
                EXTRAS_KEY_ERROR_RESOLUTION_USING_CAR_APP_LIBRARY_INTENT_COMPAT,
                PendingIntent.getActivity(service, 0, signInIntent, flags)
            )
        }
    }

    override fun onGetItem(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        mediaId: String,
    ): ListenableFuture<LibraryResult<MediaItem>> {
        Log.i(LOG_MARKER, "onGetItem $mediaId")
        return reported("onGetItem") {
            LibraryResult.ofItem(
                tree.getItem(mediaId),
                null
            )
        }
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
    ): ListenableFuture<List<MediaItem>> {
        Log.i(LOG_MARKER, "onAddMediaItems $mediaItems")
        ensureTree(null)
        return reported("onAddMediaItems") {
            mediaItems.flatMap {
                if (VoiceSearch.isSearchRequest(it)) {
                    (voiceSearch().resolve(it) as? VoiceOutcome.Play)?.result?.tracks.orEmpty()
                } else resolveMediaItems(listOf(it))
            }
        }
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        browser: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        Log.i(LOG_MARKER, "onSetMediaItems $mediaItems")
        // A voice request ("Hey Google, play X") can be the first call after a cold start.
        ensureTree(null)
        mediaItems.singleOrNull()?.takeIf { VoiceSearch.isSearchRequest(it) }?.let {
            // Not reported(): playFromVoice logs its failures, and "not found" isn't a bug.
            return SuspendToFutureAdapter.launchFuture { playFromVoice(mediaSession, it) }
        }
        return reported("onSetMediaItems") {
            // A genre's (or genre decade's) Shuffle row is played like the albums' Shuffle rows (shuffle mode on).
            val playAll = mediaItems.singleOrNull()?.let {
                parsePlayAll(it.mediaId)
                    ?: it.mediaId.takeIf { id ->
                        id.startsWith(GENRE_SHUFFLE_PREFIX) || id.startsWith(GENRE_DECADE_SHUFFLE_PREFIX)
                    }?.let { id -> PlayAll(id, true) }
            }
            if (playAll != null) {
                val tracks = resolveMediaItems(mediaItems)
                // Only once the tracks loaded, so a failed load doesn't leave shuffle changed.
                if (tracks.isNotEmpty()) {
                    mediaSession.player.shuffleModeEnabled = playAll.shuffle
                    mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(mediaSession.player))
                    savePlaylist(tracks)
                }
                // When shuffling, INDEX_UNSET starts at the first track of the shuffled order, so
                // every track plays (a specific start index would skip those shuffled before it).
                val start = if (playAll.shuffle) C.INDEX_UNSET else 0
                return@reported MediaSession.MediaItemsWithStartPosition(tracks, start, C.TIME_UNSET)
            }

            // A track tapped in an album or playlist: queue that list from that position.
            val inList = mediaItems.singleOrNull()?.let { parseInList(it.mediaId) }
            if (inList != null) {
                var tracks = resolveMediaItems(tree.getChildren(inList.parentId))
                // If the list changed since it was shown, find the track instead...
                var start = inList.index.takeIf { tracks.getOrNull(it)?.mediaId == inList.trackId }
                    ?: tracks.indexOfFirst { it.mediaId == inList.trackId }
                // ...or, if it's no longer in the list, play just that track.
                if (start < 0) {
                    tracks = listOf(tree.getItem(inList.trackId))
                    start = 0
                }
                savePlaylist(tracks)
                return@reported MediaSession.MediaItemsWithStartPosition(tracks, start, startPositionMs)
            }

            if (isSingleItemWithParent(mediaItems)) {
                val singleItem = mediaItems[0]
                val resolvedItems = expandSingleItem(singleItem)

                val mediaItemsWithStartPosition = MediaSession.MediaItemsWithStartPosition(
                    resolvedItems,
                    resolvedItems.indexOfFirst { it.mediaId == singleItem.mediaId },
                    startPositionMs
                )
                savePlaylist(resolvedItems)
                return@reported mediaItemsWithStartPosition
            }

            val resolvedItems = resolveMediaItems(mediaItems)
            val mediaItemsWithStartPosition = MediaSession.MediaItemsWithStartPosition(
                resolvedItems,
                startIndex,
                startPositionMs
            )
            savePlaylist(resolvedItems)
            mediaItemsWithStartPosition
        }
    }

    private fun voiceSearch(): VoiceSearch {
        val label = service.applicationInfo.loadLabel(service.packageManager).toString()
        return VoiceSearch(jellyfinApi, tree, listOf(label))
    }

    /**
     * Plays what a voice request asks for. When that fails, a session error says why: the car
     * shows it (and may read it out) instead of silently doing nothing. Throwing then leaves the
     * current queue as it was.
     */
    private suspend fun playFromVoice(
        mediaSession: MediaSession,
        request: MediaItem,
    ): MediaSession.MediaItemsWithStartPosition {
        val query = request.requestMetadata.searchQuery.orEmpty()
        fun signInError() = mediaSession.sendError(
            SessionError(
                SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED,
                service.getString(R.string.sign_in_to_your_jellyfin_server),
                authenticationExtras(),
            )
        )
        if (!accountManager.isAuthenticated) {
            signInError()
            throw IllegalStateException("Voice request while signed out")
        }

        val result = try {
            when (val outcome = voiceSearch().resolve(request)) {
                is VoiceOutcome.Play -> outcome.result
                is VoiceOutcome.Unspecified -> defaultVoiceQueue(mediaSession.player, outcome.shuffle)
                VoiceOutcome.NotFound -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: VoiceHandledException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Voice search for '$query' failed", e)
            if (e is InvalidStatusException && (e.status == 401 || e.status == 403)) {
                signInError()
            } else {
                mediaSession.sendError(
                    SessionError(SessionError.ERROR_IO, service.getString(R.string.voice_search_failed))
                )
            }
            throw e
        }

        if (result == null || result.tracks.isEmpty()) {
            val message = service.getString(R.string.voice_not_found, query)
            Log.w(LOG_MARKER, message)
            mediaSession.sendError(SessionError(SessionError.ERROR_BAD_VALUE, message))
            throw VoiceNotFoundException(message)
        }

        // Only once the tracks loaded, so a failed search doesn't change the shuffle mode.
        mediaSession.player.shuffleModeEnabled = result.shuffle
        mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(mediaSession.player))
        savePlaylist(result.tracks)
        return MediaSession.MediaItemsWithStartPosition(
            result.tracks, result.startIndex, result.startPositionMs
        )
    }

    /** Nothing in the library matched a voice request: expected, not a bug. */
    class VoiceNotFoundException(message: String) : Exception(message)

    /** A voice request was handled without replacing the queue (failing leaves it as it is). */
    class VoiceHandledException : Exception("Handled without a new queue")

    /**
     * "Play some music": carry on with the current queue, or resume the last one, or else shuffle
     * the library. "Shuffle my music" ([shuffle]): shuffle the library.
     */
    private suspend fun defaultVoiceQueue(player: Player, shuffle: Boolean): VoiceResult? {
        if (!shuffle && player.mediaItemCount > 0) {
            // Keep the queue (and its shuffle order) as it is.
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
            throw VoiceHandledException()
        }
        if (!shuffle) {
            val prefs = PreferenceManager.getDefaultSharedPreferences(service)
            val ids = prefs.getString(PLAYLIST_IDS_PREF, "").orEmpty().split(",").filter { it.isNotEmpty() }
            val saved = if (ids.isEmpty()) emptyList() else tree.getItems(ids)
            // The saved index and position are only right if the whole queue is still there.
            if (saved.isNotEmpty() && saved.all { it != null }) {
                val index = prefs.getInt(PLAYLIST_INDEX_PREF, 0).coerceIn(0, saved.size - 1)
                val position = prefs.getLong(PLAYLIST_TRACK_POSITON_MS_PREF, 0)
                return VoiceResult(saved.filterNotNull(), index, player.shuffleModeEnabled, position)
            }
        }
        return tree.getRandomTracks(VoiceSearch.MAX_TRACKS)
            .takeIf { it.isNotEmpty() }
            ?.let { VoiceResult(it, C.INDEX_UNSET, true) }
    }

    /**
     * Saves the playlist to shared preferences, so it can be restored in onPlaybackResumption.
     */
    private fun savePlaylist(resolvedItems: List<MediaItem>) {
        val playlistIDs = resolvedItems.joinToString(",") { it.mediaId }
        Log.d(LOG_MARKER, "Saving playlist $playlistIDs")

        PreferenceManager.getDefaultSharedPreferences(service).edit {
            putString(PLAYLIST_IDS_PREF, playlistIDs)
        }
    }

    private suspend fun isSingleItemWithParent(mediaItems: List<MediaItem>): Boolean {
        return mediaItems.size == 1 &&
                tree.getItem(mediaItems[0].mediaId).mediaMetadata.extras?.containsKey(PARENT_KEY) == true
    }

    private suspend fun expandSingleItem(item: MediaItem): List<MediaItem> {
        // This could load a lot of tracks if the parent has many children.
        val parentId = tree.getItem(item.mediaId).mediaMetadata.extras?.getString(PARENT_KEY)!!
        return resolveMediaItems(tree.getChildren(parentId))
    }

    /**
     * Expands items to a list of playable items: collections are expanded to get to the playable
     * nodes.
     */
    private suspend fun resolveMediaItems(mediaItems: List<MediaItem>): List<MediaItem> {
        val playlist = mutableListOf<MediaItem>()

        mediaItems.forEach {
            // A Play/Shuffle row stands for all tracks of its album or playlist.
            parsePlayAll(it.mediaId)?.let { playAll ->
                resolveMediaItems(tree.getChildren(playAll.parentId)).forEach(playlist::add)
                return@forEach
            }
            parseInList(it.mediaId)?.let { inList ->
                playlist.add(tree.getItem(inList.trackId))
                return@forEach
            }
            // We need to call getItem to resolve the full item: the provided MediaItem only has an ID.
            val item = tree.getItem(it.mediaId)
            // If the item is an album or playlist, get its children and add them to the playlist.
            // Albums and playlists are "immediately playable" items, that actually load their
            // children (tracks).
            if (item.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_ALBUM ||
                item.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_PLAYLIST
            ) {
                resolveMediaItems(tree.getChildren(item.mediaId)).forEach(playlist::add)
            } else if (item.mediaMetadata.isPlayable == true) {
                playlist.add(item)
            } else {
                Log.e(LOG_MARKER, "Cannot add media ${item.mediaMetadata.title}")
            }
        }

        return playlist
    }

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<Void>> {
        ensureTree(params)
        return reported("onSearch") {
            val results = tree.search(query).size
            session.notifySearchResultChanged(browser, query, results, params)
            LibraryResult.ofVoid(params)
        }
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        ensureTree(params)
        return reported("onGetSearchResult") {
            val results = tree.search(query)
            LibraryResult.ofItemList(results, params)
        }
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        ensureTree(null)
        return reported("onPlaybackResumption") {
            val prefs = PreferenceManager.getDefaultSharedPreferences(service)

            val mediaItemsToRestore = prefs
                .getString(PLAYLIST_IDS_PREF, "")
                ?.split(",")
                ?.map { async { tree.getItem(it) } }
                ?.awaitAll() ?: listOf()

            Log.d(LOG_MARKER, "Resuming playback with $mediaItemsToRestore")
            val player = mediaSession.player
            if (isForPlayback && player is ExoPlayer && mediaItemsToRestore.isNotEmpty()) {
                ShuffleStore.restoreWhenLoaded(service, player, mediaItemsToRestore.size) {
                    mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(player))
                }
            }

            MediaSession.MediaItemsWithStartPosition(
                mediaItemsToRestore,
                prefs.getInt(PLAYLIST_INDEX_PREF, 0),
                prefs.getLong(PLAYLIST_TRACK_POSITON_MS_PREF, 0),
            )
        }
    }

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle
    ): ListenableFuture<SessionResult> {
        Log.i(LOG_MARKER, "CustomCommand: ${customCommand.customAction}")
        when (customCommand.customAction) {
            LOGIN_COMMAND -> {
                // Clear the cache before the service triggers the refresh.
                invalidateAll(session as MediaLibraryService.MediaLibrarySession)
                service.onLogin()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            LOGOUT_COMMAND -> {
                service.onLogout()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            REPEAT_COMMAND -> {
                val currentMode = session.player.repeatMode
                session.player.repeatMode = (currentMode + 1) % 3 // There are 3 repeat modes
                session.setMediaButtonPreferences(CommandButtons.createButtons(session.player))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            SHUFFLE_COMMAND -> {
                session.player.shuffleModeEnabled = !session.player.shuffleModeEnabled
                session.setMediaButtonPreferences(CommandButtons.createButtons(session.player))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
        }

        return super.onCustomCommand(session, controller, customCommand, args)
    }

    override fun onSetRating(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaId: String,
        rating: Rating
    ): ListenableFuture<SessionResult> {
        Log.i(LOG_MARKER, "onSetRating ${(rating as HeartRating).isHeart}")

        val item = session.player.currentMediaItem
        item?.let {
            val metadata = it.mediaMetadata.buildUpon().setUserRating(rating).build()
            val mediaItem = it.buildUpon().setMediaMetadata(metadata).build()
            session.player.replaceMediaItem(session.player.currentMediaItemIndex, mediaItem)
        }

        return reported("onSetRating") {
            applyRating(mediaId, rating)
            SessionResult(SessionResult.RESULT_SUCCESS)
        }
    }

    private suspend fun applyRating(currentMediaItem: String, newRating: Rating) {
        val id = (parseInList(currentMediaItem)?.trackId ?: currentMediaItem).toUUID()

        if (newRating == HeartRating(true)) {
            Log.i(LOG_MARKER, "Marking as favorite")
            jellyfinApi.userLibraryApi.markFavoriteItem(id)
        } else {
            Log.i(LOG_MARKER, "Unmarking as favorite")
            jellyfinApi.userLibraryApi.unmarkFavoriteItem(id)
        }
    }

    /** Like launchFuture, but logs and reports failures (the host only shows "Something went wrong"). */
    private fun <T> reported(what: String, block: suspend CoroutineScope.() -> T): ListenableFuture<T> =
        SuspendToFutureAdapter.launchFuture(block = block).also { future ->
            Futures.addCallback(future, object : FutureCallback<T> {
                override fun onSuccess(result: T) {
                    if (result is LibraryResult<*> && result.resultCode != LibraryResult.RESULT_SUCCESS) {
                        Telemetry.error("$what returned ${result.resultCode}: ${result.sessionError?.message}", null)
                    }
                }
                override fun onFailure(t: Throwable) {
                    Log.e(LOG_MARKER, "$what failed", t)
                    Telemetry.error("$what failed", t)
                }
            }, MoreExecutors.directExecutor())
        }
}
