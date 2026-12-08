package app.local1st.files.ui.main

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.R
import app.local1st.files.di.Graph
import kotlinx.coroutines.launch

/**
 * Android 13 and later ask before an app may show notifications. XFiles shows the progress of
 * file operations in one while another app is in front, so once the welcome is done and files can
 * be reached it says so, once, and asks Android only if the person goes on.
 *
 * It appears only when Android would still ask: on a new install, or after one "no". An update
 * from a version that asked at every launch may carry a refusal Android no longer asks about, and
 * Continue would then do nothing.
 */
@Composable
internal fun NotificationsPrompt() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val explained by Graph.settings.notificationsExplained.collectAsStateWithLifecycle(initialValue = null)
    val welcomeSeen by Graph.settings.welcomeSeen.collectAsStateWithLifecycle(initialValue = null)
    // Access is granted on Android's own page: look again when the person comes back from it.
    var storageAccess by remember { mutableStateOf(hasStorageAccess(context)) }
    LifecycleResumeEffect(Unit) {
        storageAccess = hasStorageAccess(context)
        onPauseOrDispose { }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Either answer stands: without notifications, progress still shows in the app.
    }
    if (explained != false || welcomeSeen != true || !storageAccess) return
    val androidWillAsk = remember {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val granted = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        !granted && (
            isNewInstall(context) ||
                (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission))
            )
    }
    if (!androidWillAsk) return

    val answer = { goOn: Boolean ->
        scope.launch { Graph.settings.setNotificationsExplained() }
        if (goOn) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    AlertDialog(
        onDismissRequest = { answer(false) },
        icon = { Icon(Icons.Outlined.Notifications, contentDescription = null) },
        title = { Text(stringResource(R.string.notifications_prompt_title)) },
        text = { Text(stringResource(R.string.notifications_prompt_body)) },
        confirmButton = {
            TextButton(
                onClick = { answer(true) },
                modifier = Modifier.testTag("xfiles_notifications_continue"),
            ) { Text(stringResource(R.string.continue_action)) }
        },
        dismissButton = {
            TextButton(
                onClick = { answer(false) },
                modifier = Modifier.testTag("xfiles_notifications_not_now"),
            ) { Text(stringResource(R.string.not_now)) }
        },
        modifier = Modifier
            .testTag("xfiles_notifications_prompt")
            // The dialog is a window of its own: the activity's setting does not reach it.
            .semantics { testTagsAsResourceId = true },
    )
}

/** Installed fresh and not updated since: only this prompt asks Android, so it has not asked yet. */
private fun isNewInstall(context: Context): Boolean = runCatching {
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    info.firstInstallTime == info.lastUpdateTime
}.getOrDefault(false)
