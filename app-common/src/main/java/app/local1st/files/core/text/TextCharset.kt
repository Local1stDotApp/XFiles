package app.local1st.files.core.text

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * Byte encoding of a text document. [charset] is what decode/encode use; [label] is the name to
 * show when it is not UTF-8. GB2312, GBK and GB18030 all decode through the most capable of those
 * the runtime actually has — GB18030 is a superset — so a GBK file does not need a GBK-named
 * decoder to come out as Chinese.
 */
data class TextEncoding(
    val charset: Charset,
    val label: String,
) {
    val isUtf8: Boolean get() = charset == Charsets.UTF_8

    companion object {
        val Utf8 = TextEncoding(Charsets.UTF_8, "UTF-8")
    }
}

/** Leading sample used to guess encoding. Large enough to see past an ASCII header. */
const val CHARSET_PROBE_BYTES = 32 * 1024

/**
 * A pre-Unicode encoding a file can be reopened in: the name to show, the languages it was the
 * everyday encoding for (BCP 47 tags, for the picker to name in the reader's own language), and
 * the charset names that implement it — the first one this runtime has wins, because Android's
 * ICU and the JDK name some Windows code pages differently.
 *
 * Every one of these is ASCII-compatible and stateless. That is a requirement, not a taste:
 * [TextRowIndex] finds rows by scanning for the byte `0x0A`, which UTF-16 and the ISO-2022
 * family can carry inside a character.
 */
class LegacyEncoding internal constructor(
    val label: String,
    val languages: List<String>,
    private val names: List<String>,
) {
    /** Null when this runtime has none of [names]. */
    val charset: Charset? by lazy { names.firstNotNullOfOrNull { charsetOrNull(it) } }

    fun encoding(): TextEncoding? = charset?.let { TextEncoding(it, label) }
}

private fun legacy(label: String, languages: List<String>, vararg names: String) =
    LegacyEncoding(label, languages, names.toList())

private val Big5 = legacy("Big5", listOf("zh-Hant"), "Big5")
// windows-31j is Microsoft's Shift_JIS, which is what Japanese files on disk are actually in.
private val ShiftJis = legacy("Shift_JIS", listOf("ja"), "windows-31j", "Shift_JIS")
private val EucJp = legacy("EUC-JP", listOf("ja"), "EUC-JP")
// CP949 is a superset of EUC-KR, with the Hangul syllables EUC-KR cannot spell.
private val EucKr = legacy("EUC-KR", listOf("ko"), "x-windows-949", "windows-949", "EUC-KR")
private val Arabic = legacy("Windows-1256", listOf("ar", "fa", "ur"), "windows-1256")
private val Hebrew = legacy("Windows-1255", listOf("he", "yi"), "windows-1255")
private val Cyrillic = legacy("Windows-1251", listOf("ru", "uk", "bg", "sr"), "windows-1251")
private val Koi8R = legacy("KOI8-R", listOf("ru"), "KOI8-R")
private val Greek = legacy("Windows-1253", listOf("el"), "windows-1253")
private val Turkish = legacy("Windows-1254", listOf("tr", "az"), "windows-1254")
private val CentralEuropean = legacy("Windows-1250", listOf("pl", "cs", "hu", "sk", "ro", "hr"), "windows-1250")
private val Baltic = legacy("Windows-1257", listOf("lt", "lv", "et"), "windows-1257")
private val Vietnamese = legacy("Windows-1258", listOf("vi"), "windows-1258")
private val Thai = legacy("Windows-874", listOf("th"), "x-windows-874", "windows-874", "TIS-620")
private val Western = legacy("Windows-1252", listOf("en", "fr", "de", "es", "pt", "it"), "windows-1252")

/**
 * What a file can be reopened in, in the order to offer them: UTF-8, the GB family, then the
 * code pages this runtime has. [LegacyEncoding.languages] is empty for UTF-8.
 */
fun selectableEncodings(): List<LegacyEncoding> = buildList {
    add(LegacyEncoding("UTF-8", emptyList(), listOf("UTF-8")))
    chineseLegacyCharset()?.let { add(LegacyEncoding("GB18030", listOf("zh-Hans"), listOf(it.name()))) }
    for (encoding in listOf(
        Big5, ShiftJis, EucJp, EucKr, Arabic, Hebrew, Cyrillic, Koi8R, Greek, Turkish,
        CentralEuropean, Baltic, Vietnamese, Thai, Western,
    )) {
        if (encoding.charset != null) add(encoding)
    }
}

