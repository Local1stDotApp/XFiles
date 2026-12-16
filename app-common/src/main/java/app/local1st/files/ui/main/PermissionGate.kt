package app.local1st.files.ui.main

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.di.Graph
import kotlinx.coroutines.launch

/** True when the app can browse device storage (the same check [PermissionGate] gates on). */
fun hasStorageAccess(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

/** How far the welcome has come once files can be reached. */
private enum class WelcomeStep { Open, AskingAboutNotifications, Closed }

/**
 * Shows [content] when All Files Access is granted, otherwise the welcome ([WelcomeGate]) with a
 * button that deep-links to the system permission page. Someone who already has access but never
 * got through the welcome (an update from a version without it, or a first launch that was cut
 * short) gets it once over [content], with Continue.
 *
 * The welcome also says what notifications are for, where Android would ask about them. Android
 * puts that question as soon as files can be reached, over the welcome, so the reason is still in
 * sight, and either answer opens [content].
 */
@Composable
fun PermissionGate(onGranted: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()

    var granted by remember { mutableStateOf(hasStorageAccess(context)) }
    // Null until the setting is read, so a welcomed launch never flashes the welcome.
    val welcomeSeen by Graph.settings.welcomeSeen.collectAsStateWithLifecycle(initialValue = null)
    // Saved, because Android may end the app while its settings page or its question is open.
    var askedForAccess by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableStateOf(WelcomeStep.Open) }
    if (!granted) {
        // Also after access was taken back: the welcome starts over.
        askedForAccess = true
        step = WelcomeStep.Open
    }
    // Decided once: the answer changes as soon as Android has asked.
    val explainNotifications = remember { androidAsksAboutNotifications(context, activity) }

    fun close() {
        step = WelcomeStep.Closed
        scope.launch { Graph.settings.setWelcomeSeen() }
    }

    val notificationsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // Either answer stands: without notifications, progress still shows in the app. Should
        // access have been taken back meanwhile, the welcome stays for that.
        if (granted) close()
    }

    fun goOn() {
        if (explainNotifications) {
            step = WelcomeStep.AskingAboutNotifications
            notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            close()
        }
    }

    val legacyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        granted = hasStorageAccess(context)
    }
    LifecycleResumeEffect(Unit) {
        granted = hasStorageAccess(context)
        onPauseOrDispose { }
    }
    // Access came while the welcome was asking for it, or while the app was away for it.
    LaunchedEffect(granted) {
        if (granted && askedForAccess && step == WelcomeStep.Open) {
            onGranted()
            goOn()
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (granted) content()
        AnimatedVisibility(
            visible = !granted || step == WelcomeStep.AskingAboutNotifications ||
                (step == WelcomeStep.Open && (askedForAccess || welcomeSeen == false)),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (granted) BackHandler(onBack = ::close)
            WelcomeGate(
                askAccess = askedForAccess,
                accessGranted = granted,
                explainNotifications = explainNotifications,
                onPrimary = {
                    if (!granted) {
                        requestStorageAccess(context, legacyLauncher)
                    } else if (step == WelcomeStep.Open) {
                        goOn()
                    }
                },
            )
        }
    }
}

/** Android 11 and later grant file access on a settings page, older versions in a dialog. */
private fun requestStorageAccess(
    context: Context,
    legacyLauncher: ActivityResultLauncher<Array<String>>,
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:" + context.packageName),
        )
        runCatching { context.startActivity(intent) }
            .onFailure {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            }
    } else {
        legacyLauncher.launch(
            arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ),
        )
    }
}

/**
 * Whether Android would put its notifications question: on Android 13 and later, on a new install
 * or after one "no". An update from a version that asked at every launch may carry a refusal
 * Android no longer asks about.
 */
private fun androidAsksAboutNotifications(context: Context, activity: Activity?): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    val permission = Manifest.permission.POST_NOTIFICATIONS
    if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return false
    return isNewInstall(context) ||
        (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
}

/** Installed fresh and not updated since, so no older version has asked Android before the welcome. */
private fun isNewInstall(context: Context): Boolean = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    info.firstInstallTime == info.lastUpdateTime
}.getOrDefault(false)
