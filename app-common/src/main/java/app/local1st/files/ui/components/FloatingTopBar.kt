package app.local1st.files.ui.components

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The scroll behaviour of a top bar that gets out of a page's way: Material's own
 * [TopAppBarDefaults.enterAlwaysScrollBehavior], the Compose form of a View toolbar's
 * `scroll|enterAlways|snap`. The bar and the content move as one sheet: the bar collapses exactly
 * as far as the finger pushes the content, its height shrinks with it so the Scaffold's content
 * padding (and the list under it) follows at the same speed, it comes back the same way on any
 * scroll back, and a bar left half way settles with Material's own snap and fling.
 *
 * Hand it to the page's [FloatingTopAppBar] (or [CollapsingTopBar] for a taller header) and put its
 * `nestedScrollConnection` on the Scaffold's content, not on the Scaffold: a field in the bottom
 * bar scrolling its own text must not move the page.
 *
 * With [enabled] false, or while TalkBack explores by touch (a bar that leaves on scroll is one
 * TalkBack cannot reach), the bar is pinned and comes back if it was away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberFloatingTopBarBehavior(enabled: Boolean = true): TopAppBarScrollBehavior {
    val state = rememberTopAppBarState()
    val pinned = !enabled || touchExplorationEnabled()
    val snap = TopAppBarDefaults.snapAnimationSpec
    LaunchedEffect(pinned) {
        if (pinned && state.heightOffset != 0f) {
            animate(state.heightOffset, 0f, animationSpec = snap) { value, _ -> state.heightOffset = value }
        }
    }
    return if (pinned) {
        TopAppBarDefaults.pinnedScrollBehavior(state)
    } else {
        TopAppBarDefaults.enterAlwaysScrollBehavior(state)
    }
}

/**
 * Space between a [FloatingTopAppBar]'s words and its foot, where the blur behind it starts from
 * none: the blur eases in over this space rather than under the words.
 */
internal val TopBarFootPadding = 12.dp

/**
 * A page's TopAppBar under [scrollBehavior], laid out by [CollapsingTopBar] so that it leaves the
 * screen whole, its status-bar strip included, and the content runs up under the status bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FloatingTopAppBar(
    scrollBehavior: TopAppBarScrollBehavior,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    // Its own insets and colours belong to the CollapsingTopBar around it.
    val insets = TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Horizontal)
    val colors = TopAppBarDefaults.topAppBarColors(
        containerColor = Color.Transparent,
        scrolledContainerColor = Color.Transparent,
    )
    CollapsingTopBar(scrollBehavior, modifier) {
        TopAppBar(
            title = title,
            navigationIcon = navigationIcon,
            actions = actions,
            windowInsets = insets,
            colors = colors,
        )
        Spacer(Modifier.height(TopBarFootPadding))
    }
}

/**
 * A top bar (a TopAppBar without its own insets and colours, plus any tabs or search field under
 * it) that collapses as one under [scrollBehavior]: the whole bar, status-bar strip included,
 * slides up exactly as far as the content scrolls, and reports a height shortened by the same
 * amount, so the Scaffold's content follows at the same speed and, once the bar is gone, runs up
 * under the status bar.
 *
 * As on iOS the bar has no block of colour: its rows float over the content, and behind them, from
 * the top of the screen to the bar's foot (or the status bar's, once the bar is gone), the content
 * shows through a progressive blur ([LocalBackdrop], Android 13 and later) and a light tint of the
 * page colour ([TopAppBarColors.containerColor]), both strongest at the top of the screen and gone
 * at the bar's foot. The rows inside should be transparent. Once the bar is gone there are no words
 * to keep clear of the content, so as it goes the blur gives way to a [rememberSoftTopEdge] within
 * the status bar.
 *
 * Unless pinned, dragging the bar itself moves it too, settling as Material's TopAppBar does.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollapsingTopBar(
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    content: @Composable ColumnScope.() -> Unit,
) {
    val page = colors.containerColor
    val strip = windowInsets.getTop(LocalDensity.current)
    val drag = if (scrollBehavior.isPinned) {
        Modifier
    } else {
        Modifier.draggable(
            orientation = Orientation.Vertical,
            state = rememberDraggableState { delta -> scrollBehavior.state.heightOffset += delta },
            onDragStopped = { velocity ->
                settle(scrollBehavior.state, velocity, scrollBehavior.flingAnimationSpec, scrollBehavior.snapAnimationSpec)
            },
        )
    }
    val backdrop = LocalBackdrop.current
    val behind = rememberBarBackdrop(page, atTop = true)
    val behindStatusBar = if (backdrop != null) rememberSoftTopEdge(page, backdrop) else Modifier
    Layout(
        modifier = modifier,
        content = {
            Spacer(behind)
            Column(Modifier.then(drag).windowInsetsPadding(windowInsets), content = content)
            Spacer(behindStatusBar)
        },
    ) { measurables, constraints ->
        val bar = measurables[1].measure(constraints.copy(minHeight = 0))
        val state = scrollBehavior.state
        state.heightOffsetLimit = -bar.height.toFloat()
        val offset = state.heightOffset.coerceIn(-bar.height.toFloat(), 0f).roundToInt()
        val shown = bar.height + offset
        // Its own size, also once the bar has gone and reports no height at all: a gradient drawn
        // in no size paints solid black.
        val behind = measurables[0].measure(Constraints.fixed(bar.width, maxOf(strip, shown, 1)))
        val behindStatusBar = measurables[2].measure(Constraints.fixed(bar.width, strip))
        // How much of the bar is there. Before Android 13 the tint stays as it is.
        val there = if (backdrop == null || bar.height == 0) 1f else shown / bar.height.toFloat()
        layout(bar.width, shown) {
            if (there < 1f && strip > 0) behindStatusBar.place(0, 0)
            if (there == 1f) behind.place(0, 0) else if (there > 0f) behind.placeWithLayer(0, 0) { alpha = there }
            bar.place(0, offset)
        }
    }
}

/**
 * Any top bar (such as a large title that collapses under Material's exitUntilCollapsed) with no
 * block of colour of its own, as [CollapsingTopBar]: the content passes under it through the same
 * progressive blur and light tint of [page]. Give the bar transparent colours and its usual window
 * insets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlurredTopBar(
    modifier: Modifier = Modifier,
    page: Color = TopAppBarDefaults.topAppBarColors().containerColor,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    bar: @Composable () -> Unit,
) {
    val strip = windowInsets.getTop(LocalDensity.current)
    val behind = rememberBarBackdrop(page, atTop = true)
    Layout(
        modifier = modifier,
        content = {
            Spacer(behind)
            Box { bar() }
        },
    ) { measurables, constraints ->
        val shown = measurables[1].measure(constraints.copy(minHeight = 0))
        val under = measurables[0].measure(Constraints.fixed(shown.width, maxOf(strip, shown.height, 1)))
        layout(shown.width, shown.height) {
            under.place(0, 0)
            shown.place(0, 0)
        }
    }
}

/**
 * What a floating bar draws behind itself, over its own size: the page's content ([backdrop], the
 * page's [LocalBackdrop] unless given) through a progressive blur and a light tint of [page], both
 * strongest at the screen's edge (the top for a bar at the top, [atTop], else the bottom) and gone
 * at the bar's inner edge, so the content stays in sight and nothing reads as a block of colour.
 * Without a blur (before Android 13) the tint is stronger. Draw it with its own size: a gradient
 * drawn in no size paints solid black.
 */
