package app.local1st.files.ui.viewer

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.di.Graph
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Progressive media source for entries with no file or content URI of their own, such as a
 * document in a picked folder or a file inside an archive.
 *
 * Streams bytes via [app.local1st.files.core.fs.XFileSystem.openIn], the same path as copy and
 * open. Seeking re-opens the stream and skips to the requested offset, so a far seek into a
 * compressed archive entry reads everything before it.
 *
 * URI is the full entry id (`saf://…`, `zip:///…!/…`).
 */
@UnstableApi
class EntryStreamDataSource : BaseDataSource(/* isNetwork = */ false) {

    private var uri: Uri? = null
    private var input: InputStream? = null
    private var bytesRemaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        check(input == null) { "DataSource is already open" }
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        try {
            val entryId = entryIdFromUri(dataSpec.uri)
            val fs = Graph.fsRegistry.forId(entryId)
            val entry = fs.stat(entryId) ?: minimalEntry(entryId, dataSpec)
            if (entry.isDir) throw IOException("Cannot play a directory: $entryId")

            val stream = fs.openIn(entry)
            if (dataSpec.position > 0) {
                skipFully(stream, dataSpec.position)
            }

            val knownSize = entry.size.takeIf { it >= 0 }
            bytesRemaining = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
                knownSize != null -> (knownSize - dataSpec.position).coerceAtLeast(0L)
                else -> C.LENGTH_UNSET.toLong()
            }
            input = stream
            transferStarted(dataSpec)
            opened = true
            return bytesRemaining
        } catch (e: Throwable) {
            closeResources()
            uri = null
            throw when (e) {
                is IOException -> e
                is Error -> e
                else -> DataSourceException(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            min(bytesRemaining, length.toLong()).toInt()
        }
        val count = try {
            checkNotNull(input).read(buffer, offset, toRead)
        } catch (e: Throwable) {
            closeAfterReadFailure(e)
        }
        if (count < 0) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        var failure: Throwable? = null
        try {
            input?.close()
        } catch (e: Throwable) {
            failure = e
        }
        input = null
        bytesRemaining = C.LENGTH_UNSET.toLong()
        if (opened) {
            opened = false
            try {
                transferEnded()
            } catch (e: Throwable) {
                if (failure == null) failure = e else failure.addSuppressed(e)
            }
        }
        failure?.let {
            throw if (it is IOException) {
                DataSourceException(it, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            } else {
                it
            }
        }
    }

    private fun closeResources() {
        runCatching { input?.close() }
        input = null
        bytesRemaining = C.LENGTH_UNSET.toLong()
        opened = false
    }

    private fun closeAfterReadFailure(cause: Throwable): Nothing {
        val failure = if (cause is IOException) {
            DataSourceException(cause, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        } else {
            cause
        }
        try {
            close()
        } catch (closeFailure: Throwable) {
            failure.addSuppressed(closeFailure)
        }
        throw failure
    }

    class Factory : DataSource.Factory {
        override fun createDataSource(): DataSource = EntryStreamDataSource()
    }

    companion object {
        /** Rebuild the entry id from a Media3 URI (preserves custom schemes). */
        fun entryIdFromUri(uri: Uri): String {
            // Uri.toString() keeps scheme://… for the custom schemes of entry ids.
            val raw = uri.toString()
            if (raw.isNotBlank() && "://" in raw) return raw
            // Defensive fallback for odd parsers.
            val scheme = uri.scheme ?: throw IOException("Media URI has no scheme")
            val ssp = uri.schemeSpecificPart ?: throw IOException("Media URI has no path")
            return "$scheme:$ssp"
        }

        private fun minimalEntry(id: String, dataSpec: DataSpec): XEntry {
            val name = id.substringAfterLast('/').ifBlank { "media" }
            val size = when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.position + dataSpec.length
                else -> -1L
            }
            return XEntry(
                id = id,
                name = name,
                isDir = false,
                size = size,
            )
        }

        private fun skipFully(stream: InputStream, bytes: Long) {
            var remaining = bytes
            val buf = ByteArray(DEFAULT_BUFFER_SIZE)
            while (remaining > 0) {
                val skipped = stream.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                    continue
                }
                // Some streams implement skip as no-op; fall back to reading.
                val toRead = min(remaining, buf.size.toLong()).toInt()
                val n = stream.read(buf, 0, toRead)
                if (n < 0) {
                    throw DataSourceException(
                        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    )
                }
                remaining -= n
            }
        }
    }
}

/**
 * Routes file:// and content:// to Media3's own sources, root:// to [PrivilegedDataSource] and
 * every other scheme to [EntryStreamDataSource].
 */
@UnstableApi
class SchemeRoutingDataSourceFactory(context: Context) : DataSource.Factory {
    private val context = context.applicationContext
    private val privileged = PrivilegedDataSource.Factory()
    private val stream = EntryStreamDataSource.Factory()

    override fun createDataSource(): DataSource = object : DataSource {
        private var active: DataSource? = null
        private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            listeners += transferListener
            active?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme
            val next = when (scheme) {
                ContentResolver.SCHEME_FILE -> FileDataSource()
                ContentResolver.SCHEME_CONTENT -> ContentDataSource(context)
                XId.SCHEME_ROOT -> privileged.createDataSource()
                else -> stream.createDataSource()
            }
            listeners.forEach { next.addTransferListener(it) }
            active = next
            return next.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(active).read(buffer, offset, length)

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                active?.close()
            } finally {
                active = null
            }
        }
    }
}
