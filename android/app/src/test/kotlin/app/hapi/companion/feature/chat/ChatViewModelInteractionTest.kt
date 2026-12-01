package app.hapi.companion.feature.chat

import app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus
import app.hapi.companion.feature.chat.attachments.PreparedAttachment
import app.hapi.companion.feature.chat.attachments.PrepareResult
import app.hapi.companion.feature.chat.composer.ChatDrafts
import app.hapi.companion.feature.chat.composer.PendingSchedule
import app.hapi.companion.feature.share.PendingShare
import app.hapi.companion.feature.share.SharedFile
import app.hapi.companion.feature.share.SharedFileStatus
import app.hapi.data.api.ApiError
import app.hapi.data.api.ChatSessionApi
import app.hapi.data.api.MessagesQuery
import app.hapi.data.sse.SseEngine
import app.hapi.data.sse.SseRawEvent
import app.hapi.data.sse.SseTransport
import app.hapi.data.sse.TransportEvent
import app.hapi.data.store.LastSeenStore
import app.hapi.data.store.MachineListStore
import app.hapi.data.store.MessageWindowStores
import app.hapi.data.store.ScratchlistAttachmentDeleteResult
import app.hapi.data.store.ScratchlistCreateResult
import app.hapi.data.store.ScratchlistEntryOps
import app.hapi.data.store.ScratchlistMoveDirection
import app.hapi.data.store.ScratchlistSessionState
import app.hapi.data.store.ScratchlistUploadResult
import app.hapi.data.store.SessionDetailStore
import app.hapi.data.store.SessionScratchlist
import app.hapi.data.store.StoreSyncTargets
import app.hapi.protocol.catalog.PermissionMode
import app.hapi.protocol.window.MessageStatus
import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.AgentStateRequest
import app.hapi.protocol.wire.ApprovePermissionRequest
import app.hapi.protocol.wire.CancelMessageResponse
import app.hapi.protocol.wire.MessageContextResponse
import app.hapi.protocol.chat.NormalizedMessage
import app.hapi.protocol.chat.normalizeDecryptedMessage
import app.hapi.protocol.wire.CodexModelsResponse
import app.hapi.protocol.wire.DecryptedMessage
import app.hapi.protocol.wire.DeleteUploadResponse
import app.hapi.protocol.wire.FeaturesResponse
import app.hapi.protocol.wire.InputTranslationFeature
import app.hapi.protocol.wire.FileSearchItem
import app.hapi.protocol.wire.FileSearchResponse
import app.hapi.protocol.wire.HapiJson
import app.hapi.protocol.wire.Machine
import app.hapi.protocol.wire.MessagesPage
import app.hapi.protocol.wire.MessagesResponse
import app.hapi.protocol.wire.OptionalField
import app.hapi.protocol.wire.QueuedStateResponse
import app.hapi.protocol.wire.ReopenSessionResponse
import app.hapi.protocol.wire.ResumeSessionResponse
import app.hapi.protocol.wire.RetryIndeterminateMessageResponse
import app.hapi.protocol.wire.SendMessageRequest
import app.hapi.protocol.wire.Session
import app.hapi.protocol.wire.SessionMetadata
import app.hapi.protocol.wire.SessionCapabilities
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import app.hapi.protocol.wire.SlashCommand
import app.hapi.protocol.wire.SlashCommandsResponse
import app.hapi.protocol.wire.SteerQueuedMessageResponse
import app.hapi.protocol.wire.SyncEvent
import app.hapi.protocol.wire.UploadFileResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

private const val IX_SESSION = "sess-1"

// ------------------------------------------------------------------ fakes --

private class InteractionSessionStore : SessionDetailStore {
    val summaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    override val sessions: StateFlow<List<SessionSummary>> = summaries

    private val details = MutableStateFlow<Map<String, Session>>(emptyMap())
    var detailToLoad: Session? = null
    val calls = MutableStateFlow<List<String>>(emptyList())

    private fun record(call: String) {
        calls.value = calls.value + call
    }

    fun setDetail(session: Session) {
        details.value = details.value + (session.id to session)
    }

    override fun sessionDetail(sessionId: String): Flow<Session?> =
        details.map { it[sessionId] }.distinctUntilChanged()

    override fun currentDetail(sessionId: String): Session? = details.value[sessionId]

    override suspend fun loadSessionDetail(sessionId: String): Session {
        record("loadDetail:$sessionId")
        val session = detailToLoad ?: throw RuntimeException("no scripted detail")
        details.value = details.value + (sessionId to session.copy(id = sessionId))
        return session
    }

    override fun releaseDetail(sessionId: String) {
        details.value = details.value - sessionId
    }

    override fun updateDetailLocal(sessionId: String, transform: (Session) -> Session) {
        val current = details.value[sessionId] ?: return
        details.value = details.value + (sessionId to transform(current))
    }

    override suspend fun refresh() = record("refresh")
    override fun scheduleRefresh() = record("scheduleRefresh")
    override suspend fun fullResync() = record("fullResync")
    override fun applySessionEvent(scope: app.hapi.data.sse.SseSubscriptionKey, event: SyncEvent) = record("event")
    override suspend fun setPinMode(sessionId: String, mode: String) = record("pin")
    override suspend fun archiveSession(sessionId: String) = record("archive")

    var renameFailure: Exception? = null
    override suspend fun renameSession(sessionId: String, name: String) {
        record("rename:$sessionId:$name")
        renameFailure?.let { throw it }
    }

    var deleteFailure: Exception? = null
    override suspend fun deleteSession(sessionId: String) {
        record("delete:$sessionId")
        deleteFailure?.let { throw it }
    }

    var reopenResult: ReopenSessionResponse? = null
    var reopenFailure: Exception? = null
    override suspend fun reopenSession(sessionId: String): ReopenSessionResponse {
        record("reopen:$sessionId")
        reopenFailure?.let { throw it }
        return reopenResult ?: ReopenSessionResponse(sessionId = sessionId, resumed = true)
    }
}

private class InteractionMachineStore : MachineListStore {
    override val machines: StateFlow<List<Machine>> = MutableStateFlow(emptyList())
    override suspend fun refresh() {}
    override fun scheduleRefresh() {}
    override fun applyMachineEvent(event: SyncEvent.MachineUpdated) {}
}

/** Records every interaction call; failures/results are scriptable per endpoint. */
private class RecordingChatApi : ChatSessionApi {
    val sendCalls = MutableStateFlow<List<Pair<String, SendMessageRequest>>>(emptyList())
    val sendFailures = ArrayDeque<Exception?>()
    var sendGate: CompletableDeferred<Unit>? = null

    var resumeResult: ResumeSessionResponse? = null
    var onResume: (() -> Unit)? = null
    val resumeCalls = MutableStateFlow<List<Pair<String, String?>>>(emptyList())

    var cancelResult: CancelMessageResponse = CancelMessageResponse(status = "cancelled")
    val cancelCalls = MutableStateFlow<List<String>>(emptyList())
    /** Hold cancel round-trips open to interleave schedule picks mid-edit. */
    var cancelGate: CompletableDeferred<Unit>? = null

    var steerResult: SteerQueuedMessageResponse = SteerQueuedMessageResponse(status = "steered")
    val steerCalls = MutableStateFlow<List<String>>(emptyList())

    val approveCalls = MutableStateFlow<List<Pair<String, ApprovePermissionRequest>>>(emptyList())
    var approveFailure: Exception? = null
    val denyCalls = MutableStateFlow<List<Pair<String, String?>>>(emptyList())

    val configCalls = MutableStateFlow<List<String>>(emptyList())
    var configFailure: Exception? = null
    var onPiModel: ((String, String) -> Unit)? = null
    var piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
        app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
            thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
    ))
    var effortGate: CompletableDeferred<Unit>? = null
    var onEffort: ((String?) -> Unit)? = null
    var piStateResult: app.hapi.protocol.wire.PiStateResponse? = null
    var piStateHandler: (suspend () -> app.hapi.protocol.wire.PiStateResponse)? = null
    var piStateReads = 0
    var piModelsHandler: (suspend () -> app.hapi.protocol.wire.PiModelsResponse)? = null

    /** Machine-level catalog (read-only probe) for the inactive-session fallback. */
    var machinePiModelsResult: app.hapi.protocol.wire.PiModelsResponse? = null
    var machinePiModelsCalls = 0
    override suspend fun getMachinePiModels(machineId: String): app.hapi.protocol.wire.PiModelsResponse {
        machinePiModelsCalls += 1
        return machinePiModelsResult
            ?: throw UnsupportedOperationException("Pi machine catalog is not scripted")
    }

    val retryCalls = MutableStateFlow<List<String>>(emptyList())

    var codexModelsResult: CodexModelsResponse = CodexModelsResponse(success = false, error = "not scripted")

    override suspend fun getMessages(sessionId: String, query: MessagesQuery): MessagesResponse =
        MessagesResponse(
            messages = emptyList(),
            page = MessagesPage(
                // Direction must match the query: a "latest" answer to an
                // after-query means reset and would wipe ingested rows.
                direction = when (query) {
                    is MessagesQuery.After -> "after"
                    is MessagesQuery.Before -> "before"
                    is MessagesQuery.Latest -> "latest"
                },
                limit = 200,
                epoch = 1,
                reset = false,
                hasMore = false,
            ),
        )

    override suspend fun getQueuedState(sessionId: String, localIds: List<String>): QueuedStateResponse =
        QueuedStateResponse(queuedLocalIds = localIds, invokedLocalMessages = emptyList())

    override suspend fun getMessageContext(sessionId: String, messageId: String): MessageContextResponse? = null

    override suspend fun sendMessage(sessionId: String, message: SendMessageRequest) {
        sendCalls.value = sendCalls.value + (sessionId to message)
        sendGate?.await()
        sendFailures.removeFirstOrNull()?.let { throw it }
    }

    override suspend fun cancelMessage(sessionId: String, messageId: String): CancelMessageResponse {
        cancelCalls.value = cancelCalls.value + messageId
        cancelGate?.await()
        return cancelResult
    }

    override suspend fun retryIndeterminateMessage(sessionId: String, messageId: String): RetryIndeterminateMessageResponse {
        retryCalls.value = retryCalls.value + messageId
        return RetryIndeterminateMessageResponse(status = "retried", localId = messageId)
    }

    override suspend fun steerMessage(sessionId: String, messageId: String): SteerQueuedMessageResponse {
        steerCalls.value = steerCalls.value + messageId
        return steerResult
    }

    override suspend fun abortSession(sessionId: String) {
        configCalls.value = configCalls.value + "abort:$sessionId"
    }

    override suspend fun clearConversation(sessionId: String): ResumeSessionResponse = error("Unexpected clear")

    var featuresResult: FeaturesResponse = FeaturesResponse()
    override suspend fun getFeatures(): FeaturesResponse = featuresResult

    var hubSettingsResult: app.hapi.protocol.wire.HubSettingsResponse = app.hapi.protocol.wire.HubSettingsResponse()
    override suspend fun getHubSettings(): app.hapi.protocol.wire.HubSettingsResponse = hubSettingsResult

    val translateCalls = MutableStateFlow<List<Pair<String, Boolean>>>(emptyList())
    var translateFailure: Exception? = null
    override suspend fun setSessionTranslateInput(sessionId: String, enabled: Boolean) {
        translateCalls.value = translateCalls.value + (sessionId to enabled)
        translateFailure?.let { throw it }
    }

    val planCalls = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    var planGate: CompletableDeferred<Unit>? = null
    val planFailures = ArrayDeque<Exception?>()
    override suspend fun implementCodexPlan(sessionId: String, planId: String) {
        planCalls.value = planCalls.value + (sessionId to planId)
        planGate?.await()
        planFailures.removeFirstOrNull()?.let { throw it }
    }

    override suspend fun resumeSession(sessionId: String, permissionMode: String?): ResumeSessionResponse {
        resumeCalls.value = resumeCalls.value + (sessionId to permissionMode)
        onResume?.invoke()
        return resumeResult ?: throw RuntimeException("resume not scripted")
    }

    override suspend fun approvePermission(sessionId: String, requestId: String, options: ApprovePermissionRequest) {
        approveCalls.value = approveCalls.value + (requestId to options)
        approveFailure?.let { throw it }
    }

    override suspend fun denyPermission(sessionId: String, requestId: String, decision: String?) {
        denyCalls.value = denyCalls.value + (requestId to decision)
    }

    override suspend fun setPermissionMode(sessionId: String, mode: String) {
        configCalls.value = configCalls.value + "mode:$mode"
        configFailure?.let { throw it }
    }

    override suspend fun setModel(sessionId: String, model: String?) {
        configCalls.value = configCalls.value + "model:$model"
        configFailure?.let { throw it }
    }

    override suspend fun setModel(sessionId: String, provider: String, modelId: String) {
        configCalls.value = configCalls.value + "pi-model:$provider/$modelId"
        piStateResult = piStateResult?.copy(
            success = true,
            model = app.hapi.protocol.wire.PiSelectedModel(provider, modelId),
            thinkingLevel = "off",
        )
        onPiModel?.invoke(provider, modelId)
    }

    override suspend fun getSessionPiModels(sessionId: String): app.hapi.protocol.wire.PiModelsResponse =
        piModelsHandler?.invoke() ?: piModelsResult

    override suspend fun getSessionPiState(sessionId: String): app.hapi.protocol.wire.PiStateResponse {
        piStateReads += 1
        return piStateHandler?.invoke()
            ?: piStateResult
            ?: app.hapi.protocol.wire.PiStateResponse(success = false, error = "native state not scripted")
    }

    override suspend fun setEffort(sessionId: String, effort: String?) {
        configCalls.value = configCalls.value + "effort:$effort"
        effortGate?.await()
        configFailure?.let { throw it }
        piStateResult = piStateResult?.copy(success = true, thinkingLevel = effort)
        onEffort?.invoke(effort)
    }

    override suspend fun setModelReasoningEffort(sessionId: String, modelReasoningEffort: String?) {
        configCalls.value = configCalls.value + "modelReasoningEffort:$modelReasoningEffort"
        configFailure?.let { throw it }
    }

    override suspend fun getSessionCodexModels(sessionId: String): CodexModelsResponse = codexModelsResult

    var slashCommandsResult: SlashCommandsResponse = SlashCommandsResponse(success = false, error = "not scripted")
    val slashCommandsCalls = MutableStateFlow(0)
    override suspend fun getSlashCommands(sessionId: String): SlashCommandsResponse {
        slashCommandsCalls.value += 1
        return slashCommandsResult
    }

    var fileSearchResult: FileSearchResponse = FileSearchResponse(success = false, error = "not scripted")
    var fileSearchFailure: Exception? = null
    /** Non-null ⇒ the file RPC records its call then parks until completed. */
    var fileSearchGate: CompletableDeferred<Unit>? = null
    val fileSearchCalls = MutableStateFlow<List<Triple<String, String, Int?>>>(emptyList())
    override suspend fun searchSessionFiles(sessionId: String, query: String, limit: Int?): FileSearchResponse {
        fileSearchCalls.value = fileSearchCalls.value + Triple(sessionId, query, limit)
        fileSearchGate?.await()
        fileSearchFailure?.let { throw it }
        return fileSearchResult
    }

    var uploadResult: UploadFileResponse = UploadFileResponse(success = true, path = "/uploads/ok")

    /** When set, uploads park here (in-flight chip tests). */
    var uploadGate: CompletableDeferred<Unit>? = null
    val uploadCalls = MutableStateFlow<List<String>>(emptyList())
    override suspend fun uploadFile(
        sessionId: String,
        filename: String,
        contentBase64: String,
        mimeType: String,
    ): UploadFileResponse {
        uploadCalls.value = uploadCalls.value + filename
        uploadGate?.await()
        return uploadResult
    }

    val deleteUploadCalls = MutableStateFlow<List<String>>(emptyList())
    override suspend fun deleteUpload(sessionId: String, path: String): DeleteUploadResponse {
        deleteUploadCalls.value = deleteUploadCalls.value + path
        return DeleteUploadResponse(success = true)
    }
}

