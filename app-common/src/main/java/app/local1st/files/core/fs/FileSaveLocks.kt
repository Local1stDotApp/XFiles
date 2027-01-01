package app.local1st.files.core.fs

import java.io.File
import java.util.Locale
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One lock per file, for whatever rewrites the file or clears away the temporary files a save
 * keeps beside it. Without it, opening a file or copying its folder takes the temporary file of a
 * save under way for the remains of one that was cut off, and two saves of one file mix up
 * theirs. A save of another file never waits.
 */
internal object FileSaveLocks {
    private class Entry {
        val lock = ReentrantLock()
        var users = 0
    }

    private val entries = HashMap<String, Entry>()

    fun <T> withLock(file: File, block: () -> T): T {
        val key = keyOf(file)
        val entry = synchronized(entries) { entries.getOrPut(key) { Entry() }.also { it.users++ } }
        try {
            return entry.lock.withLock(block)
        } finally {
            synchronized(entries) { if (--entry.users == 0) entries.remove(key) }
        }
    }

    /**
     * The temporary files are named after the file and lie in its folder, so that is what two
     * paths have to agree on: the folder resolved, as shared storage has several names, and the
     * file's own name as it is, link or not. Shared storage takes `A.txt` and `a.txt` for one.
     */
    private fun keyOf(file: File): String {
        val parent = file.absoluteFile.parentFile
        val folder = parent?.let { runCatching { it.canonicalPath }.getOrDefault(it.path) }.orEmpty()
        return "$folder/${file.name.lowercase(Locale.ROOT)}"
    }
}
