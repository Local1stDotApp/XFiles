package app.local1st.files.ui.window

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WebAsset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.local1st.files.FileWindowActivity
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XFileSystem
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.decodeSafSegment
import app.local1st.files.core.fs.encodeSafSegment
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.ui.viewer.ViewerPlace
import app.local1st.files.ui.viewer.ViewerRequest
import app.local1st.files.ui.viewer.doNotShrinkOnLeave
import app.local1st.files.ui.viewer.findActivity
import app.local1st.files.ui.viewer.rememberInPictureInPicture
import java.io.IOException

/** The icon of Open in new window, wherever it is offered. */
internal val NewWindowIcon: ImageVector get() = Icons.Outlined.WebAsset

/** The viewers that a window of one file can have. [key] is part of what names a window. */
enum class FileWindowKind(val key: String) {
    TEXT("text"),
    HEX("hex"),
    PDF("pdf"),
    IMAGE("image"),
    VIDEO("video"),
}

private const val WINDOW_SCHEME = "xfiles-window"

/**
 * What names the window of the file [id] in the viewer [kind]. Asked for the same name again,
 * the system brings that window to the front instead of opening another one.
 */
internal fun fileWindowName(kind: FileWindowKind, id: String): String =
    "$WINDOW_SCHEME:${kind.key}/${encodeSafSegment(id)}"

/** The other way round; null for a name that is none of ours. */
internal fun parseFileWindowName(name: String): Pair<FileWindowKind, String>? {
    val rest = name.removePrefix("$WINDOW_SCHEME:").takeIf { it != name } ?: return null
    val kind = FileWindowKind.entries.firstOrNull { rest.startsWith("${it.key}/") } ?: return null
    val id = decodeSafSegment(rest.substring(kind.key.length + 1))
    return if ("://" in id) kind to id else null
}

/**
 * Whether to offer a window for one file. A device short of memory can't keep two, and
 * picture-in-picture has no room for a menu. Beside another window there is always a place for
 * one more. From the full screen, Android 12L and later put it beside this one, or in a window on
 * the desktop, on a screen that is large enough; on a phone it would only cover this one.
 */
internal fun offersFileWindows(
    lowRam: Boolean,
    inPictureInPicture: Boolean,
    inMultiWindow: Boolean,
    sdk: Int,
    smallestWidthDp: Int,
): Boolean = !lowRam && !inPictureInPicture &&
    (inMultiWindow || (sdk >= Build.VERSION_CODES.S_V2 && smallestWidthDp >= LARGE_SCREEN_DP))

private const val LARGE_SCREEN_DP = 600

/**
 * Whether the file [id] can be found by that alone, as a window has to that comes back after the
 * app was closed. What another app handed over is only readable while it lasts.
 */
internal fun canBeLookedUpAgain(id: String): Boolean =
    XId.schemeOf(id).let { it != ContentResolver.SCHEME_CONTENT && it != XId.SCHEME_APPS }

/**
 * The viewer a tap on [entry] opens, if a window can have it; null for all that needs the trees
 * (folders, archives, apps), for sound, which would play on out of sight, and for what another app
 * opens.
 */
internal fun fileWindowKind(entry: XEntry): FileWindowKind? {
    if (entry.isContainer || entry.kind != EntryKind.FILE || !canBeLookedUpAgain(entry.id)) return null
    return when (FileTypes.categoryOf(entry.name, entry.mime)) {
        FileCategory.TEXT -> FileWindowKind.TEXT
        FileCategory.DATABASE -> FileWindowKind.HEX
        FileCategory.PDF -> FileWindowKind.PDF
        FileCategory.IMAGE -> FileWindowKind.IMAGE
        FileCategory.VIDEO -> FileWindowKind.VIDEO
        FileCategory.AUDIO, FileCategory.APK, FileCategory.ARCHIVE, FileCategory.GENERIC -> null
    }
}

internal fun fileWindowKind(request: ViewerRequest): FileWindowKind = when (request) {
    is ViewerRequest.Text -> FileWindowKind.TEXT
    is ViewerRequest.Hex -> FileWindowKind.HEX
    is ViewerRequest.Pdf -> FileWindowKind.PDF
    is ViewerRequest.Image -> FileWindowKind.IMAGE
    is ViewerRequest.Media -> FileWindowKind.VIDEO
}

/**
 * Whether something that happened in [changed], ids of folders or files, can have taken the file
 * [id] away: it is one of them, or is somewhere in one of them.
 */
internal fun isWithin(id: String, changed: Set<String>): Boolean {
    if (changed.any { it == id || id.startsWith(it.trimEnd('/') + "/") }) return true
    // An archive's files hang under the archive, whose own id is of another scheme.
    return generateSequence(id) { XId.parent(it) }.take(MAX_DEPTH).any { it in changed }
}

private const val MAX_DEPTH = 256

/**
 * The entry of the file [id], or null when there is no such file. Many file systems also say null
 * when they can't tell. The listing of the top of such a place throws the reason, and asks for
 * what it takes to get in; after that the file is looked for once more.
 */
