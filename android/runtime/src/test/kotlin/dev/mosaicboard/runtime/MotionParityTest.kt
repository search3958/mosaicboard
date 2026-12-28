package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Web `motion.js` timing table and the smooth-caret state machine (`caret.js`),
 * checked on the JVM without Compose or a DOM.
 */
class MotionParityTest {

    // --- screen swaps: enterScreen / leaveScreen --------------------------------

    @Test
    fun aForwardSwapWithAnOriginRunsThe420msContainerTransform() {
        for (mode in listOf(TransitionMode.SMOOTH, TransitionMode.FULLSCREEN)) {
            val timing = MosaicMotion.screenTiming(mode, hasOrigin = true, back = false)
            assertEquals(420, timing.duration)
            assertEquals(MotionCurve.TRANSITION, timing.curve)
            assertEquals(ScreenFade.NONE, timing.fade)
        }
    }

    @Test
    fun aForwardSwapWithoutAnOriginFadesFor280msOnTheStandardCurve() {
        for (mode in listOf(TransitionMode.SMOOTH, TransitionMode.FULLSCREEN)) {
            val timing = MosaicMotion.screenTiming(mode, hasOrigin = false, back = false)
            // `enterScreen`: `if (!origin) fade(windowEl, [0.5, 1], DURATION.standard)`.
            assertEquals(280, timing.duration)
            assertEquals(MotionCurve.STANDARD, timing.curve)
            assertEquals(ScreenFade.FORWARD_FADE, timing.fade)
        }
    }

    @Test
    fun aBackSwapReplaysItsForwardMode() {
        // Fullscreen back slides on the transition curve even without a stored origin.
        for (hasOrigin in listOf(true, false)) {
            val timing = MosaicMotion.screenTiming(TransitionMode.FULLSCREEN, hasOrigin, back = true)
            assertEquals(420, timing.duration)
            assertEquals(MotionCurve.TRANSITION, timing.curve)
            assertEquals(ScreenFade.NONE, timing.fade)
        }
        // Smooth with an origin: the reverse container transform.
        val smoothOrigin = MosaicMotion.screenTiming(TransitionMode.SMOOTH, hasOrigin = true, back = true)
        assertEquals(420, smoothOrigin.duration)
        assertEquals(MotionCurve.TRANSITION, smoothOrigin.curve)
        assertEquals(ScreenFade.NONE, smoothOrigin.fade)
        // Smooth without an origin: `leaveScreen` else-branch, 420ms close fade 1 → 0.
        val smoothFade = MosaicMotion.screenTiming(TransitionMode.SMOOTH, hasOrigin = false, back = true)
        assertEquals(420, smoothFade.duration)
        assertEquals(MotionCurve.CLOSE, smoothFade.curve)
        assertEquals(ScreenFade.BACK_FADE, smoothFade.fade)
    }

    @Test
    fun instantNeverAnimates() {
        val timing = MosaicMotion.screenTiming(TransitionMode.INSTANT, hasOrigin = true, back = false)
        assertEquals(0, timing.duration)
        assertEquals(ScreenFade.NONE, timing.fade)
    }

    @Test
    fun aScreenTransitionPicksItsTimingFromModeOriginAndDirection() {
        val forward = ScreenTransition(
            id = 1, outgoing = null, mode = TransitionMode.SMOOTH,
            origin = Rect(0f, 0f, 100f, 48f), radius = 24f, back = false, width = 100f, height = 48f,
        )
        assertEquals(MosaicMotion.screenTiming(TransitionMode.SMOOTH, true, false), forward.timing)

        val backFade = forward.copy(mode = TransitionMode.SMOOTH, origin = null, back = true)
        assertEquals(ScreenFade.BACK_FADE, backFade.timing.fade)
    }

    // --- the widget timing table (motion.js / style.css) ------------------------

