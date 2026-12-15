package app.local1st.files.ui.browser

import kotlin.math.ceil
import kotlin.math.floor

/**
 * A folder that opened or closed between two lists: [inserted] rows of its own came after it, or
 * [removed] went. [oldFolder] and [newFolder] are its places in the two lists.
 */
internal data class FolderEdit(val oldFolder: Int, val newFolder: Int, val removed: Int, val inserted: Int)

/**
 * The folders that opened or closed between two lists, from the top down: none when the lists have
 * the same rows, null when anything else changed. Opening a folder can close the one beside it.
 */
internal fun folderEdits(old: List<TreeNode>, new: List<TreeNode>): List<FolderEdit>? {
    val edits = ArrayList<FolderEdit>()
    var i = 0
    var j = 0
    while (true) {
        while (i < old.size && j < new.size && old[i].key == new[j].key) {
            i++
            j++
        }
        if (i == old.size && j == new.size) return edits
        if (j == 0) return null
        val folder = new[j - 1]
        val removed = rowsInside(old, i, folder.depth)
        val inserted = rowsInside(new, j, folder.depth)
        // A folder with rows both gone and come has other contents now; it did not open or close.
        if ((removed > 0) == (inserted > 0) || folder.expanded != (inserted > 0)) return null
        edits += FolderEdit(i - 1, j - 1, removed, inserted)
        i += removed
        j += inserted
    }
}

/** How many rows from [first] on are deeper than [depth]. */
private fun rowsInside(rows: List<TreeNode>, first: Int, depth: Int): Int {
    var end = first
    while (end < rows.size && rows[end].depth > depth) end++
    return end - first
}

/** The place in the new list of the row at [index] in the old one, or -1 when it went. */
internal fun List<FolderEdit>.newIndex(index: Int): Int {
    var moved = 0
    for (edit in this) {
        if (index <= edit.oldFolder) break
        if (index <= edit.oldFolder + edit.removed) return -1
        moved += edit.inserted - edit.removed
    }
    return index + moved
}

/**
 * Where the new list's first row goes, in pixels from the top of the pane, given that the old
 * list's is at [top] and its rows [inSight] show. The first of these stays where it is. When it
 * goes, as a folder above the pane closes, the one at [focus] stays, the folder last tapped, or
 * else the first that does not go. With none of them left, the closed folder comes to the top. No
 * further than the list can scroll: [newCount] rows of [rowHeight] px in a [viewport] with these
 * paddings.
 */
internal fun topAfter(
    edits: List<FolderEdit>,
    top: Long,
    inSight: IntRange,
    focus: Int,
    newCount: Int,
    rowHeight: Int,
    viewport: Int,
    topPadding: Int,
    bottomPadding: Int,
): Long {
    val stays = when {
        edits.newIndex(inSight.first) >= 0 -> inSight.first
        focus in inSight && edits.newIndex(focus) >= 0 -> focus
        else -> inSight.firstOrNull { edits.newIndex(it) >= 0 }
    }
    val wanted = if (stays != null) {
        top + (stays - edits.newIndex(stays)).toLong() * rowHeight
    } else {
        topPadding - edits[0].newFolder.toLong() * rowHeight
    }
    val least = minOf(topPadding.toLong(), viewport - bottomPadding - newCount.toLong() * rowHeight)
    return wanted.coerceIn(least, topPadding.toLong())
}

/**
 * Where rows next to each other show right now: the [rows] of the old list, the first at [y] px from
 * the top of the pane. With no [rows], they have left the list already: [gone] are their keys, after
 * the first [skipped] rows of their folder.
 */
internal class RowsNow(
    val rows: IntRange,
    val y: Double,
    val alpha: Float = 1f,
    val gone: List<String> = emptyList(),
    val skipped: Int = 0,
)

/** Rows next to each other that move and fade together. In a plan, later bands cover earlier ones. */
internal class RowBand(
    /** The rows' places in the new list. Empty when they leave it. */
    val rows: IntRange,
    /** The keys of those that are in sight at some time. */
    val shown: List<String>,
    /** How many of [rows] come before them, or how many of their folder's when they leave the list. */
    val skipped: Int,
    /** Where the first of [shown] ends up, in pixels from the top of the pane. */
    val top: Float,
    /** How far from there it starts. */
    val offset: Float,
    val fromAlpha: Float,
    val toAlpha: Float,
    /** Whether one of the folders that open or close is in it. */
    val hasFolder: Boolean,
) {
    /** Whether the rows neither move nor fade. */
    val rests: Boolean get() = offset == 0f && fromAlpha == 1f && toAlpha == 1f
}

