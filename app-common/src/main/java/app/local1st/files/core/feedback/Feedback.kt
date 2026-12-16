package app.local1st.files.core.feedback

import android.content.Context
import android.content.Intent
import android.os.Build
import app.local1st.files.BuildConfig
import app.local1st.files.core.util.IntentUtils
import java.net.URLEncoder

/**
 * What the device remembers for the one-time feedback tip. Days are local epoch days. Nothing
 * here leaves the device.
 */
data class FeedbackTipState(
    /** The first day this version of the app was opened (for updaters, the first launch after updating). */
    val firstDay: Long? = null,
    val lastActiveDay: Long? = null,
    /** Distinct days the app was opened. */
    val activeDays: Int = 0,
    /** Shown once; closing it is final. */
    val shown: Boolean = false,
)

/**
 * The tip asks for feedback only after the app has had a fair try: a week after the first launch,
 * and opened on a few different days.
 */
object FeedbackTipPolicy {
    const val MIN_DAYS_SINCE_FIRST_LAUNCH = 7
    const val MIN_ACTIVE_DAYS = 3

    /** Counts [today] as an active day once. */
    fun recordOpen(state: FeedbackTipState, today: Long): FeedbackTipState {
        if (state.lastActiveDay == today && state.firstDay != null) return state
        return state.copy(
            firstDay = state.firstDay ?: today,
            lastActiveDay = today,
            activeDays = state.activeDays + 1,
        )
    }

    fun shouldShow(state: FeedbackTipState, today: Long): Boolean {
        val first = state.firstDay ?: return false
        return !state.shown &&
            today - first >= MIN_DAYS_SINCE_FIRST_LAUNCH &&
            state.activeDays >= MIN_ACTIVE_DAYS
    }
}

/**
 * Feedback goes to the public repository's issues. The app sends nothing itself: the browser opens
 * a new issue with the app details already in its text. GitHub receives them in the address when
 * the page opens, and the issue is posted only if the person sends it, after they have edited or
 * removed the details as they like.
 */
object FeedbackLink {
    const val PAGE = "https://github.com/Local1stDotApp/XFiles/issues/new"

    /** The address as Settings prints it. */
    const val DISPLAY = "github.com/Local1stDotApp/XFiles/issues"

    /** The same place as the welcome names it. */
    const val NAME = "GitHub"

    /** "XFiles 1.8.0 (95) · Android 16 · Pixel 8". */
    fun details(edition: String, versionName: String, versionCode: Long, androidRelease: String, model: String): String =
        "$edition $versionName ($versionCode) · Android $androidRelease · $model"

    /** The issue text starts empty for the person's words, with the details under a rule. */
    fun url(details: String): String = "$PAGE?body=" + percentEncode("\n\n---\n$details")

    /** RFC 3986 percent-encoding: spaces become %20, not '+'. */
    fun percentEncode(text: String): String =
        URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")

    /** Opens a new issue in the browser. False when no app can open it. */
    fun open(context: Context): Boolean {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val code = when {
            info == null -> 0L
            Build.VERSION.SDK_INT >= 28 -> info.longVersionCode
            else -> @Suppress("DEPRECATION") info.versionCode.toLong()
        }
        val details = details(
            edition = "XFiles",
            versionName = info?.versionName ?: "?",
            versionCode = code,
            androidRelease = Build.VERSION.RELEASE ?: "?",
            model = Build.MODEL ?: "?",
        )
        return IntentUtils.openUrl(context, url(details))
    }
}

/**
 * Debug builds only: `adb shell am start -n <pkg>/app.local1st.files.MainActivity --ez
 * xfiles_force_feedback_tip true` shows the tip on the next browser resume, for acceptance.
 */
object FeedbackTipDebug {
    const val EXTRA_FORCE = "xfiles_force_feedback_tip"

    @Volatile
    private var forceOnce = false

    fun noteIntent(intent: Intent?) {
        if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_FORCE, false) == true) forceOnce = true
    }

    fun consumeForce(): Boolean {
        if (!BuildConfig.DEBUG) return false
        val force = forceOnce
        forceOnce = false
        return force
    }
}
