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
import app.local1st.files.ui.components.LocalUnsavedEdits
import app.local1st.files.ui.dialogs.DialogRequest
import app.local1st.files.ui.main.MainViewModel

/**
 * Full-screen viewer destination. Navigation 3 owns system and predictive-back handling;
 * viewer chrome calls [onBack] for its explicit close action.
 */
@Composable
fun ViewerScreen(vm: MainViewModel, request: ViewerRequest, onBack: () -> Unit) {
    val deleting by vm.deleting.collectAsStateWithLifecycle()
    val deleted by vm.deletedMeanwhile.collectAsStateWithLifecycle()
    val actions = ViewerActions(
        openWith = vm::openWith,
        details = { vm.dialog.value = DialogRequest.Details(it) },
        delete = { vm.requestDelete(listOf(it)) },
        deleting = deleting,
        deleted = deleted,
    )

    CompositionLocalProvider(LocalUnsavedEdits provides vm.unsavedEdits) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            when (request) {
                is ViewerRequest.Image -> ImageViewer(request.items, request.startIndex, actions, onBack)
                is ViewerRequest.Media -> MediaViewer(request.entry, request.playlist, actions, onBack)
                is ViewerRequest.Text -> TextViewer(
                    entry = request.entry,
                    startEditing = request.startEditing,
                    actions = actions,
                    onClose = onBack,
                )
                is ViewerRequest.Hex -> {
                    CloseOnceDeleted(request.entry, deleted, onBack)
                    HexViewer(request.entry, actions, onBack)
                }
                is ViewerRequest.Pdf -> {
                    CloseOnceDeleted(request.entry, deleted, onBack)
                    PdfViewer(request.entry, actions, onBack)
                }
            }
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
