package app.hapi.companion.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Source-aligned reference values. Scoped to assistant components, not a second MaterialTheme. */
object AssistantTokens {
    data class Palette(
        val background: Color,
        val surface: Color,
        val accent: Color,
        val text: Color,
        val secondaryText: Color,
        val outline: Color,
        val error: Color,
        val glassStart: Color,
        val glassEnd: Color,
        val glassBorder: Color,
        /** Meaningful control boundary; composited contrast must reach 3:1. */
        val controlBorder: Color,
    )

    val light = Palette(
        Color(0xFFF2E2DE), Color(0xFFF2E2DE), Color(0xFF7A5234),
        Color(0xFF3E2723), Color(0xFF6B655B), Color(0x1A1C1A17), Color(0xFFBA1A1A),
        Color.White.copy(alpha = .35f), Color.White.copy(alpha = .10f), Color.White.copy(alpha = .50f),
        Color(0xFF7A5234).copy(alpha = .85f),
    )
    val dark = Palette(
        Color(0xFF0A0B10), Color(0xFF0D0D12), Color(0xFF7A5234),
        Color.White, Color(0xFF9E9E9E), Color(0x1AFFFFFF), Color(0xFFFFB4AB),
        Color.White.copy(alpha = .05f), Color.White.copy(alpha = .01f), Color.White.copy(alpha = .15f),
        Color.White.copy(alpha = .45f),
    )
    val capsuleRadius = 24.dp
    val sheetRadius = 32.dp
    val minimumTouchTarget = 48.dp
    val borderWidth = 1.dp
    val horizontalPadding = 24.dp
    val verticalPadding = 14.dp
    val buttonTextSize = 15.sp
    const val capsuleMotionMillis = 350
    const val capsuleStiffness = 400f
    const val capsuleDampingRatio = .7f
}
