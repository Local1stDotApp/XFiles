package app.local1st.files.ui.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import coil3.compose.AsyncImage
import app.local1st.files.R
import app.local1st.files.ui.topBarsStable
import app.local1st.files.ui.theme.DarkSystemBars
import app.local1st.files.core.fs.XEntry
import app.local1st.files.di.Graph
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 6f
private const val DOUBLE_TAP_SCALE = 2.5f

/** Upper bound for buffering an archive-embedded image fully into memory. */
private const val MAX_IMAGE_BYTES = 64L * 1024 * 1024

/**
 * X-plore style full-screen image browser: swipe between sibling images,
 * pinch/double-tap to zoom, tap to toggle the overlay bar.
 *
 * Pictures deleted meanwhile ([ViewerActions.deleted]) are left out of [items], and the viewer
 * closes when none is left.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ImageViewer(
    items: List<XEntry>,
    startIndex: Int,
    actions: ViewerActions,
    onClose: () -> Unit,
) {
    val deleted = actions.deleted
    // Light status-bar icons in either theme: the top bar's dark gradient sits behind them.
    DarkSystemBars()
    val checkerboard = rememberTransparencyCheckerboard()
    if (items.isEmpty()) {
        Box(Modifier.fillMaxSize().background(checkerboard.brush), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.nothing_to_show), color = checkerboard.contentColor)
        }
        return
    }
    var shown by remember(items) { mutableStateOf(items.filter { it.id !in deleted }) }
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, items.size - 1),
    ) { shown.size }
    val latestDeleted by rememberUpdatedState(deleted)
    val latestOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(items) {
        // A swipe that takes over ends the slide, and nothing else.
        suspend fun slideTo(page: Int) = try {
            pagerState.animateScrollToPage(page)
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
        // One change after another: a second delete can end while the first picture is still
        // sliding away, and the pager's page number has to belong to the list it is looked up in.
        snapshotFlow { latestDeleted }.collect { gone ->
            val rest = items.filter { it.id !in gone }
            if (rest.isEmpty()) {
                latestOnClose()
                return@collect
            }
            val before = shown.map { it.id }
            if (rest.map { it.id } == before) return@collect
            // The picture leaves as a swipe would take it away, and only then goes from the list.
            pageBesideDeleted(before, pagerState.currentPage, gone)?.let { slideTo(it) }
            shown = rest
            // The pager finds its page in the new list as it is measured next.
            repeat(2) { withFrameNanos { } }
            // Undo brought one back, which the user wants to see.
            val known = before.toHashSet()
            val restored = rest.indexOfFirst { it.id !in known }
            if (restored >= 0) slideTo(restored)
        }
    }
    if (shown.isEmpty()) return
    var barsVisible by remember { mutableStateOf(true) }
    // By id: a deleted picture moves the numbers of those after it.
    val zoomed = remember { mutableStateMapOf<String, Boolean>() }
    val currentPage = pagerState.currentPage.coerceIn(0, shown.size - 1)
    val current = shown[currentPage]
    val currentZoomed = zoomed[current.id] == true
    // A deleted picture does not count any more, though it is still on its way out.
    val position = remember(shown, deleted, currentPage) {
        "${shown.subList(0, currentPage).count { it.id !in deleted } + 1}/${shown.count { it.id !in deleted }}"
    }

    // The overlay bar and the system bars are one piece of chrome: hiding one and leaving the other
    // would give the picture the whole screen except a strip it still cannot use.
    SystemBarsHidden(hidden = !barsVisible)

    // A checkerboard, not black, so a dark picture's edges and transparent pixels show.
    Box(Modifier.fillMaxSize().background(checkerboard.brush)) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !currentZoomed,
            beyondViewportPageCount = 1,
            key = { shown[it].id },
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val entry = shown.getOrNull(page) ?: return@HorizontalPager
            ZoomableImagePage(
                entry = entry,
                contentColor = checkerboard.contentColor,
                // A deleted picture lets go of its zoom too, or it would leave across the next one.
                isSettled = pagerState.settledPage == page && entry.id !in deleted,
                onToggleBars = { barsVisible = !barsVisible },
                onZoomChanged = { zoomed[entry.id] = it },
            )
        }

        AnimatedVisibility(
            visible = barsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent),
                        ),
                    )
                    // IgnoringVisibility: the status bar is gone while the bar is hidden, and the
                    // row would otherwise fade back in at the wrong height and then jump.
                    .windowInsetsPadding(
                        WindowInsets.topBarsStable.union(
                            WindowInsets.displayCutout.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                            ),
                        ),
                    )
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TooltipBox(
                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                    tooltip = { PlainTooltip { Text(stringResource(R.string.close)) } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                    }
                }
                Text(
                    current.name,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    position,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 12.dp),
                )
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    ViewerMenu(current, actions)
                }
            }
        }
    }
}

/**
 * The page to go to when the one at [current] is among [deleted]: the next one that stays, or else
 * the one before. Null when there is nowhere to go, or no need to.
 */
