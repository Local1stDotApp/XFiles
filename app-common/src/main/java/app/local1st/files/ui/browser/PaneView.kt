package app.local1st.files.ui.browser

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListDefaults
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.safLeafLabel
import app.local1st.files.ui.components.backdropSource
import app.local1st.files.ui.components.rememberBackdrop
import app.local1st.files.ui.components.rememberSoftTopEdge
import app.local1st.files.ui.dialogs.MenuAnchor
import app.local1st.files.ui.dialogs.OpsRoom
import app.local1st.files.ui.topBarsStable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/**
 * Shared height of a breadcrumb pill and the compact screen's other-pane target chip,
 * so a single header row can keep them on one mid-line.
 */
val CrumbBarHeight = 40.dp

private val PaneCorner = 16.dp

/** Space above a pane's header pills, and again between them and row 0. */
private val HeaderGap = 4.dp

/**
 * Where a pane's floating header ends: the status bar, the pill row and the gaps above and
 * below it. Row 0 rests here, and floating cards below the header start from here.
 * IgnoringVisibility so a hidden bar in the viewer does not reflow the list; union with
 * live insets because pre-R IgnoringVisibility can stick at 0 after return.
 */
@Composable
fun paneHeaderHeight(): Dp =
    WindowInsets.topBarsStable.asPaddingValues().calculateTopPadding() + CrumbBarHeight + HeaderGap * 2

