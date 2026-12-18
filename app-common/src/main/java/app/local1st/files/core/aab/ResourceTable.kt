package app.local1st.files.core.aab

import java.io.IOException

/**
 * Converts an app bundle's `resources.pb` to `resources.arsc`, the binary table that Android reads.
 *
 * The table's chunks are written directly as the protobuf is read, without a model of the table in
 * between: the tables of large apps have hundreds of thousands of values, in over a hundred languages.
 * [sparse] packs a list of entries that is mostly empty, which Android reads from API 32 on.
 */
internal class ResourceTable(private val sparse: Boolean) {

    /** The table, in the form the APK stores it, after [convert]. */
    val file = Parts()

    /** The files under `res/` that are XML in protobuf form, so need converting as well. */
    val protoXmlFiles = HashSet<String>()

    /** Every locale that has a resource. */
    val locales = LinkedHashSet<String>()

    /** The IDs of the files that [convert] added, in the same order. */
    val addedIds = ArrayList<Int>()

    /** True for a table without any package, which an APK does without. */
    var isEmpty = true
        private set

    private val strings = StringPool()
    private val item = ItemReader()
    private val configsByMessage = HashMap<String, ResourceConfig>()
    private val configs = HashMap<String, ResourceConfig>()

    /** The entries of a type that have a value for [config]. */
    private class Entries(val config: ResourceConfig, count: Int) {
        val offsets = IntArray(count) { NO_ENTRY }
        val data = LittleEndian()

        /** Where in [data] the indices of plain strings are. */
        val strings = IntList()
        var used = 0
    }

    private val allEntries = ArrayList<Entries>()

    /**
     * Converts [proto]. [addedXmlFiles] are names of further files in `res/xml` to add, with a resource
     * of the type `xml` for each, to the first package.
     */
    fun convert(proto: ProtoMessage, addedXmlFiles: List<String> = emptyList()) {
        val packages = ArrayList<Parts>()
        val libraries = LinkedHashMap<Int, String>()
        proto.forEachField { if (it == 5) proto.message.run { libraries[message(1)?.int(1) ?: 0] = string(2) } }
        var added = addedXmlFiles
        proto.forEachField {
            if (it == 2) {
                packages += convertPackage(proto.message, libraries, added)
                added = emptyList()
            }
        }
        isEmpty = packages.isEmpty()
        // Plain strings come after those with styles, whose number is only known now.
        if (strings.styledCount > 0) for (entries in allEntries) with(entries) {
            for (i in 0 until strings.size) {
                data.set32(strings[i], data.get32(strings[i]) + this@ResourceTable.strings.styledCount)
            }
        }
        val pool = Parts()
        strings.writeTo(pool)
        val header = LittleEndian(12)
        header.chunk(RES_TABLE_TYPE, 12, 12 + pool.size + packages.sumOf { it.size })
        header.u32(packages.size)
        file.add(header)
        file.add(pool)
        packages.forEach(file::add)
    }

