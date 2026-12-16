package app.local1st.files.core.media

import android.content.Context
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.fileChannel
import app.local1st.files.core.fs.mayNeedNetwork
import app.local1st.files.core.fs.openEntry
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.LocalDateTime
import kotlin.math.pow
import kotlin.math.roundToInt

/** What a picture's file says about it. A field is null where the file says nothing that makes sense. */
internal data class ImageInfo(
    /** The kind of picture the file holds, whatever its name ends with. */
    val mime: String? = null,
    /** As the picture shows, turned the way the camera was held. */
    val width: Int? = null,
    val height: Int? = null,
    val dpi: Int? = null,
    val bitsPerPixel: Int? = null,
    val colorSpace: String? = null,
    /** On the camera's clock, wherever that was. */
    val taken: LocalDateTime? = null,
    val camera: String? = null,
    val lens: String? = null,
    val exposureSeconds: Double? = null,
    val fNumber: Double? = null,
    val iso: Int? = null,
    /** In stops. */
    val exposureBias: Double? = null,
    /** In millimetres. */
    val focalLength: Double? = null,
    val focalLength35: Int? = null,
    /** Null for a camera without a flash, too. */
    val flashFired: Boolean? = null,
    val autoWhiteBalance: Boolean? = null,
    val place: GeoPoint? = null,
    val software: String? = null,
    val author: String? = null,
    val copyright: String? = null,
    val description: String? = null,
)

/** Where something was recorded, in degrees. */
internal data class GeoPoint(val latitude: Double, val longitude: Double, val altitudeMeters: Double? = null)

/** How much of a picture is read that can only be read on from its start: from a server, and from an archive. */
private const val NETWORK_FRONT_BYTES = 1024 * 1024
private const val LOCAL_FRONT_BYTES = 8 * 1024 * 1024

/** Reads what [entry] says about itself, never its pixels. [alive] throws once nobody waits for it. */
@Throws(IOException::class)
internal fun readImageInfo(context: Context, entry: XEntry, alive: () -> Unit): ImageInfo =
    openEntry(context, entry).use { source ->
        val file = source.fileChannel()
        val input = if (file != null) {
            source
        } else {
            StreamFront(source, if (entry.mayNeedNetwork()) NETWORK_FRONT_BYTES else LOCAL_FRONT_BYTES, alive)
        }
        fun toStart() {
            alive()
            if (file != null) file.position(0L) else input.reset()
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Each of the three copes with a file it does not know, and a damaged one is no reason
        // to keep back what the others found.
        runCatching { BitmapFactory.decodeStream(input, null, bounds) }
        toStart()
        val header = ImageHeader.read(input, jumps = file != null && !entry.mayNeedNetwork())
        toStart()
        val exif = runCatching {
            if (header.isPng) {
                header.exif?.let {
                    ExifInterface(ByteArrayInputStream(EXIF_MARK + it), ExifInterface.STREAM_TYPE_EXIF_DATA_ONLY)
                }
            } else {
                ExifInterface(input)
            }
        }.getOrNull()
        alive()
        imageInfo(bounds, header, exif, isRaw = entry.mime in RAW_TYPES)
    }

/**
 * What cameras call their own formats. Of most of them Android's decoder shows the JPEG that is in
 * there as a preview, and takes it for the picture.
 */
private val RAW_TYPES = setOf(
    "image/x-adobe-dng", "image/x-canon-cr2", "image/x-canon-cr3", "image/x-canon-crw", "image/x-fuji-raf",
    "image/x-nikon-nef", "image/x-nikon-nrw", "image/x-olympus-orf", "image/x-panasonic-rw2", "image/x-pentax-pef",
    "image/x-samsung-srw", "image/x-sony-arw",
)

/** What ExifInterface wants to see before Exif that comes without a picture. */
private val EXIF_MARK = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1)

