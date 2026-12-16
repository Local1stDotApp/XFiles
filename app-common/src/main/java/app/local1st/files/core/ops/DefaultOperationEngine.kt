package app.local1st.files.core.ops

import app.local1st.files.core.fs.ArchiveFileSystem
import app.local1st.files.core.fs.EditorSiblingScan
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.FsRegistry
import app.local1st.files.core.fs.HiddenBin
import app.local1st.files.core.fs.LocalFileSystem
import app.local1st.files.core.fs.MediaIndexSync
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.TrashRecord
import app.local1st.files.core.fs.TrashStore
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XFileSystem
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.requireSafeEntryName
import app.local1st.files.core.util.FileTypes
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val COPY_BUFFER_SIZE = 128 * 1024

/** Case fold for overwrite-all memory. Locale.ROOT so Turkish I/ı does not split one name. */
internal fun restoreBatchPathKey(path: String): String =
    path.trimEnd('/').lowercase(Locale.ROOT)

/** Minimum interval between StateFlow progress publications (~10 updates/s). */
private const val PUBLISH_INTERVAL_NANOS = 100_000_000L

/** Characters not allowed in FAT/exFAT filenames; an app's label becomes the copied file's name. */
private val ILLEGAL_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")

/** Shared empty stream for zip directory entries. */
private val EMPTY_INPUT: InputStream get() = object : InputStream() {
    override fun read(): Int = -1
}

/**
 * Executes [FileOp]s, one coroutine per op on [Dispatchers.IO].
 *
 * Scheme routing rules used throughout:
 *  - `registry.forEntry(e)` resolves the fs used to browse *into* `e` (an ARCHIVE file
 *    routes to the zip fs), so it is used for `list`/`mkdir`/`openOut` on containers.
 *  - `registry.forScheme(e.scheme)` resolves the fs that owns `e` *as a node*, so it is
 *    used for `openIn`/`delete`: copying an ARCHIVE file streams its raw bytes via the
 *    file fs, while a `zip://` source (an entry inside an archive) streams decompressed
 *    content via the zip fs.
 */
