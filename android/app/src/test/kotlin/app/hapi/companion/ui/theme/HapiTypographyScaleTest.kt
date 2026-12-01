package app.hapi.companion.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Contract of the "Aurora Glass" type scale: Manrope carries every Material
 * slot, the reading tokens drive their anchored slots, JetBrains Mono stays
 * confined to code, and the display voice is deliberately heavy and tight.
 */
class HapiTypographyScaleTest {

    private val platformDefaults = Typography()
    private val scale = HapiTypography.scale

    @Test
    fun `body token drives the large reading slot`() {
        assertEquals(HapiTypography.body.fontSize, scale.bodyLarge.fontSize)
        assertEquals(HapiTypography.body.lineHeight, scale.bodyLarge.lineHeight)
        assertEquals(HapiTypography.body.fontFamily, scale.bodyLarge.fontFamily)
        assertEquals(FontWeight.Normal, scale.bodyLarge.fontWeight)
        assertEquals(0.05f.sp, scale.bodyLarge.letterSpacing)
    }

    @Test
    fun `caption token drives the small reading slot`() {
        assertEquals(HapiTypography.caption.fontSize, scale.bodySmall.fontSize)
        assertEquals(HapiTypography.caption.lineHeight, scale.bodySmall.lineHeight)
        assertEquals(HapiTypography.caption.fontFamily, scale.bodySmall.fontFamily)
    }

    @Test
    fun `body medium is a tighter Manrope reading style`() {
        assertEquals(14.5f.sp, scale.bodyMedium.fontSize)
        assertEquals(21.sp, scale.bodyMedium.lineHeight)
        assertEquals(HapiTypography.sansFamily, scale.bodyMedium.fontFamily)
        assertEquals(0.05f.sp, scale.bodyMedium.letterSpacing)
        assertTrue(scale.bodyMedium.letterSpacing < platformDefaults.bodyMedium.letterSpacing)
    }

    @Test
    fun `every Material slot uses the brand families`() {
        val slots = listOf(
            scale.displayLarge, scale.displayMedium, scale.displaySmall,
            scale.headlineLarge, scale.headlineMedium, scale.headlineSmall,
            scale.titleLarge, scale.titleMedium, scale.titleSmall,
            scale.bodyLarge, scale.bodyMedium, scale.bodySmall,
            scale.labelLarge, scale.labelMedium, scale.labelSmall,
        )
        slots.forEach { slot ->
            assertEquals(HapiTypography.sansFamily, slot.fontFamily)
        }
    }

    @Test
    fun `display and titles carry the heavy geometric voice`() {
        assertEquals(FontWeight.Bold, scale.displayMedium.fontWeight)
        assertEquals(FontWeight.Bold, scale.headlineSmall.fontWeight)
        assertEquals(FontWeight.Bold, scale.titleLarge.fontWeight)
        assertEquals(FontWeight.SemiBold, scale.titleMedium.fontWeight)
        assertEquals((-0.4f).sp, scale.headlineSmall.letterSpacing)
        assertEquals((-0.8f).sp, HapiTypography.display.letterSpacing)
    }

    @Test
    fun `code token stays monospaced and out of the reading slots`() {
        assertEquals(HapiTypography.monoFamily, HapiTypography.code.fontFamily)
        assertEquals(13.5f.sp, HapiTypography.code.fontSize)
        assertTrue(
            listOf(scale.bodyLarge, scale.bodyMedium, scale.bodySmall, scale.titleMedium)
                .none { it.fontFamily == HapiTypography.monoFamily },
        )
    }

    @Test
    fun `headings step down in size and stay on the reading face`() {
        val h1 = HapiTypography.heading(1)
        val h2 = HapiTypography.heading(2)
        val h3 = HapiTypography.heading(3)
        assertEquals(26.sp, h1.fontSize)
        assertEquals(21.sp, h2.fontSize)
        assertEquals(18.5f.sp, h3.fontSize)
        assertEquals(HapiTypography.sansFamily, h1.fontFamily)
        assertEquals(FontWeight.Bold, h1.fontWeight)
    }
}