private fun imageInfo(
    bounds: BitmapFactory.Options,
    header: ImageHeader,
    exif: ExifInterface?,
    isRaw: Boolean,
): ImageInfo {
    val plain = ImageInfo(
        mime = bounds.outMimeType.takeIf { !isRaw },
        width = bounds.outWidth.takeIf { it > 0 },
        height = bounds.outHeight.takeIf { it > 0 },
        dpi = header.dpi,
        bitsPerPixel = header.bitsPerPixel,
        colorSpace = bounds.outColorSpace?.name?.let(::colorSpaceName),
    )
    if (exif == null) return plain

    fun number(tag: String): Double? = exif.getAttributeDouble(tag, Double.NaN).takeIf { it.isFinite() }
    fun positive(tag: String): Double? = number(tag)?.takeIf { it > 0.0 }
    fun whole(tag: String): Int? = exif.getAttributeInt(tag, -1).takeIf { it >= 0 }
    fun size(tag: String): Int? = whole(tag)?.takeIf { it > 0 }
    fun text(tag: String): String? = exif.getAttributeBytes(tag)?.let(::tagText)

    // The decoder knows best, where it knows the format and not only the preview in it.
    val noted = (size(ExifInterface.TAG_PIXEL_X_DIMENSION) to size(ExifInterface.TAG_PIXEL_Y_DIMENSION)).known()
        ?: (size(ExifInterface.TAG_IMAGE_WIDTH) to size(ExifInterface.TAG_IMAGE_LENGTH)).known()
    val decoded = (plain.width to plain.height).known()
    val (width, height) = (if (isRaw) noted ?: decoded else decoded ?: noted) ?: (null to null)
    val turned = exif.rotationDegrees % 180 != 0

    return plain.copy(
        width = if (turned) height else width,
        height = if (turned) width else height,
        dpi = positive(ExifInterface.TAG_X_RESOLUTION)?.let { density ->
            when (whole(ExifInterface.TAG_RESOLUTION_UNIT)) {
                2 -> density.roundToInt()
                3 -> (density * 2.54).roundToInt()
                else -> null
            }
        }?.takeIf { it > 1 } ?: plain.dpi,
        taken = listOf(
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_DATETIME,
        ).firstNotNullOfOrNull { tag -> exif.getAttribute(tag)?.let(::clockTime) },
        camera = deviceName(text(ExifInterface.TAG_MAKE), text(ExifInterface.TAG_MODEL)),
        lens = deviceName(text(ExifInterface.TAG_LENS_MAKE), text(ExifInterface.TAG_LENS_MODEL)),
        exposureSeconds = positive(ExifInterface.TAG_EXPOSURE_TIME)
            // The other way to write it: how many times the light was halved.
            ?: number(ExifInterface.TAG_SHUTTER_SPEED_VALUE)?.let { 2.0.pow(-it) },
        fNumber = positive(ExifInterface.TAG_F_NUMBER)
            ?: positive(ExifInterface.TAG_APERTURE_VALUE)?.let { 2.0.pow(it / 2) },
        // Some cameras write it twice.
        iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            ?.substringBefore(',')?.trim()?.toIntOrNull()?.takeIf { it > 0 },
        exposureBias = number(ExifInterface.TAG_EXPOSURE_BIAS_VALUE),
        focalLength = positive(ExifInterface.TAG_FOCAL_LENGTH),
        focalLength35 = size(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM),
        flashFired = whole(ExifInterface.TAG_FLASH)?.takeIf { it and NO_FLASH == 0 }?.let { it and FLASH_FIRED != 0 },
        autoWhiteBalance = whole(ExifInterface.TAG_WHITE_BALANCE)?.let { it == 0 },
        place = exif.latLong?.let { (latitude, longitude) ->
            geoPoint(latitude, longitude, exif.getAltitude(Double.NaN).takeIf { it.isFinite() })
        },
        software = text(ExifInterface.TAG_SOFTWARE),
        author = text(ExifInterface.TAG_ARTIST),
        copyright = text(ExifInterface.TAG_COPYRIGHT),
        description = text(ExifInterface.TAG_IMAGE_DESCRIPTION),
    )
}

private fun Pair<Int?, Int?>.known(): Pair<Int?, Int?>? = takeIf { first != null && second != null }

private const val FLASH_FIRED = 0x01
private const val NO_FLASH = 0x20
