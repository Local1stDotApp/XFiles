package app.local1st.files.core.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.metadata.id3.Id3Frame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.fileChannel
import app.local1st.files.core.fs.mayNeedNetwork
import app.local1st.files.core.fs.openEntry
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/** What a film or a song says about itself. A field is null where the file says nothing that makes sense. */
internal data class AvInfo(
    val durationMillis: Long? = null,
    val videos: List<VideoTrack> = emptyList(),
    val audios: List<AudioTrack> = emptyList(),
    /** Their languages as BCP 47 tags, with an empty one for a track that does not say. */
    val subtitles: List<String> = emptyList(),
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null,
    val composer: String? = null,
    val year: Int? = null,
    val track: Int? = null,
    val trackCount: Int? = null,
    val disc: Int? = null,
    val discCount: Int? = null,
    /** When the film was shot or the file put together, on a clock of the place or else of this device. */
    val created: LocalDateTime? = null,
    val camera: String? = null,
    val software: String? = null,
    val place: GeoPoint? = null,
)

internal data class VideoTrack(
    val codec: String?,
    /** As the film shows, turned the way the camera was held. */
    val width: Int?,
    val height: Int?,
    val framesPerSecond: Double?,
    val bitRate: Long?,
    /** "HDR10" or "HLG", or null for a film of ordinary brightness. */
    val hdr: String?,
)

internal data class AudioTrack(
    val codec: String?,
    val language: String?,
    val sampleRate: Int?,
    val channels: Int?,
    /** Of one sample, where the codec keeps all of it. */
    val bits: Int?,
    val bitRate: Long?,
)

/**
 * How much is read of a film at most: from a server, and on this device. The tracks are known long
 * before, unless they are listed behind all of the pictures in a file that can only be read on
 * from its start, or one is announced that never comes.
 */
private const val NETWORK_BYTES = 4L * 1024 * 1024
private const val LOCAL_BYTES = 64L * 1024 * 1024

/** How many pictures of a film are timed that does not say how many there are in a second, and in how much of it. */
private const val TIMED_FRAMES = 100
private const val TIMED_BYTES = 16L * 1024 * 1024

/**
 * Reads what [entry] says about itself with the player's own readers, so it knows of every format
 * that the player does. They stop as soon as the tracks are known; nothing is decoded. [alive]
 * throws once nobody waits for it. Null when this is none of the formats.
 */
