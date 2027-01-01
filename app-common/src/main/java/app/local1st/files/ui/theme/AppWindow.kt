package app.local1st.files.ui.theme

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.local1st.files.core.prefs.LaunchTheme
import app.local1st.files.core.prefs.ThemeMode
import app.local1st.files.di.Graph

/**
 * [XFilesTheme] as Settings has it. Until [applyStored], as the last start left it: that is known
 * at once, and a window does not change its colours while it is still coming up.
 */
@Composable
internal fun AppTheme(applyStored: Boolean = true, content: @Composable () -> Unit) {
    val storedThemeMode by Graph.settings.themeMode.collectAsStateWithLifecycle(
        initialValue = LaunchTheme.mode(),
    )
    val storedDynamicColor by Graph.settings.dynamicColor.collectAsStateWithLifecycle(initialValue = true)
    val themeMode = if (applyStored) storedThemeMode else LaunchTheme.mode()
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    XFilesTheme(
        darkTheme = darkTheme,
        dynamicColor = if (applyStored) storedDynamicColor else true,
        content = content,
    )
}

/** For every activity, before its own onCreate and again after each configuration change. */
internal fun ComponentActivity.applyEdgeToEdge() {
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
