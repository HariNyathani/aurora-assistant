package app.hapi.companion.feature.visual

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.feature.chat.ChatHeaderUi
import app.hapi.companion.feature.chat.ChatUiState
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationSheet
import app.hapi.companion.feature.chat.PiConfigurationUiState
import app.hapi.companion.feature.chat.PiConfigurationCapsule
import app.hapi.companion.feature.chat.blocks.ToolCallBlockView
import app.hapi.companion.feature.chat.blocks.UserTextBlockView
import app.hapi.companion.feature.chat.blocks.previewToolCall
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.feature.history.HistoryDrawerContent
import app.hapi.companion.feature.newchat.NewChatContent
import app.hapi.companion.feature.newchat.NewChatDefaults
import app.hapi.companion.feature.newchat.NewChatUiState
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.companion.ui.theme.HapiTypography
import app.hapi.companion.ui.theme.aurora
import app.hapi.companion.ui.theme.hapi
import app.hapi.data.store.ChatHistoryPagingState
import app.hapi.protocol.chat.AgentReasoningBlock
import app.hapi.protocol.chat.AgentTextBlock
import app.hapi.protocol.chat.ChatAttachment
import app.hapi.protocol.chat.ToolState
import app.hapi.protocol.chat.UserTextBlock
import app.hapi.protocol.chat.VisibleChatBlock
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import app.hapi.companion.feature.chat.ChatTranscript
import app.hapi.companion.ui.glass.AuroraBackground
import app.hapi.companion.ui.glass.GlassIconButton
import app.hapi.companion.ui.glass.glassTopAppBarColors
import app.hapi.companion.ui.theme.HapiTheme
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Rule
import org.junit.Test

