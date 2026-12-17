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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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

/** Icon names of the UI language mapped onto Material Icons (the Web set is 0f8's). */
internal fun mosaicIcon(name: String?): ImageVector = when (name) {
    "add", "max" -> Icons.Filled.Add
    "remove", "min" -> Icons.Filled.Remove
    "back" -> Icons.AutoMirrored.Filled.ArrowBack
    "search" -> Icons.Filled.Search
    "settings" -> Icons.Filled.Settings
    "star", "favorite" -> Icons.Filled.Star
    "favorite_border" -> Icons.Filled.Favorite
    "send" -> Icons.AutoMirrored.Outlined.Send
    "folder" -> Icons.Filled.Folder
    "person" -> Icons.Filled.Person
    "battery_3", "battery_4", "battery_5" -> Icons.Filled.BatteryFull
    "battery_alert" -> Icons.Filled.BatteryAlert
    "delete", "delete_forever" -> Icons.Filled.Delete
    "download" -> Icons.Filled.Download
    "upload" -> Icons.Filled.Upload
    "done" -> Icons.Filled.Check
    "close" -> Icons.Filled.Close
    "menu" -> Icons.Filled.Menu
    "more", "dropdown" -> Icons.Filled.ArrowDropDown
    "down" -> Icons.Filled.KeyboardArrowDown
    "up" -> Icons.Filled.KeyboardArrowUp
    "home", "home_classic" -> Icons.Filled.Home
    "info" -> Icons.Filled.Info
    "lock" -> Icons.Filled.Lock
    "refresh" -> Icons.Filled.Refresh
    "play" -> Icons.Filled.PlayArrow
    "copy" -> Icons.Filled.ContentCopy
    "paste" -> Icons.Filled.ContentPaste
    "flag" -> Icons.Filled.Flag
    "build" -> Icons.Filled.Build
    else -> Icons.Outlined.Circle
}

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

/** Shadow levels of the stylesheet (`--mb-shadow-1` … `--mb-shadow-4`), in dp. */
fun Modifier.mosaicShadow(level: Int, shape: Shape): Modifier =
    when (level) {
        1 -> shadow(1.dp, shape, clip = false)
        2 -> shadow(2.dp, shape, clip = false)
        3 -> shadow(9.dp, shape, clip = false)
        4 -> shadow(18.dp, shape, clip = false)
        else -> this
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
            .mosaicShadow(1, MosaicShapes.card)
            .background(palette.surface, MosaicShapes.card)
            .padding(paddingOf(node, 20f)),
        verticalArrangement = Arrangement.spacedBy(spacingOf(node, 12f)),
        content = content,
    )
}

@Composable
internal fun MosaicList(node: UiElement, content: @Composable () -> Unit) {
    val palette = LocalMosaicPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .mosaicShadow(1, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.surface)
            .padding(paddingOf(node)),
    ) { content() }
}

// --- actions ---------------------------------------------------------------------------