/**
 * One browser pane: breadcrumb bar + flattened tree list.
 * The whole X-plore signature view.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun PaneView(
    controller: PaneController,
    active: Boolean,
    onActivate: () -> Unit,
    /** The anchor is where a menu goes that it may open. */
    onOpenEntry: (XEntry, MenuAnchor?) -> Unit,
    onEntryMenu: (XEntry, MenuAnchor?) -> Unit,
    onAddLocation: () -> Unit,
    onInitialLayoutReady: (treeVersion: Long) -> Unit,
    breadcrumbAlignment: Alignment = Alignment.TopStart,
    headerStartPadding: Dp = 6.dp,
    headerEndPadding: Dp = 6.dp,
    headerOverlay: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    /** With another pane beside this one: rows can be dragged from one into the other. */
    drag: PaneDrag? = null,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val initialScrollIndex = state.initialScrollIndex
    if (initialScrollIndex == null) {
        Surface(
            modifier = modifier.fillMaxSize(),
            color = if (active) MaterialTheme.colorScheme.surface
            else MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(PaneCorner),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
                PaneHeader(
                    focusedDirId = state.focusedDirId,
                    crumbNames = emptyMap(),
                    active = active,
                    breadcrumbAlignment = breadcrumbAlignment,
                    headerStartPadding = headerStartPadding,
                    headerEndPadding = headerEndPadding,
                    headerOverlay = headerOverlay,
                    onCrumbClick = { id ->
                        onActivate()
                        controller.clearHighlight()
                        controller.revealPath(id)
                    },
                )
            }
        }
        return
    }

    // This state is first created only after PaneController has published the fully restored tree.
    // LazyColumn therefore lays out the restored row on its first frame; there is no row-0 frame
    // followed by a corrective scroll (animated or otherwise).
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialScrollIndex)
    val currentOnInitialLayoutReady by rememberUpdatedState(onInitialLayoutReady)
    // Covered destinations leave composition after the transition. Save these booleans with the
    // browser entry so returning from Settings/Search does not replay the lightweight-row phase.
    var richRowsEnabled by rememberSaveable(controller) { mutableStateOf(false) }
    var itemAnimationsEnabled by rememberSaveable(controller) { mutableStateOf(false) }

    // A measured lightweight list is already a valid first frame. Remove the startup cover now;
    // thumbnail painters and animation nodes are enabled only after that frame is safely visible.
    LaunchedEffect(controller, listState, state.treeVersion) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
        currentOnInitialLayoutReady(state.treeVersion)
        if (!richRowsEnabled) {
            withFrameNanos { }
            withFrameNanos { }
            richRowsEnabled = true
        }
    }

    // A background restore may insert saved off-path branches. Let stable item keys preserve the
    // scroll anchor, and enable placement animation only on a later frame after reconciliation.
    LaunchedEffect(state.startupSettled, richRowsEnabled) {
        itemAnimationsEnabled = false
        if (state.startupSettled && richRowsEnabled) {
            withFrameNanos { }
            itemAnimationsEnabled = true
        }
    }

    LifecycleResumeEffect(controller) {
        controller.onShown()
        onPauseOrDispose { }
    }

    // Folders open and close as pictures over the list (see [FolderMotion]). The list is composed
    // with [rows]: the tree's, but for changes inside rows that wait until nothing moves.
    val motionScope = rememberCoroutineScope()
    val motion = remember(controller, listState) { FolderMotion(motionScope, listState, state.nodes) }
    val rows = motion.rowsToCompose(state.nodes)
    SideEffect { motion.afterCompose(rows, state.focusedDirId, enabled = itemAnimationsEnabled) }
    LaunchedEffect(motion, listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) motion.stop() }
    }

    // A reveal expands folders first, and the tree is flattened off the main thread, so the row
    // can reach this list a few frames after the request. Look it up here, in the nodes this list
    // is composed with: an index taken from newer nodes than the list has would land on the wrong
    // row, or be clamped to the old last one.
    val scrollRequest by controller.scrollRequest.collectAsStateWithLifecycle()
    val pendingScroll = scrollRequest
    val pendingIndex = pendingScroll?.let { request ->
        rows.indexOfFirst { node ->
            if (request.key != null) node.key == request.key else node.entry.id == request.id
        }
    } ?: -1
    LaunchedEffect(controller, listState, pendingScroll, pendingIndex) {
        val request = pendingScroll ?: return@LaunchedEffect
        if (pendingIndex < 0) {
            // Gone from the tree in the meantime: give up instead of jumping there later.
            delay(REVEAL_ROW_WAIT_MS)
            controller.onScrollRequestHandled(request, shown = false)
            return@LaunchedEffect
        }
        listState.bringRowIntoView(pendingIndex, rows[pendingIndex].key, request.animate, motion::stop)
        controller.onScrollRequestHandled(request, shown = true)
    }

    val listPlace = remember { ListPlace() }
    if (drag != null) {
        val zone = remember(controller, listState) { ListDropZone(controller, listState, listPlace) }
        DisposableEffect(drag, zone) {
            drag.zones[controller.paneId] = zone
            onDispose { drag.zones.remove(controller.paneId, zone) }
        }
    }

    val paneColor = if (active) MaterialTheme.colorScheme.surface
    else MaterialTheme.colorScheme.surfaceContainerLow
    // The rows fade out under the status bar and the header's pills (see rememberSoftTopEdge);
    // the pills sit on top of that, so their edges stay sharp.
    val backdrop = rememberBackdrop()
    Surface(
        modifier = modifier.fillMaxSize(),
        color = paneColor,
        shape = RoundedCornerShape(PaneCorner),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Rows are padded 4.dp on each side.
            val indentColumns = treeIndentColumns(maxWidth - 8.dp)
            val branch = remember(rows, state.focusedDirId) {
                branchLines(rows, rows.indexOfFirst { it.entry.id == state.focusedDirId })
            }
            val rowsBack = remember(rows, state.focusedDirId) {
                rowsAfterFocusedFolder(rows, state.focusedDirId)
            }
            val addLocationBack = remember(rows, state.focusedDirId) {
                keepsAddLocationRow(rows, state.focusedDirId)
            }
            // The list puts rows that it only keeps right next to those in sight. So when it scrolls
            // to another row they all move, and each would start an item animation that nobody sees:
            // 5 to 7 ms a frame on an Android 9 phone. They go without item animations out there.
            val still = remember(listState, rows, rowsBack, addLocationBack) {
                val kept = rowsBack.first..if (addLocationBack) rows.size else rowsBack.last
                var wasStill = false
                derivedStateOf {
                    val info = listState.layoutInfo
                    val shown = info.visibleItemsInfo
                    // Not before it has laid these rows out: it may slide some of them into sight.
                    val outOfSight = info.totalItemsCount == rows.size + 1 && shown.isNotEmpty() &&
                        areOutOfSight(kept, shown.first().index..shown.last().index)
                    // Scrolled back into sight, they get them again when the list rests: all of them
                    // at once can take longer than a frame.
                    wasStill = outOfSight || wasStill && listState.isScrollInProgress
                    wasStill
                }
            }
            // The same state for every set of rows: a row that has not changed is not composed again.
            val keptStill by rememberUpdatedState(still)
            // Rows scroll edge-to-edge under the status bar and the floating breadcrumb;
            // the top inset only keeps row 0 initially clear of both.
            val headerHeight = paneHeaderHeight()
            val opsRoom = rememberOpsRoom(listState, motion::stop)
            val density = LocalDensity.current
            val bottomPadding = contentPadding.calculateBottomPadding()
            val listPadding = remember(headerHeight, bottomPadding, opsRoom, density) {
                RoomyPadding(headerHeight, bottomPadding, opsRoom, density)
            }

            if (state.loadingRoots && state.nodes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (drag == null) Modifier else Modifier.onPlaced { listPlace.coordinates = it })
                        .onSizeChanged { motion.stop() }
                        // With the pane's colour inside, so the blur is of the pane as it looks.
                        // Without a blur (before Android 13) the Surface's colour already shows, and
                        // a second fill would cost every frame.
                        .backdropSource(backdrop)
                        .then(if (backdrop != null) Modifier.background(paneColor) else Modifier),
                ) {
                    LazyColumn(
                        state = listState,
                        // Not yet while the app starts, whose first frames need the time.
                        cacheWindow = if (itemAnimationsEnabled) {
                            // A new one for the list to fill after each motion.
                            remember(motion, motion.finished) { RowsReady(motion) }
                        } else {
                            LazyListDefaults.cacheWindow(listState)
                        },
                        contentPadding = listPadding,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            count = rows.size,
                            key = { rows[it].key },
                        ) { index ->
                            val node = rows[index]
                            val kept = index in rowsBack
                            if (kept) KeepComposed()
                            EntryRow(
                                node = node,
                                drawn = remember(node.key, motion) { DrawnRow(node.key, motion) },
                                selected = node.entry.id in state.selection,
                                focused = node.entry.id == state.focusedDirId,
                                highlighted = node.entry.id == state.highlightedId ||
                                    drag?.spot?.let { it.takes && it.pane == controller.paneId && it.row == node.key } == true,
                                onClick = { anchor ->
                                    onActivate()
                                    controller.clearHighlight()
                                    onOpenEntry(node.entry, anchor)
                                },
                                onMenu = { anchor ->
                                    onActivate()
                                    controller.clearHighlight()
                                    onEntryMenu(node.entry, anchor)
                                },
                                onPick = { pick ->
                                    onActivate()
                                    controller.clearHighlight()
                                    controller.pick(node, pick)
                                },
                                onDrag = if (drag == null) null else { grab ->
                                    val dragged = controller.entriesToDrag(node.entry)
                                    if (dragged.isNotEmpty()) {
                                        onActivate()
                                        controller.clearHighlight()
                                        drag.start(controller.paneId, dragged, grab)
                                    }
                                    dragged.isNotEmpty()
                                },
                                enabled = !state.snapshotOnly,
                                richContent = richRowsEnabled,
                                indentColumns = indentColumns,
                                branch = branch.getOrElse(index) { BranchLines.None },
                                place = { rowModifier(itemAnimationsEnabled && !(kept && keptStill.value)) },
                            )
                        }
                        item(key = ADD_LOCATION_ROW_KEY) {
                            if (addLocationBack) KeepComposed()
                            AddLocationRow(
                                drawn = remember(motion) { DrawnRow(ADD_LOCATION_ROW_KEY, motion) },
                                enabled = !state.snapshotOnly,
                                onClick = {
                                    onActivate()
                                    controller.clearHighlight()
                                    onAddLocation()
                                },
                                modifier = rowModifier(itemAnimationsEnabled && !(addLocationBack && keptStill.value)),
                            )
                        }
                    }
                    motion.pictures.fastForEach { Spacer(Modifier.motionPicture(it, paneColor)) }
                }
            }

            // Starts at the foot of the header's pills, so nothing at rest is blurred.
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(headerHeight - HeaderGap)
                    .then(rememberSoftTopEdge(paneColor, backdrop)),
            )

            if (drag != null) {
                DropOutline(drag, controller.paneId, PaneCorner, MaterialTheme.colorScheme.primary)
                DragScroll(
                    drag = drag,
                    pane = controller.paneId,
                    list = listState,
                    top = headerHeight,
                    bottom = contentPadding.calculateBottomPadding(),
                    yInPane = { listPlace.localOf(it)?.y },
                )
            }

            // Only the focused path's names: expanding or collapsing a folder then leaves the
            // header's input equal, so the breadcrumb skips instead of recomposing.
            val focusedDirId = state.focusedDirId
            val nodes = state.nodes
            val crumbNames = remember(focusedDirId, nodes) { focusedPathNames(focusedDirId, nodes) }
            PaneHeader(
                focusedDirId = state.focusedDirId,
                crumbNames = crumbNames,
                active = active,
                breadcrumbAlignment = breadcrumbAlignment,
                headerStartPadding = headerStartPadding,
                headerEndPadding = headerEndPadding,
                headerOverlay = headerOverlay,
                onCrumbClick = { id ->
                    onActivate()
                    controller.clearHighlight()
                    controller.revealPath(id)
                },
            )
        }
    }
}

