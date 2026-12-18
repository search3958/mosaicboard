package dev.mosaicboard.runtime

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/**
 * Figma-style continuous corners (a "squircle") for the Android renderer.
 *
 * The shape and the constants are the ones handed over with the design spec, and
 * they are the same curve `renderer/web/squircle.js` draws, so a `card` or a
 * `chat-bubble` looks identical on both renderers:
 *
 *     r   = min(cornerRadius, w / 2, h / 2)
 *     lx  = min(w / 2, 1.528665 * r)          ly  = min(h / 2, 1.528665 * r)
 *     cx3 = 0.63148 * r   cx4 = 0.37282 * r
 *     cx5 = 0.16905 * r   cx6 = 0.07491 * r   (cy3..cy6 are the same)
 *     d1x = 0.04 * r + 0.75697 * (lx - r)     d2x = 0.18 * r + 0.90847 * (lx - r)
 *     d1y = 0.04 * r + 0.75697 * (ly - r)     d2y = 0.18 * r + 0.90847 * (ly - r)
 *
 * A corner runs, from its horizontal edge to its vertical one, as three cubics:
 *
 *     M (lx, 0)
 *     C (lx - d1x, 0)   (lx - d2x, 0)   (cx6, cy3)
 *     C (cx5, cy4)      (cx4, cy5)      (cx3, cy6)
 *     C (0, ly - d2y)   (0, ly - d1y)   (0, ly)
 *
 * The geometry is exposed as data ([Squircle.commands]) so it can be unit-tested
 * on the JVM without an Android `Path`, and [SmoothCornerShape] turns it into an
 * [Outline.Generic]: `Surface(shape = …)`, `Modifier.shadow(…, shape = …)` and
 * `Modifier.clip(…)` all take the real squircle outline, so a shadow follows the
 * continuous curve instead of a quarter circle.
 */
object Squircle {
    /** Lead-in along each edge, as a multiple of the radius. */
    const val EXTENSION = 1.528665f

    /** Inner control points (the middle curve), as multiples of the radius. */
    const val C3 = 0.63148f
    const val C4 = 0.37282f
    const val C5 = 0.16905f
    const val C6 = 0.07491f

    /** First control point of the outer curves: base + slope * (leadIn - r). */
    const val D1_BASE = 0.04f
    const val D1_SLOPE = 0.75697f
    const val D2_BASE = 0.18f
    const val D2_SLOPE = 0.90847f

    /**
     * A pill: the radius is infinite, so the formula clamps it to half of the
     * shorter side and a button keeps its fully round ends.
     */
    val PILL: Dp = Dp.Infinity

    /** Four corner radii in pixels, clockwise from the top-left corner. */
    data class Corners(
        val topLeft: Float,
        val topRight: Float,
        val bottomRight: Float,
        val bottomLeft: Float,
    ) {
        companion object {
            fun all(radius: Float) = Corners(radius, radius, radius, radius)
        }
    }

    /** One resolved corner: the radius, its lead-in on both edges and the control distances. */
    data class CornerParams(
        val r: Float,
        val lx: Float,
        val ly: Float,
        val d1x: Float,
        val d2x: Float,
        val d1y: Float,
        val d2y: Float,
        val c3: Float,
        val c4: Float,
        val c5: Float,
        val c6: Float,
    )

    /** A path command, in the order it is emitted; pure data, no platform Path. */
    sealed interface PathCommand {
        data class MoveTo(val x: Float, val y: Float) : PathCommand
        data class LineTo(val x: Float, val y: Float) : PathCommand
        data class CubicTo(val c1: Offset, val c2: Offset, val to: Offset) : PathCommand
        data object Close : PathCommand
    }

    /**
     * Resolves one corner of the shape: `r` is clamped to half of each side, and
     * a lead-in may not pass half of its edge (this is what turns a large radius
     * or [PILL] into a smooth pill instead of an invalid path).
     */
    fun cornerParams(radius: Float, width: Float, height: Float): CornerParams {
        val w = finiteLength(width)
        val h = finiteLength(height)
        val requested = length(radius)
        val r = minOf(requested, w / 2f, h / 2f).coerceAtLeast(0f)
        val lx = minOf(w / 2f, EXTENSION * r)
        val ly = minOf(h / 2f, EXTENSION * r)
        return CornerParams(
            r = r,
            lx = lx,
            ly = ly,
            d1x = D1_BASE * r + D1_SLOPE * (lx - r),
            d2x = D2_BASE * r + D2_SLOPE * (lx - r),
            d1y = D1_BASE * r + D1_SLOPE * (ly - r),
            d2y = D2_BASE * r + D2_SLOPE * (ly - r),
            c3 = C3 * r,
            c4 = C4 * r,
            c5 = C5 * r,
            c6 = C6 * r,
        )
    }

