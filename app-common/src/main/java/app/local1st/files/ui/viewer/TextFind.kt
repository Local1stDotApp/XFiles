package app.local1st.files.ui.viewer

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.text.EditDocument
import app.local1st.files.core.text.TextMatch
import app.local1st.files.core.text.TextMatches
import app.local1st.files.ui.components.TooltipIconButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Typing pauses this long before a search starts. */
private const val QUERY_PAUSE_MS = 150L

/** A search over sooner than this shows no spinner. */
private const val FIND_SPINNER_DELAY_MS = 300L

/** How long a match is kept in sight while its rows load and the keyboard comes up. */
private const val REVEAL_NANOS = 800_000_000L

/** Finding text in the open document: the query, what it matches and the match being looked at. */
internal class TextFind {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set

    /** Matches in the file; [matches] adds what the editor changed. */
    var inFile by mutableStateOf(TextMatches.None)
    var matches by mutableStateOf(TextMatches.None)
        private set
    var current by mutableStateOf<TextMatch?>(null)
        private set

    /** Goes up each time [current] is to be brought into sight. */
    var reveals by mutableIntStateOf(0)
        private set

    /** The query has no match to look at yet, and may still get one. */
    var pending by mutableStateOf(false)
        private set

    /** The query field has the keyboard. */
    var typing by mutableStateOf(false)

    private var from = TextMatch(0, 0)

    fun open(from: TextMatch) {
        this.from = from
        pending = query.isNotEmpty()
        open = true
    }

    fun close() {
        open = false
        pending = false
        typing = false
        inFile = TextMatches.None
        matches = TextMatches.None
        current = null
    }

    fun search(query: String) {
        if (query == this.query) return
        current?.let { from = it }
        this.query = query
        pending = query.isNotEmpty()
    }

    fun show(found: TextMatches) {
        if (!open || found.query != query) return
        matches = found
        val from = if (pending) from else current ?: return
        val at = found.firstFrom(from.row, from.column)
        // Nothing from there on so far. Only at the end of the file is the first one next.
        if (at == found.size && !found.complete) return
        current = if (found.size == 0) null else found[at % found.size]
        if (pending && current != null) reveals++
        pending = false
    }

    fun step(by: Int) {
        val at = current?.let(matches::indexOf) ?: return
        if (at < 0 || pending) return
        val next = at + by
        // The end isn't known yet: wait there rather than start over.
        if (next == matches.size && !matches.complete) return
        current = matches[Math.floorMod(next, matches.size)]
        reveals++
    }
}

/** Runs the searches [find] asks for. */
@Composable
internal fun TextFindRunner(
    find: TextFind,
    editDocument: EditDocument?,
    edits: Int,
    search: suspend (query: String, onFound: (TextMatches) -> Unit) -> Unit,
) {
    LaunchedEffect(find.open, find.query) {
        val query = find.query
        if (!find.open || query.isEmpty()) {
            find.inFile = TextMatches.None
            return@LaunchedEffect
        }
        delay(QUERY_PAUSE_MS)
        search(query) { find.inFile = it }
    }
    LaunchedEffect(find.inFile, editDocument, edits) {
        val inFile = find.inFile
        find.show(
            if (editDocument == null) inFile else withContext(Dispatchers.Default) { editDocument.find(inFile) },
        )
    }
}

/** The query, in place of the document's name in the top bar. */
@Composable
internal fun TextFindField(find: TextFind, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // The last query is still there, selected: type over it or go on with it.
    var value by remember { mutableStateOf(TextFieldValue(find.query, TextRange(0, find.query.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = value,
        onValueChange = {
            value = it
            find.search(it.text)
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            imeAction = ImeAction.Search,
        ),
        // The first match is already on screen: this makes room to read around it.
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("xfiles_find_field")
            .focusRequester(focus)
            .onFocusChanged { find.typing = it.isFocused }
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyDown) find.step(if (event.isShiftPressed) -1 else 1)
                        true
                    }
                    Key.Escape -> {
                        if (event.type == KeyEventType.KeyDown) onClose()
                        true
                    }
                    else -> false
                }
            },
        decorationBox = { field ->
            Box(
                Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.text.isEmpty()) {
                    Text(
                        stringResource(R.string.search),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                field()
            }
        },
    )
}