/** Drops onto the pane whose rows [list] shows. */
private class ListDropZone(
    private val controller: PaneController,
    private val list: LazyListState,
    private val place: ListPlace,
) : DropZone {
    override fun contains(inWindow: Offset): Boolean {
        val at = place.localOf(inWindow) ?: return false
        val size = place.coordinates?.size ?: return false
        return at.x >= 0f && at.x < size.width && at.y >= 0f && at.y < size.height
    }

    override fun rowAt(inWindow: Offset): TreeNode? {
        val y = place.localOf(inWindow)?.y ?: return null
        val info = list.layoutInfo
        // Rows scroll under the floating header, which stands for the folder the pane has open.
        if (y < info.beforeContentPadding) return null
        val offset = y + info.viewportStartOffset
        val key = info.visibleItemsInfo.fastFirstOrNull { offset >= it.offset && offset < it.offset + it.size }?.key
        return controller.state.value.nodes.firstOrNull { it.key == key }
    }

    override val folder: XEntry? get() = controller.focusedDirEntry()
}

/** Where a pane's list is on screen. Not a state: nobody draws by it. */
private class ListPlace {
    var coordinates: LayoutCoordinates? = null

    fun localOf(inWindow: Offset): Offset? =
        coordinates?.takeIf { it.isAttached }?.windowToLocal(inWindow)
}

