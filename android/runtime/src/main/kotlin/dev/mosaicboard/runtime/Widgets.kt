package dev.mosaicboard.runtime

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

// --- attribute helpers -----------------------------------------------------------------

internal fun UiElement.dpAttr(name: String, default: Float = 0f): Dp =
    attrs[name]?.toFloatOrNull()?.dp ?: default.dp

internal fun UiElement.fontSize(default: Float): Float = attrs["size"]?.toFloatOrNull() ?: default

internal fun labelOf(node: UiElement, runtime: MosaicRuntime): String = when {
    node.value is String && node.value != "" -> node.value as String
    else -> textContent(node)
}

internal fun paddingOf(node: UiElement, default: Float = 0f): Dp =
    node.attrs["padding"]?.toFloatOrNull()?.dp ?: default.dp

internal fun spacingOf(node: UiElement, default: Float = 0f): Dp =
    node.attrs["spacing"]?.toFloatOrNull()?.dp ?: default.dp

/** Names are drawn with the same 0f8 artwork the Web renderer bundles (`web/icons.css`). */
internal fun mosaicIconName(name: String?): String? = name?.takeIf { MosaicIconArt.containsKey(it) }

// --- modifiers -------------------------------------------------------------------------

/**
 * A click without a ripple: the Web renderer has none, and the pressed feedback of
 * the Android build is the same small scale the browser applies (`:active`).
 */
@Composable
internal fun Modifier.mosaicClickable(
    enabled: Boolean = true,
    role: Role? = null,
    interaction: MutableInteractionSource? = null,
    onClick: () -> Unit,
): Modifier {
    val source = interaction ?: remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = source,
        indication = null,
        enabled = enabled,
        role = role,
        onClick = onClick,
    )
}

/**
 * The fill a surface shows under a finger: the browser's `:hover` tone, which is
 * the only "pointed at" state a touch screen has. `:active` is the lightest of the
 * three tones, so the pressed fill is `hover` and releasing returns to the rest
 * tone — never a ripple.
 */
@Composable
internal fun pressedTone(interaction: MutableInteractionSource, rest: Color, pressed: Color): Color {
    val isPressed by interaction.collectIsPressedAsState()
    return if (isPressed) pressed else rest
}

/** Presses an element down to 0.985 like the stylesheet's `:active` rule. */
@Composable
internal fun Modifier.pressScale(interaction: MutableInteractionSource, pressedScale: Float = 0.985f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = tween(120, easing = MosaicMotion.Standard),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

// --- text ------------------------------------------------------------------------------

/**
 * A text that changes the way the Web renderer does: numbers roll (a value that
 * grew rises from below, one that shrank drops from above) and everything else
 * cross-fades.
 */
@Composable
internal fun AnimatedValueText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    val previous = remember { mutableStateOf(text) }
    val progress = remember { Animatable(1f) }
    var direction by remember { mutableIntStateOf(0) }

    LaunchedEffect(text) {
        if (text == previous.value) return@LaunchedEffect
        direction = MosaicMotion.numericDirection(previous.value, text)
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(MosaicMotion.FAST + 40, easing = MosaicMotion.Standard),
        )
        previous.value = text
    }

    val fraction = progress.value
    val travel = 12f
    Box(modifier) {
        if (fraction < 1f && previous.value != text) {
            Text(
                text = previous.value,
                style = style,
                maxLines = maxLines,
                overflow = TextOverflow.Clip,
                modifier = Modifier.graphicsLayer {
                    alpha = 1f - fraction
                    translationY = if (direction > 0) -travel * fraction else travel * fraction
                },
            )
        }
        Text(
            text = text,
            style = style,
            maxLines = maxLines,
            overflow = TextOverflow.Clip,
            modifier = Modifier.graphicsLayer {
                if (direction == 0) {
                    alpha = 0.2f + 0.8f * fraction
                } else {
                    alpha = fraction
                    translationY = if (direction > 0) travel * (1f - fraction) else -travel * (1f - fraction)
                }
            },
        )
    }
}

// --- layout: collapse ------------------------------------------------------------------

/**
 * Height + fade collapse, the Compose form of `expand()` / `collapse()`: the child
 * is measured at its natural height while the container animates to it, so the
 * content never squashes.
 */
@Composable
internal fun Collapsible(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    LaunchedEffect(visible) {
        progress.animateTo(
            targetValue = if (visible) 1f else 0f,
            animationSpec = tween(
                MosaicMotion.COLLAPSE,
                easing = if (visible) MosaicMotion.EmphasizedIn else MosaicMotion.Close,
            ),
        )
    }
    if (!visible && progress.value == 0f) return
    val fraction = progress.value
    Layout(
        content = {
            Box(Modifier.graphicsLayer { alpha = fraction }) { content() }
        },
        modifier = modifier.fillMaxWidth().clipToBounds(),
    ) { measurables, constraints ->
        val placeable = measurables.map { it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)) }
        val naturalHeight = placeable.maxOfOrNull { it.height } ?: 0
        val height = (naturalHeight * fraction).roundToInt().coerceIn(0, naturalHeight)
        layout(constraints.maxWidth, height) {
            placeable.forEach { it.place(0, 0) }
        }
    }
}

// --- surfaces --------------------------------------------------------------------------

@Composable
internal fun MosaicCard(node: UiElement, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val palette = LocalMosaicPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .mosaicShadow(MosaicElevation.CARD, MosaicShapes.card)
            .background(palette.surface, MosaicShapes.card)
            .padding(paddingOf(node, MosaicDesign.CARD_PADDING)),
        verticalArrangement = Arrangement.spacedBy(spacingOf(node, MosaicDesign.CARD_GAP)),
        content = content,
    )
}

@Composable
internal fun MosaicList(node: UiElement, content: @Composable () -> Unit) {
    val palette = LocalMosaicPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .mosaicShadow(MosaicElevation.LOW, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.surface)
            .padding(paddingOf(node)),
    ) { content() }
}

// --- actions ---------------------------------------------------------------------------

/**
 * The control whose label an opening alert blurs away, and how far the alert has
 * travelled (0 = label intact, 1 = blurred to 10% like `_alertEnter()`).
 *
 * The progress is a lambda so the control reads it in its own layer, absorbing the
 * animation frames without recomposing the mounted screen.
 */
internal class AlertLabelBlur(val node: UiElement?, val progress: () -> Float)

internal val LocalAlertLabelBlur = compositionLocalOf { AlertLabelBlur(null, { 0f }) }

