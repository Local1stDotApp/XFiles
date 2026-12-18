package app.local1st.files.core.aab

import java.io.ByteArrayOutputStream
import java.io.IOException

/** An element of an XML file that an app bundle keeps as an `XmlNode` message. */
internal class XmlElement(var namespace: String, var name: String, var line: Int = 0) {

    class Namespace(val prefix: String, val uri: String, val line: Int)

    /** [id] is the resource ID of the attribute's name, 0 for none. */
    class Attribute(val namespace: String, val name: String, val id: Int) {
        /** The text of the value where it is, or stands for, a string. */
        var text: String? = null
            private set
        var type = ValueType.STRING
            private set
        var data = 0
            private set

        val isTrue: Boolean get() = if (type == ValueType.STRING) text.toBoolean() else data != 0
        val int: Int? get() = if (type == ValueType.STRING) text?.toIntOrNull() else data

        fun set(text: String) {
            this.text = text
            type = ValueType.STRING
            data = 0
        }

        fun set(type: Int, data: Int) {
            text = null
            this.type = type
            this.data = data
        }

        fun set(value: Boolean) = set(ValueType.BOOLEAN, if (value) -1 else 0)

        fun set(other: Attribute) {
            text = other.text
            type = other.type
            data = other.data
        }
    }

    class Text(val text: String, val line: Int)

    val namespaces = ArrayList<Namespace>()
    val attributes = ArrayList<Attribute>()

    /** Elements and [Text]. */
    val children = ArrayList<Any>()

    val elements: List<XmlElement> get() = children.filterIsInstance<XmlElement>()

    fun child(name: String): XmlElement? = elements.firstOrNull { it.name == name }

    fun childOrNew(name: String): XmlElement = child(name) ?: XmlElement("", name).also { children += it }

    /** The attribute [name] without regard to its namespace. */
    fun attribute(name: String): Attribute? = attributes.firstOrNull { it.name == name }

    /** The framework's attribute with resource ID [id]. Shrinkers may take its name away. */
    fun attribute(id: Int): Attribute? = attributes.firstOrNull { it.id == id }

    fun attributeOrNew(name: String, id: Int = 0): Attribute {
        val existing = attributes.firstOrNull {
            if (id != 0) it.id == id else it.name == name && it.namespace.isEmpty()
        }
        return existing ?: Attribute(if (id != 0) ANDROID else "", name, id).also { attributes += it }
    }

    companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"

        /** Notes for build tools, which aapt2 leaves out. */
        private const val TOOLS = "http://schemas.android.com/tools"

        /** Google's tools give up at 50. Without a limit, a made-up file could use up the stack. */
        private const val MAX_DEPTH = 100

        /** Reads an `XmlNode` whose node is an element, with [depth] others around it. */
        fun parse(node: ProtoMessage, depth: Int = 0): XmlElement {
            if (depth == MAX_DEPTH) throw IOException("An XML file in the app bundle is nested too deeply")
            val source = node.message(1) ?: throw IOException("The app bundle has a damaged XML file")
            val element = XmlElement("", "", node.message(3)?.int(1) ?: 0)
            val item = ItemReader()
            source.forEachField {
                when (it) {
                    1 -> with(source.message) {
                        val uri = string(2)
                        if (uri != TOOLS) {
                            element.namespaces += Namespace(string(1), uri, message(3)?.int(1) ?: element.line)
                        }
                    }
                    2 -> element.namespace = source.string
                    3 -> element.name = source.string
                    4 -> {
                        val attribute = parseAttribute(source.message, item)
                        if (attribute.namespace != TOOLS) element.attributes += attribute
                    }
                    5 -> {
                        val child = source.message
                        if (child.message(1) != null) {
                            element.children += parse(child, depth + 1)
                        } else {
                            // Like aapt2, white space around a text is one blank, and none without a text.
                            val text = child.string(2)
                            val trimmed = text.trim(::isSpace)
                            if (trimmed.isNotEmpty()) {
                                val before = if (isSpace(text.first())) " " else ""
                                val after = if (isSpace(text.last())) " " else ""
                                element.children += Text(before + trimmed + after, child.message(3)?.int(1) ?: 0)
                            }
                        }
                    }
                }
            }
            return element
        }

        private fun parseAttribute(source: ProtoMessage, item: ItemReader): Attribute {
            var namespace = ""
            var name = ""
            var value = ""
            var id = 0
            var compiled: ProtoMessage? = null
            source.forEachField {
                when (it) {
                    1 -> namespace = source.string
                    2 -> name = source.string
                    3 -> value = source.string
                    5 -> id = source.int
                    6 -> compiled = source.message
                }
            }
            return Attribute(namespace, name, id).apply {
                if (compiled == null) {
                    set(unescape(value))
                } else {
                    item.read(compiled)
                    val text = item.text
                    if (text != null) set(text.string(1)) else set(item.type, item.data)
                }
            }
        }

        /**
         * A value that aapt2 left as the source has it, because it knows no type for the attribute or the type
         * is string. Its escapes count all the same. An invalid `\u` ends the text, as it does with aapt2.
         */
        private fun unescape(source: String): String {
            if ('\\' !in source) return source
            val text = StringBuilder(source.length)
            var at = 0
            while (at < source.length) {
                val char = source[at++]
                if (char != '\\') {
                    text.append(char)
                    continue
                }
                when (val escaped = source.getOrNull(at++)) {
                    null -> {}
                    'n' -> text.append('\n')
                    't' -> text.append('\t')
                    'u' -> {
                        val digits = source.substring(at, minOf(at + 4, source.length))
                        if (digits.isEmpty() || digits.any { Character.digit(it, 16) < 0 }) break
                        text.append(digits.toInt(16).toChar())
                        at += digits.length
                    }
                    else -> text.append(escaped)
                }
            }
            return text.toString()
        }