/** Which match is on screen, out of how many, and the way to the others. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TextFindActions(find: TextFind) {
    val matches = find.matches
    val waits by produceState(false, find.pending) {
        value = false
        if (find.pending) {
            delay(FIND_SPINNER_DELAY_MS)
            value = true
        }
    }
    if (waits) {
        LoadingIndicator(Modifier.padding(start = 8.dp).size(24.dp))
    } else if (find.query.isNotEmpty() && matches.query.isNotEmpty()) {
        val at = find.current?.let(matches::indexOf) ?: -1
        val more = if (matches.capped || !matches.complete) "+" else ""
        Text(
            "${at + 1}/${matches.size}$more",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier
                .padding(start = 8.dp)
                .testTag("xfiles_find_count")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    val canStep = !find.pending && find.current != null
    TooltipIconButton(
        stringResource(R.string.previous_match),
        Icons.Outlined.KeyboardArrowUp,
        enabled = canStep,
        onClick = { find.step(-1) },
    )
    TooltipIconButton(
        stringResource(R.string.next_match),
        Icons.Outlined.KeyboardArrowDown,
        enabled = canStep,
        onClick = { find.step(1) },
    )
}

/** How matches look in the text: all of them, and the one [TextFind.current] is. */
internal class TextFindStyle(val match: SpanStyle, val current: SpanStyle)

@Composable
internal fun textFindStyle(): TextFindStyle {
    val colors = MaterialTheme.colorScheme
    return remember(colors) {
        TextFindStyle(
            match = SpanStyle(background = colors.tertiaryContainer, color = colors.onTertiaryContainer),
            current = SpanStyle(background = colors.tertiary, color = colors.onTertiary),
        )
    }
}

/** [shown], the text of row [row], with its matches marked. */
internal fun TextFind.mark(
    row: Int,
    shown: AnnotatedString,
    style: TextFindStyle,
    previous: () -> String?,
): AnnotatedString {
    if (!open) return shown
    val marks = matches.marks(row, shown.text, previous)
    if (marks.isEmpty()) return shown
    return AnnotatedString.Builder(shown).apply {
        for (mark in marks) {
            addStyle(if (mark.match == current) style.current else style.match, mark.start, mark.end)
        }
    }.toAnnotatedString()
}

/**
 * Brings the current match into sight, up and down and, with lines unwrapped, sideways. [layouts]
 * holds the laid-out text of the rows on screen; [headers] is how many list items come before the
 * first row and [margin] the space beside the text.
 */
@Composable
internal fun RevealMatch(
    find: TextFind,
    list: LazyListState,
    horizontal: ScrollState,
    layouts: Map<Int, TextLayoutResult>,
    headers: Int,
    margin: Int,
) {
    LaunchedEffect(find.reveals) {
        val match = find.current ?: return@LaunchedEffect
        val item = match.row + headers
        fun usableTop() = list.layoutInfo.run { viewportStartOffset + beforeContentPadding }
        fun usableBottom() = list.layoutInfo.run { viewportEndOffset - afterContentPadding }
        fun shown() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }

        if (shown() == null) list.scrollToItem(item, -(usableBottom() - usableTop()) / 3)
        var began = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (began == 0L) began = now
            if (now - began > REVEAL_NANOS) return@LaunchedEffect
            // Someone is scrolling: it is theirs now.
            if (list.isScrollInProgress || horizontal.isScrollInProgress) return@LaunchedEffect
            val row = shown() ?: continue
            val text = layouts[match.row] ?: continue
            if (match.column >= text.layoutInput.text.length) continue
            val start = text.getCursorRect(match.column)
            val top = row.offset + start.top
            if (top < usableTop() || row.offset + start.bottom > usableBottom()) {
                list.scrollBy(top - (usableTop() + (usableBottom() - usableTop()) / 3))
            }
            val viewport = horizontal.viewportSize
            if (viewport > 0 && horizontal.maxValue > 0) {
                val end = (match.column + find.query.length).coerceAtMost(text.layoutInput.text.length)
                val left = margin + start.left.toInt()
                val right = margin + text.getCursorRect(end).left.toInt()
                if (left < horizontal.value + margin || right > horizontal.value + viewport - margin) {
                    horizontal.scrollTo((left - viewport / 3).coerceIn(0, horizontal.maxValue))
                }
            }
        }
    }
}