@Composable
internal fun MosaicButton(
    node: UiElement,
    runtime: MosaicRuntime,
    onNavigate: () -> Unit,
    text: String,
) {
    val palette = LocalMosaicPalette.current
    val variant = node.attrs["variant"] ?: "filled"
    val size = node.attrs["size"] ?: "m"
    val minHeight = when (size) {
        "xs" -> 32.dp
        "s" -> 40.dp
        "l" -> 56.dp
        "xl" -> 64.dp
        else -> 48.dp
    }
    val horizontal = when (size) {
        "xs" -> 12.dp
        "s" -> 16.dp
        "l" -> 28.dp
        "xl" -> 32.dp
        else -> 24.dp
    }
    val fontSize = when (size) {
        "xs" -> 12f
        "s" -> 13f
        "l" -> 16f
        "xl" -> 18f
        else -> 15f
    }
    val iconOnly = text.isEmpty() && node.attrs["icon"] != null

    val background: Color = when {
        node.selected && variant == "filled" -> palette.primaryActive
        node.selected -> palette.primaryContainer
        variant == "tonal" -> palette.primaryContainer
        variant == "outlined" || variant == "text" -> Color.Transparent
        variant == "elevated" -> palette.surface
        else -> palette.primary
    }
    val contentColor: Color = when {
        node.selected && variant == "filled" -> palette.onPrimary
        node.selected -> palette.onPrimaryContainer
        variant == "tonal" -> palette.onPrimaryContainer
        variant == "outlined" || variant == "text" || variant == "elevated" -> palette.primary
        else -> palette.onPrimary
    }
    val shape = MosaicShapes.pill
    val interaction = remember { MutableInteractionSource() }

    Row(
        Modifier
            .then(
                when (variant) {
                    "filled" -> Modifier.mosaicShadow(1, shape)
                    "elevated" -> Modifier.mosaicShadow(2, shape)
                    else -> Modifier
                },
            )
            .then(if (variant == "outlined") Modifier.border(1.dp, palette.outline, shape) else Modifier)
            .clip(shape)
            .background(background, shape)
            .heightIn(min = minHeight)
            .then(if (iconOnly) Modifier.width(minHeight) else Modifier)
            .pressScale(interaction)
            .mosaicClickable(enabled = !node.disabled, role = Role.Button, interaction = interaction) {
                onNavigate()
                runtime.requestDispatch(node, "click")
            }
            .padding(horizontal = if (iconOnly) 0.dp else if (variant == "text") 16.dp else horizontal)
            .graphicsLayer { alpha = if (node.disabled) 0.38f else 1f },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        node.attrs["icon"]?.let {
            Icon(mosaicIcon(it), contentDescription = null, tint = contentColor, modifier = Modifier.size((fontSize + 3f).dp))
        }
        if (text.isNotEmpty()) {
            Text(text, fontSize = fontSize.sp, fontWeight = FontWeight.SemiBold, color = contentColor, maxLines = 1)
        }
        node.attrs["icon-end"]?.let {
            Icon(mosaicIcon(it), contentDescription = null, tint = contentColor, modifier = Modifier.size((fontSize + 3f).dp))
        }
    }
}

@Composable
internal fun MosaicChip(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val shape = MosaicShapes.pill
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .then(if (node.selected) Modifier else Modifier.border(1.dp, palette.outlineVariant, shape))
            .clip(shape)
            .background(if (node.selected) palette.primaryContainer else palette.surface, shape)
            .mosaicClickable(enabled = !node.disabled, role = Role.Button) { runtime.requestDispatch(node, "click") }
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        node.attrs["icon"]?.let {
            Icon(
                mosaicIcon(it),
                contentDescription = null,
                tint = if (node.selected) palette.onPrimaryContainer else palette.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text,
            fontSize = node.fontSize(14f).sp,
            fontWeight = FontWeight.Medium,
            color = if (node.selected) palette.onPrimaryContainer else palette.onSurface,
            maxLines = 1,
        )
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
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Bold,
            color = palette.onSecondaryContainer,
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
    Column(
        Modifier
            .fillMaxWidth()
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
            .padding(horizontal = 14.dp, vertical = if (singleLine) 14.dp else 12.dp),
    ) {
        BasicTextField(
            value = local,
            onValueChange = {
                local = it
                runtime.handleInput(node, it)
            },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else (node.attrs["rows"]?.toIntOrNull() ?: 3),
            textStyle = TextStyle(fontSize = node.fontSize(15f).sp, color = palette.onSurface),
            cursorBrush = SolidColor(palette.primary),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 24.dp else 72.dp)
                .onFocusChanged { focused = it.isFocused },
            decorationBox = { inner ->
                Box {
                    if (local.isEmpty()) {
                        node.attrs["placeholder"]?.let {
                            Text(it, fontSize = node.fontSize(15f).sp, color = palette.onSurfaceVariant)
                        }
                    }
                    inner()
                }
            },
        )
    }
}

