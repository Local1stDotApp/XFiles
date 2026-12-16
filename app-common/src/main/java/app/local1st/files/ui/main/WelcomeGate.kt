package app.local1st.files.ui.main

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.local1st.files.R
import app.local1st.files.core.feedback.FeedbackLink
import kotlin.math.min

// The browser tree's metrics (EntryRow): a 12.dp chevron lane is one indent column, and a
// child's line runs down the middle of its parent's lane.
private val Lead = 2.dp
private val Lane = 12.dp
private val Inset = 6.dp
private val Corner = 6.dp

/** Lower than the browser's rows, so that more of the example fits. */
private val RowHeight = 44.dp

/** The page is no wider than this, in the middle of a wider window. */
private val MaxWidth = 560.dp

/** One row of the example tree. Names are sample data and stay as they are on disk. */
private data class SampleRow(
    val name: String,
    val meta: String?,
    val icon: ImageVector,
    /** The order rows are kept in when the window is short: 1 stays longest. */
    val rank: Int,
    val depth: Int = 0,
    val volume: Boolean = false,
)

/**
 * The welcome, seen once. "Everything starts with files" over an example of the tree, the promise
 * that nothing is collected with the feedback address, and at the bottom a card that says what
 * each permission is for, over the button that leads to Android's own questions: file access where
 * it was missing ([askAccess]), and notifications where Android would ask about them
 * ([explainNotifications]). With nothing to ask, the button is just Continue.
 *
 * All of it is on the first screen: the example gives up rows where space is short.
 */
@Composable
internal fun WelcomeGate(
    askAccess: Boolean,
    accessGranted: Boolean,
    explainNotifications: Boolean,
    onPrimary: () -> Unit,
) {
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            val scroll = rememberScrollState()
            WelcomePage(
                modifier = Modifier
                    .testTag("xfiles_welcome")
                    .verticalScroll(scroll)
                    .widthIn(max = MaxWidth)
                    .fillMaxWidth()
                    .heightIn(min = maxHeight),
                heading = { Heading() },
                example = { SampleTree(sampleRows()) },
                privacy = { PrivacyLine(onOpenFeedback = { FeedbackLink.open(context) }) },
                action = {
                    if (askAccess || explainNotifications) {
                        PermissionCard(askAccess, accessGranted, explainNotifications, onPrimary)
                    } else {
                        PrimaryButton(
                            R.string.welcome_continue,
                            onPrimary,
                            Modifier
                                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp)
                                .testTag("xfiles_welcome_continue"),
                        )
                    }
                },
            )
            // Only a window too short for the words themselves, such as a phone held sideways,
            // scrolls; there the page fades out at the bottom instead of a hard cut.
            if (scroll.canScrollForward) {
                val surface = MaterialTheme.colorScheme.surface
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(32.dp)
                        .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0f), surface))),
                )
            }
        }
    }
}

/**
 * The page's parts from top to bottom, at least as tall as the window. The words get the room
 * they need and the example what is left of it. Where there is room to spare, a phone keeps the
 * action at the bottom, within a thumb's reach, and a wider window has the page in the middle.
 */
@Composable
private fun WelcomePage(
    heading: @Composable () -> Unit,
    example: @Composable () -> Unit,
    privacy: @Composable () -> Unit,
    action: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(heading, example, privacy, action), modifier = modifier) { parts, constraints ->
        val (head, tree, line, card) = parts.map { it.single() }
        val width = Constraints.fixedWidth(constraints.maxWidth)
        val gap = 16.dp.roundToPx()
        val top = head.measure(width)
        val promise = line.measure(width)
        val bottom = card.measure(width)
        val words = top.height + promise.height + gap + bottom.height
        val room = (constraints.minHeight - words).coerceAtLeast(0)
        val rows = tree.measure(width.copy(maxHeight = room))

        val spare = room - rows.height
        val wide = constraints.maxWidth >= MaxWidth.roundToPx()
        val above = if (wide) (spare - 32.dp.roundToPx()) / 2 else min(spare * 2 / 5, 72.dp.roundToPx())
        val height = words + room
        layout(constraints.maxWidth, height) {
            var y = above.coerceAtLeast(0)
            top.placeRelative(0, y)
            y += top.height
            rows.placeRelative(0, y)
            y += rows.height
            promise.placeRelative(0, y)
            y += promise.height + gap
            bottom.placeRelative(0, if (wide) y + min(spare, 32.dp.roundToPx()) else height - bottom.height)
        }
    }
}

