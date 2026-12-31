package app.local1st.files.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember

/**
 * How far up from the navigation bar the page in front has controls of its own. Snackbars show
 * above those: one that offers Undo stays for ten seconds, too long for the toolbar or a Pause
 * button under it. Two pages can be there at once, one opening over the other or a video beside
 * the trees, so each has its own say and the highest counts.
 */
object SnackbarRoom {
    private val taken = mutableStateMapOf<Any, Int>()

    val px: Int get() = taken.values.maxOrNull() ?: 0

    /** [owner]'s controls reach [px] up; 0 when they are gone. */
    fun take(owner: Any, px: Int) {
        if (px > 0) taken[owner] = px else taken.remove(owner)
    }
}

/** Keeps snackbars [px] up from the navigation bar while this is composed. */
@Composable
fun TakeSnackbarRoom(px: Int) {
    val owner = remember { Any() }
    SideEffect { SnackbarRoom.take(owner, px) }
    DisposableEffect(owner) { onDispose { SnackbarRoom.take(owner, 0) } }
}
