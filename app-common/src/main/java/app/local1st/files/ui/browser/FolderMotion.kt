package app.local1st.files.ui.browser

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastAny
import androidx.compose.ui.util.fastFilter
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import androidx.compose.ui.util.fastLastOrNull
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Key of the list's last item, the add-location row. */
internal const val ADD_LOCATION_ROW_KEY = "action:add-location"

/** How far a row's shape stands off the sides of the pane. */
internal val RowInset = 4.dp

/**
 * Opens and closes folders in a pane's list by moving pictures of its rows. All the rows below the
 * folder slide as one sheet, over a picture of the folder's own rows that fades in place; opening a
 * folder may close the one beside it in the same motion (see [folderMotionBands]).
 *
 * The list itself takes its new rows at once, in a frame that looks just like the one before. After
 * that a frame only sets each picture's offset and alpha, and what slides or fades is rendered
 * once, into a texture. `Modifier.animateItem` moves every row by itself instead. On an Android 9
 * phone that took nearly 4 ms of each frame on the UI thread, against 2 here, and one motion in 8
 * missed a refresh, against one in 40. Most of the rest of a frame is drawing, 10 ms there, as
 * Compose has the whole window drawn again for any layer that moves.
 *
 * Any other change to the rows is left to the list's own item animations.
 */
