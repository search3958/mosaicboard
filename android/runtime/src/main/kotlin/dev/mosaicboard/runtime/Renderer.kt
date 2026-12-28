package dev.mosaicboard.runtime

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.ScrollState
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
import androidx.compose.runtime.key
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
class ComposeRenderer : UiRendererHost, ScrollHost {
    var revision by mutableIntStateOf(0)
        private set
    var alertMessage by mutableStateOf<String?>(null)
    var alertId by mutableIntStateOf(0)
        private set

    /** The effective transition mode of the alert on screen (`instant` skips the entrance). */
    var alertMode by mutableStateOf(TransitionMode.SMOOTH)
        private set

    /** Where the alert grows from: the pressed control's rectangle (Web `_pendingOrigin`). */
    var alertOrigin by mutableStateOf<AlertOrigin?>(null)
        private set

    /** The control whose label the opening alert blurs away, and how far it has gone. */
    var alertLabelNode by mutableStateOf<UiElement?>(null)
    var alertLabelProgress by mutableFloatStateOf(0f)

    /** True while the alert plays its closing animation (the label restores alongside). */
    var alertClosing by mutableStateOf(false)
        internal set

    /** `fade(element, [0.65, 1], 280)` of an initial mount; 0.65 until the intro ran. */
    var introAlpha by mutableFloatStateOf(1f)
        internal set

    private data class AlertRequest(
        val id: Int,
        val message: String,
        val mode: TransitionMode,
        val origin: AlertOrigin?,
        val labelNode: UiElement?,
    )

    private val alertQueue = ArrayDeque<AlertRequest>()
    private var alertSequence = 0

