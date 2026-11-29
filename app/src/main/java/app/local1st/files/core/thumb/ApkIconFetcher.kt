package app.local1st.files.core.thumb

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.DisplayMetrics
import android.util.TypedValue
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import app.local1st.files.core.archive.NativeZip
import app.local1st.files.core.util.FileTypes
import app.local1st.files.vendor.arsclib.arsc.chunk.xml.AndroidManifestBlock
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Coil model for the launcher icon inside an installable file on disk: an APK, or a split bundle
 * (.apks/.apkm/.xapk). [mtime]/[size] are part of the cache key, so a newer download saved over an
 * older one shows its own icon.
 */
data class ApkIcon(val path: String, val mtime: Long, val size: Long) {

    internal val cacheKey: String get() = "apk-icon:$path:$mtime:$size"

    companion object {
        /** Extensions whose icon PackageManager can read; an .aab's manifest is protobuf. */
        val extensions: Set<String> = setOf("apk") + FileTypes.apkBundleExtensions
    }
}

/**
 * Reads the launcher icon out of an installable file and keeps it in Coil's disk cache.
 *
 * An APK goes straight to PackageManager, the same parser the icon comes from once the app is
 * installed. A bundle is a zip of APKs. Most carry their icon beside them as icon.png (APKPure,
 * APKMirror and SAI all write one). For the rest the parser needs the base APK as a file of its
 * own, but of a base that can be hundreds of megabytes, most of them native code, an icon takes
 * the manifest, the resource table and the two or three files it is drawn from. Those are read
 * where they lie in the bundle and put into an APK of their own.
 */