/** The encoding a draft was typed in, by its charset's name; null when this runtime has none such. */
fun encodingNamed(charsetName: String): TextEncoding? =
    selectableEncodings().firstNotNullOfOrNull { choice ->
        choice.encoding()?.takeIf { it.charset.name() == charsetName }
    } ?: charsetOrNull(charsetName)?.let { TextEncoding(it, it.name()) }

/**
 * The legacy encodings worth trying, in order, for someone whose languages are [locales]: what
 * files in those languages were saved in before UTF-8. Simplified Chinese has none because GB18030
 * is recognised from the bytes alone, for everyone; English has none because English text is
 * ASCII, and Windows-1252 is everyone's last resort anyway. The other Western languages do name
 * it, ahead of the GB check: an umlaut is usually followed by another letter, and enough of those
 * pairs make a German file look like GBK.
 */
fun legacyEncodingHints(locales: List<Locale>): List<Charset> {
    val hints = LinkedHashSet<Charset>()
    for (locale in locales) {
        val encodings = when (locale.language) {
            // EUC-JP first: Shift_JIS bytes are almost never valid EUC-JP, while EUC-JP bytes
            // read as Shift_JIS without a single error — as half-width katakana.
            "ja" -> listOf(EucJp, ShiftJis)
            "ko" -> listOf(EucKr)
            "zh" -> if (isTraditionalChinese(locale)) listOf(Big5) else emptyList()
            "ar", "fa", "ur" -> listOf(Arabic)
            "he", "iw", "yi", "ji" -> listOf(Hebrew)
            "ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "tg", "mn" -> listOf(Cyrillic)
            "el" -> listOf(Greek)
            "tr", "az" -> listOf(Turkish)
            "pl", "cs", "sk", "hu", "sl", "hr", "ro", "bs", "sq" -> listOf(CentralEuropean)
            "lt", "lv", "et" -> listOf(Baltic)
            "vi" -> listOf(Vietnamese)
            "th" -> listOf(Thai)
            "de", "fr", "es", "pt", "it", "nl", "sv", "da", "no", "nb", "nn", "fi", "is", "ca",
            "eu", "gl", "ga", "cy", "af", "lb", "fo", "br", "oc" -> listOf(Western)
            else -> emptyList()
        }
        encodings.forEach { encoding -> encoding.charset?.let(hints::add) }
    }
    return hints.toList()
}

private fun isTraditionalChinese(locale: Locale): Boolean =
    locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))

/**
 * Guess the byte encoding of a text file from a leading sample.
 *
 * UTF-8 wins whenever the sample is well-formed: ASCII is valid UTF-8, and real UTF-8 Chinese
 * must not be stolen by the GBK scorer — those encodings overlap on many byte values. Everything
 * else is tried only after UTF-8 has already lost, and only once the sample is mostly bytes UTF-8
 * cannot be — a UTF-8 file with a few stray bytes stays UTF-8.
 *
 * Then, in order: the reader's own legacy encodings ([hints], see [legacyEncodingHints]), if one
 * decodes the whole sample; GB2312 / GBK / GB18030, from the shape of the bytes; Windows-1252.
 * The hints come first because the byte shapes overlap — EUC-KR, Big5 and Shift_JIS are all valid
 * GBK as far as byte ranges go, and Korean read as GBK is a page of the wrong Chinese characters.
 * Who is reading is the best evidence there is of which one it is.
 */
