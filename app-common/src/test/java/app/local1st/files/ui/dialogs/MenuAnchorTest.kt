package app.local1st.files.ui.dialogs

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class MenuAnchorTest {

    private val area = IntRect(10, 20, 1010, 820)
    private val menu = IntSize(300, 400)

    private fun offset(anchor: MenuAnchor, menu: IntSize = this.menu, leftToRight: Boolean = true) =
        menuOffset(anchor, menu, area, gap = 32, leftToRight)

    private fun mouse(x: Int, y: Int) = MenuAnchor(x, y, y, mouse = true)

    @Test
    fun opensAtTheMouseAndFlipsAtTheEdges() {
        assertEquals(IntOffset(200, 100), offset(mouse(200, 100)))
        assertEquals(IntOffset(600, 100), offset(mouse(900, 100)))
        assertEquals(IntOffset(200, 400), offset(mouse(200, 800)))
        assertEquals(IntOffset(100, 100), offset(mouse(400, 100), leftToRight = false))
        assertEquals(IntOffset(200, 100), offset(mouse(200, 100), leftToRight = false))
    }

    @Test
    fun keepsClearOfThePressedRow() {
        assertEquals(IntOffset(200, 156), offset(MenuAnchor(200, 100, 156)))
        assertEquals(IntOffset(200, 300), offset(MenuAnchor(200, 700, 756)))
    }

    @Test
    fun aMenuTooTallForEitherSideMovesOutFromUnderTheFinger() {
        val tall = IntSize(300, 600)
        assertEquals(IntOffset(232, 220), offset(MenuAnchor(200, 400, 456), tall))
        assertEquals(IntOffset(568, 220), offset(MenuAnchor(900, 400, 456), tall))
        // Right at a mouse's pointer nothing is covered that matters.
        assertEquals(IntOffset(200, 220), offset(mouse(200, 400), tall))
    }

    @Test
    fun staysInsideTheAreaWhateverItsSize() {
        assertEquals(IntOffset(10, 20), offset(MenuAnchor(500, 400, 456), IntSize(2000, 2000)))
        // Pressed before the window shrank.
        assertEquals(IntOffset(1700, 420).copy(x = 710), offset(MenuAnchor(2000, 1200, 1256)))
    }
}
