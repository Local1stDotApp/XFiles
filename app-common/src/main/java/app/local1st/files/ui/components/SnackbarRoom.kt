package app.local1st.files.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * How far up from the navigation bar the page in front has controls of its own. Snackbars show
 * above those: one that offers Undo stays for ten seconds, too long for a Pause button under it.
 */
object SnackbarRoom {
    var px by mutableIntStateOf(0)
}