internal fun pageBesideDeleted(ids: List<String>, current: Int, deleted: Set<String>): Int? {
    if (ids.getOrNull(current) !in deleted) return null
    return (current + 1..ids.lastIndex).firstOrNull { ids[it] !in deleted }
        ?: (current - 1 downTo 0).firstOrNull { ids[it] !in deleted }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ZoomableImagePage(
    entry: XEntry,
    contentColor: Color,
    isSettled: Boolean,
    onToggleBars: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(MIN_SCALE) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(isSettled) {
        if (!isSettled && scale != MIN_SCALE) {
            scale = MIN_SCALE
            offset = Offset.Zero
            onZoomChanged(false)
        }
    }

    fun applyTransform(newScaleRaw: Float, centroid: Offset, pan: Offset, containerSize: IntSize) {
        val newScale = newScaleRaw.coerceIn(MIN_SCALE, MAX_SCALE)
        // graphicsLayer scales around the center; keep the content point under the
        // gesture centroid fixed while scaling, then clamp panning to the content edges.
        val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
        val d = centroid - center
        val ratio = newScale / scale
        val unclamped = d + pan - (d - offset) * ratio
        val maxX = containerSize.width * (newScale - 1f) / 2f
        val maxY = containerSize.height * (newScale - 1f) / 2f
        scale = newScale
        offset = Offset(unclamped.x.coerceIn(-maxX, maxX), unclamped.y.coerceIn(-maxY, maxY))
        onZoomChanged(newScale > MIN_SCALE)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onToggleBars() },
                    onDoubleTap = { tap ->
                        if (scale > MIN_SCALE) {
                            scale = MIN_SCALE
                            offset = Offset.Zero
                            onZoomChanged(false)
                        } else {
                            applyTransform(DOUBLE_TAP_SCALE, tap, Offset.Zero, size)
                        }
                    },
                )
            }
            .pointerInput(Unit) {
                // detectTransformGestures would consume one-finger pans and kill pager
                // swipes at scale 1, so transforms are detected manually and consumed
                // only while pinching or already zoomed.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val zoomChange = event.calculateZoom()
                        if (zoomChange != 1f || scale > MIN_SCALE) {
                            val centroid = event.calculateCentroid()
                            if (centroid.isSpecified) {
                                applyTransform(scale * zoomChange, centroid, event.calculatePan(), size)
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val imageModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
        val localPath = entry.localPath
        val contentUri = entry.id.takeIf { entry.scheme == "content" }?.toUri()
        if (localPath != null || contentUri != null) {
            AsyncImage(
                model = localPath?.let(::File) ?: contentUri,
                contentDescription = entry.name,
                contentScale = ContentScale.Fit,
                modifier = imageModifier,
            )
        } else {
            val loaded by produceState<Result<ByteArray>?>(initialValue = null, entry.id) {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        // Cap in-memory decode: an archive member has no localPath, so it is
                        // buffered whole. Refuse absurd sizes instead of OOM-crashing.
                        if (entry.size > MAX_IMAGE_BYTES) throw IOException("Image too large to preview")
                        Graph.fsRegistry.forId(entry.id).openIn(entry).use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                val n = input.read(chunk)
                                if (n < 0) break
                                total += n
                                if (total > MAX_IMAGE_BYTES) throw IOException("Image too large to preview")
                                out.write(chunk, 0, n)
                            }
                            out.toByteArray()
                        }
                    }
                }
            }
            when (val result = loaded) {
                null -> LoadingIndicator(color = contentColor)
                else -> result.fold(
                    onSuccess = { bytes ->
                        AsyncImage(
                            model = bytes,
                            contentDescription = entry.name,
                            contentScale = ContentScale.Fit,
                            modifier = imageModifier,
                        )
                    },
                    onFailure = { e ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Outlined.BrokenImage,
                                contentDescription = null,
                                tint = contentColor.copy(alpha = 0.7f),
                            )
                            Text(
                                e.message ?: stringResource(R.string.cannot_load, entry.name),
                                color = contentColor.copy(alpha = 0.7f),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}
