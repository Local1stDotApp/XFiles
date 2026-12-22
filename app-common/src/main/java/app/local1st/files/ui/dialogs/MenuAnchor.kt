package app.local1st.files.ui.dialogs

import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

/**
 * What a menu pops up beside, in the window's pixels: [x] is where it was pressed, and the menu
 * keeps clear of [top] to [bottom], the pressed row. For a [mouse] the two are the same, and the
 * menu opens right at the pointer.
 */
data class MenuAnchor(val x: Int, val top: Int, val bottom: Int, val mouse: Boolean = false)

/**
 * Where a menu of size [menu] goes inside [area]: below [anchor], or above it where there is no
 * room, starting at the pressed point. A menu too tall for either covers the row, so it moves
 * [gap] to the side, out from under the finger.
 */
internal fun menuOffset(
    anchor: MenuAnchor,
    menu: IntSize,
    area: IntRect,
    gap: Int,
    leftToRight: Boolean,
): IntOffset {
    val y = when {
        anchor.bottom >= area.top && anchor.bottom + menu.height <= area.bottom -> anchor.bottom
        anchor.top <= area.bottom && anchor.top - menu.height >= area.top -> anchor.top - menu.height
        else -> anchor.bottom.within(area.top, area.bottom - menu.height)
    }
    val coversRow = y < anchor.bottom && y + menu.height > anchor.top && anchor.top < anchor.bottom
    val aside = if (coversRow) gap else 0
    val after = anchor.x + aside
    val before = anchor.x - aside - menu.width
    val choices = if (leftToRight) listOf(after, before) else listOf(before, after)
    val x = choices.firstOrNull { it >= area.left && it + menu.width <= area.right }
        ?: choices.first().within(area.left, area.right - menu.width)
    return IntOffset(x, y)
}

/** The start wins where a menu is larger than the area. */
private fun Int.within(start: Int, end: Int): Int = coerceAtMost(end).coerceAtLeast(start)

/** Puts a popup menu where [menuOffset] says, and has it grow from the pressed point. */
internal class MenuPosition(
    private val anchor: MenuAnchor,
    private val area: IntRect,
    private val gap: Int,
) : DropdownMenuPopupPositionProvider {
    override var transformOrigin by mutableStateOf(TransformOrigin.Center)
        private set

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val offset = menuOffset(anchor, popupContentSize, area, gap, layoutDirection == LayoutDirection.Ltr)
        fun pivot(at: Int, start: Int, size: Int) =
            if (size <= 0) 0f else ((at - start).toFloat() / size).coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(
            pivot(anchor.x, offset.x, popupContentSize.width),
            pivot((anchor.top + anchor.bottom) / 2, offset.y, popupContentSize.height),
        )
        return offset
    }
}
