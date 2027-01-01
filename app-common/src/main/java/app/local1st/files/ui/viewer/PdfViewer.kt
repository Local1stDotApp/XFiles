package app.local1st.files.ui.viewer

import android.content.Context
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.SparseArray
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.pdf.PdfDocument
import androidx.pdf.PdfPasswordException
import androidx.pdf.R as PdfR
import androidx.pdf.SandboxedPdfLoader
import androidx.pdf.selection.Selection
import androidx.pdf.view.PdfView
import app.local1st.files.R
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.openEntry
import app.local1st.files.di.Graph
import app.local1st.files.ui.components.FloatingTopAppBar
import app.local1st.files.ui.components.TooltipIconButton
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PAGE_GAP = 12.dp
private const val FAILURE_MESSAGE_GAP_MILLIS = 5_000L

/**
 * Displays a PDF in Jetpack's PdfView, under the viewers' floating bar.
 *
 * Non-local entries are copied into the app cache because the renderer requires a seekable file
 * descriptor; that private temporary copy is removed when this viewer leaves composition.
 *
 * Text can be selected and links followed where the platform reads PDF text: from Android 15, and
 * from Android 12 with a recent PDF module. Elsewhere pages are pictures only.
 *
 * It opens on the page [start] names. PdfView itself keeps its place when it is put up anew.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PdfViewer(entry: XEntry, actions: ViewerActions, onClose: () -> Unit, start: ViewerPlace = ViewerPlace()) {
    val context = LocalContext.current
    val passwordError = stringResource(R.string.pdf_password_protected, entry.name)
    val invalidError = stringResource(R.string.pdf_corrupt_or_incomplete, entry.name)
    val unreadableError = stringResource(R.string.pdf_unreadable, entry.name)
    val documentState by produceState<PdfDocumentState>(
        initialValue = PdfDocumentState.Loading,
        entry.id,
    ) {
        var opened: OpenedPdf? = null
        var lastTold = 0L
        // Several pages fail together, when the process that reads the file ends.
        val tellFailed = {
            launch(Dispatchers.Main) {
                val now = SystemClock.elapsedRealtime()
                if (lastTold == 0L || now - lastTold > FAILURE_MESSAGE_GAP_MILLIS) {
                    lastTold = now
                    Toast.makeText(context, unreadableError, Toast.LENGTH_SHORT).show()
                }
            }
            Unit
        }
        try {
            val document = OpenedPdf.open(context, entry, tellFailed) { opened = it }
            opened = document
            value = PdfDocumentState.Ready(document)
            awaitDispose { document.close() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            value = PdfDocumentState.Error(
                when (error) {
                    is PdfSourceException -> unreadableError
                    is PdfPasswordException -> passwordError
                    // The loader throws a plain RuntimeException for whatever the renderer can't open.
                    else -> invalidError
                },
            )
        } finally {
            opened?.close()
        }
    }

    val pageCount = (documentState as? PdfDocumentState.Ready)?.opened?.document?.pageCount ?: 0
    // Read inside the top bar's own scope so turning a page repaints the indicator, not the pages.
    val currentPage = remember(documentState) { mutableIntStateOf(1) }
    var firstPage by rememberSaveable { mutableIntStateOf(start.page) }
    var barBehavior by remember { mutableStateOf<TopAppBarScrollBehavior?>(null) }

    ViewerChrome(
        topBar = { scrollBehavior ->
            SideEffect { barBehavior = scrollBehavior }
            PdfTopBar(
                scrollBehavior,
                entry,
                pageCount.takeIf { it > 0 }?.let {
                    stringResource(R.string.pdf_page_indicator, currentPage.intValue, it)
                },
                actions,
                place = { ViewerPlace(page = currentPage.intValue - 1) },
                onClose,
            )
        },
    ) { chrome ->
        when (val state = documentState) {
            PdfDocumentState.Loading -> ViewerNotice(chrome) { LoadingIndicator() }
            is PdfDocumentState.Error -> ViewerNotice(chrome) {
                Text(
                    state.message,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(24.dp),
                )
            }
            is PdfDocumentState.Ready -> barBehavior?.let { behavior ->
                PdfPages(state.opened.document, behavior, chrome, firstPage, onOpened = { firstPage = 0 }) { page ->
                    currentPage.intValue = (page + 1).coerceIn(1, pageCount)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfTopBar(
    scrollBehavior: TopAppBarScrollBehavior,
    entry: XEntry,
    pageIndicator: String?,
    actions: ViewerActions,
    place: () -> ViewerPlace,
    onClose: () -> Unit,
) {
    FloatingTopAppBar(
        scrollBehavior = scrollBehavior,
        title = {
            Column {
                Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                pageIndicator?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        navigationIcon = {
            TooltipIconButton(stringResource(R.string.close), Icons.Outlined.Close, onClick = onClose)
        },
        actions = { ViewerMenu(entry, actions, place = place) },
    )
}

/**
 * The pages, in Jetpack's PdfView: it fits the width, zooms, selects text and follows links, and it
 * draws only the part of a zoomed page that is on screen, at the size it is shown. [firstPage] is
 * gone to once; from then on ([onOpened]) the person turns the pages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfPages(
    document: PdfDocument,
    scrollBehavior: TopAppBarScrollBehavior,
    chrome: PaddingValues,
    firstPage: Int,
    onOpened: () -> Unit,
    onPage: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val background = MaterialTheme.colorScheme.surfaceVariant.toArgb()
    // PdfView scrolls by itself, so the bar hears about it from here: it moves as far as the pages.
    val dispatcher = remember { NestedScrollDispatcher() }
    var view by remember { mutableStateOf<PdfView?>(null) }
    var selected by remember { mutableStateOf(false) }
    BackHandler(enabled = selected) { view?.clearCurrentSelection() }

    // The padding shrinks with the bar. PdfView keeps the whole of it, as room above page one: the
    // bar and the pages already move together.
    val barHeight = with(density) {
        (chrome.calculateTopPadding().toPx() - scrollBehavior.state.heightOffset).roundToInt()
    }
    val dark = isSystemInDarkTheme()
    val gap = with(density) { PAGE_GAP.roundToPx() }
    val bottom = with(density) { chrome.calculateBottomPadding().roundToPx() }

    AndroidView(
        modifier = Modifier.fillMaxSize().nestedScroll(NoNestedScroll, dispatcher),
        factory = { context ->
            PdfView(ContextThemeWrapper(context, R.style.Theme_XFiles_Pdf)).apply {
                id = R.id.pdf_view
                clipToPadding = false
                verticalAlignment = PdfView.VERTICAL_ALIGNMENT_TOP
                verticalPageSpacing = gap
                var zoomAtLastScroll = zoom
                setOnScrollChangeListener { _, _, y, _, oldY ->
                    // A pinch also moves the pages, around the fingers; the bar stays for that.
                    if (zoom == zoomAtLastScroll) {
                        dispatcher.dispatchPreScroll(
                            available = Offset(0f, (oldY - y).toFloat()),
                            source = NestedScrollSource.UserInput,
                        )
                    }
                    zoomAtLastScroll = zoom
                }
                addOnViewportChangedListener(
                    object : PdfView.OnViewportChangedListener {
                        override fun onViewportChanged(
                            firstVisiblePage: Int,
                            visiblePagesCount: Int,
                            pageLocations: SparseArray<RectF>,
                            zoomLevel: Float,
                        ) = onPage(firstVisiblePage)
                    },
                )
                addOnSelectionChangedListener(
                    object : PdfView.OnSelectionChangedListener {
                        override fun onSelectionChanged(newSelection: Selection?) {
                            selected = newSelection != null
                        }
                    },
                )
                addOnGestureStateChangedListener(
                    object : PdfView.OnGestureStateChangedListener {
                        override fun onGestureStateChanged(newState: Int) {
                            if (newState != PdfView.GESTURE_STATE_IDLE) return
                            // A bar left half way settles, as it does over a list.
                            dispatcher.coroutineScope.launch {
                                dispatcher.dispatchPostFling(Velocity.Zero, Velocity.Zero)
                            }
                        }
                    },
                )
                view = this
            }
        },
        update = { pages ->
            pages.setBackgroundColor(background)
            if (pages.paddingTop != barHeight + gap || pages.paddingBottom != bottom + gap) {
                pages.setPadding(0, barHeight + gap, 0, bottom + gap)
            }
            // The app stays up when the system turns dark, and PdfView keeps the old pictures.
            if (pages.tag != dark) {
                pages.tag = dark
                pages.fastScrollVerticalThumbDrawable =
                    checkNotNull(pages.context.getDrawable(PdfR.drawable.fast_scroll_thumb_drawable))
                pages.fastScrollPageIndicatorBackgroundDrawable =
                    checkNotNull(pages.context.getDrawable(PdfR.drawable.page_indicator_background))
            }
            if (pages.pdfDocument !== document) {
                pages.pdfDocument = document
                if (firstPage in 1..<document.pageCount) pages.scrollToPage(firstPage)
                onOpened()
            }
        },
        onRelease = { view = null },
    )
}

/** Where PdfView's scrolling enters the nested scroll chain; the bar further up does the listening. */
private val NoNestedScroll = object : NestedScrollConnection {}

