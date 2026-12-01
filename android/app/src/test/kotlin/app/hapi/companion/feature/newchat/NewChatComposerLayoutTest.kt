package app.hapi.companion.feature.newchat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.ui.theme.ComposerColumn
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Finding 6 from the independent audit: New Chat and the active conversation
 * share one composer width, independent of the transcript's reading column.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class CompactNewChatComposerLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun composerStaysInTheComposerColumnBeforeAndAfterFirstSend() {
        verifyComposerLayout(compose, expectedWidth = 380.dp)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h1280dp-xxhdpi")
class MediumNewChatComposerLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun composerUsesTheSameCappedWidthAtMediumWidths() {
        verifyComposerLayout(compose, expectedWidth = 700.dp)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-xxhdpi")
class ExpandedNewChatComposerLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun composerStaysCenteredInTheActiveChatComposerColumn() {
        verifyComposerLayout(compose, expectedWidth = 700.dp)
    }

    @Test
    fun composerKeepsItsCapAtTwoHundredPercentSystemFont() {
        compose.setContent {
            HapiTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, 2f),
                ) {
                    NewChatContent(
                        state = NewChatUiState(),
                        onOpenConversations = {},
                        onNewChat = {},
                        onAdvancedSetup = {},
                        onTextChange = {},
                        onAddAttachment = {},
                        onRemoveAttachment = {},
                        onOpenConfiguration = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val composer = compose.onNodeWithTag("new-chat-composer").getUnclippedBoundsInRoot()
        assertDpEquals(700.dp, composer.width, "composer width at 200% font")
        compose.onNodeWithTag("chat-composer-input").assertIsDisplayed()
        compose.onNodeWithTag("composer-primary").assertIsDisplayed()
    }
}

private fun verifyComposerLayout(compose: ComposeContentTestRule, expectedWidth: Dp) {
    val state = mutableStateOf(NewChatUiState())
    compose.setContent {
        HapiTheme {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    NewChatContent(
                        state = state.value,
                        onOpenConversations = {},
                        onNewChat = {},
                        onAdvancedSetup = {},
                        onTextChange = {},
                        onAddAttachment = {},
                        onRemoveAttachment = {},
                        onOpenConfiguration = {},
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) {
                    // The active conversation's bottom bar uses this same
                    // independently capped composer column.
                    ComposerColumn {
                        ChatComposer(
                            state = ComposerUiState("Active chat", isSending = false, canSteer = false),
                            onTextChange = { _, _, _ -> },
                            onSend = {},
                            onSendSteer = {},
                            onAbort = {},
                            modifier = Modifier.testTag("active-chat-composer"),
                        )
                    }
                }
            }
        }
    }
    compose.waitForIdle()

    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val active = compose.onNodeWithTag("active-chat-composer").getUnclippedBoundsInRoot()
    val before = compose.onNodeWithTag("new-chat-composer").getUnclippedBoundsInRoot()
    assertDpEquals(expectedWidth, before.width, "New Chat composer before first send")
    assertDpEquals(before.width, active.width, "New Chat and active-chat composer")
    assertCentered(before, root, "New Chat composer")
    assertCentered(
        compose.onNodeWithTag("new-chat-welcome").getUnclippedBoundsInRoot(),
        root,
        "New Chat welcome",
    )

    compose.runOnIdle {
        state.value = NewChatUiState(
            text = "First message",
            firstSend = FirstSendView(
                stage = FirstSendStage.SendFailed,
                reason = "The message was not sent.",
                retryable = true,
            ),
        )
    }
    compose.waitForIdle()

    val after = compose.onNodeWithTag("new-chat-composer").getUnclippedBoundsInRoot()
    val status = compose.onNodeWithTag("new-chat-send-status").getUnclippedBoundsInRoot()
    assertDpEquals(before.width, after.width, "New Chat composer width after first send")
    assertDpEquals(after.left, status.left, "first-send status left edge")
    assertDpEquals(after.width, status.width, "first-send status width")
    compose.onNodeWithTag("new-chat-send-retry").assertIsDisplayed()
}

private fun assertCentered(bounds: DpRect, root: DpRect, label: String) {
    assertDpEquals(root.centerX(), bounds.centerX(), "$label center")
}

private fun DpRect.centerX() = (left + right) / 2f

private fun assertDpEquals(expected: Dp, actual: Dp, label: String) {
    assertEquals(label, expected.value, actual.value, 0.5f)
}
