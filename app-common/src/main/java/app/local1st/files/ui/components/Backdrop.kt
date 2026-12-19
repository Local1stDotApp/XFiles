package app.local1st.files.ui.components

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.exp

/**
 * A page's content as the floating bars over it see it, so they can show it under them through a
 * progressive blur, as iOS's bars do: sharp at the bar's inner edge, more and more blurred towards
 * the screen's edge. The page keeps what it draws in a graphics layer, and each bar draws that
 * layer again under itself through Compose's own progressive blur ([BlurRadiusSpec]). The bar
 * draws the very layer the page keeps drawing into, so its blur follows the content as it moves.
 * Only Android 13 and later can vary a blur's strength ([rememberBackdrop] gives null before), and
 * there the bars keep a fade only.
 */
class Backdrop internal constructor(internal val content: GraphicsLayer) {
    /** Where the content is laid out, while it is. */
    internal var source: LayoutCoordinates? = null
        set(value) {
            field = value
            bars.forEach { it.follow() }
        }

    /** The bars drawing the content, which redraw when it moves under them. */
    internal val bars = mutableSetOf<BackdropBlurNode>()
}

/** The page's [Backdrop], for the bars inside the page to read. */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val content = rememberGraphicsLayer()
    return remember(content) { Backdrop(content) }
}

/**
 * On the page's content: keeps what it draws for the bars to blur. Give it the page's background
 * after this modifier, so the blur is of the page as seen and not of rows over nothing.
 */
fun Modifier.backdropSource(backdrop: Backdrop?): Modifier =
    if (backdrop == null) this else this then BackdropSourceElement(backdrop)

/** The blur at the screen's edge; it eases to none at the bar's inner edge (see [ramp]). */
private val EdgeBlur = 16.dp

/** How steeply [ramp] grows: higher keeps more of the bar near sharp. */
private const val RAMP_CURVE = 3f

/**
 * How much of [EdgeBlur] applies at [s], from 0 at the bar's inner edge to 1 at the screen's edge.
 * The blur's radius grows in proportion, and the eye reads blur by ratio: on a straight ramp text
 * is sharp for the first few pixels and an even smear from there, so the bar looks cut in two.
 * Growing it exponentially makes each step towards the edge look about as much more blurred as
 * the step before.
 */
private fun ramp(s: Float): Float = (exp(RAMP_CURVE * s) - 1f) / (exp(RAMP_CURVE) - 1f)

/** How far up a top bar, from its inner edge, its blur reaches [EdgeBlur]. */
private const val TOP_FULL_AT = 0.5f

/**
 * How much of [EdgeBlur] applies at [s] in a top bar, from 0 at its inner edge to 1 at the screen's
 * edge. [ramp] stays near sharp too far up for a bar with a title: the title sat over readable text.
 * This S-curve starts gently in the space under the bar's words ([TopBarFootPadding]), is past the
 * point where text stops reading by the subtitle, and levels off with no corner. Its steepest step
 * is still gentler than [ramp]'s was under the status bar, so nowhere does the blur visibly jump.
 */
private fun topRamp(s: Float): Float = sCurve(s / TOP_FULL_AT)

/** From 0 at [x] = 0 to 1 at [x] = 1 and beyond, starting and ending gently. */
private fun sCurve(x: Float): Float = x.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/**
 * The points a blur's curve is drawn through. Compose takes at most 16 and runs straight between
 * them; spread over the part of the bar where the blur changes, the line stays within a tenth of a
 * dp of the curve.
 */
private const val STOPS = 16

/** Full from the top of the screen down to [TOP_FULL_AT], then along [topRamp] to none at the foot. */
private val BlurStrongAtTop = BlurRadiusSpec.verticalGradient(
    listOf(BlurStop(0f, EdgeBlur)) + List(STOPS - 1) { i ->
        // From the bar's inner edge (s = 0, at the foot) up to TOP_FULL_AT.
        val s = TOP_FULL_AT * i / (STOPS - 2)
        BlurStop(1f - s, EdgeBlur * topRamp(s))
    },
)

/** None at the top, the bar's inner edge, growing along [ramp] to [EdgeBlur] at the foot. */
private val BlurStrongAtBottom = BlurRadiusSpec.verticalGradient(
    List(STOPS) { i ->
        val s = i / (STOPS - 1f)
        BlurStop(s, EdgeBlur * ramp(s))
    },
)

