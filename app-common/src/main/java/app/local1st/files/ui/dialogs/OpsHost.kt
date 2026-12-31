package app.local1st.files.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.ops.BackgroundJobs
import app.local1st.files.core.ops.Conflict
import app.local1st.files.core.ops.ConflictChoice
import app.local1st.files.core.ops.ConflictResolution
import app.local1st.files.core.ops.OpState
import app.local1st.files.core.ops.RunningOp
import app.local1st.files.di.Graph
import app.local1st.files.ui.browser.paneHeaderHeight
import app.local1st.files.ui.components.TooltipIconButton
import kotlinx.coroutines.delay

/**
 * How far below a pane's header the cards of running operations reach. The panes' lists leave that
 * much room above row 0, or the cards would cover the first rows with no way to scroll them clear.
 */
object OpsRoom {
    /** As last laid out; the cards of an operation that goes on behind another page still count. */
    var px by mutableIntStateOf(0)

    /** For a list on its way in: operations may have ended behind the page before it. */
    fun atStart(): Int =
        if (Graph.opEngine.active.value.isEmpty() && BackgroundJobs.active.value.isEmpty()) 0 else px
}

/** Floating progress chip / cards for running file operations. [OpsConflicts] has their questions. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OpsHost() {
    val ops by Graph.opEngine.active.collectAsState()
    val jobs by BackgroundJobs.active.collectAsState()
    var expanded by remember { mutableStateOf(false) }
    val conflictPresent = ConflictPresent(ops)
    LaunchedEffect(conflictPresent) {
        if (conflictPresent) expanded = true
    }

    if (ops.isEmpty() && jobs.isEmpty()) {
        SideEffect { OpsRoom.px = 0 }
        return
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = paneHeaderHeight(), bottom = 88.dp)
            .onSizeChanged { OpsRoom.px = it.height }
            // The same gap below the pane header's pills and above row 0 as between the cards.
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (!expanded && !conflictPresent) {
            CollapsedChip(ops = ops, jobCount = jobs.size, onExpand = { expanded = true })
            return
        }

        jobs.forEach { job ->
            key(job.id) {
                val progress by job.progress.collectAsState()
                val elapsedSeconds by produceState(0L, progress.startedAtRealtimeMillis) {
                    while (true) {
                        value = (android.os.SystemClock.elapsedRealtime() -
                            progress.startedAtRealtimeMillis).coerceAtLeast(0L) / 1_000L
                        delay(1_000L)
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(progress.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${progress.message}  ${elapsedSeconds / 60}:${(elapsedSeconds % 60).toString().padStart(2, '0')}",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TooltipIconButton("Hide", Icons.Outlined.ExpandLess, onClick = { expanded = false })
                            TooltipIconButton(
                                stringResource(R.string.cancel_operation),
                                Icons.Outlined.Close,
                                onClick = { job.cancel() },
                            )
                        }
                        if (progress.indeterminate) {
                            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            LinearWavyProgressIndicator(
                                progress = { progress.fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        ops.forEach { op ->
            key(op.id) {
                val progress by op.progress.collectAsState()
                val finished = progress.state == OpState.DONE || progress.state == OpState.CANCELLED
                if (!finished) {
                    Card(Modifier.fillMaxWidth().testTag("ops-tray")) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(progress.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        progress.currentItem,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TooltipIconButton("Hide", Icons.Outlined.ExpandLess, onClick = { expanded = false })
                                TooltipIconButton(
                                    stringResource(R.string.cancel_operation),
                                    Icons.Outlined.Close,
                                    onClick = { op.cancel() },
                                )
                            }
                            if (progress.state == OpState.SCANNING) {
                                LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                            } else {
                                LinearWavyProgressIndicator(
                                    progress = { progress.fraction },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Asks about a name that is taken, for an operation that waits for the answer. Over every screen:
 * Undo in the image viewer can run into one too, and would otherwise wait unseen.
 */
@Composable
fun OpsConflicts() {
    val ops by Graph.opEngine.active.collectAsState()
    ops.forEach { op ->
        key(op.id) {
            val conflict by op.pendingConflict.collectAsState()
            conflict?.let { ConflictDialog(op, it) }
        }
    }
}

@Composable
private fun ConflictDialog(op: RunningOp, conflict: Conflict) {
    var applyToAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.name_conflict)) },
        text = {
            // A long name can push "Apply to all" out of the dialog.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.already_exists, conflict.existingName))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Text(stringResource(R.string.apply_to_all))
                }
            }
        },
        confirmButton = {
            // Wraps where a large font or a long translation makes the three wider
            // than the dialog. A Row squeezed the last button into a column of letters.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = {
                    op.resolveConflict(ConflictResolution(ConflictChoice.SKIP, applyToAll))
                }) { Text(stringResource(R.string.skip)) }
                TextButton(onClick = {
                    op.resolveConflict(ConflictResolution(ConflictChoice.RENAME, applyToAll))
                }) { Text(stringResource(R.string.keep_both)) }
                Button(onClick = {
                    op.resolveConflict(ConflictResolution(ConflictChoice.OVERWRITE, applyToAll))
                }) { Text(stringResource(R.string.overwrite)) }
            }
        },
    )
}

@Composable
private fun ConflictPresent(ops: List<RunningOp>): Boolean {
    var any = false
    ops.forEach { op ->
        val conflict by op.pendingConflict.collectAsState()
        if (conflict != null) any = true
    }
    return any
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CollapsedChip(
    ops: List<RunningOp>,
    jobCount: Int,
    onExpand: () -> Unit,
) {
    val first = ops.firstOrNull()
    val progress = first?.let { op ->
        val value by op.progress.collectAsState()
        value
    }
    val count = ops.size + jobCount
    val title = when {
        count > 1 -> "$count tasks"
        progress != null -> progress.title
        else -> "Working…"
    }
    val fraction = progress?.fraction ?: 0f
    Card(
        Modifier
            .fillMaxWidth()
            .testTag("ops-chip")
            .clickable(onClick = onExpand),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                LinearWavyProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TooltipIconButton("Show transfer", Icons.Outlined.ExpandMore, onClick = onExpand)
        }
    }
}
