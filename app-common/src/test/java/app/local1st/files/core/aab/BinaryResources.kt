package app.local1st.files.core.aab

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Reads Android's binary resources into plain values that can be compared, on its own terms: it shares
 * no code with the encoders it checks.
 */
internal object BinaryResources {

    data class Config(val bytes: List<Byte>)

    /** [type] and [entry] are the parts of the resource ID. */
    data class Key(val type: Int, val entry: Int, val config: Config)

    sealed interface Value
    data class Text(val text: String, val spans: List<Span>) : Value
    data class Simple(val type: Int, val data: Int) : Value
    data class Bag(val parent: Int, val items: List<Pair<Int, Value>>) : Value
    data class Span(val tag: String, val first: Int, val last: Int)

    data class Entry(val flags: Int, val name: String, val value: Value)
    data class Type(val name: String, val flags: List<Int>)
    class Package(val name: String, val types: Map<Int, Type>, val entries: Map<Key, Entry>, val libraries: Map<Int, String>) {
        var sparseLists = 0

        /** The value of the resource with this ID for a configuration, the default one if not given. */
        fun value(id: Int, config: (Config) -> Boolean = { it.bytes.all { byte -> byte.toInt() == 0 } }): Value =
            entries.entries.single { it.key.type == id shr 16 and 0xFF && it.key.entry == id and 0xFFFF && config(it.key.config) }.value.value
    }

    private class Pool(val strings: List<String>, val styles: List<List<Span>>, val size: Int)

