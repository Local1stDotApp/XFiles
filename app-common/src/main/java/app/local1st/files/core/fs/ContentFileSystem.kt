package app.local1st.files.core.fs

import android.content.ContentResolver
import android.content.Context
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Single files another app shared, by the URI it named them with (`content://…`). They can only be
 * read, as the source of a copy: such a URI says nothing of a folder.
 */
class ContentFileSystem(private val context: Context) : XFileSystem {
    override val scheme: String = ContentResolver.SCHEME_CONTENT

    override fun openIn(entry: XEntry): InputStream = try {
        openEntry(context, entry)
    } catch (error: Exception) {
        // Whatever the other app throws comes through, and its reason is about a URI.
        throw IOException("Cannot read ${entry.name}", error)
    }

    override fun list(dir: XEntry): List<XEntry> = throw IOException("${dir.name} is not a folder")

    override fun stat(id: String): XEntry? = null

    override fun canWrite(entry: XEntry): Boolean = false

    override fun openOut(parentDir: XEntry, name: String): OutputStream = readOnly()

    override fun createFile(parentDir: XEntry, name: String): XEntry = readOnly()

    override fun mkdir(parentDir: XEntry, name: String): XEntry = readOnly()

    override fun delete(entry: XEntry): Unit = readOnly()

    override fun rename(entry: XEntry, newName: String): XEntry = readOnly()

    private fun readOnly(): Nothing = throw IOException("Files of another app are read-only")
}
