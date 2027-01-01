package app.local1st.files.ui.viewer

import android.content.Context
import android.icu.text.LocaleDisplayNames
import android.icu.util.ULocale
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TextDecrease
import androidx.compose.material.icons.outlined.TextIncrease
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isShiftPressed as isPointerShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.local1st.files.R
import app.local1st.files.core.fs.CountingOutput
import app.local1st.files.core.fs.FileChangedException
import app.local1st.files.core.fs.FileStamp
import app.local1st.files.core.fs.LocalFileSystem
import app.local1st.files.core.fs.SavedFiles
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.fs.openEntry
import app.local1st.files.core.ops.SaveJob
import app.local1st.files.core.text.ArrayByteWindow
import app.local1st.files.core.text.ByteWindow
import app.local1st.files.core.text.DraftKeeper
import app.local1st.files.core.text.EditCaret
import app.local1st.files.core.text.EditDocument
import app.local1st.files.core.text.FileByteWindow
import app.local1st.files.core.text.MAX_ROW_BYTES
import app.local1st.files.core.text.TextDraft
import app.local1st.files.core.text.TextDraftStore
import app.local1st.files.core.text.TextEncoding
import app.local1st.files.core.text.TextMatch
import app.local1st.files.core.text.TextMatches
import app.local1st.files.core.text.TextRowIndex
import app.local1st.files.core.text.TextRowIndexStore
import app.local1st.files.core.text.detectTextEncoding
import app.local1st.files.core.text.encodeText
import app.local1st.files.core.text.encodingNamed
import app.local1st.files.core.text.find
import app.local1st.files.core.text.isTextCodingFailure
import app.local1st.files.core.text.legacyEncodingHints
import app.local1st.files.core.text.readerLocales
import app.local1st.files.core.text.selectableEncodings
import app.local1st.files.core.util.AxmlDecoder
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.FloatingTopAppBar
import app.local1st.files.ui.components.LocalUnsavedEdits
import app.local1st.files.ui.components.TooltipIconButton
import app.local1st.files.ui.window.NewWindowIcon
import app.local1st.files.ui.components.UnsavedEdits
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/** Schemes that can only be streamed get this much of their head; a real file gets all of it. */
private const val STREAM_LIMIT_BYTES = 8 * 1024 * 1024

/** One delayed IME deleteSurroundingText after a line join; must outlive recomposition. */
private const val JOIN_SWALLOW_MS = 400L

private const val EDITOR_FOCUS_RETRY_MS = 16L
private const val EDITOR_FOCUS_GIVE_UP_MS = 500L

private const val AXML_PROBE_BYTES = 64
private const val AXML_LIMIT_BYTES = 8L * 1024 * 1024
private const val ROWS_PER_PAGE = 128

/**
 * Pages held at once, and the characters they may hold between them. A page is 128 rows; on a
 * file of maximum-length rows that is half a megabyte of text per page, so the page count alone
 * would let the cache grow to tens of megabytes on exactly the files this viewer exists for. The
 * character bound is what actually holds it, and still leaves eight of those worst-case pages —
 * many screenfuls — and far more of ordinary ones.
 */
private const val MAX_CACHED_ROW_PAGES = 32
private const val MAX_CACHED_ROW_CHARS = 4 * 1024 * 1024

/** Where finished row tables are kept between openings of the same large file. */
private const val ROW_INDEX_CACHE_DIR = "text-row-index"

/** By the charset's name. Null, which is to detect it, is what there is without a saved one. */
private val EncodingSaver = Saver<TextEncoding?, String>(
    save = { it?.charset?.name() },
    restore = { encodingNamed(it) },
)

/** The question about unsaved edits, and what goes on once they are discarded. */
private class UnsavedPrompt(val then: () -> Unit)

/** How the text goes to disk: into the file it was read from, over whatever is there now, or beside it. */
private enum class SaveAs { Edits, Overwrite, Copy }

/** The name of the file the text is in now, or null when it was not written. */
private class SaveResult(val savedAs: String?, val isNew: Boolean = false)

/** The file changed since it was opened, or is [gone]. */
private class ChangedPrompt(val gone: Boolean)

/** A save that takes longer than this shows how far it is. */
private const val SLOW_SAVE_MILLIS = 500L

/** What the editor could not do, for the viewer to put into words. */
private enum class EditorNotice { LimitReached, CannotRead, CannotDecode }

/**
 * Undo, redo and the search live in the top bar, outside the editor that knows the caret; it fills
 * these in.
 */
private class EditorHandle {
    var undo: () -> Boolean = { false }
    var redo: () -> Boolean = { false }

    /** Where the selection starts. */
    var caret: () -> TextMatch = { TextMatch(0, 0) }

    /** Selects this many characters from there on. */
    var select: (from: TextMatch, length: Int) -> Unit = { _, _ -> }
}

