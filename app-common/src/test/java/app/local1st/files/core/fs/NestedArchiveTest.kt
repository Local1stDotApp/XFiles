package app.local1st.files.core.fs

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Archives inside archives: read in place when stored in a zip, from a copy otherwise. */
class NestedArchiveTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val fileSystem = ArchiveFileSystem(mimeOf = { null })

    @Test
    fun apkStoredInABundleOpensAsAFolder() {
        val base = zip("AndroidManifest.xml" to "manifest", "res/values/strings.xml" to "strings")
        val bundle = archive("app.apks", stored("base.apk" to base, "split_config.en.apk" to zip("a" to "b")))

        val apk = fileSystem.list(bundle).first { it.name == "base.apk" }
        assertEquals(EntryKind.ARCHIVE, apk.kind)
        assertTrue(apk.isContainer)
        assertEquals(XId.zip(bundle.path, "base.apk"), apk.id)
        assertEquals(base.size.toLong(), apk.size)

        val top = fileSystem.list(apk)
        assertEquals(listOf("res", "AndroidManifest.xml"), top.map(XEntry::name))
        assertEquals(XId.zip(bundle.path, "base.apk/AndroidManifest.xml"), top[1].id)
        // The rows above an entry are the ones its id leads back through.
        assertEquals(apk.id, XId.parent(top[1].id))
        assertEquals("manifest", text(top[1]))

        val strings = fileSystem.list(fileSystem.list(top[0]).single()).single()
        assertEquals(XId.zip(bundle.path, "base.apk/res/values/strings.xml"), strings.id)
        assertEquals("strings", text(strings))
        assertEquals(strings, fileSystem.stat(strings.id))
    }

    @Test
    fun theInnerArchiveItselfStillReadsAsAFile() {
        val base = zip("inside" to "hello")
        val bundle = archive("app.apks", stored("base.apk" to base))

        val apk = fileSystem.stat(XId.zip(bundle.path, "base.apk"))
        assertNotNull(apk)
        assertEquals(base.toList(), fileSystem.openIn(apk!!).use { it.readBytes() }.toList())
    }

    @Test
    fun compressedZipInAZipIsReadFromACopy() {
        val outer = archive("outer.zip", zip("docs/inner.zip" to zip("note.txt" to "deflated")))

        val docs = fileSystem.list(outer).single()
        val inner = fileSystem.list(docs).single()
        assertEquals(EntryKind.ARCHIVE, inner.kind)
        assertEquals("deflated", text(fileSystem.list(inner).single()))
    }

    @Test
    fun otherFormatsNest_inEitherDirection() {
        val tarGz = tarGz("a/b.txt" to "from a tar")
        val zipHoldingTar = archive("holder.zip", stored("backup.tar.gz" to tarGz))
        val tar = fileSystem.list(zipHoldingTar).single()
        val file = fileSystem.list(fileSystem.list(tar).single()).single()
        assertEquals(XId.zip(zipHoldingTar.path, "backup.tar.gz/a/b.txt"), file.id)
        assertEquals("from a tar", text(file))

        val tarHoldingZip = archive("holder.tar.gz", tarGz("pack.zip" to zip("x" to "from a zip")))
        val pack = fileSystem.list(tarHoldingZip).single()
        assertEquals("from a zip", text(fileSystem.list(pack).single()))
    }

    @Test
    fun archivesNestMoreThanOnce() {
        val innermost = zip("deep.txt" to "three down")
        val middle = stored("innermost.zip" to innermost)
        val outer = archive("outer.zip", stored("middle.zip" to middle))

        val id = XId.zip(outer.path, "middle.zip/innermost.zip/deep.txt")
        val deep = fileSystem.stat(id)
        assertNotNull(deep)
        assertEquals("three down", text(deep!!))
    }

    @Test
    fun extractingAnInnerArchiveVisitsItsOwnFiles() {
        val base = zip("AndroidManifest.xml" to "manifest", "res/values/strings.xml" to "strings")
        val bundle = archive("app.apks", stored("base.apk" to base, "other.apk" to zip("a" to "b")))
        val apk = fileSystem.list(bundle).first { it.name == "base.apk" }

        val seen = LinkedHashMap<String, String>()
        fileSystem.forEachFile(apk) { innerPath, input -> seen[innerPath] = input.readBytes().decodeToString() }

        // Keyed as the ids of its rows are, which is how an extract finds where each one goes.
        assertEquals(
            mapOf(
                "base.apk/AndroidManifest.xml" to "manifest",
                "base.apk/res/values/strings.xml" to "strings",
            ),
            seen,
        )
    }

    @Test
    fun filesPickedFromSeveralArchivesAreReadTogether() {
        val tar = tarGz("a/1.txt" to "one", "a/2.txt" to "two", "b/3.txt" to "three")
        val outer = archive(
            "outer.zip",
            stored("pack.tar.gz" to tar, "base.apk" to zip("x" to "in the apk"), "top.txt" to "top".toByteArray()),
        )
        // Not in the order the archives have them.
        val ids = listOf(
            XId.zip(outer.path, "pack.tar.gz/b/3.txt"),
            XId.zip(outer.path, "top.txt"),
            XId.zip(outer.path, "base.apk/x"),
            XId.zip(outer.path, "pack.tar.gz/a/1.txt"),
        )

        val seen = LinkedHashMap<String, String>()
        fileSystem.readFiles(ids) { id, input -> seen[id] = input.readBytes().decodeToString() }

        assertEquals(ids.toSet(), seen.keys)
        assertEquals(listOf("three", "top", "in the apk", "one"), ids.map(seen::getValue))
        // Each archive in its own order: the tar's first file before its last.
        assertTrue(seen.keys.indexOf(ids[3]) < seen.keys.indexOf(ids[0]))
    }

    @Test
    fun readingTogetherRefusesFoldersAndMissingFiles() {
        val outer = archive("outer.zip", zip("docs/note.txt" to "note"))

        assertThrows(IOException::class.java) {
            fileSystem.readFiles(listOf(XId.zip(outer.path, "docs"))) { _, _ -> }
        }
        assertThrows(IOException::class.java) {
            fileSystem.readFiles(listOf(XId.zip(outer.path, "docs/missing.txt"))) { _, _ -> }
        }
    }

    @Test
    fun pathsThatLeadNowhereAreNotFound() {
        val bundle = archive("app.apks", stored("base.apk" to zip("inside" to "x"), "notes.txt" to "plain".toByteArray()))

        assertNull(fileSystem.stat(XId.zip(bundle.path, "base.apk/missing")))
        assertNull(fileSystem.stat(XId.zip(bundle.path, "notes.txt/inside")))
        assertNull(fileSystem.stat(XId.zip(bundle.path, "missing.apk/inside")))
    }

    @Test
    fun aFileThatOnlyLooksLikeAnArchiveFailsWhenOpened() {
        val outer = archive("outer.zip", stored("broken.zip" to "not a zip at all".toByteArray()))
        val broken = fileSystem.list(outer).single()

        assertThrows(IOException::class.java) { fileSystem.list(broken) }
    }

    @Test
    fun aReplacedOuterArchiveIsReadAgain() {
        val file = temporaryFolder.root.resolve("app.apks")
        file.writeBytes(stored("base.apk" to zip("inside" to "first")))
        val bundle = entryOf(file)
        assertEquals("first", text(fileSystem.list(fileSystem.list(bundle).single()).single()))

        file.writeBytes(stored("padding" to ByteArray(100), "base.apk" to zip("inside" to "second!")))
        file.setLastModified(file.lastModified() + 5_000)
        val apk = fileSystem.list(bundle).first { it.name == "base.apk" }
        assertEquals("second!", text(fileSystem.list(apk).single()))
    }

    private fun text(entry: XEntry): String = fileSystem.openIn(entry).use { it.readBytes().decodeToString() }

    private fun archive(name: String, bytes: ByteArray): XEntry =
        entryOf(temporaryFolder.root.resolve(name).apply { writeBytes(bytes) })

    private fun entryOf(file: File) = XEntry(
        id = XId.file(file.absolutePath),
        name = file.name,
        isDir = false,
        kind = EntryKind.ARCHIVE,
        localPath = file.absolutePath,
    )

    private fun zip(vararg members: Pair<String, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            members.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytesOf(content))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A zip whose members are there as they are, the way split-APK bundles keep their APKs. */
    private fun stored(vararg members: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            members.forEach { (name, bytes) ->
                zip.putNextEntry(
                    ZipEntry(name).apply {
                        method = ZipEntry.STORED
                        size = bytes.size.toLong()
                        compressedSize = bytes.size.toLong()
                        crc = CRC32().apply { update(bytes) }.value
                    },
                )
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun tarGz(vararg members: Pair<String, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        TarArchiveOutputStream(GzipCompressorOutputStream(out)).use { tar ->
            members.forEach { (name, content) ->
                val bytes = bytesOf(content)
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        return out.toByteArray()
    }

    private fun bytesOf(content: Any): ByteArray = when (content) {
        is ByteArray -> content
        else -> content.toString().toByteArray()
    }
}
