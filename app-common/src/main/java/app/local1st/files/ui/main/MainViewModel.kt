package app.local1st.files.ui.main

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import app.local1st.files.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.local1st.files.core.feedback.FeedbackTipDebug
import app.local1st.files.core.fs.AddLocationResult
import app.local1st.files.core.fs.AppDataFolder
import app.local1st.files.core.fs.AppsFileSystem
import app.local1st.files.core.fs.DeleteDisposition
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.RenamedFiles
import app.local1st.files.core.fs.SafFileSystem
import app.local1st.files.core.fs.SavedFiles
import app.local1st.files.core.fs.TrashFileSystem
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.priv.PrivilegedAccess
import app.local1st.files.core.fs.priv.SuTransport
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.ops.BackgroundJob
import app.local1st.files.core.ops.BackgroundJobs
import app.local1st.files.core.ops.FileOp
import app.local1st.files.core.ops.OpState
import app.local1st.files.core.ops.OpsService
import app.local1st.files.core.ops.canEditCreatedTextFile
import app.local1st.files.core.ops.canMoveSource
import app.local1st.files.core.ops.uniqueExtractFolderName
import app.local1st.files.core.ops.zipNameFor
import app.local1st.files.core.util.AabConverter
import app.local1st.files.core.util.ApkInstaller
import app.local1st.files.core.util.AppComponents
import app.local1st.files.core.util.ComponentType
import app.local1st.files.core.prefs.Favorite
import app.local1st.files.core.prefs.SessionState
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.core.util.ExternalOpenKind
import app.local1st.files.core.util.ExternalOpenResolver
import app.local1st.files.core.util.InstallPhase
import app.local1st.files.core.util.InstallProgress
import app.local1st.files.core.util.IntentUtils
import app.local1st.files.core.util.OtherApp
import app.local1st.files.core.util.OtherApps
import app.local1st.files.core.util.SharedContent
import app.local1st.files.core.util.XapkObbInstaller
import app.local1st.files.di.Graph
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import app.local1st.files.ui.browser.PaneController
import app.local1st.files.ui.browser.RestoreListingSession
import app.local1st.files.ui.components.UnsavedEdits
import app.local1st.files.ui.dialogs.DialogRequest
import app.local1st.files.ui.dialogs.MenuAnchor
import app.local1st.files.ui.dialogs.OtherPaneOp
import app.local1st.files.ui.dialogs.deleteAsksFirst
import app.local1st.files.ui.viewer.ViewerRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel

/** How long an install job waits for the user to answer the system's confirmation prompt. */
private const val CONFIRMATION_TIMEOUT_MS = 5L * 60 * 1000
private const val WIDE_PANES_MIN_WIDTH_DP = 700
private const val INITIAL_PANE_LAYOUT_TIMEOUT_MS = 1_000L
private const val VOLUME_CHANGE_DEBOUNCE_MS = 300L

private data class PaneInitialLayout(val pane: Int, val treeVersion: Long)

class MainViewModel : ViewModel() {
    private fun text(@androidx.annotation.StringRes id: Int, vararg formatArgs: Any): String =
        Graph.appContext.getString(id, *formatArgs)

    private val startupSessionLoad = Graph.claimStartupSession()
    private val preloadedSession = startupSessionLoad?.snapshot
    private val preloadedActivePane = preloadedSession?.activePane?.coerceIn(0, 1) ?: 0
    private val phoneStartupSnapshot = Graph.appContext.resources.configuration.screenWidthDp <
        WIDE_PANES_MIN_WIDTH_DP

    /** Index of the pane operations act from (its selection) and into (the other one). */
    val activePane = MutableStateFlow(preloadedActivePane)

    val panes = listOf(
        PaneController(
            paneId = 0,
            scope = viewModelScope,
            initialRenderSnapshot = preloadedSession?.panes?.getOrNull(0)?.renderSnapshot
                ?.takeIf { phoneStartupSnapshot && preloadedActivePane == 0 },
            initialFocusedId = preloadedSession?.panes?.getOrNull(0)?.focusedId,
            onGrantNeeded = ::askForAppData,
            onOpenFailed = ::tellOpenFailed,
        ),
        PaneController(
            paneId = 1,
            scope = viewModelScope,
            initialRenderSnapshot = preloadedSession?.panes?.getOrNull(1)?.renderSnapshot
                ?.takeIf { phoneStartupSnapshot && preloadedActivePane == 1 },
            initialFocusedId = preloadedSession?.panes?.getOrNull(1)?.focusedId,
            onGrantNeeded = ::askForAppData,
            onOpenFailed = ::tellOpenFailed,
        ),
    )

    val dialog = MutableStateFlow<DialogRequest?>(null)

    private val navigation = AppNavigationState()
    val screenBackStack = navigation.backStack

    fun navigateBack(expectedEntryId: Long? = null): Boolean =
        navigation.navigateBack(expectedEntryId)

    fun openSettings() {
        navigation.navigate(AppScreen.Settings)
    }

    /** A file open beside the tree on a tablet (see [PaneTools]); null otherwise. */
    val paneViewer = MutableStateFlow<ViewerRequest?>(null)

    private val _deleting = MutableStateFlow<Set<String>>(emptySet())

    /** Ids a delete is at work on. */
    val deleting: StateFlow<Set<String>> = _deleting.asStateFlow()

    private val _deletedMeanwhile = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Ids deleted since a viewer opened. It goes through the folder as it was then, and leaves
     * these out. Undo takes an id out of here again.
     */
    val deletedMeanwhile: StateFlow<Set<String>> = _deletedMeanwhile.asStateFlow()

    /** The editors of this window with something typed and not saved. */
    val unsavedEdits = UnsavedEdits()

    /**
     * Opens [request] in the viewer, in the place of the file that is open there. Something typed
     * into that one and not saved is asked about first, as when it is closed.
     */
    private fun showViewer(request: ViewerRequest) {
        if (request is ViewerRequest.Text && unsavedEdits.holds(request.entry.id)) {
            // Open already, with what was typed: that is what the person comes back to.
            navigation.returnToBrowser(keepTop = screenBackStack.last().screen is AppScreen.Viewer)
            return
        }
        unsavedEdits.leave { presentViewer(request) }
    }

    private fun presentViewer(request: ViewerRequest) {
        _deletedMeanwhile.value = emptySet()
        if (PaneTools.open(PaneToolKind.VIEWER, request.toolId())) {
            paneViewer.value = request
            return
        }
        paneViewer.value = null
        val replacingViewer = screenBackStack.last().screen is AppScreen.Viewer
        navigation.navigate(AppScreen.Viewer(request), replaceTop = replacingViewer)
    }

    fun closePaneViewer() {
        paneViewer.value = null
        PaneTools.close(PaneToolKind.VIEWER)
    }

    private fun ViewerRequest.toolId(): String = when (this) {
        is ViewerRequest.Image -> items.getOrNull(startIndex)?.id.orEmpty()
        is ViewerRequest.Text -> entry.id
        is ViewerRequest.Hex -> entry.id
        is ViewerRequest.Pdf -> entry.id
        is ViewerRequest.Media -> entry.id
    }

    val snackbar = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /**
     * A snackbar with a button, such as Undo after a delete moved files to a Recycle Bin, or
     * without one ([label] null). [isLong]: it may take a while to read.
     */
    class SnackbarAction(
        val message: String,
        val label: String?,
        val isLong: Boolean = label != null,
        val run: () -> Unit = {},
    )

    val snackbarActions = MutableSharedFlow<SnackbarAction>(extraBufferCapacity = 8)

    private fun tellOpenFailed(why: String) {
        snackbarActions.tryEmit(SnackbarAction(why, label = null, isLong = true))
    }

    val activeCtrl: PaneController get() = panes[activePane.value]
    val inactiveCtrl: PaneController get() = panes[1 - activePane.value]

    /** Startup restore, or null while storage access is still missing (see [onStorageAccessGranted]). */
    private var restoreJob: Job? = null

    /** The active pane's critical restore is published; the startup overlay may now settle. */
    /** The one-time feedback card over the browser; see [FeedbackTipPolicy]. */
    val feedbackTipVisible = MutableStateFlow(false)

