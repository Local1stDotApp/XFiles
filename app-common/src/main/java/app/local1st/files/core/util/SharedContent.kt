package app.local1st.files.core.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import app.local1st.files.BuildConfig
import app.local1st.files.MainActivity
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.ops.numberedName
import java.io.File
import java.io.IOException
import java.util.UUID

/** What another app shared with XFiles to be saved: files, or a text or link. */
class SharedContent private constructor(
    val uris: List<Uri>,
    private val text: String?,
    private val title: String?,
) {
    /** How many files saving it makes. */
    val count: Int get() = if (text != null) 1 else uris.size

    /**
     * The files as sources of a copy, under the names they are to have. Blocking: asks the app
     * that shares for each name, and puts a text into a file. [volumeRoots] are the mounted volumes.
     */
    @Throws(IOException::class)
    fun entries(context: Context, volumeRoots: List<String>): List<XEntry> {
        if (text != null) return listOf(textEntry(context, text))
        val sources = uris.filter { mayRead(context, it, volumeRoots) }.map { uri ->
            uri to runCatching { ExternalOpenResolver.metadata(context, uri, null) }.getOrElse {
                ExternalOpenResolver.Metadata(uri.lastPathSegment?.substringAfterLast('/').orEmpty(), -1L, null)
            }
        }
        val names = savedNames(
            sources.map { (_, about) ->
                withExtension(about.name, about.mime?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType))
            },
        )
        return sources.mapIndexed { index, (uri, about) ->
            val path = uri.path.takeIf { uri.scheme == ContentResolver.SCHEME_FILE }
            XEntry(
                id = path?.let(XId::file) ?: uri.toString(),
                name = names[index],
                isDir = false,
                size = about.size,
                mime = about.mime,
                canWrite = false,
                kind = EntryKind.FILE,
                localPath = path,
            )
        }
    }

    private fun textEntry(context: Context, text: String): XEntry {
        val dir = File(context.cacheDir, TEXT_DIRECTORY)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create ${dir.name}")
        dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > TEXT_MAX_AGE_MILLIS }
            ?.forEach { it.delete() }
        val file = File(dir, "${UUID.randomUUID()}.txt")
        file.writeText(text)
        return XEntry(
            id = XId.file(file.absolutePath),
            name = savedNames(listOf(textFileName(title, text))).single(),
            isDir = false,
            size = file.length(),
            mime = "text/plain",
            canWrite = false,
            kind = EntryKind.FILE,
            localPath = file.absolutePath,
        )
    }

    companion object {
        /** From [app.local1st.files.ShareActivity] to [MainActivity]. */
        const val ACTION_SAVE = "app.local1st.files.action.SAVE_SHARED"

        private const val TEXT_DIRECTORY = "shared-text"
        private const val TEXT_MAX_AGE_MILLIS = 24L * 60 * 60 * 1000

        /** The entry in the share sheet, for XFiles to leave out of its own. */
        fun shareTarget(context: Context): ComponentName =
            ComponentName(context.packageName, "${BuildConfig.LIBRARY_PACKAGE_NAME}.ShareActivity")

        /** Opens the browser with what [shared], an ACTION_SEND or ACTION_SEND_MULTIPLE, carries. */
        fun handOver(context: Context, shared: Intent): Intent {
            val uris = streamsOf(shared)
            return Intent(context, MainActivity::class.java)
                .setAction(ACTION_SAVE)
                // Into the task XFiles has, and to the browser that is there.
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .apply {
                    if (uris.isNotEmpty()) grantReading(uris) else {
                        putExtra(Intent.EXTRA_TEXT, textOf(shared))
                        putExtra(
                            Intent.EXTRA_SUBJECT,
                            shared.stringExtra(Intent.EXTRA_SUBJECT) ?: shared.stringExtra(Intent.EXTRA_TITLE),
                        )
                    }
                }
        }

        /** What a [handOver] intent brings, or null when that is nothing to save. */
        fun of(intent: Intent): SharedContent? {
            val uris = intent.clipData?.uris().orEmpty()
            if (uris.isNotEmpty()) return SharedContent(uris, text = null, title = null)
            val text = intent.stringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return null
            return SharedContent(emptyList(), text, intent.stringExtra(Intent.EXTRA_SUBJECT))
        }

        /** The files. A caption that came with them is not kept: the file is what was shared. */
        private fun streamsOf(shared: Intent): List<Uri> {
            // Another app's extras: a class in there that this app lacks throws on the first look.
            val several = runCatching {
                IntentCompat.getParcelableArrayListExtra(shared, Intent.EXTRA_STREAM, Uri::class.java)
            }.getOrNull()
            val streams = several?.filterNotNull()?.takeIf { it.isNotEmpty() }
                ?: listOfNotNull(
                    runCatching {
                        IntentCompat.getParcelableExtra(shared, Intent.EXTRA_STREAM, Uri::class.java)
                    }.getOrNull(),
                )
            val files = streams.filter(::isFile)
            // Beside a text the clip holds at most a picture for the sheet to show.
            return files.ifEmpty { if (textOf(shared) == null) shared.clipData?.uris().orEmpty() else emptyList() }
        }

        private fun textOf(shared: Intent): String? =
            shared.stringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
                ?: shared.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                    ?.takeIf { it.isNotBlank() }

        private fun Intent.stringExtra(name: String): String? =
            runCatching { getCharSequenceExtra(name)?.toString() }.getOrNull()

        private fun ClipData.uris(): List<Uri> =
            (0 until itemCount).mapNotNull { getItemAt(it).uri }.filter(::isFile)

        private fun isFile(uri: Uri): Boolean =
            uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_FILE

        /**
         * XFiles reads some files the app that shares may not: its own, and through all files
         * access. A link to one of its private files must not bring that out into a shared folder.
         */
        private fun mayRead(context: Context, uri: Uri, volumeRoots: List<String>): Boolean {
            if (uri.scheme == ContentResolver.SCHEME_FILE) {
                val path = runCatching { File(uri.path.orEmpty()).canonicalPath }.getOrNull() ?: return false
                return volumeRoots.any { path.startsWith("${it.trimEnd('/')}/") } &&
                    !ExternalOpenResolver.refusesExternalFile(path, volumeRoots)
            }
            // "10@authority" names the provider of another user or work profile.
            val authority = uri.authority?.substringAfterLast('@') ?: return false
            return context.packageManager.resolveContentProvider(authority, 0)?.packageName != context.packageName
        }
    }
}

