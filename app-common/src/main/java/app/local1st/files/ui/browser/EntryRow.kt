package app.local1st.files.ui.browser

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastForEach
import app.local1st.files.R
import app.local1st.files.core.fs.EntryKind
import app.local1st.files.core.fs.XEntry
import app.local1st.files.core.fs.XId
import app.local1st.files.core.thumb.AppIcon
import app.local1st.files.core.thumb.PrivFile
import app.local1st.files.core.thumb.VideoThumb
import app.local1st.files.core.util.FileCategory
import app.local1st.files.core.util.FileTypes
import app.local1st.files.core.util.Format
import app.local1st.files.di.Graph
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// One tree level: 2.dp + 12.dp chevron. The lead keeps the chevron off the
// selection highlight / branch-line cap. Guides use the same width so a child's
// spine runs through the chevron.
private val ChevronGapStart = 2.dp
private val ChevronSize = 12.dp
private val IndentWidth = ChevronGapStart + ChevronSize
private val RowHeight = 56.dp
private val RowCorner = 12.dp
private val SelectionToggleWidth = 48.dp
private val HighlightStroke = 2.dp
private const val HIGHLIGHT_ALPHA = 0.24f
private const val HIGHLIGHT_IN_MS = 250

/**
 * Tree levels a row of [rowWidth] indents before deeper rows share the last one, as in X-plore:
 * the gutter stays within a quarter of the row, so deep names keep their room.
 */
fun treeIndentColumns(rowWidth: Dp): Int =
    (rowWidth * 0.25f / IndentWidth).toInt().coerceAtLeast(2)

/** Action row shown after the pane-root list; same geometry as a depth-0 [EntryRow]. */
@Composable
internal fun AddLocationRow(
    drawn: DrawnRow,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.add_location)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(RowHeight)
            .drawnRow(drawn, RowCorner)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics { contentDescription = label },
    ) {
        Spacer(Modifier.width(IndentWidth))
        Box(Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * A right click opens what a long press does. On Android, Compose's clickables take a press of
 * any mouse button for a click, so a right click on a row would otherwise open it like a left
 * click; nothing maps it to the long click.
 *
 * Read on the way down the tree, before the row's own buttons and its click: a right click
 * anywhere on the row is for the row.
 */
@Composable
private fun Modifier.onSecondaryClick(enabled: Boolean, onSecondaryClick: () -> Unit): Modifier {
    if (!enabled) return this
    val current by rememberUpdatedState(onSecondaryClick)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val right = event.type == PointerEventType.Press && event.buttons.isSecondaryPressed
                // Consumed on the way here: the row shows elsewhere for now (see [FolderMotion]).
                if (right && event.changes.fastAny { !it.isConsumed }) {
                    event.changes.fastForEach { it.consume() }
                    current()
                }
            }
        }
    }
}