    /**
     * The browser came to the front: count today as a day the app was used, and show the
     * feedback tip if it is due. Only reached once storage access is granted.
     */
    fun onBrowserResumed() {
        val force = FeedbackTipDebug.consumeForce()
        viewModelScope.launch {
            val today = LocalDate.now().toEpochDay()
            if (Graph.settings.recordOpenAndClaimFeedbackTip(today, force)) {
                feedbackTipVisible.value = true
            }
        }
    }

    /** Either button ends the tip for good. Close says where feedback lives from now on. */
    fun closeFeedbackTip(openedForm: Boolean) {
        if (!feedbackTipVisible.value) return
        feedbackTipVisible.value = false
        if (!openedForm) snackbar.tryEmit(text(R.string.feedback_tip_closed))
    }

    val sessionReady = MutableStateFlow(
        phoneStartupSnapshot && panes[preloadedActivePane].state.value.snapshotOnly,
    )

    /** Buffered because a PaneView can finish layout just before the restore coroutine awaits it. */
    private val paneInitialLayouts = Channel<PaneInitialLayout>(Channel.BUFFERED)

    /** True once the auto-saver runs; gates the final flush in [onCleared]. */
    private var persistenceStarted = false

    init {
        // With tools over one pane on a tablet, work goes on in the tree that stays in view.
        PaneTools.activePane = { activePane.value }
        viewModelScope.launch {
            PaneTools.side.collect { covered ->
                if (covered != null && activePane.value == covered) activePane.value = 1 - covered
            }
        }
        // Without storage access every listing fails, so restoring now would only degrade
        // the saved session (and the saver would then persist the degraded state). The
        // permission gate covers the UI until onStorageAccessGranted starts the restore.
        if (hasStorageAccess(Graph.appContext)) {
            restoreJob = viewModelScope.launch { restoreSession() }
        }
        viewModelScope.launch {
            Graph.opEngine.events.collect { event ->
                panes.forEach { it.refreshDirty(event.dirtyDirIds) }
                val undo = event.undo
                if (undo == null) {
                    snackbar.tryEmit(event.message)
                } else {
                    snackbarActions.tryEmit(
                        SnackbarAction(event.message, text(R.string.undo)) { undoDelete(undo) },
                    )
                }
            }
        }
        viewModelScope.launch {
            SavedFiles.events.collect { saved ->
                if (saved.isNew) {
                    XId.parent(saved.id)?.let { parent ->
                        panes.forEach { it.refresh(parent) }
                        refreshListedFile(parent)
                    }
                } else {
                    refreshListedFile(saved.id)
                }
            }
        }
        // Apps installed, updated or uninstalled, by this app's request or not.
        viewModelScope.launch {
            AppsFileSystem.changedListings(Graph.appContext).collect { listings ->
                panes.forEach { it.refreshDirty(listings) }
            }
        }
        // App-scoped jobs (installs) outlive this ViewModel, so whichever instance is on screen
        // when one finishes shows its outcome.
        viewModelScope.launch {
            BackgroundJobs.messages.collect { snackbar.tryEmit(it) }
        }
        // Root browsing is a Settings switch: mirror it into the fs gate (set before reloading,
        // so paneRoots sees the new value) and rebuild pane roots when it flips. Skip the initial
        // emission — restoreSession applies it and builds the roots itself.
        viewModelScope.launch {
            Graph.settings.rootEnabled.drop(1).collect { enabled ->
                PrivilegedAccess.enabled = enabled
                // A later Magisk grant must be visible the next time Root is opened.
                if (enabled) SuTransport.reset()
                // Invalidate before reloading: cached root:// listings must not stay
                // browsable after disabling (nor keep gate errors after re-enabling),
                // and pinned root:// favorites survive the roots rebuild.
                panes.forEach {
                    it.invalidateScheme(XId.SCHEME_ROOT)
                    it.reloadRoots()
                }
            }
        }
        viewModelScope.launch {
            Graph.settings.privilegedTransport.drop(1).collect { preference ->
                PrivilegedAccess.preference = preference
                SuTransport.reset()
                // A transport change can alter both root:// capabilities and the apps://
                // Android/data fallback, so neither scheme may retain the old transport's data.
                panes.forEach {
                    it.invalidateScheme(XId.SCHEME_ROOT)
                    it.invalidateScheme(XId.SCHEME_APPS)
                    it.reloadRoots()
                }
            }
        }
        // Rebuild roots when favorites change so pinned shortcuts (dis)appear immediately.
        viewModelScope.launch {
            Graph.favorites.filterNotNull().distinctUntilChanged().drop(1).collect {
                panes.forEach { it.reloadRoots() }
            }
        }
        viewModelScope.launch {
            Graph.safLocations.filterNotNull().distinctUntilChanged().drop(1).collect {
                panes.forEach { it.reloadRoots() }
            }
        }
        observeStorageVolumeChanges()
    }

    @OptIn(FlowPreview::class)
    private fun observeStorageVolumeChanges() {
        viewModelScope.launch {
            Graph.roots.volumeEpoch
                .drop(1)
                .debounce(VOLUME_CHANGE_DEBOUNCE_MS)
                .collect { panes.forEach { it.reloadRoots() } }
        }
    }

    private var rootsLocaleTags: String? = null

    /**
     * Root labels and the storage badge are formatted when roots load. A language change recreates
     * the activity but not this view model, so reload the roots to show them in the new language.
     */
    fun onLocalesChanged(languageTags: String) {
        val previous = rootsLocaleTags
        rootsLocaleTags = languageTags
        if (previous != null && previous != languageTags) panes.forEach { it.reloadRoots() }
    }

    /**
     * Storage access transitioned to granted. First grant (or grant after launching
     * without it): run the deferred session restore. Re-grant mid-session (access was
     * revoked and given back): keep the live session, just re-list everything through
     * the now-working permission.
     */
    fun onStorageAccessGranted() {
        val started = restoreJob
        if (started == null) {
            restoreJob = viewModelScope.launch { restoreSession() }
            return
        }
        sessionReady.value = false
        viewModelScope.launch {
            try {
                started.join()
                restorePaneCriticalPaths { _, pane, paneRoots, listings ->
                    pane.restoreAfterGrant(paneRoots, listings)
                }
            } finally {
                sessionReady.value = true
            }
        }
    }

    fun onPaneInitialLayoutReady(pane: Int, treeVersion: Long) {
        paneInitialLayouts.trySend(PaneInitialLayout(pane, treeVersion))
    }

    private suspend fun awaitPaneInitialLayout(pane: Int, treeVersion: Long) {
        withTimeoutOrNull(INITIAL_PANE_LAYOUT_TIMEOUT_MS) {
            while (true) {
                val ready = paneInitialLayouts.receive()
                if (ready.pane == pane && ready.treeVersion == treeVersion) return@withTimeoutOrNull
            }
        }
    }

    /**
     * Reopens the app where it was left: active pane, expanded tree, and focused dir
     * per pane, each validated against what still exists (see PaneController.restore).
     * Only after restoring does the debounced auto-save start, so a half-restored
     * state never overwrites the saved one.
     */
    private suspend fun restoreSession() {
        try {
            val session = startupSessionLoad?.deferred?.await() ?: Graph.settings.loadSession()
            activePane.value = session.activePane.coerceIn(0, panes.lastIndex)

            // On phones the visual cache is safe to show before any filesystem result: its rows
            // are non-interactive and fresh restore below replaces them. Waiting for its measured
            // frame prevents the fresh tree from overtaking the frame it was meant to accelerate.
            if (Graph.appContext.resources.configuration.screenWidthDp < WIDE_PANES_MIN_WIDTH_DP) {
                val active = activePane.value
                val saved = session.panes.getOrNull(active)
                val snapshotVersion = panes[active].showSessionRenderSnapshot(
                    snapshot = saved?.renderSnapshot,
                    savedFocused = saved?.focusedId,
                )
                if (snapshotVersion != null) {
                    sessionReady.value = true
                    awaitPaneInitialLayout(active, snapshotVersion)
                }
            }

            // Restore inputs must be settled first: the root gate (a saved root:// position
            // stats through it) and the favorites cache (saved ids may live under a pinned root).
            Graph.awaitAccessSettings()
            restorePaneCriticalPaths { i, pane, paneRoots, listings ->
                val saved = session.panes.getOrNull(i)
                pane.restore(
                    savedExpanded = saved?.expandedIds.orEmpty(),
                    savedFocused = saved?.focusedId,
                    savedDirectories = saved?.directories.orEmpty(),
                    paneRoots = paneRoots,
                    listings = listings,
                )
            }
            startSessionPersistence()
        } finally {
            // Do not leave the app behind a permanent loading surface if a future restore input
            // starts throwing unexpectedly; each pane already degrades individual IO failures.
            sessionReady.value = true
        }
    }

