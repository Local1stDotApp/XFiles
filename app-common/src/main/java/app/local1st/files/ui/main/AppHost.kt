package app.local1st.files.ui.main

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.local1st.files.R
import app.local1st.files.di.Graph
import app.local1st.files.ui.appinfo.AppInfoScreen
import app.local1st.files.ui.components.SnackbarRoom
import app.local1st.files.ui.dialogs.MainDialogs
import app.local1st.files.ui.dialogs.OpsConflicts
import app.local1st.files.ui.dialogs.OpsHost
import app.local1st.files.ui.motion.AppScreenSurface
import app.local1st.files.ui.motion.AppScreenSwitcher
import app.local1st.files.ui.motion.DisplayBoundsMargin
import app.local1st.files.ui.motion.EnteringStartOffset
import app.local1st.files.ui.motion.frontPose
import app.local1st.files.ui.motion.rearPose
import app.local1st.files.ui.motion.rememberDisplayCornerRadius
import app.local1st.files.ui.motion.scrimAlpha
import app.local1st.files.ui.motion.towardEndSign
import app.local1st.files.ui.navigationBarsStable
import app.local1st.files.ui.search.SearchScreen
import app.local1st.files.ui.settings.SettingsScreen
import app.local1st.files.ui.viewer.ViewerScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Over the tools beside a tree, whose order starts at 1 (see [PaneTool]). */
private const val PaneToolsAbove = 100f

/** Top-level screen host. At most two destinations are composed: the front page and, during
 * a transition, the page behind it. */
@Composable
fun AppHost(vm: MainViewModel) {
    val backStack = vm.screenBackStack
    val snackbarHostState = remember { SnackbarHostState() }
    val sessionReady by vm.sessionReady.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val displayCornerRadius = rememberDisplayCornerRadius()
    val scope = rememberCoroutineScope()
    val switcher = remember {
        AppScreenSwitcher(stack = backStack.toList(), scope = scope)
    }
    val holder = rememberSaveableStateHolder()
    val seenIds = remember { mutableSetOf<Long>() }
    val enteringOffsetPx = with(density) { EnteringStartOffset.toPx() }
    val marginPx = with(density) { DisplayBoundsMargin.toPx() }
    val towardEnd = towardEndSign(layoutDirection)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    LaunchedEffect(switcher) {
        snapshotFlow { backStack.toList() }.collect(switcher::onStackChanged)
    }

    LaunchedEffect(vm) {
        vm.snackbar.collect { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(vm) {
        // The latest, not each in its turn: deleting one picture after another, Undo has to be
        // the last one's, and not wait behind the others.
        vm.snackbarActions.collectLatest { request ->
            val result = snackbarHostState.showSnackbar(
                message = request.message,
                actionLabel = request.label,
                // Long enough to read the message and reach Undo.
                duration = if (request.isLong) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) request.run()
        }
    }
    if (sessionReady) LegacySafGrantHost(vm)
    if (sessionReady) SafLocationPickerHost(vm)
    if (sessionReady) AppDataPickerHost(vm)

    val canGoBack = backStack.size > 1
    val gestureState = rememberNavigationEventState(
        currentInfo = NavigationEventInfo.None,
        backInfo = if (canGoBack) listOf(NavigationEventInfo.None) else emptyList(),
    )
    val backPreview = remember { object { var ignore = false } }
    LaunchedEffect(gestureState, switcher) {
        snapshotFlow { gestureState.transitionState }.collect { transition ->
            if (transition is NavigationEventTransitionState.InProgress) {
                if (backPreview.ignore) return@collect
                val current = backStack.lastOrNull() ?: return@collect
                val previous = backStack.getOrNull(backStack.lastIndex - 1) ?: return@collect
                switcher.onPreview(transition.latestEvent, current, previous)
            } else {
                backPreview.ignore = false
            }
        }
    }
    NavigationBackHandler(
        state = gestureState,
        isBackEnabled = canGoBack,
        onBackCancelled = {
            backPreview.ignore = false
            switcher.cancelPreview()
        },
        onBackCompleted = {
            backPreview.ignore = true
            switcher.completeBack { vm.navigateBack() }
        },
    )

    val front = switcher.front
    val rear = switcher.rear
    // Tools beside the tree (tablets) wait behind Settings, Search and the like.
    val browserInFront = backStack.lastOrNull()?.screen is AppScreen.Browser
    SideEffect { PaneTools.setBrowserInFront(browserInFront) }
    val paneViewer by vm.paneViewer.collectAsStateWithLifecycle()
    val renderedIds = listOfNotNull(front.id, rear?.id)
    SideEffect {
        seenIds += renderedIds
        val live = backStack.map { it.id }.toSet() + renderedIds
        seenIds.filter { it !in live }.forEach { id ->
            holder.removeState(id)
            seenIds.remove(id)
        }
    }

    val container = LocalWindowInfo.current.containerSize
    var measuredWidth by remember { mutableFloatStateOf(0f) }
    var measuredHeight by remember { mutableFloatStateOf(0f) }
    val widthPx = measuredWidth.takeIf { it > 1f } ?: container.width.toFloat().coerceAtLeast(1f)
    val heightPx = measuredHeight.takeIf { it > 1f } ?: container.height.toFloat().coerceAtLeast(1f)
    val rearPose = switcher.rearPose(heightPx, marginPx, enteringOffsetPx, towardEnd)
    val frontPose = switcher.frontPose(widthPx, heightPx, marginPx, enteringOffsetPx, towardEnd)
    val scrim = switcher.scrimAlpha(isDark)

    val layers = buildList {
        if (rear != null) add(rear to rearPose)
        add(front to frontPose)
    }
    // Only the page on top of the stack takes touches. A push puts the new page there while
    // the old one is still visible beside it; a pop puts the revealed page there while the
    // closing one slides away. A committed back gesture pops only after its motion, so until
    // then neither page may start a navigation: the closing page is fading out, and a push
    // from the revealed page would land on top of the page being closed.
    val inputTopId = backStack.lastOrNull()?.id
    val committingBack = switcher.mode == AppScreenSwitcher.Mode.BackCommit

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged {
                measuredWidth = it.width.toFloat()
                measuredHeight = it.height.toFloat()
            }
            .background(MaterialTheme.colorScheme.background)
            .semantics { testTagsAsResourceId = true },
    ) {
        layers.forEachIndexed { index, (entry, pose) ->
            key(entry.id) {
                holder.SaveableStateProvider(entry.id) {
                    AppScreenSurface(
                        pose = pose,
                        displayCornerRadius = displayCornerRadius,
                        mayShowVideo = entry.screen is AppScreen.Viewer,
                        acceptsInput = entry.id == inputTopId && !committingBack,
                    ) {
                        AppScreenBody(vm, entry)
                    }
                }
            }
            if (index == 0 && rear != null && scrim > 0.01f) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = scrim)))
            }
        }

        // A file beside the tree on a tablet: over one pane or in a column, not a screen of its own.
        paneViewer?.let { request ->
            PaneTool(PaneToolKind.VIEWER) {
                // First, so a viewer's own Back (unsaved text, say) comes before closing it.
                BackHandler { vm.closePaneViewer() }
                key(request) {
                    ViewerScreen(vm = vm, request = request, onBack = vm::closePaneViewer)
                }
            }
        }

        // Over every screen: the image viewer asks before it deletes, as the browser does.
        MainDialogs(vm)
        OpsConflicts()

        val snackbarLift by animateIntAsState(SnackbarRoom.px)
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(PaneToolsAbove)
                .windowInsetsPadding(WindowInsets.navigationBarsStable)
                .offset { IntOffset(0, -snackbarLift) },
        ) { SwipeableSnackbar(it) }
    }
}