/** A row's place in the list, where the list's own item animations move it once [animated]. */
private fun LazyItemScope.rowModifier(animated: Boolean): Modifier {
    val inset = Modifier.padding(horizontal = RowInset)
    return if (animated) inset.animateItem() else inset
}

/**
 * How far past the pane's edges its rows are made ready, between frames and while the list rests,
 * but not while a folder opens or closes, as [motion] needs the time.
 *
 * By default a list prepares a row or two, and only once it scrolls, so a finger that starts to
 * move needs new rows faster than they are ready, and each is made in the frame that shows it: that
 * took 10 to 15 ms a row on an Android 9 phone, in the first frames of a fling.
 */
private class RowsReady(private val motion: FolderMotion) : LazyLayoutCacheWindow {
    override fun Density.calculateAheadWindow(viewport: Int): Int = if (motion.isRunning) 0 else viewport

    override fun Density.calculateBehindWindow(viewport: Int): Int = viewport / 2
}

/**
 * Keeps this list item composed while it is off screen. Opening a folder pushes the rows after it
 * off screen, where the list would let go of them, and closing the folder brings them all back in
 * its animation's first frame: composing them again there took 45-90 ms on an Android 9 phone.
 * The rows after the focused folder keep themselves (see [rowsAfterFocusedFolder]).
 */
