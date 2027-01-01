package app.local1st.files.core.ops

import java.util.concurrent.CancellationException

/**
 * A save as a [BackgroundJob], for one that takes long enough to be left behind: the job shows how
 * far it is, and keeps the app alive when its window is swiped away before the file is written.
 * A quick save never shows it.
 */
class SaveJob(private val name: String, private val label: String, private val totalBytes: Long) {

    private var job: BackgroundJob? = null
    private var over = false

    /** Called a moment after the save began, or when its window goes. */
    @Synchronized
    fun show() {
        if (over || job != null) return
        job = BackgroundJobs.start("save:$name:${System.nanoTime()}", name, label)
    }

    /** After each stretch written. Throws once the person has cancelled; the file is then as it was. */
    fun onWritten(bytes: Long) {
        val job = synchronized(this) { job } ?: return
        if (job.isCancelled()) throw CancellationException("Cancelled")
        job.bytes(bytes, maxOf(bytes, totalBytes))
    }

    @Synchronized
    fun end() {
        over = true
        job?.let(BackgroundJobs::finish)
        job = null
    }
}