/**
 * Plain-text viewer with optional in-place editing for writable local files.
 *
 * A real file is never read whole: [TextRowIndex] walks it once to learn where its rows start and
 * the list decodes only the rows on screen, so a multi-gigabyte log opens at once, scrolls at a
 * constant few megabytes of memory, and reports its line count as it goes. Entries that can only be
 * streamed (archive members, su paths) still show their leading 8 MiB.
 *
 * Editing is the same list over the same index, through an [EditDocument]: the rows the user
 * touches are loaded into memory a few hundred kilobytes at a time, everything else stays on
 * disk and is shown from the viewer's page cache, and Save splices only the stretches that
 * changed. So a gigabyte edits like a kilobyte, anywhere in the file, in one sitting.
 *
 * It opens at [start]. [draftsBrought] goes up when text typed in another window comes along as
 * the file's draft: that goes on in the editor here without a question. So does the draft of a file
 * that is not there any more, for which there is nothing else to show.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextViewer(
    entry: XEntry,
    startEditing: Boolean = false,
    actions: ViewerActions,
    onClose: () -> Unit,
    start: ViewerPlace = ViewerPlace(),
    draftsBrought: Int = 0,
) {
    val context = LocalContext.current
    val cannotRead = stringResource(R.string.cannot_read, entry.name)
    val saveFailed = stringResource(R.string.save_failed)
    val cannotEncodeText = stringResource(R.string.cannot_encode_text)
    val cannotDecodeText = stringResource(R.string.cannot_decode_text)
    val editLimitReached = stringResource(R.string.edit_limit_reached)
    val fileChangedOnDisk = stringResource(R.string.file_changed_on_disk, entry.name)
    var reloads by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var editDocument by remember { mutableStateOf<EditDocument?>(null) }
    var editGen by remember { mutableIntStateOf(0) }
    var editFocusLine by remember { mutableIntStateOf(0) }
    var editFocusColumn by remember { mutableIntStateOf(0) }
    var firstVisibleRow by rememberSaveable { mutableIntStateOf(start.row) }
    var saving by remember { mutableStateOf(false) }
    // On the way to a window of its own.
    var moving by remember { mutableStateOf(false) }
    var preparingEdit by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var unsavedPrompt by remember { mutableStateOf<UnsavedPrompt?>(null) }
    // What the person asked for while a save was under way.
    var afterSave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var changedPrompt by remember { mutableStateOf<ChangedPrompt?>(null) }
    val gone = entry.id in actions.deleted
    // What was typed has been written where the deleted file was, so there is one again.
    var writtenBack by remember(gone) { mutableStateOf(false) }
    // The draft of the text in the editor, kept until that is saved or given up.
    var draftKeeper by remember { mutableStateOf<DraftKeeper?>(null) }
    // The file has changed since the text in the editor was typed, so saving asks first.
    var outdated by remember { mutableStateOf(false) }
    var draftFound by remember(entry.id) { mutableStateOf<TextDraftStore.Found?>(null) }
    var restoring by remember(entry.id) { mutableStateOf<TextDraftStore.Found?>(null) }
    // How many times to look for a draft, and how many times that is done.
    var draftLooks by remember { mutableIntStateOf(1) }
    var draftLooked by remember(entry.id) { mutableIntStateOf(0) }
    // Of [draftsBrought], those that are in the editor or have been asked about.
    var draftsTaken by rememberSaveable { mutableIntStateOf(0) }
    var draftWaits by remember { mutableStateOf(false) }
    // Compose mirror of [EditDocument.isDirty]: the document flag is not snapshot state, so a
    // same-line keystroke would not recompose and BackHandler would stay off.
    var editDirty by remember { mutableStateOf(false) }
    var initialEditPending by remember(entry.id, startEditing) { mutableStateOf(startEditing) }
    val scope = rememberCoroutineScope()
    // The save under way.
    var saveJob by remember { mutableStateOf<SaveJob?>(null) }
    // False once the viewer is gone, for a save that ends after it.
    var inUse by remember { mutableStateOf(true) }
    val editorFocus = remember { FocusRequester() }
    val editorHandle = remember { EditorHandle() }
    val find = remember { TextFind() }
    val closeViewer by rememberUpdatedState(onClose)
    val wrap by Graph.settings.textWrap.collectAsState(initial = false)
    val textScale by Graph.settings.textScale.collectAsState(initial = 1f)
    val unwrappedScaleLimit = rememberUnwrappedScaleLimit()
    // Unwrapped, a full-length row is laid out at its whole width, and past this limit that
    // width no longer fits a layout: the scale gives way instead of the viewer crashing.
    val effectiveScale = if (wrap) textScale else minOf(textScale, unwrappedScaleLimit)
    var choosingEncoding by remember { mutableStateOf(false) }
    // Null is "detect it": what the bytes and the reader's languages suggest.
    var encodingOverride by rememberSaveable(entry.id, stateSaver = EncodingSaver) {
        mutableStateOf(start.charsetName?.let(::encodingNamed))
    }

    val file = remember(entry.id, startEditing) {
        pageableFile(entry, allowEmpty = startEditing) ?: missingFile(entry)
    }
    // Put up anew for a file that went before that, perhaps with something typed into it.
    val startsMissing = remember(file) { file?.exists() == false }
    val document = remember(entry.id, reloads, encodingOverride) {
        TextDocument(context, entry, file, encodingOverride)
    }
    DisposableEffect(document) {
        document.start()
        onDispose { document.close() }
    }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(3000)
            feedback = null
        }
    }

    val rowCount by document.rowCount
    val loadError by document.error
    val opened by document.opened
    val complete by document.complete
    val missing by document.missing
    // A pageable file is never the truncated kind, so only the decoded-XML case has to be ruled out.
    // And there has to be a row to open on — or a finished scan that says there are none.
    val holdsText = file != null && entry.scheme == XId.SCHEME_FILE && entry.canWrite &&
        opened && !document.axml.value && (rowCount > 0 || complete)
    val canEdit = holdsText && !missing

    fun notice(what: EditorNotice, cause: Throwable? = null) {
        feedback = when (what) {
            EditorNotice.LimitReached -> editLimitReached
            EditorNotice.CannotDecode -> cannotDecodeText
            EditorNotice.CannotRead -> cause?.message ?: cannotRead
        }
    }

    fun syncEditState() {
        editDirty = editDocument?.isDirty == true
        editGen++
        draftKeeper?.changed()
    }

    /** [keepDraft]: the text was neither saved nor given up, and is offered again. */
    fun leaveEditMode(keepDraft: Boolean = false) {
        if (keepDraft) draftKeeper?.close() else draftKeeper?.drop()
        draftKeeper = null
        editing = false
        editDocument = null
        unsavedPrompt = null
        changedPrompt = null
        editDirty = false
        outdated = false
        if (draftWaits) {
            draftWaits = false
            draftLooks++
        }
    }

    /**
     * Shows [doc] in the editor, with the caret where [row] and [column] say. [typedInto] is the
     * file as it was when the text was typed, for text that covers what has changed there since.
     */
    fun edit(doc: EditDocument, row: Int, column: Int, draft: TextDraftStore.Slot, typedInto: FileStamp? = null) {
        val stamp = typedInto ?: document.stamp ?: FileStamp(0L, 0L)
        // One that is there still has its text to keep.
        draftKeeper?.close()
        outdated = typedInto != null
        draftKeeper = DraftKeeper(
            slot = draft,
            scope = Graph.appScope + Dispatchers.IO,
            revision = { doc.revision },
            draft = { doc.unsaved().takeIf { it.stretches.isNotEmpty() }?.let { TextDraft(entry.id, stamp, it) } },
        )
        editDocument = doc
        editDirty = doc.isDirty
        editFocusLine = row
        editFocusColumn = column
        editGen++
        editing = true
    }

    /**
     * Runs on the app's scope: closing the viewer, or its window, does not cut a save short. What
     * it does to the viewer afterwards then goes nowhere.
     */
    fun save(how: SaveAs = SaveAs.Edits) {
        if (saving || moving) return
        val doc = editDocument ?: return
        if (outdated && how == SaveAs.Edits) {
            changedPrompt = ChangedPrompt(gone = file?.exists() == false)
            return
        }
        val shown = document
        val drafts = draftKeeper
        saving = true
        changedPrompt = null
        shown.hold()
        val job = SaveJob(entry.name, context.getString(R.string.save), file?.length() ?: 0L)
        saveJob = job
        Graph.appScope.launch(Dispatchers.Main.immediate) {
            val slow = launch {
                delay(SLOW_SAVE_MILLIS)
                job.show()
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // LocalFileSystem preserves this editor's atomic File replacement where
                    // permitted and owns the narrow API 26-29 secondary-volume SAF fallback.
                    val fs = Graph.fsRegistry.forId(entry.id) as LocalFileSystem
                    // The field is read-only while this runs, so the document cannot change
                    // between its text being taken here and being written.
                    when (how) {
                        SaveAs.Edits ->
                            if (fs.replaceRanges(entry, doc.edits(), shown.stamp, job::onWritten)) SaveResult(entry.name)
                            // A leftover from an earlier save was restored instead of these edits;
                            // their offsets no longer mean anything against it.
                            else SaveResult(null)
                        SaveAs.Overwrite -> {
                            val isNew = file?.exists() == false
                            fs.overwrite(entry) { doc.writeTo(CountingOutput(it, job::onWritten)) }
                            SaveResult(entry.name, isNew)
                        }
                        SaveAs.Copy -> {
                            val copy = fs.saveCopy(entry) { doc.writeTo(CountingOutput(it, job::onWritten)) }
                            SavedFiles.tell(copy.id, isNew = true, by = shown)
                            SaveResult(copy.name)
                        }
                    }
                }
            }
            slow.cancel()
            job.end()
            shown.release()
            result.onSuccess {
                // The draft goes here and not with the editor, which may be gone by now.
                if (it.savedAs != null) drafts?.drop()
                if (how != SaveAs.Copy) {
                    SavedFiles.tell(entry.id, it.isNew, by = shown)
                    writtenBack = it.savedAs != null
                }
            }
            saving = false
            saveJob = null
            val then = afterSave
            result.fold(
                onSuccess = {
                    afterSave = null
                    leaveEditMode(keepDraft = it.savedAs == null)
                    feedback = it.savedAs?.let { name -> context.getString(R.string.saved, name) } ?: saveFailed
                    // Whatever happened, the file is not the one that was read.
                    reloads++
                    if (it.savedAs == null) draftLooks++ else if (inUse) then?.invoke()
                },
                onFailure = {
                    if (it is FileChangedException && how == SaveAs.Edits) {
                        // [afterSave] waits for the answer.
                        changedPrompt = ChangedPrompt(gone = file?.exists() == false)
                        return@fold
                    }
                    afterSave = null
                    // Cancelled from its card or notification: the text is still in the editor.
                    if (it is CancellationException) return@fold
                    feedback = when {
                        it is FileChangedException -> fileChangedOnDisk
                        isTextCodingFailure(it) -> cannotEncodeText
                        else -> it.message ?: saveFailed
                    }
                },
            )
        }
    }

    /**
     * Opens the editor on file row [fileRow]: the rows around it are read and become the first
     * loaded stretch; the rest of the file is shown from the viewer's cache until touched.
     */
    fun startEditing(fileRow: Int) {
        // Guarded: without it a second tap starts a second read whose result lands on top of
        // whatever has been typed in the meantime.
        if (preparingEdit || restoring != null) return
        val doc = document.editDocument() ?: return
        preparingEdit = true
        scope.launch {
            val prepared = withContext(Dispatchers.IO) {
                runCatching { doc.prepareLoad(fileRow.coerceIn(0, (doc.size - 1).coerceAtLeast(0))) }
            }
            preparingEdit = false
            prepared.fold(
                onSuccess = { pending ->
                    val loaded = pending?.let { doc.install(it) }
                    if (loaded == null) {
                        notice(EditorNotice.CannotRead)
                        return@fold
                    }
                    edit(doc, loaded.row, loaded.column, Graph.textDrafts.open(entry.id))
                },
                onFailure = {
                    if (isTextCodingFailure(it)) notice(EditorNotice.CannotDecode) else notice(EditorNotice.CannotRead, it)
                    // Whatever the length says now is what the header and the button should reflect.
                    reloads++
                    if (draftWaits) {
                        draftWaits = false
                        draftLooks++
                    }
                },
            )
        }
    }

    /**
     * Goes on with [then] when nothing typed is lost by it. Else asks first; a save under way is
     * let finish, and [then] waits for it.
     */
    fun leave(then: () -> Unit) {
        when {
            saving -> afterSave = then
            editing && editDocument?.isDirty == true -> unsavedPrompt = UnsavedPrompt(then)
            else -> then()
        }
    }

    /** Opens the editor with [found] in it, as text that is not saved yet. */
    fun restoreDraft(found: TextDraftStore.Found) {
        // Never in the place of something typed: offered again once that is saved or given up.
        if (preparingEdit || (editing && (saving || editDocument?.isDirty == true))) {
            draftWaits = true
            return
        }
        val doc = document.editDocument() ?: return
        // Another window has it meanwhile.
        val slot = Graph.textDrafts.take(found) ?: return
        if (editing) leaveEditMode()
        preparingEdit = true
        scope.launch {
            // Until the text is in the editor or in a file, the draft is all there is of it, also
            // when the viewer is closed in the middle of this.
            var over = false
            try {
                val result = withContext(Dispatchers.IO) { runCatching { doc.restore(found.draft.text) } }
                val caret = result.getOrNull()
                if (caret != null) {
                    over = true
                    val typedInto = found.draft.stamp.takeIf { found.draft.coversChanges(document.stamp) }
                    edit(doc, caret.line, caret.column, slot, typedInto)
                    draftKeeper?.changed()
                    return@launch
                }
                // Only a stretch of a large file, whose place in it is not there any more. It
                // goes into a file of its own rather than somewhere it does not belong.
                val copy = withContext(Dispatchers.IO) {
                    runCatching {
                        val fs = Graph.fsRegistry.forId(entry.id) as LocalFileSystem
                        fs.saveCopy(entry) { out ->
                            for (stretch in found.draft.text.stretches) {
                                out.write(encodeText(stretch.text, document.encoding.value.charset))
                            }
                        }
                    }
                }
                copy.onSuccess {
                    over = true
                    slot.drop()
                    SavedFiles.tell(it.id, isNew = true, by = document)
                    feedback = context.getString(R.string.saved, it.name)
                }.onFailure {
                    if (missing) {
                        // Nothing else to show here, so it can be tried again.
                        feedback = it.message ?: saveFailed
                        draftFound = found
                    } else {
                        feedback = fileChangedOnDisk
                    }
                }
            } finally {
                preparingEdit = false
                if (!over) slot.putBack()
            }
        }
    }

    fun toggleEditing() {
        if (editing) leave { leaveEditMode() } else startEditing(firstVisibleRow)
    }

    fun requestClose() = leave { closeViewer() }

    fun place() = ViewerPlace(row = firstVisibleRow, charsetName = encodingOverride?.charset?.name())

    /**
     * What is typed goes along as a draft. The editor stays until that is written and a window
     * has come up, and for good when the file is gone: only here is the text to be had then.
     */
    fun moveToNewWindow() {
        val open = actions.newWindow ?: return
        if (saving || moving || preparingEdit) return
        val doc = editDocument ?: return
        val typed = doc.isDirty
        val keeper = draftKeeper
        moving = true
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    if (file?.exists() != true) throw IOException(cannotRead)
                    if (typed) keeper?.keepNow()
                }.exceptionOrNull()
            }
            moving = false
            when {
                // Given up meanwhile.
                editDocument !== doc -> Unit
                failure != null -> feedback = failure.message ?: saveFailed
                open(entry, place().copy(withDraft = typed)) -> leaveEditMode(keepDraft = typed)
                else -> feedback = cannotRead
            }
        }
    }

    val canFind = opened && rowCount > 0 && !saving

    fun openFind() {
        if (canFind && !find.open) find.open(if (editing) editorHandle.caret() else TextMatch(firstVisibleRow, 0))
    }

    /** The editor goes on from the match that was found. */
    fun closeFind() {
        if (editing) find.current?.let { editorHandle.select(it, find.query.length) }
        find.close()
    }

    TextFindRunner(find, editDocument, editGen) { query, onFound -> document.find(query, onFound) }
    LaunchedEffect(entry.id, holdsText, draftLooks) {
        val look = draftLooks
        if (!holdsText || draftLooked == look) return@LaunchedEffect
        val found = withContext(Dispatchers.IO) { Graph.textDrafts.newest(entry.id) }
        draftLooked = look
        val brought = draftsBrought > draftsTaken
        draftsTaken = draftsBrought
        when {
            // Typed already: the draft is offered the next time, or right after, when it was
            // brought here just now.
            editing || preparingEdit -> draftWaits = brought && found != null
            brought || (missing && found?.draft?.text?.whole == true) -> restoring = found
            else -> draftFound = found
        }
    }
    LaunchedEffect(draftsBrought) {
        if (draftsBrought <= draftsTaken || draftLooked != draftLooks) return@LaunchedEffect
        if (editing && !saving && editDocument?.isDirty == false) leaveEditMode()
        draftFound = null
        draftLooks++
    }
    // A draft is typed in the encoding it was typed in, and needs the whole file read once.
    val unreadable by document.unreadable
    LaunchedEffect(restoring, document, opened, complete, unreadable) {
        val found = restoring ?: return@LaunchedEffect
        // The rest of the file is never going to come. The draft stays, for the next time.
        if (unreadable) restoring = null
        if (!opened || !complete) return@LaunchedEffect
        val typedIn = found.draft.text.charsetName
        val encoding = encodingNamed(typedIn)
        if (encoding != null && document.encoding.value.charset.name() != typedIn && encodingOverride != encoding) {
            encodingOverride = encoding
            return@LaunchedEffect
        }
        restoring = null
        restoreDraft(found)
    }
    // Written by another editor of this app. With something typed here, saving asks.
    LaunchedEffect(document, entry.id) {
        SavedFiles.events.collect { saved ->
            if (saved.id != entry.id || saved.by === document || saving || preparingEdit) return@collect
            if (editing) {
                if (editDocument?.isDirty == true) return@collect
                leaveEditMode()
            }
            reloads++
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { draftKeeper?.flush() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        draftKeeper?.flush()
        saveJob?.show()
    }
    DisposableEffect(Unit) {
        onDispose {
            inUse = false
            saveJob?.show()
            draftKeeper?.close()
        }
    }
    LaunchedEffect(initialEditPending, canEdit, opened, draftLooked, draftFound, restoring) {
        // A draft of a file of this name comes first.
        if (draftLooked != draftLooks || draftFound != null || restoring != null) return@LaunchedEffect
        if (initialEditPending && editing) initialEditPending = false
        if (initialEditPending && canEdit && opened) {
            initialEditPending = false
            toggleEditing()
        }
    }
    // Deleted here or, beside a tree, over there. What was typed is not in the bin, so with
    // that the viewer stays until it is saved or dropped, and says where it is now.
    val draftComing = draftFound != null || restoring != null || preparingEdit ||
        (startsMissing && draftLooked != draftLooks)
    LaunchedEffect(gone, writtenBack, editing, editDirty, saving, draftComing, feedback) {
        if (gone && !writtenBack && !saving && !draftComing && feedback == null && !(editing && editDirty)) closeViewer()
    }
    // Dirty buffer: prompt. In-flight save: wait for it. A clean editor leaves predictive back
    // to the screen host.
    BackHandler(enabled = saving || (editing && editDirty)) { requestClose() }
    val leaveLatest by rememberUpdatedState(::leave)
    val unsavedEdits = LocalUnsavedEdits.current
    if (saving || (editing && editDirty)) {
        DisposableEffect(unsavedEdits, entry.id) {
            val editor = UnsavedEdits.Editor(entry.id) { then -> leaveLatest(then) }
            unsavedEdits.add(editor)
            onDispose { unsavedEdits.remove(editor) }
        }
    }
    BackHandler(enabled = find.open) { closeFind() }
    ViewerChrome(
        modifier = Modifier.imePadding().testTag("xfiles_viewer").onPreviewKeyEvent { event ->
            val isFind = event.key == Key.F && (event.isCtrlPressed || event.isMetaPressed)
            if (isFind && event.type == KeyEventType.KeyDown) openFind()
            isFind
        },
        // Pinned while editing: the editor scrolls itself to follow the cursor, and Save must not
        // ride away with the bar. A search scrolls by itself too.
        collapsible = !editing && !find.open,
        topBar = { scrollBehavior ->
            if (find.open) {
                FloatingTopAppBar(
                    scrollBehavior = scrollBehavior,
                    title = { TextFindField(find, onClose = { closeFind() }) },
                    navigationIcon = {
                        TooltipIconButton(
                            stringResource(R.string.close_search),
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            onClick = { closeFind() },
                        )
                    },
                    actions = { TextFindActions(find) },
                )
                return@ViewerChrome
            }
            FloatingTopAppBar(
                scrollBehavior = scrollBehavior,
                title = {
                    Column {
                        Text(
                            entry.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("xfiles_viewer_title"),
                        )
                        Text(
                            if (editing) {
                                editorSubtitle(document, editGen.let { editDocument?.lineCount() ?: 0 })
                            } else {
                                documentSubtitle(document)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                navigationIcon = {
                    TooltipIconButton(
                        stringResource(R.string.close),
                        Icons.Outlined.Close,
                        enabled = !saving,
                        onClick = { requestClose() },
                    )
                },
                actions = {
                    // The app scope, not the viewer's: closing the viewer on the same tap
                    // would otherwise cancel the write and lose the choice.
                    val toggleWrap = { Graph.appScope.launch { Graph.settings.setTextWrap(!wrap) }; Unit }
                    if (!editing) {
                        TooltipIconButton(
                            stringResource(R.string.search),
                            Icons.Outlined.Search,
                            Modifier.testTag("xfiles_viewer_find"),
                            enabled = canFind,
                            onClick = { openFind() },
                        )
                        TooltipIconButton(
                            stringResource(if (wrap) R.string.stop_wrapping else R.string.wrap_lines),
                            Icons.AutoMirrored.Outlined.WrapText,
                            selected = wrap,
                            onClick = toggleWrap,
                        )
                    }
                    if (canEdit || editing) {
                        val busy = saving || moving
                        if (editing) {
                            val history = editGen.let { (editDocument?.canUndo == true) to (editDocument?.canRedo == true) }
                            TooltipIconButton(
                                stringResource(R.string.undo),
                                Icons.AutoMirrored.Outlined.Undo,
                                enabled = !busy && history.first,
                                onClick = { editorHandle.undo() },
                            )
                            TooltipIconButton(
                                stringResource(R.string.redo),
                                Icons.AutoMirrored.Outlined.Redo,
                                enabled = !busy && history.second,
                                onClick = { editorHandle.redo() },
                            )
                            TooltipIconButton(
                                stringResource(R.string.save),
                                Icons.Outlined.Save,
                                enabled = !busy,
                                onClick = { save() },
                            )
                        }
                        // A draft waits for the whole file to be read, and nothing is typed until then.
                        if (takesAWhile(restoring != null)) {
                            BarSpinner()
                        } else {
                            TooltipIconButton(
                                stringResource(if (editing) R.string.stop_editing else R.string.edit),
                                if (editing) Icons.Outlined.EditOff else Icons.Outlined.Edit,
                                enabled = !preparingEdit && !busy && restoring == null,
                                onClick = { toggleEditing() },
                            )
                        }
                    }
                    // Neither the encoding nor another app can take over a buffer with unsaved
                    // changes in it, so the editor's menu has only what the bar has no room for.
                    if (editing && takesAWhile(moving)) {
                        BarSpinner()
                    } else if (editing) {
                        EditorMenu(
                            canFind,
                            onFind = { openFind() },
                            wrap,
                            toggleWrap,
                            onNewWindow = { moveToNewWindow() }
                                .takeIf { actions.newWindow != null && (!gone || writtenBack) },
                        )
                    } else {
                        ViewerMenu(entry, actions, place = { place() }) { close ->
                            TextViewerItems(
                                scale = effectiveScale,
                                storedScale = textScale,
                                maxScale = if (wrap) TEXT_SCALE_STEPS.last() else unwrappedScaleLimit,
                                encodingLabel = document.encoding.value.label,
                                // A decoded binary XML is UTF-8 that XFiles wrote itself.
                                canChangeEncoding = opened && !document.axml.value,
                                onChooseEncoding = {
                                    close()
                                    choosingEncoding = true
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { chrome ->
        Box(Modifier.fillMaxSize()) {
            when {
                editing -> {
                    val doc = editDocument
                    if (doc != null) {
                        key(doc) {
                            EditRows(
                                document = doc,
                                viewer = document,
                                generation = editGen,
                                initialLine = editFocusLine,
                                initialColumn = editFocusColumn,
                                chrome = chrome,
                                wrap = wrap,
                                scale = effectiveScale,
                                readOnly = saving || moving,
                                focusRequester = editorFocus,
                                handle = editorHandle,
                                find = find,
                                onChanged = { syncEditState() },
                                onNotice = { what, cause -> notice(what, cause) },
                                onFirstVisibleRow = { firstVisibleRow = it },
                            )
                        }
                    }
                }
                // An error with nothing indexed is the whole story; one that arrives later is a
                // banner over the rows that did make it.
                loadError != null && rowCount == 0 -> ViewerNotice(chrome) {
                    Text(
                        loadError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(24.dp).testTag("xfiles_viewer_error"),
                    )
                }
                !opened || !textRowsRestoreReady(rowCount, firstVisibleRow, complete) ->
                    ViewerNotice(chrome) { LoadingIndicator() }
                rowCount == 0 -> ViewerNotice(chrome) {
                    Text(stringResource(R.string.empty_file), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> TextRows(entry, document, rowCount, chrome, wrap, effectiveScale, find, firstVisibleRow) {
                    firstVisibleRow = it
                }
            }

            feedback?.let { message ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = chrome.calculateBottomPadding())
                        .padding(16.dp),
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
    if (choosingEncoding) {
        EncodingDialog(
            current = document.encoding.value,
            detected = document.autoEncoding.value,
            overridden = encodingOverride != null,
            onPick = { picked ->
                choosingEncoding = false
                // Re-indexed from scratch under the new charset; the reader stays on the same row.
                if (picked != encodingOverride) encodingOverride = picked
            },
            onDismiss = { choosingEncoding = false },
        )
    }
    unsavedPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { unsavedPrompt = null },
            title = { Text(stringResource(R.string.unsaved_changes)) },
            text = { Text(stringResource(R.string.unsaved_changes_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        leaveEditMode()
                        prompt.then()
                    },
                ) { Text(stringResource(R.string.discard)) }
            },
            dismissButton = {
                TextButton(onClick = { unsavedPrompt = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
    changedPrompt?.let { prompt ->
        ChangedDialog(
            name = entry.name,
            canReload = !prompt.gone,
            onOverwrite = { save(SaveAs.Overwrite) },
            onSaveCopy = { save(SaveAs.Copy) },
            onReload = {
                afterSave = null
                leaveEditMode()
                reloads++
            },
            onDismiss = {
                afterSave = null
                changedPrompt = null
            },
        )
    }
    draftFound?.let { found ->
        val unchanged = found.draft.stamp == document.stamp
        AlertDialog(
            // The draft stays, and is offered again the next time.
            onDismissRequest = { draftFound = null },
            title = { Text(stringResource(R.string.draft_title)) },
            text = {
                Text(stringResource(if (unchanged) R.string.draft_message else R.string.draft_message_changed, entry.name))
            },
            confirmButton = {
                Button(
                    onClick = {
                        initialEditPending = false
                        draftFound = null
                        restoring = found
                    },
                ) { Text(stringResource(R.string.restore)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            withContext(NonCancellable + Dispatchers.IO) { Graph.textDrafts.discard(found) }
                            draftFound = null
                            // Two editors of the file may have left one each.
                            draftLooks++
                        }
                    },
                ) { Text(stringResource(R.string.discard)) }
            },
        )
    }
}

/** What to do with typed text whose file is not the one it was typed into any more. */
@Composable
private fun ChangedDialog(
    name: String,
    canReload: Boolean,
    onOverwrite: () -> Unit,
    onSaveCopy: () -> Unit,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.changed_title)) },
        text = { Text(stringResource(if (canReload) R.string.changed_message else R.string.cannot_read, name)) },
        confirmButton = {
            // Wraps where a large font or a long translation makes them wider than the dialog.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val losing = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
                if (canReload) {
                    TextButton(onClick = onReload, colors = losing) { Text(stringResource(R.string.reload)) }
                }
                TextButton(onClick = onOverwrite, colors = losing) { Text(stringResource(R.string.overwrite)) }
                Button(onClick = onSaveCopy) { Text(stringResource(R.string.save_a_copy)) }
            }
        },
    )
}

/**
 * One row per list item of the whole document. Only the focused row is a field; the rest are the
 * same [Text] the viewer uses. Rows the [document] has loaded come from it; rows still on disk
 * come from the [viewer]'s page cache, drawn in a quieter colour, and a tap or a caret move onto
 * one loads the stretch around it first — so the list is the whole file, and only what the user
 * touches is ever held.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun EditRows(
    document: EditDocument,
    viewer: TextDocument,
    generation: Int,
    initialLine: Int,
    initialColumn: Int,
    chrome: PaddingValues,
    wrap: Boolean,
    scale: Float,
    readOnly: Boolean,
    focusRequester: FocusRequester,
    handle: EditorHandle,
    find: TextFind,
    onChanged: () -> Unit,
    onNotice: (EditorNotice, Throwable?) -> Unit,
    onFirstVisibleRow: (Int) -> Unit,
) {
    val startLine = initialLine.coerceIn(0, (document.size - 1).coerceAtLeast(0))
    val startText = document.rowText(startLine) ?: ""
    val startColumn = initialColumn.coerceIn(0, startText.length)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = startLine)
    val horizontal = rememberScrollState()
    // Every width measured so far belongs to the old size.
    var widest by remember(scale) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableIntStateOf(startLine) }
    var field by remember {
        mutableStateOf(TextFieldValue(startText, TextRange(startColumn)))
    }
    var anchorLine by remember { mutableIntStateOf(startLine) }
    var anchorCol by remember { mutableIntStateOf(startColumn) }
    var desiredColumn by remember { mutableIntStateOf(startColumn) }
    var fieldLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var fieldCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var loading by remember { mutableStateOf(false) }
    val textStyle = textRowStyle(MaterialTheme.typography.bodySmall, scale).copy(
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurface,
    )
    val diskStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val cursor = SolidColor(MaterialTheme.colorScheme.primary)
    val selectionColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current
    val minLine = 20.dp
    val rowCount = generation.let { document.size }
    val joinSwallow = remember {
        ImeJoinSwallow(JOIN_SWALLOW_MS) { SystemClock.uptimeMillis() }
    }
    val imeHasRange = remember { AtomicBoolean(false) }
    val extendHeld = remember { AtomicBoolean(false) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // Where focus waits while the field moves to another row. Taking the focused field out would
    // leave nothing focused, so Compose clears the view's focus and the system hides the keyboard,
    // only for the new row's field to show it again. Focus handed from one text field to another
    // keeps the keyboard up, so this is a text field too.
    val parking = remember { FocusRequester() }
    // The field takes focus when it appears. Not while someone types a query: it comes and goes
    // then as matches are scrolled to, and only a tap in the text brings the keyboard back to it.
    var takesFocus by remember { mutableStateOf(true) }
    LaunchedEffect(find.open, find.typing) {
        if (!find.open) takesFocus = true else if (find.typing) takesFocus = false
    }
    // The laid-out rows on screen, for finding a match's place in them.
    val layouts = remember { HashMap<Int, TextLayoutResult>() }
    val findStyle = textFindStyle()

    /**
     * Puts the field on [row]. Focus moves to [parking] while the old field is still there to
     * hand it over, and the new field takes it back once composed. [focused] changes first, so the
     * old field's blur edit misses its row check.
     *
     * The hand-over runs on the UI dispatcher, which the recomposition that removes the old field
     * waits behind. Called straight from a tap it would stop the old IME session at once but start
     * the parking one a dispatch later, and the keyboard's next-frame update would see only the
     * stop and hide it. Inside the dispatcher both land before that update, which then restarts
     * input instead.
     */
    fun focusRow(row: Int) {
        if (row == focused) return
        focused = row
        scope.launch { parking.requestFocus() }
    }

    fun caretNow() = EditCaret(focused, field.selection.end)
    fun anchorNow() = EditCaret(anchorLine, anchorCol)
    fun crossLine() = anchorLine != focused
    fun documentRangeCollapsed() =
        editDocumentRangeCollapsed(focused, anchorLine, field.selection.collapsed)

    fun fieldRange(text: String, caretCol: Int): TextRange =
        editFieldRange(text, focused, caretCol, anchorLine, anchorCol)

    fun runIme(block: () -> Boolean): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        mainHandler.post { block() }
        return true
    }

    /**
     * Loads the stretch around document row [row], which is still on disk, then calls [then]
     * with where the row's first character now is: its row index — rows above it may have
     * moved — and its column, which is past zero when the file row was a piece of a long line
     * and the editor's longer rows put several such pieces together. The caret row is kept
     * loaded and followed if the load moved it. One load at a time; a second request while one
     * is in flight is dropped, and the caller's next key or tap asks again.
     */
    fun ensureLoaded(row: Int, then: (Int, Int) -> Unit) {
        if (loading) return
        val fileRow = document.fileRow(row)
        if (fileRow < 0) {
            then(row, 0)
            return
        }
        loading = true
        scope.launch {
            val prepared = withContext(Dispatchers.IO) { runCatching { document.prepareLoad(fileRow) } }
            loading = false
            prepared.fold(
                onSuccess = { pending ->
                    if (pending == null) {
                        if (document.isLoaded(row)) then(row, 0)
                        return@fold
                    }
                    val sizeBefore = document.size
                    val firstVisible = listState.firstVisibleItemIndex
                    val loaded = document.install(pending, keepRow = focused)
                    if (loaded == null) {
                        onNotice(EditorNotice.LimitReached, null)
                        return@fold
                    }
                    if (loaded.keptRow >= 0 && loaded.keptRow != focused) {
                        val shift = loaded.keptRow - focused
                        focusRow(loaded.keptRow)
                        anchorLine += shift
                    }
                    // Rows that gained or lost neighbours above the viewport would slide the
                    // text under the reader; keep the same rows in view instead.
                    val delta = document.size - sizeBefore
                    if (delta != 0 && loaded.row < firstVisible) {
                        val offset = listState.firstVisibleItemScrollOffset
                        scope.launch { listState.scrollToItem((firstVisible + delta).coerceAtLeast(0), offset) }
                    }
                    onChanged()
                    then(loaded.row, loaded.column)
                },
                onFailure = {
                    if (isTextCodingFailure(it)) {
                        onNotice(EditorNotice.CannotDecode, it)
                    } else {
                        onNotice(EditorNotice.CannotRead, it)
                    }
                },
            )
        }
    }

    fun moveTo(line: Int, column: Int, keepDesired: Boolean = false, extend: Boolean = false) {
        val target = line.coerceIn(0, (document.size - 1).coerceAtLeast(0))
        val text = document.rowText(target)
        if (text == null) {
            // A selection reaches as far as what is loaded; a caret can go on and load its way.
            // [column] was meant against the file row as shown from disk; once loaded that row
            // may begin part way along a longer editor row.
            if (!extend) {
                ensureLoaded(target) { row, start ->
                    moveTo(row, editColumnAfterLoad(start, column), keepDesired)
                }
            }
            return
        }
        // And within one stretch: a shift-tap or long-press on another loaded stretch would put
        // disk rows inside the range, which copy and replace cannot see and would refuse as if
        // the size cap had been hit.
        if (!editExtendStaysInStretch(extend, target, document.loadedRange(anchorLine))) return
        val col = column.coerceIn(0, text.length)
        takesFocus = true
        focusRow(target)
        if (!extend) {
            anchorLine = target
            anchorCol = col
            field = TextFieldValue(text, TextRange(col))
        } else {
            field = TextFieldValue(text, fieldRange(text, col))
        }
        if (!keepDesired) desiredColumn = col
        fieldLayout = null
    }

    fun markJoin(previous: Boolean) = joinSwallow.mark(previous)

    fun applyJoin(caret: EditCaret?, previous: Boolean): Boolean {
        if (caret == null) return false
        markJoin(previous)
        onChanged()
        moveTo(caret.line, caret.column)
        return true
    }

    fun tryJoin(beforeLength: Int, afterLength: Int): Boolean {
        if (readOnly || !editTryJoinAtEdge(
                field.selection.collapsed,
                crossLine(),
                field.selection.start,
                field.text.length,
                beforeLength,
                afterLength,
            )
        ) {
            return false
        }
        val previous = beforeLength > 0 && field.selection.start == 0
        val caret = if (previous) document.mergeWithPrevious(focused) else document.mergeWithNext(focused)
        if (caret == null) {
            // The character to delete is on the far side of a row still on disk: bring that row
            // in, and the next press of the same key finds it there.
            val neighbour = if (previous) focused - 1 else focused + 1
            if (neighbour in 0 until document.size && !document.isLoaded(neighbour)) {
                ensureLoaded(neighbour) { _, _ -> }
                return true
            }
            return false
        }
        return applyJoin(caret, previous)
    }

    fun selectedText(): String = document.textInRange(anchorNow(), caretNow()) ?: ""

    fun copySelection(): Boolean {
        val text = selectedText()
        if (text.isEmpty()) return false
        clipboard.setText(AnnotatedString(text))
        return true
    }

    fun replaceSelection(insert: String): Boolean {
        val caret = document.replaceRange(anchorNow(), caretNow(), insert)
        if (caret == null) {
            onNotice(EditorNotice.LimitReached, null)
            return false
        }
        onChanged()
        moveTo(caret.line, caret.column)
        return true
    }

    fun deleteSelection(): Boolean {
        if (readOnly) return false
        return replaceSelection("")
    }

    fun cutSelection(): Boolean {
        if (readOnly) return false
        if (!copySelection()) return false
        return deleteSelection()
    }

    /** All of the loaded stretch the caret is in — what "all" can mean without reading the disk. */
    fun selectAll(): Boolean {
        val range = document.loadedRange(focused) ?: return false
        anchorLine = range.first
        anchorCol = 0
        moveTo(range.last, Int.MAX_VALUE, extend = true)
        return true
    }

    fun pasteClipboard(): Boolean {
        if (readOnly) return false
        val text = clipboard.getText()?.text ?: return false
        return replaceSelection(text)
    }

    fun undo(): Boolean {
        if (readOnly) return false
        val caret = document.undo() ?: return false
        onChanged()
        moveTo(caret.line, caret.column)
        return true
    }

    fun redo(): Boolean {
        if (readOnly) return false
        val caret = document.redo() ?: return false
        onChanged()
        moveTo(caret.line, caret.column)
        return true
    }

    fun selectMatch(from: TextMatch, length: Int) {
        fun place(row: Int, column: Int) {
            // Rows can be broken elsewhere once loaded, and a match may run over a break.
            fun onward(from: EditCaret, by: Int): EditCaret {
                var line = from.line
                var col = from.column + by
                while (true) {
                    val text = document.rowText(line) ?: break
                    if (col <= text.length || document.rowText(line + 1) == null) break
                    col -= text.length
                    line++
                }
                return EditCaret(line, col)
            }
            val start = onward(EditCaret(row, 0), column)
            val end = onward(start, length)
            moveTo(start.line, start.column)
            moveTo(end.line, end.column, extend = true)
        }
        if (document.isLoaded(from.row)) {
            place(from.row, from.column)
        } else {
            ensureLoaded(from.row) { row, start -> place(row, editColumnAfterLoad(start, from.column)) }
        }
    }

    SideEffect {
        handle.undo = { undo() }
        handle.redo = { redo() }
        handle.caret = {
            if (crossLine() && anchorLine < focused) TextMatch(anchorLine, anchorCol)
            else TextMatch(focused, field.selection.min)
        }
        handle.select = { from, length -> selectMatch(from, length) }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .collect { onFirstVisibleRow(document.nearestFileRow(it)) }
    }
    LaunchedEffect(wrap) {
        fieldLayout = null
        if (wrap) widest = 0
    }

    val performMenu = rememberUpdatedState<(Int) -> Boolean> { id ->
        when (id) {
            android.R.id.copy -> copySelection()
            android.R.id.cut -> cutSelection()
            android.R.id.paste -> pasteClipboard()
            android.R.id.selectAll -> selectAll()
            else -> false
        }
    }
    fun deleteSelectionOrJoin(before: Int, after: Int): Boolean {
        if (!documentRangeCollapsed()) {
            val ok = deleteSelection()
            if (ok) markJoin(previous = before > 0)
            return ok
        }
        return tryJoin(before, after)
    }
    val handleImeDelete = rememberUpdatedState<(Int, Int) -> Boolean> { before, after ->
        if (readOnly) return@rememberUpdatedState false
        if (editSwallowImeJoinDuplicate(before, after, joinSwallow)) {
            return@rememberUpdatedState true
        }
        deleteSelectionOrJoin(before, after)
    }
    val handleKeyDelete = rememberUpdatedState<(Int, Int) -> Boolean> { before, after ->
        if (readOnly) return@rememberUpdatedState false
        deleteSelectionOrJoin(before, after)
    }
    val wrapLatest = rememberUpdatedState(wrap)
    val insertNewline = rememberUpdatedState {
        if (readOnly) false else replaceSelection("\n")
    }
    val systemToolbar = LocalTextToolbar.current
    val copyLatest = rememberUpdatedState { copySelection() }
    val cutLatest = rememberUpdatedState { cutSelection() }
    val pasteLatest = rememberUpdatedState { pasteClipboard() }
    val selectAllLatest = rememberUpdatedState { selectAll() }
    val editToolbar = remember(systemToolbar) {
        object : TextToolbar {
            override val status get() = systemToolbar.status
            override fun hide() = systemToolbar.hide()
            override fun showMenu(
                rect: androidx.compose.ui.geometry.Rect,
                onCopyRequested: (() -> Unit)?,
                onPasteRequested: (() -> Unit)?,
                onCutRequested: (() -> Unit)?,
                onSelectAllRequested: (() -> Unit)?,
            ) {
                systemToolbar.showMenu(
                    rect,
                    onCopyRequested = onCopyRequested?.let { { copyLatest.value() } },
                    onPasteRequested = onPasteRequested?.let { { pasteLatest.value() } },
                    onCutRequested = onCutRequested?.let { { cutLatest.value() } },
                    onSelectAllRequested = { selectAllLatest.value() },
                )
            }
        }
    }
    // Only the flag is kept up to date every frame; the text itself is assembled when the IME
    // asks, so a selection spanning many rows is not joined on every keystroke for nobody.
    SideEffect { imeHasRange.set(!documentRangeCollapsed()) }
    val selectedTextLatest = rememberUpdatedState { selectedText() }
    val imeInterceptor = remember {
        PlatformTextInputInterceptor { request, next ->
            next.startInputMethod(
                object : PlatformTextInputMethodRequest {
                    override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                        val base = request.createInputConnection(outAttributes)
                        // Wrap-off uses singleLine so the row does not soft-wrap; that IME
                        // treats Enter as an action. Advertise a multi-line editor instead.
                        editImeWantNewline(outAttributes)
                        return object : InputConnectionWrapper(base, true) {
                            override fun performEditorAction(editorAction: Int): Boolean = runIme {
                                if (!wrapLatest.value && insertNewline.value()) {
                                    true
                                } else {
                                    base.performEditorAction(editorAction)
                                }
                            }

                            override fun deleteSurroundingText(
                                beforeLength: Int,
                                afterLength: Int,
                            ): Boolean = runIme {
                                if (handleImeDelete.value(beforeLength, afterLength)) {
                                    true
                                } else {
                                    base.deleteSurroundingText(beforeLength, afterLength)
                                }
                            }

                            override fun deleteSurroundingTextInCodePoints(
                                beforeLength: Int,
                                afterLength: Int,
                            ): Boolean = runIme {
                                if (handleImeDelete.value(beforeLength, afterLength)) {
                                    true
                                } else {
                                    base.deleteSurroundingTextInCodePoints(
                                        beforeLength,
                                        afterLength,
                                    )
                                }
                            }

                            override fun performContextMenuAction(id: Int): Boolean = runIme {
                                if (performMenu.value(id)) {
                                    true
                                } else {
                                    base.performContextMenuAction(id)
                                }
                            }

                            override fun getSelectedText(flags: Int): CharSequence? {
                                if (imeHasRange.get()) {
                                    val text = selectedTextLatest.value()
                                    if (text.isNotEmpty()) return text
                                }
                                return base.getSelectedText(flags)
                            }
                        }
                    }
                },
            )
        }
    }

    val documentHasRange = !documentRangeCollapsed()
    val crossCollapsed = crossLine() && field.selection.collapsed
    LaunchedEffect(
        documentHasRange,
        crossCollapsed,
        fieldCoords,
        fieldLayout,
        field.selection.end,
        readOnly,
    ) {
        if (!documentHasRange) {
            editToolbar.hide()
            return@LaunchedEffect
        }
        if (!crossCollapsed) return@LaunchedEffect
        val layout = fieldLayout
        val coords = fieldCoords
        if (layout == null || coords == null || !coords.isAttached) return@LaunchedEffect
        val off = field.selection.end.coerceIn(0, layout.layoutInput.text.length)
        val local = layout.getCursorRect(off)
        val rect = Rect(coords.localToRoot(local.topLeft), coords.localToRoot(local.bottomRight))
        if (rect.isEmpty) return@LaunchedEffect
        editToolbar.showMenu(
            rect,
            onCopyRequested = { copyLatest.value() },
            onPasteRequested = if (readOnly) null else ({ pasteLatest.value() }),
            onCutRequested = if (readOnly) null else ({ cutLatest.value() }),
            onSelectAllRequested = { selectAllLatest.value() },
        )
    }
    DisposableEffect(editToolbar) {
        onDispose { editToolbar.hide() }
    }
    LaunchedEffect(focused, listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val viewport = info.viewportEndOffset - info.viewportStartOffset
            val layout = fieldLayout
            val caret = field.selection.end
            val cursor = layout?.let { tl ->
                if (tl.layoutInput.text.text != field.text) {
                    null
                } else {
                    val off = caret.coerceIn(0, tl.layoutInput.text.length)
                    tl.getCursorRect(off)
                }
            }
            viewport to cursor
        }.collect { (viewport, cursor) ->
            if (viewport <= 0) return@collect
            // The keyboard coming up for a query must not scroll back to the caret.
            if (find.open && !takesFocus) return@collect
            val vis = listState.layoutInfo.visibleItemsInfo
            if (vis.none { it.index == focused }) {
                val first = vis.minByOrNull { it.index }
                val last = vis.maxByOrNull { it.index }
                val px = if (first != null && last != null) {
                    editOffscreenRevealPx(
                        focused,
                        first.index,
                        first.size,
                        last.index,
                        last.size,
                    )
                } else {
                    null
                }
                if (px != null) listState.scrollBy(px.toFloat())
                else listState.scrollToItem(focused)
                if (listState.layoutInfo.visibleItemsInfo.none { it.index == focused }) {
                    listState.scrollToItem(focused)
                }
            }
            val item = snapshotFlow {
                listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == focused && it.size > 0 }
            }.first { it != null } ?: return@collect
            val layout = listState.layoutInfo
            val usableTop = layout.viewportStartOffset + layout.beforeContentPadding
            val usableBottom = layout.viewportEndOffset - layout.afterContentPadding
            val usable = (usableBottom - usableTop).coerceAtLeast(1)
            val top: Int
            val bottom: Int
            if (item.size < usable) {
                top = item.offset
                bottom = item.offset + item.size
            } else if (cursor != null) {
                top = item.offset + cursor.top.roundToInt()
                bottom = item.offset + cursor.bottom.roundToInt()
            } else {
                return@collect
            }
            val delta = editKeepInViewDelta(top, bottom, usableTop, usableBottom)
            if (abs(delta) > 1) listState.scrollBy(delta.toFloat())
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val contentWidth = with(density) { maxOf(widest, constraints.maxWidth).toDp() }
        val padPx = with(density) { 12.dp.roundToPx() }
        RevealMatch(find, listState, horizontal, layouts, headers = 0, margin = padPx)
        LaunchedEffect(wrap, field.selection.end, fieldLayout, constraints.maxWidth) {
            if (wrap) return@LaunchedEffect
            val layout = fieldLayout ?: return@LaunchedEffect
            if (layout.layoutInput.text.text != field.text) return@LaunchedEffect
            val viewport = constraints.maxWidth
            if (viewport <= 0) return@LaunchedEffect
            val off = field.selection.end.coerceIn(0, layout.layoutInput.text.length)
            val caret = padPx + layout.getCursorRect(off).center.x.roundToInt()
            val target = editKeepCaretScrolled(caret, horizontal.value, viewport, padPx)
                ?: return@LaunchedEffect
            horizontal.scrollTo(target.coerceAtMost(horizontal.maxValue.coerceAtLeast(0)))
        }
        // Holds focus for a frame or two while the field changes rows; anything typed into it
        // meanwhile is dropped. Its keyboard options are the field's, so the keyboard keeps its
        // layout through the hand-over.
        BasicTextField(
            value = "",
            onValueChange = {},
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                imeAction = ImeAction.None,
            ),
            modifier = Modifier
                .size(0.dp)
                .focusRequester(parking)
                .clearAndSetSemantics {},
        )
        Box(
            if (wrap) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().horizontalScroll(horizontal),
        ) {
        LazyColumn(
            if (wrap) {
                Modifier.fillMaxSize()
            } else {
                Modifier
                    .fillMaxHeight()
                    .widthIn(min = contentWidth)
                    .onSizeChanged { if (it.width > widest) widest = it.width }
            },
            state = listState,
            contentPadding = PaddingValues(
                top = chrome.calculateTopPadding() + 8.dp,
                bottom = chrome.calculateBottomPadding() + 8.dp,
            ),
        ) {
            items(rowCount) { i ->
                DisposableEffect(i) { onDispose { layouts.remove(i) } }
                fun shownText(row: Int): String? =
                    document.rowText(row) ?: document.fileRow(row).takeIf { it >= 0 }?.let { viewer.row(it) }
                val rowMod = Modifier
                    .heightIn(min = minLine)
                    .padding(horizontal = 12.dp)
                    .then(if (wrap) Modifier.fillMaxWidth() else Modifier.width(IntrinsicSize.Max))
                if (i == focused) {
                    CompositionLocalProvider(LocalTextToolbar provides editToolbar) {
                    InterceptPlatformTextInput(imeInterceptor) {
                        BasicTextField(
                            value = field,
                            onValueChange = { next ->
                                if (i != focused) return@BasicTextField
                                if (next.text == field.text) {
                                    if (editCollapseCrossLineOnCaretMove(
                                            next.selection.collapsed,
                                            crossLine(),
                                            extendHeld.get(),
                                        )
                                    ) {
                                        moveTo(focused, next.selection.end)
                                        return@BasicTextField
                                    }
                                    field = next
                                    desiredColumn = next.selection.end
                                    if (!crossLine()) {
                                        anchorCol = next.selection.start
                                    }
                                    return@BasicTextField
                                }
                                if (readOnly) return@BasicTextField
                                if (crossLine()) {
                                    val insert = textFieldReplacement(
                                        field.text,
                                        field.selection,
                                        next.text,
                                    ) ?: return@BasicTextField
                                    replaceSelection(insert)
                                    return@BasicTextField
                                }
                                val caret = document.replace(i, next.text, next.selection.start)
                                if (caret == null) {
                                    // Over the size cap: the keystroke is dropped, and said so.
                                    onNotice(EditorNotice.LimitReached, null)
                                    return@BasicTextField
                                }
                                if (caret.line != i || next.text.contains('\n')) {
                                    onChanged()
                                    moveTo(caret.line, caret.column)
                                } else {
                                    field = next
                                    anchorLine = i
                                    anchorCol = next.selection.start
                                    desiredColumn = next.selection.start
                                    onChanged()
                                }
                            },
                            readOnly = readOnly,
                            textStyle = textStyle,
                            // A new one for each change in the search: the field keeps what the
                            // last one made of its text.
                            visualTransformation = remember(find.open, find.matches, find.current, i, findStyle) {
                                if (!find.open) {
                                    VisualTransformation.None
                                } else {
                                    VisualTransformation {
                                        TransformedText(
                                            find.mark(i, it, findStyle) { shownText(i - 1) },
                                            OffsetMapping.Identity,
                                        )
                                    }
                                }
                            },
                            cursorBrush = cursor,
                            singleLine = !wrap,
                            maxLines = if (wrap) Int.MAX_VALUE else 1,
                            onTextLayout = {
                                fieldLayout = it
                                layouts[i] = it
                            },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                imeAction = ImeAction.None,
                            ),
                            modifier = rowMod
                                .focusRequester(focusRequester)
                                .onGloballyPositioned { fieldCoords = it }
                                .pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            extendHeld.set(event.keyboardModifiers.isPointerShiftPressed)
                                        }
                                    }
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.key == Key.ShiftLeft || event.key == Key.ShiftRight) {
                                        extendHeld.set(event.type != KeyEventType.KeyUp)
                                        return@onPreviewKeyEvent false
                                    }
                                    if (event.type != KeyEventType.KeyDown) {
                                        return@onPreviewKeyEvent false
                                    }
                                    extendHeld.set(event.isShiftPressed)
                                    val shortcut = event.isCtrlPressed || event.isMetaPressed
                                    if (shortcut) {
                                        return@onPreviewKeyEvent when (event.key) {
                                            Key.C -> copySelection()
                                            Key.X -> cutSelection()
                                            Key.V -> pasteClipboard()
                                            Key.A -> selectAll()
                                            Key.Z -> if (event.isShiftPressed) redo() else undo()
                                            Key.Y -> redo()
                                            else -> false
                                        }
                                    }
                                    if (readOnly) return@onPreviewKeyEvent false
                                    when (event.key) {
                                        Key.Enter, Key.NumPadEnter ->
                                            if (wrap) false else replaceSelection("\n")
                                        Key.Backspace -> handleKeyDelete.value(1, 0)
                                        Key.Delete -> handleKeyDelete.value(0, 1)
                                        Key.DirectionLeft -> {
                                            val extend = event.isShiftPressed
                                            if (!extend && !field.selection.collapsed && !crossLine()) {
                                                false
                                            } else if (field.selection.end == 0) {
                                                if (focused == 0) {
                                                    true
                                                } else {
                                                    moveTo(focused - 1, Int.MAX_VALUE, extend = extend)
                                                    true
                                                }
                                            } else {
                                                false
                                            }
                                        }
                                        Key.DirectionRight -> {
                                            val extend = event.isShiftPressed
                                            if (!extend && !field.selection.collapsed && !crossLine()) {
                                                false
                                            } else if (field.selection.end == field.text.length) {
                                                if (focused >= document.size - 1) {
                                                    true
                                                } else {
                                                    moveTo(focused + 1, 0, extend = extend)
                                                    true
                                                }
                                            } else {
                                                false
                                            }
                                        }
                                        Key.DirectionUp -> {
                                            val extend = event.isShiftPressed
                                            if (!extend && !field.selection.collapsed && !crossLine()) {
                                                false
                                            } else {
                                                val layout = fieldLayout
                                                val onFirstVisual = layout != null &&
                                                    layout.getLineForOffset(
                                                        field.selection.end.coerceIn(
                                                            0,
                                                            layout.layoutInput.text.length,
                                                        ),
                                                    ) == 0
                                                if (!editMoveToAdjacentLine(
                                                        layout?.layoutInput?.text?.text,
                                                        field.text,
                                                        onFirstVisual,
                                                    )
                                                ) {
                                                    false
                                                } else if (focused == 0) {
                                                    if (extend) {
                                                        moveTo(0, 0, keepDesired = true, extend = true)
                                                    }
                                                    true
                                                } else {
                                                    moveTo(
                                                        focused - 1,
                                                        desiredColumn,
                                                        keepDesired = true,
                                                        extend = extend,
                                                    )
                                                    true
                                                }
                                            }
                                        }
                                        Key.DirectionDown -> {
                                            val extend = event.isShiftPressed
                                            if (!extend && !field.selection.collapsed && !crossLine()) {
                                                false
                                            } else {
                                                val layout = fieldLayout
                                                val onLastVisual = layout != null &&
                                                    layout.getLineForOffset(
                                                        field.selection.end.coerceIn(
                                                            0,
                                                            layout.layoutInput.text.length,
                                                        ),
                                                    ) == layout.lineCount - 1
                                                if (!editMoveToAdjacentLine(
                                                        layout?.layoutInput?.text?.text,
                                                        field.text,
                                                        onLastVisual,
                                                    )
                                                ) {
                                                    false
                                                } else if (focused >= document.size - 1) {
                                                    if (extend) {
                                                        moveTo(
                                                            focused,
                                                            Int.MAX_VALUE,
                                                            keepDesired = true,
                                                            extend = true,
                                                        )
                                                    }
                                                    true
                                                } else {
                                                    moveTo(
                                                        focused + 1,
                                                        desiredColumn,
                                                        keepDesired = true,
                                                        extend = extend,
                                                    )
                                                    true
                                                }
                                            }
                                        }
                                        else -> false
                                    }
                                },
                        )
                        LaunchedEffect(takesFocus) {
                            if (!takesFocus) return@LaunchedEffect
                            val started = SystemClock.uptimeMillis()
                            while (SystemClock.uptimeMillis() - started < EDITOR_FOCUS_GIVE_UP_MS) {
                                val focusedNow = runCatching {
                                    focusRequester.requestFocus()
                                }.getOrDefault(false)
                                if (focusedNow) {
                                    keyboard?.show()
                                    break
                                }
                                delay(EDITOR_FOCUS_RETRY_MS)
                            }
                        }
                    }
                    }
                } else {
                    var layout by remember(i) { mutableStateOf<TextLayoutResult?>(null) }
                    val loadedText = document.rowText(i)
                    val fileRow = if (loadedText == null) document.fileRow(i) else -1
                    if (fileRow >= 0) {
                        SideEffect { viewer.request(fileRow) }
                    }
                    val text = loadedText ?: (if (fileRow >= 0) viewer.row(fileRow) else null) ?: ""
                    Text(
                        find.mark(
                            i,
                            editSelectionOnLine(
                                text,
                                i,
                                anchorNow(),
                                caretNow(),
                                selectionColor,
                            ),
                            findStyle,
                        ) { shownText(i - 1) },
                        style = if (loadedText != null) textStyle else diskStyle,
                        softWrap = wrap,
                        maxLines = if (wrap) Int.MAX_VALUE else 1,
                        modifier = rowMod.pointerInput(i, readOnly) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val slop = viewConfiguration.touchSlop
                                val start = down.position
                                val shift = currentEvent.keyboardModifiers.isPointerShiftPressed
                                var pastSlop = false
                                val up: PointerInputChange? = withTimeoutOrNull(
                                    viewConfiguration.longPressTimeoutMillis,
                                ) {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: continue
                                        if ((change.position - start).getDistance() > slop) {
                                            pastSlop = true
                                            return@withTimeoutOrNull null
                                        }
                                        if (change.changedToUp()) return@withTimeoutOrNull change
                                    }
                                    @Suppress("UNREACHABLE_CODE")
                                    null
                                }
                                if (pastSlop || readOnly) return@awaitEachGesture
                                if (up != null) {
                                    up.consume()
                                    val col = layout?.getOffsetForPosition(up.position) ?: 0
                                    moveTo(i, col, extend = shift)
                                } else if (currentEvent.changes.any { it.pressed }) {
                                    currentEvent.changes.forEach { it.consume() }
                                    val col = layout?.getOffsetForPosition(down.position) ?: 0
                                    moveTo(i, col, extend = true)
                                    waitForUpOrCancellation()
                                }
                            }
                        },
                        onTextLayout = {
                            layout = it
                            layouts[i] = it
                        },
                    )
                }
            }
        }
        }
        ViewerScrollbar(
            listState,
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = chrome.calculateTopPadding(), bottom = chrome.calculateBottomPadding()),
        )
    }
}

