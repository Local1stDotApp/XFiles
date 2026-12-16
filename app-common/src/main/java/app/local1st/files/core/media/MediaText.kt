package app.local1st.files.core.media

import app.local1st.files.core.text.decodeTags
import app.local1st.files.core.text.looksWestern
import app.local1st.files.core.text.readerLocales
import app.local1st.files.core.util.Format
import java.time.DateTimeException
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** The text of one Exif tag up to its end mark, or null when there is nothing to read in it. */
internal fun tagText(raw: ByteArray, locales: List<Locale> = readerLocales()): String? {
    val end = raw.indexOf(0).let { if (it < 0) raw.size else it }
    val text = decodeTags(listOf(raw.copyOf(end)), locales).single().trim().take(MAX_TAG_CHARS)
    // "----" is what a Sony says of a lens that does not talk to it.
    return text.takeIf { it.any(Char::isLetterOrDigit) }
}

/** Image generators keep whole prompts in a description. */
private const val MAX_TAG_CHARS = 1000

/**
 * ID3 text that says it is Latin-1 has been read as that, one letter to a byte, which is easily
 * taken back: see [decodeTags] for what it can be instead. Text with letters that Latin-1 does
 * not have came in a Unicode that names itself. A Western name can have come in that, too, so
 * what looks like one keeps its letters, whatever the code page of the reader's language.
 */
internal fun latin1Mended(tags: List<String>, locales: List<Locale> = readerLocales()): List<String> {
    val doubtful = tags.indices.filter { i -> tags[i].any { it >= '\u0080' } && tags[i].all { it <= '\u00FF' } }
    if (doubtful.isEmpty()) return tags
    val raw = doubtful.map { tags[it].toByteArray(Charsets.ISO_8859_1) }
    val read = decodeTags(raw, if (looksWestern(raw)) emptyList() else locales)
    return tags.mapIndexed { i, tag -> doubtful.indexOf(i).let { if (it < 0) tag else read[it].trim() } }
}

/**
 * A time as a camera writes it, on its own clock: "2026:12:01 14:03:22" in a picture,
 * "2026-12-01T14:03:22+0800" in a film. Null for the zeros of a camera whose clock was never set.
 */
internal fun clockTime(text: String): LocalDateTime? {
    val parts = CLOCK_TIME.find(text)?.groupValues?.drop(1)?.map(String::toInt) ?: return null
    if (parts[0] == 0) return null
    return try {
        LocalDateTime.of(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5])
    } catch (_: DateTimeException) {
        null
    }
}

private val CLOCK_TIME = Regex("""^\s*(\d{4})\D(\d{2})\D(\d{2})\D(\d{2})\D(\d{2})\D(\d{2})""")

/** "Canon EOS R6" for Canon and Canon EOS R6, "Google Pixel 10 Pro" for Google and Pixel 10 Pro. */
internal fun deviceName(make: String?, model: String?): String? {
    if (model == null) return make
    if (make == null) return model
    val brand = make.substringBefore(' ')
    return if (model.startsWith(brand, ignoreCase = true)) model else "$make $model"
}

/** The short name of a colour space that Android names after its standard; null when it only knows that there is one. */
internal fun colorSpaceName(name: String): String? = when {
    name.startsWith("sRGB") -> "sRGB"
    name.startsWith("Rec. ITU-R BT.2020") -> "BT.2020"
    name.startsWith("Rec. ITU-R BT.709") -> "BT.709"
    name.startsWith("ROMM RGB") -> "ProPhoto RGB"
    name.isBlank() || name == "Unknown" -> null
    else -> name
}

/** Null for what cannot be a place, and for the zeros that stand in for one that was taken out. */
internal fun geoPoint(latitude: Double, longitude: Double, altitudeMeters: Double?): GeoPoint? {
    if (!(abs(latitude) <= 90.0 && abs(longitude) <= 180.0)) return null
    if (latitude == 0.0 && longitude == 0.0) return null
    return GeoPoint(latitude, longitude, altitudeMeters)
}

/** ISO 6709 as phones write it into films: "+31.2304+121.4737+010.000/". */
internal fun geoPoint(iso6709: String): GeoPoint? {
    val (latitude, longitude, altitude) = ISO_6709.find(iso6709)?.destructured ?: return null
    return geoPoint(latitude.toDouble(), longitude.toDouble(), altitude.toDoubleOrNull())
}

private val ISO_6709 = Regex("""^([+-]\d{1,2}(?:\.\d+)?)([+-]\d{1,3}(?:\.\d+)?)([+-]\d+(?:\.\d+)?)?""")

/** As map apps take it, so with points and Western digits whatever the language. */
internal fun GeoPoint.text(): String = String.format(Locale.ROOT, "%.5f, %.5f", latitude, longitude)

/**
 * What the file is, by its name ([named]), unless it holds another kind of picture ([found]): a
 * picture saved off the web is often called .jpg and is a WebP.
 */
