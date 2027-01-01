package app.local1st.files.core.fs

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Files an editor of this app has written, for whatever else shows them: the rows of the browser,
 * and other viewers of the same file. A save does not go through the operation engine, whose
 * events tell of everything else.
 */
object SavedFiles {
    /**
     * [isNew]: there was no such file before, so its folder has one more. [by] is the editor that
     * wrote it, which knows already.
     */
    class Saved(val id: String, val isNew: Boolean, val by: Any?)

    private val _events = MutableSharedFlow<Saved>(extraBufferCapacity = 64)
    val events: SharedFlow<Saved> = _events.asSharedFlow()

    fun tell(id: String, isNew: Boolean = false, by: Any? = null) {
        _events.tryEmit(Saved(id, isNew, by))
    }
}
