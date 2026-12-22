package app.local1st.files.ui.browser

import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class RowSelectionTest {

    private val nodes = tree(
        "/v" to 0,
        "/v/a" to 1,
        "/v/a/1" to 2,
        "/v/a/2" to 2,
        "/v/a/3" to 2,
        "/v/b" to 1,
        "/v/c.txt" to 1,
        "/v/d.txt" to 1,
    )

    /** Rows in the order the tree shows them, with their depths; a row above deeper ones is open. */
    private fun tree(vararg rows: Pair<String, Int>): List<TreeNode> {
        val keys = ArrayList<String>()
        return rows.mapIndexed { i, (path, depth) ->
            while (keys.size > depth) keys.removeAt(keys.lastIndex)
            val id = "file://$path"
            val key = treeRowKey(keys.lastOrNull().orEmpty(), id)
            keys += key
            val open = i < rows.lastIndex && rows[i + 1].second > depth
            TreeNode(
                entry = XEntry(
                    id = id,
                    name = path.substringAfterLast('/'),
                    isDir = '.' !in path,
                    kind = if (depth == 0) EntryKind.VOLUME_INTERNAL else if ('.' in path) EntryKind.FILE else EntryKind.DIR,
                ),
                key = key,
                depth = depth,
                expanded = open,
                loading = false,
                guides = emptyList(),
                isLastChild = false,
                hasChildRows = open,
            )
        }
    }

    private fun row(path: String) = nodes.indexOfFirst { it.entry.id == "file://$path" }

    private fun range(from: String, to: String) =
        rowRange(nodes, row(from), row(to)) { it.kind != EntryKind.VOLUME_INTERNAL }

    private fun ids(vararg paths: String) = paths.mapTo(HashSet()) { "file://$it" }

    @Test
    fun rangeGoesEitherWay() {
        assertEquals(ids("/v/b", "/v/c.txt", "/v/d.txt"), range("/v/b", "/v/d.txt"))
        assertEquals(ids("/v/b", "/v/c.txt", "/v/d.txt"), range("/v/d.txt", "/v/b"))
        assertEquals(ids("/v/b"), range("/v/b", "/v/b"))
    }

    @Test
    fun openFolderStandsForItsRowsOnlyWhenTheRangeHoldsThemAll() {
        assertEquals(ids("/v/a", "/v/b"), range("/v/a", "/v/b"))
        assertEquals(ids("/v/a/1", "/v/a/2"), range("/v/a", "/v/a/2"))
        assertEquals(ids("/v/a/2", "/v/a/3", "/v/b"), range("/v/a/2", "/v/b"))
    }

    @Test
    fun openFolderPickedAsTheLastRowIsSelectedWhole() {
        assertEquals(ids("/v/a"), range("/v/a", "/v/a"))
        assertEquals(ids("/v/a"), range("/v", "/v/a"))
    }

    @Test
    fun rowsThatCannotBeSelectedAreLeftOut() {
        assertEquals(ids("/v/a", "/v/b", "/v/c.txt", "/v/d.txt"), range("/v", "/v/d.txt"))
    }

    @Test
    fun addedRangeTakesThePlaceOfWhatIsAboveOrInsideIt() {
        assertEquals(ids("/w/x", "/v/a/1", "/v/a/2"), ids("/w/x", "/v/a").withRange(ids("/v/a/1", "/v/a/2")))
        assertEquals(ids("/w/x", "/v/a", "/v/b"), ids("/w/x", "/v/a/1").withRange(ids("/v/a", "/v/b")))
        // A name that only starts like the folder's is not inside it.
        assertEquals(ids("/v/ab", "/v/a"), ids("/v/ab").withRange(ids("/v/a")))
    }

    @Test
    fun selectAllTakesTheRowsBesideThePickedOne() {
        fun all(picked: String?, focused: String?) = rowsToSelectAll(
            nodes,
            picked = picked?.let { nodes[row(it)] },
            focused = focused?.let { nodes[row(it)] },
        ).mapTo(HashSet()) { it.entry.id }

        assertEquals(ids("/v/a/1", "/v/a/2", "/v/a/3"), all(picked = "/v/a/2", focused = "/v"))
        // Without one: what the focused folder shows, or a closed one's neighbours.
        assertEquals(ids("/v/a/1", "/v/a/2", "/v/a/3"), all(picked = null, focused = "/v/a"))
        assertEquals(ids("/v/a", "/v/b", "/v/c.txt", "/v/d.txt"), all(picked = null, focused = "/v/b"))
        assertEquals(emptySet<String>(), all(picked = null, focused = null))
    }
}