/** The outermost layout of a row, in a function of its own: [place] can change with only this composed again. */
@Composable
private fun PlacedRow(place: () -> Modifier, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = place().then(modifier),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun EntryRow(
    node: TreeNode,
    drawn: DrawnRow,
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
    /** A revealed search hit: tinted until the user next touches the pane. */
    highlighted: Boolean = false,
    enabled: Boolean = true,
    richContent: Boolean = true,
    indentColumns: Int = Int.MAX_VALUE,
    branch: BranchLines = BranchLines.None,
    /** The row's place in the list. A state that this reads does not compose the whole row again. */
    place: () -> Modifier,
) {
    val entry = node.entry
    val isVolume = entry.kind == EntryKind.VOLUME_INTERNAL ||
        entry.kind == EntryKind.VOLUME_SD ||
        entry.kind == EntryKind.VOLUME_USB
    val selectable = !isVolume &&
        entry.kind != EntryKind.APPS_ROOT &&
        entry.kind != EntryKind.ROOT &&
        entry.kind != EntryKind.LOCATION &&
        entry.kind != EntryKind.APP_COMPONENT_GROUP &&
        entry.kind != EntryKind.APP_COMPONENT

    val background = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        focused -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    if (!richContent) {
        StartupEntryRow(
            node = node,
            selected = selected,
            focused = focused,
            onClick = onClick,
            enabled = enabled,
            selectable = selectable,
            isVolume = isVolume,
            indentColumns = indentColumns,
            modifier = place(),
        )
        return
    }
    val guideColor = MaterialTheme.colorScheme.outlineVariant
    // Rows deeper than [indentColumns] stop indenting: they share the last column, and so do
    // their lines.
    val column = minOf(node.depth, indentColumns)
    // An outline and a wash of primary over the selection or focus tint: light enough in
    // either theme that the row's own text colours still read. Only the marked row pays for the
    // fade, which is read while drawing so it redraws this row without recomposing it. The mark
    // goes at once when the user moves on.
    val highlightColor = MaterialTheme.colorScheme.primary
    val highlight = if (highlighted) {
        val fade = remember { Animatable(0f) }
        LaunchedEffect(fade) { fade.animateTo(1f, tween(HIGHLIGHT_IN_MS)) }
        fade
    } else {
        null
    }

    // Tree lines, on the focused branch only (see [BranchLines]). Drawn outside the row's rounded
    // shape, so a line meets the next row's instead of breaking at the corners.
    val lines: (DrawScope.() -> Unit)? =
        if (branch == BranchLines.None) null
        else { { drawBranch(node, column, indentColumns, branch, guideColor) } }

    PlacedRow(
        place = place,
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .drawnRow(drawn, RowCorner, lines)
            .background(background)
            .then(
                if (highlight == null) Modifier
                else Modifier.drawBehind {
                    val fraction = highlight.value
                    drawRect(highlightColor, alpha = HIGHLIGHT_ALPHA * fraction)
                    val stroke = HighlightStroke.toPx()
                    drawRoundRect(
                        highlightColor,
                        topLeft = Offset(stroke / 2f, stroke / 2f),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(RowCorner.toPx() - stroke / 2f),
                        style = Stroke(stroke),
                        alpha = fraction,
                    )
                },
            )
            .onSecondaryClick(enabled, onLongClick)
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        if (column > 0) Spacer(Modifier.width(IndentWidth * column))

        // Expand chevron for containers, aligned space for leaves.
        if (entry.isContainer) {
            ExpandChevron(
                expanded = node.expanded,
                label = stringResource(
                    if (node.expanded) R.string.collapse else R.string.expand,
                ),
                animate = true,
            )
        } else {
            Spacer(Modifier.width(IndentWidth))
        }

        // Icon or thumbnail (selection is the trailing control, to avoid mis-taps here).
        Box(Modifier.padding(end = 8.dp), contentAlignment = Alignment.Center) {
            val wantsThumbnail = EntryIcons.wantsThumbnail(entry)
            if (entry.kind == EntryKind.APP) {
                AsyncImage(
                    model = AppIcon(entry.path),
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
            } else if (wantsThumbnail) {
                EntryThumbnail(entry)
            } else {
                EntryIcon(
                    entry,
                    tint = if (entry.isContainer) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                    expanded = node.expanded,
                )
            }
        }

        // Name + details. Weight expresses hierarchy: navigable containers read heavier than
        // plain files, volumes heaviest — the M3 Expressive variable-weight cue.
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = if (isVolume) MaterialTheme.typography.titleMedium
                else MaterialTheme.typography.bodyLarge,
                fontWeight = when {
                    isVolume -> FontWeight.SemiBold
                    entry.isContainer -> FontWeight.Medium
                    else -> FontWeight.Normal
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (node.error != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface,
            )
            val details = node.error ?: entryDetails(node)
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (node.error != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isVolume && entry.progress >= 0f) {
                LinearProgressIndicator(
                    progress = { entry.progress },
                    strokeCap = StrokeCap.Round,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 3.dp, end = 8.dp)
                        .height(4.dp),
                )
            }
        }

        if (node.loading) {
            LoadingIndicator(modifier = Modifier.size(28.dp))
        }

        if (selectable) {
            val description = stringResource(if (selected) R.string.deselect else R.string.select)
            // As tall as the row, so the toggles of neighbouring rows touch. An IconButton's
            // 48.dp target left a strip between them that opened the row instead, easy to hit
            // when ticking down a column. The ripple keeps the button's 40.dp circle.
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(SelectionToggleWidth)
                    .testTag("xfiles_select_${entry.name}")
                    .clickable(
                        interactionSource = null,
                        indication = ripple(bounded = false, radius = 20.dp),
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onToggleSelect,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                SelectionMark(selected, contentDescription = description)
            }
        }
    }
}

@Composable
private fun ExpandChevron(
    expanded: Boolean,
    label: String?,
    animate: Boolean,
) {
    val target = if (expanded) 90f else 0f
    val turned = animateFloatAsState(target, label = "chevron")
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    // Separate sibling so Layout Inspector reports the canvas inset from the
    // selection highlight. Padding on the canvas itself is part of that node's
    // bounds, so the gap disappears.
    Spacer(Modifier.width(ChevronGapStart))
    Canvas(
        Modifier
            .size(ChevronSize)
            .then(
                if (!animate) Modifier
                else Modifier.layout { measurable, constraints ->
                    val chevron = measurable.measure(constraints)
                    val mirror = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
                    layout(chevron.width, chevron.height) {
                        // Turning it as a layer leaves the row as it is drawn. The layer stays, at
                        // rest, until the chevron is next laid out: taking it away as the turn ends
                        // would draw the row again in the middle of the folder's motion.
                        if (Snapshot.withoutReadObservation { turned.value } != target) {
                            chevron.placeWithLayer(0, 0) { rotationZ = mirror * (turned.value - target) }
                        } else {
                            chevron.place(0, 0)
                        }
                    }
                },
            )
            .semantics {
                if (label != null) {
                    contentDescription = label
                }
            },
    ) {
        // Rotate in the draw scope so the layout box stays in this slot.
        // Mirrored right to left, it points at the content and still turns down.
        mirrorForRtl { rotate(target) {
            // 90° tip (45° arms), same opening as Material's chevron, without its
            // 24dp-viewport padding. A square corner-to-corner stroke was ~53° and
            // read as a spike.
            val stroke = 1.25.dp.toPx()
            val pad = stroke / 2f + 0.5.dp.toPx()
            val half = size.minDimension / 2f - pad
            val cx = size.width / 2f
            val cy = size.height / 2f
            val path = Path().apply {
                moveTo(cx - half / 2f, cy - half)
                lineTo(cx + half / 2f, cy)
                lineTo(cx - half / 2f, cy + half)
            }
            drawPath(
                path,
                color,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        } }
    }
}

/** Draws [block] flipped about the vertical centre when the layout runs right to left. */
private inline fun DrawScope.mirrorForRtl(block: DrawScope.() -> Unit) {
    if (layoutDirection == LayoutDirection.Rtl) scale(scaleX = -1f, scaleY = 1f, block = block) else block()
}

/**
 * Trailing selection mark. The unselected ring is drawn rather than a vector [Icon]: each Icon
 * rasterizes its own bitmap on first draw, and expanding a folder brings a dozen rows in within
 * one frame.
 */
@Composable
private fun SelectionMark(selected: Boolean, contentDescription: String?) {
    val tint = if (selected) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.outlineVariant
    if (selected) {
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    } else {
        Canvas(
            Modifier
                .size(22.dp)
                .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
        ) {
            // The ring of Icons.Outlined.RadioButtonUnchecked: radius 9, stroke 2 in its 24-unit box.
            val unit = size.minDimension / 24f
            drawCircle(tint, radius = 9f * unit, style = Stroke(width = 2f * unit))
        }
    }
}

/**
 * Lines of one row on the focused branch. A row's own connector sits at the middle of its
 * column; its children's sits one column right, just under its chevron, or on its own past
 * the indent cap.
 */
private fun DrawScope.drawBranch(
    node: TreeNode,
    column: Int,
    indentColumns: Int,
    branch: BranchLines,
    color: Color,
) {
    // The geometry is from the row's start edge.
    if (layoutDirection == LayoutDirection.Rtl) {
        scale(scaleX = -1f, scaleY = 1f) { drawBranchLtr(node, column, indentColumns, branch, color) }
    } else {
        drawBranchLtr(node, column, indentColumns, branch, color)
    }
}

private fun DrawScope.drawBranchLtr(
    node: TreeNode,
    column: Int,
    indentColumns: Int,
    branch: BranchLines,
    color: Color,
) {
    val unit = IndentWidth.toPx()
    val stroke = 1.dp.toPx()
    val midY = size.height / 2
    val line = Stroke(width = stroke, cap = StrokeCap.Round)
    fun connectorX(depth: Int) = unit * (minOf(depth, indentColumns) - 1) + unit / 2

    if (branch is BranchLines.Through) {
        val x = connectorX(branch.level + 1)
        drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
        return
    }
    if (branch is BranchLines.Inside) {
        // guides[i] tells whether the ancestor at depth i has a following sibling; that
        // ancestor's sibling-spine sits one indent to the left, at level i-1. Only ancestors
        // inside the focused folder count. The spine at this row's OWN level is the connector
        // below, so a last child doesn't get a second, non-closing line over its "└". Past the
        // cap an ancestor's spine would fall on this row's connector and turn a closing "└"
        // into "├", so the last column keeps only this row's own group.
        node.guides.forEachIndexed { i, draw ->
            if (draw && i > branch.focusDepth && i < indentColumns) {
                val gx = unit * (i - 1) + unit / 2
                drawLine(color, Offset(gx, 0f), Offset(gx, size.height), stroke)
            }
        }
    }
    if (column > 0) {
        val x = connectorX(node.depth)
        // Round caps extend past the end by half the stroke; stop at the
        // column edge so the chevron's leading gap stays visible.
        val endX = x + unit / 2 - stroke / 2f
        if (branch == BranchLines.Path || node.isLastChild) {
            // Rounded "└". The path's siblings are not drawn, so its folders always close.
            val r = unit * 0.4f
            val path = Path().apply {
                moveTo(x, 0f)
                lineTo(x, midY - r)
                quadraticBezierTo(x, midY, x + r, midY)
                lineTo(endX, midY)
            }
            drawPath(path, color, style = line)
        } else {
            // "├": the spine continues past this item to its following siblings.
            drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
            drawLine(color, Offset(x, midY), Offset(endX, midY), stroke, cap = StrokeCap.Round)
        }
    }
    if (node.hasChildRows) {
        // From under the chevron down to the children's connector. Past the cap the children
        // share this row's column, so it bends back as an S, the way X-plore does.
        val sx = unit * column + unit / 2
        val sy = midY + ChevronSize.toPx() / 2 + 2.dp.toPx()
        val cx = connectorX(node.depth + 1)
        if (cx == sx) {
            drawLine(color, Offset(sx, sy), Offset(sx, size.height), stroke, cap = StrokeCap.Round)
        } else {
            val h = size.height - sy
            val path = Path().apply {
                moveTo(sx, sy)
                cubicTo(sx, sy + h / 2, cx, size.height - h / 2, cx, size.height)
            }
            drawPath(path, color, style = line)
        }
    }
}

/**
 * First-draw row: same geometry and useful text, without Canvas guides, long-press machinery,
 * ripple/selection buttons, thumbnail painters, or animation nodes. The full row replaces it
 * after the lightweight list has already produced a visible frame.
 */
@Composable
private fun StartupEntryRow(
    node: TreeNode,
    selected: Boolean,
    focused: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    selectable: Boolean,
    isVolume: Boolean,
    indentColumns: Int,
    modifier: Modifier,
) {
    val entry = node.entry
    val background = when {
        selected -> MaterialTheme.colorScheme.secondaryContainer
        focused -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> Color.Transparent
    }
    val wantsThumbnail = EntryIcons.wantsThumbnail(entry)
    val iconSize = when {
        entry.kind == EntryKind.APP -> 32.dp
        wantsThumbnail -> 36.dp
        else -> 24.dp
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(RowHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        val column = minOf(node.depth, indentColumns)
        if (column > 0) Spacer(Modifier.width(IndentWidth * column))
        if (entry.isContainer) {
            ExpandChevron(
                expanded = node.expanded,
                label = null,
                animate = false,
            )
        } else {
            Spacer(Modifier.width(IndentWidth))
        }
        Box(
            Modifier.padding(end = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                EntryIcons.forEntry(entry, expanded = node.expanded),
                contentDescription = null,
                tint = if (entry.isContainer) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                entry.name,
                style = if (isVolume) MaterialTheme.typography.titleMedium
                else MaterialTheme.typography.bodyLarge,
                fontWeight = when {
                    isVolume -> FontWeight.SemiBold
                    entry.isContainer -> FontWeight.Medium
                    else -> FontWeight.Normal
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val details = entryDetails(node)
            if (details.isNotEmpty()) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selectable) {
            Box(Modifier.size(SelectionToggleWidth), contentAlignment = Alignment.Center) {
                SelectionMark(selected, contentDescription = null)
            }
        }
    }
}

/**
 * Thumbnail with a vector-icon fallback: the icon shows until the image actually arrives
 * (video frame extraction can take seconds on a cold cache) and stays if loading fails,
 * so the slot is never blank. Videos additionally get a small play badge.
 */
@Composable
private fun EntryThumbnail(entry: XEntry) {
    val isVideo = FileTypes.categoryOf(entry.name, entry.mime) == FileCategory.VIDEO
    var loaded by remember(entry.id) { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center) {
        if (!loaded) {
            Icon(
                EntryIcons.forEntry(entry),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(24.dp)
                    // A memory-cached thumbnail arrives while the row is first measured, before
                    // this draws; skip the draw then rather than rasterize a hidden vector.
                    .drawWithContent { if (!loaded) drawContent() },
            )
        }
        // LocalFileSystem clears localPath on a row that is, or resolves into, a bin entry,
        // so File() below never follows one. A file:// row without it is read through
        // openIn on IO, which refuses those links; composition does no file I/O here.
        val localPath = entry.localPath
        val grantImage by produceState<ByteArray?>(null, entry.id) {
            if (isVideo || localPath != null || entry.scheme != XId.SCHEME_FILE) return@produceState
            value = withContext(Dispatchers.IO) { thumbnailBytes(entry) }
        }
        val thumbModel = when {
            localPath == null && entry.scheme == XId.SCHEME_FILE && !isVideo -> grantImage
            isVideo && (localPath != null || entry.scheme == XId.SCHEME_ROOT) -> VideoThumb(
                path = localPath ?: entry.path,
                mtime = entry.mtime,
                size = entry.size,
                privileged = localPath == null,
            )
            localPath != null -> File(localPath)
            entry.scheme == XId.SCHEME_ROOT -> PrivFile(entry.path, entry.mtime, entry.size)
            else -> null
        }
        if (thumbModel != null) AsyncImage(
            model = thumbModel,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onState = { loaded = it is AsyncImagePainter.State.Success },
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp)),
        )
        if (isVideo && loaded) {
            Box(
                Modifier
                    .size(16.dp)
                    .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

private const val THUMB_MAX_BYTES = 8L * 1024 * 1024

/** Small decode of a grant-only image. Null when the file is too large or cannot be opened. */
private fun thumbnailBytes(entry: XEntry): ByteArray? = runCatching {
    if (entry.size > THUMB_MAX_BYTES) return null
    Graph.fsRegistry.forId(entry.id).openIn(entry).use { input ->
        val out = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            total += n
            if (total > THUMB_MAX_BYTES) return null
            out.write(chunk, 0, n)
        }
        out.toByteArray()
    }
}.getOrNull()

@Composable
private fun entryDetails(node: TreeNode): String {
    val entry = node.entry
    return when {
        entry.badge != null -> entry.badge
        !entry.isDir && entry.size >= 0 -> Format.details(
            Format.bytes(entry.size),
            Format.dateTime(entry.mtime),
        )
        entry.isDir -> Format.details(
            if (entry.childCountHint >= 0) {
                pluralStringResource(
                    R.plurals.item_count_plural, entry.childCountHint, entry.childCountHint,
                )
            } else "",
            Format.dateTime(entry.mtime),
        )
        else -> ""
    }
}
