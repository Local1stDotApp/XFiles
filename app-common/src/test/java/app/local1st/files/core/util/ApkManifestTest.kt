package app.local1st.files.core.util

import app.local1st.files.core.aab.BinaryXml
import app.local1st.files.core.aab.ValueType
import app.local1st.files.core.aab.XmlElement
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApkManifestTest {

    @Test
    fun readsPackageAndSplit_inBothEncodings() {
        // Build tools write manifests in UTF-16, some other tools in UTF-8.
        for (utf16 in listOf(true, false)) {
            val base = ApkManifest.parse(manifest(null, utf16))
            assertEquals("com.example.app", base.packageName)
            assertNull(base.split)
            assertEquals("config.en", ApkManifest.parse(manifest("config.en", utf16)).split)
            val long = "s" + "é".repeat(200)
            assertEquals(long, ApkManifest.parse(manifest(long, utf16)).split)
        }
    }

    @Test
    fun readsTheManifestOfAnApkInAStream() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(ByteArray(100))
            zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zip.write(manifest("config.en", utf16 = true))
        }
        assertEquals("config.en", ApkManifest.of(out.toByteArray().inputStream())?.split)
    }

    @Test
    fun refusesWhatIsNoCompiledManifest() {
        assertNull(ApkManifest.of(ByteArray(0).inputStream()))
        assertTrue(runCatching { ApkManifest.parse("<manifest/>".toByteArray()) }.isFailure)
        val cut = manifest("config.en", utf16 = true).let { it.copyOf(it.size / 2) }
        assertTrue(runCatching { ApkManifest.parse(cut) }.isFailure)
    }

    private fun manifest(split: String?, utf16: Boolean): ByteArray {
        val manifest = XmlElement("", "manifest").apply {
            namespaces += XmlElement.Namespace("android", XmlElement.ANDROID, 2)
            attributeOrNew("versionCode", 0x0101021B).set(ValueType.DEC, 1)
            // The framework's attribute of the same name says something else.
            attributeOrNew("split", 0x01010549).set("not this one")
            attributeOrNew("package").set("com.example.app")
            if (split != null) attributeOrNew("split").set(split)
        }
        return BinaryXml.encode(manifest, utf16)
    }
}
