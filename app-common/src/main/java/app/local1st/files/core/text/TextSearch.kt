package app.local1st.files.core.text

import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Matches kept for one search. A letter in a large log has millions; nobody steps through them. */
const val MAX_TEXT_MATCHES = 200_000

private const val COLUMN_BITS = 16
private const val PUBLISH_NANOS = 100_000_000L
private const val CHECK_EVERY_ROWS = 1024
private const val WAIT_FOR_ROWS_MS = 50L

/** Where a match starts. It is as long as the query, over the end of a broken-up row if need be. */
data class TextMatch(val row: Int, val column: Int)

private fun pack(row: Int, column: Int): Long = (row.toLong() shl COLUMN_BITS) or column.toLong()

/**
 * What a search found, in document order: positions in the file's rows, or, once [EditDocument.find]
 * has put them together with the edited stretches, in the document's.
 *
 * The positions are packed longs in arrays that only grow, so a snapshot taken while the search is
 * still running costs nothing and stays valid.
 */
class TextMatches internal constructor(
    val query: String,
    private val pieces: List<Piece>,
    /** The whole document has been searched. */
    val complete: Boolean,
    /** There are more than [MAX_TEXT_MATCHES]. */
    val capped: Boolean = false,
) {
    /** Entries [from] until [to] of [at], their rows moved by [shift]. */
    internal class Piece(val at: LongArray, val from: Int, val to: Int, val shift: Int)

    private val starts = IntArray(pieces.size + 1).also { starts ->
        pieces.forEachIndexed { i, piece -> starts[i + 1] = starts[i] + piece.to - piece.from }
    }

    val size: Int get() = starts.last()

    operator fun get(i: Int): TextMatch {
        val packed = packed(i)
        return TextMatch((packed ushr COLUMN_BITS).toInt(), (packed and ((1L shl COLUMN_BITS) - 1)).toInt())
    }

    private fun packed(i: Int): Long {
        var p = 0
        while (i >= starts[p + 1]) p++
        val piece = pieces[p]
        return piece.at[piece.from + i - starts[p]] + (piece.shift.toLong() shl COLUMN_BITS)
    }

    /** The first match at or after a position: its index, or [size] when there is none. */
    fun firstFrom(row: Int, column: Int = 0): Int {
        val wanted = pack(row, column)
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (packed(mid) >= wanted) hi = mid else lo = mid + 1
        }
        return lo
    }

    fun indexOf(match: TextMatch): Int {
        val i = firstFrom(match.row, match.column)
        return if (i < size && get(i) == match) i else -1
    }

    /**
     * The parts of row [row], showing [text], that belong to matches. [previous] is the text of the
     * row before, for a match that began there. The text is checked again, as it may have been
     * edited since the search.
     */
    fun marks(row: Int, text: String, previous: () -> String?): List<Mark> {
        if (size == 0) return emptyList()
        val marks = ArrayList<Mark>()
        val first = firstFrom(row)
        if (first > 0) {
            val before = get(first - 1)
            // Only a broken-up row runs on into the next one, and only if it is about that long.
            if (before.row == row - 1 && before.column + query.length > MIN_BROKEN_ROW_CHARS) {
                val shown = previous()?.let { it.length - before.column } ?: query.length
                if (shown in 1 until query.length &&
                    text.regionMatches(0, query, shown, query.length - shown, ignoreCase = true)
                ) {
                    marks.add(Mark(before, 0, query.length - shown))
                }
            }
        }
        var i = first
        while (i < size) {
            val match = get(i++)
            if (match.row != row) break
            val end = minOf(match.column + query.length, text.length)
            if (end > match.column &&
                text.regionMatches(match.column, query, 0, end - match.column, ignoreCase = true)
            ) {
                marks.add(Mark(match, match.column, end))
            }
        }
        return marks
    }

    class Mark(val match: TextMatch, val start: Int, val end: Int)

    internal fun fileRows(from: Int, until: Int, shift: Int): Piece {
        val only = pieces.singleOrNull() ?: return Piece(LongArray(0), 0, 0, 0)
        return Piece(only.at, firstFrom(from), firstFrom(until), shift)
    }

    companion object {
        /** A row is only ever broken after about [MAX_ROW_BYTES], at most four to a character. */
        private const val MIN_BROKEN_ROW_CHARS = 1000

        val None = TextMatches("", emptyList(), complete = true)
    }
}

/** Collects the matches of [query], ignoring case, in rows handed to it in order. */
internal class RowSearch(private val query: String, private val limit: Int = MAX_TEXT_MATCHES) {
    private var found = LongArray(64)
    private var count = 0

    /** The end of the rows before, as far as a match may have begun there, and where it stood. */
    private var tail = ""
    private var tailAt = LongArray(0)

    private val first = query.first()
    private val lower = first.lowercaseChar()
    private val upper = first.uppercaseChar()

    var isFull = false
        private set

    /** [continues]: the row was broken off a longer line, so a match may run on into the next. */
    fun add(row: Int, text: String, continues: Boolean) {
        val joined = if (tail.isEmpty()) text else tail + text
        val before = tail.length
        fun at(i: Int): Long = if (i < before) tailAt[i] else pack(row, i - before)
        var next = 0
        while (!isFull) {
            val i = indexIn(joined, next)
            if (i < 0) break
            if (count == limit) {
                isFull = true
                break
            }
            if (count == found.size) found = found.copyOf(count * 2)
            found[count++] = at(i)
            next = i + query.length
        }
        if (continues) {
            val from = maxOf(next, joined.length - (query.length - 1))
            val places = LongArray(joined.length - from) { at(from + it) }
            tail = joined.substring(from)
            tailAt = places
        } else if (before > 0) {
            tail = ""
        }
    }

    fun piece(shift: Int = 0) = TextMatches.Piece(found, 0, count, shift)

    fun result(complete: Boolean) = TextMatches(query, listOf(piece()), complete, isFull)

    private fun indexIn(text: String, from: Int): Int {
        val last = text.length - query.length
        var i = from
        while (i <= last) {
            val c = text[i]
            if ((c == lower || c == upper || c.code > 127 && c.equals(first, ignoreCase = true)) &&
                text.regionMatches(i, query, 0, query.length, ignoreCase = true)
            ) {
                return i
            }
            i++
        }
        return -1
    }
}

/**
 * Finds [query] in every row, ignoring case, and hands on what there is a few times a second and
 * at the end. May run while [TextRowIndex.scan] does; it then keeps up with the scan. Nothing is
 * held but the positions, so it can go through a file of any size. Reads on the caller's (IO)
 * thread, and stops promptly when its coroutine is cancelled.
 */
@Throws(IOException::class)
suspend fun TextRowIndex.find(
    query: String,
    limit: Int = MAX_TEXT_MATCHES,
    onFound: (TextMatches) -> Unit,
) {
    val search = RowSearch(query, limit)
    val context = currentCoroutineContext()
    var next = 0
    var lastPublish = System.nanoTime()
    while (true) {
        // Read before the rows, never after, or the last ones of a scan that ends now are missed.
        val indexed = isComplete
        walkText(next) { row, text, continues ->
            search.add(row, text, continues)
            next = row + 1
            if (next % CHECK_EVERY_ROWS == 0) {
                context.ensureActive()
                val now = System.nanoTime()
                if (now - lastPublish >= PUBLISH_NANOS) {
                    lastPublish = now
                    onFound(search.result(complete = false))
                }
            }
            !search.isFull
        }
        if (indexed || search.isFull) break
        delay(WAIT_FOR_ROWS_MS)
    }
    onFound(search.result(complete = true))
}
