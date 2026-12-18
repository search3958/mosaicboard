package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The Web renderer's motion numbers, checked as pure geometry (`motion.js` is the
 * source of truth: `smoothGeometry`, `cropInsets`, `radiusCap`, `numericDirection`).
 */
class MosaicMotionTest {

    private val delta = 1e-3f

    private fun assertClose(expected: Float, actual: Float, tolerance: Float = delta) {
        assertTrue("expected $expected but was $actual", abs(expected - actual) <= tolerance)
    }

    // --- transition modes ----------------------------------------------------------

    @Test
    fun parsesTheTransitionModes() {
        assertEquals(TransitionMode.SMOOTH, TransitionMode.parse("smooth"))
        assertEquals(TransitionMode.FULLSCREEN, TransitionMode.parse("fullscreen"))
        assertEquals(TransitionMode.INSTANT, TransitionMode.parse("instant"))
        assertEquals(TransitionMode.FULLSCREEN, TransitionMode.parse("  FullScreen "))
        assertEquals(TransitionMode.SMOOTH, TransitionMode.parse(null))
        assertEquals(TransitionMode.SMOOTH, TransitionMode.parse(""))
        assertEquals(TransitionMode.SMOOTH, TransitionMode.parse("something-else"))
    }

    @Test
    fun capsARadiusAtHalfTheLongSide() {
        assertClose(16f, MosaicMotion.radiusCap(16f, 200f, 44f))
        // A pill value is capped at half of the long side, which is what the eye sees.
        assertClose(100f, MosaicMotion.radiusCap(999f, 200f, 44f))
        assertClose(0f, MosaicMotion.radiusCap(-4f, 200f, 44f))
        assertClose(50f, MosaicMotion.radiusCap(Float.NaN, 100f, 40f))
    }

    // --- smooth geometry -----------------------------------------------------------

    @Test
    fun growsAScreenOutOfThePressedRectangle() {
        val view = Size(400f, 800f)
        // A 120x48 button centred at (200, 500).
        val origin = Rect(left = 140f, top = 476f, right = 260f, bottom = 524f)
        val geometry = MosaicMotion.smoothGeometry(origin, view, 24f)

        // Uniform scale from the element's long side, never the screen's aspect ratio.
        assertClose(120f / 800f, geometry.scale)
        // The screen's centre lands on the button's centre.
        assertClose(0f, geometry.dx)
        assertClose(100f, geometry.dy)

        // At that scale the crop keeps only the scaled screen visible. The screen is
        // scaled by its long side, so it is exactly as tall as the button and narrower
        // than it across: the horizontal crop clamps to nothing, like the browser does.
        assertClose(0f, geometry.insets.left)
        val halfH = 48f / (2f * geometry.scale)
        assertClose(view.height / 2f - halfH, geometry.insets.top)
        assertEquals(0f, geometry.insets.right, 0f)
        assertClose(geometry.insets.top, geometry.insets.bottom)
        // The local radius is scaled so it looks like the element's radius on screen.
        assertClose(24f / geometry.scale, geometry.radius)

        // What is visible at the very start of the transition.
        val visibleWidth = (view.width - geometry.insets.left - geometry.insets.right) * geometry.scale
        val visibleHeight = (view.height - geometry.insets.top - geometry.insets.bottom) * geometry.scale
        assertClose(view.width * geometry.scale, visibleWidth)
        assertClose(origin.height, visibleHeight)
        assertEquals(24f, geometry.radius * geometry.scale, 0.01f)
    }

    @Test
    fun clampsTheOriginIntoTheView() {
        val view = Size(400f, 800f)
        val geometry = MosaicMotion.smoothGeometry(Rect(-40f, -20f, 80f, 40f), view, 16f)
        assertTrue(geometry.scale in 0.02f..1f)
        assertTrue(geometry.insets.left >= 0f)
        assertTrue(geometry.insets.top >= 0f)
        // Clamped to the top-left corner, so the centre only moves right/down from it.
        assertTrue(geometry.dx <= 0f)
        assertTrue(geometry.dy <= 0f)
    }

    @Test
    fun neverScalesBelowTwoPercentOrAboveFullScreen() {
        val view = Size(400f, 800f)
        assertClose(0.02f, MosaicMotion.smoothGeometry(Rect(0f, 0f, 1f, 1f), view, 16f).scale)
        assertClose(1f, MosaicMotion.smoothGeometry(Rect(0f, 0f, 400f, 800f), view, 16f).scale)
        // A rectangle wider than the view is clamped instead of producing inf/NaN.
        val wide = MosaicMotion.smoothGeometry(Rect(0f, 0f, 5000f, 40f), view, 16f)
        assertTrue(wide.scale.isFinite())
        assertTrue(wide.insets.left.isFinite() && wide.insets.top.isFinite())
    }

