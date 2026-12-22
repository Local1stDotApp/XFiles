package app.local1st.files.ui.browser

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import kotlin.math.roundToInt

/** Where the dragged rows would go: into [folder], by its own [row] or, when null, as what [pane] has open. */
internal data class DropSpot(val pane: Int, val folder: XEntry, val row: String?, val takes: Boolean)

/** A pane that rows can be dropped on. Positions are in the window. */
internal interface DropZone {
    operator fun contains(inWindow: Offset): Boolean

    fun rowAt(inWindow: Offset): TreeNode?

    /** The folder the pane has open, where a drop goes that is on no folder's row. */
    val folder: XEntry?
}

/**
 * Whether [entries] can go into [folder] at all: not into themselves, and not where they all are
 * already.
 */
internal fun canDropInto(folder: XEntry, entries: List<XEntry>): Boolean {
    val path = generateSequence(folder.id) { XId.parent(it) }.toHashSet()
    return entries.none { it.id in path } && entries.any { XId.parent(it.id) != folder.id }
}

/**
 * Rows dragged from one pane into another, while both are in view. A mouse drags at once, a finger
 * after a long press (see [rowPointer]). The drop copies; with Shift held, it moves.
 *
 * Inside the app's window only, with its own pointer events and not the system's drag and drop:
 * those say which keys are held, so what the drop would do shows before it is done.
 */
@Stable
class PaneDrag(
    private val isWritable: (XEntry) -> Boolean,
    private val onStart: () -> Unit,
    private val onDrop: (folder: XEntry, entries: List<XEntry>, move: Boolean) -> Unit,
) {
    /** What is dragged; empty while nothing is. */
    var entries by mutableStateOf<List<XEntry>>(emptyList())
        private set
    val active: Boolean get() = entries.isNotEmpty()

    internal var moves by mutableStateOf(false)
        private set
    internal var spot by mutableStateOf<DropSpot?>(null)
        private set

    /** In the window. */
    internal var position by mutableStateOf(Offset.Zero)
        private set
    internal var touch = false
        private set
    internal val zones = HashMap<Int, DropZone>()
    internal var area: LayoutCoordinates? = null
    private var from = -1
    private var pointer = PointerId(0)

    internal fun start(pane: Int, entries: List<XEntry>, grab: RowGrab) {
        from = pane
        pointer = grab.pointer
        touch = grab.touch
        position = grab.inWindow
        moves = false
        spot = null
        this.entries = entries
        onStart()
    }

    fun cancel() {
        entries = emptyList()
        spot = null
    }

    /** Finds the spot under the pointer again: it or the rows have moved. */
    internal fun aim() {
        val (pane, zone) = zones.entries.firstOrNull { it.key != from && position in it.value }
            ?: run { spot = null; return }
        val row = zone.rowAt(position)?.takeIf { it.entry.isDir }
        val folder = row?.entry ?: zone.folder ?: run { spot = null; return }
        val before = spot
        // Whether a folder can be written may take a look at the disk: once for each.
        if (before != null && before.pane == pane && before.row == row?.key && before.folder.id == folder.id) return
        spot = DropSpot(pane, folder, row?.key, canDropInto(folder, entries) && isWritable(folder))
    }

    /** Follows the dragging pointer. The screen's, not the row's: the row may leave the list meanwhile. */
    internal fun track(event: PointerEvent) {
        if (!active) return
        val change = event.changes.fastFirstOrNull { it.id == pointer }
        // One that ends consumed, before anything below could do it, was taken away by the system.
        if (change == null || (!change.pressed && change.isConsumed)) {
            cancel()
            return
        }
        moves = event.keyboardModifiers.isShiftPressed
        val movedOrUp = change.positionChanged() || !change.pressed
        position = area?.takeIf { it.isAttached }?.localToWindow(change.position) ?: change.position
        event.changes.fastForEach { it.consume() }
        if (movedOrUp || spot == null) aim()
        if (!change.pressed) drop()
    }

    private fun drop() {
        val spot = spot
        val dropped = entries
        val move = moves
        cancel()
        // Also into a folder that cannot be written: the one that takes the drop says so.
        if (spot != null && canDropInto(spot.folder, dropped)) onDrop(spot.folder, dropped, move)
    }
}