/** Puts [uris] on this intent, so that whoever it starts can read them for as long as it runs. */
fun Intent.grantReading(uris: List<Uri>): Intent {
    // Not ClipData.newUri, which asks each app for the type of its file.
    val clip = ClipData(ClipDescription(null, arrayOf("*/*")), ClipData.Item(uris.first()))
    for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
    clipData = clip
    return addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private const val TEXT_NAME_CHARACTERS = 60

/** Not in file names on Windows, on an SD card or on some servers. */
private val UNSAFE_IN_NAMES = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

/** The file a shared text goes into: named after its title, the site it links to, or how it starts. */
internal fun textFileName(title: String?, text: String): String {
    val trimmed = text.trim()
    val link = Regex("https?://([^\\s/?#]+)\\S*").matchEntire(trimmed)
    val name = title?.trim()?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: link?.groupValues?.get(1)?.substringAfterLast('@')
        ?: trimmed.lineSequence().first()
    val end = minOf(TEXT_NAME_CHARACTERS, name.codePointCount(0, name.length))
    return name.substring(0, name.offsetByCodePoints(0, end)).trimEnd(' ', '.') + ".txt"
}

/** [name], with [extension] when it has none, as some apps name only the picture and not its type. */
internal fun withExtension(name: String, extension: String?): String =
    if (extension.isNullOrEmpty() || extension == "bin" || name.isBlank() || '.' in name.drop(1)) name
    else "$name.$extension"

/**
 * The names files get that came as [names] together: usable as file names, and no two the same,
 * or saving would ask whether one of them may replace the other.
 */
internal fun savedNames(names: List<String>): List<String> {
    val taken = java.util.TreeSet(String.CASE_INSENSITIVE_ORDER)
    val wanted = names.map { raw ->
        raw.replace(UNSAFE_IN_NAMES, "_").trim().takeIf { it.any { c -> c != '.' } } ?: "shared-file"
    }
    // A number must not land on a name another file came with.
    val given = java.util.TreeSet(String.CASE_INSENSITIVE_ORDER).apply { addAll(wanted) }
    return wanted.map { name ->
        if (taken.add(name)) return@map name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        generateSequence(1) { it + 1 }
            .map { numberedName(name.substring(0, dot), it, name.substring(dot)) }
            .first { it !in given && taken.add(it) }
    }
}
