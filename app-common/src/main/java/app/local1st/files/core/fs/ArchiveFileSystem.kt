package app.local1st.files.core.fs

import app.local1st.files.core.archive.ArchivePaths
import app.local1st.files.core.archive.LibArchiveReader
import app.local1st.files.core.archive.NativeArchive
import app.local1st.files.core.archive.NativeZip
import app.local1st.files.core.util.FileTypes
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Read-only browsing of archive files as virtual folders.
 *
 * Serves every `zip://<archive>!/<inner>` id regardless of the actual archive format, all read
 * by libxfarchive (native code): zip and its relatives (jar, apk, zipx, split-APK bundles) by
 * its random-access zip reader; 7z, RAR, tar (plain or compressed with gzip, bzip2, xz, zstd,
 * lz4, lzip, lzma or compress), ISO 9660, cpio and ar/deb by its libarchive; and single-file
 * compressed streams as one-file pseudo-archives. The full flavor's [RarArchives] still reads
 * archives made by RAR 1.x, which libarchive can't.
 *
 * An archive inside an archive is a folder too, and its entries carry on the outer one's path:
 * `zip:///sdcard/app.apks!/base.apk/res/icon.png`. A zip stored, not compressed, in a zip — what
 * a split-APK bundle holds — is read where it lies; any other is copied out to the cache first.
 *
 * Each archive is parsed once into an in-memory tree of [Node]s, cached in a small
 * LRU keyed by archive path + file mtime + length, so re-listing directories and
 * stat() are cheap. All methods are blocking IO (callers run them on Dispatchers.IO).
 */