/** A snackbar that a swipe to either side puts away; its action is then not taken. */
@Composable
private fun SwipeableSnackbar(data: SnackbarData) {
    SwipeToDismissBox(
        state = rememberSwipeToDismissBoxState(),
        backgroundContent = {},
        onDismiss = { data.dismiss() },
    ) {
        Snackbar(data)
    }
}

@Composable
private fun AppScreenBody(vm: MainViewModel, entry: AppScreenEntry) {
    when (val screen = entry.screen) {
        AppScreen.Browser -> Box(Modifier.fillMaxSize()) {
            PermissionGate(
                onGranted = vm::onStorageAccessGranted,
            ) {
                MainScreen(vm)
            }
            // An open file covers its part of the window, and with it the cards' buttons.
            Box(Modifier.besidePaneTools()) { OpsHost() }
        }

        is AppScreen.Search -> SearchScreen(
            vm = vm,
            root = screen.root,
            onBack = { vm.navigateBack(entry.id) },
        )

        AppScreen.Settings -> SettingsScreen(
            onBack = { vm.navigateBack(entry.id) },
        )

        is AppScreen.AppInfo -> AppInfoScreen(
            packageName = screen.packageName,
            onBack = { vm.navigateBack(entry.id) },
        )

        is AppScreen.Viewer -> ViewerScreen(
            vm = vm,
            request = screen.request,
            onBack = { vm.navigateBack(entry.id) },
        )
    }
}

/** Opens the system folder picker for Add location on every API level. */
@Composable
private fun SafLocationPickerHost(vm: MainViewModel) {
    val nonce by Graph.locationActions.pickerNonce.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val uri = if (result.resultCode == Activity.RESULT_OK) data?.data else null
        vm.completeAddLocation(uri, data?.flags ?: 0)
    }
    LaunchedEffect(nonce) {
        if (!Graph.locationActions.takePickerLaunch(nonce)) return@LaunchedEffect
        runCatching { launcher.launch(Graph.locationActions.pickerIntent()) }
            .onFailure { vm.completeAddLocation(null, 0) }
    }
}

/** Opens the system folder picker at Android/data or Android/obb, for Android 11. */
@Composable
private fun AppDataPickerHost(vm: MainViewModel) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.data?.let(vm::completeAppDataPick)
    }
    LaunchedEffect(vm) {
        for (folder in vm.appDataPicks) {
            runCatching { launcher.launch(Graph.appData.pickerIntent(folder)) }
                .onFailure { vm.snackbar.tryEmit(Graph.appContext.getString(R.string.cannot_read, folder.label)) }
        }
    }
}

/** Completes one pending API 26-29 secondary-volume write, then lets it retry in place. */
@Composable
private fun LegacySafGrantHost(vm: MainViewModel) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return
    val saf = Graph.legacySaf ?: return
    val request by saf.pendingGrant.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val data = result.data
        val uri = if (result.resultCode == Activity.RESULT_OK) data?.data else null
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                saf.completePendingGrant(uri, data?.flags ?: 0)
            }
            if (error != null) vm.snackbar.tryEmit(error)
        }
    }

    LaunchedEffect(request?.requestId) {
        val pending = request ?: return@LaunchedEffect
        vm.snackbar.tryEmit("Grant access to ${pending.volume.label} to finish the write")
        runCatching { launcher.launch(saf.pickerIntent(pending)) }
            .onFailure { error ->
                val message = withContext(Dispatchers.IO) {
                    saf.completePendingGrant(null, 0)
                }
                vm.snackbar.tryEmit(message ?: error.message ?: "Cannot open storage picker")
            }
    }
}
