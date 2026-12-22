package app.local1st.files.ui.browser

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import app.local1st.files.core.fs.XEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneDragTest {

    private fun dir(path: String) = XEntry(id = "file://$path", name = path.substringAfterLast('/'), isDir = true)
    private fun file(path: String) = dir(path).copy(isDir = false)

    private fun node(entry: XEntry) = TreeNode(
        entry = entry,
        key = treeRowKey("", entry.id),
        depth = 0,
        expanded = false,
        loading = false,
        guides = emptyList(),
        isLastChild = false,
    )

    /** Covers x from [left] to [left] + 100, with a row every 10 from the top. */
    private class Zone(val left: Float, override val folder: XEntry?, val rows: List<TreeNode>) : DropZone {
        override fun contains(inWindow: Offset) = inWindow.x >= left && inWindow.x < left + 100
        override fun rowAt(inWindow: Offset) = rows.getOrNull((inWindow.y / 10).toInt())
    }

    private val asked = ArrayList<String>()
    private val drag = PaneDrag(
        isWritable = { asked += it.name; it.name != "readonly" },
        onStart = {},
        onDrop = { _, _, _ -> },
    ).apply {
        zones[0] = Zone(0f, dir("/left"), listOf(node(dir("/left/in"))))
        zones[1] = Zone(
            100f,
            dir("/right"),
            listOf(node(dir("/right/in")), node(file("/right/f.txt")), node(dir("/right/readonly"))),
        )
    }

    private fun aimAt(x: Float, y: Float) {
        drag.start(0, listOf(file("/left/a.txt")), RowGrab(PointerId(1), Offset(x, y), touch = false))
        drag.aim()
    }

    @Test
    fun aFoldersRowTakesTheDropAndAnyOtherPlaceIsThePanesFolder() {
        aimAt(150f, 5f)
        assertEquals("in", drag.spot?.folder?.name)
        assertEquals(node(dir("/right/in")).key, drag.spot?.row)
        for (y in listOf(15f, 95f)) {
            aimAt(150f, y)
            assertEquals("right", drag.spot?.folder?.name)
            assertNull(drag.spot?.row)
            assertTrue(drag.spot!!.takes)
        }
    }

    @Test
    fun thePaneItCameFromAndPlacesOutsideTakeNothing() {
        aimAt(50f, 5f)
        assertNull(drag.spot)
        aimAt(250f, 5f)
        assertNull(drag.spot)
    }

    @Test
    fun aFolderThatCannotBeWrittenIsNotReplacedByThePanes() {
        aimAt(150f, 25f)
        assertEquals("readonly", drag.spot?.folder?.name)
        assertFalse(drag.spot!!.takes)
    }

    @Test
    fun aFolderIsLookedAtOnceWhileThePointerStaysOnIt() {
        aimAt(150f, 5f)
        repeat(5) { drag.aim() }
        assertEquals(listOf("in"), asked)
    }

    @Test
    fun nothingGoesIntoItselfOrWhereItIsAlready() {
        val folder = dir("/v/a")
        assertFalse(canDropInto(folder, listOf(folder)))
        assertFalse(canDropInto(dir("/v/a/b/c"), listOf(folder, file("/w/x.txt"))))
        assertFalse(canDropInto(dir("/v"), listOf(folder, file("/v/x.txt"))))
        assertTrue(canDropInto(dir("/v"), listOf(folder, file("/w/x.txt"))))
        assertTrue(canDropInto(dir("/v/ab"), listOf(folder)))
    }

    @Test
    fun theListScrollsNearItsEdgesOnly() {
        fun speed(y: Float) = edgeSpeed(y, start = 100f, end = 500f, edge = 50f)
        assertEquals(0f, speed(300f), 0f)
        assertEquals(-0.5f, speed(125f), 0.001f)
        assertEquals(-1f, speed(20f), 0f)
        assertEquals(0.5f, speed(475f), 0.001f)
        assertEquals(1f, speed(600f), 0f)
        assertEquals(0f, edgeSpeed(y = 10f, start = 0f, end = 60f, edge = 50f), 0f)
    }
}
