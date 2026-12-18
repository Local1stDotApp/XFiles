package app.local1st.files.core.aab

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

/** A file in the form an APK has it, without its bytes. */
internal class PackedFile(
    val path: String,
    val method: Int,
    val crc: Long,
    val packedSize: Long,
    val size: Long,
    val alignment: Int = 4,
)

/**
 * Makes [count] files on several threads while one takes them in their order. Unpacking and converting
 * takes longer than writing an APK, but an APK is written front to back.
 *
 * [make] is called with the number of a file and where to put it: [Output.start] first, then the bytes.
 * Files that are ready before their turn wait in memory, up to [BUDGET] bytes in all.
 */
internal class FilePipeline(private val count: Int, private val make: (Int, Output) -> Unit) : Closeable {

    private val lock = Object()
    private val outputs = Array(count) { Output(it) }
    private val freeBlocks = ConcurrentLinkedQueue<ByteArray>()

    // Guarded by the lock, like the state of the outputs.
    private var next = 0
    private var current = 0
    private var isClosed = false

    /** The size of all arrays that wait to be taken. */
    @Volatile
    internal var waiting = 0L
        private set

    private val threads = List(minOf(count, Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_THREADS))) {
        thread(name = "apk-files-$it") { work() }
    }

    inner class Output internal constructor(private val index: Int) {
        internal var file: PackedFile? = null
        internal val blocks = ArrayDeque<Block>()
        internal var isDone = false
        internal var error: Throwable? = null

        fun start(file: PackedFile) = synchronized(lock) {
            this.file = file
            lock.notifyAll()
        }

        /** An array to fill and [add], for a file of which [left] bytes are still to come. */
        fun block(left: Long): ByteArray =
            if (left < BLOCK) ByteArray(left.toInt()) else freeBlocks.poll() ?: ByteArray(BLOCK)

        /** Adds the first [size] bytes of [bytes], which then no longer belong to the caller. */
        fun add(bytes: ByteArray, size: Int = bytes.size): Unit = synchronized(lock) {
            // The file whose turn it is always gets on, or everyone would wait for everyone else.
            while (!isClosed && waiting + bytes.size > BUDGET && (index != current || blocks.size > 2)) lock.wait()
            if (isClosed) throw IOException("No longer needed")
            blocks += Block(bytes, size)
            waiting += bytes.size
            lock.notifyAll()
        }
    }

    internal class Block(val bytes: ByteArray, val size: Int) {
        var at = 0
    }

    private fun work() {
        while (true) {
            val index = synchronized(lock) { if (isClosed || next == count) return else next++ }
            val output = outputs[index]
            var error: Throwable? = null
            try {
                make(index, output)
            } catch (e: Throwable) {
                error = e
            }
            synchronized(lock) {
                output.error = error
                output.isDone = true
                lock.notifyAll()
            }
        }
    }

    /**
     * Takes file [index], the one after the last call's. [use] gets the file and what reads its bytes, with
     * the arguments and result of `InputStream.read`. Throws what [make] threw.
     */
    fun take(index: Int, use: (PackedFile, (ByteArray, Int, Int) -> Int) -> Unit) {
        val output = outputs[index]
        val file = synchronized(lock) {
            current = index
            lock.notifyAll()
            while (output.file == null && !output.isDone) lock.wait()
            output.error?.let { throw it }
            checkNotNull(output.file)
        }
        use(file) { to, offset, length ->
            val block = synchronized(lock) {
                while (output.blocks.isEmpty() && !output.isDone) lock.wait()
                output.error?.let { throw it }
                output.blocks.firstOrNull()
            }
            if (block == null) {
                -1
            } else {
                val n = minOf(length, block.size - block.at)
                System.arraycopy(block.bytes, block.at, to, offset, n)
                block.at += n
                if (block.at == block.size) {
                    if (block.bytes.size == BLOCK) freeBlocks += block.bytes
                    synchronized(lock) {
                        output.blocks.removeFirst()
                        waiting -= block.bytes.size
                        lock.notifyAll()
                    }
                }
                n
            }
        }
        // Whether the bytes were right only shows at their end.
        synchronized(lock) {
            while (!output.isDone) lock.wait()
            output.error?.let { throw it }
        }
    }

    /** Stops the threads and waits for them, so what [make] reads from can be closed. */
    override fun close() {
        synchronized(lock) {
            isClosed = true
            lock.notifyAll()
        }
        threads.forEach(Thread::join)
    }

    companion object {
        const val BLOCK = 256 * 1024

        /** Android gives an app 256 MB in all, and on some devices much less. */
        val BUDGET = minOf(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8)
        private const val MAX_THREADS = 4
    }
}
