package app.hapi.protocol.patch

import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.AgentStateRequest
import app.hapi.protocol.wire.PiSelectedModel
import app.hapi.protocol.wire.Session
import app.hapi.protocol.wire.SessionMetadata
import app.hapi.protocol.wire.SessionReadState
import app.hapi.protocol.wire.TodoItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * R13: a whole-row detail snapshot merges by *its own* version domains.
 * These pin the reducer the store uses for `GET /sessions/:id` and for
 * full-session SSE payloads (the store-level ordering cases live in
 * `SessionStoreTest`).
 */
class SessionDetailMergeTest {

    private fun session(
        metadataVersion: Long = 1,
        agentStateVersion: Long = 1,
        todosUpdatedAt: Long? = 0,
        metadata: SessionMetadata? = null,
        agentState: AgentState? = null,
        todos: List<TodoItem>? = null,
        model: String? = null,
        effort: String? = null,
        modelReasoningEffort: String? = null,
        updatedAt: Long = 100,
        active: Boolean = true,
        backgroundTaskCount: Int? = null,
    ): Session = Session(
        id = "s1",
        namespace = "default",
        seq = 1,
        createdAt = 10,
        updatedAt = updatedAt,
        active = active,
        activeAt = updatedAt,
        metadata = metadata,
        metadataVersion = metadataVersion,
        agentState = agentState,
        agentStateVersion = agentStateVersion,
        thinking = false,
        thinkingAt = 0,
        todos = todos,
        todosUpdatedAt = todosUpdatedAt,
        model = model,
        modelReasoningEffort = modelReasoningEffort,
        effort = effort,
        backgroundTaskCount = backgroundTaskCount,
    )

    private fun metadata(
        name: String? = null,
        promptTitle: String? = null,
        titleLocked: Boolean? = null,
        provider: String? = null,
        modelId: String? = null,
    ) = SessionMetadata(
        path = "/workspace",
        host = "host",
        name = name,
        promptTitle = promptTitle,
        titleLocked = titleLocked,
        flavor = "pi",
        piSelectedModel = provider?.let { PiSelectedModel(it, modelId!!) },
    )

    private fun request(id: String) = AgentStateRequest(tool = "Bash", createdAt = 1)

    @Test
    fun `older REST metadata cannot overwrite newer SSE metadata - later observation keeps its row`() {
        val cached = session(
            metadataVersion = 8,
            metadata = metadata(name = "Locked title", promptTitle = "First prompt", titleLocked = true),
        )
        val rest = session(
            metadataVersion = 7,
            metadata = metadata(name = "Old title", promptTitle = null, titleLocked = false),
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = false)

        assertEquals(8, merged.metadataVersion)
        assertEquals("Locked title", merged.metadata?.name)
        assertEquals("First prompt", merged.metadata?.promptTitle)
        assertEquals(true, merged.metadata?.titleLocked)
    }

    @Test
    fun `a newer REST metadata observation is still applicable after a same-row SSE patch`() {
        // The SSE observation landed mid-read but carried no metadata write.
        val cached = session(
            metadataVersion = 7,
            metadata = metadata(name = "Before rename"),
            backgroundTaskCount = 2,
        )
        val rest = session(metadataVersion = 8, metadata = metadata(name = "Renamed elsewhere"))

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = false)

