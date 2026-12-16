package app.local1st.files.core.media

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

/** What the header of a JPEG or a PNG file says that neither Android's decoder nor ExifInterface passes on. */
internal class ImageHeader(
    val isPng: Boolean = false,
    val bitsPerPixel: Int? = null,
    val dpi: Int? = null,
    /** A PNG's Exif, as it is in the file. ExifInterface would look for it through all of the pixels. */
    val exif: ByteArray? = null,
) {
    companion object {
        /**
         * Reads up to where the pixels start. Exif can come after them in a PNG, which is worth a
         * look only in a file that is jumped through ([jumps]) and not read.
         */
        fun read(input: InputStream, jumps: Boolean): ImageHeader {
            val data = DataInputStream(input)
            return try {
                when (data.readUnsignedShort()) {
                    0xFFD8 -> jpeg(data)
                    0x8950 -> png(data, jumps)
                    else -> ImageHeader()
                }
            } catch (_: IOException) {
                ImageHeader()
            }
        }

        private fun jpeg(data: DataInputStream): ImageHeader {
            var dpi: Int? = null
            try {
                while (data.readUnsignedByte() == 0xFF) {
                    var marker = data.readUnsignedByte()
                    while (marker == 0xFF) marker = data.readUnsignedByte()
                    if (marker == 0xD9 || marker == 0xDA) break
                    var left = data.readUnsignedShort() - 2
                    if (marker == 0xE0 && left >= 10) {
                        val jfif = data.ascii(5) == "JFIF\u0000"
                        data.skipAll(2)
                        val unit = data.readUnsignedByte()
                        val density = data.readUnsignedShort()
                        if (jfif && unit == 1) dpi = density
                        if (jfif && unit == 2) dpi = (density * CM_PER_INCH).roundToInt()
                        left -= 10
                    }
                    // A start of frame, in whichever way the picture is coded; C4, C8 and CC are tables.
                    if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                        val depth = data.readUnsignedByte()
                        data.skipAll(4)
                        return ImageHeader(bitsPerPixel = depth * data.readUnsignedByte(), dpi = dpi.real())
                    }
                    data.skipAll(left)
                }
            } catch (_: IOException) {
                // Cut off or damaged: what came before holds.
            }
            return ImageHeader(dpi = dpi.real())
        }

        private fun png(data: DataInputStream, jumps: Boolean): ImageHeader {
            var bits: Int? = null
            var dpi: Int? = null
            var exif: ByteArray? = null
            try {
                data.skipAll(6)
                while (true) {
                    val length = data.readInt()
                    val type = data.ascii(4)
                    if (length < 0 || type == "IEND") break
                    if (type == "IDAT" && !(jumps && exif == null)) break
                    var left = length
                    when (type) {
                        "IHDR" -> {
                            data.skipAll(8)
                            val depth = data.readUnsignedByte()
                            val channels = when (data.readUnsignedByte()) {
                                2 -> 3
                                4 -> 2
                                6 -> 4
                                else -> 1
                            }
                            bits = depth * channels
                            left -= 10
                        }
                        "pHYs" -> {
                            val perMeter = data.readInt()
                            data.skipAll(4)
                            if (data.readUnsignedByte() == 1) dpi = (perMeter * CM_PER_INCH / 100).roundToInt()
                            left -= 9
                        }
                        "eXIf" -> if (length <= MAX_EXIF_BYTES) {
                            exif = ByteArray(length).also(data::readFully)
                            left = 0
                        }
                    }
                    data.skipAll(left)
                    data.skipAll(4)
                }
            } catch (_: IOException) {
                // As above.
            }
            return ImageHeader(isPng = true, bitsPerPixel = bits, dpi = dpi.real(), exif = exif)
        }

        /** 0 and 1 are what a writer puts in that has nothing to say. */
        private fun Int?.real(): Int? = this?.takeIf { it > 1 }

        private fun DataInputStream.ascii(length: Int): String =
            String(ByteArray(length).also(::readFully), Charsets.ISO_8859_1)

        private fun DataInputStream.skipAll(count: Int) {
            var left = count
            while (left > 0) {
                val skipped = skipBytes(left)
                // skip() may stop short of the place for no reason; a read knows the end of the file.
                if (skipped <= 0) readByte()
                left -= maxOf(skipped, 1)
            }
        }

        private const val CM_PER_INCH = 2.54
        private const val MAX_EXIF_BYTES = 4 * 1024 * 1024
    }
}
