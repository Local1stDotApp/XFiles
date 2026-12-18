package app.local1st.files.core.thumb

import app.local1st.files.core.aab.BinaryXml
import app.local1st.files.core.aab.XmlElement
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkIconFetcherTest {

    @Test
    fun loneApk_isTheBase() {
        assertEquals("universal.apk", baseOf("universal.apk" to apk(split = null)))
    }

    @Test
    fun saiAndApkMirrorBundles_nameTheBase() {
        val base = baseOf(
            "split_config.arm64_v8a.apk" to apk(split = "config.arm64_v8a"),
            "base.apk" to apk(split = null),
            "split_config.xxhdpi.apk" to apk(split = "config.xxhdpi"),
        )
        assertEquals("base.apk", base)
    }

    @Test
    fun bundletoolApks_nameTheBaseMaster() {
        val base = baseOf(
            "toc.pb" to byteArrayOf(0),
            "splits/base-xxhdpi.apk" to apk(split = "config.xxhdpi"),
            "splits/base-master.apk" to apk(split = null),
        )
        assertEquals("splits/base-master.apk", base)
    }

    @Test
    fun apkPureBundle_findsTheBaseByItsManifest() {
        val base = baseOf(
            "icon.png" to byteArrayOf(0),
            "config.arm64_v8a.apk" to apk(split = "config.arm64_v8a"),
            "com.example.app.apk" to apk(split = null),
            "config.en.apk" to apk(split = "config.en"),
        )
        assertEquals("com.example.app.apk", base)
    }

    @Test
    fun bundleWithoutAReadableBase_hasNone() {
        assertNull(baseOf("manifest.json" to "{}".toByteArray()))
        assertNull(
            baseOf(
                "config.arm64_v8a.apk" to apk(split = "config.arm64_v8a"),
                "garbage.apk" to "not a zip".toByteArray(),
            ),
        )
    }

    @Test
    fun storedBase_givesItsResourceFiles_andLeavesCodeBehind() {
        val table = ByteArray(1000) { it.toByte() }
        val base = zip(
            "classes.dex" to ByteArray(4096),
            "lib/arm64-v8a/libapp.so" to ByteArray(4096),
            "assets/data.bin" to ByteArray(4096),
            "META-INF/CERT.RSA" to ByteArray(16),
            "res/mipmap-xxxhdpi/ic_launcher.png" to "png".toByteArray(),
            "r/a.xml" to "renamed by a shrinker".toByteArray(),
            "AndroidManifest.xml" to "manifest".toByteArray(),
            "resources.arsc" to table,
        )
        val bundle = Files.createTempFile("bundle", ".apks").toFile()
        val out = Files.createTempFile("part", ".apk").toFile()
        try {
            bundle.writeBytes(stored("split_config.en.apk" to ByteArray(32), "base.apk" to base))

            ApkIconFetcher.storedBase(bundle, "base.apk")!!.use { apk ->
                val files = ApkIconFetcher.resourceEntries(apk)
                assertEquals(
                    setOf("res/mipmap-xxxhdpi/ic_launcher.png", "r/a.xml", "AndroidManifest.xml", "resources.arsc"),
                    files.keys,
                )
                ApkIconFetcher.writeApk(
                    apk,
                    listOf(files.getValue("AndroidManifest.xml"), files.getValue("r/a.xml"), files.getValue("resources.arsc")),
                    out,
                )
            }

            ZipFile(out).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                assertEquals(listOf("resources.arsc", "AndroidManifest.xml", "r/a.xml"), names)
                val entry = zip.getEntry("resources.arsc")
                assertEquals(ZipEntry.STORED, entry.method)
                assertArrayEquals(table, zip.getInputStream(entry).use { it.readBytes() })
                assertEquals("renamed by a shrinker", zip.getInputStream(zip.getEntry("r/a.xml")).use { it.readBytes().decodeToString() })
            }
            // Android maps the table straight from the file, and takes it only where it starts
            // on a 4-byte boundary: after the first local header, 30 bytes and the name.
            assertArrayEquals(table, out.readBytes().copyOfRange(44, 44 + table.size))
        } finally {
            bundle.delete()
            out.delete()
        }
    }

    @Test
    fun compressedOrMissingBase_isNotOpenedInPlace() {
        val base = zip("AndroidManifest.xml" to "manifest".toByteArray())
        val bundle = Files.createTempFile("bundle", ".apks").toFile()
        try {
            bundle.writeBytes(zip("base.apk" to base))
            assertNull(ApkIconFetcher.storedBase(bundle, "base.apk"))

            bundle.writeBytes(stored("base.apk" to base))
            assertNull(ApkIconFetcher.storedBase(bundle, "missing.apk"))
        } finally {
            bundle.delete()
        }
    }

    @Test
    fun xmlReferences_areTheResourcesItsAttributesNameByReference() {
        // <adaptive-icon> with a background color given in place, a foreground and a
        // monochrome layer given by reference, the second from a shared library.
        val xml = compiledXml(
            listOf(TYPE_COLOR to 0xFFFFFFFF.toInt()),
            listOf(TYPE_REFERENCE to 0x7F080123),
            listOf(TYPE_STRING to 7, TYPE_DYNAMIC_REFERENCE to 0x02080001),
        )

        assertEquals(setOf(0x7F080123, 0x02080001), ApkIconFetcher.xmlReferences(xml))
    }

    @Test
    fun xmlReferences_ofBrokenInput_areWhatCouldBeRead() {
        val xml = compiledXml(listOf(TYPE_REFERENCE to 0x7F080001), listOf(TYPE_REFERENCE to 0x7F080002))

        assertEquals(emptySet<Int>(), ApkIconFetcher.xmlReferences(ByteArray(0)))
        assertEquals(emptySet<Int>(), ApkIconFetcher.xmlReferences("<vector/>".toByteArray()))
        // Cut inside the second element.
        assertEquals(setOf(0x7F080001), ApkIconFetcher.xmlReferences(xml.copyOf(xml.size - 4)))
    }

    /** A compiled XML file with one element per list, holding the typed attribute values given. */
    private fun compiledXml(vararg elements: List<Pair<Int, Int>>): ByteArray {
        val body = ByteArrayOutputStream()
        fun ByteArrayOutputStream.u16(v: Int) { write(v and 0xFF); write((v shr 8) and 0xFF) }
        fun ByteArrayOutputStream.u32(v: Int) { u16(v and 0xFFFF); u16((v ushr 16) and 0xFFFF) }
        // An end-namespace chunk first: the reader has to step over chunks that are not elements.
        body.u16(0x0101); body.u16(16); body.u32(24); repeat(4) { body.u32(0) }
        for (attributes in elements) {
            body.u16(0x0102); body.u16(16); body.u32(16 + 20 + 20 * attributes.size)
            body.u32(1); body.u32(-1) // line, comment
            body.u32(-1); body.u32(0) // namespace, name
            body.u16(20); body.u16(20); body.u16(attributes.size)
            body.u16(0); body.u16(0); body.u16(0)
            for ((type, data) in attributes) {
                body.u32(-1); body.u32(0); body.u32(-1) // namespace, name, raw value
                body.u16(8); body.write(0); body.write(type); body.u32(data)
            }
        }
        val out = ByteArrayOutputStream()
        out.u16(0x0003); out.u16(8); out.u32(8 + body.size())
        out.write(body.toByteArray())
        return out.toByteArray()
    }

    private fun baseOf(vararg members: Pair<String, ByteArray>): String? {
        val bundle = Files.createTempFile("bundle", ".apks").toFile()
        try {
            bundle.writeBytes(zip(*members))
            return ZipFile(bundle).use { ApkIconFetcher.baseApkOf(it)?.name }
        } finally {
            bundle.delete()
        }
    }

    /** An APK as far as the base lookup reads one: a zip that opens on its binary manifest. */
    private fun apk(split: String?): ByteArray =
        zip("AndroidManifest.xml" to manifest(split), "classes.dex" to ByteArray(64))

    private fun manifest(split: String?): ByteArray {
        val manifest = XmlElement("", "manifest").apply {
            attributeOrNew("package").set("com.example.app")
            if (split != null) attributeOrNew("split").set(split)
        }
        return BinaryXml.encode(manifest, utf16 = true)
    }

    /** A zip whose members are there as they are, the way bundles keep their APKs. */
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

    private fun zip(vararg members: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            members.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** android.util.TypedValue's data types. */
    private companion object {
        const val TYPE_REFERENCE = 0x01
        const val TYPE_STRING = 0x03
        const val TYPE_DYNAMIC_REFERENCE = 0x07
        const val TYPE_COLOR = 0x1C
    }
}
