package dev.mosaicboard.runtime

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.max
import kotlin.math.min

/**
 * The motion vocabulary of `renderer/web/motion.js`, kept as data so the Android
 * renderer plays the same timings and curves the browser plays.
 */
object MosaicMotion {
    const val FAST = 140
    const val CONTROL = 180
    const val STANDARD = 280
    const val TRANSFORM = 420
    const val COLLAPSE = 240
    const val MENU = 200
    const val TOAST = 220
    const val CHECK = 220

    /** Menu close is `DURATION.fast + 40` in `_closeSelectMenu()`. */
    const val MENU_CLOSE = FAST + 40
    /** Classic alert slide-in is `DURATION.control + 60` in `_alertEnter()`. */
    const val DIALOG_SLIDE = CONTROL + 60
    /** Tab indicator glide is `DURATION.standard` in `_positionTabIndicator()`. */
    const val TABS = STANDARD
    /** `.mb-sheet-panel { transition: transform 340ms … }` / `.mb-sidebar-panel { 320ms }`. */
    const val SHEET_PANEL = 340
    const val SIDEBAR_PANEL = 320
    /** `.mb-sheet-scrim` / `.mb-sidebar-scrim { transition: opacity 300ms … }`. */
    const val SCRIM = 300
    /** Expand content fade starts 30ms after the height begins (`expand()`). */
    const val EXPAND_DELAY = 30
    /** `blur(4px)` of the window content / collapsed content (`motion.js`). */
    const val CONTENT_BLUR = 4f
    /** `blur(6px)` of the dialog parts (`_alertEnter()`). */
    const val DIALOG_BLUR = 6f
    /** Width of the caret bar (`.mb-caret { width: 2px }`). */
    const val CARET_WIDTH = 2f
    /** The screen behind a `smooth` transition rests at this scale while covered. */
    const val BACK_SCALE = 0.94f

    /** Scrim over the screen behind a transition (rgba(0, 0, 0, 0.28)). */
    const val SCRIM_ALPHA = 0.28f

    /** Dialog / sheet / drawer backdrops (rgba(0, 0, 0, 0.36) / 0.32). */
    const val DIALOG_SCRIM_ALPHA = 0.36f
    const val SHEET_SCRIM_ALPHA = 0.32f

    /** The cursor of `caret="smooth"` glides over this long (`caret.js` / `.mb-caret`). */
    const val CARET = 90

    /** `caret.js` keeps the caret lit for this long after the last keystroke. */
    const val CARET_BLINK_RESUME = 700L

    /** `.mb-caret` blinks over 1.1s with `steps(1, end)`: lit for 49%, dark for 51%. */
    const val CARET_BLINK_ON = 539L
    const val CARET_BLINK_OFF = 561L

    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedIn: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedOut: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Spring: Easing = CubicBezierEasing(0.34f, 1.4f, 0.64f, 1f)

    /** Screen transitions share one curve in both directions. */
    val Transition: Easing = CubicBezierEasing(0.65f, 0.29f, 0.01f, 1f)

    /** `.mb-progress-linear-bar { animation: mb-linear-loop 1.3s cubic-bezier(0.4, 0, 0.2, 1) }` */
    val MaterialStandard: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    /** Every closing animation lands softly instead of stopping hard. */
    val Close: Easing = CubicBezierEasing(1f, 0f, 0.52f, 0.94f)

    private val NUMBER = Regex("^-?\\d+(?:\\.\\d+)?$")

    /**
     * Direction of a numeric text change: 1 when the number grew, -1 when it
     * shrank, 0 when the text is not a plain number (or did not change).
     */
    fun numericDirection(previous: String?, next: String?): Int {
        val before = previous.orEmpty().trim()
        val after = next.orEmpty().trim()
        if (before == after) return 0
        if (!NUMBER.matches(before) || !NUMBER.matches(after)) return 0
        val a = before.toDoubleOrNull() ?: return 0
        val b = after.toDoubleOrNull() ?: return 0
        return when {
            b > a -> 1
            b < a -> -1
            else -> 0
        }
    }