    /**
     * Loads the common root snapshot once and gives both panes one cold-start listing generation.
     * A phone exposes the active pane as soon as its focused path is ready; its inactive pane then
     * hydrates behind that first usable frame. Wide layouts wait for both visible critical paths.
     */
    private suspend fun restorePaneCriticalPaths(
        restorePane: suspend (
            index: Int,
            pane: PaneController,
            paneRoots: List<XEntry>,
            listings: RestoreListingSession,
        ) -> Job?,
    ) {
        val paneRoots = withContext(Dispatchers.IO) {
            runCatching { Graph.roots.paneRoots() }.getOrDefault(emptyList())
        }
        val listings = RestoreListingSession(
            keyOf = { entry ->
                "${Graph.fsRegistry.resolveScheme(entry)}\u0000${entry.id}"
            },
            readFresh = { entry ->
                runCatching { Graph.fsRegistry.forEntry(entry).list(entry) }
            },
        )
        var listingsHandedOff = false
        try {
            val background = arrayOfNulls<Job>(panes.size)
            val wide = Graph.appContext.resources.configuration.screenWidthDp >=
                WIDE_PANES_MIN_WIDTH_DP
            if (wide) {
                coroutineScope {
                    panes.forEachIndexed { index, pane ->
                        launch {
                            background[index] = restorePane(index, pane, paneRoots, listings)
                        }
                    }
                }
                sessionReady.value = true
            } else {
                val active = activePane.value.coerceIn(0, panes.lastIndex)
                background[active] = restorePane(active, panes[active], paneRoots, listings)
                sessionReady.value = true
                awaitPaneInitialLayout(active, panes[active].state.value.treeVersion)
                val inactive = 1 - active
                background[inactive] = restorePane(inactive, panes[inactive], paneRoots, listings)
            }
            val pending = background.filterNotNull()
            if (pending.isNotEmpty()) {
                // A slow off-path directory must not keep restoreSession alive: doing so delays
                // both the auto-saver and any later storage re-grant forever. Completion handlers
                // retain this one fresh-listing generation until every background merge is done.
                listingsHandedOff = true
                val remaining = AtomicInteger(pending.size)
                pending.forEach { job ->
                    job.invokeOnCompletion {
                        if (remaining.decrementAndGet() == 0) listings.close()
                    }
                }
            }
        } finally {
            if (!listingsHandedOff) listings.close()
        }
    }

    @OptIn(FlowPreview::class)
    private fun startSessionPersistence() {
        persistenceStarted = true
        viewModelScope.launch {
            combine(panes[0].sessionState, panes[1].sessionState, activePane) { p0, p1, active ->
                SessionState(
                    panes = listOf(p0, p1),
                    activePane = active,
                )
            }
                .debounce(500)
                .distinctUntilChanged()
                // A failed write (disk full, ...) must not crash the app or kill the
                // collector — losing one save beats losing the auto-save for the session.
                .collect { runCatching { Graph.settings.saveSession(it) } }
        }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here, dropping any save still sitting in
        // the 500ms debounce — flush the final position on the app scope so the last
        // navigation before exit survives. Skipped if restore never ran (nothing to save,
        // and a blank flush would erase the real saved session).
        if (!persistenceStarted) return
        val state = SessionState(
            panes = panes.map(PaneController::sessionSnapshot),
            activePane = activePane.value,
        )
        Graph.appScope.launch { runCatching { Graph.settings.saveSession(state) } }
    }

    fun setActivePane(index: Int) {
        // The pane under a tool is out of reach.
        if (PaneTools.side.value == index) return
        activePane.value = index
    }

    fun requestAddLocation() {
        viewModelScope.launch {
            if (Graph.settings.locationGuideSeen.first()) {
                Graph.locationActions.requestPicker()
            } else {
                dialog.value = DialogRequest.LocationGuide
            }
        }
    }

    fun finishLocationGuide(continueToPicker: Boolean, dontRemind: Boolean) {
        dialog.value = null
        viewModelScope.launch {
            if (dontRemind) Graph.settings.setLocationGuideSeen(true)
            if (continueToPicker) Graph.locationActions.requestPicker()
        }
    }