/** List index for [TextRows]: headers stay on screen when opening at row 0. */
internal fun textRowsInitialListIndex(initialRow: Int, headerCount: Int): Int =
    if (initialRow <= 0) 0 else initialRow + headerCount.coerceAtLeast(0)

/** Wait to create list state until the restored document row exists, or the scan has finished. */
internal fun textRowsRestoreReady(rowCount: Int, initialRow: Int, complete: Boolean): Boolean =
    complete || rowCount > initialRow.coerceAtLeast(0)

/** Pixels to scrollBy when the caret row is just off-screen; null means jump to the item. */
internal fun editOffscreenRevealPx(
    focused: Int,
    firstIndex: Int,
    firstSize: Int,
    lastIndex: Int,
    lastSize: Int,
): Int? = when (focused) {
    lastIndex + 1 -> lastSize.coerceAtLeast(1)
    firstIndex - 1 -> -firstSize.coerceAtLeast(1)
    else -> null
}

/** Scroll delta that brings [top, bottom) into [usableTop, usableBottom), or 0 if already in view. */
internal fun editKeepInViewDelta(
    top: Int,
    bottom: Int,
    usableTop: Int,
    usableBottom: Int,
): Int {
    val usable = (usableBottom - usableTop).coerceAtLeast(1)
    return when {
        bottom - top >= usable -> top - usableTop
        top < usableTop -> top - usableTop
        bottom > usableBottom -> bottom - usableBottom
        else -> 0
    }
}

