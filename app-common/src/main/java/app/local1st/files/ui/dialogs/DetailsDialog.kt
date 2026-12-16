package app.local1st.files.ui.dialogs

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.local1st.files.R
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.FolderCount
import app.local1st.files.core.fs.FolderTotals
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.hasFolderSize
import app.local1st.files.core.fs.mayNeedNetwork
import app.local1st.files.core.fs.openEntry
import app.local1st.files.core.media.actualImageType
import app.local1st.files.core.util.Checksum
import app.local1st.files.core.util.ChecksumVerdict
import app.local1st.files.core.util.Checksums
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.TooltipIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Where an entry is and what it takes. A folder is counted, and a file read for its checksums,
 * only while this is open. [nameOf] is the name the tree shows for an id, if it has the row.
 */
@Composable
internal fun DetailsDialog(entry: XEntry, nameOf: (id: String) -> String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val volumeRoots = Graph.roots.mountedVolumes.collectAsState().value.map { it.path }
    val binName = stringResource(R.string.recycle_bin)
    val handedOver = entry.scheme == ContentResolver.SCHEME_CONTENT
    val giver by produceState<String?>(null, entry.id) {
        if (handedOver) value = withContext(Dispatchers.IO) { giverOf(context, entry) }
    }
    val location = if (handedOver) giver else remember(entry.id, volumeRoots) {
        detailLocationOf(entry, volumeRoots, binName, nameOf)
    }
    val folderSize = if (hasFolderSize(entry)) rememberFolderSize(entry) else null
    val media = rememberMediaInfo(entry)
    AlertDialog(
        onDismissRequest = onDismiss,
        // The name heads the text, styled as the title, so it scrolls with the details.
        // The title slot never shrinks: a long name there pushed Close off the dialog.
        text = {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    // The dialog is a window of its own: the activity's setting does not reach it.
                    .semantics { testTagsAsResourceId = true },
            ) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                if (location != null) DetailLine(R.string.location, location)
                // Another app may hand over a file without saying how long it is.
                if (!entry.isDir && entry.size >= 0L) DetailLine(R.string.size, Format.bytes(entry.size))
                if (folderSize != null) FolderSizeLines(folderSize)
                // A storage volume has no time of its own.
                if (entry.mtime > 0L) DetailLine(R.string.modified, Format.dateTime(entry.mtime))
                actualImageType(entry.mime, media?.image?.mime)?.let { DetailLine(R.string.file_type, it) }
                if (media != null) MediaLines(entry, media)
                if (folderSize?.paused == true) {
                    FilledTonalButton(
                        onClick = folderSize::goOn,
                        modifier = Modifier.padding(top = 16.dp).testTag("xfiles_keep_counting"),
                    ) { Text(stringResource(R.string.size_keep_counting)) }
                }
                if (entry.kind == EntryKind.FILE || entry.kind == EntryKind.ARCHIVE) FileChecksums(entry)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

/**
 * Where a file is that another app handed over: its path, which the media library tells, or the
 * name of the app, which is as much as there is to know of the others.
 */
private fun giverOf(context: Context, entry: XEntry): String? {
    val uri = entry.id.toUri()
    val path = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
    if (path?.startsWith('/') == true) return path
    return uri.authority?.let { context.packageManager.resolveContentProvider(it, 0) }
        ?.applicationInfo?.loadLabel(context.packageManager)?.toString()
}

/** The count of one folder's size while the dialog is open. */
@Stable
private class FolderSizeState(val count: FolderCount, toTheEnd: Boolean) {
    /** False stops the count after a round. */
    var toTheEnd by mutableStateOf(toTheEnd)
        private set

    /** Stays true while the app is away, and the count with it. */
    var counting by mutableStateOf(true)
    var finished by mutableStateOf(false)

    val paused: Boolean get() = !counting && !finished

    fun goOn() {
        toTheEnd = true
        counting = true
    }
}

/**
 * Counts [entry] from here on. On this device the count goes on to the end. Behind another app's
 * location every folder can be a request to a server, so there it stops after a round, as a
 * search does, and goes on only when asked to. Leaving the app stops it too; coming back goes on
 * with a round that was cut off.
 */
@Composable
private fun rememberFolderSize(entry: XEntry): FolderSizeState {
    val state = remember(entry.id) {
        FolderSizeState(FolderCount(Graph.fsRegistry, entry), toTheEnd = !entry.mayNeedNetwork())
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(state, state.toTheEnd, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!state.counting) return@repeatOnLifecycle
            state.finished = state.count.run(if (state.toTheEnd) Long.MAX_VALUE else COUNT_ROUND_NANOS)
            state.counting = false
        }
    }
    return state
}

/** The size of a folder and what is in it, running up while it is counted. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FolderSizeLines(state: FolderSizeState) {
    val totals by state.count.totals.collectAsState()
    if (state.finished && totals.nothingRead) {
        Text(stringResource(R.string.cannot_read_folder), color = MaterialTheme.colorScheme.error)
        return
    }
    // A moment at most: nothing is known of the folder yet, and 0 would say that it is empty.
    val started = state.finished || totals != FolderTotals()
    val atLeast = state.paused || (state.finished && totals.atLeast)
    Row(verticalAlignment = Alignment.CenterVertically) {
        DetailLine(
            if (atLeast) R.string.size_at_least else R.string.size,
            if (started) Format.bytes(totals.bytes) else "…",
            Modifier.testTag("xfiles_folder_size"),
        )
        if (state.counting) {
            Spacer(Modifier.width(8.dp))
            LoadingIndicator(Modifier.size(20.dp))
        }
    }
    Text(
        stringResource(
            R.string.folder_contents,
            if (started) Format.count(totals.files) else "…",
            if (started) Format.count(totals.folders) else "…",
        ),
        Modifier.testTag("xfiles_folder_contents"),
    )
    if (state.counting) return
    if (totals.unread > 0L) Text(stringResource(R.string.size_unread_folders, Format.count(totals.unread)))
    if (totals.unsized > 0L) Text(stringResource(R.string.size_unsized_files, Format.count(totals.unsized)))
}

/** As long as a round of a search, for the same reason. */
private const val COUNT_ROUND_NANOS = 10_000_000_000L

/**
 * A button for the checksums, which take reading the whole file, and then the checksums with a
 * field to compare one that was published.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FileChecksums(entry: XEntry) {
    val context = LocalContext.current
    var asked by remember(entry.id) { mutableStateOf(false) }
    var known by remember(entry.id) { mutableStateOf(emptyMap<Checksum, String>()) }
    var reading by remember(entry.id) { mutableStateOf(false) }
    var failure by remember(entry.id) { mutableStateOf<String?>(null) }
    var expected by remember(entry.id) { mutableStateOf("") }
    val read = remember(entry.id) { MutableStateFlow(0L) }
    val cannotRead = stringResource(R.string.cannot_read, entry.name)

    LaunchedEffect(entry.id, asked) {
        if (!asked) return@LaunchedEffect
        // One pass after another: a checksum pasted meanwhile does not start this one over.
        snapshotFlow { Checksums.STANDARD + Checksums.wanted(expected) - known.keys }.collect { missing ->
            if (missing.isEmpty()) return@collect
            read.value = 0L
            reading = true
            failure = null
            try {
                known = known + withContext(Dispatchers.IO) {
                    openEntry(context, entry).use { input ->
                        Checksums.of(input, missing) { read.value = it }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: cannotRead
                asked = false
            } finally {
                reading = false
            }
        }
    }

    if (!asked && known.isEmpty()) {
        FilledTonalButton(
            onClick = { asked = true },
            contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            modifier = Modifier.padding(top = 16.dp).testTag("xfiles_checksums"),
        ) {
            Icon(Icons.Outlined.Tag, contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.calculate_checksums))
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (entry.mayNeedNetwork() && entry.size >= 0L) {
            Text(
                stringResource(R.string.checksums_read_file, Format.bytes(entry.size)),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        return
    }

    Column(
        Modifier.padding(top = 16.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        known.forEach { (kind, hex) -> ChecksumRow(kind, hex) }
        if (reading) {
            val soFar by read.collectAsState()
            if (entry.size > 0L) {
                LinearWavyProgressIndicator(
                    progress = { (soFar.toDouble() / entry.size).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "${Format.bytes(soFar)} / ${Format.bytes(entry.size)}",
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        ExpectedChecksum(
            expected,
            onChange = {
                expected = it
                // Reads the file again if that failed, when this one needs it.
                asked = true
            },
            verdict = remember(expected, known) { Checksums.compare(expected, known) },
        )
    }
}

@Composable
private fun ChecksumRow(kind: Checksum, hex: String) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.copied)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(kind.label, style = MaterialTheme.typography.labelMedium)
            Text(
                hex,
                // 32 digits to a line on most phones: an MD5 on one, a SHA-256 on two.
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    letterSpacing = 0.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("xfiles_checksum_${kind.name}"),
            )
        }
        TooltipIconButton(stringResource(R.string.copy), Icons.Outlined.ContentCopy) {
            scope.launch { clipboard.setClipEntry(ClipData.newPlainText(kind.label, hex).toClipEntry()) }
            // Android 13 and later confirm a copy themselves.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/**
 * Takes the checksum a file should have and says whether it does. The clipboard is read only on
 * a tap: Android tells the user of every app that looks into it.
 */
@Composable
private fun ExpectedChecksum(expected: String, onChange: (String) -> Unit, verdict: ChecksumVerdict?) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val shown = verdict.takeIf { expected.isNotBlank() }
    OutlinedTextField(
        value = expected,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.expected_checksum)) },
        singleLine = true,
        isError = shown != null && shown !is ChecksumVerdict.Match,
        trailingIcon = {
            TooltipIconButton(stringResource(R.string.paste), Icons.Outlined.ContentPaste) {
                scope.launch {
                    // Not coerceToText: for a copied file that reads all of it, on this thread.
                    val text = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                    if (!text.isNullOrBlank()) onChange(text.toString().trim().take(MAX_PASTED_CHARS))
                }
            }
        },
        supportingText = shown?.let {
            {
                Text(
                    when (it) {
                        is ChecksumVerdict.Match -> stringResource(R.string.checksum_matches, it.checksum.label)
                        ChecksumVerdict.Mismatch -> stringResource(R.string.checksum_mismatch)
                        ChecksumVerdict.NotAChecksum -> stringResource(R.string.not_a_checksum)
                    },
                    color = if (it is ChecksumVerdict.Match) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .testTag("xfiles_checksum_verdict")
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("xfiles_expected_checksum"),
    )
}

/** Room for a page of checksums; a whole book on the clipboard would only slow the field down. */
private const val MAX_PASTED_CHARS = 10_000
