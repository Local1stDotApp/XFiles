package app.local1st.files.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.captionBarIgnoringVisibility
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable

/**
 * What the system draws along the window's top edge: the status bar, and the caption bar
 * (back, minimize, maximize, close) of a freeform window. A freeform window is told about
 * no status bar at all, only its caption, so padding for the status bar alone leaves the
 * top row under the window buttons on Waydroid, desktop windowing and ChromeOS.
 *
 * Pre-R immersive hide/show can leave Compose's IgnoringVisibility at 0 while the
 * platform stable insets have recovered. Union with the live insets: a visible bar
 * still pads, and a hidden bar does not collapse a screen that already read the
 * ignoring-visibility size.
 */
val WindowInsets.Companion.topBarsStable: WindowInsets
    @OptIn(ExperimentalLayoutApi::class)
    @Composable get() = statusBarsIgnoringVisibility.union(statusBars)
        .union(captionBarIgnoringVisibility)
        .union(captionBar)

/** Stable for the same reason as [topBarsStable]. */
val WindowInsets.Companion.navigationBarsStable: WindowInsets
    @OptIn(ExperimentalLayoutApi::class)
    @Composable get() = navigationBarsIgnoringVisibility.union(navigationBars)
