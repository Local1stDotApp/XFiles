package app.local1st.files.ui.dialogs

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.media.AudioTrack
import app.local1st.files.core.media.AvInfo
import app.local1st.files.core.media.GeoPoint
import app.local1st.files.core.media.ImageInfo
import app.local1st.files.core.media.VideoTrack
import app.local1st.files.core.media.bitRate
import app.local1st.files.core.media.exposureBias
import app.local1st.files.core.media.exposureTime
import app.local1st.files.core.media.megapixels
import app.local1st.files.core.media.readAvInfo
import app.local1st.files.core.media.readImageInfo
import app.local1st.files.core.media.text
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.core.util.Format
import app.local1st.files.core.util.IntentUtils
import app.local1st.files.ui.viewer.formatPlayTime
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What a picture, a film or a song says about itself, while it is read and after. */
@Stable
internal class MediaInfoState {
    var reading by mutableStateOf(true)
    var image by mutableStateOf<ImageInfo?>(null)
    var av by mutableStateOf<AvInfo?>(null)
}

/** Reads [entry] from here on, or null for a file that is none of these. */
@Composable
internal fun rememberMediaInfo(entry: XEntry): MediaInfoState? {
    val category = remember(entry.id) {
        if (entry.kind == EntryKind.FILE) FileTypes.categoryOf(entry.name, entry.mime) else null
    }
    if (category != FileCategory.IMAGE && category != FileCategory.VIDEO && category != FileCategory.AUDIO) return null
    val context = LocalContext.current
    val state = remember(entry.id) { MediaInfoState() }
    LaunchedEffect(state) {
        try {
            withContext(Dispatchers.IO) {
                if (category == FileCategory.IMAGE) {
                    state.image = readImageInfo(context, entry) { ensureActive() }
                } else {
                    state.av = readAvInfo(context, entry) { ensureActive() }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unreadable, or not what its name says: the rest of the details stand without it.
        }
        state.reading = false
    }
    return state
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MediaLines(entry: XEntry, state: MediaInfoState) {
    if (state.reading) {
        // Mostly over before it shows; from a server it takes a moment.
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            delay(SPINNER_DELAY_MILLIS)
            slow = true
        }
        if (slow) LoadingIndicator(Modifier.padding(top = 12.dp).size(20.dp))
        return
    }
    state.image?.let { ImageLines(entry, it) }
    state.av?.let { AvLines(entry, it) }
}

private const val SPINNER_DELAY_MILLIS = 300L
private const val AND = " · "

@Composable
private fun Gap() = Spacer(Modifier.height(12.dp))

/**
 * One line of the details, such as "Size: 3 MB", with what it says brighter than what it says it
 * of: there can be twenty of them, to be read down their values. [onClick] makes a link of that.
 */
@Composable
internal fun DetailLine(
    @StringRes line: Int,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) = LitLine(line, inItsOwnDirection(value), modifier, onClick)

/** A line of several facts, broken only between two of them; none of them known, no line. */
@Composable
private fun FactsLine(@StringRes line: Int, vararg facts: String?) {
    val known = facts.filterNotNull()
    when (known.size) {
        0 -> return
        1 -> DetailLine(line, known.single())
        else -> LitLine(line, known.map { inItsOwnDirection(it.replace(' ', '\u00A0')) }.joinToString(AND))
    }
}

/** Numbers, units and names in Latin letters keep their order in a line that runs the other way. */
@Composable
private fun inItsOwnDirection(text: String): String =
    if (LocalLayoutDirection.current == LayoutDirection.Rtl) "\u2068$text\u2069" else text

@Composable
private fun LitLine(
    @StringRes line: Int,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Text(detailText(stringResource(line, value), value, onClick), modifier)
}

@Composable
private fun detailText(whole: String, value: String, onClick: (() -> Unit)?): AnnotatedString {
    val start = whole.lastIndexOf(value)
    val bright = SpanStyle(color = MaterialTheme.colorScheme.onSurface)
    val link = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    return buildAnnotatedString {
        append(whole)
        if (start < 0 || value.isEmpty()) return@buildAnnotatedString
        if (onClick == null) {
            addStyle(bright, start, start + value.length)
        } else {
            addLink(LinkAnnotation.Clickable("open", TextLinkStyles(link)) { onClick() }, start, start + value.length)
        }
    }
}

/** A line that is whole in itself, such as "Flash: fired", lit up as the others are. */
@Composable
private fun WholeLine(@StringRes line: Int) {
    val whole = stringResource(line)
    Text(detailText(whole, whole.substring(whole.indexOfFirst { it == ':' || it == '：' } + 1), onClick = null))
}

private fun size(width: Int?, height: Int?): String? =
    if (width == null || height == null) null
    else "${Format.number(width.toDouble(), 0)} × ${Format.number(height.toDouble(), 0)}"

@Composable
private fun ImageLines(entry: XEntry, info: ImageInfo) {
    FactsLine(
        R.string.media_dimensions,
        size(info.width, info.height),
        if (info.width != null && info.height != null) megapixels(info.width, info.height) else null,
        info.dpi?.let { "$it dpi" },
    )
    FactsLine(
        R.string.media_color,
        info.colorSpace,
        info.bitsPerPixel?.let { stringResource(R.string.media_bits, it) },
    )

    val shot = listOf(
        info.taken, info.camera, info.lens, info.exposureSeconds, info.fNumber, info.iso, info.focalLength,
        info.place, info.software, info.author, info.copyright, info.description,
    )
    if (shot.all { it == null }) return
    Gap()
    FactsLine(R.string.media_taken, info.taken?.let(Format::dateTime))
    FactsLine(R.string.media_camera, info.camera)
    FactsLine(R.string.media_lens, info.lens)
    FactsLine(
        R.string.media_exposure,
        info.exposureSeconds?.let(::exposureTime),
        info.fNumber?.let { "f/${Format.number(it, 2)}" },
        info.iso?.let { "ISO $it" },
        info.exposureBias?.let(::exposureBias),
    )
    FactsLine(
        R.string.media_focal_length,
        info.focalLength?.let { "${Format.number(it, 2)} mm" },
        info.focalLength35?.let { stringResource(R.string.media_focal_length_35mm, "$it mm") },
    )
    info.flashFired?.let { WholeLine(if (it) R.string.media_flash_fired else R.string.media_flash_off) }
    info.autoWhiteBalance?.let {
        WholeLine(if (it) R.string.media_white_balance_auto else R.string.media_white_balance_manual)
    }
    PlaceLines(entry, info.place)
    FactsLine(R.string.media_software, info.software)
    FactsLine(R.string.media_author, info.author)
    FactsLine(R.string.media_copyright, info.copyright)
    FactsLine(R.string.media_description, info.description)
}

@Composable
private fun PlaceLines(entry: XEntry, place: GeoPoint?) {
    if (place == null) return
    val context = LocalContext.current
    val cannotOpen = stringResource(R.string.no_app_can_open, place.text())
    DetailLine(R.string.media_gps, place.text(), Modifier.testTag("xfiles_details_place")) {
        openMap(context, entry, place, cannotOpen)
    }
    place.altitudeMeters?.let { DetailLine(R.string.media_altitude, "${Format.number(it, 0)} m") }
}

private fun openMap(context: Context, entry: XEntry, place: GeoPoint, cannotOpen: String) {
    if (!IntentUtils.openMap(context, place.latitude, place.longitude, entry.name)) {
        Toast.makeText(context, cannotOpen, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun AvLines(entry: XEntry, info: AvInfo) {
    val playTime = info.durationMillis?.let(::formatPlayTime)
    // Of the whole file, for where its tracks do not say it themselves.
    val overall = info.durationMillis?.takeIf { it > 0 && entry.size > 0 }?.let { entry.size * 8000 / it }
    val alone = info.audios.size == 1
    val film = info.videos.firstOrNull()
    FactsLine(R.string.media_duration, playTime)
    if (film != null) FactsLine(R.string.media_dimensions, size(film.width, film.height))
    info.videos.forEach { VideoLine(it) }
    info.audios.forEach { AudioLine(it, fileRate = overall.takeIf { film == null && alone }, alone) }
    if (info.subtitles.isNotEmpty()) {
        val names = info.subtitles.filter { it.isNotEmpty() }.map(::languageName).distinct()
        FactsLine(R.string.media_subtitles, *names.ifEmpty { listOf(Format.count(info.subtitles.size)) }.toTypedArray())
    }
    if (film != null && film.bitRate == null) FactsLine(R.string.media_bit_rate, overall?.let(::bitRate))

    if (!info.isTagged && info.created == null && info.camera == null && info.place == null && info.software == null) return
    Gap()
    TagLines(info)
    FactsLine(R.string.media_created, info.created?.let(Format::dateTime))
    FactsLine(R.string.media_camera, info.camera)
    PlaceLines(entry, info.place)
    FactsLine(R.string.media_software, info.software)
}

@Composable
private fun VideoLine(track: VideoTrack) = FactsLine(
    R.string.media_video,
    track.codec,
    track.framesPerSecond?.let { "${Format.number(it, 2)} fps" },
    track.bitRate?.let(::bitRate),
    track.hdr,
)

/** [alone] leaves out a language that there is nothing to tell apart by. */
@Composable
private fun AudioLine(track: AudioTrack, fileRate: Long?, alone: Boolean) = FactsLine(
    R.string.media_audio,
    track.language?.takeIf { !alone }?.let(::languageName),
    track.codec,
    (track.bitRate ?: fileRate)?.let(::bitRate),
    track.sampleRate?.let { "${Format.number(it / 1000.0, 1)} kHz" },
    track.bits?.let { stringResource(R.string.media_bits, it) },
    when (val count = track.channels) {
        null -> null
        1 -> stringResource(R.string.media_mono)
        2 -> stringResource(R.string.media_stereo)
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count ch"
    },
)

/** Whether somebody wrote down what this is. */
private val AvInfo.isTagged: Boolean
    get() = listOf(title, artist, album, albumArtist, track, year, genre, composer).any { it != null }

@Composable
private fun TagLines(info: AvInfo) {
    FactsLine(R.string.media_title, info.title)
    FactsLine(R.string.media_artist, info.artist)
    FactsLine(R.string.media_album, info.album)
    FactsLine(R.string.media_album_artist, info.albumArtist?.takeIf { it != info.artist })
    FactsLine(R.string.media_track, info.track?.let { numberOf(it, info.trackCount) })
    // The only disc is none to speak of.
    FactsLine(
        R.string.media_disc,
        info.disc?.takeIf { it > 1 || (info.discCount ?: 1) > 1 }?.let { numberOf(it, info.discCount) },
    )
    FactsLine(R.string.media_year, info.year?.let { Format.number(it.toDouble(), 0) })
    FactsLine(R.string.media_genre, info.genre)
    FactsLine(R.string.media_composer, info.composer)
}

private fun numberOf(number: Int, count: Int?): String = if (count == null || count < number) "$number" else "$number / $count"

private fun languageName(tag: String): String = Locale.forLanguageTag(tag).displayName.ifEmpty { tag }