    var toastMessage by mutableStateOf<String?>(null)
    var toastActionLabel by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)

    /** Identity of the toast / error toast on screen: a new one replaces the old immediately. */
    var toastId by mutableIntStateOf(0)
        private set
    var errorId by mutableIntStateOf(0)
        private set

    private var toastAction: (() -> Unit)? = null

    // Scroll positions, keyed by the tree's own nodes (Web `captureScroll()` /
    // `restoreScroll()` keep the window content and every <scroll> in document order).
    private val windowScrolls = HashMap<UiElement, ScrollState>()
    private val nodeScrolls = HashMap<UiElement, ScrollState>()

    /** Window-content scroll state of [root]; created at offset 0 the first time it is mounted. */
    fun windowScrollFor(root: UiElement): ScrollState = windowScrolls.getOrPut(root) { ScrollState(0) }

    /** Scroll state of a nested `<scroll>` node. */
    fun nodeScrollFor(node: UiElement): ScrollState = nodeScrolls.getOrPut(node) { ScrollState(0) }

    override fun captureScroll(): ScrollSnapshot? {
        val rt = runtime ?: return null
        val root = rt.tree ?: displayRoot ?: return null
        val window = windowScrolls[root]?.value ?: 0
        val scrolls = ArrayList<Int>()
        root.walk { if (it.tag == "scroll") scrolls.add(nodeScrolls[it]?.value ?: 0) }
        return ScrollSnapshot(window, scrolls)
    }

    override fun restoreScroll(state: ScrollSnapshot?) {
        val rt = runtime ?: return
        val root = rt.tree ?: return
        primeScroll(root, state)
    }

    /** Creates the fresh tree's scroll states at the snapshot's offsets before it composes. */
    private fun primeScroll(root: UiElement, state: ScrollSnapshot?) {
        val snapshot = state ?: return
        windowScrolls[root] = ScrollState(snapshot.window.coerceAtLeast(0))
        val scrolls = ArrayList<UiElement>()
        root.walk { if (it.tag == "scroll") scrolls.add(it) }
        snapshot.scrolls.forEachIndexed { index, top ->
            if (index < scrolls.size) nodeScrolls[scrolls[index]] = ScrollState(top.coerceAtLeast(0))
        }
    }

    /** Drops scroll states and bounds of trees that are no longer displayed. */
    private fun pruneStates(roots: List<UiElement>) {
        val keep = HashSet<UiElement>()
        for (root in roots) root.walk { keep.add(it) }
        windowScrolls.keys.retainAll(keep)
        nodeScrolls.keys.retainAll(keep)
        bounds.keys.retainAll(keep)
    }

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
            // Web `mount(initial)`: `if (mode !== 'instant') fade(element, [0.65, 1], 280)`.
            val mode = TransitionMode.parse(runtime.tree?.attrs?.get("transition") ?: runtime.manifest?.transition)
            if (mode != TransitionMode.INSTANT) introAlpha = 0.65f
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
            pruneStates(listOfNotNull(displayRoot))
        }
    }

    override fun invalidate() {
        val rt = runtime
        val next = rt?.tree
        if (rt != null && next != null && next !== displayRoot) {
            val previous = displayRoot
            val pending = rt.consumePendingSwap()
            val depth = rt.historyDepth
            val back = pending?.direction?.equals("back") ?: (depth < lastDepth)
            // A back may have been started by Wren (UI.back) rather than a press, so
            // the origin comes from the rectangle that opened the screen being closed.
            val stored = if (back) origins.removeLastOrNull() else null
            val trigger = if (back) null else (pending?.trigger ?: rt.consumeDispatchElement())
            val rect = trigger?.let { bounds[it] } ?: stored?.rect
            val radius = if (trigger != null) originRadius(trigger, rect) else (stored?.radius ?: 16f * density)
            val mode = pending?.mode ?: TransitionMode.parse(
                trigger?.transition
                    ?: trigger?.attrs?.get("transition")
                    ?: next.attrs["transition"]
                    ?: rt.manifest?.transition
                    ?: previous?.attrs?.get("transition"),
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
            if (!back && previous != null && mode != TransitionMode.INSTANT) origins.add(Origin(rect, radius))
            transitionProgress = 0f
            displayRoot = next
            // A returning screen mounts already at its remembered scroll offsets.
            if (back) primeScroll(next, pending?.restoreScroll)
            lastDepth = depth
            // Web `destroy()` closes dialogs and error toasts on a screen swap.
            alertQueue.clear()
            alertMessage = null
            alertOrigin = null
            alertLabelNode = null
            alertLabelProgress = 0f
            alertClosing = false
            errorMessage = null
            pruneStates(listOfNotNull(next, transition?.outgoing))
        }
        revision++
    }

    override fun showAlert(message: String) = showAlert(message, null)

    override fun showAlert(message: String, trigger: UiElement?) {
        // The rectangle (and mode) belong to the press that asked for the alert.
        val rt = runtime
        val rect = trigger?.let { bounds[it] }
        val windowMode = TransitionMode.parse(trigger?.attrs?.get("transition") ?: rt?.currentWindowTransition() ?: "smooth")
        val mode = if (trigger == null) TransitionMode.parse(rt?.currentWindowTransition() ?: "smooth") else windowMode
        val origin = if (rect != null && mode == TransitionMode.SMOOTH) {
            AlertOrigin(rect, originRadius(trigger, rect))
        } else {
            null
        }
        alertSequence += 1
        alertQueue.addLast(AlertRequest(alertSequence, message, mode, origin, if (origin != null) trigger else null))
        if (alertMessage == null) showNextAlert()
    }

    private fun showNextAlert() {
        val next = alertQueue.removeFirstOrNull()
        if (next == null) {
            alertMessage = null
            return
        }
        alertId = next.id
        alertMode = next.mode
        alertOrigin = next.origin
        alertLabelNode = next.labelNode
        alertLabelProgress = 0f
        alertClosing = false
        alertMessage = next.message
    }

    /** The alert closed its closing animation (or was dismissed): show the next queued alert. */
    fun dismissAlert() {
        alertMessage = null
        alertOrigin = null
        alertLabelNode = null
        alertLabelProgress = 0f
        alertClosing = false
        showNextAlert()
    }

    /** The closing animation started: the trigger label restores over 280ms `standard`. */
    fun beginAlertClose() {
        alertClosing = true
    }

    /** The 280ms label hand-back finished (`_restoreTriggerLabel()` clears the inline look). */
    fun finishAlertRestore() {
        if (alertClosing) {
            alertLabelNode = null
            alertLabelProgress = 0f
            alertClosing = false
        }
    }

    override fun showToast(message: String, actionLabel: String?, onAction: (() -> Unit)?) {
        // One toast at a time: an older one leaves immediately (`showToast()` in Web
        // dismisses existing toasts with `immediate: true`).
        toastId += 1
        toastMessage = message
        toastActionLabel = actionLabel
        toastAction = onAction
    }

    override fun showError(error: MosaicException) {
        errorId += 1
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
        // Web scrolling has no glow/stretch overscroll; content simply stops at its ends.
        LocalOverscrollFactory provides null,
    ) {
        androidx.compose.material3.MaterialTheme(colorScheme = MosaicTheme.scheme(primary)) {
            Box(modifier.fillMaxSize().background(palette.background)) {
                ScreenStack(runtime, renderer)

                // When the closing alert resumes the pressed label, the hand-back is
                // 280ms `standard` from wherever the blur left it (`_restoreTriggerLabel()`).
                LaunchedEffect(renderer.alertClosing) {
                    if (renderer.alertClosing) {
                        val restore = Animatable(renderer.alertLabelProgress)
                        restore.animateTo(0f, tween(MosaicMotion.STANDARD, easing = MosaicMotion.Standard)) {
                            renderer.alertLabelProgress = value
                        }
                        renderer.finishAlertRestore()
                    }
                }

                val alert = renderer.alertMessage
                if (alert != null) {
                    key(renderer.alertId) {
                        Box(Modifier.fillMaxSize().zIndex(2f)) {
                            MosaicDialog(
                                title = runtime.manifest?.name ?: "Notice",
                                message = alert,
                                mode = renderer.alertMode,
                                origin = renderer.alertOrigin,
                                onProgress = { renderer.alertLabelProgress = it },
                                onCloseStart = { renderer.beginAlertClose() },
                                onDismiss = { renderer.dismissAlert() },
                            )
                        }
                    }
                }

                val toast = renderer.toastMessage
                if (toast != null) {
                    Box(Modifier.fillMaxSize().zIndex(3f), contentAlignment = Alignment.BottomCenter) {
                        key(renderer.toastId) {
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
                }

                renderer.errorMessage?.let { message ->
                    Box(Modifier.fillMaxSize().zIndex(4f), contentAlignment = Alignment.BottomCenter) {
                        key(renderer.errorId) {
                            Box(Modifier.padding(bottom = 24.dp)) {
                                MosaicErrorToast(message) { renderer.dismissError() }
                            }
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
    // Initial mount fade: window opacity 0.65 → 1 over 280ms `standard`.
    val intro = remember { Animatable(1f) }
    val needsIntro = renderer.introAlpha < 1f
    LaunchedEffect(needsIntro) {
        if (needsIntro) {
            intro.snapTo(renderer.introAlpha)
            intro.animateTo(1f, tween(MosaicMotion.STANDARD, easing = MosaicMotion.Standard))
            renderer.introAlpha = 1f
        }
    }

    if (transition != null) {
        LaunchedEffect(transition.id) {
            val anim = Animatable(0f)
            val timing = transition.timing
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(timing.duration, easing = timing.curve.easing),
            ) {
                renderer.transitionProgress = value
            }
            renderer.finishTransition(transition.id)
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { container = it }) {
        val view = Size(
            container.width.toFloat().coerceAtLeast(1f),
            container.height.toFloat().coerceAtLeast(1f),
        )
        val active = transition != null && transition.mode != TransitionMode.INSTANT
        val fraction = if (active) renderer.transitionProgress.coerceIn(0f, 1f) else 1f
        val fullscreen = active && transition!!.mode == TransitionMode.FULLSCREEN
        val back = active && transition!!.back
        val timing = if (active) transition!!.timing else ScreenTiming(0, MotionCurve.TRANSITION, ScreenFade.NONE)
        val geometry = if (active && transition!!.origin != null) {
            MosaicMotion.smoothGeometry(transition!!.origin!!, view, transition!!.radius)
        } else {
            null
        }

        // The front keeps one call site for the whole life of a screen, so a screen
        // that entered with a transition keeps its remembered state (scroll, focus,
        // text field selection) once the transition lands.
        val frontRoot = when {
            !active -> current
            back -> transition!!.outgoing
            else -> current
        }
        val behindRoot = when {
            !active -> null
            back -> current
            else -> transition!!.outgoing
        }

        // --- the screen behind ---
        if (behindRoot != null) {
            var behindScale = 1f
            var behindDx = 0f
            var behindDim = 0f
            when {
                fullscreen -> {
                    // `translateX(0% → -50%)` and `brightness(1 → 0.72)`.
                    behindDx = if (back) MosaicMotion.lerp(-view.width * 0.5f, 0f, fraction) else MosaicMotion.lerp(0f, -view.width * 0.5f, fraction)
                    behindDim = if (back) MosaicMotion.lerp(1f, 0f, fraction) else MosaicMotion.lerp(0f, 1f, fraction)
                }
                geometry != null -> {
                    behindScale = if (back) MosaicMotion.lerp(MosaicMotion.BACK_SCALE, 1f, fraction) else MosaicMotion.lerp(1f, MosaicMotion.BACK_SCALE, fraction)
                }
                else -> Unit // A fade-only swap leaves the screen behind untouched.
            }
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
                key(behindRoot) {
                    WindowFrame(behindRoot, runtime, renderer, embedded = false, contentAlpha = 1f)
                }
                if (behindDim > 0f) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = MosaicMotion.SCRIM_ALPHA * behindDim)))
                }
            }
        }

        // --- the scrim: smooth only (`_animateEnter`/`_animateSwap`), never a blur ---
        if (active && transition!!.mode == TransitionMode.SMOOTH) {
            val scrimAlpha = if (back) MosaicMotion.SCRIM_ALPHA * (1f - fraction) else MosaicMotion.SCRIM_ALPHA * fraction
            Box(
                Modifier
                    .fillMaxSize()
                    .background(palette.scrim.copy(alpha = scrimAlpha)),
            )
        }

        // --- the screen in front ---
        if (frontRoot != null) {
            var frontModifier: Modifier = Modifier
            var contentAlpha = 1f
            var contentBlur = 0f
            var frameAlpha = if (active) 1f else if (needsIntro) intro.value else 1f
            if (active) {
                when {
                    fullscreen -> {
                        // `translateX(50%)` + `clip-path: inset(0 0 0 50%)` → none (and back).
                        val edge = if (back) {
                            MosaicMotion.lerp(0f, view.width * 0.5f, fraction)
                        } else {
                            MosaicMotion.lerp(view.width * 0.5f, 0f, fraction)
                        }
                        frontModifier = Modifier.transformed(
                            dx = edge,
                            dy = 0f,
                            scale = 1f,
                            insets = CropInsets(left = edge, top = 0f, right = 0f, bottom = 0f),
                            radius = 0f,
                        )
                    }

                    geometry != null -> {
                        val scale = if (back) {
                            MosaicMotion.lerp(1f, geometry.scale, fraction)
                        } else {
                            MosaicMotion.lerp(geometry.scale, 1f, fraction)
                        }
                        val insets = if (back) {
                            CropInsets.lerp(CropInsets.NONE, geometry.insets, fraction)
                        } else {
                            CropInsets.lerp(geometry.insets, CropInsets.NONE, fraction)
                        }
                        frontModifier = Modifier.transformed(
                            dx = if (back) MosaicMotion.lerp(0f, geometry.dx, fraction) else MosaicMotion.lerp(geometry.dx, 0f, fraction),
                            dy = if (back) MosaicMotion.lerp(0f, geometry.dy, fraction) else MosaicMotion.lerp(geometry.dy, 0f, fraction),
                            scale = scale,
                            insets = insets,
                            radius = if (back) MosaicMotion.lerp(0f, geometry.radius, fraction) else MosaicMotion.lerp(geometry.radius, 0f, fraction),
                        )
                        // `.mb-window-content` fades 0→1 with a 4px blur resolving, on
                        // the very same timeline as the transform (reverse on back).
                        contentAlpha = if (back) 1f - fraction else fraction
                        contentBlur = MosaicMotion.CONTENT_BLUR * (1f - contentAlpha)
                    }

                    timing.fade == ScreenFade.FORWARD_FADE -> frameAlpha = MosaicMotion.lerp(0.5f, 1f, fraction)
                    timing.fade == ScreenFade.BACK_FADE -> frameAlpha = 1f - fraction
                    else -> Unit
                }
            }
            Box(Modifier.fillMaxSize().zIndex(1f)) {
                key(frontRoot) {
                    WindowFrame(
                        frontRoot,
                        runtime,
                        renderer,
                        embedded = false,
                        contentAlpha = contentAlpha,
                        contentBlur = contentBlur,
                        frameAlpha = frameAlpha,
                        modifier = frontModifier,
                    )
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
    contentBlur: Float = 0f,
    frameAlpha: Float = 1f,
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
                    if (child.tag !in LIFTED_TAGS) key(child) { RenderNode(child, ctx, inScroll = true) }
                }
            }
        }
        return
    }

    val bottomNavs = collectNodes(root, "bottom-nav")
    val fabs = collectNodes(root, "fab")
    val sidebars = collectNodes(root, "sidebar")
    val sheets = collectNodes(root, "bottom-sheet")
    // The window content's scroll offset lives in the renderer's registry, keyed by
    // the tree: it outlives the transition frame and is re-primed on `back()`.
    val scrollState = renderer.windowScrollFor(root)

    Box(
        modifier
            .then(if (frameAlpha < 1f) Modifier.graphicsLayer { alpha = frameAlpha } else Modifier)
            .fillMaxSize()
            .background(palette.background),
    ) {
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
                            .verticalScroll(scrollState)
                            .padding(
                                start = MosaicDesign.WINDOW_CONTENT_PADDING_H.dp,
                                end = MosaicDesign.WINDOW_CONTENT_PADDING_H.dp,
                                top = MosaicDesign.WINDOW_CONTENT_PADDING_TOP.dp,
                                bottom = MosaicDesign.WINDOW_CONTENT_PADDING_BOTTOM.dp,
                            )
                            .graphicsLayer { alpha = contentAlpha }
                            .mosaicBlur(contentBlur.dp, enabled = contentBlur > 0.05f),
                        verticalArrangement = Arrangement.spacedBy(MosaicDesign.COLUMN_GAP.dp),
                    ) {
                        for (child in root.childElements) {
                            if (child.tag !in LIFTED_TAGS) key(child) { RenderNode(child, ctx, inScroll = true) }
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
            MosaicSidebarOverlay(node, runtime) {
                for (child in node.childElements) key(child) { RenderNode(child, ctx, inScroll = true) }
            }
        }
        sheets.forEach { node ->
            MosaicBottomSheetOverlay(node, runtime) {
                for (child in node.childElements) key(child) { RenderNode(child, ctx, inScroll = true) }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Nodes
// ---------------------------------------------------------------------------------------

@Composable
private fun RenderChildren(node: UiElement, ctx: RenderContext, inScroll: Boolean = false) {
    // Keyed by node identity so DOM insert/remove/replace or a sortable reorder never
    // hands one element's remembered state (text field, scroll, focus) to another.
    for (child in node.childElements) key(child) { RenderNode(child, ctx, inScroll) }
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
 * Tabs panels: a node whose id is a `<tab panel="id">` is shown only while that tab
 * is the active one (Web `_applyTabPanels()`). Returns null when [node] is not a panel.
 */
internal fun tabPanelVisible(node: UiElement, runtime: MosaicRuntime): Boolean? {
    val id = node.id ?: return null
    val tree = runtime.tree ?: return null
    var owner: UiElement? = null
    var panelValue: String? = null
    tree.walk { candidate ->
        if (owner == null && candidate.tag == "tabs") {
            val tab = candidate.childElements.firstOrNull { it.tag == "tab" && it.attrs["panel"] == id }
            if (tab != null) {
                owner = candidate
                panelValue = tab.attrs["value"]
            }
        }
    }
    val tabs = owner ?: return null
    val values = tabs.childElements.filter { it.tag == "tab" }.map { it.attrs["value"] ?: "" }
    val selected = tabs.value as? String ?: ""
    val active = if (selected in values) selected else values.firstOrNull() ?: ""
    return panelValue == active
}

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
    val visible = tabPanelVisible(node, ctx.runtime) ?: node.visible
    val blockContext = node.parent?.tag.let { it == null || it in BLOCK_PARENTS }
    if (blockContext) {
        Collapsible(visible = visible) { RenderNodeBody(node, ctx, inScroll) }
    } else if (visible) {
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
                // `.mb-window-content > .mb-scroll { padding: 0 !important }`: a scroll
                // area that is the window's own content flow is flattened into it.
                .let { if (inScroll) it else it.padding(paddingOf(node)) }
                .let { if (inScroll) it else it.clip(MosaicShapes.group).verticalScroll(ctx.renderer.nodeScrollFor(node)) },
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
                            key(cell) { Box(Modifier.weight(1f)) { RenderNode(cell, ctx, inScroll) } }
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
                key(child) { RenderNode(child, ctx, inScroll) }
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
                key(child) {
                    if (child.tag == "window") {
                        WindowFrame(child, runtime, renderer, embedded = true, contentAlpha = 1f)
                    } else {
                        RenderNode(child, ctx, inScroll)
                    }
                }
            }
        }

        "window" -> RenderChildren(node, ctx, inScroll)

        else -> Text("<${node.tag}>", fontSize = 12.sp, color = palette.error)
    }
}
