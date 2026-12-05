package be.bendardenne.jellyfin.aaos.voice

import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import be.bendardenne.jellyfin.aaos.JellyfinMediaTree
import be.bendardenne.jellyfin.aaos.MediaItemFactory.Companion.FAVOURITES
import be.bendardenne.jellyfin.aaos.SharkMarmaladeConstants.LOG_MARKER
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.artistsApi
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.musicGenresApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind

/** The queue to play for a voice request. */
data class VoiceResult(
    val tracks: List<MediaItem>,
    /** Index to start at; C.INDEX_UNSET when shuffling (start at the first shuffled track). */
    val startIndex: Int,
    val shuffle: Boolean,
    val startPositionMs: Long = C.TIME_UNSET,
)

sealed interface VoiceOutcome {
    data class Play(val result: VoiceResult) : VoiceOutcome
    /** No particular item asked for ("play some music"). */
    data class Unspecified(val shuffle: Boolean) : VoiceOutcome
    data object NotFound : VoiceOutcome
}

/**
 * Resolves voice "play ..." requests (MediaSessionCompat.onPlayFromSearch, which Media3 hands
 * over as a MediaItem with an empty media ID and a RequestMetadata search query) to a queue.
 */
class VoiceSearch(
    private val api: ApiClient,
    private val tree: JellyfinMediaTree,
    private val appLabels: List<String>,
) {
    companion object {
        /** Cap on the queue for artist/genre/"play music" requests. */
        const val MAX_TRACKS = 500
        private const val SEARCH_LIMIT = 15

        /** True for a play-from-search request (as opposed to a browsed item). */
        fun isSearchRequest(item: MediaItem): Boolean =
            item.mediaId.isEmpty() && item.requestMetadata.searchQuery != null

        @Suppress("DEPRECATION") // EXTRA_MEDIA_PLAYLIST: still what the assistant sends.
        fun readings(item: MediaItem, appLabels: List<String>): List<VoiceRequest> {
            val extras: Bundle? = item.requestMetadata.extras
            return VoiceQueryParser.readings(
                query = item.requestMetadata.searchQuery,
                focusExtra = extras?.getString(MediaStore.EXTRA_MEDIA_FOCUS),
                artistExtra = extras?.getString(MediaStore.EXTRA_MEDIA_ARTIST),
                albumExtra = extras?.getString(MediaStore.EXTRA_MEDIA_ALBUM),
                titleExtra = extras?.getString(MediaStore.EXTRA_MEDIA_TITLE),
                playlistExtra = extras?.getString(MediaStore.EXTRA_MEDIA_PLAYLIST),
                genreExtra = extras?.getString(MediaStore.EXTRA_MEDIA_GENRE),
                appLabels = appLabels,
            )
        }
    }

    suspend fun resolve(item: MediaItem): VoiceOutcome {
        val readings = readings(item, appLabels)
        Log.i(LOG_MARKER, "Voice query '${item.requestMetadata.searchQuery}' " +
                "extras=${item.requestMetadata.extras} -> $readings")
        val first = readings.first()
        if (first.name.isBlank() && !first.isDecadeOnly) return VoiceOutcome.Unspecified(first.shuffle)

        val plan = if (first.focus == VoiceFocus.FAVOURITES) VoicePlan.Favourites(first.shuffle)
        else findPlan(readings)
        if (plan == null) {
            // Report a failed search rather than "not found": the item may well be there.
            searchFailure?.let { throw it }
            return VoiceOutcome.NotFound
        }
        Log.i(LOG_MARKER, "Voice plan: $plan")
        return toQueue(plan)?.let { VoiceOutcome.Play(it) } ?: VoiceOutcome.NotFound
    }

    /** The first search that failed (e.g. a network error) during [resolve]. */
    private var searchFailure: Exception? = null

    /**
     * Searches every reading and picks a plan: see [VoiceRanker.preferExact] for how the decade
     * readings ("90s rock") rank against the others; when nothing matches by name, Jellyfin's
     * own results for the most likely reading. A decade plan that then finds no tracks is "not
     * found": it doesn't fall back to the whole genre.
     */
    private suspend fun findPlan(readings: List<VoiceRequest>): VoicePlan? = coroutineScope {
        // Readings often share searches ("nevermore by x" and "nevermore"): run each once.
        val searches = mutableMapOf<Pair<String, VoiceFocus>, Deferred<List<VoiceCandidate>>>()
        fun cached(term: String, focus: VoiceFocus) =
            searches.getOrPut(term to focus) { async { search(term, focus) } }

        val (decadeReadings, named) = readings.partition { it.decade != null }

        // A genre within a decade: the best genre match (also trying the genre's longest word,
        // for "hip hop" vs "Hip-Hop"). Otherwise the whole decade, if that's what was asked.
        val decadePlan = async {
            val genres = decadeReadings.filter { !it.isDecadeOnly }.map { r ->
                async {
                    val ranked = VoiceRanker.rank(r, cached(r.name, VoiceFocus.GENRE).await(), true)
                    val word = longestWord(r.name)
                    if (ranked?.score == 3 || word == null) ranked
                    else VoiceRanker.best(
                        listOf(ranked, VoiceRanker.rank(r, cached(word, VoiceFocus.GENRE).await(), true))
                    )
                }
            }.awaitAll()
            VoiceRanker.best(genres)?.plan
                ?: decadeReadings.firstOrNull { it.isDecadeOnly }?.let { VoicePlan.Decade(it.decade!!) }
        }

        val ranked = named.map { r -> async { VoiceRanker.rank(r, cached(r.name, r.focus).await(), true) } }
            .awaitAll()
        var best = VoiceRanker.best(ranked)

        // Jellyfin matches the search term literally, so "hip hop vibes" may miss "Hip-Hop
        // Vibes". For each reading that didn't match exactly, and could still beat the best
        // match, also search for its longest word and let the ranker check the whole name.
        val bestSoFar = best
        val retries = named.filterIndexed { i, r ->
            (ranked[i]?.score ?: 0) < 3 && (bestSoFar == null || bestSoFar.score < 3 ||
                    VoiceRanker.coverage(r) > bestSoFar.coverage)
        }
        if (retries.isNotEmpty()) {
            val retried = retries.mapNotNull { r ->
                val word = longestWord(r.name) ?: return@mapNotNull null
                async { VoiceRanker.rank(r, cached(word, r.focus).await(), true) }
            }.awaitAll()
            best = VoiceRanker.best(listOf(best) + retried)
        }

        VoiceRanker.preferExact(best, decadePlan.await())
            // Nothing matched by name: trust Jellyfin's results for the most likely reading.
            ?: named.firstNotNullOfOrNull { r -> VoiceRanker.choose(r, cached(r.name, r.focus).await()) }
    }

    /** The longest word of a name (to search for), or null if that's the whole name. */
    private fun longestWord(name: String): String? {
        val normalized = VoiceRanker.normalize(name)
        val word = normalized.split(" ").filter { it.length > 2 }.maxByOrNull { it.length }
        return word?.takeIf { it != normalized }
    }

    private suspend fun search(term: String, focus: VoiceFocus): List<VoiceCandidate> =
        coroutineScope {
            fun wants(kind: VoiceFocus) = focus == VoiceFocus.ANY || focus == kind
            // One failed search (a network blip) shouldn't fail a request another one answers.
            fun tolerant(block: suspend () -> List<VoiceCandidate>) = async {
                try {
                    withContext(Dispatchers.IO) { block() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(LOG_MARKER, "Voice search '$term' failed", e)
                    if (searchFailure == null) searchFailure = e
                    emptyList()
                }
            }
            val searches = buildList<Deferred<List<VoiceCandidate>>> {
                if (wants(VoiceFocus.PLAYLIST)) add(tolerant { items(term, BaseItemKind.PLAYLIST) })
                if (wants(VoiceFocus.ARTIST)) add(tolerant { artists(term) })
                if (wants(VoiceFocus.ALBUM)) add(tolerant { items(term, BaseItemKind.MUSIC_ALBUM) })
                if (wants(VoiceFocus.TRACK)) add(tolerant { items(term, BaseItemKind.AUDIO) })
                // Genres only when asked for: "play jazz" is more often an album or a track.
                if (focus == VoiceFocus.GENRE) add(tolerant { genres(term) })
            }
            searches.awaitAll().flatten()
        }

    private suspend fun items(term: String, kind: BaseItemKind): List<VoiceCandidate> =
        api.itemsApi.getItems(
            recursive = true,
            searchTerm = term,
            includeItemTypes = listOf(kind),
            limit = if (kind == BaseItemKind.AUDIO) 2 * SEARCH_LIMIT else SEARCH_LIMIT,
            enableImages = false,
            enableUserData = false,
        ).content.items.mapNotNull { it.toCandidate() }

    private suspend fun artists(term: String): List<VoiceCandidate> =
        api.artistsApi.getArtists(
            searchTerm = term, limit = SEARCH_LIMIT, enableImages = false, enableUserData = false,
        )
            .content.items.mapNotNull { it.toCandidate() }

    // MusicGenres rather than Genres: on some servers /Genres?IncludeItemTypes=Audio leaves out
    // genres (Holiday, Reggae, Classical) that /MusicGenres lists. Deprecated in the SDK, but
    // it's what the Genres browse view uses too.
    @Suppress("DEPRECATION")
    private suspend fun genres(term: String): List<VoiceCandidate> =
        api.musicGenresApi.getMusicGenres(
            searchTerm = term,
            includeItemTypes = listOf(BaseItemKind.AUDIO),
            limit = SEARCH_LIMIT,
            enableImages = false,
        ).content.items.mapNotNull { it.toCandidate(VoiceFocus.GENRE) }

    private fun BaseItemDto.toCandidate(asKind: VoiceFocus? = null): VoiceCandidate? {
        val kind = asKind ?: when (type) {
            BaseItemKind.PLAYLIST -> VoiceFocus.PLAYLIST
            BaseItemKind.MUSIC_ARTIST -> VoiceFocus.ARTIST
            BaseItemKind.MUSIC_ALBUM -> VoiceFocus.ALBUM
            BaseItemKind.AUDIO -> VoiceFocus.TRACK
            else -> return null
        }
        val artistNames = (artists.orEmpty() + listOfNotNull(albumArtist)).distinct()
        return VoiceCandidate(
            id = id.toString(),
            kind = kind,
            name = name ?: return null,
            artists = if (kind == VoiceFocus.ARTIST) listOfNotNull(name) else artistNames,
            albumId = albumId?.toString(),
        )
    }

    private suspend fun toQueue(plan: VoicePlan): VoiceResult? {
        val start = { index: Int -> if (plan.shuffle) C.INDEX_UNSET else index }
        return when (plan) {
            is VoicePlan.Playlist -> playable(tree.getChildren(plan.id))
                .takeIf { it.isNotEmpty() }?.let { VoiceResult(it, start(0), plan.shuffle) }

            is VoicePlan.Album -> {
                val tracks = playable(tree.getChildren(plan.id)).takeIf { it.isNotEmpty() }
                    ?: return null
                val index = tracks.indexOfFirst { it.mediaId == plan.startTrackId }
                // A named track plays first even when shuffling the rest.
                if (index >= 0) VoiceResult(tracks, index, plan.shuffle)
                else VoiceResult(tracks, start(0), plan.shuffle)
            }

            is VoicePlan.Track -> {
                // Queue the rest of its album after it, like tapping a track in an album. The
                // track plays first even when shuffling the rest.
                val album = plan.albumId?.let { playable(tree.getChildren(it)) }.orEmpty()
                val index = album.indexOfFirst { it.mediaId == plan.id }
                if (index >= 0) VoiceResult(album, index, plan.shuffle)
                else VoiceResult(listOf(tree.getItem(plan.id)), 0, plan.shuffle)
            }

            is VoicePlan.Favourites -> playable(tree.getChildren(FAVOURITES))
                .takeIf { it.isNotEmpty() }?.let { VoiceResult(it, start(0), plan.shuffle) }

            is VoicePlan.Artist -> tree.getArtistTracks(plan.id, MAX_TRACKS)
                .takeIf { it.isNotEmpty() }?.let { VoiceResult(it, C.INDEX_UNSET, true) }

            is VoicePlan.Genre -> tree.getGenreTracks(plan.id, MAX_TRACKS, plan.decade)
                .takeIf { it.isNotEmpty() }?.let { VoiceResult(it, C.INDEX_UNSET, true) }

            is VoicePlan.Decade -> tree.getDecadeTracks(plan.decade, MAX_TRACKS)
                .takeIf { it.isNotEmpty() }?.let { VoiceResult(it, C.INDEX_UNSET, true) }
        }
    }

    private fun playable(items: List<MediaItem>) = items.filter { it.mediaMetadata.isPlayable == true }
}
