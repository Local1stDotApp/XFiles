package app.local1st.files.core.media

import java.io.InputStream

/**
 * The first [limit] bytes of a stream that only reads on, kept so that [reset] can go back to
 * the start of it: a picture's header is read by more than one reader. Nothing is fetched before
 * somebody asks for it. [alive] throws to stop a read that nobody waits for any more.
 */
internal class StreamFront(
    private val source: InputStream,
    private val limit: Int,
    private val alive: () -> Unit = {},
) : InputStream() {
    private var kept = ByteArray(minOf(limit, 16 * 1024))
    private var count = 0
    private var at = 0

    /** Fetches on until there is something to read; false at the end. */
    private fun fetched(): Boolean {
        if (at < count) return true
        if (count == limit) return false
        if (count == kept.size) kept = kept.copyOf(minOf(limit.toLong(), kept.size * 2L).toInt())
        alive()
        val read = source.read(kept, count, kept.size - count)
        if (read <= 0) return false
        count += read
        return true
    }

    override fun read(): Int = if (fetched()) kept[at++].toInt() and 0xFF else -1

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fetched()) return -1
        val taken = minOf(length, count - at)
        System.arraycopy(kept, at, target, offset, taken)
        at += taken
        return taken
    }

    override fun skip(n: Long): Long {
        var left = n
        while (left > 0L && fetched()) {
            val step = minOf(left, (count - at).toLong()).toInt()
            at += step
            left -= step
        }
        return n - left.coerceAtLeast(0L)
    }

    /** What can still be read here. ExifInterface goes no further than this into a HEIF file. */
    override fun available(): Int = limit - at

    override fun reset() {
        at = 0
    }

    override fun close() = source.close()
}