@Composable
private fun KeepComposed() {
    val container = LocalPinnableContainer.current
    DisposableEffect(container) {
        val handle = container?.pin()
        onDispose { handle?.release() }
    }
}

/**
 * A list's padding with [room] more at the top. The list reads it as it measures, so a frame that
 * only changes the room composes nothing.
 */
private class RoomyPadding(
    private val top: Dp,
    private val bottom: Dp,
    private val room: IntState,
    private val density: Density,
) : PaddingValues {
    override fun calculateTopPadding(): Dp = top + with(density) { room.intValue.toDp() }
    override fun calculateBottomPadding(): Dp = bottom
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = 0.dp
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = 0.dp
}

/** The room above row 0 for the cards of running operations, as it opens and closes. */
@Composable
private fun rememberOpsRoom(list: LazyListState, onMove: () -> Unit): IntState {
    val room = remember(list) { mutableIntStateOf(OpsRoom.atStart()) }
    val currentOnMove by rememberUpdatedState(onMove)
    LaunchedEffect(list) {
        snapshotFlow { OpsRoom.px }.collectLatest { px ->
            // Most operations are over at once: the rows don't jump for those.
            if (room.intValue == 0 && px > 0) delay(OPS_ROOM_DELAY_MS)
            snapshotFlow { list.isScrollInProgress }.first { !it }
            if (px != room.intValue) {
                currentOnMove()
                list.changeRoom(room, px)
            }
        }
    }
    return room
}

/**
 * Changes the [room] above row 0. Rows at the top of the list move with it; a list scrolled further
 * down stays as it is on screen, and only gets more or less to scroll.
 */
private suspend fun LazyListState.changeRoom(room: MutableIntState, target: Int) {
    val before = room.intValue
    // How far row 0 is above the place where it rests. Not laid out, it is above the pane.
    val scrolled = layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.let { -it.offset }
    val stays = if (target > before) scrolled != 0 else scrolled == null || scrolled >= before - target
    if (stays) {
        room.intValue = target
        requestScrollToItem(firstVisibleItemIndex, firstVisibleItemScrollOffset + target - before)
        return
    }
    if (scrolled != null && scrolled > 0) {
        // Part of the room is scrolled away already: the rows have only the rest to go.
        room.intValue = before - scrolled
        requestScrollToItem(0)
    }
    animate(
        initialValue = room.intValue.toFloat(),
        targetValue = target.toFloat(),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    ) { value, _ -> room.intValue = value.roundToInt() }
}

/** An operation that runs for longer than this gets room for its card. */
private const val OPS_ROOM_DELAY_MS = 500L

/** How long a reveal waits for its row before it is dropped. */
private const val REVEAL_ROW_WAIT_MS = 3_000L

/**
 * Brings row [index] ([key]) on screen. A row already in full view stays where it is; otherwise it
 * lands about a third of the way down, so some of the folder above it shows too.
 */
