package app.local1st.files.core.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId

/** Something in another app that opens a file. [detail] tells two of one app apart. */
data class OtherApp(val component: ComponentName, val name: String, val detail: String?)

/** Opening files in other apps: which there are, and which one a kind of file goes to. */
object OtherApps {

    /** Whether another app can be given [entry]: not when it is in an archive or behind root. */
    fun canTake(entry: XEntry): Boolean = entry.localPath != null || entry.scheme == XId.SCHEME_SAF

    /**
     * What a choice for files like [entry] is kept under. Null when it can't be kept: a name
     * without an extension says nothing of other files, and a tap on an archive doesn't open it.
     */
    fun extensionOf(entry: XEntry): String? {
        if (entry.isContainer) return null
        return when (FileTypes.categoryOf(entry.name, entry.mime)) {
            FileCategory.ARCHIVE, FileCategory.APK -> null
            else -> entry.name.substringAfterLast('.', "").lowercase().ifEmpty { null }
        }
    }

    /** Whether a tap shows such a file in XFiles. For others it asks for an app. */
    fun xfilesShows(entry: XEntry): Boolean = when (FileTypes.categoryOf(entry.name, entry.mime)) {
        FileCategory.GENERIC, FileCategory.ARCHIVE, FileCategory.APK -> false
        else -> true
    }

    /** All that open [entry], in the system's order. Blocking. */
    fun of(context: Context, entry: XEntry, contentUri: Uri?): List<OtherApp> {
        val intent = viewIntent(context, entry, contentUri) ?: return emptyList()
        val packages = context.packageManager
        return packages.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).mapNotNull { found ->
            val activity = found.activityInfo
            val guard = activity.permission
            when {
                activity.packageName == context.packageName -> return@mapNotNull null
                !activity.exported -> return@mapNotNull null
                guard != null && context.checkSelfPermission(guard) != PackageManager.PERMISSION_GRANTED ->
                    return@mapNotNull null
            }
            val name = activity.applicationInfo.loadLabel(packages).toString()
            OtherApp(
                ComponentName(activity.packageName, activity.name),
                name,
                found.loadLabel(packages).toString().takeIf { it.isNotBlank() && it != name },
            )
        }
    }

    /** False when [app] can't be started. */
    fun open(context: Context, entry: XEntry, contentUri: Uri?, app: ComponentName): Boolean {
        val intent = viewIntent(context, entry, contentUri)?.setComponent(app) ?: return false
        // An editor has to save. Where XFiles itself may not write, reading is all it can pass on.
        return entry.canWrite &&
            start(context, Intent(intent).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) ||
            start(context, intent)
    }

    fun isInstalled(context: Context, app: ComponentName): Boolean =
        runCatching { context.packageManager.getActivityInfo(app, 0) }.isSuccess

    private fun start(context: Context, intent: Intent): Boolean =
        runCatching { context.startActivity(intent) }.isSuccess

    private fun viewIntent(context: Context, entry: XEntry, contentUri: Uri?): Intent? {
        val uri = contentUri
            ?: runCatching { entry.localPath?.let { IntentUtils.uriFor(context, it) } }.getOrNull()
            ?: return null
        // A provider says octet-stream for what it doesn't know, which hardly any app opens.
        val mime = entry.mime?.takeUnless { it == "application/octet-stream" }
            ?: FileTypes.mimeOf(entry.name) ?: entry.mime ?: "*/*"
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // A task for each file. In one for the whole app, a file opened there before would only
            // bring the app back, with whatever it shows by now.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
    }
}
