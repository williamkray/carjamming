package be.bendardenne.jellyfin.aaos.voice

import java.text.Normalizer

/** What kind of library item a voice request asks for. ANY when it doesn't say. */
enum class VoiceFocus {
    ANY, PLAYLIST, ARTIST, ALBUM, TRACK, GENRE,
    /** The user's favourite tracks ("play my favourites"). */
    FAVOURITES,
}

/**
 * One reading of a voice "play ..." request: what to search for.
 *
 * @param name the item name to look up (blank for "play some music").
 * @param artist only accept items by this artist ("play nevermore by chrome hearts").
 * @param shuffle the user asked for shuffle ("... on shuffle").
 * @param decade first year of a decade the request is limited to ("90s rock": 1990). Such a
 *   request is either a genre within the decade ([focus] GENRE, "rock") or, with a blank
 *   [name], the whole library within the decade ("music from the 80s").
 */
data class VoiceRequest(
    val name: String,
    val focus: VoiceFocus = VoiceFocus.ANY,
    val artist: String? = null,
    val shuffle: Boolean = false,
    val decade: Int? = null,
) {
    /** Any track from [decade] ("play the 80s"): nothing to look up by name. */
    val isDecadeOnly: Boolean get() = decade != null && name.isBlank()
}

/**
 * Turns what the assistant hands over (the spoken query, plus the optional structured
 * MediaStore extras) into [VoiceRequest]s. Pure Kotlin so it can be unit tested on the JVM.
 *
 * The assistant often passes the query as spoken, so it is parsed for hints like "the X
 * playlist", "the album X", "X by Y" and "on shuffle". Those hints can also be part of a title
 * ("Swan Song", "Stand by Me", "Harlem Shuffle"), so [readings] returns every plausible reading,
 * most likely first, and the caller keeps the one that matches the library best.
 */
object VoiceQueryParser {

    // Values of MediaStore.EXTRA_MEDIA_FOCUS ("android.intent.extra.focus").
    const val FOCUS_ARTIST = "vnd.android.cursor.item/artist"
    const val FOCUS_ALBUM = "vnd.android.cursor.item/album"
    const val FOCUS_AUDIO = "vnd.android.cursor.item/audio"
    const val FOCUS_PLAYLIST = "vnd.android.cursor.item/playlist"
    const val FOCUS_GENRE = "vnd.android.cursor.item/genre"

    // Only unambiguous phrasings: a bare trailing "shuffle" is too often a title ("Harlem Shuffle").
    private val SHUFFLE_PATTERNS = listOf(
        Regex("""\s+(?:on|in|with)\s+shuffle(?:\s+mode)?$"""),
        Regex("""\s+shuffled$"""),
        Regex("""^shuffle\s+(?:play\s+)?"""),
    )

    // Order matters: the more specific patterns come first.
    private val FOCUS_PATTERNS: List<Pair<Regex, VoiceFocus>> = listOf(
        Regex("""^(?:(?:the|my)\s+)?playlist\s+(?:called\s+|named\s+)?(.+)$""") to VoiceFocus.PLAYLIST,
        Regex("""^(?:(?:the|my)\s+)?(.+?)\s+playlist$""") to VoiceFocus.PLAYLIST,
        Regex("""^(?:the\s+)?album\s+(?:called\s+|named\s+)?(.+)$""") to VoiceFocus.ALBUM,
        Regex("""^(?:the\s+)?(.+?)\s+album$""") to VoiceFocus.ALBUM,
        Regex("""^(?:the\s+)?(?:song|track)\s+(?:called\s+|named\s+)?(.+)$""") to VoiceFocus.TRACK,
        Regex("""^(?:the\s+)?(.+?)\s+(?:song|track)$""") to VoiceFocus.TRACK,
        Regex("""^(?:the\s+)?(?:artist|band)\s+(.+)$""") to VoiceFocus.ARTIST,
        Regex("""^(?:(?:some|all)\s+)?(?:music|songs|tracks)\s+(?:by|from)\s+(.+)$""") to VoiceFocus.ARTIST,
        Regex("""^(?:something|anything)\s+(?:by|from)\s+(.+)$""") to VoiceFocus.ARTIST,
        Regex("""^(?:some\s+)?(.+?)\s+(?:music|songs|tracks)$""") to VoiceFocus.ARTIST,
    )