class DefaultOperationEngine(
    private val scope: CoroutineScope,
    private val registry: FsRegistry,
    private val cacheDir: File,
    private val trash: TrashStore = TrashStore(volumes = { emptyList() }),
    /** Scans what each operation changed once it is over. Null where nothing needs it. */
    private val index: MediaIndexSync? = null,
) : OperationEngine {

    private val nextId = AtomicLong(1L)

    private val _active = MutableStateFlow<List<RunningOp>>(emptyList())
    override val active: StateFlow<List<RunningOp>> = _active

    private val _events = MutableSharedFlow<OpEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<OpEvent> = _events

    override fun submit(op: FileOp): RunningOp {
        val running = RunningOpImpl(nextId.getAndIncrement(), titleFor(op))
        // LAZY start so `running.job` is assigned before the coroutine can observe it.
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            execute(op, running)
        }
        running.job = job
        _active.update { it + running }
        job.start()
        return running
    }

    /** [run] with the operation's changes to the media index held until it is over. */
    private suspend fun execute(op: FileOp, running: RunningOpImpl) {
        val batch = index?.Batch()
        try {
            if (index == null || batch == null) {
                run(op, running)
            } else {
                // The file systems report on whichever thread the coroutine is resumed on.
                withContext(index.current.asContextElement(batch)) { run(op, running) }
            }
        } finally {
            batch?.close()
        }
    }

    private suspend fun run(op: FileOp, running: RunningOpImpl) {
        val dirty = LinkedHashSet<String>()
        // What a delete moved to a bin, as rows Restore takes. Kept when the delete then
        // fails part-way, so the user can still take back what did move.
        val binned = ArrayList<XEntry>()
        try {
            val message = when (op) {
                is FileOp.Copy -> runCopy(op, running, dirty)
                is FileOp.Delete -> runDelete(op, running, dirty, binned)
                is FileOp.Restore -> runRestore(op, running, dirty)
                is FileOp.Compress -> runCompress(op, running, dirty)
                is FileOp.Extract -> runExtract(op, running, dirty)
            }
            running.finish(OpState.DONE)
            _events.tryEmit(
                OpEvent(
                    message,
                    success = true,
                    dirtyDirIds = dirty.toSet(),
                    undo = binned.takeIf { it.isNotEmpty() }?.let { FileOp.Restore(it.toList()) },
                ),
            )
        } catch (e: CancellationException) {
            running.finish(OpState.CANCELLED)
            _events.tryEmit(
                OpEvent("${verbFor(op)} cancelled", success = false, dirtyDirIds = dirty.toSet()),
            )
            throw e
        } catch (e: Exception) {
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            running.finish(OpState.FAILED, error = reason)
            _events.tryEmit(
                OpEvent(
                    "${verbFor(op)} failed: $reason",
                    success = false,
                    dirtyDirIds = dirty.toSet(),
                    undo = binned.takeIf { it.isNotEmpty() }?.let { FileOp.Restore(it.toList()) },
                ),
            )
        } finally {
            _active.update { list -> list.filterNot { it === running } }
        }
    }

    // ----------------------------------------------------------------- Copy / Move

    private suspend fun runCopy(
        op: FileOp.Copy,
        t: RunningOpImpl,
        dirty: MutableSet<String>,
    ): String {
        val destDir = op.destDir
        val destFs = registry.forEntry(destDir)
        // Destination names listed once; names we write are added to the set as we go,
        // which is equivalent to re-listing after each write for conflict purposes.
        val destNames = NameSet(destDir)
        destNames += destFs.list(destDir).map { it.name }
        // Listings hide this name. A fast rename onto it would become the live bin.
        if (isConcealedBinName(destDir, TrashPaths.DIR_NAME)) destNames += TrashPaths.DIR_NAME
        dirty += destDir.id

        // Guard: never copy/move a container into itself or one of its own descendants;
        // that recurses on a live listing and fills the disk with nested copies.
        val validSources = op.sources.filterNot { isSelfOrInside(destDir, it) }
        if (op.move) {
            validSources.firstOrNull { !canMoveSource(it) }?.let { blocked ->
                throw IOException("Cannot move ${blocked.name}")
            }
        }
        val rejected = op.sources.size - validSources.size

        // Move fast path: same-backend rename when the target name is free.
        // Conflicts take the slow path so the user still gets the conflict dialog.
        var movedFast = 0
        val pending = ArrayList<XEntry>(validSources.size)
        val siblings = EditorSiblingScan()
        // Copy, share, and open read these paths. A cut-off save's ready sibling is the
        // real bytes. One listing per source folder, not one per source.
        markRecovered(trash.recoverTruncatedEdits(validSources.mapNotNull(::localPathOf)), dirty)
        // Those of this operation. Two of its sources may have one name, as in copyTree.
        val placed = NameSet(destDir)
        for (src in validSources) {
            t.ensureActive()
            if (op.move && src.name !in destNames &&
                tryMoveWithin(src, destDir, src.name, destNames, progress = false, t = t)
            ) {
                movedFast++
                placed += src.name
                XId.parent(src.id)?.let(dirty::add)
                forgetTrash(src, dirty)
            } else {
                pending += src
            }
        }

        // Installed apps copy out as an installable package: a single .apk, or every split
        // bundled into one .apks. Resolve each app's APKs once here so the scan total, the
        // output name, and the copy itself all agree on what's being written.
        val appExports = HashMap<String, AppExport>()
        val perSource = pending.map { src ->
            if (src.kind == EntryKind.APP) {
                val export = appExportFor(src).also { appExports[src.id] = it }
                ScanTotals(export.totalBytes, 1)
            } else {
                scanTree(src, t, carryBin = op.move)
            }
        }
        t.setTotals(
            totalBytes = perSource.sumOf { it.bytes },
            totalItems = perSource.sumOf { it.items } + movedFast,
        )
        if (movedFast > 0) t.itemsDone(movedFast)
        t.setState(OpState.RUNNING)

        var remembered: ConflictChoice? = null
        var processed = movedFast
        // A source inside an archive has its folders made in its turn; its files wait for
        // one pass over the archive. See ArchiveFill.
        val fill = ArchiveFill(destDir, t, dirty)
        try {
            for ((i, src) in pending.withIndex()) {
                t.ensureActive()
                var name = appExports[src.id]?.name ?: src.name
                if (isConcealedBinName(destDir, name)) {
                    name = uniqueName(name, src.isDir, destNames)
                }
                val fromArchive = fill.reads(src)
                // Anything copied the usual way comes after the sources before it, as it always
                // did. A name still waiting has to be on disk before it is asked about.
                if (!fromArchive || name in fill.names) fill.write()
                var displaced: TrashRecord? = null
                var copiedApp = false
                var movedWithin = false
                try {
                    // What was moved here a moment ago is gone from where it was. "Overwrite all" is not meant for it.
                    if (op.move && name in placed) name = uniqueName(name, src.isDir, destNames)
                    if (name in destNames) {
                        val choice = remembered ?: t.awaitConflict(Conflict(src, name)).let { res ->
                            if (res.applyToAll) remembered = res.choice
                            res.choice
                        }
                        when (choice) {
                            ConflictChoice.SKIP -> {
                                t.skipItems(perSource[i])
                                continue
                            }
                            ConflictChoice.OVERWRITE -> {
                                // Overwriting a dir replaces it wholesale, not per child.
                                // Overwriting the source itself would destroy the bytes we
                                // are about to read, so skip instead.
                                val existing = childNamed(destDir, name)
                                val destChildId = existing?.id ?: XId.child(destDir, name)
                                val ontoSource = (existing != null && isSelfOrInside(src, existing)) ||
                                    destChildId == src.id ||
                                    src.id.startsWith("$destChildId/") ||
                                    (foldsNames(src) && destChildId.equals(src.id, ignoreCase = true) &&
                                        (XId.parent(src.id) == XId.parent(destChildId) ||
                                            foldsParentCase(src)))
                                if (ontoSource) {
                                    t.skipItems(perSource[i])
                                    continue
                                }
                                if (existing != null) displaced = displaceForOverwrite(existing, dirty)
                            }
                            ConflictChoice.RENAME -> name = uniqueName(name, src.isDir, destNames)
                        }
                    }
                    val export = appExports[src.id]
                    if (export != null) {
                        copyAppPackage(src, destDir, name, export, t)
                        copiedApp = true
                    } else if (fromArchive) {
                        fill.add(src, name)
                        // The occupant is the fill's to purge or put back from here on.
                        fill.replaced(displaced, name)
                        displaced = null
                    } else if (op.move && tryMoveWithin(
                            src, destDir, name, destNames, progress = true, totals = perSource[i], t = t,
                        )
                    ) {
                        movedWithin = true
                    } else {
                        copyTree(src, destDir, name, t, carryBin = op.move)
                    }
                    if (displaced != null) {
                        try {
                            trash.purge(displaced)
                        } catch (_: IOException) {
                            // The replacement is already in place. The occupant stays recoverable.
                        }
                        dirty += XId.TRASH_ROOT
                    }
                } catch (failure: Exception) {
                    undoOverwrite(displaced, destDir, name)
                    throw failure
                }
                destNames += name
                placed += name
                // An app isn't a real file on a writable fs — there's nothing to remove after a "move".
                if (op.move && !copiedApp) {
                    if (!movedWithin) deleteMovedSource(src, destDir, name, siblings)
                    forgetTrash(src, dirty)
                    XId.parent(src.id)?.let(dirty::add)
                }
                processed++
            }
            fill.write()
        } catch (failure: Exception) {
            fill.undo()
            throw failure
        }
        return when {
            rejected > 0 && processed == 0 -> "Cannot copy a folder into itself"
            rejected > 0 -> "${if (op.move) "Moved" else "Copied"} ${countLabel(processed)} ($rejected skipped)"
            else -> "${if (op.move) "Moved" else "Copied"} ${countLabel(processed)}"
        }
    }

    private fun tryMoveWithin(
        src: XEntry,
        destDir: XEntry,
        name: String,
        destNames: MutableSet<String>,
        progress: Boolean,
        t: RunningOpImpl,
        totals: ScanTotals? = null,
    ): Boolean {
        if (src.scheme != destDir.scheme) return false
        if (destDir.kind == EntryKind.ARCHIVE) return false
        // Sidecar display names are not filesystem names and may contain a slash.
        if (!isSafeFastRenameName(name)) return false
        val moved = try {
            registry.forEntry(destDir).moveWithin(src, destDir, name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (_: Exception) {
            return false
        } ?: return false
        destNames += moved.name
        if (progress) {
            val bytes = (totals?.bytes ?: src.size).coerceAtLeast(0L)
            val items = (totals?.items ?: 1).coerceAtLeast(1)
            if (bytes > 0) t.bytesDone(bytes)
            t.itemsDone(items)
            t.current(moved.name)
        }
        return true
    }

    private fun copyTree(
        src: XEntry,
        destParent: XEntry,
        name: String,
        t: RunningOpImpl,
        carryBin: Boolean,
    ) {
        // A bin row's display name can contain a slash. Joining it would escape destParent.
        if (!isSafeFastRenameName(name)) throw IOException("Invalid name: $name")
        t.ensureActive()
        t.current(src.name)
        if (src.isDir) {
            val newDir = registry.forEntry(destParent).mkdir(destParent, name)
            t.itemsDone(1)
            // A folder on Google Drive may hold two files of one name, and one on a server "a" beside
            // "A". The second must not land on the first: a move deletes both where they were.
            val taken = NameSet(newDir)
            for (child in childrenForTransfer(src, carryBin)) {
                val childName = if (child.name in taken) uniqueName(child.name, child.isDir, taken) else child.name
                taken += childName
                copyTree(child, newDir, childName, t, carryBin)
            }
        } else {
            copyFile(src, destParent, name, t)
            t.itemsDone(1)
        }
    }

    private fun copyFile(src: XEntry, destParent: XEntry, name: String, t: RunningOpImpl) {
        // A bin-symlink copy that fails before the link exists must not delete
        // the name overwrite already removed, so it runs before any cleanup is armed.
        if (copyVolumeBinSymlink(src, destParent, name)) return
        val destFs = registry.forEntry(destParent)
        val destId = XId.child(destParent, name)
        if (writesOntoSource(src, destId, destFs)) {
            val bytes = src.size.coerceAtLeast(0L)
            if (bytes > 0) t.bytesDone(bytes)
            return
        }
        val srcFs = registry.forScheme(src.scheme)
        val input = srcFs.openIn(src)
        val output = try {
            openDestOutput(destFs, destParent, name)
        } catch (t: Throwable) {
            runCatching { input.close() }
            throw t
        }
        var sourceOk = false
        try {
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                t.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                output.write(buffer, 0, n)
                t.bytesDone(n.toLong())
            }
            sourceOk = true
        } finally {
            // The source closes first: if that fails, the copy is not kept.
            try {
                input.close()
            } catch (closeErr: Throwable) {
                sourceOk = false
                throw closeErr
            } finally {
                finishAndCleanup(output, destParent, name, commit = sourceOk)
            }
        }
    }

    /**
     * Copies the link node. [LocalFileSystem.openIn] refuses a bin symlink because
     * a stream would be the live target, and that refusal used to abort the whole tree.
     */
    private fun copyVolumeBinSymlink(src: XEntry, destParent: XEntry, name: String): Boolean {
        if (src.scheme != XId.SCHEME_FILE || destParent.scheme != XId.SCHEME_FILE) return false
        if (!isSafeFastRenameName(name)) return false
        val roots = trash.mountedVolumes().map { it.rootPath }
        if (!TrashPaths.isVolumeBinSymlink(src.path, roots)) return false
        val dest = File(destParent.localPath ?: destParent.path, name).toPath()
        // exists() stays true after a successful SD/USB delete. Replace that node
        // instead of failing and leaving the overwritten name gone.
        Files.copy(
            File(src.path).toPath(),
            dest,
            LinkOption.NOFOLLOW_LINKS,
            StandardCopyOption.REPLACE_EXISTING,
        )
        index?.changed(dest.toString())
        return true
    }

    // ----------------------------------------------------------------- App package

    /**
     * Copies an installed app out as an *installable* package: a single `.apk` when the app has
     * no splits, or all of its APKs (base + splits) bundled into one `.apks` when it does — a
     * lone base APK of a split app can't be installed on its own. To grab just one split, the
     * user expands the app and copies that APK explicitly (an ordinary file copy).
     */
    private fun copyAppPackage(
        app: XEntry,
        destParent: XEntry,
        name: String,
        export: AppExport,
        t: RunningOpImpl,
    ) {
        t.ensureActive()
        t.current(app.name)
        if (export.apks.isEmpty()) throw IOException("No APK found for '${app.name}'")
        val destFs = registry.forEntry(destParent)
        var completed = false
        val output = openDestOutput(destFs, destParent, name)
        try {
            if (export.bundled) writeApksBundle(export, output, t) else streamApk(export.apks.first(), output, t)
            completed = true
        } finally {
            finishAndCleanup(output, destParent, name, commit = completed)
        }
        t.itemsDone(1)
    }

    private fun streamApk(apk: File, out: OutputStream, t: RunningOpImpl) {
        FileInputStream(apk).use { input ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                t.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                t.bytesDone(n.toLong())
            }
        }
    }

    /** Bundles all of an app's APKs into one `.apks` zip (STORED — APKs don't recompress). */
    private fun writeApksBundle(export: AppExport, out: OutputStream, t: RunningOpImpl) {
        val offset = t.doneBytesSnapshot()
        val sources = export.apks.map { apk ->
            ZipTurbo.ZipSource(apk.name, isDir = false, apk.lastModified(), { FileInputStream(apk) }, apk.length())
        }
        val done = AtomicLong(0)
        val publisher = scope.launch { while (isActive) { t.setBytesDone(offset + done.get()); delay(120) } }
        // Parallel scatter buffers to cacheDir; fall back to sequential when temp space is tight.
        val useParallel = export.totalBytes < cacheDir.usableSpace
        try {
            if (useParallel) {
                ZipTurbo.createZip(sources, out, cacheDir, onBytes = { done.set(it) }, isCancelled = { !t.isActive() })
            } else {
                ZipTurbo.createZipSequential(sources, out, onBytes = { done.set(it) }, isCancelled = { !t.isActive() })
            }
        } catch (e: Exception) {
            if (!t.isActive()) throw CancellationException("cancelled")
            throw e
        } finally {
            publisher.cancel()
        }
        t.setBytesDone(offset + done.get())
    }

    /**
     * Resolves how [app] copies out: the APK files backing it (base first, then splits) and the
     * export filename. Names it after the app's label so copies don't all land as `base.apk`.
     */
    private fun appExportFor(app: XEntry): AppExport {
        val apks = runCatching { registry.forEntry(app).list(app) }
            .getOrDefault(emptyList())
            .filter { !it.isDir && it.extension == "apk" }
            .mapNotNull { it.localPath?.let(::File)?.takeIf(File::isFile) }
            .ifEmpty { listOfNotNull(app.localPath?.let(::File)?.takeIf(File::isFile)) }
        val label = sanitizeFileName(app.name)
            .ifBlank { app.path.substringAfterLast('/').ifBlank { "app" } }
        val ext = if (apks.size > 1) "apks" else "apk"
        return AppExport("$label.$ext", apks, apks.sumOf { it.length() })
    }

    private fun sanitizeFileName(name: String): String =
        ILLEGAL_FILENAME_CHARS.replace(name, "_").trim().trimEnd('.', ' ')

    // ----------------------------------------------------------------- Delete

    private fun runDelete(
        op: FileOp.Delete,
        t: RunningOpImpl,
        dirty: MutableSet<String>,
        binned: MutableList<XEntry>,
    ): String {
        // A trash is one rename, so don't walk the tree just to count it.
        val trashMounted = if (op.permanent) null else trash.mountedVolumes()
        val toBin = op.sources.map { src -> trashMounted != null && trash.canTrash(src, trashMounted) }
        val perSource = op.sources.mapIndexed { i, src -> if (toBin[i]) 1 else countTree(src, t) }
        t.setTotals(totalBytes = 0L, totalItems = perSource.sum())
        t.setState(OpState.RUNNING)
        // Merge cut-off saves for the whole selection first: one listing per folder
        // instead of one per file, and nothing has moved yet if a merge fails. A folder's
        // ready copies are inside it and move with it, so folders are not walked.
        trash.recoverTruncatedEdits(
            op.sources.filterIndexed { i, src -> toBin[i] && !src.isDir }.map { it.localPath ?: it.path },
        )
        var deleted = 0
        var trashed = 0
        val siblings = EditorSiblingScan()
        for ((i, src) in op.sources.withIndex()) {
            t.ensureActive()
            t.current(src.name)
            if (toBin[i]) {
                binned += trashMoved(src, dirty, recoverEdits = false)
                trashed += perSource[i]
            } else if (trashLate(op, src)) {
                // The mount list used to count the tree can miss a volume that
                // finishes mounting during that walk. Do not unlink it.
                binned += trashMoved(src, dirty)
                trashed += 1
            } else {
                if (trash.blocksUnresolved(src)) throw IOException("Storage is still mounting")
                // The dialog already promised a bin move. A later read-only or
                // settled mount must not turn that into an unlink.
                if (op.mustTrash || src.id in op.trashableIds) {
                    throw IOException("Cannot move ${src.name} to the Recycle Bin")
                }
                val claimed = localPathOf(src)?.let(trash::claimBinBytes)
                try {
                    deleteSource(src, siblings)
                    forgetTrash(src, dirty)
                } finally {
                    if (claimed != null) trash.releaseBinBytes(claimed)
                }
                deleted += perSource[i]
            }
            XId.parent(src.id)?.let(dirty::add)
            t.itemsDone(perSource[i])
        }
        return when {
            trashed > 0 && deleted == 0 -> "Moved ${countLabel(trashed)} to the Recycle Bin"
            trashed > 0 -> "Moved ${countLabel(trashed)} to the Recycle Bin, deleted ${countLabel(deleted)}"
            else -> "Deleted ${countLabel(deleted)}"
        }
    }

    private suspend fun runRestore(
        op: FileOp.Restore,
        t: RunningOpImpl,
        dirty: MutableSet<String>,
    ): String {
        t.setTotals(totalBytes = 0L, totalItems = op.sources.size)
        t.setState(OpState.RUNNING)
        var restored = 0
        var skipped = 0
        var remembered: ConflictChoice? = null
        // Paths this batch already put back. Overwrite-all must not trash those and then
        // report every item restored.
        val restoredHere = HashSet<String>()
        for (src in op.sources) {
            t.ensureActive()
            t.current(src.name)
            val path = src.localPath ?: src.path
            val record = trash.lookup(path) ?: throw IOException("Cannot restore ${src.name}")
            // A symlink parent must fail before overwrite trashes whatever the link points at.
            if (!trash.restoreTargetIsReal(record)) {
                throw IOException("Cannot restore ${src.name}")
            }
            val planned = trash.plannedParent(record)
            val parentEntry = XEntry(
                id = XId.file(planned.absolutePath),
                name = planned.name.ifEmpty { planned.absolutePath },
                isDir = true,
                kind = EntryKind.DIR,
                localPath = planned.absolutePath,
            )
            val destNames = NameSet(parentEntry)
            // File.list misses children that only the stored grant names. list() unions them.
            val listed = runCatching {
                registry.forEntry(parentEntry).list(parentEntry).map { it.name }
            }.getOrNull()
            if (listed != null) destNames.addAll(listed)
            else if (planned.isDirectory) planned.list()?.let(destNames::addAll)
            val parentKey = pathKey(planned.absolutePath)
            for (restoredPath in restoredHere) {
                val prefix = "$parentKey/"
                if (!restoredPath.startsWith(prefix)) continue
                val rest = restoredPath.removePrefix(prefix)
                if ('/' !in rest) destNames += rest
            }
            var name = record.name
            // The file currently at the original name. Put it in the bin first so a failed
            // restore can move it back; never unlink it.
            var displaced: TrashRecord? = null
            try {
                if (name in destNames) {
                    val choice = remembered ?: t.awaitConflict(Conflict(src, name)).let { res ->
                        if (res.applyToAll) remembered = res.choice
                        res.choice
                    }
                    when (choice) {
                        ConflictChoice.SKIP -> {
                            skipped++
                            t.itemsDone(1)
                            continue
                        }
                        ConflictChoice.OVERWRITE -> {
                            val existing = childNamed(parentEntry, name)
                                ?: symlinkOccupant(parentEntry, name)
                            val occupantPath = existing?.let { it.localPath ?: it.path }
                            val claimed = File(planned, name).absolutePath
                            // stat can miss a file this batch just wrote via SAF.
                            if (restoredHereCovers(claimed, restoredHere) ||
                                (occupantPath != null && restoredHereCovers(occupantPath, restoredHere))
                            ) {
                                name = uniqueName(name, src.isDir, destNames)
                            } else if (existing != null) {
                                displaced = trash.trash(existing)
                                dirty += XId.TRASH_ROOT
                                // Restore may still fail. The folder already lost this name.
                                dirty += parentEntry.id
                            }
                        }
                        ConflictChoice.RENAME -> name = uniqueName(name, src.isDir, destNames)
                    }
                }
                val parent = trash.restoreParent(record)
                // NameSet already folded case. The listing spelling can still differ.
                val vacated = displaced != null && name.equals(displaced.name, ignoreCase = true)
                trash.restore(record, name, vacated = vacated)
                restoredHere += pathKey(File(parent, name).absolutePath)
                restored++
                dirty += XId.TRASH_ROOT
                ancestorIds(parent, record.volumeRoot).forEach(dirty::add)
                t.itemsDone(1)
            } catch (cancelled: CancellationException) {
                restoreDisplaced(displaced)
                throw cancelled
            } catch (failure: Exception) {
                restoreDisplaced(displaced)
                throw failure
            }
        }
        return if (skipped > 0) {
            "Restored ${countLabel(restored)} ($skipped skipped)"
        } else {
            "Restored ${countLabel(restored)}"
        }
    }

    private fun pathKey(path: String): String = restoreBatchPathKey(path)

    /** True when this batch already restored [occupantPath] or a file inside it. */
    private fun restoredHereCovers(occupantPath: String, restoredHere: Set<String>): Boolean {
        val key = pathKey(occupantPath)
        val prefix = "$key/"
        return restoredHere.any { it == key || it.startsWith(prefix) }
    }

    /** The destination folder, created when the original parent was removed with the file. */
    private fun ancestorIds(parent: File, volumeRoot: String): List<String> {
        val ids = ArrayList<String>()
        var cursor: File? = parent
        while (cursor != null) {
            ids += XId.file(cursor.absolutePath)
            if (TrashPaths.samePath(cursor.path, volumeRoot)) break
            cursor = cursor.parentFile
        }
        return ids
    }

    /** Best-effort count for progress scaling; real errors surface from delete itself. */
    private fun countTree(entry: XEntry, t: RunningOpImpl): Int {
        t.ensureActive()
        var count = 1
        if (entry.isDir) {
            t.current(entry.name)
            val children = try {
                registry.forEntry(entry).list(entry)
            } catch (_: IOException) {
                emptyList()
            }
            for (child in children) count += countTree(child, t)
        }
        return count
    }

    // ----------------------------------------------------------------- Compress

    private suspend fun runCompress(
        op: FileOp.Compress,
        t: RunningOpImpl,
        dirty: MutableSet<String>,
    ): String {
        val destDir = op.destDir
        val destFs = registry.forEntry(destDir)
        val destNames = NameSet(destDir)
        destNames += destFs.list(destDir).map { it.name }
        // Listings hide this name. Cleanup must not treat a failed zip as that directory.
        if (isConcealedBinName(destDir, TrashPaths.DIR_NAME)) destNames += TrashPaths.DIR_NAME
        dirty += destDir.id
        markRecovered(trash.recoverTruncatedEdits(op.sources.mapNotNull(::localPathOf)), dirty)

        val perSource = op.sources.map { scanTree(it, t, carryBin = false) }
        val totalBytes = perSource.sumOf { it.bytes }
        t.setTotals(
            totalBytes = totalBytes,
            totalItems = perSource.sumOf { it.items },
        )

        // Nobody typed this name, so a taken one gets a number rather than a question.
        var archiveName = op.archiveName
        if (archiveName in destNames || isConcealedBinName(destDir, archiveName)) {
            archiveName = uniqueName(archiveName, isDir = false, taken = destNames)
        }
        t.setState(OpState.RUNNING)
        t.current(archiveName)

        // The output archive lives in destDir; if a source folder contains destDir we must
        // not zip the archive into itself (read-while-write loop until the disk fills).
        val outputId = XId.child(destDir, archiveName)
        val sources = ArrayList<ZipTurbo.ZipSource>()
        for (src in op.sources) collectZipSources(src, src.name, outputId, sources)

        // The parallel scatter creator buffers compressed data in cacheDir; when there isn't
        // enough temp space, stream sequentially instead of risking a full internal disk.
        val useParallel = totalBytes < cacheDir.usableSpace

        val done = java.util.concurrent.atomic.AtomicLong(0)
        val publisher = scope.launch { while (isActive) { t.setBytesDone(done.get()); delay(120) } }
        var completed = false
        val rawOut = destFs.openOut(destDir, archiveName)
        try {
            if (useParallel) {
                ZipTurbo.createZip(
                    sources = sources,
                    out = rawOut,
                    cacheDir = cacheDir,
                    onBytes = { done.set(it) },
                    isCancelled = { !t.isActive() },
                )
            } else {
                ZipTurbo.createZipSequential(
                    sources = sources,
                    out = rawOut,
                    onBytes = { done.set(it) },
                    isCancelled = { !t.isActive() },
                )
            }
            completed = true
        } catch (e: Exception) {
            if (!t.isActive()) throw CancellationException("cancelled")
            throw e
        } finally {
            publisher.cancel()
            finishAndCleanup(rawOut, destDir, archiveName, commit = completed)
        }
        t.setBytesDone(done.get())
        return "Created $archiveName"
    }

    /** Flattens a source subtree into [ZipTurbo.ZipSource]s with archive-relative paths. */
    private fun collectZipSources(
        entry: XEntry,
        relPath: String,
        outputId: String,
        out: MutableList<ZipTurbo.ZipSource>,
    ) {
        if (entry.id == outputId) return
        if (entry.isDir) {
            out += ZipTurbo.ZipSource(relPath, isDir = true, entry.mtime, { EMPTY_INPUT })
            for (child in childrenForTransfer(entry, carryBin = false)) {
                collectZipSources(child, "$relPath/${child.name}", outputId, out)
            }
        } else {
            val fs = registry.forScheme(entry.scheme)
            out += ZipTurbo.ZipSource(relPath, isDir = false, entry.mtime, { fs.openIn(entry) }, entry.size)
        }
    }

    // ----------------------------------------------------------------- Extract

    private suspend fun runExtract(
        op: FileOp.Extract,
        t: RunningOpImpl,
        dirty: MutableSet<String>,
    ): String {
        val archive = op.archive
        val destDir = op.destDir
        dirty += destDir.id

        val archiveFile = archive.localPath?.let(::File)
        val zipFamily =
            archive.extension in setOf("zip", "zipx", "jar", "apk", "aab") + FileTypes.apkBundleExtensions

        // Fast path: parallel multi-handle extraction to a local directory.
        val directLocalWrites = (registry.forScheme(XId.SCHEME_FILE) as? LocalFileSystem)
            ?.supportsDirectBulkWrites(destDir) ?: true
        if (zipFamily && archiveFile != null && archiveFile.isFile &&
            destDir.scheme == XId.SCHEME_FILE && directLocalWrites
        ) {
            val destFile = File(destDir.path)
            if (!destFile.isDirectory && !destFile.mkdirs()) {
                throw IOException("Cannot create ${destDir.name}")
            }
            t.current(archive.name)
            t.setTotals(totalBytes = ZipTurbo.totalUncompressed(archiveFile), totalItems = 0)
            t.setState(OpState.RUNNING)

            val done = java.util.concurrent.atomic.AtomicLong(0)
            val publisher = scope.launch { while (isActive) { t.setBytesDone(done.get()); delay(120) } }
            try {
                ZipTurbo.extractZip(
                    archiveFile = archiveFile,
                    destDir = destFile,
                    onBytes = { done.set(it) },
                    isCancelled = { !t.isActive() },
                )
            } catch (e: Exception) {
                if (!t.isActive()) throw CancellationException("cancelled")
                throw e
            } finally {
                publisher.cancel()
                // ZipTurbo writes the files itself. Part of them are there when it fails, too.
                index?.changed(destFile.path)
            }
            t.setBytesDone(done.get())
            return "Extracted ${archive.name}"
        }

        // Everything else (7z/tar/rar/…, or a zip going somewhere ZipTurbo can't write): folders
        // first, then the files in one pass over the archive.
        val archiveRoot = archive.copy(kind = EntryKind.ARCHIVE)
        val archiveFs = registry.forEntry(archiveRoot)
        val children = archiveFs.list(archiveRoot)
        val perSource = children.map { scanTree(it, t, carryBin = false) }
        t.setTotals(perSource.sumOf { it.bytes }, perSource.sumOf { it.items })
        t.setState(OpState.RUNNING)
        val taken = NameSet(destDir)
        taken += registry.forEntry(destDir).list(destDir).map { it.name }
        if (isConcealedBinName(destDir, TrashPaths.DIR_NAME)) taken += TrashPaths.DIR_NAME
        val targets = HashMap<String, Pair<XEntry, String>>()
        // The archive's path as the ids of its entries have it.
        val archivePath = if (archiveRoot.scheme == XId.SCHEME_ZIP) {
            XId.zipArchivePath(archiveRoot.id)
        } else {
            archiveRoot.localPath ?: archiveRoot.path
        }
        for (child in children) {
            val childName = if (isConcealedBinName(destDir, child.name)) {
                uniqueName(child.name, child.isDir, taken).also { taken += it }
            } else {
                child.name
            }
            if (archiveFs is ArchiveFileSystem) {
                planExtract(child, destDir, childName, t, targets)
            } else {
                copyTree(child, destDir, childName, t, carryBin = false)
            }
        }
        if (archiveFs is ArchiveFileSystem) {
            // Archive order, so a tar.xz or a solid 7z/RAR decodes once rather than once per file.
            archiveFs.forEachFile(archiveRoot) { innerPath, input ->
                val (parent, name) = targets.remove(XId.zip(archivePath, innerPath)) ?: return@forEachFile
                t.ensureActive()
                t.current(name)
                writeFile(input, parent, name, t)
                t.itemsDone(1)
            }
            targets.keys.firstOrNull()?.let {
                throw IOException("Cannot extract ${XId.zipInnerPath(it)} from ${archive.name}")
            }
        }
        return "Extracted ${archive.name}"
    }

    /**
     * The files of one copy that are inside archives. Opening each on its own opens its
     * archive again every time, and a tar.gz or a solid 7z is then decoded from the top once
     * per file. So a source inside an archive only has its folders made when its turn comes
     * ([add]); [write] streams the files of all such sources in one pass over each archive.
     */
    private inner class ArchiveFill(
        private val destDir: XEntry,
        private val t: RunningOpImpl,
        private val dirty: MutableSet<String>,
    ) {
        /** Entry id to the folder and the name its bytes go to. */
        private val targets = HashMap<String, Pair<XEntry, String>>()

        /** What the sources still waiting replaced in [destDir], and under which name. */
        private val displaced = ArrayList<Pair<TrashRecord, String>>()

        /** The names in [destDir] that sources still waiting take. */
        val names: MutableSet<String> = NameSet(destDir)

        fun reads(src: XEntry): Boolean =
            src.scheme == XId.SCHEME_ZIP && registry.forScheme(XId.SCHEME_ZIP) is ArchiveFileSystem

        fun add(src: XEntry, name: String) {
            names += name
            planExtract(src, destDir, name, t, targets)
        }

        fun replaced(occupant: TrashRecord?, name: String) {
            if (occupant != null) displaced += occupant to name
        }

        fun write() {
            if (targets.isNotEmpty()) {
                val archives = registry.forScheme(XId.SCHEME_ZIP) as ArchiveFileSystem
                archives.readFiles(targets.keys.toList()) { id, input ->
                    val (parent, name) = targets.remove(id) ?: return@readFiles
                    t.ensureActive()
                    t.current(name)
                    writeFile(input, parent, name, t)
                    t.itemsDone(1)
                }
                targets.keys.firstOrNull()?.let { throw IOException("Cannot copy ${it.substringAfterLast('/')}") }
            }
            for ((occupant, _) in displaced) {
                try {
                    trash.purge(occupant)
                } catch (_: IOException) {
                    // The replacement is already in place. The occupant stays recoverable.
                }
                dirty += XId.TRASH_ROOT
            }
            displaced.clear()
            names.clear()
        }

        /** After a failure: every occupant goes back where its replacement never became whole. */
        fun undo() {
            for ((occupant, name) in displaced) undoOverwrite(occupant, destDir, name)
            displaced.clear()
        }
    }

    /**
     * [copyTree]'s walk for files inside an archive: makes the folders the same way, and
     * records where each file goes, keyed by its id, for one pass over the archive to fill in.
     */
    private fun planExtract(
        src: XEntry,
        destParent: XEntry,
        name: String,
        t: RunningOpImpl,
        targets: MutableMap<String, Pair<XEntry, String>>,
    ) {
        if (!isSafeFastRenameName(name)) throw IOException("Invalid name: $name")
        t.ensureActive()
        t.current(src.name)
        if (src.isDir) {
            val newDir = registry.forEntry(destParent).mkdir(destParent, name)
            t.itemsDone(1)
            for (child in childrenForTransfer(src, carryBin = false)) {
                planExtract(child, newDir, child.name, t, targets)
            }
        } else {
            targets[src.id] = destParent to name
        }
    }

    /** [copyFile]'s write, from a stream the caller owns. */
    private fun writeFile(input: java.io.InputStream, destParent: XEntry, name: String, t: RunningOpImpl) {
        var completed = false
        try {
            registry.forEntry(destParent).openOut(destParent, name).use { output ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                while (true) {
                    t.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    output.write(buffer, 0, n)
                    t.bytesDone(n.toLong())
                }
            }
            completed = true
        } finally {
            if (!completed) runCatching { deleteChildIfExists(destParent, name) }
        }
    }

    // ----------------------------------------------------------------- Shared helpers

    /**
     * Recursively totals a source subtree. Dirs are entered via [FsRegistry.forEntry];
     * an ARCHIVE file is *not* entered (`isDir == false`) — it is copied as raw bytes,
     * so its on-disk size is what counts. Entries inside an archive (`zip://` ids)
     * report decompressed sizes, matching what their [app.local1st.files.core.fs.XFileSystem.openIn] streams.
     */
    private fun scanTree(entry: XEntry, t: RunningOpImpl, carryBin: Boolean): ScanTotals {
        val totals = ScanTotals()
        scanInto(entry, totals, t, carryBin)
        return totals
    }

    private fun scanInto(entry: XEntry, totals: ScanTotals, t: RunningOpImpl, carryBin: Boolean) {
        t.ensureActive()
        totals.items++
        if (entry.isDir) {
            t.current(entry.name)
            for (child in childrenForTransfer(entry, carryBin)) {
                scanInto(child, totals, t, carryBin)
            }
        } else {
            totals.bytes += entry.size.coerceAtLeast(0L)
        }
    }

    /**
     * Listings hide a volume's `.xfiles-trash`. Only a move deletes the source,
     * so only a move copies the bin; copy and zip would put deleted files back.
     */
    private fun childrenForTransfer(dir: XEntry, carryBin: Boolean): List<XEntry> {
        val listed = registry.forEntry(dir).list(dir)
        if (!carryBin) return listed
        val bin = volumeBinChild(dir) ?: return listed
        if (listed.any { it.name == TrashPaths.DIR_NAME }) return listed
        return listed + bin
    }

    private fun volumeBinChild(dir: XEntry): XEntry? {
        if (!dir.isDir) return null
        if (dir.scheme != XId.SCHEME_FILE && dir.scheme != XId.SCHEME_ROOT) return null
        val path = dir.localPath ?: dir.path
        val volume = trash.mountedVolumes().firstOrNull { TrashPaths.samePath(it.rootPath, path) }
            ?: return null
        val binPath = TrashPaths.binRoot(volume.rootPath)
        when (trash.hiddenBin(volume.rootPath)) {
            HiddenBin.ABSENT -> return null
            // File cannot see a grant-only bin, and neither can the grant listing.
            // Copying nothing and then deleting the source would drop the only copies.
            HiddenBin.UNKNOWN -> throw IOException("Cannot move ${dir.name}")
            HiddenBin.PRESENT -> Unit
        }
        return XEntry(
            id = "${dir.scheme}://$binPath",
            name = TrashPaths.DIR_NAME,
            isDir = true,
            kind = EntryKind.DIR,
            localPath = if (dir.scheme == XId.SCHEME_FILE) binPath else null,
        )
    }

    /** True when [name] is the hidden bin of the volume [parent] itself. */
    private fun isConcealedBinName(parent: XEntry, name: String): Boolean {
        if (parent.scheme != XId.SCHEME_FILE && parent.scheme != XId.SCHEME_ROOT) return false
        // Root volumes can be case-insensitive too. An exact compare still hits the live bin.
        if (!name.equals(TrashPaths.DIR_NAME, ignoreCase = true)) return false
        val parentPath = parent.localPath ?: parent.path
        return trash.mountedVolumes().any { TrashPaths.samePath(it.rootPath, parentPath) }
    }

    /**
     * Names in [dir], which is asked when one of them may be there in another spelling. Phones, Macs
     * and Windows take "a" for "A", most of them also the two ways to write "Ü", and few say so.
     */
    private inner class NameSet(private val dir: XEntry) : AbstractMutableSet<String>() {
        private val names: MutableSet<String> =
            if (foldsNames(dir)) java.util.TreeSet(String.CASE_INSENSITIVE_ORDER) else HashSet()
        private val folded = HashSet<String>()

        override val size: Int get() = names.size
        override fun iterator(): MutableIterator<String> = names.iterator()

        override fun add(element: String): Boolean {
            folded += fold(element)
            return names.add(element)
        }

        override fun contains(element: String): Boolean =
            element in names || (fold(element) in folded && childNamed(dir, element) != null)

        /** One spelling for all that some disk takes for one name, "ß" and "SS" among them. */
        private fun fold(name: String): String =
            Normalizer.normalize(name, Normalizer.Form.NFD).uppercase().lowercase()
    }

    private fun foldsNames(scheme: String): Boolean = scheme == XId.SCHEME_FILE

    /**
     * Children found by listing display names, not path-shaped ids. SAF document ids are
     * opaque, so lookup is always a list even when names are case-sensitive.
     */
    private fun listedByName(entry: XEntry): Boolean =
        entry.scheme == XId.SCHEME_SAF || foldsNames(entry)

    private val localFoldCache = ConcurrentHashMap<String, Boolean>()

    /** Scheme table, except local volumes that actually distinguish case. */
    private fun foldsNames(entry: XEntry): Boolean {
        if (!foldsNames(entry.scheme)) return false
        if (entry.scheme != XId.SCHEME_FILE) return true
        return localVolumeFolds(entry.path)
    }

    private fun localVolumeFolds(path: String): Boolean {
        val dir = File(path).let { if (it.isDirectory) it else it.parentFile } ?: return true
        val key = try {
            Files.getFileStore(dir.toPath()).name()
        } catch (_: Exception) {
            dir.absolutePath
        }
        return localFoldCache.getOrPut(key) { probeLocalFolds(dir) }
    }

    private fun probeLocalFolds(dir: File): Boolean {
        if (!dir.isDirectory) return true
        storeFoldsByType(dir)?.let { return it }
        val marker = File(dir, ".xf-Cs-${java.util.UUID.randomUUID()}")
        return try {
            if (!marker.createNewFile()) return true
            try {
                File(dir, marker.name.lowercase()).exists()
            } finally {
                marker.delete()
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun storeFoldsByType(dir: File): Boolean? {
        val type = try {
            Files.getFileStore(dir.toPath()).type().lowercase()
        } catch (_: Exception) {
            return null
        }
        return when (type) {
            "ext4", "ext3", "ext2", "f2fs", "btrfs", "xfs", "erofs" -> false
            "vfat", "msdos", "exfat", "fat32", "fat16" -> true
            else -> null
        }
    }

    private fun foldsParentCase(scheme: String): Boolean = scheme == XId.SCHEME_FILE

    private fun foldsParentCase(entry: XEntry): Boolean {
        if (!foldsParentCase(entry.scheme)) return false
        if (entry.scheme != XId.SCHEME_FILE) return true
        return localVolumeFolds(entry.path)
    }

    private fun sameLocalFile(a: XEntry, b: XEntry): Boolean {
        if (a.id == b.id) return true
        if (a.scheme != XId.SCHEME_FILE || b.scheme != XId.SCHEME_FILE) return false
        val fa = File(a.path)
        val fb = File(b.path)
        if (!fa.exists() || !fb.exists()) return false
        return try {
            Files.isSameFile(fa.toPath(), fb.toPath())
        } catch (_: Exception) {
            fa.absolutePath == fb.absolutePath ||
                (fa.absolutePath.equals(fb.absolutePath, ignoreCase = true) && localVolumeFolds(fa.path))
        }
    }

    /** True when copy landed on the source object; skip delete to avoid wiping it where case folds. */
    private fun sameObjectAfterCopy(remaining: XEntry, destEntry: XEntry?, destId: String): Boolean {
        if (destEntry != null && sameLocalFile(remaining, destEntry)) return true
        if (!remaining.id.equals(destId, ignoreCase = true)) return false
        if (XId.parent(remaining.id) != XId.parent(destId) && !foldsParentCase(remaining)) return false
        val parentId = XId.parent(remaining.id) ?: return true
        val parent = XEntry(id = parentId, name = "", isDir = true)
        val names = try {
            registry.forScheme(remaining.scheme).list(parent).map { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return true
        }
        val destName = destId.substringAfterLast('/')
        val matches = names.filter {
            it.equals(remaining.name, ignoreCase = true) || it.equals(destName, ignoreCase = true)
        }.toSet()
        return matches.size <= 1
    }

    /** True when opening dest would truncate [src] (same inode, or its name where case folds). */
    private fun writesOntoSource(src: XEntry, destId: String, destFs: XFileSystem): Boolean {
        if (src.id == destId) return true
        if (src.scheme != destFs.scheme) return false
        if (!src.id.equals(destId, ignoreCase = true)) return false
        if (XId.parent(src.id) != XId.parent(destId) && !foldsParentCase(src)) return false
        destFs.stat(destId)?.let { destEntry ->
            return sameObjectAfterCopy(src, destEntry, destId)
        }
        // Where case folds, a dest id that is a case-fold of src names src itself.
        if (foldsNames(src)) return true
        val probe = XEntry(id = destId, name = destId.substringAfterLast('/'), isDir = src.isDir, size = src.size)
        return try {
            destFs.openIn(probe).use { }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** True when [ancestor] is [container] itself or an ancestor of it (scheme-aware). */
    private fun isSelfOrInside(container: XEntry, ancestor: XEntry): Boolean {
        var cur: String? = container.id
        while (cur != null) {
            if (cur == ancestor.id) return true
            cur = XId.parent(cur)
        }
        return false
    }

    private fun deleteChildIfExists(parentDir: XEntry, name: String) {
        if (!isSafeFastRenameName(name)) return
        // stat still sees the hidden bin. Deleting that name would empty the recycle bin.
        if (isConcealedBinName(parentDir, name)) return
        val existing = childNamed(parentDir, name) ?: return
        registry.forScheme(existing.scheme).delete(existing)
    }

    /**
     * Destination child for [name]. SAF ids are provider document ids, not display names, so
     * [XId.child] cannot be used to look them up. Folding dests match ignore-case; SAF matches
     * the listed display name exactly.
     */
    /** A dangling symlink is invisible to [stat] and [File.exists], but it still occupies the name. */
    private fun symlinkOccupant(parentDir: XEntry, name: String): XEntry? {
        if (parentDir.scheme != XId.SCHEME_FILE) return null
        val file = java.io.File(parentDir.localPath ?: parentDir.path, name)
        if (!java.nio.file.Files.isSymbolicLink(file.toPath())) return null
        return XEntry(
            id = XId.file(file.absolutePath),
            name = name,
            isDir = false,
            kind = EntryKind.FILE,
            localPath = file.absolutePath,
        )
    }

    private fun childNamed(parentDir: XEntry, name: String): XEntry? {
        val fs = registry.forEntry(parentDir)
        if (listedByName(parentDir) || parentDir.scheme == XId.SCHEME_FILE) {
            val ignoreCase = foldsNames(parentDir)
            val listed = try {
                fs.list(parentDir)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            listed?.firstOrNull { it.name.equals(name, ignoreCase = ignoreCase) }?.let { return it }
            // The listing hides the bin and can miss grant-only names.
        }
        val childId = XId.child(parentDir, name)
        return registry.forId(childId).stat(childId)
    }

    /**
     * Opens [name] under [destParent] for writing. If this call created the dest and the
     * open then failed, the leftover is removed; a pre-existing file or folder is left alone.
     */
    private fun openDestOutput(destFs: XFileSystem, destParent: XEntry, name: String): OutputStream {
        val existed = childNamed(destParent, name) != null
        return try {
            destFs.openOut(destParent, name)
        } catch (t: Throwable) {
            if (!existed) runCatching { deleteChildIfExists(destParent, name) }
            throw t
        }
    }

    /** Closes dest, then deletes the leftover if the copy did not finish. */
    private fun finishAndCleanup(
        output: OutputStream,
        destParent: XEntry,
        name: String,
        commit: Boolean,
    ) {
        var committed = false
        try {
            output.close()
            committed = commit
        } finally {
            if (!committed) runCatching { deleteChildIfExists(destParent, name) }
        }
    }


    private fun uniqueName(name: String, isDir: Boolean, taken: Set<String>): String {
        val dot = if (isDir) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = numberedName(stem, i, ext)
            if (candidate !in taken) return candidate
            i++
        }
    }

    private fun titleFor(op: FileOp): String = when (op) {
        is FileOp.Copy ->
            "${if (op.move) "Moving" else "Copying"} ${countLabel(op.sources.size)}"
        is FileOp.Delete ->
            if (deleteGoesToBin(op))
                "Moving ${countLabel(op.sources.size)} to the Recycle Bin"
            else "Deleting ${countLabel(op.sources.size)}"
        is FileOp.Restore -> "Restoring ${countLabel(op.sources.size)}"
        is FileOp.Compress -> "Creating ${op.archiveName}"
        is FileOp.Extract -> "Extracting ${op.archive.name}"
    }

    private fun verbFor(op: FileOp): String = when (op) {
        is FileOp.Copy -> if (op.move) "Move" else "Copy"
        is FileOp.Delete -> if (deleteGoesToBin(op)) "Move" else "Delete"
        is FileOp.Restore -> "Restore"
        is FileOp.Compress -> "Compress"
        is FileOp.Extract -> "Extract"
    }

    /** True when this delete is a bin move, including a confirm that forbids unlinking. */
    private fun deleteGoesToBin(op: FileOp.Delete): Boolean =
        !op.permanent && (op.mustTrash || deletesToBin(op))

    /** A move or permanent delete of a top-level bin item drops its restore record. */
    private fun forgetTrash(entry: XEntry, dirty: MutableSet<String>) {
        val path = localPathOf(entry) ?: return
        if (trash.noteRemoved(path)) dirty += XId.TRASH_ROOT
    }

    /**
     * Path the bin and cut-off-save recovery may act on. Only a file on this device has one:
     * a document in a picked folder or a file in an archive can have a path that looks local.
     */
    private fun localPathOf(entry: XEntry): String? = when (entry.scheme) {
        XId.SCHEME_FILE, XId.SCHEME_ROOT -> entry.localPath ?: entry.path
        else -> entry.localPath
    }

    /**
     * Park a replaceable occupant in the bin so a failed copy can put it back.
     * A destination that cannot be trashed is still removed permanently.
     * A pending mount can look read-only after the card is writable; deleting
     * then skips the bin, so that case fails and leaves the occupant in place.
     */
    private fun displaceForOverwrite(existing: XEntry, dirty: MutableSet<String>): TrashRecord? {
        if (trash.canTrash(existing)) {
            val record = trash.trash(existing)
            dirty += XId.TRASH_ROOT
            XId.parent(existing.id)?.let(dirty::add)
            return record
        }
        if (trash.blocksUnresolved(existing)) throw IOException("Storage is still mounting")
        registry.forScheme(existing.scheme).delete(existing)
        forgetTrash(existing, dirty)
        return null
    }

    /** Drop a partial replacement, then return the occupant the failed copy displaced. */
    private fun undoOverwrite(displaced: TrashRecord?, destDir: XEntry, name: String) {
        if (displaced == null) return
        val partial = childNamed(destDir, name)
        if (partial != null) {
            val partialPath = partial.localPath ?: partial.path
            if (!TrashPaths.isInsideVolumeBin(partialPath, listOf(displaced.volumeRoot))) {
                runCatching { registry.forScheme(partial.scheme).delete(partial) }
            }
        }
        restoreDisplaced(displaced)
    }

    /** Moves an overwritten occupant back to the name restore failed to claim. */
    private fun restoreDisplaced(displaced: TrashRecord?) {
        if (displaced == null) return
        try {
            trash.restore(displaced, displaced.name, vacated = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The occupant is still a bin record, so the newer bytes stay recoverable.
        }
    }

    /**
     * Marks the source and the bin dirty even when [TrashStore.trash] throws
     * after the bytes have already left the folder.
     */
    private fun trashMoved(src: XEntry, dirty: MutableSet<String>, recoverEdits: Boolean = true): XEntry {
        try {
            val record = trash.trash(src, recoverEdits)
            return XEntry(
                id = XId.file(record.storedPath),
                name = record.name,
                isDir = record.storedIsDir,
                localPath = record.storedPath,
            )
        } finally {
            dirty += XId.TRASH_ROOT
            XId.parent(src.id)?.let(dirty::add)
        }
    }

    /**
     * Deletes a copied move source unless the copy landed on that same object, which a
     * case-folding backend can do. stat follows links, so a dangling bin symlink is removed
     * by its node.
     */
    private fun deleteMovedSource(src: XEntry, destDir: XEntry, name: String, siblings: EditorSiblingScan) {
        val srcFs = registry.forScheme(src.scheme)
        val remaining = srcFs.stat(src.id)
        if (remaining == null) {
            if (src.scheme == XId.SCHEME_FILE && Files.isSymbolicLink(File(src.path).toPath())) {
                deleteSource(src, siblings)
            }
            return
        }
        if (!srcFs.canWrite(src)) return
        val destId = XId.child(destDir, name)
        val destEntry = registry.forId(destId).stat(destId)
        if (sameObjectAfterCopy(remaining, destEntry, destId)) return
        deleteSource(src, siblings)
    }

    /** Local deletes of one operation share [siblings]: each folder is listed once. */
    private fun deleteSource(src: XEntry, siblings: EditorSiblingScan) {
        val fs = registry.forScheme(src.scheme)
        if (fs is LocalFileSystem) fs.delete(src, siblings) else fs.delete(src)
    }

    /**
     * A merged save changed a source's size and removed its hidden siblings. A file inside
     * a copied folder sits below the source, so its own folder is the one to re-read.
     */
    private fun markRecovered(paths: Set<String>, dirty: MutableSet<String>) {
        for (path in paths) File(path).parent?.let { dirty += XId.file(it) }
    }

    /** True when a fresh mount list can still move [src] to the bin. */
    private fun trashLate(op: FileOp.Delete, src: XEntry): Boolean {
        if (op.permanent) return false
        return trash.canTrash(src, trash.mountedVolumes())
    }

    private fun deletesToBin(op: FileOp.Delete): Boolean {
        if (op.permanent || op.sources.isEmpty()) return false
        val mounted = trash.mountedVolumes()
        return op.sources.all { trash.canTrash(it, mounted) }
    }

    private fun countLabel(n: Int): String = if (n == 1) "1 item" else "$n items"

    private fun isSafeFastRenameName(name: String): Boolean = try {
        requireSafeEntryName(name)
        true
    } catch (_: IOException) {
        false
    }
}

private class ScanTotals(var bytes: Long = 0L, var items: Int = 0)

/** An installed app resolved for copy-out: the APK files backing it and the name to write them as. */
private class AppExport(
    val name: String,
    val apks: List<File>,
    val totalBytes: Long,
) {
    val bundled: Boolean get() = apks.size > 1
}

/**
 * Per-op handle. All counter mutations happen on the op's own coroutine;
 * [resolveConflict]/[cancel] are the only cross-thread entry points.
 */
private class RunningOpImpl(
    override val id: Long,
    private val title: String,
) : RunningOp {

    lateinit var job: Job

    private val _progress = MutableStateFlow(OpProgress(title = title))
    override val progress: StateFlow<OpProgress> = _progress

    private val _pendingConflict = MutableStateFlow<Conflict?>(null)
    override val pendingConflict: StateFlow<Conflict?> = _pendingConflict

    private val conflictReply = AtomicReference<CompletableDeferred<ConflictResolution>?>(null)

    private var state = OpState.SCANNING
    private var totalBytes = 0L
    private var doneBytes = 0L
    private var totalItems = 0
    private var doneItems = 0
    private var currentItem = ""
    private var lastPublishNanos = 0L

    override fun resolveConflict(resolution: ConflictResolution) {
        conflictReply.get()?.complete(resolution)
    }

    override fun cancel() {
        job.cancel()
    }

    fun ensureActive() = job.ensureActive()

    fun isActive(): Boolean = job.isActive

    /** Absolute progress setter used by parallel zip workers (via a single publisher). */
    @Synchronized
    fun setBytesDone(total: Long) {
        doneBytes = total
        publish(force = true)
    }

    /** Bytes copied so far — the offset a bundled app's zip progress builds on. */
    @Synchronized
    fun doneBytesSnapshot(): Long = doneBytes

    fun setTotals(totalBytes: Long, totalItems: Int) {
        this.totalBytes = totalBytes
        this.totalItems = totalItems
        publish(force = true)
    }

    fun setState(state: OpState) {
        this.state = state
        publish(force = true)
    }

    fun current(name: String) {
        currentItem = name
        publish()
    }

    fun bytesDone(n: Long) {
        doneBytes += n
        publish()
    }

    fun itemsDone(count: Int) {
        doneItems += count
        publish()
    }

    /** Marks a skipped source's whole subtree as done so the fraction stays truthful. */
    fun skipItems(totals: ScanTotals) {
        doneBytes += totals.bytes
        doneItems += totals.items
        publish(force = true)
    }

    /** Suspends the op coroutine until the UI calls [resolveConflict] (or the op is cancelled). */
    suspend fun awaitConflict(conflict: Conflict): ConflictResolution {
        val reply = CompletableDeferred<ConflictResolution>()
        conflictReply.set(reply)
        setState(OpState.AWAITING_CONFLICT)
        _pendingConflict.value = conflict
        try {
            return reply.await()
        } finally {
            conflictReply.set(null)
            _pendingConflict.value = null
            setState(OpState.RUNNING)
        }
    }

    fun finish(finalState: OpState, error: String? = null) {
        state = finalState
        _pendingConflict.value = null
        _progress.value = snapshot(error)
    }

    private fun publish(force: Boolean = false) {
        val now = System.nanoTime()
        if (!force && now - lastPublishNanos < PUBLISH_INTERVAL_NANOS) return
        lastPublishNanos = now
        _progress.value = snapshot(error = null)
    }

    private fun snapshot(error: String?) = OpProgress(
        title = title,
        state = state,
        totalBytes = totalBytes,
        doneBytes = doneBytes,
        totalItems = totalItems,
        doneItems = doneItems,
        currentItem = currentItem,
        error = error,
    )
}
