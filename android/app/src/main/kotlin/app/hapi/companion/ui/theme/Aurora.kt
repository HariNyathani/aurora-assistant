package app.hapi.companion.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/**
 * Aurora Glass — the app's visual signature.
 *
 * A deep (or dawn-lit) canvas carries slow, soft aurora light. Surfaces are
 * translucent glass with a bright top rim and a prismatic lower edge; content
 * sits directly on the canvas the way a premium assistant should, and only
 * interactive or consequential regions get glass.
 *
 * The palette derives from the resolved Material scheme, so presets and
 * (optionally) Material You tint the aurora instead of fighting it. Light and
 * dark are designed separately: light is porcelain with cool dawn refractions,
 * dark is deep space with saturated skirts.
 */
@Immutable
data class AuroraPalette(
    val isDark: Boolean,
    // Canvas
    val canvasTop: Color,
    val canvasMid: Color,
    val canvasBottom: Color,
    val canvasSpotlight: Color,
    // Ambient light
    val orbPrimary: Color,
    val orbSecondary: Color,
    val orbTertiary: Color,
    val orbWarm: Color,
    // Glass
    val glassTop: Color,
    val glassBottom: Color,
    val glassTint: Color,
    val rimTop: Color,
    val rimBottom: Color,
    val rimAccent: Color,
    val specular: Color,
    val glassShadow: Color,
    val glow: Color,
    val hairline: Color,
    // Foreground accents
    val userBubbleStart: Color,
    val userBubbleEnd: Color,
    val onUserBubble: Color,
    val userBubbleRim: Color,
    // Code (deep ink in both themes — a deliberate signature contrast)
    val codeSurface: Color,
    val codeHeader: Color,
    val codeBorder: Color,
    val codeText: Color,
    val codeMuted: Color,
    // Chips and selection
    val chipFill: Color,
    val chipRim: Color,
    val selectionFill: Color,
    val selectionRim: Color,
    val scrim: Color,
    // Brand
    val brandStart: Color,
    val brandMid: Color,
    val brandEnd: Color,
) {
    val composerShape = RoundedCornerShape(28.dp)
    val cardShape = RoundedCornerShape(22.dp)
    val rowShape = RoundedCornerShape(16.dp)
    val pillShape = RoundedCornerShape(percent = 50)
}

