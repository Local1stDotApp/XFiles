package app.local1st.files.ui.viewer

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.ui.components.LocalUnsavedEdits
import app.local1st.files.ui.dialogs.DialogRequest
import app.local1st.files.ui.main.MainViewModel
import app.local1st.files.ui.window.FileWindowTarget
import app.local1st.files.ui.window.fileWindowKind
import app.local1st.files.ui.window.rememberFileWindowOpener

/**
 * Full-screen viewer destination. Navigation 3 owns system and predictive-back handling;
 * viewer chrome calls [onBack] for its explicit close action.
 */
@Composable
fun ViewerScreen(vm: MainViewModel, request: ViewerRequest, onBack: () -> Unit) {
    val deleting by vm.deleting.collectAsStateWithLifecycle()
    val deleted by vm.deletedMeanwhile.collectAsStateWithLifecycle()
    val openWindow = rememberFileWindowOpener()
    val actions = ViewerActions(
        openWith = { vm.openWith(it, shown = request.showsAsItIs(it)) },
        details = { vm.dialog.value = DialogRequest.Details(it) },
        delete = { vm.requestDelete(listOf(it)) },
        newWindow = openWindow?.let { open ->
            { entry, place ->
                open(FileWindowTarget(fileWindowKind(request), entry, place)).also { if (it) onBack() }
            }
        },
        deleting = deleting,
        deleted = deleted,
    )

    CompositionLocalProvider(LocalUnsavedEdits provides vm.unsavedEdits) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            ViewerContent(request, actions, onBack)
        }
    }
}

/** False for a picture open as text, say, or a text file open as bytes. */
private fun ViewerRequest.showsAsItIs(entry: XEntry): Boolean = when (this) {
    is ViewerRequest.Text -> FileTypes.categoryOf(entry.name, entry.mime) == FileCategory.TEXT
    is ViewerRequest.Hex -> FileTypes.categoryOf(entry.name, entry.mime) == FileCategory.DATABASE
    else -> true
}

/** The viewer of [request], from [start] on. [draftsBrought]: see [TextViewer]. */
@Composable
internal fun ViewerContent(
    request: ViewerRequest,
    actions: ViewerActions,
    onClose: () -> Unit,
    start: ViewerPlace = ViewerPlace(),
    draftsBrought: Int = 0,
) {
    when (request) {
        is ViewerRequest.Image -> ImageViewer(request.items, request.startIndex, actions, onClose)
        is ViewerRequest.Media -> MediaViewer(request.entry, request.playlist, actions, onClose, start)
        is ViewerRequest.Text -> TextViewer(
            entry = request.entry,
            startEditing = request.startEditing,
            actions = actions,
            onClose = onClose,
            start = start,
            draftsBrought = draftsBrought,
        )
        is ViewerRequest.Hex -> {
            CloseOnceDeleted(request.entry, actions.deleted, onClose)
            HexViewer(request.entry, actions, onClose, start)
        }
        is ViewerRequest.Pdf -> {
            CloseOnceDeleted(request.entry, actions.deleted, onClose)
            PdfViewer(request.entry, actions, onClose, start)
        }
    }
}

/**
 * For a viewer of one file. Those of a whole folder go on to the next one by themselves, and the
 * text viewer looks after what is typed into it first.
 */
@Composable
private fun CloseOnceDeleted(entry: XEntry, deleted: Set<String>, onClose: () -> Unit) {
    val gone = entry.id in deleted
    val latestOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(gone) { if (gone) latestOnClose() }
}