    @Test
    fun cropsAFullScreenDownToARectangle() {
        val view = Size(400f, 800f)
        val insets = MosaicMotion.cropInsets(Rect(20f, 40f, 220f, 140f), view)
        assertClose(40f, insets.top)
        assertClose(20f, insets.left)
        assertClose(180f, insets.right)
        assertClose(660f, insets.bottom)
        // A rectangle outside the view never yields negative insets.
        val outside = MosaicMotion.cropInsets(Rect(600f, 900f, 800f, 1000f), view)
        assertTrue(outside.left >= 0f && outside.top >= 0f && outside.right >= 0f && outside.bottom >= 0f)
        assertEquals(CropInsets.NONE, MosaicMotion.cropInsets(Rect(0f, 0f, 400f, 800f), view))
    }

    @Test
    fun interpolatesTheGeometryForTheAnimation() {
        val from = CropInsets(10f, 20f, 30f, 40f)
        val halfway = CropInsets.lerp(from, CropInsets.NONE, 0.5f)
        assertClose(5f, halfway.top)
        assertClose(10f, halfway.right)
        assertClose(15f, halfway.bottom)
        assertClose(20f, halfway.left)
        assertEquals(CropInsets.NONE, CropInsets.lerp(from, CropInsets.NONE, 1f))
        assertEquals(from, CropInsets.lerp(from, CropInsets.NONE, 0f))
    }

    // --- text changes ---------------------------------------------------------------

    @Test
    fun rollsNumbersInTheDirectionTheyMoved() {
        assertEquals(1, MosaicMotion.numericDirection("4", "5"))
        assertEquals(-1, MosaicMotion.numericDirection("5", "4"))
        assertEquals(1, MosaicMotion.numericDirection("-2", "0"))
        assertEquals(-1, MosaicMotion.numericDirection("1.5", "1.4"))
        // Same value, non-numbers or empty text cross-fade instead of rolling.
        assertEquals(0, MosaicMotion.numericDirection("4", "4"))
        assertEquals(0, MosaicMotion.numericDirection("Ready", "Go"))
        assertEquals(0, MosaicMotion.numericDirection("", "5"))
        assertEquals(0, MosaicMotion.numericDirection(null, "5"))
        assertEquals(0, MosaicMotion.numericDirection("1,5", "2"))
        assertEquals(1, MosaicMotion.numericDirection(" 7 ", "8"))
    }

    @Test
    fun keepsTheStylesheetTimings() {
        assertEquals(140, MosaicMotion.FAST)
        assertEquals(180, MosaicMotion.CONTROL)
        assertEquals(280, MosaicMotion.STANDARD)
        assertEquals(420, MosaicMotion.TRANSFORM)
        assertEquals(240, MosaicMotion.COLLAPSE)
        assertEquals(0.94f, MosaicMotion.BACK_SCALE, 0f)
        assertEquals(0.28f, MosaicMotion.SCRIM_ALPHA, 0f)
    }

    // --- smooth alert ----------------------------------------------------------------

    @Test
    fun growsAnAlertOutOfThePressedControl() {
        // A 140x48 button centred at (200, 500); the dialog is 380x220 centred at (200, 400).
        val trigger = Rect(left = 130f, top = 476f, right = 270f, bottom = 524f)
        val dialog = Rect(left = 10f, top = 290f, right = 390f, bottom = 510f)
        val geometry = MosaicMotion.dialogGeometry(trigger, dialog, radius = 24f)

        // Uniform scale on the long side of the trigger against the dialog's long side.
        assertClose(140f / 380f, geometry.scale)
        // The dialog's centre lands on the button's centre (the button sits 100px lower).
        assertClose(0f, geometry.dx)
        assertClose(100f, geometry.dy)
        // The crop keeps only the scaled dialog visible around that centre: the
        // button's width is exactly the dialog's, so nothing is cropped sideways,
        // while the dialog is far taller than the button and is cropped top/bottom.
        assertClose(0f, geometry.insets.left)
        assertClose(0f, geometry.insets.right)
        assertClose(110f - 48f / (2f * geometry.scale), geometry.insets.top)
        assertClose(geometry.insets.top, geometry.insets.bottom)
        // The radius is taken into the scaled space, so the corner looks the same.
        assertClose(24f / geometry.scale, geometry.radius)
    }

    @Test
    fun clampsAnAlertThatIsLargerThanItsTrigger() {
        // A trigger bigger than the dialog (a full-width row): the scale stays at 1
        // and the dialog only moves, never stretches past its own box.
        val trigger = Rect(0f, 0f, 600f, 600f)
        val dialog = Rect(100f, 200f, 300f, 300f)
        val geometry = MosaicMotion.dialogGeometry(trigger, dialog, radius = 16f)
        assertClose(1f, geometry.scale)
        assertClose(300f - 200f, geometry.dx)
        assertClose(300f - 250f, geometry.dy)
        assertClose(0f, geometry.insets.left)
    }

    @Test
    fun neverProducesADegenerateAlertGeometry() {
        val geometry = MosaicMotion.dialogGeometry(Rect(0f, 0f, 0f, 0f), Rect(0f, 0f, 0f, 0f), radius = 24f)
        assertTrue(geometry.scale > 0f)
        assertTrue(geometry.scale <= 1f)
        assertTrue("a 1px box cannot give a finite inset", geometry.insets.left.isFinite())
    }
}
