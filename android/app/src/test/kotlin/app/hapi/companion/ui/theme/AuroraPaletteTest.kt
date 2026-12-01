package app.hapi.companion.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Aurora Glass derives from whatever scheme the existing theme resolution
 * picked (static, dynamic, OLED or a named preset). These pins protect that
 * contract: a preset's accent must still tint the aurora, OLED must keep a
 * true-black canvas, and the glass hierarchy must stay translucent in both
 * light and dark.
 */
class AuroraPaletteTest {

    private fun assertChannels(expected: Color, actual: Color, tolerance: Float = 0.001f) {
        assertTrue(abs(expected.red - actual.red) <= tolerance, "red: $expected vs $actual")
        assertTrue(abs(expected.green - actual.green) <= tolerance, "green: $expected vs $actual")
        assertTrue(abs(expected.blue - actual.blue) <= tolerance, "blue: $expected vs $actual")
        assertTrue(abs(expected.alpha - actual.alpha) <= tolerance, "alpha: $expected vs $actual")
    }

    @Test
    fun `static light and dark derive orbs from their own accent roles`() {
        val light = auroraPalette(LightColorScheme, dark = false)
        val dark = auroraPalette(DarkColorScheme, dark = true)

        assertEquals(false, light.isDark)
        assertEquals(true, dark.isDark)
        assertChannels(LightColorScheme.primary.copy(alpha = 0.20f), light.orbPrimary)
        assertChannels(DarkColorScheme.primary.copy(alpha = 0.42f), dark.orbPrimary)
        // The companion/tertiary roles keep the canvas from reading as one hue.
        assertChannels(LightColorScheme.secondary.copy(alpha = 0.14f), light.orbSecondary)
        assertChannels(DarkColorScheme.tertiary.copy(alpha = 0.34f), dark.orbTertiary)
    }

    @Test
    fun `oled keeps a true black canvas while standard dark lifts off it`() {
        val oled = auroraPalette(OledColorScheme, dark = true)
        val dark = auroraPalette(DarkColorScheme, dark = true)

        assertEquals(Color(0xFF000000), oled.canvasTop)
        assertEquals(0f, oled.canvasTop.luminance())
        assertTrue(dark.canvasTop.red > 0f, "standard dark must not collapse to pure black")
    }

    @Test
    fun `a named preset still tints the aurora`() {
        val scheme = ColorThemePreset.NORD.palette(dark = true).colorScheme()
        val aurora = auroraPalette(scheme, dark = true)

        assertEquals(Color(0xFF88C0D0), scheme.primary)
        assertChannels(scheme.primary.copy(alpha = 0.42f), aurora.orbPrimary)
        assertChannels(scheme.tertiary.copy(alpha = 0.34f), aurora.orbTertiary)
    }

    @Test
    fun `glass order stays translucent and layered in both themes`() {
        listOf(
            auroraPalette(LightColorScheme, dark = false),
            auroraPalette(DarkColorScheme, dark = true),
            auroraPalette(ColorThemePreset.MATRIX.palette(dark = true).colorScheme(), dark = true),
        ).forEach { palette ->
            val label = "dark=${palette.isDark}"
            assertTrue(palette.glassTop.alpha > palette.glassBottom.alpha, label)
            assertTrue(palette.rimTop.alpha > palette.rimBottom.alpha, label)
            assertTrue(palette.specular.alpha > 0f, label)
            assertTrue(palette.glassTop.alpha < 1f && palette.glassBottom.alpha < 1f, label)
            assertTrue(palette.scrim.alpha < 1f, label)
            assertTrue(palette.glassShadow.alpha in 0f..1f, label)
        }
    }

    @Test
    fun `light glass is more opaque than dark glass`() {
        val light = auroraPalette(LightColorScheme, dark = false)
        val dark = auroraPalette(DarkColorScheme, dark = true)

        assertTrue(light.glassTop.alpha > dark.glassTop.alpha)
        assertTrue(light.glassBottom.alpha > dark.glassBottom.alpha)
        // The user bubble is the one deliberately saturated surface in both.
        assertChannels(Color.White, light.onUserBubble)
        assertChannels(Color.White, dark.onUserBubble)
    }
}
