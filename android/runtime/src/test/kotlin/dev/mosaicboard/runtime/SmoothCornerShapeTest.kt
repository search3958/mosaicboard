package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The continuous corner is checked as pure geometry ([Squircle.commands]) so the
 * same numbers can be verified on the JVM without an Android `Path`.
 */
class SmoothCornerShapeTest {

    private val delta = 1e-3f

    private fun commands(width: Float, height: Float, corners: Squircle.Corners) =
        Squircle.commands(Size(width, height), corners)

    /** Every point a command touches: move/line targets, control points and curve ends. */
    private fun points(commands: List<Squircle.PathCommand>): List<Offset> = commands.flatMap { command ->
        when (command) {
            is Squircle.PathCommand.MoveTo -> listOf(Offset(command.x, command.y))
            is Squircle.PathCommand.LineTo -> listOf(Offset(command.x, command.y))
            is Squircle.PathCommand.CubicTo -> listOf(command.c1, command.c2, command.to)
            Squircle.PathCommand.Close -> emptyList()
        }
    }

    private fun Cubics(commands: List<Squircle.PathCommand>) = commands.filterIsInstance<Squircle.PathCommand.CubicTo>()

    private fun assertPoint(expected: Offset, actual: Offset, tolerance: Float = delta) {
        assertTrue(
            "expected (${expected.x}, ${expected.y}) but was (${actual.x}, ${actual.y})",
            abs(expected.x - actual.x) <= tolerance && abs(expected.y - actual.y) <= tolerance,
        )
    }

    // --- the handed-over formula ---------------------------------------------------------

    @Test
    fun exposesTheHandedOverConstants() {
        assertEquals(1.528665f, Squircle.EXTENSION, 0f)
        assertEquals(0.63148f, Squircle.C3, 0f)
        assertEquals(0.37282f, Squircle.C4, 0f)
        assertEquals(0.16905f, Squircle.C5, 0f)
        assertEquals(0.07491f, Squircle.C6, 0f)
        assertEquals(0.04f, Squircle.D1_BASE, 0f)
        assertEquals(0.75697f, Squircle.D1_SLOPE, 0f)
        assertEquals(0.18f, Squircle.D2_BASE, 0f)
        assertEquals(0.90847f, Squircle.D2_SLOPE, 0f)
    }

    @Test
    fun resolvesCornerParamsLikeTheFormula() {
        val w = 200f
        val h = 120f
        val r = 20f
        val params = Squircle.cornerParams(r, w, h)
        val lx = minOf(w / 2f, 1.528665f * r)
        val ly = minOf(h / 2f, 1.528665f * r)
        assertEquals(r, params.r, 0f)
        assertEquals(lx, params.lx, 0f)
        assertEquals(ly, params.ly, 0f)
        assertEquals(0.63148f * r, params.c3, 0f)
        assertEquals(0.37282f * r, params.c4, 0f)
        assertEquals(0.16905f * r, params.c5, 0f)
        assertEquals(0.07491f * r, params.c6, 0f)
        assertEquals(0.04f * r + 0.75697f * (lx - r), params.d1x, 1e-4f)
        assertEquals(0.18f * r + 0.90847f * (lx - r), params.d2x, 1e-4f)
        assertEquals(0.04f * r + 0.75697f * (ly - r), params.d1y, 1e-4f)
        assertEquals(0.18f * r + 0.90847f * (ly - r), params.d2y, 1e-4f)
    }

    /**
     * The three cubics of a corner are the published continuous-corner control
     * points (1.528665 / 1.08849296 / 0.86840694 / 0.63149379 / 0.37282383 /
     * 0.16905956 / 0.07491139), which is what the handed-over code draws.
     */
    @Test
    fun topLeftCornerMatchesThePublishedControlPoints() {
        val r = 20f
        val w = 200f
        val h = 120f
        val cmds = commands(w, h, Squircle.Corners.all(r))
        assertEquals(Squircle.PathCommand.MoveTo(0f, 1.528665f * r), cmds.first())

        val cubics = Cubics(cmds)
        // From the left edge, three cubics into the top edge (the first corner drawn).
        assertPoint(Offset(0f, 1.08849296f * r), cubics[0].c1)
        assertPoint(Offset(0f, 0.86840694f * r), cubics[0].c2)
        assertPoint(Offset(0.07491139f * r, 0.63149379f * r), cubics[0].to)
        assertPoint(Offset(0.16905956f * r, 0.37282383f * r), cubics[1].c1)
        assertPoint(Offset(0.37282383f * r, 0.16905956f * r), cubics[1].c2)
        assertPoint(Offset(0.63149379f * r, 0.07491139f * r), cubics[1].to)
        assertPoint(Offset(1.528665f * r - 0.18f * r - 0.90847f * (1.528665f * r - r), 0f), cubics[2].c1)
        assertPoint(Offset(1.528665f * r - 0.04f * r - 0.75697f * (1.528665f * r - r), 0f), cubics[2].c2)
        assertPoint(Offset(1.528665f * r, 0f), cubics[2].to)
    }

