package app.hapi.companion.feature.history

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import java.io.File
import org.junit.Rule
import org.junit.Test

/** Emulator evidence for the drawer; synthetic sessions only, no hub contacted. */
class HistoryDrawerScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun row(
        id: String,
        title: String,
        activity: Long,
        unread: Boolean = false,
        lifecycleState: String? = null,
    ): SessionRowUi {
        val summary = SessionSummary(
            id = id,
            active = false,
            updatedAt = activity,
            createdAt = activity,
            lastUserMessageAt = activity,
            hasConversationContent = true,
            metadata = SessionSummaryMetadata(
                name = title,
                path = "/repo/$id",
                promptTitle = title,
                lifecycleState = lifecycleState,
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
        return SessionRowUi(summary, title, null, null, "pi", unread)
    }

    @Test
    fun captureDrawerLightDarkSearchAndActions() {
        val now = System.currentTimeMillis()
        val rows = listOf(
            row("s1", "Plan the November research trip", now - 2 * 60 * 1000, unread = true),
            row("s2", "Fix the login race in the Android client", now - 35 * 60 * 1000),
            row("s3", "Summarise the Pi configuration audit", now - 24 * 60 * 60 * 1000),
            row("s4", "Compare DeepSeek reasoning levels", now - 3 * 24 * 60 * 60 * 1000),
            row("s5", "Old archived migration notes", now - 20 * 24 * 60 * 60 * 1000, lifecycleState = "archived"),
        )
        val dark = mutableStateOf(false)
        val query = mutableStateOf("")

        compose.setContent {
            DisposableEffect(dark.value) {
                val transparent = android.graphics.Color.TRANSPARENT
                compose.activity.enableEdgeToEdge(
                    statusBarStyle = if (dark.value) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark.value) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                )
                onDispose {}
            }
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    Row {
                        ModalDrawerSheet {
                            val matches = rows.filter {
                                it.summary.isArchivedConversation().not() &&
                                    (query.value.isBlank() || it.title.contains(query.value, ignoreCase = true))
                            }
                            HistoryDrawerContent(
                                rows = matches,
                                searchQuery = query.value,
                                selectedSessionId = "s2",
                                showArchived = false,
                                isNewChatSelected = false,
                                isOffline = false,
                                onSearchChange = { query.value = it },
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
                        Surface(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            color = MaterialTheme.colorScheme.background,
                        ) {}
                    }
                }
            }
        }

        fun screenshot(name: String) {
            Thread.sleep(500)
            compose.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val dir = requireNotNull(instrumentation.targetContext.getExternalFilesDir("milestone3a"))
            File(dir, name).outputStream().use {
                instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }

        screenshot("01-history-drawer-light.png")
        compose.runOnIdle { dark.value = true }
        screenshot("02-history-drawer-dark.png")

        compose.runOnIdle {
            dark.value = false
            query.value = "login"
        }
        screenshot("03-search-results.png")

        compose.runOnIdle { query.value = "" }
        compose.waitForIdle()
        compose.onNodeWithTag("history-actions-s2").performClick()
        screenshot("04-conversation-actions.png")
    }
}
