package dev.mosaicboard.runtime

import android.os.Build
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The renderer's design tokens, measured from `web/style.css`.
 *
 * The Android build draws the Web renderer's surfaces (cards, pills, M2 fields,
 * menus, toasts…), so the numbers behind them are not Material 3 defaults but the
 * values the stylesheet uses. They live here once instead of being scattered over
 * the widgets, and `DesignParityTest` reads the CSS from the repository and checks
 * that these constants still agree with it.
 */
object MosaicDesign {
    // --- type scale (style.css: body / .mb-window-title / .mb-dialog … ) ---------------
    /** `body { font-size: 15px }` */
    const val BODY_SIZE = 15f
    /** `body { line-height: 1.5 }` */
    const val BODY_LINE_HEIGHT = 1.5f
    /** `body { letter-spacing: 0.005em }` */
    const val BODY_TRACKING = 0.005f
    /** `.mb-window-title { font-size: 24px; letter-spacing: -0.015em }` */
    const val TITLE_SIZE = 24f
    const val TITLE_TRACKING = -0.015f
    /** `.mb-embed .mb-window-title { font-size: 17px }` */
    const val EMBED_TITLE_SIZE = 17f
    /** `.mb-list-item-label { font-size: 16px }` */
    const val LIST_LABEL_SIZE = 16f
    /** `.mb-dialog-title { font-size: 22px; line-height: 1.3 }` */
    const val DIALOG_TITLE_SIZE = 22f
    const val DIALOG_TITLE_LINE_HEIGHT = 1.3f
    /** `.mb-toast-message { font-size: 14px; line-height: 1.4 }` */
    const val TOAST_TEXT_SIZE = 14f
    const val TOAST_LINE_HEIGHT = 1.4f
    /** `.mb-badge { font-size: 12px; letter-spacing: 0.02em }` */
    const val BADGE_SIZE = 12f
    const val BADGE_TRACKING = 0.02f
    /** `.mb-button { font-size: 15px; letter-spacing: 0.01em }` */
    const val BUTTON_SIZE = 15f
    const val BUTTON_TRACKING = 0.01f
    /** `.mb-menu-item { font-size: 15px; letter-spacing: 0.01em }` */
    const val MENU_SIZE = 15f
    const val MENU_TRACKING = 0.01f
    /** `.mb-toolbar-title { font-size: 17px; letter-spacing: -0.01em }` */
    const val TOOLBAR_TITLE_SIZE = 17f
    const val TOOLBAR_TITLE_TRACKING = -0.01f
    /** `.mb-bottom-nav-item { font-size: 12px }` */
    const val NAV_LABEL_SIZE = 12f
    /** `.mb-textarea { line-height: 1.55 }` */
    const val TEXTAREA_LINE_HEIGHT = 1.55f
    /** `.mb-sheet-title { font-size: 20px; letter-spacing: -0.01em }` */
    const val SHEET_TITLE_SIZE = 20f
    const val SHEET_TITLE_TRACKING = -0.01f

    // --- window frame ---------------------------------------------------------------
    /** `.mb-window-bar { min-height: 64px; padding: 10px 20px }` */
    const val WINDOW_BAR_MIN = 64f
    const val WINDOW_BAR_PADDING_H = 20f
    const val WINDOW_BAR_PADDING_V = 10f
    /** `.mb-window-back { width: 44px; margin-left: -8px }` */
    const val WINDOW_BACK = 44f
    const val WINDOW_BACK_OFFSET = -8f
    /** `.mb-window-content { padding: 8px 20px 40px }` */
    const val WINDOW_CONTENT_PADDING_H = 20f
    const val WINDOW_CONTENT_PADDING_TOP = 8f
    const val WINDOW_CONTENT_PADDING_BOTTOM = 40f
    /** `.mb-window-bar { max-width: 920px }` / `.mb-window-content … { max-width: 880px }` */
    const val BAR_MEASURE = 920f
    const val CONTENT_MEASURE = 880f
    /** `.mb-embed .mb-window-bar { min-height: 52px; padding: 8px 18px }` */
    const val EMBED_BAR_MIN = 52f
    const val EMBED_BAR_PADDING_H = 18f
    const val EMBED_BAR_PADDING_V = 8f
    /** `.mb-embed .mb-window-content { padding: 14px 18px 18px }` */
    const val EMBED_CONTENT_PADDING = 18f
    const val EMBED_CONTENT_PADDING_TOP = 14f