    private val FAVOURITES = Regex(
        """^(?:my\s+)?(?:favou?rites?|liked|loved)(?:\s+(?:songs|tracks|music))?$"""
    )

    private val GENERIC = setOf(
        "music", "some music", "my music", "songs", "some songs", "my songs", "something",
        "anything", "my library",
    )

    private val BY = Regex("""\s+by\s+""")

    // ------------------------------------------------------------------ decades

    /** Spelled-out decades, as speech recognition may write them. */
    private val DECADE_WORDS: Map<String, Int> = buildMap {
        val tens = listOf(
            "thirties" to 1930, "forties" to 1940, "fifties" to 1950, "sixties" to 1960,
            "seventies" to 1970, "eighties" to 1980, "nineties" to 1990,
        )
        for ((word, decade) in tens) {
            put(word, decade)
            put("nineteen $word", decade)
        }
        put("noughties", 2000)
        put("naughties", 2000)
        put("aughts", 2000)
        put("two thousands", 2000)
        put("twenty tens", 2010)
        put("twenty twenties", 2020)
    }

    /**
     * "1990s", "1990's", "90s", "'90s", "90's". Only with the "s": "1975" (a band), "1999" (a
     * song) and "69" are names, not decades.
     */
    private val DECADE_DIGITS = Regex("""(?:(19|20)(\d)0|['’]?(\d)0)['’]?s""")

    private val DECADE: String = DECADE_DIGITS.pattern + "|" +
            DECADE_WORDS.keys.sortedByDescending { it.length }.joinToString("|") { it.replace(" ", "\\s+") }

    /** "90s rock", "some 1990s hip hop", "the 80s", "90s music". */
    private val DECADE_PREFIX = Regex("""^(?:(?:some|the)\s+)?($DECADE)(?:\s+(.+))?$""")

    /** "rock from the 90s", "hip hop of the 2000s", "music from the 80s", "from the 80s". */
    private val DECADE_SUFFIX = Regex("""^(?:(.+?)\s+)?(?:from|of|in)\s+(?:the\s+)?($DECADE)$""")

    /** Words around a genre that aren't part of it: "some 90s rock music" is the genre "rock". */
    private val DECADE_FILLER_AROUND = listOf(
        Regex("""^(?:some|any)\s+"""),
        Regex("""\s+(?:music|songs|tracks|hits)$"""),
    )

    /** What's left when the request is for the decade itself ("some 80s music"). */
    private val DECADE_FILLER = setOf(
        "", "music", "songs", "tracks", "hits", "something", "anything", "stuff",
    )

    /** The first year of a decade token ("90s": 1990, "noughties": 2000), or null. */
    fun decadeOf(token: String): Int? {
        val t = token.trim().lowercase().replace(Regex("""\s+"""), " ")
        DECADE_WORDS[t]?.let { return it }
        val m = DECADE_DIGITS.matchEntire(t) ?: return null
        val (century, tens, shortTens) = m.destructured
        if (century.isNotEmpty()) return century.toInt() * 100 + tens.toInt() * 10
        // Two digits: 00s-20s are this century, 30s-90s the last one.
        val d = shortTens.toInt()
        return if (d <= 2) 2000 + d * 10 else 1900 + d * 10
    }

    /**
     * A decade said before or after the rest of the request: the decade and what's left of the
     * request (a genre, or blank for the whole decade), or null when there's no decade.
     */
    fun splitDecade(text: String): Pair<Int, String>? {
        val (token, rest) = DECADE_PREFIX.matchEntire(text)?.let { it.groupValues[1] to it.groupValues[it.groupValues.size - 1] }
            ?: DECADE_SUFFIX.matchEntire(text)?.let { it.groupValues[2] to it.groupValues[1] }
            ?: return null
        val decade = decadeOf(token) ?: return null
        var genre = rest.trim()
        for (filler in DECADE_FILLER_AROUND) genre = filler.replace(genre, "").trim()
        if (genre in DECADE_FILLER) genre = ""
        return decade to genre
    }

