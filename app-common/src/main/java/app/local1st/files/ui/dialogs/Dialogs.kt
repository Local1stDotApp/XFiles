package app.local1st.files.ui.dialogs

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Launch
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsApplications
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ToggleOff
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFold
import androidx.compose.ui.util.fastForEach
import app.local1st.files.R
import app.local1st.files.core.fs.DeleteDisposition
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.TrashPaths
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.addLocationGuideUrl
import app.local1st.files.core.ops.canMoveSource
import app.local1st.files.core.prefs.FolderSort
import app.local1st.files.core.util.AppComponents
import app.local1st.files.core.util.ComponentType
import app.local1st.files.core.util.FileTypes
import app.local1st.files.core.util.IntentUtils
import app.local1st.files.di.Graph
import app.local1st.files.ui.browser.SortSpec
import app.local1st.files.ui.main.MainViewModel
import app.local1st.files.ui.main.isFileOperationDestination
import app.local1st.files.ui.viewer.ViewerPlace
import app.local1st.files.ui.window.FileWindowTarget
import app.local1st.files.ui.window.NewWindowIcon
import app.local1st.files.ui.window.fileWindowKind
import app.local1st.files.ui.window.rememberFileWindowOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Renders the dialog requested via [MainViewModel.dialog].
 * (Baseline implementation; visual polish iterates here.)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainDialogs(vm: MainViewModel) {
    val request by vm.dialog.collectAsState()
    val dismiss = { vm.dialog.value = null }

    when (val req = request) {
        null -> Unit

        is DialogRequest.ConfirmDelete -> {
            val named = if (req.mode == DeleteDisposition.MIXED) {
                req.entries.filter { it.id in req.trashableIds }
            } else {
                req.entries
            }
            val names = named.take(3).joinToString(", ") { it.name }
            val extra = if (named.size > 3) stringResource(R.string.and_more, named.size - 3) else ""
            val title = if (req.mode == DeleteDisposition.TRASH) R.string.recycle_bin else R.string.delete
            val message = when (req.mode) {
                DeleteDisposition.TRASH ->
                    stringResource(R.string.move_to_recycle_bin_confirmation, names, extra)
                DeleteDisposition.PERMANENT ->
                    stringResource(R.string.delete_confirmation, names, extra)
                // Only the trashable names. The rest of the sentence covers permanent deletion.
                DeleteDisposition.MIXED ->
                    stringResource(R.string.mixed_delete_confirmation, names, extra)
            }
            val confirm = if (req.mode == DeleteDisposition.TRASH) R.string.move else R.string.delete
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(title)) },
                // Three long names can outgrow the dialog.
                text = { Text(message, Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    // Where the three are wider than the dialog, which they are in English on
                    // a phone, the permanent delete takes a line of its own and the other two
                    // stay together.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        // Only where the bin was the plan: the other two already delete for good.
                        if (req.mode == DeleteDisposition.TRASH) {
                            TextButton(
                                onClick = { vm.performDelete(req.entries, req.mode, permanent = true) },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                modifier = Modifier.testTag("xfiles_delete_permanently"),
                            ) { Text(stringResource(R.string.delete_permanently)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
                            Button(
                                onClick = { vm.performDelete(req.entries, req.mode, req.trashableIds) },
                                modifier = Modifier.testTag("xfiles_delete_confirm"),
                            ) {
                                Text(stringResource(confirm))
                            }
                        }
                    }
                },
            )
        }

        is DialogRequest.NewBin -> {
            val bin = req.bin
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.new_bin_title)) },
                text = {
                    Text(
                        stringResource(R.string.new_bin_message_local, bin.folder),
                        Modifier.verticalScroll(rememberScrollState()).testTag("xfiles_new_bin_message"),
                    )
                },
                confirmButton = {
                    Button(onClick = { vm.useNewBin(req) }, modifier = Modifier.testTag("xfiles_new_bin_use")) {
                        Text(stringResource(R.string.use_recycle_bin))
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = dismiss, modifier = Modifier.testTag("xfiles_new_bin_cancel")) {
                            Text(stringResource(R.string.cancel))
                        }
                        // Keep nothing: the whole delete is permanent, and no bin folder is made.
                        TextButton(
                            onClick = { vm.performDelete(req.entries, DeleteDisposition.PERMANENT, permanent = true) },
                            modifier = Modifier.testTag("xfiles_new_bin_delete_permanently"),
                        ) {
                            Text(stringResource(R.string.delete_permanently), color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        }

        is DialogRequest.ConfirmEmptyTrash -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.empty_recycle_bin)) },
            text = { Text(stringResource(R.string.empty_recycle_bin_confirmation)) },
            confirmButton = {
                Button(onClick = { vm.performEmptyTrash() }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        )

        is DialogRequest.Rename -> NameDialog(
            title = stringResource(R.string.rename),
            initial = req.entry.name,
            confirmLabel = stringResource(R.string.rename),
            onDismiss = dismiss,
            onConfirm = { vm.performRename(req.entry, it) },
        )

        is DialogRequest.NewFolder -> NameDialog(
            title = stringResource(R.string.new_folder),
            initial = "",
            confirmLabel = stringResource(R.string.create),
            onDismiss = dismiss,
            onConfirm = { vm.performNewFolder(req.parent, it) },
        )

        is DialogRequest.NewTextFile -> NameDialog(
            title = stringResource(R.string.new_text_file),
            initial = stringResource(R.string.default_text_file_name),
            confirmLabel = stringResource(R.string.create),
            selectStem = true,
            onDismiss = dismiss,
            onConfirm = { vm.performNewTextFile(req.parent, it) },
        )

        is DialogRequest.Details -> DetailsDialog(
            req.entry,
            nameOf = { vm.activeCtrl.findEntry(it)?.name },
            onDismiss = dismiss,
        )

        is DialogRequest.OpenWith -> OpenWithDialog(
            req.entry,
            req.apps,
            onChoose = { app, always -> dismiss(); vm.openIn(app, req, always) },
            onDismiss = dismiss,
        )

        is DialogRequest.FolderSort -> {
            val pane = vm.activeCtrl
            // Null only before the first read of the settings, long before a menu can open.
            val sort = pane.sortSpec.collectAsState().value ?: SortSpec()
            FolderSortDialog(
                name = req.folder.name,
                own = sort.folders[req.folder.id],
                default = FolderSort(sort.by, sort.descending),
                onChange = { pane.setFolderSort(req.folder, it) },
                onDismiss = dismiss,
            )
        }

        is DialogRequest.EntryMenu -> if (req.anchor != null) {
            EntryMenuPopup(vm, req, req.anchor, dismiss)
        } else {
            val sheetState = rememberModalBottomSheetState()
            ModalBottomSheet(
                onDismissRequest = dismiss,
                sheetState = sheetState,
                // Keep the sheet below the status bar. Under it, Material3 pads the content by the
                // part of the status bar the sheet covers, so a menu within that much of the
                // screen's height grows while it is dragged up. AnchoredDraggableState then reports
                // a running animation for good, and the sheet takes every touch as the start of a
                // drag: no row can be tapped.
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
            ) {
                Box(Modifier.wheelMovesSheet(sheetState)) {
                    EntryMenuContent(vm, req, dismiss)
                }
            }
        }

        is DialogRequest.LocationGuide -> LocationGuideDialog(
            onContinue = { vm.finishLocationGuide(continueToPicker = true, dontRemind = it) },
            onDismiss = { vm.finishLocationGuide(continueToPicker = false, dontRemind = it) },
        )

        is DialogRequest.AppDataGrant -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(req.folder.label) },
            text = { Text(stringResource(R.string.app_data_grant_body)) },
            confirmButton = {
                Button(onClick = {
                    dismiss()
                    vm.pickAppData(req.folder)
                }) {
                    Text(stringResource(R.string.welcome_continue))
                }
            },
            dismissButton = {
                TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) }
            },
        )

        is DialogRequest.DestinationGuide -> {
            val guideRoots = Graph.roots.mountedVolumes.collectAsState().value.map { it.path }
            val folderPath = paneLocationPath(
                req.destDir,
                null,
                guideRoots,
                stringResource(R.string.recycle_bin),
            )
            DestinationGuideDialog(
                // What the other pane's chip shows.
                folderName = req.destDir.name.ifBlank { folderPath },
                folderPath = folderPath,
                confirmLabel = stringResource(
                    when (val op = req.op) {
                        is OtherPaneOp.Transfer -> if (op.move) R.string.move else R.string.copy
                        is OtherPaneOp.Compress -> R.string.compress
                        is OtherPaneOp.Extract -> R.string.extract
                    },
                ),
                onContinue = { vm.finishDestinationGuide(req, proceed = true, dontRemind = it) },
                onDismiss = { vm.finishDestinationGuide(req, proceed = false, dontRemind = it) },
            )
        }
    }
}

