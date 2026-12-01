package app.hapi.companion.feature.newchat

import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationGateway
import app.hapi.companion.feature.newsession.NewSessionForm
import app.hapi.companion.feature.newsession.NewSessionPrefs
import app.hapi.companion.feature.newsession.NewSessionPrefsData
import app.hapi.data.store.MachineListStore
import app.hapi.protocol.wire.AttachmentMetadata
import app.hapi.protocol.wire.Machine
import app.hapi.protocol.wire.MachineMetadata
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiModelsResponse
import app.hapi.protocol.wire.PiSelectedModel
import app.hapi.protocol.wire.SendMessageRequest
import app.hapi.protocol.wire.SpawnResponse
import app.hapi.protocol.wire.SpawnSessionRequest
import app.hapi.protocol.wire.SyncEvent
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest

private const val HUB = "https://hub.test"

private val flash = PiSelectedModel("mistral", "flash")
private val otherFlash = PiSelectedModel("other", "flash")

private val catalog = PiModelsResponse(
    success = true,
    currentModelId = "flash",
    currentProvider = "mistral",
    availableModels = listOf(
        PiModelSummary("mistral", "flash", "DeepSeek Flash", reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        PiModelSummary("other", "flash", "DeepSeek Flash", reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high", "low" to "low")),
        PiModelSummary("plain", "text-only", "Plain", reasoning = false),
    ),
)

private fun machine(
    id: String = "m1",
    roots: List<String>? = listOf("/home/demo/aurora-workspace"),
) = Machine(
    id = id,
    namespace = "default",
    seq = 1,
    createdAt = 1,
    updatedAt = 1,
    active = true,
    activeAt = 1,
    metadata = MachineMetadata(
        host = "devbox",
        platform = "linux",
        happyCliVersion = "1.0.0",
        workspaceRoots = roots,
    ),
    metadataVersion = 1,
    runnerState = null,
    runnerStateVersion = 1,
)

private class FakeMachineStore(private val initial: List<Machine> = listOf(machine())) : MachineListStore {
    val backing = MutableStateFlow(initial)
    override val machines: StateFlow<List<Machine>> = backing
    override suspend fun refresh() {}
    override fun scheduleRefresh() {}
    override fun applyMachineEvent(event: SyncEvent.MachineUpdated) {}
}

private class FakePrefs(var stored: NewSessionPrefsData = NewSessionPrefsData()) : NewSessionPrefs {
    override suspend fun readPrefs(): NewSessionPrefsData = stored
    override suspend fun writePrefs(data: NewSessionPrefsData) { stored = data }
    override suspend fun readDraft(): NewSessionForm? = null
    override suspend fun writeDraft(draft: NewSessionForm) {}
    override suspend fun clearDraft() {}
}

private class FakeFirstSendSession : FirstSendSession {
    var effective = PiConfigurationActual(PiSelectedModel("mistral", "other"), "off", active = true, thinking = false)
    val catalogModels = listOf(
        PiModelSummary("mistral", "flash", "DeepSeek Flash", reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        PiModelSummary("other", "flash", "DeepSeek Flash", reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high", "low" to "low")),
    )
    var modelAfter: PiSelectedModel? = null
    var effortAfter: String? = null
    var failSend: Exception? = null
    val operations = mutableListOf<String>()
    val sends = mutableListOf<SendMessageRequest>()
    var sendAttempts = 0

    override fun gateway(sessionId: String): PiConfigurationGateway = object : PiConfigurationGateway {
        override suspend fun readActual(): PiConfigurationActual = effective
        override suspend fun readEffective(): PiConfigurationActual = effective
        override suspend fun readCatalog(): List<PiModelSummary> = catalogModels
        override suspend fun setModel(model: PiSelectedModel) {
            operations += "model:${model.provider}/${model.modelId}"
            effective = effective.copy(model = modelAfter ?: model, effort = "off")
        }
        override suspend fun setEffort(effort: String) {
            operations += "effort:$effort"
            effective = effective.copy(effort = effortAfter ?: effort)
        }
    }

    override suspend fun send(sessionId: String, request: SendMessageRequest) {
        sendAttempts += 1
        failSend?.let { throw it }
        sends += request
    }
}

private class Harness(
    private val scope: kotlinx.coroutines.CoroutineScope,
    initialDraft: LocalChatDraft? = null,
    private val prefs: NewSessionPrefsData = NewSessionPrefsData(lastMachineId = "m1"),
    private val machines: List<Machine> = listOf(machine()),
    val store: LocalChatDraftStore = InMemoryLocalChatDraftStore(),
    var response: PiModelsResponse = catalog,
    var failCatalog: Exception? = null,
    val firstSendStore: InMemoryFirstSendStore = InMemoryFirstSendStore(),
    var spawnResult: SpawnResponse = SpawnResponse(type = "success", sessionId = "session-1"),
    var spawnFailure: Exception? = null,
    val session: FakeFirstSendSession = FakeFirstSendSession(),
    var uploadFailure: Exception? = null,
    /** While non-null, a catalog call parks here until completed (CFG-01 timing). */
    var catalogGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
) {
    val machineStore = FakeMachineStore(machines)
    var catalogCalls = 0
    val spawnCalls = mutableListOf<Pair<String, SpawnSessionRequest>>()
    val uploadCalls = mutableListOf<LocalDraftAttachment>()

    fun newViewModel(): NewChatViewModel = NewChatViewModel(
        hubUrl = HUB,
        machineCatalog = { machineId ->
            catalogCalls += 1
            assertEquals("m1", machineId)
            failCatalog?.let { throw it }
            catalogGate?.await()
            response
        },
        machineStore = machineStore,
        prefs = FakePrefs(prefs),
        drafts = store,
        spawn = { machineId, request ->
            spawnCalls += machineId to request
            spawnFailure?.let { throw it }
            spawnResult
        },
        firstSendSession = session,
        firstSendUpload = { _, reference ->
            uploadCalls += reference
            uploadFailure?.let { throw it }
            AttachmentMetadata(
                id = reference.id, filename = reference.filename, mimeType = reference.mimeType,
                size = reference.sizeBytes, path = "/uploads/${reference.id}", previewUrl = null,
            )
        },
        firstSendStore = firstSendStore,
        scope = scope,
    )

    val viewModel = newViewModel()

    init {
        if (initialDraft != null) {
            kotlinx.coroutines.runBlocking { store.save(initialDraft) }
        }
    }
}

class NewChatViewModelTest {

    @Test
    fun `workspace recovery preserves the local draft and only explicit send spawns`() = runTest {
        val attachment = LocalDraftAttachment("a1", "content://doc/1", "notes.txt", "text/plain", 8)
        val saved = LocalChatDraft(hubUrl = HUB, text = "Keep this", model = otherFlash, effort = "low",
            attachments = listOf(attachment))
        val harness = Harness(backgroundScope, initialDraft = saved, machines = emptyList())
        val viewModel = harness.viewModel
        viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        assertEquals(FirstSendReadiness.NeedsSetup, viewModel.uiState.value.readiness)

        harness.machineStore.backing.value = listOf(machine(roots = null))
        viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        assertTrue(harness.spawnCalls.isEmpty())

        viewModel.applyWorkspace("m1", "/work/personal")
        testScheduler.runCurrent()
        val ready = viewModel.uiState.value
        assertTrue(ready.canSend)
        assertEquals(saved.text, ready.text)
        assertEquals(saved.attachments, ready.attachments)
        assertEquals(saved.model, ready.config.actual?.model)
        assertEquals(saved.effort, ready.config.actual?.effort)
        assertEquals("/work/personal", harness.store.load(HUB)?.workspace)
        assertTrue(harness.spawnCalls.isEmpty())

        viewModel.sendFirstMessage()
        viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        assertEquals("/work/personal", harness.spawnCalls.single().second.directory)
        assertEquals(1, harness.session.sendAttempts)
    }

    @Test
    fun `loading and an unresolved model use the same admission rule as the send handler`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val harness = Harness(backgroundScope, response = catalog.copy(currentModelId = null), catalogGate = gate)
        val viewModel = harness.viewModel
        viewModel.updateText("Wait for a model")
        testScheduler.runCurrent()
        assertEquals(FirstSendReadiness.Loading, viewModel.uiState.value.readiness)
        viewModel.sendFirstMessage()
        gate.complete(Unit)
        testScheduler.runCurrent()
        assertEquals(FirstSendReadiness.NeedsModel, viewModel.uiState.value.readiness)
        viewModel.sendFirstMessage()
        assertTrue(harness.spawnCalls.isEmpty())

        viewModel.openConfiguration()
        viewModel.selectDraftModel(otherFlash)
        viewModel.applyConfiguration()
        testScheduler.runCurrent()
        assertTrue(viewModel.uiState.value.canSend)
        assertEquals("Wait for a model", viewModel.uiState.value.text)
        assertTrue(harness.spawnCalls.isEmpty())
    }

    @Test
    fun `restores the saved draft and resolves saved defaults`() = runTest {
        val saved = LocalChatDraft(
            hubUrl = HUB,
            text = "draft text",
            model = otherFlash,
            effort = "low",
            machineId = "m1",
            workspace = "/home/demo/aurora-workspace",
        )
        val harness = Harness(backgroundScope, initialDraft = saved)
        testScheduler.runCurrent()

        val state = harness.viewModel.uiState.value
        assertEquals("draft text", state.text)
        assertTrue(state.defaults.available)
        assertEquals("m1", state.defaults.machineId)
        assertEquals("pi", state.defaults.agent)
        assertEquals("/home/demo/aurora-workspace", state.defaults.workspace)
        assertEquals(otherFlash, state.config.actual?.model)
        assertEquals("low", state.config.actual?.effort)
        assertEquals(catalog.availableModels, state.config.catalog)
        assertEquals(1, harness.catalogCalls)
    }

    @Test
    fun `typing updates the local draft and survives a new holder`() = runTest {
        val store = InMemoryLocalChatDraftStore()
        val first = Harness(backgroundScope, store = store)
        testScheduler.runCurrent()
        first.viewModel.updateText("hello local draft")
        testScheduler.advanceTimeBy(400)
        testScheduler.runCurrent()
        assertEquals("hello local draft", store.load(HUB)?.text)

        val reopened = Harness(backgroundScope, store = store)
        testScheduler.runCurrent()
        assertEquals("hello local draft", reopened.viewModel.uiState.value.text)
    }

    @Test
    fun `opening a new chat never creates a session`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        // The only remote dependency is the read-only machine catalog; there is
        // no spawn/session/message call to make, by construction.
        assertEquals(1, harness.catalogCalls)
        harness.viewModel.startNewChat()
        testScheduler.runCurrent()
        assertEquals(1, harness.catalogCalls)
        assertTrue(harness.viewModel.uiState.value.attachments.isEmpty())
    }

    @Test
    fun `local configuration commits without a server mutation`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        // A deterministic default is adopted from the machine catalog.
        assertEquals(flash, harness.viewModel.uiState.value.config.actual?.model)
        assertEquals("off", harness.viewModel.uiState.value.config.actual?.effort)

        harness.viewModel.openConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.uiState.value.configureOpen)
        harness.viewModel.selectDraftModel(otherFlash)
        harness.viewModel.selectDraftEffort("high")
        harness.viewModel.applyConfiguration()
        testScheduler.runCurrent()

        val state = harness.viewModel.uiState.value
        assertFalse(state.configureOpen)
        assertEquals(otherFlash, state.config.actual?.model)
        assertEquals("high", state.config.actual?.effort)
        // The catalog read is the only request; Done performed no mutation.
        assertEquals(1, harness.catalogCalls)
        assertEquals(otherFlash, harness.store.load(HUB)?.model)
        assertEquals("high", harness.store.load(HUB)?.effort)
    }

    @Test
    fun `dismissing Configure keeps the previous selection`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.openConfiguration()
        harness.viewModel.selectDraftModel(otherFlash)
        harness.viewModel.selectDraftEffort("high")
        harness.viewModel.discardConfiguration()
        testScheduler.runCurrent()

        val state = harness.viewModel.uiState.value
        assertFalse(state.configureOpen)
        assertEquals(flash, state.config.actual?.model)
        assertEquals("off", state.config.actual?.effort)
        assertEquals(flash, harness.store.load(HUB)?.model)
        assertEquals("off", harness.store.load(HUB)?.effort)
    }

    @Test
    fun `new chat clears content but keeps launch and model defaults`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("discard me")
        harness.viewModel.addAttachment(
            LocalDraftAttachment("a1", "content://doc/1", "notes.txt", "text/plain", 12),
        )
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.uiState.value.hasContent)

        harness.viewModel.startNewChat()
        testScheduler.runCurrent()

        val state = harness.viewModel.uiState.value
        assertFalse(state.hasContent)
        assertEquals(flash, state.config.actual?.model)
        assertEquals("m1", state.defaults.machineId)
        assertEquals("/home/demo/aurora-workspace", state.defaults.workspace)
        assertEquals("", harness.store.load(HUB)?.text)
        assertTrue(harness.store.load(HUB)?.attachments.isNullOrEmpty())
    }

    @Test
    fun `attachment references are deduplicated removed and restored`() = runTest {
        val store = InMemoryLocalChatDraftStore()
        val harness = Harness(backgroundScope, store = store)
        testScheduler.runCurrent()
        val first = LocalDraftAttachment("a1", "content://doc/1", "one.txt", "text/plain", 1)
        val second = LocalDraftAttachment("a2", "content://doc/2", "two.pdf", "application/pdf", 2)
        harness.viewModel.addAttachment(first)
        harness.viewModel.addAttachment(first)
        harness.viewModel.addAttachment(second)
        testScheduler.runCurrent()
        assertEquals(listOf(first, second), harness.store.load(HUB)?.attachments)

        harness.viewModel.removeAttachment("a1")
        testScheduler.runCurrent()
        assertEquals(listOf(second), harness.store.load(HUB)?.attachments)

        val reopened = Harness(backgroundScope, store = store)
        testScheduler.runCurrent()
        assertEquals(listOf(second), reopened.viewModel.uiState.value.attachments)
    }

    @Test
    fun `saved workspace outside the runner roots is replaced with a valid root`() = runTest {
        val saved = LocalChatDraft(hubUrl = HUB, workspace = "/tmp/not-a-root", machineId = "m1")
        val harness = Harness(backgroundScope, initialDraft = saved)
        testScheduler.runCurrent()
        assertEquals("/home/demo/aurora-workspace", harness.viewModel.uiState.value.defaults.workspace)
        assertEquals("/home/demo/aurora-workspace", harness.store.load(HUB)?.workspace)
    }

    @Test
    fun `missing machine defaults offer the advanced setup path`() = runTest {
        val harness = Harness(backgroundScope, machines = emptyList(), prefs = NewSessionPrefsData())
        testScheduler.runCurrent()
        val state = harness.viewModel.uiState.value
        assertTrue(state.defaultsSettled)
        assertFalse(state.defaults.available)
        assertNull(state.config.actual?.model)
        // The draft still works locally and can be persisted.
        harness.viewModel.updateText("keep me")
        testScheduler.advanceTimeBy(400)
        testScheduler.runCurrent()
        assertEquals("keep me", harness.store.load(HUB)?.text)
        assertEquals(0, harness.catalogCalls)
    }

    @Test
    fun `catalog failure keeps the draft editable and retryable`() = runTest {
        val harness = Harness(backgroundScope, failCatalog = IOException("offline"))
        testScheduler.runCurrent()
        val failed = harness.viewModel.uiState.value
        assertTrue(failed.defaults.available)
        assertEquals(app.hapi.companion.feature.chat.PiConfigurationFailure.Connection, failed.config.catalogFailure)
        harness.viewModel.updateText("still editable")
        testScheduler.runCurrent()
        assertEquals("still editable", harness.viewModel.uiState.value.text)

        harness.failCatalog = null
        harness.viewModel.retryCatalog()
        testScheduler.runCurrent()
        val recovered = harness.viewModel.uiState.value
        assertNull(recovered.config.catalogFailure)
        assertEquals(flash, recovered.config.actual?.model)
        assertEquals(2, harness.catalogCalls)
    }
    // ------------------------------------------------------------ first send --

    private fun record(
        stage: FirstSendStage,
        text: String = "kept message",
        sessionId: String? = null,
    ) = FirstSendRecord(
        hubUrl = HUB,
        localId = "local-test",
        machineId = "m1",
        workspace = "/home/demo/aurora-workspace",
        agent = "pi",
        model = flash,
        effort = "off",
        text = text,
        attachments = emptyList(),
        stage = stage,
        sessionId = sessionId,
    )

    @Test
    fun `first send spawns once verifies the qualified pair and sends once`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("hello from home")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.spawnCalls.size)
        val (machineId, request) = harness.spawnCalls.single()
        assertEquals("m1", machineId)
        assertEquals("/home/demo/aurora-workspace", request.directory)
        assertEquals("pi", request.agent)
        // Provider-qualified: a bare id would be ambiguous across providers.
        assertEquals("mistral/flash", request.model)
        assertEquals("off", request.effort)

        // The runtime started on another model; the shared transaction fixed
        // it before the prompt.
        assertEquals(listOf("model:mistral/flash"), harness.session.operations)
        assertEquals(1, harness.session.sends.size)
        assertEquals("hello from home", harness.session.sends.single().text)
        val state = harness.viewModel.uiState.value
        assertEquals(FirstSendStage.Delivered, state.firstSend?.stage)
        assertFalse(state.sending)
        assertEquals("", harness.store.load(HUB)?.text)
    }

    @Test
    fun `double taps never duplicate spawn or delivery`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("only once")
        harness.viewModel.sendFirstMessage()
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.spawnCalls.size)
        assertEquals(1, harness.session.sendAttempts)
    }

    @Test
    fun `configuration mismatch prevents inference and retains the draft`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.openConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectDraftEffort("high")
        harness.viewModel.applyConfiguration()
        testScheduler.runCurrent()
        harness.session.effortAfter = "medium" // native clamp

        harness.viewModel.updateText("mismatch message")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(0, harness.session.sendAttempts)
        assertEquals(FirstSendStage.ConfigFailed, harness.viewModel.uiState.value.firstSend?.stage)
        assertEquals("mismatch message", harness.store.load(HUB)?.text)
        assertEquals(
            "The session's model or effort did not match the selection.",
            harness.viewModel.uiState.value.firstSend?.reason,
        )
    }

    @Test
    fun `lost spawn acknowledgement is never respawned and survives recreation`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.spawnFailure = IOException("timeout")
        harness.viewModel.updateText("spawn unknown")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.spawnCalls.size)
        assertEquals(FirstSendStage.SpawnUnknown, harness.viewModel.uiState.value.firstSend?.stage)
        harness.viewModel.retryFirstSend()
        testScheduler.runCurrent()
        assertEquals(1, harness.spawnCalls.size, "an unknown spawn must not be retried")
        assertEquals(FirstSendStage.SpawnUnknown, harness.firstSendStore.load(HUB)?.stage)

        val reopened = harness.newViewModel()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SpawnUnknown, reopened.uiState.value.firstSend?.stage)
        reopened.enterNewChat()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SpawnUnknown, reopened.uiState.value.firstSend?.stage)
        assertEquals("spawn unknown", harness.store.load(HUB)?.text)
    }

    @Test
    fun `lost send acknowledgement is never resent and survives recreation`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.session.failSend = IOException("reset after write")
        harness.viewModel.updateText("send unknown")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.session.sendAttempts)
        assertEquals(FirstSendStage.SendUnknown, harness.viewModel.uiState.value.firstSend?.stage)
        harness.viewModel.retryFirstSend()
        testScheduler.runCurrent()
        assertEquals(1, harness.session.sendAttempts, "an unknown delivery must not be resent")

        val reopened = harness.newViewModel()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SendUnknown, reopened.uiState.value.firstSend?.stage)
        assertEquals("send unknown", harness.store.load(HUB)?.text)
    }

    @Test
    fun `process death before settlement restores a conservative unknown stage`() = runTest {
        val preparing = Harness(backgroundScope, firstSendStore = InMemoryFirstSendStore().also {
            kotlinx.coroutines.runBlocking { it.save(record(FirstSendStage.Preparing)) }
        })
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SpawnUnknown, preparing.viewModel.uiState.value.firstSend?.stage)

        val sending = Harness(backgroundScope, firstSendStore = InMemoryFirstSendStore().also {
            kotlinx.coroutines.runBlocking { it.save(record(FirstSendStage.Sending, sessionId = "session-1")) }
        })
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SendUnknown, sending.viewModel.uiState.value.firstSend?.stage)
    }

    @Test
    fun `attachment upload failure stops before the prompt`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("with a file")
        harness.viewModel.addAttachment(
            LocalDraftAttachment("a1", "content://doc/1", "one.txt", "text/plain", 3),
        )
        harness.uploadFailure = IOException("gone")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.uploadCalls.size)
        assertEquals(0, harness.session.sendAttempts)
        assertEquals(FirstSendStage.AttachmentsFailed, harness.viewModel.uiState.value.firstSend?.stage)
        assertEquals(1, harness.store.load(HUB)?.attachments?.size)
    }

    @Test
    fun `selected attachment reaches the intended conversation`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("send the file")
        harness.viewModel.addAttachment(
            LocalDraftAttachment("a1", "content://doc/1", "one.txt", "text/plain", 3),
        )
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.uploadCalls.size)
        val request = harness.session.sends.single()
        assertEquals("/uploads/a1", request.attachments?.single()?.path)
        assertEquals(FirstSendStage.Delivered, harness.viewModel.uiState.value.firstSend?.stage)
    }

    @Test
    fun `failed journal publication prevents the spawn`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.firstSendStore.failSave = true
        harness.viewModel.updateText("do not spawn")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(0, harness.spawnCalls.size)
        assertEquals("do not spawn", harness.store.load(HUB)?.text)
        assertTrue(harness.viewModel.uiState.value.firstSend != null)
    }

    @Test
    fun `missing machine retains the draft and never spawns`() = runTest {
        val harness = Harness(backgroundScope, machines = emptyList(), prefs = NewSessionPrefsData())
        testScheduler.runCurrent()
        harness.viewModel.updateText("keep me offline")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        testScheduler.advanceTimeBy(400)
        testScheduler.runCurrent()

        assertEquals(0, harness.spawnCalls.size)
        assertEquals("keep me offline", harness.store.load(HUB)?.text)
    }

    @Test
    fun `delivered send clears the draft and emits the conversation`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        val events = mutableListOf<NewChatEvent>()
        val collector = backgroundScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            harness.viewModel.events.collect { events += it }
        }
        harness.viewModel.updateText("deliver me")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        val expected: List<NewChatEvent> = listOf(NewChatEvent.Delivered("session-1"))
        assertEquals(expected, events)
        assertEquals("", harness.store.load(HUB)?.text)

        // Delivered is settled: a fresh New Chat must not restore its
        // completion banner, and the journal is cleared.
        val reopened = harness.newViewModel()
        testScheduler.runCurrent()
        assertNull(reopened.uiState.value.firstSend)
        assertNull(harness.firstSendStore.load(HUB))
        // The explicit selection survives; only the settled handoff is cleared.
        assertEquals(flash, reopened.uiState.value.config.actual?.model)
        assertEquals("off", reopened.uiState.value.config.actual?.effort)
        assertEquals(1, harness.spawnCalls.size)
        collector.cancel()
    }

    @Test
    fun `Configure immediately after delivery clears stale state and sends again`() = runTest {
        val harness = Harness(backgroundScope)
        testScheduler.runCurrent()
        harness.viewModel.updateText("first delivery")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.Delivered, harness.viewModel.uiState.value.firstSend?.stage)

        // No Dismiss: tapping Configure on the freshly opened New Chat must
        // work immediately.
        harness.viewModel.openConfiguration()
        testScheduler.runCurrent()
        assertNull(harness.viewModel.uiState.value.firstSend)
        assertTrue(harness.viewModel.uiState.value.configureOpen)
        assertNull(harness.firstSendStore.load(HUB))

        harness.viewModel.selectDraftModel(otherFlash)
        harness.viewModel.selectDraftEffort("high")
        harness.viewModel.applyConfiguration()
        harness.viewModel.updateText("second delivery")
        harness.viewModel.sendFirstMessage()
        testScheduler.runCurrent()

        assertEquals(2, harness.spawnCalls.size)
        assertEquals(2, harness.session.sendAttempts)
        assertEquals(FirstSendStage.Delivered, harness.viewModel.uiState.value.firstSend?.stage)
        assertEquals(otherFlash, harness.viewModel.uiState.value.config.actual?.model)
        assertEquals("high", harness.viewModel.uiState.value.config.actual?.effort)
    }

    @Test
    fun `explicit New Chat clears a settled delivery but keeps an unknown one`() = runTest {
        val delivered = Harness(backgroundScope)
        testScheduler.runCurrent()
        delivered.viewModel.updateText("settled")
        delivered.viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        delivered.viewModel.enterNewChat()
        testScheduler.runCurrent()
        assertNull(delivered.viewModel.uiState.value.firstSend)
        assertNull(delivered.firstSendStore.load(HUB))

        val unknown = Harness(backgroundScope)
        testScheduler.runCurrent()
        unknown.session.failSend = IOException("reset after write")
        unknown.viewModel.updateText("unknown")
        unknown.viewModel.sendFirstMessage()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SendUnknown, unknown.viewModel.uiState.value.firstSend?.stage)
        unknown.viewModel.enterNewChat()
        testScheduler.runCurrent()
        assertEquals(FirstSendStage.SendUnknown, unknown.viewModel.uiState.value.firstSend?.stage)
        assertEquals(FirstSendStage.SendUnknown, unknown.firstSendStore.load(HUB)?.stage)
    }


    // ---------------------------------------------- default selection (CFG-03) --

    @Test
    fun `cold start adopts the probe's authoritative default over catalog order`() = runTest {
        // currentModelId is the machine probe's get_state report: the
        // workspace's configured Pi default. It must win over models.first().
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = "text-only", currentProvider = "plain"),
        )
        testScheduler.runCurrent()

        val model = harness.viewModel.uiState.value.config.actual?.model
        assertEquals(PiSelectedModel("plain", "text-only"), model)
    }

    @Test
    fun `provider-qualified probe default disambiguates duplicate model ids`() = runTest {
        // "flash" exists at two providers; get_state's provider selects the
        // exact entry instead of guessing.
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = "flash", currentProvider = "other"),
        )
        testScheduler.runCurrent()

        assertEquals(otherFlash, harness.viewModel.uiState.value.config.actual?.model)
    }

    @Test
    fun `bare ambiguous probe default is not resolved from catalog order`() = runTest {
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = "flash", currentProvider = null),
        )
        testScheduler.runCurrent()

        assertNull(harness.viewModel.uiState.value.config.actual?.model)
        assertNull(harness.store.load(HUB)?.model)
    }

    @Test
    fun `missing probe default is not resolved from catalog order`() = runTest {
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = null, currentProvider = null),
        )
        testScheduler.runCurrent()

        assertNull(harness.viewModel.uiState.value.config.actual?.model)
        assertNull(harness.store.load(HUB)?.model)
    }

    @Test
    fun `unknown probe default is not resolved from catalog order`() = runTest {
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = "not-in-catalog", currentProvider = "mistral"),
        )
        testScheduler.runCurrent()

        assertNull(harness.viewModel.uiState.value.config.actual?.model)
        assertNull(harness.store.load(HUB)?.model)
    }

    @Test
    fun `unselected draft requires an explicit model choice before Done`() = runTest {
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = null, currentProvider = null),
        )
        testScheduler.runCurrent()
        harness.viewModel.openConfiguration()
        testScheduler.runCurrent()

        // No draft is fabricated from catalog order; the sheet offers the
        // existing picker. Simulate its explicit selection.
        assertNull(harness.viewModel.uiState.value.config.draft)
        harness.viewModel.selectDraftModel(otherFlash)
        harness.viewModel.applyConfiguration()
        testScheduler.runCurrent()

        val state = harness.viewModel.uiState.value
        assertFalse(state.configureOpen)
        assertEquals(otherFlash, state.config.actual?.model)
        assertEquals(otherFlash, harness.store.load(HUB)?.model)
        assertTrue(state.config.actual?.effort != null)
    }

    @Test
    fun `saved pair wins over the probe default`() = runTest {
        val saved = LocalChatDraft(
            hubUrl = HUB,
            text = "kept",
            model = otherFlash,
            effort = "low",
            machineId = "m1",
            workspace = "/home/demo/aurora-workspace",
        )
        val harness = Harness(
            backgroundScope,
            initialDraft = saved,
            response = catalog.copy(currentModelId = "text-only", currentProvider = "plain"),
        )
        testScheduler.runCurrent()

        val config = harness.viewModel.uiState.value.config
        assertEquals(otherFlash, config.actual?.model)
        assertEquals("low", config.actual?.effort)
    }

    @Test
    fun `opening Configure before the catalog loads waits and seeds the probe default`() = runTest {
        // CFG-01: the sheet must show a loading state (no draft yet) and seed
        // from the probe default the moment the catalog lands.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val harness = Harness(
            backgroundScope,
            response = catalog.copy(currentModelId = "text-only", currentProvider = "plain"),
            catalogGate = gate,
        )
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.uiState.value.defaults.available)

        harness.viewModel.openConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.uiState.value.configureOpen)
        // Catalog still in flight: no draft exists yet (the sheet's loading state).
        assertNull(harness.viewModel.uiState.value.config.draft)
        assertTrue(harness.viewModel.uiState.value.config.catalogLoading)

        gate.complete(Unit)
        testScheduler.runCurrent()
        val config = harness.viewModel.uiState.value.config
        assertFalse(config.catalogLoading)
        assertEquals(PiSelectedModel("plain", "text-only"), config.draft?.model)
    }

    @Test
    fun `catalog retry performs a real second request and recovers`() = runTest {
        // CFG-01: a failed catalog read shows an error; an explicit retry
        // performs a real second request and adopts the default on success.
        val harness = Harness(backgroundScope, failCatalog = IOException("hub unreachable"))
        testScheduler.runCurrent()
        assertNull(harness.viewModel.uiState.value.config.actual?.model)

        harness.viewModel.retryCatalog()
        testScheduler.runCurrent()
        assertEquals(2, harness.catalogCalls)
        assertNull(harness.viewModel.uiState.value.config.actual?.model)

        harness.failCatalog = null
        harness.viewModel.retryCatalog()
        testScheduler.runCurrent()
        assertEquals(3, harness.catalogCalls)
        assertEquals(flash, harness.viewModel.uiState.value.config.actual?.model)
    }
}