@Composable
internal fun MosaicSelect(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    val options = node.childElements.filter { it.tag == "option" }
    val current = node.value as? String ?: ""
    val selected = options.firstOrNull { it.attrs["value"] == current } ?: options.firstOrNull()
    var expanded by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val shape = MosaicShapes.fieldTop
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(MosaicMotion.MENU, easing = MosaicMotion.EmphasizedIn),
        label = "chevron",
    )

    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .onSizeChanged { widthPx = it.width }
                .clip(shape)
                .background(if (expanded) palette.surfaceContainer else palette.surfaceContainerHigh, shape)
                .drawBehind {
                    val thickness = 1.dp.toPx()
                    drawRect(
                        color = if (expanded) palette.primary else palette.outline,
                        topLeft = Offset(0f, size.height - thickness),
                        size = Size(size.width, thickness),
                    )
                }
                .mosaicClickable(role = Role.DropdownList) { expanded = !expanded }
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = selected?.let { textContent(it) } ?: "",
                fontSize = node.fontSize(15f).sp,
                color = palette.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = palette.onSurfaceVariant,
                modifier = Modifier.graphicsLayer { rotationZ = chevron },
            )
        }
        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                offset = IntOffset(0, with(density) { 52.dp.roundToPx() }),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    Modifier
                        .width(with(density) { widthPx.toDp() })
                        .widthIn(min = 210.dp)
                        .heightIn(max = 360.dp)
                        .mosaicShadow(4, MosaicShapes.menu)
                        .clip(MosaicShapes.menu)
                        .background(palette.surface)
                        .verticalScroll(rememberScrollState()),
                ) {
                    options.forEach { option ->
                        val isSelected = option.attrs["value"] == current
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .mosaicClickable {
                                    expanded = false
                                    runtime.handleChange(node, option.attrs["value"] ?: "")
                                    runtime.requestDispatch(node, "change")
                                    runtime.requestDispatch(option, "click")
                                }
                                .padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                textContent(option),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                color = palette.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier.graphicsLayer {
                                    alpha = if (isSelected) 1f else 0f
                                    scaleX = if (isSelected) 1f else 0.6f
                                    scaleY = if (isSelected) 1f else 0.6f
                                },
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

// --- controls --------------------------------------------------------------------------

private fun checkMarkPath(): Path = Path().apply {
    moveTo(2f, 7.6f)
    lineTo(6.4f, 12f)
    lineTo(14f, 3.4f)
}

@Composable
internal fun MosaicCheckbox(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val checked = node.value == true
    val shape = MosaicShapes.corners(topStart = 6.dp, topEnd = 6.dp, bottomEnd = 6.dp, bottomStart = 6.dp)
    val mark = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(checked) {
        mark.animateTo(if (checked) 1f else 0f, tween(MosaicMotion.CHECK, easing = MosaicMotion.EmphasizedIn))
    }
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .mosaicClickable(enabled = !node.disabled, role = Role.Checkbox) { runtime.handleChange(node, !checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(shape)
                .background(if (checked) palette.primary else Color.Transparent)
                .border(2.dp, if (checked) palette.primary else palette.outline, shape),
            contentAlignment = Alignment.Center,
        ) {
            val path = remember { checkMarkPath() }
            val measure = remember { PathMeasure() }
            Canvas(Modifier.size(16.dp)) {
                if (mark.value <= 0f) return@Canvas
                measure.setPath(path, false)
                val drawn = Path()
                measure.getSegment(0f, measure.length * mark.value, drawn, true)
                drawPath(drawn, color = palette.onPrimary, style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        if (text.isNotEmpty()) {
            Text(text, fontSize = node.fontSize(15f).sp, color = palette.onSurface)
        }
    }
}

@Composable
internal fun MosaicSwitch(node: UiElement, runtime: MosaicRuntime, text: String) {
    val palette = LocalMosaicPalette.current
    val checked = node.value == true
    val thumbShift by animateFloatAsState(if (checked) 18f else 0f, tween(220, easing = MosaicMotion.EmphasizedIn), label = "thumb")
    val handleSize by animateFloatAsState(if (checked) 24f else 22f, tween(200, easing = MosaicMotion.EmphasizedIn), label = "handle")
    val density = LocalDensity.current
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .mosaicClickable(enabled = !node.disabled, role = Role.Switch) { runtime.handleChange(node, !checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(52.dp)
                .height(32.dp)
                .clip(MosaicShapes.pill)
                .background(if (checked) palette.primary else palette.surface)
                .border(2.dp, if (checked) palette.primary else palette.outline, MosaicShapes.pill)
                .padding(3.dp),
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
            Text(text, fontSize = node.fontSize(15f).sp, color = palette.onSurface)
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
                    .heightIn(min = 40.dp)
                    .mosaicClickable(role = Role.RadioButton) {
                        runtime.handleChange(node, value)
                        runtime.requestDispatch(node, "change")
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                            .size(11.dp)
                            .graphicsLayer {
                                scaleX = dot
                                scaleY = dot
                            }
                            .clip(MosaicShapes.pill)
                            .background(palette.primary),
                    )
                }
                Text(textContent(radio), fontSize = radio.fontSize(15f).sp, color = palette.onSurface)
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
    val positions = remember(node) { mutableStateMapOf<Int, Pair<Float, Float>>() }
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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { tabIndex, tab ->
                val active = tab.attrs["value"] == selected
                Row(
                    Modifier
                        .onGloballyPositioned { coordinates ->
                            positions[tabIndex] = coordinates.positionInParent().x to coordinates.size.width.toFloat()
                        }
                        .heightIn(min = 48.dp)
                        .mosaicClickable {
                            runtime.handleChange(node, tab.attrs["value"] ?: "")
                            runtime.requestDispatch(node, "change")
                            runtime.requestDispatch(tab, "click")
                        }
                        .padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tab.attrs["icon"]?.let {
                        Icon(
                            mosaicIcon(it),
                            contentDescription = null,
                            tint = if (active) palette.primary else palette.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        labelOf(tab, runtime),
                        fontSize = tab.fontSize(15f).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (active) palette.primary else palette.onSurfaceVariant,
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
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = item.attrs["value"] == current
            val indicator by animateFloatAsState(if (active) 1f else 0f, tween(MosaicMotion.CONTROL, easing = MosaicMotion.EmphasizedIn), label = "nav")
            Column(
                Modifier
                    .mosaicClickable {
                        runtime.handleChange(node, item.attrs["value"] ?: "")
                        runtime.requestDispatch(node, "change")
                        runtime.requestDispatch(item, "click")
                    }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.width(56.dp).height(30.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = indicator
                                scaleX = 0.8f + 0.2f * indicator
                                scaleY = 0.8f + 0.2f * indicator
                            }
                            .clip(MosaicShapes.pill)
                            .background(palette.primaryContainer, MosaicShapes.pill),
                    )
                    Icon(
                        mosaicIcon(item.attrs["icon"]),
                        contentDescription = null,
                        tint = if (active) palette.onPrimaryContainer else palette.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Text(
                    item.attrs["label"] ?: "",
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) palette.onPrimaryContainer else palette.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

// --- bars and bubbles ------------------------------------------------------------------

@Composable
internal fun MosaicToolbar(node: UiElement, content: @Composable () -> Unit) {
    val palette = LocalMosaicPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MosaicShapes.group)
            .background(palette.surfaceContainer)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            node.attrs["title"] ?: textContent(node),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.onSurface,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(start = 6.dp),
        )
        content()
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
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (sent) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.78f)
                .clip(shape)
                .background(if (sent) palette.primary else palette.primaryContainer, shape)
                .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            node.attrs["author"]?.let {
                Text(
                    it,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (sent) palette.onPrimary.copy(alpha = 0.86f) else palette.primary,
                )
            }
            Text(
                text,
                fontSize = node.fontSize(15f).sp,
                color = if (sent) palette.onPrimary else palette.onPrimaryContainer,
            )
            node.attrs["time"]?.let {
                Text(
                    it,
                    fontSize = 11.sp,
                    color = if (sent) palette.onPrimary.copy(alpha = 0.8f) else palette.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.End),
                )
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
    Row(
        Modifier
            .mosaicShadow(3, shape)
            .clip(shape)
            .background(palette.primaryContainer, shape)
            .heightIn(min = 60.dp)
            .then(if (text.isEmpty()) Modifier.width(60.dp) else Modifier.padding(horizontal = 22.dp))
            .pressScale(interaction, 0.96f)
            .mosaicClickable(interaction = interaction) { runtime.requestDispatch(node, "click") },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        node.attrs["icon"]?.let {
            Icon(mosaicIcon(it), contentDescription = null, tint = palette.onPrimaryContainer, modifier = Modifier.size(24.dp))
        }
        if (text.isNotEmpty()) {
            Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.onPrimaryContainer)
        }
    }
}

@Composable
internal fun MosaicFabAction(node: UiElement, runtime: MosaicRuntime) {
    val palette = LocalMosaicPalette.current
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .mosaicShadow(2, MosaicShapes.pill)
            .clip(MosaicShapes.pill)
            .background(palette.surface, MosaicShapes.pill)
            .mosaicClickable { runtime.requestDispatch(node, "click") }
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        node.attrs["icon"]?.let {
            Icon(mosaicIcon(it), contentDescription = null, tint = palette.onSurface, modifier = Modifier.size(18.dp))
        }
        Text(node.attrs["label"] ?: "", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = palette.onSurface)
    }
}

// --- lists and accordions --------------------------------------------------------------

@Composable
internal fun MosaicListItem(
    node: UiElement,
    runtime: MosaicRuntime,
    onNavigate: () -> Unit = {},
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val palette = LocalMosaicPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .mosaicClickable(enabled = !node.disabled) {
                onNavigate()
                runtime.requestDispatch(node, "click")
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        node.attrs["icon"]?.let {
            Icon(mosaicIcon(it), contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
        content()
        node.attrs["value"]?.let {
            Text(it, fontSize = 14.sp, color = palette.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
internal fun MosaicAccordion(node: UiElement, content: @Composable () -> Unit) {    val palette = LocalMosaicPalette.current
    Column(
        Modifier
            .fillMaxWidth()
            .mosaicShadow(1, MosaicShapes.group)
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
    val chevron by animateFloatAsState(if (open) 0f else -90f, tween(260, easing = MosaicMotion.EmphasizedIn), label = "chevron")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .mosaicClickable {
                    runtime.setVisibleFromUi(node, !open)
                    runtime.requestDispatch(node, "change")
                }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                node.attrs["title"] ?: "",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.onSurface,
                modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                tint = palette.onSurfaceVariant,
                modifier = Modifier.graphicsLayer { rotationZ = chevron },
            )
        }
        Collapsible(visible = open) {
            Column(
                Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) { content() }
        }
    }
}

// --- overlays: drawer, sheet, dialog, toasts --------------------------------------------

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
            tween(320, easing = if (open) MosaicMotion.EmphasizedIn else MosaicMotion.Close),
        )
        if (!open) mounted = false
    }
    if (!mounted) return
    val fraction = progress.value
    val panelShape = MosaicShapes.corners(topEnd = 20.dp, bottomEnd = 20.dp)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(palette.scrim.copy(alpha = MosaicMotion.SHEET_SCRIM_ALPHA * fraction))
                .mosaicClickable { },
        )
        Box(
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(0.86f)
                .widthIn(max = 320.dp)
                .graphicsLayer { translationX = -size.width * (1f - fraction) }
                .mosaicShadow(4, panelShape)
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
            tween(340, easing = if (open) MosaicMotion.EmphasizedIn else MosaicMotion.Close),
        )
        if (!open) mounted = false
    }
    if (!mounted) return
    val fraction = progress.value
    val shape = MosaicShapes.corners(topStart = 24.dp, topEnd = 24.dp)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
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
                .heightIn(max = 560.dp)
                .graphicsLayer { translationY = size.height * (1f - fraction) }
                .mosaicShadow(4, shape)
                .clip(shape)
                .background(palette.surface)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp, bottom = 12.dp)
                    .width(32.dp)
                    .height(4.dp)
                    .clip(MosaicShapes.pill)
                    .background(palette.outlineVariant),
            )
            node.attrs["title"]?.let {
                Text(
                    it,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.onSurface,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(spacingOf(node, 12f))) { content() }
        }
    }
}

@Composable
internal fun MosaicDialog(message: String, onDismiss: () -> Unit) {
    val palette = LocalMosaicPalette.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(MosaicMotion.STANDARD, easing = MosaicMotion.Standard)) }
    val fraction = progress.value
    Box(
        Modifier
            .fillMaxSize()
            .background(palette.scrim.copy(alpha = MosaicMotion.DIALOG_SCRIM_ALPHA * fraction))
            .mosaicClickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(20.dp)
                .widthIn(min = 280.dp, max = 420.dp)
                .graphicsLayer {
                    alpha = fraction
                    scaleX = 0.92f + 0.08f * fraction
                    scaleY = 0.92f + 0.08f * fraction
                }
                .mosaicShadow(4, MosaicShapes.dialog)
                .clip(MosaicShapes.dialog)
                .background(palette.surface)
                .mosaicClickable { }
                .padding(26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(message, fontSize = 15.sp, color = palette.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                MosaicTextButton("OK", onClick = onDismiss)
            }
        }
    }
}

@Composable
internal fun MosaicTextButton(label: String, onClick: () -> Unit) {
    val palette = LocalMosaicPalette.current
    Row(
        Modifier
            .heightIn(min = 44.dp)
            .clip(MosaicShapes.pill)
            .mosaicClickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = palette.primary)
    }
}