/** The menu at the pointer, or beside the row that was pressed. */
@Composable
private fun EntryMenuPopup(
    vm: MainViewModel,
    req: DialogRequest.EntryMenu,
    anchor: MenuAnchor,
    dismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val window = LocalWindowInfo.current.containerSize
    val safe = WindowInsets.safeDrawing
    val area = with(density) {
        val margin = 8.dp.roundToPx()
        IntRect(
            left = safe.getLeft(this, direction) + margin,
            top = safe.getTop(this) + margin,
            right = window.width - safe.getRight(this, direction) - margin,
            bottom = window.height - safe.getBottom(this) - margin,
        )
    }
    val gap = with(density) { 32.dp.roundToPx() }
    DropdownMenuPopup(
        expanded = true,
        onDismissRequest = dismiss,
        popupPositionProvider = remember(anchor, area, gap) { MenuPosition(anchor, area, gap) },
        modifier = Modifier
            .width(PopupMenuWidth)
            .heightIn(max = with(density) { area.height.coerceAtLeast(0).toDp() })
            .verticalScroll(rememberScrollState())
            // The popup is a window of its own: the activity's setting does not reach it.
            .semantics { testTagsAsResourceId = true }
            .testTag("xfiles_menu_popup"),
    ) {
        EntryMenuContent(vm, req, dismiss)
    }
}

