package app.local1st.files.core.aab

import java.io.OutputStream
import java.util.zip.CRC32

/** A growing array of little-endian data. */
internal class LittleEndian(capacity: Int = 256) {
    var bytes = ByteArray(capacity)
        private set
    var size = 0
        private set

    fun u8(value: Int) {
        room(1)
        bytes[size++] = value.toByte()
    }

    fun u16(value: Int) {
        room(2)
        bytes[size] = value.toByte()
        bytes[size + 1] = (value shr 8).toByte()
        size += 2
    }

    fun u32(value: Int) {
        room(4)
        put(size, value)
        size += 4
    }

    fun u64(value: Long) {
        u32(value.toInt())
        u32((value ushr 32).toInt())
    }

    fun append(from: ByteArray, offset: Int = 0, length: Int = from.size) {
        room(length)
        System.arraycopy(from, offset, bytes, size, length)
        size += length
    }

    fun append(from: LittleEndian) = append(from.bytes, 0, from.size)

    fun zeros(count: Int) {
        room(count)
        bytes.fill(0, size, size + count)
        size += count
    }

    fun align4() = zeros(-size and 3)

    /** Overwrites the number at [at]. */
    fun set32(at: Int, value: Int) = put(at, value)

    fun get32(at: Int): Int = (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
        ((bytes[at + 2].toInt() and 0xFF) shl 16) or (bytes[at + 3].toInt() shl 24)

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    private fun put(at: Int, value: Int) {
        bytes[at] = value.toByte()
        bytes[at + 1] = (value shr 8).toByte()
        bytes[at + 2] = (value shr 16).toByte()
        bytes[at + 3] = (value shr 24).toByte()
    }

    private fun room(count: Int) {
        if (count <= bytes.size - size) return
        val needed = size.toLong() + count
        if (needed > MAX_SIZE) throw OutOfMemoryError("The app's resources are too large")
        bytes = bytes.copyOf(maxOf(needed, minOf(bytes.size * 2L, MAX_SIZE)).toInt())
    }

    private companion object {
        /** The largest array that ART and desktop JVMs both allow. */
        const val MAX_SIZE = Int.MAX_VALUE - 8L
    }
}

/** An integer list without boxing. */
internal class IntList {
    var values = IntArray(16)
        private set
    var size = 0
        private set

    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    operator fun get(index: Int): Int = values[index]
}

/** A file made of [LittleEndian] parts, written without joining them in memory first. */
internal class Parts {
    private val parts = ArrayList<LittleEndian>()

    val size: Long get() = parts.sumOf { it.size.toLong() }
    val crc: Long get() = CRC32().also { crc -> parts.forEach { crc.update(it.bytes, 0, it.size) } }.value

    fun add(part: LittleEndian) {
        parts += part
    }

    fun add(parts: Parts) {
        this.parts += parts.parts
    }

    fun writeTo(out: OutputStream) = parts.forEach { out.write(it.bytes, 0, it.size) }

    /** Reads the file from its start, with the arguments and the result of `InputStream.read`. */
    fun reader(): (ByteArray, Int, Int) -> Int {
        val left = parts.filterTo(ArrayDeque()) { it.size > 0 }
        var at = 0
        return { to, offset, length ->
            val part = left.firstOrNull()
            if (part == null) {
                -1
            } else {
                val n = minOf(length, part.size - at)
                System.arraycopy(part.bytes, at, to, offset, n)
                at += n
                if (at == part.size) {
                    left.removeFirst()
                    at = 0
                }
                n
            }
        }
    }
}