    // --- layout ---------------------------------------------------------------------
    /** `.mb-column { gap: 16px }` */
    const val COLUMN_GAP = 16f
    /** `.mb-row { gap: 10px }` */
    const val ROW_GAP = 10f
    /** `.mb-card { gap: 12px; padding: 20px }` */
    const val CARD_GAP = 12f
    const val CARD_PADDING = 20f
    /** `.mb-scroll { gap: 10px }` / `.mb-grid { gap: 12px }` */
    const val SCROLL_GAP = 10f
    const val GRID_GAP = 12f
    /** `.mb-divider { height: 1px; margin: 6px 0 }` */
    const val DIVIDER = 1f
    const val DIVIDER_MARGIN = 6f

    // --- rows and menus -------------------------------------------------------------
    /** `.mb-list-item { min-height: 60px; padding: 14px 20px; gap: 12px }` */
    const val LIST_ROW_MIN = 60f
    const val LIST_ROW_PADDING_H = 20f
    const val LIST_ROW_PADDING_V = 14f
    const val LIST_ROW_GAP = 12f
    /** `.mb-menu { max-height: 360px }` / `.mb-menu-item { min-height: 48px; padding: 0 20px }` */
    const val MENU_MAX_HEIGHT = 360f
    const val MENU_ROW_MIN = 48f
    const val MENU_ROW_PADDING_H = 20f

    // --- actions and fields ---------------------------------------------------------
    /** `.mb-button.mb-size-m { min-height: 48px; padding: 0 24px }` */
    const val BUTTON_MIN = 48f
    const val BUTTON_PADDING_H = 24f
    /** `.mb-chip { min-height: 40px; padding: 0 18px }` */
    const val CHIP_MIN = 40f
    const val CHIP_PADDING_H = 18f
    /** `.mb-input { min-height: 52px; padding: 0 14px }` */
    const val FIELD_MIN = 52f
    const val FIELD_PADDING_H = 14f
    /** `.mb-textarea { min-height: 96px; padding: 14px 14px 12px }` */
    const val TEXTAREA_MIN = 96f
    const val TEXTAREA_PADDING_TOP = 14f
    const val TEXTAREA_PADDING_BOTTOM = 12f
    /** `.mb-select { min-width: 210px; min-height: 52px }` */
    const val SELECT_MIN_WIDTH = 210f
    /** `.mb-fab { width: 60px; height: 60px }` / `.mb-fab-action { min-height: 44px; padding: 0 18px }` */
    const val FAB = 60f
    const val FAB_ACTION_MIN = 44f
    const val FAB_ACTION_PADDING_H = 18f
    /** `.mb-button:focus-visible { outline: 3px solid var(--mb-primary-tint) }` */
    const val FOCUS_RING = 3f