    /**
     * Caps a corner radius at half of the rectangle's long side, so a pill starts
     * its morph from the radius the eye sees instead of an over-rounded 999dp.
     */
    fun radiusCap(radius: Float, width: Float, height: Float): Float {
        val cap = max(kotlin.math.abs(width), kotlin.math.abs(height)) / 2f
        val value = if (radius.isFinite()) radius else cap
        return max(0f, min(value, cap))
    }

    /** Insets that crop a full-screen element down to [rect], in px from each edge. */
    fun cropInsets(rect: Rect, view: Size): CropInsets {
        val width = max(0f, min(rect.width, view.width))
        val height = max(0f, min(rect.height, view.height))
        val left = rect.left.coerceIn(0f, view.width)
        val top = rect.top.coerceIn(0f, view.height)
        return CropInsets(
            top = top,
            right = max(0f, view.width - (left + width)),
            bottom = max(0f, view.height - (top + height)),
            left = left,
        )
    }

    /**
     * Geometry of a smooth screen/dialog expansion from a pressed element: a
     * uniform scale matched to the element's long side (the screen's aspect ratio
     * is never distorted), the translate that puts the screen's centre on the
     * element's centre, and the local crop that hides everything outside it.
     */
    fun smoothGeometry(origin: Rect, view: Size, radius: Float): SmoothGeometry {
        val width = origin.width.coerceIn(1f, max(1f, view.width))
        val height = origin.height.coerceIn(1f, max(1f, view.height))
        val x = origin.left.coerceIn(0f, max(0f, view.width - width))
        val y = origin.top.coerceIn(0f, max(0f, view.height - height))
        val cx = x + width / 2f
        val cy = y + height / 2f
        val longSide = max(width, height)
        val viewLongSide = max(view.width, view.height)
        val scale = (longSide / viewLongSide).coerceIn(0.02f, 1f)
        val dx = cx - view.width / 2f
        val dy = cy - view.height / 2f
        val halfW = width / (2f * scale)
        val halfH = height / (2f * scale)
        val insets = CropInsets(
            top = max(0f, view.height / 2f - halfH),
            right = max(0f, view.width / 2f - halfW),
            bottom = max(0f, view.height / 2f - halfH),
            left = max(0f, view.width / 2f - halfW),
        )
        return SmoothGeometry(
            scale = scale,
            dx = dx,
            dy = dy,
            insets = insets,
            radius = if (radius > 0f) radius / scale else 0f,
        )
    }

    /** Linear interpolation used to replay a geometry from 0 (origin) to 1 (full screen). */
    fun lerp(from: Float, to: Float, fraction: Float): Float = from + (to - from) * fraction

    /**
     * Geometry of a smooth alert (`_dialogGeometry()` in the Web renderer): the
     * dialog starts at the pressed control's rectangle — uniform scale on the long
     * side, centred on the control, cropped to it, with the control's corner radius
     * scaled along — and grows to its own box.
     */
    fun dialogGeometry(origin: Rect, dialog: Rect, radius: Float): SmoothGeometry {
        val dw = max(1f, dialog.width)
        val dh = max(1f, dialog.height)
        val rw = max(1f, origin.width)
        val rh = max(1f, origin.height)
        val scale = (max(rw, rh) / max(dw, dh)).coerceIn(0.05f, 1f)
        val dx = (origin.left + rw / 2f) - (dialog.left + dw / 2f)
        val dy = (origin.top + rh / 2f) - (dialog.top + dh / 2f)
        val halfW = rw / (2f * scale)
        val halfH = rh / (2f * scale)
        val insets = CropInsets(
            top = max(0f, dh / 2f - halfH),
            right = max(0f, dw / 2f - halfW),
            bottom = max(0f, dh / 2f - halfH),
            left = max(0f, dw / 2f - halfW),
        )
        return SmoothGeometry(
            scale = scale,
            dx = dx,
            dy = dy,
            insets = insets,
            radius = if (radius > 0f) radius / scale else 0f,
        )
    }
}