/** On the screen that holds the panes, and [DragBadge]. */
internal fun Modifier.paneDragArea(drag: PaneDrag): Modifier = this
    .onPlaced { drag.area = it }
    .pointerInput(drag) {
        awaitPointerEventScope {
            while (true) drag.track(awaitPointerEvent(PointerEventPass.Initial))
        }
    }

/** What is dragged and where it would go, at the pointer. */
@Composable
internal fun DragBadge(drag: PaneDrag) {
    val first = drag.entries.firstOrNull() ?: return
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 6.dp,
        modifier = Modifier
            .layout { measurable, constraints ->
                val badge = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val at = drag.area?.takeIf { it.isAttached }?.windowToLocal(drag.position) ?: drag.position
                    // Beside a mouse's arrow, but above a finger, which would cover it.
                    val x = if (drag.touch) at.x - badge.width / 2f else at.x + 16.dp.toPx()
                    val y = if (drag.touch) at.y - badge.height - 32.dp.toPx() else at.y + 16.dp.toPx()
                    badge.place(
                        x.roundToInt().coerceAtMost(constraints.maxWidth - badge.width).coerceAtLeast(0),
                        y.roundToInt().coerceAtMost(constraints.maxHeight - badge.height).coerceAtLeast(0),
                    )
                }
            }
            .widthIn(max = 320.dp)
            .testTag("xfiles_drag"),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntryIcon(
                first,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    first.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                drag.spot?.takeIf { it.takes }?.let { spot ->
                    val action = stringResource(if (drag.moves) R.string.move_to_title else R.string.copy_to_title)
                    Text(
                        "$action ${spot.folder.name}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (drag.entries.size > 1) {
                Spacer(Modifier.width(12.dp))
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { Text("${drag.entries.size}") }
            }
        }
    }
}

/** Outlines [pane] while a drop would go into the folder it has open. */
@Composable
internal fun DropOutline(drag: PaneDrag, pane: Int, corner: Dp, color: Color) {
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            val spot = drag.spot
            if (spot == null || spot.pane != pane || spot.row != null || !spot.takes) return@drawBehind
            val stroke = 2.dp.toPx()
            drawRoundRect(
                color,
                topLeft = Offset(stroke / 2f, stroke / 2f),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = CornerRadius(corner.toPx() - stroke / 2f),
                style = Stroke(stroke),
            )
        },
    )
}

/**
 * Scrolls [pane]'s list while the pointer rests near its top or bottom edge, faster the nearer it
 * is, so that a drag reaches every folder. [yInPane] says where in the list the pointer is, and
 * [top] and [bottom] how much of the list the floating bars cover.
 */
@Composable
internal fun DragScroll(
    drag: PaneDrag,
    pane: Int,
    list: LazyListState,
    top: Dp,
    bottom: Dp,
    yInPane: (inWindow: Offset) -> Float?,
) {
    val over by remember(drag, pane) { derivedStateOf { drag.active && drag.spot?.pane == pane } }
    if (!over) return
    val density = LocalDensity.current
    LaunchedEffect(drag, pane, list, top, bottom, density) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            val y = yInPane(drag.position) ?: continue
            val step = with(density) {
                val edge = DragScrollEdge.toPx()
                val height = list.layoutInfo.viewportSize.height.toFloat()
                // Beyond the rows in full view, beside the header and the toolbar: a row that
                // is aimed at must not slide away.
                val start = (top.toPx() - edge).coerceAtLeast(0f)
                val end = (height - bottom.toPx() + edge).coerceAtMost(height)
                edgeSpeed(y, start, end, edge) * DragScrollSpeed.toPx() * seconds
            }
            if (step != 0f && list.scrollBy(step) != 0f) drag.aim()
        }
    }
}

/** How near an edge a drag scrolls the list, and how fast it does at the edge, in a second. */
private val DragScrollEdge = 56.dp
private val DragScrollSpeed = 900.dp

/** -1 at [start] and beyond, 1 at [end] and beyond, 0 from [edge] inside them. */
internal fun edgeSpeed(y: Float, start: Float, end: Float, edge: Float): Float = when {
    end - start < edge * 2 -> 0f
    y < start + edge -> -((start + edge - y) / edge).coerceAtMost(1f)
    y > end - edge -> ((y - end + edge) / edge).coerceAtMost(1f)
    else -> 0f
}
