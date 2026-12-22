package app.local1st.files.ui.browser

import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId

/** What a click does to the selection. */
enum class RowPick {
    /** Adds the row, or takes it away. */
    TOGGLE,

    /** Selects the rows from the last one picked to this one, and nothing else. */
    RANGE,

    /** Adds the rows from the last one picked to this one. */
    ADD_RANGE,
}

/** What a click with these keys held picks, or null for a plain click, which opens the row. */
internal fun PointerKeyboardModifiers.rowPick(): RowPick? = when {
    isShiftPressed -> if (isCtrlPressed) RowPick.ADD_RANGE else RowPick.RANGE
    isCtrlPressed -> RowPick.TOGGLE
    else -> null
}

/**
 * Ids of the rows from [from] to [to], in either direction. A folder and what is in it are never
 * selected together (see [PaneController.toggleSelect]), so an open folder stands for its rows
 * when the range holds them all, or when it is the range's last row; when the range ends among
 * them, only those in the range are selected.
 */
internal fun rowRange(
    nodes: List<TreeNode>,
    from: Int,
    to: Int,
    selectable: (XEntry) -> Boolean,
): Set<String> {
    val last = maxOf(from, to)
    val ids = LinkedHashSet<String>()
    var i = minOf(from, to)
    while (i <= last) {
        val node = nodes[i]
        var end = i + 1
        while (end < nodes.size && nodes[end].depth > node.depth) end++
        if (selectable(node.entry) && (i == last || end - 1 <= last)) {
            ids += node.entry.id
            i = end
        } else {
            i++
        }
    }
    return ids
}

/** This selection with [range] added, less what is above or inside the added rows. */
internal fun Set<String>.withRange(range: Set<String>): Set<String> {
    val above = HashSet<String>()
    for (id in range) {
        var parent = XId.parent(id)
        while (parent != null && above.add(parent)) parent = XId.parent(parent)
    }
    return filterTo(HashSet()) { id ->
        id !in above && generateSequence(XId.parent(id)) { XId.parent(it) }.none { it in range }
    }.apply { addAll(range) }
}

/**
 * The rows that "select all" is for: those beside [picked], the row picked last, or else those in
 * the [focused] folder. A closed folder shows no rows of its own, so then it is those beside it.
 */
internal fun rowsToSelectAll(
    nodes: List<TreeNode>,
    picked: TreeNode?,
    focused: TreeNode?,
): List<TreeNode> {
    val parentKey = when {
        picked != null -> picked.parentKey
        focused == null -> return emptyList()
        focused.hasChildRows -> focused.key
        else -> focused.parentKey
    }
    return nodes.filter { it.parentKey == parentKey }
}

private val TreeNode.parentKey: String get() = key.removeSuffix(treeRowKey("", entry.id))
