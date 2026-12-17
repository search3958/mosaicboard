package dev.mosaicboard.runtime

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Brand-color driven Material 3 palette, matching renderer/web/theme.js: the UI
 * language never carries colours, so every colour comes from the brand primary
 * (#449966 by default) plus neutral greys.
 */
object MosaicTheme {
    const val DEFAULT_PRIMARY = "#449966"

    fun isHexColor(value: String?): Boolean =
        value != null && Regex("^#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})$").matches(value.trim())

    fun parseHex(value: String): Color {
        var hex = value.trim().removePrefix("#")
        if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
        val r = hex.substring(0, 2).toInt(16)
        val g = hex.substring(2, 4).toInt(16)
        val b = hex.substring(4, 6).toInt(16)
        return Color(r, g, b)
    }

    private fun mix(a: Color, b: Color, weight: Float): Color {
        val w = weight.coerceIn(0f, 1f)
        return Color(
            red = a.red + (b.red - a.red) * w,
            green = a.green + (b.green - a.green) * w,
            blue = a.blue + (b.blue - a.blue) * w,
        )
    }

    fun scheme(primaryHex: String?): ColorScheme {
        val primary = parseHex(if (isHexColor(primaryHex)) primaryHex!!.trim() else DEFAULT_PRIMARY)
        val white = Color.White
        val black = Color.Black
        val neutral = Color(0xF6, 0xF6, 0xF6)
        return lightColorScheme(
            primary = primary,
            onPrimary = white,
            primaryContainer = mix(primary, white, 0.80f),
            onPrimaryContainer = mix(primary, black, 0.62f),
            inversePrimary = mix(primary, white, 0.45f),
            secondary = mix(primary, black, 0.15f),
            onSecondary = white,
            secondaryContainer = mix(primary, white, 0.90f),
            onSecondaryContainer = mix(primary, black, 0.45f),
            tertiary = mix(primary, black, 0.25f),
            background = mix(neutral, primary, 0.05f),
            onBackground = Color(0x2B, 0x2D, 0x2C),
            surface = white,
            onSurface = Color(0x2B, 0x2D, 0x2C),
            surfaceVariant = mix(white, primary, 0.07f),
            onSurfaceVariant = Color(0x5F, 0x5F, 0x5F),
            outline = Color(0x6E, 0x6E, 0x6E),
            outlineVariant = mix(white, primary, 0.16f),
            error = Color(0xB3, 0x26, 0x1E),
            onError = white,
            errorContainer = Color(0xF9, 0xDE, 0xDC),
            onErrorContainer = Color(0x41, 0x00, 0x02),
            scrim = black,
        )
    }
}
