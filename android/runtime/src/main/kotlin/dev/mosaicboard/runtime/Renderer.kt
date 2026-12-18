package dev.mosaicboard.runtime

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.max
import kotlin.math.min

/**
 * Renderer host state: the runtime calls [invalidate] whenever the tree changed.
 *
 * The Android renderer follows `renderer/web/` rather than Material 3 defaults: the
 * same palette, the same surfaces (cards, pills, M2 fields, menus, toasts) and the
 * same screen transitions. A tree swap therefore becomes a [ScreenTransition] that
 * plays from the pressed element's rectangle instead of a hard cut.
 */
class ComposeRenderer : UiRendererHost {
    var revision by mutableIntStateOf(0)
        private set
    var alertMessage by mutableStateOf<String?>(null)

    /** Where the alert grows from: the pressed control's rectangle (Web `_pendingOrigin`). */
    var alertOrigin by mutableStateOf<AlertOrigin?>(null)
        private set

    /** The control whose label the opening alert blurs away, and how far it has gone. */
    var alertLabelNode by mutableStateOf<UiElement?>(null)
        private set
    var alertLabelProgress by mutableFloatStateOf(0f)

    var toastMessage by mutableStateOf<String?>(null)
    var toastActionLabel by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)

    private var toastAction: (() -> Unit)? = null

    /** Bound from the host so [invalidate] can read the tree, history and screen name. */
    var runtime: MosaicRuntime? = null
        private set

    /** Density of the host, needed to turn a tag's dp radius into transition pixels. */
    var density: Float = 1f

    /** The root currently painted; the previous one is kept while a transition plays. */
    var displayRoot: UiElement? = null
        private set

    var transition by mutableStateOf<ScreenTransition?>(null)
        private set

    var transitionProgress by mutableFloatStateOf(0f)

    private var lastDepth = 0
    private var sequence = 0L
    private val bounds = HashMap<UiElement, Rect>()
    private val origins = ArrayList<Origin>()

    private data class Origin(val rect: Rect?, val radius: Float)

    fun bind(runtime: MosaicRuntime) {
        this.runtime = runtime
        if (displayRoot == null) {
            displayRoot = runtime.tree
            lastDepth = runtime.historyDepth
        }
    }

    /** Remembers where a node sits, so a transition can start from its rectangle. */
    fun recordBounds(node: UiElement, rect: Rect) {
        bounds[node] = rect
    }

    fun finishTransition(id: Long) {
        if (transition?.id == id) {
            transition = null
            transitionProgress = 0f
        }
    }

    override fun invalidate() {
        val rt = runtime
        val next = rt?.tree
        if (rt != null && next != null && next !== displayRoot) {
            val previous = displayRoot
            val depth = rt.historyDepth
            val back = depth < lastDepth
            // A back may have been started by Wren (UI.back) rather than a press, so
            // the origin comes from the rectangle that opened the screen being closed.
            val stored = if (back) origins.removeLastOrNull() else null
            val trigger = if (back) null else rt.consumeDispatchElement()
            val rect = trigger?.let { bounds[it] } ?: stored?.rect
            val radius = if (trigger != null) originRadius(trigger, rect) else (stored?.radius ?: 16f * density)
            val mode = TransitionMode.parse(
                trigger?.transition
                    ?: previous?.attrs?.get("transition")
                    ?: next.attrs["transition"]
                    ?: rt.manifest?.transition,
            )
            transition = if (previous == null || mode == TransitionMode.INSTANT) {
                null
            } else {
                sequence += 1
                ScreenTransition(
                    id = sequence,
                    outgoing = previous,
                    mode = mode,
                    origin = rect,
                    radius = radius,
                    back = back,
                    width = rect?.width ?: 0f,
                    height = rect?.height ?: 0f,
                )
            }
            if (!back && previous != null) origins.add(Origin(rect, radius))
            transitionProgress = 0f
            displayRoot = next
            lastDepth = depth
        }
        revision++
    }

    override fun showAlert(message: String) {
        // The rectangle (and mode) belong to the press that asked for the alert.
        val trigger = runtime?.consumeDispatchElement()
        val rect = trigger?.let { bounds[it] }
        alertLabelNode = trigger
        alertLabelProgress = 0f
        alertOrigin = if (rect != null && trigger?.transition != "instant") {
            AlertOrigin(rect, originRadius(trigger, rect))
        } else {
            null
        }
        alertMessage = message
    }

    /** OK, a tap on the scrim, or a new screen: the alert and its label hand-back end. */
    fun dismissAlert() {
        alertMessage = null
        alertOrigin = null
        alertLabelNode = null
        alertLabelProgress = 0f
    }

    override fun showToast(message: String, actionLabel: String?, onAction: (() -> Unit)?) {
        toastMessage = message
        toastActionLabel = actionLabel
        toastAction = onAction
    }

    override fun showError(error: MosaicException) {
        errorMessage = error.describe()
    }

    fun consumeToast() {
        toastMessage = null
        toastActionLabel = null
        toastAction = null
    }

    fun runToastAction() {
        val action = toastAction
        consumeToast()
        action?.invoke()
    }

    fun dismissError() {
        errorMessage = null
    }
}

