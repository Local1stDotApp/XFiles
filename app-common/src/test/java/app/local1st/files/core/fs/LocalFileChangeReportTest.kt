package app.local1st.files.core.fs

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What the local file system and the bin tell the media index: one path per call. No
 * extensions on the names: a typed one would ask MimeTypeMap, which JVM tests don't have.
 */
class LocalFileChangeReportTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val reported = ArrayList<String>()
    private val fileSystem = LocalFileSystem(onChanged = { reported += it })

    private fun entry(file: File) = checkNotNull(fileSystem.stat(XId.file(file.absolutePath)))

    private fun taken(): List<String> = reported.toList().also { reported.clear() }

    @Test
    fun aNewFolderIsReported_oneThatWasThereIsNot() {
        val root = entry(temporaryFolder.root)

        val made = fileSystem.mkdir(root, "made")
        assertEquals(listOf(made.path), taken())

        fileSystem.mkdir(root, "made")
        assertTrue(taken().isEmpty())
    }

    @Test
    fun aWrittenFileIsReportedOnceItIsClosed() {
        val root = entry(temporaryFolder.root)
        val path = File(temporaryFolder.root, "out").path

        val out = fileSystem.openOut(root, "out")
        out.write(ByteArray(3))
        assertTrue(taken().isEmpty())
        out.close()
        out.close()

        assertEquals(listOf(path), taken())
        assertEquals(3L, File(path).length())
    }

    @Test
    fun createRenameSaveAndDeleteAreReported() {
        val root = entry(temporaryFolder.root)

        val created = fileSystem.createFile(root, "note")
        assertEquals(listOf(created.path), taken())

        val renamed = fileSystem.rename(created, "letter")
        assertEquals(listOf(created.path, renamed.path), taken())

        fileSystem.replaceContents(renamed, "text".toByteArray())
        assertEquals(listOf(renamed.path), taken())
        assertEquals("text", File(renamed.path).readText())

        // A folder is one path, whatever is in it.
        val folder = File(temporaryFolder.root, "folder").apply {
            mkdir()
            resolve("a").writeText("a")
            resolve("b").writeText("b")
        }
        fileSystem.delete(entry(folder))
        assertEquals(listOf(folder.path), taken())
    }

    @Test
    fun theBinReportsWhereAFileLeftAndWhereItCameBack() {
        val volume = temporaryFolder.newFolder("volume")
        val store = TrashStore(
            volumes = { listOf(TrashVolume(volume.absolutePath, "Internal", writable = true)) },
            onChanged = { reported += it },
        )
        val file = File(volume, "docs/a").apply {
            parentFile!!.mkdirs()
            writeText("a")
        }

        val record = store.trash(entry(file))
        assertEquals(listOf(file.path), taken())

        val back = store.restore(record, "a (1)")
        assertEquals(listOf(back.path), taken())
        assertEquals("a", back.readText())
    }
}
