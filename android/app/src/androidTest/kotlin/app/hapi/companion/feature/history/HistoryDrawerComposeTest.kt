package app.hapi.companion.feature.history

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Milestone 3A drawer presentation with synthetic sessions; no hub is contacted. */
class HistoryDrawerComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun row(
        id: String,
        title: String,
        activity: Long = System.currentTimeMillis(),
        active: Boolean = false,
        lifecycleState: String? = null,
    ): SessionRowUi {
        val summary = SessionSummary(
            id = id,
            active = active,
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
        return SessionRowUi(summary, title, null, null, "pi", unread = false)
    }

    private fun content(
        rows: List<SessionRowUi>,
        query: String = "",
        selected: String? = null,
        onOpen: (String) -> Unit = {},
        onNewChat: () -> Unit = {},
        onRename: (SessionRowUi) -> Unit = {},
        onDelete: (SessionRowUi) -> Unit = {},
    ) {
        compose.setContent {
            HapiTheme {
                HistoryDrawerContent(
                    rows = rows,
                    searchQuery = query,
                    selectedSessionId = selected,
                    showArchived = false,
                    isNewChatSelected = false,
                    isOffline = false,
                    onSearchChange = {},
                    onNewChat = onNewChat,
                    onOpenSession = onOpen,
                    onShowArchivedChange = {},
                    onOpenAllSessions = {},
                    onOpenSettings = {},
                    onRename = onRename,
                    onReopen = {},
                    onArchive = {},
                    onDelete = onDelete,
                )
            }
        }
    }

    @Test
    fun titledRowsShowSelectionAndOpenTheCorrectConversation() {
        val today = System.currentTimeMillis()
        val yesterday = today - 24 * 60 * 60 * 1000
        val rows = listOf(row("s1", "Fix the login race", today), row("s2", "Research notes", yesterday))
        var opened: String? = null
        content(rows, selected = "s1", onOpen = { opened = it })

        compose.onNodeWithText("Today").assertIsDisplayed()
        compose.onNodeWithText("Yesterday").assertIsDisplayed()
        compose.onNodeWithText("Fix the login race").assertIsDisplayed()
        compose.onNodeWithTag("history-row-s1").assertIsSelected()

        compose.onNodeWithTag("history-row-s2").performClick()
        compose.runOnIdle { assertEquals("s2", opened) }
    }

    @Test
    fun searchScopeIsHonestAndResultsRender() {
        content(listOf(row("s1", "Fix the login race")), query = "login")
        compose.onNodeWithText("Searches loaded titles and metadata only").assertIsDisplayed()
        compose.onNodeWithText("Fix the login race").assertIsDisplayed()
        compose.onNodeWithText("Today").assertDoesNotExist()
    }

    @Test
    fun archivedConversationsAreKeptOutOfRecentUntilRequested() {
        val rows = listOf(
            row("live", "Live conversation"),
            row("archived", "Old archived chat", lifecycleState = "archived"),
        )
        compose.setContent {
            HapiTheme {
                val archived = androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(false)
                }
                HistoryDrawerContent(
                    rows = rows,
                    searchQuery = "",
                    selectedSessionId = null,
                    showArchived = archived.value,
                    isNewChatSelected = false,
                    isOffline = false,
                    onSearchChange = {},
                    onNewChat = {},
                    onOpenSession = {},
                    onShowArchivedChange = { archived.value = it },
                    onOpenAllSessions = {},
                    onOpenSettings = {},
                    onRename = {},
                    onReopen = {},
                    onArchive = {},
                    onDelete = {},
                )
            }
        }
        compose.onNodeWithText("Old archived chat").assertDoesNotExist()
        compose.onNodeWithTag("history-archived").performClick()
        compose.onNodeWithText("Old archived chat").assertIsDisplayed()
        compose.onNodeWithText("Live conversation").assertDoesNotExist()
    }

    @Test
    fun overflowMenuOffersExistingConversationActions() {
        val row = row("s1", "Fix the login race")
        var renamed: String? = null
        var deleted: String? = null
        content(listOf(row), onRename = { renamed = it.id }, onDelete = { deleted = it.id })

        compose.onNodeWithTag("history-actions-s1").performClick()
        compose.onNodeWithText("Rename").assertIsDisplayed()
        compose.onNodeWithText("Reopen").assertIsDisplayed()
        compose.onNodeWithText("Archive").assertIsDisplayed()
        compose.onNodeWithText("Delete").assertIsDisplayed()
        compose.onNodeWithText("Rename").performClick()
        compose.runOnIdle { assertEquals("s1", renamed) }
    }

    @Test
    fun newChatActionDoesNotNeedASession() {
        var newChat = 0
        content(emptyList(), onNewChat = { newChat++ })
        compose.onNodeWithText("No conversations yet").assertIsDisplayed()
        compose.onNodeWithTag("history-new-chat").performClick()
        compose.runOnIdle { assertEquals(1, newChat) }
    }
}