/**
 * The row to ask LazyListState for, and how far it is to be scrolled, so that the list's first row
 * is [top] px from the top of the pane: the first row below the header, or the one after it when
 * the list has been scrolled to just that [row] and [offset] already. It would then keep its item
 * animations, which it forgets when asked for another position.
 */
internal fun scrollPositionFor(
    top: Long,
    topPadding: Int,
    rowHeight: Int,
    lastRow: Int,
    row: Int,
    offset: Int,
): Pair<Int, Int> {
    val first = ((topPadding - top) / rowHeight).coerceIn(0L, lastRow.toLong()).toInt()
    val scrolled = (topPadding - top - first.toLong() * rowHeight).toInt()
    return when {
        first != row || scrolled != offset -> first to scrolled
        first < lastRow -> first + 1 to scrolled - rowHeight
        else -> first - 1 to scrolled + rowHeight
    }
}

/**
 * How the rows get from where they show [now] to their places in the new list, whose first row goes
 * to [newTop]. Rows that stay slide there, each run of them as one band. The rows of a folder that
 * opens fade in, and those of one that closes fade out, right below the folder wherever it goes, and
 * the band after them slides over them. What is out of sight waits or stops just outside the pane,
 * however far away its place is, but never over the band before it.
 */
internal fun folderMotionBands(
    now: List<RowsNow>,
    edits: List<FolderEdit>,
    newTop: Long,
    rowHeight: Int,
    viewport: Int,
    oldKey: (Int) -> String,
    newKey: (Int) -> String,
): List<RowBand> {
    val runs = cutIntoRuns(now, edits, newTop, rowHeight, oldKey, newKey)
    val staying = runs.filter { it.kind == RunKind.Stays }
    var below = viewport.toDouble()
    var belowAfter = below
    for (run in staying) {
        run.from = minOf(run.from, below)
        run.to = minOf(run.to, belowAfter)
        below = maxOf(below, run.from + run.height)
        belowAfter = maxOf(belowAfter, run.to + run.height)
    }
    // The first row in sight can stick out at the top: what waits above ends where that begins.
    var above = minOf(0.0, now.firstNotNullOfOrNull { it.firstInSight(rowHeight) } ?: 0.0)
    var aboveAfter = minOf(0.0, RowsNow(0..Int.MAX_VALUE - 1, newTop.toDouble()).firstInSight(rowHeight) ?: 0.0)
    for (run in staying.asReversed()) {
        run.from = maxOf(run.from, above - run.height)
        run.to = maxOf(run.to, aboveAfter - run.height)
        above = minOf(above, run.from)
        aboveAfter = minOf(aboveAfter, run.to)
    }
    // The rows of a folder hang below it.
    var folder: Run? = null
    for (run in runs) when (run.kind) {
        RunKind.Stays -> folder = run
        RunKind.Goes -> run.to = run.from + (folder?.let { it.to - it.from } ?: 0.0)
        RunKind.Comes -> {
            // A folder above the pane stops nearer to it than its place: its rows still go to theirs.
            val under = folder!!.to + folder.height
            val place = (newTop + run.rows.first.toLong() * rowHeight).toDouble()
            run.to = if (place < under) maxOf(place, under - run.height) else under
            if (run.from.isNaN()) run.from = run.to + folder.from - folder.to
        }
    }
    return runs.map { it.band(edits, rowHeight, viewport) }
}

private enum class RunKind { Stays, Comes, Goes }

/** [count] rows next to each other with the same way to go: the first is [from] and then [to] px from the top. */
private class Run(
    val kind: RunKind,
    /** Their places in the new list; none for rows that go. */
    val rows: IntRange,
    val count: Int,
    rowHeight: Int,
    var from: Double,
    var to: Double,
    val fromAlpha: Float,
    /** How many of their folder's rows come before them, for rows that go. */
    val before: Int,
    val key: (Int) -> String,
) {
    val height = count.toDouble() * rowHeight

    fun band(edits: List<FolderEdit>, rowHeight: Int, viewport: Int): RowBand {
        fun first(y: Double) = floor(-y / rowHeight).coerceIn(0.0, count.toDouble()).toInt()
        fun end(y: Double) = ceil((viewport - y) / rowHeight).coerceIn(0.0, count.toDouble()).toInt()
        // Rows that go only fade: none of them comes into sight any more.
        val goes = kind == RunKind.Goes
        val first = if (goes) first(from) else minOf(first(from), first(to))
        val end = if (goes) end(from) else maxOf(end(from), end(to))
        return RowBand(
            rows = rows,
            shown = (first until end).map(key),
            skipped = before + first,
            top = (to + first.toDouble() * rowHeight).toFloat(),
            offset = (from - to).toFloat(),
            fromAlpha = fromAlpha,
            toAlpha = if (goes) 0f else 1f,
            hasFolder = edits.any { it.newFolder in rows },
        )
    }
}