private class FakeDrafts : ChatDrafts {
    val map = mutableMapOf<String, String>()
    val sharedReceipts = mutableSetOf<Pair<String, String>>()
    var loadGate: CompletableDeferred<Unit>? = null
    override suspend fun load(sessionId: String): String? {
        loadGate?.await()
        return map[sessionId]
    }
    override suspend fun appendSharedText(sessionId: String, requestId: String, currentText: String, text: String): String {
        if (!sharedReceipts.add(sessionId to requestId)) return currentText
        return app.hapi.companion.feature.chat.composer.appendSharedText(currentText, text).also { save(sessionId, it) }
    }
    override suspend fun save(sessionId: String, text: String) {
        if (text.isBlank()) map.remove(sessionId) else map[sessionId] = text
    }

    override suspend fun clear(sessionId: String) {
        map.remove(sessionId)
    }

    override suspend fun move(fromSessionId: String, toSessionId: String) {
        val moved = map.remove(fromSessionId) ?: return
        if (map[toSessionId].isNullOrEmpty()) map[toSessionId] = moved
    }
}

private fun okTransport(): SseTransport = object : SseTransport {
    override fun open(url: String, lastEventId: String?) = flow<TransportEvent> {
        emit(TransportEvent.Connected)
        emit(
            TransportEvent.Event(
                SseRawEvent(
                    id = null,
                    data = """{"type":"connection-changed","data":{"status":"connected","subscriptionId":"sub-1","resume":"ok"}}""",
                ),
            ),
        )
        awaitCancellation()
    }
}

private fun detail(
    id: String = IX_SESSION,
    flavor: String = "claude",
    active: Boolean = true,
    thinking: Boolean = false,
    permissionMode: String? = "default",
    model: String? = null,
    effort: String? = null,
    agentState: AgentState? = null,
): Session = Session(
    id = id,
    namespace = "default",
    seq = 1,
    createdAt = 1,
    updatedAt = 1,
    active = active,
    metadata = SessionMetadata(path = "/repo/app", host = "devbox", flavor = flavor),
    metadataVersion = 1,
    agentState = agentState,
    agentStateVersion = 1,
    thinking = thinking,
    thinkingAt = 0,
    model = model,
    effort = effort,
    permissionMode = permissionMode,
)

private fun bashRequest(command: String = "rm -rf build") = AgentStateRequest(
    tool = "Bash",
    arguments = buildJsonObject { put("command", command) },
)

/** Recording [SessionScratchlist] fake for the park/badge seam (B-M4d). */
private class FakeScratchlist : SessionScratchlist {
    val created = mutableListOf<Pair<String, String>>()
    var createResult: (String) -> ScratchlistCreateResult = { text ->
        ScratchlistCreateResult.Created(
            app.hapi.protocol.wire.ScratchlistEntry(entryId = "hub-1", text = text, createdAt = 1, updatedAt = 2)
        )
    }
    val sessionState = MutableStateFlow(ScratchlistSessionState())

    override fun state(sessionId: String): Flow<ScratchlistSessionState> = sessionState
    override fun currentState(sessionId: String): ScratchlistSessionState = sessionState.value
    override fun open(sessionId: String) = Unit
    override fun release(sessionId: String) = Unit
    override suspend fun refresh(sessionId: String) = Unit
    override suspend fun createEntry(
        sessionId: String,
        text: String,
        attachments: List<app.hapi.protocol.wire.ScratchlistAttachment>,
    ): ScratchlistCreateResult {
        created += sessionId to text.trim()
        return createResult(text)
    }
    override suspend fun updateEntry(
        sessionId: String,
        entryId: String,
        text: String?,
        attachments: List<app.hapi.protocol.wire.ScratchlistAttachment>?,
    ): Boolean = true
    override suspend fun deleteEntry(sessionId: String, entryId: String): Boolean = true
    override fun moveEntry(sessionId: String, entryId: String, direction: ScratchlistMoveDirection) {
        sessionState.value = sessionState.value.copy(
            entries = ScratchlistEntryOps.moveEntry(sessionState.value.entries, entryId, direction)
        )
    }
    override suspend fun uploadAttachment(
        sessionId: String,
        filename: String,
        bytes: ByteArray,
        mimeType: String,
    ): ScratchlistUploadResult = ScratchlistUploadResult.Failed("unused")
    override suspend fun deleteAttachment(
        sessionId: String,
        attachmentId: String,
    ): ScratchlistAttachmentDeleteResult = ScratchlistAttachmentDeleteResult.Removed
    override suspend fun limits(sessionId: String) = app.hapi.protocol.wire.ScratchlistAttachmentLimits.DEFAULT
}

private class InteractionHarness(
    testScope: TestScope,
    detail: Session = detail(),
    val scratchlist: FakeScratchlist? = null,
    val piRecoveryStore: app.hapi.companion.feature.chat.PiConfigurationRecoveryStore? = null,
    transport: app.hapi.data.sse.SseTransport = okTransport(),
    snapshots: app.hapi.data.store.WindowSnapshots? = null,
) {
    val recovery: app.hapi.companion.feature.chat.PiConfigurationRecoveryStore =
        piRecoveryStore ?: app.hapi.companion.feature.chat.InMemoryPiConfigurationRecoveryStore()
    val admission = app.hapi.companion.feature.chat.PiDeliveryAdmission { recovery }
    val api = RecordingChatApi().apply {
        if (detail.metadata?.flavor == "pi") {
            piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = detail.metadata?.piSelectedModel,
                thinkingLevel = detail.effort ?: "off",
                isStreaming = detail.thinking,
            )
        }
    }
    val scope = testScope.backgroundScope
    val sessionStore = InteractionSessionStore().apply {
        detailToLoad = detail
        setDetail(detail)
    }
    val drafts = FakeDrafts()
    val messageWindows = MessageWindowStores(api = api, scope = scope, snapshots = snapshots)
    val engine = SseEngine(
        baseUrl = "http://hub.test",
        transport = transport,
        tokenProvider = { "jwt" },
        scope = scope,
        nowMs = { testScope.testScheduler.currentTime },
    )
    var localIdCounter = 0
    val viewModel = ChatViewModel(
        sessionId = IX_SESSION,
        api = api,
        sessionStore = sessionStore,
        machineStore = InteractionMachineStore(),
        lastSeenStore = LastSeenStore(scope),
        messageWindows = messageWindows,
        sseEngine = engine,
        syncTargets = StoreSyncTargets(sessionStore, InteractionMachineStore(), scope, messageWindows),
        scope = scope,
        drafts = drafts,
        piAdmission = admission,
        hubKey = "test-hub",
        piRecoveryStore = recovery,
        scratchlist = scratchlist,
        pipelineDispatcher = StandardTestDispatcher(testScope.testScheduler),
        uiDispatcher = StandardTestDispatcher(testScope.testScheduler),
        draftSaveDebounceMs = 10,
        now = { 1_000L },
        localIdGenerator = { "local-${++localIdCounter}" },
    )

    fun anotherViewModel(testScope: TestScope, holderScope: kotlinx.coroutines.CoroutineScope = scope): ChatViewModel {
        val machines = InteractionMachineStore()
        return ChatViewModel(
            sessionId = IX_SESSION, api = api, sessionStore = sessionStore, machineStore = machines,
            lastSeenStore = LastSeenStore(holderScope), messageWindows = messageWindows, sseEngine = engine,
            syncTargets = StoreSyncTargets(sessionStore, machines, holderScope, messageWindows), scope = holderScope,
            piAdmission = admission,
            hubKey = "test-hub",
            piRecoveryStore = recovery,
            pipelineDispatcher = StandardTestDispatcher(testScope.testScheduler),
            uiDispatcher = StandardTestDispatcher(testScope.testScheduler),
        )
    }

    suspend fun window() = messageWindows.open(IX_SESSION)
}

// ------------------------------------------------------------------ tests --

class ChatViewModelInteractionTest {