    /**
     * Readings for a decade in the request: a genre within it ("90s rock"), or the whole
     * library within it ("music from the 80s"). They come on top of the literal readings, which
     * win when they exactly name an item (an album "1977", a playlist "90s Rock"): see
     * VoiceSearch.findPlan.
     */
    private fun decadeReadings(text: String, focus: VoiceFocus, shuffle: Boolean): List<VoiceRequest> {
        if (focus != VoiceFocus.ANY && focus != VoiceFocus.GENRE) return emptyList()
        val (decade, genre) = splitDecade(text) ?: return emptyList()
        return listOf(
            if (genre.isEmpty()) VoiceRequest("", VoiceFocus.ANY, shuffle = shuffle, decade = decade)
            else VoiceRequest(genre, VoiceFocus.GENRE, shuffle = shuffle, decade = decade)
        )
    }

    /** The most likely reading of the request. */
    fun parse(
        query: String?,
        focusExtra: String? = null,
        artistExtra: String? = null,
        albumExtra: String? = null,
        titleExtra: String? = null,
        playlistExtra: String? = null,
        genreExtra: String? = null,
        appLabels: List<String> = emptyList(),
    ): VoiceRequest = readings(
        query, focusExtra, artistExtra, albumExtra, titleExtra, playlistExtra, genreExtra, appLabels
    ).first()

    /**
     * Every plausible reading of the request, most likely first, without duplicates. Never empty:
     * a request for no particular item ("play some music") gives a single blank-named reading.
     */
    fun readings(
        query: String?,
        focusExtra: String? = null,
        artistExtra: String? = null,
        albumExtra: String? = null,
        titleExtra: String? = null,
        playlistExtra: String? = null,
        genreExtra: String? = null,
        appLabels: List<String> = emptyList(),
    ): List<VoiceRequest> {
        var text = (query ?: "").trim().lowercase().replace(Regex("""\s+"""), " ")
        text = if (text == "play") "" else text.removePrefix("play ").trim()
        text = stripAppLabels(text, appLabels)

        // "on <app>" may come before or after "on shuffle": strip both until nothing changes.
        var stripped = text
        var shuffle = false
        do {
            val before = stripped
            for (pattern in SHUFFLE_PATTERNS) {
                if (pattern.containsMatchIn(stripped)) {
                    stripped = pattern.replace(stripped, "").trim()
                    shuffle = true
                }
            }
            stripped = stripAppLabels(stripped, appLabels)
        } while (stripped != before)

        // "play some music", "shuffle my music", "shuffle": no particular item.
        if (stripped == "shuffle") {
            stripped = ""
            shuffle = true
        }
        if (stripped in GENERIC) stripped = ""

        val focus = parseFocus(focusExtra)
        val result = mutableListOf<VoiceRequest>()

        val decade = decadeReadings(stripped, focus, shuffle)

        // The structured extras are the most reliable: use them when present. A genre extra
        // with a decade in the text ("90s rock") is that genre within the decade.
        structuredRequest(focus, artistExtra, albumExtra, titleExtra, playlistExtra, genreExtra)
            ?.let { s ->
                val d = decade.firstOrNull()?.decade
                result += if (d != null && s.focus == VoiceFocus.GENRE) s.copy(shuffle = shuffle, decade = d)
                else s.copy(shuffle = shuffle)
            }

        if (FAVOURITES.matches(stripped)) {
            result += VoiceRequest(stripped, VoiceFocus.FAVOURITES, shuffle = shuffle)
        }

        // Nothing in particular asked for: don't read "shuffle my music" as a title.
        if (stripped.isEmpty() && result.isEmpty()) return listOf(VoiceRequest("", focus, shuffle = shuffle))

        result += decade
        result += textReadings(stripped, focus, shuffle)
        // The shuffle keyword may be part of a title after all ("shuffle by bombay bicycle club").
        if (shuffle && text != stripped) result += textReadings(text, focus, false)

        val distinct = result.filter { it.name.isNotBlank() || it.isDecadeOnly }.distinct()
        return distinct.ifEmpty { listOf(VoiceRequest("", focus, shuffle = shuffle)) }
    }

