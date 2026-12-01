package app.hapi.companion.feature.newchat

import app.hapi.companion.feature.chat.PiCapability
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationDraft
import app.hapi.companion.feature.chat.PiConfigurationFailure
import app.hapi.companion.feature.chat.PiConfigurationResult
import app.hapi.companion.feature.chat.PiConfigurationTransaction
import app.hapi.companion.feature.chat.PiConfigurationUiState
import app.hapi.companion.feature.chat.acceptsEffort
import app.hapi.companion.feature.chat.capabilityFor
import app.hapi.companion.feature.chat.classifyPiConfigurationFailure
import app.hapi.companion.feature.chat.normalizeEffort
import app.hapi.companion.feature.directorybrowser.RemoteDirectoryPath
import app.hapi.companion.feature.newsession.NewSessionPrefs
import app.hapi.companion.feature.newsession.NewSessionPrefsData
import app.hapi.data.api.ApiError
import app.hapi.data.store.MachineListStore
import app.hapi.protocol.wire.Machine
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiModelsResponse
import app.hapi.protocol.wire.PiSelectedModel
import app.hapi.protocol.wire.SendMessageRequest
import app.hapi.protocol.wire.SpawnResponse
import app.hapi.protocol.wire.SpawnSessionRequest
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Saved hub/machine/workspace/agent the draft would launch with. */
data class NewChatDefaults(
    val machineId: String? = null,
    val machineLabel: String? = null,
    val workspace: String? = null,
    val agent: String = LocalChatDraft.DEFAULT_AGENT,
) {
    /** True when a machine and a launch directory were both resolved. */
    val available: Boolean get() = !machineId.isNullOrBlank() && !workspace.isNullOrBlank()
}

/** Bounded first-send presentation derived from the durable journal. */
data class FirstSendView(
    val stage: FirstSendStage,
    val sessionId: String? = null,
    val reason: String? = null,
    val retryable: Boolean = false,
    val openable: Boolean = false,
    val dismissClearsDraft: Boolean = false,
)

data class NewChatUiState(
    val text: String = "",
    val attachments: List<LocalDraftAttachment> = emptyList(),
    val defaults: NewChatDefaults = NewChatDefaults(),
    /** Defaults resolution finished (even if nothing usable was found). */
    val defaultsSettled: Boolean = false,
    val configureOpen: Boolean = false,
    val config: PiConfigurationUiState = PiConfigurationUiState(requiresReconciliation = false),
    val sending: Boolean = false,
    val firstSend: FirstSendView? = null,
) {
    val hasContent: Boolean get() = text.isNotBlank() || attachments.isNotEmpty()
    internal val readiness: FirstSendReadiness
        get() = when {
            sending || firstSend != null -> FirstSendReadiness.ExistingAttempt
            !defaultsSettled -> FirstSendReadiness.Loading
            !defaults.available -> FirstSendReadiness.NeedsSetup
            config.catalogLoading -> FirstSendReadiness.Loading
            config.actual?.model == null -> FirstSendReadiness.NeedsModel
            !hasContent -> FirstSendReadiness.Empty
            else -> FirstSendReadiness.Ready
        }

    val canSend: Boolean get() = readiness == FirstSendReadiness.Ready
}

internal enum class FirstSendReadiness {
    Loading, NeedsSetup, NeedsModel, ExistingAttempt, Empty, Ready,
}

sealed interface NewChatEvent {
    data class Delivered(val sessionId: String) : NewChatEvent
}

private data class ConfigState(
    val open: Boolean = false,
    val draft: PiConfigurationDraft? = null,
    val catalog: List<PiModelSummary> = emptyList(),
    /** The machine probe's authoritative Pi default (workspace default model). */
    val currentModelId: String? = null,
    val currentProvider: String? = null,
    val loading: Boolean = false,
    val failure: PiConfigurationFailure? = null,
)

private data class DefaultsState(
    val defaults: NewChatDefaults = NewChatDefaults(),
    val settled: Boolean = false,
)

private data class SendState(
    val view: FirstSendView? = null,
    val sending: Boolean = false,
)