    private fun convertPackage(proto: ProtoMessage, libraries: MutableMap<Int, String>, added: List<String>): Parts {
        val packageId = proto.message(1)?.int(1) ?: 0
        val name = proto.string(2)
        // Like aapt2, a feature module's package also says which number it was built with.
        if (packageId != FRAMEWORK_PACKAGE && packageId != APP_PACKAGE) libraries.putIfAbsent(packageId, name)
        val keys = StringPool()
        val typeNames = ArrayList<String>()
        val chunks = Parts()
        var hasXmlType = added.isEmpty()
        fun addType(id: Int, typeName: String, entries: ProtoMessage?, addedHere: List<String>) {
            if (id !in 1..0xFF) throw IOException("The app bundle has a resource type without a number")
            while (typeNames.size < id) typeNames += "?${typeNames.size + 1}"
            typeNames[id - 1] = typeName
            convertType(packageId, id, entries, addedHere, keys, chunks)
        }
        proto.forEachField {
            if (it != 3) return@forEachField
            val type = proto.message
            val typeName = type.string(2)
            // Both only exist while an app is built.
            if (typeName == "styleable" || typeName == "macro") return@forEachField
            val isXmlType = typeName == "xml" && !hasXmlType
            addType(type.message(1)?.int(1) ?: 0, typeName, type, if (isXmlType) added else emptyList())
            if (isXmlType) hasXmlType = true
        }
        if (!hasXmlType) addType(typeNames.size + 1, "xml", null, added)

        val types = StringPool().apply { typeNames.forEach(::addDistinct) }
        val typePool = Parts().also(types::writeTo)
        val keyPool = Parts().also(keys::writeTo)
        val library = LittleEndian()
        if (libraries.isNotEmpty()) {
            library.chunk(RES_TABLE_LIBRARY_TYPE, 12, 12 + libraries.size * 260L)
            library.u32(libraries.size)
            for ((id, libraryName) in libraries) {
                library.u32(id)
                library.name(libraryName)
            }
        }
        val header = LittleEndian(PACKAGE_HEADER)
        header.chunk(
            RES_TABLE_PACKAGE_TYPE,
            PACKAGE_HEADER,
            PACKAGE_HEADER + typePool.size + keyPool.size + library.size + chunks.size,
        )
        header.u32(packageId)
        header.name(name)
        header.u32(PACKAGE_HEADER)
        header.u32(0)
        header.u32((PACKAGE_HEADER + typePool.size).toInt())
        header.u32(0)
        header.u32(0)
        return Parts().apply {
            add(header)
            add(typePool)
            add(keyPool)
            add(library)
            add(chunks)
        }
    }

    private fun convertType(
        packageId: Int,
        typeId: Int,
        proto: ProtoMessage?,
        added: List<String>,
        keys: StringPool,
        chunks: Parts,
    ) {
        var count = 0
        proto?.forEachField { if (it == 3) count = maxOf(count, (proto.message.message(1)?.int(1) ?: 0) + 1) }
        val firstAdded = count
        count += added.size
        if (count > 0x10000) throw IOException("The app bundle has too many resources of one type")
        val flags = IntArray(count)
        val byConfig = LinkedHashMap<ResourceConfig, Entries>()
        fun entries(config: ResourceConfig) =
            byConfig.getOrPut(config) { Entries(config, count).also { allEntries += it } }

        proto?.forEachField {
            if (it != 3) return@forEachField
            val entry = proto.message
            var id = 0
            var key = 0
            var visibility: ProtoMessage? = null
            entry.forEachField { field ->
                when (field) {
                    1 -> id = entry.message.int(1)
                    2 -> key = keys.add(entry.bytes, entry.from, entry.to)
                    3 -> visibility = entry.message
                }
            }
            val isPublic = visibility?.int(1) == 2
            if (isPublic) flags[id] = SPEC_PUBLIC
            if ((visibility?.int(4) ?: 0) != 0) flags[id] = flags[id] or SPEC_STAGED_API
            var first: ResourceConfig? = null
            entry.forEachField { field ->
                if (field != 6) return@forEachField
                var configMessage: ProtoMessage? = null
                var value: ProtoMessage? = null
                val configValue = entry.message
                configValue.forEachField { part ->
                    if (part == 1) configMessage = configValue.message else if (part == 2) value = configValue.message
                }
                val config = config(configMessage)
                first?.let { flags[id] = flags[id] or it.diff(config) } ?: run { first = config }
                val target = entries(config)
                // Values that only differ in the product they are for: aapt2 has chosen before.
                if (target.offsets[id] == NO_ENTRY) addEntry(target, id, key, isPublic, value)
            }
        }
        added.forEachIndexed { i, name ->
            val id = firstAdded + i
            val target = entries(config(null))
            target.offsets[id] = target.data.size
            target.used++
            target.data.entry(0, keys.add(name))
            target.strings.add(target.data.size + 4)
            target.data.value(ValueType.STRING, strings.add("$ADDED_XML_PATH$name.xml"))
            addedIds += (packageId shl 24) or (typeId shl 16) or id
        }

        val spec = LittleEndian(16 + count * 4)
        spec.chunk(RES_TABLE_TYPE_SPEC_TYPE, 16, 16 + count * 4L)
        spec.u8(typeId)
        spec.u8(0)
        spec.u16(byConfig.size)
        spec.u32(count)
        flags.forEach(spec::u32)
        chunks.add(spec)
        for (entries in byConfig.values) {
            val isSparse = sparse && entries.used * 100L < count * SPARSE_PERCENT && entries.data.size / 4 <= 0xFFFF
            val header = LittleEndian(TYPE_HEADER + (if (isSparse) entries.used else count) * 4)
            header.zeros(TYPE_HEADER)
            for (id in 0 until count) {
                val offset = entries.offsets[id]
                if (!isSparse) header.u32(offset) else if (offset != NO_ENTRY) header.u32(id or (offset / 4 shl 16))
            }
            val listed = (header.size - TYPE_HEADER) / 4
            header.set32(0, RES_TABLE_TYPE_TYPE or (TYPE_HEADER shl 16))
            header.set32(4, header.size + entries.data.size)
            header.set32(8, typeId or (if (isSparse) FLAG_SPARSE shl 8 else 0))
            header.set32(12, listed)
            header.set32(16, header.size)
            System.arraycopy(entries.config.binary, 0, header.bytes, 20, ResourceConfig.SIZE)
            chunks.add(header)
            chunks.add(entries.data)
        }
    }