    // --- overlays -------------------------------------------------------------------
    /** `.mb-dialog { max-width: 420px; min-width: 280px; padding: 26px }` */
    const val DIALOG_MAX = 420f
    const val DIALOG_MIN = 280f
    const val DIALOG_PADDING = 26f
    /** `.mb-dialog-actions { gap: 8px; margin-top: 26px }` */
    const val DIALOG_ACTIONS_GAP = 8f
    const val DIALOG_ACTIONS_TOP = 26f
    /** `.mb-dialog-button { padding: 12px 22px }` */
    const val DIALOG_BUTTON_PADDING_H = 22f
    const val DIALOG_BUTTON_PADDING_V = 12f
    /** `.mb-dialog-button:focus-visible { outline: 3px solid var(--mb-primary-tint); outline-offset: 2px }` */
    const val DIALOG_FOCUS_OFFSET = 2f
    /** `.mb-toast { min-height: 52px; padding: 0 8px 0 18px }` */
    const val TOAST_MIN = 52f
    const val TOAST_PADDING_START = 18f
    const val TOAST_PADDING_END = 8f
    /** `.mb-toast-action { padding: 10px 14px }` */
    const val TOAST_ACTION_PADDING_H = 14f
    const val TOAST_ACTION_PADDING_V = 10f
    /** `.mb-sheet-panel { max-height: 86%; padding: 8px 20px 28px }` */
    const val SHEET_MAX_FRACTION = 0.86f
    const val SHEET_PADDING_H = 20f
    const val SHEET_PADDING_TOP = 8f
    const val SHEET_PADDING_BOTTOM = 28f
    /** `.mb-sidebar-panel { width: min(320px, 86vw); padding: 24px 12px }` */
    const val SIDEBAR_MAX = 320f
    const val SIDEBAR_FRACTION = 0.86f
    /** `.mb-sheet-handle { width: 32px; height: 4px }` */
    const val SHEET_HANDLE_WIDTH = 32f
    const val SHEET_HANDLE_HEIGHT = 4f
    /** `.mb-progress-spinner { width: 32px; height: 32px }` */
    const val SPINNER = 32f
    /** `.mb-chat-bubble { max-width: min(78%, 520px) }` */
    const val CHAT_MAX = 520f
    const val CHAT_FRACTION = 0.78f
    /** `.mb-tabs` / `.mb-tab { min-height: 48px; padding: 0 18px }` */
    const val TAB_MIN = 48f
    const val TAB_PADDING_H = 18f
    /** `.mb-toolbar { padding: 6px 8px }` and `.mb-toolbar .mb-button-text { min-height: 40px; padding: 0 12px }` */
    const val TOOLBAR_MIN = 56f
    const val TOOLBAR_PADDING_H = 8f
    const val TOOLBAR_PADDING_V = 6f
    const val TOOLBAR_BUTTON_MIN = 40f
    const val TOOLBAR_BUTTON_PADDING_H = 12f
    /** `.mb-checkbox, .mb-switch, .mb-radio { gap: 12px; min-height: 40px }` */
    const val CONTROL_GAP = 12f
    const val CONTROL_MIN = 40f
    /** `.mb-checkbox-box { width: 24px; height: 24px; border-radius: 6px; border: 2px }` */
    const val CHECKBOX_BOX = 24f
    const val CHECKBOX_BORDER = 2f
    /** `.mb-checkbox-mark { width: 16px; height: 16px }` with a 24-unit path, stroke-width 2.6 */
    const val CHECKBOX_MARK = 16f
    const val CHECKBOX_MARK_STROKE = 2.6f
    /** `.mb-switch-track { width: 52px; height: 32px; border: 2px; padding: 3px }` */
    const val SWITCH_WIDTH = 52f
    const val SWITCH_HEIGHT = 32f
    const val SWITCH_BORDER = 2f
    const val SWITCH_PADDING = 3f
    const val SWITCH_SHIFT = 18f
    /** `.mb-radio-dot { width: 11px; height: 11px }` */
    const val RADIO_DOT = 11f
    /** `.mb-list-item .mb-symbol { font-size: 15px }` / `.mb-drag-handle { font-size: 18px; margin-right: 2px }` */
    const val LIST_ICON = 15f
    const val DRAG_HANDLE = 18f
    const val DRAG_HANDLE_OFFSET = 2f
    /** `.mb-chip .mb-symbol { font-size: 14px }` */
    const val CHIP_ICON = 14f
    /** `.mb-button .mb-symbol { font-size: 1.15em }` */
    const val BUTTON_ICON_EM = 1.15f
    /** `.mb-bottom-nav-item { padding: 6px 4px 4px; gap: 2px }` */
    const val NAV_ITEM_PADDING_TOP = 6f
    const val NAV_ITEM_PADDING_H = 4f
    const val NAV_ITEM_GAP = 2f
    /** `.mb-bottom-nav { gap: 4px }` / `.mb-bottom-nav-indicator { top: 4px }` / `.mb-bottom-nav-icon { margin-top: 5px }` */
    const val NAV_GAP = 4f
    const val NAV_INDICATOR_TOP = 4f
    const val NAV_ICON_TOP = 5f
    const val NAV_ICON = 24f
    /** `.mb-fab-layer { right: 20px; bottom: 24px }` */
    const val FAB_RIGHT = 20f
    const val FAB_BOTTOM = 24f
    /** `.mb-fab-action .mb-symbol { font-size: 14px }` */
    const val FAB_ACTION_ICON = 14f
    /** `.mb-toolbar-title { margin-left: 6px }` */
    const val TOOLBAR_TITLE_OFFSET = 6f
    /** `.mb-accordion-header { min-height: 60px; padding: 14px 20px }` */
    const val ACCORDION_HEADER_MIN = 60f
    /** `.mb-bottom-nav { padding: 6px 10px }` */
    const val NAV_PADDING_H = 10f
    const val NAV_PADDING_V = 6f
    /** `.mb-bottom-nav-indicator { width: 56px; height: 30px; top: 4px }` */
    const val NAV_INDICATOR_WIDTH = 56f
    const val NAV_INDICATOR_HEIGHT = 30f
}