        private fun isSpace(char: Char) = char == ' ' || char in '\t'..'\r'
    }
}

/** Writes [XmlElement]s as Android's binary XML. */
internal object BinaryXml {

    /** [utf16] is for manifests, as aapt2 has it. */
    fun encode(root: XmlElement, utf16: Boolean = false): ByteArray {
        val strings = StringPool(utf16)
        // Names of attributes with a resource ID come first, as the list of the IDs goes by their indices.
        val ids = LinkedHashMap<Pair<Int, String>, Int>()
        collectIds(root, ids)
        val sorted = ids.keys.sortedBy { resourceIdOrder(it.first) }
        for (name in sorted) ids[name] = strings.addDistinct(name.second)
        val nodes = LittleEndian(4096)
        element(root, nodes, strings, ids)

        val pool = Parts().also(strings::writeTo)
        val size = 8 + pool.size + (if (sorted.isEmpty()) 0 else 8 + sorted.size * 4) + nodes.size
        val file = Parts()
        file.add(
            LittleEndian(8).apply {
                u16(RES_XML_TYPE)
                u16(8)
                u32(size.toInt())
            },
        )
        file.add(pool)
        if (sorted.isNotEmpty()) {
            val map = LittleEndian(8 + sorted.size * 4)
            map.u16(RES_XML_RESOURCE_MAP_TYPE)
            map.u16(8)
            map.u32(8 + sorted.size * 4)
            for ((id, _) in sorted) map.u32(id)
            file.add(map)
        }
        file.add(nodes)
        return ByteArrayOutputStream(size.toInt()).also(file::writeTo).toByteArray()
    }

    private fun collectIds(element: XmlElement, ids: MutableMap<Pair<Int, String>, Int>) {
        for (attribute in element.attributes) if (attribute.id != 0) ids[attribute.id to attribute.name] = 0
        for (child in element.children) if (child is XmlElement) collectIds(child, ids)
    }

    private fun element(
        element: XmlElement,
        out: LittleEndian,
        strings: StringPool,
        ids: Map<Pair<Int, String>, Int>,
    ) {
        fun string(text: String) = if (text.isEmpty()) NONE else strings.add(text)
        for (namespace in element.namespaces) {
            out.node(RES_XML_START_NAMESPACE_TYPE, 24, namespace.line)
            out.u32(strings.add(namespace.prefix))
            out.u32(strings.add(namespace.uri))
        }
        val attributes = element.attributes.sortedWith(ATTRIBUTE_ORDER)
        out.node(RES_XML_START_ELEMENT_TYPE, 36 + attributes.size * 20, element.line)
        out.u32(string(element.namespace))
        out.u32(strings.add(element.name))
        out.u16(20) // Where the attributes are from here, and the size of one.
        out.u16(20)
        out.u16(attributes.size)
        // Views ask for these three by their place.
        out.u16(attributes.indexOfFirst { it.id == ID } + 1)
        for (name in arrayOf("class", "style")) {
            out.u16(attributes.indexOfFirst { it.name == name && it.namespace.isEmpty() } + 1)
        }
        for (attribute in attributes) {
            val text = attribute.text?.let(strings::add)
            out.u32(string(attribute.namespace))
            out.u32(ids[attribute.id to attribute.name] ?: strings.add(attribute.name))
            out.u32(text ?: NONE)
            out.u16(8)
            out.u8(0)
            out.u8(attribute.type)
            out.u32(text ?: attribute.data)
        }
        for (child in element.children) when (child) {
            is XmlElement -> element(child, out, strings, ids)
            is XmlElement.Text -> {
                out.node(RES_XML_CDATA_TYPE, 28, child.line)
                out.u32(strings.add(child.text))
                out.u16(8)
                out.u8(0)
                out.u8(ValueType.NULL)
                out.u32(0)
            }
        }
        out.node(RES_XML_END_ELEMENT_TYPE, 24, element.line)
        out.u32(string(element.namespace))
        out.u32(strings.add(element.name))
        for (namespace in element.namespaces.asReversed()) {
            out.node(RES_XML_END_NAMESPACE_TYPE, 24, namespace.line)
            out.u32(strings.add(namespace.prefix))
            out.u32(strings.add(namespace.uri))
        }
    }

    private fun LittleEndian.node(type: Int, size: Int, line: Int) {
        u16(type)
        u16(16)
        u32(size)
        u32(line)
        u32(NONE) // no comment
    }

    /** Android looks attributes up by walking this order. */
    private val ATTRIBUTE_ORDER = compareBy<XmlElement.Attribute>(
        { it.id == 0 },
        { if (it.id == 0) 0L else resourceIdOrder(it.id) },
        { it.namespace },
        { it.name },
    )

    private const val NONE = -1

    /** The resource ID of `android:id`. */
    private const val ID = 0x010100D0
    private const val RES_XML_TYPE = 0x0003
    private const val RES_XML_START_NAMESPACE_TYPE = 0x0100
    private const val RES_XML_END_NAMESPACE_TYPE = 0x0101
    private const val RES_XML_START_ELEMENT_TYPE = 0x0102
    private const val RES_XML_END_ELEMENT_TYPE = 0x0103
    private const val RES_XML_CDATA_TYPE = 0x0104
    private const val RES_XML_RESOURCE_MAP_TYPE = 0x0180
}
