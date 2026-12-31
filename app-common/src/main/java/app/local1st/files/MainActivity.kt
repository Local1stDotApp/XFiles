package app.local1st.files

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.local1st.files.core.feedback.FeedbackTipDebug
import app.local1st.files.core.prefs.LaunchTheme
import app.local1st.files.core.prefs.ThemeMode
import app.local1st.files.di.Graph
import app.local1st.files.ui.main.AppHost
import app.local1st.files.ui.main.MainViewModel
import app.local1st.files.ui.theme.XFilesTheme
import app.local1st.files.ui.viewer.PictureInPictureHost
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

private const val STATE_SAVING_SHARED = "saving_shared"

class MainActivity : ComponentActivity(), PictureInPictureHost {

    private val incomingIntents = Channel<Intent>(Channel.BUFFERED)
    private val incomingIntentFlow = incomingIntents.receiveAsFlow()

    /** The one that [Root] shows. */
    private val vm: MainViewModel by viewModels()

    override var pipOnLeave: PictureInPictureParams? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // auto() with LaunchTheme so bar icons follow in-app night. Contrast is forced
        // off because auto() re-enables the API 29 nav-bar scrim inside enableEdgeToEdge.
        applyEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            FeedbackTipDebug.noteIntent(intent)
            incomingIntents.trySend(intent)
        } else if (savedInstanceState.getBoolean(STATE_SAVING_SHARED) && vm.incoming.value == null) {
            // The process ended while the person looked for a folder; the files are still to be had.
            incomingIntents.trySend(intent)
        }
        setContent {
            Root(incomingIntentFlow)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SAVING_SHARED, vm.incoming.value != null)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyEdgeToEdge()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 12+ enters on its own (setAutoEnterEnabled); doing it here too would enter twice.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            // Refused when the user has turned picture-in-picture off for the app: the activity
            // then just stops, and the player pauses with it.
            pipOnLeave?.let { runCatching { enterPictureInPictureMode(it) } }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        FeedbackTipDebug.noteIntent(intent)
        incomingIntents.trySend(intent)
    }

    /** Keys that no view had a use for: text fields and viewers come first. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) {
            // Esc goes back as far as Back does inside the app, but does not leave it.
            if (keyCode == KeyEvent.KEYCODE_ESCAPE && onBackPressedDispatcher.hasEnabledCallbacks()) {
                onBackPressedDispatcher.onBackPressed()
                return true
            }
            if (vm.onBrowserKey(event)) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** For the system's list of shortcuts (Meta+/). */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += KeyboardShortcutGroup(
            getString(R.string.app_name),
            listOf(
                KeyboardShortcutInfo(getString(android.R.string.selectAll), KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON),
                KeyboardShortcutInfo(getString(R.string.delete), KeyEvent.KEYCODE_FORWARD_DEL, 0),
                KeyboardShortcutInfo(getString(R.string.rename), KeyEvent.KEYCODE_F2, 0),
            ),
        )
    }

    private fun applyEdgeToEdge() {
        val transparent = Color.TRANSPARENT
        val detectDarkMode: (Resources) -> Boolean = { resources ->
            when (LaunchTheme.mode()) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                lightScrim = transparent,
                darkScrim = transparent,
                detectDarkMode = detectDarkMode,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                lightScrim = transparent,
                darkScrim = transparent,
                detectDarkMode = detectDarkMode,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }
}

@Composable
private fun Root(incomingIntents: Flow<Intent>) {
    val vm: MainViewModel = viewModel()
    val localeTags = LocalConfiguration.current.locales.toLanguageTags()
    LaunchedEffect(localeTags) { vm.onLocalesChanged(localeTags) }
    val storedThemeMode by Graph.settings.themeMode.collectAsStateWithLifecycle(
        initialValue = LaunchTheme.mode(),
    )
    val storedDynamicColor by Graph.settings.dynamicColor.collectAsStateWithLifecycle(initialValue = true)
    val sessionReady by vm.sessionReady.collectAsStateWithLifecycle()
    var applyStoredTheme by remember { mutableStateOf(false) }
    LaunchedEffect(sessionReady) {
        if (!sessionReady) return@LaunchedEffect
        withFrameNanos { }
        applyStoredTheme = true
    }
    val themeMode = if (applyStoredTheme) storedThemeMode else LaunchTheme.mode()
    val dynamicColor = if (applyStoredTheme) storedDynamicColor else true

    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    XFilesTheme(darkTheme = darkTheme, dynamicColor = dynamicColor) {
        LaunchedEffect(vm, incomingIntents) {
            incomingIntents.collect(vm::openExternalIntent)
        }
        // AppHost keeps external viewers reachable without broad storage permission while making
        // every full-screen page a real destination instead of layering it over MainScreen.
        // The Box exposes Compose testTags as resource-ids for adb/uiautomator smoke tests.
        Box(Modifier.semantics { testTagsAsResourceId = true }) {
            AppHost(vm)
        }
    }
}