@Composable
private fun Heading() {
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp)) {
        Text(
            stringResource(R.string.welcome_title),
            // Two lines of about the same length, not a last word on its own.
            style = MaterialTheme.typography.headlineMedium.copy(lineBreak = LineBreak.Heading),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.welcome_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun sampleRows(): List<SampleRow> = listOf(
    SampleRow(
        stringResource(R.string.welcome_internal_storage),
        stringResource(R.string.welcome_this_phone),
        Icons.Outlined.Smartphone,
        rank = 1,
        volume = true,
    ),
    SampleRow("Download", null, Icons.Outlined.Folder, rank = 5, depth = 1),
    SampleRow(
        "Trip.zip",
        stringResource(R.string.welcome_meta_archive),
        Icons.Outlined.FolderZip,
        rank = 2,
        depth = 1,
    ),
    SampleRow(
        stringResource(R.string.welcome_sd_card),
        stringResource(R.string.welcome_removable),
        Icons.Outlined.SdCard,
        rank = 4,
        volume = true,
    ),
    SampleRow(
        stringResource(R.string.apps),
        stringResource(R.string.welcome_apps_meta),
        Icons.Outlined.Apps,
        rank = 3,
    ),
)

/** As many of [rows] as the height allows, and none when that is not at least a parent and its child. */
@Composable
private fun SampleTree(rows: List<SampleRow>) {
    BoxWithConstraints {
        // Two lines of small text each, which grow with the person's font size.
        val fontScale = with(LocalDensity.current) { 12.sp.toDp() / 12.dp }
        val rowHeight = max(RowHeight, 36.dp * fontScale + 8.dp)
        val fit = ((maxHeight - 32.dp) / rowHeight).toInt()
        if (fit < 2) return@BoxWithConstraints
        val shown = rows.filter { it.rank <= fit }
        // A picture of the tree, not a control: read as one description.
        val description = shown.joinToString(", ") { it.name }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .padding(start = 24.dp, end = 24.dp, top = 16.dp)
                .fillMaxWidth()
                .clearAndSetSemantics { contentDescription = description },
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                shown.forEachIndexed { i, row ->
                    val next = shown.getOrNull(i + 1)
                    SampleTreeRow(
                        row,
                        expanded = next != null && next.depth > row.depth,
                        last = next == null || next.depth < row.depth,
                        modifier = Modifier.height(rowHeight),
                    )
                }
            }
        }
    }
}

