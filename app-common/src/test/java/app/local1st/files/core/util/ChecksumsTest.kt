package app.local1st.files.core.util

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecksumsTest {

    private val abc = mapOf(
        Checksum.MD5 to "900150983cd24fb0d6963f7d28e17f72",
        Checksum.SHA1 to "a9993e364706816aba3e25717850c26c9cd0d89d",
        Checksum.SHA256 to "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
    )
    private val abcSha512 = "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
        "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f"

    private fun of(input: InputStream, kinds: Set<Checksum> = Checksums.STANDARD, onRead: (Long) -> Unit = {}) =
        runBlocking { Checksums.of(input, kinds, onRead) }

    @Test
    fun publishedTestVectors() {
        assertEquals(abc, of("abc".byteInputStream()))
        assertEquals(abcSha512, of("abc".byteInputStream(), setOf(Checksum.SHA512)).getValue(Checksum.SHA512))
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", of("".byteInputStream()).getValue(Checksum.MD5))
        Checksum.entries.forEach { assertEquals(it.hexLength / 2, MessageDigest.getInstance(it.label).digestLength) }
    }

    @Test
    fun aFileOfAnyLengthIsHashedWholeAndInOrder() {
        val piece = 1024 * 1024
        for (size in listOf(piece - 1, piece, piece + 1, 2 * piece, 3 * piece + 17)) {
            val bytes = Random(size).nextBytes(size)
            val expected = Checksums.STANDARD.associateWith { kind ->
                MessageDigest.getInstance(kind.label).digest(bytes).joinToString("") { "%02x".format(it) }
            }
            val heard = ArrayList<Long>()
            // A provider's pipe hands out a little at a time.
            assertEquals("$size bytes", expected, of(Dribble(bytes), onRead = heard::add))
            assertEquals(size.toLong(), heard.last())
            assertTrue(heard.zipWithNext().all { (a, b) -> a < b })
        }
    }

    @Test
    fun aReadThatFailsHasNoChecksum() {
        val broken = object : InputStream() {
            private var left = 2_500_000
            override fun read(): Int = if (left-- > 0) 1 else throw IOException("lost")
        }
        assertThrows(IOException::class.java) { of(broken) }
    }

    @Test
    fun aPastedChecksumIsKnownByItsLength() {
        Checksums.STANDARD.forEach { kind ->
            assertEquals(ChecksumVerdict.Match(kind), Checksums.compare(abc.getValue(kind), abc))
            assertEquals(ChecksumVerdict.Mismatch, Checksums.compare("0" + abc.getValue(kind).drop(1), abc))
        }
    }

    @Test
    fun aChecksumIsFoundInWhatPagesAndToolsPrint() {
        val md5 = abc.getValue(Checksum.MD5)
        val sha256 = abc.getValue(Checksum.SHA256)
        val match = ChecksumVerdict.Match(Checksum.SHA256)
        assertEquals(match, Checksums.compare("  ${sha256.uppercase()}\n", abc))
        assertEquals(match, Checksums.compare("$sha256  debian.iso", abc))
        assertEquals(match, Checksums.compare("$sha256 *debian.iso\n", abc))
        assertEquals(match, Checksums.compare("SHA256 (debian.iso) = $sha256", abc))
        assertEquals(match, Checksums.compare("sha256:$sha256", abc))
        assertEquals(match, Checksums.compare("MD5: $md5\nSHA-256: $sha256", abc))
        assertEquals(match, Checksums.compare("${"1".repeat(64)}  other.iso\n$sha256  debian.iso\n", abc))
        assertEquals(match, Checksums.compare(sha256.chunked(2).joinToString(":").uppercase(), abc))
        assertEquals(match, Checksums.compare(sha256.chunked(8).joinToString(" "), abc))
        assertEquals(ChecksumVerdict.Match(Checksum.MD5), Checksums.compare(md5.chunked(4).joinToString("-"), abc))
    }

    @Test
    fun otherTextIsNotAChecksum() {
        for (text in listOf("", "hello", "https://example.com/${"a".repeat(20)}", "abc123", "g".repeat(64),
            "a".repeat(31), "a".repeat(33), "x" + "a".repeat(64), "a".repeat(130))
        ) {
            assertEquals(text, ChecksumVerdict.NotAChecksum, Checksums.compare(text, abc))
        }
    }

    @Test
    fun aKindThatIsNotWorkedOutYetIsAskedFor() {
        assertEquals(setOf(Checksum.SHA512), Checksums.wanted(abcSha512))
        assertNull(Checksums.compare(abcSha512, abc))
        val all = abc + (Checksum.SHA512 to abcSha512)
        assertEquals(ChecksumVerdict.Match(Checksum.SHA512), Checksums.compare(abcSha512, all))
        assertNull(Checksums.compare(abc.getValue(Checksum.MD5), emptyMap()))
    }

    @Test
    fun theStrongestKindDecides() {
        val md5 = abc.getValue(Checksum.MD5)
        val sha256 = abc.getValue(Checksum.SHA256)
        // A file made to fit the MD5 is still not the one the page describes.
        assertEquals(ChecksumVerdict.Mismatch, Checksums.compare("$md5\n${"1".repeat(64)}", abc))
        // A commit's SHA-1 beside the file's checksum says nothing about the file.
        assertEquals(
            ChecksumVerdict.Match(Checksum.SHA256),
            Checksums.compare("commit ${"2".repeat(40)}\nsha256:$sha256", abc),
        )
        // Not settled by the MD5 while the SHA-512 is still to be worked out.
        assertNull(Checksums.compare("$md5\n$abcSha512", abc))
        assertEquals(setOf(Checksum.SHA512), Checksums.wanted("$md5\n$abcSha512"))
        assertEquals(emptySet<Checksum>(), Checksums.wanted("hello"))
    }

    /** Gives at most 7,919 bytes a read. */
    private class Dribble(bytes: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(bytes)
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, minOf(len, 7919))
    }
}