@Stable
internal class FolderMotion(
    private val scope: CoroutineScope,
    private val list: LazyListState,
    rows: List<TreeNode>,
) : RememberObserver {
    /** In the order they are drawn, each over those before it. */
    val pictures = List(MAX_PICTURES) { MotionPicture(this) }

    internal val progress = mutableFloatStateOf(1f)

    /** Whether a folder opens or closes now. */
    val isRunning: Boolean get() = bands.isNotEmpty()

    /** How many times one has opened or closed without being cut off. */
    var finished by mutableIntStateOf(0)
        private set

    /** The rows of the list that are composed, by their keys. */
    internal val drawn = HashMap<String, DrawnRow>()

    /** Rows that the list has let go, or is about to, while a picture still shows them. */
    private val leaving = HashMap<String, DrawnRow>()

    /** The rows that only the pictures draw now. */
    private var held: Set<String> = emptySet()

    /** The motion that runs; empty when nothing moves. */
    private var bands: List<RowBand> = emptyList()
    private var rowHeight = 0
    private var job: Job? = null
    private var composed = rows

    /** Whether rows that only changed inside wait for the motion to end. */
    private val waiting = mutableStateOf(false)

    /**
     * The rows to compose the list with for the controller's [nodes]: those, except that rows that
     * only changed inside wait while a folder moves, as composing them would stall it.
     */
    fun rowsToCompose(nodes: List<TreeNode>): List<TreeNode> {
        if (nodes === composed || bands.isEmpty() || folderEdits(composed, nodes)?.isEmpty() != true) return nodes
        return if (waiting.value) composed else nodes
    }

    /**
     * Call after each composition of the list with the [rows] it has, before it is laid out.
     * [focusedId] is the folder last tapped.
     */
    fun afterCompose(rows: List<TreeNode>, focusedId: String?, enabled: Boolean) {
        val old = composed
        composed = rows
        if (!enabled) return stop()
        if (rows === old) return
        val edits = folderEdits(old, rows)
        if (edits?.isEmpty() == true) return
        if (edits == null || !start(old, rows, edits, focusedId)) stop()
    }

    /**
     * Drops what moves. The list already has every row where it belongs, so call this when that is
     * about to change otherwise, as when it starts to scroll.
     */
    fun stop() {
        if (bands.isEmpty()) return
        bands = emptyList()
        job?.cancel()
        job = null
        pictures.fastForEach { it.hide() }
        val shown = held
        held = emptySet()
        shown.forEach { drawn[it]?.drawAgain() }
        leaving.values.forEach(::letGo)
        leaving.clear()
        waiting.value = false
    }

    private fun start(
        old: List<TreeNode>,
        new: List<TreeNode>,
        edits: List<FolderEdit>,
        focusedId: String?,
    ): Boolean {
        if (scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f || list.isScrollInProgress) return false
        val info = list.layoutInfo
        val items = info.visibleItemsInfo
        val first = items.firstOrNull() ?: return false
        val height = first.size
        // Laid out with the old rows and the add-location row after them, all of them equally tall.
        if (info.totalItemsCount != old.size + 1 || first.key != old.keyAt(first.index)) return false
        if (height <= 0 || items.fastAny { it.size != height }) return false
        val viewport = info.viewportSize.height
        val top = first.offset - info.viewportStartOffset - first.index.toLong() * height
        val newTop = topAfter(
            edits = edits,
            top = top,
            inSight = first.index..items.last().index,
            focus = old.indexOfFirst { it.entry.id == focusedId },
            newCount = new.size + 1,
            rowHeight = height,
            viewport = viewport,
            topPadding = -info.viewportStartOffset,
            bottomPadding = info.afterContentPadding,
        )
        val resting = listOf(RowsNow(0..old.size, top.toDouble()))
        fun plan(now: List<RowsNow>) =
            folderMotionBands(now, edits, newTop, height, viewport, old::keyAt, new::keyAt)
        var next = plan(if (bands.isEmpty()) resting else rowsNow(bands, progress.floatValue, rowHeight))
        // Cut off again and again, a motion can come apart into more pieces than there are pictures.
        if (next.pictured().size > MAX_PICTURES) next = plan(resting)
        val moving = next.pictured()
        if (moving.isEmpty() || moving.size > MAX_PICTURES) return false
        // Rows in sight before and after, but with a whole list's way between.
        if (moving.fastAny { it.shown.size > 4 * (viewport / height + 1) }) return false

        // The rows on their way out leave the list in this frame: hold on to what they drew.
        val going = HashSet<String>()
        val holding = HashSet<String>()
        moving.fastForEach { band -> (if (band.rows.isEmpty()) going else holding) += band.shown }
        going.forEach { key ->
            val row = drawn[key] ?: return@forEach
            leaving.put(key, row)?.let { if (it !== row) letGo(it) }
        }
        leaving.entries.removeAll { (key, row) ->
            val shows = key in going || key in holding && key !in drawn
            if (!shows) letGo(row)
            !shows
        }
        pictures.fastForEachIndexed { i, picture ->
            val band = moving.getOrNull(i)
            if (band != null) picture.show(band, height, viewport) else picture.hide()
        }
        val before = held
        held = holding
        before.forEach { drawn[it]?.drawAgain() }
        holding.forEach { if (it !in before) drawn[it]?.drawAgain() }
        bands = next
        rowHeight = height
        progress.floatValue = 0f
        waiting.value = true
        // The list lays its new rows out there at once, without its item animations: the rows would
        // move twice.
        val (row, scrolled) = scrollPositionFor(
            newTop, -info.viewportStartOffset, height, new.size,
            list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset,
        )
        list.requestScrollToItem(row, scrolled)
        job?.cancel()
        job = scope.launch {
            play()
            stop()
            finished++
        }
        return true
    }

    private suspend fun play() {
        val scale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        var start = Long.MIN_VALUE
        do {
            val goesOn = withFrameNanos { now ->
                // The frame before this one, which took the new rows, was the motion's first.
                if (start == Long.MIN_VALUE) start = now - FIRST_FRAME_NANOS
                val time = ((now - start) / scale).toLong()
                progress.floatValue = MotionCurve.getValueFromNanos(time)
                !MotionCurve.isFinishedFromNanos(time)
            }
        } while (goesOn)
    }

    /** Whether one of the pictures draws the row with [key], so that it must not draw itself. */
    internal fun holds(key: String): Boolean = key in held

    /** Whether something else than the row with [key] shows [y] px down that row, where taps go to it. */
    internal fun isElsewhere(key: String, y: Float): Boolean {
        if (key !in held) return false
        val own = pictures.fastFirstOrNull { it.placeOf(key) != null } ?: return false
        val at = (own.placeOf(key) ?: return false) + y
        return pictures.fastLastOrNull { it.covers(at) } !== own || abs(own.offsetNow()) > rowHeight / 4
    }

    /** The row to draw for [key] in a picture whose rows have [left] the list, or are in it. */
    internal fun rowFor(key: String, left: Boolean): DrawnRow? =
        if (left) leaving[key] else drawn[key] ?: leaving[key]

    internal fun onGone(row: DrawnRow) {
        if (drawn[row.key] === row) drawn.remove(row.key)
        // Pushed off the screen, where the list lets go of it, but still on its way there.
        if (row.key in held && row.key !in leaving) leaving[row.key] = row
        if (leaving[row.key] !== row) letGo(row)
    }

    private fun letGo(row: DrawnRow) {
        if (drawn[row.key] !== row) row.release()
    }

    override fun onRemembered() = Unit
    override fun onForgotten() = stop()
    override fun onAbandoned() = Unit
}

