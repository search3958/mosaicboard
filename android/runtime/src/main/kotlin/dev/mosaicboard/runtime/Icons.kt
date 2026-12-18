package dev.mosaicboard.runtime

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

/** Bundled 0f8 symbol names accepted by <icon name="..."/> and icon="...". */
object Icons {
    val NAMES: List<String> = listOf(
        "add", "apps", "back", "bag", "battery_0", "battery_1", "battery_2", "battery_3",
        "battery_4", "battery_5", "battery_alert", "beta", "block", "block-1", "book",
        "brush", "build", "camera", "chinese", "clock", "close", "code", "continue",
        "copy", "customize", "data", "delete", "delete_forever", "done", "down",
        "download", "drag", "dropdown", "english", "extension", "favorite", "file",
        "flag", "flex", "folder", "fullscreen", "fullscreen_exit", "hide", "hiragana",
        "history", "home", "home_classic", "image", "info", "katakana", "key", "korean",
        "laptop", "lnguage", "lock", "login", "logout", "max", "menu", "message", "min",
        "mobile", "old_korean", "open_in_new", "paste", "pause", "person", "play",
        "pointer", "protect", "refresh", "remove", "russian", "saetab", "search", "send",
        "sentaro", "settings", "show", "sickle", "star", "stopwatch", "study", "sun",
        "terminal", "text", "timer", "tv", "unlock", "up", "upload", "volt", "wifi_0",
        "wifi_1", "wifi_2", "wifi_3", "wifi_4", "wifi_5", "wifi_alert", "window",
    )

    private val SET = NAMES.toSet()

    fun isIconName(name: String): Boolean = SET.contains(name)
}

/** The renderer's own 24-unit line icons (Web `ICON` in `renderer/web/web-renderer.js`). */
internal enum class MosaicGlyph(val path: String) {
    BACK("M15 5l-7 7 7 7"),
    CHEVRON_DOWN("M6 9l6 6 6-6"),
    CHEVRON_RIGHT("M9 6l6 6-6 6"),
    PLUS("M12 5v14M5 12h14"),
    CHECK("M5 12.5l4.2 4.3L19 7"),
}

/** Parsed SVG paths, shared by every icon (the artwork is static). */
internal object MosaicPaths {
    private val cache = HashMap<String, Path>()
    private val parser = PathParser()

    operator fun get(data: String): Path = cache.getOrPut(data) {
        parser.parsePathString(data).toPath()
    }
}

/**
 * Draws one 0f8 symbol (10x10 user units) the way the Web renderer's mask does:
 * fills and strokes take [tint], a masked stroke is clipped to (or out of) its mask
 * shape. The artwork comes from [MosaicIconArt].
 */
internal fun DrawScope.drawIconArt(ops: List<IconOp>, tint: Color, sizePx: Float) {
    val unit = sizePx / 10f
    for (op in ops) {
        val path = MosaicPaths[op.path]
        val body: DrawScope.() -> Unit = {
            when (op.kind) {
                IconOp.Kind.FILL -> drawPath(path, tint, style = Fill)
                IconOp.Kind.STROKE -> drawPath(
                    path,
                    tint,
                    style = Stroke(
                        width = op.strokeWidth,
                        cap = if (op.roundCap) StrokeCap.Round else StrokeCap.Butt,
                        join = if (op.roundJoin) StrokeJoin.Round else StrokeJoin.Miter,
                    ),
                )
            }
        }
        val rotated: DrawScope.() -> Unit = if (op.rotate != 0f) {
            { rotate(op.rotate, Offset(op.rotateX, op.rotateY)) { body() } }
        } else {
            body
        }
        scale(unit, unit, pivot = Offset.Zero) {
            val clip = op.clip
            if (clip != null) {
                clipPath(
                    MosaicPaths[clip],
                    clipOp = if (op.clipInvert) ClipOp.Difference else ClipOp.Intersect,
                ) { rotated() }
            } else {
                rotated()
            }
        }
    }
}

/** Draws one of the renderer's 24-unit line icons (stroke 2, round caps and joins). */
internal fun DrawScope.drawGlyph(glyph: MosaicGlyph, tint: Color, sizePx: Float) {
    val unit = sizePx / 24f
    scale(unit, unit, pivot = Offset.Zero) {
        drawPath(
            MosaicPaths[glyph.path],
            tint,
            style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** A bundled 0f8 symbol at [size], tinted like the CSS `currentColor` mask. */
@Composable
fun MosaicSymbol(
    name: String?,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    val ops = MosaicIconArt[name] ?: MosaicIconArt["apps"] ?: return
    Canvas(modifier.size(size)) {
        drawIconArt(ops, tint.copy(alpha = tint.alpha * alpha), this.size.width)
    }
}

/** One of the renderer's own line icons (back, chevrons, check, plus). */
@Composable
internal fun MosaicGlyphIcon(
    glyph: MosaicGlyph,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        drawGlyph(glyph, tint, this.size.width)
    }
}
