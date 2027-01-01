package app.local1st.files.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.ops.canMoveSource
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.window.NewWindowIcon
import app.local1st.files.ui.window.canBeLookedUpAgain
import kotlinx.coroutines.delay

/**
 * What any viewer can do with the file it shows, besides showing it. [details] and [delete] are
 * null in a window of the file's own, where they are left to the browser. [newWindow] opens such a
 * window at a place in the file and closes the viewer; false when none came up, and null where
 * there are none. [deleting] are the ids a delete is at work on, [deleted] those that went since
 * the viewer opened and have not come back.
 */
@Immutable
data class ViewerActions(
    val openWith: (XEntry) -> Unit,
    val details: ((XEntry) -> Unit)? = null,
    val delete: ((XEntry) -> Unit)? = null,
    val newWindow: ((XEntry, ViewerPlace) -> Boolean)? = null,
    val deleting: Set<String> = emptySet(),
    val deleted: Set<String> = emptySet(),
)

private const val SPINNER_DELAY_MILLIS = 300L

/** True once something that is [busy] has been so for long enough to say so. */
@Composable
internal fun takesAWhile(busy: Boolean): Boolean {
    val spins by produceState(false, busy) {
        value = false
        if (busy) {
            delay(SPINNER_DELAY_MILLIS)
            value = true
        }
    }
    return spins
}

/** In the place of a button in a viewer's bar, and as wide, so nothing in the bar moves. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BarSpinner() {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        LoadingIndicator(Modifier.size(28.dp), color = LocalContentColor.current)
    }
}

/**
 * The More button at the end of a viewer's bar, the same in all of them, with [ViewerActions] for
 * [entry] and before those what only this viewer has ([own], handed what closes the menu). While
 * [entry] is being deleted from a server a spinner takes its place. [place]: where a window of its
 * own goes on from.
 */
@Composable
internal fun ViewerMenu(
    entry: XEntry,
    actions: ViewerActions,
    onExpandedChange: (Boolean) -> Unit = {},
    place: () -> ViewerPlace = { ViewerPlace() },
    own: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
) {
    // Over a network a delete takes a moment. A move to the bin is over before a spinner shows.
    if (takesAWhile(entry.id in actions.deleting)) {
        BarSpinner()
        return
    }

    // The file it was opened for: a player can go on to the next one while the menu is up, and
    // Delete must not take that one.
    var opened by remember { mutableStateOf<XEntry?>(null) }
    if (opened != null) {
        DisposableEffect(Unit) {
            onExpandedChange(true)
            onDispose { onExpandedChange(false) }
        }
    }
    Box {
        TooltipIconButton(
            stringResource(R.string.more),
            Icons.Outlined.MoreVert,
            Modifier.testTag("xfiles_viewer_more"),
        ) { opened = entry }
        DropdownMenu(
            expanded = opened != null,
            onDismissRequest = { opened = null },
            // The menu is a window of its own: the activity's setting does not reach it.
            modifier = Modifier.semantics { testTagsAsResourceId = true },
        ) {
            if (own != null) {
                own { opened = null }
                HorizontalDivider()
            }
            @Composable
            fun item(label: String, icon: ImageVector, tag: String, act: (XEntry) -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(icon, contentDescription = null) },
                onClick = {
                    // Null on a second tap, as the menu fades out.
                    opened?.let(act)
                    opened = null
                },
                modifier = Modifier.testTag(tag),
            )
            item(
                stringResource(R.string.open_with),
                Icons.AutoMirrored.Outlined.OpenInNew,
                "xfiles_viewer_open_with",
                actions.openWith,
            )
            val file = opened ?: entry
            actions.newWindow?.takeIf { canBeLookedUpAgain(file.id) }?.let { open ->
                item(stringResource(R.string.open_in_new_window), NewWindowIcon, "xfiles_viewer_new_window") {
                    open(it, place())
                }
            }
            actions.details?.let {
                item(stringResource(R.string.details), Icons.Outlined.Info, "xfiles_viewer_details", it)
            }
            val delete = actions.delete
            if (delete != null && canMoveSource(file) && file.id !in actions.deleting && file.id !in actions.deleted) {
                item(stringResource(R.string.delete), Icons.Outlined.Delete, "xfiles_viewer_delete", delete)
            }
        }
    }
}
