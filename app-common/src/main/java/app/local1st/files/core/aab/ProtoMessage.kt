package app.local1st.files.core.aab

import java.io.IOException

/**
 * A cursor over the fields of one protobuf message in [bytes]: [next] moves on, and the getters read
 * the field it is at. App bundles keep their resources, XML files and configuration as protobuf, and
 * the converter needs a few fields of each, once. So this reads them in place and no protobuf
 * library is shipped.
 */
internal class ProtoMessage(
    val bytes: ByteArray,
    private val start: Int = 0,
    private val end: Int = bytes.size,
) {
    private var position = start
    private var number = 0L

    /** The number of the field the cursor is at. */
    var field = 0
        private set

    /** Where the field's bytes are in [bytes]. Only for strings and messages. */
    var from = 0
        private set
    var to = 0
        private set

    val int: Int get() = number.toInt()
    val string: String get() = String(bytes, from, to - from, Charsets.UTF_8)
    val message: ProtoMessage
        get() = ProtoMessage(bytes, from, to)

    fun next(): Boolean {
        if (position >= end) return false
        val tag = varint().toInt()
        field = tag ushr 3
        from = 0
        to = 0
        when (tag and 7) {
            VARINT -> number = varint()
            FIXED64 -> number = fixed(8)
            FIXED32 -> number = fixed(4)
            LENGTH_DELIMITED -> {
                val length = varint()
                if (length < 0 || length > end - position) throw broken()
                from = position
                to = position + length.toInt()
                position = to
            }
            else -> throw broken()
        }
        return true
    }

    fun rewind(): ProtoMessage {
        position = start
        return this
    }

    /** Goes over the fields from the first one, with the cursor at each. */
    inline fun forEachField(action: (field: Int) -> Unit) {
        rewind()
        while (next()) action(field)
    }

    // A field that is there twice counts with its last value, as protobuf has it. These move the cursor.

    fun message(field: Int): ProtoMessage? {
        var result: ProtoMessage? = null
        forEachField { if (it == field) result = message }
        return result
    }

    fun int(field: Int): Int {
        var result = 0
        forEachField { if (it == field) result = int }
        return result
    }

    fun string(field: Int): String {
        var result = ""
        forEachField { if (it == field) result = string }
        return result
    }

    /** The whole message as a key to look it up by. */
    fun key(): String = String(bytes, start, end - start, Charsets.ISO_8859_1)

    private fun varint(): Long {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            if (position >= end) throw broken()
            val byte = bytes[position++].toInt()
            result = result or ((byte and 0x7F).toLong() shl shift)
            if (byte >= 0) return result
            shift += 7
        }
        throw broken()
    }

    private fun fixed(size: Int): Long {
        if (end - position < size) throw broken()
        var result = 0L
        for (i in 0 until size) result = result or ((bytes[position++].toLong() and 0xFF) shl (8 * i))
        return result
    }

    private fun broken() = IOException("The app bundle has a damaged protobuf file")

    private companion object {
        const val VARINT = 0
        const val FIXED64 = 1
        const val LENGTH_DELIMITED = 2
        const val FIXED32 = 5
    }
}
