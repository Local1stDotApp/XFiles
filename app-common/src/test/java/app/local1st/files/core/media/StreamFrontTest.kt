package app.local1st.files.core.media

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamFrontTest {

    private val bytes = Random(5).nextBytes(200_000)

    /** Counts what is taken out, a little at a time, as from a connection. */
    private class Counted(bytes: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(bytes)
        var taken = 0
        override fun read(): Int = inner.read().also { if (it >= 0) taken++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            inner.read(b, off, minOf(len, 1000)).also { if (it > 0) taken += it }
    }

    @Test
    fun everyReaderStartsAtTheFront() {
        val front = StreamFront(ByteArrayInputStream(bytes), limit = bytes.size * 2)
        repeat(3) {
            assertArrayEquals(bytes, front.readBytes())
            assertEquals(-1, front.read())
            front.reset()
        }
        assertEquals(5_000L, front.skip(5_000))
        assertEquals(bytes[5_000].toInt() and 0xFF, front.read())
    }

    @Test
    fun onlyWhatIsAskedForIsFetched() {
        val source = Counted(bytes)
        val front = StreamFront(source, limit = 1 shl 20)
        assertEquals(0, source.taken)
        front.read(ByteArray(100))
        assertTrue("${source.taken}", source.taken <= 1000)
        front.reset()
        front.read(ByteArray(100))
        assertTrue("${source.taken}", source.taken <= 1000)
    }

    @Test
    fun itEndsAtTheLimit() {
        val source = Counted(bytes)
        val front = StreamFront(source, limit = 50_001)
        assertEquals(50_001, front.available())
        assertArrayEquals(bytes.copyOf(50_001), front.readBytes())
        assertEquals(0, front.available())
        assertEquals(50_001, source.taken)
        front.reset()
        // No further than there by skipping either.
        assertEquals(50_001L, front.skip(Long.MAX_VALUE))
        assertEquals(-1, front.read())
    }

    @Test
    fun nothingMoreIsFetchedOnceNobodyWaits() {
        var waiting = true
        val front = StreamFront(Counted(bytes), limit = 1 shl 20) { if (!waiting) throw CancellationException() }
        front.read(ByteArray(10))
        waiting = false
        assertThrows(CancellationException::class.java) { front.readBytes() }
    }
}