        assertEquals(8, merged.metadataVersion)
        assertEquals("Renamed elsewhere", merged.metadata?.name)
        // The later observation still owns the unrelated flat fields.
        assertEquals(2, merged.backgroundTaskCount)
    }

    @Test
    fun `each versioned domain merges against its own watermark`() {
        val cached = session(
            metadataVersion = 9,
            metadata = metadata(name = "Newest title"),
            agentStateVersion = 2,
            agentState = AgentState(requests = mapOf("old" to request("old"))),
            todosUpdatedAt = 0,
            todos = null,
        )
        val rest = session(
            metadataVersion = 4,
            metadata = metadata(name = "Stale title"),
            agentStateVersion = 5,
            agentState = AgentState(requests = mapOf("new" to request("new"))),
            todosUpdatedAt = 30,
            todos = listOf(TodoItem(content = "ship", status = "in_progress")),
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = true)

        // The single `updatedAt`-style clock decides nothing here: metadata is
        // older in REST, agent state and todos are newer.
        assertEquals("Newest title", merged.metadata?.name)
        assertEquals(9, merged.metadataVersion)
        assertEquals(5, merged.agentStateVersion)
        assertEquals(setOf("new"), merged.agentState?.requests?.keys)
        assertEquals(30, merged.todosUpdatedAt)
        assertEquals("ship", merged.todos?.single()?.content)
    }

    @Test
    fun `partial observations preserve unrelated fields`() {
        val cached = session(
            metadataVersion = 3,
            metadata = metadata(name = "Kept", promptTitle = "Kept prompt"),
            agentStateVersion = 3,
            agentState = AgentState(requests = mapOf("r1" to request("Bash"))),
            todosUpdatedAt = 7,
            todos = listOf(TodoItem(content = "kept todo", status = "pending")),
            model = "flash",
            effort = "high",
            backgroundTaskCount = 4,
            updatedAt = 500,
        )
        // A snapshot that simply does not carry the versioned domains.
        val rest = session(
            metadataVersion = 0,
            metadata = null,
            agentStateVersion = 0,
            agentState = null,
            todosUpdatedAt = null,
            todos = null,
            backgroundTaskCount = 4,
            updatedAt = 100,
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = true)

        assertEquals("Kept", merged.metadata?.name)
        assertEquals("Kept prompt", merged.metadata?.promptTitle)
        assertEquals("Bash", merged.agentState?.requests?.get("r1")?.tool)
        assertEquals("kept todo", merged.todos?.single()?.content)
        assertEquals(7, merged.todosUpdatedAt)
        assertEquals("flash", merged.model)
        assertEquals("high", merged.effort)
        // Monotonic clocks never rewind to the older snapshot.
        assertEquals(500, merged.updatedAt)
        assertEquals(500, merged.activeAt)
    }

    @Test
    fun `newer provider-qualified model and effort observation is preserved with its pair`() {
        val cached = session(
            metadataVersion = 2,
            metadata = metadata(provider = "provider-p", modelId = "shared"),
            model = "shared",
            effort = "high",
            modelReasoningEffort = "high",
        )
        val rest = session(
            metadataVersion = 3,
            metadata = metadata(provider = "provider-q", modelId = "shared"),
            model = "shared",
            effort = "low",
            modelReasoningEffort = "low",
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = true)

        assertEquals("provider-q", merged.metadata?.piSelectedModel?.provider)
        assertEquals("shared", merged.model)
        assertEquals("low", merged.effort)
        assertEquals("low", merged.modelReasoningEffort)
    }

    @Test
    fun `newer provider metadata is never combined with an unrelated provider's effort`() {
        // REST carries the newer provider but its flat model is still the the
        // previous provider's placeholder, so its flat pair is not coherent.
        val cached = session(
            metadataVersion = 2,
            metadata = metadata(provider = "provider-p", modelId = "p-model"),
            model = "p-model",
            effort = "high",
            modelReasoningEffort = "high",
        )
        val rest = session(
            metadataVersion = 3,
            metadata = metadata(provider = "provider-q", modelId = "q-model"),
            model = "p-model",
            effort = "high",
            modelReasoningEffort = "high",
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = false)

        assertEquals("provider-q", merged.metadata?.piSelectedModel?.provider)
        // The flat pair is not attributed to provider-q: it stays the later
        // observation's evidence, and the UI's coherence check reports
        // `model = null` instead of a confirmed pair.
        assertEquals("p-model", merged.model)
        assertEquals("high", merged.effort)
    }

    @Test
    fun `newer coherent REST flat pair is adopted when the SSE row kept an older provider`() {
        val cached = session(
            metadataVersion = 2,
            metadata = metadata(provider = "provider-p", modelId = "p-model"),
            model = "p-model",
            effort = "high",
            modelReasoningEffort = "high",
        )
        val rest = session(
            metadataVersion = 3,
            metadata = metadata(provider = "provider-q", modelId = "q-model"),
            model = "q-model",
            effort = "low",
            modelReasoningEffort = "low",
        )

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = false)

        assertEquals("provider-q", merged.metadata?.piSelectedModel?.provider)
        assertEquals("q-model", merged.model)
        assertEquals("low", merged.effort)
        assertEquals("low", merged.modelReasoningEffort)
    }

    @Test
    fun `content revision and read state merge independently of the display clocks`() {
        val cached = session(updatedAt = 900)
            .copy(contentRevision = 12, readState = SessionReadState(readRevision = 20, version = 4))
        val rest = session(updatedAt = 100)
            .copy(contentRevision = 15, readState = SessionReadState(readRevision = 25, version = 6))

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = true)

        assertEquals(15, merged.contentRevision)
        assertEquals(6, merged.readState?.version)
        assertEquals(25, merged.readState?.readRevision)
        assertEquals(900, merged.updatedAt)
    }

    @Test
    fun `conversation content never reverts and absent timestamps stay absent`() {
        val cached = session().copy(hasConversationContent = true, lastUserMessageAt = 400)
        val rest = session().copy(hasConversationContent = false, lastUserMessageAt = null)

        val merged = mergeSessionDetail(cached, rest, freshIsLaterObservation = true)

        assertTrue(merged.hasConversationContent)
        assertEquals(400, merged.lastUserMessageAt)

        val empty = mergeSessionDetail(
            session().copy(lastUserMessageAt = null),
            session().copy(lastUserMessageAt = null),
            freshIsLaterObservation = true,
        )
        assertNull(empty.lastUserMessageAt)
    }
}
