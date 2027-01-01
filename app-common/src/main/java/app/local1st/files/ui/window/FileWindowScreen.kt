package app.local1st.files.ui.window

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.local1st.files.R
import app.local1st.files.core.fs.RenamedFiles
import app.local1st.files.core.fs.SavedFiles
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.util.OtherApp
import app.local1st.files.core.util.OtherApps
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.FloatingTopAppBar
import app.local1st.files.ui.components.LocalUnsavedEdits
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.components.UnsavedEdits
import app.local1st.files.ui.dialogs.OpenWithDialog
import app.local1st.files.ui.main.LegacySafGrantHost
import app.local1st.files.ui.main.hasStorageAccess
import app.local1st.files.ui.main.isVolumeBinSymlink
import app.local1st.files.ui.main.recoverOpenedEntries
import app.local1st.files.ui.main.safContentUri
import app.local1st.files.ui.navigationBarsStable
import app.local1st.files.ui.viewer.ViewerActions
import app.local1st.files.ui.viewer.ViewerChrome
import app.local1st.files.ui.viewer.ViewerContent
import app.local1st.files.ui.viewer.ViewerNotice
import app.local1st.files.ui.viewer.ViewerPlace
import app.local1st.files.ui.viewer.ViewerRequest
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface FileWindowState {
    data object Loading : FileWindowState

    /** [missing]: there is no such file any more, only text that was typed into it and not saved. */
    data class Ready(val entry: XEntry, val missing: Boolean = false) : FileWindowState

    /** [reason] is the file system's own words, where it has any. */
    data class Failed(val reason: String?) : FileWindowState
}

/**
 * The whole of a file's own window: the file in its viewer, looked up by its id. A file that can't
 * be shown says so and points to the browser, where a permission or a location can be mended. The
 * window tries again when the person comes back from there, which may be no more than a tap on it
 * beside the browser, and when something happens to the file.
 */
@Composable
internal fun FileWindowScreen(
    target: FileWindowTarget,
    draftsBrought: Int,
    onOpenBrowser: () -> Unit,
    onClose: () -> Unit,
) {
    var state by remember { mutableStateOf<FileWindowState>(FileWindowState.Loading) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) { state = lookUp(target) }
    val tryAgain: () -> Unit = {
        state = FileWindowState.Loading
        tries++
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { if (state is FileWindowState.Failed) tryAgain() }
    // In sight all the time: the message stays while this looks again, and its button with it,
    // which may be what was tapped.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) {
        if (focused && state is FileWindowState.Failed) tries++
    }
    LaunchedEffect(target.id) {
        merge(
            Graph.opEngine.events.map { isWithin(target.id, it.dirtyDirIds) },
            SavedFiles.events.map { isWithin(target.id, setOf(it.id)) },
            // Only the old name is told, and the new one may be this.
            RenamedFiles.events.map { true },
        ).collect { concerned -> if (concerned && state is FileWindowState.Failed) tries++ }
    }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val tell: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(message) } }
    LegacySafGrantHost(tell)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(Modifier.fillMaxSize()) {
            when (val now = state) {
                FileWindowState.Loading -> FileWindowNotice(target.name, onClose)
                is FileWindowState.Failed -> FileWindowNotice(
                    target.name,
                    onClose,
                    message = now.reason ?: stringResource(R.string.cannot_read, target.name),
                    onOpenBrowser = onOpenBrowser,
                    onTryAgain = tryAgain,
                )
                is FileWindowState.Ready -> OpenedFile(now.entry, now.missing, target, draftsBrought, tell, onClose)
            }
            SnackbarHost(
                snackbar,
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBarsStable),
            )
        }
    }
}