@OptIn(UnstableApi::class)
@Throws(IOException::class)
internal fun readAvInfo(context: Context, entry: XEntry, alive: () -> Unit): AvInfo? {
    val far = entry.mayNeedNetwork()
    return AnyPlace({ openEntry(context, entry) }, if (far) NETWORK_BYTES else LOCAL_BYTES, alive).use { source ->
        val length = entry.size.takeIf { it >= 0 } ?: source.length ?: C.LENGTH_UNSET.toLong()
        var found = TracksFound()
        try {
            found.readWith(source, length, entry.name, timing = source.isFile && !far)
            if (found.missesOne) {
                source.seek(0L)
                found = TracksFound().apply { readWith(source, length, entry.name, timing = false, thorough = true) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: TooFar) {
            // What came before it holds, here and below.
        } catch (e: IOException) {
            if (found.formats.isEmpty()) throw e
        } catch (e: RuntimeException) {
            // A file that contradicts itself trips the readers up in many ways.
            if (found.formats.isEmpty()) throw IOException(e)
        } catch (e: OutOfMemoryError) {
            // It says that something in it is gigabytes long.
            if (found.formats.isEmpty()) throw IOException(e)
        }
        if (found.formats.isEmpty()) null else avInfo(found.formats, found.durationMicros)
    }
}

/** [AnyPlace] has read as much as it may. */
private class TooFar : IOException()

/**
 * The bytes of a file from any place in it, [limit] of them altogether. What [open] gives may only
 * read on, and then the way to another place is read as well.
 */
@OptIn(UnstableApi::class)
private class AnyPlace(
    private val open: () -> InputStream,
    limit: Long,
    private val alive: () -> Unit,
) : DataReader, Closeable {
    private var source = open()
    private val file = source.fileChannel()
    private var left = limit

    var position = 0L
        private set

    /** How much has been read so far. */
    var taken = 0L
        private set

    /** Whether it is all there to go from one place to another. */
    val isFile: Boolean get() = file != null

    val length: Long? get() = file?.let { runCatching { it.size() }.getOrNull() }?.takeIf { it > 0 }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        alive()
        if (left <= 0L) throw TooFar()
        val read = source.read(buffer, offset, minOf(length.toLong(), left).toInt())
        if (read < 0) return C.RESULT_END_OF_INPUT
        position += read
        taken += read
        left -= read
        return read
    }

    fun seek(place: Long) {
        if (file != null) {
            file.position(place)
            position = place
            return
        }
        if (place < position) {
            source.close()
            source = open()
            position = 0L
        }
        if (place - position > left) throw TooFar()
        val skipped = ByteArray(32 * 1024)
        while (position < place) {
            if (read(skipped, 0, minOf(skipped.size.toLong(), place - position).toInt()) < 0) throw EOFException()
        }
    }

    override fun close() = source.close()
}

/** Takes down the tracks that a reader finds in a file, and lets what is in them go by. */
@OptIn(UnstableApi::class)
private class TracksFound : ExtractorOutput {
    private class Track : TrackOutput by DiscardingTrackOutput() {
        private var said: Format? = null
        private val shown = ArrayList<Long>()

        val known: Boolean get() = said != null

        /** Whether a film does not say how many pictures a second it has, and too few were seen to tell. */
        val untimed: Boolean
            get() = said.let { it != null && MimeTypes.isVideo(it.sampleMimeType) && it.frameRate <= 0f } &&
                shown.size < TIMED_FRAMES

        val format: Format?
            get() = said?.let { format ->
                if (format.frameRate > 0f || !MimeTypes.isVideo(format.sampleMimeType)) return format
                frameRate(shown)?.let { format.buildUpon().setFrameRate(it.toFloat()).build() } ?: format
            }

        override fun format(format: Format) {
            said = format
        }

        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: TrackOutput.CryptoData?) {
            if (shown.size < TIMED_FRAMES) shown += timeUs
        }
    }

    private val tracks = LinkedHashMap<Int, Track>()
    private var allKnown = false
    private var seekMap: SeekMap? = null

    val formats: List<Format> get() = tracks.values.mapNotNull { it.format }

    val durationMicros: Long? get() = seekMap?.durationUs?.takeIf { it != C.TIME_UNSET && it > 0L }

    private val complete: Boolean
        get() = allKnown && seekMap != null && tracks.values.all { it.known }

    private val timed: Boolean get() = tracks.values.none { it.untimed }

    /** Whether an MP4 file has a track of which the list does not say what kind it is. */
    var missesOne = false
        private set

    override fun track(id: Int, type: Int): TrackOutput = tracks.getOrPut(id) { Track() }

    override fun endTracks() {
        allKnown = true
    }

    override fun seekMap(seekMap: SeekMap) {
        this.seekMap = seekMap
    }

    /**
     * [timing]: reads a little into a film that does not say how many pictures a second it has.
     * [thorough]: takes the long way through an MP4 file, which tells one kind of MPEG audio from
     * another.
     */
    fun readWith(source: AnyPlace, length: Long, name: String, timing: Boolean, thorough: Boolean = false) {
        var input = DefaultExtractorInput(source, 0L, length)
        val reader = readerFor(input, name, thorough) ?: return
        try {
            reader.init(this)
            reader.seek(0L, 0L)
            val jump = PositionHolder()
            var enough = Long.MAX_VALUE
            fun done(): Boolean {
                if (!complete) return false
                if (timed || !timing) return true
                if (enough == Long.MAX_VALUE) enough = source.taken + TIMED_BYTES
                return source.taken >= enough
            }
            while (!done()) {
                var result = Extractor.RESULT_CONTINUE
                while (result == Extractor.RESULT_CONTINUE && !done()) result = reader.read(input, jump)
                // It may know all there is to know and still ask for the next thing, behind the pictures.
                if (result != Extractor.RESULT_SEEK || done()) break
                source.seek(jump.position)
                input = DefaultExtractorInput(source, jump.position, length)
            }
            missesOne = allKnown && reader is Mp4Extractor && tracks.values.any { !it.known }
        } finally {
            reader.release()
        }
    }

    private fun readerFor(input: DefaultExtractorInput, name: String, thorough: Boolean): Extractor? =
        DefaultExtractorsFactory()
            // For the tracks alone, the place of every picture in the file does not matter.
            .setMp4ExtractorFlags(if (thorough) 0 else Mp4Extractor.FLAG_OMIT_TRACK_SAMPLE_TABLE)
            .setMatroskaExtractorFlags(MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
            .setDisableArtworkMetadata(true)
            // Else a file of bare AAC or AMR frames has no duration.
            .setConstantBitrateSeekingEnabled(true)
            // The name says which to try first.
            .createExtractors(Uri.Builder().path(name).build(), emptyMap())
            .firstOrNull { reader ->
                try {
                    reader.sniff(input)
                } catch (_: EOFException) {
                    false
                } finally {
                    input.resetPeekPosition()
                }
            }
}

@OptIn(UnstableApi::class)
private fun avInfo(formats: List<Format>, durationMicros: Long?): AvInfo {
    val entries = formats.mapNotNull(Format::metadata).flatMap { metadata -> List(metadata.length(), metadata::get) }
    val tags = MediaMetadata.Builder().populateFromMetadata(Metadata(entries)).build()
    // Media3 leaves out what it has no field for, and a track number with the count behind it.
    val vorbis = entries.filterIsInstance<VorbisComment>().associate { it.key to it.value }
    val device = entries.filterIsInstance<MdtaMetadataEntry>()
        .filter { it.typeIndicator == MdtaMetadataEntry.TYPE_INDICATOR_STRING }
        .associate { it.key to String(it.value, Charsets.UTF_8) }
    fun number(key: String, countKey: String): Pair<Int?, Int?> {
        val parts = vorbis[key]?.split('/').orEmpty()
        return parts.getOrNull(0)?.trim()?.toIntOrNull() to (parts.getOrNull(1) ?: vorbis[countKey])?.trim()?.toIntOrNull()
    }
    val (track, trackCount) = number("TRACKNUMBER", "TRACKTOTAL")
    val (disc, discCount) = number("DISCNUMBER", "DISCTOTAL")

    var words = listOf(
        tags.title, tags.artist, tags.albumTitle, tags.albumArtist, tags.genre,
        tags.composer ?: vorbis["COMPOSER"],
    ).map { it?.toString()?.trim().orEmpty() }
    if (hasId3(formats)) words = latin1Mended(words)
    val (title, artist, album, albumArtist, genre) = words
    fun String.orNull() = takeIf { it.isNotEmpty() }
    // Zeros stand for what nobody filled in.
    fun Int?.real() = takeIf { it != null && it > 0 }

    return AvInfo(
        durationMillis = durationMicros?.let { (it + 500) / 1000 },
        videos = formats.filter { MimeTypes.isVideo(it.sampleMimeType) }.map(::videoTrack),
        audios = formats.filter { MimeTypes.isAudio(it.sampleMimeType) }.map(::audioTrack),
        subtitles = formats.filter { MimeTypes.isText(it.sampleMimeType) }.map { languageOf(it).orEmpty() },
        title = title.orNull(),
        artist = artist.orNull(),
        album = album.orNull(),
        albumArtist = albumArtist.orNull(),
        genre = genre.orNull(),
        composer = words[5].orNull(),
        year = (tags.recordingYear ?: tags.releaseYear ?: (vorbis["DATE"] ?: vorbis["YEAR"])?.take(4)?.toIntOrNull()).real(),
        track = (tags.trackNumber ?: track).real(),
        trackCount = (tags.totalTrackCount ?: trackCount).real(),
        disc = (tags.discNumber ?: disc).real(),
        discCount = (tags.totalDiscCount ?: discCount).real(),
        created = device["com.apple.quicktime.creationdate"]?.let(::clockTime)
            ?: entries.firstNotNullOfOrNull { it as? Mp4TimestampData }?.let(::createdAt),
        camera = deviceName(
            (device["com.apple.quicktime.make"] ?: device["com.android.manufacturer"])?.trim()?.orNull(),
            (device["com.apple.quicktime.model"] ?: device["com.android.model"])?.trim()?.orNull(),
        ),
        software = device["com.apple.quicktime.software"]?.trim()?.orNull(),
        place = device["com.apple.quicktime.location.ISO6709"]?.let { geoPoint(it) }
            ?: entries.firstNotNullOfOrNull { it as? Mp4LocationData }
                ?.let { geoPoint(it.latitude.toDouble(), it.longitude.toDouble(), altitudeMeters = null) },
    )
}

/** Whether the tags of these tracks are ID3, which can be in any code page. Media3 keeps those of MP4 in the same form. */
@OptIn(UnstableApi::class)
internal fun hasId3(formats: List<Format>): Boolean =
    formats.none { it.containerMimeType in MP4_TYPES } &&
        formats.any { format -> format.metadata.let { it != null && it.getEntriesOfType(Id3Frame::class.java).isNotEmpty() } }

@OptIn(UnstableApi::class)
private val MP4_TYPES = setOf(MimeTypes.VIDEO_MP4, MimeTypes.AUDIO_MP4, MimeTypes.VIDEO_QUICK_TIME, MimeTypes.APPLICATION_MP4)

@OptIn(UnstableApi::class)
private fun createdAt(data: Mp4TimestampData): LocalDateTime? {
    val epochSeconds = data.creationTimestampSeconds - Mp4TimestampData.unixTimeToMp4TimeSeconds(0L)
    // A writer without a clock leaves it at zero, which is 1904, or at the zero of Unix.
    if (epochSeconds <= 0L) return null
    return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSeconds), ZoneId.systemDefault())
}

@OptIn(UnstableApi::class)
private fun videoTrack(format: Format): VideoTrack {
    val turned = format.rotationDegrees % 180 != 0
    val width = format.width.takeIf { it > 0 }
    val height = format.height.takeIf { it > 0 }
    return VideoTrack(
        codec = format.sampleMimeType?.let { codecName(it, format.codecs) },
        width = if (turned) height else width,
        height = if (turned) width else height,
        framesPerSecond = format.frameRate.takeIf { it > 0f && it.isFinite() }?.toDouble(),
        bitRate = format.averageBitrate.takeIf { it > 0 }?.toLong(),
        hdr = when (format.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> "HDR10"
            C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        },
    )
}

@OptIn(UnstableApi::class)
private fun audioTrack(format: Format): AudioTrack = AudioTrack(
    codec = format.sampleMimeType?.let { codecName(it, format.codecs) },
    language = languageOf(format),
    sampleRate = format.sampleRate.takeIf { it > 0 },
    channels = format.channelCount.takeIf { it > 0 },
    bits = when (format.pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
        else -> null
    },
    bitRate = format.averageBitrate.takeIf { it > 0 }?.toLong(),
)

@OptIn(UnstableApi::class)
private fun languageOf(format: Format): String? =
    format.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
