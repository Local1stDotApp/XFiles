package app.local1st.files.core.fs

import java.io.InputStream
import java.io.OutputStream

/**
 * A mounted filesystem implementation, keyed by id scheme.
 * All methods are blocking-IO and must be called on Dispatchers.IO
 * (implementations may assume that; callers use [kotlinx.coroutines.withContext]).
 */
interface XFileSystem {
    val scheme: String

    /** List children of a container entry (dir, archive, archive-dir, apps root). */
    @Throws(java.io.IOException::class)
    fun list(dir: XEntry): List<XEntry>

    /**
     * [list] for a search walk. An implementation may leave out what only a browser row shows,
     * such as [XEntry.childCountHint], when that costs extra I/O per child.
     *
     * [fromOwnListing] says this file system's own [listForSearch] of the parent returned
     * [dir], so a check it made on that row need not run again.
     */
    @Throws(java.io.IOException::class)
    fun listForSearch(dir: XEntry, fromOwnListing: Boolean = false): List<XEntry> = list(dir)

    /**
     * Gives [into] what is inside [dir], for the size of a folder (see [FolderCount]). A folder
     * in it is handed over to be tallied by a call of its own, unless this file system can add up
     * everything below [dir] faster than folder by folder. A link to a folder is not followed,
     * or the same files would count twice, or for ever.
     *
     * [fromOwnListing] says this file system's own [tally] of the parent handed [dir] over.
     */
    @Throws(java.io.IOException::class)
    fun tally(dir: XEntry, into: FolderTally, fromOwnListing: Boolean = false) {
        for (child in listForSearch(dir, fromOwnListing)) {
            if (child.isDir) into.folder(child) else into.file(child.size)
        }
    }

    /**
     * How many folders [tally] takes at the same time. More than one where a listing spends its
     * time waiting and the file system can wait for several, which is its own to say.
     */
    val tallyThreads: Int get() = 1

    /** Resolve an id back to an entry, or null if it doesn't exist. */
    fun stat(id: String): XEntry?

    /**
     * [stat] of a folder with the item counts its parent's [list] gives the row, for a folder
     * that changed after that listing. Null when [id] is not a folder, or this file system
     * does not count items.
     */
    fun statFolderRow(id: String): XEntry? = null

    @Throws(java.io.IOException::class)
    fun openIn(entry: XEntry): InputStream

    /** Create (or truncate) a file named [name] inside [parentDir]. */
    @Throws(java.io.IOException::class)
    fun openOut(parentDir: XEntry, name: String): OutputStream

    /** Create one empty file without replacing an existing entry of the same name. */
    @Throws(java.io.IOException::class)
    fun createFile(parentDir: XEntry, name: String): XEntry

    @Throws(java.io.IOException::class)
    fun mkdir(parentDir: XEntry, name: String): XEntry

    /** Delete a file, or a directory recursively. */
    @Throws(java.io.IOException::class)
    fun delete(entry: XEntry)

    @Throws(java.io.IOException::class)
    fun rename(entry: XEntry, newName: String): XEntry

    /** Whether write ops (openOut/createFile/mkdir/delete/rename) can work for this entry. */
    fun canWrite(entry: XEntry): Boolean

    /**
     * Same-backend move that must not stream through the device.
     * Return null when this pair cannot be renamed in-place (caller copies then deletes).
     */
    @Throws(java.io.IOException::class)
    fun moveWithin(src: XEntry, destParent: XEntry, name: String): XEntry? = null
}

/** Reject names that could escape the requested parent directory. */
internal fun requireSafeEntryName(name: String) {
    if (name.isEmpty() || name == "." || name == ".." ||
        name.contains('/') || name.contains('\\')
    ) {
        throw java.io.IOException("Invalid name: $name")
    }
}

/** Registry mapping id schemes to filesystems. Populated at app start (see Graph). */
class FsRegistry {
    private val systems = LinkedHashMap<String, XFileSystem>()

    fun register(fs: XFileSystem) {
        systems[fs.scheme] = fs
    }

    fun forScheme(scheme: String): XFileSystem =
        systems[scheme] ?: error("No filesystem registered for scheme '$scheme'")

    fun forId(id: String): XFileSystem = forScheme(XId.schemeOf(id))

    fun forEntry(entry: XEntry): XFileSystem = forScheme(resolveScheme(entry))

    /**
     * Scheme used to *browse into* an entry: an ARCHIVE file entry on the file scheme
     * is listed by the zip filesystem.
     */
    fun resolveScheme(entry: XEntry): String =
        if (entry.kind == EntryKind.ARCHIVE && entry.scheme == XId.SCHEME_FILE) XId.SCHEME_ZIP
        else entry.scheme
}
