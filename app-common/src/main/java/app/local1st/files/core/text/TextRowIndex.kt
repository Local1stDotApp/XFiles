package app.local1st.files.core.text

import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Row content longer than this is broken up, so one absurd line can still be laid out.
 *
 * A hard ceiling, not a preference: unwrapped, a row is laid out at its full width, and Compose
 * cannot represent a layout dimension over 262143 px — one past that throws rather than clipping.
 * At the viewer's monospace body size that is around 9900 characters on a normal screen and half
 * that at the largest font scale, so 4096 is the widest round number that survives any of them.
 * A line longer than this arrives as several rows; [lineCount] still counts it once.
 */
const val MAX_ROW_BYTES = 4096

private const val SCAN_BUFFER = 1 shl 18
private const val READ_BUFFER = 1 shl 16
private const val CHECK_EVERY_ROWS = 4096
private const val PUBLISH_NANOS = 100_000_000L
private const val NEWLINE = '\n'.code.toByte()
private const val CARRIAGE_RETURN = '\r'.code.toByte()

/** Bytes behind a text document, readable at any offset from any thread. */
interface ByteWindow : Closeable {
    /** Total bytes, fixed when the window is opened. */
    val size: Long

    /**
     * Reads up to [count] bytes at [offset] into [dest] starting at [destOffset];
     * returns how many were read, 0 at end of input.
     */
    @Throws(IOException::class)
    fun read(offset: Long, dest: ByteArray, destOffset: Int, count: Int): Int

    /**
     * Copies everything from [offset] on to [out], as far as the bytes go now: a file can have
     * grown past [size] since the window was opened.
     */
    @Throws(IOException::class)
    fun copyRest(offset: Long, out: OutputStream) = copyRange(offset, size, out)
}

/** Copies the bytes `[from, to)` to [out]. */
@Throws(IOException::class)
internal fun ByteWindow.copyRange(from: Long, to: Long, out: OutputStream) {
    val buffer = ByteArray(minOf(READ_BUFFER.toLong(), (to - from).coerceAtLeast(0L)).toInt())
    var at = from
    while (at < to) {
        val n = read(at, buffer, 0, minOf(buffer.size.toLong(), to - at).toInt())
        if (n <= 0) throw IOException("Unexpected end of file")
        out.write(buffer, 0, n)
        at += n
    }
}

/**
 * A local file, read through one shared channel. Reads are positional (`pread`), so the index
 * scan and the page reads the viewer makes while it runs do not queue behind one another on a
 * seek-then-read lock. Closing while a read is in flight ends that read with an
 * [java.nio.channels.AsynchronousCloseException], which its caller reports like any read error.
 */
class FileByteWindow(file: File) : ByteWindow {
    private val channel = FileChannel.open(file.toPath(), StandardOpenOption.READ)

    // Fixed at open: a row already on screen must keep meaning what it meant even if the file grows.
    override val size: Long = channel.size()

    override fun read(offset: Long, dest: ByteArray, destOffset: Int, count: Int): Int {
        if (offset >= size) return 0
        val want = minOf(count.toLong(), size - offset).toInt()
        val buf = ByteBuffer.wrap(dest, destOffset, want)
        var read = 0
        while (buf.hasRemaining()) {
            val n = channel.read(buf, offset + read)
            if (n < 0) break
            read += n
        }
        return read
    }

    override fun copyRest(offset: Long, out: OutputStream) {
        val buffer = ByteBuffer.allocate(READ_BUFFER)
        var at = offset
        while (true) {
            buffer.clear()
            val n = channel.read(buffer, at)
            if (n < 0) return
            out.write(buffer.array(), 0, n)
            at += n
        }
    }

    override fun close() = channel.close()
}

/**
 * Bytes already in memory: a stream's leading window, or decoded binary XML. Only the first
 * [length] bytes are shown, so a reader that over-read to detect truncation need not copy.
 */
class ArrayByteWindow(private val bytes: ByteArray, length: Int = bytes.size) : ByteWindow {
    override val size: Long = length.coerceIn(0, bytes.size).toLong()

    override fun read(offset: Long, dest: ByteArray, destOffset: Int, count: Int): Int {
        if (offset >= size) return 0
        val n = minOf(count.toLong(), size - offset).toInt()
        System.arraycopy(bytes, offset.toInt(), dest, destOffset, n)
        return n
    }

    override fun close() = Unit
}