private fun List<TreeNode>.keyAt(index: Int): String =
    if (index < size) this[index].key else ADD_LOCATION_ROW_KEY

/** The bands that need a picture: not those at the top that stay as they are, nor any out of sight. */
private fun List<RowBand>.pictured(): List<RowBand> =
    dropWhile { it.rests || it.shown.isEmpty() }.fastFilter { it.shown.isNotEmpty() }

/** Enough for a folder that closes another as it opens, and for that to be cut off by one more. */
private const val MAX_PICTURES = 7

private const val FIRST_FRAME_NANOS = 16_666_667L

private val MotionCurve = TargetBasedAnimation(
    animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow, visibilityThreshold = 0.0005f),
    typeConverter = Float.VectorConverter,
    initialValue = 0f,
    targetValue = 1f,
)

/** One picture of a [FolderMotion]: a band of rows that moves and fades as one. */
@Stable
internal class MotionPicture(internal val motion: FolderMotion) {
    internal var band: RowBand? = null
        private set
    internal var rowHeight = 0
        private set
    internal var height = 0
        private set
    internal var layer: (GraphicsLayerScope.() -> Unit)? = null
        private set
    internal var layoutNode: PictureLayoutNode? = null
    internal var drawNode: PictureDrawNode? = null

    /** Rows that stay lie on the pane's colour, down to its end, so they cover what they slide over. */
    internal val isSheet: Boolean get() = band?.let { it.fromAlpha == 1f && it.toAlpha == 1f } == true

    internal fun show(band: RowBand, rowHeight: Int, viewport: Int) {
        this.band = band
        this.rowHeight = rowHeight
        height = if (isSheet) {
            ceil(viewport - minOf(band.top, band.top + band.offset)).toInt().coerceAtLeast(0)
        } else {
            band.shown.size * rowHeight
        }
        // A new one for each motion, so that placing the picture applies it.
        layer = {
            // A folder's own row turns its chevron and fades its touch meanwhile, which would
            // render a texture again on every frame.
            if (!band.hasFolder) compositingStrategy = CompositingStrategy.Offscreen
            translationY = band.top + band.offset * (1f - motion.progress.floatValue)
            alpha = lerp(band.fromAlpha, band.toAlpha, motion.progress.floatValue).coerceIn(0f, 1f)
        }
        layoutNode?.invalidateMeasurement()
        drawNode?.invalidateDraw()
    }

    internal fun hide() {
        if (band == null) return
        band = null
        height = 0
        layer = null
        layoutNode?.invalidateMeasurement()
        drawNode?.invalidateDraw()
    }

    /** How far the rows still are from their places. */
    internal fun offsetNow(): Float = (band?.offset ?: 0f) * (1f - motion.progress.floatValue)

    /** Where the list has the row with [key], in px from the top of the pane, if it shows here and stays. */
    internal fun placeOf(key: String): Float? {
        val band = band?.takeUnless { it.rows.isEmpty() } ?: return null
        val row = band.shown.indexOf(key)
        return if (row < 0) null else band.top + row * rowHeight
    }

