package app.local1st.files.core.fs

import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Tells the system's media index what the app changed on shared storage.
 *
 * The manifest asks for raw external storage access. Without it MediaProvider writes an index
 * row for every file made, renamed or deleted through a path, about 14 ms each on a phone:
 * a copy of 3000 small files took 42 s, and takes 6 s with it. With it the index no longer
 * follows the app's changes, and a search of all storage and every other app read that index.
 * So each change is reported to [changed], and a scan brings the index in step with the disk.
 *
 * A scan of a folder takes in everything below it, and a scan of a path that is gone drops its
 * rows, so one path stands for a whole tree made, moved away or deleted. An operation reports
 * through a [Batch]: its paths wait until it is over, and a path under one already waiting is
 * not kept, which is what lets the folder a copy fills be scanned once, after its last file.
 * A change outside any batch is scanned at once.
 *
 * What waits is also in [journal], so a process that dies first scans it at its next start
 * ([replay]). A path scanned twice costs a little time and nothing else.
 */
class MediaIndexSync(
    private val journal: File,
    /** Starts scans of [paths] and calls back with each path once its scan is over. */
    private val scan: (paths: List<String>, scanned: (String) -> Unit) -> Unit,
    /** Whether the index covers a path at all. */
    private val indexed: (String) -> Boolean = ::isMediaIndexedPath,
) {
    private val lock = Any()

    /** Paths in open batches, all told. */
    private var waiting = 0

    /** Scans under way, counted: the same path can be sent again before its first scan ends. */
    private val scanning = HashMap<String, Int>()
    private var journalOut: FileOutputStream? = null

    /**
     * The batch of the operation running on this thread. An operation that is a coroutine
     * carries it across threads with `asContextElement`.
     */
    val current = ThreadLocal<Batch?>()

    /** The changes of one operation, scanned together when it [close]s. */
    inner class Batch : Closeable {
        private val paths = LinkedHashSet<String>()
        private var closed = false

        /** Under [lock]. False once closed: the change is then scanned on its own. */
        internal fun add(path: String): Boolean {
            if (closed) return false
            if (path in paths || underOneOf(path)) return true
            paths += path
            waiting++
            record(path)
            return true
        }

        private fun underOneOf(path: String): Boolean {
            var end = path.lastIndexOf('/')
            while (end > 0) {
                if (path.substring(0, end) in paths) return true
                end = path.lastIndexOf('/', end - 1)
            }
            return false
        }

        override fun close() {
            val send = synchronized(lock) {
                if (closed) return
                closed = true
                waiting -= paths.size
                paths.toList().also(::sending)
            }
            start(send)
        }
    }

    /** [path] was made, written, renamed away or deleted. Cheap enough to call per file. */
    fun changed(path: String) {
        val clean = if (path.length > 1) path.trimEnd('/') else path
        if (!indexed(clean)) return
        val batch = current.get()
        synchronized(lock) {
            if (batch != null && batch.add(clean)) return
            record(clean)
            sending(listOf(clean))
        }
        start(listOf(clean))
    }

    /** Scans what an earlier process reported and did not see scanned. */
    fun replay() {
        val left = try {
            if (!journal.isFile) return
            journal.readBytes().toString(Charsets.UTF_8).split(SEPARATOR).filter { it.isNotEmpty() }
        } catch (_: IOException) {
            return
        }
        // Through a batch, so the paths stay in the journal until their scans are over.
        val batch = Batch()
        synchronized(lock) { left.forEach { if (indexed(it)) batch.add(it) } }
        batch.close()
    }

    /** Under [lock]. */
    private fun sending(paths: List<String>) {
        for (path in paths) scanning[path] = (scanning[path] ?: 0) + 1
        if (paths.isEmpty() && scanning.isEmpty() && waiting == 0) clearJournal()
    }

    private fun start(paths: List<String>) {
        if (paths.isEmpty()) return
        try {
            scan(paths, ::scanned)
        } catch (_: RuntimeException) {
            // No provider to ask. The paths stay in the journal for the next start.
        }
    }

    private fun scanned(path: String) {
        synchronized(lock) {
            val left = (scanning[path] ?: return) - 1
            if (left > 0) scanning[path] = left else scanning.remove(path)
            if (scanning.isEmpty() && waiting == 0) clearJournal()
        }
    }

    /** Appended and left to the system to write out: only a power cut can lose it. */
    private fun record(path: String) {
        try {
            val out = journalOut ?: FileOutputStream(journal, true).also { journalOut = it }
            out.write((path + SEPARATOR).toByteArray(Charsets.UTF_8))
        } catch (_: IOException) {
            // Without the journal the scan still runs; it is only not repeated after a crash.
        }
    }

    private fun clearJournal() {
        try {
            journalOut?.close()
        } catch (_: IOException) {
        }
        journalOut = null
        journal.delete()
    }

    private companion object {
        /** No path holds a NUL; a newline is a legal part of a file name. */
        const val SEPARATOR = "\u0000"
    }
}

private val UNINDEXED_APP_DIRS = Regex("^/storage/(emulated/\\d+|[^/]+)/Android/(data|obb)(/.*)?$")

/**
 * Whether MediaStore keeps rows for [path]: a path on a storage volume, outside the app
 * folders it leaves out. The app's Recycle Bin is left out here as well. Its rows are of no use
 * to anyone, and a search of all storage already skips them.
 */
internal fun isMediaIndexedPath(path: String): Boolean =
    path.startsWith("/storage/") &&
        !TrashPaths.isUnderTrash(path) &&
        !UNINDEXED_APP_DIRS.matches(path)