@Composable
private fun OpenedFile(
    entry: XEntry,
    missing: Boolean,
    target: FileWindowTarget,
    draftsBrought: Int,
    tell: (String) -> Unit,
    onClose: () -> Unit,
) {
    val resources = LocalResources.current
    val unsavedEdits = remember { UnsavedEdits() }
    val close by rememberUpdatedState(onClose)
    var gone by remember { mutableStateOf(missing) }
    val scope = rememberCoroutineScope()
    var appsToChoose by remember { mutableStateOf<List<OtherApp>?>(null) }
    var kind by rememberSaveable { mutableStateOf(target.kind) }
    LaunchedEffect(entry.id) {
        // Deleted, moved or renamed in the browser, by itself or with a folder it is in. Undo can
        // bring it back.
        merge(Graph.opEngine.events.map { it.dirtyDirIds }, RenamedFiles.events.map { setOf(it) })
            .collect { changed ->
                if (!isWithin(entry.id, changed)) return@collect
                gone = withContext(Dispatchers.IO) { isGone(entry.id) }
                // Out of sight nothing is drawn, so not left to the viewer. That looks after what
                // is typed into it.
                if (gone && unsavedEdits.isEmpty) close()
            }
    }
    val actions = ViewerActions(
        openWith = {
            scope.launch {
                val apps = withContext(Dispatchers.IO) { OtherApps.of(Graph.appContext, it, safContentUri(it)) }
                when {
                    !OtherApps.canTake(it) -> tell(resources.getString(R.string.open_with_requires_local_file))
                    apps.isEmpty() -> tell(resources.getString(R.string.no_app_can_open, it.name))
                    else -> appsToChoose = apps
                }
            }
        },
        deleted = if (gone) setOf(entry.id) else emptySet(),
    )
    val request = remember(entry, kind) {
        when (kind) {
            FileWindowKind.TEXT -> ViewerRequest.Text(entry)
            FileWindowKind.HEX -> ViewerRequest.Hex(entry)
            FileWindowKind.PDF -> ViewerRequest.Pdf(entry)
            FileWindowKind.IMAGE -> ViewerRequest.Image(listOf(entry), 0)
            FileWindowKind.VIDEO -> ViewerRequest.Media(entry, listOf(entry))
        }
    }
    CompositionLocalProvider(LocalUnsavedEdits provides unsavedEdits) {
        ViewerContent(
            request,
            actions,
            onClose,
            start = if (kind == target.kind) target.place else ViewerPlace(),
            draftsBrought = draftsBrought,
        )
    }
    appsToChoose?.let { apps ->
        OpenWithDialog(
            entry,
            apps,
            onChoose = { app, always ->
                appsToChoose = null
                if (app != null && !OtherApps.open(Graph.appContext, entry, safContentUri(entry), app.component)) {
                    tell(resources.getString(R.string.no_app_can_open, entry.name))
                    return@OpenWithDialog
                }
                val extension = OtherApps.extensionOf(entry)
                if (always && extension != null) {
                    Graph.appScope.launch {
                        Graph.settings.setOpenWith(extension, app?.component?.flattenToString())
                    }
                }
                if (app == null) {
                    // A sound has no window of its own, but the player of this one takes it.
                    val own = fileWindowKind(entry) ?: FileWindowKind.VIDEO
                    // The window may show a picture as text, say.
                    if (own != kind) unsavedEdits.leave { kind = own }
                }
            },
            onDismiss = { appsToChoose = null },
        )
    }
}

/** The window before its file is there, or without it: the [message] says why. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileWindowNotice(
    name: String,
    onClose: () -> Unit,
    message: String? = null,
    onOpenBrowser: () -> Unit = {},
    onTryAgain: () -> Unit = {},
) {
    ViewerChrome(
        collapsible = false,
        topBar = { scrollBehavior ->
            FloatingTopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    TooltipIconButton(stringResource(R.string.close), Icons.Outlined.Close, onClick = onClose)
                },
            )
        },
    ) { chrome ->
        ViewerNotice(chrome) {
            if (message == null) {
                LoadingIndicator()
                return@ViewerNotice
            }
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(message, textAlign = TextAlign.Center, modifier = Modifier.testTag("xfiles_window_message"))
                Button(onClick = onOpenBrowser, modifier = Modifier.testTag("xfiles_window_open_app")) {
                    Text(stringResource(R.string.open_xfiles))
                }
                TextButton(onClick = onTryAgain, modifier = Modifier.testTag("xfiles_window_refresh")) {
                    Text(stringResource(R.string.refresh))
                }
            }
        }
    }
}

private suspend fun lookUp(target: FileWindowTarget): FileWindowState {
    // The process may have started for this window alone.
    Graph.awaitAccessSettings()
    return withContext(Dispatchers.IO) {
        try {
            val onDevice = XId.schemeOf(target.id).let { it == XId.SCHEME_FILE || it == XId.SCHEME_ZIP }
            if (onDevice && !hasStorageAccess(Graph.appContext)) return@withContext FileWindowState.Failed(null)
            val fs = Graph.fsRegistry.forId(target.id)
            val there = findFile(fs, target.id)
            if (there == null) withKeptText(target)?.let { return@withContext it }
            val found = there?.takeUnless { it.isDir || isVolumeBinSymlink(it) }
                ?: return@withContext FileWindowState.Failed(null)
            // As opening from the tree does: a save that was cut off is finished first.
            val recovered = recoverOpenedEntries(listOf(found), found.id, Graph.trash::recoverTruncatedEdits)
            recovered.forEach { SavedFiles.tell(XId.file(it), isNew = true) }
            val entry = if (recovered.isEmpty()) found else fs.stat(target.id) ?: found
            FileWindowState.Ready(entry.copy(mime = entry.mime ?: target.mime))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            FileWindowState.Failed(error.message?.takeIf { it.isNotBlank() })
        } catch (_: RuntimeException) {
            FileWindowState.Failed(null)
        }
    }
}

/**
 * The place of a file that is gone, for what was typed into it and not saved; null when there is
 * no such text. This window may be the only way left to it.
 */
private fun withKeptText(target: FileWindowTarget): FileWindowState? {
    if (target.kind != FileWindowKind.TEXT || XId.schemeOf(target.id) != XId.SCHEME_FILE) return null
    if (Graph.textDrafts.newest(target.id) == null) return null
    val path = target.id.substringAfter("://")
    val entry = XEntry(target.id, target.name, isDir = false, mime = target.mime, localPath = path)
    return FileWindowState.Ready(entry, missing = true)
}

/** False when it can't be told: the server is out of reach, say. */
private fun isGone(id: String): Boolean =
    runCatching { findFile(Graph.fsRegistry.forId(id), id) }.fold({ it == null }, { false })
