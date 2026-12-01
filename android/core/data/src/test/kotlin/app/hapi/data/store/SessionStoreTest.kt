package app.hapi.data.store

import app.hapi.data.sse.SseSubscriptionKey
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

class SessionStoreTest {

    private val globalScope = SseSubscriptionKey.Global

    private fun runStoreTest(
        snapshotDir: File? = null,
        block: suspend kotlinx.coroutines.test.TestScope.(SessionStore, MockWebServer) -> Unit,
    ) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SessionStore(apiFor(server), backgroundScope, snapshotDir)
            block(store, server)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `detail refresh cannot replace newer SSE metadata with older REST metadata`() = runStoreTest { store, server ->
        val newer = session("s1").copy(metadataVersion = 8, metadata =
            app.hapi.protocol.wire.SessionMetadata(path = "/workspace", host = "host", flavor = "pi",
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("mistral", "new")))
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(newer)))
        val older = newer.copy(metadataVersion = 7, metadata = newer.metadata!!.copy(
            piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("other", "old")))
        server.enqueueJson("""{"session":${fullSessionJson(older)}}""")
        val loaded = store.loadSessionDetail("s1")
        assertEquals(8, loaded.metadataVersion)
        assertEquals("new", loaded.metadata?.piSelectedModel?.modelId)
        assertEquals("new", store.currentDetail("s1")?.metadata?.piSelectedModel?.modelId)
    }

    @Test
    fun `older REST detail cannot replace newer SSE flat config or activity`() = runStoreTest { store, server ->
        val old = session("s1", updatedAt = 10, active = false).copy(
            model = "flash", modelReasoningEffort = "low", effort = "low", thinking = false,
        )
        val newer = old.copy(
            updatedAt = 20, active = true, activeAt = 20, thinking = true, thinkingAt = 20,
            modelReasoningEffort = "high", effort = "high",
        )
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(old)}}""")
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        val loading = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(newer)))
        val loaded = loading.await()

        assertEquals("high", loaded.effort)
        assertEquals("high", loaded.modelReasoningEffort)
        assertTrue(loaded.active)
        assertTrue(loaded.thinking)
        assertEquals("high", store.currentDetail("s1")?.effort)
        assertTrue(store.currentDetail("s1")?.active == true)
    }

    @Test
    fun `newer REST provider metadata replaces an older replayed provider observation`() = runStoreTest { store, server ->
        // Same bare model id under two providers (R13): the snapshot's metadata
        // version is newer, so its provider-qualified pair is the newer server
        // observation, even though the older full-session event arrived later.
        val providerP = session("s1", metadataVersion = 2).copy(
            model = "shared", effort = "high", modelReasoningEffort = "high",
            metadata = app.hapi.protocol.wire.SessionMetadata(path = "/workspace", host = "host", flavor = "pi",
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("provider-p", "shared")),
        )
        val providerQ = providerP.copy(
            metadataVersion = 3,
            effort = "low", modelReasoningEffort = "low",
            metadata = providerP.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("provider-q", "shared"),
            ),
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(providerQ)}}""")
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        val loading = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(providerP)))
        loading.await()

        val current = store.currentDetail("s1")!!
        assertEquals("provider-q", current.metadata?.piSelectedModel?.provider)
        assertEquals("shared", current.model)
        assertEquals("low", current.effort)
        assertEquals("low", current.modelReasoningEffort)
        assertEquals(3, current.metadataVersion)
    }

    @Test
    fun `REST detail requests completing in reverse start order cannot rewind`() = runStoreTest { store, server ->
        val older = session("s1", updatedAt = 10).copy(
            model = "flash", modelReasoningEffort = "low", effort = "low", active = false,
        )
        val newer = older.copy(
            updatedAt = 20, modelReasoningEffort = "high", effort = "high", active = true,
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(older)}}""")
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(newer)}}""")
                .setBodyDelay(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        val first = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)
        val second = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        second.await()
        first.await()

        assertEquals("high", store.currentDetail("s1")?.effort)
        assertTrue(store.currentDetail("s1")?.active == true)
        assertEquals(20L, store.currentDetail("s1")?.updatedAt)
    }

    @Test
    fun `a stale detail refresh cannot undo a newer manually locked title`() = runStoreTest { store, server ->
        val baseline = session("s1", updatedAt = 10, metadataVersion = 7).copy(
            metadata = app.hapi.protocol.wire.SessionMetadata(
                path = "/workspace", host = "host", name = "Auto title", promptTitle = "First prompt",
            ),
        )
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(baseline)))
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(baseline.copy(metadata = baseline.metadata!!.copy(name = "Stale auto title")))}}""")
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        val loading = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        // The manual rename lands while the detail GET is in flight.
        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"metadata":{"version":8,"value":{"name":"Manual title","titleLocked":true,""" +
                    """"promptTitle":"First prompt","path":"/workspace","host":"host"}}}""",
            ),
        )
        loading.await()

        val detail = store.currentDetail("s1")!!
        assertEquals(8, detail.metadataVersion)
        assertEquals("Manual title", detail.metadata?.name)
        assertEquals(true, detail.metadata?.titleLocked)
    }

    @Test
    fun `an unrelated SSE patch during refresh keeps the newer REST permission and config`() = runStoreTest { store, server ->
        val cached = session("s1", updatedAt = 20, agentStateVersion = 4).copy(
            metadataVersion = 4,
            metadata = app.hapi.protocol.wire.SessionMetadata(path = "/workspace", host = "host", name = "v4"),
            agentState = app.hapi.protocol.wire.AgentState(
                requests = mapOf("old" to app.hapi.protocol.wire.AgentStateRequest(tool = "Bash")),
            ),
            model = "flash", effort = "high", modelReasoningEffort = "high", active = true,
        )
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(cached)))

        val rest = cached.copy(
            updatedAt = 30,
            metadataVersion = 5,
            metadata = cached.metadata!!.copy(name = "v5"),
            agentStateVersion = 5,
            agentState = app.hapi.protocol.wire.AgentState(
                requests = mapOf("new" to app.hapi.protocol.wire.AgentStateRequest(tool = "Edit")),
            ),
            model = "flash", effort = "low", modelReasoningEffort = "low", active = false,
        )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"session":${fullSessionJson(rest)}}""")
                .setBodyDelay(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        )
        val loading = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        // A keep-alive-adjacent patch on an unrelated flat field lands mid-read.
        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent("s1", """{"backgroundTaskCount":2,"active":true}"""),
        )
        val loaded = loading.await()

        // Independently versioned domains follow their own watermarks.
        assertEquals(5, loaded.metadataVersion)
        assertEquals("v5", loaded.metadata?.name)
        assertEquals(5, loaded.agentStateVersion)
        assertEquals(setOf("new"), loaded.agentState?.requests?.keys)
        // The newer REST config pair is coherent and therefore applicable.
        assertEquals("low", loaded.effort)
        assertEquals("low", loaded.modelReasoningEffort)
        // The later SSE observation still owns unrelated flat activity.
        assertTrue(loaded.active)
        assertEquals(2, loaded.backgroundTaskCount)
        assertEquals("v5", store.currentDetail("s1")?.metadata?.name)
    }

    @Test
    fun `newer REST provider-qualified model and effort are accepted`() = runStoreTest { store, server ->
        val cached = session("s1", updatedAt = 10, metadataVersion = 4).copy(
            metadata = app.hapi.protocol.wire.SessionMetadata(
                path = "/workspace", host = "host", flavor = "pi",
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("provider-p", "shared"),
            ),
            model = "shared", effort = "high", modelReasoningEffort = "high",
        )
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(cached)))
        val rest = cached.copy(
            updatedAt = 20,
            metadataVersion = 5,
            metadata = cached.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("provider-q", "shared"),
            ),
            effort = "low", modelReasoningEffort = "low",
        )
        server.enqueueJson("""{"session":${fullSessionJson(rest)}}""")

        val loaded = store.loadSessionDetail("s1")

        assertEquals("provider-q", loaded.metadata?.piSelectedModel?.provider)
        assertEquals("low", loaded.effort)
        assertEquals("low", loaded.modelReasoningEffort)
        assertEquals(5, loaded.metadataVersion)
    }

    @Test
    fun `stale list refresh cannot undo a newer title or permission projection`() = runStoreTest { store, server ->
        server.enqueueJson(
            sessionsResponseJson(
                summary(
                    "s1", updatedAt = 100, metadataVersion = 7, agentStateVersion = 3, todosUpdatedAt = 4,
                    metadata = app.hapi.protocol.wire.SessionSummaryMetadata(name = "Auto", path = "/workspace"),
                )
            )
        )
        store.refresh()

        // A rename + permission patch overtakes the next in-flight list snapshot.
        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"updatedAt":150,"metadata":{"version":8,"value":{"name":"Manual","titleLocked":true,""" +
                    """"promptTitle":"First prompt","path":"/workspace","host":"host"}},""" +
                    """"agentState":{"version":6,"value":{"requests":{"r1":{"tool":"Bash"}}}}}""",
            ),
        )
        assertEquals("Manual", store.sessions.value.single().metadata?.name)
        assertEquals(6, store.sessions.value.single().agentStateVersion)

        server.enqueueJson(
            sessionsResponseJson(
                summary(
                    "s1", updatedAt = 100, metadataVersion = 7, agentStateVersion = 3, todosUpdatedAt = 9,
                    metadata = app.hapi.protocol.wire.SessionSummaryMetadata(name = "Auto", path = "/workspace"),
                )
            )
        )
        store.refresh()

        val row = store.sessions.value.single()
        assertEquals("Manual", row.metadata?.name)
        assertEquals(true, row.metadata?.titleLocked)
        assertEquals("First prompt", row.metadata?.promptTitle)
        assertEquals(8, row.metadataVersion)
        assertEquals(6, row.agentStateVersion)
        assertEquals(1, row.pendingRequestsCount)
        // A domain that *is* newer in the snapshot still applies.
        assertEquals(9, row.todosUpdatedAt)
        assertEquals(150, row.updatedAt)
    }

    // ------------------------------------------------- detail lifetimes (R14) --

    private fun detailResponse(session: app.hapi.protocol.wire.Session, delayMillis: Long? = null): MockResponse {
        val response = MockResponse()
            .setHeader("Content-Type", "application/json")
            .setBody("""{"session":${fullSessionJson(session)}}""")
        if (delayMillis != null) response.setBodyDelay(delayMillis, java.util.concurrent.TimeUnit.MILLISECONDS)
        return response
    }

    private fun namedDetail(updatedAt: Long, name: String) = session("s1", updatedAt = updatedAt, metadataVersion = updatedAt).copy(
        metadata = app.hapi.protocol.wire.SessionMetadata(path = "/workspace", host = "host", name = name),
    )

    @Test
    fun `release and reopen discards the previous lifetime's response`() = runStoreTest { store, server ->
        // First lifetime: the response is still in flight when the chat closes.
        server.enqueue(detailResponse(namedDetail(10, "First lifetime"), delayMillis = 400))
        val stale = async { runCatching { store.loadSessionDetail("s1") } }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        store.releaseDetail("s1")
        assertNull(store.currentDetail("s1"))

        // Reopening starts a new lifetime; its legitimate read completes first.
        server.enqueue(detailResponse(namedDetail(20, "Reopened")))
        val reopened = async { store.loadSessionDetail("s1") }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals("Reopened", reopened.await().metadata?.name)
        assertEquals("Reopened", store.currentDetail("s1")?.metadata?.name)

        // The revoked read arrives later and changes nothing.
        assertTrue(
            stale.await().exceptionOrNull() is SessionDetailObsoleteException,
            "a revoked lifetime response must be discarded, not returned",
        )
        assertEquals("Reopened", store.currentDetail("s1")?.metadata?.name)
        assertEquals(20, store.currentDetail("s1")?.updatedAt)

        // The reopened lifetime is not stuck: a further read still publishes.
        server.enqueue(detailResponse(namedDetail(30, "Still open")))
        assertEquals("Still open", store.loadSessionDetail("s1").metadata?.name)
    }

    @Test
    fun `deleting a session while hydration is pending does not resurrect it`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(namedSummary("s1")))
        store.refresh()
        server.enqueue(detailResponse(namedDetail(10, "Hydrating"), delayMillis = 400))
        val stale = async { runCatching { store.loadSessionDetail("s1") } }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        server.enqueueJson("""{"ok":true}""")
        store.deleteSession("s1")
        assertNull(store.currentDetail("s1"))
        assertTrue(store.sessions.value.none { it.id == "s1" })

        assertTrue(
            stale.await().exceptionOrNull() is SessionDetailObsoleteException,
            "a revoked lifetime response must be discarded, not returned",
        )
        assertNull(store.currentDetail("s1"), "a late response must not recreate the deleted detail")
    }

    @Test
    fun `a late response from a closed session cannot overwrite another session`() = runStoreTest { store, server ->
        val a = session("a", updatedAt = 10, metadataVersion = 10).copy(
            metadata = app.hapi.protocol.wire.SessionMetadata(path = "/workspace", host = "host", name = "A"),
        )
        server.enqueue(detailResponse(a, delayMillis = 400))
        val stale = async { runCatching { store.loadSessionDetail("a") } }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        // Switch to B: A's detail is released, B is loaded and shown.
        store.releaseDetail("a")
        val b = a.copy(id = "b", updatedAt = 50, metadata = a.metadata!!.copy(name = "B"))
        server.enqueue(detailResponse(b))
        assertEquals("B", store.loadSessionDetail("b").metadata?.name)

        assertTrue(
            stale.await().exceptionOrNull() is SessionDetailObsoleteException,
            "a revoked lifetime response must be discarded, not returned",
        )
        assertNull(store.currentDetail("a"))
        assertEquals("B", store.currentDetail("b")?.metadata?.name)
        assertEquals(50, store.currentDetail("b")?.updatedAt)
    }

    @Test
    fun `session-removed revokes pending hydration`() = runStoreTest { store, server ->
        server.enqueue(detailResponse(namedDetail(10, "Hydrating"), delayMillis = 400))
        val stale = async { runCatching { store.loadSessionDetail("s1") } }
        testScheduler.runCurrent()
        server.takeRequest(2, java.util.concurrent.TimeUnit.SECONDS)

        store.applySessionEvent(globalScope, sessionRemovedEvent("s1"))

        assertTrue(
            stale.await().exceptionOrNull() is SessionDetailObsoleteException,
            "a revoked lifetime response must be discarded, not returned",
        )
        assertNull(store.currentDetail("s1"))
    }

    // ------------------------------------------------------------ refresh --

    @Test
    fun `refresh replaces the list with the sorted server response`() = runStoreTest { store, server ->
        server.enqueueJson(
            sessionsResponseJson(
                summary("old-inactive", updatedAt = 1_000),
                summary("pinned", updatedAt = 500, pinned = true),
                summary("active", active = true, updatedAt = 100),
            )
        )
        store.refresh()
        assertEquals(listOf("pinned", "active", "old-inactive"), store.sessions.value.map { it.id })
    }

    @Test
    fun `stale refresh cannot undo newer user input`() = runStoreTest { store, server ->
        val snapshot = sessionsResponseJson(summary("a", lastUserMessageAt = 100), summary("b", lastUserMessageAt = 200))
        server.enqueueJson(snapshot)
        store.refresh()
        store.applySessionEvent(globalScope, sessionUpdatedEvent("a", """{"lastUserMessageAt":300}"""))
        server.enqueueJson(snapshot)
        store.refresh()
        assertEquals(listOf("a", "b"), store.sessions.value.map { it.id })
        assertEquals(300L, store.sessions.value.first().lastUserMessageAt)
    }

    @Test
    fun `refresh failure throws and keeps previous state`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1")))
        store.refresh()
        server.enqueueJson("""{"error":"boom"}""", code = 500)
        assertFailsWith<Exception> { store.refresh() }
        assertEquals(listOf("s1"), store.sessions.value.map { it.id })
    }

    // ----------------------------------------------------- event: full session --

    @Test
    fun `full-session event replaces the detail and upserts the summary`() = runStoreTest { store, server ->
        server.enqueueJson(
            sessionsResponseJson(
                summary("s1", updatedAt = 100, futureScheduledMessageCount = 2, nextScheduledAt = 999)
            )
        )
        store.refresh()

        val full = session("s1", updatedAt = 5_000, agentStateVersion = 9)
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(full)))

        assertEquals(full, store.currentDetail("s1"))
        val row = store.sessions.value.single()
        assertEquals(5_000, row.updatedAt)
        assertEquals(9, row.agentStateVersion)
        // Hub-computed fields the projection cannot derive are preserved.
        assertEquals(2, row.futureScheduledMessageCount)
        assertEquals(999L, row.nextScheduledAt)
    }

    @Test
    fun `full-session event with mismatched id falls back to list refetch`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100)))
        store.refresh()
        // The refetch triggered by the mismatching payload:
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100), summary("s2", updatedAt = 50)))

        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent("s2", fullSessionJson(session("other-id"))),
        )
        assertNull(store.currentDetail("s2"))
        // runTest's real-time timeout guards the await (virtual withTimeout
        // would race the real network round-trip).
        store.sessions.first { list -> list.any { it.id == "s2" } }
    }

    // ----------------------------------------------------------- event: patch --

    @Test
    fun `stale versioned patch leaves detail and summary untouched`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100, agentStateVersion = 5)))
        store.refresh()
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1", agentStateVersion = 5))))

        val before = store.sessions.value
        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"agentState":{"version":4,"value":{"requests":{"r1":{"tool":"Bash"}}}}}""",
            ),
        )
        assertEquals(5, store.currentDetail("s1")?.agentStateVersion)
        assertNull(store.currentDetail("s1")?.agentState)
        assertEquals(0, store.sessions.value.single().pendingRequestsCount)
        assertSame(before, store.sessions.value, "stale patch must keep the list identity")
    }

    @Test
    fun `equal-version patch applies to the summary but not the detail`() = runStoreTest { store, server ->
        // The replicated web divergence: summary path >= vs detail path >.
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100, agentStateVersion = 5)))
        store.refresh()
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1", agentStateVersion = 5))))

        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"agentState":{"version":5,"value":{"requests":{"r1":{"tool":"Bash"}}}}}""",
            ),
        )
        assertNull(store.currentDetail("s1")?.agentState, "detail gates strictly greater")
        val row = store.sessions.value.single()
        assertEquals(1, row.pendingRequestsCount)
        assertEquals(listOf("permission"), row.pendingRequestKinds)
    }

    @Test
    fun `newer versioned patch applies without reordering`() = runStoreTest { store, server ->
        server.enqueueJson(
            sessionsResponseJson(
                summary("s1", active = true, updatedAt = 100, lastUserMessageAt = 100, agentStateVersion = 5),
                summary("s2", active = true, updatedAt = 200, lastUserMessageAt = 200),
            )
        )
        store.refresh()
        assertEquals(listOf("s2", "s1"), store.sessions.value.map { it.id })
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1", agentStateVersion = 5))))

        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"updatedAt":300,"agentState":{"version":6,"value":{"requests":{"r1":{"tool":"Bash"}}}}}""",
            ),
        )
        val detail = store.currentDetail("s1")
        assertEquals(6, detail?.agentStateVersion)
        assertEquals("Bash", detail?.agentState?.requests?.get("r1")?.tool)
        // Permissions update badges, not the user-input ordering clock.
        assertEquals(listOf("s2", "s1"), store.sessions.value.map { it.id })
        assertEquals(1, store.sessions.value.last().pendingRequestsCount)
    }

    @Test
    fun `keep-alive activeAt-only patch keeps the list identity`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", active = true, updatedAt = 100, activeAt = 1_000)))
        store.refresh()
        val before = store.sessions.value
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", """{"active":true,"activeAt":11000}"""))
        assertSame(before, store.sessions.value)
    }

    @Test
    fun `attached job patches update the row without a refetch and survive full sessions`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100)))
        store.refresh()
        store.applySessionEvent(
            globalScope,
            sessionUpdatedEvent(
                "s1",
                """{"attachedJob":{"version":3,"value":{"key":"import","label":"Import","status":"running",""" +
                    """"heartbeatAt":10,"startedAt":5,"updatedAt":10}}}""",
            ),
        )
        assertEquals("Import", store.sessions.value.single().attachedJob?.label)
        assertEquals(3L, store.sessions.value.single().attachedJobUpdatedAt)

        // A full-session event cannot carry the job; the row keeps it.
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1", updatedAt = 200))))
        assertEquals("Import", store.sessions.value.single().attachedJob?.label)
        assertEquals(200, store.sessions.value.single().updatedAt)

        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", """{"attachedJob":{"version":4,"value":null}}"""))
        assertNull(store.sessions.value.single().attachedJob)
        // A rejected patch would schedule a batched list refetch.
        testScheduler.advanceTimeBy(10_000)
        testScheduler.runCurrent()
        assertEquals(1, server.requestCount, "Job patches are applied, not refetched")
    }

    @Test
    fun `patch for an unlisted session falls back to a list refetch`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("brand-new", updatedAt = 10)))
        store.applySessionEvent(globalScope, sessionUpdatedEvent("brand-new", """{"updatedAt":10}"""))
        store.sessions.first { list -> list.any { it.id == "brand-new" } }
    }

    @Test
    fun `unparseable data refetches list and cached detail`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 100)))
        store.refresh()
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1", updatedAt = 100))))

        // Detail + list refetch run concurrently — route by path, not FIFO.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = when {
                    request.path!!.startsWith("/api/sessions/s1") ->
                        """{"session":${fullSessionJson(session("s1", updatedAt = 900))}}"""
                    request.path!!.startsWith("/api/sessions") ->
                        sessionsResponseJson(summary("s1", updatedAt = 900))
                    else -> return MockResponse().setResponseCode(404)
                }
                return MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(body)
            }
        }

        // `data` present but neither a Session nor a strict patch.
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", """{"unknownKey":1}"""))
        store.sessions.first { list -> list.any { it.updatedAt == 900L } }
        store.sessionDetail("s1").first { it?.updatedAt == 900L }
    }

    // ------------------------------------------------------ event: removal --

    @Test
    fun `session-removed drops the row and the detail`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1"), summary("s2")))
        store.refresh()
        store.applySessionEvent(globalScope, sessionUpdatedEvent("s1", fullSessionJson(session("s1"))))

        store.applySessionEvent(globalScope, sessionRemovedEvent("s1"))
        assertEquals(listOf("s2"), store.sessions.value.map { it.id })
        assertNull(store.currentDetail("s1"))
    }

    @Test
    fun `session-added with a full session inserts a new row`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 500)))
        store.refresh()
        store.applySessionEvent(globalScope, sessionAddedEvent("s2", fullSessionJson(session("s2", updatedAt = 900))))
        assertEquals(listOf("s2", "s1"), store.sessions.value.map { it.id })
    }

    // --------------------------------------------------------- pin/archive --

    @Test
    fun `setPinMode flips flags optimistically and re-sorts`() = runStoreTest { store, server ->
        server.enqueueJson(
            sessionsResponseJson(
                summary("s1", updatedAt = 900),
                summary("s2", updatedAt = 100),
            )
        )
        store.refresh()
        server.enqueueJson("""{"ok":true}""") // PUT pin
        store.setPinMode("s2", "project")
        assertEquals(listOf("s2", "s1"), store.sessions.value.map { it.id })
        assertEquals(true, store.sessions.value.first().pinned)
        assertEquals(false, store.sessions.value.first().globalPinned)

        server.enqueueJson("""{"ok":true}""")
        store.setPinMode("s2", "global")
        assertEquals(false, store.sessions.value.first().pinned)
        assertEquals(true, store.sessions.value.first().globalPinned)

        server.enqueueJson("""{"ok":true}""")
        store.setPinMode("s2", "none")
        assertEquals(listOf("s1", "s2"), store.sessions.value.map { it.id })
    }

    @Test
    fun `setPinMode failure rolls forward to server truth`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 900), summary("s2", updatedAt = 100)))
        store.refresh()
        server.enqueueJson("""{"error":"boom"}""", code = 500) // PUT pin fails
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 900), summary("s2", updatedAt = 100)))

        assertFailsWith<Exception> { store.setPinMode("s2", "project") }
        store.sessions.first { list -> list.map { it.id } == listOf("s1", "s2") && list.none { it.pinned == true } }
    }

    @Test
    fun `archive removes optimistically and restores on failure`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(summary("s1", updatedAt = 900), summary("s2", updatedAt = 100)))
        store.refresh()

        server.enqueueJson("""{"ok":true}""")
        store.archiveSession("s2")
        assertEquals(listOf("s1"), store.sessions.value.map { it.id })

        server.enqueueJson("""{"error":"session_inactive"}""", code = 409)
        assertFailsWith<Exception> { store.archiveSession("s1") }
        assertEquals(listOf("s1"), store.sessions.value.map { it.id }, "failed archive restores the row")
    }

    // ------------------------------------------- rename / delete / reopen --

    private fun namedSummary(id: String, name: String? = null, active: Boolean = false) = summary(
        id = id,
        active = active,
        updatedAt = 100,
        metadata = app.hapi.protocol.wire.SessionSummaryMetadata(name = name, path = "/repo/$id"),
    )

    @Test
    fun `rename updates the summary and detail optimistically and PATCHes the hub`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(namedSummary("s1", name = "Old")))
        store.refresh()
        server.enqueueJson("""{"session":${fullSessionJson(session("s1"))}}""")
        store.loadSessionDetail("s1")
        server.enqueueJson("""{"ok":true}""") // PATCH rename

        store.renameSession("s1", "New name")

        assertEquals("New name", store.sessions.value.single().metadata?.name)
        assertEquals(true, store.sessions.value.single().metadata?.titleLocked)
        server.takeRequest() // GET /sessions
        server.takeRequest() // GET /sessions/s1
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/api/sessions/s1", patch.path)
        // A manual rename locks the title in the same atomic PATCH.
        assertEquals("""{"name":"New name","titleLocked":true}""", patch.body.readUtf8())
        // The fixture detail has no metadata; the store must not invent one.
        assertNull(store.currentDetail("s1")!!.metadata)
    }

    @Test
    fun `rename failure rolls forward to server truth`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(namedSummary("s1", name = "Old")))
        store.refresh()
        server.enqueueJson("""{"error":"boom"}""", code = 500) // PATCH fails
        server.enqueueJson(sessionsResponseJson(namedSummary("s1", name = "Old"))) // scheduled refetch

        assertFailsWith<Exception> { store.renameSession("s1", "New name") }
        // Optimistic name applied first, then the refetch restores the truth.
        store.sessions.first { list -> list.single().metadata?.name == "Old" }
    }

    @Test
    fun `delete removes optimistically and restores on 409`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(namedSummary("s1"), namedSummary("s2")))
        store.refresh()
        server.enqueueJson("""{"session":${fullSessionJson(session("s1"))}}""")
        store.loadSessionDetail("s1")

        server.enqueueJson("""{"ok":true}""")
        store.deleteSession("s2")
        assertEquals(listOf("s1"), store.sessions.value.map { it.id })
        server.takeRequest() // GET /sessions
        server.takeRequest() // GET /sessions/s1
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/sessions/s2", delete.path)

        server.enqueueJson("""{"error":"session is active","code":"session_active"}""", code = 409)
        assertFailsWith<Exception> { store.deleteSession("s1") }
        assertEquals(listOf("s1"), store.sessions.value.map { it.id }, "failed delete restores the row")
        assertEquals("s1", store.currentDetail("s1")?.id, "failed delete restores the cached detail")
    }

    @Test
    fun `reopen marks the returned session active and refetches`() = runStoreTest { store, server ->
        server.enqueueJson(sessionsResponseJson(namedSummary("s1"), namedSummary("s2")))
        store.refresh()
        server.enqueueJson("""{"ok":true,"sessionId":"s2","resumed":true}""") // POST reopen → superseding id
        // The scheduled refetch fires after the reopen (16 ms batch).
        server.enqueueJson(sessionsResponseJson(namedSummary("s1"), namedSummary("s2", active = true)))

        val response = store.reopenSession("s1")

        assertEquals("s2", response.sessionId)
        assertTrue(response.resumed)
        // Optimistic active flag on the RETURNED id, before the refetch lands.
        assertTrue(store.sessions.value.first { it.id == "s2" }.active)
        store.sessions.first { list -> list.first { it.id == "s2" }.active }
    }

    // ------------------------------------------------------------ snapshot --

    @Test
    fun `summaries round-trip through the snapshot into a cold store`() = runTest {
        val dir = Files.createTempDirectory("session-store").toFile()
        val server = MockWebServer()
        server.start()
        try {
            val store = SessionStore(apiFor(server), backgroundScope, dir)
            server.enqueueJson(
                sessionsResponseJson(
                    summary("pinned", updatedAt = 100, pinned = true),
                    summary("recent", updatedAt = 900),
                )
            )
            store.refresh()
            store.flushPersistence()

            val cold = SessionStore(apiFor(server), backgroundScope, dir)
            assertEquals(listOf("pinned", "recent"), cold.sessions.value.map { it.id })
            assertTrue(cold.sessions.value.first().pinned == true)
            assertTrue(File(dir, "sessions.json").isFile)
        } finally {
            server.shutdown()
        }
    }
}