/** The default vs. OLED dark canvases share the structure but not the blacks. */
internal fun auroraPalette(scheme: ColorScheme, dark: Boolean): AuroraPalette {
    val primary = scheme.primary
    val secondary = scheme.secondary
    val tertiary = scheme.tertiary
    val base = scheme.background
    return if (dark) {
        val top = if (base.luminance() < 0.01f) Color(0xFF000000) else lerp(base, Color(0xFF05060F), 0.65f)
        AuroraPalette(
            isDark = true,
            canvasTop = top,
            canvasMid = lerp(top, primary, 0.035f),
            canvasBottom = lerp(top, tertiary, 0.05f),
            canvasSpotlight = Color.White.copy(alpha = 0.035f),
            orbPrimary = primary.copy(alpha = 0.42f),
            orbSecondary = secondary.copy(alpha = 0.26f),
            orbTertiary = tertiary.copy(alpha = 0.34f),
            orbWarm = Color(0xFFFF6FB5).copy(alpha = 0.14f),
            glassTop = Color.White.copy(alpha = 0.105f),
            glassBottom = Color.White.copy(alpha = 0.068f),
            glassTint = primary.copy(alpha = 0.10f),
            rimTop = Color.White.copy(alpha = 0.36f),
            rimBottom = Color.White.copy(alpha = 0.08f),
            rimAccent = primary.copy(alpha = 0.30f),
            specular = Color.White.copy(alpha = 0.50f),
            glassShadow = Color.Black.copy(alpha = 0.62f),
            glow = primary.copy(alpha = 0.36f),
            hairline = Color.White.copy(alpha = 0.09f),
            userBubbleStart = Color(0xFF4E5BE8),
            userBubbleEnd = Color(0xFF8E4FE0),
            onUserBubble = Color.White,
            userBubbleRim = Color.White.copy(alpha = 0.24f),
            codeSurface = Color(0xFF0A0D1B),
            codeHeader = Color(0xFF11152A),
            codeBorder = Color(0xFF242B4A),
            codeText = Color(0xFFECEFFE),
            codeMuted = Color(0xFF98A2C8),
            chipFill = Color.White.copy(alpha = 0.06f),
            chipRim = Color.White.copy(alpha = 0.12f),
            selectionFill = primary.copy(alpha = 0.16f),
            selectionRim = primary.copy(alpha = 0.38f),
            scrim = Color(0xFF05060F).copy(alpha = 0.72f),
            brandStart = Color(0xFF5B63F0),
            brandMid = Color(0xFF9AA6FF),
            brandEnd = Color(0xFF9B4FE0),
        )
    } else {
        val top = lerp(base, Color(0xFFF8F9FE), 0.55f)
        AuroraPalette(
            isDark = false,
            canvasTop = top,
            canvasMid = lerp(top, primary, 0.035f),
            canvasBottom = lerp(top, Color(0xFFFFF4F1), 0.55f),
            canvasSpotlight = Color.White.copy(alpha = 0.55f),
            orbPrimary = primary.copy(alpha = 0.20f),
            orbSecondary = secondary.copy(alpha = 0.14f),
            orbTertiary = tertiary.copy(alpha = 0.17f),
            orbWarm = Color(0xFFFFC89B).copy(alpha = 0.22f),
            glassTop = Color.White.copy(alpha = 0.72f),
            glassBottom = Color.White.copy(alpha = 0.56f),
            glassTint = primary.copy(alpha = 0.05f),
            rimTop = Color.White.copy(alpha = 0.98f),
            rimBottom = primary.copy(alpha = 0.16f),
            rimAccent = tertiary.copy(alpha = 0.22f),
            specular = Color.White.copy(alpha = 0.95f),
            glassShadow = Color(0xFF2A3160).copy(alpha = 0.20f),
            glow = primary.copy(alpha = 0.16f),
            hairline = Color(0xFF1B2040).copy(alpha = 0.08f),
            userBubbleStart = Color(0xFF4C5CFF),
            userBubbleEnd = Color(0xFF7B4DFF),
            onUserBubble = Color.White,
            userBubbleRim = Color.White.copy(alpha = 0.38f),
            codeSurface = Color(0xFF12162A),
            codeHeader = Color(0xFF191E38),
            codeBorder = Color(0xFF2A3254),
            codeText = Color(0xFFEDF0FF),
            codeMuted = Color(0xFFA6AFD0),
            chipFill = Color.White.copy(alpha = 0.55f),
            chipRim = Color.White.copy(alpha = 0.85f),
            selectionFill = primary.copy(alpha = 0.10f),
            selectionRim = primary.copy(alpha = 0.28f),
            scrim = Color(0xFF141830).copy(alpha = 0.28f),
            brandStart = Color(0xFF4C5CFF),
            brandMid = Color(0xFF00A0B4),
            brandEnd = Color(0xFF7A4DFF),
        )
    }
}

/** Helper for the OLED branch: near-black backgrounds keep the true black. */
private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

val LocalAuroraPalette = staticCompositionLocalOf { auroraPalette(lightColorScheme(), dark = false) }

/** The Aurora Glass palette for the active theme; provided by [HapiTheme]. */
val MaterialTheme.aurora: AuroraPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalAuroraPalette.current

/** Shared spring and timing specs so every surface moves with one personality. */
object GlassMotion {
    val spring = androidx.compose.animation.core.spring<Float>(
        dampingRatio = 0.74f,
        stiffness = 420f,
    )
    val gentleSpring = androidx.compose.animation.core.spring<Float>(
        dampingRatio = 0.82f,
        stiffness = 260f,
    )
    const val ambientPeriodMillis = 42_000
    const val fastMillis = 180
    const val mediumMillis = 320
}