    /** Whether this shows at [y] px from the top of the pane now. */
    internal fun covers(y: Float): Boolean {
        val top = (band ?: return false).top + offsetNow()
        return y >= top && y < top + height
    }
}

/**
 * What one composed row of a pane's list draws: its content, in a layer with the row's rounded
 * shape, and its tree lines. A picture can show that on after the row has left the list. Remembered
 * in the row's composition.
 */
internal class DrawnRow(val key: String, internal val motion: FolderMotion) : RememberObserver {
    internal var node: DrawnRowNode? = null
    internal var lines: (DrawScope.() -> Unit)? = null
    private var context: GraphicsContext? = null
    private var layer: GraphicsLayer? = null

    /** The layer to place the row's content in. */
    internal fun layer(context: GraphicsContext): GraphicsLayer = layer ?: context.createGraphicsLayer().also {
        it.clip = true
        this.context = context
        layer = it
    }

    internal fun release() {
        layer?.let { context?.releaseGraphicsLayer(it) }
        layer = null
    }

    /** Has the row look again at whether to show itself. What it draws is not recorded again. */
    internal fun drawAgain() {
        node?.invalidateDraw()
    }

    /** Draws the row in a picture. False when it has drawn nothing yet. */
    internal fun draw(scope: DrawScope): Boolean {
        scope.drawLayer(layer ?: return false)
        lines?.invoke(scope)
        return true
    }

    override fun onRemembered() {
        motion.drawn[key] = this
    }

    override fun onForgotten() = motion.onGone(this)

    override fun onAbandoned() = Unit
}

/**
 * Clips the row to a shape with this [corner], as `Modifier.clip` does, but in a layer that [row]
 * keeps for a [MotionPicture] to draw, and draws its tree [lines] over it, outside the shape.
 *
 * In the place of `clip`, not around it: a layer more for each row costs every frame of a scroll.
 * Putting one in only for a motion does not work either: Compose 1.13.1 miscounts a layer's users
 * when the only layer drawn in another changes, and drops what a row drew while it still shows.
 */
internal fun Modifier.drawnRow(row: DrawnRow, corner: Dp, lines: (DrawScope.() -> Unit)? = null): Modifier =
    this then DrawnRowElement(row, lines) then RowLayerElement(row, corner)

private class DrawnRowElement(private val row: DrawnRow, private val lines: (DrawScope.() -> Unit)?) :
    ModifierNodeElement<DrawnRowNode>() {
    override fun create() = DrawnRowNode(row, lines)

    override fun update(node: DrawnRowNode) = node.update(row, lines)

    override fun equals(other: Any?) = other is DrawnRowElement && other.row === row && other.lines === lines

    override fun hashCode() = row.hashCode() * 31 + lines.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "drawnRow"
    }
}

/** Shows the row where the list has it, unless a picture shows it. */
internal class DrawnRowNode(private var row: DrawnRow, private var lines: (DrawScope.() -> Unit)?) :
    Modifier.Node(), DrawModifierNode, PointerInputModifierNode {

    override fun onAttach() {
        row.node = this
        row.lines = lines
    }

    override fun onDetach() {
        if (row.node === this) row.node = null
    }

    fun update(row: DrawnRow, lines: (DrawScope.() -> Unit)?) {
        if (row !== this.row && this.row.node === this) this.row.node = null
        this.row = row
        this.lines = lines
        row.node = this
        row.lines = lines
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        // In one place only: Android 10 and later render a texture again on every frame when
        // something in it is also drawn elsewhere.
        if (row.motion.holds(row.key)) return
        drawContent()
        lines?.invoke(this)
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        val down = pointerEvent.changes.fastFirstOrNull { it.changedToDown() } ?: return
        // A tap would open another row than the one it is on. Drags still scroll.
        if (row.motion.isElsewhere(row.key, down.position.y)) {
            pointerEvent.changes.fastForEach { if (it.changedToDown()) it.consume() }
        }
    }

    override fun onCancelPointerInput() = Unit
}