/**
 * IME flags a multi-line EditText uses, so software Enter is a newline even when
 * the Compose field is [singleLine] (wrap off: one visual row, no soft wrap).
 */
internal fun editImeNewlineInputType(inputType: Int): Int =
    if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT) {
        inputType or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    } else {
        inputType
    }

internal fun editImeNewlineImeOptions(imeOptions: Int): Int =
    (imeOptions and EditorInfo.IME_MASK_ACTION.inv()) or
        EditorInfo.IME_ACTION_NONE or
        EditorInfo.IME_FLAG_NO_ENTER_ACTION

internal fun editImeWantNewline(info: EditorInfo) {
    info.inputType = editImeNewlineInputType(info.inputType)
    info.imeOptions = editImeNewlineImeOptions(info.imeOptions)
}

/** New scroll offset that keeps [caret] in [viewStart, viewStart + viewSize), or null. */
internal fun editKeepCaretScrolled(
    caret: Int,
    viewStart: Int,
    viewSize: Int,
    margin: Int,
): Int? {
    if (viewSize <= 0) return null
    val pad = margin.coerceAtMost(viewSize / 2)
    val viewEnd = viewStart + viewSize
    val lo = (caret - pad).coerceAtLeast(0)
    val hi = caret + pad
    return when {
        lo < viewStart -> lo
        hi > viewEnd -> (hi - viewSize).coerceAtLeast(0)
        else -> null
    }
}