    private fun textReadings(text: String, focus: VoiceFocus, shuffle: Boolean): List<VoiceRequest> {
        val result = mutableListOf<VoiceRequest>()
        for ((pattern, patternFocus) in FOCUS_PATTERNS) {
            if (focus != VoiceFocus.ANY && focus != patternFocus) continue
            val match = pattern.matchEntire(text) ?: continue
            val name = match.groupValues[1].trim()
            if (name.isEmpty()) continue
            val request = VoiceRequest(name, patternFocus, shuffle = shuffle)
            result += splitByArtist(request)
            result += request
            break
        }
        // The text as said, in case a keyword is part of the name ("swan song", "song 2").
        val literal = VoiceRequest(text, focus, shuffle = shuffle)
        result += splitByArtist(literal)
        result += literal
        if (focus != VoiceFocus.ANY) result += literal.copy(focus = VoiceFocus.ANY)
        return result
    }

    /** "X by Y" readings, split at the first and the last " by ". */
    private fun splitByArtist(request: VoiceRequest): List<VoiceRequest> {
        if (request.focus != VoiceFocus.ANY && request.focus != VoiceFocus.ALBUM &&
            request.focus != VoiceFocus.TRACK
        ) return emptyList()
        if (request.artist != null) return emptyList()
        val matches = BY.findAll(request.name).toList()
        if (matches.isEmpty()) return emptyList()
        return listOf(matches.first(), matches.last()).distinct().mapNotNull { m ->
            val name = request.name.substring(0, m.range.first).trim()
            val artist = request.name.substring(m.range.last + 1).trim()
            if (name.isEmpty() || artist.isEmpty()) null
            else request.copy(name = name, artist = artist)
        }
    }

    /**
     * The assistant usually strips "on <app>", but be lenient in case it doesn't. Speech
     * recognition may space the name differently ("car jamming"), so spaces are optional.
     */
    private fun stripAppLabels(text: String, appLabels: List<String>): String {
        var result = text
        for (label in appLabels.sortedByDescending { it.length }) {
            val chars = label.lowercase().filter { !it.isWhitespace() }
            if (chars.isEmpty()) continue
            val pattern = chars.map { Regex.escape(it.toString()) }.joinToString("""\s*""")
            result = Regex("""\s+(?:on|in|using|with|from)\s+$pattern$""").replace(result, "").trim()
        }
        return result
    }

    private fun structuredRequest(
        focus: VoiceFocus,
        artist: String?,
        album: String?,
        title: String?,
        playlist: String?,
        genre: String?,
    ): VoiceRequest? {
        fun String?.v() = this?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            focus == VoiceFocus.PLAYLIST && playlist.v() != null ->
                VoiceRequest(playlist.v()!!, VoiceFocus.PLAYLIST)
            focus == VoiceFocus.ALBUM && album.v() != null ->
                VoiceRequest(album.v()!!, VoiceFocus.ALBUM, artist.v())
            focus == VoiceFocus.TRACK && title.v() != null ->
                VoiceRequest(title.v()!!, VoiceFocus.TRACK, artist.v())
            focus == VoiceFocus.ARTIST && artist.v() != null ->
                VoiceRequest(artist.v()!!, VoiceFocus.ARTIST)
            focus == VoiceFocus.GENRE && genre.v() != null ->
                VoiceRequest(genre.v()!!, VoiceFocus.GENRE)
            // No (usable) focus: use the most specific extra given.
            focus == VoiceFocus.ANY && playlist.v() != null ->
                VoiceRequest(playlist.v()!!, VoiceFocus.PLAYLIST)
            focus == VoiceFocus.ANY && title.v() != null ->
                VoiceRequest(title.v()!!, VoiceFocus.TRACK, artist.v())
            focus == VoiceFocus.ANY && album.v() != null ->
                VoiceRequest(album.v()!!, VoiceFocus.ALBUM, artist.v())
            focus == VoiceFocus.ANY && artist.v() != null ->
                VoiceRequest(artist.v()!!, VoiceFocus.ARTIST)
            focus == VoiceFocus.ANY && genre.v() != null ->
                VoiceRequest(genre.v()!!, VoiceFocus.GENRE)
            else -> null
        }
    }

    fun parseFocus(focus: String?): VoiceFocus = when (focus) {
        FOCUS_ARTIST -> VoiceFocus.ARTIST
        FOCUS_ALBUM -> VoiceFocus.ALBUM
        FOCUS_AUDIO -> VoiceFocus.TRACK
        FOCUS_PLAYLIST -> VoiceFocus.PLAYLIST
        FOCUS_GENRE -> VoiceFocus.GENRE
        else -> VoiceFocus.ANY
    }
}

