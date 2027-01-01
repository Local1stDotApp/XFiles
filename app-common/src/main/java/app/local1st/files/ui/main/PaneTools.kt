package app.local1st.files.ui.main

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

/** The screens that open beside a tree on a tablet instead of full screen. */
enum class PaneToolKind { VIEWER }

/**
 * Where a tool opens. With both trees side by side on a tablet, it opens across from the pane
 * in use, so the tree it came from stays beside it. A window with room for a third column shows
 * it there, and covers neither tree. Phones keep the full screen.
 */
object PaneToolPlacement {
    /** From here on each tree keeps the width of a phone, 360 dp, beside the column. */
    private const val COLUMN_MIN_WINDOW_DP = 1200f
    private const val COLUMN_SHARE = 0.4f

    /**
     * Where the column meets the trees, from the window's left edge; null without room for one.
     * It comes last in reading order.
     */
    fun columnPx(windowDp: Float, windowPx: Int, leftToRight: Boolean): Float? = when {
        windowDp < COLUMN_MIN_WINDOW_DP -> null
        leftToRight -> windowPx * (1f - COLUMN_SHARE)
        else -> windowPx * COLUMN_SHARE
    }

    /**
     * [active]: the pane the person works in. [covered]: the pane that already shows tools; new
     * ones join it, so one tree always stays in view. Null: the full screen.
     */
    fun side(besideTree: Boolean, active: Int, covered: Int?): Int? =
        if (!besideTree) null else covered ?: (1 - active)
}

/**
 * The tools open beside a tree, oldest first; the last one shows. The app keeps one request of
 * each kind, so opening another of a kind (the next file, say) takes the old one's place, on top.
 */
data class PaneToolStack(val items: List<Item> = emptyList()) {
    data class Item(val kind: PaneToolKind, val id: String)

    val top: Item? get() = items.lastOrNull()
    val isEmpty: Boolean get() = items.isEmpty()

    fun index(kind: PaneToolKind): Int = items.indexOfFirst { it.kind == kind }

    fun open(item: Item): PaneToolStack = PaneToolStack(items.filter { it.kind != item.kind } + item)

    fun close(kind: PaneToolKind): PaneToolStack = PaneToolStack(items.filter { it.kind != kind })
}

/**
 * The tools beside a tree on a tablet: the pane they cover, if any, and their order. The browser
 * reports its layout; the viewer opens through [open] and shows through [PaneTool].
 */
object PaneTools {
    /**
     * [besideTree]: both trees show side by side on a screen tall enough for a tool beside one.
     * [splitPx]: where the two panes meet, from the window's left edge, while no tool has a
     * column. [columnPx]: where a tool's own column meets the trees, or null in a window without
     * room for one (see [PaneToolPlacement.columnPx]).
     */
    data class Layout(
        val besideTree: Boolean = false,
        val splitPx: Float = 0f,
        val leftToRight: Boolean = true,
        val columnPx: Float? = null,
    )

    private val _layout = MutableStateFlow(Layout())
    val layout: StateFlow<Layout> = _layout.asStateFlow()

    private val _side = MutableStateFlow<Int?>(null)

    /** The pane the tools cover, or null while none is open beside a tree, or in its own column. */
    val side: StateFlow<Int?> = _side.asStateFlow()

    private val _stack = MutableStateFlow(PaneToolStack())
    val stack: StateFlow<PaneToolStack> = _stack.asStateFlow()

    private val _browserInFront = MutableStateFlow(true)

    /** Settings, Search and the like cover the browser and the tools beside its tree. */
    val browserInFront: StateFlow<Boolean> = _browserInFront.asStateFlow()

    /** The pane the person works in, from the browser's view model. */
    @Volatile
    var activePane: () -> Int = { 0 }

    /** Whether the person last worked in a tool, and not in the trees beside it. */
    private var toolInUse = false

    /**
     * Whether keys that no view had a use for are the browser's. Over a pane, a tool has them; in
     * its own column, it has them once the person works in it.
     */
    val browserTakesKeys: Boolean
        get() = _stack.value.isEmpty || (_layout.value.columnPx != null && !toolInUse)

    fun onToolUsed() {
        toolInUse = true
    }

    fun onTreeUsed() {
        toolInUse = false
    }

    /**
     * Notes that [kind] opens. True: it shows beside a tree. False: the full screen, as on a
     * phone. Once tools are open, new ones join them, also after the window narrows.
     */
    fun open(kind: PaneToolKind, id: String): Boolean {
        val stack = _stack.value
        if (!_browserInFront.value) {
            // Opened over Settings, say: full screen above it, as on a phone.
            if (stack.index(kind) >= 0) close(kind)
            return false
        }
        if (_layout.value.columnPx == null) {
            _side.value = PaneToolPlacement.side(
                besideTree = _layout.value.besideTree || !stack.isEmpty,
                active = activePane(),
                covered = _side.value,
            ) ?: return false
        }
        _stack.value = stack.open(PaneToolStack.Item(kind, id))
        return true
    }