/** `letter-spacing: <em>` from the stylesheet, as a Compose [TextUnit]. */
fun tracking(em: Float): TextUnit = em.em

/**
 * CSS line boxes keep the full `line-height` of the font and centre the glyph inside
 * it (half-leading above and below). Compose trims the extra space of the first and
 * last line unless told otherwise, which makes a 20px/1.5 text 23.5dp tall instead
 * of 30dp and shifts every following element up; [MosaicLineHeight] restores the CSS
 * line box.
 */
val MosaicLineHeight: LineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

/** A text style of the renderer: size in sp, line-height ratio, tracking and weight. */
fun mosaicTextStyle(
    size: Float,
    trackingEm: Float = MosaicDesign.BODY_TRACKING,
    lineHeightRatio: Float = MosaicDesign.BODY_LINE_HEIGHT,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Color.Unspecified,
): TextStyle =
    TextStyle(
        color = color,
        fontSize = size.sp,
        fontWeight = weight,
        lineHeight = (lineHeightRatio * size).sp,
        letterSpacing = trackingEm.em,
        lineHeightStyle = MosaicLineHeight,
    )

/**
 * Shadow ladder of the stylesheet (`--mb-shadow-card/1/2/3/4`).
 *
 * A stylesheet drop-shadow is two layers (a wide soft one and a tight one); the
 * platform draws a single elevation shadow per layer, so the level picks the
 * elevation that puts the blur where the CSS puts it and tints the shadow with the
 * CSS alpha instead of the platform's default grey. The result reads the same at
 * arm's length, which is what "the two renderers look alike" means; the exact two
 * offsets cannot be reproduced by one RenderNode shadow.
 */
object MosaicElevation {
    /** `--mb-shadow-card`: 0 2px 10px rgba(0,0,0,.04) + 0 1px 2px rgba(0,0,0,.025) */
    const val CARD = 0
    /** `--mb-shadow-1`: 0 1px 2px .06 + 0 1px 3px .04 */
    const val LOW = 1
    /** `--mb-shadow-2`: 0 2px 6px .08 + 0 1px 2px .06 */
    const val MEDIUM = 2
    /** `--mb-shadow-3`: 0 12px 28px .16 + 0 2px 6px .08 */
    const val HIGH = 3
    /** `--mb-shadow-4`: 0 24px 48px .2 + 0 6px 16px .1 */
    const val OVERLAY = 4

    internal fun elevationDp(level: Int): Float = when (level) {
        CARD -> 2f
        LOW -> 2.5f
        MEDIUM -> 5f
        HIGH -> 10f
        OVERLAY -> 20f
        else -> 0f
    }

    internal fun spotAlpha(level: Int): Float = when (level) {
        CARD -> 0.05f
        LOW -> 0.10f
        MEDIUM -> 0.14f
        HIGH -> 0.18f
        OVERLAY -> 0.22f
        else -> 0f
    }

    internal fun ambientAlpha(level: Int): Float = when (level) {
        CARD -> 0.025f
        LOW -> 0.05f
        MEDIUM -> 0.07f
        HIGH -> 0.09f
        OVERLAY -> 0.11f
        else -> 0f
    }
}

/**
 * Draws one of the stylesheet's shadows around [shape].
 *
 * `shadow(…, clip = false)` would give the same geometry but a fixed grey; going
 * through `graphicsLayer` lets the two shadow colours carry the CSS alpha, and the
 * squircle outline is handed to the platform so the shadow follows the continuous
 * corners rather than a quarter circle.
 */
fun Modifier.mosaicShadow(level: Int, shape: Shape): Modifier {
    if (level < MosaicElevation.CARD) return this
    val elevation = MosaicElevation.elevationDp(level).dp
    val spot = Color.Black.copy(alpha = MosaicElevation.spotAlpha(level))
    val ambient = Color.Black.copy(alpha = MosaicElevation.ambientAlpha(level))
    return this.graphicsLayer {
        this.shape = shape
        clip = false
        shadowElevation = elevation.toPx()
        spotShadowColor = spot
        ambientShadowColor = ambient
    }
}

/**
 * The `:focus-visible` ring of the stylesheet: a 3px Primary-Tint outline drawn
 * inside the shape (the squircle clip would erase one drawn outside).
 */
