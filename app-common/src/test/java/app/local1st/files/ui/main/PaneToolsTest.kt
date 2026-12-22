package app.local1st.files.ui.main

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneToolsTest {
    @After
    fun closeEverything() {
        PaneToolKind.entries.forEach(PaneTools::close)
        PaneTools.setLayout(PaneTools.Layout())
        PaneTools.setBrowserInFront(true)
        PaneTools.activePane = { 0 }
    }

    @Test
    fun phonesKeepTheFullScreen() {
        assertNull(PaneToolPlacement.side(besideTree = false, active = 0, covered = null))
        assertNull(PaneToolPlacement.side(besideTree = false, active = 1, covered = 0))
    }

    @Test
    fun aToolOpensAcrossFromThePaneInUse() {
        assertEquals(1, PaneToolPlacement.side(besideTree = true, active = 0, covered = null))
        assertEquals(0, PaneToolPlacement.side(besideTree = true, active = 1, covered = null))
    }

    @Test
    fun aNewToolJoinsTheCoveredPaneSoOneTreeStaysInView() {
        assertEquals(1, PaneToolPlacement.side(besideTree = true, active = 0, covered = 1))
    }

    @Test
    fun theNextFileTakesTheViewersPlace() {
        val stack = PaneToolStack()
            .open(PaneToolStack.Item(PaneToolKind.VIEWER, "a.txt"))
            .open(PaneToolStack.Item(PaneToolKind.VIEWER, "b.txt"))
        assertEquals(listOf(PaneToolStack.Item(PaneToolKind.VIEWER, "b.txt")), stack.items)
    }

    @Test
    fun onAPhoneNothingIsRecorded() {
        assertFalse(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        assertTrue(PaneTools.stack.value.isEmpty)
        assertNull(PaneTools.side.value)
    }

    @Test
    fun onATabletTheViewerOpensBesideTheTreeAndClosingItFreesThePane() {
        PaneTools.setLayout(PaneTools.Layout(besideTree = true, splitPx = 1280f))
        PaneTools.activePane = { 0 }
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        assertEquals(1, PaneTools.side.value)
        // The next file stays on the covered pane.
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "b.txt"))
        assertEquals(1, PaneTools.side.value)
        assertEquals(listOf(PaneToolStack.Item(PaneToolKind.VIEWER, "b.txt")), PaneTools.stack.value.items)
        PaneTools.close(PaneToolKind.VIEWER)
        assertNull(PaneTools.side.value)
    }

    @Test
    fun overSettingsTheViewerOpensFullScreenAndLeavesThePane() {
        PaneTools.setLayout(PaneTools.Layout(besideTree = true, splitPx = 1280f))
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        PaneTools.setBrowserInFront(false)
        assertFalse(PaneTools.open(PaneToolKind.VIEWER, "b.txt"))
        assertTrue(PaneTools.stack.value.isEmpty)
        assertNull(PaneTools.side.value)
    }

    @Test
    fun theViewerStaysBesideTheTreeAfterTheWindowNarrows() {
        PaneTools.setLayout(PaneTools.Layout(besideTree = true, splitPx = 1280f))
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        PaneTools.setLayout(PaneTools.Layout(besideTree = false))
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "b.txt"))
        assertEquals(PaneToolStack.Item(PaneToolKind.VIEWER, "b.txt"), PaneTools.stack.value.top)
    }

    @Test
    fun onlyAWideWindowHasRoomForAColumn() {
        assertNull(PaneToolPlacement.columnPx(windowDp = 1199f, windowPx = 2398, leftToRight = true))
        // Last in reading order, and each tree keeps 360 dp.
        assertEquals(1440f, PaneToolPlacement.columnPx(windowDp = 1200f, windowPx = 2400, leftToRight = true)!!, 0.5f)
        assertEquals(960f, PaneToolPlacement.columnPx(windowDp = 1200f, windowPx = 2400, leftToRight = false)!!, 0.5f)
    }

    @Test
    fun inItsColumnAToolCoversNoPane() {
        PaneTools.setLayout(columns)
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        assertNull(PaneTools.side.value)
        PaneTools.activePane = { 1 }
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "b.txt"))
        assertNull(PaneTools.side.value)
        assertEquals(PaneToolStack.Item(PaneToolKind.VIEWER, "b.txt"), PaneTools.stack.value.top)
    }

    @Test
    fun whenTheColumnGoesTheToolCoversThePaneNotInUse() {
        PaneTools.setLayout(columns)
        PaneTools.activePane = { 1 }
        assertTrue(PaneTools.open(PaneToolKind.VIEWER, "a.txt"))
        PaneTools.setLayout(PaneTools.Layout(besideTree = true, splitPx = 1000f))
        assertEquals(0, PaneTools.side.value)
        PaneTools.setLayout(columns)
        assertNull(PaneTools.side.value)
    }

    @Test
    fun keysAreTheTreesUntilTheToolBesideThemIsUsed() {
        assertTrue(PaneTools.browserTakesKeys)
        PaneTools.setLayout(columns)
        PaneTools.open(PaneToolKind.VIEWER, "a.txt")
        assertTrue(PaneTools.browserTakesKeys)
        PaneTools.onToolUsed()
        assertFalse(PaneTools.browserTakesKeys)
        PaneTools.onTreeUsed()
        assertTrue(PaneTools.browserTakesKeys)
        // Over a pane, the tool keeps them.
        PaneTools.setLayout(PaneTools.Layout(besideTree = true, splitPx = 1000f))
        assertFalse(PaneTools.browserTakesKeys)
    }

    private val columns = PaneTools.Layout(besideTree = true, splitPx = 1280f, columnPx = 1536f)
}
