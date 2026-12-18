package app.local1st.files.core.aab

import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.zip.ZipEntry

/** Who signs the APKs: an RSA [key] and its [certificate]. */
internal class ApkSigner(val key: PrivateKey, val certificate: X509Certificate)

/**
 * Writes an APK front to back into [out] and signs it on the way, with APK signature scheme v2, which
 * every Android version from 7.0 on checks. [onChunk] gets the size of each piece that was written.
 */
internal class ApkWriter(
    private val out: OutputStream,
    private val signer: ApkSigner,
    private val onChunk: (Int) -> Unit = {},
) : Closeable {
    /** The signature covers the file by the SHA-256 digests of pieces of this size, [CHUNK]. */
    private var chunk = ByteArray(CHUNK)
    private var filled = 0
    private var flushed = 0L

    /** Hashing takes about as long as writing, so a thread of its own does it while this one writes. */
    private val hasher = Executors.newSingleThreadExecutor { Thread(it, "apk-digests") }
    private val digests = ArrayList<Future<ByteArray>>()

    /** The chunk before [chunk], which may still be hashed. */
    private var spare = ByteArray(CHUNK)
    private val directory = LittleEndian(1 shl 14)
    private var count = 0

    private val position: Long get() = flushed + filled

    /** Adds [file]. [read] is asked for its [PackedFile.packedSize] bytes the way `InputStream.read` is. */
    fun add(file: PackedFile, read: (ByteArray, Int, Int) -> Int) {
        val start = position
        val nameBytes = file.path.toByteArray(Charsets.UTF_8)
        if (nameBytes.size > 0xFFFF || maxOf(start, file.packedSize, file.size) > MAX_32 || ++count > MAX_ENTRIES) {
            throw IOException("The app is too large for an APK")
        }
        // The extra field that aligns data holds the alignment itself, too.
        val data = start + LOCAL_HEADER + nameBytes.size + ALIGNMENT_FIELD
        val isStored = file.method == ZipEntry.STORED
        var extra = if (isStored) ALIGNMENT_FIELD + (-data and (file.alignment - 1L)).toInt() else 0
        // To 64 KB it can take more than fits. Then the data is also aligned with a few zeros and no field.
        if (extra > 0xFFFF) extra -= file.alignment
        val common = LittleEndian(26).apply {
            u16(if (isStored) 10 else 20)
            u16(FLAG_UTF8)
            u16(file.method)
            u32(DOS_1980)
            u32(file.crc.toInt())
            u32(file.packedSize.toInt())
            u32(file.size.toInt())
            u16(nameBytes.size)
        }
        val local = LittleEndian(LOCAL_HEADER + nameBytes.size + extra).apply {
            u32(SIG_LOCAL)
            append(common)
            u16(extra)
            append(nameBytes)
            if (extra < ALIGNMENT_FIELD) {
                zeros(extra)
            } else {
                u16(EXTRA_ALIGNMENT)
                u16(extra - 4)
                u16(file.alignment)
                zeros(extra - ALIGNMENT_FIELD)
            }
        }
        write(local.bytes, local.size)

        var left = file.packedSize
        while (left > 0) {
            val n = read(chunk, filled, minOf(left, (CHUNK - filled).toLong()).toInt())
            if (n <= 0) throw IOException("${file.path} ends too early in the app bundle")
            filled += n
            left -= n
            if (filled == CHUNK) flushChunk()
        }

        directory.u32(SIG_CENTRAL)
        directory.u16(20)
        directory.append(common)
        directory.zeros(12) // no extra field, comment or attributes
        directory.u32(start.toInt())
        directory.append(nameBytes)
    }

    /** Writes the signature and the central directory. [out] stays open. */
    fun finish() {
        val directoryStart = position
        flushChunk()
        for (at in 0 until directory.size step CHUNK) {
            digest(directory.bytes, at, minOf(CHUNK, directory.size - at))
        }
        // The signature goes by where the directory was without the signature in front of it.
        val unsignedEnd = end(directoryStart)
        digest(unsignedEnd.bytes, 0, unsignedEnd.size)
        val sha256 = MessageDigest.getInstance("SHA-256")
        val top = LittleEndian(5).apply {
            u8(0x5A)
            u32(digests.size)
        }
        sha256.update(top.bytes, 0, top.size)
        digests.forEach { sha256.update(it.get()) }

        val block = signingBlock(sha256.digest())
        if (directoryStart + block.size + directory.size > MAX_32) throw IOException("The app is too large for an APK")
        out.write(block.bytes, 0, block.size)
        out.write(directory.bytes, 0, directory.size)
        val end = end(directoryStart + block.size)
        out.write(end.bytes, 0, end.size)
        out.flush()
    }

    /** Frees what this uses. [out] stays open. */
    override fun close() {
        hasher.shutdownNow()
    }

    private fun write(bytes: ByteArray, size: Int) {
        var at = 0
        while (at < size) {
            val n = minOf(size - at, CHUNK - filled)
            System.arraycopy(bytes, at, chunk, filled, n)
            filled += n
            at += n
            if (filled == CHUNK) flushChunk()
        }
    }

    private fun flushChunk() {
        if (filled == 0) return
        // The other chunk is free again when its digest is there.
        digests.lastOrNull()?.get()
        digest(chunk, 0, filled)
        out.write(chunk, 0, filled)
        flushed += filled
        onChunk(filled)
        filled = 0
        chunk = spare.also { spare = chunk }
    }

    private fun digest(bytes: ByteArray, offset: Int, length: Int) {
        digests += hasher.submit(
            Callable {
                val prefix = LittleEndian(5).apply {
                    u8(0xA5)
                    u32(length)
                }
                MessageDigest.getInstance("SHA-256").run {
                    update(prefix.bytes, 0, prefix.size)
                    update(bytes, offset, length)
                    digest()
                }
            },
        )
    }

    private fun end(directoryOffset: Long) = LittleEndian(22).apply {
        u32(SIG_END)
        u32(0)
        u16(count)
        u16(count)
        u32(directory.size)
        u32(directoryOffset.toInt())
        u16(0)
    }

    /** The APK signing block with a v2 signature by [signer] of the file's [digest]. */
    private fun signingBlock(digest: ByteArray): LittleEndian {
        val signedData = LittleEndian()
        signedData.sized { sized { algorithm { sized { append(digest) } } } }
        signedData.sized { sized { append(signer.certificate.encoded) } }
        signedData.sized { } // no further attributes
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(signer.key)
            update(signedData.bytes, 0, signedData.size)
            sign()
        }
        val value = LittleEndian()
        value.sized {
            sized {
                sized { append(signedData) }
                sized { sized { algorithm { sized { append(signature) } } } }
                sized { append(signer.certificate.publicKey.encoded) }
            }
        }
        // One pair of an ID and a value, with the size of the block on both sides.
        val size = 8L + 4 + value.size + 8 + BLOCK_MAGIC.size
        return LittleEndian().apply {
            u64(size)
            u64(value.size + 4L)
            u32(SIGNATURE_V2)
            append(value)
            u64(size)
            append(BLOCK_MAGIC)
        }
    }

    private inline fun LittleEndian.algorithm(content: LittleEndian.() -> Unit) {
        u32(RSA_PKCS1_SHA256)
        content()
    }

    /** Puts the size of what [content] adds in front of it. */
    private inline fun LittleEndian.sized(content: LittleEndian.() -> Unit) {
        val at = size
        u32(0)
        content()
        set32(at, size - at - 4)
    }

    private companion object {
        const val CHUNK = 1 shl 20
        const val SIG_LOCAL = 0x04034b50
        const val SIG_CENTRAL = 0x02014b50
        const val SIG_END = 0x06054b50
        const val LOCAL_HEADER = 30
        const val FLAG_UTF8 = 0x0800

        /** Midnight on 1 January 1980, the earliest time there is. */
        const val DOS_1980 = 0x00210000

        /** What zipalign and apksigner use: the alignment, then zeros. */
        const val EXTRA_ALIGNMENT = 0xD935
        const val ALIGNMENT_FIELD = 6

        // Android does not read Zip64 APKs.
        const val MAX_32 = 0xFFFFFFFEL
        const val MAX_ENTRIES = 0xFFFE

        const val SIGNATURE_V2 = 0x7109871a
        const val RSA_PKCS1_SHA256 = 0x0103
        val BLOCK_MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
    }
}
