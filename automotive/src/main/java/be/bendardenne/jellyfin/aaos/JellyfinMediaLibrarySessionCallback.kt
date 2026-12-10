package be.bendardenne.jellyfin.aaos

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.core.content.IntentCompat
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
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_USING_CAR_APP_LIBRARY_INTENT_COMPAT
import androidx.media3.session.MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.ConnectionResult
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.preference.PreferenceManager
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.PARENT_KEY
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.ROOT_ID
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parseInList
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.parsePlayAll
import be.bendardenne.jellyfin.aaos.MediaItemFactory.InList
import be.bendardenne.jellyfin.aaos.MediaItemFactory.PlayAll
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_ALBUM_BEHAVIOUR
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_BITRATE
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_SPOKEN_SPEED
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TABS
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.PREF_TRANSCODE
import be.bendardenne.jellyfin.aaos.api.BOOK_FOLDER_PREFIX
import be.bendardenne.jellyfin.aaos.api.BOOK_QUEUE_PREFIX
import be.bendardenne.jellyfin.aaos.api.MediaTreeFactory
import be.bendardenne.jellyfin.aaos.api.ResilientMediaTree
import be.bendardenne.jellyfin.aaos.api.parseBookFolder
import be.bendardenne.jellyfin.aaos.signin.SignInActivity
import be.bendardenne.jellyfin.aaos.voice.VoiceOutcome
import be.bendardenne.jellyfin.aaos.voice.VoiceResult
import be.bendardenne.jellyfin.aaos.voice.VoiceSearch
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dev.zt64.subsonic.api.model.SubsonicErrorCode
import dev.zt64.subsonic.api.model.SubsonicException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import kotlin.collections.listOf
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext


