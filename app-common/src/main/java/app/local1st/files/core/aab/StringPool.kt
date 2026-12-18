package app.local1st.files.core.aab

/**
 * A string pool of Android's binary resource formats (`ResStringPool`). [add] gives a string's index;
 * equal strings share one. Strings with styles have to be first in a pool, so the index of a plain
 * string only counts from [styledCount], which is final when all strings are in.
 *
 * A pool holds UTF-8 unless it was asked for UTF-16, or has a string that is too long for the length
 * fields of UTF-8 pools. The strings are kept the way a UTF-8 pool has them, and copied as bytes from
 * the protobuf, so no string is decoded along the way.
 *
 * Android passes the bytes of UTF-8 pools to JNI, which takes "modified" UTF-8: a character that needs
 * four bytes in UTF-8, as emoji do, is a surrogate pair of three bytes each.
 */
internal class StringPool(private val utf16: Boolean = false) {

    private val encoded = LittleEndian(1024)
    private val offsets = IntList()

    /** Strings too long for [encoded], by index. */
    private val long = HashMap<Int, ByteArray>()

    /** An open-addressed hash table of indices + 1, by the strings' bytes. */
    private var table = IntArray(64)
    private var hashes = IntList()

    private val styled = ArrayList<ByteArray>()
    private val spans = ArrayList<IntArray>()
    private val styledIndices = HashMap<String, Int>()

    val styledCount: Int get() = styled.size
    val count: Int get() = styled.size + offsets.size

    fun add(string: String): Int = string.toByteArray(Charsets.UTF_8).let { add(it, 0, it.size) }

    /** Adds the UTF-8 string in [bytes]. */
    fun add(bytes: ByteArray, from: Int, to: Int): Int {
        var hash = 0
        for (i in from until to) {
            if (bytes[i].toInt() and 0xF8 == 0xF0) return modified(bytes, from, to).let { add(it, 0, it.size) }
            hash = hash * 31 + bytes[i]
        }
        hash = hash xor (hash ushr 16)
        var slot = hash and (table.size - 1)
        while (table[slot] != 0) {
            val index = table[slot] - 1
            if (hashes[index] == hash && matches(index, bytes, from, to)) return index
            slot = (slot + 1) and (table.size - 1)
        }
        val index = append(bytes, from, to, hash)
        table[slot] = index + 1
        if (offsets.size * 2 > table.size) grow()
        return index
    }

    /** Adds [string] as an entry of its own, which later equal strings will not share: [table] has no entry for it. */
    fun addDistinct(string: String): Int =
        string.toByteArray(Charsets.UTF_8).let { modified(it, 0, it.size) }.let { append(it, 0, it.size, 0) }

    /**
     * Adds a string with styles; [spans] are triples of the plain index of the tag's name, the first
     * character and the last. [key] tells equal ones. The result counts from 0, before plain strings.
     */
    fun addStyled(key: String, string: ByteArray, spans: () -> IntArray): Int = styledIndices.getOrPut(key) {
        styled += modified(string, 0, string.size)
        this.spans += spans()
        styled.size - 1
    }

    private fun append(bytes: ByteArray, from: Int, to: Int, hash: Int): Int {
        val index = offsets.size
        offsets.add(encoded.size)
        hashes.add(hash)
        val units = utf16Length(bytes, from, to)
        if (to - from > MAX_UTF8) {
            long[index] = bytes.copyOfRange(from, to)
        } else {
            encodeUtf8(encoded, bytes, from, to, units)
        }
        return index
    }

    private fun matches(index: Int, bytes: ByteArray, from: Int, to: Int): Boolean {
        val other = long[index]
        if (other != null) return other.size == to - from && other.indices.all { other[it] == bytes[from + it] }
        locate(index) { start, end ->
            if (end - start != to - from) return false
            for (i in 0 until end - start) if (encoded.bytes[start + i] != bytes[from + i]) return false
        }
        return true
    }

    /** Where in [encoded] the bytes of plain string [index] are, behind its two lengths. */
    private inline fun locate(index: Int, action: (from: Int, to: Int) -> Unit) {
        val pool = encoded.bytes
        var at = offsets[index]
        at += if (pool[at] < 0) 2 else 1
        var length = pool[at++].toInt()
        if (length < 0) length = ((length and 0x7F) shl 8) or (pool[at++].toInt() and 0xFF)
        action(at, at + length)
    }

    private fun grow() {
        val old = table
        table = IntArray(old.size * 2)
        for (entry in old) if (entry != 0) {
            var slot = hashes[entry - 1] and (table.size - 1)
            while (table[slot] != 0) slot = (slot + 1) and (table.size - 1)
            table[slot] = entry
        }
    }

