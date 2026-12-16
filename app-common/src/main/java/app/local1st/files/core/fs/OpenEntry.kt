package app.local1st.files.core.fs

import android.content.ContentResolver
import android.content.Context
import androidx.core.net.toUri
import app.local1st.files.di.Graph
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Reads [entry] from its start, however it got here: another app that hands over a file names it
 * with a URI of its own, which none of the registered file systems knows.
 */
@Throws(IOException::class)
internal fun openEntry(context: Context, entry: XEntry): InputStream {
    entry.localPath?.let { return FileInputStream(it) }
    if (entry.scheme != ContentResolver.SCHEME_CONTENT) return Graph.fsRegistry.forId(entry.id).openIn(entry)
    return context.contentResolver.openInputStream(entry.id.toUri())
        ?: throw IOException("Cannot read ${entry.name}")
}