@OptIn(UnstableApi::class)
class JellyfinMediaLibrarySessionCallback(
    private val service: JellyfinMusicService,
    private val accountManager: JellyfinAccountManager,
    private val mediaTreeFactory: MediaTreeFactory
) : MediaLibraryService.MediaLibrarySession.Callback {

    private val connectivity: Connectivity = Connectivity(service) {
        val failed = mediaTree.takeFailedIds()
        if (failed.isNotEmpty()) {
            Log.i(LOG_MARKER, "Network back, refreshing browsers")
            subscriptions.forEach { (session, ids) ->
                ids.filter { it in failed }
                    .forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
            }
        }
    }

    private val itemFactory = MediaItemFactory(service)

    // Resolved on each access: the server type may change after login, so never cache the instance.
    private val mediaTree: ResilientMediaTree =
        ResilientMediaTree(connectivity.online) { mediaTreeFactory.getTree() }

    companion object {
        const val LOGIN_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.LOGIN"
        const val LOGOUT_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.LOGOUT"
        const val REPEAT_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.REPEAT"
        const val SHUFFLE_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.SHUFFLE"
        const val SKIP_BACK_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.SKIP_BACK"
        const val SKIP_FORWARD_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.SKIP_FORWARD"
        const val SPEED_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.SPEED"
        const val MARK_PLAYED_COMMAND = "be.bendardenne.jellyfin.aaos.COMMAND.MARK_PLAYED"

        const val PLAYLIST_IDS_PREF = "playlistIds"
        const val PLAYLIST_INDEX_PREF = "playlistIndex"
        const val PLAYLIST_TRACK_POSITION_MS_PREF = "playlistTrackPositionMs"
    }

    private var rootChildrenLimit = Int.MAX_VALUE

    private val subscriptions:
            MutableMap<MediaLibraryService.MediaLibrarySession, MutableSet<String>> = mutableMapOf()

    // Listener must be kept in a field to prevent GC (weak referenced by SharedPref.)
    private val prefListener: SharedPreferences.OnSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith(PREF_LIBRARY_ENABLED_PREFIX) == true) {
                Log.i(LOG_MARKER, "Library selection changed")
                subscriptions.keys.forEach { invalidateAll(it) }
            } else if (key == PREF_ALBUM_BEHAVIOUR || key == PREF_BITRATE || key == PREF_TRANSCODE) {
                Log.i(LOG_MARKER, "Preferences invalidated")

                // Clear the item cache on any setting impacting the media items.
                mediaTree.evictCache()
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

    init {
        val sharedPreferences = PreferenceManager.getDefaultSharedPreferences(service)
        sharedPreferences.registerOnSharedPreferenceChangeListener(prefListener)
    }

    fun release() = connectivity.release()

    fun refreshBookFolders() {
        subscriptions.forEach { (session, ids) ->
            ids.filter { it.startsWith(BOOK_FOLDER_PREFIX) }
                .forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
        }
    }

    /**
     * Drops all cached items and tells every subscribed/connected browser to refetch its views.
     * A new login may be against a different server, so nothing cached may survive.
     */
    private fun invalidateAll(session: MediaLibraryService.MediaLibrarySession) {
        mediaTree.evictCache()

        val ids = setOf(ROOT_ID) + BrowseTabs.ALL_IDS + subscriptions.values.flatten()
        ids.forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ConnectionResult {
        Log.i(LOG_MARKER, "onConnect")
        return connectionResult(session, controller)
    }

    private fun connectionResult(
        session: MediaSession,
        controller: MediaSession.ControllerInfo
    ): ConnectionResult {
        val resultBuilder = ConnectionResult.AcceptedResultBuilder(session, controller)
        val defaults = resultBuilder.build()

        val sessionCommands = defaults.availableSessionCommands
            .buildUpon()
            .add(SessionCommand(LOGIN_COMMAND, Bundle()))
            .add(SessionCommand(LOGOUT_COMMAND, Bundle()))
            .add(SessionCommand(REPEAT_COMMAND, Bundle()))
            .add(SessionCommand(SHUFFLE_COMMAND, Bundle()))
            .add(SessionCommand(SKIP_BACK_COMMAND, Bundle()))
            .add(SessionCommand(SKIP_FORWARD_COMMAND, Bundle()))
            .add(SessionCommand(SPEED_COMMAND, Bundle()))
            .add(SessionCommand(MARK_PLAYED_COMMAND, Bundle()))
            .build()

        var playerCommands = defaults.availablePlayerCommands
        if (Resumable.isResumable(session.player.currentMediaItem)) {
            playerCommands = playerCommands.buildUpon()
                .removeAll(*SpokenControls.REMOVED_PLAYER_COMMANDS)
                .build()
        }

        resultBuilder.setAvailableSessionCommands(sessionCommands)
        resultBuilder.setAvailablePlayerCommands(playerCommands)
        return resultBuilder.build()
    }

    /** Switches previous/next to −15 s / +30 s and back, depending on the current item. */
    fun applyControls(session: MediaSession) {
        session.player.setPlaybackSpeed(
            if (Resumable.isResumable(session.player.currentMediaItem)) savedSpeed() else 1f
        )
        // Includes the media notification controller, which the platform session mirrors.
        session.connectedControllers.forEach {
            val result = connectionResult(session, it)
            session.setAvailableCommands(
                it,
                result.availableSessionCommands,
                result.availablePlayerCommands
            )
        }
        session.setMediaButtonPreferences(CommandButtons.createButtons(session.player))
    }

    override fun onMediaButtonEvent(
        session: MediaSession,
        controllerInfo: MediaSession.ControllerInfo,
        intent: Intent
    ): Boolean {
        val event =
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
        if (event == null || !Resumable.isResumable(session.player.currentMediaItem)) {
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        val skip: (Player) -> Unit = when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> ::skipBack
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> ::skipForward
            else -> return super.onMediaButtonEvent(session, controllerInfo, intent)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            skip(session.player)
        }
        return true
    }

    private fun savedSpeed() = PreferenceManager.getDefaultSharedPreferences(service)
        .getFloat(PREF_SPOKEN_SPEED, 1f)

    private fun skipBack(player: Player) = player.seekTo(SpokenControls.back(player.currentPosition))

    private fun skipForward(player: Player) =
        player.seekTo(SpokenControls.forward(player.currentPosition, player.duration))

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


    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?
    ): ListenableFuture<LibraryResult<MediaItem>> {
        Log.i(LOG_MARKER, "onGetRoot")

        params?.extras?.getInt(EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0)?.takeIf { it > 0 }?.let {
            rootChildrenLimit = it
        }

        // Legacy browsers (e.g. Media Center) block the main thread until this future completes,
        // so it must not resume on Dispatchers.Main or it deadlocks.
        return reported("onGetLibraryRoot", Dispatchers.IO) {
            LibraryResult.ofItem(
                mediaTree.getItem(ROOT_ID),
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
            val children = browseChildren(parentId)
            LibraryResult.ofItemList(
                if (parentId == ROOT_ID) children.take(rootChildrenLimit) else children,
                params
            )
        }
    }

    private suspend fun browseChildren(id: String): List<MediaItem> {
        val children = mediaTree.getChildren(id)
        // Offline, the list itself may be unavailable: show its cached tracks as plain rows.
        val type = try {
            mediaTree.getItem(id).mediaMetadata.mediaType
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return children
        }
        if (type != MediaMetadata.MEDIA_TYPE_ALBUM && type != MediaMetadata.MEDIA_TYPE_PLAYLIST) {
            return children
        }
        val tracks = children.mapIndexed { index, track ->
            track.buildUpon().setMediaId(InList(id, index, track.mediaId).mediaId).build()
        }
        return listOf(itemFactory.playAllRow(PlayAll(id, false)), itemFactory.playAllRow(PlayAll(id, true))) + tracks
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
                parsePlayAll(mediaId)?.let { itemFactory.playAllRow(it) }
                    ?: parseInList(mediaId)?.let {
                        mediaTree.getItem(it.trackId).buildUpon().setMediaId(mediaId).build()
                    }
                    ?: mediaTree.getItem(mediaId),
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
        return reported("onAddMediaItems") { mediaTree.withPlayableStreams(resolveMediaItems(mediaItems)) }
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        browser: MediaSession.ControllerInfo,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        Log.i(LOG_MARKER, "onSetMediaItems $mediaItems")
        mediaItems.singleOrNull()?.takeIf { VoiceSearch.isSearchRequest(it) }?.let {
            return SuspendToFutureAdapter.launchFuture {
                // Failing leaves the current queue alone.
                playFromVoice(mediaSession, it)?.let { queue -> withPlayableStreams(queue) }
                    ?: throw IllegalStateException("Resumed the current queue")
            }
        }
        return reported("onSetMediaItems") {
            withPlayableStreams(queueFor(mediaSession, mediaItems, startIndex, startPositionMs))
        }
    }

    private suspend fun withPlayableStreams(queue: MediaSession.MediaItemsWithStartPosition) =
        MediaSession.MediaItemsWithStartPosition(
            mediaTree.withPlayableStreams(queue.mediaItems), queue.startIndex, queue.startPositionMs
        )

    private suspend fun queueFor(
        mediaSession: MediaSession,
        mediaItems: List<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): MediaSession.MediaItemsWithStartPosition {
        val playAll = mediaItems.singleOrNull()?.let { parsePlayAll(it.mediaId) }
        if (playAll != null) {
            val tracks = resolveMediaItems(mediaTree.getChildren(playAll.parentId))
            // Fail rather than replace the current queue with nothing.
            check(tracks.isNotEmpty()) { "No tracks to play in ${playAll.parentId}" }
            mediaSession.player.shuffleModeEnabled = playAll.shuffle
            mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(mediaSession.player))
            savePlaylist(tracks)
            // INDEX_UNSET starts at the first track of the shuffled order.
            val start = if (playAll.shuffle) C.INDEX_UNSET else 0
            val startMs = if (playAll.shuffle) C.TIME_UNSET else resumeStart(tracks.firstOrNull(), C.TIME_UNSET)
            return MediaSession.MediaItemsWithStartPosition(tracks, start, startMs)
        }

        // A tapped track row queues its whole list.
        val inList = mediaItems.singleOrNull()?.let { parseInList(it.mediaId) }
        if (inList != null) {
            var tracks = resolveMediaItems(mediaTree.getChildren(inList.parentId))
            var start = inList.index.takeIf { tracks.getOrNull(it)?.mediaId == inList.trackId }
                ?: tracks.indexOfFirst { it.mediaId == inList.trackId }
            // Track gone from the list: play it alone.
            if (start < 0) {
                tracks = resolveMediaItems(listOf(MediaItem.Builder().setMediaId(inList.trackId).build()))
                start = 0
            }
            check(tracks.isNotEmpty()) { "No tracks to play for ${inList.trackId}" }
            if (Resumable.isResumable(tracks.getOrNull(start))) {
                mediaSession.player.shuffleModeEnabled = false
            }
            savePlaylist(tracks)
            return MediaSession.MediaItemsWithStartPosition(
                tracks, start, resumeStart(tracks.getOrNull(start), startPositionMs)
            )
        }

        if (isSingleItemWithParent(mediaItems)) {
            val singleItem = mediaItems[0]
            val resolvedItems = expandSingleItem(singleItem)

            val index = resolvedItems.indexOfFirst { it.mediaId == singleItem.mediaId }
            if (Resumable.isResumable(resolvedItems.getOrNull(index))) {
                mediaSession.player.shuffleModeEnabled = false
            }
            val mediaItemsWithStartPosition = MediaSession.MediaItemsWithStartPosition(
                resolvedItems,
                index,
                resumeStart(resolvedItems.getOrNull(index), startPositionMs)
            )
            savePlaylist(resolvedItems)
            return mediaItemsWithStartPosition
        }

        val resolvedItems = resolveMediaItems(mediaItems)
        val index = ResumePolicy.startIndex(startIndex, Resumable.isResumable(resolvedItems.firstOrNull()))
        if (Resumable.isResumable(resolvedItems.getOrNull(index))) {
            mediaSession.player.shuffleModeEnabled = false
        }
        val mediaItemsWithStartPosition = MediaSession.MediaItemsWithStartPosition(
            resolvedItems,
            index,
            resumeStart(resolvedItems.getOrNull(index), startPositionMs)
        )
        savePlaylist(resolvedItems)
        return mediaItemsWithStartPosition
    }

    private fun voiceSearch(): VoiceSearch {
        val label = service.applicationInfo.loadLabel(service.packageManager).toString()
        return VoiceSearch(mediaTree, label)
    }

    /** Null if the current queue was resumed; on failure, sends a session error and throws. */
    private suspend fun playFromVoice(
        mediaSession: MediaSession,
        request: MediaItem,
    ): MediaSession.MediaItemsWithStartPosition? {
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

        val voiceSearch = voiceSearch()
        val result = try {
            when (val outcome = voiceSearch.resolve(request)) {
                is VoiceOutcome.Play -> outcome.result
                is VoiceOutcome.Unspecified -> {
                    val player = mediaSession.player
                    // An ended queue is also the saved one: shuffle the library instead.
                    val ended = player.playbackState == Player.STATE_ENDED
                    if (!outcome.shuffle && !ended && player.mediaItemCount > 0) {
                        Util.handlePlayButtonAction(player)
                        return null
                    }
                    defaultVoiceQueue(player, voiceSearch, outcome.shuffle || ended)
                }
                VoiceOutcome.NotFound -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(LOG_MARKER, "Voice search for '$query' failed", e)
            Telemetry.error("Voice search failed", e)
            if (isAuthError(e)) {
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
            throw NoSuchElementException(message)
        }

        mediaSession.player.shuffleModeEnabled = result.shuffle
        mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(mediaSession.player))
        savePlaylist(result.tracks)
        return MediaSession.MediaItemsWithStartPosition(
            result.tracks,
            result.startIndex,
            resumeStart(result.tracks.getOrNull(result.startIndex), result.startPositionMs),
        )
    }

    private fun isAuthError(e: Exception): Boolean = when (e) {
        is InvalidStatusException -> e.status == 401 || e.status == 403
        is SubsonicException -> e.code == SubsonicErrorCode.WRONG_USERNAME_OR_PASSWORD ||
                e.code == SubsonicErrorCode.UNAUTHORIZED
        else -> false
    }

    /** "Play some music" with no queue: the saved one, else shuffle the library. */
    private suspend fun defaultVoiceQueue(
        player: Player,
        voiceSearch: VoiceSearch,
        shuffle: Boolean,
    ): VoiceResult? {
        if (!shuffle) {
            val saved = try {
                savedQueue()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(LOG_MARKER, "Couldn't restore the saved queue", e)
                null
            }
            // Saved at the end of its last track: finished, so shuffle the library.
            val lastDurationMs = saved?.mediaItems?.lastOrNull()?.mediaMetadata?.durationMs
            val finished = saved != null && lastDurationMs != null &&
                    saved.startIndex >= saved.mediaItems.lastIndex && saved.startPositionMs >= lastDurationMs - 3_000
            // The saved index is only right if the whole queue is still there.
            if (saved != null && !finished && saved.mediaItems.isNotEmpty() &&
                saved.mediaItems.all { it.mediaMetadata.isPlayable == true }
            ) {
                val shuffle = player.shuffleModeEnabled &&
                        !Resumable.isResumable(saved.mediaItems.getOrNull(saved.startIndex))
                return VoiceResult(saved.mediaItems, saved.startIndex, shuffle, saved.startPositionMs)
            }
        }
        return voiceSearch.shuffleLibrary()
    }

    private fun resumeStart(item: MediaItem?, requestedMs: Long): Long =
        item?.let { ResumePolicy.startPositionMs(it, requestedMs, service.resumePositions) }
            ?: requestedMs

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
                mediaTree.getItem(mediaItems[0].mediaId).mediaMetadata.extras?.containsKey(PARENT_KEY) == true
    }

    private suspend fun expandSingleItem(item: MediaItem): List<MediaItem> {
        val queue = try {
            // This could load a lot of tracks if the parent has many children.
            val parentId = mediaTree.getItem(item.mediaId).mediaMetadata.extras?.getString(PARENT_KEY)!!
            val children = mediaTree.getChildren(parentId)
            val tapped = children.indexOfFirst { it.mediaId == item.mediaId }
            when {
                tapped < 0 -> listOf(item)
                parentId.startsWith(BOOK_QUEUE_PREFIX) -> QueueOrder.ordered(children, tapped)
                parseBookFolder(parentId)?.mode == LibraryMode.NEWEST ->
                    QueueOrder.newest(children, tapped, Resumable::isPlayed)

                else -> children
            }
        } catch (e: Exception) {
            // Media3 ignores a failed request without a trace, so the host would wait forever.
            Log.e(LOG_MARKER, "Could not load the queue for ${item.mediaId}, playing it alone", e)
            listOf(item)
        }
        return resolveMediaItems(queue)
    }

    /**
     * Expands items to a list of playable items: collections are expanded to get to the playable
     * nodes.
     */
    private suspend fun resolveMediaItems(mediaItems: List<MediaItem>): List<MediaItem> {
        val playlist = mutableListOf<MediaItem>()

        mediaItems.forEach {
            parsePlayAll(it.mediaId)?.let { playAll ->
                resolveMediaItems(mediaTree.getChildren(playAll.parentId)).forEach(playlist::add)
                return@forEach
            }
            // We need to call getItem to resolve the full item: the provided MediaItem only has an ID.
            val item = mediaTree.getItem(parseInList(it.mediaId)?.trackId ?: it.mediaId)
            // If the item is an album or playlist, get its children and add them to the playlist.
            // Albums and playlists are "immediately playable" items, that actually load their
            // children (tracks).
            if (item.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_ALBUM ||
                item.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_PLAYLIST
            ) {
                resolveMediaItems(mediaTree.getChildren(item.mediaId)).forEach(playlist::add)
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
        return reported("onSearch") {
            val results = mediaTree.search(query).size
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
        return reported("onGetSearchResult") {
            val results = mediaTree.search(query)
            LibraryResult.ofItemList(results, params)
        }
    }

    override fun onPlaybackResumption(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        isForPlayback: Boolean
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        return reported("onPlaybackResumption") {
            val queue = withPlayableStreams(savedQueue())
            val player = mediaSession.player as ExoPlayer
            if (isForPlayback && queue.mediaItems.isNotEmpty()) {
                val spoken = Resumable.isResumable(queue.mediaItems.getOrNull(queue.startIndex))
                ShuffleStore.restoreWhenLoaded(service, player, queue.mediaItems, allowShuffle = !spoken) {
                    mediaSession.setMediaButtonPreferences(CommandButtons.createButtons(player))
                }
            }
            queue
        }
    }

    private suspend fun savedQueue(): MediaSession.MediaItemsWithStartPosition = coroutineScope {
        val prefs = PreferenceManager.getDefaultSharedPreferences(service)

        val mediaItemsToRestore = prefs
            .getString(PLAYLIST_IDS_PREF, "")
            ?.split(",")
            ?.map { async { mediaTree.getItem(it) } }
            ?.awaitAll() ?: listOf()

        Log.d(LOG_MARKER, "Resuming playback with $mediaItemsToRestore")

        val index = prefs.getInt(PLAYLIST_INDEX_PREF, 0)
        var positionMs = prefs.getLong(PLAYLIST_TRACK_POSITION_MS_PREF, 0)
        mediaItemsToRestore.getOrNull(index)?.takeIf(Resumable::isResumable)?.let {
            positionMs = ResumePolicy.restorePositionMs(
                positionMs, service.resumePositions.positionFor(it)
            )
        }

        MediaSession.MediaItemsWithStartPosition(mediaItemsToRestore, index, positionMs)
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

            SPEED_COMMAND -> {
                if (Resumable.isResumable(session.player.currentMediaItem)) {
                    val speed = PlaybackSpeed.next(session.player.playbackParameters.speed)
                    PreferenceManager.getDefaultSharedPreferences(service).edit {
                        putFloat(PREF_SPOKEN_SPEED, speed)
                    }
                    session.player.setPlaybackSpeed(speed)
                    session.setMediaButtonPreferences(CommandButtons.createButtons(session.player))
                }
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            MARK_PLAYED_COMMAND -> {
                service.markCurrentPlayed()
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            SKIP_BACK_COMMAND -> {
                skipBack(session.player)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }

            SKIP_FORWARD_COMMAND -> {
                skipForward(session.player)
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
            mediaTree.setRating(parseInList(mediaId)?.trackId ?: mediaId, rating)
            SessionResult(SessionResult.RESULT_SUCCESS)
        }
    }

    /** Like launchFuture, but logs and reports failures (the host only shows "Something went wrong"). */
    private fun <T> reported(
        what: String,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> T,
    ): ListenableFuture<T> =
        SuspendToFutureAdapter.launchFuture(context, block = block).also { future ->
            Futures.addCallback(future, object : FutureCallback<T> {
                override fun onSuccess(result: T) {
                    if (result is LibraryResult<*> && result.resultCode != LibraryResult.RESULT_SUCCESS) {
                        Telemetry.error("$what returned ${result.resultCode}: ${result.sessionError?.message}", null)
                    }
                }

                override fun onFailure(t: Throwable) {
                    if (t is CancellationException) return // the host gave up
                    Log.e(LOG_MARKER, "$what failed", t)
                    Telemetry.error("$what failed", t)
                }
            }, MoreExecutors.directExecutor())
        }
}