/**
 * How far up a soft top edge, from its foot, it reaches its full strength. This and the numbers
 * below are measured from iOS 27.2's soft scroll edge, which fades what passes under a bar more
 * than it smears it. Everything in it grows along one [sCurve]: a light blur, a wide glow of the
 * content's colours over that, and the page's colour over both.
 */
private const val SOFT_FULL_AT = 0.72f

/** The light blur at full strength: a deviation of 2.2 dp, which Compose gives at twice the radius. */
private val SoftBlur = 4.4.dp

/** The glow's blur: a deviation of 28 dp, which the platform's own blur gives at 1.73 times the radius. */
private val SoftGlow = 48.dp

/**
 * How much of the content below a soft edge its glow also takes in, two deviations of its blur.
 * Without it every line of text that came in over the foot changed the whole glow at once, and the
 * edge flickered as the page scrolled.
 */
private val SoftGlowReach = 56.dp

/** How much of the content the glow replaces at full strength. */
private const val SOFT_GLOW_SHARE = 0.65f

/** How much of the page's colour lies over the content at full strength. */
private const val SOFT_PAGE_SHARE = 0.5f

/** Where a soft edge changes, from its top down, each with how much of its full strength it has there. */
private val SoftStops = listOf(0f to 1f) + List(STOPS - 1) { i ->
    val x = 1f - i / (STOPS - 2f)
    1f - SOFT_FULL_AT * x to sCurve(x)
}

private val BlurSoftAtTop = BlurRadiusSpec.verticalGradient(
    SoftStops.map { (at, strength) -> BlurStop(at, SoftBlur * strength) },
)

/** [color] along a soft edge, at [most] where the edge is at full strength. */
private fun softFade(color: Color, most: Float): Brush = Brush.verticalGradient(
    *SoftStops.map { (at, strength) -> at to color.copy(alpha = most * strength) }.toTypedArray(),
)

private val SoftGlowFade = softFade(Color.Black, SOFT_GLOW_SHARE)

/** The page's colour over a soft edge's content. */
internal fun softPageFade(page: Color): Brush = softFade(page, SOFT_PAGE_SHARE)

/** How a bar shows the content under itself. */
enum class BackdropLook(internal val blur: BlurRadiusSpec) {
    /** Blurred, most at the top edge and not at all at the bottom one. */
    StrongAtTop(BlurStrongAtTop),

    /** Blurred, most at the bottom edge and not at all at the top one. */
    StrongAtBottom(BlurStrongAtBottom),

    /** Faded towards the top edge as iOS's soft scroll edge, without the page's colour. */
    SoftAtTop(BlurSoftAtTop),
}

/**
 * Draws [backdrop]'s content under this element with [look]. The element's own drawing stays
 * sharp on top. Draws nothing without one.
 */
fun Modifier.backdropBlur(backdrop: Backdrop?, look: BackdropLook): Modifier =
    if (backdrop == null) this else this then BackdropBlurElement(backdrop, look)

private data class BackdropSourceElement(val backdrop: Backdrop) : ModifierNodeElement<BackdropSourceNode>() {
    override fun create() = BackdropSourceNode(backdrop)

    override fun update(node: BackdropSourceNode) {
        node.backdrop = backdrop
    }
}

private class BackdropSourceNode(backdrop: Backdrop) :
    Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode, GlobalPositionAwareModifierNode {

    var backdrop = backdrop
        set(value) {
            if (value === field) return
            leave()
            field = value
            placed?.let { value.source = it }
        }

    private var placed: LayoutCoordinates? = null

    override fun onPlaced(coordinates: LayoutCoordinates) = place(coordinates)

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) = place(coordinates)

    private fun place(coordinates: LayoutCoordinates) {
        placed = coordinates
        backdrop.source = coordinates
    }

    /** Off screen, the bars stop drawing what the content last drew. */
    private fun leave() {
        val placed = placed ?: return
        if (backdrop.source === placed) backdrop.source = null
    }

    override fun onDetach() {
        leave()
        placed = null
    }

    override fun ContentDrawScope.draw() {
        backdrop.content.record { this@draw.drawContent() }
        drawLayer(backdrop.content)
    }
}

