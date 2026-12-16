package app.local1st.files.core.ops

import app.local1st.files.core.fs.ArchiveFileSystem
import app.local1st.files.core.fs.DocumentsBackend
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.FsRegistry
import app.local1st.files.core.fs.LocalFileSystem
import app.local1st.files.core.fs.MediaIndexSync
import app.local1st.files.core.fs.MemoryDocumentsBackend
import app.local1st.files.core.fs.SafFileSystem
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XFileSystem
import app.local1st.files.core.fs.XId
import app.local1st.files.core.prefs.SafLocation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileAlreadyExistsException
import java.text.Normalizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefaultOperationEngineTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val location = SafLocation(
        id = "loc",
        treeUri = "content://provider/tree/root",
        displayName = "NAS",
        writable = true,
    )

    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun overwriteSafDirectoryReplacesChildren() {
        val fs = SafFileSystem(MemoryDocumentsBackend()) { listOf(location) }
        val engine = engine(fs)
        val root = checkNotNull(fs.stat(XId.saf("loc")))
        val dest = fs.mkdir(root, "dest")
        val src = fs.mkdir(root, "photos")
        write(fs, src, "new.txt", "new")
        val existing = fs.mkdir(dest, "photos")
        write(fs, existing, "old.txt", "old")

        val event = runCopy(
            engine,
            FileOp.Copy(listOf(src), dest),
            ConflictResolution(ConflictChoice.OVERWRITE),
        )

        assertTrue(event.message, event.success)
        val copied = fs.list(dest).single { it.name == "photos" }
        assertEquals(listOf("new.txt"), fs.list(copied).map { it.name })
        assertEquals("new", read(fs, fs.list(copied).single()))
    }

    @Test
    fun overwriteSafFileReplacesContents() {
        val fs = SafFileSystem(MemoryDocumentsBackend()) { listOf(location) }
        val engine = engine(fs)
        val root = checkNotNull(fs.stat(XId.saf("loc")))
        val dest = fs.mkdir(root, "dest")
        val srcDir = fs.mkdir(root, "src")
        write(fs, srcDir, "note.txt", "new")
        write(fs, dest, "note.txt", "old")

        val event = runCopy(
            engine,
            FileOp.Copy(listOf(fs.list(srcDir).single()), dest),
            ConflictResolution(ConflictChoice.OVERWRITE),
        )

        assertTrue(event.message, event.success)
        assertEquals("new", read(fs, fs.list(dest).single { it.name == "note.txt" }))
    }

    @Test
    fun failedSafCopyRemovesPartialDestination() {
        val inner = MemoryDocumentsBackend()
        var failWrites = false
        val backend = object : DocumentsBackend by inner {
            override fun openOut(treeUri: String, documentId: String): OutputStream {
                if (failWrites) {
                    inner.openOut(treeUri, documentId).close()
                    throw IOException("write failed")
                }
                return inner.openOut(treeUri, documentId)
            }
        }
        val fs = SafFileSystem(backend) { listOf(location) }
        val engine = engine(fs)
        val root = checkNotNull(fs.stat(XId.saf("loc")))
        val dest = fs.mkdir(root, "dest")
        val srcDir = fs.mkdir(root, "src")
        write(fs, srcDir, "note.txt", "hello")
        failWrites = true

        val event = runCopy(engine, FileOp.Copy(listOf(fs.list(srcDir).single()), dest))

        assertFalse(event.success)
        assertTrue(fs.list(dest).none { it.name == "note.txt" })
    }

    @Test
    fun copyToSafKeepsACaseVariantAsASeparateFile() {
        val fs = SafFileSystem(MemoryDocumentsBackend()) { listOf(location) }
        val engine = engine(fs)
        val root = checkNotNull(fs.stat(XId.saf("loc")))
        val dest = fs.mkdir(root, "dest")
        val srcDir = fs.mkdir(root, "src")
        write(fs, dest, "Report.PDF", "old")
        write(fs, srcDir, "report.pdf", "new")

        val event = runCopy(engine, FileOp.Copy(listOf(fs.list(srcDir).single()), dest))

        assertTrue(event.message, event.success)
        val names = fs.list(dest).map { it.name }.toSet()
        assertEquals(setOf("Report.PDF", "report.pdf"), names)
        assertEquals("old", read(fs, fs.list(dest).single { it.name == "Report.PDF" }))
        assertEquals("new", read(fs, fs.list(dest).single { it.name == "report.pdf" }))
    }

    @Test
    fun failedOpenOutDoesNotDeleteAPreexistingFolder() {
        var destLists = 0
        val fs = object : MemoryPathFileSystem() {
            override fun list(dir: XEntry): List<XEntry> {
                val all = super.list(dir)
                if (dir.name == "out") {
                    destLists++
                    if (destLists == 1) return all.filter { it.name != "data" }
                }
                return all
            }
        }
        val dest = fs.mkdir(fs.rootEntry(), "out")
        val existing = fs.mkdir(dest, "data")
        fs.openOut(existing, "keep.txt").use { it.write("keep".toByteArray()) }
        val srcDir = fs.mkdir(fs.rootEntry(), "src")
        fs.openOut(srcDir, "data").use { it.write("new".toByteArray()) }
        val src = fs.list(srcDir).single { it.name == "data" }
        val registry = FsRegistry().apply { register(fs) }
        val engine = DefaultOperationEngine(scope, registry, temporaryFolder.newFolder())

        val event = runCopy(engine, FileOp.Copy(listOf(src), dest))

        assertFalse(event.success)
        val folder = fs.list(dest).single { it.name == "data" }
        assertTrue(folder.isDir)
        assertEquals("keep", fs.openIn(fs.list(folder).single()).use { it.readBytes().decodeToString() })
    }

    @Test
    fun moveOfLocationRootFailsWithoutCopying() {
        val fs = SafFileSystem(MemoryDocumentsBackend()) { listOf(location) }
        val destFs = MemoryPathFileSystem()
        val dest = destFs.mkdir(destFs.rootEntry(), "out")
        val registry = FsRegistry().apply {
            register(fs)
            register(destFs)
        }
        val engine = DefaultOperationEngine(scope, registry, temporaryFolder.newFolder())
        val root = checkNotNull(fs.stat(XId.saf("loc")))
        write(fs, root, "keep.txt", "keep")

        val event = runCopy(engine, FileOp.Copy(listOf(root), dest, move = true))

        assertFalse(event.success)
        assertTrue(event.message, event.message.contains("Cannot move"))
        assertTrue(destFs.list(dest).isEmpty())
        assertEquals(listOf("keep.txt"), fs.list(root).map { it.name })
    }

    @Test
    fun zipToATakenNameNumbersItWithoutAsking() {
        val local = LocalFileSystem()
        val engine = DefaultOperationEngine(
            scope,
            FsRegistry().apply { register(local) },
            temporaryFolder.newFolder(),
        )
        // No extensions: a typed name would ask MimeTypeMap, which JVM tests don't have.
        val src = temporaryFolder.newFolder("src")
        val dest = temporaryFolder.newFolder("dest")
        val note = File(src, "note").apply { writeText("new") }
        File(dest, "note").writeText("old")
        fun entry(file: File) = checkNotNull(local.stat(XId.file(file.absolutePath)))

        // No answer to give: an op that stopped to ask would never finish.
        val event = runOp(engine, FileOp.Compress(listOf(entry(note)), entry(dest), "note"))

        assertTrue(event.message, event.success)
        assertEquals("old", File(dest, "note").readText())
        val names = java.util.zip.ZipFile(File(dest, "note (1)")).use { zip ->
            zip.entries().asSequence().map { it.name }.toList()
        }
        assertEquals(listOf("note"), names)
    }

    @Test
    fun keepBothShortensANameWithNoRoomForTheNumber() {
        val local = LocalFileSystem()
        val engine = DefaultOperationEngine(
            scope,
            FsRegistry().apply { register(local) },
            temporaryFolder.newFolder(),
        )
        // 255 bytes each, the longest a name can be. No extension: a typed name would ask
        // MimeTypeMap, which JVM tests don't have.
        val fileName = "a".repeat(255)
        val dirName = "d".repeat(255)
        val src = temporaryFolder.newFolder("src")
        val dest = temporaryFolder.newFolder("dest")
        File(src, fileName).writeText("new")
        File(src, "$dirName/inside").apply { parentFile!!.mkdir() }.writeText("x")
        File(dest, fileName).writeText("old")
        File(dest, dirName).mkdir()
        fun entry(file: File) = checkNotNull(local.stat(XId.file(file.absolutePath)))

        val event = runCopy(
            engine,
            FileOp.Copy(listOf(entry(File(src, fileName)), entry(File(src, dirName))), entry(dest)),
            ConflictResolution(ConflictChoice.RENAME),
        )

        assertTrue(event.message, event.success)
        assertEquals("old", File(dest, fileName).readText())
        assertEquals("new", File(dest, "a".repeat(251) + " (1)").readText())
        assertEquals("x", File(dest, "d".repeat(251) + " (1)/inside").readText())
    }

    @Test
    fun anArchiveInsideAnArchiveExtractsAndCopiesLikeOneOnDisk() {
        // No extensions on what is written: a typed name would ask MimeTypeMap, which JVM
        // tests don't have.
        val base = zipOf("manifest" to "the manifest".toByteArray(), "res/values/strings" to "the strings".toByteArray())
        val bundleFile = temporaryFolder.newFile("app.apks").apply {
            writeBytes(zipOf("split.apk" to zipOf("x" to ByteArray(1)), "base.apk" to base, stored = true))
        }
        val local = LocalFileSystem()
        val archives = ArchiveFileSystem(mimeOf = { null })
        val engine = DefaultOperationEngine(
            scope,
            FsRegistry().apply { register(local); register(archives) },
            temporaryFolder.newFolder(),
        )
        val bundle = XEntry(
            id = XId.file(bundleFile.absolutePath),
            name = bundleFile.name,
            isDir = false,
            kind = EntryKind.ARCHIVE,
            localPath = bundleFile.absolutePath,
        )
        val apk = archives.list(bundle).first { it.name == "base.apk" }
        fun dir(name: String) = checkNotNull(local.stat(XId.file(temporaryFolder.newFolder(name).absolutePath)))

        val extracted = dir("extracted")
        val extract = runOp(engine, FileOp.Extract(apk, extracted))
        assertTrue(extract.message, extract.success)
        assertEquals("the manifest", File(extracted.path, "manifest").readText())
        assertEquals("the strings", File(extracted.path, "res/values/strings").readText())
        assertEquals(setOf("manifest", "res"), File(extracted.path).list()!!.toSet())

        // One of its files, one of its folders, and the inner archive itself, as the file it is.
        val copied = dir("copied")
        val top = archives.list(apk)
        val copy = runOp(engine, FileOp.Copy(top + apk, copied))
        assertTrue(copy.message, copy.success)
        assertEquals("the manifest", File(copied.path, "manifest").readText())
        assertEquals("the strings", File(copied.path, "res/values/strings").readText())
        assertEquals(base.toList(), File(copied.path, "base.apk").readBytes().toList())
    }

    @Test
    fun filesPickedInsideATarGzReplaceWhatIsThere() {
        val (engine, archives, local) = archiveEngine()
        val archive = archiveEntry(
            "pack.tar.gz",
            tarGzOf("docs/a" to "new a", "docs/b" to "new b", "docs/deep/c" to "c", "other" to "other"),
        )
        val docs = archives.list(archives.list(archive).first { it.name == "docs" })
        val destFile = temporaryFolder.newFolder("dest").apply {
            resolve("a").writeText("old a")
            resolve("deep").mkdir()
            resolve("deep/stale").writeText("stale")
        }

        val copy = runOp(
            engine,
            FileOp.Copy(docs, checkNotNull(local.stat(XId.file(destFile.absolutePath)))),
            ConflictResolution(ConflictChoice.OVERWRITE, applyToAll = true),
        )

        assertTrue(copy.message, copy.success)
        assertEquals("new a", destFile.resolve("a").readText())
        assertEquals("new b", destFile.resolve("b").readText())
        // A folder is replaced whole, as it is when the source is on disk.
        assertEquals(listOf("c"), destFile.resolve("deep").list()!!.toList())
        assertEquals("c", destFile.resolve("deep/c").readText())
        assertEquals(setOf("a", "b", "deep"), destFile.list()!!.toSet())
    }

    @Test
    fun sameNamedFilesOfOneArchiveAreAskedAboutInTurn() {
        val (engine, archives, local) = archiveEngine()
        val archive = archiveEntry("pack.zip", zipOf("one/x" to "first".toByteArray(), "two/x" to "second".toByteArray()))
        val picked = archives.list(archive).map { archives.list(it).single() }
        assertEquals(listOf("first", "second"), picked.map { archives.openIn(it).use { s -> String(s.readBytes()) } })
        fun dest(name: String) = temporaryFolder.newFolder(name)

        val kept = dest("kept")
        val keep = runOp(
            engine,
            FileOp.Copy(picked, checkNotNull(local.stat(XId.file(kept.absolutePath)))),
            ConflictResolution(ConflictChoice.RENAME),
        )
        assertTrue(keep.message, keep.success)
        assertEquals("first", kept.resolve("x").readText())
        assertEquals("second", kept.resolve("x (1)").readText())

        // The second replaces the first, not whichever the archive happens to hold last.
        for (order in listOf(picked, picked.reversed())) {
            val replaced = dest("replaced-${order.first().id.hashCode()}")
            val replace = runOp(
                engine,
                FileOp.Copy(order, checkNotNull(local.stat(XId.file(replaced.absolutePath)))),
                ConflictResolution(ConflictChoice.OVERWRITE),
            )
            assertTrue(replace.message, replace.success)
            assertEquals(listOf("x"), replaced.list()!!.toList())
            assertEquals(archives.openIn(order.last()).use { String(it.readBytes()) }, replaced.resolve("x").readText())
        }
    }

    /** Google Drive has any number of files of one name in a folder, and Linux has "a" beside "A". */
    private class Twins(scheme: String) : XFileSystem by MemoryPathFileSystem() {
        override val scheme = scheme
        val root = XEntry("$scheme://top", "top", isDir = true, canWrite = true)
        private val files = linkedMapOf(
            "1" to "a", "2" to "a", "3" to "a (1)", "4" to "sub", "5" to "sub", "4/x" to "x", "5/x" to "x",
            // One name to some disks, "Ü" in the way of a Mac and in that of the others among them.
            "6" to "b (1)", "7" to "B", "8" to "b", "9" to "U\u0308", "10" to "\u00DC", "11" to "\u00FC",
        )
        val contents = files.filterValues { it != "sub" }.keys.sorted()
        val deleted = HashSet<String>()

        override fun list(dir: XEntry): List<XEntry> {
            val inside = dir.id.removePrefix(root.id).removePrefix("/")
            return files.filterKeys { it.substringBeforeLast('/', "") == inside }.map { (id, name) ->
                XEntry("${root.id}/$id", name, isDir = name == "sub", canWrite = true)
            }
        }
        override fun openIn(entry: XEntry) = entry.id.removePrefix(root.id + "/").byteInputStream()
        override fun stat(id: String): XEntry? = XEntry(id, "", isDir = true, canWrite = true).takeIf { id !in deleted }
        override fun delete(entry: XEntry) {
            deleted += entry.id
        }
    }

    private fun moveTwins(
        sources: Twins.() -> List<XEntry>,
        destFs: XFileSystem,
        dest: XEntry,
        conflict: ConflictChoice,
        move: Boolean = true,
    ): Twins {
        val twins = Twins("drive")
        val engine = DefaultOperationEngine(scope, FsRegistry().apply { register(destFs); register(twins) }, temporaryFolder.newFolder())
        val end = runOp(
            engine, FileOp.Copy(twins.sources(), dest, move = move), ConflictResolution(conflict, applyToAll = true),
        )
        assertTrue(end.message, end.success)
        return twins
    }

    private fun textsIn(dir: File) = dir.walk().filter { it.isFile }.map { it.readText() }.sorted().toList()

    @Test
    fun aMovedFolderKeepsEveryFileWhateverTheyAreCalled() {
        val local = LocalFileSystem()
        val dest = temporaryFolder.newFolder("dest")
        val twins = moveTwins({ listOf(root) }, local, checkNotNull(local.stat(XId.file(dest.absolutePath))), ConflictChoice.SKIP)
        assertEquals(setOf(twins.root.id), twins.deleted)
        assertEquals(twins.contents, textsIn(File(dest, "top")))
        assertEquals("1", File(dest, "top/a").readText())
    }

    @Test
    fun movedFilesOfOneNameDoNotReplaceEachOtherWhenAllIsToBeOverwritten() {
        val local = LocalFileSystem()
        val dest = temporaryFolder.newFolder("dest").apply { resolve("a").writeText("old") }
        val twins = moveTwins({ list(root) }, local, checkNotNull(local.stat(XId.file(dest.absolutePath))), ConflictChoice.OVERWRITE)
        assertEquals(twins.list(twins.root).size, twins.deleted.size)
        // What was there before is replaced, and nothing else.
        assertEquals(twins.contents, textsIn(dest))
    }

    /** A server on a Mac, say, for which "b" is "B", and that nobody has told us of. */
    @Test
    fun aPlaceThatFoldsNamesWithoutSayingSoKeepsThemAll() {
        val written = HashMap<String, String>()
        val mac = object : XFileSystem by MemoryPathFileSystem() {
            override val scheme = "mac"
            private fun key(id: String) = Normalizer.normalize(id, Normalizer.Form.NFC).lowercase()
            override fun stat(id: String) = XEntry(id, id.substringAfterLast('/'), isDir = false).takeIf { key(id) in written }
            override fun list(dir: XEntry) =
                written.keys.filter { it.substringBeforeLast('/') == key(dir.id) }.map { XEntry(it, it.substringAfterLast('/'), isDir = false) }
            override fun mkdir(parentDir: XEntry, name: String) = XEntry(XId.child(parentDir, name), name, isDir = true, canWrite = true)
            override fun openOut(parentDir: XEntry, name: String) = object : ByteArrayOutputStream() {
                override fun close() {
                    written[key(XId.child(parentDir, name))] = toString("UTF-8")
                }
            }
        }
        val dest = XEntry("mac://home", "home", isDir = true, canWrite = true)
        val inFolder = moveTwins({ listOf(root) }, mac, dest, ConflictChoice.SKIP)
        assertEquals(inFolder.contents, written.values.sorted())
        written.clear()
        val picked = moveTwins({ list(root) }, mac, dest, ConflictChoice.OVERWRITE)
        assertEquals(picked.contents, written.values.sorted())
        written.clear()
        moveTwins({ list(root) }, mac, dest, ConflictChoice.RENAME, move = false)
        assertEquals(picked.contents, written.values.sorted())
        // It knows what is there, too.
        written.clear()
        mac.openOut(dest, "B").use { it.write("was there".toByteArray()) }
        moveTwins({ list(root) }, mac, dest, ConflictChoice.RENAME)
        assertEquals((picked.contents + "was there").sorted(), written.values.sorted())
    }

    @Test
    fun anOperationsChangesAreScannedTogetherWhenItIsOver() {
        val scans = java.util.Collections.synchronizedList(ArrayList<List<String>>())
        val index = MediaIndexSync(
            journal = temporaryFolder.newFile("journal"),
            scan = { paths, _ -> scans += paths },
            indexed = { true },
        )
        val local = LocalFileSystem(onChanged = index::changed)
        val engine = DefaultOperationEngine(
            scope,
            FsRegistry().apply { register(local) },
            temporaryFolder.newFolder(),
            index = index,
        )
        val source = temporaryFolder.newFolder("photos").apply {
            resolve("a").writeText("a")
            resolve("album").mkdir()
            resolve("album/b").writeText("b")
        }
        val loose = temporaryFolder.newFile("loose")
        val dest = temporaryFolder.newFolder("dest")
        fun entry(file: File) = checkNotNull(local.stat(XId.file(file.absolutePath)))

        val copy = runOp(engine, FileOp.Copy(listOf(entry(source), entry(loose)), entry(dest)))
        assertTrue(copy.message, copy.success)
        // One scan call, with the copied folder as one path.
        assertEquals(listOf(listOf(File(dest, "photos").path, File(dest, "loose").path)), scans.toList())

        scans.clear()
        val other = temporaryFolder.newFolder("other")
        val move = runOp(engine, FileOp.Copy(listOf(entry(File(dest, "photos"))), entry(other), move = true))
        assertTrue(move.message, move.success)
        assertEquals(listOf(listOf(File(dest, "photos").path, File(other, "photos").path)), scans.toList())

        scans.clear()
        val delete = runOp(engine, FileOp.Delete(listOf(entry(File(other, "photos"))), permanent = true))
        assertTrue(delete.message, delete.success)
        assertEquals(listOf(listOf(File(other, "photos").path)), scans.toList())
    }

    private fun archiveEngine(): Triple<DefaultOperationEngine, ArchiveFileSystem, LocalFileSystem> {
        val local = LocalFileSystem()
        val archives = ArchiveFileSystem(mimeOf = { null })
        val engine = DefaultOperationEngine(
            scope,
            FsRegistry().apply { register(local); register(archives) },
            temporaryFolder.newFolder(),
        )
        return Triple(engine, archives, local)
    }

    private fun archiveEntry(name: String, bytes: ByteArray): XEntry {
        val file = temporaryFolder.newFile(name).apply { writeBytes(bytes) }
        return XEntry(
            id = XId.file(file.absolutePath),
            name = file.name,
            isDir = false,
            kind = EntryKind.ARCHIVE,
            localPath = file.absolutePath,
        )
    }

    private fun tarGzOf(vararg members: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        TarArchiveOutputStream(GzipCompressorOutputStream(out)).use { tar ->
            members.forEach { (name, content) ->
                val bytes = content.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return out.toByteArray()
    }

    private fun zipOf(vararg members: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            members.forEach { (name, bytes) ->
                zip.putNextEntry(
                    ZipEntry(name).apply {
                        if (stored) {
                            method = ZipEntry.STORED
                            size = bytes.size.toLong()
                            compressedSize = bytes.size.toLong()
                            crc = CRC32().apply { update(bytes) }.value
                        }
                    },
                )
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun engine(fs: SafFileSystem): DefaultOperationEngine {
        val registry = FsRegistry().apply { register(fs) }
        return DefaultOperationEngine(scope, registry, temporaryFolder.newFolder())
    }

    private fun write(fs: SafFileSystem, parent: XEntry, name: String, text: String) {
        if (fs.list(parent).none { it.name == name }) fs.createFile(parent, name)
        fs.openOut(parent, name).use { it.write(text.toByteArray()) }
    }

    private fun read(fs: SafFileSystem, entry: XEntry): String =
        fs.openIn(entry).use { it.readBytes().decodeToString() }

    private fun runCopy(
        engine: DefaultOperationEngine,
        op: FileOp.Copy,
        conflict: ConflictResolution? = null,
    ): OpEvent = runOp(engine, op, conflict)

    private fun runOp(
        engine: DefaultOperationEngine,
        op: FileOp,
        conflict: ConflictResolution? = null,
    ): OpEvent {
        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<OpEvent>(1)
        val collectJob = scope.launch {
            engine.events.collect { event ->
                holder[0] = event
                latch.countDown()
            }
        }
        Thread.sleep(50)
        val running = engine.submit(op)
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && holder[0] == null) {
            if (conflict != null && running.pendingConflict.value != null) {
                running.resolveConflict(conflict)
            }
            Thread.sleep(10)
        }
        check(latch.await(5, TimeUnit.SECONDS)) { "op did not finish: ${running.progress.value}" }
        collectJob.cancel()
        return holder[0]!!
    }
}

private open class MemoryPathFileSystem : XFileSystem {
    override val scheme: String = XId.SCHEME_FILE

    private class Node(
        val isDir: Boolean,
        var bytes: ByteArray = ByteArray(0),
        val children: MutableMap<String, Node> = linkedMapOf(),
    )

    private val root = Node(isDir = true)

    fun rootEntry(): XEntry = toEntry("/", "root", root)

    open override fun list(dir: XEntry): List<XEntry> {
        val node = walk(dir.path) ?: return emptyList()
        if (!node.isDir) return emptyList()
        return node.children.map { (name, child) -> toEntry(join(dir.path, name), name, child) }
    }

    override fun stat(id: String): XEntry? {
        val path = id.substringAfter("://")
        val node = walk(path) ?: return null
        val name = if (path == "/" || path.isEmpty()) "root" else path.substringAfterLast('/')
        return toEntry(path.ifEmpty { "/" }, name, node)
    }

    override fun openIn(entry: XEntry): InputStream {
        val node = walk(entry.path) ?: throw IOException("missing")
        if (node.isDir) throw IOException("is a folder")
        return ByteArrayInputStream(node.bytes)
    }

    override fun openOut(parentDir: XEntry, name: String): OutputStream {
        val parent = walk(parentDir.path) ?: throw IOException("missing")
        val node = parent.children.getOrPut(name) { Node(isDir = false) }
        if (node.isDir) throw IOException("$name is a folder")
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                node.bytes = toByteArray()
            }
        }
    }

    override fun createFile(parentDir: XEntry, name: String): XEntry {
        val parent = walk(parentDir.path) ?: throw IOException("missing")
        if (parent.children.containsKey(name)) throw FileAlreadyExistsException(name)
        val node = Node(isDir = false)
        parent.children[name] = node
        return toEntry(join(parentDir.path, name), name, node)
    }

    override fun mkdir(parentDir: XEntry, name: String): XEntry {
        val parent = walk(parentDir.path) ?: throw IOException("missing")
        val existing = parent.children[name]
        if (existing != null) {
            if (existing.isDir) return toEntry(join(parentDir.path, name), name, existing)
            throw IOException("$name already exists")
        }
        val node = Node(isDir = true)
        parent.children[name] = node
        return toEntry(join(parentDir.path, name), name, node)
    }

    override fun delete(entry: XEntry) {
        if (entry.path == "/" || entry.path.isEmpty()) throw IOException("Cannot delete root")
        val trimmed = entry.path.trimEnd('/')
        val name = trimmed.substringAfterLast('/')
        val parentPath = trimmed.substringBeforeLast('/', "")
        val parent = walk(if (parentPath.isEmpty()) "/" else parentPath) ?: throw IOException("missing")
        parent.children.remove(name) ?: throw IOException("missing")
    }

    override fun rename(entry: XEntry, newName: String): XEntry =
        throw IOException("not used")

    override fun canWrite(entry: XEntry): Boolean = true

    private fun walk(path: String): Node? {
        if (path.isEmpty() || path == "/") return root
        var node = root
        for (part in path.trim('/').split('/')) {
            node = node.children[part] ?: return null
        }
        return node
    }

    private fun join(parent: String, name: String): String =
        if (parent == "/" || parent.isEmpty()) "/$name" else "$parent/$name"

    private fun toEntry(path: String, name: String, node: Node) = XEntry(
        id = XId.file(path),
        name = name,
        isDir = node.isDir,
        size = if (node.isDir) -1L else node.bytes.size.toLong(),
        canWrite = true,
        kind = if (node.isDir) EntryKind.DIR else EntryKind.FILE,
    )
}
