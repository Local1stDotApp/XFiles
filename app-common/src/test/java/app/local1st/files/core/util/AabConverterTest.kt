package app.local1st.files.core.util

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AabConverterTest {

    @Test
    fun aBundleThatNeedsTheSdkRuntimeIsRecognised() {
        assertTrue(withBundle("base/runtime_enabled_sdk_config.pb" to byteArrayOf(10, 0)))
    }

    @Test
    fun anEmptySdkConfigOrNoneNeedsNoSdkRuntime() {
        assertFalse(withBundle("base/runtime_enabled_sdk_config.pb" to byteArrayOf()))
        assertFalse(withBundle("base/manifest/AndroidManifest.xml" to byteArrayOf(1)))
    }

    private fun withBundle(vararg entries: Pair<String, ByteArray>): Boolean {
        val file: File = Files.createTempFile("bundle", ".aab").toFile()
        try {
            ZipOutputStream(file.outputStream()).use { zip ->
                entries.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return AabConverter.needsSdkRuntime(file)
        } finally {
            file.delete()
        }
    }
}
