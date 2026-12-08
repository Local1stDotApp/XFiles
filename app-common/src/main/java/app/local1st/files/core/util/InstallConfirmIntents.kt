package app.local1st.files.core.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.IntentCompat
import androidx.core.content.IntentSanitizer

/**
 * PackageInstaller delivers the confirmation UI as a nested [Intent] extra. Starting that extra
 * as-is is Play's Intent Redirection finding: a hostile sender can point it at a private
 * component or attach URI grants. This copies only a launch that targets a system installer,
 * never this app, with grant flags stripped.
 */
internal object InstallConfirmIntents {

    const val URI_GRANT_FLAGS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

    /**
     * True when [targetPackage] is a system app other than [ourPackage]. Empty / self / non-system
     * targets are the redirection cases Play flags.
     */
    fun trustedTarget(targetPackage: String?, ourPackage: String, applicationFlags: Int): Boolean {
        if (targetPackage.isNullOrEmpty()) return false
        if (targetPackage == ourPackage) return false
        return applicationFlags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    /**
     * Nested confirmation Intent from a [PackageInstaller] status broadcast, or null if missing
     * or not safe to launch.
     */
    fun fromStatusIntent(context: Context, statusIntent: Intent): Intent? {
        val nested = IntentCompat.getParcelableExtra(
            statusIntent,
            Intent.EXTRA_INTENT,
            Intent::class.java,
        ) ?: return null
        return sanitize(context, nested)
    }

    private fun sanitize(context: Context, nested: Intent): Intent? {
        val pm = context.packageManager
        // MATCH_DEFAULT_ONLY would drop OEM confirm activities that omit CATEGORY_DEFAULT.
        val resolved: ComponentName = resolveTarget(pm, nested) ?: return null
        if (resolved.packageName == context.packageName) return null
        val applicationFlags = runCatching {
            pm.getApplicationInfo(resolved.packageName, 0).flags
        }.getOrNull() ?: return null
        if (!trustedTarget(resolved.packageName, context.packageName, applicationFlags)) {
            return null
        }

        val builder = IntentSanitizer.Builder()
            .allowComponent(resolved)
            .allowPackage(resolved.packageName)
            .allowFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .allowExtra(PackageInstaller.EXTRA_SESSION_ID, Int::class.javaObjectType)
            .allowExtra(PackageInstaller.EXTRA_PACKAGE_NAME, String::class.java)
        nested.action?.let { builder.allowAction(it) }
        nested.type?.let { builder.allowType(it) }
        nested.categories?.forEach { builder.allowCategory(it) }
        nested.data?.takeIf { it.scheme == "package" }?.let {
            builder.allowData { uri -> uri.scheme == "package" }
        }
        nested.extras?.let { extras ->
            extras.keySet().forEach { key ->
                allowSafeExtra(builder, key, extraValue(extras, key))
            }
        }

        val sanitized = builder.build().sanitizeByFiltering(nested)
        sanitized.component = resolved
        sanitized.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        sanitized.removeFlags(URI_GRANT_FLAGS)
        val launched = sanitized.component ?: return null
        if (launched.packageName == context.packageName) return null
        return sanitized
    }

    private fun resolveTarget(pm: PackageManager, nested: Intent): ComponentName? {
        val info = pm.resolveActivity(nested, 0)?.activityInfo ?: return null
        return ComponentName(info.packageName, info.name)
    }

    /** Primitive extras the installer UI needs; drop Intent/Uri/Bundle (nested redirection). */
    private fun allowSafeExtra(builder: IntentSanitizer.Builder, key: String, value: Any?) {
        when (value) {
            is Int, is Long, is Boolean, is String, is Float, is Double ->
                builder.allowExtra(key, value::class.javaObjectType)
            is IntArray -> builder.allowExtra(key, IntArray::class.java)
            else -> Unit
        }
    }

    @Suppress("DEPRECATION")
    private fun extraValue(extras: Bundle, key: String): Any? = extras.get(key)
}
