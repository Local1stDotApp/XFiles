package app.local1st.files.core.fs

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What is inside a folder, all the way down. */
data class FolderTotals(
    val bytes: Long = 0L,
    val files: Long = 0L,
    val folders: Long = 0L,
    /** Files whose size the file system cannot tell. In [files], and missing from [bytes]. */
    val unsized: Long = 0L,
    /** Folders that could not be read, or not to the end. What they hold is missing here. */
    val unread: Long = 0L,
) {
    /** The folder takes [bytes] or more: something in it could not be counted. */
    val atLeast: Boolean get() = unsized > 0L || unread > 0L

    /** Not even the folder itself could be read, so there is nothing to tell about it. */
    val nothingRead: Boolean get() = unread > 0L && files == 0L && folders == 0L
}

/**
 * Whether counting [entry] tells what it takes. The groups of the app manager hold no files. The
 * kernel's file systems take no space, and [ALIAS_FOLDERS] would count the same files again and
 * again.
 */
internal fun hasFolderSize(entry: XEntry): Boolean = entry.isDir && when (entry.scheme) {
    XId.SCHEME_APPS -> false
    XId.SCHEME_ROOT -> {
        val path = entry.path.trim('/')
        path !in ALIAS_FOLDERS && path.substringBefore('/') !in KERNEL_FOLDERS
    }
    else -> true
}

private val KERNEL_FOLDERS = setOf("proc", "sys", "dev")

/** Where Android mounts one storage under several names; `/` holds them all. */
private val ALIAS_FOLDERS = setOf("", "mnt", "mnt/runtime", "data_mirror", "apex")

/**
 * Takes what [XFileSystem.tally] finds in a folder. Every call throws [CancellationException]
 * once nobody waits for the total, which ends a long tally.
 */
interface FolderTally {
    /** A file. [size] is negative when the file system cannot tell it. */
    fun file(size: Long)

    /**
     * A folder to be tallied by a call of its own, maybe on another thread. [key] is the folder
     * itself where [XEntry.id] only says one way to it: a key is tallied once.
     */
    fun folder(dir: XEntry, key: String? = null)

    /** Folders whose contents this same call adds. */
    fun folders(count: Long)

    /** Folders that could not be read, or not to the end. */
    fun unread(count: Long = 1L)
}

/**
 * Counts what is inside [dir]. [totals] grows while it runs.
 *
 * Reading a folder is mostly waiting, for the storage daemon or for a server, so several are read
 * at a time: as many as [dir]'s file system takes ([XFileSystem.tallyThreads]). The folder found
 * last is read first. That finishes one branch after another, so few folders wait at any time,
 * where level by level a whole level of the tree would.
 */
class FolderCount(
    private val registry: FsRegistry,
    private val dir: XEntry,
    private val clock: () -> Long = System::nanoTime,
) {
    private class Folder(val entry: XEntry, val key: String?, val listedBy: XFileSystem?)

    /** Guards everything below. */
    private val lock = Any()
    private val waiting = ArrayDeque<Folder>().apply { add(Folder(dir, key = null, listedBy = null)) }
    private val seen = HashSet<String>()

    /** What the finished calls found. */
    private var settled = FolderTotals()

    /** The calls under way. */
    private val parts = ArrayList<Part>()
    private var publishedAt = 0L

    private val _totals = MutableStateFlow(FolderTotals())

    /** What was counted so far, at most every [PUBLISH_NANOS] while [run] is on. */
    val totals: StateFlow<FolderTotals> = _totals

    /**
     * Counts until nothing is left, or until [roundNanos] are over. True when everything is
     * counted. After false, or after a cancelled call, the next one goes on from there.
     */
    suspend fun run(roundNanos: Long = Long.MAX_VALUE): Boolean = withContext(Dispatchers.IO) {
        val started = clock()
        coroutineScope {
            Round(this, isOver = { clock() - started >= roundNanos }).staff()
        }
        synchronized(lock) {
            publish()
            waiting.isEmpty()
        }
    }

    /** The workers of one [run]. */
    private inner class Round(private val scope: CoroutineScope, private val isOver: () -> Boolean) {
        private val most = registry.forEntry(dir).tallyThreads
        private var workers = 0

        /** One worker per folder waiting, as far as [most] goes. */
        fun staff() = synchronized(lock) {
            repeat(minOf(waiting.size, most - workers)) {
                workers++
                scope.launch {
                    while (true) {
                        ensureActive()
                        count(next() ?: break)
                    }
                }
            }
        }

        /** Null sends the worker home. [staff] calls for new ones when there is work again. */
        private fun next(): Folder? = synchronized(lock) {
            (if (isOver()) null else waiting.removeLastOrNull()).also { if (it == null) workers-- }
        }

        private fun count(folder: Folder) {
            val fs = registry.forEntry(folder.entry)
            val part = Part(scope.coroutineContext.job, fs)
            synchronized(lock) { parts += part }
            try {
                fs.tally(folder.entry, part, fromOwnListing = folder.listedBy === fs)
            } catch (e: CancellationException) {
                // Counted again from its start by the next run, so nothing of it may stay.
                synchronized(lock) {
                    parts -= part
                    waiting += folder
                }
                throw e
            } catch (_: Exception) {
                // Denied, gone, or a provider that failed. What it did give stays counted.
                part.broken()
            }
            settle(part)
            staff()
        }
    }

    /** What one call of [XFileSystem.tally] has found so far. */
    private inner class Part(private val job: Job, private val fs: XFileSystem) : FolderTally {
        private var bytes = 0L
        private var files = 0L
        private var folders = 0L
        private var unsized = 0L
        private var unread = 0L
        val found = ArrayList<Folder>()

        override fun file(size: Long) = add {
            files++
            if (size >= 0L) bytes += size else unsized++
        }

        override fun folder(dir: XEntry, key: String?) = add { found += Folder(dir, key, listedBy = fs) }

        override fun folders(count: Long) = add { folders += count }

        override fun unread(count: Long) = add { unread += count }

        /** [unread] once the call has ended, when there is nothing left to cancel. */
        fun broken() = synchronized(lock) { unread++ }

        fun totals() = FolderTotals(bytes, files, folders, unsized, unread)

        private inline fun add(change: () -> Unit) {
            job.ensureActive()
            synchronized(lock) {
                change()
                publishIfDue()
            }
        }
    }

    private fun settle(part: Part) = synchronized(lock) {
        parts -= part
        // Only now: a call that is cancelled must not leave its folders marked as seen.
        val fresh = part.found.filter { it.key == null || seen.add(it.key) }
        settled = settled + part.totals() + FolderTotals(folders = fresh.size.toLong())
        waiting += fresh
        publishIfDue()
    }

    /** Under [lock], as is [publish]. */
    private fun publishIfDue() {
        if (clock() - publishedAt >= PUBLISH_NANOS) publish()
    }

    private fun publish() {
        publishedAt = clock()
        _totals.value = parts.fold(settled) { sum, part -> sum + part.totals() }
    }

    private operator fun FolderTotals.plus(other: FolderTotals) = FolderTotals(
        bytes = bytes + other.bytes,
        files = files + other.files,
        folders = folders + other.folders,
        unsized = unsized + other.unsized,
        unread = unread + other.unread,
    )

    companion object {
        private const val PUBLISH_NANOS = 100_000_000L
    }
}
