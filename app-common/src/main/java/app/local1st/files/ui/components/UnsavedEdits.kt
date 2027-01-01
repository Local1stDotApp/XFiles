package app.local1st.files.ui.components

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The text editors of one window that hold something not saved. Whatever would take their place
 * asks here first. For the main thread.
 */
class UnsavedEdits {
    /**
     * An editor of the file [fileId]. [leave] asks what to do with what was typed, as closing the
     * editor does, and goes on once the text is saved or given up. That may be never:
     * the person can also decide to stay.
     */
    class Editor(val fileId: String, val leave: (then: () -> Unit) -> Unit)

    private val editors = ArrayList<Editor>()

    fun add(editor: Editor) {
        editors += editor
    }

    fun remove(editor: Editor) {
        editors -= editor
    }

    val isEmpty: Boolean get() = editors.isEmpty()

    /** Whether the file [fileId] is open with something typed into it. */
    fun holds(fileId: String): Boolean = editors.any { it.fileId == fileId }

    /** Runs [then], at once when nothing typed is lost by it, else after every editor has let go. */
    fun leave(then: () -> Unit) = leave(editors.toList(), then)

    private fun leave(rest: List<Editor>, then: () -> Unit) {
        val editor = rest.lastOrNull() ?: return then()
        editor.leave { leave(rest.dropLast(1), then) }
    }
}

/** Those of the window an editor is in. */
val LocalUnsavedEdits = staticCompositionLocalOf { UnsavedEdits() }