/** A library item found for a voice request. */
data class VoiceCandidate(
    val id: String,
    val kind: VoiceFocus,
    val name: String,
    val artists: List<String> = emptyList(),
    /** For tracks: the album they're on. */
    val albumId: String? = null,
)

/** What to play for a voice request. */
sealed interface VoicePlan {
    val shuffle: Boolean

    data class Playlist(val id: String, override val shuffle: Boolean) : VoicePlan
    data class Album(val id: String, val startTrackId: String?, override val shuffle: Boolean) : VoicePlan
    /** All of an artist's tracks; always shuffled. */
    data class Artist(val id: String) : VoicePlan { override val shuffle = true }
    data class Track(val id: String, val albumId: String?, override val shuffle: Boolean) : VoicePlan
    /** Tracks of a genre, only from [decade] (its first year) if set; always shuffled. */
    data class Genre(val id: String, val decade: Int? = null) : VoicePlan { override val shuffle = true }
    /** Tracks from the whole library within a decade (its first year); always shuffled. */
    data class Decade(val decade: Int) : VoicePlan { override val shuffle = true }
    /** The user's favourite tracks. */
    data class Favourites(override val shuffle: Boolean) : VoicePlan
}

/**
 * A plan with how well it matched: [score] is [VoiceRanker.matchScore] of the chosen item, and
 * [coverage] how much of what was said the reading accounts for (to prefer "stand by me" as a
 * title over "stand" by "me" when both match equally well).
 */
data class RankedPlan(val plan: VoicePlan, val score: Int, val coverage: Int)

/**
 * Picks what to play among the search results. There is no way to ask the user, so when an
 * unqualified name matches several kinds of items this applies a fixed rule:
 * - the best name match wins (exact, then starts with, then contains, on whole words);
 * - an album and a track on it with the same name: play the album, starting at that track;
 * - other ties: playlist, then artist, then album, then track.
 */
object VoiceRanker {

    private val PRIORITY = listOf(
        VoiceFocus.PLAYLIST, VoiceFocus.ARTIST, VoiceFocus.ALBUM, VoiceFocus.TRACK, VoiceFocus.GENRE
    )

    /**
     * @param requireMatch only accept candidates whose name matches the request. Otherwise, when
     *   none does, Jellyfin's results are trusted as they are (it matches on more than names).
     */
    fun choose(
        request: VoiceRequest,
        candidates: List<VoiceCandidate>,
        requireMatch: Boolean = false,
    ): VoicePlan? = rank(request, candidates, requireMatch)?.plan

