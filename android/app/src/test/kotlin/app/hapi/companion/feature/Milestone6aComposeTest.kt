package app.hapi.companion.feature

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.ChatInteractions
import app.hapi.companion.feature.chat.LocalChatInteractions
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationUiState
import app.hapi.companion.feature.chat.blocks.UserTextBlockView
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.feature.chat.composer.PendingSchedule
import app.hapi.companion.feature.history.HistoryDrawerContent
import app.hapi.companion.feature.history.HistoryDrawerSheet
import app.hapi.companion.feature.newchat.NewChatContent
import app.hapi.companion.feature.newchat.NewChatDefaults
import app.hapi.companion.feature.newchat.NewChatUiState
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.chat.UserTextBlock
import app.hapi.protocol.wire.PiSelectedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class Milestone6aComposeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun firstSendGatesButtonAndKeyboardAndKeepsRecoveryReachable() {
        val actual = PiConfigurationActual(PiSelectedModel("mistral", "flash"), "high", active = true, thinking = false)
        val configured = NewChatDefaults(machineId = "machine", workspace = "/workspace")
        val draft = mutableStateOf(NewChatUiState(text = "Keep my draft"))
        var setupOpened = 0
        var configureOpened = 0
        var sends = 0
        compose.setContent {
            HapiTheme {
                NewChatContent(
                    state = draft.value,
                    onOpenConversations = {},
                    onNewChat = {},
                    onAdvancedSetup = { setupOpened++ },
                    onTextChange = {},
                    onAddAttachment = {},
                    onRemoveAttachment = {},
                    onOpenConfiguration = { configureOpened++ },
                    onSend = { sends++ },
                )
            }
        }
        compose.onNodeWithTag("composer-schedule").assertDoesNotExist()
        val send = compose.onNodeWithTag("composer-primary")
        val input = compose.onNodeWithTag("chat-composer-input")
        input.performClick()
        fun keyboardSubmit() = input.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }

        send.assertIsNotEnabled()
        keyboardSubmit()
        compose.runOnIdle { draft.value = draft.value.copy(defaultsSettled = true) }
        send.assertIsNotEnabled()
        keyboardSubmit()
        compose.onNodeWithTag("new-chat-advanced").assertIsDisplayed().performClick()

        compose.runOnIdle { draft.value = draft.value.copy(defaults = configured) }
        send.assertIsNotEnabled()
        keyboardSubmit()
        compose.onNodeWithText("Choose a model to send this message.").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-capsule").performClick()
        compose.runOnIdle {
            assertEquals(0, sends)
            assertEquals(1, setupOpened)
            assertEquals(1, configureOpened)
            draft.value = draft.value.copy(config = PiConfigurationUiState(actual = actual))
        }

        send.assertIsEnabled().performClick()
        keyboardSubmit()
        compose.runOnIdle { assertEquals(2, sends) }
    }

    @Test
    fun activeComposerShowsTheSelectedScheduleAndCanClearIt() {
        val schedule = mutableStateOf<PendingSchedule?>(null)
        compose.setContent {
            HapiTheme {
                ChatComposer(
                    state = ComposerUiState("Send this later", isSending = false, canSteer = false),
                    onTextChange = { _, _, _ -> },
                    onSend = {},
                    onSendSteer = {},
                    onAbort = {},
                    pendingSchedule = schedule.value,
                    onScheduleSelected = { schedule.value = it },
                    onClearSchedule = { schedule.value = null },
                )
            }
        }

        compose.onNodeWithTag("composer-schedule").performClick()
        compose.onNodeWithText("+30m").performClick()
        compose.onNodeWithTag("chat-schedule-capsule").assertIsDisplayed()
        compose.onNodeWithText("Scheduled · +30m", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(PendingSchedule.Preset("+30m"), schedule.value) }
        compose.onNodeWithContentDescription("Clear schedule").performClick()
        compose.onNodeWithTag("chat-schedule-capsule").assertDoesNotExist()
    }

    @Test
    fun lightMessageActionsUseCanvasForegroundsAndRetryHasATouchTarget() {
        verifyMessageActions(dark = false)
    }

    @Test
    fun darkMessageActionsUseCanvasForegroundsAndRetryHasATouchTarget() {
        verifyMessageActions(dark = true)
    }

    private fun verifyMessageActions(dark: Boolean) {
        var error = Color.Unspecified
        var onSurface = Color.Unspecified
        var retried: String? = null
        compose.setContent {
            HapiTheme(darkTheme = dark) {
                error = MaterialTheme.colorScheme.error
                onSurface = MaterialTheme.colorScheme.onSurface
                CompositionLocalProvider(
                    LocalChatInteractions provides ChatInteractions(
                        flavor = "pi",
                        permissionOverrides = emptyMap(),
                        resolvePermission = { _, _ -> },
                        retryFailedMessage = { retried = it },
                    ),
                ) {
                    UserTextBlockView(
                        UserTextBlock("message", "local", 0L, null, "English", null, "failed", null,
                            buildJsonObject { put("translatedFrom", "Original") }),
                    )
                }
            }
        }
        val retry = compose.onNodeWithText("Delivery failed", substring = true)
        val translation = compose.onNodeWithText("Translated", substring = true)
        assertEquals(error, retry.textLayout().layoutInput.style.color)
        assertEquals(onSurface, translation.textLayout().layoutInput.style.color)
        retry.assertHeightIsAtLeast(48.dp).performClick()
        translation.performClick()
        compose.onNodeWithText("English").assertIsDisplayed()
        compose.runOnIdle { assertEquals("local", retried) }
    }

    @Test
    fun backClosesDrawerBeforeLeavingTheConversationAndKeepsScroll() {
        val routes = mutableListOf<String?>()
        val drawerOpen = mutableListOf<Boolean>()
        val anchors = mutableListOf<Int>()
        lateinit var readState: () -> Unit
        compose.setContent {
            HapiTheme {
                val nav = rememberNavController()
                val drawer = rememberDrawerState(DrawerValue.Open)
                val transcript = rememberLazyListState(initialFirstVisibleItemIndex = 42)
                readState = {
                    routes += nav.currentDestination?.route
                    drawerOpen += drawer.isOpen
                    anchors += transcript.firstVisibleItemIndex
                }
                ModalNavigationDrawer(drawerState = drawer, drawerContent = {
                    HistoryDrawerSheet(drawer) { Text("History") }
                }) {
                    NavHost(nav, startDestination = "home") {
                        composable("home") { Text("Home", Modifier.testTag("home")) }
                        composable("conversation") {
                            LazyColumn(state = transcript) {
                                items(100) { Text("Message $it") }
                            }
                        }
                    }
                    androidx.compose.runtime.LaunchedEffect(nav) { nav.navigate("conversation") }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle {
            readState()
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
        compose.runOnIdle {
            readState()
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.onNodeWithTag("home").assertIsDisplayed()
        assertEquals(listOf("conversation", "conversation"), routes)
        assertEquals(listOf(true, false), drawerOpen)
        assertEquals(listOf(42, 42), anchors)
    }

    @Test
    fun footerKeepsAllLabelsVisibleAtTwoHundredPercent() {
        val archived = mutableStateOf(false)
        var allSessions = 0
        var settings = 0
        compose.setContent {
            HapiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Box(Modifier.width(280.dp)) {
                        HistoryDrawerContent(
                            rows = emptyList(),
                            searchQuery = "",
                            selectedSessionId = null,
                            showArchived = archived.value,
                            isNewChatSelected = false,
                            isOffline = false,
                            onSearchChange = {},
                            onNewChat = {},
                            onOpenSession = {},
                            onShowArchivedChange = { archived.value = it },
                            onOpenAllSessions = { allSessions++ },
                            onOpenSettings = { settings++ },
                            onRename = {},
                            onReopen = {},
                            onArchive = {},
                            onDelete = {},
                        )
                    }
                }
            }
        }
        for (label in listOf("All sessions", "Archived", "Settings")) {
            val node = compose.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            val layout = node.textLayout()
            assertFalse(
                "$label should fit at ${layout.layoutInput.density.fontScale}×. " +
                    "Constraints ${layout.layoutInput.constraints}, size ${layout.size}, " +
                    "paragraph ${layout.multiParagraph.width}×${layout.multiParagraph.height}, " +
                    "${layout.lineCount} lines, maxLines ${layout.layoutInput.maxLines}, " +
                    "width overflow ${layout.didOverflowWidth}, height overflow ${layout.didOverflowHeight}",
                layout.hasVisualOverflow,
            )
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
        }
        compose.onNodeWithTag("history-all-sessions").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("history-archived").assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        compose.onNodeWithTag("history-settings").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle {
            assertEquals(1, allSessions)
            assertEquals(1, settings)
        }
    }

    private fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }
}