/** Room for the five tiles at about the size they have in the sheet on a phone. */
private val PopupMenuWidth = 336.dp

/**
 * Lets the mouse wheel move the sheet as a touch drag does.
 *
 * Compose drops a wheel event when the content under the pointer has nothing to scroll in that
 * direction, without offering it to nested scrolling. A menu that fits the full-height sheet has
 * nothing to scroll, yet in the half-open sheet its lower rows are below the window's edge: the
 * wheel reached neither the menu nor the sheet. A menu taller than the sheet scrolls by the wheel
 * on its own and arrives here consumed.
 *
 * Down opens a half-open sheet at the first notch: showing more costs nothing. Up is handed to the
 * sheet as the scroll a drag would be, a short way per notch, and settled by the sheet once the
 * wheel rests: a notch or two springs back, and it takes a deliberate turn to fold the sheet or
 * close it. A whole stage per notch would close the menu at a touch of the wheel.
 *
 * Goes on the sheet's content: on the sheet's own modifier it received no pointer events at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Modifier.wheelMovesSheet(sheetState: SheetState): Modifier {
    val dispatcher = remember { NestedScrollDispatcher() }
    return nestedScroll(NoNestedScroll, dispatcher).pointerInput(sheetState) {
        val stepPx = WHEEL_SHEET_STEP.toPx()
        coroutineScope {
            // Waiting for the wheel to rest, then the sheet's own settle to an anchor.
            var settle: Job? = null
            var settling = false
            awaitPointerEventScope {
                while (true) {
                    // Main pass, after the content: an event it scrolled by arrives consumed.
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    if (event.changes.fastAny { it.isConsumed }) continue
                    val dy = event.changes.fastFold(0f) { sum, change -> sum + change.scrollDelta.y }
                    if (dy == 0f) continue
                    event.changes.fastForEach { it.consume() }
                    if (settling) continue
                    val atRest = settle == null
                    if (dy > 0f && atRest && sheetState.currentValue == SheetValue.PartiallyExpanded) {
                        if (sheetState.targetValue == SheetValue.PartiallyExpanded) {
                            launch { sheetState.expand() }
                        }
                        continue
                    }
                    // The sheet takes an upward scroll before the content and a downward one after
                    // it, as it does for a drag on a scrolling menu.
                    val available = Offset(0f, -dy * stepPx)
                    val before = dispatcher.dispatchPreScroll(available, NestedScrollSource.UserInput)
                    val after = dispatcher.dispatchPostScroll(
                        consumed = Offset.Zero,
                        available = available - before,
                        source = NestedScrollSource.UserInput,
                    )
                    if (atRest && before == Offset.Zero && after == Offset.Zero) continue
                    // A token speed, for its direction: at rest the sheet settles on the nearest
                    // anchor, and its two open ones can be a notch apart; moving, it lets go of
                    // the anchor behind only past its threshold, as for a slow drag.
                    val drift = Velocity(0f, if (dy < 0f) 1f else -1f)
                    settle?.cancel()
                    settle = launch {
                        delay(WHEEL_REST_MILLIS)
                        settling = true
                        try {
                            dispatcher.dispatchPostFling(Velocity.Zero, drift)
                        } finally {
                            settling = false
                            settle = null
                        }
                    }
                }
            }
        }
    }
}

private object NoNestedScroll : NestedScrollConnection

/** How far one wheel notch carries the sheet; the sheet lets go of an anchor past 56 dp. */
private val WHEEL_SHEET_STEP = 24.dp

/** A wheel quiet for this long has come to rest. */
private const val WHEEL_REST_MILLIS = 150L

