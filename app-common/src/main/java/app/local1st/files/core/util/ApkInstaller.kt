package app.local1st.files.core.util

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * Installs an APK — or a whole split app — through a [PackageInstaller] session.
 *
 * A lone `base.apk` of a split app can't be installed by the usual `ACTION_VIEW` intent; the
 * base and every split must be written into one session and committed together. That same
 * session path installs an ordinary single APK too, so it is the one install route we use.
 *
 * The system shows its own confirmation UI (and, if the user hasn't allowed this app to install
 * unknown apps, routes them to grant it first). The final result surfaces as a toast.
 *
 * Nested [Intent.EXTRA_INTENT] values from the session callback are validated before launch so
 * a spoofed callback cannot use this app as an intent-redirection trampoline (Play Device and
 * Network Abuse / Intent Redirection policy).
 */
object ApkInstaller {

    private const val ACTION_RESULT = "app.local1st.files.INSTALL_RESULT"
    private const val CONFIRM_CHANNEL_ID = "install_confirmation"

    /** Live result receivers by session, so [abandon] can silence one before dropping it. */
    private val receivers = ConcurrentHashMap<Int, BroadcastReceiver>()

    /** One APK to feed into a session: its entry [name], byte [size] (or ≤0 if unknown), bytes. */
    open class ApkSource(val name: String, val size: Long, private val open: () -> InputStream) {

        /** How many bytes to expect, for the progress bar. May be an estimate where [size] isn't known. */
        open val expectedSize: Long get() = size

        /** Writes the APK and returns [done] plus what that was; see [copyWithProgress]. */
        open fun writeTo(out: OutputStream, progress: InstallProgress, done: Long, total: Long): Long =
            open().use { copyWithProgress(it, out, progress, done, total) }
    }

    /**
     * Writes every APK in [apks] into a fresh session and commits it as a single package named
     * [label] (for user-facing messages only). Blocking IO — call off the main thread.
     *
     * Returns the committed session's id, which [abandon] can drop while its confirmation
     * prompt is still unanswered.
     */
    @Throws(Exception::class)
    fun install(
        context: Context,
        label: String,
        apks: List<ApkSource>,
        progress: InstallProgress = InstallProgress(),
        onResult: ((success: Boolean) -> Unit)? = null,
    ): Int {
        require(apks.isNotEmpty()) { "No APK to install" }
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        var receiver: BroadcastReceiver? = null
        try {
            progress.onPhase(InstallPhase.WRITING_APKS)
            // A split app's members are only sized together; report one bar across all of them.
            val totalBytes = if (apks.all { it.expectedSize > 0 }) apks.sumOf { it.expectedSize } else 0L
            var doneBytes = 0L
            installer.openSession(sessionId).use { session ->
                apks.forEachIndexed { i, apk ->
                    session.openWrite("apk_$i", 0, if (apk.size > 0) apk.size else -1).use { out ->
                        doneBytes = apk.writeTo(out, progress, doneBytes, totalBytes)
                        session.fsync(out)
                    }
                }
                // The last poll was a whole fsync ago; without this a cancel landing in that
                // window would still commit the package it was meant to stop.
                if (progress.isCancelled()) throw CancellationException("Install cancelled")
                // Registered before commit so the STATUS_PENDING_USER_ACTION prompt isn't missed.
                receiver = registerResultReceiver(app, sessionId, label, onResult)
                val callback = PendingIntent.getBroadcast(
                    app,
                    sessionId,
                    Intent(actionFor(sessionId)).setPackage(app.packageName),
                    pendingIntentFlags(),
                )
                session.commit(callback.intentSender)
            }
        } catch (e: Throwable) {
            receiver?.let { unregister(app, sessionId, it) }
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
        return sessionId
    }

    /**
     * Drops a committed session whose confirmation prompt is still unanswered. Its receiver is
     * unregistered first, so tearing the install down on purpose doesn't report itself as a
     * failure; the caller already knows.
     */
    fun abandon(context: Context, sessionId: Int) {
        val app = context.applicationContext
        receivers.remove(sessionId)?.let { runCatching { app.unregisterReceiver(it) } }
        notificationManager(app).cancel(sessionId)
        runCatching { app.packageManager.packageInstaller.abandonSession(sessionId) }
    }

    private fun unregister(app: Context, sessionId: Int, receiver: BroadcastReceiver) {
        receivers.remove(sessionId, receiver)
        runCatching { app.unregisterReceiver(receiver) }
    }

    private fun actionFor(sessionId: Int) = "$ACTION_RESULT.$sessionId"

    private fun pendingIntentFlags(): Int {
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        // The system fills the result extras in, so the PendingIntent must be mutable on S+.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags = flags or PendingIntent.FLAG_MUTABLE
        return flags
    }

    /** A one-shot receiver, scoped to [sessionId], that drives the prompt and reports the result. */
    private fun registerResultReceiver(
        app: Context,
        sessionId: Int,
        label: String,
        onResult: ((success: Boolean) -> Unit)?,
    ): BroadcastReceiver {
        val expectedAction = actionFor(sessionId)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                // Session-scoped action + setPackage on the PendingIntent already constrain who
                // can deliver this; reject mismatches so a spoofed broadcast is a no-op.
                if (intent.action != expectedAction) return
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        // Never start the nested extra as-is — see [InstallConfirmIntents].
                        val confirm = InstallConfirmIntents.fromStatusIntent(app, intent)
                        if (confirm == null) {
                            toast(app, "Install confirmation unavailable")
                            return
                        }
                        val canNotify = NotificationManagerCompat.from(app).areNotificationsEnabled()
                        if (isAppForeground()) {
                            if (runCatching { app.startActivity(confirm) }.isFailure && canNotify) {
                                postConfirmationNotification(app, sessionId, label, confirm)
                            }
                        } else if (canNotify) {
                            postConfirmationNotification(app, sessionId, label, confirm)
                        } else {
                            runCatching { app.startActivity(confirm) }
                        }
                        return // Not terminal: keep listening for the real outcome.
                    }
                    PackageInstaller.STATUS_SUCCESS -> toast(app, "Installed $label")
                    else -> {
                        val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                        toast(app, "Install failed: ${why ?: "unknown error"}")
                    }
                }
                notificationManager(app).cancel(sessionId)
                unregister(app, sessionId, this)
                runCatching { onResult?.invoke(status == PackageInstaller.STATUS_SUCCESS) }
            }
        }
        val filter = IntentFilter(expectedAction)
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receivers[sessionId] = receiver
        return receiver
    }

    private fun toast(context: Context, message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun isAppForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun postConfirmationNotification(
        app: Context,
        sessionId: Int,
        label: String,
        confirmIntent: Intent,
    ) {
        val manager = notificationManager(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CONFIRM_CHANNEL_ID,
                    "Install confirmations",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply { description = "Prompts waiting for package-install confirmation" },
            )
        }
        val tap = PendingIntent.getActivity(
            app,
            sessionId,
            confirmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.notify(
            sessionId,
            NotificationCompat.Builder(app, CONFIRM_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Confirm installation")
                .setContentText("Tap to continue installing $label")
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build(),
        )
    }

    private fun notificationManager(context: Context) =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
