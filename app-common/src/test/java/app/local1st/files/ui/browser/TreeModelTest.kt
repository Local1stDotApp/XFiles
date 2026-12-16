package app.local1st.files.ui.browser

import app.local1st.files.core.fs.XEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TreeModelTest {

    @Test
    fun fileMetadataReplacesSizeAndTimeAndKeepsTheRest() {
        val pinned = XEntry(
            id = "file:///docs/a.txt",
            name = "a.txt",
            isDir = false,
            size = 4,
            mtime = 1_000,
            pinned = true,
        )
        val other = XEntry(id = "file:///docs/b.txt", name = "b.txt", isDir = false, size = 2, mtime = 2_000)
        val listed = listOf(pinned, other)

        val updated = listed.withFileMetadata(pinned.id, size = 18, mtime = 9_000)

        assertEquals(18, updated[0].size)
        assertEquals(9_000, updated[0].mtime)
        assertEquals("a.txt", updated[0].name)
        assertEquals(true, updated[0].pinned)
        assertSame(other, updated[1])
    }

    @Test
    fun fileMetadataKeepsTheListWhenNothingChanged() {
        val file = XEntry(id = "file:///docs/a.txt", name = "a.txt", isDir = false, size = 4, mtime = 1_000)
        val listed = listOf(file)

        assertSame(listed, listed.withFileMetadata("file:///docs/missing.txt", size = 1, mtime = 2))
        assertSame(listed, listed.withFileMetadata(file.id, size = 4, mtime = 1_000))
    }

    @Test
    fun fileMetadataGivesAFolderOnlyTheTime() {
        val dir = XEntry(id = "file:///docs", name = "docs", isDir = true, size = 7, mtime = 1_000, childCountHint = 3)
        val listed = listOf(dir)

        val updated = listed.withFileMetadata(dir.id, size = -1, mtime = 9_000)

        assertEquals(dir.copy(mtime = 9_000), updated[0])
        assertSame(listed, listed.withFileMetadata(dir.id, size = -1, mtime = 1_000))
    }

    @Test
    fun folderRowTakesTheFreshTimeAndItemCounts() {
        // A folder its pane never opened: the count is the one its parent's listing took.
        val dest = XEntry(id = "file:///dl/dest", name = "dest", isDir = true, mtime = 1_000, childCountHint = 1, pinned = true)
        val src = XEntry(id = "file:///dl/src", name = "src", isDir = true, mtime = 1_000, childCountHint = 5)
        val children = mapOf("file:///dl" to listOf(dest, src))
        val fresh = XEntry(id = dest.id, name = "dest", isDir = true, mtime = 9_000, childCountHint = 8, hiddenChildCountHint = 1)

        val updated = children.withFolderRow(fresh)

        assertEquals(
            dest.copy(mtime = 9_000, childCountHint = 8, hiddenChildCountHint = 1),
            updated.getValue("file:///dl")[0],
        )
        assertSame(src, updated.getValue("file:///dl")[1])
    }

    @Test
    fun folderRowKeepsListingsThatDoNotChange() {
        val dest = XEntry(id = "file:///dl/dest", name = "dest", isDir = true, mtime = 1_000, childCountHint = 1)
        val other = mapOf("file:///pics" to listOf(XEntry(id = "file:///pics/a", name = "a", isDir = true)))
        val children = mapOf("file:///dl" to listOf(dest)) + other

        assertSame(children, children.withFolderRow(dest.copy(name = "ignored")))
        val updated = children.withFolderRow(dest.copy(childCountHint = 2))
        assertSame(other.getValue("file:///pics"), updated.getValue("file:///pics"))
    }

    @Test
    fun fileMetadataUpdatesOnlyTheDirectoryThatContainsTheFile() {
        val file = XEntry(id = "file:///docs/a.txt", name = "a.txt", isDir = false, size = 4, mtime = 1_000)
        val docs = listOf(file)
        val other = listOf(XEntry(id = "file:///pics/a.jpg", name = "a.jpg", isDir = false, size = 8, mtime = 3_000))
        val children = mapOf("file:///docs" to docs, "file:///pics" to other)

        val updated = children.withFileMetadata(file.id, size = 18, mtime = 9_000)

        assertEquals(18, updated.getValue("file:///docs")[0].size)
        assertEquals(9_000, updated.getValue("file:///docs")[0].mtime)
        assertSame(other, updated.getValue("file:///pics"))
        assertSame(children, children.withFileMetadata("file:///nowhere", size = 1, mtime = 2))
    }

    @Test
    fun listedChildCountReplacesAStaleHint() {
        val dir = XEntry(id = "file:///docs", name = "docs", isDir = true, childCountHint = 1)
        val listed = listOf(
            XEntry(id = "file:///docs/a", name = "a", isDir = false),
            XEntry(id = "file:///docs/b", name = "b", isDir = false),
        )

        assertEquals(2, dir.withListedChildCount(listed, showHidden = true).childCountHint)
    }

    @Test
    fun listedChildCountSkipsHiddenChildrenUnlessShown() {
        val dir = XEntry(id = "file:///docs", name = "docs", isDir = true, childCountHint = 3)
        val listed = listOf(
            XEntry(id = "file:///docs/a", name = "a", isDir = false),
            XEntry(id = "file:///docs/.secret", name = ".secret", isDir = false, hidden = true),
            XEntry(id = "file:///docs/b", name = "b", isDir = false),
        )

        assertEquals(2, dir.withListedChildCount(listed, showHidden = false).childCountHint)
        assertEquals(3, dir.withListedChildCount(listed, showHidden = true).childCountHint)
        val alreadyVisible = dir.copy(childCountHint = 2)
        assertSame(alreadyVisible, alreadyVisible.withListedChildCount(listed, showHidden = false))
    }

    @Test
    fun unlistedChildCountSkipsHiddenUnlessShown() {
        val dir = XEntry(
            id = "file:///docs",
            name = "docs",
            isDir = true,
            childCountHint = 3,
            hiddenChildCountHint = 1,
        )

        assertEquals(2, dir.withListedChildCount(null, showHidden = false).childCountHint)
        assertEquals(3, dir.withListedChildCount(null, showHidden = true).childCountHint)
        val visibleOnly = dir.copy(childCountHint = 2, hiddenChildCountHint = 0)
        assertSame(visibleOnly, visibleOnly.withListedChildCount(null, showHidden = false))
    }

    @Test
    fun listedChildCountLeavesFilesAndBadgedRowsAlone() {
        val file = XEntry(id = "file:///a.txt", name = "a.txt", isDir = false)
        val volume = XEntry(
            id = "file:///storage",
            name = "Internal",
            isDir = true,
            badge = "12 GB free",
            childCountHint = -1,
        )
        val listed = listOf(XEntry(id = "file:///storage/DCIM", name = "DCIM", isDir = true))

        assertSame(file, file.withListedChildCount(listed, showHidden = false))
        assertSame(volume, volume.withListedChildCount(listed, showHidden = false))
        assertSame(file, file.withListedChildCount(null, showHidden = false))
    }

    @Test
    fun branchLinesFollowOnlyTheFocusedPath() {
        // root
        //   a          <- path
        //     a1       <- passed through on the way to a2
        //       a1x    <- passed through
        //     a2       <- focused
        //       f1     <- inside
        //         f1x  <- inside
        //     a3       <- off the branch
        //   b          <- off the branch
        val rows = listOf(
            "root" to 0, "a" to 1, "a1" to 2, "a1x" to 3, "a2" to 2,
            "f1" to 3, "f1x" to 4, "a3" to 2, "b" to 1,
        ).map { (name, depth) ->
            TreeNode(
                entry = XEntry(id = "file:///$name", name = name, isDir = true),
                key = name, depth = depth, expanded = true, loading = false,
                guides = List(depth) { false }, isLastChild = false,
            )
        }

        assertEquals(
            listOf(
                BranchLines.Path, BranchLines.Path,
                BranchLines.Through(1), BranchLines.Through(1), BranchLines.Path,
                BranchLines.Inside(2), BranchLines.Inside(2),
                BranchLines.None, BranchLines.None,
            ),
            branchLines(rows, focusIndex = 4),
        )
        assertEquals(List(rows.size) { BranchLines.None }, branchLines(rows, focusIndex = -1))
    }

    private fun row(id: String, depth: Int, expanded: Boolean = false) = TreeNode(
        entry = XEntry(id = id, name = id.substringAfterLast('/'), isDir = true),
        key = id,
        depth = depth,
        expanded = expanded,
        loading = false,
        guides = emptyList(),
        isLastChild = false,
    )

    @Test
    fun rowsAfterFocusedFolderAreTheOnesItsClosingBringsBack() {
        val nodes = listOf(
            row("file:///s", 0, expanded = true),
            row("file:///s/a", 1),
            row("file:///s/dl", 1, expanded = true),
            row("file:///s/dl/x", 2, expanded = true),
            row("file:///s/dl/x/y", 3),
            row("file:///s/dl/z", 2),
            row("file:///s/m", 1),
            row("file:///s/p", 1),
            row("file:///t", 0),
        )

        assertEquals(6..8, rowsAfterFocusedFolder(nodes, "file:///s/dl"))
        assertEquals(6..7, rowsAfterFocusedFolder(nodes, "file:///s/dl", max = 2))
        // Rows deeper inside it are its own; the next row at its depth or above ends them.
        assertEquals(5..8, rowsAfterFocusedFolder(nodes, "file:///s/dl/x"))
        assertEquals(8..8, rowsAfterFocusedFolder(nodes, "file:///s"))
    }

    @Test
    fun rowsAfterFocusedFolderAreTheSameRowsOpenOrClosed() {
        val open = listOf(
            row("file:///s", 0, expanded = true),
            row("file:///s/dl", 1, expanded = true),
            row("file:///s/dl/x", 2),
            row("file:///s/dl/y", 2),
            row("file:///s/m", 1),
            row("file:///s/p", 1),
        )
        val closed = listOf(open[0], row("file:///s/dl", 1), open[4], open[5])

        assertEquals(
            rowsAfterFocusedFolder(open, "file:///s/dl").map { open[it].key },
            rowsAfterFocusedFolder(closed, "file:///s/dl").map { closed[it].key },
        )
    }

    @Test
    fun rowsAfterFocusedFolderAreNoneWithoutAFocusInTheList() {
        val nodes = listOf(row("file:///s", 0, expanded = true), row("file:///s/a", 1), row("file:///s/b", 1))

        assertEquals(IntRange.EMPTY, rowsAfterFocusedFolder(nodes, "file:///gone"))
        assertEquals(IntRange.EMPTY, rowsAfterFocusedFolder(nodes, null))
        // Nothing after it: nothing to keep.
        assertEquals(IntRange.EMPTY, rowsAfterFocusedFolder(nodes, "file:///s"))
    }

    @Test
    fun theAddLocationRowIsKeptWhenFewRowsFollowTheFocusedFolder() {
        val nodes = listOf(
            row("file:///s", 0, expanded = true),
            row("file:///s/dl", 1, expanded = true),
            row("file:///s/dl/x", 2),
            row("file:///s/m", 1),
        )

        assertTrue(keepsAddLocationRow(nodes, "file:///s/dl"))
        assertFalse(keepsAddLocationRow(nodes, "file:///s/dl", max = 1))
        assertTrue(keepsAddLocationRow(nodes, "file:///s/dl", max = 2))
        // Its own rows do not count: here the folder is the list's last.
        assertTrue(keepsAddLocationRow(nodes.dropLast(1), "file:///s/dl", max = 1))
        assertFalse(keepsAddLocationRow(nodes, null))
        assertFalse(keepsAddLocationRow(nodes, "file:///gone"))
    }

    @Test
    fun keptRowsAreOutOfSightOnceOtherRowsLieBetween() {
        assertTrue(areOutOfSight(kept = 18..29, shown = 0..12))
        assertTrue(areOutOfSight(kept = 18..29, shown = 31..43))
        // Right next to those in sight, or among them, they are where the list puts them.
        assertFalse(areOutOfSight(kept = 13..24, shown = 0..12))
        assertFalse(areOutOfSight(kept = 18..29, shown = 30..42))
        assertFalse(areOutOfSight(kept = 18..29, shown = 10..22))
        assertFalse(areOutOfSight(kept = IntRange.EMPTY, shown = 5..9))
    }
}
