package app.local1st.files.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import app.local1st.files.R

/**
 * Settings that belong together: [title], the [rows] on cards that touch, and what is worth saying
 * about them under it. The words of all three start on one line.
 */
@Composable
fun SettingsGroup(title: String, footer: String? = null, rows: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        SettingCards(rows)
        if (footer != null) SettingNote(footer)
    }
}

/** Rows on cards that touch: the first and last one's outer corners are round, between rows they stay small. */
@Composable
fun SettingCards(rows: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = rows,
    )
}

/** What is worth saying about a card, under it. */
@Composable
fun SettingNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
    )
}

/**
 * A row of a [SettingsGroup]: a name, a value or a note in smaller type under it, and [end].
 * As much space above the words as under them, however many lines they take. [modifier] carries
 * the tap, or nothing. [leading] stands before the words where a tinted [icon] won't do.
 */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    note: String? = null,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leading: (@Composable () -> Unit)? = null,
    end: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(modifier)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        leading?.invoke()
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(vertical = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // A switch is taller than a line of text; its own padding keeps the row at 56 dp.
        if (end != null) Box(Modifier.padding(vertical = 4.dp)) { end() }
    }
}

/** An icon button at the end of a [SettingRow]. The icon ends where the switches do, and the room to tap reaches past it. */
@Composable
fun SettingIconButton(label: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(Modifier.offset(x = 12.dp)) { TooltipIconButton(label, icon, modifier, onClick = onClick) }
}

/** A setting that is on or off. The whole row turns it. */
@Composable
fun SwitchSetting(title: String, checked: Boolean, note: String? = null, onCheckedChange: (Boolean) -> Unit) {
    SettingRow(title, Modifier.toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange), note) {
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A setting with a few values: the row says which one holds, and a tap lists them. */
@Composable
fun <T> ChoiceSetting(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    SettingRow(
        title,
        Modifier.clickable(role = Role.Button) { open = true },
        note = options.firstOrNull { it.first == selected }?.second,
    )
    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        // The dialog is a window of its own: the activity's setting does not reach it.
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(title) },
        text = {
            Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    RadioChoice(label, selected = value == selected) {
                        open = false
                        onSelect(value)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** One of several choices in a dialog. */
@Composable
internal fun RadioChoice(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp),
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