fun detectTextEncoding(
    bytes: ByteArray,
    length: Int = bytes.size,
    hints: List<Charset> = emptyList(),
): TextEncoding {
    val n = length.coerceIn(0, bytes.size)
    if (n <= 0) return TextEncoding.Utf8
    val utf8 = utf8Stats(bytes, n)
    if (utf8.invalid == 0) return TextEncoding.Utf8
    // A UTF-8 file with a single glitch still has many valid multibyte sequences; flipping the
    // whole document to a legacy encoding would garble it. A legacy file has almost none of them.
    if (utf8.validMultibyte >= 8 && utf8.validMultibyte >= utf8.invalid * 4) return TextEncoding.Utf8
    val legacy = utf8.validMultibyte * 2 <= utf8.invalid
    if (legacy) {
        for (charset in hints) {
            if (decodesWhole(bytes, n, charset)) return TextEncoding(charset, labelOf(charset))
        }
    }
    val chineseCharset = chineseLegacyCharset()
    if (chineseCharset != null) {
        val chinese = chineseScore(bytes, n)
        if (chinese.looksLikeChinese) return TextEncoding(chineseCharset, chinese.label)
    }
    if (legacy) {
        val western = Western.charset
        if (western != null && decodesWhole(bytes, n, western)) return TextEncoding(western, Western.label)
    }
    return TextEncoding.Utf8
}

fun detectTextEncoding(source: ByteWindow, hints: List<Charset> = emptyList()): TextEncoding {
    val n = minOf(source.size, CHARSET_PROBE_BYTES.toLong()).toInt()
    if (n <= 0) return TextEncoding.Utf8
    val sample = ByteArray(n)
    val read = source.read(0, sample, 0, n)
    if (read <= 0) return TextEncoding.Utf8
    return detectTextEncoding(sample, read, hints)
}

/** The picker's name for [charset], or the charset's own when it is not one of ours. */
private fun labelOf(charset: Charset): String =
    selectableEncodings().firstOrNull { it.charset == charset }?.label ?: charset.name()

/**
 * True when [charset] decodes all of `bytes[0, length)` without a malformed or unmappable byte. A
 * character the probe cut in half at the end does not count against it: the file goes on.
 */
private fun decodesWhole(bytes: ByteArray, length: Int, charset: Charset): Boolean {
    val longest = runCatching { charset.newEncoder().maxBytesPerChar().toInt() }.getOrDefault(4)
    return charsetConsumedEnd(bytes, 0, length, charset) >= length - (longest - 1).coerceIn(0, 3)
}

/**
 * Encodes [text] in [charset] without replacing unmappable characters, so Save cannot silently
 * turn a typed character into `?`.
 */
@Throws(IOException::class)
fun encodeText(text: String, charset: Charset): ByteArray {
    if (charset == Charsets.UTF_8) return text.toByteArray(Charsets.UTF_8)
    val encoder = charset.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        val buf = encoder.encode(CharBuffer.wrap(text))
        val out = ByteArray(buf.remaining())
        buf.get(out)
        out
    } catch (e: CharacterCodingException) {
        throw IOException(null, e)
    }
}

/** True when [error] is (or wraps) a charset encode/decode failure. */
fun isTextCodingFailure(error: Throwable): Boolean {
    var current: Throwable? = error
    while (current != null) {
        if (current is CharacterCodingException) return true
        current = current.cause
    }
    return false
}

/**
 * Exclusive index of the last complete character of [charset] in [buf][[start], [end]).
 * Incomplete or malformed bytes at the end are left unconsumed, so the returned index can equal
 * [start] when nothing whole sits in the slice.
 */
internal fun charsetConsumedEnd(buf: ByteArray, start: Int, end: Int, charset: Charset): Int {
    if (end <= start) return start
    val decoder = charset.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val input = ByteBuffer.wrap(buf)
    input.position(start)
    input.limit(end)
    val output = CharBuffer.allocate((end - start).coerceAtLeast(1))
    decoder.decode(input, output, false)
    return input.position()
}

/**
 * GB18030 if the runtime has it, else GBK, else GB2312. Decoding GB2312 or GBK bytes with a
 * GB18030 decoder is correct; the reverse is not.
 */
internal fun chineseLegacyCharset(): Charset? {
    for (name in arrayOf("GB18030", "GBK", "GB2312")) {
        charsetOrNull(name)?.let { return it }
    }
    return null
}

/**
 * Whether [names] read as GBK text: at least half of their two-byte characters lie where
 * GB 2312 keeps its symbols and hanzi, a lead byte of A1-A9 or B0-F7 with a trail byte of
 * A1-FE.
 */