/**
 * State for the local New Chat draft and its one lazy first send. Opening,
 * typing and local Configure never create a session. Send writes a durable
 * first-send journal, performs one admitted spawn, verifies/corrects the
 * native pair, uploads attachments and posts the message once.
 *
 * Ambiguity policy: a spawn or send that may have reached the hub is recorded
 * as unknown and is never retried automatically or through an ordinary
 * resend. The draft is retained until a confirmed handoff.
 */
class NewChatViewModel(
    private val hubUrl: String,
    /** `GET /api/machines/:id/pi-models` — read-only catalog, no spawn. */
    private val machineCatalog: suspend (String) -> PiModelsResponse,
    private val machineStore: MachineListStore,
    private val prefs: NewSessionPrefs,
    private val drafts: LocalChatDraftStore,
    private val spawn: suspend (String, SpawnSessionRequest) -> SpawnResponse,
    private val firstSendSession: FirstSendSession,
    private val firstSendUpload: suspend (String, LocalDraftAttachment) -> app.hapi.protocol.wire.AttachmentMetadata,
    private val firstSendStore: FirstSendStore,
    private val scope: CoroutineScope,
    private val saveDebounceMs: Long = 250L,
    private val readyTimeoutMs: Long = 20_000L,
    private val readyPollMs: Long = 400L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val persisted = MutableStateFlow(LocalChatDraft(hubUrl = hubUrl))
    private val config = MutableStateFlow(ConfigState())
    private val defaultsState = MutableStateFlow(DefaultsState())
    private val sendState = MutableStateFlow(SendState())
    private var activeRecord: FirstSendRecord? = null
    private var catalogMachineId: String? = null
    private var catalogJob: Job? = null
    private var saveJob: Job? = null
    /** Best-effort removal of a settled Delivered journal, awaited before a new send. */
    private var deliveredCleanup: Job? = null
    private var initialized = false

    private val _events = MutableSharedFlow<NewChatEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<NewChatEvent> = _events

    private fun presentation(
        draft: LocalChatDraft,
        cfg: ConfigState,
        defaults: DefaultsState,
        send: SendState,
    ) = NewChatUiState(
        text = draft.text,
        attachments = draft.attachments,
        defaults = defaults.defaults,
        defaultsSettled = defaults.settled,
        configureOpen = cfg.open,
        config = PiConfigurationUiState(
            // A local draft always has an active baseline, even before a
            // model is selected; the sheet uses a null model to offer
            // explicit selection instead of inventing a catalog default.
            actual = PiConfigurationActual(draft.model, draft.effort, active = true, thinking = false),
            draft = cfg.draft,
            catalog = cfg.catalog,
            catalogLoading = cfg.loading,
            catalogFailure = cfg.failure,
            requiresReconciliation = false,
        ),
        sending = send.sending,
        firstSend = send.view,
    )

    val uiState: StateFlow<NewChatUiState> =
        combine(persisted, config, defaultsState, sendState, ::presentation).stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = NewChatUiState(),
        )

    init {
        scope.launch { initialize() }
    }

    private suspend fun initialize() {
        if (initialized) return
        initialized = true
        restoreFirstSend()
        val stored = runCatching { drafts.load(hubUrl) }.getOrNull()
        // Merge rather than overwrite: a keystroke/pick that lands while the
        // store is still loading must not be discarded.
        val current = persisted.value
        if (stored != null && current.text.isEmpty() && current.attachments.isEmpty()) {
            persisted.value = stored.copy(hubUrl = hubUrl)
        }

        val prefsData = runCatching { prefs.readPrefs() }.getOrNull() ?: NewSessionPrefsData()
        val machines = resolveMachines()
        val saved = persisted.value
        val machine = machines.firstOrNull { it.id == saved.machineId }
            ?: machines.firstOrNull { it.id == prefsData.lastMachineId }
            ?: machines.firstOrNull()

        val workspace = machine?.let { validWorkspace(it, saved.workspace) }
        defaultsState.value = DefaultsState(
            defaults = NewChatDefaults(
                machineId = machine?.id,
                machineLabel = machine?.let(::machineLabel),
                workspace = workspace,
                agent = saved.agent,
            ),
            settled = true,
        )
        if (machine == null) return
        persisted.value = saved.copy(
            machineId = machine.id,
            workspace = workspace,
            agent = saved.agent,
        )
        persist(immediate = true)
        refreshCatalog()
    }

    private suspend fun restoreFirstSend() {
        val record = runCatching { firstSendStore.load(hubUrl) }.getOrNull() ?: return
        if (record.stage == FirstSendStage.Delivered) {
            // Delivered is settled, not pending. A fresh New Chat is a new
            // local lifecycle; showing the old completion actions here
            // blocks Configure and offers no recovery value.
            runCatching { firstSendStore.clear(hubUrl) }
            return
        }
        val restored = when (record.stage) {
            // The process died between writing the journal and settling the
            // operation; never claim it did not reach the hub.
            FirstSendStage.Preparing -> record.copy(
                stage = FirstSendStage.SpawnUnknown,
                reason = "The conversation may have been created.",
            )
            FirstSendStage.Sending -> record.copy(
                stage = FirstSendStage.SendUnknown,
                reason = "Delivery may have completed.",
            )
            else -> record
        }
        if (restored != record) runCatching { firstSendStore.save(restored) }
        activeRecord = restored
        sendState.value = SendState(restored.toView(), sending = false)
    }

    private suspend fun resolveMachines(): List<Machine> {
        machineStore.machines.value.takeIf { it.isNotEmpty() }?.let { return it }
        runCatching { machineStore.refresh() }
        return machineStore.machines.value
    }

    private fun machineLabel(machine: Machine): String =
        machine.metadata?.displayName?.takeIf { it.isNotBlank() }
            ?: machine.metadata?.host?.takeIf { it.isNotBlank() }
            ?: machine.id.take(8)

    /** Keep a saved directory only when it is inside the runner's roots. */
    private fun validWorkspace(machine: Machine, saved: String?): String? {
        val roots = RemoteDirectoryPath.browseRoots(machine)
        if (saved.isNullOrBlank()) return roots.firstOrNull()
        if (roots.isEmpty()) return saved
        val inside = roots.any { root ->
            val trimmed = root.trimEnd('/', '\\')
            saved == trimmed || saved.startsWith("$trimmed/") || saved.startsWith("$trimmed\\")
        }
        return if (inside) saved else roots.firstOrNull()
    }

    // ------------------------------------------------------------- editing --

    fun updateText(text: String) {
        if (persisted.value.text == text) return
        persisted.value = persisted.value.copy(text = text)
        persist(immediate = false)
    }

    fun addAttachment(attachment: LocalDraftAttachment) {
        val current = persisted.value
        if (current.attachments.any { it.uri == attachment.uri }) return
        persisted.value = current.copy(attachments = current.attachments + attachment)
        persist(immediate = true)
    }

    fun removeAttachment(id: String) {
        val current = persisted.value
        if (current.attachments.none { it.id == id }) return
        persisted.value = current.copy(attachments = current.attachments.filterNot { it.id == id })
        persist(immediate = true)
    }

    /** Apply only the launch location returned by Advanced setup to this local draft. */
    fun applyWorkspace(machineId: String, workspace: String) {
        if (sendState.value.sending || sendState.value.view != null) return
        val machine = machineStore.machines.value.firstOrNull { it.id == machineId } ?: return
        val roots = RemoteDirectoryPath.browseRoots(machine)
        if (workspace.isBlank() || (roots.isNotEmpty() && roots.none { RemoteDirectoryPath.isWithinRoot(workspace, it) })) return
        val current = persisted.value
        persisted.value = current.copy(machineId = machineId, workspace = workspace)
        defaultsState.value = DefaultsState(
            defaults = NewChatDefaults(
                machineId = machineId,
                machineLabel = machineLabel(machine),
                workspace = workspace,
                agent = current.agent,
            ),
            settled = true,
        )
        persist(immediate = true)
        if (machineId != catalogMachineId || config.value.catalog.isEmpty()) {
            catalogJob?.cancel()
            config.value = ConfigState(loading = true)
            catalogJob = scope.launch { loadCatalog(machineId) }
        }
    }

    /** The "+" action: keep launch/model defaults, drop this draft's content. */
    fun startNewChat() {
        if (sendState.value.sending) return
        clearSettledDelivery()
        if (sendState.value.view != null) return
        val current = persisted.value
        persisted.value = LocalChatDraft(
            hubUrl = hubUrl,
            machineId = current.machineId,
            workspace = current.workspace,
            model = current.model,
            effort = current.effort,
            agent = current.agent,
        )
        persist(immediate = true)
    }

    /**
     * Explicitly opening New Chat starts a fresh local conversation. A settled
     * Delivered handoff is cleared; genuinely pending/unknown journals stay
     * visible and keep their recovery route.
     */
    fun enterNewChat() {
        if (sendState.value.sending) return
        clearSettledDelivery()
    }

    private fun clearSettledDelivery(): Boolean {
        val view = sendState.value.view ?: return false
        if (view.stage != FirstSendStage.Delivered) return false
        sendState.value = SendState()
        activeRecord = null
        deliveredCleanup = scope.launch {
            runCatching { firstSendStore.clear(hubUrl) }
        }
        return true
    }

    // ------------------------------------------------- local configuration --

    fun openConfiguration() {
        if (sendState.value.sending) return
        // The stale Delivered banner must not make the capsule inert; clearing
        // it here covers a Configure tap before the screen effect has run.
        clearSettledDelivery()
        if (sendState.value.view != null) return
        val cfg = config.value.copy(open = true)
        config.value = cfg
        seedOpenDraftIfNeeded()
        if (cfg.catalog.isEmpty() && !cfg.loading) refreshCatalog()
    }

    /** No saved selection yet: seed the sheet from the catalog's best default. */
    private fun seedOpenDraftIfNeeded() {
        val cfg = config.value
        if (!cfg.open || cfg.draft != null) return
        val state = persisted.value
        val seed = state.model
            ?: cfg.catalog.takeIf { it.isNotEmpty() }?.let {
                defaultModel(it, cfg.currentModelId, cfg.currentProvider)
            }
            ?: return
        config.value = cfg.copy(
            draft = PiConfigurationDraft(
                baseline = PiConfigurationActual(state.model, state.effort, active = true, thinking = false),
                model = seed,
                effort = localEffort(cfg.catalog, seed, state.effort),
            ),
        )
    }

    /** A supported local level for [model], defaulting to Off when present. */
    private fun localEffort(models: List<PiModelSummary>, model: PiSelectedModel, requested: String?): String? =
        when (val capability = capabilityFor(models, model)) {
            null -> requested
            PiCapability.NonReasoning, PiCapability.Unknown -> null
            is PiCapability.Reasoning -> capability.normalizeEffort(requested)
                ?: capability.efforts.firstOrNull { it == "off" }
                ?: capability.efforts.firstOrNull()
        }

    fun selectDraftModel(model: PiSelectedModel) {
        val cfg = config.value
        val capability = capabilityFor(cfg.catalog, model) ?: return
        // No authoritative default means the sheet starts without a draft.
        // Selecting a model here is the explicit user choice required by the
        // policy; it still stays local until Done.
        val draft = cfg.draft ?: PiConfigurationDraft(
            baseline = PiConfigurationActual(persisted.value.model, persisted.value.effort, active = true, thinking = false),
            model = model,
            effort = persisted.value.effort,
        )
        config.value = cfg.copy(
            draft = draft.copy(model = model, effort = localEffort(cfg.catalog, model, draft.effort)),
        )
    }

    fun selectDraftEffort(effort: String) {
        val cfg = config.value
        val draft = cfg.draft ?: return
        val capability = capabilityFor(cfg.catalog, draft.model) as? PiCapability.Reasoning ?: return
        if (effort !in capability.efforts) return
        config.value = cfg.copy(draft = draft.copy(effort = effort))
    }

    /** Done: commit the local selection. Never calls a model/effort endpoint. */
    fun applyConfiguration() {
        val cfg = config.value
        val draft = cfg.draft ?: return
        val capability = capabilityFor(cfg.catalog, draft.model) ?: return
        if (!capability.acceptsEffort(draft.effort)) return
        persisted.value = persisted.value.copy(model = draft.model, effort = draft.effort)
        persist(immediate = true)
        config.value = cfg.copy(open = false, draft = null)
    }

    /** Back/swipe/×: discard uncommitted selections, keep the previous pair. */
    fun discardConfiguration() {
        val cfg = config.value
        if (!cfg.open) return
        config.value = cfg.copy(open = false, draft = null)
    }

    fun retryCatalog() {
        refreshCatalog()
    }

    private fun refreshCatalog() {
        val machineId = persisted.value.machineId ?: return
        if (catalogJob?.isActive == true) return
        config.value = config.value.copy(loading = true, failure = null)
        catalogJob = scope.launch { loadCatalog(machineId) }
    }

    private suspend fun loadCatalog(machineId: String) {
        if (catalogMachineId != machineId) {
            catalogMachineId = machineId
            config.value = config.value.copy(catalog = emptyList())
        }
        config.value = config.value.copy(loading = true, failure = null)
        try {
            val response = machineCatalog(machineId)
            if (!response.success) {
                config.value = config.value.copy(
                    loading = false,
                    failure = PiConfigurationFailure.CatalogUnavailable,
                )
                return
            }
            val models = response.availableModels.orEmpty()
            config.value = config.value.copy(
                loading = false,
                catalog = models,
                failure = null,
                currentModelId = response.currentModelId,
                currentProvider = response.currentProvider,
            )
            adoptLocalSelection(models, response.currentModelId, response.currentProvider)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val failure = when (val classified = classifyPiConfigurationFailure(error)) {
                PiConfigurationFailure.Authentication,
                PiConfigurationFailure.Connection,
                -> classified
                else -> PiConfigurationFailure.CatalogUnavailable
            }
            config.value = config.value.copy(loading = false, failure = failure)
        }
    }

    /**
     * Adopt the saved local pair when it is still in the catalog; otherwise
     * resolve a default from the machine catalog. This is local state only:
     * nothing is sent to Pi.
     */
    private fun adoptLocalSelection(
        models: List<PiModelSummary>,
        currentModelId: String?,
        currentProvider: String?,
    ) {
        if (models.isEmpty()) return
        val current = persisted.value
        val saved = current.model?.takeIf { identity ->
            models.any { it.provider == identity.provider && it.modelId == identity.modelId }
        }
        val model = saved ?: defaultModel(models, currentModelId, currentProvider)
        if (model == null) {
            // Neither a saved valid pair nor an authoritative default exists.
            // Do not guess from catalog order; require an explicit selection.
            if (current.model != null || current.effort != null) {
                persisted.value = current.copy(model = null, effort = null)
                persist(immediate = true)
            }
            seedOpenDraftIfNeeded()
            return
        }
        val effort = localEffort(models, model, current.effort)
        if (model != current.model || effort != current.effort) {
            persisted.value = current.copy(model = model, effort = effort)
            persist(immediate = true)
        }
        seedOpenDraftIfNeeded()
    }

    /**
     * Deterministic default-selection policy for a draft with no saved pair:
     * use the machine probe's authoritative provider-qualified `get_state`
     * model. A provider is authoritative when supplied. A bare id is accepted
     * only when it identifies exactly one catalog entry. If neither can be
     * established, return null and require an explicit user choice; catalog
     * order is never a default.
     */
    private fun defaultModel(
        models: List<PiModelSummary>,
        currentModelId: String?,
        currentProvider: String?,
    ): PiSelectedModel? {
        val id = currentModelId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val byId = models.filter { it.modelId == id }
        if (byId.isEmpty()) return null
        val provider = currentProvider?.trim()?.takeIf { it.isNotEmpty() }
        val match = if (provider != null) {
            byId.singleOrNull { it.provider == provider }
        } else {
            byId.singleOrNull()
        } ?: return null
        return PiSelectedModel(match.provider, match.modelId)
    }

    // ----------------------------------------------------------- first send --

    /**
     * Send taps are locally admitted once. Everything after this point is
     * driven by the durable journal, so a repeated tap cannot spawn twice.
     */
    fun sendFirstMessage() {
        val draft = persisted.value
        // combine publishes asynchronously. Admit against current values even for
        // two taps (or a key and tap) delivered before the next recomposition.
        val current = presentation(draft, config.value, defaultsState.value, sendState.value)
        if (!current.canSend) return
        val machineId = requireNotNull(current.defaults.machineId)
        val workspace = requireNotNull(current.defaults.workspace)
        val model = requireNotNull(draft.model)
        val text = draft.text.trim()
        sendState.value = SendState(sending = true)
        val record = FirstSendRecord(
            hubUrl = hubUrl,
            localId = newLocalId(),
            machineId = machineId,
            workspace = workspace,
            agent = draft.agent,
            model = model,
            effort = draft.effort,
            text = text,
            attachments = draft.attachments,
            stage = FirstSendStage.Preparing,
            createdAt = now(),
        )
        scope.launch { beginFirstSend(record) }
    }

    private suspend fun beginFirstSend(record: FirstSendRecord) {
        // A settled-delivery cleanup must finish before this new record is
        // written, or the delayed clear could erase the new journal entry.
        deliveredCleanup?.join()
        deliveredCleanup = null
        // The draft must be durable before the journal can survive clearing it.
        if (!saveDraftNow(persisted.value)) {
            finishStage(record, FirstSendStage.SpawnFailed, "The draft could not be saved.", sending = false)
            return
        }
        if (!saveJournal(record)) {
            finishStage(record, FirstSendStage.SpawnFailed, "The send state could not be saved.", sending = false)
            return
        }
        activeRecord = record
        sendState.value = SendState(record.toView(), sending = true)
        spawnAndContinue(record)
    }

    private suspend fun spawnAndContinue(record: FirstSendRecord) {
        // Every spawn attempt is preceded by its own durable Preparing stage:
        // a crash while the request may be in flight must restore as unknown,
        // never as "definitely not created".
        val preparing = record.copy(stage = FirstSendStage.Preparing, reason = null)
        if (!saveJournal(preparing)) {
            finishStage(preparing, FirstSendStage.SpawnFailed, "The send state could not be saved.", sending = false)
            return
        }
        activeRecord = preparing
        sendState.value = SendState(preparing.toView(), sending = true)
        val request = SpawnSessionRequest(
            directory = record.workspace,
            agent = record.agent,
            // Provider-qualified: the Pi startup matcher tries a bare id first,
            // which is ambiguous when two providers share it.
            model = "${record.model.provider}/${record.model.modelId}",
            effort = record.effort,
        )
        val response = try {
            spawn(record.machineId, request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (isDefiniteSpawnRejection(error)) {
                finishStage(record, FirstSendStage.SpawnFailed, "The conversation could not be created.", sending = false)
            } else {
                finishStage(record, FirstSendStage.SpawnUnknown, "The conversation may have been created.", sending = false)
            }
            return
        }
        val sessionId = response.sessionId?.takeIf { it.isNotBlank() }
        if (response.type != "success" || sessionId == null) {
            finishStage(record, FirstSendStage.SpawnFailed, "The conversation could not be created.", sending = false)
            return
        }
        val spawned = record.copy(stage = FirstSendStage.Spawned, sessionId = sessionId, reason = null)
        if (!saveJournal(spawned)) {
            // The session exists but cannot be recorded: never send without a
            // durable handoff. The on-disk record stays `Preparing` → restore
            // reports an unknown creation.
            val view = spawned.copy(
                stage = FirstSendStage.SpawnUnknown,
                reason = "The conversation was created but could not be recorded.",
            )
            activeRecord = spawned
            sendState.value = SendState(view.toView(), sending = false)
            return
        }
        activeRecord = spawned
        sendState.value = SendState(spawned.toView(), sending = true)
        continuePrepared(spawned)
    }

    /** Verification → attachment upload → single message POST. */
    private suspend fun continuePrepared(record: FirstSendRecord) {
        val sessionId = record.sessionId ?: return
        val gateway = firstSendSession.gateway(sessionId)
        val verified = awaitEffective(gateway) ?: run {
            finishStage(record, FirstSendStage.ConfigFailed, "The Pi runtime did not become ready.", sending = false)
            return
        }
        val outcome = applyAndVerify(gateway, verified, record)
        when (outcome) {
            is PairVerdict.Match -> Unit
            is PairVerdict.Mismatch -> {
                finishStage(
                    record,
                    FirstSendStage.ConfigFailed,
                    "The session's model or effort did not match the selection.",
                    sending = false,
                    observed = outcome.actual,
                )
                return
            }
            PairVerdict.Unresolved -> {
                finishStage(record, FirstSendStage.ConfigFailed, "The configuration outcome is unknown.", sending = false)
                return
            }
        }

        val uploaded = mutableListOf<app.hapi.protocol.wire.AttachmentMetadata>()
        for (reference in record.attachments) {
            try {
                uploaded += firstSendUpload(sessionId, reference)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                finishStage(
                    record,
                    FirstSendStage.AttachmentsFailed,
                    "An attachment could not be uploaded.",
                    sending = false,
                )
                return
            }
        }

        val sending = record.copy(stage = FirstSendStage.Sending, reason = null)
        if (!saveJournal(sending)) {
            finishStage(record, FirstSendStage.ConfigFailed, "The send state could not be saved.", sending = false)
            return
        }
        activeRecord = sending
        sendState.value = SendState(sending.toView(), sending = true)
        try {
            firstSendSession.send(
                sessionId,
                SendMessageRequest(
                    text = record.text,
                    localId = record.localId,
                    attachments = uploaded.takeIf { it.isNotEmpty() },
                    deliveryMode = "queue",
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (isDefiniteSendRejection(error)) {
                finishStage(record, FirstSendStage.SendFailed, "The message was rejected.", sending = false)
            } else {
                finishStage(record, FirstSendStage.SendUnknown, "Delivery may have completed.", sending = false)
            }
            return
        }

        val delivered = record.copy(stage = FirstSendStage.Delivered, reason = null)
        saveJournal(delivered)
        activeRecord = delivered
        clearDeliveredDraft(delivered)
        sendState.value = SendState(delivered.toView(), sending = false)
        _events.tryEmit(NewChatEvent.Delivered(sessionId))
    }

    private sealed interface PairVerdict {
        data object Match : PairVerdict
        data class Mismatch(val actual: PiConfigurationActual) : PairVerdict
        data object Unresolved : PairVerdict
    }

    /**
     * Reuses the Milestone 1 transaction: verify the native pair, apply a
     * correction if needed, and require the requested pair before sending.
     */
    private suspend fun applyAndVerify(
        gateway: app.hapi.companion.feature.chat.PiConfigurationGateway,
        initial: PiConfigurationActual,
        record: FirstSendRecord,
    ): PairVerdict {
        var baseline = initial
        var result = runCatching {
            PiConfigurationTransaction(gateway).apply(baseline, record.model, record.effort)
        }.getOrElse {
            return PairVerdict.Unresolved
        }
        if (result is PiConfigurationResult.Rejected && result.failure == PiConfigurationFailure.StaleConfiguration) {
            baseline = awaitEffective(gateway) ?: return PairVerdict.Unresolved
            result = runCatching {
                PiConfigurationTransaction(gateway).apply(baseline, record.model, record.effort)
            }.getOrElse { return PairVerdict.Unresolved }
        }
        return when (result) {
            is PiConfigurationResult.Applied -> {
                val actual = result.actual
                if (pairMatches(actual, record)) PairVerdict.Match else PairVerdict.Mismatch(actual)
            }
            is PiConfigurationResult.Partial -> PairVerdict.Mismatch(result.actual)
            is PiConfigurationResult.Rejected -> PairVerdict.Unresolved
            is PiConfigurationResult.Unknown -> PairVerdict.Unresolved
        }
    }

    private fun pairMatches(actual: PiConfigurationActual, record: FirstSendRecord): Boolean =
        actual.model == record.model && (record.effort == null || actual.effort == record.effort)

    private suspend fun awaitEffective(
        gateway: app.hapi.companion.feature.chat.PiConfigurationGateway,
    ): PiConfigurationActual? {
        val deadline = now() + readyTimeoutMs
        while (now() < deadline) {
            try {
                return gateway.readEffective()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiError) {
                if (error.status in setOf(401, 403, 404)) return null
            } catch (_: Exception) {
                // Runtime is still starting; poll until the deadline.
            }
            delay(readyPollMs)
        }
        return null
    }

    /** User tap on a definite, pre-send failure; continues without re-spawning. */
    fun retryFirstSend() {
        val view = sendState.value.view ?: return
        if (sendState.value.sending || !view.retryable) return
        val record = activeRecord ?: return
        sendState.value = SendState(view, sending = true)
        scope.launch {
            if (record.hasSession) continuePrepared(record) else spawnAndContinue(record)
        }
    }

    fun openFirstSendConversation() {
        activeRecord?.sessionId?.takeIf { it.isNotBlank() }?.let { sessionId ->
            _events.tryEmit(NewChatEvent.Delivered(sessionId))
        }
    }

    /**
     * Explicit abandonment. Unknown outcomes require the UI to confirm; when
     * the stage may already have delivered, the draft is cleared too so the
     * same prompt cannot be sent again accidentally.
     */
    fun dismissFirstSend() {
        val view = sendState.value.view ?: return
        if (sendState.value.sending) return
        scope.launch {
            runCatching { firstSendStore.clear(hubUrl) }
            if (view.dismissClearsDraft) {
                persisted.value = persisted.value.copy(text = "", attachments = emptyList())
                saveDraftNow(persisted.value)
            }
            activeRecord = null
            sendState.value = SendState()
        }
    }

    private suspend fun finishStage(
        record: FirstSendRecord,
        stage: FirstSendStage,
        reason: String,
        sending: Boolean,
        observed: PiConfigurationActual? = null,
    ) {
        val next = record.copy(
            stage = stage,
            reason = reason,
            observedModel = observed?.model ?: record.observedModel,
            observedEffort = observed?.effort ?: record.observedEffort,
        )
        saveJournal(next)
        activeRecord = next
        sendState.value = SendState(next.toView(), sending = sending)
    }

    private suspend fun saveJournal(record: FirstSendRecord): Boolean =
        runCatching { firstSendStore.save(record) }.getOrDefault(false)

    private fun FirstSendRecord.toView(): FirstSendView = FirstSendView(
        stage = stage,
        sessionId = sessionId,
        reason = reason,
        retryable = stage == FirstSendStage.SpawnFailed ||
            stage == FirstSendStage.Spawned ||
            stage == FirstSendStage.ConfigFailed ||
            stage == FirstSendStage.AttachmentsFailed ||
            stage == FirstSendStage.SendFailed,
        openable = hasSession,
        dismissClearsDraft = stage == FirstSendStage.SpawnUnknown || stage == FirstSendStage.SendUnknown,
    )

    private fun isDefiniteSpawnRejection(error: Throwable): Boolean {
        val api = generateSequence(error) { it.cause }.filterIsInstance<ApiError>().firstOrNull()
            ?: return false
        return api.status in 400..499 && api.status != 408
    }

    private fun isDefiniteSendRejection(error: Throwable): Boolean {
        val api = generateSequence(error) { it.cause }.filterIsInstance<ApiError>().firstOrNull()
        if (api != null) return api.status in 400..499 && api.status != 408
        return generateSequence(error) { it.cause }.any {
            it is java.net.UnknownHostException ||
                it is java.net.ConnectException ||
                it is javax.net.ssl.SSLHandshakeException ||
                it is javax.net.ssl.SSLPeerUnverifiedException
        }
    }

    private suspend fun clearDeliveredDraft(record: FirstSendRecord) {
        val current = persisted.value
        if (current.text.trim() != record.text || current.attachments != record.attachments) {
            // Newer text/picks arrived while the send ran: keep them.
            return
        }
        persisted.value = current.copy(text = "", attachments = emptyList())
        saveDraftNow(persisted.value)
    }

    private suspend fun saveDraftNow(draft: LocalChatDraft): Boolean =
        runCatching { drafts.save(draft) }.getOrDefault(false)

    private fun newLocalId(): String = "local-${UUID.randomUUID()}"

    // ---------------------------------------------------------- persistence --

    private fun persist(immediate: Boolean) {
        saveJob?.cancel()
        saveJob = scope.launch {
            if (!immediate) delay(saveDebounceMs)
            runCatching { drafts.save(persisted.value) }
        }
    }

    companion object {
        /** Stable id for one picked local attachment. */
        fun newAttachmentId(): String = "local-att-${UUID.randomUUID()}"
    }
}
