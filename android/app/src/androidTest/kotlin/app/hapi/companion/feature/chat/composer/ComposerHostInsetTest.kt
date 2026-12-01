package app.hapi.companion.feature.chat.composer

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.R
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationCapsule
import app.hapi.companion.feature.chat.PiConfigurationUiState
import app.hapi.companion.ui.glass.AuroraBackground
import app.hapi.companion.ui.glass.glassTopAppBarColors
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.companion.ui.theme.ReadingColumn
import app.hapi.protocol.wire.PiSelectedModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Milestone 4.1 host-level inset contract. The composer is mounted in the
 * same edge-to-edge Scaffold shape as ChatScreen (top bar owns the status bar,
 * one safeDrawing bottom owner) instead of as a bare component, so an inset
 * regression cannot hide behind the fixture.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class ComposerHostInsetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var state: androidx.compose.runtime.MutableState<ComposerUiState>
    private val fontScale = mutableStateOf(1f)
    private var sends = 0
    private var aborts = 0
    private var attachments = 0

    private val selected = PiSelectedModel("mistral", "deepseek-v4-1-flash-1017")
    private val config = PiConfigurationUiState(
        actual = PiConfigurationActual(selected, "high", active = true, thinking = false),
        catalog = emptyList(),
        requiresReconciliation = false,
    )

    @Before
    fun edgeToEdge() {
        compose.runOnUiThread {
            compose.activity.enableEdgeToEdge()
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                @Suppress("DEPRECATION")
                compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            }
        }
        state = mutableStateOf(ComposerUiState(text = "", isSending = false, canSteer = false))
    }

    private fun mount() {
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale.value),
            ) {
                HapiTheme(darkTheme = false, dynamicColor = false) {
                    AuroraBackground(animated = false) {
                        Scaffold(
                            containerColor = androidx.compose.ui.graphics.Color.Transparent,
                            topBar = {
                                TopAppBar(
                                    colors = glassTopAppBarColors(),
                                    title = { Text("Host inset check") },
                                )
                            },
                            bottomBar = {
                                ReadingColumn {
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .windowInsetsPadding(
                                                WindowInsets.safeDrawing.only(
                                                    WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                                                ),
                                            ),
                                    ) {
                                        ChatComposer(
                                            state = state.value,
                                            onTextChange = { text, _, _ -> state.value = state.value.copy(text = text) },
                                            onSend = { sends++ },
                                            onSendSteer = {},
                                            onAbort = { aborts++ },
                                            onAddAttachment = { attachments++ },
                                            configurationCapsule = {
                                                PiConfigurationCapsule(state = config, onClick = {})
                                            },
                                        )
                                    }
                                }
                            },
                        ) { padding ->
                            Box(Modifier.fillMaxSize().padding(padding)) {
                                Text("Host content", Modifier.testTag("host-content"))
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun insets(): WindowInsetsCompat = requireNotNull(
        ViewCompat.getRootWindowInsets(compose.activity.window.decorView),
    )

    private fun bottomInset(type: Int): Float =
        insets().getInsets(type).bottom.toFloat()

    private fun rootHeight(): Float = compose.activity.window.decorView.height.toFloat()

    private fun assertAbove(tag: String, type: Int, label: String) {
        val bounds = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val limit = rootHeight() - bottomInset(type)
        assertTrue(
            "$label: $tag bottom ${bounds.bottom} must stay above inset limit $limit",
            bounds.bottom <= limit + 2f,
        )
    }

    @Test
    fun navigationBarKeepsComposerControlsReachable() {
        mount()
        assertTrue("AVD must report a navigation-bar inset", bottomInset(WindowInsetsCompat.Type.navigationBars()) > 0f)
        assertAbove("composer-primary", WindowInsetsCompat.Type.navigationBars(), "Closed keyboard")
        assertAbove("composer-add", WindowInsetsCompat.Type.navigationBars(), "Closed keyboard")
        assertAbove("chat-composer-input", WindowInsetsCompat.Type.navigationBars(), "Closed keyboard")
        // The body starts below the transparent top bar, which itself clears
        // the status bar rather than letting conversation text run under it.
        val contentTop = compose.onNodeWithTag("host-content").fetchSemanticsNode().boundsInRoot.top
        assertTrue(
            "Host content top $contentTop must clear the status bar",
            contentTop >= insets().getInsets(WindowInsetsCompat.Type.statusBars()).top,
        )
    }

    @Test
    fun imeKeepsTheWholeComposerUsable() {
        mount()
        compose.onNodeWithTag("chat-composer-input").performClick()
        compose.waitUntil(8_000) {
            insets().isVisible(WindowInsetsCompat.Type.ime())
        }
        compose.waitForIdle()

        assertTrue("Keyboard must be visible for this check", insets().isVisible(WindowInsetsCompat.Type.ime()))
        assertAbove("chat-composer-input", WindowInsetsCompat.Type.ime(), "Keyboard open")
        assertAbove("composer-add", WindowInsetsCompat.Type.ime(), "Keyboard open")
        assertAbove("composer-primary", WindowInsetsCompat.Type.ime(), "Keyboard open")
        assertAbove("pi-config-capsule", WindowInsetsCompat.Type.ime(), "Keyboard open")
        compose.onNodeWithTag("composer-primary").assertIsDisplayed()
        compose.onNodeWithTag("composer-add").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-capsule").assertIsDisplayed()
    }

    @Test
    fun multilineDraftGrowsWithoutLosingControls() {
        mount()
        val before = compose.onNodeWithTag("chat-composer-input").fetchSemanticsNode().boundsInRoot.height
        compose.onNodeWithTag("chat-composer-input").performTextInput("line one\nline two\nline three\nline four")
        compose.waitForIdle()
        val after = compose.onNodeWithTag("chat-composer-input").fetchSemanticsNode().boundsInRoot.height
        assertTrue("Multiline input must grow (before=$before after=$after)", after > before + 4f)
        compose.onNodeWithTag("composer-add").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-capsule").assertIsDisplayed()
        compose.onNodeWithTag("composer-primary").assertIsDisplayed()
        assertAbove("composer-primary", WindowInsetsCompat.Type.navigationBars(), "Multiline")
    }

    @Test
    fun largeFontKeepsControlsVisible() {
        fontScale.value = 2f
        mount()
        compose.onNodeWithTag("chat-composer-input").performTextInput("Readable at large text")
        compose.waitForIdle()
        compose.onNodeWithTag("composer-add").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-capsule").assertIsDisplayed()
        compose.onNodeWithTag("composer-primary").assertIsDisplayed()
        val rootWidth = compose.onRoot().fetchSemanticsNode().boundsInRoot.width
        val send = compose.onNodeWithTag("composer-primary").fetchSemanticsNode().boundsInRoot
        assertTrue("Send must stay inside the viewport at 200% font", send.right <= rootWidth + 1f)
    }

    @Test
    fun sendStopAndAttachmentsKeepAccessibilityContract() {
        mount()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sendLabel = context.getString(R.string.chat_composer_send)
        val stopLabel = context.getString(R.string.chat_composer_abort)

        compose.onNodeWithTag("composer-add").performClick()
        assertEquals("Add attachment must not send", 1, attachments)
        assertEquals("Add attachment must not send", 0, sends)

        compose.onNodeWithTag("chat-composer-input").performTextInput("Send this")
        compose.waitForIdle()
        compose.onNodeWithTag("composer-primary").assertContentDescriptionEquals(sendLabel).performClick()
        assertEquals("Send must fire once", 1, sends)

        compose.runOnIdle {
            state.value = ComposerUiState(text = "", isSending = false, canSteer = true)
        }
        compose.waitForIdle()
        compose.onNodeWithTag("composer-primary").assertContentDescriptionEquals(stopLabel).performClick()
        assertEquals("Stop must abort the turn", 1, aborts)

        val density = compose.activity.resources.displayMetrics.density
        val minTarget = 48.dp.value * density
        val sendBounds = compose.onNodeWithTag("composer-primary").fetchSemanticsNode().boundsInRoot
        assertTrue("Primary action must keep a 48dp target", sendBounds.width >= minTarget - 1f)
        assertTrue("Primary action must keep a 48dp target", sendBounds.height >= minTarget - 1f)
    }
}
