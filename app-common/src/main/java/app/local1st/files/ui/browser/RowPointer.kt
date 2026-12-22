package app.local1st.files.ui.browser

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAll
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import app.local1st.files.ui.dialogs.MenuAnchor
import kotlin.math.roundToInt

/** How far a pressed mouse moves before it drags the row: a hand shakes a little in a click. */
private val MouseDragSlop = 4.dp

/** How far a finger moves off a row it has long pressed before the open menu gives way to a drag. */
private val TouchDragSlop = 16.dp

/** Where a menu opened from the keyboard starts, from the row's start edge. */
private val KeyboardMenuInset = 48.dp

/** The pointer that starts a drag, and where it is in the window. */
internal class RowGrab(val pointer: PointerId, val inWindow: Offset, val touch: Boolean)

/**
 * The press on a row, for as long as it lasts: Compose's clickables tell neither where a click was
 * nor which keys were held.
 */
internal class RowPointer {
    internal var node: RowPointerNode? = null

    /** The keys held with the press, or null when no pointer presses the row: a key clicked it. */
    val keys: PointerKeyboardModifiers? get() = node?.press?.keys

    /** Where the row's menu goes. */
    fun menuAnchor(): MenuAnchor? = node?.menuAnchor()

    /** The press has become a long one; a finger can drag the row from now on. */
    fun onLongPress() {
        node?.press?.held = true
    }
}

/**
 * Keeps [pointer] up to date and adds what Compose's clickables lack on Android:
 * - A right click calls [onSecondaryClick]. They take a press of any mouse button for a click, so
 *   it would open the row like a left click.
 * - A mouse that moves while pressed, or a finger that moves after a long press, calls [onDrag].
 *   It returns whether a drag began; if not, the press stays the row's.
 *
 * Goes before the row's click, and reads events on the way down the tree, before the row's own
 * buttons: a right click anywhere on the row is for the row.
 */
internal fun Modifier.rowPointer(
    pointer: RowPointer,
    onSecondaryClick: () -> Unit,
    onDrag: ((RowGrab) -> Boolean)?,
): Modifier = this then RowPointerElement(pointer, onSecondaryClick, onDrag)

private class RowPointerElement(
    private val pointer: RowPointer,
    private val onSecondaryClick: () -> Unit,
    private val onDrag: ((RowGrab) -> Boolean)?,
) : ModifierNodeElement<RowPointerNode>() {
    override fun create() = RowPointerNode(pointer, onSecondaryClick, onDrag)

    override fun update(node: RowPointerNode) = node.update(pointer, onSecondaryClick, onDrag)

    override fun equals(other: Any?) = other is RowPointerElement && other.pointer === pointer &&
        other.onSecondaryClick === onSecondaryClick && other.onDrag === onDrag

    override fun hashCode() =
        (pointer.hashCode() * 31 + onSecondaryClick.hashCode()) * 31 + onDrag.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "rowPointer"
    }
}

internal class RowPointerNode(
    private var pointer: RowPointer,
    private var onSecondaryClick: () -> Unit,
    private var onDrag: ((RowGrab) -> Boolean)?,
) : Modifier.Node(), PointerInputModifierNode {

    internal class Press(val id: PointerId, val at: Offset, val mouse: Boolean, var keys: PointerKeyboardModifiers) {
        var held = false

        /** It has moved far enough once: a drag began, or the row cannot be dragged. */
        var moved = false
    }

    internal var press: Press? = null
        private set

    override fun onAttach() {
        pointer.node = this
    }

    override fun onDetach() {
        press = null
        if (pointer.node === this) pointer.node = null
    }

    fun update(pointer: RowPointer, onSecondaryClick: () -> Unit, onDrag: ((RowGrab) -> Boolean)?) {
        if (pointer !== this.pointer && this.pointer.node === this) this.pointer.node = null
        this.pointer = pointer
        this.onSecondaryClick = onSecondaryClick
        this.onDrag = onDrag
        if (isAttached) pointer.node = this
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        when (pass) {
            PointerEventPass.Initial -> beforeTheRow(pointerEvent)
            PointerEventPass.Main -> Unit
            // After the row's click, which asks about the press.
            PointerEventPass.Final -> if (pointerEvent.changes.fastAll { !it.pressed }) press = null
        }
    }

    private fun beforeTheRow(event: PointerEvent) {
        if (event.type == PointerEventType.Press) {
            // Consumed on the way here: the row shows elsewhere for now (see [FolderMotion]).
            event.changes.fastFirstOrNull { it.changedToDown() }?.let {
                if (press == null) {
                    press = Press(it.id, it.position, it.type == PointerType.Mouse, event.keyboardModifiers)
                }
            }
            if (event.buttons.isSecondaryPressed && event.changes.fastAny { !it.isConsumed }) {
                event.changes.fastForEach { it.consume() }
                onSecondaryClick()
                press = null
            }
            return
        }
        val press = press ?: return
        press.keys = event.keyboardModifiers
        if (press.moved || event.type != PointerEventType.Move) return
        if (if (press.mouse) !event.buttons.isPrimaryPressed else !press.held) return
        val change = event.changes.fastFirstOrNull { it.id == press.id } ?: return
        val slop = with(requireDensity()) { (if (press.mouse) MouseDragSlop else TouchDragSlop).toPx() }
        if ((change.position - press.at).getDistance() <= slop) return
        press.moved = true
        val at = requireLayoutCoordinates().localToWindow(change.position)
        if (onDrag?.invoke(RowGrab(press.id, at, touch = !press.mouse)) == true) {
            event.changes.fastForEach { it.consume() }
        }
    }

    override fun onCancelPointerInput() {
        press = null
    }

    fun menuAnchor(): MenuAnchor? {
        if (!isAttached) return null
        val row = requireLayoutCoordinates()
        val top = row.positionInWindow()
        val press = press
        if (press != null && press.mouse) {
            val at = row.localToWindow(press.at)
            return MenuAnchor(at.x.roundToInt(), at.y.roundToInt(), at.y.roundToInt(), mouse = true)
        }
        val inset = with(requireDensity()) { KeyboardMenuInset.toPx() }
        val x = press?.at?.x
            ?: if (requireLayoutDirection() == LayoutDirection.Ltr) inset else row.size.width - inset
        return MenuAnchor(
            x = (top.x + x).roundToInt(),
            top = top.y.roundToInt(),
            bottom = (top.y + row.size.height).roundToInt(),
        )
    }
}
