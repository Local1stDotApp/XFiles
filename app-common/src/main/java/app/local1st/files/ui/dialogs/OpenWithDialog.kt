package app.local1st.files.ui.dialogs

import android.content.ComponentName
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.thumb.AppIcon
import app.local1st.files.core.util.OtherApp
import app.local1st.files.core.util.OtherApps
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.TooltipIconButton
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The apps that open [entry], XFiles first where it shows such files. A tap opens it there and
 * then; the box under the list keeps the choice for all files with its extension. [onChoose] gets
 * null for XFiles.
 */
@Composable
internal fun OpenWithDialog(
    entry: XEntry,
    apps: List<OtherApp>,
    onChoose: (app: OtherApp?, always: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val extension = OtherApps.extensionOf(entry)
    val choices by Graph.openWith.collectAsState()
    val current = choices[extension]?.let(ComponentName::unflattenFromString)
    val withXFiles = OtherApps.xfilesShows(entry)
    var always by rememberSaveable { mutableStateOf(false) }
    // With the box always in view, half of a split screen would have no room left for the apps.
    val low = LocalWindowInfo.current.containerDpSize.height < 400.dp
    AlertDialog(
        onDismissRequest = onDismiss,
        // The dialog is a window of its own: the activity's setting does not reach it.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = {
            Text(stringResource(R.string.open_file, entry.name), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        },
        text = {
            Column(if (low) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
                Column(if (low) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (withXFiles) {
                        AppChoice(
                            LocalContext.current.packageName,
                            stringResource(R.string.app_name),
                            isCurrent = extension != null && current == null,
                            modifier = Modifier.testTag("xfiles_open_with_xfiles"),
                        ) { onChoose(null, always) }
                    }
                    apps.forEach { app ->
                        AppChoice(app.component.packageName, app.name, app.detail, isCurrent = app.component == current) {
                            onChoose(app, always)
                        }
                    }
                }
                if (extension != null) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .toggleable(always, role = Role.Checkbox) { always = it }
                            .heightIn(min = 48.dp)
                            .testTag("xfiles_open_with_always"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = always, onCheckedChange = null, modifier = Modifier.padding(horizontal = 8.dp))
                        Text(
                            stringResource(R.string.always_open_with, extension),
                            Modifier.padding(start = 8.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** What is opened in another app at a tap, by extension, each with a button to forget it. */
@Composable
internal fun RememberedAppsDialog(choices: Map<String, String>, onForget: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(choices.isEmpty()) { if (choices.isEmpty()) onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.remembered_apps)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.toSortedMap().forEach { (extension, app) ->
                    val packageName = app.substringBefore('/')
                    val name by produceState(packageName, app) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                val packages = context.packageManager
                                packages.getApplicationInfo(packageName, 0).loadLabel(packages).toString()
                            }.getOrDefault(packageName)
                        }
                    }
                    AppRow(packageName, ".$extension", name) {
                        TooltipIconButton(
                            stringResource(R.string.forget_app, extension),
                            Icons.Outlined.Close,
                        ) { onForget(extension) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun AppChoice(
    packageName: String,
    title: String,
    detail: String? = null,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) = AppRow(
    packageName,
    title,
    detail,
    modifier
        .clip(MaterialTheme.shapes.small)
        .clickable(role = Role.Button, onClick = onClick)
        .semantics { selected = isCurrent },
) {
    if (isCurrent) Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun AppRow(
    packageName: String,
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    end: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AsyncImage(AppIcon(packageName), contentDescription = null, modifier = Modifier.size(40.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium)
        }
        end()
    }
}
