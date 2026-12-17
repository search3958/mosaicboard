package dev.mosaicboard.runtime

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Every colour the renderer paints, derived from one brand primary exactly like
 * `renderer/web/theme.js` (`deriveTheme`): the primary family carries the accent,
 * surfaces are white on a tinted background and supporting text stays grey.
 *
 * The Android renderer draws the same surfaces as the Web renderer (cards, pills,
 * M2 fields, menus, toasts…), so it reads its colours from here instead of taking
 * Material 3 defaults: a `#449966` app looks the same on both platforms.
 */
data class MosaicPalette(
    val primary: Color,
    val onPrimary: Color,
    val primaryHover: Color,
    val primaryActive: Color,
    val primaryTint: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val surface: Color,
    val surfaceDim: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val background: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val inverseSurface: Color,
    val scrim: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
)

object MosaicTheme {
    const val DEFAULT_PRIMARY = "#449966"

    fun isHexColor(value: String?): Boolean =
        value != null && Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$").matches(value.trim())

    fun parseHex(value: String): Color {
        var hex = value.trim().removePrefix("#")
        if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
        return Color(
            hex.substring(0, 2).toInt(16),
            hex.substring(2, 4).toInt(16),
            hex.substring(4, 6).toInt(16),
        )
    }

    /** `a` mixed toward `b` by `weight` (0 keeps a, 1 returns b). */
    fun mix(a: Color, b: Color, weight: Float): Color {
        val w = weight.coerceIn(0f, 1f)
        return Color(
            red = a.red + (b.red - a.red) * w,
            green = a.green + (b.green - a.green) * w,
            blue = a.blue + (b.blue - a.blue) * w,
            alpha = a.alpha + (b.alpha - a.alpha) * w,
        )
    }

    /** Port of `deriveTheme()`: identical mixes, so both renderers share one palette. */
    fun derive(primaryHex: String?): MosaicPalette {
        val base = parseHex(if (isHexColor(primaryHex)) primaryHex!!.trim() else DEFAULT_PRIMARY)
        val white = Color.White
        val black = Color.Black
        val grey = Color(0x5F, 0x5F, 0x5F)
        val greyStrong = Color(0x2B, 0x2D, 0x2C)
        val outline = Color(0x6E, 0x6E, 0x6E)
        val neutral = Color(0xF6, 0xF6, 0xF6)
        return MosaicPalette(
            primary = base,
            onPrimary = white,
            primaryHover = mix(base, black, 0.12f),
            primaryActive = mix(base, black, 0.20f),
            primaryTint = mix(base, white, 0.45f),
            primaryContainer = mix(base, white, 0.80f),
            onPrimaryContainer = mix(base, black, 0.62f),
            secondaryContainer = mix(base, white, 0.90f),
            onSecondaryContainer = mix(base, black, 0.45f),
            surface = white,
            surfaceDim = mix(white, base, 0.045f),
            surfaceContainerLow = mix(white, base, 0.02f),
            surfaceContainer = mix(white, base, 0.04f),
            surfaceContainerHigh = mix(white, base, 0.07f),
            background = mix(neutral, base, 0.05f),
            onSurface = greyStrong,
            onSurfaceVariant = grey,
            outline = outline,
            outlineVariant = mix(white, base, 0.16f),
            inverseSurface = mix(black, base, 0.12f),
            scrim = black,
            error = Color(0xB3, 0x26, 0x1E),
            onError = white,
            errorContainer = Color(0xF9, 0xDE, 0xDC),
        )
    }

    /** Material 3 slots for the parts of the host (the app launcher) that stay Material. */
    fun scheme(primaryHex: String?): ColorScheme {
        val palette = derive(primaryHex)
        return lightColorScheme(
            primary = palette.primary,
            onPrimary = palette.onPrimary,
            primaryContainer = palette.primaryContainer,
            onPrimaryContainer = palette.onPrimaryContainer,
            secondary = mix(palette.primary, Color.Black, 0.15f),
            onSecondary = palette.onPrimary,
            secondaryContainer = palette.secondaryContainer,
            onSecondaryContainer = palette.onSecondaryContainer,
            tertiary = mix(palette.primary, Color.Black, 0.25f),
            background = palette.background,
            onBackground = palette.onSurface,
            surface = palette.surface,
            onSurface = palette.onSurface,
            surfaceVariant = palette.surfaceContainerHigh,
            onSurfaceVariant = palette.onSurfaceVariant,
            outline = palette.outline,
            outlineVariant = palette.outlineVariant,
            error = palette.error,
            onError = palette.onError,
            errorContainer = palette.errorContainer,
            onErrorContainer = Color(0x41, 0x00, 0x02),
            scrim = palette.scrim,
        )
    }
}

/** The palette of the mounted app, provided by [dev.mosaicboard.runtime.MosaicHost]. */
val LocalMosaicPalette = staticCompositionLocalOf { MosaicTheme.derive(null) }

/**
 * Shape slots drawn with the continuous (squircle) curve of [Squircle].
 *
 * The numbers are the Web renderer's own radius scale (`--mb-radius-card: 20px`,
 * `--mb-radius-group: 16px`, `--mb-radius-field: 4px`, `--mb-radius-dialog: 24px`,
 * `--mb-radius-menu: 20px`, `--mb-radius-pill: 999px`), so a `card` is 20dp on
 * both platforms. Material 3 hardcodes `CircleShape` for a few widgets, which is
 * why the renderer passes [pill] explicitly wherever a shape slot exists.
 */
object MosaicShapes {
    val field: SmoothCornerShape = SmoothCornerShape(4.dp)
    val group: SmoothCornerShape = SmoothCornerShape(16.dp)
    val card: SmoothCornerShape = SmoothCornerShape(20.dp)
    val menu: SmoothCornerShape = SmoothCornerShape(20.dp)
    val dialog: SmoothCornerShape = SmoothCornerShape(24.dp)

    /** Fully rounded ends: the formula clamps the radius to half of the short side. */
    val pill: SmoothCornerShape = SmoothCornerShape(Squircle.PILL)

    /** Per-corner radii, for the asymmetric surfaces of the UI language. */
    fun corners(
        topStart: androidx.compose.ui.unit.Dp = 0.dp,
        topEnd: androidx.compose.ui.unit.Dp = 0.dp,
        bottomEnd: androidx.compose.ui.unit.Dp = 0.dp,
        bottomStart: androidx.compose.ui.unit.Dp = 0.dp,
    ): SmoothCornerShape = SmoothCornerShape(topStart, topEnd, bottomEnd, bottomStart)

    /** A field: rounded only at the top, square at the bottom (Material 2 fill). */
    val fieldTop: SmoothCornerShape = corners(topStart = 4.dp, topEnd = 4.dp)
}
