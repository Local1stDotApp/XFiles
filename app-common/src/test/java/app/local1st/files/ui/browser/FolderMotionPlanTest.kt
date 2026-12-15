package app.local1st.files.ui.browser

import app.local1st.files.core.fs.XEntry
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderMotionPlanTest {

    private fun row(id: String, depth: Int, expanded: Boolean = false) = TreeNode(
        entry = XEntry(id = id, name = id.substringAfterLast('/'), isDir = true),
        key = id,
        depth = depth,
        expanded = expanded,
        loading = false,
        guides = emptyList(),
        isLastChild = false,
    )

    /** A root with ten folders `f0`..`f9` of twenty rows each, those in [open] open. */
    private fun tree(vararg open: Int, rows: Int = 20): List<TreeNode> = buildList {
        add(row("r", 0, expanded = true))
        for (f in 0 until 10) {
            add(row("f$f", 1, expanded = f in open))
            if (f in open) repeat(rows) { add(row("f$f/$it", 2)) }
        }
    }

    // --- what changed ---

    @Test
    fun aFolderThatOpensOrClosesIsFoundWithItsRows() {
        assertEquals(listOf(FolderEdit(3, 3, removed = 0, inserted = 20)), folderEdits(tree(), tree(2)))
        assertEquals(listOf(FolderEdit(3, 3, removed = 20, inserted = 0)), folderEdits(tree(2), tree()))
        // The last folder of the list too.
        assertEquals(listOf(FolderEdit(10, 10, removed = 0, inserted = 20)), folderEdits(tree(), tree(9)))
    }

    @Test
    fun aFolderThatClosesTheOneBesideItIsFoundWithIt() {
        assertEquals(
            listOf(FolderEdit(3, 3, removed = 0, inserted = 20), FolderEdit(6, 26, removed = 20, inserted = 0)),
            folderEdits(tree(5), tree(2)),
        )
        assertEquals(
            listOf(FolderEdit(3, 3, removed = 20, inserted = 0), FolderEdit(26, 6, removed = 0, inserted = 20)),
            folderEdits(tree(2), tree(5)),
        )
    }

    @Test
    fun sameRowsChangedInsideAreNoEdit() {
        assertEquals(emptyList<FolderEdit>(), folderEdits(tree(2), tree(2).map { it.copy(loading = true) }))
    }

    @Test
    fun anythingElseIsNotAFolderOpeningOrClosing() {
        val rows = tree(2)
        // Part of a folder's rows, another row gone, moved rows, other rows in an open folder, and
        // rows under a folder that says it is closed.
        assertNull(folderEdits(rows, rows.filter { it.key != "f2/7" }))
        assertNull(folderEdits(rows, rows.filter { it.key != "f4" }))
        assertNull(folderEdits(rows, listOf(rows[0], rows[2], rows[1]) + rows.drop(3)))
        assertNull(folderEdits(rows, rows.map { if (it.depth == 2) it.copy(key = it.key + "x") else it }))
        assertNull(folderEdits(tree(), rows.map { if (it.key == "f2") it.copy(expanded = false) else it }))
        assertNull(folderEdits(rows, rows.drop(1)))
    }

    @Test
    fun rowsKeepTrackOfTheirPlaces() {
        val edits = folderEdits(tree(5), tree(2))!!
        assertEquals(listOf(0, 3, 24, 26), listOf(0, 3, 4, 6).map { edits.newIndex(it) })
        assertEquals(listOf(-1, -1, 27), listOf(7, 26, 27).map { edits.newIndex(it) })
    }

    // --- where the list goes ---

    private fun topAfter(
        old: List<TreeNode>,
        new: List<TreeNode>,
        top: Long,
        focus: Int,
        viewport: Int = 1500,
    ) = topAfter(folderEdits(old, new)!!, top, inSight(old, top, viewport), focus, new.size + 1, 100, viewport, 200, 100)

    /** The rows of a list with its first row at [top] that show, the add-location row with them. */
    private fun inSight(rows: List<TreeNode>, top: Long, viewport: Int): IntRange =
        maxOf(0, (-top / 100).toInt())..minOf(rows.size, ((viewport - top - 1) / 100).toInt())

    @Test
    fun theFirstRowInSightStays() {
        assertEquals(200L, topAfter(tree(), tree(2), top = 200, focus = 3))
        // Also under the header: the folder right below it opens and stays too.
        assertEquals(-50L, topAfter(tree(), tree(0), top = -50, focus = 1))
        // A folder above the pane closes: the rows in sight stay.
        assertEquals(-2350L + 2000, topAfter(tree(0, 5), tree(5), top = -2350, focus = 25))
    }

    @Test
    fun theTappedFolderStaysWhenTheFirstRowInSightGoes() {
        // Folder 2's own rows fill the top of the pane; folder 3 below them opens and closes it.
        val top = -1900L
        val after = topAfter(tree(2), tree(3), top, focus = 24)
        assertEquals(top + 24 * 100, after + 4 * 100)
        // Out of sight itself, it lets the first row that does not go stay.
        val closed = topAfter(tree(2), tree(), top - 50, focus = 3, viewport = 800)
        assertEquals(top - 50 + 24 * 100, closed + 4 * 100)
    }

    @Test
    fun aClosedFolderComesToTheTopWhenOnlyItsRowsWereInSight() {
        val rows = tree(2, 8, rows = 60)
        assertEquals(200L - 3 * 100, topAfter(rows, tree(8, rows = 60), top = -2000, focus = 3))
    }

    @Test
    fun aListThatGetsTooShortScrollsBack() {
        // Twelve rows end where a pane of 1500 with 100 below them ends.
        assertEquals(200L, topAfter(tree(9), tree(), top = -800, focus = 10))
        assertEquals(-200L, topAfter(tree(9), tree(), top = -800, focus = 10, viewport = 1100))
    }

    // --- how the rows get there ---

    private val h = 100
    private val viewport = 1500

    private fun key(rows: List<TreeNode>): (Int) -> String = { if (it < rows.size) rows[it].key else "add" }

    private fun plan(now: List<RowsNow>, old: List<TreeNode>, new: List<TreeNode>, newTop: Long) =
        folderMotionBands(now, folderEdits(old, new)!!, newTop, h, viewport, key(old), key(new))

    private fun atRest(rows: List<TreeNode>, top: Long) = listOf(RowsNow(0..rows.size, top.toDouble()))

    private fun RowBand.text() =
        "${shown.firstOrNull()}..${shown.lastOrNull()} ${(top + offset).toInt()}>${top.toInt()} $fromAlpha>$toAlpha"

    @Test
    fun anOpeningFoldersRowsFadeInAsTheRestMakesRoom() {
        assertEquals(
            listOf("r..f2 200>200 1.0>1.0", "f2/0..f2/8 600>600 0.0>1.0", "f3..add 600>1500 1.0>1.0"),
            plan(atRest(tree(), 200), tree(), tree(2), 200).map { it.text() },
        )
        // Only as far as the folder's own rows need.
        assertEquals(
            "f3..add 600>800 1.0>1.0",
            plan(atRest(tree(), 200), tree(), tree(2, rows = 2), 200).last().text(),
        )
    }

    @Test
    fun aClosingFoldersRowsFadeOutAsTheRestSlidesOverThem() {
        assertEquals(
            listOf("r..f2 200>200 1.0>1.0", "f2/0..f2/8 600>600 1.0>0.0", "f3..add 1500>600 1.0>1.0"),
            plan(atRest(tree(2), 200), tree(2), tree(), 200).map { it.text() },
        )
    }

    @Test
    fun openingAFolderClosesTheOneBelowItInOneMotion() {
        val bands = plan(atRest(tree(5, rows = 3), 200), tree(5, rows = 3), tree(2, rows = 4), 200)
        assertEquals(
            listOf(
                "r..f2 200>200 1.0>1.0",
                "f2/0..f2/3 600>600 0.0>1.0",
                "f3..f5 600>1000 1.0>1.0",
                "f5/0..f5/2 900>1300 1.0>0.0",
                "f6..f8 1200>1300 1.0>1.0",
            ),
            bands.map { it.text() },
        )
        assertEquals(listOf(true, false, true, false, false), bands.map { it.hasFolder })
        assertEquals(listOf(true, false, false, false, false), bands.map { it.rests })
    }

    @Test
    fun whatLeavesThePaneStaysInOrder() {
        // The rows between the two folders leave it with the open one's rows and what follows those.
        assertEquals(
            listOf(
                "r..f2 200>200 1.0>1.0",
                "f2/0..f2/8 600>600 0.0>1.0",
                "f3..f5 600>1500 1.0>1.0",
                "f5/0..f5/5 900>1800 1.0>0.0",
            ),
            plan(atRest(tree(5), 200), tree(5), tree(2), 200).filter { it.shown.isNotEmpty() }.map { it.text() },
        )
        val short = plan(atRest(tree(5, rows = 3), 200), tree(5, rows = 3), tree(2), 200)
        assertEquals(listOf("f3..f5 600>1500 1.0>1.0", "f6..f8 1200>1800 1.0>1.0"), listOf(short[2], short[4]).map { it.text() })
    }

    @Test
    fun aClosingFoldersRowsStayBelowItWhenItComesBackIntoThePane() {
        // Folder 0 is just above the pane, the first of its rows sticks out at the top.
        val rows = tree(0)
        val bands = plan(atRest(rows, -299), rows, tree(), 200)
        assertEquals(listOf("r..f0 -299>200 1.0>1.0", "f0/0..f0/15 -99>400 1.0>0.0"), bands.take(2).map { it.text() })
        // Far above it, the folder waits right above the first row in sight instead.
        val far = plan(atRest(rows, -1099), rows, tree(), 200)
        assertEquals(listOf("r..f0 -299>200 1.0>1.0", "f0/8..f0/19 -99>400 1.0>0.0"), far.take(2).map { it.text() })
    }

    @Test
    fun theListIsAskedForTheRowThatComesToItsTop() {
        fun at(top: Long, row: Int, offset: Int) = scrollPositionFor(top, 200, h, lastRow = 30, row, offset)
        assertEquals(0 to 0, at(top = 200, row = 25, offset = 30))
        assertEquals(12 to 40, at(top = 200 - 1240, row = 3, offset = 40))
        // Never for the position it has.
        assertEquals(13 to -60, at(top = 200 - 1240, row = 12, offset = 40))
        assertEquals(29 to 100, at(top = 200 - 3000, row = 30, offset = 0))
    }

    @Test
    fun aFolderTurnsAroundFromWhereItsRowsAre() {
        val closing = plan(atRest(tree(2), 200), tree(2), tree(), 200)
        val back = plan(rowsNow(closing, 0.25f, h), tree(), tree(2), 200)
        assertEquals(
            listOf("r..f2 200>200 1.0>1.0", "f2/0..f2/8 600>600 0.75>1.0", "f3..f5 1275>1500 1.0>1.0"),
            back.map { it.text() },
        )
    }

    @Test
    fun aFolderTurnsAroundThoughOnlyItsLastRowsWereInSight() {
        val rows = tree(0)
        val closing = plan(atRest(rows, -1099), rows, tree(), 200)
        val back = plan(rowsNow(closing, 0.5f, h), tree(), rows, 200)
        // Its first rows fade in below it, not over it; the last ones go on fading out.
        assertEquals(
            listOf("r..f0 -49>200 1.0>1.0", "f0/0..f0/13 150>400 0.0>1.0", "f0/8..f0/19 150>400 0.5>0.0"),
            back.take(3).map { it.text() },
        )
    }

    @Test
    fun aFolderAboveThePaneOpensWithoutAStir() {
        val bands = plan(atRest(tree(), -450), tree(), tree(0), -450L - 2000)
        assertTrue(bands.filter { it.shown.isNotEmpty() }.all { it.rests })
    }

    @Test
    fun aFolderStillClosingGoesOnAsAnotherOpens() {
        val closing = plan(atRest(tree(5, rows = 3), 200), tree(5, rows = 3), tree(), 200)
        val both = plan(rowsNow(closing, 0.5f, h), tree(), tree(2, rows = 4), 200)
        assertEquals(
            listOf(
                "r..f2 200>200 1.0>1.0",
                "f2/0..f2/3 600>600 0.0>1.0",
                "f3..f5 600>1000 1.0>1.0",
                "f5/0..f5/2 900>1300 0.5>0.0",
                "f6..add 1050>1300 1.0>1.0",
            ),
            both.map { it.text() },
        )
    }

    @Test
    fun aHugeFolderPlansOnlyWhatIsInSight() {
        val rows = tree(2, rows = 300_000)
        val bands = plan(atRest(tree(), 200), tree(), rows, 200)
        assertEquals(listOf("r..f2 200>200 1.0>1.0", "f2/0..f2/8 600>600 0.0>1.0", "f3..add 600>1500 1.0>1.0"), bands.map { it.text() })
        // Scrolled to its end, the folder after it opens.
        val top = 200L - 300_000L * h
        val next = plan(atRest(rows, top), rows, tree(3), top + 300_000L * h)
        assertTrue(next.all { it.shown.size <= 2 * viewport / h + 2 })
        assertEquals("f3..f3 600>600 1.0>1.0", next.single { "f3" in it.shown }.text())
    }

    /**
     * Folders open and close at random, with the last motion cut off at any point: no row may jump,
     * and every row in sight must end where the list has it.
     */
    @Test
    fun noRowEverJumpsAndAllEndInPlace() {
        val random = Random(7)
        repeat(400) {
            var open = emptySet<Int>()
            var rows = tree()
            var top = 200L
            var now = atRest(rows, top)
            repeat(12) {
                val folder = random.nextInt(10)
                val next = when {
                    folder in open -> open - folder
                    random.nextBoolean() -> setOf(folder)
                    else -> open + folder
                }
                val sizes = if (random.nextInt(4) == 0) 2 else 20
                // A folder that stays open keeps its rows, so only reopen everything with one size.
                val new = if (open.isEmpty()) tree(*next.toIntArray(), rows = sizes) else tree(*next.toIntArray(), rows = rowsOfOne(rows))
                val edits = folderEdits(rows, new)!!
                val focus = rows.indexOfFirst { it.key == "f$folder" }
                val newTop = topAfter(edits, top, inSight(rows, top, viewport), focus, new.size + 1, h, viewport, 200, 100)
                val bands = folderMotionBands(now, edits, newTop, h, viewport, key(rows), key(new))

                val before = seen(now, key(rows))
                val start = seen(rowsNow(bands, 0f, h), key(new))
                for ((row, at) in before) {
                    val then = start[row] ?: error("$row at $at is gone at once")
                    assertTrue("$row jumps from $at to $then", abs(at.first - then.first) < 0.5 && abs(at.second - then.second) < 0.01)
                }
                val end = seen(rowsNow(bands, 1f, h), key(new))
                for (j in 0..new.size) {
                    val y = newTop + j.toLong() * h
                    if (y <= -h || y >= viewport) continue
                    val at = end[key(new)(j)] ?: error("${key(new)(j)} is missing at the end")
                    assertTrue("${key(new)(j)} ends at $at, not $y", abs(at.first - y) < 0.5 && at.second > 0.99f)
                }
                assertEquals("bands cover the whole list in order", (0..new.size).toList(), bands.flatMap { it.rows })
                assertTrue(bands.all { it.shown.size <= 4 * (viewport / h + 1) })
                // In order before and after, so at any time between.
                val sheets = bands.filter { it.fromAlpha == 1f && it.toAlpha == 1f && it.shown.isNotEmpty() }
                sheets.zipWithNext { a, b ->
                    val end = a.top + a.shown.size * h
                    assertTrue("${b.text()} ends over ${a.text()}", b.top >= end - 0.5f)
                    assertTrue("${b.text()} starts over ${a.text()}", b.top + b.offset >= end + a.offset - 0.5f)
                }

                // What fades in does so below its folder.
                bands.zipWithNext { a, b ->
                    val comes = !b.rows.isEmpty() && b.skipped == 0 && b.fromAlpha < 1f && b.shown.isNotEmpty()
                    if (comes && a.hasFolder && a.shown.isNotEmpty() && a.skipped + a.shown.size == a.rows.count()) {
                        assertTrue("${b.text()} comes over ${a.text()}", b.top >= a.top + a.shown.size * h - 0.5f)
                    }
                }

                open = next
                rows = new
                top = newTop
                if (random.nextInt(3) == 0) {
                    // Come to rest, and maybe scrolled somewhere else.
                    val least = minOf(200L, viewport - 100 - (rows.size + 1L) * h)
                    if (random.nextBoolean()) top = random.nextLong(least, 201)
                    now = atRest(rows, top)
                } else {
                    now = rowsNow(bands, random.nextFloat(), h)
                }
            }
        }
    }

    private fun rowsOfOne(rows: List<TreeNode>): Int {
        val first = rows.indexOfFirst { it.expanded && it.depth == 1 }
        return rows.drop(first + 1).takeWhile { it.depth == 2 }.size
    }

    /** Every row in sight with any alpha: where it is and its alpha. */
    private fun seen(now: List<RowsNow>, key: (Int) -> String): Map<String, Pair<Double, Float>> = buildMap {
        for (part in now) {
            val count = if (part.rows.isEmpty()) part.gone.size else part.rows.count()
            for (k in 0 until count) {
                val y = part.y + k * h
                if (y <= -h || y >= viewport || part.alpha <= 0f) continue
                val name = if (part.rows.isEmpty()) part.gone[k] else key(part.rows.first + k)
                put(name, y to part.alpha)
            }
        }
    }
}
