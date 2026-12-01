package app.hapi.companion.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * Neutral (hue-free) surface ladders stay the base of every scheme so the
 * aurora, not the wallpaper, supplies color. Material You may still tint the
 * accent roles; the glass system derives its light from those accents.
 */
private fun ColorScheme.withNeutralSurfaces(dark: Boolean): ColorScheme = if (dark) {
    copy(
        background = Color(0xFF05060F),
        onBackground = Color(0xFFEEF0FF),
        surface = Color(0xFF0A0C18),
        onSurface = Color(0xFFEEF0FF),
        surfaceVariant = Color(0xFF1A1E33),
        onSurfaceVariant = Color(0xFFA9AFCB),
        surfaceTint = Color(0xFF8E9BFF),
        surfaceBright = Color(0xFF222842),
        surfaceDim = Color(0xFF05060F),
        surfaceContainerLowest = Color(0xFF04050C),
        surfaceContainerLow = Color(0xFF0A0C18),
        surfaceContainer = Color(0xFF0F1222),
        surfaceContainerHigh = Color(0xFF151A2E),
        surfaceContainerHighest = Color(0xFF1C2238),
        outline = Color(0xFF6C7396),
        outlineVariant = Color(0xFF262C46),
        inverseSurface = Color(0xFFEEF0FF),
        inverseOnSurface = Color(0xFF141728),
    )
} else {
    copy(
        background = Color(0xFFF6F7FD),
        onBackground = Color(0xFF141728),
        surface = Color(0xFFF8F9FE),
        onSurface = Color(0xFF141728),
        surfaceVariant = Color(0xFFE9EBF7),
        onSurfaceVariant = Color(0xFF565B78),
        surfaceTint = Color(0xFF4C5CFF),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFE9EBF5),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFBFBFF),
        surfaceContainer = Color(0xFFF4F5FE),
        surfaceContainerHigh = Color(0xFFEDEFFB),
        surfaceContainerHighest = Color(0xFFE6E9F8),
        outline = Color(0xFF787D9B),
        outlineVariant = Color(0xFFD9DCF0),
        inverseSurface = Color(0xFF1B1E33),
        inverseOnSurface = Color(0xFFF2F3FF),
    )
}

/**
 * Aurora Glass light scheme. The canvas is a porcelain tint that the aurora
 * lights up; cards are white glass. The accent is an electric indigo with a
 * cyan companion — chosen for a cool, precise AI feeling and WCAG-AA text on
 * every filled state.
 */
internal val LightColorScheme = lightColorScheme(
    primary = Color(0xFF4C5CFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3E6FF),
    onPrimaryContainer = Color(0xFF10143F),
    inversePrimary = Color(0xFFB9C0FF),
    secondary = Color(0xFF007A8C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFC9F6FC),
    onSecondaryContainer = Color(0xFF00323B),
    tertiary = Color(0xFF7A45D8),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF0E4FF),
    onTertiaryContainer = Color(0xFF2B0854),
    error = Color(0xFFC42B4A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE0E7),
    onErrorContainer = Color(0xFF4A0011),
).withNeutralSurfaces(dark = false)

/**
 * Aurora Glass dark scheme: near-black canvas, luminous accents, glass from
 * white at low alpha. Accent text is intentionally desaturated one step so
 * long labels stay comfortable on the dark canvas.
 */
internal val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF8E9BFF),
    onPrimary = Color(0xFF0B0D22),
    primaryContainer = Color(0xFF2A2F6B),
    onPrimaryContainer = Color(0xFFDDE0FF),
    inversePrimary = Color(0xFF4C5CFF),
    secondary = Color(0xFF4FD8E8),
    onSecondary = Color(0xFF00363D),
    secondaryContainer = Color(0xFF0D4A55),
    onSecondaryContainer = Color(0xFFC5F8FF),
    tertiary = Color(0xFFC9A6FF),
    onTertiary = Color(0xFF2A0B4A),
    tertiaryContainer = Color(0xFF4A2380),
    onTertiaryContainer = Color(0xFFF0E4FF),
    error = Color(0xFFFFB3C1),
    onError = Color(0xFF4A0015),
    errorContainer = Color(0xFF6E1730),
    onErrorContainer = Color(0xFFFFD9E0),
).withNeutralSurfaces(dark = true)