    /** The pool as a chunk of the file. */
    fun writeTo(parts: Parts) {
        val wide = utf16 || long.isNotEmpty() || styled.any { it.size > MAX_UTF8 }
        val styledStrings = LittleEndian()
        val index = LittleEndian(HEADER + (count + styled.size) * 4)
        index.zeros(HEADER)
        for (string in styled) {
            index.u32(styledStrings.size)
            if (wide) {
                encodeUtf16(styledStrings, string, 0, string.size)
            } else {
                encodeUtf8(styledStrings, string, 0, string.size, utf16Length(string, 0, string.size))
            }
        }
        val strings: LittleEndian
        if (wide) {
            strings = LittleEndian(encoded.size * 2)
            for (i in 0 until offsets.size) {
                index.u32(styledStrings.size + strings.size)
                val string = long[i]
                if (string != null) {
                    encodeUtf16(strings, string, 0, string.size)
                } else {
                    locate(i) { from, to -> encodeUtf16(strings, encoded.bytes, from, to) }
                }
            }
        } else {
            strings = encoded
            for (i in 0 until offsets.size) index.u32(styledStrings.size + offsets[i])
        }
        val styles = LittleEndian()
        for (string in spans) {
            index.u32(styles.size)
            for (i in string.indices) styles.u32(if (i % 3 == 0) string[i] + styled.size else string[i])
            styles.u32(END)
        }
        if (styled.isNotEmpty()) {
            // The platform looks for a whole span of end marks behind the last style.
            styles.u32(END)
            styles.u32(END)
        }
        val padding = -(styledStrings.size + strings.size) and 3
        val stringsStart = index.size
        val stylesStart = stringsStart + styledStrings.size + strings.size + padding
        index.set32(0, RES_STRING_POOL_TYPE or (HEADER shl 16))
        index.set32(4, stylesStart + styles.size)
        index.set32(8, count)
        index.set32(12, styled.size)
        index.set32(16, if (wide) 0 else FLAG_UTF8)
        index.set32(20, stringsStart)
        index.set32(24, if (styled.isEmpty()) 0 else stylesStart)
        parts.add(index)
        parts.add(styledStrings)
        parts.add(strings)
        parts.add(LittleEndian(4).apply { zeros(padding) })
        parts.add(styles)
    }

    private companion object {
        const val RES_STRING_POOL_TYPE = 0x0001
        const val HEADER = 28
        const val FLAG_UTF8 = 0x100
        const val END = -1

        /** A UTF-8 pool has 15 bits for the length of a string. */
        const val MAX_UTF8 = 0x7FFF

        /** UTF-8 as modified UTF-8; the same array if that makes no difference. */
        fun modified(bytes: ByteArray, from: Int, to: Int): ByteArray {
            if (from == 0 && to == bytes.size && bytes.none { it.toInt() and 0xF8 == 0xF0 }) return bytes
            val out = LittleEndian(to - from + 16)
            for (char in String(bytes, from, to - from, Charsets.UTF_8)) {
                val code = char.code
                when {
                    code in 1..0x7F -> out.u8(code)
                    code <= 0x7FF -> {
                        out.u8(0xC0 or (code shr 6))
                        out.u8(0x80 or (code and 0x3F))
                    }
                    else -> {
                        out.u8(0xE0 or (code shr 12))
                        out.u8(0x80 or (code shr 6 and 0x3F))
                        out.u8(0x80 or (code and 0x3F))
                    }
                }
            }
            return out.toByteArray()
        }

        /** How many UTF-16 units modified UTF-8 stands for: one for each byte that starts a character. */
        fun utf16Length(bytes: ByteArray, from: Int, to: Int): Int {
            var units = 0
            for (i in from until to) if (bytes[i].toInt() and 0xC0 != 0x80) units++
            return units
        }

        fun encodeUtf8(out: LittleEndian, bytes: ByteArray, from: Int, to: Int, units: Int) {
            length8(out, units)
            length8(out, to - from)
            out.append(bytes, from, to - from)
            out.u8(0)
        }

        fun length8(out: LittleEndian, length: Int) {
            if (length > 0x7F) out.u8((length shr 8) or 0x80)
            out.u8(length)
        }

        fun encodeUtf16(out: LittleEndian, bytes: ByteArray, from: Int, to: Int) {
            val length = utf16Length(bytes, from, to)
            if (length > 0x7FFF) out.u16((length ushr 16) or 0x8000)
            out.u16(length)
            var at = from
            while (at < to) {
                val first = bytes[at++].toInt() and 0xFF
                var code = if (first < 0x80) first else if (first < 0xE0) first and 0x1F else first and 0x0F
                while (at < to && bytes[at].toInt() and 0xC0 == 0x80) {
                    code = (code shl 6) or (bytes[at++].toInt() and 0x3F)
                }
                out.u16(code)
            }
            out.u16(0)
        }
    }
}