/** The runs from the top down, where they are and, for those that stay, where the new list has them. */
private fun cutIntoRuns(
    now: List<RowsNow>,
    edits: List<FolderEdit>,
    newTop: Long,
    rowHeight: Int,
    oldKey: (Int) -> String,
    newKey: (Int) -> String,
): List<Run> {
    val runs = ArrayList<Run>()
    var fadedIn: RowsNow? = null
    now.forEachIndexed { n, part ->
        if (part.rows.isEmpty()) {
            // Still on their way out, unless they have just been taken up again below.
            if (part !== fadedIn) {
                runs += Run(
                    RunKind.Goes, IntRange.EMPTY, part.gone.size, rowHeight,
                    part.y, Double.NaN, part.alpha, part.skipped,
                ) { part.gone[it] }
            }
            return@forEachIndexed
        }
        var i = part.rows.first
        while (i <= part.rows.last) {
            val first = i
            val y = part.y + (first - part.rows.first).toDouble() * rowHeight
            val closing = edits.firstOrNull { first in it.oldFolder + 1..it.oldFolder + it.removed }
            if (closing != null) {
                val last = minOf(part.rows.last, closing.oldFolder + closing.removed)
                runs += Run(
                    RunKind.Goes, IntRange.EMPTY, last - first + 1, rowHeight,
                    y, Double.NaN, part.alpha, first - closing.oldFolder - 1,
                ) { oldKey(first + it) }
                i = last + 1
                continue
            }
            val next = edits.firstOrNull { it.oldFolder >= first }
            val last = minOf(part.rows.last, next?.oldFolder ?: Int.MAX_VALUE)
            val start = edits.newIndex(first)
            runs += Run(
                RunKind.Stays, start..start + last - first, last - first + 1, rowHeight,
                y, (newTop + start.toLong() * rowHeight).toDouble(), part.alpha, 0,
            ) { newKey(start + it) }
            i = last + 1
            if (next != null && last == next.oldFolder && next.inserted > 0) {
                val own = next.newFolder + 1
                // Opened again before its rows had faded out, and still with the same ones.
                val again = now.getOrNull(n + 1)?.takeIf {
                    it.rows.isEmpty() && it.skipped == 0 && it.gone.size in 1..next.inserted &&
                        it.gone.first() == newKey(own) && it.gone.last() == newKey(own + it.gone.size - 1)
                }
                fadedIn = again
                runs += Run(
                    RunKind.Comes, own until own + next.inserted, next.inserted, rowHeight,
                    again?.y ?: Double.NaN, Double.NaN,
                    again?.alpha ?: 0f, 0,
                ) { newKey(own + it) }
            }
        }
    }
    return runs
}

/** Where the first of these rows is that is not all above the pane, if any. */
private fun RowsNow.firstInSight(rowHeight: Int): Double? {
    val count = if (rows.isEmpty()) gone.size.toDouble() else rows.last - rows.first + 1.0
    val row = floor(-y / rowHeight).coerceAtLeast(0.0)
    return if (row < count) y + row * rowHeight else null
}

/** Where the rows of [bands] show once they have come [progress] of their way, for a plan that takes over. */
internal fun rowsNow(bands: List<RowBand>, progress: Float, rowHeight: Int): List<RowsNow> = bands.map {
    val y = it.top + it.offset * (1.0 - progress)
    RowsNow(
        rows = it.rows,
        y = if (it.rows.isEmpty()) y else y - it.skipped.toDouble() * rowHeight,
        alpha = it.fromAlpha + (it.toAlpha - it.fromAlpha) * progress,
        gone = if (it.rows.isEmpty()) it.shown else emptyList(),
        skipped = it.skipped,
    )
}
