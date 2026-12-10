package be.bendardenne.jellyfin.aaos

import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import java.time.LocalDate
import java.time.LocalDateTime

object BookOrder {

    /** Audio before folders, then disc and track number, then natural order of the name. */
    val comparator: Comparator<BaseItemDto> =
        compareBy<BaseItemDto> { it.type == BaseItemKind.FOLDER }
            .thenBy(nullsLast()) { it.parentIndexNumber }
            .thenBy(nullsLast()) { it.indexNumber }
            .thenComparator { a, b -> natural(a.sortName ?: a.name ?: "", b.sortName ?: b.name ?: "") }

    private val NAME_DATE =
        Regex("(?<!\\d)((?:19|20)\\d{2})([-_.]?)(0[1-9]|1[0-2])\\2(0[1-9]|[12]\\d|3[01])(?!\\d)")

    /** An episode's date: from its file or item name, else a non-Jan-1 premiere date, else DateCreated. */
    fun episodeDate(dto: BaseItemDto): LocalDateTime? {
        val named = listOfNotNull(dto.path?.substringAfterLast('/'), dto.name).firstNotNullOfOrNull {
            NAME_DATE.find(it)?.groupValues
        }
        if (named != null) {
            return LocalDate.of(named[1].toInt(), named[3].toInt(), named[4].toInt()).atStartOfDay()
        }
        val premiere = dto.premiereDate?.takeIf { it != LocalDateTime.of(it.year, 1, 1, 0, 0) }
        return premiere ?: dto.dateCreated
    }

    /** Newest episode first; ties and undated items by name, descending. */
    val newestFirst: Comparator<BaseItemDto> =
        compareByDescending<BaseItemDto, LocalDateTime?>(nullsFirst()) { episodeDate(it) }
            .thenComparator { a, b -> natural(b.sortName ?: b.name ?: "", a.sortName ?: a.name ?: "") }

    fun natural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val startA = i
                val startB = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val x = a.substring(startA, i).trimStart('0')
                val y = b.substring(startB, j).trimStart('0')
                val c = if (x.length != y.length) x.length.compareTo(y.length) else x.compareTo(y)
                if (c != 0) return c
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }
}