private sealed interface PdfDocumentState {
    data object Loading : PdfDocumentState
    data class Ready(val opened: OpenedPdf) : PdfDocumentState
    data class Error(val message: String) : PdfDocumentState
}

private class PdfSourceException(cause: Throwable? = null) : IOException(cause)

/** An open document and the private copy it is read from, if it needed one. */
private class OpenedPdf(
    val document: PdfDocument,
    private val renderer: BindsOnce,
    private val temporaryFile: File?,
) {
    private val closed = AtomicBoolean(false)

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        Graph.appScope.launch(Dispatchers.IO) {
            runCatching { document.close() }
            renderer.close()
            temporaryFile?.delete()
        }
    }

    companion object {
        suspend fun open(
            context: Context,
            entry: XEntry,
            onFailure: () -> Unit,
            onCreated: (OpenedPdf) -> Unit,
        ): OpenedPdf = withContext(Dispatchers.IO) {
            val temporaryFile = if (entry.localPath == null) {
                copyToCache(context, entry)
            } else {
                null
            }
            try {
                val source = entry.localPath?.let(::File) ?: temporaryFile
                    ?: throw PdfSourceException()
                if (!source.isFile || !source.canRead()) throw PdfSourceException()
                val descriptor = try {
                    ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
                } catch (error: Throwable) {
                    throw PdfSourceException(error)
                }
                // Reads the file in a process of its own, so a broken one can't take the app down.
                val renderer = BindsOnce(context)
                val document = try {
                    SandboxedPdfLoader(renderer).openDocument(Uri.fromFile(source), descriptor)
                } catch (error: Throwable) {
                    renderer.close()
                    descriptor.close()
                    throw error
                }
                val opened = OpenedPdf(
                    OwnFailureMessage(DrawsAgain(OnePageAtATime.ifNeeded(document)), onFailure),
                    renderer,
                    temporaryFile,
                )
                if (document.pageCount <= 0) {
                    opened.close()
                    throw IOException("PDF contains no pages")
                }
                opened.also(onCreated)
            } catch (error: Throwable) {
                temporaryFile?.delete()
                throw error
            }
        }

        private suspend fun copyToCache(context: Context, entry: XEntry): File {
            val outputFile = try {
                File.createTempFile("xfiles-pdf-", ".pdf", context.cacheDir)
            } catch (error: Throwable) {
                throw PdfSourceException(error)
            }
            try {
                openEntry(context, entry).use { input ->
                    outputFile.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                }
                return outputFile
            } catch (cancelled: CancellationException) {
                outputFile.delete()
                throw cancelled
            } catch (error: Throwable) {
                outputFile.delete()
                throw PdfSourceException(error)
            }
        }
    }
}
