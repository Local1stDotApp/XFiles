package app.local1st.files.ui.dialogs

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.prefs.FolderSort
import app.local1st.files.core.prefs.SortBy

@StringRes
internal fun sortLabel(by: SortBy): Int = when (by) {
    SortBy.NAME -> R.string.sort_name
    SortBy.SIZE -> R.string.sort_size
    SortBy.DATE -> R.string.sort_date
    SortBy.TYPE -> R.string.sort_type
}

/** "Date · Descending", or only the first when nothing is reversed. */
@Composable
internal fun sortText(sort: FolderSort): String {
    val by = stringResource(sortLabel(sort.by))
    return if (sort.descending) "$by · ${stringResource(R.string.descending)}" else by
}

/**
 * The order of the one folder called [name]: [own], or null for [default], the one in Settings.
 * A choice holds at once, and the dialog stays open for the direction.
 */
@Composable
internal fun FolderSortDialog(
    name: String,
    own: FolderSort?,
    default: FolderSort,
    onChange: (FolderSort?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        // The dialog is a window of its own: the activity's setting does not reach it.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.sort_by)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(stringResource(R.string.sort_folder_note), Modifier.padding(bottom = 8.dp))
                Column(Modifier.selectableGroup()) {
                    SortChoice(
                        label = stringResource(R.string.sort_default, sortText(default)),
                        selected = own == null,
                        tag = "xfiles_sort_default",
                        onClick = { onChange(null) },
                    )
                    SortBy.entries.forEach { by ->
                        SortChoice(
                            label = stringResource(sortLabel(by)),
                            selected = own?.by == by,
                            tag = "xfiles_sort_${by.name.lowercase()}",
                            // Another tap on the chosen one must not undo the switch below.
                            onClick = { if (own?.by != by) onChange(FolderSort.startingWith(by)) },
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.small)
                        .toggleable(
                            value = (own ?: default).descending,
                            enabled = own != null,
                            role = Role.Switch,
                            onValueChange = { reversed -> own?.let { onChange(it.copy(descending = reversed)) } },
                        )
                        .heightIn(min = 48.dp)
                        .testTag("xfiles_sort_descending"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.descending),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (own != null) MaterialTheme.colorScheme.onSurface
                        else LocalContentColor.current.copy(alpha = 0.38f),
                    )
                    Switch(
                        checked = (own ?: default).descending,
                        onCheckedChange = null,
                        enabled = own != null,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("xfiles_sort_close")) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun SortChoice(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            label,
            Modifier.padding(start = 12.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
