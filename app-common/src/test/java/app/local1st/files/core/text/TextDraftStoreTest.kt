package app.local1st.files.core.text

import app.local1st.files.core.fs.FileStamp
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextDraftStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var dir: File

    /** What a new process finds: the same folder, and no editor at work. */
    private fun store() = TextDraftStore(dir)

    @Before
    fun setUp() {
        dir = File(temporaryFolder.root, "drafts")
    }

    @Test
    fun aDraftIsOfferedAfterTheProcessEnded_asItWasTyped() {
        val piece = EditDocument.Piece(100, 200, 0xFFFFFFFFL)
        store().open(FILE).write(
            1,
            TextDraft(
                FILE,
                FileStamp(4096, 1234567890123),
                UnsavedText("GB18030", false, listOf(UnsavedText.Stretch(100, 200, listOf(piece), "你好 👋\r\n"))),
            ),
        )

        val draft = store().newest(FILE)!!.draft

        assertEquals(FILE, draft.fileId)
        assertEquals(FileStamp(4096, 1234567890123), draft.stamp)
        assertEquals("GB18030", draft.text.charsetName)
        assertEquals(false, draft.text.whole)
        val stretch = draft.text.stretches.single()
        assertEquals("你好 👋\r\n", stretch.text)
        assertEquals(100L to 200L, stretch.from to stretch.to)
        assertEquals(0xFFFFFFFFL, stretch.pieces.single().checksum)
        assertNull(store().newest("file:///other.txt"))
    }

    @Test
    fun theLatestTextCounts_andNoneOnceItReadsLikeTheFileAgain() {
        val slot = store().open(FILE)
        slot.write(1, draft("one"))
        slot.write(2, draft("two"))
        // Overtaken on its way to the disk.
        slot.write(1, draft("one"))
        assertEquals("two", store().newest(FILE)!!.text())

        slot.write(3, null)

        assertNull(store().newest(FILE))
    }

    @Test
    fun savedOrGivenUp_theDraftIsGone_andAWriteThatComesLateStaysOut() {
        val slot = store().open(FILE)
        slot.write(1, draft("one"))

        slot.drop()
        slot.write(2, draft("two"))

        assertNull(store().newest(FILE))
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test
    fun twoEditorsOfOneFile_keepADraftEach() {
        val store = store()
        val first = store.open(FILE)
        val second = store.open(FILE)
        first.write(1, draft("first"))
        second.write(1, draft("second"))

        // Neither is on offer while its editor is there.
        assertNull(store.newest(FILE))
        second.drop()

        assertEquals("first", store().newest(FILE)!!.text())
    }

    @Test
    fun anEditorThatClosesLeavesItsDraftToTheNext_whichWaitsForItsLastWords() {
        val store = store()
        val slot = store.open(FILE)
        slot.write(1, draft("one"))
        slot.leave()
        var found: TextDraftStore.Found? = null
        val next = thread { found = store.newest(FILE) }
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (next.state != Thread.State.TIMED_WAITING && next.isAlive) check(System.nanoTime() < end)

        slot.write(2, draft("last words"))
        slot.release()
        next.join()

        assertEquals("last words", found!!.text())
    }

    @Test
    fun aDraftIsRestoredInOneEditor() {
        store().open(FILE).write(1, draft("typed"))
        val store = store()
        val found = store.newest(FILE)!!

        val slot = store.take(found)

        assertNotNull(slot)
        assertNull(store.take(found))
        // Turned down in a window that offered it as well: it is the other one's now.
        store.discard(found)
        assertEquals("typed", store().newest(FILE)!!.text())
        // The restored text goes on in the same draft, and goes with it.
        slot!!.write(1, draft("typed on"))
        assertEquals("typed on", store().newest(FILE)!!.text())
        slot.drop()
        assertNull(store().newest(FILE))
    }

    @Test
    fun aDraftWhoseEditorNeverCameUp_isOnOfferAgain() {
        store().open(FILE).write(1, draft("typed"))
        val store = store()
        val slot = store.take(store.newest(FILE)!!)!!
        assertNull(store.newest(FILE))

        slot.putBack()

        assertEquals("typed", store.newest(FILE)!!.text())
    }

    @Test
    fun aWholeTextCoversWhatChangedInItsFile_aStretchDoesNot() {
        val whole = draft("typed")
        val stretch = TextDraft(FILE, whole.stamp, UnsavedText("UTF-8", false, whole.text.stretches))
        val changed = whole.stamp.copy(mtime = whole.stamp.mtime + 1)

        assertFalse(whole.coversChanges(whole.stamp))
        assertTrue(whole.coversChanges(changed))
        // The file is gone.
        assertTrue(whole.coversChanges(null))
        assertFalse(stretch.coversChanges(changed))
    }

    @Test
    fun discardingTheLatest_leavesTheOneBefore() {
        store().open(FILE).write(1, draft("older"))
        dir.listFiles()!!.single().setLastModified(1_000_000)
        store().open(FILE).write(1, draft("newer"))
        val store = store()

        val newest = store.newest(FILE)!!
        assertEquals("newer", newest.text())
        store.discard(newest)

        assertEquals("older", store.newest(FILE)!!.text())
    }

    @Test
    fun aDamagedDraftIsNotOffered_andGoes() {
        store().open(FILE).write(1, draft("typed"))
        val file = dir.listFiles()!!.single()
        file.writeBytes(file.readBytes().copyOf(file.length().toInt() - 6))

        assertNull(store().newest(FILE))
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    @Test
    fun draftsNobodyCameBackFor_goAfterAMonth() {
        store().open(FILE).write(1, draft("old"))
        store().open("file:///fresh.txt").write(1, draft("fresh", "file:///fresh.txt"))
        val old = dir.listFiles()!!.first { store().newest(FILE)!!.file.name == it.name }
        val month = TextDraftStore.MAX_AGE_MS
        val now = old.lastModified() + 1000
        old.setLastModified(now - month - 5_000)

        TextDraftStore(dir, now = { now }).purge()

        assertNull(store().newest(FILE))
        assertTrue(store().newest("file:///fresh.txt") != null)
    }

    private fun draft(text: String, id: String = FILE) = TextDraft(
        id,
        FileStamp(5, 1),
        UnsavedText("UTF-8", true, listOf(UnsavedText.Stretch(0, 5, emptyList(), text))),
    )

    private fun TextDraftStore.Found.text() = draft.text.stretches.single().text

    private companion object {
        const val FILE = "file:///storage/emulated/0/note.txt"
    }
}
