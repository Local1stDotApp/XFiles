package app.local1st.files.core.text

import app.local1st.files.core.fs.FileStamp
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Text typed into the file [fileId] and not saved, with the file's [stamp] when it was opened. */
class TextDraft(val fileId: String, val stamp: FileStamp, val text: UnsavedText) {
    /**
     * Whether this, put back into the file as it is [now] (null when there is none), stands for
     * all of a file that is not the one it was typed into: saved just like that, it would undo
     * what was changed there since. Single stretches only go back where nothing has changed.
     */
    fun coversChanges(now: FileStamp?): Boolean = text.whole && now != stamp
}

/**
 * Keeps what is typed into a file until it is saved or given up, for when the app is closed before
 * either. Only the stretches that were edited are kept, so a draft of a file of any size is small.
 *
 * Every editor writes a draft of its own ([open]), also when two have the same file open, and one
 * that an editor is still at work on is not offered to another. After the process has ended all
 * that is left here is on offer ([newest]).
 */
class TextDraftStore(private val dir: File, private val now: () -> Long = System::currentTimeMillis) {
    /** A draft nobody is at work on. */
    class Found internal constructor(internal val file: File, val draft: TextDraft)

    private val gate = Object()

    /** Draft files an editor has. */
    private val taken = HashSet<String>()

    /** Editors on their way out, whose last words may not be written yet. */
    private var leaving = 0

    /** The place for the draft of an editor of [fileId]; nothing is written yet. */
    fun open(fileId: String): Slot {
        val file = File(dir, "${prefixOf(fileId)}${UUID.randomUUID()}$SUFFIX")
        synchronized(gate) { taken += file.name }
        return Slot(file)
    }

    /** [found] for the editor it is restored in, or null when another one was faster. */
    fun take(found: Found): Slot? = synchronized(gate) {
        if (found.file.name !in taken && found.file.isFile) {
            taken += found.file.name
            Slot(found.file)
        } else {
            null
        }
    }

    /**
     * The latest draft for [fileId] that no editor is at work on. An editor that is just closing
     * is waited for: a window that is put up anew asks before the old one has written.
     */
    fun newest(fileId: String): Found? {
        val free = synchronized(gate) {
            val until = System.nanoTime() + LEAVING_WAIT_MS * 1_000_000
            while (leaving > 0) {
                val left = (until - System.nanoTime()) / 1_000_000
                if (left <= 0) break
                gate.wait(left)
            }
            val prefix = prefixOf(fileId)
            dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(SUFFIX) && f.name !in taken }
        } ?: return null
        for (file in free.sortedByDescending { it.lastModified() }) {
            val draft = read(file)
            if (draft?.fileId == fileId) return Found(file, draft)
            // Cut off, or from another version: never going to be of use.
            if (draft == null) file.delete()
        }
        return null
    }

    fun discard(found: Found) {
        synchronized(gate) { if (found.file.name !in taken) found.file.delete() }
    }

    /** Drops what nobody came back for in [maxAgeMs]. */
    fun purge(maxAgeMs: Long = MAX_AGE_MS) {
        val oldest = now() - maxAgeMs
        synchronized(gate) {
            dir.listFiles().orEmpty()
                .filter { it.name !in taken && it.lastModified() < oldest }
                .forEach { it.delete() }
        }
    }

    /** The draft of one editor. Safe to call from any thread; blocking, except [leave]. */
    inner class Slot internal constructor(private val file: File) {
        @Volatile private var written = -1L
        @Volatile private var over = false

        /** Whether there is nothing left to write at [revision]. */
        fun has(revision: Long): Boolean = over || revision <= written

        /**
         * Keeps [draft], made at [revision] of the text, or nothing when the text is the file's
         * again (null). A write after [drop] is one that came too late, and is left out.
         */
        fun write(revision: Long, draft: TextDraft?) = synchronized(this) {
            if (has(revision)) return@synchronized
            if (draft == null) {
                file.delete()
            } else {
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException()
                val tmp = File(dir, "${file.name}.tmp")
                try {
                    DataOutputStream(tmp.outputStream().buffered()).use { put(it, draft) }
                    Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    tmp.delete()
                }
            }
            written = revision
        }

        /** The text is saved or given up. From this call on nothing more is written. */
        fun drop() {
            over = true
            synchronized(this) { file.delete() }
            synchronized(gate) { taken -= file.name }
        }

        /** The editor it was taken for never came about, and the draft is on offer again. */
        fun putBack() = synchronized(gate) {
            taken -= file.name
            gate.notifyAll()
        }

        /** Says that [release] is coming, for [newest] to wait for. */
        fun leave() = synchronized(gate) { leaving++ }

        /** The editor is gone, and its draft is on offer again. Follows [leave]. */
        fun release() = synchronized(gate) {
            taken -= file.name
            leaving--
            gate.notifyAll()
        }
    }

    private fun prefixOf(fileId: String): String =
        MessageDigest.getInstance("SHA-1").digest(fileId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) } + "-"

    private fun put(out: DataOutputStream, draft: TextDraft) {
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        putText(out, draft.fileId)
        out.writeLong(draft.stamp.size)
        out.writeLong(draft.stamp.mtime)
        putText(out, draft.text.charsetName)
        out.writeBoolean(draft.text.whole)
        out.writeInt(draft.text.stretches.size)
        for (stretch in draft.text.stretches) {
            out.writeLong(stretch.from)
            out.writeLong(stretch.to)
            out.writeInt(stretch.pieces.size)
            for (piece in stretch.pieces) {
                out.writeLong(piece.from)
                out.writeLong(piece.to)
                out.writeLong(piece.checksum)
            }
            putText(out, stretch.text)
        }
        out.writeInt(MAGIC)
    }

    private fun read(file: File): TextDraft? = try {
        DataInputStream(file.inputStream().buffered()).use { input -> read(input, file.length()) }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun read(input: DataInputStream, length: Long): TextDraft? {
        if (input.readInt() != MAGIC || input.readInt() != VERSION) return null
        val fileId = text(input, length)
        val stamp = FileStamp(size = input.readLong(), mtime = input.readLong())
        val charsetName = text(input, length)
        val whole = input.readBoolean()
        val stretches = List(count(input, length)) {
            val from = input.readLong()
            val to = input.readLong()
            val pieces = List(count(input, length)) {
                EditDocument.Piece(input.readLong(), input.readLong(), input.readLong())
            }
            UnsavedText.Stretch(from, to, pieces, text(input, length))
        }
        // Written last: without it the rest may be cut off.
        if (stretches.isEmpty() || input.readInt() != MAGIC) return null
        return TextDraft(fileId, stamp, UnsavedText(charsetName, whole, stretches))
    }

    private fun putText(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun text(input: DataInputStream, limit: Long): String =
        String(ByteArray(count(input, limit)).also(input::readFully), Charsets.UTF_8)

    /** How many follow: no more than the file, [limit] bytes long, has room for. */
    private fun count(input: DataInputStream, limit: Long): Int {
        val count = input.readInt()
        if (count < 0 || count > limit) throw IOException("Damaged")
        return count
    }

    companion object {
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAGIC = 0x58544452 // "XTDR"
        private const val VERSION = 1
        private const val SUFFIX = ".draft"
        private const val LEAVING_WAIT_MS = 5_000L
    }
}
