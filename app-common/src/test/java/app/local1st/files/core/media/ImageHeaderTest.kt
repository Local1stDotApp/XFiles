package app.local1st.files.core.media

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageHeaderTest {

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun read(file: ByteArray, jumps: Boolean = false) = ImageHeader.read(ByteArrayInputStream(file), jumps)

    private fun DataOutputStream.segment(marker: Int, body: ByteArray) {
        writeByte(0xFF)
        writeByte(marker)
        writeShort(body.size + 2)
        write(body)
    }

    private fun jfif(unit: Int, density: Int) = bytes {
        writeBytes("JFIF\u0000")
        writeShort(0x0102)
        writeByte(unit)
        writeShort(density)
        writeShort(density)
        writeShort(0)
    }

    private fun frame(depth: Int = 8, components: Int = 3) = bytes {
        writeByte(depth)
        writeShort(3000)
        writeShort(4000)
        writeByte(components)
        write(ByteArray(components * 3))
    }

    private fun jpeg(vararg segments: Pair<Int, ByteArray>) = bytes {
        writeShort(0xFFD8)
        segments.forEach { (marker, body) -> segment(marker, body) }
        writeShort(0xFFDA)
    }

    @Test
    fun aJpegTellsItsDensityAndDepth() {
        val header = read(jpeg(0xE0 to jfif(1, 300), 0xDB to ByteArray(65), 0xC2 to frame()))
        assertEquals(300, header.dpi)
        assertEquals(24, header.bitsPerPixel)
        assertFalse(header.isPng)
        // In dots per centimetre, and in grey.
        val metric = read(jpeg(0xE0 to jfif(2, 118), 0xC0 to frame(components = 1)))
        assertEquals(300, metric.dpi)
        assertEquals(8, metric.bitsPerPixel)
    }

    @Test
    fun whatAJpegDoesNotSayIsNotMadeUp() {
        // Only an aspect ratio, and the 1 that stands for nothing.
        assertNull(read(jpeg(0xE0 to jfif(0, 72), 0xC0 to frame())).dpi)
        assertNull(read(jpeg(0xE0 to jfif(1, 1), 0xC0 to frame())).dpi)
        // Another kind of APP0, as long as a JFIF one, must not throw the count off.
        val other = read(jpeg(0xE0 to "JFXX\u0000".toByteArray() + ByteArray(40) { 1 }, 0xC0 to frame()))
        assertNull(other.dpi)
        assertEquals(24, other.bitsPerPixel)
        // A table's marker lies among those of the frames.
        assertEquals(24, read(jpeg(0xC4 to ByteArray(30) { 9 }, 0xC0 to frame())).bitsPerPixel)
    }

    @Test
    fun aDamagedFileTellsWhatCameBefore() {
        val whole = jpeg(0xE0 to jfif(1, 96), 0xDB to ByteArray(65), 0xC0 to frame())
        for (end in 0..whole.size) read(whole.copyOf(end))
        assertEquals(96, read(whole.copyOf(40)).dpi)
        assertNull(read(whole.copyOf(40)).bitsPerPixel)
        assertNull(read("GIF89a and more".toByteArray()).bitsPerPixel)
        assertNull(read(ByteArray(0)).dpi)
    }

    private fun DataOutputStream.chunk(type: String, body: ByteArray) {
        writeInt(body.size)
        writeBytes(type)
        write(body)
        writeInt(0)
    }

    private fun png(depth: Int, color: Int, vararg chunks: Pair<String, ByteArray>) = bytes {
        writeLong(0x89504E470D0A1A0AuL.toLong())
        chunk("IHDR", bytes { writeInt(640); writeInt(480); writeByte(depth); writeByte(color); write(ByteArray(3)) })
        chunks.forEach { (type, body) -> chunk(type, body) }
        chunk("IEND", ByteArray(0))
    }

    private fun perMeter(dots: Int, unit: Int = 1) = bytes { writeInt(dots); writeInt(dots); writeByte(unit) }

    @Test
    fun aPngTellsItsDepthDensityAndExif() {
        val exif = ByteArray(200) { it.toByte() }
        val header = read(png(8, 6, "pHYs" to perMeter(2835), "eXIf" to exif, "IDAT" to ByteArray(99)))
        assertTrue(header.isPng)
        assertEquals(32, header.bitsPerPixel)
        assertEquals(72, header.dpi)
        assertArrayEquals(exif, header.exif)
        // In whichever order the two come.
        assertEquals(72, read(png(8, 6, "eXIf" to exif, "pHYs" to perMeter(2835), "IDAT" to ByteArray(99))).dpi)
        // Sixteen bits of grey; a palette of sixteen; without a unit the numbers are only a ratio.
        assertEquals(16, read(png(16, 0)).bitsPerPixel)
        assertEquals(4, read(png(4, 3)).bitsPerPixel)
        assertNull(read(png(8, 2, "pHYs" to perMeter(2835, unit = 0))).dpi)
    }

    @Test
    fun exifBehindThePixelsIsFoundOnlyByJumpingOverThem() {
        val exif = byteArrayOf(1, 2, 3)
        val file = png(8, 2, "IDAT" to ByteArray(70_000), "IDAT" to ByteArray(10), "eXIf" to exif)
        assertArrayEquals(exif, read(file, jumps = true).exif)
        assertNull(read(file, jumps = false).exif)
        assertEquals(24, read(file, jumps = false).bitsPerPixel)
    }

    @Test
    fun aChunkThatSaysItIsEndlessIsNotBelieved() {
        val lying = png(8, 2).copyOf(33) + bytes { writeInt(Int.MAX_VALUE); writeBytes("eXIf"); writeInt(7) }
        assertNull(read(lying, jumps = true).exif)
        val negative = png(8, 2).copyOf(33) + bytes { writeInt(-5); writeBytes("tEXt") }
        assertEquals(24, read(negative, jumps = true).bitsPerPixel)
    }
}