/**
 * Insert implied by a TextField replacing [selection] in [old] with [next].
 * Null when [next] is not prefix + insert + suffix, so the caller can ignore
 * the edit instead of deleting the document range.
 */
internal fun textFieldReplacement(old: String, selection: TextRange, next: String): String? {
    val min = selection.min.coerceIn(0, old.length)
    val max = selection.max.coerceIn(0, old.length)
    val prefix = old.substring(0, min)
    val suffix = old.substring(max)
    return if (next.startsWith(prefix) && next.endsWith(suffix) &&
        next.length >= prefix.length + suffix.length
    ) {
        next.substring(prefix.length, next.length - suffix.length)
    } else {
        null
    }
}

/**
 * Selection the focused row reports to the IME. A document range that ends at
 * column 0 (or starts at the end of an earlier row) is collapsed here — the
 * newline lives between rows — even though [editDocumentRangeCollapsed] is false.
 */
internal fun editFieldRange(
    text: String,
    focusedLine: Int,
    caretCol: Int,
    anchorLine: Int,
    anchorCol: Int,
): TextRange {
    val col = caretCol.coerceIn(0, text.length)
    if (anchorLine == focusedLine) {
        return TextRange(anchorCol.coerceIn(0, text.length), col)
    }
    val other = if (focusedLine > anchorLine) 0 else text.length
    return TextRange(other, col)
}

