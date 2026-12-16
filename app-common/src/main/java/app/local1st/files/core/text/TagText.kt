package app.local1st.files.core.text

import android.content.res.Resources
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Locale

/** The app's language first, then the device's, for guessing what a legacy text was written in. */
internal fun readerLocales(): List<Locale> {
    val device = Resources.getSystem().configuration.locales
    return listOf(Locale.getDefault()) + (0 until device.size()).map { device[it] }
}

/**
 * The text of tags, such as a song's title and artist or a photographer's name, all from one file.
 *
 * A tag says what it is and often not what it is written in, or says it wrongly: Exif calls its
 * text ASCII and ID3 calls it Latin-1, and in either there can be whatever code page the writer's
 * computer used. The tags are read together, in UTF-8 if all of them are that. Those that look
 * Western are read in the code page of the reader's language if that has Latin letters, and
 * otherwise in Windows-1252; the others in the first that fits of the code pages of the reader's
 * languages ([locales], see [legacyEncodingHints]), GBK and Windows-1252.
 */
internal fun decodeTags(tags: List<ByteArray>, locales: List<Locale>): List<String> {
    strictly(tags, Charsets.UTF_8)?.let { return it }
    val own = legacyEncodingHints(locales)
    val order = if (looksWestern(tags)) {
        own.filter { it in latinPages }
    } else {
        // Western European and Turkish last: they would read anything, and this is hardly theirs.
        val (unlikely, likely) = own.partition { it in westernPages }
        likely + listOfNotNull(chineseLegacyCharset().takeIf { looksLikeGbk(tags) }) + unlikely
    }
    for (charset in order) strictly(tags, charset)?.let { return it }
    val western = charsetOrNull("windows-1252") ?: Charsets.ISO_8859_1
    return tags.map { String(it, western) }
}

private val westernPages: Set<Charset> by lazy { charsets("windows-1252", "windows-1254") }

/** Code pages of languages in Latin letters. */
private val latinPages: Set<Charset> by lazy {
    westernPages + charsets("windows-1250", "windows-1257", "windows-1258")
}

private fun charsets(vararg names: String): Set<Charset> = names.mapNotNullTo(HashSet()) { charsetOrNull(it) }

/**
 * Whether the bytes above ASCII are accented letters. Names are too short for the checks that a
 * text file goes through, so this goes by where such bytes are: an accented letter has plain ones
 * beside it ("Björk"), now and then with a second one between ("Größe"), while in other scripts a
 * word is nothing but such bytes.
 */
internal fun looksWestern(tags: List<ByteArray>): Boolean {
    var accents = 0
    var pairs = 0
    var alone = 0
    for (tag in tags) {
        var i = 0
        while (i < tag.size) {
            if (tag[i] >= 0) {
                i++
                continue
            }
            var start = i
            while (i < tag.size && tag[i] < 0) i++
            var end = i
            while (start < end && tag[start].isWesternMark()) start++
            while (start < end && tag[end - 1].isWesternMark()) end--
            val length = end - start
            when {
                length == 0 || (length == 1 && tag[start].isWesternSymbol()) -> Unit
                length > 2 -> return false
                !tag.isLetterAt(start - 1) && !tag.isLetterAt(end) -> if (length == 2) pairs++ else alone++
                tag[start].isWesternLetter() && tag[end - 1].isWesternLetter() -> accents++
                // "«Voilà»" ends in one of each.
                tag[start].isWesternLetter() && tag[end - 1].isWesternSymbol() -> accents++
                tag[start].isWesternSymbol() && tag[end - 1].isWesternLetter() -> accents++
                // Nobody has a ³ or a ¼ in the middle of a word.
                else -> return false
            }
        }
    }
    // A letter that is a word of its own can be French as well as Russian.
    return if (accents == 0) pairs == 0 && alone == 0 else accents >= pairs
}

private fun ByteArray.isLetterAt(i: Int): Boolean =
    i in indices && this[i].toInt().toChar().let { it in 'a'..'z' || it in 'A'..'Z' }

/** The dots, quotes and dashes of Windows-1252, which stand between and around words. */
private fun Byte.isWesternMark(): Boolean = (toInt() and 0xFF).let { it == 0x85 || it in 0x91..0x97 }

/** €, ™, ¡, £, ©, ª, «, ®, °, ´, ·, º, », ¿ and the space that does not break. */
private fun Byte.isWesternSymbol(): Boolean = (toInt() and 0xFF) in WESTERN_SYMBOLS

private val WESTERN_SYMBOLS =
    setOf(0x80, 0x99, 0xA0, 0xA1, 0xA3, 0xA9, 0xAA, 0xAB, 0xAE, 0xB0, 0xB4, 0xB7, 0xBA, 0xBB, 0xBF)

/** An accented letter, or one of Š, Œ, Ž, š, œ, ž and Ÿ. */
private fun Byte.isWesternLetter(): Boolean =
    (toInt() and 0xFF).let { (it >= 0xC0 && it != 0xD7 && it != 0xF7) || it in WESTERN_EXTRAS }

private val WESTERN_EXTRAS = setOf(0x8A, 0x8C, 0x8E, 0x9A, 0x9C, 0x9E, 0x9F)

private fun strictly(tags: List<ByteArray>, charset: Charset): List<String>? {
    // Decoders report what they cannot read unless told not to.
    val decoder = charset.newDecoder()
    return tags.map { tag ->
        try {
            decoder.decode(ByteBuffer.wrap(tag)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
    }
}