    fun completeAddLocation(uri: Uri?, resultFlags: Int) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                Graph.locationActions.addFromPicker(uri, resultFlags)
            }
            val message = when (result) {
                AddLocationResult.Cancelled -> return@launch
                is AddLocationResult.Added -> text(R.string.location_added, result.name)
                is AddLocationResult.AlreadyAdded -> text(R.string.location_already_added, result.name)
                is AddLocationResult.AlreadyLocal -> text(R.string.location_already_local, result.name)
                is AddLocationResult.PinnedLocal -> text(R.string.location_pinned_local, result.name)
                is AddLocationResult.Failed -> text(R.string.location_grant_failed, result.reason)
            }
            snackbar.tryEmit(message)
        }
    }

    private fun askForAppData(folder: AppDataFolder) {
        dialog.value = DialogRequest.AppDataGrant(folder)
    }

    private val _appDataPicks = Channel<AppDataFolder>(Channel.CONFLATED)

    /** Folders to open the system folder picker for, each one once. */
    val appDataPicks: ReceiveChannel<AppDataFolder> = _appDataPicks

    fun pickAppData(folder: AppDataFolder) {
        _appDataPicks.trySend(folder)
    }

    fun completeAppDataPick(uri: Uri) {
        viewModelScope.launch {
            if (withContext(Dispatchers.IO) { Graph.appData.keep(uri) }) panes.forEach { it.retryFailed() }
        }
    }

    fun removeLocation(entry: XEntry) {
        if (entry.scheme != XId.SCHEME_SAF) return
        val locationId = XId.safLocationId(entry.id)
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) { Graph.locationActions.remove(locationId) }
            }.fold(
                onSuccess = { snackbar.tryEmit(text(R.string.location_removed, entry.name)) },
                onFailure = { snackbar.tryEmit(text(R.string.location_grant_failed, it.message ?: text(R.string.generic_error))) },
            )
        }
    }

    /** Pin or unpin an entry as a top-level favorite shortcut. */
    fun toggleFavorite(entry: XEntry) {
        viewModelScope.launch {
            val current = Graph.settings.favorites.first()
            val add = current.none { it.id == entry.id }
            val updated =
                if (add) current + Favorite(entry.id, entry.isDir)
                else current.filter { it.id != entry.id }
            runCatching { Graph.settings.setFavorites(updated) }.fold(
                onSuccess = {
                    snackbar.tryEmit(
                        if (add) text(R.string.favorites_added, entry.name)
                        else text(R.string.favorites_removed, entry.name),
                    )
                },
                onFailure = { snackbar.tryEmit(text(R.string.favorites_update_failed)) },
            )
        }
    }

    // ---- opening entries ----

    /** [menuAnchor]: where a menu goes, for an entry that has nothing to open but its menu. */
    fun openEntry(pane: PaneController, entry: XEntry, menuAnchor: MenuAnchor? = null) {
        if (refuseVolumeBinSymlink(entry)) return
        if (entry.isContainer) {
            // Apps and archives (incl. APKs) expand in place; long-press opens their menu.
            pane.toggleExpand(entry)
            return
        }
        if (entry.kind == EntryKind.APP_COMPONENT) {
            // A component leaf isn't a byte stream: its menu carries Launch / shortcut / copy.
            dialog.value = DialogRequest.EntryMenu(entry, anchor = menuAnchor)
            return
        }
        val extension = OtherApps.extensionOf(entry)
        val app = openWith.value[extension]?.let(ComponentName::unflattenFromString)
        // Another app would show a file without what is typed into it here and not saved.
        if (extension == null || app == null || !OtherApps.canTake(entry) || unsavedEdits.holds(entry.id)) {
            openHere(pane, entry, menuAnchor)
            return
        }
        openAfterRecover(listOf(entry), entry.name) {
            // Nor would it offer what was typed before XFiles was closed.
            val typed = FileTypes.categoryOf(entry.name, entry.mime) == FileCategory.TEXT &&
                withContext(Dispatchers.IO) { Graph.textDrafts.newest(entry.id) } != null
            if (typed) {
                openHere(pane, entry, menuAnchor)
                return@openAfterRecover
            }
            if (OtherApps.open(Graph.appContext, entry, safContentUri(entry), app)) return@openAfterRecover
            if (!OtherApps.isInstalled(Graph.appContext, app)) keepOpenWith(extension, null)
            openHere(pane, entry, menuAnchor)
        }
    }

    // Read as soon as the browser is there, so that the first tap knows it.
    private val openWith = Graph.openWith

    /** Opens a file in XFiles, or asks for an app where XFiles has no viewer for it. */
    private fun openHere(pane: PaneController, entry: XEntry, menuAnchor: MenuAnchor?) {
        when (FileTypes.categoryOf(entry.name, entry.mime)) {
            FileCategory.IMAGE -> {
                val siblings = viewerSiblings(pane, entry, FileCategory.IMAGE)
                val index = siblings.indexOfFirst { it.id == entry.id }.coerceAtLeast(0)
                openAfterRecover(listOf(entry), entry.name, requiredId = entry.id) {
                    showViewer(ViewerRequest.Image(items = siblings, startIndex = index))
                }
            }
            FileCategory.TEXT -> openAfterRecover(listOf(entry), entry.name) {
                showViewer(ViewerRequest.Text(entry))
            }
            FileCategory.AUDIO -> {
                val playlist = viewerSiblings(pane, entry, FileCategory.AUDIO)
                openAfterRecover(listOf(entry), entry.name, requiredId = entry.id) {
                    showViewer(ViewerRequest.Media(entry, playlist))
                }
            }
            FileCategory.VIDEO -> {
                val playlist = viewerSiblings(pane, entry, FileCategory.VIDEO)
                openAfterRecover(listOf(entry), entry.name, requiredId = entry.id) {
                    showViewer(ViewerRequest.Media(entry, playlist))
                }
            }
            FileCategory.DATABASE -> openAfterRecover(listOf(entry), entry.name) {
                showViewer(ViewerRequest.Hex(entry))
            }
            FileCategory.APK, FileCategory.ARCHIVE ->
                // SAF archives are not expandable yet; the chooser is the working path.
                if (entry.scheme == XId.SCHEME_SAF) openWith(entry)
                else dialog.value = DialogRequest.EntryMenu(entry, anchor = menuAnchor)
            FileCategory.PDF -> openAfterRecover(listOf(entry), entry.name) {
                showViewer(ViewerRequest.Pdf(entry))
            }
            FileCategory.GENERIC -> askForApp(entry) { showViewer(ViewerRequest.Hex(entry)) }
        }
    }

    /**
     * Shows [entry] in a window of its own with [open], which says whether one came up. The same
     * file open beside the trees closes then, and something typed into it and not saved is asked
     * about first.
     */
    fun openInNewWindow(entry: XEntry, open: () -> Boolean) {
        if (refuseVolumeBinSymlink(entry)) return
        val go: () -> Unit = {
            if (!open()) {
                snackbar.tryEmit(text(R.string.cannot_read, entry.name))
            } else if (paneViewer.value?.singleFile?.id == entry.id) {
                closePaneViewer()
            }
        }
        if (unsavedEdits.holds(entry.id)) unsavedEdits.leave(go) else go()
    }

    fun openAsHex(entry: XEntry) {
        if (refuseVolumeBinSymlink(entry)) return
        openAfterRecover(listOf(entry), entry.name) {
            showViewer(ViewerRequest.Hex(entry))
        }
    }

    /** [shown]: XFiles has [entry] open already. */
    fun openWith(entry: XEntry, shown: Boolean = false) {
        if (refuseVolumeBinSymlink(entry)) return
        if (!OtherApps.canTake(entry)) {
            snackbar.tryEmit(text(R.string.open_with_requires_local_file))
            return
        }
        askForApp(entry, shown) { snackbar.tryEmit(text(R.string.no_app_can_open, entry.name)) }
    }

    /** Lists the apps that open [entry], or calls [none]. */
    private fun askForApp(entry: XEntry, shown: Boolean = false, none: () -> Unit) =
        openAfterRecover(listOf(entry), entry.name) {
            val screen = screenBackStack.last()
            val viewer = paneViewer.value
            val apps = withContext(Dispatchers.IO) { OtherApps.of(Graph.appContext, entry, safContentUri(entry)) }
            when {
                // The person has gone on to something else.
                dialog.value != null || screenBackStack.last() != screen || paneViewer.value != viewer -> Unit
                apps.isEmpty() -> none()
                else -> dialog.value = DialogRequest.OpenWith(entry, apps, shown)
            }
        }

    /** Opens the file [asked] about in [app], null for XFiles. [always]: and all others like it. */
    fun openIn(app: OtherApp?, asked: DialogRequest.OpenWith, always: Boolean) {
        val entry = asked.entry
        if (app != null && !OtherApps.open(Graph.appContext, entry, safContentUri(entry), app.component)) {
            snackbar.tryEmit(text(R.string.no_app_can_open, entry.name))
            return
        }
        if (always) OtherApps.extensionOf(entry)?.let { keepOpenWith(it, app) }
        if (app == null && !asked.shown) openHere(activeCtrl, entry, menuAnchor = null)
    }

    private fun keepOpenWith(extension: String, app: OtherApp?) {
        viewModelScope.launch { Graph.settings.setOpenWith(extension, app?.component?.flattenToString()) }
    }

    /**
     * A crashed text save leaves the complete bytes in a sibling. Put them back
     * before share or a viewer reads the truncated file. Only [entries] are touched:
     * opening one photo must not rewrite the others in its folder.
     */
    private fun openAfterRecover(
        entries: List<XEntry>,
        failureName: String,
        requiredId: String? = null,
        open: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            val recovered = try {
                withContext(Dispatchers.IO) {
                    recoverOpenedEntries(entries, requiredId, Graph.trash::recoverTruncatedEdits)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                snackbar.tryEmit(error.message ?: text(R.string.cannot_read, failureName))
                return@launch
            }
            refreshRecoveredFolders(recovered)
            open()
        }
    }

    /**
     * A merged save changed a file's size and removed its hidden siblings behind the listing.
     * The folder is re-read for those. Its own row sits in the parent's listing and only
     * takes the new time, as after a text save.
     */
    private fun refreshRecoveredFolders(paths: Set<String>) {
        for (dir in paths.mapNotNullTo(LinkedHashSet()) { File(it).parent }) {
            val id = XId.file(dir)
            panes.forEach { it.refresh(id) }
            refreshListedFile(id)
        }
    }

    private val _incoming = MutableStateFlow<IncomingShare?>(null)

    /** What another app shared and the person has yet to pick a folder for. */
    val incoming: StateFlow<IncomingShare?> = _incoming.asStateFlow()

    private fun receiveShare(intent: Intent) {
        val content = SharedContent.of(intent)
        if (content == null) {
            snackbar.tryEmit(text(R.string.nothing_to_save))
            return
        }
        _incoming.value = IncomingShare(content)
        dialog.value = null
        activeCtrl.clearSelection()
        // Typed text is not given up for this: the editor asks, and the browser comes after it.
        val editing = !unsavedEdits.isEmpty && screenBackStack.last().screen is AppScreen.Viewer
        navigation.returnToBrowser(keepTop = editing)
        if (editing) unsavedEdits.leave { navigation.returnToBrowser() }
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) {
                runCatching { content.entries(Graph.appContext, Graph.freshMountedVolumePaths()) }
                    .getOrDefault(emptyList())
            }
            if (_incoming.value?.content !== content) return@launch
            if (entries.isEmpty()) {
                _incoming.value = null
                snackbar.tryEmit(text(R.string.nothing_to_save))
            } else {
                _incoming.update { it?.copy(entries = entries) }
            }
        }
    }

    fun cancelIncoming() {
        _incoming.value = null
    }

    /** Copies what was shared into the folder open in the active pane. */
    fun saveIncoming() {
        val share = _incoming.value?.takeIf { !it.saving } ?: return
        val destDir = validDestinationOrNotify(activeCtrl.focusedDirEntry()) ?: return
        _incoming.value = share.copy(saving = true)
        viewModelScope.launch {
            val ready = _incoming.first { it?.content !== share.content || it.entries != null }
            // Turned down meanwhile, or another share came.
            if (ready?.content !== share.content) return@launch
            Graph.opEngine.submit(FileOp.Copy(ready.entries.orEmpty(), destDir))
            OpsService.start(Graph.appContext, reading = share.content.uris)
            _incoming.value = null
        }
    }

    /**
     * Routes what other apps hand over: something to save, or an ACTION_VIEW delivered through
     * one of the user-enabled manifest aliases.
     */
    fun openExternalIntent(intent: Intent) {
        if (intent.action == SharedContent.ACTION_SAVE) {
            receiveShare(intent)
            return
        }
        if (intent.action != Intent.ACTION_VIEW || intent.data == null) return
        viewModelScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                val roots = Graph.freshMountedVolumePaths()
                runCatching { ExternalOpenResolver.resolve(Graph.appContext, intent, roots) }
            }
            resolved.fold(
                onSuccess = { (kind, entry) ->
                    val recovered = try {
                        withContext(Dispatchers.IO) {
                            recoverOpenedEntries(listOf(entry), entry.id, Graph.trash::recoverTruncatedEdits)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: IOException) {
                        snackbar.tryEmit(error.message ?: text(R.string.cannot_read, entry.name))
                        return@launch
                    }
                    refreshRecoveredFolders(recovered)
                    when (kind) {
                        ExternalOpenKind.ARCHIVE -> dialog.value = DialogRequest.EntryMenu(entry)
                        ExternalOpenKind.IMAGE -> showViewer(ViewerRequest.Image(listOf(entry), 0))
                        ExternalOpenKind.PDF -> showViewer(ViewerRequest.Pdf(entry))
                        ExternalOpenKind.TEXT -> showViewer(ViewerRequest.Text(entry))
                        ExternalOpenKind.VIDEO -> showViewer(ViewerRequest.Media(entry, listOf(entry)))
                    }
                },
                onFailure = { error ->
                    snackbar.tryEmit(error.message ?: text(R.string.generic_error))
                },
            )
        }
    }

    /** Expand an app and its base APK so the APK's zip contents show inline. */
    fun openAppAsZip(app: XEntry) {
        activeCtrl.revealAppApk(app)
    }

    /** Open the rich in-app details screen for an installed app. */
    fun showAppDetails(packageName: String) {
        navigation.navigate(AppScreen.AppInfo(packageName))
    }

    /** Launch a single activity component (from the component row's menu). */
    fun launchComponent(entry: XEntry) {
        val c = AppComponents.parseId(entry.id) ?: return
        if (c.type != ComponentType.ACTIVITY) return
        if (!IntentUtils.launchActivity(Graph.appContext, c.packageName, c.className)) {
            snackbar.tryEmit(text(R.string.cannot_launch_component, entry.name))
        }
    }

    /** Ask the launcher to pin a home-screen shortcut that opens this activity directly. */
    fun createComponentShortcut(entry: XEntry) {
        val c = AppComponents.parseId(entry.id) ?: return
        if (c.type != ComponentType.ACTIVITY) return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = IntentUtils.createActivityShortcut(
                Graph.appContext, c.packageName, c.className, entry.name,
            )
            snackbar.tryEmit(
                if (ok) text(R.string.shortcut_requested, entry.name)
                else text(R.string.shortcut_not_supported),
            )
        }
    }

    /**
     * Enables or disables one component of an app: our own package via [android.content.pm.PackageManager],
     * any other package via root `pm enable`/`pm disable`. Refreshes the tree so the badge updates.
     */
    fun setComponentEnabled(entry: XEntry, enabled: Boolean) {
        val c = AppComponents.parseId(entry.id) ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { AppComponents.setEnabled(Graph.appContext, c, enabled) }
            }
            result.fold(
                onSuccess = {
                    snackbar.tryEmit(text(if (enabled) R.string.component_enabled else R.string.component_disabled, entry.name))
                    XId.parent(entry.id)?.let { parent -> panes.forEach { it.refresh(parent) } }
                },
                onFailure = { snackbar.tryEmit(it.message ?: text(R.string.cannot_change, entry.name)) },
            )
        }
    }

    /**
     * Installs an APK, split bundle, XAPK with expansion files, or converts an AAB first.
     *
     * The pipeline runs on the app scope as a [BackgroundJob] so [OpsService] keeps the process
     * alive and shows progress: writing a multi-gigabyte XAPK takes minutes, and leaving the
     * app used to kill it.
     * The system shows its own confirm UI and reports the result.
     */
    fun installPackage(entry: XEntry) {
        if (refuseVolumeBinSymlink(entry)) return
        val path = entry.localPath ?: run { snackbar.tryEmit(text(R.string.nothing_to_install)); return }
        val label = entry.name.substringBeforeLast('.').ifBlank { entry.name }
        // The registry is app-wide, so it also guards against a second install of the same entry.
        val job = BackgroundJobs.start(entry.id, label, text(R.string.preparing_install, label))
            ?: run { snackbar.tryEmit(text(R.string.already_installing, entry.name)); return }
        // Start the service while the tap that got us here still makes the app foreground-eligible:
        // once it is backgrounded the system refuses to start new foreground services.
        OpsService.start(Graph.appContext)

        val work = Graph.appScope.launch(Dispatchers.IO) {
            val progress = InstallProgress(
                onPhase = { phase -> job.message(text(phaseMessage(phase))) },
                onBytes = { done, total -> job.bytes(done, total) },
                isCancelled = { job.isCancelled() },
            )
            try {
                val file = File(path)
                when (entry.extension) {
                    "apk" -> {
                        val source = ApkInstaller.ApkSource(file.name, file.length()) { FileInputStream(file) }
                        val verdict = CompletableDeferred<Boolean>()
                        val session = ApkInstaller.install(
                            Graph.appContext, label, listOf(source), progress,
                        ) { verdict.complete(it) }
                        awaitVerdict(job, session, verdict, unwindOnGiveUp = false) {}
                    }
                    "aab" -> {
                        val verdict = CompletableDeferred<Boolean>()
                        val session = AabConverter.install(
                            Graph.appContext, file, label, progress,
                            onResult = { verdict.complete(it) },
                        ) { BackgroundJobs.messages.tryEmit(text(R.string.aab_key_regenerated)) }
                        awaitVerdict(job, session, verdict, unwindOnGiveUp = false) {}
                    }
                    else -> installBundle(entry, file, label, job, progress)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: XapkObbInstaller.UnknownSourcesPermissionException) {
                BackgroundJobs.messages.tryEmit(e.message ?: text(R.string.enable_unknown_apps))
                Graph.appContext.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${Graph.appContext.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            } catch (e: Exception) {
                val message = generateSequence<Throwable>(e) { it.cause }
                    .mapNotNull { it.message }
                    .firstOrNull()
                    ?.lineSequence()
                    ?.firstOrNull()
                    ?.take(180)
                    ?: text(R.string.generic_error)
                BackgroundJobs.messages.tryEmit(text(R.string.install_failed, message))
            } finally {
                BackgroundJobs.finish(job)
            }
        }
        job.attach(work)
    }

    /**
     * Holds the job open until the system reports what the user chose. That keeps the process
     * (and the duplicate-install guard the job doubles as) alive across the confirmation prompt.
     *
     * Giving up — the user cancelled, or nobody answered in [CONFIRMATION_TIMEOUT_MS] — drops the
     * session when leaving it committed would contradict the state we just unwound
     * ([unwindOnGiveUp]) or the cancellation the user asked for. An unanswered prompt with
     * nothing staged behind it is left alone: a late tap should still be able to install.
     */
    private suspend fun awaitVerdict(
        job: BackgroundJob,
        sessionId: Int,
        pending: CompletableDeferred<Boolean>,
        unwindOnGiveUp: Boolean,
        settle: (Boolean) -> Unit,
    ) {
        job.message(text(R.string.awaiting_install_confirmation))
        var verdict: Boolean? = null
        try {
            verdict = withTimeoutOrNull(CONFIRMATION_TIMEOUT_MS) { pending.await() }
        } finally {
            // Cancelling the deferred routes any later result to the install's own fallback.
            pending.cancel()
            when {
                verdict != null -> settle(verdict)
                job.isCancelled() || unwindOnGiveUp -> {
                    ApkInstaller.abandon(Graph.appContext, sessionId)
                    settle(false)
                }
                else -> Unit
            }
        }
    }

    /**
     * Installs every APK member of a bundle (base + splits) together, placing an XAPK's
     * expansion files first. With OBBs the job outlives the commit: their backups can only be
     * finalized once the system reports the outcome, so the process has to stay up until then.
     */
    private suspend fun installBundle(
        entry: XEntry,
        file: File,
        label: String,
        job: BackgroundJob,
        progress: InstallProgress,
    ) {
        ZipFile(file).use { zip ->
            val obbs = if (entry.extension == "xapk") XapkObbInstaller.findObbs(zip) else emptyList()
            val placement = XapkObbInstaller.place(Graph.appContext, zip, obbs, progress)
            var submitted = false
            try {
                val apks = buildList {
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (!e.isDirectory && e.name.substringAfterLast('/').endsWith(".apk", true)) {
                            add(ApkInstaller.ApkSource(e.name, e.size) { zip.getInputStream(e) })
                        }
                    }
                }
                if (apks.isEmpty()) throw IllegalArgumentException("No APK inside ${entry.name}")
                val settled = AtomicBoolean(false)
                fun settle(success: Boolean) {
                    if (!settled.compareAndSet(false, true)) return
                    if (success) placement.commit() else placement.cleanUp()
                }
                val pending = CompletableDeferred<Boolean>()
                val session = ApkInstaller.install(Graph.appContext, label, apks, progress) { success ->
                    // A result that arrives after we stopped waiting still has to land: the
                    // OBB backups can only be dropped or restored once we know the outcome.
                    if (!pending.complete(success)) {
                        Graph.appScope.launch(Dispatchers.IO) { settle(success) }
                    }
                }
                submitted = true
                awaitVerdict(job, session, pending, unwindOnGiveUp = obbs.isNotEmpty(), settle = ::settle)
            } finally {
                if (!submitted) placement.cleanUp()
            }
        }
    }

    @androidx.annotation.StringRes
    private fun phaseMessage(phase: InstallPhase): Int = when (phase) {
        InstallPhase.BUILDING_APKS -> R.string.building_apks
        InstallPhase.EXTRACTING_OBB -> R.string.extracting_obb
        InstallPhase.WRITING_APKS -> R.string.writing_apks
    }

    fun openAsText(entry: XEntry) {
        if (refuseVolumeBinSymlink(entry)) return
        openAfterRecover(listOf(entry), entry.name) {
            showViewer(ViewerRequest.Text(entry))
        }
    }

    /**
     * A text save does not go through the op engine, so the listing still shows the size and
     * time from when the folder was read. A save that replaced the file moved its folder's time
     * as well.
     */
    fun refreshListedFile(id: String) {
        viewModelScope.launch {
            val fresh = withContext(Dispatchers.IO) {
                listOfNotNull(id, XId.parent(id)).mapNotNull { target ->
                    // The save already stands; a row that cannot be read back keeps its old values.
                    runCatching { Graph.fsRegistry.forId(target).stat(target) }.getOrNull()
                        ?.let { target to it }
                }
            }
            for ((target, stat) in fresh) {
                panes.forEach { it.applyFileMetadata(target, stat.size, stat.mtime) }
            }
        }
    }

    // ---- file operations ----

    /** Copies or moves the active pane's selection directly into the other pane's folder. */
    fun copySelection(move: Boolean, sources: List<XEntry> = activeCtrl.selectionEntries()) {
        if (sources.isEmpty() || move && !movableOrNotify(sources)) return
        val destDir = validDestinationOrNotify(otherPaneDestination()) ?: return
        intoOtherPane(OtherPaneOp.Transfer(sources, move), destDir)
    }

    /**
     * Copies or moves [sources], dragged out of the active pane, into the [folder] they were
     * dropped on. Without the guide about the other pane: the person has just pointed at it.
     */
    fun dropInto(folder: XEntry, sources: List<XEntry>, move: Boolean) {
        if (move && !movableOrNotify(sources)) return
        val destDir = validDestinationOrNotify(folder) ?: return
        runIntoOtherPane(OtherPaneOp.Transfer(sources, move), destDir)
    }

    private fun movableOrNotify(sources: List<XEntry>): Boolean {
        val blocked = sources.firstOrNull { !canMoveSource(it) } ?: return true
        snackbar.tryEmit(text(R.string.cannot_write, blocked.name))
        return false
    }

    /**
     * Runs [op], which writes into the other pane's [destDir]. Until the user has ticked "don't
     * remind" once, it first explains that the other pane is where these actions put files; the
     * explanation's own button then goes on with [op].
     */
    private fun intoOtherPane(op: OtherPaneOp, destDir: XEntry) {
        viewModelScope.launch {
            if (Graph.settings.destinationGuideSeen.first()) {
                runIntoOtherPane(op, destDir)
            } else {
                dialog.value = DialogRequest.DestinationGuide(op, destDir)
            }
        }
    }

    fun finishDestinationGuide(req: DialogRequest.DestinationGuide, proceed: Boolean, dontRemind: Boolean) {
        dialog.value = null
        if (dontRemind) viewModelScope.launch { Graph.settings.setDestinationGuideSeen(true) }
        // Cancel keeps the selection, so the user can pick the folder in the other pane and retry.
        if (proceed) runIntoOtherPane(req.op, req.destDir)
    }

    private fun runIntoOtherPane(op: OtherPaneOp, destDir: XEntry) {
        when (op) {
            is OtherPaneOp.Transfer -> {
                Graph.opEngine.submit(FileOp.Copy(op.sources, destDir, op.move))
                activeCtrl.clearSelection()
            }
            is OtherPaneOp.Compress -> {
                Graph.opEngine.submit(FileOp.Compress(op.sources, destDir, zipNameFor(op.sources)))
                activeCtrl.clearSelection()
            }
            is OtherPaneOp.Extract -> extractInto(op.archive, destDir)
        }
    }

    /** Ids whose delete was asked for and is still being looked into, before it asks or starts. */
    private val planningDelete: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * The one delete: to the recycle bin where the volume has one, permanent elsewhere.
     * Permanent removal of binned items is Empty recycle bin's job.
     */
    fun requestDelete(entries: List<XEntry> = activeCtrl.selectionEntries()) {
        if (entries.isEmpty()) return
        // A second tap before the first has an answer, or while that delete is still at work.
        if (entries.all { it.id in planningDelete || it.id in _deleting.value }) {
            if (dialog.value is DialogRequest.EntryMenu) dialog.value = null
            return
        }
        val ids = entries.mapTo(HashSet()) { it.id }
        planningDelete += ids
        // disposition walks StorageManager when the mount cache is stale.
        viewModelScope.launch {
            val plan = try {
                withContext(Dispatchers.IO) { Graph.trash.planDelete(entries, permanent = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                snackbar.tryEmit(e.message ?: text(R.string.cannot_read_folder))
                return@launch
            }
            // A bin whose folder is not there yet is made only after the person has read
            // where and said yes. Asked once per place; the answer is kept.
            if (plan.trashableIds.isNotEmpty()) {
                val fresh = try {
                    withContext(Dispatchers.IO) {
                        val chosen = entries.filter { it.id in plan.trashableIds }
                        Graph.trash.newBins(chosen)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    snackbar.tryEmit(e.message ?: text(R.string.cannot_read_folder))
                    return@launch
                }
                fresh.firstOrNull()?.let { bin ->
                    dialog.value = DialogRequest.NewBin(entries, bin)
                    return@launch
                }
            }
            // Everything goes to a bin, where Undo and Restore bring it back: no need to ask,
            // unless Settings says to. A delete that cannot be undone, in whole or in part,
            // is always confirmed first.
            if (!deleteAsksFirst(plan.mode, Graph.settings.confirmRecycleBin.first())) {
                // The op refuses to unlink what it was told goes to a bin.
                performDelete(entries, plan.mode, plan.trashableIds)
                return@launch
            }
            dialog.value = DialogRequest.ConfirmDelete(
                entries,
                plan.mode,
                trashableIds = plan.trashableIds,
            )
        }.invokeOnCompletion { planningDelete -= ids }
    }

    /**
     * Use Recycle Bin: the person said yes to the new bin, so the delete is planned again
     * and its folder is made (asking about the next new bin, if there is one).
     */
    fun useNewBin(request: DialogRequest.NewBin) {
        dialog.value = null
        Graph.trash.agree(request.bin.binId)
        requestDelete(request.entries)
    }

    /** [permanent] is the user choosing to skip the Recycle Bin for things that could go there. */
    fun performDelete(
        entries: List<XEntry>,
        mode: DeleteDisposition,
        trashableIds: Set<String> = emptySet(),
        permanent: Boolean = false,
    ) {
        dialog.value = null
        val ids = entries.mapTo(HashSet()) { it.id }
        viewModelScope.launch {
            _deleting.update { it + ids }
            try {
                // The op title reads the mount list before the worker starts.
                // Inferred "permanent" is not latched: the worker asks the bin again.
                val running = withContext(Dispatchers.IO) {
                    Graph.opEngine.submit(
                        if (permanent) {
                            FileOp.Delete(entries, permanent = true)
                        } else {
                            FileOp.Delete(
                                entries,
                                mustTrash = mode == DeleteDisposition.TRASH,
                                trashableIds = trashableIds,
                            )
                        },
                    )
                }
                panes.forEach { it.dropSelection(ids) }
                // A picture deleted in the viewer is not the end of a selection made in the tree.
                if (!viewerOpen()) activeCtrl.clearSelection()
                if (running.progress.first { it.state.isOver }.state == OpState.DONE) {
                    _deletedMeanwhile.update { it + ids }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                snackbar.tryEmit(e.message ?: text(R.string.cannot_read_folder))
            } finally {
                _deleting.update { it - ids }
            }
        }
    }

    private fun viewerOpen(): Boolean =
        paneViewer.value != null || screenBackStack.last().screen is AppScreen.Viewer

    /** Takes a delete back with [op], and what it brings back returns to the viewer too. */
    private fun undoDelete(op: FileOp) {
        val running = Graph.opEngine.submit(op)
        viewModelScope.launch {
            running.progress.first { it.state.isOver }
            val back = withContext(Dispatchers.IO) {
                _deletedMeanwhile.value.filterTo(HashSet()) { id ->
                    runCatching { Graph.fsRegistry.forId(id).stat(id) }.getOrNull() != null
                }
            }
            _deletedMeanwhile.update { it - back }
        }
    }

    fun restore(entries: List<XEntry>) {
        if (entries.isEmpty()) return
        dialog.value = null
        Graph.opEngine.submit(FileOp.Restore(entries))
        val ids = entries.mapTo(HashSet()) { it.id }
        panes.forEach { it.dropSelection(ids) }
        activeCtrl.clearSelection()
    }

    fun requestEmptyTrash() {
        dialog.value = DialogRequest.ConfirmEmptyTrash
    }

    fun performEmptyTrash() {
        dialog.value = null
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching {
                    Graph.fsRegistry.forScheme(XId.SCHEME_TRASH).list(TrashFileSystem.rootEntry())
                }
            }.getOrElse { failure ->
                if (failure is CancellationException) throw failure
                snackbar.tryEmit(failure.message ?: text(R.string.cannot_read_folder))
                return@launch
            }
            if (items.isEmpty()) {
                snackbar.tryEmit(text(R.string.recycle_bin_empty))
                return@launch
            }
            Graph.opEngine.submit(FileOp.Delete(items, permanent = true))
            val gone = items.mapTo(HashSet()) { it.id }
            panes.forEach { it.dropSelection(gone) }
        }
    }

    /**
     * Zips [sources] into the other pane's folder without asking for a name. A different one is
     * a rename of the zip afterwards.
     */
    fun requestCompress(sources: List<XEntry> = activeCtrl.selectionEntries()) {
        if (sources.isEmpty()) return
        val destDir = validDestinationOrNotify(otherPaneDestination()) ?: return
        intoOtherPane(OtherPaneOp.Compress(sources), destDir)
    }

    /** Extracts [archive] into a uniquely named subfolder in the other pane. */
    fun extractArchive(archive: XEntry) {
        val destDir = validDestinationOrNotify(otherPaneDestination()) ?: return
        intoOtherPane(OtherPaneOp.Extract(archive), destDir)
    }

    private fun extractInto(archive: XEntry, destDir: XEntry) {
        val extractName = archive.name.substringBeforeLast('.').ifBlank { archive.name }
        viewModelScope.launch {
            val folder = withContext(Dispatchers.IO) {
                runCatching {
                    // Never merge into a pre-existing folder: pick a free name.
                    val fs = Graph.fsRegistry.forEntry(destDir)
                    val parentPath = destDir.localPath ?: destDir.path
                    val volumeRoot = Graph.freshMountedVolumePaths()
                        .any { TrashPaths.samePath(it, parentPath) }
                    val listed = fs.list(destDir).map { it.name }
                    // Shared storage and document providers treat `Photos` and `photos` as one name.
                    val caseInsensitive = destDir.scheme == XId.SCHEME_FILE || destDir.scheme == XId.SCHEME_SAF
                    val name = uniqueExtractFolderName(
                        extractName,
                        listed,
                        volumeRoot,
                        caseInsensitive,
                    )
                    val reused = listed.any { existing ->
                        if (caseInsensitive) existing.equals(name, ignoreCase = true) else existing == name
                    }
                    if (reused) throw IOException("Cannot create folder")
                    fs.mkdir(destDir, name)
                }
            }
            folder.fold(
                onSuccess = { Graph.opEngine.submit(FileOp.Extract(archive, it)) },
                onFailure = { snackbar.tryEmit(it.message ?: text(R.string.cannot_create_folder)) },
            )
        }
        activeCtrl.clearSelection()
    }

    fun requestNewFolder() {
        val parent = activeCtrl.focusedDirEntry() ?: return
        if (!isFileOperationDestination(parent)) {
            snackbar.tryEmit(text(R.string.cannot_create_folder_in, parent.name))
            return
        }
        dialog.value = DialogRequest.NewFolder(parent)
    }

    fun performNewFolder(parent: XEntry, name: String) {
        dialog.value = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { Graph.fsRegistry.forEntry(parent).mkdir(parent, name) }
            }
            result.fold(
                onSuccess = {
                    activeCtrl.expand(parent)
                    panes.forEach { it.refresh(parent.id) }
                },
                onFailure = { snackbar.tryEmit(it.message ?: text(R.string.cannot_create_folder)) },
            )
        }
    }

    fun requestNewTextFile() {
        requestNewTextFile(activeCtrl.focusedDirEntry())
    }

    fun requestNewTextFile(parent: XEntry?) {
        val target = parent ?: return
        if (!canCreateFileIn(target)) {
            snackbar.tryEmit(text(R.string.cannot_write, target.name))
            return
        }
        dialog.value = DialogRequest.NewTextFile(target)
    }

    fun performNewTextFile(parent: XEntry, name: String) {
        dialog.value = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { Graph.fsRegistry.forEntry(parent).createFile(parent, name) }
            }
            result.fold(
                onSuccess = { entry ->
                    activeCtrl.expand(parent)
                    panes.forEach { it.refresh(parent.id) }
                    showViewer(
                        ViewerRequest.Text(entry, startEditing = canEditCreatedTextFile(entry)),
                    )
                },
                onFailure = { error ->
                    val alreadyExists = generateSequence(error) { it.cause }
                        .any { it is FileAlreadyExistsException }
                    snackbar.tryEmit(
                        if (alreadyExists) text(R.string.already_exists, name)
                        else text(R.string.cannot_create_file),
                    )
                },
            )
        }
    }

    fun requestRename(entry: XEntry) {
        dialog.value = DialogRequest.Rename(entry)
    }

    fun performRename(entry: XEntry, newName: String) {
        dialog.value = null
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { Graph.fsRegistry.forId(entry.id).rename(entry, newName) }
                    .onSuccess { Graph.settings.moveFolderSort(from = entry.id, to = it.id) }
            }
            result.fold(
                onSuccess = {
                    RenamedFiles.tell(entry.id)
                    XId.parent(entry.id)?.let { parent -> panes.forEach { it.refresh(parent) } }
                },
                onFailure = { snackbar.tryEmit(it.message ?: text(R.string.rename_failed)) },
            )
        }
    }

    fun shareSelection(entries: List<XEntry> = activeCtrl.selectionEntries()) {
        val files = entries.filter { !it.isDir }
        if (files.isEmpty()) {
            snackbar.tryEmit(text(R.string.select_file_to_share))
            return
        }
        if (files.any { it.localPath == null && safContentUri(it) == null }) {
            snackbar.tryEmit(text(R.string.share_requires_local_files))
            return
        }
        viewModelScope.launch {
            // One realpath per file. A large selection must not resolve them on the main thread.
            if (withContext(Dispatchers.IO) { files.any(::isVolumeBinSymlink) }) {
                snackbar.tryEmit(text(R.string.cannot_share_files))
                return@launch
            }
            openAfterRecover(files, files.first().name) {
                val uris = files.map { safContentUri(it) }
                if (!IntentUtils.share(Graph.appContext, files, uris)) {
                    snackbar.tryEmit(text(R.string.cannot_share_files))
                }
            }
        }
    }

    private fun refuseVolumeBinSymlink(entry: XEntry): Boolean {
        if (!isVolumeBinSymlink(entry)) return false
        snackbar.tryEmit(text(R.string.cannot_read, entry.name))
        return true
    }

    private fun viewerSiblings(
        pane: PaneController,
        entry: XEntry,
        category: FileCategory,
    ): List<XEntry> {
        // Main thread. A listed row with a localPath already passed LocalFileSystem's bin
        // checks; only rows without one need the realpath check.
        val rows = pane.siblings(entry, category).filter { it.localPath != null || !isVolumeBinSymlink(it) }
        return rows.ifEmpty { listOf(entry) }
    }

    /**
     * A key that nothing on screen had a use for; true when the browser has one: Ctrl+A selects
     * the folder, Delete and F2 delete and rename what is selected. Not while the person works in
     * a file beside the tree: the key may be meant for that (see [PaneTools.browserTakesKeys]).
     */
    fun onBrowserKey(event: KeyEvent): Boolean {
        if (screenBackStack.last().screen !is AppScreen.Browser || !PaneTools.browserTakesKeys) return false
        if (!sessionReady.value || activeCtrl.state.value.snapshotOnly) return false
        when {
            event.keyCode == KeyEvent.KEYCODE_A && event.hasModifiers(KeyEvent.META_CTRL_ON) ->
                activeCtrl.selectAll()
            event.keyCode == KeyEvent.KEYCODE_FORWARD_DEL && event.hasNoModifiers() -> requestDelete()
            event.keyCode == KeyEvent.KEYCODE_F2 && event.hasNoModifiers() ->
                activeCtrl.selectionEntries().singleOrNull()?.takeIf(::canRename)?.let(::requestRename)
            else -> return false
        }
        return true
    }

    /** As the menu offers it: not for what is in the bin, whose names the bin keeps track of. */
    private fun canRename(entry: XEntry): Boolean = canMoveSource(entry) &&
        !(entry.scheme == XId.SCHEME_FILE &&
            TrashPaths.isRestorableBinItem(entry.localPath ?: entry.path, currentVolumeRoots()))

    fun openSearch() {
        activeCtrl.focusedDirEntry()?.let { navigation.navigate(AppScreen.Search(it)) }
    }

    /**
     * Navigate the active pane to a search hit, marked among its siblings, and close search.
     * The list jumps there: the user did not see where it was, and scrolling through a folder
     * of hundreds of rows on the way would compose most of them for nothing.
     */
    fun revealSearchHit(entryId: String) {
        val current = screenBackStack.last()
        if (current.screen is AppScreen.Search) navigateBack(current.id)
        activeCtrl.revealPath(entryId, animate = false, highlight = true)
    }

    fun canCreateFileIn(parent: XEntry): Boolean = isFileOperationDestination(parent)

    fun otherPaneDestination(): XEntry? = inactiveCtrl.focusedDirEntry()

    private fun validDestinationOrNotify(dest: XEntry?): XEntry? {
        if (isFileOperationDestination(dest)) return dest
        snackbar.tryEmit(text(R.string.cannot_write, dest?.name ?: text(R.string.this_device)))
        return null
    }
}