@Composable
fun LocationGuideDialog(
    onContinue: (dontRemind: Boolean) -> Unit,
    onDismiss: (dontRemind: Boolean) -> Unit,
) {
    var dontRemind by remember { mutableStateOf(true) }
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { onDismiss(dontRemind) },
        title = { Text(stringResource(R.string.location_guide_title)) },
        text = {
            Column {
                Text(stringResource(R.string.location_guide_body))
                TextButton(
                    onClick = { IntentUtils.openUrl(context, addLocationGuideUrl(context)) },
                    modifier = Modifier.padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.location_guide_open))
                }
                DontRemindRow(dontRemind, onChange = { dontRemind = it })
            }
        },
        confirmButton = {
            Button(onClick = { onContinue(dontRemind) }) {
                Text(stringResource(R.string.location_guide_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss(dontRemind) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Before the first Copy, Move, Compress or Extract: they put files in the folder open in the
 * other pane, which on a phone is out of sight. The box starts ticked, as in the location
 * guide, so either button ends the guide for good unless the user unticks it.
 */
@Composable
private fun DestinationGuideDialog(
    folderName: String,
    folderPath: String,
    confirmLabel: String,
    onContinue: (dontRemind: Boolean) -> Unit,
    onDismiss: (dontRemind: Boolean) -> Unit,
) {
    var dontRemind by remember { mutableStateOf(true) }
    // MainScreen's breakpoint: below it the panes are pages, and the other one is off screen.
    val onePaneAtATime = LocalConfiguration.current.screenWidthDp < 700
    AlertDialog(
        onDismissRequest = { onDismiss(dontRemind) },
        title = { Text(stringResource(R.string.destination_guide_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.destination_guide_body))
                Text(
                    folderPath,
                    // Its own direction, or a right-to-left locale moves the leading slash.
                    style = MaterialTheme.typography.titleSmall.copy(textDirection = TextDirection.Content),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Text(stringResource(R.string.destination_guide_other_folder))
                if (onePaneAtATime) {
                    Text(
                        stringResource(R.string.destination_guide_reach, folderName),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                DontRemindRow(dontRemind, onChange = { dontRemind = it })
            }
        },
        confirmButton = {
            Button(onClick = { onContinue(dontRemind) }) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss(dontRemind) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/** The one-time guides' "Don't remind me next time" box, as a row the whole width can toggle. */
@Composable
private fun DontRemindRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 20.dp)
            .fillMaxWidth()
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onChange,
            ),
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.padding(end = 8.dp),
        )
        Text(stringResource(R.string.dont_remind_next_time))
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    selectStem: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initial, selectStem) {
        val cursor = if (selectStem) initial.substringBeforeLast('.', initial).length else initial.length
        mutableStateOf(
            TextFieldValue(
                text = initial,
                selection = if (selectStem) TextRange(0, cursor) else TextRange(cursor),
            ),
        )
    }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(selectStem) {
        if (selectStem) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        // A title can name a folder. Uncapped, a long name pushes the field and buttons out.
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                modifier = Modifier.focusRequester(focusRequester).fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                enabled = value.text.isNotBlank() &&
                    !value.text.contains('/') && !value.text.contains('\\'),
                onClick = { onConfirm(value.text.trim()) },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** One menu action. The menu shows it as a tile or as a row of a group. */
private class MenuAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
    /** Shown under the action while it can be used, where [disabledReason] goes when it cannot. */
    val note: MenuNote? = null,
    val testTag: String? = null,
    val onClick: () -> Unit,
) {
    /** What goes under it now: the note, or why it is off. */
    val line: MenuNote? get() = if (enabled) note else disabledReason?.let { MenuNote(it) }
}

/**
 * A line under an action. One that names a folder keeps the words around it in [before] and
 * [after], so only [path] is cut, in the middle, when the line is too narrow: its start still
 * says which storage, and its end which folder.
 */
private data class MenuNote(val before: String, val path: String? = null, val after: String = "")

/** [sentence], whose %1$s is [path], split around the path. */
@Composable
private fun folderNote(@StringRes sentence: Int, path: String): MenuNote {
    val marked = stringResource(sentence, PATH_MARK)
    return MenuNote(
        before = marked.substringBefore(PATH_MARK),
        path = path,
        after = marked.substringAfter(PATH_MARK, missingDelimiterValue = ""),
    )
}

/** Holds the path's place while a translation is split around it. No translation has one. */
private const val PATH_MARK = "\uE000"

/** [note] in the current text style. One that names a folder keeps to one line. */
@Composable
private fun MenuNoteLine(note: MenuNote) {
    val path = note.path
    if (path == null) {
        Text(note.before)
        return
    }
    // One sentence, with the whole path, for a screen reader.
    Row(Modifier.semantics(mergeDescendants = true) {}) {
        Text(note.before, Modifier.alignByBaseline(), maxLines = 1, softWrap = false)
        Text(
            path,
            Modifier.alignByBaseline().weight(1f, fill = false),
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            // Its own direction: in a right-to-left sentence, a path's leading slash otherwise
            // goes to its far end.
            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
        )
        if (note.after.isNotEmpty()) {
            Text(note.after, Modifier.alignByBaseline(), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun EntryMenuContent(
    vm: MainViewModel,
    req: DialogRequest.EntryMenu,
    dismiss: () -> Unit,
) {
    val entry = req.entry
    val context = Graph.appContext
    val clipboard = LocalClipboardManager.current
    val mountedNow = Graph.roots.mountedVolumes.collectAsState().value
    val volumeRoots = mountedNow.map { it.path }
    val otherPaneDestination = vm.otherPaneDestination()
    val canUseOtherPane = isFileOperationDestination(otherPaneDestination, volumeRoots)
    val unavailableDestinationReason = stringResource(
        R.string.cannot_write,
        otherPaneDestination?.name ?: stringResource(R.string.this_device),
    )
    val requiresLocalFile = stringResource(R.string.requires_local_file)
    // The tiles only say Copy and Move, and on a phone the other pane is out of sight. The whole
    // path, as the destination guide shows it: two folders can share a name.
    val destinationPath = paneLocationPath(
        otherPaneDestination,
        null,
        volumeRoots,
        stringResource(R.string.recycle_bin),
    )
    val copyNote = folderNote(R.string.copy_goes_to, destinationPath)
    val copyAndMoveNote = folderNote(R.string.copy_and_move_go_to, destinationPath)

    val openWindow = rememberFileWindowOpener()
    val windowKind = remember(entry) { entry?.let(::fileWindowKind) }

    // Null before the first read of the settings.
    val ownSort = entry?.let { vm.activeCtrl.sortSpec.collectAsState().value?.folders?.get(it.id) }
    val ownSortNote = ownSort?.let { MenuNote(sortText(it)) }
    val sortBy = stringResource(R.string.sort_by)
    fun sortAction(folder: XEntry) = MenuAction(
        label = sortBy,
        icon = Icons.AutoMirrored.Outlined.Sort,
        note = ownSortNote,
        testTag = "xfiles_sort_by",
    ) {
        // Replaces this menu. A dismiss after it would close the new dialog at once.
        vm.dialog.value = DialogRequest.FolderSort(folder)
    }

    // The everyday actions sit in a row of tiles; the rest are grouped rows below them.
    val tiles = mutableListOf<MenuAction>()
    val groups = mutableListOf<List<MenuAction>>()

    if (entry?.kind == EntryKind.APP_COMPONENT) {
        val parsed = AppComponents.parseId(entry.id)
        // Non-null = the component's current enabled state, and we can actually flip it
        // (own package, or working root). Resolved off the main thread: the root probe
        // and PackageManager lookups both block.
        val toggleEnabled by produceState<Boolean?>(null, entry.id) {
            value = withContext(Dispatchers.IO) {
                parsed?.takeIf { AppComponents.canToggle(context, it.packageName) }
                    ?.let { AppComponents.isEnabled(context, it) }
            }
        }
        groups.add(buildList {
            if (parsed?.type == ComponentType.ACTIVITY) {
                add(MenuAction(stringResource(R.string.launch), Icons.AutoMirrored.Outlined.Launch) {
                    vm.launchComponent(entry); dismiss()
                })
                add(
                    MenuAction(stringResource(R.string.create_shortcut), Icons.AutoMirrored.Outlined.AddToHomeScreen) {
                        vm.createComponentShortcut(entry); dismiss()
                    },
                )
            }
            toggleEnabled?.let { enabled ->
                add(
                    MenuAction(
                        stringResource(if (enabled) R.string.disable else R.string.enable),
                        if (enabled) Icons.Outlined.ToggleOff else Icons.Outlined.ToggleOn,
                    ) {
                        vm.setComponentEnabled(entry, !enabled)
                        dismiss()
                    },
                )
            }
        })
        groups.add(buildList {
            add(MenuAction(stringResource(R.string.copy_class_name), Icons.Outlined.ContentCopy) {
                clipboard.setText(AnnotatedString(parsed?.className ?: entry.name))
                dismiss()
            })
            parsed?.let { p ->
                add(MenuAction(stringResource(R.string.app_details), Icons.Outlined.Info) {
                    vm.showAppDetails(p.packageName); dismiss()
                })
            }
        })
    } else if (entry?.kind == EntryKind.APP) {
        tiles += MenuAction(stringResource(R.string.launch), Icons.AutoMirrored.Outlined.Launch) {
            IntentUtils.launchApp(context, entry.path); dismiss()
        }
        if (entry.localPath != null) {
            tiles += MenuAction(
                label = stringResource(R.string.copy),
                icon = Icons.Outlined.ContentCopy,
                enabled = canUseOtherPane,
                disabledReason = unavailableDestinationReason,
                note = copyNote,
            ) {
                // Dismiss first: the copy may open the destination guide, which a dismiss after
                // it would close at once.
                dismiss()
                vm.copySelection(move = false, sources = listOf(entry))
            }
        }
        tiles += MenuAction(stringResource(R.string.uninstall), Icons.Outlined.Delete) {
            IntentUtils.uninstall(context, entry.path); dismiss()
        }
        groups.add(listOf(
            MenuAction(stringResource(R.string.open_as_zip), Icons.Outlined.FolderZip) {
                vm.openAppAsZip(entry); dismiss()
            },
            MenuAction(stringResource(R.string.details), Icons.Outlined.Info) {
                vm.showAppDetails(entry.path); dismiss()
            },
            MenuAction(stringResource(R.string.system_info), Icons.Outlined.SettingsApplications) {
                IntentUtils.appInfo(context, entry.path); dismiss()
            },
        ))
    } else if (entry?.kind == EntryKind.RECYCLE_BIN) {
        groups.add(listOf(
            sortAction(entry),
            MenuAction(stringResource(R.string.empty_recycle_bin), Icons.Outlined.DeleteSweep) {
                vm.requestEmptyTrash()
            },
        ))
    } else if (entry != null) {
        val entryPath = entry.localPath ?: entry.path
        val binSymlink = entry.scheme == XId.SCHEME_FILE &&
            (TrashPaths.isVolumeBinSymlink(entryPath, volumeRoots) ||
                TrashPaths.crossesVolumeBin(entryPath, volumeRoots))
        val topLevelTrash = entry.scheme == XId.SCHEME_FILE &&
            TrashPaths.isRestorableBinItem(entryPath, volumeRoots)
        val underTrash = entry.scheme == XId.SCHEME_FILE &&
            TrashPaths.isInsideVolumeBin(entryPath, volumeRoots)
        val hasLocalFile = entry.localPath != null
        // FileProvider follows a bin symlink and would hand the live target to another app.
        val canHandoff = !binSymlink && (hasLocalFile || entry.scheme == XId.SCHEME_SAF)
        // A volume or `/` root is writable, but deleting it empties the whole storage.
        // Move deletes the source, so it, Rename and Delete only take writable files and folders:
        // a location or volume root refuses the delete after the copy has already landed.
        val canChange = canMoveSource(entry)

        if (topLevelTrash) {
            tiles += MenuAction(stringResource(R.string.restore), Icons.Outlined.RestoreFromTrash) {
                vm.restore(listOf(entry))
                dismiss()
            }
        }
        // Copy and Move always go to the other pane's folder, as in the toolbar. One note under
        // the tiles names that folder for both. Dismiss first: either may open the destination
        // guide, which a dismiss after it would close at once.
        val transferNote = if (canChange) copyAndMoveNote else copyNote
        tiles += MenuAction(
            label = stringResource(R.string.copy),
            icon = Icons.Outlined.ContentCopy,
            enabled = canUseOtherPane,
            disabledReason = unavailableDestinationReason,
            note = transferNote,
        ) {
            dismiss()
            vm.copySelection(move = false, sources = listOf(entry))
        }
        if (canChange) {
            tiles += MenuAction(
                label = stringResource(R.string.move),
                icon = Icons.AutoMirrored.Outlined.DriveFileMove,
                enabled = canUseOtherPane,
                disabledReason = unavailableDestinationReason,
                note = transferNote,
            ) {
                dismiss()
                vm.copySelection(move = true, sources = listOf(entry))
            }
        }
        if (canChange && !topLevelTrash) {
            tiles += MenuAction(stringResource(R.string.rename), Icons.Outlined.DriveFileRenameOutline) {
                vm.requestRename(entry)
            }
        }
        if (!entry.isDir) {
            tiles += MenuAction(
                label = stringResource(R.string.share),
                icon = Icons.Outlined.Share,
                enabled = canHandoff,
                disabledReason = requiresLocalFile,
            ) { vm.shareSelection(listOf(entry)); dismiss() }
        }
        // One delete: to the recycle bin where there is one. Emptying the bin removes for good.
        if (canChange) {
            tiles += MenuAction(stringResource(R.string.delete), Icons.Outlined.Delete) {
                vm.requestDelete(listOf(entry))
            }
        }

        if (!entry.isDir) {
            groups.add(buildList {
                add(
                    MenuAction(
                        label = stringResource(R.string.open_with),
                        icon = Icons.AutoMirrored.Outlined.OpenInNew,
                        enabled = canHandoff,
                        disabledReason = requiresLocalFile,
                    ) { vm.openWith(entry); dismiss() },
                )
                if (openWindow != null && windowKind != null) {
                    add(
                        MenuAction(
                            stringResource(R.string.open_in_new_window),
                            NewWindowIcon,
                            testTag = "xfiles_new_window",
                        ) {
                            dismiss()
                            vm.openInNewWindow(entry) { openWindow(FileWindowTarget(windowKind, entry, ViewerPlace())) }
                        },
                    )
                }
                if (canHandoff) {
                    add(MenuAction(stringResource(R.string.open_as_text), Icons.AutoMirrored.Outlined.Article) {
                        vm.openAsText(entry); dismiss()
                    })
                    add(MenuAction(stringResource(R.string.open_as_hex), Icons.Outlined.DataObject) {
                        vm.openAsHex(entry); dismiss()
                    })
                }
            })
        }

        // Pin files/folders/archives as top-level shortcuts. Anything already at the top level
        // (volumes, App manager, Root) is excluded: pinning it again would be a silent no-op.
        // Pinned rows themselves stay, for "Remove from favorites".
        // The Graph cache is warm from startup, so the row renders with the right label on the
        // first frame (null only before the very first DataStore read).
        val allFavorites = Graph.favorites.collectAsState().value
        // A favorite is a top-level root with the same id, so the folder it stands for still
        // offers Remove, not only the pinned row.
        val isFavorite = allFavorites?.any { it.id == entry.id } == true
        val canFavorite = (entry.kind == EntryKind.DIR || entry.kind == EntryKind.FILE ||
            entry.kind == EntryKind.ARCHIVE) &&
            !underTrash &&
            (entry.pinned || isFavorite || !vm.activeCtrl.isTopLevelRoot(entry.id))
        val favorites = allFavorites?.takeIf { canFavorite }
        groups.add(buildList {
            if (entry.kind == EntryKind.ARCHIVE) {
                add(
                    MenuAction(
                        label = stringResource(R.string.extract_to_other_pane),
                        icon = Icons.Outlined.Unarchive,
                        enabled = canUseOtherPane,
                        disabledReason = unavailableDestinationReason,
                    ) {
                        // First, or it would close the destination guide the extract may open.
                        dismiss()
                        vm.extractArchive(entry)
                    },
                )
                if (FileTypes.isInstallable(entry.extension)) {
                    add(
                        MenuAction(
                            label = stringResource(R.string.install),
                            icon = Icons.Outlined.InstallMobile,
                            enabled = hasLocalFile && !binSymlink,
                            disabledReason = requiresLocalFile,
                        ) { vm.installPackage(entry); dismiss() },
                    )
                }
            }
            if (entry.isDir && vm.canCreateFileIn(entry)) {
                // Replaces the bottom-sheet request with the naming dialog. Calling dismiss after it
                // would immediately clear that new request again.
                add(MenuAction(stringResource(R.string.new_text_file), Icons.AutoMirrored.Outlined.NoteAdd) {
                    vm.requestNewTextFile(entry)
                })
            }
            if (entry.isContainer && entry.kind != EntryKind.APP_COMPONENT_GROUP) add(sortAction(entry))
            add(
                MenuAction(
                    label = stringResource(R.string.zip),
                    icon = Icons.Outlined.Archive,
                    enabled = canUseOtherPane,
                    disabledReason = unavailableDestinationReason,
                ) {
                    // First, or it would close the destination guide that requestCompress may open.
                    dismiss()
                    vm.requestCompress(listOf(entry))
                },
            )
            favorites?.let { favs ->
                val pinned = favs.any { it.id == entry.id }
                add(
                    MenuAction(
                        stringResource(if (pinned) R.string.remove_from_favorites else R.string.add_to_favorites),
                        if (pinned) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                    ) {
                        vm.toggleFavorite(entry)
                        dismiss()
                    },
                )
            }
            if (entry.kind == EntryKind.LOCATION && vm.activeCtrl.isTopLevelRoot(entry.id)) {
                add(MenuAction(stringResource(R.string.remove_location), Icons.Outlined.LinkOff) {
                    vm.removeLocation(entry)
                    dismiss()
                })
            }
            add(MenuAction(stringResource(R.string.details), Icons.Outlined.Info) {
                vm.dialog.value = DialogRequest.Details(entry)
            })
        })
    }

    if (req.showSettings) {
        groups.add(listOf(
            MenuAction(stringResource(R.string.settings), Icons.Outlined.Settings, testTag = "xfiles_settings") {
                vm.openSettings()
                dismiss()
            },
        ))
    }

    // A lone tile would stretch across the sheet; it reads better as the first row.
    if (tiles.size == 1) {
        groups.add(0, tiles.toList())
        tiles.clear()
    }

    if (req.anchor != null) {
        PopupMenuGroups(entry, tiles, groups.filter { it.isNotEmpty() })
        return
    }

    // A long name can push the last rows below the sheet's full height.
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp)
            // The sheet is a window of its own: the activity's setting does not reach it.
            .semantics { testTagsAsResourceId = true },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (entry != null) MenuTitle(entry, MaterialTheme.typography.titleMedium)
        if (tiles.isNotEmpty()) MenuTiles(tiles)
        groups.filter { it.isNotEmpty() }.forEach { MenuGroup(it) }
    }
}

/** What the menu is for, by its full name: the row may show only part of it. */
@Composable
private fun MenuTitle(entry: XEntry, style: TextStyle) {
    Column(Modifier.padding(horizontal = 8.dp)) {
        Text(entry.name, style = style)
        if (entry.kind == EntryKind.APP_COMPONENT) {
            AppComponents.parseId(entry.id)?.let {
                Text(
                    it.className,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** The popup's form of the menu: the name and the tiles in a first group, then the rows, denser than in the sheet. */
@Composable
private fun PopupMenuGroups(entry: XEntry?, tiles: List<MenuAction>, groups: List<List<MenuAction>>) {
    val hasHead = entry != null || tiles.isNotEmpty()
    val count = groups.size + if (hasHead) 1 else 0
    // Lighter than Material's own in the dark, where a shadow does not show: unlike the sheet, the
    // popup dims nothing around it.
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    if (hasHead) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, count), containerColor = container) {
            Column(
                Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (entry != null) MenuTitle(entry, MaterialTheme.typography.titleSmall)
                if (tiles.isNotEmpty()) MenuTiles(tiles)
            }
        }
    }
    groups.forEachIndexed { index, actions ->
        val place = index + if (hasHead) 1 else 0
        if (place > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
        DropdownMenuGroup(shapes = MenuDefaults.groupShape(place, count), containerColor = container) {
            actions.forEachIndexed { row, action ->
                DropdownMenuItem(
                    onClick = action.onClick,
                    text = { Text(action.label) },
                    shape = MenuDefaults.itemShape(row, actions.size).shape,
                    modifier = action.testTag?.let { Modifier.testTag(it) } ?: Modifier,
                    leadingIcon = {
                        Icon(action.icon, contentDescription = null, Modifier.size(MenuDefaults.LeadingIconSize))
                    },
                    supportingText = action.line?.let { line -> { MenuNoteLine(line) } },
                    enabled = action.enabled,
                )
            }
        }
    }
}

/**
 * The everyday actions as a row of equal tiles. Under it: the reason when one is off, and the
 * note of one that is on (where Copy and Move put files).
 */
@Composable
private fun MenuTiles(actions: List<MenuAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            actions.forEach { action ->
                MenuTile(action, Modifier.weight(1f).fillMaxHeight())
            }
        }
        val lines = actions.mapNotNull { it.line }.distinct()
        if (lines.isNotEmpty()) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                    Column(Modifier.padding(horizontal = 8.dp)) {
                        lines.forEach { MenuNoteLine(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuTile(action: MenuAction, modifier: Modifier = Modifier) {
    val labelStyle = MaterialTheme.typography.labelMedium
    FilledTonalButton(
        onClick = action.onClick,
        // Expressive: rounded at rest, squarer under the finger.
        shapes = ButtonShapes(shape = RoundedCornerShape(20.dp), pressedShape = RoundedCornerShape(10.dp)),
        enabled = action.enabled,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 12.dp),
        modifier = modifier
            .heightIn(min = 72.dp)
            .then(action.testTag?.let { Modifier.testTag(it) } ?: Modifier),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(action.icon, contentDescription = null)
            Spacer(Modifier.height(6.dp))
            // Long single words (Umbenennen, Переименовать) shrink, then hyphenate onto a
            // second line, instead of breaking mid-word.
            Text(
                action.label,
                style = labelStyle.copy(hyphens = Hyphens.Auto),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 10.sp,
                    maxFontSize = labelStyle.fontSize,
                    stepSize = 0.5.sp,
                ),
            )
        }
    }
}

/** Material 3 Expressive segmented list: rows of one group share a container, split by small gaps. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MenuGroup(actions: List<MenuAction>) {
    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        actions.forEachIndexed { index, action ->
            SegmentedListItem(
                onClick = action.onClick,
                shapes = ListItemDefaults.segmentedShapes(index = index, count = actions.size),
                enabled = action.enabled,
                // The default container is darker than the sheet in the dark theme, so the rows
                // looked sunk into it. surfaceBright sits above the sheet in both themes.
                colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceBright),
                modifier = action.testTag?.let { Modifier.testTag(it) } ?: Modifier,
                leadingContent = { Icon(action.icon, contentDescription = null) },
                // A lone Copy tile becomes a row and keeps its note here.
                supportingContent = action.line?.let { line -> { MenuNoteLine(line) } },
            ) {
                Text(action.label)
            }
        }
    }
}
