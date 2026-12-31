package app.local1st.files.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.util.SharedContent
import app.local1st.files.ui.components.TooltipIconButton

/** What another app shared, from when it arrives until it is saved or turned down. */
data class IncomingShare(
    val content: SharedContent,
    /** Null until the app that shares has said what its files are called. */
    val entries: List<XEntry>? = null,
    /** Save was tapped before that. */
    val saving: Boolean = false,
)

/**
 * In the floating toolbar while something shared waits for its folder: Save puts it into
 * [folderName], the one open in the tree, which the person changes as ever.
 */
@Composable
fun RowScope.SaveSharedBar(
    share: IncomingShare,
    folderName: String,
    writable: Boolean,
    onSave: () -> Unit,
    onNewFolder: () -> Unit,
    onCancel: () -> Unit,
) {
    TooltipIconButton(
        stringResource(R.string.cancel),
        Icons.Outlined.Close,
        modifier = Modifier.testTag("xfiles_save_shared_cancel"),
        onClick = onCancel,
    )
    TooltipIconButton(
        stringResource(R.string.new_folder),
        Icons.Outlined.CreateNewFolder,
        enabled = writable,
        onClick = onNewFolder,
    )
    Button(
        onClick = onSave,
        enabled = writable && !share.saving,
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        modifier = Modifier
            .align(Alignment.CenterVertically)
            .padding(start = 4.dp)
            .weight(1f, fill = false)
            .heightIn(min = 48.dp)
            .testTag("xfiles_save_shared"),
    ) {
        if (share.saving) {
            CircularProgressIndicator(
                Modifier.padding(end = 12.dp).size(18.dp),
                color = LocalContentColor.current,
                strokeWidth = 2.dp,
            )
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                stringResource(if (writable) R.string.save_to_folder else R.string.cannot_write, folderName),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                share.entries?.singleOrNull()?.name
                    ?: share.content.count.let { pluralStringResource(R.plurals.item_count_plural, it, it) },
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}