internal fun editDocumentRangeCollapsed(
    focusedLine: Int,
    anchorLine: Int,
    fieldSelectionCollapsed: Boolean,
): Boolean = anchorLine == focusedLine && fieldSelectionCollapsed

/**
 * A selection may only grow within the loaded stretch its anchor is in ([anchorStretch], the
 * document rows of that stretch): [EditDocument.textInRange] and [EditDocument.replaceRange]
 * work on one stretch, so a range with disk rows inside it could neither be copied nor typed
 * over. A plain caret move is never held back.
 */
internal fun editExtendStaysInStretch(extend: Boolean, target: Int, anchorStretch: IntRange?): Boolean =
    !extend || (anchorStretch != null && target in anchorStretch)

/** A tap or non-shift caret move in the focused row must not keep a sticky multi-line range. */
internal fun editCollapseCrossLineOnCaretMove(
    fieldSelectionCollapsed: Boolean,
    crossLine: Boolean,
    extend: Boolean,
): Boolean = fieldSelectionCollapsed && crossLine && !extend

/**
 * Column to put the caret at once the row it was headed for has been loaded. [column] was
 * meant against the file row as the viewer showed it; that row's text now begins at
 * [loadedColumn] of an editor row, which for a long line may hold several file rows. An
 * end-of-row request ([Int.MAX_VALUE]) stays one.
 */
internal fun editColumnAfterLoad(loadedColumn: Int, column: Int): Int =
    (loadedColumn.toLong() + column).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/**
 * Up/Down leave this field only when layout matches the current text and the caret
 * is already on the first/last visual line. Null/stale layout is not an edge.
 */
internal fun editMoveToAdjacentLine(
    layoutText: String?,
    fieldText: String,
    onVisualEdge: Boolean,
): Boolean = layoutText != null && layoutText == fieldText && onVisualEdge

/** Join only at the start (Backspace) or end (Delete) of a collapsed single-line caret. */
internal fun editTryJoinAtEdge(
    selectionCollapsed: Boolean,
    crossLine: Boolean,
    column: Int,
    lineLength: Int,
    beforeLength: Int,
    afterLength: Int,
): Boolean {
    if (!selectionCollapsed || crossLine) return false
    if (beforeLength > 0 && column == 0) return true
    if (afterLength > 0 && column == lineLength) return true
    return false
}

/** IME-only join duplicate. Hardware keys must not consult this. */
internal fun editSwallowImeJoinDuplicate(
    beforeLength: Int,
    afterLength: Int,
    swallow: ImeJoinSwallow,
): Boolean = (beforeLength > 0 && swallow.swallow(previous = true)) ||
    (afterLength > 0 && swallow.swallow(previous = false))

/** One-shot join duplicate. Survives composition; expires after [windowMs]. */
internal class ImeJoinSwallow(
    private val windowMs: Long,
    private val now: () -> Long,
) {
    private val backspace = AtomicBoolean(false)
    private val delete = AtomicBoolean(false)
    private val lastBackspaceAt = AtomicLong(0)
    private val lastDeleteAt = AtomicLong(0)

    fun mark(previous: Boolean) {
        if (previous) {
            backspace.set(true)
            lastBackspaceAt.set(now())
        } else {
            delete.set(true)
            lastDeleteAt.set(now())
        }
    }

    fun swallow(previous: Boolean): Boolean {
        val flag = if (previous) backspace else delete
        val stamp = if (previous) lastBackspaceAt else lastDeleteAt
        if (!flag.compareAndSet(true, false)) return false
        return now() - stamp.get() < windowMs
    }
}

internal data class EditLineHighlight(val start: Int, val end: Int, val extraSpace: Boolean)

/**
 * Highlight on [line] for a possibly multi-line range, as `[start, end)` in a
 * string that is the row plus a trailing space when the newline after it is
 * selected. Null if this row has nothing to paint.
 */
internal fun editLineHighlight(
    textLength: Int,
    line: Int,
    anchor: EditCaret,
    caret: EditCaret,
): EditLineHighlight? {
    val from: EditCaret
    val to: EditCaret
    if (anchor.line < caret.line || (anchor.line == caret.line && anchor.column <= caret.column)) {
        from = anchor
        to = caret
    } else {
        from = caret
        to = anchor
    }
    if (from.line == to.line || line !in from.line..to.line) return null
    val start = (if (line == from.line) from.column else 0).coerceIn(0, textLength)
    val end = (if (line == to.line) to.column else textLength).coerceIn(0, textLength)
    val extraSpace = line < to.line
    val paintEnd = if (extraSpace) textLength + 1 else end
    val paintStart = start.coerceAtMost(paintEnd)
    if (paintStart >= paintEnd) return null
    return EditLineHighlight(paintStart, paintEnd, extraSpace)
}

private fun editSelectionOnLine(
    text: String,
    line: Int,
    anchor: EditCaret,
    caret: EditCaret,
    color: Color,
): AnnotatedString {
    val highlight = editLineHighlight(text.length, line, anchor, caret) ?: return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        if (highlight.extraSpace) append(' ')
        addStyle(SpanStyle(background = color), highlight.start, highlight.end)
    }
}