internal fun isFileOperationDestination(
    dest: XEntry?,
    volumeRoots: List<String> = currentVolumeRoots(),
): Boolean {
    if (dest == null || !dest.isDir || !dest.canWrite) return false
    if (dest.scheme != XId.SCHEME_FILE &&
        dest.scheme != XId.SCHEME_ROOT &&
        dest.scheme != XId.SCHEME_SAF
    ) {
        return false
    }
    if (dest.scheme == XId.SCHEME_FILE || dest.scheme == XId.SCHEME_ROOT) {
        val path = dest.localPath ?: dest.path
        // A symlink outside the bin still resolves inside it. Copy must not follow that.
        if (TrashPaths.isInsideVolumeBin(path, volumeRoots) ||
            TrashPaths.crossesVolumeBin(path, volumeRoots)
        ) {
            return false
        }
    }
    return true
}

/**
 * The file the user opened must recover. A bad temp on another entry must not
 * block that viewer. A grant-only row has no localPath; its file:// path is still real.
 * [recover] takes the whole batch so each folder is listed once. Returns the files
 * either batch changed.
 */
internal fun recoverOpenedEntries(
    entries: List<XEntry>,
    requiredId: String?,
    recover: (paths: List<String>, onFailure: (String, IOException) -> Unit) -> Set<String>,
): Set<String> {
    val changed = LinkedHashSet<String>()
    val required = entries.firstOrNull { it.id == requiredId }
    required?.let(::recoverableLocalPath)?.let { path ->
        changed += recover(listOf(path)) { _, error -> throw error }
    }
    val rest = entries.filter { it.id != required?.id }.mapNotNull(::recoverableLocalPath)
    // One entry's bad temp cannot veto sharing or opening the others.
    if (rest.isNotEmpty()) changed += recover(rest) { _, _ -> }
    return changed
}