    fun rank(
        request: VoiceRequest,
        candidates: List<VoiceCandidate>,
        requireMatch: Boolean = false,
    ): RankedPlan? {
        var pool = candidates
        if (request.focus != VoiceFocus.ANY) pool = pool.filter { it.kind == request.focus }
        request.artist?.let { artist ->
            pool = pool.filter { c -> c.artists.any { matchScore(artist, it) > 0 } }
        }
        if (pool.isEmpty()) return null

        val scored = pool.map { it to matchScore(request.name, it.name) }
        val best = scored.maxOf { it.second }
        if (requireMatch && best == 0) return null
        val top = scored.filter { it.second == best }.map { it.first }
        val coverage = coverage(request)

        val albums = top.filter { it.kind == VoiceFocus.ALBUM }
        val titleTrack = top.firstOrNull { t ->
            t.kind == VoiceFocus.TRACK && albums.any { it.id == t.albumId }
        }
        if (titleTrack != null) {
            val plan = VoicePlan.Album(titleTrack.albumId!!, titleTrack.id, request.shuffle)
            return RankedPlan(plan, best, coverage)
        }

        // Stable: within a kind, Jellyfin's order is kept.
        val chosen = top.minBy { PRIORITY.indexOf(it.kind).let { i -> if (i < 0) PRIORITY.size else i } }
        val plan = when (chosen.kind) {
            VoiceFocus.PLAYLIST -> VoicePlan.Playlist(chosen.id, request.shuffle)
            VoiceFocus.ARTIST -> VoicePlan.Artist(chosen.id)
            VoiceFocus.ALBUM -> VoicePlan.Album(chosen.id, null, request.shuffle)
            VoiceFocus.TRACK -> VoicePlan.Track(chosen.id, chosen.albumId, request.shuffle)
            VoiceFocus.GENRE -> VoicePlan.Genre(chosen.id, request.decade)
            VoiceFocus.ANY, VoiceFocus.FAVOURITES -> return null
        }
        return RankedPlan(plan, best, coverage)
    }

    /**
     * Where the decade readings ("90s rock", "music from the 80s") rank: [named] is the best
     * match of the other readings, [decade] the plan of the decade readings (a genre that matched
     * within the decade, or the whole decade). Highest first:
     * 1. a reading that exactly names an item, by the usual rule above: the album "1977", the
     *    playlist "90s Rock" or the song "Summer of '69" win over the decade;
     * 2. the decade plan;
     * 3. a partial name match ("Best of 90s Rock" for "90s rock").
     */
    fun preferExact(named: RankedPlan?, decade: VoicePlan?): VoicePlan? =
        named?.takeIf { it.score == EXACT }?.plan ?: decade ?: named?.plan

    /** [matchScore] of the same name. */
    const val EXACT = 3

    /** How much of what was said a reading accounts for. */
    fun coverage(request: VoiceRequest): Int =
        normalize(request.name).length + (request.artist?.let { normalize(it).length } ?: 0)

    /** Best by score, then coverage; earlier (more likely) readings win ties. */
    fun best(ranked: List<RankedPlan?>): RankedPlan? {
        var best: RankedPlan? = null
        for (r in ranked) {
            if (r == null) continue
            if (best == null || r.score > best.score ||
                (r.score == best.score && r.coverage > best.coverage)
            ) best = r
        }
        return best
    }

    /**
     * On whole words: 3 = same name, 2 = name starts with the query, 1 = contains it,
     * 0 = neither. Names that only differ in spacing ("AC/DC", "acdc") are the same.
     */
    fun matchScore(query: String, name: String): Int {
        val q = normalize(query)
        val n = normalize(name)
        if (q.isEmpty() || n.isEmpty()) return 0
        return when {
            q == n || q.replace(" ", "") == n.replace(" ", "") -> 3
            n.startsWith("$q ") -> 2
            " $n ".contains(" $q ") -> 1
            else -> 0
        }
    }

    /**
     * Lowercase, no accents or punctuation, "&" as "and", no leading "the", single spaces.
     * Speech recognition gives "hip hop vibes" for a playlist named "Hip-Hop Vibes".
     */
    fun normalize(s: String): String {
        val decomposed = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("""\p{M}+"""), "")
        return decomposed
            .replace("&", " and ")
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
            .removePrefix("the ")
            .trim()
    }
}