/** The radius the pressed element shows, capped at half its long side like `radiusCap()`. */
private fun originRadius(node: UiElement, rect: Rect?, density: Float = 1f): Float {
    val longSide = if (rect != null) max(rect.width, rect.height) else 0f
    val baseDp = when (node.tag) {
        "button", "chip", "badge", "fab-action", "bottom-nav-item", "tab" -> 24f
        "card", "image", "embed" -> 20f
        "fab" -> 16f
        else -> 16f
    }
    val base = when (node.tag) {
        "button", "chip", "badge", "fab-action" -> if (rect != null) rect.height / 2f else baseDp
        else -> baseDp
    }
    return min(min(base, if (longSide > 0f) longSide / 2f else base), 28f)
}

private class RenderContext(val runtime: MosaicRuntime, val renderer: ComposeRenderer)

// ---------------------------------------------------------------------------------------
// Host
// ---------------------------------------------------------------------------------------

/**
 * Renders the mounted mosaicboard tree exactly the way the Web renderer does: the
 * palette comes from the brand primary, surfaces are the stylesheet's own shapes and
 * a screen swap animates from the element that was pressed.
 */
@Composable
fun MosaicHost(runtime: MosaicRuntime, renderer: ComposeRenderer, modifier: Modifier = Modifier) {
    // Reading the revision re-runs the tree when the runtime says it changed.
    @Suppress("UNUSED_VARIABLE") val revision = renderer.revision
    val root = renderer.displayRoot ?: runtime.tree
    val primary = root?.attrs?.get("primary") ?: runtime.manifest?.themePrimary
    val palette = remember(primary) { MosaicTheme.derive(primary) }
    val density = LocalDensity.current.density

    SideEffect {
        renderer.density = density
        renderer.bind(runtime)
    }

    CompositionLocalProvider(
        LocalMosaicPalette provides palette,
        LocalAlertLabelBlur provides AlertLabelBlur(renderer.alertLabelNode) { renderer.alertLabelProgress },
    ) {
        androidx.compose.material3.MaterialTheme(colorScheme = MosaicTheme.scheme(primary)) {
            Box(modifier.fillMaxSize().background(palette.background)) {
                ScreenStack(runtime, renderer)

                renderer.alertMessage?.let { message ->
                    Box(Modifier.fillMaxSize().zIndex(2f)) {
                        MosaicDialog(
                            title = runtime.manifest?.name ?: "Notice",
                            message = message,
                            origin = renderer.alertOrigin,
                            onProgress = { renderer.alertLabelProgress = it },
                            onDismiss = { renderer.dismissAlert() },
                        )
                    }
                }

                val toast = renderer.toastMessage
                if (toast != null) {
                    Box(Modifier.fillMaxSize().zIndex(3f), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.padding(bottom = 24.dp)) {
                            MosaicToast(
                                message = toast,
                                actionLabel = renderer.toastActionLabel,
                                onAction = { renderer.runToastAction() },
                                onDismiss = { renderer.consumeToast() },
                            )
                        }
                    }
                }

                renderer.errorMessage?.let { message ->
                    Box(Modifier.fillMaxSize().zIndex(4f), contentAlignment = Alignment.BottomCenter) {
                        Box(Modifier.padding(bottom = 24.dp)) {
                            MosaicErrorToast(message) { renderer.dismissError() }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Screen transition
// ---------------------------------------------------------------------------------------

@Composable
private fun ScreenStack(runtime: MosaicRuntime, renderer: ComposeRenderer) {
    val palette = LocalMosaicPalette.current
    val transition = renderer.transition
    val current = renderer.displayRoot ?: runtime.tree
    var container by remember { mutableStateOf(IntSize.Zero) }

    if (transition != null) {
        LaunchedEffect(transition.id) {
            val anim = Animatable(0f)
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(MosaicMotion.TRANSFORM, easing = MosaicMotion.Transition),
            ) {
                renderer.transitionProgress = value
            }
            renderer.finishTransition(transition.id)
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { container = it }) {
        if (transition == null || transition.mode == TransitionMode.INSTANT) {
            if (current != null) WindowFrame(current, runtime, renderer, embedded = false, contentAlpha = 1f)
        } else {
            val view = Size(
                container.width.toFloat().coerceAtLeast(1f),
                container.height.toFloat().coerceAtLeast(1f),
            )
            val fraction = renderer.transitionProgress.coerceIn(0f, 1f)
            val fullscreen = transition.mode == TransitionMode.FULLSCREEN
            val frontRoot = if (transition.back) transition.outgoing else current
            val behindRoot = if (transition.back) current else transition.outgoing
            val geometry = transition.origin?.let { MosaicMotion.smoothGeometry(it, view, transition.radius) }

            // The screen behind: smooth scales it to 0.94 (and back), fullscreen slides it 50%.
            val behindScale = when {
                fullscreen -> 1f
                transition.back -> MosaicMotion.lerp(MosaicMotion.BACK_SCALE, 1f, fraction)
                else -> MosaicMotion.lerp(1f, MosaicMotion.BACK_SCALE, fraction)
            }
            val behindDx = if (fullscreen) {
                if (transition.back) MosaicMotion.lerp(-view.width * 0.5f, 0f, fraction) else MosaicMotion.lerp(0f, -view.width * 0.5f, fraction)
            } else {
                0f
            }
            behindRoot?.let { root ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = behindScale
                            scaleY = behindScale
                            translationX = behindDx
                        }
                        .blockInput(),
                ) {
                    WindowFrame(root, runtime, renderer, embedded = false, contentAlpha = 1f)
                }
            }

            // The scrim between the two screens: darkness only, never a blur.
            Box(
                Modifier
                    .fillMaxSize()
                    .background(palette.scrim.copy(alpha = MosaicMotion.SCRIM_ALPHA * fraction)),
            )

            // The screen in front: from the pressed rectangle (or the right edge) to full screen.
            if (frontRoot != null) {
                val frontModifier: Modifier
                val contentAlpha: Float
                when {
                    fullscreen -> {
                        val shift = if (transition.back) {
                            MosaicMotion.lerp(0f, view.width * 0.5f, fraction)
                        } else {
                            MosaicMotion.lerp(view.width * 0.5f, 0f, fraction)
                        }
                        frontModifier = Modifier.transformed(
                            dx = shift,
                            dy = 0f,
                            scale = 1f,
                            insets = CropInsets(left = shift, top = 0f, right = 0f, bottom = 0f),
                            radius = 0f,
                        )
                        contentAlpha = 1f
                    }

                    geometry != null -> {
                        val scale = if (transition.back) {
                            MosaicMotion.lerp(1f, geometry.scale, fraction)
                        } else {
                            MosaicMotion.lerp(geometry.scale, 1f, fraction)
                        }
                        val target = CropInsets.NONE
                        val insets = if (transition.back) {
                            CropInsets.lerp(target, geometry.insets, fraction)
                        } else {
                            CropInsets.lerp(geometry.insets, target, fraction)
                        }
                        frontModifier = Modifier.transformed(
                            dx = if (transition.back) MosaicMotion.lerp(0f, geometry.dx, fraction) else MosaicMotion.lerp(geometry.dx, 0f, fraction),
                            dy = if (transition.back) MosaicMotion.lerp(0f, geometry.dy, fraction) else MosaicMotion.lerp(geometry.dy, 0f, fraction),
                            scale = scale,
                            insets = insets,
                            radius = if (transition.back) MosaicMotion.lerp(0f, geometry.radius, fraction) else MosaicMotion.lerp(geometry.radius, 0f, fraction),
                        )
                        contentAlpha = if (transition.back) 1f - fraction else fraction
                    }

                    else -> {
                        frontModifier = Modifier.transformed(0f, 0f, 1f, CropInsets.NONE, 0f)
                        contentAlpha = if (transition.back) 1f - fraction else 0.5f + 0.5f * fraction
                    }
                }
                Box(Modifier.fillMaxSize().zIndex(1f)) {
                    WindowFrame(frontRoot, runtime, renderer, embedded = false, contentAlpha = contentAlpha, modifier = frontModifier)
                }
            }
        }
    }
}

/**
 * The frame transform of a screen: translate and scale about the centre, with the
 * crop that hides everything outside the (still) pressed rectangle.
 */
private fun Modifier.transformed(
    dx: Float,
    dy: Float,
    scale: Float,
    insets: CropInsets,
    radius: Float,
): Modifier = mosaicClipTransform(dx, dy, scale, insets, radius)

/** Swallows every pointer event: a leaving screen must not be pressed again. */
private fun Modifier.blockInput(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Window
// ---------------------------------------------------------------------------------------

private val LIFTED_TAGS = setOf("bottom-nav", "fab", "sidebar", "bottom-sheet")

private fun collectNodes(root: UiElement, tag: String): List<UiElement> {
    val out = ArrayList<UiElement>()
    root.walk { if (it.tag == tag) out.add(it) }
    return out
}

@Composable
private fun WindowFrame(
    root: UiElement,
    runtime: MosaicRuntime,
    renderer: ComposeRenderer,
    embedded: Boolean,
    contentAlpha: Float,
    modifier: Modifier = Modifier,
) {
    val palette = LocalMosaicPalette.current
    val ctx = remember(runtime, renderer) { RenderContext(runtime, renderer) }
    val title = root.attrs["title"]?.let { runtime.i18n.translate(it) } ?: runtime.manifest?.name ?: ""
    val backMode = root.attrs["back"] ?: "auto"
    val showBack = when (backMode) {
        "true" -> true
        "false" -> false
        else -> runtime.canBack
    }

    if (embedded) {
        Column(
            modifier
                .fillMaxWidth()
                .mosaicShadow(MosaicElevation.LOW, MosaicShapes.card)
                .clip(MosaicShapes.card)
                .background(palette.surfaceContainerLow),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MosaicDesign.EMBED_BAR_MIN.dp)
                    .padding(
                        horizontal = MosaicDesign.EMBED_BAR_PADDING_H.dp,
                        vertical = MosaicDesign.EMBED_BAR_PADDING_V.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    style = mosaicTextStyle(
                        MosaicDesign.EMBED_TITLE_SIZE,
                        MosaicDesign.TITLE_TRACKING,
                        weight = FontWeight.Bold,
                        color = palette.onSurface,
                    ),
                    maxLines = 1,
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = MosaicDesign.EMBED_CONTENT_PADDING.dp,
                        end = MosaicDesign.EMBED_CONTENT_PADDING.dp,
                        top = MosaicDesign.EMBED_CONTENT_PADDING_TOP.dp,
                        bottom = MosaicDesign.EMBED_CONTENT_PADDING.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(MosaicDesign.SCROLL_GAP.dp),
            ) {
                for (child in root.childElements) {
                    if (child.tag !in LIFTED_TAGS) RenderNode(child, ctx, inScroll = true)
                }
            }
        }
        return
    }

    val bottomNavs = collectNodes(root, "bottom-nav")
    val fabs = collectNodes(root, "fab")
    val sidebars = collectNodes(root, "sidebar")
    val sheets = collectNodes(root, "bottom-sheet")

    Box(modifier.fillMaxSize().background(palette.background)) {
        Column(Modifier.fillMaxSize()) {
            // Window bar: back button + title, centred on the same measure as the content.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Row(
                    Modifier
                        .widthIn(max = MosaicDesign.BAR_MEASURE.dp)
                        .fillMaxWidth()
                        .heightIn(min = MosaicDesign.WINDOW_BAR_MIN.dp)
                        .padding(
                            horizontal = MosaicDesign.WINDOW_BAR_PADDING_H.dp,
                            vertical = MosaicDesign.WINDOW_BAR_PADDING_V.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showBack) {
                        val backInteraction = remember { MutableInteractionSource() }
                        var backFocused by remember { mutableStateOf(false) }
                        Box(
                            Modifier
                                // `.mb-window-back { margin-left: -8px }`
                                .offset(x = MosaicDesign.WINDOW_BACK_OFFSET.dp)
                                .size(MosaicDesign.WINDOW_BACK.dp)
                                .clip(MosaicShapes.pill)
                                .background(
                                    pressedTone(backInteraction, Color.Transparent, palette.surfaceContainerHigh),
                                    MosaicShapes.pill,
                                )
                                .onFocusChanged { backFocused = it.isFocused }
                                .mosaicFocusRing(backFocused, MosaicShapes.pill, palette.primaryTint)
                                .mosaicClickable(interaction = backInteraction) { runtime.requestBack() },
                            contentAlignment = Alignment.Center,
                        ) {
                            // `.mb-window-back` holds the renderer's 20px back chevron
                            // (`ICON.back`, a 24-unit line icon), not a Material arrow.
                            MosaicGlyphIcon(MosaicGlyph.BACK, 20.dp, palette.onSurface)
                        }
                    }
                    Text(
                        title,
                        style = mosaicTextStyle(
                            MosaicDesign.TITLE_SIZE,
                            MosaicDesign.TITLE_TRACKING,
                            weight = FontWeight.Bold,
                            color = palette.onSurface,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier
                            .widthIn(max = MosaicDesign.CONTENT_MEASURE.dp)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(
                                start = MosaicDesign.WINDOW_CONTENT_PADDING_H.dp,
                                end = MosaicDesign.WINDOW_CONTENT_PADDING_H.dp,
                                top = MosaicDesign.WINDOW_CONTENT_PADDING_TOP.dp,
                                bottom = MosaicDesign.WINDOW_CONTENT_PADDING_BOTTOM.dp,
                            )
                            .graphicsLayer { alpha = contentAlpha },
                        verticalArrangement = Arrangement.spacedBy(MosaicDesign.COLUMN_GAP.dp),
                    ) {
                        for (child in root.childElements) {
                            if (child.tag !in LIFTED_TAGS) RenderNode(child, ctx, inScroll = true)
                        }
                    }
                }
            }

            bottomNavs.forEach { MosaicBottomNav(it, runtime) }
        }

        // `.mb-fab-layer { right: 20px; bottom: 24px }` is fixed to the window, over
        // the bottom navigation bar (z-index 25), not to the scrolling content.
        if (fabs.isNotEmpty()) {
            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = MosaicDesign.FAB_RIGHT.dp, bottom = MosaicDesign.FAB_BOTTOM.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                fabs.forEach { fab ->
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        fab.childElements.filter { it.tag == "fab-action" }.forEach { MosaicFabAction(it, runtime) }
                        MosaicFab(fab, runtime, labelOf(fab, runtime))
                    }
                }
            }
        }

        sidebars.forEach { node ->
            MosaicSidebarOverlay(node) {
                for (child in node.childElements) RenderNode(child, ctx, inScroll = true)
            }
        }
        sheets.forEach { node ->
            MosaicBottomSheetOverlay(node) {
                for (child in node.childElements) RenderNode(child, ctx, inScroll = true)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Nodes
// ---------------------------------------------------------------------------------------

@Composable
private fun RenderChildren(node: UiElement, ctx: RenderContext, inScroll: Boolean = false) {
    for (child in node.childElements) RenderNode(child, ctx, inScroll)
}

/** Tags that are rendered by the window itself (overlays, bars) instead of in the flow. */
private val LIFTED_NODES = setOf(
    "sidebar", "bottom-sheet", "fab", "fab-action", "bottom-nav", "bottom-nav-item", "tab", "option", "radio",
)

/** Contexts where a node occupies a block of the page, so hiding it can collapse its height. */
private val BLOCK_PARENTS = setOf("window", "column", "scroll", "card", "frame", "grid", "embed")

/**
 * Containers whose children are stretched to the full column width by the browser's
 * `align-items: stretch` (flex column): a `<button>`, `<chip>` or `<select>` that is a
 * direct child of a card, sheet, sidebar, scroll or accordion body fills the row.
 * `.mb-column` is the exception — its buttons and chips are `align-self: flex-start`.
 */
private val STRETCHING_PARENTS = setOf("card", "scroll", "bottom-sheet", "sidebar", "accordion-item")

private fun stretchesInColumn(node: UiElement): Boolean = node.parent?.tag in STRETCHING_PARENTS

/**
 * One node of the tree. A node in block context is wrapped in [Collapsible], which is
 * the Compose form of the Web renderer's `expand()` / `collapse()` for `UI.show` and
 * `UI.hide`: the height animates while the content fades.
 */
@Composable
private fun RenderNode(node: UiElement, ctx: RenderContext, inScroll: Boolean = false) {
    if (node.tag in LIFTED_NODES || node.tag == "accordion-item") {
        RenderNodeBody(node, ctx, inScroll)
        return
    }
    val blockContext = node.parent?.tag.let { it == null || it in BLOCK_PARENTS }
    if (blockContext) {
        Collapsible(visible = node.visible) { RenderNodeBody(node, ctx, inScroll) }
    } else if (node.visible) {
        RenderNodeBody(node, ctx, inScroll)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderNodeBody(node: UiElement, ctx: RenderContext, inScroll: Boolean = false) {
    val runtime = ctx.runtime
    val renderer = ctx.renderer
    val palette = LocalMosaicPalette.current

    when (node.tag) {
        "column" -> Column(
            Modifier
                .let { if (node.parent?.tag == "row") it else it.fillMaxWidth() }
                .padding(paddingOf(node))
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it }
                .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it },
            verticalArrangement = Arrangement.spacedBy(spacingOf(node, 16f)),
        ) { RenderChildren(node, ctx, inScroll) }

        // `.mb-row { display: flex; flex-wrap: wrap; gap: 10px }`: a row wraps
        // instead of scrolling sideways, so nothing is pushed out of reach.
        "row" -> FlowRow(
            Modifier.padding(paddingOf(node)),
            horizontalArrangement = Arrangement.spacedBy(spacingOf(node, MosaicDesign.ROW_GAP)),
            // `gap: 10px` is both the row and the column gap of a wrapping flex row.
            verticalArrangement = Arrangement.spacedBy(spacingOf(node, MosaicDesign.ROW_GAP)),
        ) { RenderChildren(node, ctx) }

        "scroll" -> Column(
            Modifier
                .fillMaxWidth()
                .padding(paddingOf(node))
                .let { if (inScroll) it else it.verticalScroll(rememberScrollState()) },
            verticalArrangement = Arrangement.spacedBy(spacingOf(node, 10f)),
        ) { RenderChildren(node, ctx, inScroll = true) }

        "frame" -> Box(Modifier.padding(paddingOf(node, 8f))) { RenderChildren(node, ctx, inScroll) }

        "card" -> MosaicCard(node) { RenderChildren(node, ctx, inScroll) }

        "grid" -> {
            val columns = node.attrs["columns"]?.toIntOrNull() ?: 2
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (row in node.childElements.chunked(columns)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (cell in row) {
                            Box(Modifier.weight(1f)) { RenderNode(cell, ctx, inScroll) }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        "divider" -> Box(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp)
                .height(node.attrs["height"]?.toFloatOrNull()?.dp ?: 1.dp)
                .background(palette.outlineVariant),
        )

        "space" -> Spacer(
            Modifier
                // `.mb-space { min-width: 1px; min-height: 1px }`
                .let { if (node.attrs.containsKey("height")) it.height(node.dpAttr("height")) else it.height(1.dp) }
                .let { if (node.attrs.containsKey("width")) it.width(node.dpAttr("width")) else it.width(1.dp) },
        )

        "text" -> AnimatedValueText(
            text = labelOf(node, runtime),
            style = mosaicTextStyle(
                node.fontSize(MosaicDesign.BODY_SIZE),
                MosaicDesign.BODY_TRACKING,
                color = palette.onSurface,
            ),
            maxLines = Int.MAX_VALUE,
        )

        "badge" -> MosaicBadge(labelOf(node, runtime), node.fontSize(12f))

        "image" -> {
            val src = node.attrs["src"] ?: ""
            val bitmap = remember(src, renderer.revision) { runtime.resolveImage(src) as? android.graphics.Bitmap }
            val imageHeight = node.dpAttr("height", 220f)
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(imageHeight)
                        .clip(MosaicShapes.group),
                    contentScale = ContentScale.Crop,
                )
            } else {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(imageHeight)
                        .clip(MosaicShapes.group)
                        .background(palette.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(src, fontSize = 12.sp, color = palette.onSurfaceVariant)
                }
            }
        }

        "button" -> Box(Modifier.onGloballyPositioned { renderer.recordBounds(node, it.boundsInRoot()) }) {
            MosaicButton(
                node,
                runtime,
                onNavigate = {},
                text = labelOf(node, runtime),
                fill = stretchesInColumn(node),
            )
        }

        "button-group" -> FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacingOf(node, 8f)),
            verticalArrangement = Arrangement.spacedBy(spacingOf(node, 8f)),
            modifier = Modifier.padding(paddingOf(node)),
        ) { RenderChildren(node, ctx) }

        "chip" -> Box(Modifier.onGloballyPositioned { renderer.recordBounds(node, it.boundsInRoot()) }) {
            MosaicChip(node, runtime, labelOf(node, runtime), fill = stretchesInColumn(node))
        }

        "input" -> MosaicField(node, runtime, singleLine = true)
        "textarea" -> MosaicField(node, runtime, singleLine = false)

        "checkbox" -> MosaicCheckbox(node, runtime, labelOf(node, runtime))

        "switch" -> MosaicSwitch(node, runtime, labelOf(node, runtime))

        "radio-group" -> MosaicRadioGroup(node, runtime)
        "radio" -> Unit

        "slider" -> MosaicSlider(node, runtime)

        "select" -> MosaicSelect(node, runtime, fill = stretchesInColumn(node))
        "option" -> Unit

        "progress" -> MosaicProgress(node)

        "list" -> MosaicListBlock(
            node = node,
            runtime = runtime,
            onBounds = { item, rect -> renderer.recordBounds(item, rect) },
        ) { item ->
            Box(Modifier.weight(1f)) {
                AnimatedValueText(
                    text = labelOf(item, runtime),
                    style = mosaicTextStyle(
                        item.fontSize(MosaicDesign.LIST_LABEL_SIZE),
                        MosaicDesign.BODY_TRACKING,
                        color = palette.onSurface,
                    ),
                )
            }
            if (item.childElements.isNotEmpty()) RenderChildren(item, ctx)
        }

        "list-item" -> MosaicListItem(node, runtime, onNavigate = {}) {
            AnimatedValueText(
                text = labelOf(node, runtime),
                style = mosaicTextStyle(
                    node.fontSize(MosaicDesign.LIST_LABEL_SIZE),
                    MosaicDesign.BODY_TRACKING,
                    color = palette.onSurface,
                ),
            )
        }

        "accordion" -> MosaicAccordion(node) {
            var first = true
            for (child in node.childElements) {
                // `.mb-accordion-item + .mb-accordion-item { border-top: 1px solid … }`
                if (child.tag == "accordion-item") {
                    if (!first) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(palette.outlineVariant),
                        )
                    }
                    first = false
                }
                RenderNode(child, ctx, inScroll)
            }
        }

        "accordion-item" -> MosaicAccordionItem(node, runtime) { RenderChildren(node, ctx) }

        "tabs" -> MosaicTabs(node, runtime)
        "tab" -> Unit

        "bottom-nav" -> Unit
        "bottom-nav-item" -> Unit

        "toolbar" -> MosaicToolbar(node) { RenderChildren(node, ctx) }

        "chat-bubble" -> MosaicChatBubble(node, labelOf(node, runtime))

        "fab" -> Unit
        "fab-action" -> Unit
        "sidebar" -> Unit
        "bottom-sheet" -> Unit

        "icon" -> Box(Modifier.padding(end = 2.dp)) {
            // `.mb-symbol-standalone { font-size: 24px; width: 24px; height: 24px; margin-right: 2px }`
            MosaicSymbol(node.attrs["name"], 24.dp, palette.onSurface)
        }

        "embed" -> Column(verticalArrangement = Arrangement.spacedBy(spacingOf(node))) {
            for (child in node.childElements) {
                if (child.tag == "window") {
                    WindowFrame(child, runtime, renderer, embedded = true, contentAlpha = 1f)
                } else {
                    RenderNode(child, ctx, inScroll)
                }
            }
        }

        "window" -> RenderChildren(node, ctx, inScroll)

        else -> Text("<${node.tag}>", fontSize = 12.sp, color = palette.error)
    }
}