fun Modifier.mosaicFocusRing(visible: Boolean, shape: Shape, color: Color, inset: Dp = MosaicDesign.FOCUS_RING.dp): Modifier {
    if (!visible) return this
    return this.drawWithContent {
        drawContent()
        val insetPx = inset.toPx()
        val width = size.width - insetPx * 2
        val height = size.height - insetPx * 2
        if (width <= 0f || height <= 0f) return@drawWithContent
        val outline = shape.createOutline(Size(width, height), layoutDirection, this)
        val path = Path().apply {
            when (outline) {
                is androidx.compose.ui.graphics.Outline.Generic -> addPath(outline.path, Offset(insetPx, insetPx))
                is androidx.compose.ui.graphics.Outline.Rounded -> addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        insetPx,
                        insetPx,
                        size.width - insetPx,
                        size.height - insetPx,
                        androidx.compose.ui.geometry.CornerRadius(outline.roundRect.topLeftCornerRadius.x),
                    ),
                )
                else -> addRect(Rect(insetPx, insetPx, size.width - insetPx, size.height - insetPx))
            }
        }
        drawPath(path, color = color, style = Stroke(width = inset.toPx()))
    }
}

/**
 * The `:focus-visible` ring drawn outside the shape with `outline-offset` (the dialog
 * button: `outline: 3px solid var(--mb-primary-tint); outline-offset: 2px`).
 * The band covers [offset, offset + 3px] outside the element.
 */
fun Modifier.mosaicOuterFocusRing(visible: Boolean, shape: Shape, color: Color, offset: Dp = MosaicDesign.DIALOG_FOCUS_OFFSET.dp): Modifier {
    if (!visible) return this
    return this.drawWithContent {
        drawContent()
        val stroke = MosaicDesign.FOCUS_RING.dp.toPx()
        val expand = offset.toPx() + stroke / 2f
        val outline = shape.createOutline(Size(size.width + expand * 2, size.height + expand * 2), layoutDirection, this)
        val path = Path()
        when (outline) {
            is androidx.compose.ui.graphics.Outline.Generic -> path.addPath(outline.path, Offset(-expand, -expand))
            is androidx.compose.ui.graphics.Outline.Rounded -> path.addRoundRect(
                androidx.compose.ui.geometry.RoundRect(
                    -expand,
                    -expand,
                    size.width + expand,
                    size.height + expand,
                    androidx.compose.ui.geometry.CornerRadius(outline.roundRect.topLeftCornerRadius.x),
                ),
            )
            else -> path.addRect(Rect(-expand, -expand, size.width + expand, size.height + expand))
        }
        drawPath(path, color, style = Stroke(width = stroke))
    }
}

/**
 * Blurs a layer like the stylesheet's `filter: blur(…)`. Only Android 12+ can blur a
 * layer; older devices keep the fade the caller applies alongside it.
 */
@Composable
fun Modifier.mosaicBlur(radius: Dp, enabled: Boolean = true): Modifier =
    if (enabled && radius > 0.dp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blur(radius) else this

/** Horizontal padding helper used by the widgets whose CSS padding is a single pair. */
internal fun Modifier.mosaicPadding(horizontal: Float, vertical: Float): Modifier =
    padding(horizontal = horizontal.dp, vertical = vertical.dp)

/**
 * Moves, scales and crops a surface the way the Web renderer's `clip-path: inset(…)
 * round …` does: translate and uniform scale about the centre, then a squircle
 * clip that hides everything outside the (still) source rectangle.
 *
 * A smooth screen transition and a smooth alert share this geometry; keeping it in
 * one place is what makes the two animations read as the same motion.
 */
fun Modifier.mosaicClipTransform(
    dx: Float,
    dy: Float,
    scale: Float,
    insets: CropInsets,
    radius: Float,
): Modifier = this
    .graphicsLayer {
        translationX = dx
        translationY = dy
        scaleX = scale
        scaleY = scale
    }
    .drawWithContent {
        if (insets.top <= 0f && insets.left <= 0f && insets.right <= 0f && insets.bottom <= 0f && radius <= 0f) {
            this@drawWithContent.drawContent()
            return@drawWithContent
        }
        val width = (size.width - insets.left - insets.right).coerceAtLeast(0f)
        val height = (size.height - insets.top - insets.bottom).coerceAtLeast(0f)
        if (width <= 0f || height <= 0f) return@drawWithContent
        val path = Path()
        path.addPath(
            Squircle.path(Size(width, height), Squircle.Corners.all(radius)),
            Offset(insets.left, insets.top),
        )
        clipPath(path) { this@drawWithContent.drawContent() }
    }
