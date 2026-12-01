package app.hapi.companion.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R

/**
 * "Aurora Glass" type system.
 *
 * Manrope (SIL OFL 1.1, `assets/licenses/Manrope-OFL.txt`) carries the product
 * identity: geometric but warm, with open counters that stay comfortable for
 * long answers. JetBrains Mono NL remains the code face (no ligatures, so
 * `!=`/`->` stay literal), and every Material slot is bound to the same two
 * families so no widget silently falls back to Roboto.
 */
object HapiTypography {
    /** Manrope, 400–800. The app's voice for prose, labels and display. */
    val sansFamily = FontFamily(
        Font(R.font.manrope_regular, FontWeight.Normal),
        Font(R.font.manrope_medium, FontWeight.Medium),
        Font(R.font.manrope_semibold, FontWeight.SemiBold),
        Font(R.font.manrope_bold, FontWeight.Bold),
        Font(R.font.manrope_extrabold, FontWeight.ExtraBold),
    )

    /** JetBrains Mono NL (SIL OFL 1.1; license in the font's name table). */
    val monoFamily = FontFamily(
        Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    )

    /**
     * Leading is distributed between lines only (iOS `lineSpacing`): the first
     * line's ascent and the last line's descent are trimmed, so block spacing
     * tokens measure the visible gap instead of hidden half-leading.
     */
    private val trimmedLeading = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    )

    /** Primary reading style: chat bubbles and long-form markdown. */
    val body = TextStyle(
        fontFamily = sansFamily,
        fontSize = 16.sp,
        lineHeight = 25.sp,
        letterSpacing = 0.05f.sp,
        fontWeight = FontWeight.Normal,
        lineHeightStyle = trimmedLeading,
        // Strict CJK breaking rules and high-quality line filling.
        lineBreak = LineBreak.Paragraph,
    )

    /** Hero greeting on the local home. */
    val display = TextStyle(
        fontFamily = sansFamily,
        fontSize = 32.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.8f).sp,
        fontWeight = FontWeight.Bold,
        lineHeightStyle = trimmedLeading,
        lineBreak = LineBreak.Paragraph,
    )

    /** Monospace style for code blocks, CLI output and diffs. */
    val code = TextStyle(
        fontFamily = monoFamily,
        fontSize = 13.5f.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.sp,
        lineHeightStyle = trimmedLeading,
    )

    /** Compact metadata style: timestamps, counters, tool subtitles. */
    val caption = TextStyle(
        fontFamily = sansFamily,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1f.sp,
        fontWeight = FontWeight.Medium,
    )

    /** Small overline labels (section headers, chips). */
    val overline = TextStyle(
        fontFamily = sansFamily,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.6f.sp,
        fontWeight = FontWeight.SemiBold,
    )

    /** Tool summary titles and similar one-line labels. */
    val rowTitle = TextStyle(
        fontFamily = sansFamily,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1f).sp,
        fontWeight = FontWeight.SemiBold,
    )

    /** Tool summary subtitles and secondary row text. */
    val rowSubtitle = TextStyle(
        fontFamily = sansFamily,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.sp,
        fontWeight = FontWeight.Normal,
    )

    /** Markdown heading by level. */
    fun heading(level: Int): TextStyle {
        val size = when (level) {
            1 -> 26f
            2 -> 21f
            3 -> 18.5f
            else -> 17f
        }
        return body.copy(
            fontSize = size.sp,
            lineHeight = (size * 1.28f).sp,
            letterSpacing = if (level <= 2) (-0.4f).sp else (-0.15f).sp,
            fontWeight = FontWeight.Bold,
        )
    }

    /** Material's stock scale; the base the app scale derives every slot from. */
    private val platformDefaults = Typography()

    /**
     * The Material type scale the whole app renders with. Every slot is bound
     * to Manrope so Material widgets and direct token consumers share one
     * type system; tracking is tightened on display/title slots where the
     * geometric face otherwise reads loose.
     */
    val scale: Typography = Typography(
        displayLarge = platformDefaults.displayLarge.copy(fontFamily = sansFamily, fontWeight = FontWeight.Bold),
        displayMedium = platformDefaults.displayMedium.copy(fontFamily = sansFamily, fontWeight = FontWeight.Bold),
        displaySmall = platformDefaults.displaySmall.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.5f).sp,
        ),
        headlineLarge = platformDefaults.headlineLarge.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.6f).sp,
        ),
        headlineMedium = platformDefaults.headlineMedium.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.5f).sp,
        ),
        headlineSmall = platformDefaults.headlineSmall.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.4f).sp,
        ),
        titleLarge = platformDefaults.titleLarge.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.Bold, letterSpacing = (-0.3f).sp,
        ),
        titleMedium = platformDefaults.titleMedium.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.15f).sp,
        ),
        titleSmall = platformDefaults.titleSmall.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp,
        ),
        bodyLarge = body,
        bodyMedium = platformDefaults.bodyMedium.copy(
            fontFamily = sansFamily, fontSize = 14.5.sp, lineHeight = 21.sp, letterSpacing = 0.05f.sp,
        ),
        bodySmall = caption,
        labelLarge = platformDefaults.labelLarge.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1f.sp,
        ),
        labelMedium = platformDefaults.labelMedium.copy(
            fontFamily = sansFamily, fontWeight = FontWeight.SemiBold, letterSpacing = 0.2f.sp,
        ),
        labelSmall = overline,
    )

    /** Assistant/user prose at the current responsive reading scale. */
    fun readingBody(scale: Float = 1f): TextStyle = if (scale <= 1f) {
        body
    } else {
        body.copy(fontSize = ExpandedBodySize.sp, lineHeight = ExpandedBodyLineHeight.sp)
    }

    /** Headings grow with the same factor as body copy. */
    fun readingHeading(level: Int, scale: Float = 1f): TextStyle {
        val base = heading(level)
        return if (scale <= 1f) base else base.copy(
            fontSize = (base.fontSize.value * scale).sp,
            lineHeight = (base.lineHeight.value * scale).sp,
        )
    }

    /** Code keeps its mono face and steps up only on the expanded reading column. */
    fun readingCode(scale: Float = 1f): TextStyle = if (scale <= 1f) {
        code
    } else {
        code.copy(
            fontSize = (code.fontSize.value * scale).sp,
            lineHeight = (code.lineHeight.value * scale).sp,
        )
    }

    /** Tables keep their compact phone metrics and follow prose on expanded windows. */
    fun readingTable(scale: Float = 1f): TextStyle = if (scale <= 1f) {
        body.copy(fontSize = 16.sp, lineHeight = 24.sp)
    } else {
        readingBody(scale)
    }
}