    fun close(kind: PaneToolKind) {
        val next = _stack.value.close(kind)
        _stack.value = next
        if (next.isEmpty) {
            _side.value = null
            toolInUse = false
        }
    }

    /** Open tools move between a column of their own and the pane across from the one in use. */
    fun setLayout(layout: Layout) {
        if (_layout.value == layout) return
        if (layout.columnPx != null) {
            _side.value = null
        } else if (layout.besideTree && _side.value == null && !_stack.value.isEmpty) {
            _side.value = PaneToolPlacement.side(besideTree = true, active = activePane(), covered = null)
        }
        _layout.value = layout
    }

    fun setBrowserInFront(inFront: Boolean) {
        _browserInFront.value = inFront
    }
}

/** False while the tool sits under another one, or behind Settings: see [PaneTool]. */
val LocalPaneToolShown = compositionLocalOf { true }

/**
 * A tool: in its column or over its pane while it is in [PaneTools.stack] and both trees show side
 * by side, full screen otherwise. Only the top one shows, takes touches and answers Back; those
 * under it keep running, out of sight, and leave the keyboard.
 */
@Composable
fun PaneTool(kind: PaneToolKind, content: @Composable () -> Unit) {
    val stack by PaneTools.stack.collectAsState()
    val layout by PaneTools.layout.collectAsState()
    val side by PaneTools.side.collectAsState()
    val browserInFront by PaneTools.browserInFront.collectAsState()
    val index = stack.index(kind)
    val inStack = index >= 0
    val shows = !inStack || (browserInFront && stack.top?.kind == kind)
    val column = layout.columnPx.takeIf { inStack }
    val covered = side.takeIf { inStack && layout.besideTree }
    val owner = rememberNavigationEventDispatcherOwner(enabled = shows)
    var hasFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(shows, hasFocus) {
        if (!shows && hasFocus) focusManager.clearFocus(force = true)
    }
    Box(
        Modifier
            .zIndex(
                when {
                    !inStack -> 0f
                    // Behind the screen that covers the browser, so it takes no touches.
                    !browserInFront -> -1f
                    else -> 1f + index
                },
            )
            .then(
                when {
                    column != null -> Modifier.paneArea(onLeft = !layout.leftToRight, splitPx = column)
                    covered != null ->
                        Modifier.paneArea(onLeft = (covered == 0) == layout.leftToRight, splitPx = layout.splitPx)
                    else -> Modifier
                },
            )
            .then(if (shows) Modifier else Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { })
            // The tree under it takes no touches through the tool's gaps.
            .then(
                if (inStack && shows) {
                    Modifier.onPress(PaneTools::onToolUsed)
                } else {
                    Modifier
                },
            )
            .then(
                if (inStack) {
                    Modifier.onFocusChanged {
                        hasFocus = it.hasFocus
                        if (it.hasFocus) PaneTools.onToolUsed()
                    }.focusGroup()
                } else {
                    Modifier
                },
            ),
    ) {
        CompositionLocalProvider(
            LocalNavigationEventDispatcherOwner provides owner,
            LocalPaneToolShown provides shows,
        ) {
            content()
        }
    }
}

/** The part of the window that no tool covers: beside its column, or the pane across from it. */
@Composable
internal fun Modifier.besidePaneTools(): Modifier {
    val stack by PaneTools.stack.collectAsState()
    val layout by PaneTools.layout.collectAsState()
    val side by PaneTools.side.collectAsState()
    if (stack.isEmpty) return this
    val column = layout.columnPx
    val covered = side.takeIf { layout.besideTree }
    return when {
        column != null -> this.paneArea(onLeft = layout.leftToRight, splitPx = column)
        covered != null -> this.paneArea(onLeft = (covered == 0) != layout.leftToRight, splitPx = layout.splitPx)
        else -> this
    }
}

/** Calls [action] for every press inside, whatever takes it. */
internal fun Modifier.onPress(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) action()
        }
    }
}

/** The part of the window on one side of [splitPx], at full height. */
private fun Modifier.paneArea(onLeft: Boolean, splitPx: Float): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val split = splitPx.roundToInt()
    // A window that has just become narrower than the split, as when a phone is folded, reports
    // its new layout a frame later. Without any width for that frame a pager loses its page.
    val splits = split in 1..<width
    val left = if (splits && !onLeft) split else 0
    val right = if (splits && onLeft) split else width
    val placeable = measurable.measure(Constraints.fixed(right - left, height))
    layout(width, height) { placeable.place(left, 0) }
}
