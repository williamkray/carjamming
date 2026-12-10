package be.bendardenne.jellyfin.aaos.voice

import androidx.media3.common.MediaItem
import be.bendardenne.jellyfin.aaos.LibraryMode

/** The server-specific part of voice search. */
interface VoiceSearchBackend {

    /** Items of [kind] whose name contains [term], best first; throws if the server is unreachable. */
    suspend fun search(term: String, kind: VoiceFocus): List<VoiceCandidate>

    suspend fun albumTracks(albumId: String): List<MediaItem>

    suspend fun playlistTracks(playlistId: String): List<MediaItem>

    /** The limited track lists are in random order. */
    suspend fun artistTracks(artistId: String, limit: Int): List<MediaItem>

    /** [decade]: its first year, e.g. 1990. */
    suspend fun genreTracks(genreId: String, limit: Int, decade: Int?): List<MediaItem>

    suspend fun decadeTracks(decade: Int, limit: Int): List<MediaItem>

    suspend fun randomTracks(limit: Int): List<MediaItem>

    /** How shows or books in the Books library [libraryId] play. */
    suspend fun spokenMode(libraryId: String, hint: LibraryMode?): LibraryMode

    /** The most recently played unfinished show episode or book chapter, in libraries playing as [hint] if given. */
    suspend fun resumeTarget(hint: LibraryMode?): VoicePlan.Spoken?
}