internal fun looksLikeGbk(names: List<ByteArray>): Boolean {
    var pairs = 0
    var gb2312 = 0
    for (name in names) {
        var i = 0
        while (i < name.size) {
            val lead = name[i].toInt() and 0xFF
            if (lead < 0x80 || i + 1 == name.size) {
                i++
                continue
            }
            val trail = name[i + 1].toInt() and 0xFF
            pairs++
            if ((lead in 0xA1..0xA9 || lead in 0xB0..0xF7) && trail in 0xA1..0xFE) gb2312++
            i += 2
        }
    }
    return pairs > 0 && gb2312 * 2 >= pairs
}

internal fun charsetOrNull(name: String): Charset? = try {
    if (Charset.isSupported(name)) Charset.forName(name) else null
} catch (_: Exception) {
    null
}

private class Utf8Stats(val validMultibyte: Int, val invalid: Int)

private class ChineseScore(
    val pairs: Int,
    val fourByte: Int,
    val gbkOnlyPairs: Int,
    val gb2312Pairs: Int,
    val bad: Int,
) {
    val good: Int get() = pairs + fourByte
    val looksLikeChinese: Boolean get() = good >= 1 && good >= bad * 5
    val label: String
        get() = when {
            fourByte > 0 && gbkOnlyPairs == 0 && gb2312Pairs == 0 -> "GB18030"
            gbkOnlyPairs > 0 -> "GBK"
            else -> "GB2312"
        }
}

private fun isUtf8Continuation(b: Byte) = (b.toInt() and 0xC0) == 0x80

/**
 * Valid UTF-8 sequences vs bytes that cannot start or continue one. An incomplete sequence at
 * the end of the sample is not invalid: the file may continue past the probe.
 */
private fun utf8Stats(buf: ByteArray, length: Int): Utf8Stats {
    var i = 0
    var validMb = 0
    var invalid = 0
    while (i < length) {
        val lead = buf[i].toInt() and 0xFF
        when {
            lead <= 0x7F -> i++
            lead in 0xC2..0xDF -> {
                if (i + 1 >= length) break
                if (isUtf8Continuation(buf[i + 1])) {
                    validMb++
                    i += 2
                } else {
                    invalid++
                    i++
                }
            }
            lead in 0xE0..0xEF -> {
                if (i + 2 >= length) break
                if (isUtf8Continuation(buf[i + 1]) && isUtf8Continuation(buf[i + 2])) {
                    validMb++
                    i += 3
                } else {
                    invalid++
                    i++
                }
            }
            lead in 0xF0..0xF4 -> {
                if (i + 3 >= length) break
                if (isUtf8Continuation(buf[i + 1]) &&
                    isUtf8Continuation(buf[i + 2]) &&
                    isUtf8Continuation(buf[i + 3])
                ) {
                    validMb++
                    i += 4
                } else {
                    invalid++
                    i++
                }
            }
            else -> {
                invalid++
                i++
            }
        }
    }
    return Utf8Stats(validMb, invalid)
}

/**
 * GB18030 family: ASCII, 2-byte GBK (lead 0x81–0xFE, trail 0x40–0x7E / 0x80–0xFE), or 4-byte
 * GB18030 (second and fourth bytes 0x30–0x39). Isolated high bytes count against the score.
 */
private fun chineseScore(buf: ByteArray, length: Int): ChineseScore {
    var i = 0
    var pairs = 0
    var four = 0
    var bad = 0
    var gb2312 = 0
    var gbkOnly = 0
    while (i < length) {
        val b = buf[i].toInt() and 0xFF
        if (b <= 0x7F) {
            i++
            continue
        }
        if (b < 0x81) {
            bad++
            i++
            continue
        }
        if (i + 1 >= length) break
        val c = buf[i + 1].toInt() and 0xFF
        if (c in 0x30..0x39) {
            if (i + 3 >= length) break
            val d = buf[i + 2].toInt() and 0xFF
            val e = buf[i + 3].toInt() and 0xFF
            if (d in 0x81..0xFE && e in 0x30..0x39) {
                four++
                i += 4
            } else {
                bad++
                i++
            }
            continue
        }
        if (c in 0x40..0x7E || c in 0x80..0xFE) {
            pairs++
            if (b in 0xA1..0xFE && c in 0xA1..0xFE) gb2312++ else gbkOnly++
            i += 2
            continue
        }
        bad++
        i++
    }
    return ChineseScore(pairs, four, gbkOnly, gb2312, bad)
}