/**
 * Maps the rows a text viewer shows onto a [ByteWindow] without ever holding the text: a 10 GB log
 * opens as fast as a small one and costs the same memory.
 *
 * A row ends at a newline or after [maxRowBytes] bytes, whichever comes first, so a file with no
 * newline at all is still a list of rows a text layout can measure. Only every stride-th row start
 * is remembered, and the stride doubles whenever the table fills up — the table therefore stays
 * under [maxCheckpoints] entries for any file size, at the price of a short forward scan to reach a
 * row between two checkpoints.
 *
 * [scan] runs once on an IO dispatcher and is cancellable; [rows] may be called concurrently from
 * others while it runs and sees every row [rowCount] has already reached.
 *
 * A finished table is small — a few hundred kilobytes for any file — and depends only on the
 * bytes, so [snapshot] can be kept and handed back to [restore] the next time the same file is
 * opened, which skips the scan altogether.
 */
class TextRowIndex(
    private val source: ByteWindow,
    val maxRowBytes: Int = MAX_ROW_BYTES,
    initialCheckpoints: Int = 1 shl 12,
    private val maxCheckpoints: Int = 1 shl 16,
    val charset: Charset = Charsets.UTF_8,
) {
    private val lock = Any()
    private var starts = LongArray(initialCheckpoints.coerceAtLeast(2))
    private var checkpointCount = 0
    private var stride = 1

    @Volatile private var rows = 0

    @Volatile private var lines = 0

    @Volatile private var scanned = 0L

    @Volatile private var done = false

    /** Rows found so far; grows while [scan] runs. */
    val rowCount: Int get() = rows

    /** Newline-delimited lines found so far — the count a row split into pieces must not inflate. */
    val lineCount: Int get() = lines

    val indexedBytes: Long get() = scanned
    val isComplete: Boolean get() = done
    val size: Long get() = source.size

    /** The finished table, or null while [scan] is still running. */
    fun snapshot(): TextRowIndexSnapshot? {
        if (!done) return null
        synchronized(lock) {
            return TextRowIndexSnapshot(
                maxRowBytes = maxRowBytes,
                charsetName = charset.name(),
                size = source.size,
                stride = stride,
                rowCount = rows,
                lineCount = lines,
                starts = starts.copyOf(checkpointCount),
            )
        }
    }

    /**
     * Adopts a table a previous [scan] of these same bytes produced, so no scan is needed. Refuses
     * a snapshot taken with other settings or of a source of another size — the caller is expected
     * to have matched the file already; this only guards against handing the wrong one over.
     */
    fun restore(snapshot: TextRowIndexSnapshot): Boolean {
        if (done || rows > 0) return false
        if (snapshot.size != source.size || snapshot.maxRowBytes != maxRowBytes) return false
        if (snapshot.charsetName != charset.name() || snapshot.stride < 1) return false
        if (snapshot.starts.isEmpty() != (snapshot.rowCount == 0)) return false
        synchronized(lock) {
            starts = snapshot.starts.copyOf(maxOf(snapshot.starts.size, 2))
            checkpointCount = snapshot.starts.size
            stride = snapshot.stride
        }
        lines = snapshot.lineCount
        rows = snapshot.rowCount
        scanned = source.size
        done = true
        return true
    }

    /**
     * Walks the whole source once, publishing progress through [onProgress] a few times a second.
     * Runs on the caller's (IO) thread and stops promptly when its coroutine is cancelled.
     */
    @Throws(IOException::class)
    suspend fun scan(onProgress: () -> Unit) {
        if (done) {
            onProgress()
            return
        }
        val splitter = RowSplitter(source, skipByteOrderMark(), maxRowBytes, SCAN_BUFFER, charset)
        var untilCheck = CHECK_EVERY_ROWS
        var lastPublish = 0L
        var unterminated = false
        while (rows < Int.MAX_VALUE) {
            if (!splitter.advance()) break
            noteRowStart(splitter.rowStart)
            if (splitter.newlineTerminated) lines++
            unterminated = !splitter.newlineTerminated
            if (--untilCheck == 0) {
                untilCheck = CHECK_EVERY_ROWS
                currentCoroutineContext().ensureActive()
                scanned = splitter.rowEnd
                val now = System.nanoTime()
                if (now - lastPublish >= PUBLISH_NANOS) {
                    lastPublish = now
                    onProgress()
                }
            }
        }
        // A file not ending in a newline still ends in a line.
        if (unterminated) lines++
        scanned = source.size
        done = true
        onProgress()
    }

    /**
     * Decodes up to [count] rows starting at row [first], clamped to what has been indexed.
     * Blocking IO: call from an IO dispatcher.
     */
    @Throws(IOException::class)
    fun rows(first: Int, count: Int): List<String> {
        val available = rows
        if (first < 0 || first >= available || count <= 0) return emptyList()
        val take = minOf(count, available - first)
        val anchor = synchronized(lock) {
            if (checkpointCount == 0) return emptyList()
            val checkpoint = minOf(first / stride, checkpointCount - 1)
            Anchor(checkpoint * stride, starts[checkpoint])
        }
        val splitter = RowSplitter(source, anchor.offset, maxRowBytes, READ_BUFFER, charset)
        val out = ArrayList<String>(take)
        var row = anchor.row
        while (out.size < take) {
            if (!splitter.advance()) break
            // Rows before [first] are the price of a sparse table: they are walked, not decoded.
            if (row >= first) out.add(splitter.text())
            row++
        }
        return out
    }

    /**
     * Absolute byte offset of the first byte of [row], or -1 if that row has not been indexed.
     * Blocking IO: call from an IO dispatcher.
     */
    @Throws(IOException::class)
    fun rowStart(row: Int): Long {
        val available = rows
        if (row < 0 || row >= available) return -1L
        val anchor = synchronized(lock) {
            if (checkpointCount == 0) return -1L
            val checkpoint = minOf(row / stride, checkpointCount - 1)
            Anchor(checkpoint * stride, starts[checkpoint])
        }
        if (anchor.row == row) return anchor.offset
        val splitter = RowSplitter(source, anchor.offset, maxRowBytes, READ_BUFFER, charset)
        var at = anchor.row
        while (at <= row) {
            if (!splitter.advance()) return -1L
            if (at == row) return splitter.rowStart
            at++
        }
        return -1L
    }

    /**
     * Hands the byte span of each indexed row from [first] on to [visit] — `[start, end)`, the
     * end being just past the row's terminator, so consecutive rows abut — until it returns
     * false or the indexed rows run out. One forward walk, so taking a stretch of rows costs
     * what reading it costs rather than a checkpoint lookup per row.
     * Blocking IO: call from an IO dispatcher.
     */
    @Throws(IOException::class)
    fun walkRows(first: Int, visit: (row: Int, start: Long, end: Long) -> Boolean) =
        walk(first, READ_BUFFER) { row, splitter -> visit(row, splitter.rowStart, splitter.rowEnd) }

    /**
     * Hands the text of each indexed row from [first] on to [visit] until it returns false or the
     * indexed rows run out. `continues` is true for a row broken off a longer line: the next row
     * goes on where it stops. Blocking IO: call from an IO dispatcher.
     */
    @Throws(IOException::class)
    fun walkText(first: Int, visit: (row: Int, text: String, continues: Boolean) -> Boolean) =
        walk(first, SCAN_BUFFER) { row, splitter -> visit(row, splitter.text(), !splitter.newlineTerminated) }

    private inline fun walk(first: Int, bufferSize: Int, visit: (row: Int, splitter: RowSplitter) -> Boolean) {
        val available = rows
        if (first < 0 || first >= available) return
        val anchor = synchronized(lock) {
            if (checkpointCount == 0) return
            val checkpoint = minOf(first / stride, checkpointCount - 1)
            Anchor(checkpoint * stride, starts[checkpoint])
        }
        val splitter = RowSplitter(source, anchor.offset, maxRowBytes, bufferSize, charset)
        var row = anchor.row
        while (row < available) {
            if (!splitter.advance()) return
            if (row >= first && !visit(row, splitter)) return
            row++
        }
    }

    /**
     * Records the start of the row about to be counted. Only [scan] calls this, so the table is
     * read here without the lock and only written under it — where [rows] reads it.
     */
    private fun noteRowStart(offset: Long) {
        if (rows % stride == 0) {
            synchronized(lock) {
                if (checkpointCount == starts.size) makeRoom()
                // makeRoom may have doubled the stride, which can drop this row from the table.
                if (rows % stride == 0) starts[checkpointCount++] = offset
            }
        }
        rows++
    }

    /** Doubles the table until it hits its ceiling, then halves its resolution instead. */
    private fun makeRoom() {
        if (starts.size < maxCheckpoints) {
            starts = starts.copyOf(minOf(starts.size * 2, maxCheckpoints))
            return
        }
        var write = 0
        var read = 0
        while (read < checkpointCount) {
            starts[write++] = starts[read]
            read += 2
        }
        checkpointCount = write
        stride *= 2
    }

    /** A UTF-8 BOM belongs to the encoding, not to the first line. */
    private fun skipByteOrderMark(): Long {
        if (charset != Charsets.UTF_8) return 0L
        if (source.size < 3) return 0L
        val head = ByteArray(3)
        if (source.read(0, head, 0, 3) < 3) return 0L
        val isBom = head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()
        return if (isBom) 3L else 0L
    }

    private class Anchor(val row: Int, val offset: Long)
}

