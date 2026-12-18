package app.local1st.files.core.util

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipInputStream

/**
 * What an APK's manifest says about its place in an app: which package it belongs to, and which [split]
 * of that it is, where null is the base.
 */
internal class ApkManifest(val packageName: String?, val split: String?) {

    companion object {
        private const val RES_XML_TYPE = 0x0003
        private const val RES_XML_START_ELEMENT_TYPE = 0x0102
        private const val FLAG_UTF8 = 0x100
        private const val TYPE_STRING = 0x03

        /** Reads the manifest of the [apk] in this stream; null for an APK without one. */
        fun of(apk: InputStream): ApkManifest? {
            val zip = ZipInputStream(apk)
            return generateSequence { zip.nextEntry }
                .firstOrNull { it.name.replace('\\', '/').trimStart('/') == "AndroidManifest.xml" }
                ?.let { parse(zip.readBytes()) }
        }

        /** Reads a manifest in Android's binary XML. Throws for anything else. */
        fun parse(manifest: ByteArray): ApkManifest {
            val buf = ByteBuffer.wrap(manifest).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(at: Int) = buf.getShort(at).toInt() and 0xFFFF
            fun u8(at: Int) = buf.get(at).toInt() and 0xFF
            require(u16(0) == RES_XML_TYPE) { "Not a compiled manifest" }
            // The string pool comes first: a header with its size, its flags and where the strings start,
            // then the offset of each string.
            val pool = u16(2)
            val isUtf8 = buf.getInt(pool + 16) and FLAG_UTF8 != 0
            val strings = pool + buf.getInt(pool + 20)
            fun string(index: Int): String {
                var at = strings + buf.getInt(pool + u16(pool + 2) + index * 4)
                if (!isUtf8) {
                    var length = u16(at)
                    at += 2
                    if (length and 0x8000 != 0) {
                        length = (length and 0x7FFF shl 16) or u16(at)
                        at += 2
                    }
                    return String(manifest, at, length * 2, Charsets.UTF_16LE)
                }
                // The length in characters, then in bytes. One over 127 takes two bytes.
                at += if (u8(at) and 0x80 == 0) 1 else 2
                var length = u8(at++)
                if (length and 0x80 != 0) length = (length and 0x7F shl 8) or u8(at++)
                return String(manifest, at, length, Charsets.UTF_8)
            }
            var chunk = pool + buf.getInt(pool + 4)
            while (u16(chunk) != RES_XML_START_ELEMENT_TYPE) {
                val size = buf.getInt(chunk + 4)
                require(size >= 8) { "Damaged manifest" }
                chunk += size
            }
            // The outermost element: where its attributes start, how long each is and how many there are.
            // An attribute has the indices of its namespace, its name and its value as it was written, then
            // a typed value, whose last five bytes are its type and, for a string, the index.
            val element = chunk + u16(chunk + 2)
            val first = element + u16(element + 8)
            val texts = HashMap<String, String>()
            for (i in 0 until u16(element + 12)) {
                val attribute = first + i * u16(element + 10)
                if (buf.getInt(attribute) == -1 && u8(attribute + 15) == TYPE_STRING) {
                    texts[string(buf.getInt(attribute + 4))] = string(buf.getInt(attribute + 16))
                }
            }
            return ApkManifest(texts["package"], texts["split"])
        }
    }
}