/**
 * Shared conversation geometry. Compact windows keep the established 752dp
 * cap; wider windows target 80% of the available width and stop at 1120dp.
 * The composer has its own, deliberately narrower cap so controls stay close
 * together without shrinking the transcript.
 */
internal val CompactReadingMaxWidth = 752.dp
internal val ExpandedReadingMinWidth = 840.dp
internal val ExpandedReadingMaxWidth = 1120.dp
internal val ComposerMaxWidth = 700.dp
internal val ReadingHorizontalGutter = 16.dp
internal const val ExpandedReadingFraction = 0.8f
internal const val ExpandedBodyScale = 1.125f
internal const val ExpandedBodySize = 18f
internal const val ExpandedBodyLineHeight = 28f

/** Set by [ReadingColumn] so Markdown and message blocks scale together. */
val LocalReadingTextScale = staticCompositionLocalOf { 1f }

internal fun readingColumnWidth(available: Dp): Dp =
    minOf(available, maxOf(CompactReadingMaxWidth, available * ExpandedReadingFraction), ExpandedReadingMaxWidth)

internal fun composerColumnWidth(available: Dp): Dp =
    minOf(available, ComposerMaxWidth + ReadingHorizontalGutter * 2)

internal fun readingTextScale(available: Dp): Float =
    if (available >= ExpandedReadingMinWidth) ExpandedBodyScale else 1f

/** Owns the minimum margins; children measure against this column, not the display. */
@Composable
fun ReadingColumn(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val columnWidth = readingColumnWidth(maxWidth)
        CompositionLocalProvider(LocalReadingTextScale provides readingTextScale(maxWidth)) {
            Box(
                Modifier.widthIn(max = columnWidth).fillMaxWidth().padding(horizontal = ReadingHorizontalGutter),
                content = content,
            )
        }
    }
}

/**
 * Centers the composer independently of the transcript. The 700dp cap applies
 * to the composer card; 16dp gutters sit outside it, preserving phone insets.
 */
@Composable
fun ComposerColumn(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val columnWidth = composerColumnWidth(maxWidth)
        Box(
            Modifier.widthIn(max = columnWidth).fillMaxWidth().padding(horizontal = ReadingHorizontalGutter),
            content = content,
        )
    }
}
