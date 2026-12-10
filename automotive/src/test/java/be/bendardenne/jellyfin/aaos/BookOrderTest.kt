package be.bendardenne.jellyfin.aaos

import java.time.LocalDateTime
import java.util.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookOrderTest {

    private fun item(
        name: String,
        type: BaseItemKind = BaseItemKind.AUDIO_BOOK,
        index: Int? = null,
        parentIndex: Int? = null
    ) = BaseItemDto(
        id = UUID.randomUUID(),
        type = type,
        name = name,
        indexNumber = index,
        parentIndexNumber = parentIndex
    )

    private fun sorted(vararg names: String, type: BaseItemKind = BaseItemKind.AUDIO_BOOK) =
        names.map { item(it, type) }.shuffled().sortedWith(BookOrder.comparator).map { it.name }

    @Test
    fun discTwoBeforeDiscTen() {
        val names = listOf("Team of Rivals (Disc 1)", "Team of Rivals (Disc 2)", "Team of Rivals (Disc 10)")
        assertEquals(names, sorted(*names.toTypedArray(), type = BaseItemKind.FOLDER))
    }

    @Test
    fun misspelledDiscStillSortsByNumber() {
        val names = listOf("Book (Disc 33)", "Book (Disc 34}", "Book (Disc 35)")
        assertEquals(names, sorted(*names.toTypedArray(), type = BaseItemKind.FOLDER))
    }

    @Test
    fun hyphenatedTrackNumbers() {
        val names = listOf("1-01 Intro", "1-07 Chapter", "1-08 Chapter", "1-10 Chapter")
        assertEquals(names, sorted(*names.toTypedArray()))
    }

    @Test
    fun trackNumberInTheMiddle() {
        val names = listOf("05 ZenMotor 05", "05 ZenMotor 14", "10 ZenMotor 10")
        assertEquals(names, sorted(*names.toTypedArray()))
    }

    @Test
    fun leadingZerosAndSeparator() {
        val names = listOf("001 - Prologue", "002 - One", "010 - Ten", "100 - Epilogue")
        assertEquals(names, sorted(*names.toTypedArray()))
    }

    @Test
    fun parts() {
        assertEquals(listOf("Part 1", "Part 2"), sorted("Part 2", "Part 1"))
    }

    @Test
    fun audioBeforeFolders() {
        val result = listOf(item("A folder", BaseItemKind.FOLDER), item("Z track")).sortedWith(BookOrder.comparator)
        assertEquals(listOf("Z track", "A folder"), result.map { it.name })
    }

    @Test
    fun indexNumbersBeforeNames() {
        val result = listOf(
            item("a", index = 2, parentIndex = 1),
            item("b", index = 1, parentIndex = 2),
            item("c", index = 1, parentIndex = 1),
        ).sortedWith(BookOrder.comparator)
        assertEquals(listOf("c", "a", "b"), result.map { it.name })
    }

    @Test
    fun missingIndicesLast() {
        val result = listOf(
            item("a"),
            item("b", index = 3),
            item("c", index = 1, parentIndex = 1),
        ).sortedWith(BookOrder.comparator)
        assertEquals(listOf("c", "b", "a"), result.map { it.name })
    }

    @Test
    fun sortNameWinsOverName() {
        val first = BaseItemDto(id = UUID.randomUUID(), type = BaseItemKind.AUDIO_BOOK, name = "Z", sortName = "a")
        val second = item("B")
        assertTrue(BookOrder.comparator.compare(first, second) < 0)
    }

    private fun episode(
        name: String,
        path: String? = null,
        premiere: LocalDateTime? = null,
        created: LocalDateTime? = null
    ) = BaseItemDto(
        id = UUID.randomUUID(),
        type = BaseItemKind.AUDIO_BOOK,
        name = name,
        path = path,
        premiereDate = premiere,
        dateCreated = created
    )

    private fun newest(vararg items: BaseItemDto) =
        items.toList().shuffled().sortedWith(BookOrder.newestFirst).map { it.name }

    private val jan1 = LocalDateTime.of(2026, 1, 1, 0, 0)

    @Test
    fun datedFileNamesBeatDownloadTime() {
        val dec8 = episode("a", "/p/The Daily/2026-12-08 - A.mp3", jan1, LocalDateTime.of(2026, 12, 20, 0, 0))
        val dec9 = episode("b", "/p/The Daily/20261209_B.mp3", jan1, LocalDateTime.of(2026, 12, 10, 0, 0))
        assertEquals(listOf("b", "a"), newest(dec8, dec9))
    }

    @Test
    fun yearOnlyPremiereDateIsIgnored() {
        val early = episode("early", premiere = jan1, created = LocalDateTime.of(2026, 3, 1, 0, 0))
        val late = episode("late", premiere = jan1, created = LocalDateTime.of(2026, 5, 1, 0, 0))
        assertEquals(listOf("late", "early"), newest(early, late))
    }

    @Test
    fun fullPremiereDateIsUsed() {
        val a = episode("a", premiere = LocalDateTime.of(2026, 6, 2, 8, 0), created = LocalDateTime.of(2026, 1, 1, 5, 0))
        val b = episode("b", premiere = LocalDateTime.of(2026, 6, 1, 8, 0), created = LocalDateTime.of(2026, 9, 1, 0, 0))
        assertEquals(listOf("a", "b"), newest(a, b))
    }

    @Test
    fun mixedTiersCompareByDate() {
        val named = episode("named", "x/2026-03-05 Show.mp3")
        val premiere = episode("premiere", premiere = LocalDateTime.of(2026, 3, 6, 12, 0))
        val created = episode("created", created = LocalDateTime.of(2026, 3, 4, 12, 0))
        assertEquals(listOf("premiere", "named", "created"), newest(named, premiere, created))
    }

    @Test
    fun equalDatesFallBackToNameDescending() {
        assertEquals(listOf("Ep 10", "Ep 9"), newest(episode("Ep 9"), episode("Ep 10")))
    }

    @Test
    fun invalidDatesInNamesAreIgnored() {
        assertEquals(null, BookOrder.episodeDate(episode("2026-13-45 nope")))
    }
}