    private fun config(message: ProtoMessage?): ResourceConfig = configsByMessage.getOrPut(message?.key().orEmpty()) {
        val config = ResourceConfig.of(message)
        if (config.locale.isNotEmpty()) locales += config.locale
        configs.getOrPut(String(config.binary, Charsets.ISO_8859_1)) { config }
    }

    private fun addEntry(entries: Entries, id: Int, key: Int, isPublic: Boolean, value: ProtoMessage?) {
        val data = entries.data
        entries.offsets[id] = data.size
        entries.used++
        var simple: ProtoMessage? = null
        var compound: ProtoMessage? = null
        var isWeak = false
        value?.forEachField {
            when (it) {
                3 -> isWeak = value.int != 0
                4 -> simple = value.message
                5 -> compound = value.message
            }
        }
        val flags = (if (isPublic) ENTRY_PUBLIC else 0) or (if (isWeak) ENTRY_WEAK else 0)
        val map = compound
        if (map == null) {
            data.entry(flags, key)
            addValue(entries, simple)
        } else {
            addMap(entries, flags or ENTRY_COMPLEX, key, map)
        }
    }

    private fun LittleEndian.entry(flags: Int, key: Int) {
        u16(if (flags and ENTRY_COMPLEX != 0) 16 else 8)
        u16(flags)
        u32(key)
    }

    private fun addValue(entries: Entries, proto: ProtoMessage?) {
        item.read(proto)
        val text = item.text
        var data = item.data
        if (text != null) {
            if (item.textKind == ItemReader.STYLED_STRING) {
                data = styledString(text)
            } else {
                data = string(text)
                entries.strings.add(entries.data.size + 4)
            }
            if (item.isProtoXml) protoXmlFiles += text.string(1)
        }
        entries.data.value(item.type, data)
    }

    private fun LittleEndian.value(type: Int, data: Int) {
        u16(8)
        u8(0)
        u8(type)
        u32(data)
    }

    private fun string(text: ProtoMessage): Int {
        var from = 0
        var to = 0
        text.forEachField {
            if (it == 1) {
                from = text.from
                to = text.to
            }
        }
        return strings.add(text.bytes, from, to)
    }

    private fun styledString(text: ProtoMessage): Int {
        var string = ByteArray(0)
        text.forEachField { if (it == 1) string = text.bytes.copyOfRange(text.from, text.to) }
        return strings.addStyled(text.key(), string) {
            val spans = IntList()
            text.forEachField {
                if (it == 2) {
                    val span = text.message
                    spans.add(strings.add(span.string(1)))
                    spans.add(span.int(2))
                    spans.add(span.int(3))
                }
            }
            spans.values.copyOf(spans.size)
        }
    }

    private class MapItem(val key: Int, val value: ProtoMessage?, val type: Int = 0, val data: Int = 0)