private class RowLayerElement(private val row: DrawnRow, private val corner: Dp) :
    ModifierNodeElement<RowLayerNode>() {
    override fun create() = RowLayerNode(row, corner)

    override fun update(node: RowLayerNode) {
        node.row = row
        node.corner = corner
        node.invalidatePlacement()
    }

    override fun equals(other: Any?) = other is RowLayerElement && other.row === row && other.corner == corner

    override fun hashCode() = row.hashCode() * 31 + corner.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "rowLayer"
        properties["corner"] = corner
    }
}

/** Places the row's content in the layer that its [row] keeps. */
private class RowLayerNode(var row: DrawnRow, var corner: Dp) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val layer = row.layer(requireGraphicsContext())
            layer.setRoundRectOutline(cornerRadius = corner.toPx())
            placeable.placeWithLayer(0, 0, layer)
        }
    }
}

/** Shows [picture] while it moves, over the [pane]'s colour. Goes over the list, in a box that it fills. */
internal fun Modifier.motionPicture(picture: MotionPicture, pane: Color): Modifier =
    this then PictureLayoutElement(picture) then PictureDrawElement(picture, pane)

private class PictureLayoutElement(private val picture: MotionPicture) : ModifierNodeElement<PictureLayoutNode>() {
    override fun create() = PictureLayoutNode(picture)

    override fun update(node: PictureLayoutNode) = node.update(picture)

    override fun equals(other: Any?) = other is PictureLayoutElement && other.picture === picture

    override fun hashCode() = picture.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "motionPicture"
    }
}

internal class PictureLayoutNode(private var picture: MotionPicture) : Modifier.Node(), LayoutModifierNode {
    override fun onAttach() {
        picture.layoutNode = this
    }

    override fun onDetach() {
        if (picture.layoutNode === this) picture.layoutNode = null
    }

    fun update(picture: MotionPicture) {
        if (this.picture.layoutNode === this) this.picture.layoutNode = null
        this.picture = picture
        picture.layoutNode = this
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, picture.height))
        return layout(constraints.maxWidth, 0) {
            val layer = picture.layer
            if (layer != null) placeable.placeWithLayer(0, 0, layerBlock = layer) else placeable.place(0, 0)
        }
    }
}

private class PictureDrawElement(private val picture: MotionPicture, private val pane: Color) :
    ModifierNodeElement<PictureDrawNode>() {
    override fun create() = PictureDrawNode(picture, pane)

    override fun update(node: PictureDrawNode) = node.update(picture, pane)

    override fun equals(other: Any?) =
        other is PictureDrawElement && other.picture === picture && other.pane == pane

    override fun hashCode() = picture.hashCode() * 31 + pane.hashCode()

    override fun InspectorInfo.inspectableProperties() {
        name = "motionPictureContent"
        properties["pane"] = pane
    }
}

internal class PictureDrawNode(private var picture: MotionPicture, private var pane: Color) :
    Modifier.Node(), DrawModifierNode {
    private var empty: GraphicsLayer? = null

    override fun onAttach() {
        picture.drawNode = this
    }

    override fun onDetach() {
        if (picture.drawNode === this) picture.drawNode = null
        empty?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        empty = null
    }

    fun update(picture: MotionPicture, pane: Color) {
        if (this.picture.drawNode === this) this.picture.drawNode = null
        this.picture = picture
        picture.drawNode = this
        this.pane = pane
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val band = picture.band ?: return
        if (picture.isSheet) drawRect(pane)
        val side = RowInset.toPx()
        var layers = 0
        band.shown.fastForEachIndexed { i, key ->
            val row = picture.motion.rowFor(key, left = band.rows.isEmpty()) ?: return@fastForEachIndexed
            val top = i * picture.rowHeight.toFloat()
            inset(side, top, side, size.height - top - picture.rowHeight) { if (row.draw(this)) layers++ }
        }
        // A row's layer must not be the only one in here: see Modifier.drawnRow for what Compose
        // makes of that when this shows another row next.
        if (layers == 1) {
            drawLayer(empty ?: requireGraphicsContext().createGraphicsLayer().also { empty = it })
        }
    }
}
