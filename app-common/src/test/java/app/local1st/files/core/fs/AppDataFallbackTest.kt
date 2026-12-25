package app.local1st.files.core.fs

import app.local1st.files.core.util.StandardDirs
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppDataFallbackTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val phone = "/storage/emulated/0"
    private val card = "/storage/1A2B-3C4D"

    private fun folderOf(path: String) = AppDataFolder.of(path, listOf(phone, card), phone)

    @Test
    fun onlyAndroidDataAndObbOfAVolumeAreGranted() {
        assertEquals(AppDataFolder("primary", phone, "data"), folderOf("$phone/Android/data"))
        assertEquals(AppDataFolder("primary", phone, "data"), folderOf("$phone/Android/data/com.foo/files"))
        assertEquals(AppDataFolder("primary", phone, "obb"), folderOf("$phone/Android/obb"))
        assertEquals(AppDataFolder("1A2B-3C4D", card, "data"), folderOf("$card/Android/data/com.foo"))
        listOf(
            "$phone/Android",
            "$phone/Android/media/com.foo",
            "$phone/Android/database",
            "$phone/Download/Android/data",
            "/data/data/com.foo",
        ).forEach { assertNull(it, folderOf(it)) }
    }

    @Test
    fun aGrantIsRecognisedByItsOwnDocumentOnly() {
        assertEquals(folderOf("$phone/Android/data"), AppDataFolder.ofDocument("primary:Android/data", phone))
        assertEquals(folderOf("$card/Android/obb"), AppDataFolder.ofDocument("1A2B-3C4D:Android/obb", phone))
        listOf("primary:", "primary:Android", "primary:Android/data/com.foo", "primary:Download")
            .forEach { assertNull(it, AppDataFolder.ofDocument(it, phone)) }
    }

    @Test
    fun safIdsNameEveryFolderOnTheWayAndLeadBackToThePath() {
        val folder = AppDataFolder("primary", phone, "data")
        assertEquals(emptyList<String>(), XId.safDocumentIds(folder.safId("$phone/Android/data")))
        val id = folder.safId("$phone/Android/data/com.foo/files")
        assertEquals(
            listOf("primary:Android/data/com.foo", "primary:Android/data/com.foo/files"),
            XId.safDocumentIds(id),
        )
        assertEquals("$phone/Android/data/com.foo/files", AppDataFolder.pathOf(id))
        assertEquals(
            listOf(id, folder.safId("$phone/Android/data/com.foo"), "file://$phone/Android/data", "file://$phone/Android"),
            generateSequence(id) { XId.parent(it) }.take(4).toList(),
        )
        assertEquals("com.foo", StandardDirs.ownerPackageOf(folder.safId("$phone/Android/data/com.foo")))
        assertNull(AppDataFolder.pathOf(XId.saf("some-uuid", listOf("primary:Android/data/com.foo"))))
    }

    // ---- what File cannot list ----

    private lateinit var data: File
    private var granted = false
    private val documents = RecordingDocuments()

    private val grants = object : AppDataGrants {
        override fun folderOf(path: String) =
            AppDataFolder.of(path, listOf(temporaryFolder.root.path), temporaryFolder.root.path)

        override fun isGranted(folder: AppDataFolder) = granted
    }

    private val fs = LocalFileSystem(appData = AppDataFallback(grants, documents))

    @Before
    fun closeAndroidData() {
        data = File(temporaryFolder.root, "Android/data").apply { mkdirs() }
    }

    private fun close(dir: File) {
        dir.setReadable(false)
        assumeTrue("root can list everything", dir.list() == null)
    }

    private fun entry(dir: File) = XEntry(id = XId.file(dir.path), name = dir.name, isDir = true)

    @Test
    fun withoutAGrantTheListingSaysWhichFolderNeedsOne() {
        close(data)
        val error = assertThrows(AppDataGrantNeeded::class.java) { fs.list(entry(data)) }
        assertEquals(data.path, error.folder.path)
        assertEquals("Cannot read data", error.message)
        assertEquals(emptyList<String>(), documents.asked)
    }

    @Test
    fun aGrantListsAndCountsTheFolder() {
        close(data)
        granted = true
        assertEquals(listOf("from the grant"), fs.list(entry(data)).map { it.name })
        fs.tally(entry(data), IgnoredTally)
        assertEquals(listOf(data.path, data.path), documents.asked.map { AppDataFolder.pathOf(it) })
    }

    @Test
    fun aFolderFileCanReadNeverUsesTheGrant() {
        granted = true
        File(data, "com.foo").mkdir()
        assertEquals(listOf("com.foo"), fs.list(entry(data)).map { it.name })
        assertEquals(emptyList<String>(), documents.asked)
    }

    @Test
    fun otherFoldersKeepTheirOwnError() {
        val other = temporaryFolder.newFolder("Download")
        close(other)
        val refused = assertThrows(IOException::class.java) { fs.list(entry(other)) }
        assertFalse(refused is AppDataGrantNeeded)
        val gone = assertThrows(IOException::class.java) { fs.list(entry(File(data, "com.gone"))) }
        assertFalse(gone is AppDataGrantNeeded)
    }

    private object IgnoredTally : FolderTally {
        override fun file(size: Long) = Unit
        override fun folder(dir: XEntry, key: String?) = Unit
        override fun folders(count: Long) = Unit
        override fun unread(count: Long) = Unit
    }

    private class RecordingDocuments : XFileSystem {
        val asked = mutableListOf<String>()
        override val scheme = XId.SCHEME_SAF

        override fun list(dir: XEntry): List<XEntry> {
            asked += dir.id
            return listOf(XEntry(id = XId.child(dir, "x"), name = "from the grant", isDir = true))
        }

        override fun stat(id: String): XEntry? = null
        override fun canWrite(entry: XEntry): Boolean = true
        override fun openIn(entry: XEntry): InputStream = throw IOException()
        override fun openOut(parentDir: XEntry, name: String): OutputStream = throw IOException()
        override fun createFile(parentDir: XEntry, name: String): XEntry = throw IOException()
        override fun mkdir(parentDir: XEntry, name: String): XEntry = throw IOException()
        override fun delete(entry: XEntry) = throw IOException()
        override fun rename(entry: XEntry, newName: String): XEntry = throw IOException()
    }
}
