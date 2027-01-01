package app.local1st.files.core.text

import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Writes one editor's draft shortly after something is typed, and at once when asked to
 * ([flush]). All of it runs in [scope], which has to outlive the editor's window: the last write
 * is the one made as that closes.
 */
class DraftKeeper(
    private val slot: TextDraftStore.Slot,
    private val scope: CoroutineScope,
    /** Goes up with every change to the text. */
    private val revision: () -> Long,
    /** What there is to keep now, or null when the text reads like the file. */
    private val draft: () -> TextDraft?,
    private val pauseMs: Long = PAUSE_MS,
) {
    private val writing = AtomicBoolean(false)
    @Volatile private var changed = false

    /** Something was typed. Cheap enough for every key. */
    fun changed() {
        changed = true
        if (!writing.compareAndSet(false, true)) return
        scope.launch {
            var pause = pauseMs
            while (true) {
                delay(pause)
                changed = false
                val start = System.nanoTime()
                write()
                // Large stretches take a moment each: not over and over while someone types.
                pause = maxOf(pauseMs, (System.nanoTime() - start) / 1_000_000 * WRITE_SHARE)
                if (changed) continue
                writing.set(false)
                // Typed just now: go on, unless that change has started a round of its own.
                if (!changed || !writing.compareAndSet(false, true)) break
            }
        }
    }

    /** Writes what is typed now, without the pause: the app may be about to end. */
    fun flush() {
        scope.launch { write() }
    }

    /** The text is saved or given up, and so is its draft. */
    fun drop() {
        scope.launch { slot.drop() }
    }

    /** The editor goes away with its text neither saved nor given up. The draft stays. */
    fun close() {
        slot.leave()
        scope.launch {
            try {
                write()
            } finally {
                slot.release()
            }
        }
    }

    /**
     * Writes what is typed now in the caller's thread, and throws when that fails: for an editor
     * that can only be closed once its text is safe.
     */
    @Throws(IOException::class)
    fun keepNow() {
        // Read before the text, so that a change in between is written again rather than missed.
        val at = revision()
        if (!slot.has(at)) slot.write(at, draft())
    }

    private fun write() {
        try {
            keepNow()
        } catch (_: IOException) {
            // Out of space, say. The text is still in the editor, and the next change tries again.
        }
    }

    private companion object {
        const val PAUSE_MS = 1_000L
        const val WRITE_SHARE = 20
    }
}