internal fun actualImageType(named: String?, found: String?): String? = when {
    found == null || named == null -> named ?: found
    found !in setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/avif", "image/heif") -> named
    found == "image/jpeg" && named in setOf("image/jpg", "image/pjpeg") -> named
    found == "image/png" && named == "image/apng" -> named
    found == "image/heif" && named.startsWith("image/hei") -> named
    else -> found
}

/** "1/120 s", or "2.5 s" for what is not a fraction of a second on any camera's dial. */
internal fun exposureTime(seconds: Double): String {
    val perSecond = 1 / seconds
    val fraction = perSecond.roundToInt()
    val isFraction = perSecond >= 4 || (fraction >= 2 && abs(perSecond - fraction) < 0.05)
    return if (isFraction) "1/$fraction s" else "${Format.number(seconds, 1)} s"
}

/** "+0.3 EV", with the minus that belongs with the plus. */
internal fun exposureBias(stops: Double): String {
    val tenths = (stops * 10).roundToInt()
    val sign = if (tenths > 0) "+" else if (tenths < 0) "−" else ""
    return "$sign${Format.number(abs(tenths) / 10.0, 1)} EV"
}

/** "12 MP", or null for a picture too small to be told by that. */
internal fun megapixels(width: Int, height: Int): String? {
    val millions = width.toLong() * height / 1e6
    if (millions < 0.1) return null
    return "${Format.number(millions, if (millions < 10) 1 else 0)} MP"
}

/**
 * Pictures a second, from when the first ones of a film show, in whatever order they are in the
 * file ([micros]). Null for too few. Some files keep whole milliseconds, which makes 29.98 of 30.
 */
internal fun frameRate(micros: List<Long>): Double? {
    // The last in the file are not the last to show, and some of those between are yet to come.
    val shown = micros.sorted().dropLast(minOf(FRAMES_OUT_OF_ORDER, micros.size / 4)).distinct()
    if (shown.size < 5) return null
    val measured = (shown.size - 1) * 1e6 / (shown.last() - shown.first())
    return USUAL_FRAME_RATES.minBy { abs(it - measured) }.takeIf { abs(it - measured) / it < 0.012 } ?: measured
}

private const val FRAMES_OUT_OF_ORDER = 8
private val USUAL_FRAME_RATES =
    listOf(15.0, 24000 / 1001.0, 24.0, 25.0, 30000 / 1001.0, 30.0, 48.0, 50.0, 60000 / 1001.0, 60.0, 90.0, 120.0, 240.0)

/** "8.2 Mbps" or "320 kbps": of a thousand bits each, as everywhere. */
internal fun bitRate(bitsPerSecond: Long): String = when {
    bitsPerSecond >= 1_000_000 -> "${Format.number(bitsPerSecond / 1e6, 1)} Mbps"
    else -> "${Format.number(bitsPerSecond / 1e3, 0)} kbps"
}

/** The name people know a codec by. [mime] is Media3's, [codecs] the file's own code for the exact kind. */
internal fun codecName(mime: String, codecs: String?): String = when (mime) {
    "video/avc" -> "H.264"
    "video/hevc", "video/mv-hevc" -> "H.265"
    "video/vvc" -> "H.266"
    "video/av01" -> "AV1"
    "video/x-vnd.on2.vp8" -> "VP8"
    "video/x-vnd.on2.vp9" -> "VP9"
    "video/dolby-vision" -> "Dolby Vision"
    "video/mp4v-es" -> "MPEG-4"
    "video/mpeg2" -> "MPEG-2"
    "video/mpeg" -> "MPEG-1"
    "video/3gpp" -> "H.263"
    "video/mjpeg" -> "MJPEG"
    "video/divx" -> "DivX"
    "video/wvc1" -> "VC-1"
    "audio/mp4a-latm" -> when (codecs?.substringAfterLast('.')) {
        "5" -> "HE-AAC"
        "29" -> "HE-AAC v2"
        "42" -> "xHE-AAC"
        else -> "AAC"
    }
    "audio/mpeg" -> "MP3"
    "audio/mpeg-L2" -> "MP2"
    "audio/mpeg-L1" -> "MP1"
    "audio/flac" -> "FLAC"
    "audio/alac" -> "ALAC"
    "audio/opus" -> "Opus"
    "audio/vorbis" -> "Vorbis"
    "audio/raw" -> "PCM"
    "audio/ac3" -> "Dolby Digital"
    "audio/eac3" -> "Dolby Digital Plus"
    "audio/eac3-joc" -> "Dolby Atmos"
    "audio/ac4" -> "Dolby AC-4"
    "audio/true-hd" -> "Dolby TrueHD"
    "audio/vnd.dts" -> "DTS"
    "audio/vnd.dts.hd" -> "DTS-HD"
    "audio/vnd.dts.hd;profile=lbr" -> "DTS Express"
    "audio/vnd.dts.uhd;profile=p2" -> "DTS:X"
    "audio/3gpp", "audio/amr" -> "AMR"
    "audio/amr-wb" -> "AMR-WB"
    "audio/g711-alaw" -> "G.711 A-law"
    "audio/g711-mlaw" -> "G.711 μ-law"
    else -> mime.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
}