@Throws(IOException::class)
internal fun findFile(fs: XFileSystem, id: String): XEntry? {
    fs.stat(id)?.let { return it }
    val scheme = XId.schemeOf(id)
    if (scheme == XId.SCHEME_FILE) return null
    val top = generateSequence(id) { XId.parent(it) }
        .take(MAX_DEPTH).takeWhile { XId.schemeOf(it) == scheme }.last()
    fs.list(fs.stat(top) ?: return null)
    return fs.stat(id)
}

/** The file a window shows, as its intent has it: the window comes back from that alone. */
internal class FileWindowTarget(
    val kind: FileWindowKind,
    val id: String,
    val name: String,
    val mime: String?,
    val place: ViewerPlace,
) {
    constructor(kind: FileWindowKind, entry: XEntry, place: ViewerPlace) :
        this(kind, entry.id, entry.name, entry.mime, place)

    fun intent(context: Context): Intent = Intent(context, FileWindowActivity::class.java)
        .setData(Uri.parse(fileWindowName(kind, id)))
        .putExtra(EXTRA_NAME, name)
        .putExtra(EXTRA_MIME, mime)
        .putExtra(EXTRA_ROW, place.row)
        .putExtra(EXTRA_PAGE, place.page)
        .putExtra(EXTRA_POSITION, place.positionMs)
        .putExtra(EXTRA_PAUSED, place.paused)
        .putExtra(EXTRA_CHARSET, place.charsetName)
        .putExtra(EXTRA_DRAFT, place.withDraft)

    companion object {
        fun of(intent: Intent): FileWindowTarget? {
            val (kind, id) = parseFileWindowName(intent.dataString.orEmpty()) ?: return null
            return FileWindowTarget(
                kind = kind,
                id = id,
                name = intent.getStringExtra(EXTRA_NAME) ?: id.substringAfterLast('/'),
                mime = intent.getStringExtra(EXTRA_MIME),
                place = ViewerPlace(
                    row = intent.getIntExtra(EXTRA_ROW, 0),
                    page = intent.getIntExtra(EXTRA_PAGE, 0),
                    positionMs = intent.getLongExtra(EXTRA_POSITION, 0L),
                    paused = intent.getBooleanExtra(EXTRA_PAUSED, false),
                    charsetName = intent.getStringExtra(EXTRA_CHARSET),
                    withDraft = intent.getBooleanExtra(EXTRA_DRAFT, false),
                ),
            )
        }

        private const val EXTRA_NAME = "name"
        private const val EXTRA_MIME = "mime"
        private const val EXTRA_ROW = "row"
        private const val EXTRA_PAGE = "page"
        private const val EXTRA_POSITION = "position"
        private const val EXTRA_PAUSED = "paused"
        private const val EXTRA_CHARSET = "charset"
        private const val EXTRA_DRAFT = "draft"
    }
}

/**
 * Opens a file's own window from the activity on screen, or brings it to the front; false when
 * the system would not. Where the window goes is up to the system. Null where none are offered
 * ([offersFileWindows]).
 */
@Composable
internal fun rememberFileWindowOpener(): ((FileWindowTarget) -> Boolean)? {
    val activity = LocalContext.current.findActivity() ?: return null
    // Changes with the window: into split screen, onto the desktop, or as a device is unfolded.
    val configuration = LocalConfiguration.current
    val inPip = rememberInPictureInPicture()
    return remember(activity, configuration, inPip) {
        val offered = offersFileWindows(
            lowRam = activity.getSystemService(ActivityManager::class.java).isLowRamDevice,
            inPictureInPicture = inPip,
            inMultiWindow = activity.isInMultiWindowMode,
            sdk = Build.VERSION.SDK_INT,
            smallestWidthDp = configuration.smallestScreenWidthDp,
        )
        if (offered) ({ target -> openFileWindow(activity, target) }) else null
    }
}

/**
 * Whether a window of [width] x [height] floats on a screen of [screenWidth] x [screenHeight].
 * One side of a split screen fills the screen in at least one direction.
 */
internal fun floats(inMultiWindow: Boolean, width: Int, height: Int, screenWidth: Int, screenHeight: Int): Boolean =
    inMultiWindow && width < screenWidth && height < screenHeight

private fun ComponentActivity.floats(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
    val window = windowManager.currentWindowMetrics.bounds
    val screen = windowManager.maximumWindowMetrics.bounds
    return floats(isInMultiWindowMode, window.width(), window.height(), screen.width(), screen.height())
}

private fun openFileWindow(activity: ComponentActivity, target: FileWindowTarget): Boolean {
    activity.doNotShrinkOnLeave()
    var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT
    // Between floating windows there is no other side: asked for one, the system can open the
    // file in a split screen that nobody sees.
    if (!activity.floats()) flags = flags or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
    return try {
        activity.startActivity(target.intent(activity).addFlags(flags))
        true
    } catch (_: RuntimeException) {
        false
    }
}