private data class BackdropBlurElement(val backdrop: Backdrop, val look: BackdropLook) :
    ModifierNodeElement<BackdropBlurNode>() {
    override fun create() = BackdropBlurNode(backdrop, look)

    override fun update(node: BackdropBlurNode) = node.update(backdrop, look)
}

internal class BackdropBlurNode(private var backdrop: Backdrop, private var look: BackdropLook) :
    Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode, GlobalPositionAwareModifierNode {

    /** Holds the content as seen through the blur, which applies to the layer as a whole. */
    private var layer: GraphicsLayer? = null

    /** For [BackdropLook.SoftAtTop]: the content's glow, and the same glow fading out downwards. */
    private var glow: GraphicsLayer? = null
    private var fadedGlow: GraphicsLayer? = null
    private var effectSize = Size.Unspecified
    private var effectDensity = 0f
    private var placed: LayoutCoordinates? = null

    /** Where the content's corner was in this element when it last drew, or null if it drew none. */
    private var drawnShift: Offset? = null

    fun update(backdrop: Backdrop, look: BackdropLook) {
        if (backdrop !== this.backdrop) {
            if (isAttached) {
                this.backdrop.bars -= this
                backdrop.bars += this
            }
            this.backdrop = backdrop
        }
        if (look != this.look) {
            this.look = look
            effectSize = Size.Unspecified
            if (isAttached) releaseGlow()
        }
    }

    override fun onAttach() {
        backdrop.bars += this
    }

    override fun onDetach() {
        backdrop.bars -= this
        layer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        layer = null
        releaseGlow()
        effectSize = Size.Unspecified
        placed = null
        drawnShift = null
    }

    private fun releaseGlow() {
        glow?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        glow = null
        fadedGlow?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        fadedGlow = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        placed = coordinates
        follow()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        placed = coordinates
        follow()
    }

    /**
     * Redraws when the content has moved against this element, or come or gone, since it last
     * drew. A move of either one's layer alone, as a bar sliding with the keyboard, draws nothing
     * by itself.
     */
    fun follow() {
        if (isAttached && shift(placed) != drawnShift) invalidateDraw()
    }

    /** Where the content's corner is in this element. */
    private fun shift(here: LayoutCoordinates?): Offset? {
        val source = backdrop.source?.takeIf { it.isAttached } ?: return null
        if (here == null || !here.isAttached) return null
        return here.localPositionOf(source, Offset.Zero)
    }

    override fun ContentDrawScope.draw() {
        val shift = shift(requireLayoutCoordinates())
        drawnShift = shift
        if (shift != null && size.minDimension >= 1f) {
            val layer = layer ?: requireGraphicsContext().createGraphicsLayer().also {
                it.clip = true
                layer = it
            }
            val resized = size != effectSize || density != effectDensity
            if (resized) {
                effectSize = size
                effectDensity = density
                layer.renderEffect = look.blur.createRenderEffect(size, this, TileMode.Clamp)
            }
            layer.record { translate(shift.x, shift.y) { drawLayer(backdrop.content) } }
            drawLayer(layer)
            if (look == BackdropLook.SoftAtTop) drawGlow(shift, resized)
        }
        drawContent()
    }

    /** The content's glow over its light blur, most at the top and none at the foot. */
    private fun ContentDrawScope.drawGlow(shift: Offset, resized: Boolean) {
        val context = requireGraphicsContext()
        val glow = glow ?: context.createGraphicsLayer().also {
            it.clip = true
            glow = it
        }
        val faded = fadedGlow ?: context.createGraphicsLayer().also {
            // On its own, so the fade cuts into the glow and not into what is under it.
            it.compositingStrategy = CompositingStrategy.Offscreen
            it.clip = true
            fadedGlow = it
        }
        if (resized || glow.renderEffect == null) {
            // Mirrored at the top of the screen, where there is no more content to take in: a
            // stretched last row of pixels would flicker as the foot did.
            glow.renderEffect = SoftGlow.toPx().let { BlurEffect(it, it, TileMode.Mirror) }
        }
        val reach = IntSize(ceil(size.width).toInt(), ceil(size.height + SoftGlowReach.toPx()).toInt())
        glow.record(size = reach) { translate(shift.x, shift.y) { drawLayer(backdrop.content) } }
        faded.record {
            drawLayer(glow)
            drawRect(SoftGlowFade, blendMode = BlendMode.DstIn)
        }
        drawLayer(faded)
    }
}