class ApkIconFetcher(
    private val context: Context,
    private val data: ApkIcon,
    private val imageLoader: ImageLoader,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val cache = imageLoader.diskCache
        when (val read = readCached(cache)) {
            is CacheRead.Hit -> return read.result
            CacheRead.Failed -> return null
            CacheRead.Miss -> {}
        }
        // Each parse maps the package and loads its resource table; a folder of APKs must not
        // start them all at once.
        return permits.withPermit {
            // The wait may have been for this very file, read for the other pane.
            when (val read = readCached(cache)) {
                is CacheRead.Hit -> return@withPermit read.result
                CacheRead.Failed -> return@withPermit null
                CacheRead.Miss -> {}
            }
            val icon = readIcon()
            writeCache(cache, icon)
            icon?.let {
                ImageFetchResult(
                    image = it.asImage(),
                    isSampled = false,
                    dataSource = DataSource.DISK,
                )
            }
        }
    }

    private sealed interface CacheRead {
        class Hit(val result: FetchResult) : CacheRead
        object Failed : CacheRead
        object Miss : CacheRead
    }

    private fun readCached(cache: DiskCache?): CacheRead {
        val snapshot = cache?.openSnapshot(data.cacheKey) ?: return CacheRead.Miss
        val meta = runCatching { cache.fileSystem.metadataOrNull(snapshot.data) }.getOrNull()
        if ((meta?.size ?: 0L) > 0L) {
            return CacheRead.Hit(
                SourceFetchResult(
                    source = ImageSource(
                        file = snapshot.data,
                        fileSystem = cache.fileSystem,
                        diskCacheKey = data.cacheKey,
                        closeable = snapshot,
                    ),
                    mimeType = "image/png",
                    dataSource = DataSource.DISK,
                ),
            )
        }
        snapshot.close()
        // An empty entry records a file with no icon to give. It expires: reading also fails for
        // reasons that pass (an I/O hiccup, memory pressure), and one retry an hour is cheap.
        val age = System.currentTimeMillis() - (meta?.lastModifiedAtMillis ?: 0L)
        if (age < NEGATIVE_TTL_MS) return CacheRead.Failed
        cache.remove(data.cacheKey)
        return CacheRead.Miss
    }

    /** Stores [icon], or an empty entry when there is none. */
    private fun writeCache(cache: DiskCache?, icon: Bitmap?) {
        val editor = cache?.openEditor(data.cacheKey) ?: return
        try {
            val written = icon == null || cache.fileSystem.write(editor.data) {
                icon.compress(Bitmap.CompressFormat.PNG, 100, outputStream())
            }
            // compress reports a full disk as `false`. That must leave no entry rather than an
            // empty one: freeing up space should be enough to get the icon back.
            if (written) editor.commit() else editor.abort()
        } catch (_: Exception) {
            runCatching { editor.abort() }
        }
    }

    private fun readIcon(): Bitmap? = try {
        val file = File(data.path)
        if (file.extension.equals("apk", ignoreCase = true)) packageIcon(file) else bundleIcon(file)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        // PackageManager decodes an icon at its full size. A package that declares an absurd one
        // costs its row the icon, not the app its process.
        null
    }

    private fun packageIcon(apk: File): Bitmap? = applicationOf(apk)?.let(::drawIcon)

    /** The package in [apk], if it declares an icon. Its resources are then read from [apk]. */
    private fun applicationOf(apk: File): ApplicationInfo? {
        val app = archiveInfo(context.packageManager, apk.path)?.applicationInfo ?: return null
        // No icon declared: PackageManager would substitute the stock robot, and the row's own
        // glyph already says that.
        if (app.icon == 0) return null
        return app.readingFrom(apk)
    }

    /** An uninstalled package's resources are opened from these; older parsers leave them unset. */
    private fun ApplicationInfo.readingFrom(apk: File): ApplicationInfo = apply {
        sourceDir = apk.path
        publicSourceDir = apk.path
    }

    private fun drawIcon(app: ApplicationInfo): Bitmap? {
        // Read the densest variant whatever the screen, so the bitmap is as sharp as its size.
        val drawable = context.packageManager.getResourcesForApplication(app)
            .getDrawableForDensity(app.icon, DisplayMetrics.DENSITY_XXXHIGH, null)
            ?: return null
        // Drawn into a bitmap, an adaptive icon takes this device's icon shape, as on the launcher.
        return drawable.toBitmap(ICON_PX, ICON_PX)
    }

    private fun archiveInfo(pm: PackageManager, path: String): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(path, 0)
        }

    private fun bundleIcon(bundle: File): Bitmap? = ZipFile(bundle).use { zip ->
        zip.getEntry(BUNDLE_ICON)?.let { decodeBundleIcon(zip, it) }
            ?: baseApkOf(zip)?.let { baseIcon(bundle, zip, it) }
    }

    /** The bundle's own icon.png, sampled on the way in: nothing bounds how big it is. */
    private fun decodeBundleIcon(zip: ZipFile, entry: ZipEntry): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= ICON_PX) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = zip.getInputStream(entry)
            .use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        val scale = ICON_PX.toFloat() / maxOf(decoded.width, decoded.height)
        if (scale >= 1f) return decoded
        val scaled = decoded.scale(
            (decoded.width * scale).roundToInt().coerceAtLeast(1),
            (decoded.height * scale).roundToInt().coerceAtLeast(1),
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    /** Reads the icon of [base], an APK in [bundle]. */
    private fun baseIcon(bundle: File, zip: ZipFile, base: ZipEntry): Bitmap? {
        val dir = File(context.cacheDir, WORK_DIR)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        sweepStale(dir)
        storedBase(bundle, base.name)?.use { apk -> return storedBaseIcon(apk, dir) }
        // A base compressed into its bundle has no entry that can be read on its own, so all of
        // it comes out. An icon is not worth a copy this big, nor filling up the disk.
        if (base.size !in 1..MAX_COPY_BYTES) return null
        if (dir.usableSpace < base.size + FREE_SPACE_FLOOR) return null
        val copy = workFile(dir)
        return try {
            zip.getInputStream(base).use { input -> copy.outputStream().use { input.copyTo(it) } }
            packageIcon(copy)
        } finally {
            copy.delete()
        }
    }

    /**
     * A fresh name every time: resources are cached by path, and a reused one could hand back
     * the previous bundle's. Deleting the file right after use is safe; resources still open on
     * it keep the data until they are released.
     */
    private fun workFile(dir: File): File = File.createTempFile("base", ".apk", dir)

    /**
     * The icon of [apk], a base whose entries can be read one by one.
     *
     * The manifest and the resource table go into an APK first; they say which files the icon
     * is drawn from. Those few then join them in a second one, which is what the icon is read
     * from. Should it turn out to need a file that was not foreseen, a third takes every
     * resource file the base has.
     */
    private fun storedBaseIcon(apk: NativeZip, dir: File): Bitmap? {
        val files = resourceEntries(apk)
        val core = listOfNotNull(files[RESOURCE_TABLE], files[MANIFEST] ?: return null)
        val room = dir.usableSpace - FREE_SPACE_FLOOR
        // The table is written twice.
        if (core.sumOf { it.size } * 2 > room) return null
        val work = ArrayList<File>()
        fun apkOf(entries: Collection<NativeZip.Entry>): File =
            workFile(dir).also { work += it; writeApk(apk, entries, it) }
        try {
            val app = applicationOf(apkOf(core)) ?: return null
            val drawnFrom = iconFiles(context.packageManager.getResourcesForApplication(app), app.icon, files) {
                apk.openEntry(it.index).use { input -> input.readBytes() }
            }
            if (drawnFrom != null) {
                try {
                    // Nothing to add when the icon is a plain value in the table.
                    return drawIcon(if (drawnFrom.isEmpty()) app else app.readingFrom(apkOf(core + drawnFrom)))
                } catch (_: Exception) {
                    // A file was missing after all.
                }
            }
            if (files.values.sumOf { it.size } > room) return null
            return drawIcon(app.readingFrom(apkOf(files.values)))
        } finally {
            work.forEach { it.delete() }
        }
    }

    /** Copies left behind by a process that died mid-copy; one in use is never this old. */
    private fun sweepStale(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_WORK_MS
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    }

    class Factory(private val context: Context) : Fetcher.Factory<ApkIcon> {
        override fun create(data: ApkIcon, options: Options, imageLoader: ImageLoader): Fetcher =
            ApkIconFetcher(context, data, imageLoader)
    }

    /** Without an explicit keyer a custom model has no memory-cache key at all. */
    class Key : Keyer<ApkIcon> {
        override fun key(data: ApkIcon, options: Options): String = data.cacheKey
    }

    companion object {
        /** A launcher icon's own size at xxxhdpi; every slot this one is drawn in is smaller. */
        private const val ICON_PX = 192
        private const val BUNDLE_ICON = "icon.png"
        private const val WORK_DIR = "apk_icon_work"
        private const val MAX_COPY_BYTES = 128L * 1024 * 1024

        /** A file this big is no part of an icon; the resource table is taken at any size. */
        private const val MAX_RESOURCE_BYTES = 8L * 1024 * 1024

        /** Past these, what is being followed is not an icon's files. */
        private const val MAX_ICON_FILES = 64
        private const val MAX_ICON_XML_BYTES = 1L * 1024 * 1024

        // Compiled XML, as in frameworks/base ResourceTypes.h.
        private const val RES_XML_TYPE = 0x0003
        private const val RES_XML_START_ELEMENT_TYPE = 0x0102
        private const val FRAMEWORK_PACKAGE = 0x01
        private const val MANIFEST = "AndroidManifest.xml"
        private const val RESOURCE_TABLE = "resources.arsc"
        private const val FREE_SPACE_FLOOR = 256L * 1024 * 1024
        private const val NEGATIVE_TTL_MS = 60L * 60 * 1000
        private const val STALE_WORK_MS = 10L * 60 * 1000

        /** bundletool's name for the base, then SAI's and APKMirror's. */
        private val BASE_NAMES = setOf("base-master.apk", "base.apk")

        private val permits = Semaphore(2)

        /**
         * The base APK of [zip], a split bundle. A lone APK is the base; past that, bundletool,
         * SAI and APKMirror name it, and APKPure names it after the package, so the last word
         * goes to the manifest: the base is the APK that names no split.
         */
        internal fun baseApkOf(zip: ZipFile): ZipEntry? {
            val apks = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                .toList()
            return apks.singleOrNull()
                ?: apks.firstOrNull { it.name.substringAfterLast('/').lowercase() in BASE_NAMES }
                ?: apks.firstOrNull { apk ->
                    runCatching { manifestOf(zip, apk)?.isSplit == false }.getOrDefault(false)
                }
        }

        /** Code and bundled data: most of an APK, and nothing the resources of one refer to. */
        private fun isResourceFree(name: String): Boolean =
            name.startsWith("lib/") || name.startsWith("assets/") || name.startsWith("META-INF/") ||
                name.endsWith(".dex")

        /**
         * [baseName], an APK inside [bundle], opened where it lies. Only one stored as it is can
         * be; null for one that is compressed, or missing.
         */
        internal fun storedBase(bundle: File, baseName: String): NativeZip? =
            NativeZip.open(bundle).use { outer ->
                val base = outer.entries.lastOrNull { it.name == baseName } ?: return null
                val offset = outer.storedOffset(base.index)
                if (offset < 0L) null else NativeZip.open(bundle, offset, base.size)
            }

        /**
         * The manifest, the resource table and every file a resource of [apk] can be, by name.
         * Shrinkers rename resource files, so it is what they are not that tells them.
         */
        internal fun resourceEntries(apk: NativeZip): Map<String, NativeZip.Entry> {
            // The last of a name is the one a zip reader goes by.
            val files = LinkedHashMap<String, NativeZip.Entry>()
            for (entry in apk.entries) {
                if (entry.isDirectory || entry.isEncrypted || isResourceFree(entry.name)) continue
                if (entry.name != RESOURCE_TABLE && entry.size > MAX_RESOURCE_BYTES) continue
                files[entry.name] = entry
            }
            return files
        }

        /** Writes [entries] of [apk] to [out] as an APK PackageManager and the resource loader take. */
        internal fun writeApk(apk: NativeZip, entries: Collection<NativeZip.Entry>, out: File) {
            // The table goes first and uncompressed, which leaves it on a 4-byte boundary: an
            // app targeting Android 11 or later is refused without both.
            val ordered = entries.sortedBy { it.name != RESOURCE_TABLE }
            ZipOutputStream(out.outputStream().buffered()).use { zip ->
                val buffer = ByteArray(64 * 1024)
                for (entry in ordered) {
                    // Stored, with the size and checksum its own archive gives: nothing is
                    // compressed again, and a damaged entry fails the write.
                    zip.putNextEntry(
                        ZipEntry(entry.name).apply {
                            method = ZipEntry.STORED
                            size = entry.size
                            compressedSize = entry.size
                            crc = entry.crc
                        },
                    )
                    apk.openEntry(entry.index).use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            zip.write(buffer, 0, n)
                        }
                    }
                    zip.closeEntry()
                }
            }
        }

        /**
         * The files resource [iconId] is drawn from, out of [files]: the one the table names for
         * it, and those that one refers to in turn, the way an adaptive icon names its layers and
         * a layer its gradient. [resources] needs the table only; no file is opened through it.
         * Null when the trail is too long to be an icon's.
         */
        private fun iconFiles(
            resources: Resources,
            iconId: Int,
            files: Map<String, NativeZip.Entry>,
            read: (NativeZip.Entry) -> ByteArray,
        ): List<NativeZip.Entry>? {
            val found = LinkedHashMap<String, NativeZip.Entry>()
            val seen = hashSetOf(iconId)
            val pending = ArrayDeque(listOf(iconId))
            val value = TypedValue()
            while (pending.isNotEmpty()) {
                val id = pending.removeFirst()
                for (path in filesOf(resources, id, value)) {
                    val entry = files[path] ?: continue
                    if (found.put(path, entry) != null) continue
                    if (found.size > MAX_ICON_FILES) return null
                    if (!path.endsWith(".xml") || entry.size > MAX_ICON_XML_BYTES) continue
                    for (ref in xmlReferences(read(entry))) {
                        if (ref ushr 24 != FRAMEWORK_PACKAGE && seen.add(ref)) pending += ref
                    }
                }
            }
            return found.values.toList()
        }

        /**
         * The file or two resource [id] stands for; none for a color, a dimension or a style.
         * The icon itself is read at the density asked for, what it refers to at the screen's.
         */
        private fun filesOf(resources: Resources, id: Int, value: TypedValue): Set<String> {
            val paths = LinkedHashSet<String>(2)
            for (atIconDensity in booleanArrayOf(true, false)) {
                try {
                    if (atIconDensity) {
                        resources.getValueForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, value, true)
                    } else {
                        resources.getValue(id, value, true)
                    }
                } catch (_: Resources.NotFoundException) {
                    continue
                }
                if (value.type == TypedValue.TYPE_STRING) value.string?.toString()?.let(paths::add)
            }
            return paths
        }

        /** The resources that the attributes of [xml], a compiled XML file, refer to. */
        internal fun xmlReferences(xml: ByteArray): Set<Int> {
            val refs = LinkedHashSet<Int>()
            val buf = ByteBuffer.wrap(xml).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(at: Int) = buf.getShort(at).toInt() and 0xFFFF
            if (xml.size < 8 || u16(0) != RES_XML_TYPE) return refs
            var chunk = u16(2)
            while (chunk >= 8 && chunk <= xml.size - 8) {
                val size = buf.getInt(chunk + 4)
                if (size < 8 || size > xml.size - chunk) break
                val end = chunk + size
                // After the chunk's header: namespace and name, then where the attributes
                // start, how long each is and how many there are.
                val element = chunk + u16(chunk + 2)
                if (u16(chunk) == RES_XML_START_ELEMENT_TYPE && element <= end - 14) {
                    val first = element + u16(element + 8)
                    val each = u16(element + 10)
                    val count = u16(element + 12)
                    // An attribute: namespace, name and raw value, then a typed value whose
                    // last five bytes are its type and data.
                    if (each >= 20) {
                        for (i in 0 until count) {
                            val attribute = first + i * each
                            if (attribute > end - 20) break
                            val type = xml[attribute + 15].toInt() and 0xFF
                            if (type == TypedValue.TYPE_REFERENCE || type == TYPE_DYNAMIC_REFERENCE) {
                                refs += buf.getInt(attribute + 16)
                            }
                        }
                    }
                }
                chunk = end
            }
            return refs
        }

        /** TypedValue's own constant is hidden. */
        private const val TYPE_DYNAMIC_REFERENCE = 0x07

        private fun manifestOf(zip: ZipFile, apk: ZipEntry): AndroidManifestBlock? =
            zip.getInputStream(apk).use { input ->
                ZipInputStream(input).use { inner ->
                    generateSequence { inner.nextEntry }
                        .firstOrNull { it.name == "AndroidManifest.xml" }
                        ?.let { AndroidManifestBlock.load(inner) }
                }
            }
    }
}
