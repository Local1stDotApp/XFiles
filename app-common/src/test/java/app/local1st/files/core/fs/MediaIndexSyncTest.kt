package app.local1st.files.core.fs

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaIndexSyncTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    /** Each call to scan, and the callbacks that end its scans. */
    private val sent = ArrayList<List<String>>()
    private val finish = HashMap<String, ArrayDeque<() -> Unit>>()
    private val journal: File by lazy { File(temporaryFolder.root, "journal") }

    private fun sync() = MediaIndexSync(
        journal = journal,
        scan = { paths, scanned ->
            sent += paths
            paths.forEach { path -> finish.getOrPut(path) { ArrayDeque() }.addLast { scanned(path) } }
        },
        indexed = { !it.startsWith("/elsewhere") },
    )

    private fun finishScan(path: String) = finish.getValue(path).removeFirst().invoke()

    @Test
    fun aChangeOnItsOwnIsScannedAtOnce() {
        val sync = sync()

        sync.changed("/s/a.txt")
        sync.changed("/s/folder/")
        sync.changed("/elsewhere/cache.bin")

        assertEquals(listOf(listOf("/s/a.txt"), listOf("/s/folder")), sent)
    }

    @Test
    fun anOperationIsScannedWhenItIsOver_aFolderStandingForWhatIsInIt() {
        val sync = sync()
        val batch = sync.Batch()
        sync.current.set(batch)
        try {
            sync.changed("/s/dest/copied")
            sync.changed("/s/dest/copied/a.txt")
            sync.changed("/s/dest/copied/sub")
            sync.changed("/s/dest/copied/sub/b.txt")
            sync.changed("/s/dest/copied-too.txt")
            sync.changed("/s/dest/copied-too.txt")
            sync.changed("/s/moved-away")
            assertTrue(sent.isEmpty())
        } finally {
            sync.current.remove()
        }

        batch.close()
        batch.close()

        assertEquals(listOf(listOf("/s/dest/copied", "/s/dest/copied-too.txt", "/s/moved-away")), sent)
    }

    @Test
    fun anotherThreadsChangeDoesNotWaitForTheOperation() {
        val sync = sync()
        val batch = sync.Batch()
        sync.current.set(batch)
        try {
            sync.changed("/s/copying")
            Thread { sync.changed("/s/renamed.txt") }.apply { start(); join() }
            assertEquals(listOf(listOf("/s/renamed.txt")), sent)
            batch.close()
            // What the operation does once its batch is closed is not lost.
            sync.changed("/s/late.txt")
        } finally {
            sync.current.remove()
        }

        assertEquals(listOf(listOf("/s/renamed.txt"), listOf("/s/copying"), listOf("/s/late.txt")), sent)
    }

    @Test
    fun whatWasNotSeenScannedIsScannedAtTheNextStart() {
        val first = sync()
        val batch = first.Batch()
        first.current.set(batch)
        try {
            first.changed("/s/new\nname")
            first.changed("/s/gone")
        } finally {
            first.current.remove()
        }
        // The process dies with the operation still running.
        assertTrue(journal.isFile)
        sent.clear()
        finish.clear()

        val second = sync()
        second.replay()
        assertEquals(listOf(listOf("/s/new\nname", "/s/gone")), sent)

        finishScan("/s/new\nname")
        assertTrue(journal.isFile)
        finishScan("/s/gone")
        assertFalse(journal.exists())
        sent.clear()
        sync().replay()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun theJournalStaysUntilEveryScanOfAPathIsOver() {
        val sync = sync()
        sync.changed("/s/a.txt")
        sync.changed("/s/a.txt")
        assertEquals(2, sent.size)

        finishScan("/s/a.txt")
        assertTrue(journal.isFile)
        finishScan("/s/a.txt")
        assertFalse(journal.exists())
    }

    @Test
    fun aScanThatCannotStartLeavesItsPathInTheJournal() {
        val broken = MediaIndexSync(journal, scan = { _, _ -> throw IllegalStateException("no provider") }, indexed = { true })
        broken.changed("/s/a.txt")

        sync().replay()
        assertEquals(listOf(listOf("/s/a.txt")), sent)
    }

    @Test
    fun onlySharedStorageOutsideTheAppFoldersAndTheBinIsIndexed() {
        assertTrue(isMediaIndexedPath("/storage/emulated/0/Download/a.txt"))
        assertTrue(isMediaIndexedPath("/storage/1A2B-3C4D/DCIM"))
        assertTrue(isMediaIndexedPath("/storage/emulated/0/Android/media/app/a.jpg"))
        assertTrue(isMediaIndexedPath("/storage/emulated/0/Android/database"))
        assertFalse(isMediaIndexedPath("/storage/emulated/0/Android/data"))
        assertFalse(isMediaIndexedPath("/storage/emulated/0/Android/data/app/files/a"))
        assertFalse(isMediaIndexedPath("/storage/1A2B-3C4D/Android/obb/app/main.obb"))
        assertFalse(isMediaIndexedPath("/storage/emulated/0/.xfiles-trash/files/abc-00000001/a.txt"))
        assertFalse(isMediaIndexedPath("/data/user/0/app.local1st.files/cache/x"))
    }
}