    private fun buffer(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.u8(at: Int) = get(at).toInt() and 0xFF
    private fun ByteBuffer.u16(at: Int) = getShort(at).toInt() and 0xFFFF
    private fun ByteBuffer.u32(at: Int) = getInt(at)

    private fun pool(b: ByteBuffer, start: Int): Pool {
        check(b.u16(start) == 1) { "No string pool at $start" }
        val header = b.u16(start + 2)
        val size = b.u32(start + 4)
        check(size % 4 == 0)
        val count = b.u32(start + 8)
        val isUtf8 = b.u32(start + 16) and 0x100 != 0
        val strings = List(count) { index ->
            var at = start + b.u32(start + 20) + b.u32(start + header + 4 * index)
            val units = StringBuilder()
            if (isUtf8) {
                fun length(): Int = b.u8(at++).let { if (it and 0x80 == 0) it else (it and 0x7F shl 8) or b.u8(at++) }
                val characters = length()
                val end = length().let { it + at }
                // Modified UTF-8: at most three bytes for each UTF-16 unit.
                while (at < end) {
                    val first = b.u8(at++)
                    units.append(
                        when {
                            first < 0x80 -> first
                            first and 0xE0 == 0xC0 -> (first and 0x1F shl 6) or (b.u8(at++) and 0x3F)
                            else -> {
                                check(first and 0xF0 == 0xE0) { "Not modified UTF-8" }
                                (first and 0xF shl 12) or (b.u8(at++) and 0x3F shl 6) or (b.u8(at++) and 0x3F)
                            }
                        }.toChar(),
                    )
                }
                check(units.length == characters && b.u8(at) == 0)
            } else {
                var length = b.u16(at).also { at += 2 }
                if (length and 0x8000 != 0) length = (length and 0x7FFF shl 16) or b.u16(at).also { at += 2 }
                repeat(length) { units.append(b.u16(at + 2 * it).toChar()) }
                check(b.u16(at + 2 * length) == 0)
            }
            units.toString()
        }
        val styles = List(b.u32(start + 12)) { index ->
            var at = start + b.u32(start + 24) + b.u32(start + header + 4 * (count + index))
            buildList {
                while (b.u32(at) != -1) {
                    add(Span(strings[b.u32(at)], b.u32(at + 4), b.u32(at + 8)))
                    at += 12
                }
            }
        }
        return Pool(strings, styles, size)
    }

    /** The packages of a `resources.arsc` by their number. */
    fun table(bytes: ByteArray): Map<Int, Package> {
        val b = buffer(bytes)
        check(b.u16(0) == 2 && b.u32(4) == bytes.size)
        val strings = pool(b, b.u16(2))
        fun value(at: Int): Value {
            check(b.u16(at) == 8)
            val data = b.u32(at + 4)
            return if (b.u8(at + 3) == 3) Text(strings.strings[data], strings.styles.getOrElse(data) { emptyList() }) else Simple(b.u8(at + 3), data)
        }
        fun name(at: Int) = (0 until 128).map { b.u16(at + 2 * it).toChar() }.takeWhile { it.code != 0 }.joinToString("")
        val packages = LinkedHashMap<Int, Package>()
        var start = b.u16(2) + strings.size
        while (start < bytes.size) {
            check(b.u16(start) == 0x200)
            val typeNames = pool(b, start + b.u32(start + 268))
            val keys = pool(b, start + b.u32(start + 276))
            val types = LinkedHashMap<Int, Type>()
            val entries = LinkedHashMap<Key, Entry>()
            val libraries = LinkedHashMap<Int, String>()
            var sparse = 0
            var at = start + b.u32(start + 276) + keys.size
            val end = start + b.u32(start + 4)
            while (at < end) {
                val header = b.u16(at + 2)
                val type = b.u8(at + 8)
                when (b.u16(at)) {
                    0x202 -> types[type] = Type(typeNames.strings[type - 1], List(b.u32(at + 12)) { b.u32(at + header + 4 * it) })
                    0x201 -> {
                        val isSparse = b.u8(at + 9) and 1 != 0
                        if (isSparse) sparse++
                        // Without the size in front: tools may know more qualifiers or fewer.
                        val config = Config(List(60) { if (it < b.u32(at + 20) - 4) b.get(at + 24 + it) else 0 })
                        val offsets = LinkedHashMap<Int, Int>()
                        for (i in 0 until b.u32(at + 12)) {
                            val list = at + header + 4 * i
                            if (isSparse) offsets[b.u16(list)] = b.u16(list + 2) * 4 else if (b.u32(list) != -1) offsets[i] = b.u32(list)
                        }
                        check(offsets.keys.toList() == offsets.keys.sorted())
                        for ((id, offset) in offsets) {
                            val entry = at + b.u32(at + 16) + offset
                            check(entry < at + b.u32(at + 4))
                            val flags = b.u16(entry + 2)
                            val value = if (flags and 1 == 0) {
                                value(entry + 8)
                            } else {
                                Bag(b.u32(entry + 8), List(b.u32(entry + 12)) { b.u32(entry + 16 + 12 * it) to value(entry + 20 + 12 * it) })
                            }
                            val key = Key(type, id, config)
                            check(entries.put(key, Entry(flags, keys.strings[b.u32(entry + 4)], value)) == null) { "Two values for $key" }
                        }
                    }
                    0x203 -> repeat(b.u32(at + 8)) { libraries[b.u32(at + header + 260 * it)] = name(at + header + 260 * it + 4) }
                }
                at += b.u32(at + 4)
            }
            check(at == end)
            packages[b.u32(start + 8)] = Package(name(start + 12), types, entries, libraries).also { it.sparseLists = sparse }
            start = end
        }
        return packages
    }

    data class Attribute(val namespace: String?, val name: String, val id: Int, val raw: String?, val value: Value)

    sealed interface Node
    data class Namespace(val isStart: Boolean, val line: Int, val prefix: String?, val uri: String?) : Node
    data class Start(
        val line: Int,
        val namespace: String?,
        val name: String,
        /** The 1-based positions of the attributes id, class and style. */
        val special: List<Int>,
        val attributes: List<Attribute>,
    ) : Node
    data class End(val line: Int, val namespace: String?, val name: String) : Node
    data class Characters(val line: Int, val text: String) : Node

    /** A binary XML file as the events a parser would report. */
    fun xml(bytes: ByteArray): List<Node> {
        val b = buffer(bytes)
        check(b.u16(0) == 3 && b.u32(4) == bytes.size)
        val strings = pool(b, b.u16(2)).let { at -> at.strings to b.u16(2) + at.size }
        fun string(index: Int) = if (index == -1) null else strings.first[index]
        var ids = emptyList<Int>()
        val nodes = ArrayList<Node>()
        var at = strings.second
        while (at < bytes.size) {
            val line = b.u32(at + 8)
            when (b.u16(at)) {
                0x180 -> ids = List((b.u32(at + 4) - 8) / 4) { b.u32(at + 8 + 4 * it) }
                0x100, 0x101 -> nodes += Namespace(b.u16(at) == 0x100, line, string(b.u32(at + 16)), string(b.u32(at + 20)))
                0x102 -> {
                    val first = at + 16 + b.u16(at + 24)
                    val attributes = List(b.u16(at + 28)) {
                        val attribute = first + it * b.u16(at + 26)
                        val name = b.u32(attribute + 4)
                        val data = b.u32(attribute + 16)
                        Attribute(
                            string(b.u32(attribute)), string(name)!!, ids.getOrElse(name) { 0 }, string(b.u32(attribute + 8)),
                            if (b.u8(attribute + 15) == 3) Text(string(data)!!, emptyList()) else Simple(b.u8(attribute + 15), data),
                        )
                    }
                    nodes += Start(line, string(b.u32(at + 16)), string(b.u32(at + 20))!!, List(3) { b.u16(at + 30 + 2 * it) }, attributes)
                }
                0x103 -> nodes += End(line, string(b.u32(at + 16)), string(b.u32(at + 20))!!)
                0x104 -> nodes += Characters(line, string(b.u32(at + 16))!!)
                else -> error("Unknown chunk ${b.u16(at)}")
            }
            at += b.u32(at + 4)
        }
        return nodes
    }
}