/**
 * Pure-black OLED variant: glass becomes the only elevation, and the aurora
 * is allowed to glow more strongly against the true black.
 */
internal val OledColorScheme = darkColorScheme(
    primary = Color(0xFF9AA6FF),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF232A66),
    onPrimaryContainer = Color(0xFFE3E6FF),
    secondary = Color(0xFF5FE6F4),
    onSecondary = Color(0xFF002F35),
    tertiary = Color(0xFFD4B5FF),
    onTertiary = Color(0xFF240046),
    error = Color(0xFFFFB3C1),
    onError = Color(0xFF4A0015),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF4F6FF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF4F6FF),
    surfaceVariant = Color(0xFF12141F),
    onSurfaceVariant = Color(0xFFB8BED9),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF070810),
    surfaceContainer = Color(0xFF0B0C17),
    surfaceContainerHigh = Color(0xFF10111E),
    surfaceContainerHighest = Color(0xFF151728),
    outline = Color(0xFF3E4362),
    outlineVariant = Color(0xFF22263C),
).withNeutralSurfaces(dark = true).copy(background = Color(0xFF000000), surface = Color(0xFF000000))

/** Glass-inspired geometry: generous corners, never a hard rectangle. */
internal val HapiShapes = Shapes(
    extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
    small = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    medium = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    large = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
    extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(30.dp),
)

/**
 * Which color scheme [HapiTheme] should paint, resolved from the settings
 * before any Android framework type (context, Build constants) enters the
 * picture so the ordering itself stays JVM-testable.
 */
internal sealed interface ThemeSchemeSource {
    /**
     * A named preset's palette. A preset wins over OLED, dynamic color, and
     * the static schemes — it never derives from the wallpaper — and under
     * OLED it resolves to its *dark* seed set, exactly how the web client
     * layers `data-color-theme` over `data-theme` (oled maps onto the dark
     * palette there too).
     */
    data class Preset(val palette: ThemePresetPalette) : ThemeSchemeSource

    /** The built-in pure-black OLED scheme (never combined with dynamic color). */
    data object Oled : ThemeSchemeSource

    /** Material You; [dark] picks the tone set. */
    data class Dynamic(val dark: Boolean) : ThemeSchemeSource

    /** The built-in static schemes. */
    data object StaticDark : ThemeSchemeSource
    data object StaticLight : ThemeSchemeSource
}

/**
 * The theme resolution order: `preset > oled > dynamic color > static
 * light/dark`. [supportsDynamic] stands in for
 * `Build.VERSION.SDK_INT >= Build.VERSION_CODES.S` so tests can drive the
 * full settings matrix on the JVM.
 */
internal fun resolveThemeSchemeSource(
    preset: ColorThemePreset,
    darkTheme: Boolean,
    dynamicColor: Boolean,
    oled: Boolean,
    supportsDynamic: Boolean,
): ThemeSchemeSource = when {
    preset != ColorThemePreset.DEFAULT -> ThemeSchemeSource.Preset(
        preset.palette(dark = darkTheme || oled),
    )
    oled -> ThemeSchemeSource.Oled
    dynamicColor && supportsDynamic -> ThemeSchemeSource.Dynamic(darkTheme)
    darkTheme -> ThemeSchemeSource.StaticDark
    else -> ThemeSchemeSource.StaticLight
}