/** Insets in px from each edge of a rectangle. */
data class CropInsets(val top: Float, val right: Float, val bottom: Float, val left: Float) {
    companion object {
        val NONE = CropInsets(0f, 0f, 0f, 0f)

        fun lerp(from: CropInsets, to: CropInsets, fraction: Float) = CropInsets(
            top = MosaicMotion.lerp(from.top, to.top, fraction),
            right = MosaicMotion.lerp(from.right, to.right, fraction),
            bottom = MosaicMotion.lerp(from.bottom, to.bottom, fraction),
            left = MosaicMotion.lerp(from.left, to.left, fraction),
        )
    }
}

/** A screen transform on its way from [origin] (fraction 0) to full screen (fraction 1). */
data class SmoothGeometry(val scale: Float, val dx: Float, val dy: Float, val insets: CropInsets, val radius: Float)

/** The four curves `motion.js` exports, as data so timings can be asserted. */
enum class MotionCurve { TRANSITION, STANDARD, CLOSE, EMPHASIZED_IN }

/** Maps a [MotionCurve] to the easing the animations play with. */
val MotionCurve.easing: Easing
    get() = when (this) {
        MotionCurve.TRANSITION -> MosaicMotion.Transition
        MotionCurve.STANDARD -> MosaicMotion.Standard
        MotionCurve.CLOSE -> MosaicMotion.Close
        MotionCurve.EMPHASIZED_IN -> MosaicMotion.EmphasizedIn
    }

/** Which opacity fade the whole window plays, if any (`enterScreen` / `leaveScreen`). */
enum class ScreenFade { NONE, FORWARD_FADE, BACK_FADE }

/** Duration, curve and fade of one screen swap, chosen exactly as `motion.js` does. */
data class ScreenTiming(val duration: Int, val curve: MotionCurve, val fade: ScreenFade)

/**
 * The timing of a screen swap (`enterScreen` / `leaveScreen`):
 *  - forward with an origin: 420ms `transition` container transform;
 *  - forward without an origin: 280ms `standard` fade of the window (0.5 → 1);
 *  - back, fullscreen: 420ms `transition` slide (with or without an origin);
 *  - back, smooth with an origin: 420ms `transition` reverse transform;
 *  - back, smooth without an origin: 420ms `close` fade (1 → 0).
 * `instant` never animates.
 */
fun MosaicMotion.screenTiming(mode: TransitionMode, hasOrigin: Boolean, back: Boolean): ScreenTiming = when {
    mode == TransitionMode.INSTANT -> ScreenTiming(0, MotionCurve.TRANSITION, ScreenFade.NONE)
    !back && !hasOrigin -> ScreenTiming(STANDARD, MotionCurve.STANDARD, ScreenFade.FORWARD_FADE)
    back && mode == TransitionMode.FULLSCREEN -> ScreenTiming(TRANSFORM, MotionCurve.TRANSITION, ScreenFade.NONE)
    back && !hasOrigin -> ScreenTiming(TRANSFORM, MotionCurve.CLOSE, ScreenFade.BACK_FADE)
    else -> ScreenTiming(TRANSFORM, MotionCurve.TRANSITION, ScreenFade.NONE)
}

/** `transition="smooth|fullscreen|instant"`, with the Web renderer's default. */
enum class TransitionMode {
    SMOOTH,
    FULLSCREEN,
    INSTANT,
    ;

    companion object {
        val DEFAULT = SMOOTH

        fun parse(value: String?): TransitionMode = when (value?.trim()?.lowercase()) {
            "fullscreen" -> FULLSCREEN
            "instant" -> INSTANT
            "smooth" -> SMOOTH
            else -> DEFAULT
        }
    }
}

