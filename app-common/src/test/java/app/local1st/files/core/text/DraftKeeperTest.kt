package app.local1st.files.core.text

import app.local1st.files.core.fs.FileStamp
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftKeeperTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var dir: File
    private val job = Job()
    private val scope = CoroutineScope(job + Dispatchers.IO)
    private val revision = AtomicLong()
    private val writes = AtomicInteger()
    @Volatile private var typed: String? = null

    @Before
    fun setUp() {
        dir = File(temporaryFolder.root, "drafts")
    }

    @Test
    fun whatIsTypedIsKeptAfterAPause_andTheLastWordIsNeverMissed() = runBlocking {
        val keeper = keeper(pauseMs = 5)
        for (i in 1..200) {
            type("text $i")
            keeper.changed()
            if (i % 20 == 0) delay(3)
        }

        withTimeout(TIMEOUT_MS) { while (kept() != "text 200") delay(1) }
        // Many keys, few writes.
        assertTrue("${writes.get()} writes", writes.get() < 200)
    }

    @Test
    fun aFlushDoesNotWaitForThePause() = runBlocking {
        val keeper = keeper(pauseMs = 1_000_000)
        type("text")
        keeper.changed()
        assertNull(kept())

        keeper.flush()

        withTimeout(TIMEOUT_MS) { while (kept() != "text") delay(1) }
    }

    @Test
    fun closingKeepsWhatWasTyped_droppingDoesNot() = runBlocking {
        val store = TextDraftStore(dir)
        val closed = keeper(pauseMs = 1_000_000, store = store)
        type("typed")
        closed.close()
        // The store that offers it is the one the editor has: it waits for the last write.
        val found = store.newest(FILE)!!
        assertEquals("typed", found.draft.text.stretches.single().text)

        val restored = keeper(pauseMs = 1_000_000, slot = store.take(found)!!)
        restored.drop()
        restored.close()

        assertNull(store.newest(FILE))
    }

    @Test
    fun anEditorThatIsToClose_hearsThatItsTextCouldNotBeKept() {
        val keeper = keeper(pauseMs = 1_000_000)
        type("typed")
        // No folder can be made here, as when the storage is full.
        dir.writeText("")

        assertThrows(IOException::class.java) { keeper.keepNow() }

        dir.delete()
        keeper.keepNow()
        assertEquals("typed", kept())
    }

    private fun type(text: String) {
        typed = text
        revision.incrementAndGet()
    }

    private fun kept(): String? = TextDraftStore(dir).newest(FILE)?.draft?.text?.stretches?.single()?.text

    private fun keeper(
        pauseMs: Long,
        store: TextDraftStore = TextDraftStore(dir),
        slot: TextDraftStore.Slot = store.open(FILE),
    ) = DraftKeeper(
        slot = slot,
        scope = scope,
        revision = revision::get,
        draft = {
            writes.incrementAndGet()
            typed?.let {
                val stretch = UnsavedText.Stretch(0, 5, emptyList(), it)
                TextDraft(FILE, FileStamp(5, 1), UnsavedText("UTF-8", true, listOf(stretch)))
            }
        },
        pauseMs = pauseMs,
    )

    private companion object {
        const val FILE = "file:///storage/emulated/0/note.txt"
        const val TIMEOUT_MS = 30_000L
    }
}
