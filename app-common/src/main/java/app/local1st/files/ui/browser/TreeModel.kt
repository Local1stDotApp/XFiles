package app.local1st.files.ui.browser

import androidx.compose.runtime.Immutable
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId

/**
 * Size and modification time of [id], or this list when [id] is absent or already current.
 * A folder takes only the time: its row's size is not a file length, and a root's may be its
 * volume's. An unchanged list is the same instance: the pane sort cache keys on that identity.
 */
internal fun List<XEntry>.withFileMetadata(id: String, size: Long, mtime: Long): List<XEntry> {
    val index = indexOfFirst { it.id == id }
    if (index < 0) return this
    val current = this[index]
    if (current.mtime == mtime && (current.isDir || current.size == size)) return this
    val updated = ArrayList(this)
    updated[index] = if (current.isDir) current.copy(mtime = mtime) else current.copy(size = size, mtime = mtime)
    return updated
}

/**
 * The same patch in every cached directory. A directory that does not contain [id] keeps its list.
 */
internal fun Map<String, List<XEntry>>.withFileMetadata(
    id: String,
    size: Long,
    mtime: Long,
): Map<String, List<XEntry>> {
    var changed: MutableMap<String, List<XEntry>>? = null
    for ((dir, kids) in this) {
        val updated = kids.withFileMetadata(id, size, mtime)
        if (updated !== kids) {
            if (changed == null) changed = LinkedHashMap(this)
            changed[dir] = updated
        }
    }
    return changed ?: this
}

/**
 * [fresh]'s time and item counts over its folder rows in every cached listing, for a folder that
 * changed after its parent was listed. A listing without such a change keeps its instance.
 */
internal fun Map<String, List<XEntry>>.withFolderRow(fresh: XEntry): Map<String, List<XEntry>> {
    var changed: MutableMap<String, List<XEntry>>? = null
    for ((dir, kids) in this) {
        val index = kids.indexOfFirst { it.id == fresh.id }
        if (index < 0) continue
        val row = kids[index]
        val updated = row.copy(
            mtime = fresh.mtime,
            childCountHint = fresh.childCountHint,
            hiddenChildCountHint = fresh.hiddenChildCountHint,
        )
        if (!row.isDir || updated == row) continue
        if (changed == null) changed = LinkedHashMap(this)
        changed[dir] = ArrayList(kids).apply { set(index, updated) }
    }
    return changed ?: this
}

/** Prefer a live listing's visible size over a stale hint once this directory has been listed. */
internal fun XEntry.withListedChildCount(listed: List<XEntry>?, showHidden: Boolean): XEntry {
    if (!isDir || badge != null) return this
    val n = if (listed != null) {
        listed.count { showHidden || !it.hidden }
    } else if (childCountHint < 0) {
        return this
    } else if (showHidden) {
        childCountHint
    } else {
        (childCountHint - hiddenChildCountHint).coerceAtLeast(0)
    }
    return if (childCountHint == n) this else copy(childCountHint = n)
}

/**
 * Names of the folders on [focusedDirId]'s path that have rows in the tree, by id. An id can
 * be opaque (a document id in a picked folder), so its name only comes from the listing.
 */
fun focusedPathNames(focusedDirId: String?, nodes: List<TreeNode>): Map<String, String> {
    val path = generateSequence(focusedDirId) { XId.parent(it) }.toHashSet()
    return nodes.filter { it.entry.id in path }.associate { it.entry.id to it.entry.name }
}

/**
 * How many rows after the focused folder's own rows its pane keeps composed: enough to fill a phone
 * screen below the folder once it closes.
 */
internal const val ROWS_KEPT_AFTER_FOCUS = 16

/**
 * Up to [max] rows that follow the focused folder, past its own rows while it is open. Opening the
 * folder pushes them off screen and closing it brings them back. They are the same rows whether it
 * is open or closed, so a list that keeps them composed keeps the same rows as the folder opens and
 * closes, and changes them only when the focus moves.
 */
internal fun rowsAfterFocusedFolder(
    nodes: List<TreeNode>,
    focusedId: String?,
    max: Int = ROWS_KEPT_AFTER_FOCUS,
): IntRange {
    val end = focusedFolderEnd(nodes, focusedId)
    if (end < 0) return IntRange.EMPTY
    return end until minOf(end + max, nodes.size)
}

/**
 * Whether the list's add-location row, which comes after its last row, is one of the rows after
 * the focused folder that [rowsAfterFocusedFolder] counts up to [max].
 */
