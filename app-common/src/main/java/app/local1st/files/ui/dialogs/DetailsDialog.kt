package app.local1st.files.ui.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.local1st.files.R
import app.local1st.files.core.fs.FolderCount
import app.local1st.files.core.fs.FolderTotals
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.hasFolderSize
import app.local1st.files.core.fs.mayNeedNetwork
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph

/**
 * Where an entry is and what it takes. A folder is counted only while this is open. [nameOf] is
 * the name the tree shows for an id, if it has the row.
 */
@Composable
internal fun DetailsDialog(entry: XEntry, nameOf: (id: String) -> String?, onDismiss: () -> Unit) {
    val volumeRoots = Graph.roots.mountedVolumes.collectAsState().value.map { it.path }
    val binName = stringResource(R.string.recycle_bin)
    val location = remember(entry.id, volumeRoots) {
        detailLocationOf(entry, volumeRoots, binName, nameOf)
    }
    val folderSize = if (hasFolderSize(entry)) rememberFolderSize(entry) else null
    AlertDialog(
        onDismissRequest = onDismiss,
        // The name heads the text, styled as the title, so it scrolls with the details.
        // The title slot never shrinks: a long name there pushed Close off the dialog.
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    // The dialog is a window of its own: the activity's setting does not reach it.
                    .semantics { testTagsAsResourceId = true },
            ) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Text(stringResource(R.string.location, location))
                if (!entry.isDir) Text(stringResource(R.string.size, Format.bytes(entry.size)))
                if (folderSize != null) FolderSizeLines(folderSize)
                // A storage volume has no time of its own.
                if (entry.mtime > 0L) Text(stringResource(R.string.modified, Format.dateTime(entry.mtime)))
                entry.mime?.let { Text(stringResource(R.string.file_type, it)) }
                if (folderSize?.paused == true) {
                    FilledTonalButton(
                        onClick = folderSize::goOn,
                        modifier = Modifier.padding(top = 16.dp).testTag("xfiles_keep_counting"),
                    ) { Text(stringResource(R.string.size_keep_counting)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** The count of one folder's size while the dialog is open. */
@Stable
private class FolderSizeState(val count: FolderCount, toTheEnd: Boolean) {
    /** False stops the count after a round. */
    var toTheEnd by mutableStateOf(toTheEnd)
        private set

    /** Stays true while the app is away, and the count with it. */
    var counting by mutableStateOf(true)
    var finished by mutableStateOf(false)

    val paused: Boolean get() = !counting && !finished

    fun goOn() {
        toTheEnd = true
        counting = true
    }
}

/**
 * Counts [entry] from here on. On this device the count goes on to the end. Behind another app's
 * location every folder can be a request to a server, so there it stops after a round, as a
 * search does, and goes on only when asked to. Leaving the app stops it too; coming back goes on
 * with a round that was cut off.
 */
@Composable
private fun rememberFolderSize(entry: XEntry): FolderSizeState {
    val state = remember(entry.id) {
        FolderSizeState(FolderCount(Graph.fsRegistry, entry), toTheEnd = !entry.mayNeedNetwork())
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(state, state.toTheEnd, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!state.counting) return@repeatOnLifecycle
            state.finished = state.count.run(if (state.toTheEnd) Long.MAX_VALUE else COUNT_ROUND_NANOS)
            state.counting = false
        }
    }
    return state
}

/** The size of a folder and what is in it, running up while it is counted. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FolderSizeLines(state: FolderSizeState) {
    val totals by state.count.totals.collectAsState()
    if (state.finished && totals.nothingRead) {
        Text(stringResource(R.string.cannot_read_folder), color = MaterialTheme.colorScheme.error)
        return
    }
    // A moment at most: nothing is known of the folder yet, and 0 would say that it is empty.
    val started = state.finished || totals != FolderTotals()
    val atLeast = state.paused || (state.finished && totals.atLeast)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(
                if (atLeast) R.string.size_at_least else R.string.size,
                if (started) Format.bytes(totals.bytes) else "…",
            ),
            Modifier.testTag("xfiles_folder_size"),
        )
        if (state.counting) {
            Spacer(Modifier.width(8.dp))
            LoadingIndicator(Modifier.size(20.dp))
        }
    }
    Text(
        stringResource(
            R.string.folder_contents,
            if (started) Format.count(totals.files) else "…",
            if (started) Format.count(totals.folders) else "…",
        ),
        Modifier.testTag("xfiles_folder_contents"),
    )
    if (state.counting) return
    if (totals.unread > 0L) Text(stringResource(R.string.size_unread_folders, Format.count(totals.unread)))
    if (totals.unsized > 0L) Text(stringResource(R.string.size_unsized_files, Format.count(totals.unsized)))
}

/** As long as a round of a search, for the same reason. */
private const val COUNT_ROUND_NANOS = 10_000_000_000L
