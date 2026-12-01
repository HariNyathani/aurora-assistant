package app.hapi.companion.feature.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.hapi.companion.feature.chat.blocks.AgentTextBlockView
import app.hapi.companion.feature.chat.blocks.UserTextBlockView
import app.hapi.companion.ui.markdown.Markdown
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ui.theme.HapiTypography
import app.hapi.companion.ui.theme.ReadingColumn
import app.hapi.protocol.chat.AgentTextBlock
import app.hapi.protocol.chat.UserTextBlock
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Responsive reading-area regressions: the transcript widens on expanded
 * windows while phone and medium layouts retain their established metrics.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class CompactReadingLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun keepsThePhoneReadingColumnAndTypeScale() {
        verifyReadingLayout(compose, expectedContentWidth = 380.dp, expanded = false)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h1280dp-xxhdpi")
class MediumReadingLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun keepsTheExistingReadingCapAtMediumWidths() {
        verifyReadingLayout(compose, expectedContentWidth = 720.dp, expanded = false)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-xxhdpi")
class ExpandedReadingLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun widensTheReadingAreaAndUsesTabletTypography() {
        verifyReadingLayout(compose, expectedContentWidth = 992.dp, expanded = true)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w900dp-h1400dp-port-xxhdpi")
class PortraitReadingLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun usesTabletTypographyWithoutNarrowingThePortraitColumn() {
        verifyReadingLayout(compose, expectedContentWidth = 720.dp, expanded = true)
    }
}

private fun verifyReadingLayout(
    compose: ComposeContentTestRule,
    expectedContentWidth: Dp,
    expanded: Boolean,
) {
    compose.setContent {
        HapiTheme {
            ReadingColumn(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().testTag("reading-content")) {
                    AgentTextBlockView(
                        AgentTextBlock(
                            id = "assistant",
                            localId = null,
                            createdAt = 0,
                            invokedAt = null,
                            text = "Assistant body paragraph.",
                            meta = null,
                        ),
                    )
                    UserTextBlockView(
                        UserTextBlock(
                            id = "user",
                            localId = null,
                            createdAt = 0,
                            invokedAt = null,
                            text = "User prompt paragraph.",
                            attachments = null,
                            status = null,
                            originalText = null,
                            meta = null,
                        ),
                    )
                    Markdown("## Section heading")
                    Markdown("```kotlin\nval scaled = 42\n```")
                    Markdown("| Left column | Right column |\n| --- | --- |\n| Alpha cell | Beta cell |")
                }
            }
        }
    }
    compose.waitForIdle()

    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val content = compose.onNodeWithTag("reading-content").getUnclippedBoundsInRoot()
    assertDpEquals(expectedContentWidth, content.width, "reading content width")
    assertCentered(content, root, "reading content")

    val bodySize = if (expanded) 18f else 16f
    val bodyLine = if (expanded) 28f else 25f
    val headingSize = if (expanded) 23.625f else 21f
    val headingLine = if (expanded) 30.24f else 26.88f
    val codeSize = if (expanded) 15.1875f else 13.5f
    val codeLine = if (expanded) 22.5f else 20f
    val tableSize = if (expanded) 18f else 16f
    val tableLine = if (expanded) 28f else 24f

    assertTextStyle(compose.node("Assistant body paragraph."), bodySize, bodyLine, "assistant body")
    assertTextStyle(compose.node("User prompt paragraph."), bodySize, bodyLine, "user prompt")
    assertTextStyle(compose.node("Section heading"), headingSize, headingLine, "heading")
    assertTextStyle(compose.node("val scaled = 42"), codeSize, codeLine, "code block")
    assertTextStyle(compose.node("Alpha cell"), tableSize, tableLine, "table cell")

    val alphabet = compose.node("Alpha cell").textLayout()
    assertEquals(
        "table cells use the Manrope reading face",
        HapiTypography.sansFamily,
        alphabet.layoutInput.style.fontFamily,
    )
    assertEquals(
        "code keeps the JetBrains Mono identity",
        HapiTypography.monoFamily,
        compose.node("val scaled = 42").textLayout().layoutInput.style.fontFamily,
    )
}

private fun ComposeContentTestRule.node(text: String): SemanticsNodeInteraction =
    onNodeWithText(text, useUnmergedTree = true)

private fun assertTextStyle(
    node: SemanticsNodeInteraction,
    expectedSize: Float,
    expectedLineHeight: Float,
    label: String,
) {
    val style = node.textLayout().layoutInput.style
    assertEquals("$label font size", expectedSize, style.fontSize.value, 0.01f)
    assertEquals("$label line height", expectedLineHeight, style.lineHeight.value, 0.01f)
}

private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    return layouts.single()
}

private fun assertCentered(bounds: DpRect, root: DpRect, label: String) {
    assertDpEquals(root.centerX(), bounds.centerX(), "$label center")
}

private fun DpRect.centerX() = (left + right) / 2f

private fun assertDpEquals(expected: Dp, actual: Dp, label: String) {
    assertEquals(label, expected.value, actual.value, 0.5f)
}