    // --- shape of the outline ------------------------------------------------------------

    @Test
    fun drawsFourEdgesAndTwelveCubicsClockwise() {
        val cmds = commands(200f, 120f, Squircle.Corners.all(16f))
        assertEquals(1, cmds.count { it is Squircle.PathCommand.MoveTo })
        assertEquals(4, cmds.count { it is Squircle.PathCommand.LineTo })
        assertEquals(12, cmds.count { it is Squircle.PathCommand.CubicTo })
        assertEquals(Squircle.PathCommand.Close, cmds.last())

        // Signed area over the flattened outline: positive means clockwise on screen (y down).
        val flat = ArrayList<Offset>()
        var current = Offset.Zero
        for (command in cmds) {
            when (command) {
                is Squircle.PathCommand.MoveTo -> { current = Offset(command.x, command.y); flat += current }
                is Squircle.PathCommand.LineTo -> { current = Offset(command.x, command.y); flat += current }
                is Squircle.PathCommand.CubicTo -> {
                    for (step in 1..8) {
                        val t = step / 8f
                        val u = 1f - t
                        val point = current * (u * u * u) +
                            command.c1 * (3f * u * u * t) +
                            command.c2 * (3f * u * t * t) +
                            command.to * (t * t * t)
                        flat += point
                    }
                    current = command.to
                }
                Squircle.PathCommand.Close -> Unit
            }
        }
        var area = 0f
        for (index in flat.indices) {
            val a = flat[index]
            val b = flat[(index + 1) % flat.size]
            area += a.x * b.y - b.x * a.y
        }
        assertTrue("outline should wind clockwise (y down), area was $area", area > 0f)
    }

    @Test
    fun keepsEveryCoordinateInsideTheBox() {
        val w = 180f
        val h = 90f
        for (corners in listOf(
            Squircle.Corners.all(12f),
            Squircle.Corners.all(200f),
            Squircle.Corners(topLeft = 4f, topRight = 20f, bottomRight = 0f, bottomLeft = 30f),
        )) {
            for (point in points(commands(w, h, corners))) {
                assertTrue("x ${point.x} outside 0..$w", point.x >= -delta && point.x <= w + delta)
                assertTrue("y ${point.y} outside 0..$h", point.y >= -delta && point.y <= h + delta)
            }
        }
    }

    @Test
    fun isSymmetricAcrossBothAxes() {
        val w = 220f
        val h = 140f
        val outline = points(commands(w, h, Squircle.Corners.all(24f)))
        for (point in outline) {
            assertTrue("no x mirror for $point", outline.any { abs(it.x - (w - point.x)) <= delta && abs(it.y - point.y) <= delta })
            assertTrue("no y mirror for $point", outline.any { abs(it.x - point.x) <= delta && abs(it.y - (h - point.y)) <= delta })
        }
    }

    @Test
    fun approximatesACircleWhenTheRadiusIsHalfTheShortSide() {
        val side = 100f
        val cmds = commands(side, side, Squircle.Corners.all(side / 2f))
        val cubics = Cubics(cmds)
        val start = cubics[0].to
        val middle = cubics[1]
        val midpoint = (start + middle.c1 * 3f + middle.c2 * 3f + middle.to) / 8f
        val expected = side / 2f * (1f - 1f / sqrt(2f))
        assertPoint(Offset(expected, expected), midpoint, tolerance = 0.005f * side / 2f)
    }

    // --- per-corner radii ----------------------------------------------------------------

    @Test
    fun roundsOnlyTheCornersItIsGiven() {
        val w = 240f
        val h = 100f
        val cmds = commands(w, h, Squircle.Corners(topLeft = 12f, topRight = 12f, bottomRight = 0f, bottomLeft = 0f))
        assertEquals(6, Cubics(cmds).size)
        // The bottom corners are square: the outline reaches them exactly.
        assertTrue(cmds.any { it is Squircle.PathCommand.LineTo && abs(it.x - w) <= delta && abs(it.y - h) <= delta })
        assertTrue(cmds.any { it is Squircle.PathCommand.LineTo && abs(it.x) <= delta && abs(it.y - h) <= delta })
    }

