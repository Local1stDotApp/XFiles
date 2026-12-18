package app.local1st.files.core.aab

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePipelineTest {

    @Test(timeout = 60_000)
    fun filesComeInTheirOrder_whateverTheirSize() {
        // Empty ones, small ones and one larger than everything that may wait.
        val sizes = List(300) { if (it == 150) FilePipeline.BUDGET.toInt() + 12_345 else it * 1_000 % 700_000 }
        pipeline(sizes).use { pipeline ->
            for (index in sizes.indices) pipeline.take(index) { file, read ->
                assertEquals("file$index", file.path)
                assertArrayEquals(content(index, sizes[index]), readAll(read))
            }
        }
    }

    @Test(timeout = 60_000)
    fun whatWaitsStaysWithinTheBudget() {
        // Thousands of tiny files take up no more than a few large ones.
        for (size in listOf(10, 3_000_000)) {
            val count = if (size == 10) 20_000 else 100
            pipeline(List(count) { size }).use { pipeline ->
                var before = -1L
                while (pipeline.waiting != before) {
                    before = pipeline.waiting
                    Thread.sleep(200)
                }
                assertTrue("${pipeline.waiting}", pipeline.waiting <= FilePipeline.BUDGET)
                for (index in 0 until count) pipeline.take(index) { _, read -> assertEquals(size, readAll(read).size) }
                assertEquals(0L, pipeline.waiting)
            }
        }
    }

    @Test(timeout = 60_000)
    fun anErrorStopsAtItsFile_evenAfterTheLastByte() {
        for (atTheEnd in listOf(false, true)) {
            val pipeline = FilePipeline(5) { index, output ->
                if (index == 3 && !atTheEnd) throw IOException("broken")
                output.start(PackedFile("file$index", ZipEntry.STORED, 0, 4, 4))
                output.add(ByteArray(4))
                if (index == 3) throw IOException("broken")
            }
            pipeline.use {
                for (index in 0 until 3) it.take(index) { _, read -> readAll(read) }
                assertEquals("broken", assertThrows(IOException::class.java) { it.take(3) { _, read -> readAll(read) } }.message)
            }
        }
    }

    @Test(timeout = 60_000)
    fun closingEndsTheThreads_whileTheyWait() {
        val running = AtomicInteger()
        val pipeline = FilePipeline(50) { _, output ->
            running.incrementAndGet()
            try {
                output.start(PackedFile("file", ZipEntry.STORED, 0, 1L shl 40, 1L shl 40))
                while (true) output.add(output.block(Long.MAX_VALUE))
            } finally {
                running.decrementAndGet()
            }
        }
        while (pipeline.waiting < FilePipeline.BUDGET / 2) Thread.sleep(10)
        pipeline.close()
        assertEquals(0, running.get())
    }

    private fun content(index: Int, size: Int) = ByteArray(size) { (it * 31 + index).toByte() }

    private fun pipeline(sizes: List<Int>) = FilePipeline(sizes.size) { index, output ->
        val content = content(index, sizes[index])
        output.start(PackedFile("file$index", ZipEntry.STORED, 0, content.size.toLong(), content.size.toLong()))
        var at = 0
        while (at < content.size) {
            val block = output.block((content.size - at).toLong())
            // Streams don't always fill what they are given.
            val n = minOf(block.size, content.size - at, 200_000)
            System.arraycopy(content, at, block, 0, n)
            output.add(block, n)
            at += n
        }
    }

    private fun readAll(read: (ByteArray, Int, Int) -> Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(100_000)
        while (true) {
            val n = read(buffer, 0, buffer.size)
            if (n < 0) return out.toByteArray()
            out.write(buffer, 0, n)
        }
    }
}