internal fun recoverableLocalPath(entry: XEntry): String? {
    if (entry.isDir || entry.scheme != XId.SCHEME_FILE) return null
    entry.localPath?.let { return it }
    val path = entry.path
    if (path.isEmpty()) return null
    if (Files.isSymbolicLink(File(path).toPath())) return null
    return path
}

private fun currentVolumeRoots(): List<String> = Graph.mountedVolumePaths()

/** Such a link leads out of the bin, to a file that is still in use. */
internal fun isVolumeBinSymlink(entry: XEntry): Boolean {
    val path = entry.localPath ?: entry.path.takeIf { entry.scheme == XId.SCHEME_FILE } ?: return false
    val roots = runCatching { Graph.roots.peekMountedVolumes().map { it.path } }
        .getOrDefault(emptyList())
    return TrashPaths.isVolumeBinSymlink(path, roots) ||
        TrashPaths.crossesVolumeBin(path, roots)
}

/** What other apps can open a file in a picked folder by; null for any other file. */
internal fun safContentUri(entry: XEntry): Uri? {
    if (entry.scheme != XId.SCHEME_SAF) return null
    val fs = Graph.fsRegistry.forScheme(XId.SCHEME_SAF) as? SafFileSystem ?: return null
    return runCatching { fs.documentUri(entry)?.let(Uri::parse) }.getOrNull()
}
