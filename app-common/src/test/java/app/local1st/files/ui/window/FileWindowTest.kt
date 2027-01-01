package app.local1st.files.ui.window

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XFileSystem
import app.local1st.files.core.fs.XId
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FileWindowTest {

    private fun offers(
        lowRam: Boolean = false,
        inPip: Boolean = false,
        multiWindow: Boolean = false,
        sdk: Int = 36,
        smallestWidthDp: Int = 800,
    ) = offersFileWindows(lowRam, inPip, multiWindow, sdk, smallestWidthDp)

    @Test
    fun aLargeScreenOffersWindows_fromAndroid12L() {
        assertTrue(offers())
        assertTrue(offers(sdk = 32, smallestWidthDp = 600))
        assertFalse(offers(sdk = 31))
        assertFalse(offers(smallestWidthDp = 599))
    }

    @Test
    fun onlyAWindowSmallerBothWaysFloats() {
        assertTrue(floats(true, 1800, 1100, 2560, 1600))
        assertFalse("left of a split", floats(true, 1267, 1600, 2560, 1600))
        assertFalse("top of a split", floats(true, 1080, 1100, 1080, 2280))
        assertFalse("the whole screen", floats(false, 2560, 1600, 2560, 1600))
    }

    @Test
    fun aPhoneOffersThemOnlyBesideAnotherWindow() {
        assertFalse(offers(smallestWidthDp = 411))
        assertTrue(offers(smallestWidthDp = 411, multiWindow = true))
        assertTrue(offers(sdk = 26, smallestWidthDp = 320, multiWindow = true))
    }

    @Test
    fun lowMemoryAndPictureInPictureOfferNone() {
        assertFalse(offers(lowRam = true, multiWindow = true))
        assertFalse(offers(inPip = true, multiWindow = true))
    }

    private fun file(
        name: String,
        id: String = "file:///sdcard/$name",
        kind: EntryKind = EntryKind.FILE,
        mime: String? = null,
    ) =
        XEntry(id = id, name = name, isDir = false, kind = kind, mime = mime)

    @Test
    fun aFileGetsTheViewerATapOpens() {
        assertEquals(FileWindowKind.TEXT, fileWindowKind(file("notes.txt")))
        assertEquals(FileWindowKind.PDF, fileWindowKind(file("paper.pdf")))
        assertEquals(FileWindowKind.IMAGE, fileWindowKind(file("cat.jpg", mime = "image/jpeg")))
        assertEquals(FileWindowKind.VIDEO, fileWindowKind(file("clip.mp4", mime = "video/mp4")))
        assertEquals(FileWindowKind.HEX, fileWindowKind(file("contacts.db")))
        assertEquals(FileWindowKind.TEXT, fileWindowKind(file("a.txt", XId.zip("/sdcard/b.zip", "in/a.txt"))))
    }

    @Test
    fun whatNeedsTheTreesOrPlaysUnseenGetsNone() {
        assertNull(fileWindowKind(XEntry(id = "file:///sdcard/a.txt", name = "a.txt", isDir = true)))
        assertNull(fileWindowKind(file("a.zip", kind = EntryKind.ARCHIVE)))
        assertNull(fileWindowKind(file("song.mp3", mime = "audio/mpeg")))
        assertNull(fileWindowKind(file("unknown.xyz")))
    }

    @Test
    fun aFileThatCanNotBeLookedUpAgainGetsNone() {
        assertNull(fileWindowKind(file("a.txt", "content://some.app/a.txt")))
        assertNull(fileWindowKind(file("a.txt", "apps://com.example/a.txt")))
    }

    @Test
    fun aWindowIsNamedByItsFileAndViewer() {
        val ids = listOf(
            "file:///sdcard/a b/100% #1?.txt",
            "file:///sdcard/笔记/é.txt",
            XId.zip("/sdcard/a.zip", "b/c.txt"),
            XId.saf("loc", listOf("primary:Docs/a.txt")),
        )
        for (id in ids) for (kind in FileWindowKind.entries) {
            assertEquals(kind to id, parseFileWindowName(fileWindowName(kind, id)))
        }
        assertEquals(ids.size, ids.map { fileWindowName(FileWindowKind.TEXT, it) }.toSet().size)
        assertNotEquals(fileWindowName(FileWindowKind.TEXT, ids[0]), fileWindowName(FileWindowKind.HEX, ids[0]))
    }

    @Test
    fun aNameOfSomethingElseIsRefused() {
        assertNull(parseFileWindowName(""))
        assertNull(parseFileWindowName("https://example.com/a"))
        assertNull(parseFileWindowName("xfiles-window:other/file%3A%2F%2F%2Fa"))
        assertNull(parseFileWindowName("xfiles-window:text/"))
    }

    @Test
    fun aChangeToTheFileOrAFolderAroundItConcernsIt() {
        val id = "file:///sdcard/docs/a.txt"
        assertTrue(isWithin(id, setOf(id)))
        assertTrue(isWithin(id, setOf("file:///sdcard/docs")))
        assertTrue(isWithin(id, setOf("trash://", "file:///sdcard")))
        assertFalse(isWithin(id, setOf("file:///sdcard/doc")))
        assertFalse(isWithin(id, setOf("file:///sdcard/other", "file:///sdcard/docs/a.txt.bak")))
        assertFalse(isWithin(id, emptySet()))
    }

    @Test
    fun aFileInAnArchiveGoesWithTheArchive() {
        val id = XId.zip("/sdcard/docs/a.zip", "in/b.txt")
        assertTrue(isWithin(id, setOf(XId.file("/sdcard/docs/a.zip"))))
        assertTrue(isWithin(id, setOf(XId.file("/sdcard/docs"))))
        assertFalse(isWithin(id, setOf(XId.file("/sdcard/docs/b.zip"))))
    }

    @Test
    fun anUnknownKindOfIdGoesByItsPath() {
        assertTrue(isWithin("other://host/a/b.txt", setOf("other://host/a")))
        assertFalse(isWithin("other://host/ab/b.txt", setOf("other://host/a")))
    }

    /** A place that says "no such file" for all that goes wrong, until its top is listed. */
    private class Server(private val files: MutableSet<String>, private val onList: Server.() -> Unit) : XFileSystem {
        override val scheme = "other"
        var reachable = false
        private fun row(id: String, isDir: Boolean) = XEntry(id, id.substringAfterLast('/'), isDir)
        override fun stat(id: String): XEntry? = when {
            id == "other://host" -> row(id, isDir = true)
            reachable && id in files -> row(id, isDir = false)
            else -> null
        }
        override fun list(dir: XEntry): List<XEntry> {
            assertEquals("other://host", dir.id)
            onList()
            return emptyList()
        }
        override fun openIn(entry: XEntry) = throw UnsupportedOperationException()
        override fun openOut(parentDir: XEntry, name: String) = throw UnsupportedOperationException()
        override fun createFile(parentDir: XEntry, name: String) = throw UnsupportedOperationException()
        override fun mkdir(parentDir: XEntry, name: String) = throw UnsupportedOperationException()
        override fun delete(entry: XEntry) = throw UnsupportedOperationException()
        override fun rename(entry: XEntry, newName: String) = throw UnsupportedOperationException()
        override fun canWrite(entry: XEntry) = false
    }

    @Test
    fun aFileIsLookedForAgainOnceItsPlaceIsOpen() {
        val server = Server(mutableSetOf("other://host/a/b.txt")) { reachable = true }
        assertEquals("other://host/a/b.txt", findFile(server, "other://host/a/b.txt")?.id)
    }

    @Test
    fun aPlaceOutOfReachSaysWhyInsteadOfNoSuchFile() {
        val server = Server(mutableSetOf("other://host/a/b.txt")) { throw IOException("Host is down") }
        assertEquals("Host is down", assertThrows(IOException::class.java) { findFile(server, "other://host/a/b.txt") }.message)
    }

    @Test
    fun aFileThatIsGoneIsNull() {
        assertNull(findFile(Server(mutableSetOf()) { reachable = true }, "other://host/a/b.txt"))
    }
}