    private fun addMap(entries: Entries, flags: Int, key: Int, compound: ProtoMessage) {
        val items = ArrayList<MapItem>()
        var parent = 0
        compound.forEachField { kind ->
            val content = compound.message
            when (kind) {
                1 -> attribute(content, items)
                2 -> {
                    content.forEachField {
                        val part = content.message
                        if (it == 1) parent = part.int(2)
                        if (it == 3) items += MapItem(part.message(3)?.int(2) ?: 0, part.message(4))
                    }
                    // Android merges a style with its parent by walking both in this order.
                    items.sortBy { item -> resourceIdOrder(item.key) }
                }
                4 -> content.forEachField {
                    if (it == 1) items += MapItem(ARRAY_KEYS + items.size, content.message.message(3))
                }
                5 -> content.forEachField {
                    val part = content.message
                    if (it == 1) items += MapItem(PLURAL_KEYS + PLURALS[part.int(3)], part.message(4))
                }
            }
        }
        val data = entries.data
        data.entry(flags, key)
        data.u32(parent)
        data.u32(items.size)
        for (item in items) {
            data.u32(item.key)
            if (item.value == null) data.value(item.type, item.data) else addValue(entries, item.value)
        }
    }

    private fun attribute(content: ProtoMessage, items: ArrayList<MapItem>) {
        items += MapItem(ATTRIBUTE_TYPE, null, ValueType.DEC, content.int(1))
        content.int(2).let { if (it != Int.MIN_VALUE) items += MapItem(ATTRIBUTE_MIN, null, ValueType.DEC, it) }
        content.int(3).let { if (it != Int.MAX_VALUE) items += MapItem(ATTRIBUTE_MAX, null, ValueType.DEC, it) }
        content.forEachField {
            if (it == 4) {
                val symbol = content.message
                val type = symbol.int(5).let { type -> if (type == 0) ValueType.DEC else type }
                items += MapItem(symbol.message(3)?.int(2) ?: 0, null, type, symbol.int(4))
            }
        }
    }

    private fun LittleEndian.chunk(type: Int, headerSize: Int, size: Long) {
        if (size > Int.MAX_VALUE) throw IOException("The app's resources are too large")
        u16(type)
        u16(headerSize)
        u32(size.toInt())
    }

    /** A package's name, in its 128 UTF-16 units. */
    private fun LittleEndian.name(name: String) {
        for (i in 0 until 128) u16(if (i < 127 && i < name.length) name[i].code else 0)
    }

    companion object {
        /** Where [convert] says the files it adds are. */
        const val ADDED_XML_PATH = "res/xml/"

        private const val FRAMEWORK_PACKAGE = 0x01
        private const val APP_PACKAGE = 0x7F
        private const val RES_TABLE_TYPE = 0x0002
        private const val RES_TABLE_PACKAGE_TYPE = 0x0200
        private const val RES_TABLE_TYPE_TYPE = 0x0201
        private const val RES_TABLE_TYPE_SPEC_TYPE = 0x0202
        private const val RES_TABLE_LIBRARY_TYPE = 0x0203
        private const val PACKAGE_HEADER = 288
        private const val TYPE_HEADER = 20 + ResourceConfig.SIZE
        private const val NO_ENTRY = -1
        private const val FLAG_SPARSE = 1

        /** Below this share of used entries aapt2 makes a list sparse, too. */
        private const val SPARSE_PERCENT = 60L
        private const val ENTRY_COMPLEX = 1
        private const val ENTRY_PUBLIC = 2
        private const val ENTRY_WEAK = 4
        private const val SPEC_PUBLIC = 0x40000000
        private const val SPEC_STAGED_API = 0x20000000

        // The keys of what are not styles, from ResTable_map.
        private const val ATTRIBUTE_TYPE = 0x01000000
        private const val ATTRIBUTE_MIN = 0x01000001
        private const val ATTRIBUTE_MAX = 0x01000002
        private const val ARRAY_KEYS = 0x01000001
        private const val PLURAL_KEYS = 0x01000000

        /** Other, zero, one, two, few and many are 4 to 9; the message starts with zero and ends with other. */
        private val PLURALS = intArrayOf(5, 6, 7, 8, 9, 4)
    }
}
