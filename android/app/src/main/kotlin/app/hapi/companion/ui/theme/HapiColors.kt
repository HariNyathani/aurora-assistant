package app.hapi.companion.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Semantic color tokens that Material3's scheme does not cover: markdown,
 * code, and diff surfaces. Values mirror the web client's CSS custom
 * properties (`web/src/index.css`) for its light / dark / OLED themes so both
 * clients read the same.
 *
 * [HapiExtendedColors.warning] extends the set with the amber caution accent
 * the web renders via Tailwind's `text-amber-500`; here it splits per theme
 * so small text keeps WCAG-AA contrast (amber-700 on light, amber-400 on
 * dark/OLED). Being outside the M3 scheme also keeps it stable under dynamic
 * color, where `tertiary` follows the wallpaper.
 */
@Immutable
data class HapiExtendedColors(
    /** True for the dark and OLED sets -- drives syntax highlight themes. */
    val isDark: Boolean,
    val codeBackground: Color,
    val codeHeaderBackground: Color,
    val codeHeaderForeground: Color,
    val inlineCodeBackground: Color,
    val inlineCodeForeground: Color,
    val blockquoteBackground: Color,
    val blockquoteBar: Color,
    val blockquoteForeground: Color,
    val tableBackground: Color,
    val tableHeaderBackground: Color,
    val divider: Color,
    val diffAddBackground: Color,
    val diffAddText: Color,
    val diffRemoveBackground: Color,
    val diffRemoveText: Color,
    val diffHunkBackground: Color,
    val link: Color,
    val hint: Color,
    /** Amber caution accent for warning bands (context indicator, cautions). */
    val warning: Color,
    /**
     * Secondary reading text (iOS `textSecondary`): tool subtitles, reasoning
     * labels, status captions. Darker than [hint], which stays for
     * placeholders and disabled-looking metadata.
     */
    val textSecondary: Color,
    /** Neutral fill for inline transcript cards (tools, approvals, groups). */
    val cardSurface: Color,
    /** Composer card fill: lifts off the canvas instead of sinking into it. */
    val composerSurface: Color,
)

/** Aurora Glass light tokens: porcelain prose, deep-ink code, indigo links. */
val HapiLightExtendedColors = HapiExtendedColors(
    isDark = false,
    codeBackground = Color(0xFF12162A),
    codeHeaderBackground = Color(0xFF191E38),
    codeHeaderForeground = Color(0xFFA6AFD0),
    inlineCodeBackground = Color(0xFFEDEFFB),
    inlineCodeForeground = Color(0xFF333A5C),
    blockquoteBackground = Color(0xFFF1F3FC),
    blockquoteBar = Color(0xFF4C5CFF),
    blockquoteForeground = Color(0xFF4A5070),
    tableBackground = Color(0xFFF8F9FF),
    tableHeaderBackground = Color(0xFFEDEFFB),
    divider = Color(0x141B2040),
    diffAddBackground = Color(0xFFE3F8EC),
    diffAddText = Color(0xFF163224),
    diffRemoveBackground = Color(0xFFFFE8EC),
    diffRemoveText = Color(0xFF3C1520),
    diffHunkBackground = Color(0xFFEDEFFB),
    link = Color(0xFF4353E8),
    hint = Color(0xFF6B7194),
    // Amber-700-ish: 4.9:1 on the porcelain canvas.
    warning = Color(0xFF955A00),
    textSecondary = Color(0xFF5A5F7A),
    cardSurface = Color(0xFFF9FAFF),
    composerSurface = Color(0xFFF8F9FE),
)

/** Aurora Glass dark tokens: low-light glass, luminous links, deep ink code. */
val HapiDarkExtendedColors = HapiExtendedColors(
    isDark = true,
    codeBackground = Color(0xFF0A0D1B),
    codeHeaderBackground = Color(0xFF11152A),
    codeHeaderForeground = Color(0xFF9AA2C4),
    inlineCodeBackground = Color(0xFF1B2038),
    inlineCodeForeground = Color(0xFFE7EAFF),
    blockquoteBackground = Color(0xFF111526),
    blockquoteBar = Color(0xFF8E9BFF),
    blockquoteForeground = Color(0xFFD7DCF5),
    tableBackground = Color(0xFF0D1120),
    tableHeaderBackground = Color(0xFF151A2E),
    divider = Color(0x1AFFFFFF),
    diffAddBackground = Color(0xFF0B2A1E),
    diffAddText = Color(0xFFC9F5DD),
    diffRemoveBackground = Color(0xFF33121C),
    diffRemoveText = Color(0xFFFFD6DF),
    diffHunkBackground = Color(0xFF151A2E),
    link = Color(0xFF9AA6FF),
    hint = Color(0xFF8A91B4),
    // Amber-300: bright enough on the near-black canvas.
    warning = Color(0xFFFFC14D),
    textSecondary = Color(0xFFA9AFCB),
    cardSurface = Color(0xFF0F1322),
    composerSurface = Color(0xFF0D1120),
)

/** OLED: true black canvas, glass and hairlines carry all elevation. */
val HapiOledExtendedColors = HapiExtendedColors(
    isDark = true,
    codeBackground = Color(0xFF080910),
    codeHeaderBackground = Color(0xFF0F1120),
    codeHeaderForeground = Color(0xFF9AA2C4),
    inlineCodeBackground = Color(0xFF161A2C),
    inlineCodeForeground = Color(0xFFE7EAFF),
    blockquoteBackground = Color(0xFF0B0D17),
    blockquoteBar = Color(0xFF9AA6FF),
    blockquoteForeground = Color(0xFFD7DCF5),
    tableBackground = Color(0xFF080910),
    tableHeaderBackground = Color(0xFF0F1120),
    divider = Color(0x14FFFFFF),
    diffAddBackground = Color(0xFF08251A),
    diffAddText = Color(0xFFC9F5DD),
    diffRemoveBackground = Color(0xFF2C0F18),
    diffRemoveText = Color(0xFFFFD6DF),
    diffHunkBackground = Color(0xFF0F1120),
    link = Color(0xFF9AA6FF),
    hint = Color(0xFF8A91B4),
    warning = Color(0xFFFFC14D),
    textSecondary = Color(0xFFA9AFCB),
    cardSurface = Color(0xFF090A12),
    composerSurface = Color(0xFF0B0C16),
)

val LocalHapiExtendedColors = staticCompositionLocalOf { HapiLightExtendedColors }

/** `MaterialTheme.hapi.codeBackground` etc. -- provided by [HapiTheme]. */
val MaterialTheme.hapi: HapiExtendedColors
    @Composable
    @ReadOnlyComposable
    get() = LocalHapiExtendedColors.current
