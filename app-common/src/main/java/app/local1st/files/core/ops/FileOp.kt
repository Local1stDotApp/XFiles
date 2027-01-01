package app.local1st.files.core.ops

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import java.text.BreakIterator

/** A long-running file operation submitted to the [OperationEngine]. */
sealed interface FileOp {
    val sources: List<XEntry>

    /** Copy or move [sources] into [destDir]. Copying out of an archive extracts it. */
    data class Copy(
        override val sources: List<XEntry>,
        val destDir: XEntry,
        val move: Boolean = false,
    ) : FileOp

    /**
     * Delete [sources]. A local file on a writable volume is moved to that volume's
     * Recycle Bin unless [permanent] is set. [permanent] is only the user's explicit
     * choice. [mustTrash] means every source was confirmed for the bin.
     * [trashableIds] are the mixed-confirm ids that were trashable then; those
     * must not be unlinked if a later mount list cannot take them.
     */
    data class Delete(
        override val sources: List<XEntry>,
        val permanent: Boolean = false,
        val mustTrash: Boolean = false,
        val trashableIds: Set<String> = emptySet(),
    ) : FileOp

    /** Put Recycle Bin items back at their original paths. */
    data class Restore(override val sources: List<XEntry>) : FileOp

    /** Pack [sources] into a new zip inside [destDir], named [archiveName], or numbered if that is taken. */
    data class Compress(
        override val sources: List<XEntry>,
        val destDir: XEntry,
        val archiveName: String,
    ) : FileOp

    /** Extract [archive]'s contents into [destDir] (parallel fast path for zip/apk/jar). */
    data class Extract(
        val archive: XEntry,
        val destDir: XEntry,
    ) : FileOp {
        override val sources: List<XEntry> get() = listOf(archive)
    }
}

enum class OpState {
    SCANNING, RUNNING, AWAITING_CONFLICT, DONE, FAILED, CANCELLED;

    /** The last state of an operation. */
    val isOver: Boolean get() = this >= DONE
}

data class OpProgress(
    val title: String,
    val state: OpState = OpState.SCANNING,
    val totalBytes: Long = 0,
    val doneBytes: Long = 0,
    val totalItems: Int = 0,
    val doneItems: Int = 0,
    val currentItem: String = "",
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0) (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        else if (totalItems > 0) doneItems.toFloat() / totalItems
        else 0f
}

/** Raised to the UI when a destination name already exists. */
data class Conflict(
    val source: XEntry,
    val existingName: String,
)

enum class ConflictChoice { SKIP, OVERWRITE, RENAME }

data class ConflictResolution(
    val choice: ConflictChoice,
    val applyToAll: Boolean = false,
)

/**
 * Move copies then deletes the source. Pane roots and virtual nodes cannot be deleted as a
 * unit (SAF location roots, volumes, `/`, apps), so they are copy-only. Rename and delete
 * use the same rule.
 */
internal fun canMoveSource(entry: XEntry): Boolean =
    entry.canWrite &&
        (entry.kind == EntryKind.DIR ||
            entry.kind == EntryKind.FILE ||
            entry.kind == EntryKind.ARCHIVE)

/** In-app text editing is a local-file path; SAF/root entries open as a read-only stream. */
internal fun canEditCreatedTextFile(entry: XEntry): Boolean =
    entry.scheme == XId.SCHEME_FILE && entry.canWrite

/**
 * Folder name for an extract. Listings hide a volume's bin, and another spelling
 * is the same directory, so that name is never reused.
 */
internal fun uniqueExtractFolderName(
    desired: String,
    listed: Collection<String>,
    volumeRoot: Boolean,
    caseInsensitive: Boolean = false,
): String {
    val taken: MutableSet<String> = if (caseInsensitive) {
        java.util.TreeSet(String.CASE_INSENSITIVE_ORDER)
    } else {
        HashSet()
    }
    taken += listed
    if (volumeRoot) taken += TrashPaths.DIR_NAME
    var name = desired
    var i = 1
    while (name in taken || (volumeRoot && name.equals(TrashPaths.DIR_NAME, ignoreCase = true))) {
        name = numberedName(desired, i).also { i++ }
    }
    return name
}

/**
 * The name Zip gives an archive of [sources], without asking: the first one's name, a file's
 * type swapped for .zip. A folder's dot is part of its name. Cut to fit [MAX_NAME_BYTES].
 */
internal fun zipNameFor(sources: List<XEntry>): String {
    val first = sources.first()
    val stem = (if (first.isDir) first.name else first.name.substringBeforeLast('.').ifBlank { first.name })
        .ifBlank { "archive" }
    val room = MAX_NAME_BYTES - ".zip".length
    return (if (stem.utf8Size() <= room) stem else cutBetweenCharacters(stem, room).trimEnd()) + ".zip"
}

/**
 * The longest name every local file system here takes: ext4 and f2fs count 255 bytes of UTF-8,
 * and FAT counts 255 UTF-16 units, which such a name never exceeds.
 */
internal const val MAX_NAME_BYTES = 255

/**
 * "[stem] ([number])[ext]". A name near [MAX_NAME_BYTES] has no room for the number, and
 * creating it would fail, so the stem is cut short between two characters until it fits.
 */
internal fun numberedName(stem: String, number: Int, ext: String = ""): String {
    val suffix = " ($number)$ext"
    val room = MAX_NAME_BYTES - suffix.utf8Size()
    // An extension that leaves no room for the stem is cut as part of it.
    if (room <= 0 && ext.isNotEmpty()) return numberedName(stem + ext, number)
    if (stem.utf8Size() <= room) return stem + suffix
    return cutBetweenCharacters(stem, room).trimEnd() + suffix
}

/** [name], numbered until it is none of [taken]: `report (1).txt`. */
internal fun uniqueName(name: String, isDir: Boolean, taken: Set<String>): String {
    val dot = if (isDir) -1 else name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    var i = 1
    while (true) {
        val candidate = numberedName(stem, i, ext)
        if (candidate !in taken) return candidate
        i++
    }
}

private fun String.utf8Size(): Int = encodeToByteArray().size

/** The longest start of [text] within [maxBytes] of UTF-8 that keeps each character whole. */
private fun cutBetweenCharacters(text: String, maxBytes: Int): String {
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    var end = 0
    var bytes = 0
    var next = characters.next()
    while (next != BreakIterator.DONE) {
        bytes += text.substring(end, next).utf8Size()
        if (bytes > maxBytes) break
        end = next
        next = characters.next()
    }
    return text.substring(0, end)
}
