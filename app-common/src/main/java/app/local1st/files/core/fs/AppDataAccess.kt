package app.local1st.files.core.fs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import app.local1st.files.core.prefs.SafLocation
import java.io.File
import java.io.IOException

/**
 * `Android/data` or `Android/obb` of the volume at [volumeRoot]. [volumeKey] is the volume's name in
 * the ids of the system's document provider: `primary`, or the uuid of a card. [name] is `data` or
 * `obb`.
 */
data class AppDataFolder(val volumeKey: String, val volumeRoot: String, val name: String) {
    /** What the user knows it by. */
    val label: String get() = "Android/$name"
    val path: String get() = "$volumeRoot/$label"
    val documentId: String get() = "$volumeKey:$label"

    /**
     * Says where the folder is, so that a row in it leads back there (see [XId.parent]). Locations
     * the user added have uuids.
     */
    val locationId: String get() = ID_PREFIX + encodeSafSegment(path)

    /** `saf://` id of [path], which is this folder or below it: every folder on the way, by document id. */
    fun safId(path: String): String {
        val names = path.substring(this.path.length).split('/').filter { it.isNotEmpty() }
        return XId.saf(
            locationId,
            names.runningFold(documentId) { parent, name -> "$parent/$name" }.drop(1),
        )
    }

    companion object {
        private const val ID_PREFIX = "path:"
        private const val PRIMARY = "primary"
        private val NAMES = listOf("data", "obb")

        /** The folder [path] is in, or is. Null for every other place. */
        fun of(path: String, volumeRoots: List<String>, primaryRoot: String?): AppDataFolder? {
            for (volume in volumeRoots) {
                val root = volume.trimEnd('/')
                val key = if (root == primaryRoot?.trimEnd('/')) PRIMARY else root.substringAfterLast('/')
                NAMES.map { AppDataFolder(key, root, it) }.firstOrNull {
                    path.equals(it.path, ignoreCase = true) ||
                        path.startsWith(it.path + "/", ignoreCase = true)
                }?.let { return it }
            }
            return null
        }

        /** The folder that is document [documentId] of the system's provider, and not one below it. */
        fun ofDocument(documentId: String, primaryRoot: String?): AppDataFolder? {
            val key = documentId.substringBefore(':')
            val root = if (key == PRIMARY) primaryRoot?.trimEnd('/') ?: return null else "/storage/$key"
            return NAMES.map { AppDataFolder(key, root, it) }.firstOrNull { it.documentId == documentId }
        }

        /** Where on disk the folder with [locationId] is. Null for a location the user added. */
        fun pathOfLocation(locationId: String): String? =
            if (locationId.startsWith(ID_PREFIX)) decodeSafSegment(locationId.removePrefix(ID_PREFIX)) else null

        /** Where on disk the row [safId] is. Null outside these folders. */
        fun pathOf(safId: String): String? {
            val folder = pathOfLocation(XId.safLocationId(safId)) ?: return null
            val documentId = XId.safDocumentIds(safId).lastOrNull() ?: return folder
            return folder.substringBeforeLast("/Android/") + "/" + documentId.substringAfter(':')
        }
    }
}

/** Only the user can open [folder] to the app, in the system's folder picker. */
class AppDataGrantNeeded(val folder: AppDataFolder, refused: IOException) :
    IOException(refused.message, refused)

/** Which folders the picker can grant, and which it has. */
interface AppDataGrants {
    /** The folder [path] is in, or is, where the picker can grant it. */
    fun folderOf(path: String): AppDataFolder?

    fun isGranted(folder: AppDataFolder): Boolean
}

/**
 * Reads what File and the privileged transport were refused, through the folder's grant.
 *
 * The rows come back with `saf://` ids, as those the privileged transport lists have `root://`
 * ones: every later operation on them then goes through the grant too.
 */
class AppDataFallback(private val grants: AppDataGrants, private val documents: XFileSystem) {

    fun list(dir: XEntry, refused: IOException): List<XEntry> = documents.list(granted(dir, refused))

    fun tally(dir: XEntry, into: FolderTally, refused: IOException) =
        documents.tally(granted(dir, refused), into)

    /** [dir] as the grant names it. Throws [refused] where no grant can help. */
    private fun granted(dir: XEntry, refused: IOException): XEntry {
        val folder = grants.folderOf(dir.path) ?: throw refused
        if (!File(dir.path).exists()) throw refused
        if (!grants.isGranted(folder)) throw AppDataGrantNeeded(folder, refused)
        return dir.copy(id = folder.safId(dir.path))
    }
}

/**
 * `Android/data` and `Android/obb` on Android 11, through a grant from the system's folder picker.
 *
 * File I/O cannot read them there, and Shizuku not on every build: the adb shell has the ext_data_rw
 * and ext_obb_rw groups only since a later release of Android 11. The folder picker can grant them,
 * but only when it is opened right there, since it leaves them out of its lists. Android 13 and the
 * security updates of Android 12 refuse that, and by then the shell has both groups.
 */
class AppDataAccess(
    context: Context,
    private val volumeRoots: () -> List<String>,
) : AppDataGrants {
    private val resolver = context.applicationContext.contentResolver

    @Volatile
    private var granted: List<SafLocation>? = null

    /** The granted folders, for [SafFileSystem]. Not shown among the locations the user added. */
    fun locations(): List<SafLocation> = granted ?: readGrants()

    override fun folderOf(path: String): AppDataFolder? {
        if (!SUPPORTED) return null
        return AppDataFolder.of(path, volumeRoots(), primaryRoot())
    }

    /** Asks the system again: the user can take a grant back in its settings. */
    override fun isGranted(folder: AppDataFolder): Boolean = readGrants().any { it.id == folder.locationId }

    fun pickerIntent(folder: AppDataFolder): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        .putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, folder.documentId),
        )
        .addFlags(
            READ_WRITE or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )

    /** Keeps the grant [uri] that the picker returned. False when it is for some other folder. */
    fun keep(uri: Uri): Boolean {
        if (!SUPPORTED) return false
        val folder = grantedFolder(uri) ?: return false
        return runCatching { resolver.takePersistableUriPermission(uri, READ_WRITE) }.isSuccess &&
            isGranted(folder)
    }

    private fun readGrants(): List<SafLocation> {
        if (!SUPPORTED) return emptyList()
        return resolver.persistedUriPermissions.mapNotNull { permission ->
            val folder = grantedFolder(permission.uri)?.takeIf { permission.isReadPermission }
                ?: return@mapNotNull null
            SafLocation(
                id = folder.locationId,
                treeUri = permission.uri.toString(),
                displayName = folder.name,
                writable = permission.isWritePermission,
            )
        }.also { granted = it }
    }

    private fun grantedFolder(uri: Uri): AppDataFolder? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY || !DocumentsContract.isTreeUri(uri)) return null
        return AppDataFolder.ofDocument(DocumentsContract.getTreeDocumentId(uri), primaryRoot())
    }

    @Suppress("DEPRECATION")
    private fun primaryRoot(): String? = Environment.getExternalStorageDirectory()?.path

    private companion object {
        val SUPPORTED = Build.VERSION.SDK_INT == Build.VERSION_CODES.R
        const val READ_WRITE =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