internal fun keepsAddLocationRow(
    nodes: List<TreeNode>,
    focusedId: String?,
    max: Int = ROWS_KEPT_AFTER_FOCUS,
): Boolean {
    val end = focusedFolderEnd(nodes, focusedId)
    return end >= 0 && nodes.size - end < max
}

/**
 * Whether the rows [kept] composed are out of sight, with other rows between them and those the
 * list shows, [shown].
 */
internal fun areOutOfSight(kept: IntRange, shown: IntRange): Boolean =
    !kept.isEmpty() && (kept.first > shown.last + 1 || kept.last < shown.first - 1)

/** The index after the focused folder's own rows, or -1 when it has no row. */
private fun focusedFolderEnd(nodes: List<TreeNode>, focusedId: String?): Int {
    if (focusedId == null) return -1
    val folder = nodes.indexOfFirst { it.entry.id == focusedId }
    if (folder < 0) return -1
    val depth = nodes[folder].depth
    var end = folder + 1
    while (end < nodes.size && nodes[end].depth > depth) end++
    return end
}

/** One visible row of a pane's flattened tree. */
@Immutable
data class TreeNode(
    val entry: XEntry,
    /**
     * Position-unique list key. An entry id alone is not unique across the whole tree:
     * a removable volume root (`file:///storage/UUID`) also appears as a child of `/storage`
     * under the filesystem `Root`, so keying a LazyColumn by id would crash. Qualifying with
     * the parent container id disambiguates (a name is unique within one parent).
     */
    val key: String,
    val depth: Int,
    val expanded: Boolean,
    val loading: Boolean,
    /**
     * Ancestor guide lines: guides[d] is true when a vertical line should be drawn
     * at depth d because that ancestor has more siblings below.
     */
    val guides: List<Boolean>,
    val isLastChild: Boolean,
    val error: String? = null,
    /** True when the rows right below are this node's children. */
    val hasChildRows: Boolean = false,
)

/**
 * The tree lines one row draws. As in X-plore, only the focused folder's branch has any: the
 * path down to it from its root, and the guides inside it. Elsewhere rows rely on indentation.
 */
@Immutable
sealed interface BranchLines {
    data object None : BranchLines

    /** The path passes this row on its way from the folder at [level] to that folder's next one. */
    data class Through(val level: Int) : BranchLines

    /** A folder on the path, the focused one included. */
    data object Path : BranchLines

    /** A row inside the focused folder at [focusDepth]: only guides deeper than it are drawn. */
    data class Inside(val focusDepth: Int) : BranchLines
}

/** The [BranchLines] of each row of [nodes] when the row at [focusIndex] is the focused folder. */
internal fun branchLines(nodes: List<TreeNode>, focusIndex: Int): List<BranchLines> {
    val out = MutableList<BranchLines>(nodes.size) { BranchLines.None }
    if (focusIndex !in nodes.indices) return out
    out[focusIndex] = BranchLines.Path
    // Rows are in pre-order, so a row's parent is the nearest earlier row one level up.
    var child = focusIndex
    for (i in focusIndex - 1 downTo 0) {
        if (nodes[child].depth == 0) break
        if (nodes[i].depth < nodes[child].depth) {
            out[i] = BranchLines.Path
            val through = BranchLines.Through(nodes[i].depth)
            for (r in i + 1 until child) out[r] = through
            child = i
        }
    }
    val focusDepth = nodes[focusIndex].depth
    val inside = BranchLines.Inside(focusDepth)
    var r = focusIndex + 1
    while (r < nodes.size && nodes[r].depth > focusDepth) out[r++] = inside
    return out
}

@Immutable
data class PaneUiState(
    val nodes: List<TreeNode> = emptyList(),
    val selection: Set<String> = emptySet(),
    val focusedDirId: String? = null,
    /** A revealed search hit, marked until the user next touches the pane. */
    val highlightedId: String? = null,
    val loadingRoots: Boolean = true,
    /** Initial LazyColumn row, available only with the matching settled tree snapshot. */
    val initialScrollIndex: Int? = null,
    /** Internal barrier used to publish a fully restored tree and its initial row together. */
    val treeVersion: Long = 0,
    /** False while saved off-path branches are still reconciling behind the first frame. */
    val startupSettled: Boolean = false,
    /** True only while rows come from the visual cache and must not be used for file actions. */
    val snapshotOnly: Boolean = false,
)