    /**
     * The outline of the shape as path commands in element pixels, clockwise.
     *
     * Degenerate input (zero or negative width, height or radius, NaN, or a
     * non-finite size) falls back to a plain rectangle or an empty path instead of
     * producing NaN coordinates: nothing here divides by a side.
     */
    fun commands(size: Size, corners: Corners): List<PathCommand> {
        val w = size.width
        val h = size.height
        if (!w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f) return emptyList()

        val tlParams = cornerParams(corners.topLeft, w, h)
        val trParams = cornerParams(corners.topRight, w, h)
        val brParams = cornerParams(corners.bottomRight, w, h)
        val blParams = cornerParams(corners.bottomLeft, w, h)

        val out = ArrayList<PathCommand>(1 + 4 + 12)
        val topLeft = corner(Offset(0f, 0f), 0f, 1f, axisY(tlParams), 1f, 0f, axisX(tlParams), tlParams)
        out += PathCommand.MoveTo(topLeft.first.x, topLeft.first.y)
        if (tlParams.r > 0f) out += topLeft.second

        val topRight = corner(Offset(w, 0f), -1f, 0f, axisX(trParams), 0f, 1f, axisY(trParams), trParams)
        out += PathCommand.LineTo(topRight.first.x, topRight.first.y)
        if (trParams.r > 0f) out += topRight.second

        val bottomRight = corner(Offset(w, h), 0f, -1f, axisY(brParams), -1f, 0f, axisX(brParams), brParams)
        out += PathCommand.LineTo(bottomRight.first.x, bottomRight.first.y)
        if (brParams.r > 0f) out += bottomRight.second

        val bottomLeft = corner(Offset(0f, h), 1f, 0f, axisX(blParams), 0f, -1f, axisY(blParams), blParams)
        out += PathCommand.LineTo(bottomLeft.first.x, bottomLeft.first.y)
        if (blParams.r > 0f) out += bottomLeft.second

        out += PathCommand.LineTo(topLeft.first.x, topLeft.first.y)
        out += PathCommand.Close
        return out
    }

    /** The outline as a Compose [Path] (needs the Android-backed Path, so not unit-tested directly). */
    fun path(size: Size, corners: Corners): Path = Path().apply {
        for (command in commands(size, corners)) {
            when (command) {
                is PathCommand.MoveTo -> moveTo(command.x, command.y)
                is PathCommand.LineTo -> lineTo(command.x, command.y)
                is PathCommand.CubicTo -> cubicTo(
                    command.c1.x, command.c1.y,
                    command.c2.x, command.c2.y,
                    command.to.x, command.to.y,
                )
                PathCommand.Close -> close()
            }
        }
    }

    private data class Axis(val lead: Float, val d1: Float, val d2: Float)

    private fun axisX(params: CornerParams) = Axis(params.lx, params.d1x, params.d2x)

    private fun axisY(params: CornerParams) = Axis(params.ly, params.d1y, params.d2y)

    /**
     * Three cubics from the entering edge to the exiting edge of one corner.
     *
     * [origin] is the corner of the bounding box, ([enterX], [enterY]) is the unit
     * vector pointing back along the entering edge and ([exitX], [exitY]) the one
     * pointing along the exiting edge, so all four corners use the same curve.
     */
    private fun corner(
        origin: Offset,
        enterX: Float,
        enterY: Float,
        enter: Axis,
        exitX: Float,
        exitY: Float,
        exit: Axis,
        params: CornerParams,
    ): Pair<Offset, List<PathCommand>> {
        fun point(enterOffset: Float, exitOffset: Float) = Offset(
            origin.x + enterX * enterOffset + exitX * exitOffset,
            origin.y + enterY * enterOffset + exitY * exitOffset,
        )
        val r = params.r
        val start = point(enter.lead, 0f)
        val c1 = point(enter.lead - enter.d1, 0f)
        val c2 = point(enter.lead - enter.d2, 0f)
        // Nearest the entering edge: C3 down that edge and C6 across it; the other
        // end of the middle curve swaps those two.
        val p1 = point(C3 * r, C6 * r)
        val c3 = point(C4 * r, C5 * r)
        val c4 = point(C5 * r, C4 * r)
        val p2 = point(C6 * r, C3 * r)
        val c5 = point(0f, exit.lead - exit.d2)
        val c6 = point(0f, exit.lead - exit.d1)
        val end = point(0f, exit.lead)
        return start to listOf(
            PathCommand.CubicTo(c1, c2, p1),
            PathCommand.CubicTo(c3, c4, p2),
            PathCommand.CubicTo(c5, c6, end),
        )
    }

    /** Infinity stays a valid radius (a pill); NaN, negatives and garbage collapse to zero. */
    private fun length(value: Float): Float = if (value.isNaN() || value <= 0f) 0f else value

    private fun finiteLength(value: Float): Float = if (value.isFinite()) length(value) else 0f
}

/**
 * A corner radius shape drawn with the continuous (squircle) curve of [Squircle].
 *
 * `SmoothCornerShape(20.dp)` rounds all four corners like the handed-over
 * implementation; the four-radius constructor covers the asymmetric surfaces of
 * the UI language (a text field rounded only at the top, a chat bubble with one
 * 4dp corner, a bottom sheet rounded only at the top).
 */
class SmoothCornerShape(
    private val topStart: Dp,
    private val topEnd: Dp,
    private val bottomEnd: Dp,
    private val bottomStart: Dp,
) : Shape {

    constructor(radius: Dp) : this(radius, radius, radius, radius)

    /** The four requested radii, clockwise from the top start (read by the design tests). */
    val radii: List<Dp> get() = listOf(topStart, topEnd, bottomEnd, bottomStart)

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val rtl = layoutDirection == LayoutDirection.Rtl
        val corners = Squircle.Corners(
            topLeft = (if (rtl) topEnd else topStart).px(density),
            topRight = (if (rtl) topStart else topEnd).px(density),
            bottomRight = (if (rtl) bottomStart else bottomEnd).px(density),
            bottomLeft = (if (rtl) bottomEnd else bottomStart).px(density),
        )
        return Outline.Generic(Squircle.path(size, corners))
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SmoothCornerShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }

    override fun toString(): String =
        "SmoothCornerShape(topStart = $topStart, topEnd = $topEnd, " +
            "bottomEnd = $bottomEnd, bottomStart = $bottomStart)"

    /** `Dp.value * density` directly: [Dp.Infinity] must stay infinite, not overflow. */
    private fun Dp.px(density: Density): Float = value * density.density
}
