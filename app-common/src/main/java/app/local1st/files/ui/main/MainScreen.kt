package app.local1st.files.ui.main

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBackIos
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.absoluteOffset
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import app.local1st.files.R
import app.local1st.files.core.feedback.FeedbackLink
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.XId
import app.local1st.files.di.Graph
import app.local1st.files.ui.navigationBarsStable
import app.local1st.files.core.fs.XEntry
import app.local1st.files.ui.browser.CrumbBarHeight
import app.local1st.files.ui.browser.DragBadge
import app.local1st.files.ui.browser.PaneController
import app.local1st.files.ui.browser.PaneDrag
import app.local1st.files.ui.browser.PaneUiState
import app.local1st.files.ui.browser.PaneView
import app.local1st.files.ui.browser.paneDragArea
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.local1st.files.ui.dialogs.paneLocationPath
import app.local1st.files.ui.components.TakeSnackbarRoom
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.dialogs.DialogRequest
import app.local1st.files.ui.dialogs.MenuAnchor

private val CompactTargetChipMaxWidth = 96.dp
private val CompactIosChevronSize = 12.dp

/** Between the floating toolbar and the feedback tip above it. */
private val TipGap = 12.dp

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
fun MainScreen(vm: MainViewModel = viewModel()) {
    val sessionReady by vm.sessionReady.collectAsStateWithLifecycle()
    val activePane by vm.activePane.collectAsStateWithLifecycle()
    // Only what this screen shows of each pane: opening or closing a folder changes none of it,
    // so the screen, its toolbar and its pager skip while the pane redraws its own rows.
    val activeState = paneSummary(vm.panes[activePane])
    val otherPaneController = vm.panes[1 - activePane]
    val otherPaneState = paneSummary(otherPaneController)
    val otherPaneDestination = otherPaneState.focusedEntry
    val otherPaneName = paneLocationName(otherPaneDestination, otherPaneState.focusedDirId)
    val mountedVolumes by Graph.roots.mountedVolumes.collectAsStateWithLifecycle()
    // Same list instance until the volumes change, so the lambdas that capture it (the pane
    // header's target chip) stay equal and let the panes skip.
    val volumeRoots = remember(mountedVolumes) { mountedVolumes.map { it.path } }
    val binName = stringResource(R.string.recycle_bin)
    val otherPanePath = paneLocationPath(
        otherPaneDestination,
        otherPaneState.focusedDirId,
        volumeRoots,
        binName,
    )
    val canUseOtherPane = isFileOperationDestination(otherPaneDestination, volumeRoots)
    var initiallyLaidOutPanes by remember(vm) { mutableStateOf<Set<Int>>(emptySet()) }
    var startupContentReady by rememberSaveable(vm) {
        mutableStateOf(sessionReady && activeState.snapshotOnly)
    }
    val wideLayout = LocalConfiguration.current.screenWidthDp >= 700
    // Tablets: the viewer opens over one pane, or in a wide window beside both (see PaneTools).
    val toolsLayout by PaneTools.layout.collectAsStateWithLifecycle()
    val toolsSide by PaneTools.side.collectAsStateWithLifecycle()
    val tools by PaneTools.stack.collectAsStateWithLifecycle()
    val coveredPane = toolsSide.takeIf { toolsLayout.besideTree }
    val columnPx = toolsLayout.columnPx.takeIf { !tools.isEmpty }

    val selectionCount = activeState.selection.size
    val selected = activeState.selectedEntries
    val selectedFiles = selected.filter { !it.isDir }
    val canRestoreSelection = selected.isNotEmpty() && selected.all { entry ->
        entry.scheme == XId.SCHEME_FILE &&
            TrashPaths.isRestorableBinItem(entry.localPath ?: entry.path, volumeRoots)
    }
    val canShareSelection = selectedFiles.isNotEmpty() &&
        selectedFiles.all { canHandoff(it, volumeRoots) }
    val unavailableDestinationLabel = stringResource(R.string.cannot_write, otherPaneName)
    val copyTargetLabel = if (canUseOtherPane) {
        "${stringResource(R.string.copy_to_title)} $otherPaneName"
    } else {
        unavailableDestinationLabel
    }
    val moveTargetLabel = if (canUseOtherPane) {
        "${stringResource(R.string.move_to_title)} $otherPaneName"
    } else {
        unavailableDestinationLabel
    }
    val compressTargetLabel = if (canUseOtherPane) {
        "${stringResource(R.string.compress_to)} $otherPaneName"
    } else {
        unavailableDestinationLabel
    }

    // First, so that Back clears a selection before it turns the files down.
    val incoming by vm.incoming.collectAsStateWithLifecycle()
    BackHandler(enabled = incoming != null) { vm.cancelIncoming() }
    // Beside a tree on a tablet someone may be typing, and the keyboard would lie over the toolbar.
    val focus = LocalFocusManager.current
    LaunchedEffect(incoming?.content) { if (incoming != null) focus.clearFocus(force = true) }
    BackHandler(enabled = selectionCount > 0) {
        vm.activeCtrl.clearSelection()
    }

    val currentVolumeRoots by rememberUpdatedState(volumeRoots)
    val drag = remember(vm) {
        PaneDrag(
            isWritable = { isFileOperationDestination(it, currentVolumeRoots) },
            // A finger drags out of a long press, which has opened the menu.
            onStart = { if (vm.dialog.value is DialogRequest.EntryMenu) vm.dialog.value = null },
            onDrop = vm::dropInto,
        )
    }
    BackHandler(enabled = drag.active) { drag.cancel() }

    // Counts days of use for the one-time feedback tip, and shows it when due.
    LifecycleResumeEffect(vm) {
        vm.onBrowserResumed()
        onPauseOrDispose { }
    }
    val feedbackTipDue by vm.feedbackTipVisible.collectAsStateWithLifecycle()
    val feedbackTipVisible = feedbackTipDue && incoming == null
    val context = LocalContext.current

    // No top app bar at all: the panes extend under the status bar, and the few former
    // top-bar actions live elsewhere (search in the bottom toolbar, Settings in More).
    // On phones the freed top-end slot exposes the otherwise hidden destination pane.
    // The explicit background paints the pane gutters and rounded-corner gaps that
    // Scaffold used to cover.
    // The panes fade out under the status bar (see PaneView) and pass under the floating toolbar as
    // they are, never behind a block of colour.
    Box(
        Modifier
            .fillMaxSize()
            .then(if (wideLayout) Modifier.onPress(PaneTools::onTreeUsed).paneDragArea(drag) else Modifier)
            .background(MaterialTheme.colorScheme.background),
    ) {
        // The toolbar sits one safe area above the screen's foot, or a gap of its own where
        // there is none; the panes' last rows rest clear of it.
        val navPad = WindowInsets.navigationBarsStable
            .asPaddingValues().calculateBottomPadding()
        val toolbarGap = maxOf(navPad, 12.dp)
        val toolbarTop = toolbarGap + FloatingToolbarDefaults.ContainerSize
        val listPadding = PaddingValues(bottom = toolbarTop + 24.dp)
        val horizontalSafe = WindowInsets.displayCutout
            .only(WindowInsetsSides.Horizontal)
            .union(WindowInsets.navigationBarsStable.only(WindowInsetsSides.Horizontal))

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 700.dp
            // A tool beside a tree needs room under its own bars; phones in landscape keep the
            // full screen, like iPhones.
            val besideTree = wide && maxHeight >= 480.dp
            val layoutDirection = LocalLayoutDirection.current
            val density = LocalDensity.current
            val leftInset = horizontalSafe.getLeft(density, layoutDirection)
            val rightInset = horizontalSafe.getRight(density, layoutDirection)
            val splitPx = leftInset + (constraints.maxWidth - leftInset - rightInset) / 2f
            val leftToRight = layoutDirection == LayoutDirection.Ltr
            val columnRoomPx = if (besideTree) {
                PaneToolPlacement.columnPx(maxWidth.value, constraints.maxWidth, leftToRight)
            } else {
                null
            }
            SideEffect {
                PaneTools.setLayout(PaneTools.Layout(besideTree, splitPx, leftToRight, columnRoomPx))
            }
            // A tree beside a tool keeps its last rows above the keyboard, which spans the window.
            val treePadding = if (coveredPane != null || columnPx != null) {
                val ime = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
                PaddingValues(bottom = maxOf(toolbarTop + 24.dp, ime + 8.dp))
            } else {
                listPadding
            }
            if (wide) {
                DisposableEffect(drag, coveredPane) { onDispose { drag.cancel() } }
                Row(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (columnPx == null) {
                                Modifier.windowInsetsPadding(horizontalSafe)
                            } else {
                                // The column at the end has the inset there.
                                val column = if (leftToRight) constraints.maxWidth - columnPx else columnPx
                                Modifier
                                    .padding(end = with(density) { column.coerceAtLeast(0f).toDp() })
                                    .windowInsetsPadding(horizontalSafe.only(WindowInsetsSides.Start))
                            },
                        )
                        .padding(horizontal = 4.dp),
                ) {
                    vm.panes.forEachIndexed { index, pane ->
                        PaneView(
                            controller = pane,
                            active = activePane == index,
                            onActivate = { vm.setActivePane(index) },
                            onOpenEntry = { entry, anchor -> vm.openEntry(pane, entry, anchor) },
                            onEntryMenu = { entry, anchor ->
                                vm.dialog.value = DialogRequest.EntryMenu(entry, anchor = anchor)
                            },
                            onAddLocation = { vm.requestAddLocation() },
                            onInitialLayoutReady = { version ->
                                initiallyLaidOutPanes = initiallyLaidOutPanes + index
                                vm.onPaneInitialLayoutReady(index, version)
                            },
                            contentPadding = treePadding,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                                // Under a tool: out of reach, and out of TalkBack's.
                                .then(if (index == coveredPane) Modifier.clearAndSetSemantics { } else Modifier),
                            // Under a tool there is no other pane to drop on.
                            drag = drag.takeIf { coveredPane == null },
                        )
                    }
                }
            } else {
                val pagerState = rememberPagerState(initialPage = activePane) { 2 }
                LaunchedEffect(pagerState, sessionReady) {
                    if (!sessionReady) return@LaunchedEffect
                    snapshotFlow { pagerState.currentPage }.collect { vm.setActivePane(it) }
                }
                LaunchedEffect(activePane) {
                    if (pagerState.currentPage != activePane &&
                        !pagerState.isScrollInProgress
                    ) {
                        if (sessionReady) pagerState.animateScrollToPage(activePane)
                        else pagerState.scrollToPage(activePane)
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    // The inactive pane's data restores off the critical path, but composing its
                    // full tree here would still charge that work to phone startup. Pager will
                    // compose it naturally when the user begins to swipe toward it.
                    beyondViewportPageCount = 0,
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(horizontalSafe),
                ) { page ->
                    val pane = vm.panes[page]
                    PaneView(
                        controller = pane,
                        active = activePane == page,
                        onActivate = { vm.setActivePane(page) },
                        // On a phone the menu is a sheet; only a mouse has it at the pointer.
                        onOpenEntry = { entry, anchor ->
                            vm.openEntry(pane, entry, anchor?.takeIf { it.mouse })
                        },
                        onEntryMenu = { entry, anchor ->
                            vm.dialog.value = DialogRequest.EntryMenu(entry, anchor = anchor?.takeIf { it.mouse })
                        },
                        onAddLocation = { vm.requestAddLocation() },
                        onInitialLayoutReady = { version ->
                            initiallyLaidOutPanes = initiallyLaidOutPanes + page
                            vm.onPaneInitialLayoutReady(page, version)
                            if (page == activePane) startupContentReady = true
                        },
                        breadcrumbAlignment = if (page == 0) {
                            Alignment.TopStart
                        } else {
                            Alignment.TopEnd
                        },
                        headerOverlay = {
                            val targetPane = 1 - page
                            val targetState = if (targetPane == activePane) {
                                activeState
                            } else {
                                otherPaneState
                            }
                            val targetDestination = targetState.focusedEntry
                            OtherPaneTargetChip(
                                name = paneLocationName(
                                    targetDestination,
                                    targetState.focusedDirId,
                                ),
                                path = paneLocationPath(
                                    targetDestination,
                                    targetState.focusedDirId,
                                    volumeRoots,
                                    binName,
                                ),
                                ready = targetDestination != null,
                                writable = isFileOperationDestination(targetDestination, volumeRoots),
                                activePane = page,
                                onClick = { vm.setActivePane(targetPane) },
                            )
                        },
                        contentPadding = listPadding,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        // Beside a tool, the toolbar keeps to the tree or trees in view.
        val windowWidth = LocalWindowInfo.current.containerSize.width.toFloat()
        val toolEdge = columnPx ?: toolsLayout.splitPx.takeIf { coveredPane != null }
        val toolbarShift = if (toolEdge != null && windowWidth > 0f) {
            val toolOnLeft = if (columnPx != null) !toolsLayout.leftToRight else (coveredPane == 0) == toolsLayout.leftToRight
            val treeCenter = if (toolOnLeft) (toolEdge + windowWidth) / 2f else toolEdge / 2f
            with(LocalDensity.current) { (treeCenter - windowWidth / 2f).toDp() }
        } else {
            0.dp
        }

        // Signature X-plore action bar, reimagined as an Expressive floating toolbar.
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .absoluteOffset(x = toolbarShift)
                .padding(bottom = toolbarGap),
            // No shadow: its own colour sets it apart.
            expandedShadowElevation = 0.dp,
            collapsedShadowElevation = 0.dp,
            content = {
                AnimatedContent(
                    targetState = ToolbarState(selectionCount > 0, incoming),
                    contentKey = { it.hasSelection to (it.incoming != null) },
                    label = "toolbar",
                ) { (hasSelection, share) ->
                    Row {
                        if (!hasSelection && share != null) {
                            SaveSharedBar(
                                share = share,
                                folderName = paneLocationName(
                                    activeState.focusedEntry,
                                    activeState.focusedDirId,
                                ),
                                writable = isFileOperationDestination(activeState.focusedEntry, volumeRoots),
                                onSave = vm::saveIncoming,
                                onNewFolder = vm::requestNewFolder,
                                onCancel = vm::cancelIncoming,
                            )
                        } else if (hasSelection) {
                            TooltipIconButton(stringResource(R.string.clear), Icons.Outlined.Close) {
                                vm.activeCtrl.clearSelection()
                            }
                            Text(
                                "$selectionCount",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.align(Alignment.CenterVertically),
                            )
                            TooltipIconButton(
                                label = copyTargetLabel,
                                icon = Icons.Outlined.ContentCopy,
                                enabled = canUseOtherPane,
                                modifier = Modifier.testTag("xfiles_copy_to"),
                            ) {
                                vm.copySelection(move = false)
                            }
                            TooltipIconButton(
                                label = moveTargetLabel,
                                icon = Icons.AutoMirrored.Outlined.DriveFileMove,
                                enabled = canUseOtherPane,
                                modifier = Modifier.testTag("xfiles_move_to"),
                            ) {
                                vm.copySelection(move = true)
                            }
                            if (canRestoreSelection) {
                                TooltipIconButton(
                                    stringResource(R.string.restore),
                                    Icons.Outlined.RestoreFromTrash,
                                ) { vm.restore(vm.activeCtrl.selectionEntries()) }
                            }
                            TooltipIconButton(
                                stringResource(R.string.delete),
                                Icons.Outlined.Delete,
                                modifier = Modifier.testTag("xfiles_delete"),
                            ) { vm.requestDelete() }
                            TooltipIconButton(
                                label = compressTargetLabel,
                                icon = Icons.Outlined.Archive,
                                enabled = canUseOtherPane,
                            ) { vm.requestCompress() }
                            TooltipIconButton(
                                label = stringResource(
                                    if (canShareSelection) R.string.share
                                    else R.string.share_requires_local_files,
                                ),
                                icon = Icons.Outlined.Share,
                                enabled = canShareSelection,
                            ) { vm.shareSelection() }
                        } else {
                            TooltipIconButton(stringResource(R.string.new_folder), Icons.Outlined.CreateNewFolder) {
                                vm.requestNewFolder()
                            }
                            TooltipIconButton(
                                stringResource(R.string.new_text_file),
                                Icons.AutoMirrored.Outlined.NoteAdd,
                            ) {
                                vm.requestNewTextFile()
                            }
                            TooltipIconButton(
                                stringResource(R.string.search),
                                Icons.Outlined.Search,
                                onClick = dropUnlessResumed { vm.openSearch() },
                            )
                            TooltipIconButton(stringResource(R.string.refresh), Icons.Outlined.Refresh) {
                                vm.activeCtrl.refreshAllExpanded()
                            }
                            val more = remember { arrayOfNulls<LayoutCoordinates>(1) }
                            TooltipIconButton(
                                stringResource(R.string.more),
                                Icons.Outlined.MoreVert,
                                modifier = Modifier.testTag("xfiles_more").onPlaced { more[0] = it },
                            ) {
                                val button = more[0]?.takeIf { wideLayout && it.isAttached }?.boundsInWindow()
                                vm.dialog.value = DialogRequest.EntryMenu(
                                    entry = vm.activeCtrl.focusedDirEntry(),
                                    showSettings = true,
                                    anchor = button?.roundToIntRect()?.let { MenuAnchor(it.left, it.top, it.bottom) },
                                )
                            }
                        }
                    }
                }
            },
        )

        // Snackbars keep a margin of their own, which is the gap above the toolbar or the tip.
        var tipHeightPx by remember { mutableIntStateOf(0) }
        val snackbarRoom = with(LocalDensity.current) {
            val tip = if (feedbackTipVisible) TipGap.roundToPx() + tipHeightPx else 0
            (toolbarTop - navPad).roundToPx() + tip
        }
        TakeSnackbarRoom(snackbarRoom)

        // Just above the floating toolbar.
        AnimatedVisibility(
            visible = feedbackTipVisible,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = toolbarTop + TipGap)
                .onSizeChanged { tipHeightPx = it.height },
        ) {
            FeedbackTipCard(
                onSendFeedback = {
                    FeedbackLink.open(context)
                    vm.closeFeedbackTip(openedForm = true)
                },
                onClose = { vm.closeFeedbackTip(openedForm = false) },
            )
        }

        if (wideLayout) DragBadge(drag)

        val requiredPanes = if (wideLayout) vm.panes.indices else listOf(activePane)
        val currentLayoutReady = requiredPanes.all { index ->
            index in initiallyLaidOutPanes
        }
        LaunchedEffect(sessionReady, currentLayoutReady) {
            if (sessionReady && currentLayoutReady) startupContentReady = true
        }
        if (!sessionReady || !startupContentReady) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    },
                color = MaterialTheme.colorScheme.surface,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingIndicator()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtherPaneTargetChip(
    name: String,
    path: String,
    ready: Boolean,
    writable: Boolean,
    activePane: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val switchLabel = "${stringResource(R.string.switch_pane)}: $path"
    val unavailableLabel = stringResource(R.string.cannot_write, name)
    val tooltip = if (ready && !writable) {
        "$switchLabel · $unavailableLabel"
    } else {
        switchLabel
    }
    val containerColor = when {
        !ready -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)
        writable -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.92f)
        else -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f)
    }
    val contentColor = when {
        !ready -> MaterialTheme.colorScheme.onSurfaceVariant
        writable -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onErrorContainer
    }
    // iOS nav chevrons: thin, and they sit on the side the tap will go.
    val pointingRight = activePane == 0
    val chevron = if (pointingRight) {
        Icons.AutoMirrored.Outlined.ArrowForwardIos
    } else {
        Icons.AutoMirrored.Outlined.ArrowBackIos
    }

    // Alignment belongs to this direct Box child; TooltipBox does not expose a Box scope parent.
    Box(modifier) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                TooltipAnchorPosition.Below,
            ),
            tooltip = { PlainTooltip { Text(tooltip) } },
            state = rememberTooltipState(),
        ) {
            // Keep the visible pill aligned with the 40dp breadcrumb. Compose still expands the
            // actual touch hit area to the platform's 48dp accessibility minimum.
            CompositionLocalProvider(
                LocalMinimumInteractiveComponentSize provides CrumbBarHeight,
            ) {
                Surface(
                    onClick = onClick,
                    shape = MaterialTheme.shapes.extraLarge,
                    color = containerColor,
                    contentColor = contentColor,
                    modifier = Modifier
                        .widthIn(max = CompactTargetChipMaxWidth)
                        .semantics(mergeDescendants = true) {
                            contentDescription = switchLabel
                            if (ready && !writable) {
                                stateDescription = unavailableLabel
                            }
                        },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .defaultMinSize(minHeight = CrumbBarHeight)
                            .padding(
                                start = if (pointingRight) 10.dp else 6.dp,
                                top = 4.dp,
                                end = if (pointingRight) 6.dp else 10.dp,
                                bottom = 4.dp,
                            ),
                    ) {
                        if (!pointingRight) {
                            Icon(
                                chevron,
                                contentDescription = null,
                                modifier = Modifier.size(CompactIosChevronSize),
                            )
                        }
                        Text(
                            name,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(horizontal = 2.dp)
                                .weight(1f, fill = false),
                        )
                        if (pointingRight) {
                            Icon(
                                chevron,
                                contentDescription = null,
                                modifier = Modifier.size(CompactIosChevronSize),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** What the floating toolbar offers: actions on a selection first, then saving what was shared. */
private data class ToolbarState(val hasSelection: Boolean, val incoming: IncomingShare?)

/**
 * The part of a pane [MainScreen] shows. [focusedEntry] and [selectedEntries] come from the pane's
 * listings, which are not snapshot state: they are looked up again with every new state, so the
 * other pane's target chip turns ready once a restored focus is listed.
 */
private data class PaneSummary(
    val selection: Set<String>,
    val snapshotOnly: Boolean,
    val focusedDirId: String?,
    val focusedEntry: XEntry?,
    val selectedEntries: List<XEntry>,
)

private fun PaneController.summary(state: PaneUiState) = PaneSummary(
    selection = state.selection,
    snapshotOnly = state.snapshotOnly,
    focusedDirId = state.focusedDirId,
    focusedEntry = focusedDirEntry(),
    selectedEntries = if (state.selection.isEmpty()) emptyList() else selectionEntries(),
)

/**
 * [pane]'s [PaneSummary], read so that the caller recomposes when the summary changes and not on
 * every new list of rows.
 */
@Composable
private fun paneSummary(pane: PaneController): PaneSummary {
    val summaries = remember(pane) { pane.state.map { pane.summary(it) }.distinctUntilChanged() }
    val initial = remember(pane) { pane.summary(pane.state.value) }
    return summaries.collectAsStateWithLifecycle(initial).value
}

@Composable
private fun paneLocationName(destination: XEntry?, focusedDirId: String?): String {
    destination?.name?.takeIf { it.isNotBlank() }?.let { return it }
    val id = focusedDirId ?: return "…"
    val raw = id.substringAfter("://")
    return when (raw) {
        "@user" -> stringResource(R.string.installed_apps)
        "@system" -> stringResource(R.string.system_apps)
        else -> raw.trimEnd('/').substringAfterLast('/')
            .substringAfterLast(XId.ARCHIVE_SEP)
            .ifEmpty {
                if (id.startsWith(XId.SCHEME_APPS)) stringResource(R.string.apps) else "/"
            }
    }
}

private fun canHandoff(entry: XEntry, volumeRoots: List<String>): Boolean {
    val path = entry.localPath
    if (path != null && TrashPaths.isVolumeBinSymlink(path, volumeRoots)) return false
    return path != null || entry.scheme == XId.SCHEME_SAF
}