@Composable
fun HapiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    oled: Boolean = false,
    preset: ColorThemePreset = ColorThemePreset.DEFAULT,
    typography: Typography = HapiTypography.scale,
    content: @Composable () -> Unit,
) {
    val schemeSource = resolveThemeSchemeSource(
        preset = preset,
        darkTheme = darkTheme,
        dynamicColor = dynamicColor,
        oled = oled,
        supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    )
    val presetPalette = (schemeSource as? ThemeSchemeSource.Preset)?.palette
    val colorScheme = when (val source = schemeSource) {
        is ThemeSchemeSource.Preset -> source.palette.colorScheme()
        ThemeSchemeSource.Oled -> OledColorScheme
        is ThemeSchemeSource.Dynamic ->
            // The resolver only emits Dynamic when the passed SDK gate says
            // the device runs Android 12+, but that guard crosses a function
            // boundary lint cannot track — keep the check local to the branch.
            // The static arms are unreachable today and fail safe if the two
            // ever disagree.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val context = LocalContext.current
                if (source.dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else if (source.dark) {
                DarkColorScheme
            } else {
                LightColorScheme
            }
        ThemeSchemeSource.StaticDark -> DarkColorScheme
        ThemeSchemeSource.StaticLight -> LightColorScheme
    }
    val baseExtendedColors = when {
        oled -> HapiOledExtendedColors
        darkTheme -> HapiDarkExtendedColors
        else -> HapiLightExtendedColors
    }
    val extendedColors = presetPalette?.extendedColors(baseExtendedColors) ?: baseExtendedColors
    val schemeIsDark = when (val source = schemeSource) {
        is ThemeSchemeSource.Preset -> darkTheme || oled
        ThemeSchemeSource.Oled -> true
        is ThemeSchemeSource.Dynamic -> source.dark
        ThemeSchemeSource.StaticDark -> true
        ThemeSchemeSource.StaticLight -> false
    }
    val aurora = remember(colorScheme, schemeIsDark) {
        auroraPalette(
            if (oled) colorScheme.withNeutralSurfaces(dark = true) else colorScheme,
            dark = schemeIsDark,
        )
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findActivityForSystemBars() ?: return@SideEffect
            // MainActivity owns enableEdgeToEdge(); this only aligns icon
            // appearance with a forced in-app theme (which may differ from the
            // system dark setting). Calling enableEdgeToEdge here would change
            // every Compose preview/test window's layout.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Transparent bars show the app's own aurora; a system
                // contrast scrim would paint an unrelated white/black strip.
                activity.window.isNavigationBarContrastEnforced = false
            }
            WindowCompat.getInsetsController(activity.window, view).apply {
                // Edge-to-edge leaves the bars transparent: the canvas
                // behind them decides icon appearance, not the system theme.
                isAppearanceLightStatusBars = !schemeIsDark
                isAppearanceLightNavigationBars = !schemeIsDark
            }
        }
    }

    CompositionLocalProvider(
        LocalHapiExtendedColors provides extendedColors,
        LocalThemeSchemeSource provides schemeSource,
        LocalAuroraPalette provides aurora,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = HapiShapes,
            content = content,
        )
    }
}

internal val LocalThemeSchemeSource = staticCompositionLocalOf<ThemeSchemeSource> { ThemeSchemeSource.StaticLight }

/**
 * Keeps conversation surfaces neutral under Material You: the wallpaper still
 * drives accent roles, but the canvas, containers and on-surface text use the
 * same neutral ladder as the static schemes. Presets and OLED are deliberate
 * palette choices and pass through unchanged.
 */
@Composable
fun NeutralChatSurfaces(content: @Composable () -> Unit) {
    val source = LocalThemeSchemeSource.current
    if (source !is ThemeSchemeSource.Dynamic) {
        content()
        return
    }
    MaterialTheme(
        colorScheme = MaterialTheme.colorScheme.withNeutralSurfaces(source.dark),
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

private tailrec fun Context.findActivityForSystemBars(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityForSystemBars()
    else -> null
}