    @Test
    fun handlesASingleFourDpCorner() {
        val w = 240f
        val h = 100f
        val cmds = commands(w, h, Squircle.Corners(topLeft = 0f, topRight = 0f, bottomRight = 4f, bottomLeft = 0f))
        val cubics = Cubics(cmds)
        assertEquals(3, cubics.size)
        val reach = 1.528665f * 4f
        for (point in points(cubics)) {
            assertTrue("$point is not near the bottom-right corner", point.x >= w - reach - delta)
            assertTrue("$point is not near the bottom-right corner", point.y >= h - reach - delta)
        }
        // The other three corners stay square.
        assertTrue(cmds.any { it is Squircle.PathCommand.LineTo && abs(it.x) <= delta && abs(it.y) <= delta })
    }

    // --- pills and degenerate input ------------------------------------------------------

    @Test
    fun treatsAnInfiniteRadiusAsAPill() {
        val params = Squircle.cornerParams(Float.POSITIVE_INFINITY, 200f, 40f)
        assertEquals(20f, params.r, 0f)
        assertEquals(20f, params.ly, 0f)
        assertEquals(minOf(100f, 1.528665f * 20f), params.lx, 0f)
        assertEquals(4, commands(200f, 40f, Squircle.Corners.all(Float.POSITIVE_INFINITY)).count { it is Squircle.PathCommand.CubicTo } / 3)
    }

    @Test
    fun fallsBackToARectangleAtZeroRadius() {
        val cmds = commands(120f, 60f, Squircle.Corners.all(0f))
        assertEquals(0, Cubics(cmds).size)
        assertEquals(Squircle.PathCommand.MoveTo(0f, 0f), cmds.first())
        assertEquals(4, cmds.count { it is Squircle.PathCommand.LineTo })
    }

    @Test
    fun degenerateSizesProduceNoNaN() {
        assertEquals(emptyList<Squircle.PathCommand>(), commands(0f, 60f, Squircle.Corners.all(8f)))
        assertEquals(emptyList<Squircle.PathCommand>(), commands(120f, 0f, Squircle.Corners.all(8f)))
        assertEquals(emptyList<Squircle.PathCommand>(), commands(-10f, 60f, Squircle.Corners.all(8f)))
        assertEquals(emptyList<Squircle.PathCommand>(), commands(Float.NaN, 60f, Squircle.Corners.all(8f)))
        assertEquals(emptyList<Squircle.PathCommand>(), commands(Float.POSITIVE_INFINITY, 60f, Squircle.Corners.all(8f)))

        val params = Squircle.cornerParams(Float.NaN, 120f, 60f)
        assertEquals(0f, params.r, 0f)
        assertEquals(0f, params.lx, 0f)
        assertEquals(0f, params.ly, 0f)
        assertEquals(0f, Squircle.cornerParams(-8f, 120f, 60f).r, 0f)

        // A NaN corner on an otherwise valid box still yields finite coordinates.
        val cmds = commands(120f, 60f, Squircle.Corners(topLeft = Float.NaN, topRight = 8f, bottomRight = 8f, bottomLeft = 8f))
        for (point in points(cmds)) {
            assertTrue("NaN leaked into the outline", point.x.isFinite() && point.y.isFinite())
        }

        // A radius past half of a side is clamped, not doubled.
        val clamped = Squircle.cornerParams(500f, 120f, 60f)
        assertEquals(30f, clamped.r, 0f)
        assertEquals(minOf(60f, 1.528665f * 30f), clamped.lx, 0f)
    }

    // --- the Shape wrapper ---------------------------------------------------------------

    @Test
    fun comparesShapesByTheirFourRadii() {
        assertEquals(SmoothCornerShape(16.dp), SmoothCornerShape(16.dp))
        assertEquals(SmoothCornerShape(16.dp).hashCode(), SmoothCornerShape(16.dp).hashCode())
        assertNotEquals(SmoothCornerShape(16.dp), SmoothCornerShape(12.dp))
        assertNotEquals(SmoothCornerShape(16.dp), MosaicShapes.corners(topStart = 16.dp, topEnd = 16.dp))
        assertEquals(MosaicShapes.corners(topStart = 16.dp, topEnd = 16.dp), SmoothCornerShape(16.dp, 16.dp, 0.dp, 0.dp))
        assertFalse(SmoothCornerShape(16.dp).toString().isEmpty())
    }
}