class ArchiveFileSystem(
    /** Volume roots whose `.xfiles-trash` holds links that must not be followed. */
    private val volumeRoots: () -> List<String> = { emptyList() },
    /** Size and mtime of a grant-only archive. Null when the grant has no document. */
    private val grantStamp: (File) -> Pair<Long, Long>? = { null },
    /** Bytes of an archive [File] cannot see. Null when there is no grant stream. */
    private val openGrant: (File) -> InputStream? = { null },
    /** MIME type by file name; the JVM tests swap out Android's lookup. */
    private val mimeOf: (String) -> String? = FileTypes::mimeOf,
) : XFileSystem {

    override val scheme: String = XId.SCHEME_ZIP

    override fun list(dir: XEntry): List<XEntry> {
        val (archivePath, innerPath) = resolveTarget(dir)
        val at = locate(archivePath, innerPath, enter = true)
            ?: throw IOException("Folder not found in ${File(archivePath).name}: /$innerPath")
        if (!at.node.isDir) throw IOException("Not a folder: ${at.node.name}")
        return at.node.children.values
            .sortedWith(compareByDescending<Node> { it.isDir }.thenBy { it.name.lowercase() })
            .map { toEntry(archivePath, at.prefix, it) }
    }

    /** The parsed tree already has every size, so one call adds up everything below [dir]. */
    override fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean) {
        val (archivePath, innerPath) = resolveTarget(dir)
        val at = locate(archivePath, innerPath, enter = true)
            ?: throw IOException("Folder not found in ${File(archivePath).name}: /$innerPath")
        val waiting = ArrayDeque<Node>().apply { add(at.node) }
        while (waiting.isNotEmpty()) {
            for (child in waiting.removeLast().children.values) {
                if (child.isDir) {
                    into.folders(1L)
                    waiting += child
                } else {
                    into.file(child.size)
                }
            }
        }
    }

    override fun stat(id: String): XEntry? {
        if (XId.schemeOf(id) != XId.SCHEME_ZIP) return null
        val archivePath = XId.zipArchivePath(id)
        if (followsIntoBin(archivePath)) return null
        val at = try {
            locate(archivePath, XId.zipInnerPath(id), enter = false)
        } catch (_: Exception) {
            null
        } ?: return null
        return toEntry(archivePath, at.prefix, at.node)
    }

    override fun openIn(entry: XEntry): InputStream {
        if (XId.schemeOf(entry.id) == XId.SCHEME_FILE) {
            // The raw archive file itself, routed here via FsRegistry.resolveScheme.
            return FileInputStream(requireArchiveFile(entry.localPath ?: entry.path))
        }
        if (XId.schemeOf(entry.id) != XId.SCHEME_ZIP) {
            throw IOException("Not an archive entry: ${entry.name}")
        }
        val archivePath = XId.zipArchivePath(entry.id)
        val innerPath = XId.zipInnerPath(entry.id)
        val at = locate(archivePath, innerPath, enter = false)
            ?: throw IOException("Entry not found in ${File(archivePath).name}: /$innerPath")
        if (at.node.isDir) throw IOException("Cannot open a folder as a file: ${at.node.name}")
        return openNode(at.source, at.node)
    }

    /** Streams [node], a file of the archive at [source]. */
    private fun openNode(source: Source, node: Node): InputStream {
        val rawName = node.rawName ?: node.innerPath
        return try {
            when (val format = formatOf(source.name)) {
                ArchiveFormat.ZIP -> openZipEntry(source, node.index)
                ArchiveFormat.RAR -> if (RarArchives.readsItself(source.file)) {
                    RarArchives.openEntry(source.file, rawName, node.index)
                } else {
                    openLibArchiveEntry(source, format, node.index, rawName)
                }
                ArchiveFormat.SINGLE -> openSingleCompressed(source)
                else -> openLibArchiveEntry(source, format, node.index, rawName)
            }
        } catch (e: Exception) {
            throw e.asCannotOpen(source)
        }
    }

    /**
     * Streams every file in the archive behind [archive] (its own entry or any entry inside it)
     * once, in archive order. [visit] gets each file's inner path, as the id [list] gives it
     * has it, and a stream that is only valid during the call. One pass: extracting a tar.xz or
     * a solid 7z decodes it once, instead of once per file. An archive inside [archive] is one
     * of its files here, not walked into.
     */
    fun forEachFile(archive: XEntry, visit: (innerPath: String, input: InputStream) -> Unit) {
        val (archivePath, innerPath) = resolveTarget(archive)
        val at = locate(archivePath, innerPath, enter = true)
            ?: throw IOException("Entry not found in ${File(archivePath).name}: /$innerPath")
        streamFiles(at.source, at.tree, wanted = null) { node, input -> visit(at.prefix + node.innerPath, input) }
    }

    /**
     * Streams the files [ids] name, the way [forEachFile] streams a whole archive: each archive
     * they are in is opened once and read in its own order, no further than the last file
     * asked for. [openIn] for each file opens the archive again every time, and in a tar.gz or
     * a solid 7z decodes everything before that file again, so the work grows with the square
     * of the number of files.
     */
    fun readFiles(ids: Collection<String>, visit: (id: String, input: InputStream) -> Unit) {
        class Batch(val source: Source, val tree: ArchiveTree) {
            val nodes = HashMap<Int, Node>()
            val ids = HashMap<Int, String>()
        }
        // The archive on disk is checked once, not once per file: a stat through FUSE is slow.
        val roots = HashMap<String, Source>()
        val batches = LinkedHashMap<CacheKey, Batch>()
        for (id in ids) {
            if (XId.schemeOf(id) != XId.SCHEME_ZIP) throw IOException("Not an archive entry: $id")
            val archivePath = XId.zipArchivePath(id)
            val innerPath = XId.zipInnerPath(id)
            val root = roots.getOrPut(archivePath) { fileSource(requireArchiveFile(archivePath)) }
            val at = locate(root, innerPath, enter = false)
                ?: throw IOException("Entry not found in ${root.name}: /$innerPath")
            if (at.node.isDir) throw IOException("Cannot open a folder as a file: ${at.node.name}")
            val batch = batches.getOrPut(at.source.key) { Batch(at.source, at.tree) }
            batch.nodes[at.node.index] = at.node
            batch.ids[at.node.index] = id
        }
        for (batch in batches.values) {
            streamFiles(batch.source, batch.tree, batch.nodes) { node, input ->
                visit(batch.ids.getValue(node.index), input)
            }
        }
    }

    /**
     * One pass over the archive at [source], in its own order. [visit] gets each file of
     * [wanted], which is keyed by [Node.index], or every file when that is null, with a stream
     * that is only valid during the call. The pass ends with the last file wanted.
     */
    private fun streamFiles(
        source: Source,
        tree: ArchiveTree,
        wanted: Map<Int, Node>?,
        visit: (node: Node, input: InputStream) -> Unit,
    ) {
        val format = formatOf(source.name)
        var left = wanted?.size ?: -1
        /** The node an archive entry fills, unless a later entry or a folder took its place. */
        fun target(rawName: String, index: Int): Node? {
            if (wanted != null && index !in wanted) return null
            val node = tree.byPath[ArchivePaths.normalize(rawName)] ?: return null
            return node.takeIf { !it.isDir && it.index == index }
        }
        when {
            format == ArchiveFormat.ZIP -> openZip(source).use { zip ->
                if (wanted != null) {
                    // By index: no list of every entry is built to read a few of them.
                    for (index in wanted.keys.sorted()) {
                        zip.openEntry(index).use { visit(wanted.getValue(index), it) }
                    }
                } else {
                    for (zipEntry in zip.entries) {
                        if (zipEntry.isDirectory) continue
                        val node = target(zipEntry.name, zipEntry.index) ?: continue
                        zip.openEntry(zipEntry.index).use { visit(node, it) }
                    }
                }
            }
            format == ArchiveFormat.SINGLE -> {
                val node = tree.root.children.values.firstOrNull() ?: return
                openSingleCompressed(source).use { visit(node, it) }
            }
            format == ArchiveFormat.RAR && RarArchives.readsItself(source.file) ->
                RarArchives.forEachFile(source.file, more = { left != 0 }) { rawName, index, input ->
                    target(rawName, index)?.let {
                        visit(it, input)
                        left--
                    }
                }
            else -> openLibArchive(source, format, forData = true).use { reader ->
                while (left != 0) {
                    val e = reader.next() ?: break
                    if (!e.isFile) continue
                    val node = target(entryName(e, source), e.ordinal) ?: continue
                    visit(node, reader.entryStream())
                    left--
                }
            }
        }
    }

    override fun openOut(parentDir: XEntry, name: String): OutputStream = throw readOnly()

    override fun createFile(parentDir: XEntry, name: String): XEntry = throw readOnly()

    override fun mkdir(parentDir: XEntry, name: String): XEntry = throw readOnly()

    override fun delete(entry: XEntry) {
        throw readOnly()
    }

    override fun rename(entry: XEntry, newName: String): XEntry = throw readOnly()

    override fun canWrite(entry: XEntry): Boolean = false

    // ---------------------------------------------------------------------------------------
    // Formats
    // ---------------------------------------------------------------------------------------

    /** How an archive is read; compression layers are found by content, not by name. */
    private enum class ArchiveFormat(val formats: Int) {
        ZIP(0),
        SEVEN_Z(NativeArchive.FORMAT_7ZIP),
        RAR(NativeArchive.FORMAT_RAR),
        TAR(NativeArchive.FORMAT_TAR),
        ISO(NativeArchive.FORMAT_ISO9660),
        CPIO(NativeArchive.FORMAT_CPIO),
        AR(NativeArchive.FORMAT_AR),

        /** One compressed file (.gz, .xz, …): an archive holding just that file. */
        SINGLE(NativeArchive.FORMAT_RAW),
    }

    private fun formatOf(fileName: String): ArchiveFormat {
        val n = fileName.lowercase()
        val ext = n.substringAfterLast('.', "")
        return when {
            n.endsWith(".tar") || TAR_SUFFIXES.any { n.endsWith(it) } -> ArchiveFormat.TAR
            ext in TAR_EXTENSIONS -> ArchiveFormat.TAR
            ext in ZIP_EXTENSIONS || ext in FileTypes.apkBundleExtensions -> ArchiveFormat.ZIP
            ext == "7z" -> ArchiveFormat.SEVEN_Z
            ext == "rar" -> ArchiveFormat.RAR
            ext == "iso" -> ArchiveFormat.ISO
            ext == "cpio" -> ArchiveFormat.CPIO
            ext == "ar" || ext == "deb" -> ArchiveFormat.AR
            ext in SINGLE_EXTENSIONS -> ArchiveFormat.SINGLE
            else -> throw IOException("Unsupported archive type: $fileName")
        }
    }

    // ---------------------------------------------------------------------------------------
    // Parsed tree + LRU cache
    // ---------------------------------------------------------------------------------------

    private class Node(
        val name: String,
        /** Normalized path inside the archive, no leading/trailing slash, "" for root. */
        val innerPath: String,
        var isDir: Boolean,
        var size: Long = -1L,
        var mtime: Long = 0L,
        /** Exact entry name as stored in the archive. */
        var rawName: String? = null,
        /** The entry's position in the archive, used to reopen it; -1 for implied folders. */
        var index: Int = -1,
    ) {
        val children = LinkedHashMap<String, Node>()
    }

    private class ArchiveTree(val root: Node, val byPath: Map<String, Node>)

    /** One archive's bytes: the file as it is now, and the part of it the archive takes. */
    private data class CacheKey(
        val path: String,
        val mtime: Long,
        val fileLength: Long,
        val offset: Long,
        val length: Long,
    )

    /**
     * Where an archive's bytes are. One on disk is its [file]. One inside another archive is
     * either a part of that archive's file, from [offset] for [length] bytes, or a copy of
     * its own in the cache ([staged]).
     */
    private class Source(
        val file: File,
        /** The archive's own name: it decides the format, and is what messages call it. */
        val name: String,
        val mtime: Long,
        val offset: Long = 0L,
        /** -1 for the whole file. */
        val length: Long = -1L,
        val staged: Boolean = false,
    ) {
        val key = CacheKey(file.absolutePath, file.lastModified(), file.length(), offset, length)
    }

    private fun fileSource(file: File) = Source(file, file.name, file.lastModified())

    private val cache = object : LinkedHashMap<CacheKey, ArchiveTree>(MAX_CACHED_ARCHIVES + 1, 1f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, ArchiveTree>): Boolean =
            size > MAX_CACHED_ARCHIVES
    }

    private fun treeFor(source: Source): ArchiveTree {
        val key = source.key
        synchronized(cache) { cache[key]?.let { return it } }
        // Parse outside the lock so different archives can be parsed concurrently;
        // a rare duplicate parse of the same archive is harmless.
        val tree = parse(source)
        synchronized(cache) {
            // Trees read from the file before it changed, the ones of archives inside it too.
            cache.keys.removeAll {
                it.path == key.path && (it.mtime != key.mtime || it.fileLength != key.fileLength)
            }
            cache[key] = tree
        }
        return tree
    }

    private fun parse(source: Source): ArchiveTree {
        val format = formatOf(source.name)
        val builder = TreeBuilder(source.name, source.mtime)
        try {
            when {
                format == ArchiveFormat.ZIP -> parseZip(source, builder)
                format == ArchiveFormat.SINGLE -> parseSingleCompressed(source, builder)
                format == ArchiveFormat.RAR && RarArchives.readsItself(source.file) ->
                    RarArchives.list(source.file, builder::add)
                else -> parseLibArchive(source, format, builder)
            }
        } catch (e: Exception) {
            throw IOException("Cannot open archive ${source.name}", e)
        }
        return builder.build()
    }

    /** Builds the node tree, synthesizing parent dirs the archive never declared explicitly. */
    private class TreeBuilder(rootName: String, rootMtime: Long) {
        private val root = Node(name = rootName, innerPath = "", isDir = true, mtime = rootMtime)
        private val byPath = HashMap<String, Node>().apply { put("", root) }

        fun add(rawName: String, isDir: Boolean, size: Long, mtime: Long, index: Int) {
            val normalized = ArchivePaths.normalize(rawName)
            if (normalized.isEmpty()) return
            val segments = normalized.split('/')
            var current = root
            val pathSoFar = StringBuilder()
            for ((i, segment) in segments.withIndex()) {
                val isLast = i == segments.lastIndex
                if (pathSoFar.isNotEmpty()) pathSoFar.append('/')
                pathSoFar.append(segment)
                val segmentIsDir = !isLast || isDir
                var child = current.children[segment]
                if (child == null) {
                    child = Node(name = segment, innerPath = pathSoFar.toString(), isDir = segmentIsDir)
                    current.children[segment] = child
                    byPath[child.innerPath] = child
                } else if (segmentIsDir && !child.isDir) {
                    // A path used a file's name as a directory, or an explicit dir entry
                    // collides with a same-named file: the container wins.
                    child.isDir = true
                    child.size = -1L
                }
                if (isLast) {
                    child.rawName = rawName
                    child.mtime = mtime
                    child.index = index
                    if (!child.isDir) child.size = size
                }
                current = child
            }
        }

        fun build(): ArchiveTree = ArchiveTree(root, byPath)
    }

    /**
     * [prefix] is where the node's archive sits in the one on disk: "" for that one itself,
     * else the inner archive's path and a slash.
     */
    private fun toEntry(archivePath: String, prefix: String, node: Node): XEntry = XEntry(
        id = XId.zip(archivePath, prefix + node.innerPath),
        name = node.name,
        isDir = node.isDir,
        size = if (node.isDir) -1L else node.size,
        mtime = node.mtime,
        mime = if (node.isDir) null else mimeOf(node.name),
        hidden = node.name.startsWith("."),
        canRead = true,
        canWrite = false,
        kind = when {
            node.isDir -> EntryKind.DIR
            isArchive(node) -> EntryKind.ARCHIVE
            else -> EntryKind.FILE
        },
        childCountHint = if (node.isDir) node.children.size else -1,
        hiddenChildCountHint = if (node.isDir) {
            node.children.keys.count { it.startsWith(".") }
        } else {
            0
        },
        localPath = null,
    )

    // ---------------------------------------------------------------------------------------
    // Per-format parsing
    // ---------------------------------------------------------------------------------------

    private fun parseZip(source: Source, builder: TreeBuilder) {
        openZip(source).use { zip ->
            for (e in zip.entries) {
                builder.add(
                    rawName = e.name,
                    isDir = e.isDirectory,
                    size = e.size,
                    mtime = e.time.takeIf { it > 0 } ?: 0L,
                    index = e.index,
                )
            }
        }
    }

    private fun parseLibArchive(source: Source, format: ArchiveFormat, builder: TreeBuilder) {
        openLibArchive(source, format, forData = false).use { reader ->
            while (true) {
                val e = reader.next() ?: break
                // Files and folders only; links and devices have no bytes to browse.
                if (!e.isDirectory && !e.isFile) continue
                builder.add(
                    rawName = entryName(e, source),
                    isDir = e.isDirectory,
                    size = if (e.isDirectory) -1L else e.size,
                    mtime = e.mtime.takeIf { it > 0 } ?: 0L,
                    index = e.ordinal,
                )
            }
        }
    }

    private fun parseSingleCompressed(source: Source, builder: TreeBuilder) {
        // Opening the stream checks that the file really is compressed, so a corrupt or
        // mislabeled file fails at list() time.
        openSingleCompressed(source).close()
        val name = source.name.substringBeforeLast('.').ifEmpty { source.name }
        val sizeHint = if (isGzip(source)) gzipSizeHint(source.file) else -1L
        builder.add(rawName = name, isDir = false, size = sizeHint, mtime = source.mtime, index = 0)
    }

    private fun isGzip(source: Source): Boolean =
        source.name.lowercase().endsWith(".gz")

    /** Uncompressed size from the gzip ISIZE trailer (mod 2^32, so only a hint). */
    private fun gzipSizeHint(archiveFile: File): Long {
        if (archiveFile.length() < 18L) return -1L
        return try {
            RandomAccessFile(archiveFile, "r").use { raf ->
                raf.seek(raf.length() - 4)
                val b = ByteArray(4)
                raf.readFully(b)
                (b[0].toLong() and 0xFF) or
                    ((b[1].toLong() and 0xFF) shl 8) or
                    ((b[2].toLong() and 0xFF) shl 16) or
                    ((b[3].toLong() and 0xFF) shl 24)
            }
        } catch (_: IOException) {
            -1L
        }
    }

    // ---------------------------------------------------------------------------------------
    // Per-format entry streaming
    // ---------------------------------------------------------------------------------------

    private fun openZip(source: Source): NativeZip =
        if (source.offset == 0L && source.length < 0L) NativeZip.open(source.file)
        else NativeZip.open(source.file, source.offset, source.length)

    private fun openZipEntry(source: Source, index: Int): InputStream {
        val zip = openZip(source)
        try {
            return ResourceClosingInputStream(zip.openEntry(index), zip)
        } catch (e: Exception) {
            closeQuietly(zip)
            throw e
        }
    }

    /**
     * Walks to entry [index] and streams it. A name check guards against an archive that
     * changed since it was listed.
     */
    private fun openLibArchiveEntry(
        source: Source,
        format: ArchiveFormat,
        index: Int,
        rawName: String,
    ): InputStream {
        val reader = openLibArchive(source, format, forData = true)
        try {
            while (true) {
                val e = reader.next() ?: break
                if (e.ordinal < index) continue
                if (e.ordinal == index && e.isFile && entryName(e, source) == rawName) {
                    if (e.isEncrypted) throw IOException("$rawName is password-protected")
                    return reader.detachEntryStream()
                }
                break
            }
            throw IOException("Entry not found in ${source.name}: $rawName")
        } catch (e: Exception) {
            closeQuietly(reader)
            throw e
        }
    }

    /** Only a zip is ever read in place, so [source] is a whole file here. */
    private fun openLibArchive(source: Source, format: ArchiveFormat, forData: Boolean): LibArchiveReader {
        // A copy out of another archive came alone; the names beside it are not its volumes.
        val volumes = if (format == ArchiveFormat.RAR && !source.staged) {
            RarVolumes.volumesOf(source.file)
        } else {
            listOf(source.file)
        }
        return LibArchiveReader.open(volumes, format.formats, forData)
    }

    private fun openSingleCompressed(source: Source): InputStream {
        val reader = LibArchiveReader.open(listOf(source.file), ArchiveFormat.SINGLE.formats, forData = true)
        try {
            // The raw reader takes any bytes; only a decompression filter makes it an archive.
            // No entry with a filter is a compressed empty file; the stream then just ends.
            val entry = reader.next()
            if (reader.filter == 0) throw IOException("${source.name} is not compressed data")
            if (entry == null) {
                reader.close()
                return ByteArrayInputStream(ByteArray(0))
            }
            return reader.detachEntryStream()
        } catch (e: Exception) {
            closeQuietly(reader)
            throw e
        }
    }

    /** 7z can store a single unnamed entry; fall back to the archive's own base name. */
    private fun entryName(entry: LibArchiveReader.Entry, source: Source): String =
        entry.path.ifEmpty { source.name.substringBeforeLast('.').ifEmpty { source.name } }

    // ---------------------------------------------------------------------------------------
    // Archives inside archives
    // ---------------------------------------------------------------------------------------

    /** A node, the archive it is in, and where that archive sits in the one on disk. */
    private class Located(val source: Source, val tree: ArchiveTree, val node: Node, val prefix: String)

    /** A file of an archive that is an archive itself. */
    private fun isArchive(node: Node): Boolean = !node.isDir && FileTypes.isBrowsableArchive(node.name)

    /**
     * Finds [innerPath] in the archive at [archivePath], going through the archives on the way:
     * in `bundle.apks`, `base.apk/res/icon.png` is `res/icon.png` of the bundle's `base.apk`.
     * With [enter], a path that names an archive gives that archive's root, to list it; without,
     * its entry in the archive around it, to stat or read it. Null when nothing has the path.
     */
    private fun locate(archivePath: String, innerPath: String, enter: Boolean): Located? =
        locate(fileSource(requireArchiveFile(archivePath)), innerPath, enter)

    /** [locate] from [root], the archive on disk. */
    private fun locate(root: Source, innerPath: String, enter: Boolean): Located? {
        var source = root
        var rest = innerPath
        var prefix = ""
        repeat(MAX_NESTING) {
            val tree = treeFor(source)
            val node = tree.byPath[rest]
            if (node != null && !(enter && isArchive(node))) return Located(source, tree, node, prefix)
            // A file has no entries under its name in its own archive (see TreeBuilder), so the
            // first file on the path is where an inner archive starts, or the path leads nowhere.
            val inner = node ?: archiveOnPath(tree, rest) ?: return null
            source = nestedSource(source, inner)
            prefix += inner.innerPath + "/"
            rest = rest.substring(inner.innerPath.length).trimStart('/')
        }
        throw IOException("Too many archives inside one another: ${root.name}")
    }

    /** The archive entry of [tree] that [path] goes through, if it does. */
    private fun archiveOnPath(tree: ArchiveTree, path: String): Node? {
        var slash = path.indexOf('/')
        while (slash >= 0) {
            val node = tree.byPath[path.substring(0, slash)] ?: return null
            if (!node.isDir) return node.takeIf(::isArchive)
            slash = path.indexOf('/', slash + 1)
        }
        return null
    }

    private data class NestedKey(val outer: CacheKey, val innerPath: String, val index: Int)

    private class NestedSlot {
        var source: Source? = null
    }

    /** Most recently used last. */
    private val nested = LinkedHashMap<NestedKey, NestedSlot>(16, 0.75f, true)

    /** The archive that is entry [node] of the archive at [outer]. */
    private fun nestedSource(outer: Source, node: Node): Source {
        val key = NestedKey(outer.key, node.innerPath, node.index)
        val slot = synchronized(nested) { nested.getOrPut(key) { NestedSlot() } }
        // One at a time per archive: a second pane asking for the same one waits for the copy
        // rather than making its own.
        val source = synchronized(slot) {
            // The system may clear the cache at any time.
            slot.source?.takeIf { !it.staged || it.file.isFile }
                ?: openNested(outer, node).also { slot.source = it }
        }
        trimNested(keep = slot)
        return source
    }

    private fun openNested(outer: Source, node: Node): Source {
        // Fails here for a name no reader takes, before anything is copied.
        val format = formatOf(node.name)
        if (format == ArchiveFormat.ZIP && formatOf(outer.name) == ArchiveFormat.ZIP) {
            val offset = openZip(outer).use { it.storedOffset(node.index) }
            if (offset >= 0L) {
                return Source(outer.file, node.name, node.mtime, offset, node.size)
            }
        }
        return Source(stageNested(outer, node), node.name, node.mtime, staged = true)
    }

    /** Copies entry [node] out: the readers other than zip's take a file, from its start. */
    private fun stageNested(outer: Source, node: Node): File {
        val dir = nestedDir()
        if (node.size > 0L && node.size > dir.usableSpace - STAGE_SPACE_FLOOR) {
            throw IOException("Not enough free space to open ${node.name}")
        }
        val staged = File.createTempFile("nested-", stageSuffix(node.name), dir)
        staged.deleteOnExit()
        try {
            openNode(outer, node).use { input -> staged.outputStream().use { input.copyTo(it) } }
        } catch (e: Exception) {
            staged.delete()
            throw e
        }
        return staged
    }

    /**
     * Where copies go. Those a previous run left behind are removed the first time: Android
     * ends a process without running its exit hooks.
     */
    private fun nestedDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", NESTED_DIR)
        if (nestedDirSwept.compareAndSet(false, true)) dir.listFiles()?.forEach { it.delete() }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        return dir
    }

    /** Forgets the archives used longest ago, and deletes their copies. */
    private fun trimNested(keep: NestedSlot) {
        val dropped = ArrayList<Source>()
        synchronized(nested) {
            var staged = nested.values.count { it.source?.staged == true }
            val eldestFirst = nested.entries.iterator()
            while (eldestFirst.hasNext() && (nested.size > MAX_NESTED || staged > MAX_STAGED)) {
                val slot = eldestFirst.next().value
                if (slot === keep) continue
                val source = slot.source
                val isStaged = source?.staged == true
                if (nested.size <= MAX_NESTED && !isStaged) continue
                eldestFirst.remove()
                if (isStaged) staged--
                if (source != null) dropped += source
            }
        }
        for (source in dropped) {
            if (!source.staged) continue
            source.file.delete()
            synchronized(cache) { cache.remove(source.key) }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    private fun resolveTarget(dir: XEntry): Pair<String, String> = when (XId.schemeOf(dir.id)) {
        // An ARCHIVE entry on the file scheme, routed here via FsRegistry.resolveScheme.
        XId.SCHEME_FILE -> (dir.localPath ?: dir.path) to ""
        XId.SCHEME_ZIP -> XId.zipArchivePath(dir.id) to XId.zipInnerPath(dir.id)
        else -> throw IOException("Not an archive: ${dir.name}")
    }

    private fun followsIntoBin(path: String): Boolean {
        val roots = volumeRoots()
        return TrashPaths.isVolumeBinSymlink(path, roots) || TrashPaths.crossesVolumeBin(path, roots)
    }

    private data class StagedGrant(val file: File, val size: Long, val mtime: Long)

    private val stagedGrants = HashMap<String, StagedGrant>()
    private val stagedGrantLock = Any()

    private fun requireArchiveFile(path: String): File {
        val file = File(path)
        // File.isFile and the native readers follow links. A bin symlink must not open the
        // live target.
        if (followsIntoBin(path)) {
            throw IOException("Cannot open ${file.name}")
        }
        if (file.isFile) return file
        return stageGrantArchive(file) ?: throw IOException("Archive not found: ${file.name}")
    }

    /** The native readers need a real file. Reuse a staged copy only while size and mtime match. */
    private fun stageGrantArchive(file: File): File? {
        val path = file.absolutePath
        val stamp = grantStamp(file)
        if (stamp != null) {
            synchronized(stagedGrantLock) {
                val cached = stagedGrants[path]
                if (cached != null && cached.file.isFile &&
                    cached.size == stamp.first && cached.mtime == stamp.second
                ) {
                    return cached.file
                }
            }
        }
        val input = openGrant(file) ?: return null
        val staged = File.createTempFile("xfiles-arc-", stageSuffix(file.name))
        staged.deleteOnExit()
        try {
            input.use { source -> staged.outputStream().use { dest -> source.copyTo(dest) } }
        } catch (error: IOException) {
            staged.delete()
            throw error
        }
        if (stamp == null) return staged
        synchronized(stagedGrantLock) {
            val current = stagedGrants[path]
            if (current != null && current.file.isFile &&
                current.size == stamp.first && current.mtime == stamp.second
            ) {
                staged.delete()
                return current.file
            }
            stagedGrants[path] = StagedGrant(staged, stamp.first, stamp.second)
            if (current != null) current.file.delete()
        }
        return staged
    }

    /** Compound tar suffixes must survive; format detection reads the staged name. */
    private fun stageSuffix(name: String): String {
        val lower = name.lowercase()
        val compound = TAR_SUFFIXES.firstOrNull { lower.endsWith(it) }
        if (compound != null) return compound
        val suffix = name.substringAfterLast('.', "")
        return if (suffix.isNotEmpty() && suffix.length <= 8 && '.' !in suffix) ".$suffix" else ".bin"
    }

    private fun readOnly(): IOException = IOException("Archives are read-only")

    private fun Exception.asCannotOpen(source: Source): IOException =
        this as? IOException ?: IOException("Cannot open archive ${source.name}", this)

    private fun closeQuietly(closeable: Closeable) {
        try {
            closeable.close()
        } catch (_: IOException) {
            // Best-effort cleanup on a failure path.
        }
    }

    /** Forwards reads to [base]; closing also closes [alsoClose] (e.g. the backing archive). */
    private class ResourceClosingInputStream(
        base: InputStream,
        private val alsoClose: Closeable,
    ) : FilterInputStream(base) {
        override fun close() {
            try {
                super.close()
            } finally {
                alsoClose.close()
            }
        }
    }

    private companion object {
        const val MAX_CACHED_ARCHIVES = 8

        /** Archives inside one another that a path may go through. */
        const val MAX_NESTING = 8

        /** Inner archives remembered, and how many of them may be copies in the cache. */
        const val MAX_NESTED = 16
        const val MAX_STAGED = 2

        const val NESTED_DIR = "xfiles-nested"

        /** One sweep per process, however many file systems it makes. */
        val nestedDirSwept = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Free space a copy must leave. */
        const val STAGE_SPACE_FLOOR = 128L * 1024 * 1024

        val ZIP_EXTENSIONS = setOf("zip", "zipx", "jar", "apk", "aab")

        /** Compressed tars named with one extension. */
        val TAR_EXTENSIONS = setOf("tgz", "taz", "tbz", "tbz2", "txz", "tzst", "tlz")

        /** Compressed tars named with two. */
        val TAR_SUFFIXES = listOf(
            ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst", ".tar.lz4", ".tar.lz", ".tar.lzma", ".tar.z",
        )

        /** One compressed file each. */
        val SINGLE_EXTENSIONS = setOf("gz", "bz2", "xz", "zst", "lz4", "lz", "lzma", "z")
    }
}