/**
 * One row per list item, decoded from the document's page cache as it scrolls past.
 *
 * Unwrapped by default: a line runs off the right edge and the list scrolls sideways as a whole, so
 * indentation and column alignment survive — which is the only way XML, JSON or source reads as it
 * was written. What that costs is knowing how wide to be: finding the longest line means laying out
 * every row, and not doing that is why this viewer opens a gigabyte at once. So the width is the
 * widest row laid out *so far*, and it only ever grows. Growing costs one re-layout when a longer
 * line first comes into view; shrinking would slide the text sideways under a reader who scrolled
 * into a narrow stretch of the file, so it is never allowed. The floor is the window's own width,
 * or the list would only take scroll gestures over the strip its text happens to cover.
 *
 * With [wrap] on, rows break to the window instead and there is nothing to scroll sideways.
 *
 * Notices ride along as the first items so they scroll away with the text instead of pinning it.
 *
 * Selection is per row, which is what a list of rows can offer: copying spans of rows joins them
 * with newlines, so a line long enough to have been broken up comes back with a break in it, and
 * "select all" reaches as far as the rows that are composed. The alternative — one text holding the
 * document — is the thing this viewer exists to avoid.
 */
@Composable
private fun TextRows(
    entry: XEntry,
    document: TextDocument,
    rowCount: Int,
    chrome: PaddingValues,
    wrap: Boolean,
    scale: Float,
    find: TextFind,
    initialRow: Int,
    onFirstVisibleRow: (Int) -> Unit,
) {
    val headerCount =
        (if (document.error.value != null) 1 else 0) +
            (if (document.axml.value) 1 else 0) +
            (if (document.truncated.value) 1 else 0)
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = textRowsInitialListIndex(initialRow, headerCount),
    )
    val horizontal = rememberScrollState()
    LaunchedEffect(listState) {
        snapshotFlow {
            var headers = 0
            if (document.error.value != null) headers++
            if (document.axml.value) headers++
            if (document.truncated.value) headers++
            (listState.firstVisibleItemIndex - headers).coerceAtLeast(0)
        }.collect { onFirstVisibleRow(it) }
    }
    // Every width measured so far belongs to the old size.
    var widest by remember(scale) { mutableIntStateOf(0) }
    val baseStyle = MaterialTheme.typography.bodySmall
    val rowStyle = remember(baseStyle, wrap, scale) {
        val scaled = textRowStyle(baseStyle, scale)
        // Hanging indent, and only where it means something: what a line wraps onto stays
        // distinguishable from the next line, which is most of what unwrapped text gives for free.
        if (wrap) scaled.copy(textIndent = TextIndent(restLine = 16.sp * scale)) else scaled
    }
    val layouts = remember { HashMap<Int, TextLayoutResult>() }
    val findStyle = textFindStyle()
    RevealMatch(
        find,
        listState,
        horizontal,
        layouts,
        headers = headerCount,
        margin = with(LocalDensity.current) { 12.dp.roundToPx() },
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val contentWidth = with(LocalDensity.current) { maxOf(widest, constraints.maxWidth).toDp() }
        val rowModifier = if (wrap) {
            Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        } else {
            Modifier.padding(horizontal = 12.dp)
        }
        SelectionContainer {
            Box(
                (if (wrap) Modifier.fillMaxSize()
                else Modifier.fillMaxSize().horizontalScroll(horizontal))
                    .testTag("xfiles_viewer_body"),
            ) {
                LazyColumn(
                    if (wrap) {
                        Modifier.fillMaxSize()
                    } else {
                        // Measured against an unbounded width, so the list comes out as wide as its
                        // widest composed row — with the running maximum as a floor, which is what
                        // keeps the sideways offset still when that row scrolls out of sight.
                        Modifier
                            .fillMaxHeight()
                            .widthIn(min = contentWidth)
                            .onSizeChanged { if (it.width > widest) widest = it.width }
                    },
                    state = listState,
                    contentPadding = PaddingValues(
                        top = chrome.calculateTopPadding() + 8.dp,
                        bottom = chrome.calculateBottomPadding() + 8.dp,
                    ),
                ) {
                    document.error.value?.let { message ->
                        item {
                            TextBanner(
                                message,
                                MaterialTheme.colorScheme.errorContainer,
                                contentWidth,
                                wrap,
                            )
                        }
                    }
                    if (document.axml.value) {
                        item {
                            TextBanner(
                                stringResource(R.string.decoded_binary_xml),
                                MaterialTheme.colorScheme.secondaryContainer,
                                contentWidth,
                                wrap,
                            )
                        }
                    }
                    if (document.truncated.value) {
                        item {
                            TextBanner(
                                stringResource(R.string.showing_first_8_mb, entry.name),
                                MaterialTheme.colorScheme.tertiaryContainer,
                                contentWidth,
                                wrap,
                            )
                        }
                    }
                    items(rowCount) { row ->
                        // Re-requests after eviction too: SideEffect runs on every recomposition and
                        // request() is a no-op for a cached or in-flight page.
                        SideEffect { document.request(row) }
                        DisposableEffect(row) { onDispose { layouts.remove(row) } }
                        Text(
                            find.mark(row, AnnotatedString(document.row(row) ?: ""), findStyle) {
                                document.row(row - 1)
                            },
                            onTextLayout = { layouts[row] = it },
                            fontFamily = FontFamily.Monospace,
                            style = rowStyle,
                            softWrap = wrap,
                            maxLines = if (wrap) Int.MAX_VALUE else 1,
                            modifier = rowModifier,
                        )
                    }
                }
            }
        }
        // Outside the horizontal scroll: the thumb belongs to the window, not to the text's width.
        ViewerScrollbar(
            listState,
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = chrome.calculateTopPadding(), bottom = chrome.calculateBottomPadding()),
        )
    }
}

/** Size, lines found so far, and — while a big file is still being walked — how far that got. */
@Composable
private fun documentSubtitle(document: TextDocument): String =
    documentSubtitle(document, document.lineCount.value)

/** The same, with the line count as the editor has it: the file's, corrected by the edits. */
@Composable
private fun editorSubtitle(document: TextDocument, lines: Int): String = documentSubtitle(document, lines)

@Composable
private fun documentSubtitle(document: TextDocument, lineCount: Int): String {
    val lines = stringResource(R.string.lines, lineCount)
    val size = document.sizeBytes.value
    val encoding = document.encoding.value
    val head = if (size >= 0) Format.bytes(size) + " · " else ""
    val encodingBit = if (encoding.isUtf8) "" else " · ${encoding.label}"
    val tail = if (document.complete.value) "" else " · ${(document.progress.value * 100).roundToInt()}%"
    return head + lines + encodingBit + tail
}

/**
 * Full-width notice above the text: a read error, truncation, or "this was compiled binary XML".
 * Unwrapped, the width to fill is the list's rather than the window's — filling a width that was
 * never bounded would leave the notice hugging its own text.
 */
