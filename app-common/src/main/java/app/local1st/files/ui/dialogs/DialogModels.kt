package app.local1st.files.ui.dialogs

import app.local1st.files.core.fs.AppDataFolder
import app.local1st.files.core.fs.DeleteDisposition
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.util.OtherApp

/**
 * Whether a delete asks first. One that only moves things to the Recycle Bin can be undone
 * from there, so it asks only when the user wants it to ([confirmRecycleBin]). One that
 * removes anything for good always asks.
 */
internal fun deleteAsksFirst(mode: DeleteDisposition, confirmRecycleBin: Boolean): Boolean =
    mode != DeleteDisposition.TRASH || confirmRecycleBin

/** Modal UI requested by MainViewModel; rendered by MainDialogs (ui/dialogs/Dialogs.kt). */
sealed interface DialogRequest {
    data class ConfirmDelete(
        val entries: List<XEntry>,
        val mode: DeleteDisposition,
        /** Ids [DeleteDisposition] saw as trashable. A later mount must not unlink these. */
        val trashableIds: Set<String> = emptySet(),
    ) : DialogRequest

    /**
     * The first delete into a bin whose folder is not there yet: it is made only after the
     * person has read where and said yes. [entries] is the whole delete, asked again after.
     */
    data class NewBin(val entries: List<XEntry>, val bin: app.local1st.files.core.fs.NewBin) : DialogRequest

    data object ConfirmEmptyTrash : DialogRequest
    data class Rename(val entry: XEntry) : DialogRequest
    data class NewFolder(val parent: XEntry) : DialogRequest
    data class NewTextFile(val parent: XEntry) : DialogRequest
    data class Details(val entry: XEntry) : DialogRequest
    /** The [apps] that open [entry]. [shown]: it is open in XFiles already. */
    data class OpenWith(val entry: XEntry, val apps: List<OtherApp>, val shown: Boolean) : DialogRequest
    /** The order of the rows in [folder] alone. */
    data class FolderSort(val folder: XEntry) : DialogRequest
    /** One-time explanation before the system folder picker. */
    data object LocationGuide : DialogRequest
    /** What to do in the system folder picker, which can open [folder] to the app. */
    data class AppDataGrant(val folder: AppDataFolder) : DialogRequest

    /**
     * One-time explanation, before the first [op], that it puts files in the folder open in the
     * other pane, [destDir]. Its confirm button goes on with [op].
     */
    data class DestinationGuide(val op: OtherPaneOp, val destDir: XEntry) : DialogRequest

    /**
     * Long-press or toolbar overflow menu. [showSettings] is for the overflow only. It pops up at
     * [anchor], or without one opens as a bottom sheet.
     */
    data class EntryMenu(
        val entry: XEntry? = null,
        val showSettings: Boolean = false,
        val anchor: MenuAnchor? = null,
    ) : DialogRequest
}

/** An action that writes into the other pane's folder, held while [DialogRequest.DestinationGuide] is up. */
sealed interface OtherPaneOp {
    data class Transfer(val sources: List<XEntry>, val move: Boolean) : OtherPaneOp
    data class Compress(val sources: List<XEntry>) : OtherPaneOp
    data class Extract(val archive: XEntry) : OtherPaneOp
}