/**
 * What one screen swap animates: which screen leaves, in which mode, from which
 * pressed rectangle, and whether it is a back (the leaving screen shrinks back
 * into the rectangle that opened it).
 */
data class ScreenTransition(
    val id: Long,
    val outgoing: UiElement?,
    val mode: TransitionMode,
    val origin: Rect?,
    val radius: Float,
    val back: Boolean,
    val width: Float,
    val height: Float,
) {
    /** Duration/curve/fade of this swap, chosen the way `motion.js` chooses them. */
    val timing: ScreenTiming get() = MosaicMotion.screenTiming(mode, origin != null, back)
}

/**
 * The blink / typing-hold state machine of the gliding caret (`renderer/web/caret.js`).
 *
 * Web v5 (`74056a7`) turns the smooth caret on for every text field by default and
 * drives its blinking with `.mb-caret-typing`: focusing, typing or finishing an IME
 * composition parks the caret solid for 700ms, then the 1.1s blink restarts from the
 * top (lit 49%, dark 51%). A range selection, blur or IME composition hides the proxy
 * caret (the native caret / selection shows instead).
 *
 * Split out from the composable so the state machine can be tested on the JVM.
 */
class CaretBlinkState(
    private val holdMs: Long = MosaicMotion.CARET_BLINK_RESUME,
    private val onMs: Long = MosaicMotion.CARET_BLINK_ON,
    private val offMs: Long = MosaicMotion.CARET_BLINK_OFF,
) {
    enum class Phase { HIDDEN, SOLID, BLINK }

    var focused: Boolean = false
        private set
    var collapsed: Boolean = true
        private set
    var composing: Boolean = false
        private set
    var holding: Boolean = false
        private set
    var lit: Boolean = true
        private set

    private var holdRemaining: Long = 0L
    private var blinkElapsed: Long = 0L

    /** The proxy caret is painted only while focused, collapsed and not composing. */
    fun isVisible(): Boolean = focused && collapsed && !composing

    fun phase(): Phase = when {
        !isVisible() -> Phase.HIDDEN
        holding -> Phase.SOLID
        else -> Phase.BLINK
    }

    private fun hold() {
        holding = true
        holdRemaining = holdMs
        blinkElapsed = 0L
        lit = true
    }

    fun focus() {
        focused = true
        if (isVisible()) hold()
    }

    fun blur() {
        focused = false
        holding = false
        holdRemaining = 0L
        blinkElapsed = 0L
        lit = true
    }

    fun setCollapsed(value: Boolean) {
        if (collapsed == value) return
        collapsed = value
        // Entering or leaving a range selection restarts the rhythm from the top.
        blinkElapsed = 0L
        lit = true
    }

    /** Any keystroke or caret move is "typing": solid for 700ms, then blink from the top. */
    fun input() {
        if (isVisible()) hold()
    }

    fun compositionStart() {
        composing = true
        holding = false
        holdRemaining = 0L
        blinkElapsed = 0L
        lit = true
    }

    fun compositionEnd() {
        if (!composing) return
        composing = false
        blinkElapsed = 0L
        if (focused && collapsed) hold()
    }

    /** Advances the timers by [deltaMs] and returns the lit state after the step. */
    fun advance(deltaMs: Long): Boolean {
        if (!isVisible()) {
            lit = true
            return lit
        }
        var remaining = deltaMs.coerceAtLeast(0L)
        if (holding) {
            if (remaining < holdRemaining) {
                holdRemaining -= remaining
                return lit
            }
            remaining -= holdRemaining
            holding = false
            holdRemaining = 0L
            blinkElapsed = 0L
            lit = true
        }
        val period = onMs + offMs
        blinkElapsed = (blinkElapsed + remaining) % period
        lit = blinkElapsed < onMs
        return lit
    }
}
