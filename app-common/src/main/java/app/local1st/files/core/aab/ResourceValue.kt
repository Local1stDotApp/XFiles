package app.local1st.files.core.aab

/** The value types of Android's binary resources (`Res_value`) that the converter makes itself. */
internal object ValueType {
    const val NULL = 0x00
    const val REFERENCE = 0x01
    const val ATTRIBUTE = 0x02
    const val STRING = 0x03
    const val FLOAT = 0x04
    const val DIMENSION = 0x05
    const val FRACTION = 0x06
    const val DYNAMIC_REFERENCE = 0x07
    const val DYNAMIC_ATTRIBUTE = 0x08
    const val DEC = 0x10
    const val HEX = 0x11
    const val BOOLEAN = 0x12
    const val COLOR_ARGB8 = 0x1C
    const val COLOR_RGB8 = 0x1D
    const val COLOR_ARGB4 = 0x1E
    const val COLOR_RGB4 = 0x1F
}

/**
 * Reads `Item` messages into [type] and [data]. A string is not looked up here: [type] is then
 * [ValueType.STRING], and [text] the message that has it, with the kind of message in [textKind].
 */
internal class ItemReader {
    var type = 0
        private set
    var data = 0
        private set
    var text: ProtoMessage? = null
        private set
    var textKind = 0
        private set

    /** Whether the last item was a file that is XML in protobuf form. */
    var isProtoXml = false
        private set

    fun read(item: ProtoMessage?) {
        set(ValueType.NULL, 0)
        text = null
        isProtoXml = false
        item?.forEachField { kind ->
            when (kind) {
                REFERENCE -> reference(item.message)
                STRING, RAW_STRING, STYLED_STRING, FILE -> {
                    set(ValueType.STRING, 0)
                    textKind = kind
                    text = item.message
                    if (kind == FILE) isProtoXml = item.message.int(2) == PROTO_XML
                }
                ID -> set(ValueType.BOOLEAN, 0)
                PRIMITIVE -> primitive(item.message)
            }
        }
    }

    private fun reference(message: ProtoMessage) {
        var id = 0
        var isAttribute = false
        var isDynamic = false
        message.forEachField {
            when (it) {
                1 -> isAttribute = message.int == 1
                2 -> id = message.int
                5 -> isDynamic = message.message.int(1) != 0
            }
        }
        val type = when {
            isAttribute && isDynamic && id != 0 -> ValueType.DYNAMIC_ATTRIBUTE
            isAttribute -> ValueType.ATTRIBUTE
            isDynamic && id != 0 -> ValueType.DYNAMIC_REFERENCE
            else -> ValueType.REFERENCE
        }
        set(type, id)
    }

    private fun primitive(message: ProtoMessage) = message.forEachField {
        when (it) {
            1 -> set(ValueType.NULL, 0)
            2 -> set(ValueType.NULL, 1) // @empty
            3 -> set(ValueType.FLOAT, message.int)
            6 -> set(ValueType.DEC, message.int)
            7 -> set(ValueType.HEX, message.int)
            8 -> set(ValueType.BOOLEAN, if (message.int != 0) -1 else 0)
            9 -> set(ValueType.COLOR_ARGB8, message.int)
            10 -> set(ValueType.COLOR_RGB8, message.int)
            11 -> set(ValueType.COLOR_ARGB4, message.int)
            12 -> set(ValueType.COLOR_RGB4, message.int)
            4, 13 -> set(ValueType.DIMENSION, message.int)
            5, 14 -> set(ValueType.FRACTION, message.int)
        }
    }

    private fun set(type: Int, data: Int) {
        this.type = type
        this.data = data
    }

    companion object {
        private const val REFERENCE = 1
        const val STRING = 2
        const val RAW_STRING = 3
        const val STYLED_STRING = 4
        const val FILE = 5
        private const val ID = 6
        private const val PRIMITIVE = 7
        private const val PROTO_XML = 3
    }
}

/**
 * What to sort resource IDs by where Android expects an order, the keys of styles and the attributes of
 * XML elements: the unsigned number, but with shared libraries (package 0) behind the framework
 * (package 1). A library gets a higher package number when the app runs.
 */
internal fun resourceIdOrder(id: Int): Long {
    val packageId = id ushr 24
    return (if (packageId < 2) 1L - packageId else packageId.toLong()) shl 24 or (id and 0xFFFFFF).toLong()
}
