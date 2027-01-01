package app.local1st.files.core.fs

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The old ids of files and folders the browser has renamed, for a window that shows one of them.
 * A rename does not go through the operation engine, whose events tell of everything else.
 */
object RenamedFiles {
    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val events: SharedFlow<String> = _events.asSharedFlow()

    fun tell(oldId: String) {
        _events.tryEmit(oldId)
    }
}
