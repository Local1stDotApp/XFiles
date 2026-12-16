package app.local1st.files.core.fs

import app.local1st.files.core.prefs.SafLocation
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FolderTallyTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // ---- the count itself

    @Test
    fun readsSeveralFoldersAtOnceButNoMoreThanTheFileSystemTakes() {
        val atOnce = AtomicInteger()
        val most = AtomicInteger()
        val allBusy = CountDownLatch(3)
        val fs = FakeFs(tallyThreads = 3) { dir, into ->
            if (dir.name == "top") {
                repeat(20) { into.folder(folder("f$it")) }
            } else {
                most.accumulateAndGet(atOnce.incrementAndGet(), ::maxOf)
                allBusy.countDown()
                // Holds each one until three are in here together, which one thread never manages.
                assertTrue(allBusy.await(10, TimeUnit.SECONDS))
                into.file(5L)
                atOnce.decrementAndGet()
            }
        }

        val (totals, done) = count(fs)

        assertTrue(done)
        assertEquals(FolderTotals(bytes = 100L, files = 20L, folders = 20L), totals)
        assertEquals(3, most.get())
    }

    @Test
    fun aRoundThatIsOverLeavesTheRestForTheNextOne() = runBlocking {
        val now = AtomicLong()
        val read = Collections.synchronizedList(ArrayList<String>())
        val fs = FakeFs { dir, into ->
            read += dir.name
            now.addAndGet(10L)
            into.file(1L)
            if (dir.name == "top") repeat(5) { into.folder(folder("f$it")) }
        }
        val count = FolderCount(registryOf(fs), folder("top"), clock = now::get)

        assertFalse(count.run(roundNanos = 25L))
        assertEquals(3, read.size)
        assertEquals(FolderTotals(bytes = 3L, files = 3L, folders = 5L), count.totals.value)

        assertTrue(count.run())
        assertEquals(6, read.size)
        assertEquals(6, read.toSet().size)
        assertEquals(FolderTotals(bytes = 6L, files = 6L, folders = 5L), count.totals.value)
    }

    @Test
    fun aCountThatWasCancelledGoesOnWithoutMissingOrRepeatingAFolder() = runBlocking {
        val midway = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val firstTime = Collections.synchronizedSet(HashSet<String>())
        val fs = FakeFs(tallyThreads = 2) { dir, into ->
            into.file(100L)
            if (dir.name == "top") repeat(4) { into.folder(folder("f$it"), key = "f$it") }
            // Half of f3 is in when the dialog closes.
            if (dir.name == "f3" && firstTime.add(dir.name)) {
                midway.countDown()
                assertTrue(cancelled.await(10, TimeUnit.SECONDS))
            }
            into.file(1L)
        }
        val count = FolderCount(registryOf(fs), folder("top"))

        val job = launch(Dispatchers.Default) { count.run() }
        assertTrue(midway.await(10, TimeUnit.SECONDS))
        job.cancel()
        cancelled.countDown()
        job.cancelAndJoin()

        assertTrue(count.run())
        assertEquals(FolderTotals(bytes = 505L, files = 10L, folders = 4L), count.totals.value)
    }

    @Test
    fun aFolderThatCannotBeReadMakesTheSizeALowerBound() {
        val fs = FakeFs { dir, into ->
            when (dir.name) {
                "top" -> {
                    into.file(10L)
                    into.folder(folder("denied"))
                    into.folder(folder("half"))
                }
                "denied" -> throw SecurityException("no")
                // What came before the failure still counts.
                "half" -> {
                    into.file(7L)
                    throw IOException("connection lost")
                }
            }
        }

        val (totals, done) = count(fs)

        assertTrue(done)
        assertEquals(FolderTotals(bytes = 17L, files = 2L, folders = 2L, unread = 2L), totals)
        assertTrue(totals.atLeast)
        assertFalse(totals.nothingRead)
    }

    @Test
    fun aFolderThatCannotBeReadAtAllHasNoSize() {
        val (totals, _) = count(FakeFs { _, _ -> throw IOException("gone") })
        assertTrue(totals.nothingRead)
        // An empty folder does have one.
        assertFalse(count(FakeFs { _, _ -> }).first.nothingRead)
    }

    @Test
    fun aFileSystemThatOnlyListsIsCountedFolderByFolder() {
        val listed = ArrayList<String>()
        val fs = object : XFileSystem by LocalFileSystem() {
            override val scheme = "fake"
            override val tallyThreads = 1
            override fun listForSearch(dir: XEntry, fromOwnListing: Boolean): List<XEntry> {
                listed += "${dir.name}:$fromOwnListing"
                return if (dir.name == "top") {
                    listOf(folder("sub"), XEntry(id = "fake://f", name = "f", isDir = false, size = 3L))
                } else {
                    listOf(XEntry(id = "fake://g", name = "g", isDir = false))
                }
            }

            // As in the interface: the delegate would list with its own.
            override fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean) =
                super<XFileSystem>.tally(dir, into, fromOwnListing)
        }

        val (totals, _) = count(fs)

        assertEquals(FolderTotals(bytes = 3L, files = 2L, folders = 1L, unsized = 1L), totals)
        assertTrue(totals.atLeast)
        assertEquals(listOf("top:false", "sub:true"), listed)
    }

    // ---- this device

    @Test
    fun localFoldersCountHiddenFilesAndDoNotFollowLinks() {
        val top = temporaryFolder.newFolder("top")
        File(top, "a").writeText("12345")
        File(top, ".hidden").writeText("123")
        File(top, "empty").mkdir()
        File(top, "deep/deeper").mkdirs()
        File(top, "deep/deeper/b").writeText("1234567")
        val outside = temporaryFolder.newFolder("outside")
        File(outside, "big").writeText("x".repeat(1000))
        val links = listOf("to-folder" to outside, "to-itself" to top, "to-nothing" to File(top, "missing"))
        links.forEach { (name, target) -> Files.createSymbolicLink(File(top, name).toPath(), target.toPath()) }
        // A link takes as much as the path in it.
        val linkBytes = links.sumOf { (_, target) -> target.path.toByteArray().size.toLong() }

        val (totals, done) = count(LocalFileSystem(), top)

        assertTrue(done)
        assertEquals(FolderTotals(bytes = 15L + linkBytes, files = 6L, folders = 3L), totals)
    }

    @Test
    fun aFolderOpenedThroughALinkIsCounted() {
        val real = temporaryFolder.newFolder("real")
        File(real, "a").writeText("12345")
        val link = File(temporaryFolder.root, "link")
        Files.createSymbolicLink(link.toPath(), real.toPath())

        assertEquals(FolderTotals(bytes = 5L, files = 1L), count(LocalFileSystem(), link).first)
    }

    @Test
    fun aVolumeLeavesItsRecycleBinOutAndAFolderInTheBinCounts() {
        val volume = temporaryFolder.newFolder("vol")
        File(volume, "keep").writeText("1234")
        val binned = File(volume, ".xfiles-trash/files/abc-00000001/photos").apply { mkdirs() }
        File(binned, "a").writeText("1234567")
        File(volume, "Download/.xfiles-trash").mkdirs()
        File(volume, "Download/.xfiles-trash/b").writeText("12")
        val fs = LocalFileSystem(volumeRoots = { listOf(volume.absolutePath) })

        // Only the one at the top of the volume is the bin.
        assertEquals(FolderTotals(bytes = 6L, files = 2L, folders = 2L), count(fs, volume).first)
        assertEquals(FolderTotals(bytes = 7L, files = 1L), count(fs, binned).first)
    }

    @Test
    fun aLocalFolderWithoutAccessIsReported() {
        val top = temporaryFolder.newFolder("top")
        File(top, "a").writeText("12345")
        val denied = File(top, "denied").apply { mkdir() }
        assumeTrue(denied.setReadable(false) && denied.list() == null)
        try {
            assertEquals(
                FolderTotals(bytes = 5L, files = 1L, folders = 1L, unread = 1L),
                count(LocalFileSystem(), top).first,
            )
        } finally {
            denied.setReadable(true)
        }
    }

    @Test
    fun namesOnlyAStoredGrantSeesAreCounted() {
        val top = temporaryFolder.newFolder("top")
        File(top, "seen").writeText("12345")
        val fs = LocalFileSystem(
            grantedChildren = { dir ->
                when (dir.name) {
                    "top" -> listOf("SEEN" to false, "moved" to true)
                    "moved" -> listOf("photo" to false)
                    else -> null
                }
            },
            grantSize = { file -> 70L.takeIf { file.name == "photo" } },
        )

        assertEquals(FolderTotals(bytes = 75L, files = 2L, folders = 1L), count(fs, top).first)
    }

    // ---- archives

    @Test
    fun anArchiveIsAddedUpInOneCall() {
        val zip = File(temporaryFolder.root, "a.zip")
        ZipArchiveOutputStream(zip).use { out ->
            for ((name, text) in listOf("x" to "123", "d/y" to "12345", "d/e/z" to "1234567")) {
                out.putArchiveEntry(ZipArchiveEntry(name))
                out.write(text.toByteArray(StandardCharsets.UTF_8))
                out.closeArchiveEntry()
            }
        }
        val calls = AtomicInteger()
        val archives = ArchiveFileSystem(mimeOf = { null })
        val fs = object : XFileSystem by archives {
            override fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean) {
                calls.incrementAndGet()
                archives.tally(dir, into, fromOwnListing)
            }
        }
        fun inside(path: String) = XEntry(XId.zip(zip.absolutePath, path), path, isDir = true)

        assertEquals(FolderTotals(bytes = 15L, files = 3L, folders = 2L), count(fs, inside("")).first)
        assertEquals(1, calls.get())
        assertEquals(FolderTotals(bytes = 12L, files = 2L, folders = 1L), count(fs, inside("d")).first)
    }

    // ---- document trees

    @Test
    fun aDocumentIsCountedOnceHoweverItIsReached() {
        val backend = SizesBackend { parent ->
            when (parent) {
                null -> listOf(dir("a"), dir("b"))
                "a" -> listOf(doc("1", 10L), dir("b"), dir("shared"))
                "b" -> listOf(doc("2", 5L), dir("a"), dir("shared")) // and back up
                else -> listOf(doc("3", 1L))
            }
        }

        val (totals, _) = count(safOver(backend), XEntry(XId.saf("loc"), "NAS", isDir = true))

        assertEquals(FolderTotals(bytes = 16L, files = 3L, folders = 3L), totals)
        assertEquals(4, backend.asked.size)
    }

    @Test
    fun aFolderShownInsideItselfIsNotCountedAgain() {
        val backend = SizesBackend { listOf(doc("1", 10L), dir("a")) }

        val (totals, _) = count(safOver(backend), XEntry(XId.saf("loc", listOf("a")), "a", isDir = true))

        assertEquals(FolderTotals(bytes = 10L, files = 1L), totals)
    }

    @Test
    fun aLinkBackToTheTreesRootIsNotCountedAgain() {
        val backend = object : DocumentsBackend by SizesBackend({ true }, { parent ->
            if (parent == null || parent == "root") listOf(doc("1", 10L), dir("a")) else listOf(doc("2", 1L), dir("root"))
        }) {
            override fun rootDocumentId(treeUri: String) = "root"
        }

        val (totals, _) = count(safOver(backend), XEntry(XId.saf("loc"), "NAS", isDir = true))

        assertEquals(FolderTotals(bytes = 11L, files = 2L, folders = 1L), totals)
    }

    @Test
    fun aDocumentTreeThatNeverEndsStopsAtTheDepthCap() {
        val backend = SizesBackend { parent -> listOf(dir("${parent.orEmpty()}x"), doc("f", 1L)) }

        val (totals, _) = count(safOver(backend), XEntry(XId.saf("loc"), "NAS", isDir = true))

        assertEquals(MAX_SAF_DEPTH.toLong(), totals.files)
        assertEquals(1L, totals.unread)
    }

    @Test
    fun aProviderThatDidNotFinishLoadingOrKnowsNoSizeMakesALowerBound() {
        val backend = SizesBackend(complete = { it != "slow" }) { parent ->
            if (parent == null) listOf(dir("slow"), doc("native", -1L), doc("f", 4L)) else listOf(doc("g", 2L))
        }

        val (totals, _) = count(safOver(backend), XEntry(XId.saf("loc"), "NAS", isDir = true))

        assertEquals(FolderTotals(bytes = 6L, files = 3L, folders = 1L, unsized = 1L, unread = 1L), totals)
    }

    @Test
    fun aLocationThatIsGoneHasNoSize() {
        val gone = SafFileSystem(SizesBackend { emptyList() }) { emptyList() }
        assertTrue(count(gone, XEntry(XId.saf("loc"), "NAS", isDir = true)).first.nothingRead)
    }

    // ---- what is counted at all

    @Test
    fun foldersThatShowOneStorageSeveralTimesOrNoFilesHaveNoSize() {
        fun root(path: String) = hasFolderSize(XEntry(XId.root(path), path, isDir = true))
        for (path in listOf("/", "/proc", "/proc/1", "/sys/class", "/dev", "/mnt", "/mnt/runtime", "/data_mirror", "/apex")) {
            assertFalse(path, root(path))
        }
        for (path in listOf("/data", "/data/data/app", "/system", "/storage", "/mnt/media_rw/ABCD-1234", "/product")) {
            assertTrue(path, root(path))
        }
        assertFalse(hasFolderSize(XEntry("apps://@user", "Installed", isDir = true)))
        assertFalse(hasFolderSize(XEntry(XId.file("/storage/emulated/0/a.zip"), "a.zip", isDir = false)))
        assertTrue(hasFolderSize(XEntry(XId.file("/storage/emulated/0"), "Internal", isDir = true)))
    }

    // ---- the privileged command

    @Test
    fun theCommandsLinesAddUp() {
        val into = RecordingTally()
        val lines = sequenceOf("41ed 4096", "81a4 5000000000", "a1ff 7", "81b6 0", "81a4", "", "3")
        assertEquals(3L, readTally(lines, into))
        assertEquals(FolderTotals(bytes = 5_000_000_007L, files = 3L, folders = 1L), into.totals)
    }

    @Test
    fun aCommandCutShortHasNoLastLine() {
        assertNull(readTally(sequenceOf("41ed 4096", "81a4 12"), RecordingTally()))
        assertNull(readTally(emptySequence(), RecordingTally()))
    }

    // ----

    private fun count(fs: XFileSystem, dir: XEntry = folder("top")): Pair<FolderTotals, Boolean> = runBlocking {
        val count = FolderCount(registryOf(fs), dir)
        val done = count.run()
        count.totals.value to done
    }

    private fun count(fs: XFileSystem, dir: File) =
        count(fs, XEntry(XId.file(dir.absolutePath), dir.name, isDir = true, localPath = dir.absolutePath))

    private fun registryOf(fs: XFileSystem) = FsRegistry().apply { register(fs) }

    private fun folder(name: String) = XEntry(id = "fake://$name", name = name, isDir = true)

    /** A file system that is nothing but its [tally]. */
    private class FakeFs(
        override val tallyThreads: Int = 1,
        private val read: (dir: XEntry, into: FolderTally) -> Unit,
    ) : XFileSystem by LocalFileSystem() {
        override val scheme = "fake"
        override fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean) = read(dir, into)
    }

    private class RecordingTally : FolderTally {
        var totals = FolderTotals()

        override fun file(size: Long) {
            totals = totals.copy(files = totals.files + 1L, bytes = totals.bytes + size)
        }

        override fun folder(dir: XEntry, key: String?) = error("The command adds up everything itself")

        override fun folders(count: Long) {
            totals = totals.copy(folders = totals.folders + count)
        }

        override fun unread(count: Long) {
            totals = totals.copy(unread = totals.unread + count)
        }
    }

    private fun dir(id: String) = SafDocumentMeta(id, "", SafDocumentFlags.MIME_DIR, 4096L, 0L, 0)

    private fun doc(id: String, size: Long) = SafDocumentMeta(id, "", "image/jpeg", size, 0L, 0)

    private fun safOver(backend: DocumentsBackend) = SafFileSystem(backend) {
        listOf(SafLocation(id = "loc", treeUri = "content://provider/tree/root", displayName = "NAS", writable = true))
    }

    private class SizesBackend(
        private val complete: (parentDocumentId: String?) -> Boolean = { true },
        private val children: (parentDocumentId: String?) -> List<SafDocumentMeta>,
    ) : DocumentsBackend by MemoryDocumentsBackend() {
        val asked: MutableList<String> = Collections.synchronizedList(ArrayList())

        override fun listSizes(treeUri: String, parentDocumentId: String?): SafSizes {
            asked += parentDocumentId.orEmpty()
            return SafSizes(children(parentDocumentId), complete(parentDocumentId))
        }
    }
}
