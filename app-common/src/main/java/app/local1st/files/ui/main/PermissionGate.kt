package app.local1st.files.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.di.Graph
import kotlinx.coroutines.launch

/** True when the app can browse device storage (the same check [PermissionGate] gates on). */
fun hasStorageAccess(context: android.content.Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

/**
 * Shows [content] when All Files Access is granted, otherwise the welcome ([WelcomeGate]) with a
 * button that deep-links to the system permission page. Someone who already has access but never
 * saw the welcome (an update from a version without it) gets it once over [content], with
 * Continue.
 */
@Composable
fun PermissionGate(onGranted: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current

    fun check(): Boolean = hasStorageAccess(context)

    var granted by remember { mutableStateOf(check()) }

    val legacyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val now = check()
        if (now && !granted) onGranted()
        granted = now
    }

    LifecycleResumeEffect(Unit) {
        val now = check()
        if (now && !granted) onGranted()
        granted = now
        onPauseOrDispose { }
    }

    val scope = rememberCoroutineScope()
    // Null until the setting is read, so a welcomed launch never flashes the welcome.
    val welcomeSeen by Graph.settings.welcomeSeen.collectAsStateWithLifecycle(initialValue = null)

    if (granted) {
        val showWelcome = welcomeSeen == false
        Box(Modifier.fillMaxSize()) {
            content()
            AnimatedVisibility(visible = showWelcome, enter = fadeIn(), exit = fadeOut()) {
                val finish = { scope.launch { Graph.settings.setWelcomeSeen() }; Unit }
                BackHandler(onBack = finish)
                WelcomeGate(needsAccess = false, onPrimary = finish)
            }
        }
        return
    }

    // The access request is the welcome on a new install: seen once it is on screen.
    LaunchedEffect(welcomeSeen) {
        if (welcomeSeen == false) Graph.settings.setWelcomeSeen()
    }
    WelcomeGate(needsAccess = true, onPrimary = {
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
    })
}
