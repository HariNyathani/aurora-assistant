package app.hapi.companion.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssistantTokensTest {
    @Test fun `reference colors and geometry stay source aligned`() {
        assertEquals(Color(0xFF0A0B10), AssistantTokens.dark.background)
        assertEquals(Color(0xFF0D0D12), AssistantTokens.dark.surface)
        assertEquals(Color(0xFFF2E2DE), AssistantTokens.light.background)
        assertEquals(Color(0xFF7A5234), AssistantTokens.light.accent)
        assertEquals(Color(0xFF6B655B), AssistantTokens.light.secondaryText)
        assertEquals(24.dp, AssistantTokens.capsuleRadius)
        assertEquals(48.dp, AssistantTokens.minimumTouchTarget)
    }

    @Test fun `semantic text and controls meet WCAG contrast on actual surfaces`() {
        val light = AssistantTokens.light
        val dark = AssistantTokens.dark
        assertTrue(contrast(light.secondaryText, light.background) >= 4.5, "light secondary text")
        assertTrue(contrast(light.text, light.background) >= 4.5, "light primary text")
        assertTrue(contrast(light.error, light.background) >= 4.5, "light error text")
        assertTrue(contrast(Color.White, light.accent) >= 4.5, "Done label")
        assertTrue(contrast(dark.secondaryText, dark.surface) >= 4.5, "dark secondary text")
        assertTrue(contrast(dark.error, dark.surface) >= 4.5, "dark error text")
        assertTrue(contrast(Color.White, dark.accent) >= 4.5, "dark Done label")
        assertTrue(
            contrast(composite(light.controlBorder, light.surface), light.surface) >= 3.0,
            "light control boundary",
        )
        assertTrue(
            contrast(composite(dark.controlBorder, dark.surface), dark.surface) >= 3.0,
            "dark control boundary",
        )
    }

    private fun composite(foreground: Color, background: Color): Color {
        val a = foreground.alpha
        return Color(
            red = foreground.red * a + background.red * (1 - a),
            green = foreground.green * a + background.green * (1 - a),
            blue = foreground.blue * a + background.blue * (1 - a),
        )
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + .05) / (minOf(la, lb) + .05)
    }

    private fun luminance(color: Color): Double {
        fun channel(value: Float): Double {
            val c = value.toDouble()
            return if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
        }
        return .2126 * channel(color.red) + .7152 * channel(color.green) + .0722 * channel(color.blue)
    }
}