@Composable
fun rememberBarBackdrop(page: Color, atTop: Boolean, backdrop: Backdrop? = LocalBackdrop.current): Modifier {
    // The same instance across recompositions, so the gradient is built again only when the bar's
    // size changes, not each time the content under the bar redraws.
    return remember(page, atTop, backdrop) {
        val blurred = backdrop != null
        Modifier
            .backdropBlur(backdrop, if (atTop) BackdropLook.StrongAtTop else BackdropLook.StrongAtBottom)
            .drawWithCache {
                val brush = tint(page, atTop, blurred)
                onDrawBehind { drawRect(brush) }
            }
    }
}

/**
 * What a bar at the top draws behind itself, over its own size, to look like iOS's soft scroll
 * edge: [backdrop]'s content fades into [page] from the bar's foot to the top of the screen, and
 * stays in sight through it. Too much in sight for a bar with a bare title, which then sits over
 * readable text: for bars whose words have a ground of their own.
 */
@Composable
fun rememberSoftTopEdge(page: Color, backdrop: Backdrop): Modifier = remember(page, backdrop) {
    Modifier
        .backdropBlur(backdrop, BackdropLook.SoftAtTop)
        .drawWithCache {
            val brush = softPageFade(page)
            onDrawBehind { drawRect(brush) }
        }
}

private fun tint(page: Color, atTop: Boolean, blurred: Boolean): Brush {
    val stops = when {
        // Light, so what passes under the status bar stays in sight through the blur.
        blurred && atTop -> listOf(0f to 0.45f, 0.5f to 0.25f, 0.85f to 0.12f, 1f to 0f)
        blurred -> listOf(0f to 0f, 0.5f to 0.12f, 1f to 0.4f)
        atTop -> listOf(0f to 1f, 0.6f to 0.85f, 0.85f to 0.55f, 1f to 0f)
        else -> listOf(0f to 0f, 0.45f to 0.55f, 1f to 0.85f)
    }
    return Brush.verticalGradient(*stops.map { (at, alpha) -> at to page.copy(alpha = alpha) }.toTypedArray())
}

/** Material's own settling of a TopAppBar let go half way (`settleAppBar`, which it keeps private). */
@OptIn(ExperimentalMaterial3Api::class)
private suspend fun settle(
    state: TopAppBarState,
    velocity: Float,
    fling: DecayAnimationSpec<Float>?,
    snap: AnimationSpec<Float>?,
) {
    if (state.collapsedFraction < 0.01f || state.collapsedFraction == 1f) return
    if (fling != null && abs(velocity) > 1f) {
        var last = 0f
        AnimationState(initialValue = 0f, initialVelocity = velocity).animateDecay(fling) {
            val delta = value - last
            val before = state.heightOffset
            state.heightOffset = before + delta
            last = value
            if (abs(delta - (state.heightOffset - before)) > 0.5f) cancelAnimation()
        }
    }
    if (snap != null && state.heightOffset < 0f && state.heightOffset > state.heightOffsetLimit) {
        AnimationState(initialValue = state.heightOffset).animateTo(
            if (state.collapsedFraction < 0.5f) 0f else state.heightOffsetLimit,
            animationSpec = snap,
        ) { state.heightOffset = value }
    }
}

/** Whether TalkBack (or another touch-exploring service) is on, kept current as it changes. */
@Composable
private fun touchExplorationEnabled(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var enabled by remember(manager) { mutableStateOf(manager?.isTouchExplorationEnabled == true) }
    DisposableEffect(manager) {
        if (manager == null) return@DisposableEffect onDispose {}
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        enabled = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}