@Composable
private fun SampleTreeRow(row: SampleRow, expanded: Boolean, last: Boolean, modifier: Modifier) {
    val guide = MaterialTheme.colorScheme.outlineVariant
    val chevron = MaterialTheme.colorScheme.onSurfaceVariant
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier.fillMaxWidth()) {
        Canvas(Modifier.matchParentSize()) {
            mirrored(rtl) { drawGuides(row, expanded, last, guide, 1.dp.toPx()) }
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(Lead + Lane * row.depth))
            Canvas(Modifier.size(Lane)) {
                mirrored(rtl) { drawChevron(expanded, chevron) }
            }
            Box(Modifier.padding(end = 10.dp).size(28.dp), contentAlignment = Alignment.Center) {
                Icon(
                    row.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(if (row.volume) 26.dp else 24.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    row.name,
                    style = if (row.volume) MaterialTheme.typography.titleSmall
                    else MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.meta != null) {
                    Text(
                        row.meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private inline fun DrawScope.mirrored(rtl: Boolean, block: DrawScope.() -> Unit) {
    if (rtl) scale(-1f, 1f, pivot = center) { block() } else block()
}

/** The same lines the browser draws: a parent's line under its chevron, elbows into children. */
private fun DrawScope.drawGuides(row: SampleRow, expanded: Boolean, last: Boolean, color: Color, stroke: Float) {
    val lead = Lead.toPx()
    val unit = Lane.toPx()
    val inset = Inset.toPx()
    val midY = size.height / 2f
    if (expanded) {
        // Starts just under the chevron and runs on to the first child.
        val x = lead + unit * row.depth + inset
        drawLine(color, Offset(x, midY + unit / 2f), Offset(x, size.height), stroke)
    }
    if (row.depth == 0) return
    val x = lead + unit * (row.depth - 1) + inset
    // The arm stops at the row's chevron.
    val endX = lead + unit * row.depth
    if (!last) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), stroke)
        drawLine(color, Offset(x, midY), Offset(endX, midY), stroke, cap = StrokeCap.Round)
    } else {
        val r = min(Corner.toPx(), endX - x)
        val path = Path().apply {
            moveTo(x, 0f)
            lineTo(x, midY - r)
            quadraticTo(x, midY, x + r, midY)
            lineTo(endX, midY)
        }
        drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawChevron(expanded: Boolean, color: Color) {
    val stroke = 1.25.dp.toPx()
    val pad = stroke / 2f + 0.5.dp.toPx()
    val half = size.minDimension / 2f - pad
    val cx = size.width / 2f
    val cy = size.height / 2f
    val path = Path().apply {
        if (expanded) {
            moveTo(cx - half, cy - half / 2f)
            lineTo(cx, cy + half / 2f)
            lineTo(cx + half, cy - half / 2f)
        } else {
            moveTo(cx - half / 2f, cy - half)
            lineTo(cx + half / 2f, cy)
            lineTo(cx - half / 2f, cy + half)
        }
    }
    drawPath(path, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

@Composable
private fun PrivacyLine(onOpenFeedback: () -> Unit) {
    val link = FeedbackLink.NAME
    val full = stringResource(R.string.welcome_privacy_free, link)
    val linkStyle = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    val text = buildAnnotatedString {
        val start = full.indexOf(link)
        if (start < 0) {
            append(full)
        } else {
            append(full.substring(0, start))
            withLink(LinkAnnotation.Clickable("feedback", linkStyle) { onOpenFeedback() }) { append(link) }
            append(full.substring(start + link.length))
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 24.dp, end = 24.dp, top = 12.dp)
            .testTag("xfiles_welcome_privacy"),
    )
}

/** What each permission is for, then the button that leads to Android's questions about them. */
@Composable
private fun PermissionCard(
    askAccess: Boolean,
    accessGranted: Boolean,
    explainNotifications: Boolean,
    onPrimary: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    ) {
        Column(
            Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (askAccess) {
                PermissionEntry(
                    if (accessGranted) Icons.Outlined.Check else Icons.Outlined.FolderOpen,
                    R.string.all_files_access,
                    R.string.storage_access_why,
                    Modifier.testTag("xfiles_storage_access"),
                )
            }
            if (explainNotifications) {
                PermissionEntry(
                    Icons.Outlined.Notifications,
                    R.string.notifications_optional,
                    R.string.notifications_why,
                    Modifier.testTag("xfiles_notifications"),
                )
            }
            if (askAccess) {
                // What the button does next: Android 11 and later grant file access on a
                // settings page, older versions in a dialog.
                Text(
                    stringResource(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            R.string.storage_access_next
                        } else {
                            R.string.storage_access_next_legacy
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
                PrimaryButton(R.string.grant_access, onPrimary, Modifier.testTag("xfiles_grant_access"))
            } else {
                PrimaryButton(R.string.welcome_continue, onPrimary, Modifier.testTag("xfiles_welcome_continue"))
            }
        }
    }
}

@Composable
private fun PermissionEntry(
    icon: ImageVector,
    @StringRes title: Int,
    @StringRes why: Int,
    modifier: Modifier = Modifier,
) {
    // Read in one go: the reason says "this", which is the title's permission.
    Row(
        modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Column {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(why),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PrimaryButton(@StringRes label: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
    ) {
        Text(stringResource(label), textAlign = TextAlign.Center)
    }
}