    @Test
    fun widgetTimingsMatchTheWebRenderer() {
        // `showToast` 220 + 80 = 300ms enter; dismiss 280ms close.
        assertEquals(220, MosaicMotion.TOAST)
        // Menu: `_openSelectMenu` 200ms emphasizedIn; `_closeSelectMenu` fast + 40 = 180ms close.
        assertEquals(200, MosaicMotion.MENU)
        assertEquals(180, MosaicMotion.MENU_CLOSE)
        // Dialog slide-in: control + 60 = 240ms.
        assertEquals(240, MosaicMotion.DIALOG_SLIDE)
        // Tab indicator: DURATION.standard 280ms emphasizedIn.
        assertEquals(280, MosaicMotion.TABS)
        // Sheet panel 340ms, sidebar panel 320ms, both scrims 300ms.
        assertEquals(340, MosaicMotion.SHEET_PANEL)
        assertEquals(320, MosaicMotion.SIDEBAR_PANEL)
        assertEquals(300, MosaicMotion.SCRIM)
        // Expand content fades 30ms after the height starts.
        assertEquals(30, MosaicMotion.EXPAND_DELAY)
        // Content blur 4px (window content / collapse), dialog blur 6px.
        assertEquals(4f, MosaicMotion.CONTENT_BLUR, 0f)
        assertEquals(6f, MosaicMotion.DIALOG_BLUR, 0f)
        // Checkbox mark draw is 220ms.
        assertEquals(220, MosaicMotion.CHECK)
    }

    // --- smooth caret state machine (caret.js v5) -------------------------------

    @Test
    fun focusHoldsTheCaretSolidFor700msThenBlinksFromTheTop() {
        val caret = CaretBlinkState()
        assertEquals(CaretBlinkState.Phase.HIDDEN, caret.phase())
        caret.focus()
        assertTrue(caret.isVisible())
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())
        assertTrue(caret.lit)

        // 699ms after focus it is still solid.
        assertTrue(caret.advance(699))
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())

        // The 700th millisecond hands over to the blink: lit for 539ms…
        assertTrue(caret.advance(1))
        assertEquals(CaretBlinkState.Phase.BLINK, caret.phase())
        assertTrue(caret.advance(538))
        assertTrue(caret.lit)
        assertFalse(caret.advance(1))
        // …dark for 561ms, then lit again (1.1s cycle).
        assertFalse(caret.advance(560))
        assertTrue(caret.advance(1))
    }

    @Test
    fun typingParksTheBlinkSolidAndRestartsItAfter700msOfQuiet() {
        val caret = CaretBlinkState()
        caret.focus()
        caret.advance(700) // blink begins
        caret.advance(600) // in the dark half
        assertFalse(caret.lit)

        caret.input()
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())
        assertTrue(caret.lit)
        // A key held longer than the hold keeps it parked (`hold()` restarts the timer).
        caret.advance(500)
        caret.input()
        caret.advance(600)
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())
        caret.advance(100)
        assertEquals(CaretBlinkState.Phase.BLINK, caret.phase())
    }

    @Test
    fun blurSelectionAndCompositionHideTheProxyCaret() {
        val caret = CaretBlinkState()
        caret.focus()
        // A range selection hides the proxy (the native selection shows instead).
        caret.setCollapsed(false)
        assertEquals(CaretBlinkState.Phase.HIDDEN, caret.phase())
        assertTrue(caret.advance(2000))
        caret.setCollapsed(true)
        assertTrue(caret.isVisible())
        assertTrue(caret.lit)

        // IME composition hands the caret to the platform; the end holds 700ms again.
        caret.compositionStart()
        assertEquals(CaretBlinkState.Phase.HIDDEN, caret.phase())
        caret.compositionEnd()
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())
        assertTrue(caret.advance(700))
        assertEquals(CaretBlinkState.Phase.BLINK, caret.phase())

        // Blur hides it; refocusing holds 700ms again (never opens mid-dark).
        caret.blur()
        assertEquals(CaretBlinkState.Phase.HIDDEN, caret.phase())
        assertTrue(caret.lit)
        caret.focus()
        assertEquals(CaretBlinkState.Phase.SOLID, caret.phase())
        assertTrue(caret.lit)
    }
}