@Composable
private fun TextBanner(message: String, color: Color, width: Dp, wrap: Boolean) {
    Surface(color = color, modifier = if (wrap) Modifier.fillMaxWidth() else Modifier.width(width)) {
        Text(
            message,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/**
 * The file behind [entry] when there is one that can be paged, rather than streamed. Everything
 * else — archive members, su paths, an unreadable path on a legacy secondary volume — has no
 * seekable handle, so it is read as a leading window instead.
 *
 * A length of zero usually streams: /proc and /sys report no length but still produce bytes, and
 * paging trusts the length. A writable empty file is actually empty, so it is paged — the editor
 * needs a seekable handle to save into it. [allowEmpty] is the create-and-edit path, which must
 * work even if [File.canWrite] is not yet true.
 */
private fun pageableFile(entry: XEntry, allowEmpty: Boolean = false): File? {
    // A bin symlink clears localPath so paging cannot follow it. openIn still refuses.
    val path = entry.localPath ?: return null
    return File(path).takeIf { isPageableLocalFile(it, allowEmpty) }
}

/** Where the file behind [entry] was, when it is gone and could be written there again. */
private fun missingFile(entry: XEntry): File? {
    if (entry.scheme != XId.SCHEME_FILE || !entry.canWrite) return null
    return entry.localPath?.let(::File)?.takeIf { !it.exists() }
}

internal fun isPageableLocalFile(file: File, allowEmpty: Boolean): Boolean =
    file.isFile && file.canRead() && (allowEmpty || file.length() > 0L || file.canWrite())

/**
 * One open text document: the index over its bytes, how far indexing has come, and a bounded cache
 * of decoded rows. Composition only ever reads the cache; a miss schedules the page and shows a
 * blank row until it lands.
 */
private class TextDocument(
    private val context: Context,
    private val entry: XEntry,
    private val file: File?,
    /** The encoding the reader picked, or null to detect one. */
    private val encodingOverride: TextEncoding? = null,
) {
    /** True once the bytes are open and rows can start arriving. */
    val opened = mutableStateOf(false)
    val rowCount = mutableStateOf(0)
    val lineCount = mutableStateOf(0)
    val sizeBytes = mutableStateOf(-1L)
    val progress = mutableStateOf(0f)
    val complete = mutableStateOf(false)
    val error = mutableStateOf<String?>(null)

    /** Set when the entry could only be streamed and the stream was cut short. */
    val truncated = mutableStateOf(false)

    /** Set when the file is gone. It is empty here then, for text that was typed into it. */
    val missing = mutableStateOf(false)

    /** Set when reading the file ended before its end. */
    val unreadable = mutableStateOf(false)

    /** Set when the bytes turned out to be compiled Android binary XML, decoded for display. */
    val axml = mutableStateOf(false)

    /** Byte encoding the document is read in: the reader's pick, else [autoEncoding]. */
    val encoding = mutableStateOf(TextEncoding.Utf8)

    /** What detection made of the leading sample, whether or not the reader overrode it. */
    val autoEncoding = mutableStateOf<TextEncoding?>(null)

    /**
     * Size and modification time of the file as it was opened. Edits are made against these
     * bytes; a save hands the stamp on so it is refused if the file has changed underneath. Null
     * when there was no file.
     */
    @Volatile var stamp: FileStamp? = null
        private set

    private val pages = mutableStateMapOf<Int, List<String>>()
    private val cacheLock = Any()
    private var cachedChars = 0
    @Volatile private var lastWantedPage = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap.newKeySet<Int>()
    private var window: ByteWindow? = null
    private var index: TextRowIndex? = null
    private var closed = false
    private var holds = 0

    fun start() {
        scope.launch {
            // Taken before the bytes are opened: a table scanned from a file that then changed
            // must never be filed under the changed file's stamp.
            val stampBefore = file?.let { FileStamp.of(it) }
            // Throwable, not Exception: reading a whole stream into memory can exhaust the heap, and
            // that has to reach the reader as "cannot read" rather than as a dead process. Nothing
            // here suspends, so this cannot swallow cancellation.
            val source = try {
                openWindow()
            } catch (e: Throwable) {
                error.value = e.message ?: message(R.string.cannot_read)
                return@launch
            }
            val auto = if (axml.value) {
                TextEncoding.Utf8
            } else {
                detectTextEncoding(source, legacyEncodingHints(readerLocales()))
            }
            val detected = if (axml.value) auto else encodingOverride ?: auto
            autoEncoding.value = auto
            val rowIndex = TextRowIndex(source, charset = detected.charset)
            // A file large enough to take seconds to walk keeps its finished table on disk.
            val store = if (file != null && !axml.value) rowIndexStore() else null
            val restored = store?.load(file!!, detected.charset)?.let { rowIndex.restore(it) } == true
            synchronized(this@TextDocument) {
                if (closed) {
                    source.close()
                    return@launch
                }
                window = source
                index = rowIndex
                stamp = stampBefore.takeIf { !missing.value }
            }
            encoding.value = detected
            // A file is measured here and now, so the header follows an edit; a stream's window is
            // only its head, so there the entry's size is the honest one.
            sizeBytes.value = when {
                file != null -> file.length()
                entry.size >= 0 -> entry.size
                else -> source.size
            }
            opened.value = true
            try {
                rowIndex.scan { publish(rowIndex) }
                if (!restored && store != null && stampBefore != null) {
                    rowIndex.snapshot()?.let { store.save(file!!, stampBefore, it) }
                }
            } catch (e: IOException) {
                error.value = e.message ?: message(R.string.read_error)
                unreadable.value = true
            }
            publish(rowIndex)
        }
    }

    /**
     * A document to edit these same bytes through, or null before they are open. Its stretches
     * read from this document's file handle and rows from its index.
     */
    fun editDocument(): EditDocument? = synchronized(this) {
        if (closed) return null
        val source = window ?: return null
        val rowIndex = index ?: return null
        EditDocument(source, rowIndex, encoding.value.charset)
    }

    /** Finds [query] in the whole file, or in as much of a stream as is shown. */
    suspend fun find(query: String, onFound: (TextMatches) -> Unit) {
        val rowIndex = synchronized(this) { index } ?: return
        withContext(Dispatchers.IO) {
            try {
                rowIndex.find(query, onFound = onFound)
            } catch (e: IOException) {
                error.value = e.message ?: message(R.string.read_error)
                onFound(TextMatches(query, emptyList(), complete = true))
            }
        }
    }

    fun row(row: Int): String? = pages[row / ROWS_PER_PAGE]?.getOrNull(row % ROWS_PER_PAGE)

    fun request(row: Int) {
        val page = row / ROWS_PER_PAGE
        lastWantedPage = page
        if (pages.containsKey(page) || !inFlight.add(page)) return
        scope.launch {
            try {
                val rowIndex = synchronized(this@TextDocument) { index } ?: return@launch
                // Read before the rows, never after: a scan that finishes in between would make a
                // page that was cut short at the time look like a legitimately short last page.
                val indexed = rowIndex.isComplete
                val rows = rowIndex.rows(page * ROWS_PER_PAGE, ROWS_PER_PAGE)
                // A page cut short because the scan has not reached its end yet is not cached: the
                // next progress update recomposes those rows and they ask again.
                if (rows.size == ROWS_PER_PAGE || indexed) {
                    val chars = rows.sumOf { it.length }
                    synchronized(cacheLock) {
                        trimIfNeeded(page, chars)
                        if (pages.put(page, rows) == null) cachedChars += chars
                    }
                }
            } catch (e: Exception) {
                // Nothing is cached for a page that failed, so the rows retry rather than staying
                // blank for as long as the viewer is open.
                error.value = e.message ?: message(R.string.read_error)
            } finally {
                inFlight.remove(page)
            }
        }
    }

    /** Keeps the bytes readable past [close], until [release]: a save may still need them. */
    fun hold() {
        synchronized(this) { holds++ }
    }

    fun release() {
        val done = synchronized(this) { window.takeIf { --holds == 0 && closed } }
        done?.let { runCatching { it.close() } }
    }

    fun close() {
        val open = synchronized(this) {
            closed = true
            window.takeIf { holds == 0 }
        }
        scope.cancel()
        open?.let { runCatching { it.close() } }
    }

    /**
     * Opens the bytes to show: the file itself when it can be paged, its decoded form when it is
     * compiled binary XML, else as much of the stream as is allowed in memory.
     */
    private fun openWindow(): ByteWindow {
        if (file != null) {
            if (!file.exists()) {
                missing.value = true
                error.value = message(R.string.cannot_read)
                return ArrayByteWindow(ByteArray(0))
            }
            val paged = FileByteWindow(file)
            // Closed on any failure on the way out: an open handle nobody holds a reference to is a
            // descriptor leaked for the life of the process, once per failed open and again per save.
            val decoded = try {
                val head = ByteArray(minOf(paged.size, AXML_PROBE_BYTES.toLong()).toInt())
                paged.read(0, head, 0, head.size)
                // Compiled Android binary XML (a compiled resource XML on disk) is decoded whole —
                // they are small, and the size cap keeps a stray magic number from pulling in a
                // gigabyte.
                if (!AxmlDecoder.isAxml(head) || paged.size > AXML_LIMIT_BYTES) return paged
                AxmlDecoder.decode(file.readBytes())
            } catch (e: Throwable) {
                paged.close()
                throw e
            }
            paged.close()
            axml.value = true
            return ArrayByteWindow(decoded.toByteArray(Charsets.UTF_8))
        }
        // One byte over the limit tells truncation from a file that ends exactly on it. The window
        // is told to stop at the limit rather than copied down to it.
        val bytes = openEntry(context, entry)
            .use { it.readUpTo(STREAM_LIMIT_BYTES + 1) }
        val cut = bytes.size > STREAM_LIMIT_BYTES
        if (AxmlDecoder.isAxml(bytes)) {
            val visible = if (cut) bytes.copyOf(STREAM_LIMIT_BYTES) else bytes
            axml.value = true
            return ArrayByteWindow(AxmlDecoder.decode(visible).toByteArray(Charsets.UTF_8))
        }
        truncated.value = cut
        return ArrayByteWindow(bytes, minOf(bytes.size, STREAM_LIMIT_BYTES))
    }

    private fun publish(index: TextRowIndex) {
        rowCount.value = index.rowCount
        lineCount.value = index.lineCount
        complete.value = index.isComplete
        progress.value =
            if (index.size <= 0) 1f else (index.indexedBytes.toFloat() / index.size).coerceIn(0f, 1f)
    }

    /**
     * Makes room for a page of [incomingChars] under both bounds, dropping the pages farthest
     * from the one most recently asked for — the viewport — first. Evicted rows still on screen
     * simply re-request their page. Called under [cacheLock].
     */
    private fun trimIfNeeded(incoming: Int, incomingChars: Int) {
        if (pages.size < MAX_CACHED_ROW_PAGES && cachedChars + incomingChars <= MAX_CACHED_ROW_CHARS) return
        val wanted = lastWantedPage
        val farthestFirst = pages.keys.filter { it != incoming }.sortedByDescending { abs(it - wanted) }
        for (page in farthestFirst) {
            if (pages.size < MAX_CACHED_ROW_PAGES && cachedChars + incomingChars <= MAX_CACHED_ROW_CHARS) break
            pages.remove(page)?.let { cachedChars -= it.sumOf { row -> row.length } }
        }
    }

    private fun rowIndexStore(): TextRowIndexStore =
        TextRowIndexStore(File(context.cacheDir, ROW_INDEX_CACHE_DIR))

    private fun message(resId: Int): String = Graph.appContext.getString(resId, entry.name)
}

/** The reader's text sizes, as multiples of the body size. */
internal val TEXT_SCALE_STEPS = listOf(0.75f, 0.85f, 1f, 1.15f, 1.3f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/** The widest a layout can be: Compose throws rather than clip past this many pixels. */
private const val MAX_LAYOUT_PX = 262_143

/** The next step up or down from [scale], or null past either end. */
internal fun textScaleStep(scale: Float, up: Boolean): Float? =
    if (up) TEXT_SCALE_STEPS.firstOrNull { it > scale + 0.001f }
    else TEXT_SCALE_STEPS.lastOrNull { it < scale - 0.001f }

/**
 * The largest scale at which a row of [rowBytes] characters, each [advancePx] wide at scale 1, still
 * fits a layout beside [paddingPx], with a tenth to spare. Monospace ASCII is the widest a full row
 * gets: a CJK character is two advances but takes two or three bytes of the row.
 */
internal fun unwrappedScaleLimit(advancePx: Float, paddingPx: Float, rowBytes: Int = MAX_ROW_BYTES): Float {
    if (advancePx <= 0f) return 1f
    val limit = (MAX_LAYOUT_PX * 0.9f - paddingPx) / (rowBytes * advancePx)
    return limit.coerceAtLeast(TEXT_SCALE_STEPS.first())
}

/** How far unwrapped text may be scaled on this screen, at this font scale; see [unwrappedScaleLimit]. */
@Composable
private fun rememberUnwrappedScaleLimit(): Float {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
    val density = LocalDensity.current
    return remember(measurer, style, density) {
        val sample = "0".repeat(64)
        val advance = measurer.measure(sample, style, softWrap = false).size.width / sample.length.toFloat()
        // Rows carry 12 dp on either side.
        unwrappedScaleLimit(advance, with(density) { 24.dp.toPx() })
    }
}

/**
 * The body style at [scale], with each row's direction taken from its own first strong character.
 * Left unspecified, Compose would lay every row out in the app's direction: Arabic in an English
 * UI — or code in an Arabic one — would come out with its punctuation on the wrong side.
 */
private fun textRowStyle(base: TextStyle, scale: Float): TextStyle = base.copy(
    fontSize = if (base.fontSize.isSpecified) base.fontSize * scale else base.fontSize,
    lineHeight = if (base.lineHeight.isSpecified) base.lineHeight * scale else base.lineHeight,
    textDirection = TextDirection.Content,
)

/** What the More menu has for text alone. */
@Composable
private fun TextViewerItems(
    scale: Float,
    storedScale: Float,
    maxScale: Float,
    encodingLabel: String,
    canChangeEncoding: Boolean,
    onChooseEncoding: () -> Unit,
) {
    // The menu stays open while stepping, so the text can be watched changing behind it.
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, end = 4.dp),
    ) {
        Text(stringResource(R.string.text_size), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.width(8.dp))
        val smaller = textScaleStep(storedScale.coerceAtMost(maxScale), up = false)
        val larger = textScaleStep(storedScale, up = true)?.takeIf { it <= maxScale + 0.001f }
        TooltipIconButton(
            stringResource(R.string.smaller_text),
            Icons.Outlined.TextDecrease,
            enabled = smaller != null,
        ) {
            smaller?.let { next -> Graph.appScope.launch { Graph.settings.setTextScale(next) } }
        }
        Text(
            "${(scale * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 44.dp),
        )
        TooltipIconButton(
            stringResource(R.string.larger_text),
            Icons.Outlined.TextIncrease,
            enabled = larger != null,
        ) {
            larger?.let { next -> Graph.appScope.launch { Graph.settings.setTextScale(next) } }
        }
    }
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(stringResource(R.string.encoding)) },
        trailingIcon = {
            Text(
                encodingLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        enabled = canChangeEncoding,
        onClick = onChooseEncoding,
    )
}

/** What the editor's bar has no room for beside Undo, Redo and Save. */
@Composable
private fun EditorMenu(
    canFind: Boolean,
    onFind: () -> Unit,
    wrap: Boolean,
    onToggleWrap: () -> Unit,
    onNewWindow: (() -> Unit)?,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TooltipIconButton(
            stringResource(R.string.more),
            Icons.Outlined.MoreVert,
            Modifier.testTag("xfiles_viewer_more"),
        ) { open = true }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.semantics { testTagsAsResourceId = true },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.search)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                enabled = canFind,
                onClick = {
                    open = false
                    onFind()
                },
                modifier = Modifier.testTag("xfiles_viewer_find"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (wrap) R.string.stop_wrapping else R.string.wrap_lines)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.WrapText, contentDescription = null) },
                onClick = {
                    open = false
                    onToggleWrap()
                },
            )
            if (onNewWindow != null) {
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.open_in_new_window)) },
                    leadingIcon = { Icon(NewWindowIcon, contentDescription = null) },
                    onClick = {
                        open = false
                        onNewWindow()
                    },
                    modifier = Modifier.testTag("xfiles_viewer_new_window"),
                )
            }
        }
    }
}

/**
 * Detection, or one of the encodings the viewer can read: each named by the languages it was used
 * for, in the reader's own language, with its code-page name beneath.
 */
@Composable
private fun EncodingDialog(
    current: TextEncoding,
    detected: TextEncoding?,
    overridden: Boolean,
    onPick: (TextEncoding?) -> Unit,
    onDismiss: () -> Unit,
) {
    val choices = remember { selectableEncodings() }
    val locale = LocalConfiguration.current.locales[0]
    // Dialect names: "Simplified Chinese" rather than the script spelled out in brackets.
    val names = remember(locale) {
        LocaleDisplayNames.getInstance(ULocale.forLocale(locale), LocaleDisplayNames.DialectHandling.DIALECT_NAMES)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.encoding)) },
        text = {
            LazyColumn {
                item {
                    EncodingChoiceRow(
                        title = stringResource(R.string.auto_detect),
                        detail = detected?.label,
                        selected = !overridden,
                        onClick = { onPick(null) },
                    )
                }
                items(choices) { choice ->
                    val encoding = choice.encoding() ?: return@items
                    val languages = choice.languages
                    EncodingChoiceRow(
                        title = if (languages.isEmpty()) {
                            choice.label
                        } else {
                            languages.take(3).joinToString(", ") {
                                names.localeDisplayName(Locale.forLanguageTag(it))
                            } + if (languages.size > 3) "…" else ""
                        },
                        detail = choice.label.takeIf { languages.isNotEmpty() },
                        selected = overridden && current.charset == encoding.charset,
                        onClick = { onPick(encoding) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun EncodingChoiceRow(title: String, detail: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 1 shl 16))
    val buffer = ByteArray(1 shl 16)
    var remaining = limit
    while (remaining > 0) {
        val n = read(buffer, 0, minOf(buffer.size, remaining))
        if (n < 0) break
        out.write(buffer, 0, n)
        remaining -= n
    }
    return out.toByteArray()
}
