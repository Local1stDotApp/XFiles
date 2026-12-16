package app.local1st.files.core.util

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A checksum that downloads are published with, weakest first. [label] is its name in Java too. */
enum class Checksum(val label: String, val hexLength: Int) {
    MD5("MD5", 32),
    SHA1("SHA-1", 40),
    SHA256("SHA-256", 64),
    SHA512("SHA-512", 128),
}

/** What a pasted checksum says about a file. */
sealed interface ChecksumVerdict {
    data class Match(val checksum: Checksum) : ChecksumVerdict
    data object Mismatch : ChecksumVerdict

    /** The text holds no checksum of a kind in [Checksum]. */
    data object NotAChecksum : ChecksumVerdict
}

object Checksums {
    /** Those every file is given. SHA-512 is worked out only to compare with one. */
    val STANDARD: Set<Checksum> = setOf(Checksum.MD5, Checksum.SHA1, Checksum.SHA256)

    /**
     * The checksums of [kinds] of [input], read once to its end, in lowercase hex. [onRead] hears
     * of the bytes read so far. Does not close [input].
     *
     * Each kind has a core to itself, and the next piece is read meanwhile. A large file then
     * takes as long as the slowest of these, not all of them one after another.
     */
    @Throws(IOException::class)
    suspend fun of(
        input: InputStream,
        kinds: Set<Checksum>,
        onRead: (Long) -> Unit = {},
    ): Map<Checksum, String> = withContext(Dispatchers.IO) {
        val digests = kinds.associateWith { MessageDigest.getInstance(it.label) }
        var read = 0L
        coroutineScope {
            /** Fills [piece] unless the input ends first. */
            fun fill(piece: ByteArray): Int {
                var size = 0
                while (size < piece.size) {
                    ensureActive()
                    val n = input.read(piece, size, piece.size - size)
                    if (n < 0) break
                    size += n
                    read += n
                    onRead(read)
                }
                return size
            }

            var current = ByteArray(PIECE_BYTES)
            var size = fill(current)
            // Most files end within the first piece.
            var next = if (size == PIECE_BYTES) ByteArray(PIECE_BYTES) else current
            while (size > 0) {
                val piece = current
                val length = size
                val hashing = digests.values.map { digest ->
                    launch(Dispatchers.Default) { digest.update(piece, 0, length) }
                }
                size = if (length == PIECE_BYTES) fill(next) else 0
                hashing.joinAll()
                current = next
                next = piece
            }
        }
        digests.mapValues { (_, digest) -> digest.digest().toHex() }
    }

    /**
     * Compares the checksum in [expected], text as it was pasted, with those of a file. Null while
     * [actual] lacks the one it takes; see [wanted].
     *
     * A list for several files has many of one kind, and one of them has to be the file's. Where
     * there are several kinds the strongest decides: a file can be made to fit an MD5, and the
     * SHA-256 beside it would tell.
     */
    fun compare(expected: String, actual: Map<Checksum, String>): ChecksumVerdict? {
        val given = find(expected)
        val strongest = given.maxOfOrNull { it.first } ?: return ChecksumVerdict.NotAChecksum
        val hex = actual[strongest] ?: return null
        return if (strongest to hex in given) ChecksumVerdict.Match(strongest) else ChecksumVerdict.Mismatch
    }

    /** The kind [compare] needs for [expected], if it holds any. */
    fun wanted(expected: String): Set<Checksum> = setOfNotNull(find(expected).maxOfOrNull { it.first })

    /**
     * The checksums in [text], known by their length: one alone, or with a file name beside it as
     * in a .sha256 file, in either case. Some tools print one in groups, as in `D4 1D 8C` or
     * `d4:1d:8c`, which counts when there is nothing else in the text.
     */
    private fun find(text: String): List<Pair<Checksum, String>> {
        val whole = HEX_WORD.findAll(text).mapNotNull { pair(it.value) }.toList()
        if (whole.isNotEmpty()) return whole
        val joined = text.filterNot { it.isWhitespace() || it == ':' || it == '-' }
        return listOfNotNull(pair(joined).takeIf { joined.all(::isHexDigit) })
    }

    private fun pair(hex: String): Pair<Checksum, String>? =
        Checksum.entries.firstOrNull { it.hexLength == hex.length }?.let { it to hex.lowercase() }

    private fun isHexDigit(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        for (b in this@toHex) {
            append(HEX[(b.toInt() shr 4) and 0xF])
            append(HEX[b.toInt() and 0xF])
        }
    }

    private const val HEX = "0123456789abcdef"

    /** A run of hex digits that is a word of its own. */
    private val HEX_WORD = Regex("(?<![0-9A-Za-z])[0-9A-Fa-f]{32,128}(?![0-9A-Za-z])")

    private const val PIECE_BYTES = 1024 * 1024
}
