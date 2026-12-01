package app.hapi.companion.feature.history

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.hapi.companion.feature.sessions.InMemorySessionListOrderStore
import app.hapi.companion.feature.sessions.SessionListViewModel
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.sse.SseSubscriptionKey
import app.hapi.data.store.LastSeenStore
import app.hapi.data.store.MachineListStore
import app.hapi.data.store.SessionListStore
import app.hapi.protocol.wire.Machine
import app.hapi.protocol.wire.SessionListOrder
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import app.hapi.protocol.wire.SyncEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The VM-backed drawer reuses the session list search and action paths. */
class HistoryDrawerHostTest {
    @get:Rule val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private class FakeSessions : SessionListStore {
        val backing = MutableStateFlow<List<SessionSummary>>(emptyList())
        override val sessions: StateFlow<List<SessionSummary>> = backing
        val calls = mutableListOf<String>()
        override suspend fun refresh() {}
        override fun scheduleRefresh() {}
        override suspend fun fullResync() {}
        override fun applySessionEvent(scope: SseSubscriptionKey, event: SyncEvent) {}
        override suspend fun setPinMode(sessionId: String, mode: String) {}
        override suspend fun archiveSession(sessionId: String) { calls += "archive:$sessionId" }
        override suspend fun renameSession(sessionId: String, name: String) { calls += "rename:$sessionId:$name" }
        override suspend fun deleteSession(sessionId: String) { calls += "delete:$sessionId" }
        override suspend fun reopenSession(sessionId: String): app.hapi.protocol.wire.ReopenSessionResponse {
            calls += "reopen:$sessionId"
            return app.hapi.protocol.wire.ReopenSessionResponse(sessionId = sessionId, resumed = true)
        }
    }

    private class FakeMachines : MachineListStore {
        override val machines: StateFlow<List<Machine>> = MutableStateFlow(emptyList())
        override suspend fun refresh() {}
        override fun scheduleRefresh() {}
        override fun applyMachineEvent(event: SyncEvent.MachineUpdated) {}
    }

    private fun summary(id: String, title: String, activity: Long): SessionSummary = SessionSummary(
        id = id,
        active = false,
        updatedAt = activity,
        createdAt = activity,
        lastUserMessageAt = activity,
        hasConversationContent = true,
        metadata = SessionSummaryMetadata(name = title, path = "/repo/$id", promptTitle = title),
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

    @Test
    fun searchUsesLoadedTitlesAndRenameUsesTheExistingDialog() {
        val store = FakeSessions()
        val now = System.currentTimeMillis()
        store.backing.value = listOf(
            summary("s1", "Fix the login race", now),
            summary("s2", "Research notes", now - 1000),
        )
        val viewModel = SessionListViewModel(
            sessionStore = store,
            machineStore = FakeMachines(),
            lastSeenStore = LastSeenStore(scope),
            scope = scope,
            hubKey = "test",
            orderStore = InMemorySessionListOrderStore(SessionListOrder.Base),
        )
        var opened: String? = null
        compose.setContent {
            HapiTheme {
                Surface(Modifier.fillMaxSize()) {
                    HistoryDrawer(
                        viewModel = viewModel,
                        selectedSessionId = null,
                        isNewChatSelected = false,
                        open = false,
                        onNewChat = {},
                        onOpenSession = { opened = it },
                        onOpenAllSessions = {},
                        onOpenSettings = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Fix the login race").assertIsDisplayed()
        compose.onNodeWithTag("history-search").performTextInput("login")
        compose.waitForIdle()
        compose.onNodeWithText("Fix the login race").assertIsDisplayed()
        compose.onNodeWithText("Research notes").assertDoesNotExist()

        compose.onNodeWithTag("history-actions-s1").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Rename session").assertIsDisplayed()
        // The prefilled title is confirmed unchanged; the store still receives
        // the explicit rename (which the API sends with titleLocked:true).
        compose.onNodeWithText("Rename").performClick()
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(listOf("rename:s1:Fix the login race"), store.calls)
        }
    }
}
