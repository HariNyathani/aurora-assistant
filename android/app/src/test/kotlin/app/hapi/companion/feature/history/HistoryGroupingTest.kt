package app.hapi.companion.feature.history

import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryGroupingTest {
    private val zone = ZoneId.of("UTC")
    private val now = Instant.parse("2026-03-10T12:00:00Z").toEpochMilli()

    private fun at(text: String): Long = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    private fun row(
        id: String,
        createdAt: Long? = null,
        lastUserMessageAt: Long? = null,
        updatedAt: Long = 0,
        lifecycleState: String? = null,
    ): SessionRowUi {
        val summary = SessionSummary(
            id = id,
            active = false,
            updatedAt = updatedAt,
            createdAt = createdAt,
            lastUserMessageAt = lastUserMessageAt,
            hasConversationContent = true,
            metadata = SessionSummaryMetadata(
                name = id,
                path = "/repo/$id",
                promptTitle = "Title $id",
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
        return SessionRowUi(
            summary = summary,
            title = id,
            subtitle = null,
            meta = null,
            flavor = "pi",
            unread = false,
        )
    }

    @Test
    fun `activity uses last user message then creation and ignores metadata churn`() {
        val today = at("2026-03-10T09:00:00Z")
        val oldMessage = at("2026-02-01T09:00:00Z")
        val created = at("2026-02-01T08:00:00Z")
        assertEquals(today, historyActivityAt(row("now", createdAt = oldMessage, lastUserMessageAt = today).summary))
        assertEquals(created, historyActivityAt(row("created", createdAt = created).summary))
        // A rename/updatedAt bump today must not move an old conversation into Today.
        assertEquals(
            oldMessage,
            historyActivityAt(row("renamed", createdAt = oldMessage, lastUserMessageAt = oldMessage, updatedAt = today).summary),
        )
    }

    @Test
    fun `periods are today yesterday previous seven days and earlier`() {
        assertEquals(HistoryPeriod.Today, historyPeriodOf(at("2026-03-10T01:00:00Z"), now, zone))
        assertEquals(HistoryPeriod.Yesterday, historyPeriodOf(at("2026-03-09T23:59:00Z"), now, zone))
        assertEquals(HistoryPeriod.PreviousSevenDays, historyPeriodOf(at("2026-03-04T12:00:00Z"), now, zone))
        assertEquals(HistoryPeriod.Earlier, historyPeriodOf(at("2026-03-03T12:00:00Z"), now, zone))
    }

    @Test
    fun `groups are ordered and rows are newest first with id ties`() {
        val rows = listOf(
            row("old", lastUserMessageAt = at("2026-02-01T09:00:00Z")),
            row("todayB", lastUserMessageAt = at("2026-03-10T08:00:00Z")),
            row("yesterday", lastUserMessageAt = at("2026-03-09T09:00:00Z")),
            row("todayA", lastUserMessageAt = at("2026-03-10T08:00:00Z")),
        )
        val groups = groupHistoryRows(rows, now, zone)
        assertEquals(listOf(HistoryPeriod.Today, HistoryPeriod.Yesterday, HistoryPeriod.Earlier), groups.map { it.first })
        val today = groups.first().second
        assertEquals(listOf("todayA", "todayB"), today.map { it.id })
    }

    @Test
    fun `only the hub lifecycle marker counts as archived`() {
        assertTrue(row("a", lifecycleState = "archived").summary.isArchivedConversation())
        assertFalse(row("b").summary.isArchivedConversation())
    }

    @Test
    fun `primary history shows stopped conversations, not only running ones`() {
        // HAPI marks every stopped wrapper lifecycleState=archived (normal
        // exit, Ctrl-C, kill, crash, hub restart), so the primary drawer must
        // mirror the web sidebar and show the whole corpus: an ordinary
        // conversation must not disappear just because its process stopped.
        val stopped = row("stopped", lifecycleState = "archived")
        val running = row("running", lifecycleState = "running")
        val unstopped = row("plain")
        val visible = visibleHistoryRows(listOf(stopped, running, unstopped), showArchivedOnly = false)
        assertEquals(listOf("stopped", "running", "plain"), visible.map { it.id })
    }

    @Test
    fun `archived toggle keeps the stopped-only lens`() {
        val stopped = row("stopped", lifecycleState = "archived")
        val running = row("running", lifecycleState = "running")
        val visible = visibleHistoryRows(listOf(stopped, running), showArchivedOnly = true)
        assertEquals(listOf("stopped"), visible.map { it.id })
    }
}
