package app.local1st.files.ui.main

import android.os.Build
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
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.local1st.files.R
import app.local1st.files.core.feedback.FeedbackLink
import kotlin.math.min

// The browser tree's metrics (EntryRow): a 12.dp chevron lane is one indent column, and a
// child's line runs down the middle of its parent's lane.
private val Lead = 2.dp
private val Lane = 12.dp
private val Inset = 6.dp
private val Corner = 6.dp
private val FileGap = 2.dp
private val RowHeight = 48.dp

/** One row of the example tree. Names are sample data and stay as they are on disk. */
private data class SampleRow(
    val name: String,
    val meta: String?,
    val icon: ImageVector,
    val depth: Int = 0,
    val container: Boolean = true,
    val expanded: Boolean = false,
    val last: Boolean = false,
    val volume: Boolean = false,
)

/**
 * The welcome, seen once. "Everything starts with files" over an example of the tree, the promise
 * that nothing is collected with the feedback address, and at the bottom either the All files
 * access request, saying what the access is for and what Grant access does next (a new install),
 * or Continue (an update from a version without the welcome, which already has access).
 */
@Composable
internal fun WelcomeGate(needsAccess: Boolean, onPrimary: () -> Unit) {
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
        // A short window, such as a phone held sideways, has no room for the access card under
        // the example: there the card scrolls with the rest instead of covering it.
        val pinCard = maxHeight >= PinnedCardMinHeight
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .testTag("xfiles_welcome"),
        ) {
            val scroll = rememberScrollState()
            Box(
                Modifier
                    .weight(1f)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth(),
            ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(40.dp))
                Text(
                    stringResource(R.string.welcome_title),
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.welcome_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                SampleTree(sampleRows())
                Spacer(Modifier.height(16.dp))
                PrivacyLine(onOpenFeedback = { FeedbackLink.open(context) })
                Spacer(Modifier.height(16.dp))
                if (needsAccess && !pinCard) {
                    AccessCard(
                        onGrantAccess = onPrimary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 16.dp),
                    )
                }
            }
            // More below: the list fades out under the access card instead of a hard cut.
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
            if (needsAccess) {
                if (pinCard) {
                    AccessCard(
                        onGrantAccess = onPrimary,
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                    )
                }
            } else {
                Button(
                    onClick = onPrimary,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 16.dp)
                        .height(52.dp)
                        .testTag("xfiles_welcome_continue"),
                ) {
                    Text(stringResource(R.string.welcome_continue))
                }
            }
        }
        }
    }
}

/** Below this height the access card would cover most of the welcome, so it scrolls instead. */
private val PinnedCardMinHeight = 560.dp

@Composable
private fun sampleRows(): List<SampleRow> {
    val rows = mutableListOf(
        SampleRow(
            stringResource(R.string.welcome_internal_storage),
            stringResource(R.string.welcome_this_phone),
            Icons.Outlined.Smartphone,
            expanded = true,
            volume = true,
        ),
        SampleRow("Download", null, Icons.Outlined.Folder, depth = 1),
        SampleRow(
            "Trip.zip",
            stringResource(R.string.welcome_meta_archive),
            Icons.Outlined.FolderZip,
            depth = 1,
            last = true,
        ),
    )
    rows += SampleRow(
        stringResource(R.string.welcome_sd_card),
        stringResource(R.string.welcome_removable),
        Icons.Outlined.SdCard,
        volume = true,
    )
    rows += SampleRow(
        stringResource(R.string.apps),
        stringResource(R.string.welcome_apps_meta),
        Icons.Outlined.Apps,
    )
    return rows
}

@Composable
private fun SampleTree(rows: List<SampleRow>) {
    // A picture of the tree, not a control: read as one description.
    val description = rows.joinToString(", ") { it.name }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = description },
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            rows.forEach { SampleTreeRow(it) }
        }
    }
}

@Composable
private fun SampleTreeRow(row: SampleRow) {
    val guide = MaterialTheme.colorScheme.outlineVariant
    val chevron = MaterialTheme.colorScheme.onSurfaceVariant
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(
        Modifier
            .fillMaxWidth()
            .height(RowHeight),
    ) {
        Canvas(Modifier.matchParentSize()) {
            mirrored(rtl) { drawGuides(row, guide, 1.dp.toPx()) }
        }
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(Lead + Lane * row.depth))
            if (row.container) {
                Canvas(Modifier.size(Lane)) {
                    mirrored(rtl) { drawChevron(row.expanded, chevron) }
                }
            } else {
                Spacer(Modifier.width(Lane))
            }
            Box(Modifier.padding(end = 10.dp).size(28.dp), contentAlignment = Alignment.Center) {
                Icon(
                    row.icon,
                    contentDescription = null,
                    tint = if (row.container) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(if (row.volume) 26.dp else 24.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    row.name,
                    style = if (row.volume) MaterialTheme.typography.titleSmall
                    else MaterialTheme.typography.bodyMedium,
                    fontWeight = if (row.container) FontWeight.Medium else FontWeight.Normal,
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
private fun DrawScope.drawGuides(row: SampleRow, color: Color, stroke: Float) {
    val lead = Lead.toPx()
    val unit = Lane.toPx()
    val inset = Inset.toPx()
    val midY = size.height / 2f
    if (row.expanded) {
        // Starts just under the chevron and runs on to the first child.
        val x = lead + unit * row.depth + inset
        drawLine(color, Offset(x, midY + unit / 2f), Offset(x, size.height), stroke)
    }
    if (row.depth == 0) return
    val x = lead + unit * (row.depth - 1) + inset
    // Into a folder the arm stops at its chevron; into a file or app it crosses the empty lane.
    val endX = lead + unit * row.depth + if (row.container) 0f else unit - FileGap.toPx()
    if (!row.last) {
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
    val link = FeedbackLink.DISPLAY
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
        modifier = Modifier.testTag("xfiles_welcome_privacy"),
    )
}

@Composable
private fun AccessCard(onGrantAccess: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.all_files_access),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                stringResource(R.string.storage_access_why),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("xfiles_storage_access_why"),
            )
            // What the button does next: Android 11 and later grant it on a settings page, older
            // versions in a dialog.
            Text(
                stringResource(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        R.string.storage_access_next
                    } else {
                        R.string.storage_access_next_legacy
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onGrantAccess,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("xfiles_grant_access"),
            ) {
                Text(stringResource(R.string.grant_access))
            }
        }
    }
}