    @Test fun `Pi no change apply does not issue mutation requests`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `Pi ViewModel applies provider model then effort with confirmed state`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        var actual = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, actual)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels =
            harness.api.piModelsResult.availableModels!! + app.hapi.protocol.wire.PiModelSummary(
                "other", "new", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")))
        harness.api.onPiModel = { provider, model ->
            actual = actual.copy(model = model, metadata = actual.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel(provider, model)))
            harness.sessionStore.detailToLoad = actual
            harness.sessionStore.setDetail(actual)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                thinkingLevel = "off",
                isStreaming = false,
            )
        }
        harness.api.onEffort = { value ->
            actual = actual.copy(effort = value)
            harness.sessionStore.detailToLoad = actual
            harness.sessionStore.setDetail(actual)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = actual.metadata?.piSelectedModel,
                thinkingLevel = value,
                isStreaming = false,
            )
        }
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "new"))
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        assertEquals(listOf("pi-model:other/new", "effort:high"), harness.api.configCalls.value)
        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
        assertEquals("other", harness.viewModel.piConfiguration.value.actual?.model?.provider)
    }

    @Test fun `Pi provider switch disambiguates a model id shared by two providers`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
            app.hapi.protocol.wire.PiModelSummary("other", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        ))
        harness.api.onPiModel = { provider, model ->
            val updated = pi.copy(model = model, metadata = pi.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel(provider, model)))
            harness.sessionStore.detailToLoad = updated
            harness.sessionStore.setDetail(updated)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                thinkingLevel = "off",
                isStreaming = false,
            )
        }
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "flash"))
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()

        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        assertEquals(listOf("pi-model:other/flash"), harness.api.configCalls.value)
        assertEquals("other", harness.viewModel.piConfiguration.value.actual?.model?.provider)
        assertEquals("flash", harness.viewModel.piConfiguration.value.actual?.model?.modelId)
    }

    @Test fun `Pi model switch re-applies the requested effort and publishes the native pair`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "high").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels =
            harness.api.piModelsResult.availableModels!! + app.hapi.protocol.wire.PiModelSummary(
                "other", "new", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")))
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "new"))
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        // The old cache was also high, but native reset to off on set_model;
        // the effort call is still required and the resulting pair is native.
        assertEquals(listOf("pi-model:other/new", "effort:high"), harness.api.configCalls.value)
        assertEquals("other", harness.viewModel.piConfiguration.value.actual?.model?.provider)
        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
    }

    @Test fun `unresolved mutation survives process recreation and cached inactivity`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val store = InMemoryPiConfigurationRecoveryStore()
        store.save(IX_SESSION, PiUnresolvedMutation(
            stage = PiMutationStage.Effort,
            requested = selected,
            requestedEffort = "high",
            baselineModel = selected,
            baselineEffort = "off",
            recordedAtMs = 1,
        ))
        // A new ViewModel with the same durable store models process death.
        val harness = InteractionHarness(this, pi, piRecoveryStore = store)
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        harness.viewModel.setComposerText("keep across restart")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("keep across restart", harness.viewModel.composer.value.text)

        // A readable active pair is not settlement evidence.
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertEquals(emptyList(), harness.api.sendCalls.value)

        // Cached inactivity is not proof of termination: the journal and the
        // delivery gate stay unresolved (R09). A fresh conversation is the
        // supported escape; this row remains readable.
        harness.sessionStore.detailToLoad = pi.copy(active = false)
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertTrue(store.load(IX_SESSION) != null)
        harness.viewModel.setComposerText("kept draft")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("kept draft", harness.viewModel.composer.value.text)
    }

    @Test fun `cancelled Pi apply stays unknown in the next holder until reconciliation`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi, piRecoveryStore = InMemoryPiConfigurationRecoveryStore())
        val job = kotlinx.coroutines.Job()
        val holderScope = kotlinx.coroutines.CoroutineScope(job + StandardTestDispatcher(testScheduler))
        val old = harness.anotherViewModel(this, holderScope)
        harness.api.effortGate = CompletableDeferred()
        old.openPiConfiguration()
        testScheduler.runCurrent()
        old.selectPiDraftEffort("high")
        old.applyPiConfiguration()
        testScheduler.runCurrent()
        assertEquals(listOf("effort:high"), harness.api.configCalls.value)
        job.cancel()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        harness.viewModel.setComposerText("keep")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals("keep", harness.viewModel.composer.value.text)
        // A readable active snapshot is not settlement evidence.
        harness.sessionStore.detailToLoad = pi.copy(effort = "high")
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertEquals(listOf("effort:high"), harness.api.configCalls.value)

        // Cached inactivity cannot settle the mutation; there is no one-tap
        // clearance and delivery stays blocked (R09).
        harness.sessionStore.detailToLoad = pi.copy(effort = "high", active = false)
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        harness.viewModel.setComposerText("keep")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("keep", harness.viewModel.composer.value.text)
    }

    @Test fun `cancelled holder cannot strand shared configuration gate`() = runTest {
        val harness = InteractionHarness(this)
        val job = kotlinx.coroutines.Job().apply { cancel() }
        val deadScope = kotlinx.coroutines.CoroutineScope(job + StandardTestDispatcher(testScheduler))
        val old = harness.anotherViewModel(this, deadScope)
        old.setModel("old")
        testScheduler.runCurrent()
        harness.viewModel.setModel("new")
        testScheduler.runCurrent()
        assertEquals(listOf("model:new"), harness.api.configCalls.value)
    }

    @Test fun `legacy config actions cannot bypass Pi transaction`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.setModel("other")
        harness.viewModel.setEffort("high")
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `Pi reconciliation exposes catalog failure separately for recovery`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "offline")
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        // Native runtime verification succeeds independently; the catalog
        // failure is a separate browse/apply state, not a delivery gate.
        assertFalse(harness.viewModel.piConfiguration.value.requiresReconciliation)
        assertEquals(
            PiConfigurationFailure.CatalogUnavailable,
            harness.viewModel.piConfiguration.value.catalogFailure,
        )
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `Pi reconciliation cannot verify a missing effort for a reasoning model`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = null).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
            success = true,
            model = selected,
            thinkingLevel = null,
            isStreaming = false,
        )
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertTrue(harness.viewModel.piConfiguration.value.requiresReconciliation)
        harness.viewModel.setComposerText("keep")
        testScheduler.runCurrent()
        harness.viewModel.sendMessage()
        assertEquals("keep", harness.viewModel.composer.value.text)
    }

    @Test fun `Pi verification uses native state instead of the Hub projection`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        // SSE has not caught up: the native runtime reports high.
        harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
            success = true,
            model = selected,
            thinkingLevel = "high",
            isStreaming = false,
        )
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        assertFalse(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
        assertEquals(selected, harness.viewModel.piConfiguration.value.actual?.model)
    }

    @Test fun `fresh active Pi holder verifies native state then delivers`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("draft")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals("", harness.viewModel.composer.value.text)
        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("draft", harness.api.sendCalls.value.single().second.text)
    }

    @Test fun `inactive Pi resumes without the catalog and preserves text schedule and localId`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        // Active-only catalog endpoint is unavailable; delivery must not need it.
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "inactive catalog")
        harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
            success = true, model = selected, thinkingLevel = "off", isStreaming = false,
        )
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("wake up")
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(5_000))
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(listOf(IX_SESSION to "default"), harness.api.resumeCalls.value)
        val request = harness.api.sendCalls.value.single()
        assertEquals(IX_SESSION, request.first)
        assertEquals("wake up", request.second.text)
        assertEquals("local-1", request.second.localId)
        assertEquals(5_000L, request.second.scheduledAt)
        assertEquals(1, harness.api.sendCalls.value.size)
    }

    @Test fun `inactive Pi keeps the attachment and localId across resume`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        val request = harness.api.sendCalls.value.single().second
        assertEquals("local-1", request.localId)
        assertEquals(1, request.attachments?.size)
        assertEquals("att-1", request.attachments?.single()?.id)
    }

    @Test fun `resume failure keeps the message recoverable and restores text`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        harness.api.resumeResult = null // resumeSession throws
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("keep me")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("keep me", harness.viewModel.composer.value.text)
        assertTrue(harness.window().state.value.messages.any { it.localId == "local-1" && it.status == MessageStatus.Failed })
    }

    @Test fun `current model absent from the catalog does not block native delivery`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = emptyList())
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("native pair is enough")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("native pair is enough", harness.api.sendCalls.value.single().second.text)
    }

    @Test fun `unresolved mutation blocks delivery even when the catalog is down`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val store = InMemoryPiConfigurationRecoveryStore()
        store.save(IX_SESSION, PiUnresolvedMutation(
            stage = PiMutationStage.Effort,
            requested = selected,
            requestedEffort = "high",
            baselineModel = selected,
            baselineEffort = "off",
            recordedAtMs = 1,
        ))
        val harness = InteractionHarness(this, pi, piRecoveryStore = store)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "catalog offline")
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("must stay blocked")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("must stay blocked", harness.viewModel.composer.value.text)
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
    }

    @Test fun `retargeted resume delivers to the actual target and preserves localId`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        harness.api.resumeResult = ResumeSessionResponse(sessionId = "sess-2")
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("follow me")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        testScheduler.runCurrent()

        val request = harness.api.sendCalls.value.single()
        assertEquals("sess-2", request.first)
        assertEquals("local-1", request.second.localId)
        assertTrue(harness.messageWindows.open("sess-2").state.value.messages.any {
            it.localId == "local-1" && it.status == MessageStatus.Sent
        })
    }

    @Test fun `active Pi delivery tolerates catalog failure`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "catalog offline")
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("send despite catalog")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("send despite catalog", harness.api.sendCalls.value.single().second.text)
        assertTrue(harness.api.piStateReads >= 1)
    }

    @Test fun `missing native-state endpoint blocks Pi delivery without posting`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piStateHandler = { throw ApiError(404, body = """{"error":"not found"}""") }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("keep this")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.sendCalls.value)
        // A missing native contract is an explicit incompatibility: the draft
        // stays in the composer and the gate remains fail-closed.
        assertEquals("keep this", harness.viewModel.composer.value.text)
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
    }

    @Test fun `delayed runtime readiness verifies before posting`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        var reads = 0
        harness.api.piStateHandler = {
            reads += 1
            if (reads < 3) throw ApiError(409, code = "session_inactive")
            app.hapi.protocol.wire.PiStateResponse(success = true, model = selected, thinkingLevel = "off", isStreaming = false)
        }
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("after readiness")
        harness.viewModel.sendMessage()
        testScheduler.advanceTimeBy(1_000)
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        assertTrue(reads >= 3)
    }

    @Test fun `retargeted resume acquires the actual target gate and never posts while pending`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        harness.api.resumeResult = ResumeSessionResponse(sessionId = "sess-2")
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        val targetGate = harness.admission.gate("test-hub", "sess-2")
        targetGate.markVerified()
        assertTrue(targetGate.beginConfiguration(reconcile = false, requireVerified = true))
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("follow me")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertTrue(harness.messageWindows.open("sess-2").state.value.messages.any {
            it.localId == "local-1" && it.status == MessageStatus.Failed
        })
        targetGate.finishConfiguration(unknown = false, reconciled = true)
    }

    @Test fun `same-id resume invalidates the old verification and re-reads native state`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val inactive = detail(flavor = "pi", model = "flash", effort = "off", active = false).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, inactive)
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.api.onResume = { harness.sessionStore.detailToLoad = inactive.copy(active = true) }
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("recreated runtime")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals(1, harness.api.piStateReads)
    }

    @Test fun `session recreation cannot submit while another holder applies Pi configuration`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val other = harness.anotherViewModel(this)
        harness.api.effortGate = CompletableDeferred()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        other.setComposerText("keep")
        other.sendMessage()
        testScheduler.runCurrent()
        assertEquals("keep", other.composer.value.text)
        assertEquals(emptyList(), harness.api.sendCalls.value)
        harness.api.effortGate?.complete(Unit)
    }

    @Test fun `external Pi update marks an open draft stale and blocks apply`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.sessionStore.setDetail(pi.copy(effort = "high"))
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.stale)
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `unknown Pi outcome blocks delivery even when the Hub reports inactivity`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi, piRecoveryStore = InMemoryPiConfigurationRecoveryStore())
        val gate = CompletableDeferred<Unit>()
        harness.api.effortGate = gate
        harness.api.configFailure = RuntimeException("timeout")
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        harness.sessionStore.detailToLoad = null
        gate.complete(Unit)
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        harness.viewModel.setComposerText("retain this")
        harness.viewModel.sendMessage()
        harness.viewModel.retryIndeterminateMessage("queued")
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals(emptyList(), harness.api.retryCalls.value)
        assertEquals("retain this", harness.viewModel.composer.value.text)
        // A readable active snapshot is not settlement evidence.
        harness.sessionStore.detailToLoad = pi.copy(effort = "high")
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertEquals(listOf("effort:high"), harness.api.configCalls.value)

        // Cached inactivity must not clear an unresolved write: no recovery
        // action consumes it, delivery stays blocked and the draft is kept.
        harness.sessionStore.detailToLoad = pi.copy(effort = "high", active = false)
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals("retain this", harness.viewModel.composer.value.text)
    }

    @Test fun `Pi apply blocks failed retry and queued steer without changing rows`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val notices = mutableListOf<ChatNotice>()
        val noticesJob = launch {
            harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().collect { notices += it.notice }
        }
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.api.sendFailures += ApiError(400, body = """{"error":"invalid message"}""")
        harness.viewModel.setComposerText("retry me")
        harness.viewModel.sendMessage()
        val window = harness.window()
        window.state.first { it.messages.any { row -> row.localId == "local-1" && row.status == MessageStatus.Failed } }
        val gate = CompletableDeferred<Unit>()
        harness.api.effortGate = gate
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        window.ingestSseMessages(listOf(app.hapi.protocol.window.WindowMessage(queuedServerRow("srv-pi", "l-pi", "steer"))))
        harness.sessionStore.setDetail(pi.copy(thinking = true))
        testScheduler.runCurrent()
        harness.viewModel.retryFailedMessage("local-1")
        harness.viewModel.steerQueuedMessage("srv-pi")
        testScheduler.runCurrent()
        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals(emptyList(), harness.api.steerCalls.value)
        assertTrue(window.state.value.messages.any { it.localId == "local-1" && it.status == MessageStatus.Failed })
        assertTrue(window.state.value.messages.any { it.id == "srv-pi" })
        testScheduler.runCurrent()
        assertTrue(
            notices.size >= 2 && notices.all {
                it == ChatNotice.PiConfigurationPending || it == ChatNotice.PiVerificationFailed
            },
            notices.toString(),
        )
        noticesJob.cancel()
        gate.complete(Unit)
    }

    @Test fun `applying Pi config blocks send and queue retry without consuming draft`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val gate = CompletableDeferred<Unit>()
        harness.api.effortGate = gate
        harness.api.onEffort = { value ->
            val updated = pi.copy(effort = value)
            harness.sessionStore.detailToLoad = updated
            harness.sessionStore.setDetail(updated)
        }
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.setComposerText("preserve me")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.pending)
        harness.viewModel.sendMessage()
        harness.viewModel.retryIndeterminateMessage("queued")
        harness.viewModel.applyPiConfiguration()
        harness.viewModel.abortSession()
        testScheduler.runCurrent()
        assertEquals(emptyList(), harness.api.sendCalls.value)
        assertEquals(emptyList(), harness.api.retryCalls.value)
        assertEquals("preserve me", harness.viewModel.composer.value.text)
        assertEquals(listOf("effort:high", "abort:$IX_SESSION"), harness.api.configCalls.value)
        gate.complete(Unit)
        testScheduler.runCurrent()
        assertFalse(harness.viewModel.piConfiguration.value.pending)
        assertNull(harness.viewModel.piConfiguration.value.draft)
        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
    }

    @Test fun `Pi non-reasoning unchanged Done normalizes residual effort without mutating`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "plain")
        val pi = detail(flavor = "pi", model = "plain", effort = "high").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "plain", reasoning = false,
                thinkingLevelMap = mapOf("high" to "high")),
        ))
        harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
            success = true, model = selected, thinkingLevel = "high", isStreaming = false,
        )
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        // Residual effort metadata is irrelevant and normalized out.
        kotlin.test.assertNull(harness.viewModel.piConfiguration.value.draft?.effort)
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `Pi all-null reasoning map is unknown and permits an unchanged Done`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "mystery")
        val pi = detail(flavor = "pi", model = "mystery", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "mystery", reasoning = true,
                thinkingLevelMap = mapOf("off" to null, "high" to null)),
        ))
        harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
            success = true, model = selected, thinkingLevel = "off", isStreaming = false,
        )
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        assertEquals(PiCapability.Unknown, harness.viewModel.piConfiguration.value.draftCapability)
        assertEquals(emptyList(), harness.viewModel.piConfiguration.value.supportedEfforts)
        kotlin.test.assertNull(harness.viewModel.piConfiguration.value.draft?.effort)
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertIs<PiConfigurationResult.Applied>(harness.viewModel.piConfiguration.value.result)
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `stale Pi catalog failure cannot overwrite a newer successful catalog`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val first = CompletableDeferred<app.hapi.protocol.wire.PiModelsResponse>()
        val second = CompletableDeferred<app.hapi.protocol.wire.PiModelsResponse>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        harness.api.piModelsHandler = {
            when (calls.getAndIncrement()) {
                0 -> first.await()
                else -> second.await()
            }
        }
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        // open() starts the browse request and an unverified-session verify.
        second.complete(app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        )))
        testScheduler.runCurrent()
        first.completeExceptionally(RuntimeException("stale catalog failure"))
        testScheduler.runCurrent()
        assertEquals(1, harness.viewModel.piConfiguration.value.catalog.size)
        kotlin.test.assertNull(harness.viewModel.piConfiguration.value.catalogFailure)
    }

    @Test fun `newer catalog failure survives an older success`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val first = CompletableDeferred<app.hapi.protocol.wire.PiModelsResponse>()
        val second = CompletableDeferred<app.hapi.protocol.wire.PiModelsResponse>()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        harness.api.piModelsHandler = {
            when (calls.getAndIncrement()) {
                0 -> first.await()
                else -> second.await()
            }
        }
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        second.completeExceptionally(RuntimeException("newest failure"))
        testScheduler.runCurrent()
        first.complete(app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        )))
        testScheduler.runCurrent()
        // The older success is stale and cannot erase the newest failure.
        assertEquals(
            PiConfigurationFailure.CatalogUnavailable,
            harness.viewModel.piConfiguration.value.catalogFailure,
        )
    }

    @Test fun `Pi draft selection and discard never mutate server`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        assertNull(harness.viewModel.piConfiguration.value.draft)
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        assertEquals(selected, harness.viewModel.piConfiguration.value.draft?.model)
        assertEquals(listOf("off", "high"), harness.viewModel.piConfiguration.value.supportedEfforts)
        harness.viewModel.selectPiDraftEffort("high")
        assertEquals("high", harness.viewModel.piConfiguration.value.draft?.effort)
        harness.viewModel.discardPiConfiguration()
        assertNull(harness.viewModel.piConfiguration.value.draft)
        assertEquals(emptyList(), harness.api.configCalls.value)
    }

    @Test fun `selecting a model without the current effort clears the draft effort`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "high").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
            app.hapi.protocol.wire.PiModelSummary("mistral", "plain", reasoning = false),
            app.hapi.protocol.wire.PiModelSummary("mistral", "narrow", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none")),
        ))
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        assertEquals("high", harness.viewModel.piConfiguration.value.draft?.effort)

        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("mistral", "plain"))
        kotlin.test.assertNull(harness.viewModel.piConfiguration.value.draft?.effort)

        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("mistral", "narrow"))
        kotlin.test.assertNull(harness.viewModel.piConfiguration.value.draft?.effort)
    }

    @Test fun `visible queued work blocks a configuration change`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.start()
        testScheduler.runCurrent()
        val window = harness.window()
        window.ingestSseMessages(listOf(app.hapi.protocol.window.WindowMessage(
            queuedServerRow("srv-queued", "local-queued", "queued"),
        )))
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.configCalls.value)
        assertTrue(harness.viewModel.piConfiguration.value.draft != null)
    }

    @Test fun `future scheduled work does not block configuration`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.sessionStore.summaries.value = listOf(app.hapi.protocol.wire.SessionSummary(
            id = IX_SESSION, active = true, nextScheduledAt = 60_000,
            futureScheduledMessageCount = 1,
        ))
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()

        assertEquals(listOf("effort:high"), harness.api.configCalls.value)
    }

    @Test fun `imminent scheduled work blocks configuration`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.sessionStore.summaries.value = listOf(app.hapi.protocol.wire.SessionSummary(
            id = IX_SESSION, active = true, nextScheduledAt = 5_000,
            futureScheduledMessageCount = 1,
        ))
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.configCalls.value)
        assertTrue(harness.viewModel.piConfiguration.value.draft != null)
    }

    @Test fun `scheduled work maturing between model and effort yields a partial`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels =
            harness.api.piModelsResult.availableModels!! + app.hapi.protocol.wire.PiModelSummary(
                "other", "new", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")))
        harness.api.onPiModel = { provider, model ->
            harness.sessionStore.summaries.value = listOf(app.hapi.protocol.wire.SessionSummary(
                id = IX_SESSION, active = true, nextScheduledAt = 5_000,
                futureScheduledMessageCount = 1,
            ))
            val updated = pi.copy(model = model, metadata = pi.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel(provider, model)))
            harness.sessionStore.detailToLoad = updated
            harness.sessionStore.setDetail(updated)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                thinkingLevel = "off",
                isStreaming = false,
            )
        }
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "new"))
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()

        assertIs<PiConfigurationResult.Partial>(harness.viewModel.piConfiguration.value.result)
        assertEquals(listOf("pi-model:other/new"), harness.api.configCalls.value)
        assertTrue(harness.viewModel.piConfiguration.value.draft != null)
        // The effort mutation was never dispatched, so the settled model-stage
        // intent must not survive and block the next delivery (R23).
        assertNull(harness.recovery.load(IX_SESSION))
        harness.viewModel.setComposerText("after partial")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("after partial", harness.api.sendCalls.value.single().second.text)
    }

    @Test fun `reconnect grace invalidates a prior verification`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val transient = object : app.hapi.data.sse.SseTransport {
            override fun open(url: String, lastEventId: String?) =
                kotlinx.coroutines.flow.flow<app.hapi.data.sse.TransportEvent> {
                    emit(app.hapi.data.sse.TransportEvent.Connected)
                    // Terminal EOF: the engine enters reconnect backoff.
                }
        }
        val harness = InteractionHarness(this, pi, transport = transient)
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        assertFalse(harness.viewModel.piConfiguration.value.requiresReconciliation)
        testScheduler.advanceTimeBy(5_000)
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.requiresReconciliation)
    }

    @Test fun `Pi apply confirms the final native pair when Hub projection is one stage behind`() = runTest {
        val before = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val target = app.hapi.protocol.wire.PiSelectedModel("mistral", "other-flash")
        val pi = detail(flavor = "pi", model = before.modelId, effort = "low").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = before))
        }
        val intermediate = pi.copy(
            model = target.modelId,
            effort = "off",
            metadata = pi.metadata!!.copy(piSelectedModel = target),
        )
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels =
            harness.api.piModelsResult.availableModels!! + app.hapi.protocol.wire.PiModelSummary(
                target.provider, target.modelId, reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high"),
            ))
        harness.api.onPiModel = { _, _ ->
            harness.sessionStore.detailToLoad = intermediate
            harness.sessionStore.setDetail(intermediate)
        }
        val effortAck = CompletableDeferred<Unit>()
        harness.api.effortGate = effortAck
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        val readsBeforeApply = harness.api.piStateReads
        harness.viewModel.selectPiDraftModel(target)
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.pending)
        assertEquals("off", harness.viewModel.piConfiguration.value.actual?.effort)
        effortAck.complete(Unit)
        testScheduler.runCurrent()

        var configuration = harness.viewModel.piConfiguration.value
        assertIs<PiConfigurationResult.Applied>(configuration.result)
        assertFalse(configuration.requiresReconciliation)
        // The journal's in-flight unknown flag must not survive the confirmed
        // native pair and re-close the gate when Apply completes.
        assertFalse(configuration.outcomeUnknown)
        assertEquals(target, configuration.actual?.model)
        assertEquals("high", configuration.actual?.effort)
        assertEquals(readsBeforeApply + 4, harness.api.piStateReads)
        assertEquals(listOf("pi-model:mistral/other-flash", "effort:high"), harness.api.configCalls.value)
        assertNull(harness.recovery.load(IX_SESSION))

        // A normal turn changes the busy flag while the last Hub pair lags.
        // Neither observation should erase the already verified native pair.
        harness.sessionStore.setDetail(intermediate.copy(thinking = true))
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.actual?.thinking == true)
        harness.sessionStore.setDetail(intermediate.copy(thinking = false))
        testScheduler.runCurrent()
        configuration = harness.viewModel.piConfiguration.value
        assertFalse(configuration.requiresReconciliation)
        assertEquals("high", configuration.actual?.effort)
        assertEquals(readsBeforeApply + 4, harness.api.piStateReads)

        val finalProjection = intermediate.copy(effort = "high")
        harness.sessionStore.detailToLoad = finalProjection
        harness.sessionStore.setDetail(finalProjection)
        testScheduler.runCurrent()
        harness.api.onPiModel = { _, _ ->
            val switchedBack = pi.copy(effort = "off")
            harness.sessionStore.detailToLoad = switchedBack
            harness.sessionStore.setDetail(switchedBack)
        }
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(before)
        harness.viewModel.selectPiDraftEffort("off")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        configuration = harness.viewModel.piConfiguration.value
        assertIs<PiConfigurationResult.Applied>(configuration.result)
        assertEquals(before, configuration.actual?.model)
        assertEquals("off", configuration.actual?.effort)
        assertEquals(
            listOf("pi-model:mistral/other-flash", "effort:high", "pi-model:mistral/flash"),
            harness.api.configCalls.value,
        )

        // A settled configuration must not leave sending paused.
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("after configuration")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("after configuration", harness.api.sendCalls.value.single().second.text)
    }

    @Test fun `stale apply result cannot replace a newer external configuration`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.api.piModelsResult = harness.api.piModelsResult.copy(availableModels =
            harness.api.piModelsResult.availableModels!! + app.hapi.protocol.wire.PiModelSummary(
                "other", "new", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")))
        harness.api.onPiModel = { provider, model ->
            val external = pi.copy(
                model = model,
                effort = "low",
                metadata = pi.metadata!!.copy(
                    piSelectedModel = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                ),
            )
            harness.sessionStore.detailToLoad = external
            harness.sessionStore.setDetail(external)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                thinkingLevel = "off",
                isStreaming = false,
            )
        }
        val effortAck = CompletableDeferred<Unit>()
        harness.api.effortGate = effortAck
        harness.api.onEffort = {
            // The transaction reads its own completed write first. A genuine
            // external change is then visible on the fresh native read.
            val settled = requireNotNull(harness.api.piStateResult)
            val readBeforeVerification = harness.api.piStateReads
            harness.api.piStateHandler = {
                if (harness.api.piStateReads == readBeforeVerification + 1) settled
                else settled.copy(thinkingLevel = "low")
            }
        }
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "new"))
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.applyPiConfiguration()
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.piConfiguration.value.pending)
        effortAck.complete(Unit)
        testScheduler.runCurrent()

        assertEquals("low", harness.viewModel.piConfiguration.value.actual?.effort)
        assertTrue(harness.viewModel.piConfiguration.value.requiresReconciliation)
        assertIs<PiConfigurationResult.Unknown>(harness.viewModel.piConfiguration.value.result)
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
        assertNull(harness.recovery.load(IX_SESSION))
        assertEquals(listOf("pi-model:other/new", "effort:high"), harness.api.configCalls.value)
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        assertEquals("low", harness.viewModel.piConfiguration.value.actual?.effort)
        assertFalse(harness.viewModel.piConfiguration.value.requiresReconciliation)
        assertEquals(listOf("pi-model:other/new", "effort:high"), harness.api.configCalls.value)
    }

    @Test fun `external configuration change invalidates a prior verification`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        harness.viewModel.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        assertFalse(harness.viewModel.piConfiguration.value.requiresReconciliation)

        harness.sessionStore.setDetail(pi.copy(effort = "high"))
        testScheduler.runCurrent()
        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
        assertTrue(harness.viewModel.piConfiguration.value.requiresReconciliation)
        assertTrue(harness.viewModel.piConfiguration.value.stale)
    }

    @Test fun `stale native verification cannot replace a newer observation`() = runTest {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected))
        }
        val harness = InteractionHarness(this, pi)
        val native = CompletableDeferred<app.hapi.protocol.wire.PiStateResponse>()
        harness.api.piStateHandler = { native.await() }
        harness.viewModel.reconcilePiConfiguration()
        testScheduler.runCurrent()
        // A newer SSE/detail observation lands while the native read is open.
        harness.sessionStore.setDetail(pi.copy(effort = "high"))
        testScheduler.runCurrent()
        native.complete(app.hapi.protocol.wire.PiStateResponse(
            success = true, model = selected, thinkingLevel = "off", isStreaming = false,
        ))
        testScheduler.runCurrent()

        assertEquals("high", harness.viewModel.piConfiguration.value.actual?.effort)
        assertTrue(harness.viewModel.piConfiguration.value.requiresReconciliation)
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
    }

    @Test fun `cancelled before durable staging keeps text attachment and schedule`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.setComposerText("keep me")
        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals("keep me", harness.viewModel.composer.value.text)
        assertEquals(1, harness.viewModel.attachments.items.value.size)
        assertEquals(emptyList(), harness.api.sendCalls.value)
        testScheduler.advanceTimeBy(6_000)
        testScheduler.runCurrent()
        assertEquals("keep me", harness.viewModel.composer.value.text)
        assertEquals(1, harness.viewModel.attachments.items.value.size)
    }

    @Test fun `cancelled before durable staging keeps the schedule`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.setComposerText("scheduled keep")
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(50_000))
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()

        assertEquals("scheduled keep", harness.viewModel.composer.value.text)
        assertEquals(PendingSchedule.Absolute(50_000), harness.viewModel.pendingSchedule.value)
        assertEquals(emptyList(), harness.api.sendCalls.value)
        testScheduler.advanceTimeBy(6_000)
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Absolute(50_000), harness.viewModel.pendingSchedule.value)
    }

    @Test fun `cancellation after durable registration keeps the row and does not auto resend`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.sendGate = CompletableDeferred()
        val job = kotlinx.coroutines.Job()
        val holderScope = kotlinx.coroutines.CoroutineScope(job + StandardTestDispatcher(testScheduler))
        val vm = harness.anotherViewModel(this, holderScope)
        vm.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        vm.setComposerText("stage me")
        vm.sendMessage()
        val window = harness.window()
        testScheduler.advanceTimeBy(100)
        testScheduler.runCurrent()

        val localId = harness.api.sendCalls.value.single().second.localId
        assertTrue(window.state.value.messages.any { it.localId == localId && it.status == MessageStatus.Sending })
        job.cancel()
        testScheduler.runCurrent()

        // The durable row survives holder cancellation; no automatic replay.
        assertTrue(window.state.value.messages.any { it.localId == localId })
        assertEquals(1, harness.api.sendCalls.value.size)
        val reopened = harness.anotherViewModel(this)
        reopened.start()
        testScheduler.runCurrent()
        testScheduler.runCurrent()
        assertTrue(window.state.value.messages.any { it.localId == localId })
        assertEquals(1, harness.api.sendCalls.value.size)
        harness.api.sendGate = null
    }

    @Test fun `ambiguous send failure becomes indeterminate without automatic resend`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.api.sendFailures += java.io.IOException("connection lost")
        harness.viewModel.setComposerText("check before resend")
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        val row = harness.window().state.value.messages.first { it.localId == "local-1" }
        // R02: a lost acknowledgement is not an ordinary failure. The row is
        // indeterminate and the localId is retained for explicit reconciliation.
        assertEquals(MessageStatus.Indeterminate, row.status)
        assertEquals("local-1", row.localId)
        // An ordinary retry cannot act on it, and nothing resends automatically.
        harness.viewModel.retryFailedMessage("local-1")
        testScheduler.advanceTimeBy(60_000)
        testScheduler.runCurrent()
        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals(MessageStatus.Indeterminate, row.status)
    }

    @Test fun `failed durable staging keeps the composer and never posts`() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("hapi-staging").toFile()
        dir.setWritable(false, false)
        val harness = InteractionHarness(
            this,
            snapshots = app.hapi.data.store.WindowSnapshots(dir, io = kotlinx.coroutines.Dispatchers.Unconfined),
        )
        try {
            harness.viewModel.start()
            testScheduler.runCurrent()
            harness.viewModel.setComposerText("keep this message")
            harness.viewModel.sendMessage()
            testScheduler.runCurrent()

            assertEquals(emptyList(), harness.api.sendCalls.value)
            assertEquals("keep this message", harness.viewModel.composer.value.text)
            assertTrue(harness.window().state.value.messages.none { it.localId == "local-1" })
        } finally {
            dir.setWritable(true, false)
            dir.deleteRecursively()
        }
    }

    @Test fun `newer composer text survives staging an older send`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.setComposerText("first message")
        harness.viewModel.sendMessage()
        // Typed after Send consumed its snapshot but before staging ran.
        harness.viewModel.setComposerText("first message plus newer text")
        testScheduler.runCurrent()

        assertEquals(1, harness.api.sendCalls.value.size)
        assertEquals("first message", harness.api.sendCalls.value.single().second.text)
        assertEquals("first message plus newer text", harness.viewModel.composer.value.text)

        testScheduler.advanceTimeBy(50)
        testScheduler.runCurrent()
        assertEquals("first message plus newer text", harness.drafts.map[IX_SESSION])
    }

    @Test fun `Pi gateway preserves parent timeout cancellation`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.effortGate = CompletableDeferred()
        val gateway = SessionPiConfigurationGateway(IX_SESSION, harness.api, harness.sessionStore, timeoutMillis = 1000)
        kotlin.test.assertFailsWith<kotlinx.coroutines.TimeoutCancellationException> {
            kotlinx.coroutines.withTimeout(10) { gateway.setEffort("high") }
        }
    }

    @Test fun `session Pi gateway uses scoped detail and authenticated API seam`() = runTest {
        val pi = detail(flavor = "pi", model = "flash", effort = "off").let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash")))
        }
        val harness = InteractionHarness(this, pi)
        val gateway = SessionPiConfigurationGateway(IX_SESSION, harness.api, harness.sessionStore)
        val actual = gateway.readActual()
        assertEquals(app.hapi.protocol.wire.PiSelectedModel("mistral", "flash"), actual.model)
        assertEquals("off", actual.effort)
        gateway.setModel(app.hapi.protocol.wire.PiSelectedModel("mistral", "flash"))
        gateway.setEffort("high")
        assertEquals(listOf("pi-model:mistral/flash", "effort:high"), harness.api.configCalls.value)
        assertEquals("mistral", gateway.readCatalog().single().provider)
    }

    private fun planDetail(): Session = detail(
        flavor = "codex", agentState = AgentState(codexPlanProposalId = "plan-1"),
    ).copy(
        metadata = SessionMetadata(path = "/repo", host = "host", flavor = "codex",
                                   capabilities = SessionCapabilities(concurrentClients = true)),
        collaborationMode = "plan",
    )

    @Test fun `only the active shared current Codex proposal is actionable`() = runTest {
        val harness = InteractionHarness(this, planDetail())
        val vm = harness.viewModel
        testScheduler.runCurrent()
        assertTrue(vm.codexPlanActions.value.forPlan("plan-1").canAct)
        assertFalse(vm.codexPlanActions.value.forPlan("history").isVisible)
        assertFalse(vm.codexPlanActions.value.forPlan("child-plan").isVisible)
        for (session in listOf(
            planDetail().copy(active = false),
            planDetail().copy(metadata = planDetail().metadata!!.copy(flavor = "claude")),
            planDetail().copy(metadata = planDetail().metadata!!.copy(capabilities = null)),
            planDetail().copy(agentState = AgentState()),
            planDetail().copy(agentState = AgentState(codexPlanProposalId = "newer-plan")),
        )) {
            harness.sessionStore.setDetail(session)
            // Even before the combined flow catches up, callbacks check live state.
            vm.implementCodexPlan("plan-1")
            vm.continueCodexPlan("plan-1")
            testScheduler.runCurrent()
            assertFalse(vm.codexPlanActions.value.forPlan("plan-1").isVisible)
        }
        assertTrue(harness.api.planCalls.value.isEmpty())
        assertEquals(0L, vm.composer.value.focusRequest)
    }

    @Test fun `continue planning dismisses actions and preserves the draft and mode without a request`() = runTest {
        val harness = InteractionHarness(this, planDetail())
        harness.viewModel.setComposerText("Refine step two")
        harness.viewModel.continueCodexPlan("plan-1")
        testScheduler.runCurrent()
        assertEquals(1L, harness.viewModel.composer.value.focusRequest)
        assertEquals("Refine step two", harness.viewModel.composer.value.text)
        assertEquals("plan", harness.sessionStore.currentDetail(IX_SESSION)?.collaborationMode)
        assertTrue(harness.api.planCalls.value.isEmpty())
        assertTrue(harness.api.sendCalls.value.isEmpty())
        assertTrue(harness.api.approveCalls.value.isEmpty())
        assertTrue(harness.api.configCalls.value.isEmpty())
        assertFalse(harness.viewModel.codexPlanActions.value.forPlan("plan-1").isVisible)
        harness.viewModel.continueCodexPlan("plan-1")
        harness.viewModel.implementCodexPlan("plan-1")
        harness.sessionStore.setDetail(planDetail())
        testScheduler.runCurrent()
        assertEquals(1L, harness.viewModel.composer.value.focusRequest)
        assertTrue(harness.api.planCalls.value.isEmpty())
        assertFalse(harness.viewModel.codexPlanActions.value.forPlan("plan-1").isVisible)
        harness.sessionStore.setDetail(planDetail().copy(agentState = AgentState(codexPlanProposalId = "plan-2")))
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.codexPlanActions.value.forPlan("plan-2").canAct)
    }

    @Test fun `plan implementation is single flight and acceptance survives stale refresh`() = runTest {
        val harness = InteractionHarness(this, planDetail())
        val vm = harness.viewModel
        harness.api.planGate = CompletableDeferred()
        vm.setComposerText("Keep this draft")
        vm.implementCodexPlan("plan-1")
        vm.implementCodexPlan("plan-1")
        vm.continueCodexPlan("plan-1")
        testScheduler.runCurrent()
        assertTrue(vm.codexPlanActions.value.forPlan("plan-1").pending)
        assertFalse(vm.codexPlanActions.value.forPlan("plan-1").canAct)
        assertEquals(0L, vm.composer.value.focusRequest)
        harness.sessionStore.setDetail(planDetail().copy(agentState = AgentState()))
        testScheduler.runCurrent()
        assertTrue(vm.codexPlanActions.value.forPlan("plan-1").pending)
        assertFalse(vm.codexPlanActions.value.forPlan("plan-1").available)
        harness.api.planGate!!.complete(Unit)
        testScheduler.runCurrent()
        // The refresh deliberately serves the old id: accepted actions stay hidden.
        assertFalse(vm.codexPlanActions.value.forPlan("plan-1").isVisible)
        vm.implementCodexPlan("plan-1")
        testScheduler.runCurrent()
        assertEquals(listOf(IX_SESSION to "plan-1"), harness.api.planCalls.value)
        assertEquals(1, harness.sessionStore.calls.value.count { it == "loadDetail:$IX_SESSION" })
        assertEquals("Keep this draft", vm.composer.value.text)
        assertTrue(harness.api.sendCalls.value.isEmpty())
        assertTrue(harness.api.approveCalls.value.isEmpty())
        assertTrue(harness.api.configCalls.value.isEmpty())
    }

    @Test fun `plan errors survive withdrawal and do not automatically resubmit`() = runTest {
        for ((status, code, expected) in listOf(
            Triple(409, "stale_plan", CodexPlanFailure.StalePlan),
            Triple(409, "unavailable", CodexPlanFailure.Unavailable),
            Triple(500, "failed", CodexPlanFailure.Failed),
            Triple(503, "indeterminate", CodexPlanFailure.Indeterminate),
        )) {
            val harness = InteractionHarness(this, planDetail())
            harness.api.planFailures.add(ApiError.from(status, """{"ok":false,"code":"$code","error":"Not confirmed"}"""))
            harness.sessionStore.detailToLoad = planDetail().copy(agentState = AgentState())
            harness.viewModel.implementCodexPlan("plan-1")
            testScheduler.runCurrent()
            val state = harness.viewModel.codexPlanActions.value.forPlan("plan-1")
            // R03: bounded category only; the upstream body is never retained.
            assertEquals(expected, state.error)
            assertTrue(state.isVisible)
            assertFalse(state.available || state.canAct || state.pending)
            assertEquals(1, harness.api.planCalls.value.size)
            assertEquals(1, harness.sessionStore.calls.value.count { it == "loadDetail:$IX_SESSION" })
            assertEquals("plan", harness.sessionStore.currentDetail(IX_SESSION)?.collaborationMode)
        }
    }

    @Test fun `plan error never retains a private upstream diagnostic`() = runTest {
        val sentinel = "Bearer sk-live-PRIVATE /home/demo/secrets/key"
        val harness = InteractionHarness(this, planDetail())
        harness.api.planFailures.add(
            ApiError.from(500, """{"code":"failed","error":"$sentinel"}"""),
        )
        harness.sessionStore.detailToLoad = planDetail().copy(agentState = AgentState())
        harness.viewModel.implementCodexPlan("plan-1")
        testScheduler.runCurrent()

        val failure = harness.viewModel.codexPlanActions.value.forPlan("plan-1").error
        assertEquals(CodexPlanFailure.Failed, failure)
        assertTrue(failure.toString().isNotBlank())
        assertTrue(!failure.toString().contains("sk-live"))
        assertTrue(!failure.toString().contains("/home/demo"))
    }

    @Test fun `confirmed failure allows an explicit retry and clears its error`() = runTest {
        val harness = InteractionHarness(this, planDetail())
        harness.api.planFailures.add(ApiError.from(500, """{"code":"failed","error":"Try again"}"""))
        harness.viewModel.implementCodexPlan("plan-1")
        testScheduler.runCurrent()
        assertTrue(harness.viewModel.codexPlanActions.value.forPlan("plan-1").canAct)
        harness.api.planGate = CompletableDeferred()
        harness.viewModel.implementCodexPlan("plan-1")
        testScheduler.runCurrent()
        assertNull(harness.viewModel.codexPlanActions.value.forPlan("plan-1").error)
        harness.api.planGate!!.complete(Unit)
        testScheduler.runCurrent()
        assertFalse(harness.viewModel.codexPlanActions.value.forPlan("plan-1").isVisible)
        assertEquals(2, harness.api.planCalls.value.size)
    }

    // ---------------------------------------------------------------- send --

    @Test
    fun `optimistic send happy path posts queue delivery and settles to sent`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.setComposerText("hello agent")
        harness.viewModel.sendMessage()

        val (sessionId, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertEquals(IX_SESSION, sessionId)
        assertEquals("hello agent", request.text)
        assertEquals("local-1", request.localId)
        assertEquals("queue", request.deliveryMode)
        assertNull(request.scheduledAt)

        val row = harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }.messages.single()
        assertEquals("local-1", row.id) // optimistic until the SSE echo replaces it
        testScheduler.runCurrent()
        assertEquals(0, harness.viewModel.composer.value.text.length)
        assertNull(harness.drafts.map[IX_SESSION])
    }

    @Test
    fun `send while thinking settles to queued and steer intent rides the wire`() = runTest {
        val harness = InteractionHarness(this, detail(thinking = true))
        harness.viewModel.start()

        harness.viewModel.setComposerText("steer this")
        harness.viewModel.sendMessage(steer = true)

        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertEquals("steer", request.deliveryMode)
        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Queued }
        }
    }

    @Test
    fun `definite send rejection is retryable with the same localId`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.sendFailures += ApiError(400, body = """{"error":"invalid message"}""")
        harness.viewModel.start()

        harness.viewModel.setComposerText("try me")
        harness.viewModel.sendMessage()
        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Failed }
        }

        harness.viewModel.retryFailedMessage("local-1")
        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }
        val requests = harness.api.sendCalls.value.map { it.second }
        assertEquals(2, requests.size)
        assertEquals("try me", requests[1].text)
        assertEquals("local-1", requests[1].localId)
        // Retry never re-binds a steer intent; durable queue only.
        assertEquals("queue", requests[1].deliveryMode)
    }

    @Test
    fun `session_inactive resumes once and retries against the same id`() = runTest {
        val harness = InteractionHarness(this, detail(active = false, permissionMode = "acceptEdits"))
        harness.api.sendFailures += ApiError(409, code = "session_inactive")
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.viewModel.start()
        // Entry loading crosses the UI/worker boundary; finish it before
        // testing an action that intentionally changes the server snapshot.
        harness.sessionStore.calls.first { "loadDetail:$IX_SESSION" in it }

        harness.viewModel.setComposerText("wake up")
        harness.viewModel.sendMessage()

        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }
        assertEquals(listOf(IX_SESSION to "acceptEdits"), harness.api.resumeCalls.value)
        assertEquals(2, harness.api.sendCalls.value.size)
        assertEquals(IX_SESSION, harness.api.sendCalls.value[1].first)
        // Resume success reflects activity locally.
        assertTrue(harness.sessionStore.currentDetail(IX_SESSION)!!.active)
    }

    @Test
    fun `session_inactive resume with a superseding id migrates the send and emits the event`() = runTest {
        val harness = InteractionHarness(this, detail(active = false))
        harness.api.sendFailures += ApiError(409, code = "session_inactive")
        harness.api.resumeResult = ResumeSessionResponse(sessionId = "sess-2")
        harness.viewModel.start()

        var superseded: String? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            superseded = harness.viewModel.events
                .filterIsInstance<ChatEvent.SessionSuperseded>()
                .first()
                .sessionId
        }

        harness.viewModel.setComposerText("follow me")
        harness.viewModel.sendMessage()
        collector.join()

        assertEquals("sess-2", superseded)
        // The retry targeted the superseding session…
        assertEquals("sess-2", harness.api.sendCalls.value[1].first)
        // …and the optimistic row lives (settled) in the new window only.
        val newWindow = harness.messageWindows.open("sess-2")
        newWindow.state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }
        val oldRows = harness.window().state.value.messages.filter { it.localId == "local-1" }
        assertTrue(oldRows.isEmpty())
    }

    // --------------------------------------------------------- attachments --

    private fun preparedShot(id: String = "att-1", filename: String = "shot.jpg") = PreparedAttachment(
        id = id,
        filename = filename,
        mimeType = "image/jpeg",
        bytes = byteArrayOf(1, 2, 3),
        previewBytes = byteArrayOf(7, 7),
    )

    private suspend fun InteractionHarness.awaitAttachmentsReady() {
        viewModel.attachments.items.first { list ->
            list.isNotEmpty() && list.all { it.status == ComposerAttachmentStatus.Ready }
        }
    }

    private fun sharedBatch() = PendingShare("share-1", 1_000, "shared text", listOf(
        SharedFile("shared-1", "content://one", "one.jpg", status = SharedFileStatus.Ready),
        SharedFile("shared-2", "content://two", "two.jpg", status = SharedFileStatus.Ready),
    ))

    @Test fun `entering the share picker commits unsaved text before a superseding session migration`() = runTest {
        val harness = InteractionHarness(this)
        val vm = harness.viewModel
        vm.start()
        testScheduler.runCurrent()
        vm.setComposerText("latest keystrokes")
        assertNull(harness.drafts.map[IX_SESSION])
        vm.persistComposerDraft()
        harness.drafts.move(IX_SESSION, "replacement")
        assertEquals("latest keystrokes", harness.drafts.map["replacement"])
    }

    @Test fun `share waits for draft restore and handoff before allowing an explicit send`() = runTest {
        val harness = InteractionHarness(this)
        val vm = harness.viewModel
        val loadGate = CompletableDeferred<Unit>()
        val handoffGate = CompletableDeferred<Unit>()
        harness.drafts.map[IX_SESSION] = "existing draft"
        harness.drafts.loadGate = loadGate
        vm.start()
        vm.attachments.add(preparedShot("existing"))
        val prepared = mutableListOf<String>()
        val importing = async {
            vm.importShare(sharedBatch(), complete = { handoffGate.await() }) { file ->
                prepared += file.id
                PrepareResult.Ready(preparedShot(file.id, file.filename))
            }
        }
        testScheduler.runCurrent()
        assertTrue(vm.composer.value.isImportingShare)
        assertTrue(prepared.isEmpty())
        vm.sendMessage()
        assertTrue(harness.api.sendCalls.value.isEmpty())
        loadGate.complete(Unit)
        testScheduler.runCurrent()
        assertEquals("existing draft\nshared text", vm.composer.value.text)
        vm.sendMessage()
        assertTrue(harness.api.sendCalls.value.isEmpty(), "the inbox handoff has not committed yet")
        handoffGate.complete(Unit)
        assertNull(importing.await())
        vm.attachments.items.first { it.size == 3 && it.all { chip -> chip.status == ComposerAttachmentStatus.Ready } }
        assertTrue(harness.api.sendCalls.value.isEmpty(), "import never sends automatically")
        vm.sendMessage()
        val request = harness.api.sendCalls.first { it.isNotEmpty() }.single().second
        assertEquals("existing draft\nshared text", request.text)
        assertEquals(setOf("existing", "shared-1", "shared-2"), request.attachments!!.map { it.id }.toSet())
        vm.importShare(sharedBatch()) { error("already accepted share must not prepare again") }
        assertEquals(1, harness.api.sendCalls.value.size)
    }

    @Test fun `partial share failure and retry do not duplicate text or successful attachments`() = runTest {
        val harness = InteractionHarness(this)
        val vm = harness.viewModel
        harness.drafts.map[IX_SESSION] = "existing"
        vm.start()
        val prepared = mutableListOf<String>()
        val failure = vm.importShare(sharedBatch()) { file ->
            prepared += file.id
            if (file.id == "shared-2") PrepareResult.Unreadable(file.filename)
            else PrepareResult.Ready(preparedShot(file.id, file.filename))
        }
        assertEquals(ShareImportFailure("shared-2", SharedFileStatus.Unreadable), failure)
        vm.importShare(sharedBatch()) { file ->
            prepared += file.id
            PrepareResult.Ready(preparedShot(file.id, file.filename))
        }
        assertEquals(listOf("shared-1", "shared-2", "shared-2"), prepared)
        assertEquals("existing\nshared text", vm.composer.first { !it.isImportingShare }.text)
        assertEquals(setOf("shared-1", "shared-2"), vm.attachments.items.first { it.size == 2 }.map { it.id }.toSet())
        assertTrue(harness.api.sendCalls.value.isEmpty())
    }

    @Test fun `canceled import can resume on the same holder without replaying its text`() = runTest {
        val harness = InteractionHarness(this)
        val vm = harness.viewModel
        vm.start()
        val gate = CompletableDeferred<Unit>()
        val importing = launch {
            vm.importShare(sharedBatch()) { file ->
                gate.await()
                PrepareResult.Ready(preparedShot(file.id, file.filename))
            }
        }
        testScheduler.runCurrent()
        assertEquals("shared text", vm.composer.value.text)
        importing.cancel()
        importing.join()
        vm.importShare(sharedBatch()) { file -> PrepareResult.Ready(preparedShot(file.id, file.filename)) }
        assertEquals("shared text", vm.composer.first { !it.isImportingShare }.text)
        assertTrue(harness.api.sendCalls.value.isEmpty())
    }

    @Test
    fun `send rides ready attachments as wire metadata and the optimistic row carries them`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()
        harness.viewModel.setComposerText("see the screenshot")
        harness.viewModel.sendMessage()

        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        val metadata = request.attachments!!.single()
        assertEquals("att-1", metadata.id)
        assertEquals("shot.jpg", metadata.filename)
        assertEquals("image/jpeg", metadata.mimeType)
        assertEquals(3L, metadata.size)
        assertEquals("/uploads/ok", metadata.path)
        assertTrue(metadata.previewUrl!!.startsWith("data:image/jpeg;base64,"))
        assertNull(request.scheduledAt)

        // The optimistic row carries the attachments — thumbnails render
        // before the SSE echo replaces it.
        val row = harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }.messages.single()
        val normalized = normalizeDecryptedMessage(row.wire) as NormalizedMessage.User
        assertEquals(listOf("shot.jpg"), normalized.attachments?.map { it.filename })

        // The tray was consumed by the send (items is derived — await it).
        harness.viewModel.attachments.items.first { it.isEmpty() }
    }

    @Test
    fun `attachments-only send posts empty text (wire allows text OR attachments)`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()
        harness.viewModel.sendMessage()

        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertEquals("", request.text)
        assertEquals(1, request.attachments!!.size)
    }

    @Test
    fun `send refuses while an attachment upload is unsettled`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.uploadGate = CompletableDeferred()
        harness.viewModel.start()

        var notice: ChatNotice? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events
                .filterIsInstance<ChatEvent.Notice>()
                .first()
                .notice
        }

        harness.viewModel.attachments.add(preparedShot())
        harness.api.uploadCalls.first { it.isNotEmpty() } // parked on the gate
        harness.viewModel.setComposerText("hold on")
        harness.viewModel.sendMessage()
        collector.join()

        assertEquals(ChatNotice.AttachmentsUploading, notice)
        assertTrue(harness.api.sendCalls.value.isEmpty())
        // The draft text and the chip both survive the refused send.
        assertEquals("hold on", harness.viewModel.composer.first { it.text.isNotEmpty() }.text)
        assertEquals(1, harness.viewModel.attachments.items.first { it.isNotEmpty() }.size)

        // Once the upload settles, the same send goes through with metadata.
        harness.api.uploadGate!!.complete(Unit)
        harness.awaitAttachmentsReady()
        harness.viewModel.sendMessage()
        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertEquals("hold on", request.text)
        assertEquals(1, request.attachments!!.size)
    }

    @Test
    fun `definite failure retry re-sends the same attachments from the wire row`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.sendFailures += ApiError(400, body = """{"error":"invalid message"}""")
        harness.viewModel.start()

        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()
        harness.viewModel.setComposerText("try again")
        harness.viewModel.sendMessage()
        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Failed }
        }

        harness.viewModel.retryFailedMessage("local-1")
        harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }

        val requests = harness.api.sendCalls.value.map { it.second }
        assertEquals(2, requests.size)
        // Attachments round-tripped through the optimistic row's wire JSON.
        assertEquals(requests[0].attachments, requests[1].attachments)
        assertEquals("/uploads/ok", requests[1].attachments!!.single().path)
    }

    @Test
    fun `removing a ready chip deletes the hub upload and discard drops the rest`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.attachments.add(preparedShot(id = "att-1", filename = "a.jpg"))
        harness.awaitAttachmentsReady()
        harness.viewModel.attachments.remove("att-1")
        harness.api.deleteUploadCalls.first { it.size == 1 }
        harness.viewModel.attachments.items.first { it.isEmpty() }

        // Un-sent leftovers are discarded when the screen goes away for good.
        harness.viewModel.attachments.add(preparedShot(id = "att-2", filename = "b.jpg"))
        harness.awaitAttachmentsReady()
        harness.viewModel.discardAttachments()
        harness.api.deleteUploadCalls.first { it.size == 2 }
        harness.viewModel.attachments.items.first { it.isEmpty() }
    }

    // ---------------------------------------------------------- queued bar --

    /** Server-echoed queued row (id != localId, explicit `invokedAt: null`). */
    private fun queuedServerRow(
        id: String,
        localId: String,
        text: String,
        scheduledAt: Long? = null,
    ): DecryptedMessage =
        DecryptedMessage(
            id = id,
            seq = 7,
            localId = localId,
            createdAt = 500,
            invokedAt = OptionalField.Present(null),
            scheduledAt = scheduledAt,
            content = buildJsonObject {
                put("role", "user")
                putJsonObject("content") {
                    put("type", "text")
                    put("text", text)
                }
            },
        )

    @Test
    fun `queued cancel invoked-race ingests the authoritative row as sent`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        val window = harness.window()
        window.ingestSseMessages(
            listOf(app.hapi.protocol.window.WindowMessage(queuedServerRow("srv-1", "l-1", "queued text"))),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-1" && it.canAct } }

        harness.api.cancelResult = CancelMessageResponse(
            status = "invoked",
            message = queuedServerRow("srv-1", "l-1", "queued text")
                .copy(invokedAt = OptionalField.Present(900)),
        )
        harness.viewModel.cancelQueuedMessage("srv-1")

        harness.viewModel.queuedRows.first { it.isEmpty() }
        val row = window.state.first { state ->
            state.messages.any { it.localId == "l-1" && it.status == MessageStatus.Sent }
        }.messages.single { it.localId == "l-1" }
        assertEquals(900L, row.invokedAtOrNull)
        assertEquals(listOf("srv-1"), harness.api.cancelCalls.value)
    }

    @Test
    fun `steer posts and an invoked answer reconciles a missed consume`() = runTest {
        val harness = InteractionHarness(this, detail(thinking = true))
        harness.viewModel.start()
        val window = harness.window()
        window.ingestSseMessages(
            listOf(app.hapi.protocol.window.WindowMessage(queuedServerRow("srv-2", "l-2", "steer me"))),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-2" && it.canSteer } }

        harness.api.steerResult = SteerQueuedMessageResponse(
            status = "invoked",
            message = queuedServerRow("srv-2", "l-2", "steer me").copy(invokedAt = OptionalField.Present(950)),
        )
        harness.viewModel.steerQueuedMessage("srv-2")

        val row = window.state.first { state ->
            state.messages.any { it.localId == "l-2" && it.invokedAtOrNull == 950L }
        }.messages.single { it.localId == "l-2" }
        assertNotNull(row)
        assertEquals(listOf("srv-2"), harness.api.steerCalls.value)
    }

    @Test
    fun `edit cancels and prefills the composer`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(app.hapi.protocol.window.WindowMessage(queuedServerRow("srv-3", "l-3", "edit me"))),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-3" } }

        harness.viewModel.editQueuedMessage("srv-3")
        harness.viewModel.composer.first { it.text == "edit me" }
        assertEquals(listOf("srv-3"), harness.api.cancelCalls.value)
    }

    // ------------------------------------------------------ scheduled send --

    @Test
    fun `scheduled send resolves the preset at the send instant and clears the pick`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.setComposerText("later please")
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+30m"))
        assertEquals(PendingSchedule.Preset("+30m"), harness.viewModel.pendingSchedule.value)
        harness.viewModel.sendMessage()

        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        // The now() fixture is 1_000 — a preset anchors to the Send tap.
        assertEquals(1_801_000L, request.scheduledAt)
        assertEquals("queue", request.deliveryMode)
        assertNull(harness.viewModel.pendingSchedule.value)

        val row = harness.window().state.first { state ->
            state.messages.any { it.localId == "local-1" && it.status == MessageStatus.Sent }
        }.messages.single()
        assertEquals(1_801_000L, row.wire.scheduledAt)
    }

    @Test
    fun `pending schedule downgrades a steer long-press to durable queue`() = runTest {
        val harness = InteractionHarness(this, detail(thinking = true))
        harness.viewModel.start()

        harness.viewModel.setComposerText("steer later")
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(50_000))
        harness.viewModel.sendMessage(steer = true)

        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertEquals(50_000L, request.scheduledAt)
        // The wire forbids scheduledAt + steer; the web forces the send
        // intent to 'default' while a schedule is pending.
        assertEquals("queue", request.deliveryMode)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `absolute pending pick auto-clears on the virtual clock and presets never do`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        // now() fixture is 1_000 → this pick is 4_000 ms out.
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(5_000))
        assertEquals(PendingSchedule.Absolute(5_000), harness.viewModel.pendingSchedule.value)
        testScheduler.advanceTimeBy(3_999)
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Absolute(5_000), harness.viewModel.pendingSchedule.value)
        testScheduler.advanceTimeBy(2)
        testScheduler.runCurrent()
        assertNull(harness.viewModel.pendingSchedule.value)

        // Presets are send-relative; they never expire on a timer.
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+5m"))
        testScheduler.advanceTimeBy(60_000_000)
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Preset("+5m"), harness.viewModel.pendingSchedule.value)
    }

    @Test
    fun `within-grace past absolute pick clears immediately`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        // 500 < now() = 1_000, but within the 30 s validation grace: the
        // web's `remaining <= 0` branch clears it the moment it is picked.
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(500))
        assertNull(harness.viewModel.pendingSchedule.value)
    }

    @Test
    fun `edit of a scheduled queued row re-arms the pending schedule`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-4", "l-4", "scheduled edit", scheduledAt = 99_999),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-4" } }

        harness.viewModel.editQueuedMessage("srv-4")
        harness.viewModel.composer.first { it.text == "scheduled edit" }
        assertEquals(PendingSchedule.Absolute(99_999), harness.viewModel.pendingSchedule.value)
        assertEquals(listOf("srv-4"), harness.api.cancelCalls.value)
    }

    @Test
    fun `edit of an unscheduled row clears any pending pick`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(app.hapi.protocol.window.WindowMessage(queuedServerRow("srv-5", "l-5", "plain edit"))),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-5" } }
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+1h"))

        // The web restores unconditionally (computeEditPendingSchedule(null)
        // → null), so the re-send goes out immediately.
        harness.viewModel.editQueuedMessage("srv-5")
        harness.viewModel.composer.first { it.text == "plain edit" }
        harness.viewModel.pendingSchedule.first { it == null }
    }

    @Test
    fun `edit drops the schedule restore while attachments sit in the tray`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-6", "l-6", "with tray", scheduledAt = 77_777),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-6" } }
        // Any chip (even mid-upload) blocks the restore: the clock button is
        // disabled with a non-empty tray, so an armed pick would be invisible
        // and un-clearable, and the send would trip the scheduled+attachments
        // wire invariant.
        harness.viewModel.attachments.add(preparedShot())

        // Subscribe before the edit so the zero-replay event flow keeps it.
        val notice = async {
            harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }
        harness.viewModel.editQueuedMessage("srv-6")
        harness.viewModel.composer.first { it.text == "with tray" }
        assertNull(harness.viewModel.pendingSchedule.value)
        assertEquals(ChatNotice.QueuedEditScheduleDropped, notice.await())
    }

    @Test
    fun `edit keeps a schedule pick re-made while the edit is in flight`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-7", "l-7", "mid-flight pick", scheduledAt = 88_888),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-7" } }

        // The edit snapshots the pick at tap time (null); the operator
        // re-picks on the clock while the cancel round-trip is in flight.
        harness.viewModel.editQueuedMessage("srv-7")
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+1h"))

        harness.viewModel.composer.first { it.text == "mid-flight pick" }
        assertEquals(PendingSchedule.Preset("+1h"), harness.viewModel.pendingSchedule.value)
    }

    @Test
    fun `a scheduled clear queues instead of the concurrent shortcut`() = runTest {
        val concurrent = detail().copy(
            metadata = SessionMetadata(
                path = "/repo/app", host = "devbox", flavor = "claude",
                capabilities = SessionCapabilities(concurrentClients = true),
            ),
        )
        val harness = InteractionHarness(this, concurrent)
        harness.viewModel.start()

        harness.viewModel.setComposerText("/clear")
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+5m"))
        harness.viewModel.sendMessage()

        // With a schedule pending the /clear goes out as a queued scheduled
        // message (web gates the shortcut on scheduledAt == null); the fake's
        // clearConversation throws, so a regression would surface as no send.
        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertNotNull(request.scheduledAt)
        assertEquals("queue", request.deliveryMode)
    }

    // ------------------------------------------- schedule x attachments gate --

    @Test
    fun `schedule picks are rejected while attachments sit in the tray`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        // The open-picker scenario: the panel stays interactive after "+"
        // drops a chip; the ViewModel transition — not the disabled clock
        // button — must refuse to arm over the tray.
        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()

        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+30m"))
        assertNull(harness.viewModel.pendingSchedule.value)
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(999_999))
        assertNull(harness.viewModel.pendingSchedule.value)

        // Clearing stays allowed over a non-empty tray (it only disarms).
        harness.viewModel.setPendingSchedule(null)
        assertNull(harness.viewModel.pendingSchedule.value)

        // A rejected pick never leaks into the attachment send.
        harness.viewModel.setComposerText("plain attachment send")
        harness.viewModel.sendMessage()
        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertNull(request.scheduledAt)
        assertEquals(1, request.attachments?.size)
    }

    @Test
    fun `a scheduled send over tray chips blocks before consuming the draft or uploads`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.viewModel.setComposerText("with chips")
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+5m"))
        // The reverse order (pick armed first, chip lands after — share
        // import or the still-open panel) must refuse BEFORE the draft
        // clears or the tray consumes, keeping both recoverable instead of
        // crashing later on the wire invariant.
        harness.viewModel.attachments.add(preparedShot())
        harness.awaitAttachmentsReady()

        val notices = mutableListOf<ChatNotice>()
        val collector = launch { harness.viewModel.events.collect { if (it is ChatEvent.Notice) notices += it.notice } }
        testScheduler.runCurrent()
        harness.viewModel.sendMessage()
        testScheduler.runCurrent()
        collector.cancel()

        assertEquals<List<ChatNotice>>(listOf(ChatNotice.ScheduleAttachmentConflict), notices)
        assertEquals("with chips", harness.viewModel.composer.value.text)
        assertEquals(PendingSchedule.Preset("+5m"), harness.viewModel.pendingSchedule.value)
        assertTrue(harness.api.sendCalls.value.isEmpty())
        assertEquals(1, harness.viewModel.attachments.items.value.size, "the refused send must not consume the chip")
    }

    // ---------------------------------------------- schedule serialization --

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `rapid consecutive absolute picks keep only the newest expiry alive`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        // now() fixture is 1_000 → first pick fires at t+4_000, second at
        // t+8_000. Registration is one critical section: the second apply
        // always observes and cancels the first timer, and the revision
        // guard is the second layer if it ever raced through.
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(5_000))
        harness.viewModel.setPendingSchedule(PendingSchedule.Absolute(9_000))
        assertEquals(PendingSchedule.Absolute(9_000), harness.viewModel.pendingSchedule.value)

        testScheduler.advanceTimeBy(4_000)
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Absolute(9_000), harness.viewModel.pendingSchedule.value)

        testScheduler.advanceTimeBy(4_001)
        testScheduler.runCurrent()
        assertNull(harness.viewModel.pendingSchedule.value)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `a preset picked after a restored absolute survives the restore's deadline`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-8", "l-8", "stale deadline", scheduledAt = 5_000),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-8" } }

        // The edit re-arms the row's absolute pick (deadline t+4_000), then
        // the operator re-picks a preset. The restored pick's timer must not
        // clear the newer preset at its deadline — the review's "next Send
        // goes out immediately despite the newer preset" symptom.
        harness.viewModel.editQueuedMessage("srv-8")
        harness.viewModel.pendingSchedule.first { it == PendingSchedule.Absolute(5_000) }
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+5m"))

        testScheduler.advanceTimeBy(4_100)
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Preset("+5m"), harness.viewModel.pendingSchedule.value)

        // And the send under it still resolves the preset, not immediate.
        harness.viewModel.setComposerText("still scheduled")
        harness.viewModel.sendMessage()
        val (_, request) = harness.api.sendCalls.first { it.isNotEmpty() }.single()
        assertNotNull(request.scheduledAt)
    }

    @Test
    fun `edit restore loses to a pick and explicit clear made mid-flight`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-9", "l-9", "pick then clear", scheduledAt = 99_999),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-9" } }

        // Edit taps with no pending pick; while the cancel round-trip hangs,
        // the operator picks a preset and explicitly clears it. The slot is
        // null again — value equality would call it "unchanged" and restore
        // the row's old schedule over the explicit clear.
        harness.api.cancelGate = CompletableDeferred()
        harness.viewModel.editQueuedMessage("srv-9")
        testScheduler.runCurrent()
        assertEquals(listOf("srv-9"), harness.api.cancelCalls.value)
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+1h"))
        harness.viewModel.setPendingSchedule(null)
        harness.api.cancelGate!!.complete(Unit)

        harness.viewModel.composer.first { it.text == "pick then clear" }
        testScheduler.runCurrent()
        assertNull(harness.viewModel.pendingSchedule.value)
    }

    @Test
    fun `edit restore loses to a clear and same-preset reselection made mid-flight`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.window().ingestSseMessages(
            listOf(
                app.hapi.protocol.window.WindowMessage(
                    queuedServerRow("srv-10", "l-10", "reselect same", scheduledAt = 88_888),
                ),
            ),
        )
        harness.viewModel.queuedRows.first { rows -> rows.any { it.id == "srv-10" } }

        // The slot starts AND ends at Preset("+1h") — value equal — but the
        // clear→reselect interactions in between are newer than the Edit
        // tap, so the revision must keep the restore off the slot.
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+1h"))
        harness.viewModel.editQueuedMessage("srv-10")
        harness.viewModel.setPendingSchedule(null)
        harness.viewModel.setPendingSchedule(PendingSchedule.Preset("+1h"))

        harness.viewModel.composer.first { it.text == "reselect same" }
        testScheduler.runCurrent()
        assertEquals(PendingSchedule.Preset("+1h"), harness.viewModel.pendingSchedule.value)
    }

    // --------------------------------------------------------- permissions --

    private fun approvedBodies(harness: InteractionHarness): List<String> =
        harness.api.approveCalls.value.map { (_, body) -> HapiJson.encodeToString(body) }

    @Test
    fun `claude approve bodies match the web PermissionFooter exactly`() = runTest {
        val requests = mapOf(
            "r-allow" to bashRequest(),
            "r-session" to bashRequest("git push"),
            "r-edits" to AgentStateRequest(tool = "Edit", arguments = buildJsonObject { put("file_path", "/a") }),
            "r-deny" to bashRequest(),
        )
        val harness = InteractionHarness(this, detail(flavor = "claude", agentState = AgentState(requests = requests)))
        harness.viewModel.start()

        harness.viewModel.resolvePermission("r-allow", PermissionAction.Allow)
        harness.api.approveCalls.first { it.size == 1 }
        harness.viewModel.resolvePermission("r-session", PermissionAction.AllowForSession)
        harness.api.approveCalls.first { it.size == 2 }
        harness.viewModel.resolvePermission("r-edits", PermissionAction.AllowAllEdits)
        harness.api.approveCalls.first { it.size == 3 }
        harness.viewModel.resolvePermission("r-deny", PermissionAction.Deny)
        harness.api.denyCalls.first { it.size == 1 }

        assertEquals(
            listOf(
                """{}""",
                """{"allowTools":["Bash(git push)"]}""",
                """{"mode":"acceptEdits"}""",
            ),
            approvedBodies(harness),
        )
        assertEquals(listOf("r-deny" to null), harness.api.denyCalls.value)
    }

    @Test
    fun `codex family approve and abort bodies use decisions`() = runTest {
        val requests = mapOf(
            "r-yes" to AgentStateRequest(tool = "CodexBash", arguments = buildJsonObject { put("command", "ls") }),
            "r-yes-session" to AgentStateRequest(tool = "CodexBash"),
            "r-abort" to AgentStateRequest(tool = "CodexBash"),
        )
        val harness = InteractionHarness(this, detail(flavor = "codex", agentState = AgentState(requests = requests)))
        harness.viewModel.start()

        harness.viewModel.resolvePermission("r-yes", PermissionAction.Allow)
        harness.api.approveCalls.first { it.size == 1 }
        harness.viewModel.resolvePermission("r-yes-session", PermissionAction.AllowForSession)
        harness.api.approveCalls.first { it.size == 2 }
        harness.viewModel.resolvePermission("r-abort", PermissionAction.Abort)
        harness.api.denyCalls.first { it.size == 1 }

        assertEquals(
            listOf(
                """{"decision":"approved"}""",
                """{"decision":"approved_for_session"}""",
            ),
            approvedBodies(harness),
        )
        assertEquals(listOf("r-abort" to "abort"), harness.api.denyCalls.value)
    }

    @Test
    fun `answers post flat for AskUserQuestion and nested for request_user_input`() = runTest {
        val requests = mapOf(
            "r-ask" to AgentStateRequest(tool = "AskUserQuestion"),
            "r-input" to AgentStateRequest(tool = "request_user_input"),
        )
        val harness = InteractionHarness(this, detail(flavor = "claude", agentState = AgentState(requests = requests)))
        harness.viewModel.start()

        harness.viewModel.resolvePermission(
            "r-ask",
            PermissionAction.FlatAnswers(linkedMapOf("0" to listOf("Option A", "free text"))),
        )
        harness.api.approveCalls.first { it.size == 1 }
        harness.viewModel.resolvePermission(
            "r-input",
            PermissionAction.NestedAnswers(linkedMapOf("field1" to listOf("Yes", "user_note: extra note"))),
        )
        harness.api.approveCalls.first { it.size == 2 }

        assertEquals(
            listOf(
                """{"answers":{"0":["Option A","free text"]}}""",
                """{"answers":{"field1":{"answers":["Yes","user_note: extra note"]}}}""",
            ),
            approvedBodies(harness),
        )
    }

    @Test
    fun `permission 404 becomes the benign already-handled override`() = runTest {
        val requests = mapOf("r-gone" to bashRequest())
        val harness = InteractionHarness(this, detail(agentState = AgentState(requests = requests)))
        harness.api.approveFailure = ApiError(404, code = "Request not found")
        harness.viewModel.start()

        harness.viewModel.resolvePermission("r-gone", PermissionAction.Allow)
        harness.viewModel.uiState.first {
            it.permissionOverrides["r-gone"] == PermissionRowOverride.AlreadyHandled
        }
    }

    @Test
    fun `successful resolve keeps the row resolving until the agentState patch settles it`() = runTest {
        val requests = mapOf("r-live" to bashRequest())
        val harness = InteractionHarness(this, detail(agentState = AgentState(requests = requests)))
        harness.viewModel.start()

        harness.viewModel.resolvePermission("r-live", PermissionAction.Allow)
        harness.viewModel.uiState.first {
            it.permissionOverrides["r-live"] == PermissionRowOverride.Resolving
        }

        // The agentState patch lands (request moved to completedRequests).
        harness.sessionStore.setDetail(detail(agentState = AgentState(requests = emptyMap())))
        harness.viewModel.uiState.first { it.permissionOverrides.isEmpty() }
    }

    // -------------------------------------------------------------- config --

    @Test
    fun `permission mode switch applies optimistically and rolls back to server truth on error`() = runTest {
        val harness = InteractionHarness(this, detail(permissionMode = "default"))
        harness.api.configFailure = ApiError(409, code = "apply_failed")
        harness.viewModel.start()
        harness.sessionStore.calls.first { "loadDetail:$IX_SESSION" in it }

        var notice: ChatNotice? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }

        harness.viewModel.setPermissionMode(PermissionMode.AcceptEdits)
        // Optimistic flip is visible synchronously in the detail cache.
        assertEquals("acceptEdits", harness.sessionStore.currentDetail(IX_SESSION)?.permissionMode)

        collector.join()
        assertIs<ChatNotice.ConfigUpdateFailed>(notice)
        // Rollback = reload server truth (scripted detail carries "default").
        assertEquals("default", harness.sessionStore.currentDetail(IX_SESSION)?.permissionMode)
        assertTrue(harness.sessionStore.calls.value.count { it == "loadDetail:$IX_SESSION" } >= 2)
        assertEquals(listOf("mode:acceptEdits"), harness.api.configCalls.value)
    }

    @Test
    fun `permission mode switch is withheld for terminal-controlled copilot sessions`() = runTest {
        val harness = InteractionHarness(
            this,
            detail(
                flavor = "copilot",
                permissionMode = "read-only",
                agentState = AgentState(controlledByUser = true),
            ),
        )
        harness.viewModel.start()
        harness.sessionStore.calls.first { "loadDetail:$IX_SESSION" in it }

        harness.viewModel.setPermissionMode(PermissionMode.Yolo)
        testScheduler.advanceUntilIdle()

        // Web parity: the switcher callback is withheld (SessionChat.tsx:
        // 2159-2163) — no request, no optimistic flip.
        assertTrue(harness.api.configCalls.value.none { it.startsWith("mode:") })
        assertEquals("read-only", harness.sessionStore.currentDetail(IX_SESSION)?.permissionMode)
    }

    @Test
    fun `permission mode switch survives terminal control outside copilot and shared-clients copilot`() = runTest {
        val sharedClients = detail(
            flavor = "copilot",
            permissionMode = "read-only",
            agentState = AgentState(controlledByUser = true),
        ).copy(
            metadata = SessionMetadata(
                path = "/repo", host = "devbox", flavor = "copilot",
                capabilities = SessionCapabilities(concurrentClients = true),
            ),
        )
        val harness = InteractionHarness(this, sharedClients)
        harness.viewModel.start()
        harness.sessionStore.calls.first { "loadDetail:$IX_SESSION" in it }

        harness.viewModel.setPermissionMode(PermissionMode.Yolo)
        harness.api.configCalls.first { "mode:yolo" in it }
        testScheduler.advanceUntilIdle()

        // Terminal-controlled claude keeps the switcher: only copilot loses
        // it on web (controlledByUser derivation matches SessionChat.tsx:996).
        harness.sessionStore.setDetail(
            detail(flavor = "claude", agentState = AgentState(controlledByUser = true)),
        )
        harness.viewModel.setPermissionMode(PermissionMode.AcceptEdits)
        harness.api.configCalls.first { "mode:acceptEdits" in it }
    }

    @Test
    fun `permission mode switch stays available for inactive sessions`() = runTest {
        val harness = InteractionHarness(this, detail(active = false, permissionMode = "default"))
        harness.viewModel.start()
        harness.sessionStore.calls.first { "loadDetail:$IX_SESSION" in it }

        harness.viewModel.setPermissionMode(PermissionMode.AcceptEdits)
        harness.api.configCalls.first { "mode:acceptEdits" in it }
    }

    @Test
    fun `model and effort switches route per flavor`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "claude", model = "sonnet", effort = null))
        harness.viewModel.start()
        // Let the open-time detail load land first, or it would overwrite the
        // optimistic writes below with the scripted detail.
        harness.sessionStore.calls.first { calls -> calls.any { it.startsWith("loadDetail") } }

        harness.viewModel.setModel("opus")
        harness.api.configCalls.first { "model:opus" in it }
        assertEquals("opus", harness.sessionStore.currentDetail(IX_SESSION)?.model)

        harness.viewModel.setEffort("high")
        harness.api.configCalls.first { "effort:high" in it }
        assertEquals("high", harness.sessionStore.currentDetail(IX_SESSION)?.effort)
    }

    @Test
    fun `codex effort routes to model-reasoning-effort`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex"))
        harness.viewModel.start()

        harness.viewModel.setEffort("medium")
        harness.api.configCalls.first { "modelReasoningEffort:medium" in it }
    }

    @Test
    fun `codex model options load through the session catalog endpoint`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex", model = "gpt-5.3-codex"))
        harness.api.codexModelsResult = CodexModelsResponse(
            success = true,
            models = listOf(
                app.hapi.protocol.wire.CodexModelSummary(
                    id = "gpt-5.3-codex",
                    displayName = "GPT-5.3 Codex",
                    isDefault = true,
                    supportedReasoningEfforts = listOf("low", "medium", "high"),
                ),
            ),
        )
        harness.viewModel.start()

        harness.viewModel.loadModelOptions()
        val config = harness.viewModel.config.first { it.modelOptions?.isNotEmpty() == true }
        assertEquals("gpt-5.3-codex", config.modelOptions?.single()?.value)
        assertEquals(listOf(null, "low", "medium", "high"), config.effortOptions?.map { it.value })
    }

    // --------------------------------------------------------------- misc --

    @Test
    fun `draft persists on typing and restores on open`() = runTest {
        val harness = InteractionHarness(this)
        harness.drafts.map[IX_SESSION] = "restored draft"
        harness.viewModel.start()

        harness.viewModel.composer.first { it.text == "restored draft" }

        harness.viewModel.setComposerText("newer draft")
        // Debounced persist (virtual time).
        harness.viewModel.composer.first { it.text == "newer draft" }
        kotlinx.coroutines.delay(50)
        assertEquals("newer draft", harness.drafts.map[IX_SESSION])
    }

    @Test
    fun `abort posts confirm-free`() = runTest {
        val harness = InteractionHarness(this, detail(thinking = true))
        harness.viewModel.start()
        harness.viewModel.abortSession()
        harness.api.configCalls.first { "abort:$IX_SESSION" in it }
    }

    // -------------------------------------------------------- session ops --

    @Test
    fun `explicit reopen with a superseding id migrates the draft and emits the event`() = runTest {
        val harness = InteractionHarness(this, detail(active = false))
        harness.sessionStore.reopenResult =
            ReopenSessionResponse(sessionId = "sess-2", resumed = false)
        harness.drafts.map[IX_SESSION] = "carry me over"
        harness.viewModel.start()

        var superseded: String? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            superseded = harness.viewModel.events
                .filterIsInstance<ChatEvent.SessionSuperseded>()
                .first()
                .sessionId
        }

        harness.viewModel.reopenSession()
        collector.join()

        assertEquals("sess-2", superseded)
        assertEquals("carry me over", harness.drafts.map["sess-2"])
        assertNull(harness.drafts.map[IX_SESSION])
        assertTrue(harness.sessionStore.calls.value.any { it == "reopen:$IX_SESSION" })
    }

    @Test
    fun `reopen returning the same id stays put`() = runTest {
        val harness = InteractionHarness(this, detail(active = false))
        harness.sessionStore.reopenResult =
            ReopenSessionResponse(sessionId = IX_SESSION, resumed = true)
        harness.viewModel.start()

        val events = mutableListOf<ChatEvent>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            harness.viewModel.events.collect { events += it }
        }

        harness.viewModel.reopenSession()
        harness.sessionStore.calls.first { calls -> calls.any { it == "reopen:$IX_SESSION" } }
        testScheduler.advanceUntilIdle()

        assertTrue(events.none { it is ChatEvent.SessionSuperseded })
    }

    @Test
    fun `reopen 422 surfaces the missing-metadata notice`() = runTest {
        val harness = InteractionHarness(this, detail(active = false))
        harness.sessionStore.reopenFailure = ApiError(
            422,
            code = "reopen_missing_metadata",
            body = """{"error":"Cannot reopen","missing":["cursorSessionId"]}""",
        )
        harness.viewModel.start()

        var notice: ChatNotice? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }

        harness.viewModel.reopenSession()
        collector.join()

        assertEquals(ChatNotice.ReopenFailed("Cannot reopen (missing: cursorSessionId)"), notice)
    }

    @Test
    fun `delete emits SessionDeleted on success and a 409 notice while active`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        val deleted = launch(start = CoroutineStart.UNDISPATCHED) {
            harness.viewModel.events.first { it is ChatEvent.SessionDeleted }
        }
        harness.viewModel.deleteSession()
        deleted.join()

        harness.sessionStore.deleteFailure = ApiError(409, code = "session_active")
        var notice: ChatNotice? = null
        val noticeJob = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }
        harness.viewModel.deleteSession()
        noticeJob.join()

        assertEquals(2, harness.sessionStore.calls.value.count { it == "delete:$IX_SESSION" })
        assertEquals(ChatNotice.DeleteConflictActive, notice)
    }

    @Test
    fun `rename trims, calls the store, and surfaces failure as a notice`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.renameSession("  New title  ")
        harness.sessionStore.calls.first { calls -> calls.any { it == "rename:$IX_SESSION:New title" } }

        harness.viewModel.renameSession("   ")
        harness.sessionStore.calls.first { calls -> calls.count { it.startsWith("rename:") } == 1 }

        var notice: ChatNotice? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }
        harness.sessionStore.renameFailure = RuntimeException("nope")
        harness.viewModel.renameSession("Other")
        collector.join()
        assertEquals(ChatNotice.RenameFailed("nope"), notice)
    }

    @Test
    fun `translate toggle follows features, patches the flag, and surfaces failure`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.featuresResult = FeaturesResponse(inputTranslation = InputTranslationFeature(available = true))
        harness.viewModel.start()

        harness.viewModel.inputTranslationAvailable.first { it }
        assertFalse(harness.viewModel.uiState.first { it.header.title.isNotEmpty() }.header.translateInput)

        // Server truth after the PATCH: the refetched detail carries the flag.
        val enabledDetail = detail().copy(metadata = detail().metadata!!.copy(translateInput = true))
        harness.sessionStore.detailToLoad = enabledDetail
        harness.viewModel.toggleTranslateInput()
        harness.api.translateCalls.first { it == listOf(IX_SESSION to true) }
        harness.viewModel.uiState.first { it.header.translateInput }

        var notice: ChatNotice? = null
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            notice = harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first().notice
        }
        harness.api.translateFailure = ApiError(status = 400, message = "Input translation is not configured on this hub")
        harness.viewModel.toggleTranslateInput()
        collector.join()
        assertEquals(listOf(IX_SESSION to true, IX_SESSION to false), harness.api.translateCalls.value)
        assertIs<ChatNotice.TranslateInputFailed>(notice)
        // A failed PATCH leaves the cached flag untouched.
        assertTrue(harness.sessionStore.currentDetail(IX_SESSION)?.metadata?.translateInput == true)
    }

    @Test
    fun `translate toggle follows the hub default until the session chooses`() = runTest {
        val harness = InteractionHarness(this)
        harness.api.featuresResult = FeaturesResponse(inputTranslation = InputTranslationFeature(available = true))
        harness.api.hubSettingsResult = app.hapi.protocol.wire.HubSettingsResponse(translateInputByDefault = true)
        harness.viewModel.start()

        // No explicit metadata.translateInput: the hub default turns it on.
        harness.viewModel.uiState.first { it.header.translateInput }

        val disabledDetail = detail().copy(metadata = detail().metadata!!.copy(translateInput = false))
        harness.sessionStore.detailToLoad = disabledDetail
        harness.viewModel.toggleTranslateInput()
        harness.api.translateCalls.first { it == listOf(IX_SESSION to false) }
        harness.viewModel.uiState.first { !it.header.translateInput }
    }

    @Test
    fun `translate toggle stays hidden when features are unavailable or fail`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()
        harness.viewModel.uiState.first { it.header.title.isNotEmpty() }
        assertFalse(harness.viewModel.inputTranslationAvailable.value)
    }

    // ------------------------------------------------------ slash commands --

    @Test
    fun `slash mode merges metadata names with the RPC list and filters while typing`() = runTest {
        val metadata = SessionMetadata(
            path = "/repo/app",
            host = "devbox",
            flavor = "claude",
            slashCommands = listOf("deploy", "compact"),
        )
        val harness = InteractionHarness(this, detail().copy(metadata = metadata))
        harness.api.slashCommandsResult = SlashCommandsResponse(
            success = true,
            commands = listOf(
                SlashCommand(name = "compact", description = "Compact the thread", source = "builtin"),
                SlashCommand(name = "code-review", description = null, source = "project"),
            ),
        )
        harness.viewModel.start()

        harness.viewModel.setComposerText("/")
        val all = harness.viewModel.slashSuggestions.first { it.size == 3 }
        // RPC "compact" overrides the bare metadata name and carries the description.
        assertEquals("Compact the thread", all.first { it.name == "compact" }.description)
        assertEquals(1, harness.api.slashCommandsCalls.value)

        harness.viewModel.setComposerText("/co")
        val filtered = harness.viewModel.slashSuggestions.first { it.size == 2 }
        assertEquals(listOf("compact", "code-review"), filtered.map { it.name })
        // Typing within slash mode must not refetch.
        assertEquals(1, harness.api.slashCommandsCalls.value)

        harness.viewModel.setComposerText("/co bar")
        harness.viewModel.slashSuggestions.first { it.isEmpty() }
    }

    @Test
    fun `selecting a command inserts the slash token ready for arguments`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.selectSlashCommand(SlashCommand(name = "compact", source = "builtin"))

        harness.viewModel.composer.first { it.text == "/compact " }
    }

    @Test
    fun `RPC failure still serves the metadata names`() = runTest {
        val metadata = SessionMetadata(
            path = "/repo/app",
            host = "devbox",
            flavor = "claude",
            slashCommands = listOf("deploy"),
        )
        val harness = InteractionHarness(this, detail().copy(metadata = metadata))
        harness.api.slashCommandsResult = SlashCommandsResponse(success = false, error = "cli wedged")
        harness.viewModel.start()

        harness.viewModel.setComposerText("/")
        val suggestions = harness.viewModel.slashSuggestions.first { it.isNotEmpty() }
        assertEquals(listOf("deploy"), suggestions.map { it.name })
    }

    // ------------------------------------------------------------- mentions --

    private fun peerSummary(
        id: String,
        name: String? = "Peer chat",
        hasContent: Boolean = true,
    ): SessionSummary = SessionSummary(
        id = id,
        active = false,
        updatedAt = 200,
        hasConversationContent = hasContent,
        metadata = name?.let {
            SessionSummaryMetadata(path = "/work/peer", name = it)
        },
    )

    @Test
    fun `at-query merges session rows ahead of file hits and searches files once`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex"))
        harness.sessionStore.summaries.value = listOf(
            peerSummary("sess-peer-01"),
            // Current session and empty stubs are never mentionable.
            peerSummary(IX_SESSION, name = "this chat"),
            peerSummary("sess-husk", name = "Husk", hasContent = false),
        )
        harness.api.fileSearchResult = FileSearchResponse(
            success = true,
            files = listOf(
                FileSearchItem(fileName = "notes.md", filePath = "docs", fullPath = "docs/notes.md", fileType = "file"),
            ),
        )
        harness.viewModel.start()

        harness.viewModel.setComposerText("check @peer")
        val suggestions = harness.viewModel.mentionSuggestions.first { it.size == 2 }

        // Sessions first (web `[...sessionHits, ...fileHits]`), husk/current excluded.
        assertEquals("session:sess-peer-01", suggestions[0].key)
        assertEquals("@Peer chat", suggestions[0].label)
        assertEquals("@\"docs/notes.md\"", suggestions[1].key)
        assertEquals("@notes.md", suggestions[1].label)
        assertEquals(listOf(Triple(IX_SESSION, "peer", 50)), harness.api.fileSearchCalls.value)

        // Retyping the query refires the file RPC once per distinct query.
        harness.viewModel.setComposerText("check @Peer")
        harness.api.fileSearchCalls.first { it.size == 2 }
        assertEquals(
            listOf(Triple(IX_SESSION, "peer", 50), Triple(IX_SESSION, "Peer", 50)),
            harness.api.fileSearchCalls.value,
        )
        harness.viewModel.mentionSuggestions.first { rows -> rows.size == 2 && rows[0].label == "@Peer chat" }
    }

    @Test
    fun `file mentions fire only for codex and copilot flavors`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "claude"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.viewModel.start()

        harness.viewModel.setComposerText("@peer")
        val suggestions = harness.viewModel.mentionSuggestions.first { it.isNotEmpty() }

        assertEquals(listOf("session:sess-peer-01"), suggestions.map { it.key })
        testScheduler.advanceUntilIdle()
        assertEquals(emptyList(), harness.api.fileSearchCalls.value)
    }

    @Test
    fun `file RPC failure degrades silently to session-only rows`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "copilot"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.api.fileSearchFailure = RuntimeException("hub says no")
        harness.viewModel.start()

        harness.viewModel.setComposerText("@peer")
        val suggestions = harness.viewModel.mentionSuggestions.first { it.isNotEmpty() }

        assertEquals(listOf("session:sess-peer-01"), suggestions.map { it.key })
        assertEquals(listOf(Triple(IX_SESSION, "peer", 50)), harness.api.fileSearchCalls.value)
    }

    @Test
    fun `selecting a mention replaces the word and closes the dropdown`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "claude"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.viewModel.start()

        harness.viewModel.setComposerText("check @peer")
        val row = harness.viewModel.mentionSuggestions.first { it.isNotEmpty() }.single()

        harness.viewModel.selectMentionSuggestion(row)

        val expected = "check " + row.insertText + " "
        harness.viewModel.composer.first { it.text == expected }
        harness.viewModel.mentionSuggestions.first { it.isEmpty() }
    }

    @Test
    fun `mid-word prefix never queries or fires the file RPC`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.viewModel.start()

        harness.viewModel.setComposerText("foo@peer")
        testScheduler.advanceUntilIdle()

        assertEquals(emptyList(), harness.viewModel.mentionSuggestions.value)
        assertEquals(emptyList(), harness.api.fileSearchCalls.value)
    }

    @Test
    fun `mention detection follows the caret instead of the text tail`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.viewModel.start()

        // Draft whose tail is plain text — tail-only detection would miss it.
        harness.viewModel.onComposerChange("a @peer b", 7, 7) // caret right after "@peer"
        val rows = harness.viewModel.mentionSuggestions.first { it.isNotEmpty() }
        assertEquals(listOf("session:sess-peer-01"), rows.map { it.key })

        // Caret moves inside the word keep the same query (no refire)…
        harness.viewModel.onComposerChange("a @peer b", 5, 5)
        // …stepping off it (the space before '@') closes the dropdown…
        harness.viewModel.onComposerChange("a @peer b", 2, 2)
        harness.viewModel.mentionSuggestions.first { it.isEmpty() }
        // …and a selected range suppresses detection entirely (web rule).
        harness.viewModel.onComposerChange("a @peer b", 3, 8)
        harness.viewModel.mentionSuggestions.first { it.isEmpty() }
        testScheduler.advanceUntilIdle()
        // One caret-anchored query only — caret moves inside the word do not refire.
        assertEquals(listOf(Triple(IX_SESSION, "peer", 50)), harness.api.fileSearchCalls.value)
    }

    @Test
    fun `selecting a mention mid-draft swaps that word and rests the caret after it`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "claude"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.viewModel.start()

        harness.viewModel.onComposerChange("a @peer b", 7, 7)
        val row = harness.viewModel.mentionSuggestions.first { it.isNotEmpty() }.single()

        harness.viewModel.selectMentionSuggestion(row)

        val expected = "a " + row.insertText + " b"
        val state = harness.viewModel.composer.first { it.text == expected }
        // Caret rests right after the inserted prose — before the pre-existing
        // space, not teleported to the draft tail.
        assertEquals(expected.length - 2, state.caretPosition)
        harness.viewModel.mentionSuggestions.first { it.isEmpty() }
    }

    @Test
    fun `query change drops the previous query's file rows before the new RPC settles`() = runTest {
        val harness = InteractionHarness(this, detail(flavor = "codex"))
        harness.sessionStore.summaries.value = listOf(peerSummary("sess-peer-01"))
        harness.api.fileSearchResult = FileSearchResponse(
            success = true,
            files = listOf(
                FileSearchItem(fileName = "notes.md", filePath = "docs", fullPath = "docs/notes.md", fileType = "file"),
            ),
        )
        harness.viewModel.start()

        harness.viewModel.setComposerText("@peer")
        harness.viewModel.mentionSuggestions.first { it.size == 2 }

        // Retype with the next file RPC held in flight: the previous query's
        // file row must vanish immediately (session-only interim state), and
        // the new file row only lands once the RPC settles.
        val gate = CompletableDeferred<Unit>()
        harness.api.fileSearchGate = gate
        harness.viewModel.setComposerText("@Peer")
        val interim = harness.viewModel.mentionSuggestions.first { rows ->
            rows.isNotEmpty() && rows.none { it.key == "@\"docs/notes.md\"" }
        }
        assertEquals(listOf("session:sess-peer-01"), interim.map { it.key })

        gate.complete(Unit)
        harness.viewModel.mentionSuggestions.first { rows -> rows.size == 2 && rows[1].key == "@\"docs/notes.md\"" }
        assertEquals(
            listOf(Triple(IX_SESSION, "peer", 50), Triple(IX_SESSION, "Peer", 50)),
            harness.api.fileSearchCalls.value,
        )
    }

    // ------------------------------------------------------------ dictation --

    @Test
    fun `dictated text appends to the composer with a space separator`() = runTest {
        val harness = InteractionHarness(this)
        harness.viewModel.start()

        harness.viewModel.setComposerText("fix the bug")
        harness.viewModel.appendDictatedText(" and add tests ")

        harness.viewModel.composer.first { it.text == "fix the bug and add tests" }
    }

    // ---------------------------------------------------------- scratchlist --

    @Test
    fun `park moves the draft to the scratchlist and clears the composer`() = runTest {
        val scratch = FakeScratchlist()
        val harness = InteractionHarness(this, scratchlist = scratch)

        harness.viewModel.setComposerText("try the cursor approach instead")
        harness.viewModel.composer.first { it.text.isNotEmpty() }
        harness.viewModel.parkComposerDraft()

        harness.viewModel.composer.first { it.text.isEmpty() }
        assertEquals(listOf(IX_SESSION to "try the cursor approach instead"), scratch.created)
    }

    @Test
    fun `park at the cap keeps the draft and notifies`() = runTest {
        val scratch = FakeScratchlist().apply { createResult = { ScratchlistCreateResult.AtCap } }
        val harness = InteractionHarness(this, scratchlist = scratch)
        val notice = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) {
            harness.viewModel.events.filterIsInstance<ChatEvent.Notice>().first()
        }

        harness.viewModel.setComposerText("do not lose me")
        harness.viewModel.composer.first { it.text.isNotEmpty() }
        harness.viewModel.parkComposerDraft()

        assertEquals(ChatNotice.ScratchlistFull, notice.await().notice)
        assertEquals("do not lose me", harness.viewModel.composer.value.text)
    }

    @Test
    fun `insertComposerText sets an empty composer and appends on a new line otherwise`() = runTest {
        val harness = InteractionHarness(this, scratchlist = FakeScratchlist())

        harness.viewModel.insertComposerText("first note")
        harness.viewModel.composer.first { it.text == "first note" }

        harness.viewModel.insertComposerText("second note")
        harness.viewModel.composer.first { it.text == "first note\nsecond note" }
    }

    @Test
    fun `scratchlist entry count feeds the top-bar badge`() = runTest {
        val scratch = FakeScratchlist()
        val harness = InteractionHarness(this, scratchlist = scratch)

        scratch.sessionState.value = ScratchlistSessionState(
            entries = listOf(
                app.hapi.protocol.wire.ScratchlistEntry("e1", "one", 1, 1),
                app.hapi.protocol.wire.ScratchlistEntry("e2", "two", 2, 2),
            ),
            loaded = true,
        )

        harness.viewModel.scratchlistCount.first { it == 2 }
    }

    // ------------------------------------------- inactive-session recovery (CFG-02) --

    private fun piDetail(active: Boolean, modelId: String = "flash", effort: String? = "off"): Session {
        val selected = app.hapi.protocol.wire.PiSelectedModel("mistral", modelId)
        return detail(flavor = "pi", active = active, model = modelId, effort = effort).let {
            it.copy(metadata = it.metadata!!.copy(piSelectedModel = selected, machineId = "m1"))
        }
    }

    @Test fun `Pi catalog falls back to the machine catalog when the session is inactive`() = runTest {
        // The session-scoped RPC needs a live runtime; an inactive session's
        // machine-level read-only probe answers instead (no spawn, no inference).
        val harness = InteractionHarness(this, piDetail(active = false))
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "rpc target missing")
        harness.api.machinePiModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
            app.hapi.protocol.wire.PiModelSummary("other", "new", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        ))

        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()

        val config = harness.viewModel.piConfiguration.value
        // openPiConfiguration's initial load and the reconcile's forced reload
        // are both real reads; either way the fallback answered.
        assertTrue(harness.api.machinePiModelsCalls >= 1)
        assertNull(config.catalogFailure)
        assertEquals(2, config.catalog.size)
        assertEquals(app.hapi.protocol.wire.PiSelectedModel("mistral", "flash"), config.draft?.model)
        // Effort options come from the machine catalog's capability metadata.
        assertEquals(listOf("off", "high"), config.supportedEfforts)
    }

    @Test fun `Pi catalog failure surfaces when both catalogs fail`() = runTest {
        val harness = InteractionHarness(this, piDetail(active = false))
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "rpc target missing")
        harness.api.machinePiModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "probe failed")

        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()

        val config = harness.viewModel.piConfiguration.value
        assertTrue(harness.api.machinePiModelsCalls >= 1)
        assertEquals(PiConfigurationFailure.CatalogUnavailable, config.catalogFailure)
        assertTrue(config.catalog.isEmpty())
    }

    @Test fun `Pi retry models performs a real second read after a failure`() = runTest {
        val harness = InteractionHarness(this, piDetail(active = false))
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = false, error = "rpc target missing")

        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        assertEquals(PiConfigurationFailure.CatalogUnavailable, harness.viewModel.piConfiguration.value.catalogFailure)
        val callsBeforeRetry = harness.api.machinePiModelsCalls

        // The machine probe recovered on the retry: the retry is a real request.
        harness.api.machinePiModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        ))
        harness.viewModel.loadPiCatalog(force = true)
        testScheduler.runCurrent()

        val config = harness.viewModel.piConfiguration.value
        assertEquals(callsBeforeRetry + 1, harness.api.machinePiModelsCalls)
        assertNull(config.catalogFailure)
        assertEquals(1, config.catalog.size)
    }

    @Test fun `Pi resume and apply resumes an inactive session then applies the pair`() = runTest {
        var actual = piDetail(active = false)
        val harness = InteractionHarness(this, actual)
        harness.api.resumeResult = ResumeSessionResponse(sessionId = IX_SESSION)
        harness.api.onResume = {
            // Server effect of resume: the refreshed detail becomes active.
            actual = actual.copy(active = true)
            harness.sessionStore.detailToLoad = actual
            harness.sessionStore.setDetail(actual)
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = actual.metadata?.piSelectedModel,
                thinkingLevel = actual.effort ?: "off",
                isStreaming = false,
            )
        }
        harness.api.piModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
            app.hapi.protocol.wire.PiModelSummary("other", "new", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        ))
        harness.api.onPiModel = { provider, model ->
            actual = actual.copy(model = model, active = true, metadata = actual.metadata!!.copy(
                piSelectedModel = app.hapi.protocol.wire.PiSelectedModel(provider, model)))
            harness.sessionStore.detailToLoad = actual
            harness.sessionStore.setDetail(actual)
            // Pi resets the effort on set_model; the requested effort still
            // has to be applied afterwards.
            harness.api.piStateResult = app.hapi.protocol.wire.PiStateResponse(
                success = true,
                model = app.hapi.protocol.wire.PiSelectedModel(provider, model),
                thinkingLevel = "off",
                isStreaming = false,
            )
        }
        harness.api.onEffort = { value ->
            actual = actual.copy(effort = value)
            harness.sessionStore.detailToLoad = actual
            harness.sessionStore.setDetail(actual)
        }

        harness.viewModel.start()
        testScheduler.runCurrent()
        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.selectPiDraftModel(app.hapi.protocol.wire.PiSelectedModel("other", "new"))
        harness.viewModel.selectPiDraftEffort("high")
        harness.viewModel.resumeAndApplyPiConfiguration()
        testScheduler.runCurrent()

        val config = harness.viewModel.piConfiguration.value
        // One authorized resume, then the provider-qualified mutation pair.
        assertEquals(1, harness.api.resumeCalls.value.size)
        assertEquals(IX_SESSION to "default", harness.api.resumeCalls.value.first())
        assertEquals(listOf("pi-model:other/new", "effort:high"), harness.api.configCalls.value)
        assertIs<PiConfigurationResult.Applied>(config.result)
        assertEquals(app.hapi.protocol.wire.PiSelectedModel("other", "new"), config.actual?.model)
        assertEquals("high", config.actual?.effort)
        assertTrue(config.actual?.active == true)
    }

    @Test fun `Pi resume and apply reports a failed resume without mutating`() = runTest {
        val harness = InteractionHarness(this, piDetail(active = false))
        harness.api.resumeResult = null // resumeSession throws: not scripted
        harness.api.machinePiModelsResult = app.hapi.protocol.wire.PiModelsResponse(success = true, availableModels = listOf(
            app.hapi.protocol.wire.PiModelSummary("mistral", "flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        ))

        harness.viewModel.openPiConfiguration()
        testScheduler.runCurrent()
        harness.viewModel.resumeAndApplyPiConfiguration()
        testScheduler.runCurrent()

        assertEquals(emptyList(), harness.api.configCalls.value)
        val config = harness.viewModel.piConfiguration.value
        assertFalse(config.pending)
        assertFalse(config.outcomeUnknown)
        assertNull(config.result)
    }

    @Test fun `Pi resume and apply never runs for an unresolved mutation`() = runTest {
        // Fail-closed: an unknown prior outcome must stay read-only; the
        // explicit resume action is not a back door around the journal.
        val pi = piDetail(active = false)
        val recovery = app.hapi.companion.feature.chat.InMemoryPiConfigurationRecoveryStore()
        val harness = InteractionHarness(this, pi, piRecoveryStore = recovery)
        recovery.save(IX_SESSION, app.hapi.companion.feature.chat.PiUnresolvedMutation(
            stage = app.hapi.companion.feature.chat.PiMutationStage.Model,
            requested = app.hapi.protocol.wire.PiSelectedModel("other", "new"),
            requestedEffort = null,
            baselineModel = app.hapi.protocol.wire.PiSelectedModel("mistral", "flash"),
            baselineEffort = "off",
            recordedAtMs = 1L,
        ))
        harness.viewModel.start()
        testScheduler.runCurrent()

        harness.viewModel.resumeAndApplyPiConfiguration()
        testScheduler.runCurrent()

        assertEquals(0, harness.api.machinePiModelsCalls)
        assertEquals(0, harness.api.resumeCalls.value.size)
        assertEquals(emptyList(), harness.api.configCalls.value)
        assertTrue(harness.viewModel.piConfiguration.value.outcomeUnknown)
    }
}
