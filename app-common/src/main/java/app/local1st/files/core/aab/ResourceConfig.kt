package app.local1st.files.core.aab

/** A resource's qualifiers: the `Configuration` message as Android's binary `ResTable_config`. */
internal class ResourceConfig private constructor(
    /** The fields by their number in the message; [LOCALE] is in [locale]. */
    private val fields: IntArray,
    val locale: String,
) {
    /** The binary form, [SIZE] bytes of it. */
    val binary: ByteArray = encode()

    /** The kinds of qualifiers, as `ActivityInfo.CONFIG_*`, in which [other] differs. */
    fun diff(other: ResourceConfig): Int {
        var result = if (locale != other.locale) 0x4 else 0
        for (field in 1 until FIELDS) if (fields[field] != other.fields[field]) result = result or KINDS[field]
        return result
    }

    private fun encode(): ByteArray {
        val out = LittleEndian(SIZE)
        out.u32(SIZE)
        out.u16(fields[MCC])
        out.u16(fields[MNC])
        val tags = Locale(locale)
        out.append(tags.language)
        out.append(tags.region)
        out.u8(fields[ORIENTATION])
        out.u8(fields[TOUCHSCREEN])
        out.u16(fields[DENSITY])
        out.u8(fields[KEYBOARD])
        out.u8(fields[NAVIGATION])
        out.u8(fields[KEYS_HIDDEN] or (fields[NAV_HIDDEN] shl 2))
        out.u8(fields[GRAMMATICAL_GENDER])
        out.u16(fields[SCREEN_WIDTH])
        out.u16(fields[SCREEN_HEIGHT])
        out.u16(fields[SDK_VERSION])
        out.u16(0)
        out.u8(fields[SCREEN_SIZE] or (yesNo(fields[SCREEN_LONG]) shl 4) or (fields[LAYOUT_DIRECTION] shl 6))
        out.u8(fields[UI_MODE_TYPE] or (yesNo(fields[UI_MODE_NIGHT]) shl 4))
        out.u16(fields[SMALLEST_WIDTH_DP])
        out.u16(fields[WIDTH_DP])
        out.u16(fields[HEIGHT_DP])
        out.append(tags.script)
        out.append(tags.variant)
        out.u8(yesNo(fields[SCREEN_ROUND]))
        out.u8(yesNo(fields[WIDE_COLOR_GAMUT]) or (yesNo(fields[HDR]) shl 2))
        out.zeros(SIZE - out.size)
        return out.toByteArray()
    }

    /** The messages say 1 for yes and 2 for no, the binary form 2 for yes and 1 for no. */
    private fun yesNo(value: Int) = if (value == 0) 0 else 3 - value

    /** A BCP 47 tag in the form `ResTable_config` has it. */
    private class Locale(tag: String) {
        val language = ByteArray(2)
        val region = ByteArray(2)
        val script = ByteArray(4)
        val variant = ByteArray(8)

        init {
            val parts = tag.split('-')
            pack(parts[0].lowercase(java.util.Locale.ROOT), 'a', language)
            for (part in parts.drop(1)) when {
                part.length == 4 && !part[0].isDigit() ->
                    part.lowercase(java.util.Locale.ROOT).replaceFirstChar { it.uppercaseChar() }.ascii(script)
                part.length in 2..3 -> pack(part.uppercase(java.util.Locale.ROOT), '0', region)
                part.length in 4..8 -> part.lowercase(java.util.Locale.ROOT).ascii(variant)
                // Single letters start extensions, which resources don't have.
                else -> break
            }
        }

        private fun String.ascii(to: ByteArray) = forEachIndexed { i, char -> to[i] = char.code.toByte() }

        /** Two letters as they are, three in 5 bits each. */
        private fun pack(code: String, base: Char, to: ByteArray) {
            if (code.length == 2) {
                code.ascii(to)
            } else if (code.length == 3) {
                val (first, second, third) = code.map { (it - base) and 0x7F }
                to[0] = (0x80 or (third shl 2) or (second shr 3)).toByte()
                to[1] = ((second shl 5) or first).toByte()
            }
        }
    }

    companion object {
        const val SIZE = 64
        private const val MCC = 1
        private const val MNC = 2
        private const val LOCALE = 3
        private const val LAYOUT_DIRECTION = 4
        private const val SCREEN_WIDTH = 5
        private const val SCREEN_HEIGHT = 6
        private const val WIDTH_DP = 7
        private const val HEIGHT_DP = 8
        private const val SMALLEST_WIDTH_DP = 9
        private const val SCREEN_SIZE = 10
        private const val SCREEN_LONG = 11
        private const val SCREEN_ROUND = 12
        private const val WIDE_COLOR_GAMUT = 13
        private const val HDR = 14
        private const val ORIENTATION = 15
        private const val UI_MODE_TYPE = 16
        private const val UI_MODE_NIGHT = 17
        private const val DENSITY = 18
        private const val TOUCHSCREEN = 19
        private const val KEYS_HIDDEN = 20
        private const val KEYBOARD = 21
        private const val NAV_HIDDEN = 22
        private const val NAVIGATION = 23
        private const val SDK_VERSION = 24
        private const val PRODUCT = 25
        private const val GRAMMATICAL_GENDER = 26
        private const val FIELDS = 27

        private val KINDS = IntArray(FIELDS).also {
            it[MCC] = 0x1
            it[MNC] = 0x2
            it[TOUCHSCREEN] = 0x8
            it[KEYBOARD] = 0x10
            it[KEYS_HIDDEN] = 0x20
            it[NAV_HIDDEN] = 0x20
            it[NAVIGATION] = 0x40
            it[ORIENTATION] = 0x80
            it[DENSITY] = 0x100
            for (size in intArrayOf(SCREEN_WIDTH, SCREEN_HEIGHT, WIDTH_DP, HEIGHT_DP)) it[size] = 0x200
            it[SDK_VERSION] = 0x400
            it[SCREEN_SIZE] = 0x800
            it[SCREEN_LONG] = 0x800
            it[UI_MODE_TYPE] = 0x1000
            it[UI_MODE_NIGHT] = 0x1000
            it[SMALLEST_WIDTH_DP] = 0x2000
            it[LAYOUT_DIRECTION] = 0x4000
            it[SCREEN_ROUND] = 0x8000
            it[WIDE_COLOR_GAMUT] = 0x10000
            it[HDR] = 0x10000
            it[GRAMMATICAL_GENDER] = 0x20000
        }

        /** The qualifiers of [message], or none for null. */
        fun of(message: ProtoMessage?): ResourceConfig {
            val fields = IntArray(FIELDS)
            var locale = ""
            message?.forEachField {
                when (it) {
                    LOCALE -> locale = message.string
                    // Which of a resource's product variants to take was settled when the app was linked.
                    PRODUCT -> Unit
                    in 1 until FIELDS -> fields[it] = message.int
                    // Leaving out what it says could give two values the same qualifiers.
                    else -> throw UnsupportedOperationException("The app uses a resource qualifier that is too new")
                }
            }
            return ResourceConfig(fields, locale)
        }
    }
}