/** The icon + label of a control, with the alert's blur-away applied when it is the trigger. */
@Composable
internal fun LabelGroup(
    effect: AlertLabelBlur,
    node: UiElement,
    gap: Dp = 8.dp,
    content: @Composable RowScope.() -> Unit,
) {
    val flare = if (effect.node === node) effect.progress() else 0f
    Row(
        Modifier
            .graphicsLayer { alpha = 1f - 0.9f * flare }
            .mosaicBlur((5f * flare).dp, enabled = flare > 0.01f),
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** True while a button sits inside a toolbar (the Web rule `.mb-toolbar .mb-button-text`). */
internal val LocalInToolbar = compositionLocalOf { false }
@Composable
internal fun MosaicButton(
    node: UiElement,
    runtime: MosaicRuntime,
    onNavigate: () -> Unit,
    text: String,
    fill: Boolean = false,
) {
    val palette = LocalMosaicPalette.current
    val variant = node.attrs["variant"] ?: "filled"
    val size = node.attrs["size"] ?: "m"
    val inToolbar = LocalInToolbar.current
    // `.mb-button.mb-size-*`: xs 32/12 · s 40/16 · m 48/24 · l 56/28 · xl 64/32
    var minHeight = when (size) {
        "xs" -> 32f
        "s" -> 40f
        "l" -> 56f
        "xl" -> 64f
        else -> 48f
    }
    var horizontal = when (size) {
        "xs" -> 12f
        "s" -> 16f
        "l" -> 28f
        "xl" -> 32f
        else -> MosaicDesign.BUTTON_PADDING_H
    }
    val fontSize = when (size) {
        "xs" -> 12f
        "s" -> 13f
        "l" -> 16f
        "xl" -> 18f
        else -> MosaicDesign.BUTTON_SIZE
    }
    // `.mb-toolbar .mb-button-text { min-height: 40px; padding: 0 12px }` wins over the ladder.
    if (inToolbar && variant == "text") {
        minHeight = MosaicDesign.TOOLBAR_BUTTON_MIN
        horizontal = MosaicDesign.TOOLBAR_BUTTON_PADDING_H
    }
    val iconOnly = text.isEmpty() && node.attrs["icon"] != null
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }

    // Rest tone of the variant, and the tone its `:active` rule fills; both from the
    // stylesheet. (A touch screen has no hover, so the rest tone is what shows.)
    val rest: Color = when {
        node.selected && variant == "filled" -> palette.primaryActive
        node.selected -> palette.primaryContainer
        variant == "tonal" -> palette.primaryContainer
        variant == "outlined" || variant == "text" -> Color.Transparent
        variant == "elevated" -> palette.surface
        else -> palette.primary
    }
    val active: Color = when {
        node.selected && variant == "filled" -> palette.primaryActive
        node.selected -> palette.primaryContainer
        variant == "tonal" -> palette.primaryTint
        variant == "outlined" || variant == "text" -> palette.surfaceContainer
        variant == "elevated" -> palette.surfaceContainerLow
        else -> palette.primaryActive
    }
    val isPressed by interaction.collectIsPressedAsState()
    val background = if (isPressed) active else rest
    val contentColor: Color = when {
        node.selected && variant == "filled" -> palette.onPrimary
        node.selected -> palette.onPrimaryContainer
        variant == "tonal" -> palette.onPrimaryContainer
        variant == "outlined" || variant == "text" || variant == "elevated" -> palette.primary
        else -> palette.onPrimary
    }
    val shape = MosaicShapes.pill
    val labelBlur = LocalAlertLabelBlur.current

    Row(
        Modifier
            .then(
                when (variant) {
                    "filled" -> Modifier.mosaicShadow(MosaicElevation.LOW, shape)
                    "elevated" -> Modifier.mosaicShadow(MosaicElevation.MEDIUM, shape)
                    else -> Modifier
                },
            )
            .then(if (variant == "outlined") Modifier.border(1.dp, palette.outline, shape) else Modifier)
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clip(shape)
            .background(background, shape)
            .heightIn(min = minHeight.dp)
            .then(if (iconOnly) Modifier.width(minHeight.dp) else Modifier)
            .pressScale(interaction)
            .onFocusChanged { focused = it.isFocused }
            .mosaicFocusRing(focused, shape, palette.primaryTint)
            .mosaicClickable(enabled = !node.disabled, role = Role.Button, interaction = interaction) {
                onNavigate()
                runtime.requestDispatch(node, "click")
            }
            .padding(horizontal = if (iconOnly) 0.dp else horizontal.dp)
            .graphicsLayer { alpha = if (node.disabled) 0.38f else 1f },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelGroup(labelBlur, node) {
            node.attrs["icon"]?.let {
                MosaicSymbol(
                    mosaicIconName(it),
                    (fontSize * MosaicDesign.BUTTON_ICON_EM).dp,
                    contentColor,
                )
            }
            if (text.isNotEmpty()) {
                Text(
                    text,
                    style = mosaicTextStyle(
                        fontSize,
                        MosaicDesign.BUTTON_TRACKING,
                        weight = FontWeight.Bold,
                        color = contentColor,
                    ),
                    maxLines = 1,
                )
            }
            node.attrs["icon-end"]?.let {
                MosaicSymbol(
                    mosaicIconName(it),
                    (fontSize * MosaicDesign.BUTTON_ICON_EM).dp,
                    contentColor,
                )
            }
        }
    }
}
@Composable
internal fun MosaicChip(node: UiElement, runtime: MosaicRuntime, text: String, fill: Boolean = false) {
    val palette = LocalMosaicPalette.current
    val shape = MosaicShapes.pill
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val rest = if (node.selected) palette.primaryContainer else palette.surface
    val hovered = if (node.selected) palette.primaryContainer else palette.surfaceContainerHigh
    val background = pressedTone(interaction, rest, hovered)
    val contentColor = if (node.selected) palette.onPrimaryContainer else palette.onSurface
    val labelBlur = LocalAlertLabelBlur.current
    Row(
        Modifier
            .heightIn(min = MosaicDesign.CHIP_MIN.dp)
            .then(if (node.selected) Modifier else Modifier.border(1.dp, palette.outlineVariant, shape))
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clip(shape)
            .background(background, shape)
            .onFocusChanged { focused = it.isFocused }
            .mosaicFocusRing(focused, shape, palette.primaryTint)
            .mosaicClickable(enabled = !node.disabled, role = Role.Button, interaction = interaction) {
                runtime.requestDispatch(node, "click")
            }
            .padding(horizontal = MosaicDesign.CHIP_PADDING_H.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelGroup(labelBlur, node) {
            node.attrs["icon"]?.let {
                // `.mb-chip .mb-symbol` inherits the 14px chip font: the icon is 1em,
                // in the chip's own text colour (not the muted variant grey).
                MosaicSymbol(mosaicIconName(it), MosaicDesign.CHIP_ICON.dp, contentColor)
            }
            Text(
                text,
                style = mosaicTextStyle(
                    node.fontSize(14f),
                    MosaicDesign.BODY_TRACKING,
                    weight = FontWeight.Medium,
                    color = contentColor,
                ),
                maxLines = 1,
            )
        }
    }
}
@Composable
internal fun MosaicBadge(text: String, fontSize: Float) {
    val palette = LocalMosaicPalette.current
    Box(
        Modifier
            .clip(MosaicShapes.pill)
            .background(palette.secondaryContainer, MosaicShapes.pill)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Text(
            text,
            style = mosaicTextStyle(
                fontSize,
                MosaicDesign.BADGE_TRACKING,
                1.4f,
                FontWeight.Bold,
                palette.onSecondaryContainer,
            ),
            maxLines = 1,
        )
    }
}

// --- fields ----------------------------------------------------------------------------

@Composable
internal fun MosaicField(node: UiElement, runtime: MosaicRuntime, singleLine: Boolean) {
    val palette = LocalMosaicPalette.current
    val current = node.value as? String ?: ""
    var local by remember(node) { mutableStateOf(current) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(current) { if (current != local) local = current }

    val shape = MosaicShapes.fieldTop
    val background = if (focused) palette.surfaceContainer else palette.surfaceContainerHigh
    val fontSize = node.fontSize(MosaicDesign.BODY_SIZE)
    val lineHeight = if (singleLine) MosaicDesign.BODY_LINE_HEIGHT else MosaicDesign.TEXTAREA_LINE_HEIGHT
    val smooth = node.attrs["caret"] == "smooth"

    Column(
        Modifier
            .fillMaxWidth()
            .then(if (singleLine) Modifier.heightIn(min = MosaicDesign.FIELD_MIN.dp) else Modifier.heightIn(min = MosaicDesign.TEXTAREA_MIN.dp))
            .clip(shape)
            .background(background, shape)
            .drawBehind {
                val thickness = 1.dp.toPx()
                drawRect(
                    color = if (focused) palette.primary else palette.outline,
                    topLeft = Offset(0f, size.height - thickness),
                    size = Size(size.width, thickness),
                )
            }
            .padding(
                start = MosaicDesign.FIELD_PADDING_H.dp,
                end = MosaicDesign.FIELD_PADDING_H.dp,
                top = if (singleLine) 0.dp else MosaicDesign.TEXTAREA_PADDING_TOP.dp,
                bottom = if (singleLine) 0.dp else MosaicDesign.TEXTAREA_PADDING_BOTTOM.dp,
            ),
        verticalArrangement = if (singleLine) Arrangement.Center else Arrangement.Top,
    ) {
        val placeholder: @Composable () -> Unit = {
            node.attrs["placeholder"]?.let {
                Text(
                    it,
                    style = mosaicTextStyle(fontSize, MosaicDesign.BODY_TRACKING, lineHeight, color = palette.onSurfaceVariant),
                )
            }
        }
        if (smooth) {
            SmoothCaretField(
                node = node,
                runtime = runtime,
                singleLine = singleLine,
                value = local,
                fontSize = fontSize,
                lineHeight = lineHeight,
                palette = palette,
                focused = focused,
                onFocusChanged = { focused = it },
                onValueChange = {
                    local = it
                    runtime.handleInput(node, it)
                },
                placeholder = placeholder,
            )
        } else {
            BasicTextField(
                value = local,
                onValueChange = {
                    local = it
                    runtime.handleInput(node, it)
                },
                singleLine = singleLine,
                minLines = if (singleLine) 1 else (node.attrs["rows"]?.toIntOrNull() ?: 3),
                textStyle = mosaicTextStyle(fontSize, MosaicDesign.BODY_TRACKING, lineHeight, color = palette.onSurface),
                cursorBrush = SolidColor(palette.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
                decorationBox = { inner ->
                    Box {
                        if (local.isEmpty()) placeholder()
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
private fun SmoothCaretField(
    node: UiElement,
    runtime: MosaicRuntime,
    singleLine: Boolean,
    value: String,
    fontSize: Float,
    lineHeight: Float,
    palette: MosaicPalette,
    focused: Boolean,
    onFocusChanged: (Boolean) -> Unit,
    onValueChange: (String) -> Unit,
    placeholder: @Composable () -> Unit,
) {
    var field by remember(node) { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    LaunchedEffect(value) {
        if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val caretX = remember { Animatable(0f) }
    val caretY = remember { Animatable(0f) }
    val caretHeight = remember { Animatable(fontSize * lineHeight) }
    var measured by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var keystrokes by remember { mutableIntStateOf(0) }
    var lit by remember { mutableStateOf(true) }

    val composing = field.composition != null
    val collapsed = field.selection.start == field.selection.end

    // Glide to the caret the layout reports; the first placement snaps.
    LaunchedEffect(layout, field.selection, field.text, focused) {
        val result = layout ?: return@LaunchedEffect
        if (!focused || !collapsed) return@LaunchedEffect
        val rect = result.getCursorRect(field.selection.start)
        if (!measured) {
            measured = true
            caretX.snapTo(rect.left)
            caretY.snapTo(rect.top)
            caretHeight.snapTo(rect.height)
            return@LaunchedEffect
        }
        caretX.animateTo(rect.left, tween(MosaicMotion.CARET, easing = MosaicMotion.Standard))
        caretY.animateTo(rect.top, tween(MosaicMotion.CARET, easing = MosaicMotion.Standard))
        caretHeight.animateTo(rect.height, tween(120, easing = MosaicMotion.Standard))
    }

    // Typing parks the blink in its lit state; 700ms of quiet brings it back.
    LaunchedEffect(keystrokes) {
        if (keystrokes == 0) return@LaunchedEffect
        typing = true
        kotlinx.coroutines.delay(MosaicMotion.CARET_BLINK_RESUME)
        typing = false
    }

    LaunchedEffect(focused, typing, collapsed, composing) {
        lit = true
        if (!focused || typing || !collapsed || composing) return@LaunchedEffect
        while (true) {
            lit = true
            kotlinx.coroutines.delay(MosaicMotion.CARET_BLINK_ON)
            lit = false
            kotlinx.coroutines.delay(MosaicMotion.CARET_BLINK_OFF)
        }
    }

    Box(Modifier.fillMaxWidth()) {
        BasicTextField(
            value = field,
            onValueChange = {
                field = it
                keystrokes += 1
                onValueChange(it.text)
            },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else (node.attrs["rows"]?.toIntOrNull() ?: 3),
            textStyle = mosaicTextStyle(fontSize, MosaicDesign.BODY_TRACKING, lineHeight, color = palette.onSurface),
            cursorBrush = SolidColor(if (composing) palette.primary else Color.Transparent),
            onTextLayout = { layout = it },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChanged(it.isFocused) },
            decorationBox = { inner ->
                Box {
                    if (field.text.isEmpty()) placeholder()
                    inner()
                    if (focused && collapsed && !composing && lit) {
                        Box(
                            Modifier
                                .offset { IntOffset(caretX.value.roundToInt(), caretY.value.roundToInt()) }
                                .width(2.dp)
                                .height(with(LocalDensity.current) { caretHeight.value.toDp() })
                                .clip(MosaicShapes.corners(1.dp))
                                .background(palette.primary),
                        )
                    }
                }
            },
        )
    }
}
@Composable
internal fun MosaicSelect(node: UiElement, runtime: MosaicRuntime, fill: Boolean = false) {
    val palette = LocalMosaicPalette.current
    val options = node.childElements.filter { it.tag == "option" }
    val current = node.value as? String ?: ""
    val selected = options.firstOrNull { it.attrs["value"] == current } ?: options.firstOrNull()
    var expanded by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val shape = MosaicShapes.fieldTop
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(MosaicMotion.MENU, easing = MosaicMotion.EmphasizedIn),
        label = "chevron",
    )
    val background = pressedTone(
        interaction,
        if (expanded) palette.surfaceContainer else palette.surfaceContainerHigh,
        palette.surfaceContainer,
    )

    Box {
        Row(
            Modifier
                .then(if (fill) Modifier.fillMaxWidth() else Modifier.widthIn(min = MosaicDesign.SELECT_MIN_WIDTH.dp))
                .widthIn(min = MosaicDesign.SELECT_MIN_WIDTH.dp)
                .heightIn(min = MosaicDesign.FIELD_MIN.dp)
                .onSizeChanged { widthPx = it.width }
                .clip(shape)
                .background(background, shape)
                .drawBehind {
                    val thickness = 1.dp.toPx()
                    drawRect(
                        color = if (expanded) palette.primary else palette.outline,
                        topLeft = Offset(0f, size.height - thickness),
                        size = Size(size.width, thickness),
                    )
                }
                .onFocusChanged { focused = it.isFocused }
                .mosaicFocusRing(focused, shape, palette.primaryTint)
                .mosaicClickable(role = Role.DropdownList, interaction = interaction) { expanded = !expanded }
                .padding(horizontal = MosaicDesign.FIELD_PADDING_H.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = selected?.let { textContent(it) } ?: "",
                style = mosaicTextStyle(MosaicDesign.BODY_SIZE, MosaicDesign.BODY_TRACKING, color = palette.onSurface),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // `.mb-select-chevron` is the renderer's 20px chevron-down line icon.
            Box(Modifier.graphicsLayer { rotationZ = chevron }) {
                MosaicGlyphIcon(MosaicGlyph.CHEVRON_DOWN, 20.dp, palette.onSurfaceVariant)
            }
        }
        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, with(density) { MosaicDesign.FIELD_MIN.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    Modifier
                        .width(with(density) { widthPx.toDp() })
                        .widthIn(min = MosaicDesign.SELECT_MIN_WIDTH.dp)
                        .heightIn(max = MosaicDesign.MENU_MAX_HEIGHT.dp)
                        .mosaicShadow(MosaicElevation.OVERLAY, MosaicShapes.menu)
                        .clip(MosaicShapes.menu)
                        .background(palette.surface)
                        .verticalScroll(rememberScrollState()),
                ) {
                    options.forEach { option ->
                        val isSelected = option.attrs["value"] == current
                        val rowInteraction = remember(option) { MutableInteractionSource() }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = MosaicDesign.MENU_ROW_MIN.dp)
                                .background(pressedTone(rowInteraction, Color.Transparent, palette.surfaceContainerHigh))
                                .mosaicClickable(interaction = rowInteraction) {
                                    expanded = false
                                    runtime.handleChange(node, option.attrs["value"] ?: "")
                                    runtime.requestDispatch(node, "change")
                                    runtime.requestDispatch(option, "click")
                                }
                                .padding(horizontal = MosaicDesign.MENU_ROW_PADDING_H.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                textContent(option),
                                style = mosaicTextStyle(
                                    MosaicDesign.MENU_SIZE,
                                    MosaicDesign.MENU_TRACKING,
                                    weight = FontWeight.Medium,
                                    color = palette.onSurface,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // The selected row keeps the neutral surface; only the
                            // trailing check marks it (`.mb-menu-check`).
                            val check by animateFloatAsState(
                                targetValue = if (isSelected) 1f else 0f,
                                animationSpec = tween(MosaicMotion.FAST, easing = MosaicMotion.EmphasizedIn),
                                label = "menu-check",
                            )
                            Box(
                                Modifier.graphicsLayer {
                                    alpha = check
                                    scaleX = 0.6f + 0.4f * check
                                    scaleY = 0.6f + 0.4f * check
                                },
                            ) {
                                MosaicGlyphIcon(MosaicGlyph.CHECK, 20.dp, palette.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}


// --- controls --------------------------------------------------------------------------

@Composable
internal fun MosaicCheckbox(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val checked = node.value == true
    val shape = MosaicShapes.corners(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 6.dp, bottomStart = 6.dp)
    val mark = remember { Animatable(if (checked) 1f else 0f) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(checked) {
        mark.animateTo(if (checked) 1f else 0f, tween(MosaicMotion.CHECK, easing = MosaicMotion.EmphasizedIn))
    }
    Row(
        Modifier
            .heightIn(min = MosaicDesign.CONTROL_MIN.dp)
            .onFocusChanged { focused = it.isFocused }
            .mosaicClickable(enabled = !node.disabled, role = Role.Checkbox) { runtime.handleChange(node, !checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MosaicDesign.CONTROL_GAP.dp),
    ) {
        Box(
            Modifier
                .size(MosaicDesign.CHECKBOX_BOX.dp)
                .clip(shape)
                .background(if (checked) palette.primary else Color.Transparent)
                .border(MosaicDesign.CHECKBOX_BORDER.dp, if (checked) palette.primary else palette.outline, shape)
                .mosaicFocusRing(focused, shape, palette.primaryTint),
            contentAlignment = Alignment.Center,
        ) {
            // `.mb-checkbox-mark` is a 16px svg spanning the 24-unit check path
            // (`ICON.check`, stroke 2.6): the glyph is centred in the box and the
            // stroke scales with the 16/24 viewBox like the browser's SVG.
            val full = remember { MosaicPaths[MosaicGlyph.CHECK.path] }
            val measure = remember { PathMeasure() }
            Canvas(Modifier.size(MosaicDesign.CHECKBOX_MARK.dp)) {
                val progress = mark.value
                if (progress <= 0f) return@Canvas
                val unit = size.width / 24f
                scale(unit, unit, pivot = Offset.Zero) {
                    measure.setPath(full, false)
                    val drawn = Path()
                    measure.getSegment(0f, measure.length * progress, drawn, true)
                    drawPath(
                        drawn,
                        color = palette.onPrimary,
                        style = Stroke(
                            width = MosaicDesign.CHECKBOX_MARK_STROKE,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
        if (text.isNotEmpty()) {
            Text(
                text,
                style = mosaicTextStyle(MosaicDesign.BODY_SIZE, MosaicDesign.BODY_TRACKING, color = palette.onSurface),
            )
        }
    }
}
@Composable
internal fun MosaicSwitch(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val checked = node.value == true
    val thumbShift by animateFloatAsState(if (checked) MosaicDesign.SWITCH_SHIFT else 0f, tween(220, easing = MosaicMotion.EmphasizedIn), label = "thumb")
    val handleSize by animateFloatAsState(if (checked) 24f else 22f, tween(200, easing = MosaicMotion.EmphasizedIn), label = "handle")
    val density = LocalDensity.current
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .heightIn(min = MosaicDesign.CONTROL_MIN.dp)
            .onFocusChanged { focused = it.isFocused }
            .mosaicClickable(enabled = !node.disabled, role = Role.Switch) { runtime.handleChange(node, !checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MosaicDesign.CONTROL_GAP.dp),
    ) {
        Box(
            Modifier
                .width(MosaicDesign.SWITCH_WIDTH.dp)
                .height(MosaicDesign.SWITCH_HEIGHT.dp)
                .clip(MosaicShapes.pill)
                .background(if (checked) palette.primary else palette.surface)
                .border(MosaicDesign.SWITCH_BORDER.dp, if (checked) palette.primary else palette.outline, MosaicShapes.pill)
                .mosaicFocusRing(focused, MosaicShapes.pill, palette.primaryTint)
                // `.mb-switch-track { border: 2px; padding: 3px }`: the 3px padding sits
                // inside the 2px border, so the knob starts 5px in from the track edge.
                .padding((MosaicDesign.SWITCH_BORDER + MosaicDesign.SWITCH_PADDING).dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .offset { IntOffset(with(density) { thumbShift.dp.roundToPx() }, 0) }
                    .size(handleSize.dp)
                    .clip(MosaicShapes.pill)
                    .background(if (checked) palette.onPrimary else palette.outline),
            )
        }
        if (text.isNotEmpty()) {
            Text(
                text,
                style = mosaicTextStyle(MosaicDesign.BODY_SIZE, MosaicDesign.BODY_TRACKING, color = palette.onSurface),
            )
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MosaicRadioGroup(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val selected = node.value as? String ?: ""
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(22.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(paddingOf(node)),
    ) {
        for (radio in node.childElements.filter { it.tag == "radio" }) {
            val value = radio.attrs["value"] ?: ""
            val on = selected == value
            val dot by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = MosaicMotion.EmphasizedIn), label = "radio")
            Row(
                Modifier
                    .heightIn(min = MosaicDesign.CONTROL_MIN.dp)
                    .mosaicClickable(role = Role.RadioButton) {
                        runtime.handleChange(node, value)
                        runtime.requestDispatch(node, "change")
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MosaicDesign.CONTROL_GAP.dp),
            ) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(MosaicShapes.pill)
                        .border(2.dp, if (on) palette.primary else palette.outline, MosaicShapes.pill),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(MosaicDesign.RADIO_DOT.dp)
                            .graphicsLayer {
                                scaleX = dot
                                scaleY = dot
                            }
                            .clip(MosaicShapes.pill)
                            .background(palette.primary),
                    )
                }
                Text(
                    textContent(radio),
                    style = mosaicTextStyle(MosaicDesign.BODY_SIZE, MosaicDesign.BODY_TRACKING, color = palette.onSurface),
                )
            }
        }
    }
}

@Composable
internal fun MosaicSlider(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val min = node.attrs["min"]?.toFloatOrNull() ?: 0f
    val max = node.attrs["max"]?.toFloatOrNull() ?: 100f
    val step = node.attrs["step"]?.toFloatOrNull()
    val current = ((node.value as? Number)?.toFloat() ?: min).coerceIn(min, max)
    var value by remember(node) { mutableStateOf(current) }
    var widthPx by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(current) { value = current }

    fun commitAt(x: Float) {
        if (widthPx <= 0f) return
        val fraction = (x / widthPx).coerceIn(0f, 1f)
        var next = min + fraction * (max - min)
        if (step != null && step > 0f) {
            next = (min + ((next - min) / step).roundToInt() * step).coerceIn(min, max)
        }
        value = next
        runtime.handleInput(node, next)
        runtime.handleChange(node, next)
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(32.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(node, min, max, step) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    commitAt(down.position.x)
                    var event = awaitPointerEvent()
                    while (event.changes.any { it.pressed }) {
                        event.changes.firstOrNull()?.let { change ->
                            if (change.pressed) commitAt(change.position.x)
                        }
                        event = awaitPointerEvent()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(MosaicShapes.pill)
                .background(palette.outlineVariant),
        )
        val fraction = if (max > min) ((value - min) / (max - min)).coerceIn(0f, 1f) else 0f
        Box(
            Modifier
                .offset { IntOffset(((widthPx - 22.dp.toPx()) * fraction).roundToInt(), 0) }
                .size(22.dp)
                .mosaicShadow(2, MosaicShapes.pill)
                .clip(MosaicShapes.pill)
                .background(palette.primary)
                .border(2.dp, palette.surface, MosaicShapes.pill),
        )
    }
}

// --- progress --------------------------------------------------------------------------

@Composable
internal fun MosaicProgress(node: UiElement) {
    val palette = LocalMosaicPalette.current
    val max = node.attrs["max"]?.toDoubleOrNull() ?: 100.0
    val indeterminate = node.attrs["indeterminate"] == "true" || node.attrs["value"] == null
    val linearLoop = node.attrs["variant"] == "linear"
    val value = (node.value as? Number)?.toDouble() ?: 0.0
    val fraction = if (max > 0) (value / max).toFloat().coerceIn(0f, 1f) else 0f
    var trackWidth by remember { mutableFloatStateOf(0f) }

    when {
        indeterminate && linearLoop -> {
            val transition = rememberInfiniteTransition(label = "linear-loop")
            val slot by transition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
                label = "slot",
            )
            // 0% left -42% width 40% → 50% left 28% width 58% → 100% left 102% width 40%
            val left = if (slot < 0.5f) MosaicMotion.lerp(-42f, 28f, slot / 0.5f) else MosaicMotion.lerp(28f, 102f, (slot - 0.5f) / 0.5f)
            val width = if (slot < 0.5f) MosaicMotion.lerp(40f, 58f, slot / 0.5f) else MosaicMotion.lerp(58f, 40f, (slot - 0.5f) / 0.5f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .onSizeChanged { trackWidth = it.width.toFloat() }
                    .clip(MosaicShapes.pill)
                    .background(palette.primaryContainer),
            ) {
                Box(
                    Modifier
                        .offset { IntOffset((trackWidth * left / 100f).roundToInt(), 0) }
                        .fillMaxHeight()
                        .fillMaxWidth(width / 100f)
                        .clip(MosaicShapes.pill)
                        .background(palette.primary),
                )
            }
        }

        indeterminate -> SnakeSpinner()

        else -> {
            val animated by animateFloatAsState(fraction, tween(260, easing = MosaicMotion.Standard), label = "progress")
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(MosaicShapes.pill)
                    .background(palette.outlineVariant),
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animated)
                        .clip(MosaicShapes.pill)
                        .background(palette.primary),
                )
            }
        }
    }
}

/** The Material snake spinner: a rotating ring whose arc grows and shrinks. */
@Composable
private fun SnakeSpinner(spinnerSize: Dp = 32.dp) {
    val palette = LocalMosaicPalette.current
    val transition = rememberInfiniteTransition(label = "spinner")
    val rotate by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "rotate",
    )
    val head by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1400
                0f at 0
                176f at 700
                360f at 1400
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "head",
    )
    val sweep by transition.animateFloat(
        initialValue = 2f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1400
                2f at 0
                170f at 700
                170f at 1400
            },
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweep",
    )
    Canvas(Modifier.size(spinnerSize)) {
        val stroke = 4.dp.toPx()
        val radius = (size.minDimension - stroke) / 2f
        drawCircle(color = palette.primaryContainer, radius = radius, style = Stroke(width = stroke))
        drawArc(
            color = palette.primary,
            startAngle = rotate + head,
            sweepAngle = sweep,
            useCenter = false,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
}

// --- navigation ------------------------------------------------------------------------

@Composable
internal fun MosaicTabs(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val tabs = node.childElements.filter { it.tag == "tab" }
    val selected = node.value as? String ?: ""
    // Not keyed on `node`: a re-emitted tree gives a fresh UiElement but the same
    // tabs, and dropping the measured tab widths would animate the indicator back
    // to zero width.
    val positions = remember { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val index = tabs.indexOfFirst { it.attrs["value"] == selected }.coerceAtLeast(0)
    val indicatorX by animateFloatAsState(positions[index]?.first ?: 0f, tween(220, easing = MosaicMotion.EmphasizedIn), label = "tab-x")
    val indicatorWidth by animateFloatAsState(positions[index]?.second ?: 0f, tween(220, easing = MosaicMotion.EmphasizedIn), label = "tab-w")
    val density = LocalDensity.current

    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val thickness = 1.dp.toPx()
                    drawRect(
                        palette.outlineVariant,
                        topLeft = Offset(0f, size.height - thickness),
                        size = Size(size.width, thickness),
                    )
                },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { tabIndex, tab ->
                val active = tab.attrs["value"] == selected
                var tabFocused by remember(tab) { mutableStateOf(false) }
                Row(
                    Modifier
                        .onGloballyPositioned { coordinates ->
                            positions[tabIndex] = coordinates.positionInParent().x to coordinates.size.width.toFloat()
                        }
                        .heightIn(min = MosaicDesign.TAB_MIN.dp)
                        .onFocusChanged { tabFocused = it.isFocused }
                        .mosaicFocusRing(tabFocused, MosaicShapes.pill, palette.primaryTint)
                        .mosaicClickable {
                            runtime.handleChange(node, tab.attrs["value"] ?: "")
                            runtime.requestDispatch(node, "change")
                            runtime.requestDispatch(tab, "click")
                        }
                        .padding(horizontal = MosaicDesign.TAB_PADDING_H.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val tint = if (active) palette.primary else palette.onSurfaceVariant
                    tab.attrs["icon"]?.let {
                        // `.mb-tab .mb-symbol { font-size: 18px }`
                        MosaicSymbol(mosaicIconName(it), 18.dp, tint)
                    }
                    Text(
                        labelOf(tab, runtime),
                        style = mosaicTextStyle(
                            tab.fontSize(MosaicDesign.BODY_SIZE),
                            MosaicDesign.BODY_TRACKING,
                            weight = FontWeight.Bold,
                            color = tint,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
        Box(
            Modifier
                .offset { IntOffset(indicatorX.roundToInt(), 0) }
                .width(with(density) { indicatorWidth.toDp() })
                .align(Alignment.BottomStart)
                .height(3.dp)
                .clip(MosaicShapes.pill)
                .background(palette.primary),
        )
    }
}
@Composable
internal fun MosaicBottomNav(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val items = node.childElements.filter { it.tag == "bottom-nav-item" }
    val current = node.value as? String ?: ""
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surface)
            .drawBehind {
                val thickness = 1.dp.toPx()
                drawRect(
                    Color.Black.copy(alpha = 0.06f),
                    topLeft = Offset(0f, 0f),
                    size = Size(size.width, thickness),
                )
            }
            .padding(horizontal = MosaicDesign.NAV_PADDING_H.dp, vertical = MosaicDesign.NAV_PADDING_V.dp),
        horizontalArrangement = Arrangement.spacedBy(MosaicDesign.NAV_GAP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = item.attrs["value"] == current
            val indicator by animateFloatAsState(if (active) 1f else 0f, tween(MosaicMotion.CONTROL, easing = MosaicMotion.EmphasizedIn), label = "nav")
            // `.mb-bottom-nav-item { flex: 1 1 0; padding: 6px 4px 4px; gap: 2px }`
            Box(
                Modifier
                    .weight(1f)
                    .mosaicClickable {
                        runtime.handleChange(node, item.attrs["value"] ?: "")
                        runtime.requestDispatch(node, "change")
                        runtime.requestDispatch(item, "click")
                    }
                    .padding(
                        start = MosaicDesign.NAV_ITEM_PADDING_H.dp,
                        end = MosaicDesign.NAV_ITEM_PADDING_H.dp,
                        top = MosaicDesign.NAV_ITEM_PADDING_TOP.dp,
                        bottom = MosaicDesign.NAV_ITEM_PADDING_H.dp,
                    ),
            ) {
                // The pill is out of flow on the Web (`top: 4px` on the item); here it
                // sits 2dp above the padded content so its top lands 4dp below the item.
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = (MosaicDesign.NAV_INDICATOR_TOP - MosaicDesign.NAV_ITEM_PADDING_TOP).dp)
                        .width(MosaicDesign.NAV_INDICATOR_WIDTH.dp)
                        .height(MosaicDesign.NAV_INDICATOR_HEIGHT.dp)
                        .graphicsLayer {
                            alpha = indicator
                            scaleX = 0.8f + 0.2f * indicator
                            scaleY = 0.8f + 0.2f * indicator
                        }
                        .clip(MosaicShapes.pill)
                        .background(palette.primaryContainer, MosaicShapes.pill),
                )
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    // `.mb-bottom-nav-icon { margin-top: 5px; font-size: 24px }`
                    Box(Modifier.padding(top = MosaicDesign.NAV_ICON_TOP.dp)) {
                        MosaicSymbol(
                            mosaicIconName(item.attrs["icon"]),
                            MosaicDesign.NAV_ICON.dp,
                            if (active) palette.onPrimaryContainer else palette.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(MosaicDesign.NAV_ITEM_GAP.dp))
                    Text(
                        item.attrs["label"] ?: "",
                        style = mosaicTextStyle(
                            MosaicDesign.NAV_LABEL_SIZE,
                            MosaicDesign.BODY_TRACKING,
                            weight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) palette.onPrimaryContainer else palette.onSurfaceVariant,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// --- bars and bubbles ------------------------------------------------------------------

@Composable
internal fun MosaicToolbar(node: UiElement, content: @Composable () -> Unit) {
    val palette = LocalMosaicPalette.current
    CompositionLocalProvider(LocalInToolbar provides true) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = MosaicDesign.TOOLBAR_MIN.dp)
                .clip(MosaicShapes.group)
                .background(palette.surfaceContainer)
                .padding(horizontal = MosaicDesign.TOOLBAR_PADDING_H.dp, vertical = MosaicDesign.TOOLBAR_PADDING_V.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                node.attrs["title"] ?: textContent(node),
                style = mosaicTextStyle(
                    MosaicDesign.TOOLBAR_TITLE_SIZE,
                    MosaicDesign.TOOLBAR_TITLE_TRACKING,
                    weight = FontWeight.Bold,
                    color = palette.onSurface,
                ),
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = MosaicDesign.TOOLBAR_TITLE_OFFSET.dp),
            )
            content()
        }
    }
}
@Composable
internal fun MosaicChatBubble(node: UiElement, text: String) {
    val palette = LocalMosaicPalette.current
    val sent = node.attrs["side"] == "sent"
    val shape = MosaicShapes.corners(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomEnd = if (sent) 4.dp else 16.dp,
        bottomStart = if (sent) 16.dp else 4.dp,
    )
    // `max-width: min(78%, 520px)`
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val maxBubble = minOf(maxWidth * MosaicDesign.CHAT_FRACTION, MosaicDesign.CHAT_MAX.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = if (sent) Arrangement.End else Arrangement.Start,
        ) {
            Column(
                Modifier
                    .widthIn(max = maxBubble)
                    .clip(shape)
                    .background(if (sent) palette.primary else palette.primaryContainer, shape)
                    .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                node.attrs["author"]?.let {
                    Text(
                        it,
                        style = mosaicTextStyle(
                            12f,
                            MosaicDesign.BODY_TRACKING,
                            weight = FontWeight.Bold,
                            color = if (sent) palette.onPrimary.copy(alpha = 0.86f) else palette.primary,
                        ),
                    )
                }
                Text(
                    text,
                    style = mosaicTextStyle(
                        node.fontSize(MosaicDesign.BODY_SIZE),
                        MosaicDesign.BODY_TRACKING,
                        color = if (sent) palette.onPrimary else palette.onPrimaryContainer,
                    ),
                )
                node.attrs["time"]?.let {
                    Text(
                        it,
                        style = mosaicTextStyle(
                            11f,
                            MosaicDesign.BODY_TRACKING,
                            color = if (sent) palette.onPrimary.copy(alpha = 0.8f) else palette.onSurfaceVariant,
                        ),
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }
        }
    }
}

// --- floating actions ------------------------------------------------------------------

@Composable
internal fun MosaicFab(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val shape = MosaicShapes.corners(topStart = 16.dp, topEnd = 16.dp, bottomEnd = 16.dp, bottomStart = 16.dp)
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val labelBlur = LocalAlertLabelBlur.current
    Row(
        Modifier
            .mosaicShadow(MosaicElevation.HIGH, shape)
            .clip(shape)
            .background(pressedTone(interaction, palette.primaryContainer, palette.primaryTint), shape)
            .heightIn(min = MosaicDesign.FAB.dp)
            .then(if (text.isEmpty()) Modifier.width(MosaicDesign.FAB.dp) else Modifier.padding(horizontal = 22.dp))
            .pressScale(interaction, 0.96f)
            .onFocusChanged { focused = it.isFocused }
            .mosaicFocusRing(focused, shape, palette.primary)
            .mosaicClickable(interaction = interaction) { runtime.requestDispatch(node, "click") },
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelGroup(labelBlur, node, gap = 10.dp) {
            val icon = node.attrs["icon"]
            if (icon != null) {
                // `.mb-fab .mb-symbol { font-size: 24px }` and the 60dp pill centres it.
                MosaicSymbol(mosaicIconName(icon), 24.dp, palette.onPrimaryContainer)
            } else if (text.isEmpty()) {
                // A FAB without `icon` falls back to the renderer's 20px plus glyph.
                MosaicGlyphIcon(MosaicGlyph.PLUS, 20.dp, palette.onPrimaryContainer)
            }
            if (text.isNotEmpty()) {
                Text(
                    text,
                    style = mosaicTextStyle(
                        MosaicDesign.BODY_SIZE,
                        MosaicDesign.BODY_TRACKING,
                        weight = FontWeight.Bold,
                        color = palette.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun MosaicFabAction(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .heightIn(min = MosaicDesign.FAB_ACTION_MIN.dp)
            .mosaicShadow(MosaicElevation.MEDIUM, MosaicShapes.pill)
            .clip(MosaicShapes.pill)
            .background(pressedTone(interaction, palette.surface, palette.surfaceContainerHigh), MosaicShapes.pill)
            .mosaicClickable(interaction = interaction) { runtime.requestDispatch(node, "click") }
            .padding(horizontal = MosaicDesign.FAB_ACTION_PADDING_H.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        node.attrs["icon"]?.let {
            // `.mb-fab-action` inherits its 14px font: the symbol is 1em.
            MosaicSymbol(mosaicIconName(it), MosaicDesign.FAB_ACTION_ICON.dp, palette.onSurface)
        }
        Text(
            node.attrs["label"] ?: "",
            style = mosaicTextStyle(14f, MosaicDesign.BODY_TRACKING, weight = FontWeight.Medium, color = palette.onSurface),
        )
    }
}

// --- lists and accordions --------------------------------------------------------------

/**
 * One row of a connected list.
 *
 * The browser's `:hover` / `:active` fills become the pressed tone (there is no
 * pointer on a touch screen), the `:focus-visible` ring is drawn inside the row, and
 * in a sortable list the row carries the grab handle and the drag state
 * (`--mb-shadow-3` lift while it is being moved).
 */
@Composable
internal fun MosaicListRow(
    node: UiElement,
    runtime: MosaicRuntime,
    modifier: Modifier = Modifier,
    draggable: Boolean = false,
    dragging: Boolean = false,
    showHandle: Boolean = false,
    topDivider: Boolean = false,
    onNavigate: () -> Unit = {},
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    shouldIgnoreClick: () -> Boolean = { false },
    content: @Composable RowScope.() -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val background = if (dragging) {
        palette.surfaceContainerHigh
    } else {
        pressedTone(interaction, palette.surface, palette.surfaceContainerHigh)
    }
    val shape = MosaicShapes.group
    val labelBlur = LocalAlertLabelBlur.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = MosaicDesign.LIST_ROW_MIN.dp)
            .then(if (dragging) Modifier.mosaicShadow(MosaicElevation.HIGH, shape) else Modifier)
            .background(background)
            // `.mb-list-item + .mb-list-item { border-top: 1px solid … }` is inside the
            // row's 60px (border-box), so the separator takes 1dp of the row's height
            // instead of adding one between rows.
            .drawBehind {
                if (topDivider) {
                    drawRect(
                        palette.outlineVariant,
                        topLeft = Offset.Zero,
                        size = Size(size.width, 1.dp.toPx()),
                    )
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .mosaicFocusRing(focused, shape, palette.primaryTint)
            // The drag detector sits in front of the click so its long press still
            // sees the down event the click handler would otherwise consume; a drag
            // then consumes the movement and the click never fires.
            .then(
                if (!draggable) Modifier else Modifier.pointerInput(node) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDragStart()
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            onDrag(amount.y)
                        },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                    )
                },
            )
            .mosaicClickable(enabled = !node.disabled, interaction = interaction) {
                if (shouldIgnoreClick()) return@mosaicClickable
                onNavigate()
                runtime.requestDispatch(node, "click")
            }
            .padding(
                start = MosaicDesign.LIST_ROW_PADDING_H.dp,
                end = MosaicDesign.LIST_ROW_PADDING_H.dp,
                top = (MosaicDesign.LIST_ROW_PADDING_V + if (topDivider) 1f else 0f).dp,
                bottom = MosaicDesign.LIST_ROW_PADDING_V.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MosaicDesign.LIST_ROW_GAP.dp),
    ) {
        if (showHandle) {
            // `.mb-drag-handle`: the 0f8 'drag' symbol at 18px, muted and 70% opaque,
            // with a 2px right margin before the row gap.
            Box(Modifier.padding(end = MosaicDesign.DRAG_HANDLE_OFFSET.dp)) {
                MosaicSymbol("drag", MosaicDesign.DRAG_HANDLE.dp, palette.onSurfaceVariant, alpha = 0.7f)
            }
        }
        node.attrs["icon"]?.let {
            // `.mb-list-item .mb-symbol` inherits the 15px row font.
            MosaicSymbol(mosaicIconName(it), MosaicDesign.LIST_ICON.dp, palette.onSurfaceVariant)
        }
        LabelGroup(labelBlur, node) {
            content()
        }
    }
}

/** A standalone `list-item` (outside a list): the same row without the group surface. */
@Composable
internal fun MosaicListItem(
    node: UiElement,
    runtime: MosaicRuntime,
    onNavigate: () -> Unit = {},
    content: @Composable RowScope.() -> Unit,
) = MosaicListRow(node, runtime, onNavigate = onNavigate, content = content)

/**
 * A connected list, with `sortable="true"` reordering (Web `_initSortable()`).
 *
 * A long press picks a row up (replacing the browser's pointer drag, which would
 * fight the page scroll on a touch screen), the row follows the finger with the
 * stylesheet's lifted shadow, rows swap as their middle is passed, and letting go
 * writes the new order into the list's value as comma-separated row keys — the same
 * `handleChange` + `on-change` the Web renderer reports.
 *
 * [row] draws one row's label and children; the block owns the row chrome.
 */
@Composable
internal fun MosaicListBlock(
    node: UiElement,
    runtime: MosaicRuntime,
    onBounds: (UiElement, Rect) -> Unit,
    row: @Composable RowScope.(UiElement) -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val sortable = node.attrs["sortable"] == "true"
    var order by remember(node) { mutableStateOf(orderedListItems(node)) }
    val heights = remember(node) { mutableStateMapOf<UiElement, Float>() }
    var dragging by remember(node) { mutableStateOf<UiElement?>(null) }
    var dragOffset by remember(node) { mutableFloatStateOf(0f) }
    var justDragged by remember(node) { mutableStateOf(false) }
    var lastDragEnd by remember(node) { mutableLongStateOf(0L) }

    LaunchedEffect(node.value) { order = orderedListItems(node) }

    fun dragBy(dy: Float) {
        val item = dragging ?: return
        dragOffset += dy
        var index = order.indexOf(item)
        if (index < 0) return
        var next = order
        while (dragOffset > 0f && index < next.lastIndex) {
            val neighbour = next[index + 1]
            val height = heights[neighbour] ?: 60f
            if (dragOffset < height / 2f) break
            dragOffset -= height
            next = next.toMutableList().also {
                it.removeAt(index)
                it.add(index + 1, item)
            }
            index += 1
        }
        while (dragOffset < 0f && index > 0) {
            val neighbour = next[index - 1]
            val height = heights[neighbour] ?: 60f
            if (-dragOffset < height / 2f) break
            dragOffset += height
            next = next.toMutableList().also {
                it.removeAt(index)
                it.add(index - 1, item)
            }
            index -= 1
        }
        order = next
    }

    fun endDrag() {
        val moved = dragging
        dragging = null
        dragOffset = 0f
        if (!sortable || moved == null) return
        // The press that ended the drag must not also open the row.
        justDragged = true
        lastDragEnd = System.currentTimeMillis()
        val value = listOrderValue(order)
        if (node.value == value) return
        runtime.handleChange(node, value)
    }

    MosaicList(node) {
        order.forEachIndexed { index, item ->
            val isDragging = item === dragging
            MosaicListRow(
                node = item,
                runtime = runtime,
                topDivider = index > 0,
                modifier = Modifier
                    .zIndex(if (isDragging) 2f else 0f)
                    .graphicsLayer { translationY = if (isDragging) dragOffset else 0f }
                    .onGloballyPositioned {
                        heights[item] = it.size.height.toFloat()
                        onBounds(item, it.boundsInRoot())
                    },
                draggable = sortable,
                dragging = isDragging,
                showHandle = sortable,
                onDragStart = {
                    dragging = item
                    dragOffset = 0f
                },
                onDrag = { dragBy(it) },
                onDragEnd = { endDrag() },
                shouldIgnoreClick = {
                    val recent = justDragged && System.currentTimeMillis() - lastDragEnd < 320L
                    justDragged = false
                    recent
                },
            ) {
                row(item)
            }
        }
    }
}

@Composable
internal fun MosaicAccordion(node: UiElement, content: @Composable () -> Unit) {
    val palette = LocalMosaicPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .mosaicShadow(MosaicElevation.LOW, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.surface)
            .padding(paddingOf(node)),
    ) { content() }
}

@Composable
internal fun MosaicAccordionItem(
    node: UiElement,
    runtime: MosaicRuntime,
    content: @Composable () -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val open = node.visible
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val chevron by animateFloatAsState(if (open) 0f else -90f, tween(260, easing = MosaicMotion.EmphasizedIn), label = "chevron")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = MosaicDesign.ACCORDION_HEADER_MIN.dp)
                .background(pressedTone(interaction, Color.Transparent, palette.surfaceContainerHigh))
                .onFocusChanged { focused = it.isFocused }
                .mosaicFocusRing(focused, MosaicShapes.group, palette.primaryTint)
                .mosaicClickable(interaction = interaction) {
                    runtime.setVisibleFromUi(node, !open)
                    runtime.requestDispatch(node, "change")
                }
                .padding(horizontal = MosaicDesign.LIST_ROW_PADDING_H.dp, vertical = MosaicDesign.LIST_ROW_PADDING_V.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                node.attrs["title"] ?: "",
                style = mosaicTextStyle(
                    MosaicDesign.LIST_LABEL_SIZE,
                    MosaicDesign.BODY_TRACKING,
                    weight = FontWeight.Bold,
                    color = palette.onSurface,
                ),
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.graphicsLayer { rotationZ = chevron }) {
                MosaicGlyphIcon(MosaicGlyph.CHEVRON_DOWN, 20.dp, palette.onSurfaceVariant)
            }
        }
        Collapsible(visible = open) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(MosaicDesign.SCROLL_GAP.dp),
            ) { content() }
        }
    }
}
// --- overlays: drawer, sheet, dialog, toasts --------------------------------------------

/** Where an alert grows from: the pressed control's rectangle, in root pixels. */
data class AlertOrigin(val rect: Rect, val radius: Float)

@Composable
internal fun MosaicSidebarOverlay(
    node: UiElement,
    content: @Composable () -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val open = node.visible
    var mounted by remember { mutableStateOf(open) }
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        if (open) mounted = true
        progress.animateTo(
            if (open) 1f else 0f,
            tween(if (open) 320 else 300, easing = if (open) MosaicMotion.EmphasizedIn else MosaicMotion.Close),
        )
        if (!open) mounted = false
    }
    if (!mounted) return
    val fraction = progress.value
    val panelShape = MosaicShapes.corners(topEnd = 20.dp, bottomEnd = 20.dp)
    // `width: min(320px, 86vw)`
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelWidth = minOf(maxWidth * MosaicDesign.SIDEBAR_FRACTION, MosaicDesign.SIDEBAR_MAX.dp)
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.scrim.copy(alpha = MosaicMotion.SHEET_SCRIM_ALPHA * fraction))
                .mosaicClickable { },
        )
        Box(
            Modifier
                .fillMaxHeight()
                .width(panelWidth)
                .graphicsLayer { translationX = -size.width * (1f - fraction) }
                .mosaicShadow(MosaicElevation.OVERLAY, panelShape)
                .clip(panelShape)
                .background(palette.surface)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 24.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacingOf(node, 8f))) { content() }
        }
    }
}

@Composable
internal fun MosaicBottomSheetOverlay(
    node: UiElement,
    content: @Composable () -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val open = node.visible
    var mounted by remember { mutableStateOf(open) }
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        if (open) mounted = true
        progress.animateTo(
            if (open) 1f else 0f,
            tween(if (open) 340 else 280, easing = if (open) MosaicMotion.EmphasizedIn else MosaicMotion.Close),
        )
        if (!open) mounted = false
    }
    if (!mounted) return
    val fraction = progress.value
    val shape = MosaicShapes.corners(topStart = 24.dp, topEnd = 24.dp)
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val maxPanel = maxHeight * MosaicDesign.SHEET_MAX_FRACTION
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.scrim.copy(alpha = MosaicMotion.SHEET_SCRIM_ALPHA * fraction))
                .mosaicClickable { },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .heightIn(max = maxPanel)
                .graphicsLayer { translationY = size.height * (1f - fraction) }
                .mosaicShadow(MosaicElevation.OVERLAY, shape)
                .clip(shape)
                .background(palette.surface)
                .verticalScroll(rememberScrollState())
                .padding(
                    start = MosaicDesign.SHEET_PADDING_H.dp,
                    end = MosaicDesign.SHEET_PADDING_H.dp,
                    top = MosaicDesign.SHEET_PADDING_TOP.dp,
                    bottom = MosaicDesign.SHEET_PADDING_BOTTOM.dp,
                ),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp, bottom = 12.dp)
                    .width(MosaicDesign.SHEET_HANDLE_WIDTH.dp)
                    .height(MosaicDesign.SHEET_HANDLE_HEIGHT.dp)
                    .clip(MosaicShapes.pill)
                    .background(palette.outlineVariant),
            )
            node.attrs["title"]?.let {
                Text(
                    it,
                    style = mosaicTextStyle(
                        MosaicDesign.SHEET_TITLE_SIZE,
                        MosaicDesign.SHEET_TITLE_TRACKING,
                        weight = FontWeight.Bold,
                        color = palette.onSurface,
                    ),
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(spacingOf(node, 12f))) { content() }
        }
    }
}

/**
 * The in-app alert of `UI.alert` (Web `_showNextDialog()` / `_alertEnter()`).
 *
 * With a smooth transition the dialog grows out of the control that asked for it:
 * it starts at that control's rectangle (uniform scale on the long side, cropped to
 * the rectangle, the squircle outline of the control's radius) and expands to its
 * own size over 420ms `cubic-bezier(0.65, 0.29, 0.01, 1)`, while its title, message
 * and actions come out of a 6px blur and the scrim fades in over the same timeline.
 * Closing replays it backwards with `cubic-bezier(1, 0, .52, .94)`.
 *
 * Without an origin (an alert raised by code rather than by a press) it uses the
 * browser's small slide-in instead.
 */
@Composable
internal fun MosaicDialog(
    title: String,
    message: String,
    origin: AlertOrigin?,
    onProgress: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalMosaicPalette.current
    val progress = remember { Animatable(0f) }
    val density = LocalDensity.current
    var dialogBounds by remember { mutableStateOf(Rect.Zero) }
    var closing by remember { mutableStateOf(false) }
    val geometry = remember(origin, dialogBounds) {
        if (origin == null || dialogBounds.width <= 0f) null else MosaicMotion.dialogGeometry(origin.rect, dialogBounds, origin.radius)
    }

    LaunchedEffect(origin) {
        val duration = if (geometry != null) MosaicMotion.TRANSFORM else MosaicMotion.CONTROL + 60
        val easing = if (geometry != null) MosaicMotion.Transition else MosaicMotion.EmphasizedIn
        progress.animateTo(1f, tween(duration, easing = easing)) { onProgress(value) }
    }

    fun close() {
        if (closing) return
        closing = true
    }

    LaunchedEffect(closing) {
        if (!closing) return@LaunchedEffect
        val duration = if (geometry != null) MosaicMotion.TRANSFORM else MosaicMotion.STANDARD
        val easing = if (geometry != null) MosaicMotion.Close else MosaicMotion.Close
        progress.animateTo(0f, tween(duration, easing = easing)) { onProgress(value) }
        onDismiss()
    }

    val fraction = progress.value
    val scrimAlpha = if (geometry != null) {
        MosaicMotion.DIALOG_SCRIM_ALPHA * fraction
    } else {
        MosaicMotion.DIALOG_SCRIM_ALPHA * min(1f, fraction * 3f)
    }
    val contentBlur = if (geometry != null) 6f * (1f - fraction) else 0f
    val slide = if (geometry == null) 28f * (1f - fraction) else 0f
    val entryScale = if (geometry == null) 0.98f + 0.02f * fraction else 1f

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.scrim.copy(alpha = scrimAlpha))
            .mosaicClickable(onClick = ::close),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(20.dp)
                .widthIn(min = MosaicDesign.DIALOG_MIN.dp, max = MosaicDesign.DIALOG_MAX.dp)
                .onGloballyPositioned { dialogBounds = it.boundsInRoot() }
                .mosaicClipTransform(
                    dx = geometry?.let { MosaicMotion.lerp(it.dx, 0f, fraction) } ?: 0f,
                    dy = geometry?.let { MosaicMotion.lerp(it.dy, 0f, fraction) } ?: with(density) { slide.dp.toPx() },
                    scale = geometry?.let { MosaicMotion.lerp(it.scale, 1f, fraction) } ?: entryScale,
                    insets = geometry?.let { CropInsets.lerp(it.insets, CropInsets.NONE, fraction) } ?: CropInsets.NONE,
                    radius = geometry?.let { MosaicMotion.lerp(it.radius, 0f, fraction) } ?: 0f,
                )
                .mosaicShadow(MosaicElevation.OVERLAY, MosaicShapes.dialog)
                .clip(MosaicShapes.dialog)
                .background(palette.surface)
                .mosaicClickable { }
                .padding(MosaicDesign.DIALOG_PADDING.dp),
        ) {
            Column(
                Modifier
                    .graphicsLayer { alpha = if (geometry != null) 0.2f + 0.8f * fraction else fraction }
                    .mosaicBlur(contentBlur.dp, enabled = contentBlur > 0.05f),
            ) {
                Text(
                    title,
                    style = mosaicTextStyle(
                        MosaicDesign.DIALOG_TITLE_SIZE,
                        MosaicDesign.BODY_TRACKING,
                        MosaicDesign.DIALOG_TITLE_LINE_HEIGHT,
                        FontWeight.Bold,
                        palette.onSurface,
                    ),
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Text(
                    message,
                    style = mosaicTextStyle(
                        MosaicDesign.BODY_SIZE,
                        MosaicDesign.BODY_TRACKING,
                        MosaicDesign.BODY_LINE_HEIGHT,
                        FontWeight.Normal,
                        palette.onSurfaceVariant,
                    ),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = MosaicDesign.DIALOG_ACTIONS_TOP.dp),
                    horizontalArrangement = Arrangement.spacedBy(MosaicDesign.DIALOG_ACTIONS_GAP.dp, Alignment.End),
                ) {
                    // The Web dialog moves focus to OK when it opens (`ok.focus()`), so
                    // its focus-visible ring shows for as long as the alert is up.
                    MosaicTextButton("OK", onClick = ::close, showFocusRing = true)
                }
            }
        }
    }
}

@Composable
internal fun MosaicTextButton(label: String, onClick: () -> Unit, showFocusRing: Boolean = false) {
    val palette = LocalMosaicPalette.current
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .heightIn(min = 44.dp)
            // `.mb-dialog-button:focus-visible { outline: 3px …; outline-offset: 2px }`
            // sits outside the pill, so it is applied before the clip.
            .mosaicOuterFocusRing(focused || showFocusRing, MosaicShapes.pill, palette.primaryTint)
            .clip(MosaicShapes.pill)
            .background(pressedTone(interaction, Color.Transparent, palette.primaryContainer))
            .onFocusChanged { focused = it.isFocused }
            .mosaicClickable(interaction = interaction, onClick = onClick)
            .padding(
                horizontal = MosaicDesign.DIALOG_BUTTON_PADDING_H.dp,
                vertical = MosaicDesign.DIALOG_BUTTON_PADDING_V.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = mosaicTextStyle(
                MosaicDesign.BODY_SIZE,
                MosaicDesign.BUTTON_TRACKING,
                MosaicDesign.BODY_LINE_HEIGHT,
                FontWeight.Bold,
                palette.primary,
            ),
        )
    }
}

/**
 * A snackbar that grows and de-blurs in, then shrinks and blurs away
 * (Web `showToast()` / `_dismissToast()`): scale 0.9 → 1 with a 10px rise and an
 * 8px blur over 300ms, 3.6s on screen, then scale 0.94 with a 6px drop and a 6px
 * blur over 280ms on the closing curve.
 */
@Composable
internal fun MosaicToast(message: String, actionLabel: String?, onAction: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalMosaicPalette.current
    val enter = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }
    var dismissed by remember { mutableStateOf(false) }

    fun dismiss() {
        if (dismissed) return
        dismissed = true
        onDismiss()
    }

    LaunchedEffect(Unit) {
        enter.animateTo(1f, tween(MosaicMotion.TOAST + 80, easing = MosaicMotion.EmphasizedIn))
        kotlinx.coroutines.delay(3600)
        exit.animateTo(1f, tween(MosaicMotion.STANDARD, easing = MosaicMotion.Close))
        dismiss()
    }

    val shown = enter.value
    val leaving = exit.value
    val scale = if (leaving > 0f) MosaicMotion.lerp(1f, 0.94f, leaving) else MosaicMotion.lerp(0.9f, 1f, shown)
    val rise = if (leaving > 0f) MosaicMotion.lerp(0f, 6f, leaving) else MosaicMotion.lerp(10f, 0f, shown)
    val blurRadius = if (leaving > 0f) MosaicMotion.lerp(0f, 6f, leaving) else MosaicMotion.lerp(8f, 0f, shown)
    val actionInteraction = remember { MutableInteractionSource() }

    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .graphicsLayer {
                alpha = if (leaving > 0f) 1f - leaving else shown
                scaleX = scale
                scaleY = scale
                translationY = rise * density
            }
            .mosaicBlur(blurRadius.dp, enabled = blurRadius > 0.05f)
            .mosaicShadow(MosaicElevation.OVERLAY, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.inverseSurface, MosaicShapes.group)
            .heightIn(min = MosaicDesign.TOAST_MIN.dp)
            .padding(start = MosaicDesign.TOAST_PADDING_START.dp, end = MosaicDesign.TOAST_PADDING_END.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            message,
            style = mosaicTextStyle(
                MosaicDesign.TOAST_TEXT_SIZE,
                MosaicDesign.BODY_TRACKING,
                MosaicDesign.TOAST_LINE_HEIGHT,
                FontWeight.Normal,
                Color.White,
            ),
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (actionLabel != null) {
            Row(
                Modifier
                    .clip(MosaicShapes.pill)
                    .background(pressedTone(actionInteraction, Color.Transparent, Color.White.copy(alpha = 0.1f)))
                    .mosaicClickable(interaction = actionInteraction, onClick = onAction)
                    .padding(
                        horizontal = MosaicDesign.TOAST_ACTION_PADDING_H.dp,
                        vertical = MosaicDesign.TOAST_ACTION_PADDING_V.dp,
                    ),
            ) {
                Text(
                    actionLabel,
                    style = mosaicTextStyle(
                        MosaicDesign.BODY_SIZE,
                        MosaicDesign.BODY_TRACKING,
                        weight = FontWeight.Bold,
                        color = palette.primaryTint,
                    ),
                )
            }
        }
    }
}

/** The instant error toast: no animation, one short line, error colour. */
@Composable
internal fun MosaicErrorToast(describe: String, onDismiss: () -> Unit) {
    val palette = LocalMosaicPalette.current
    LaunchedEffect(describe) {
        kotlinx.coroutines.delay(8000)
        onDismiss()
    }
    val summary = describe.lineSequence().firstOrNull()?.trim().orEmpty()
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .mosaicShadow(MosaicElevation.HIGH, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.error, MosaicShapes.group)
            .heightIn(min = 46.dp)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            summary.take(60),
            style = mosaicTextStyle(14f, MosaicDesign.BODY_TRACKING, 1.4f, FontWeight.Bold, palette.onError),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