@Composable
internal fun MosaicToast(message: String, actionLabel: String?, onAction: () -> Unit, onDismiss: () -> Unit) {
    val palette = LocalMosaicPalette.current
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(MosaicMotion.TOAST, easing = MosaicMotion.Standard))
        kotlinx.coroutines.delay(3600)
        onDismiss()
    }
    val fraction = progress.value
    Row(
        Modifier
            .padding(horizontal = 16.dp)
            .mosaicShadow(4, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.inverseSurface, MosaicShapes.group)
            .graphicsLayer {
                alpha = fraction
                scaleX = 0.92f + 0.08f * fraction
                scaleY = 0.92f + 0.08f * fraction
            }
            .heightIn(min = 52.dp)
            .padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            message,
            fontSize = 14.sp,
            color = Color.White,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        if (actionLabel != null) {
            Row(
                Modifier
                    .clip(MosaicShapes.pill)
                    .mosaicClickable(onClick = onAction)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(actionLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.primaryTint)
            }
        }
    }
}

@Composable
internal fun MosaicErrorToast(describe: String, onDismiss: () -> Unit) {
    val palette = LocalMosaicPalette.current
    LaunchedEffect(describe) {
        kotlinx.coroutines.delay(4200)
        onDismiss()
    }
    val summary = describe.lineSequence().firstOrNull()?.trim().orEmpty()
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .mosaicShadow(3, MosaicShapes.group)
            .clip(MosaicShapes.group)
            .background(palette.error, MosaicShapes.group)
            .heightIn(min = 46.dp)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            summary.take(60),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.onError,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