private suspend fun LazyListState.bringRowIntoView(
    index: Int,
    key: String,
    animate: Boolean,
    onScroll: () -> Unit,
) {
    val info = layoutInfo
    // Offsets count from the top content padding, below the floating breadcrumb. Found by key:
    // the last layout may predate rows the reveal just inserted.
    val visibleEnd = info.viewportEndOffset - info.afterContentPadding
    val row = info.visibleItemsInfo.firstOrNull { it.key == key }
    if (row != null && row.offset >= 0 && row.offset + row.size <= visibleEnd) return
    val rowSize = info.visibleItemsInfo.firstOrNull()?.size ?: 0
    val rowsAbove = if (rowSize > 0) visibleEnd / 3 / rowSize else 0
    val target = (index - rowsAbove).coerceAtLeast(0)
    onScroll()
    if (animate) animateScrollToItem(target) else scrollToItem(target)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.PaneHeader(
    focusedDirId: String?,
    crumbNames: Map<String, String>,
    active: Boolean,
    breadcrumbAlignment: Alignment,
    headerStartPadding: Dp,
    headerEndPadding: Dp,
    headerOverlay: (@Composable () -> Unit)?,
    onCrumbClick: (String) -> Unit,
) {
    // One row so the compact target chip only takes the width it needs. Overlaying two
    // independently aligned pills forced a worst-case hole on the opposite side.
    val chipOnStart = headerOverlay != null && breadcrumbAlignment == Alignment.TopEnd
    val chipOnEnd = headerOverlay != null && !chipOnStart
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.topBarsStable)
            .padding(
                start = headerStartPadding,
                top = HeaderGap,
                end = headerEndPadding,
            ),
    ) {
        if (chipOnStart) {
            headerOverlay?.invoke()
            Spacer(Modifier.width(8.dp))
        }
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = if (chipOnStart) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            BreadcrumbBar(
                focusedDirId = focusedDirId,
                crumbNames = crumbNames,
                active = active,
                onCrumbClick = onCrumbClick,
                modifier = Modifier.wrapContentWidth(
                    align = if (chipOnStart) Alignment.End else Alignment.Start,
                    unbounded = false,
                ),
            )
        }
        if (chipOnEnd) {
            Spacer(Modifier.width(8.dp))
            headerOverlay?.invoke()
        }
    }
}

/**
 * Floating breadcrumb pill; the list scrolls underneath it.
 *
 * It shares a row (and [CrumbBarHeight] mid-line) with the compact target chip. A floor
 * rather than a fixed height: at large font scales the pill grows instead of clipping
 * the trail.
 */
@Composable
private fun BreadcrumbBar(
    focusedDirId: String?,
    crumbNames: Map<String, String>,
    active: Boolean,
    onCrumbClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val crumbs = crumbsFor(focusedDirId, crumbNames)
    Surface(
        shape = RoundedCornerShape(CrumbBarHeight / 2),
        // On wide screens both panes are visible: the inactive pane's breadcrumb is the target.
        color = if (active) {
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f)
        },
        modifier = modifier.defaultMinSize(
            minWidth = CrumbBarHeight,
            minHeight = CrumbBarHeight,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .horizontalScroll(rememberScrollState(), reverseScrolling = true)
                .padding(horizontal = 12.dp),
        ) {
            if (crumbs.isEmpty()) {
                Text(
                    "XFiles",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    // Padded exactly like a crumb: the fallback and a real trail have to
                    // measure alike at every font scale, or the pill would resize (and jolt
                    // the list under it) every time the tree collapses back to the root.
                    modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
            crumbs.forEachIndexed { index, (id, name) ->
                if (index > 0) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = when {
                        index == crumbs.lastIndex && active -> MaterialTheme.colorScheme.primary
                        index == crumbs.lastIndex -> MaterialTheme.colorScheme.onSecondaryContainer
                        !active -> MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.72f)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .clickable { onCrumbClick(id) }
                        .padding(vertical = 4.dp, horizontal = 1.dp),
                )
            }
        }
    }
}

@Composable
private fun crumbsFor(
    focusedDirId: String?,
    crumbNames: Map<String, String>,
): List<Pair<String, String>> {
    focusedDirId ?: return emptyList()
    // An archive's own root is not a row: the archive file stands for it, one step up.
    val chain = generateSequence(focusedDirId) { XId.parent(it) }
        .filterNot(::isSyntheticArchiveRoot).toList().reversed()
    return chain.map { id ->
        val named = crumbNames[id]
        val raw = id.substringAfter("://")
        val name = named ?: when {
            raw == "@user" -> stringResource(R.string.installed_apps)
            raw == "@system" -> stringResource(R.string.system_apps)
            XId.schemeOf(id) == XId.SCHEME_SAF -> safLeafLabel(id)
            else -> raw.trimEnd('/').substringAfterLast('/')
                .substringAfterLast(XId.ARCHIVE_SEP)
                .ifEmpty { if (id.startsWith(XId.SCHEME_APPS)) stringResource(R.string.apps) else "/" }
        }
        id to name
    }
}