/**
 * A finished [TextRowIndex] table: every stride-th row start plus the totals the scan produced.
 * Valid only for the exact bytes it was scanned from, which is the caller's to check.
 */
class TextRowIndexSnapshot(
    val maxRowBytes: Int,
    val charsetName: String,
    val size: Long,
    val stride: Int,
    val rowCount: Int,
    val lineCount: Int,
    val starts: LongArray,
)

/**
 * Walks a [ByteWindow] forward one row at a time. The row just produced sits in [buffer] between
 * [from] and [to] with its line terminator stripped, which lets an index scan skip decoding
 * altogether and lets a read decode straight out of the buffer.
 *
 * Boundaries depend only on the bytes and [maxRowBytes], never on where the walk started — so
 * resuming from a checkpoint reproduces exactly the rows the full scan found.
 */
private class RowSplitter(
    private val source: ByteWindow,
    startOffset: Long,
    private val maxRowBytes: Int,
    bufferSize: Int,
    private val charset: Charset,
) {
    // Two rows' worth at minimum: a whole row must fit after a top-up, or it could never complete.
    private val buffer = ByteArray(maxOf(bufferSize, maxRowBytes * 2))
    private var bufferStart = startOffset
    private var fill = 0
    private var pos = 0

    private var from = 0
    private var to = 0

    /** Absolute offset of the row's first byte. */
    var rowStart = 0L
        private set

    /** Absolute offset just past the row and its terminator — where the next row starts. */
    var rowEnd = 0L
        private set

    /** False for the file's last row when it has no newline, and for a row broken up by length. */
    var newlineTerminated = false
        private set

    fun advance(): Boolean {
        if (fill - pos <= maxRowBytes) topUp()
        if (pos == fill) return false
        val start = pos
        val limit = minOf(fill, start + maxRowBytes)
        var i = start
        while (i < limit && buffer[i] != NEWLINE) i++
        rowStart = bufferStart + start
        from = start
        if (i < limit) {
            // A newline inside the row's byte budget: content stops before it, the row eats it.
            newlineTerminated = true
            to = if (i > start && buffer[i - 1] == CARRIAGE_RETURN) i - 1 else i
            pos = i + 1
        } else if (i < fill) {
            // Content filled its budget with bytes still to come. If all that follows is this
            // line's own terminator then the line simply ended here, and treating it as broken
            // would invent a blank row after it; otherwise break it, but never mid-character.
            val crlf = buffer[i] == CARRIAGE_RETURN && i + 1 < fill && buffer[i + 1] == NEWLINE
            newlineTerminated = crlf || buffer[i] == NEWLINE
            to = when {
                crlf -> i
                // The budget ran out on the newline itself, so the carriage return of a CRLF is
                // the last byte of the content rather than the first of the terminator.
                buffer[i] == NEWLINE ->
                    if (i > start && buffer[i - 1] == CARRIAGE_RETURN) i - 1 else i
                else -> characterBoundary(start, i)
            }
            pos = when {
                crlf -> i + 2
                newlineTerminated -> i + 1
                else -> to
            }
        } else {
            // Input ended on the budget. The break is the end of the file, so there is no next
            // character to keep whole — and no byte at [i] to look at, which reading one anyway
            // would turn into a boundary that depends on the buffer size rather than the bytes.
            newlineTerminated = false
            to = i
            pos = i
        }
        rowEnd = bufferStart + pos
        return true
    }

    fun text(): String = String(buffer, from, to - from, charset)

    /**
     * Pulls a forced break back to the start of the character it lands inside, so splitting a
     * long line does not leave a replacement glyph on either side of the seam.
     */
    private fun characterBoundary(start: Int, breakAt: Int): Int {
        if (charset == Charsets.UTF_8) {
            var i = breakAt
            var back = 0
            while (i > start && back < 4 && (buffer[i].toInt() and 0xC0) == 0x80) {
                i--
                back++
            }
            return if (i > start && back in 1..3) i else breakAt
        }
        val pos = charsetConsumedEnd(buffer, start, breakAt, charset)
        return if (pos > start) pos else breakAt
    }

    /** Slides the unread bytes to the front and refills, so the next row is contiguous. */
    private fun topUp() {
        if (pos > 0) {
            System.arraycopy(buffer, pos, buffer, 0, fill - pos)
            bufferStart += pos
            fill -= pos
            pos = 0
        }
        while (fill < buffer.size) {
            val n = source.read(bufferStart + fill, buffer, fill, buffer.size - fill)
            if (n <= 0) break
            fill += n
        }
    }
}
