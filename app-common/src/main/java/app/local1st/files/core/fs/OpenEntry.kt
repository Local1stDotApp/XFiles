package app.local1st.files.core.fs

import android.content.ContentResolver
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import app.local1st.files.di.Graph
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel

/**
 * Reads [entry] from its start, however it got here: another app that hands over a file names it
 * with a URI of its own, which none of the registered file systems knows.
 */
@Throws(IOException::class)
internal fun openEntry(context: Context, entry: XEntry): InputStream {
    entry.localPath?.let { return FileInputStream(it) }
    if (entry.scheme != ContentResolver.SCHEME_CONTENT) return Graph.fsRegistry.forId(entry.id).openIn(entry)
    val uri = entry.id.toUri()
    // A descriptor first: of a plain file it can be read from any place. Not every app gives one.
    runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
        ?.let { return ParcelFileDescriptor.AutoCloseInputStream(it) }
    return context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read ${entry.name}")
}

/** A way to any place in this stream, or null when it can only be read on, as a pipe or an archive member can. */
internal fun InputStream.fileChannel(): FileChannel? {
    val channel = (this as? FileInputStream)?.channel ?: return null
    return channel.takeIf { runCatching { it.position() }.isSuccess }
}