/**
 * Milestone 4 visual evidence: synthetic data only, no hub is contacted.
 * These screenshots are inspected and iterated as part of the design work —
 * they are not a golden-image assertion suite.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
class Milestone4VisualTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @org.junit.Before
    fun edgeToEdge() {
        compose.runOnUiThread { compose.activity.enableEdgeToEdge() }
    }

    private val catalog = listOf(
        PiModelSummary(
            "mistral", "deepseek-v4-1-flash-1017", "DeepSeek Flash",
            reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "low" to "low", "high" to "high", "max" to "max"),
        ),
        PiModelSummary(
            "anthropic", "claude-sonnet-example", "Claude Sonnet",
            reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high"),
        ),
    )
    private val selected = PiSelectedModel("mistral", "deepseek-v4-1-flash-1017")
    private val config = PiConfigurationUiState(
        actual = PiConfigurationActual(selected, "high", active = true, thinking = false),
        catalog = catalog,
        requiresReconciliation = false,
    )

    @Test
    fun newChatLightAndDark() {
        val dark = mutableStateOf(false)
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                AuroraBackground(animated = false) {
                    NewChatContent(
                        state = NewChatUiState(
                            defaults = NewChatDefaults(machineId = "m1", machineLabel = "devbox", workspace = "/home/demo/aurora-workspace"),
                            defaultsSettled = true,
                            config = config,
                        ),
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
        screen("01-home-light.png")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("02-home-dark.png")
    }

    @Test
    fun conversationLightDarkAndKeyboard() {
        val dark = mutableStateOf(false)
        val composer = mutableStateOf(
            ComposerUiState(text = "", isSending = false, canSteer = false),
        )
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                AuroraBackground(animated = false) {
                    ConversationSheet(
                        composer = composer.value,
                        capsule = {
                            PiConfigurationCapsule(state = config, onClick = {})
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        screen("03-conversation-light.png")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("04-conversation-dark.png")

        compose.runOnIdle {
            dark.value = false
            composer.value = composer.value.copy(text = "Summarize the findings and cite the sources.")
        }
        compose.waitForIdle()
        compose.onNodeWithTag("chat-composer-input").performClick()
        compose.waitForIdle()
        Thread.sleep(900)
        screen("05-composer-keyboard.png")
    }

    @Test
    fun generationAndStopComposer() {
        compose.setContent {
            HapiTheme(darkTheme = true, dynamicColor = false) {
                AuroraBackground(animated = false) {
                    Column(Modifier.fillMaxSize()) {
                        Spacer(Modifier.weight(1f))
                        ChatComposer(
                            state = ComposerUiState(text = "", isSending = false, canSteer = true),
                            onTextChange = { _, _, _ -> },
                            onSend = {},
                            onSendSteer = {},
                            onAbort = {},
                            configurationCapsule = { PiConfigurationCapsule(state = config, onClick = {}) },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        screen("06-generating-stop.png")
    }

    @Test
    fun historyDrawerLightAndDark() {
        val dark = mutableStateOf(false)
        val rows = mutableListOf<SessionRowUi>()
        val now = System.currentTimeMillis()
        for (i in 1..5) {
            val summary = SessionSummary(
                id = "s$i",
                active = false,
                updatedAt = now - i * 3_600_000L,
                createdAt = now - i * 3_600_000L,
                lastUserMessageAt = now - i * 3_600_000L,
                hasConversationContent = true,
                metadata = SessionSummaryMetadata(
                    name = listOf(
                        "Aurora Glass design review",
                        "Fix the streaming truncation bug",
                        "Research: coastal erosion sources",
                        "Plan the November research trip",
                        "Release checklist and rollback",
                    )[i - 1],
                    path = "/home/demo/aurora-workspace",
                    promptTitle = "Conversation $i",
                ),
                metadataVersion = 1,
                agentStateVersion = 0,
                todosUpdatedAt = 0,
                pendingRequestsCount = 0,
                pendingRequestKinds = emptyList(),
                pendingRequests = emptyList(),
                backgroundTaskCount = 0,
                futureScheduledMessageCount = 0,
                nextScheduledAt = null,
                attachedJob = null,
                attachedJobUpdatedAt = 0,
                model = null,
                modelReasoningEffort = null,
                effort = null,
            )
            rows += SessionRowUi(summary, summary.metadata!!.name!!, null, null, "pi", unread = i == 1)
        }
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                AuroraBackground(animated = false) {
                    Row(Modifier.fillMaxSize()) {
                        ModalDrawerSheet(
                            drawerContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            drawerContentColor = MaterialTheme.colorScheme.onSurface,
                            drawerShape = androidx.compose.foundation.shape.RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp),
                        ) {
                            HistoryDrawerContent(
                                rows = rows,
                                searchQuery = "",
                                selectedSessionId = "s1",
                                showArchived = false,
                                isNewChatSelected = false,
                                isOffline = false,
                                onSearchChange = {},
                                onNewChat = {},
                                onOpenSession = {},
                                onShowArchivedChange = {},
                                onOpenAllSessions = {},
                                onOpenSettings = {},
                                onRename = {},
                                onReopen = {},
                                onArchive = {},
                                onDelete = {},
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight())
                    }
                }
            }
        }
        compose.waitForIdle()
        screen("07-drawer-light.png")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("08-drawer-dark.png")
    }

    @Test
    fun settingsAndAttachments() {
        val dark = mutableStateOf(false)
        val showSettings = mutableStateOf(true)
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                AuroraBackground(animated = false) {
                    if (showSettings.value) {
                        app.hapi.companion.feature.settings.SettingsHubContent(
                            entries = app.hapi.companion.feature.settings.SettingsHubCatalog
                                .visibleEntries(app.hapi.companion.feature.settings.SettingsHubState(isOwner = true)),
                            onOpenCategory = {},
                            onBack = {},
                        )
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Spacer(Modifier.weight(1f))
                            ChatComposer(
                                state = ComposerUiState(text = "", isSending = false, canSteer = false),
                                onTextChange = { _, _, _ -> },
                                onSend = {},
                                onSendSteer = {},
                                onAbort = {},
                                configurationCapsule = { PiConfigurationCapsule(state = config, onClick = {}) },
                                attachments = listOf(
                                    app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi(
                                        id = "a1", filename = "screenshot.png", mimeType = "image/png",
                                        sizeBytes = 1_843_200, previewBytes = null,
                                        status = app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus.Ready,
                                    ),
                                    app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi(
                                        id = "a2", filename = "sources.pdf", mimeType = "application/pdf",
                                        sizeBytes = 2_411_000, previewBytes = null,
                                        status = app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus.Ready,
                                    ),
                                    app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi(
                                        id = "a3", filename = "broken.png", mimeType = "image/png",
                                        sizeBytes = 904_000, previewBytes = null,
                                        status = app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus.Failed,
                                    ),
                                ),
                                onAddAttachment = {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        screen("12-settings-light.png")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("13-settings-dark.png")
        compose.runOnIdle { dark.value = false; showSettings.value = false }
        compose.waitForIdle()
        screen("14-attachments-light.png")
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("15-attachments-dark.png")
    }

    @Test
    fun configureSheetAndPickers() {
        val dark = mutableStateOf(false)
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                AuroraBackground(animated = false) {}
                PiConfigurationSheet(
                    state = config.copy(
                        draft = app.hapi.companion.feature.chat.PiConfigurationDraft(
                            config.actual!!, selected, "high",
                        ),
                    ),
                    onDismiss = {},
                    onOpenDraft = {},
                    onSelectModel = {},
                    onSelectEffort = {},
                    onApply = {},
                    onVerify = {},
                    onRetryCatalog = {},
                )
            }
        }
        compose.waitForIdle()
        Thread.sleep(700)
        screen("09-configure-light.png")
        compose.onNodeWithTag("pi-config-model").performClick()
        compose.waitForIdle()
        screen("10-model-picker.png")
        compose.onNodeWithTag("pi-picker-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pi-config-effort").performClick()
        compose.waitForIdle()
        screen("11-effort-picker.png")
        compose.onNodeWithTag("pi-picker-back").performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            dark.value = true
            androidx.core.view.WindowCompat.getInsetsController(
                compose.activity.window,
                compose.activity.window.decorView,
            ).isAppearanceLightStatusBars = false
        }
        compose.waitForIdle()
        screen("16-configure-dark.png")
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    @Composable
    private fun ConversationSheet(composer: ComposerUiState, capsule: @Composable () -> Unit) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
            topBar = {
                TopAppBar(
                    colors = glassTopAppBarColors(),
                    navigationIcon = {
                        GlassIconButton(
                            icon = Icons.Default.Menu,
                            contentDescription = "Conversations",
                            onClick = {},
                            modifier = Modifier.padding(start = 10.dp),
                        )
                    },
                    title = {
                        Column(Modifier.padding(start = 4.dp)) {
                            Text("Aurora research", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "DeepSeek Flash · High",
                                style = HapiTypography.caption,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                fontSize = 12.sp,
                            )
                        }
                    },
                    actions = {
                        GlassIconButton(
                            icon = Icons.Default.Settings,
                            contentDescription = "Configure",
                            onClick = {},
                            modifier = Modifier.padding(end = 10.dp),
                        )
                    },
                )
            },
            bottomBar = {
                app.hapi.companion.ui.theme.ReadingColumn {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                            )
                            .padding(bottom = 4.dp),
                    ) {
                        ChatComposer(
                            state = composer,
                            onTextChange = { _, _, _ -> },
                            onSend = {},
                            onSendSteer = {},
                            onAbort = {},
                            configurationCapsule = capsule,
                            attachments = emptyList(),
                            onAddAttachment = {},
                        )
                    }
                }
            },
        ) { padding ->
            ChatTranscript(
                state = conversationState(),
                paging = ChatHistoryPagingState(),
                jumpToken = 0,
                jumpingLatest = false,
                onViewport = { _, _ -> },
                onLayout = { _, _ -> },
                onRetryHistory = {},
                onJumpToLatest = {},
                modifier = Modifier.padding(padding),
            )
        }
    }

    private fun conversationState(): ChatUiState = ChatUiState(
        sessionId = "visual",
        header = ChatHeaderUi("Aurora research", active = false, thinking = false, subtitle = "DeepSeek Flash · High"),
        flavor = "pi",
        basePath = "/home/demo/aurora-workspace",
        blocks = conversationBlocks(),
        permissionOverrides = emptyMap(),
        hasMore = false,
        isLoadingOlder = false,
        isSyncingTail = false,
        isInitialLoading = false,
        loadFailed = false,
        warning = null,
        tailRevision = 0,
    )

    private fun conversationBlocks(): List<VisibleChatBlock> = listOf(
        UserTextBlock(
            id = "u1", localId = null, createdAt = 1, invokedAt = 1,
            text = "Research coastal erosion and summarize the two strongest sources. Use the attached screenshot.",
            attachments = listOf(
                ChatAttachment("a1", "synthetic-screenshot.png", "image/png", 1024.0, "/uploads/a1", previewDataUrl()),
                ChatAttachment("a2", "sources.pdf", "application/pdf", 2048.0, "/uploads/a2"),
            ),
            status = null, originalText = null, meta = null,
        ),
        AgentReasoningBlock(
            id = "r1", localId = null, createdAt = 2, invokedAt = 2,
            text = "I need current sources, then I will compare the figures and cite both.",
            meta = null,
        ),
        app.hapi.protocol.chat.ToolCallBlock(
            id = "t1", localId = null, createdAt = 3, invokedAt = 3,
            tool = previewToolCall("t1", "web_search", ToolState.COMPLETED, mapOf("query" to "coastal erosion rates"))
                .tool.copy(
                    result = kotlinx.serialization.json.JsonPrimitive(
                        "Two sources found: https://example.org/report and https://example.org/dataset",
                    ),
                ),
            children = emptyList(), meta = null,
        ),
        AgentTextBlock(
            id = "a1", localId = null, createdAt = 4, invokedAt = 4,
            text = """
                ## Coastal erosion, in brief

                Both sources agree that erosion accelerated after 2015. The **synthetic** figures below are
                illustrative only; [the report](https://example.org/report) is the primary citation.

                | Metric | 2015 | 2025 |
                |---|---|---|
                | Retreat | 1.2 m/yr | 2.4 m/yr |

                ```python
                rate = retreat_per_year("synthetic-site")
                ```
            """.trimIndent(),
            model = "deepseek-v4-1-flash-1017", meta = null,
        ),
        previewToolCall("t2", "fetch_content", ToolState.RUNNING, mapOf("url" to "https://example.org/report")),
    )

    private fun screen(name: String) {
        Thread.sleep(700)
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = requireNotNull(instrumentation.targetContext.getExternalFilesDir("milestone4"))
        File(dir, name).outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun previewDataUrl(): String {
        val bitmap = Bitmap.createBitmap(360, 200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(38, 70, 83))
            drawRect(24f, 24f, 336f, 176f, Paint().apply { color = Color.rgb(224, 251, 252) })
            drawText(
                "synthetic screenshot",
                44f,
                110f,
                Paint().apply { color = Color.rgb(38, 70, 83); textSize = 28f; isAntiAlias = true },
            )
        }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        return "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
