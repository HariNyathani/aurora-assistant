package app.hapi.protocol.patch

import app.hapi.protocol.wire.SessionReadState
import app.hapi.protocol.wire.OptionalField
import app.hapi.protocol.wire.Session
import app.hapi.protocol.wire.SessionPatch
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure session-patch application — line-for-line port of
 * `web/src/lib/sessionPatch.ts` (the normative reference; also specified in
 * `docs/api/client-contract/sse.md` "Versioned patch algorithm").
 */

/**
 * Version-monotonicity gate for the versioned `metadata` / `agentState` /
 * `todos` / `teamState` sub-patches. **Strictly greater** only: the dual SSE
 * connections have no shared ordering, so the same version can arrive twice
 * and an older one after a newer one — applying either would regress state
 * (resurrected permission requests, rewound resume ids).
 */
fun isNewerVersionedPatch(patchVersion: Long, currentVersion: Long): Boolean {
    return patchVersion > currentVersion
}

/**
 * True when applying [patch] to [session] would change nothing that renders.
 *
 * Keep-alive patches re-send fields about every ~10 s with only `activeAt`
 * moving. Sub-minute `activeAt` deltas are ignored (relative-time labels only
 * change at minute boundaries); a delta of >= 60 s is still render-relevant.
 *
 * Port notes: the TS iterates `Object.entries(patch)` with `!==` — here each
 * present field is compared explicitly. A present versioned wrapper is always
 * relevant in TS (object identity), replicated with the `!= null` checks. A
 * present `scratchlistUpdatedAt` is always relevant ([Session] carries no such
 * field). Kotlin cannot distinguish an absent `activeTurnStartedAt` on the
 * cached session from an explicit `null` the way TS `undefined !== null` does;
 * the divergence is unobservable through [applySessionDetailPatch] because
 * that field is never assigned anyway.
 */
fun isRenderIrrelevantSessionPatch(session: Session, patch: SessionPatch): Boolean {
    patch.active?.let { if (session.active != it) return false }
    patch.thinking?.let { if (session.thinking != it) return false }
    if (patch.activeTurnStartedAt is OptionalField.Present
        && session.activeTurnStartedAt != patch.activeTurnStartedAt.value
    ) {
        return false
    }
    patch.activeAt?.let { if (abs(it - session.activeAt) >= 60_000) return false }
    patch.contentRevision?.let { if (session.contentRevision != it) return false }
    patch.readState?.let { if (session.readState != it) return false }
    patch.updatedAt?.let { if (session.updatedAt != it) return false }
    patch.lastUserMessageAt?.let { if (session.lastUserMessageAt != it) return false }
    if (patch.metadata != null) return false
    if (patch.agentState != null) return false
    if (patch.todos != null) return false
    if (patch.teamState != null) return false
    if (patch.model is OptionalField.Present && session.model != patch.model.value) return false
    if (patch.modelReasoningEffort is OptionalField.Present
        && session.modelReasoningEffort != patch.modelReasoningEffort.value
    ) {
        return false
    }
    if (patch.effort is OptionalField.Present && session.effort != patch.effort.value) return false
    if (patch.serviceTier is OptionalField.Present && session.serviceTier != patch.serviceTier.value) return false
    patch.permissionMode?.let { if (session.permissionMode != it) return false }
    patch.collaborationMode?.let { if (session.collaborationMode != it) return false }
    patch.copilotAgentMode?.let { if (session.copilotAgentMode != it) return false }
    patch.backgroundTaskCount?.let { if (session.backgroundTaskCount != it) return false }
    if (patch.scratchlistUpdatedAt != null) return false
    return true
}

/**
 * True when [session]'s provider-qualified selection
 * (`metadata.piSelectedModel`) does not contradict its flat `model`.
 *
 * Provider, model and effort are written by separate hub statements, so a
 * snapshot can legitimately be caught mid-transition. Such a snapshot is
 * still usable, but its flat pair must not be attributed to the newer
 * provider it does not belong to (the Pi configuration UI treats the
 * disagreement as `model = null`, never as a confirmed pair).
 */
private fun configurationAgreesWithMetadata(session: Session): Boolean {
    val selected = session.metadata?.piSelectedModel ?: return true
    return session.model == null || session.model == selected.modelId
}

/**
 * Field-family merge of a fresh detail snapshot ([fresh]) over a cached
 * observation ([cached]) — the local counterpart of the versioned patch
 * algorithm for whole-row payloads (`GET /sessions/:id` and full-session SSE
 * events).
 *
 * Every independently versioned domain is compared against its own
 * watermark; a single unrelated counter (say `updatedAt` or `seq`) never
 * decides freshness for the whole row:
 *
 * - `metadata` / `metadataVersion`, `agentState` / `agentStateVersion`,
 *   `todos` / `todosUpdatedAt` and `teamState` / `teamStateUpdatedAt` keep the
 *   newer version (absent watermark = 0); an equal version takes the snapshot,
 *   because it is the same server write and may repair an optimistic local
 *   projection. A strictly *older* version can never replace a newer one.
 * - `contentRevision` is max-monotonic and `readState` is merged.
 * - `updatedAt` / `lastUserMessageAt` / `activeAt` / `thinkingAt` are
 *   max-monotonic timestamps; `hasConversationContent` never reverts to
 *   false.
 * - Unversioned flat fields (`active`, `thinking`, `backgroundTaskCount`, the
 *   mode strings, …) are last-write-wins from the later *observation*:
 *   [fresh] when [freshIsLaterObservation], otherwise the cached row (an SSE
 *   or local write landed after this read started).
 * - The flat configuration pair (`model`, `modelReasoningEffort`, `effort`,
 *   `serviceTier`) follows a **strictly** newer metadata domain when that
 *   side carries a coherent pair, so a newer provider-qualified observation
 *   is never discarded and is never combined with another provider's effort.
 *
 * The result is always a complete row: fields the other side does not carry
 * are inherited, so a partial payload cannot erase unrelated state. Both
 * arguments must describe the same session id.
 */
fun mergeSessionDetail(cached: Session, fresh: Session, freshIsLaterObservation: Boolean): Session {
    val observation = if (freshIsLaterObservation) fresh else cached
    val newerMetadata = when {
        fresh.metadataVersion > cached.metadataVersion -> fresh
        cached.metadataVersion > fresh.metadataVersion -> cached
        else -> null
    }
    // A newer versioned metadata observation also carries the flat pair that
    // was written with it; use it only when it is internally coherent.
    val configuration = newerMetadata?.takeIf(::configurationAgreesWithMetadata) ?: observation
    val metadata = if (fresh.metadataVersion >= cached.metadataVersion) fresh else cached
    val agentState = if (fresh.agentStateVersion >= cached.agentStateVersion) fresh else cached
    val todos = if ((fresh.todosUpdatedAt ?: 0) >= (cached.todosUpdatedAt ?: 0)) fresh else cached
    val teamState = if ((fresh.teamStateUpdatedAt ?: 0) >= (cached.teamStateUpdatedAt ?: 0)) fresh else cached

    return observation.copy(
        hasConversationContent = cached.hasConversationContent || fresh.hasConversationContent,
        updatedAt = max(cached.updatedAt, fresh.updatedAt),
        lastUserMessageAt = max(cached.lastUserMessageAt ?: 0, fresh.lastUserMessageAt ?: 0).takeIf { it > 0 },
        activeAt = max(cached.activeAt, fresh.activeAt),
        thinkingAt = max(cached.thinkingAt, fresh.thinkingAt),
        metadata = metadata.metadata,
        metadataVersion = metadata.metadataVersion,
        agentState = agentState.agentState,
        agentStateVersion = agentState.agentStateVersion,
        todos = todos.todos,
        todosUpdatedAt = todos.todosUpdatedAt,
        teamState = teamState.teamState,
        teamStateUpdatedAt = teamState.teamStateUpdatedAt,
        contentRevision = listOfNotNull(cached.contentRevision, fresh.contentRevision).maxOrNull(),
        readState = SessionReadState.merge(cached.readState, fresh.readState),
        model = configuration.model,
        modelReasoningEffort = configuration.modelReasoningEffort,
        effort = configuration.effort,
        serviceTier = configuration.serviceTier,
    )
}

/**
 * Apply a validated [SessionPatch] onto a detail [Session]. Returns `null`
 * when nothing render-relevant changed (keep the prior object identity).
 * Field-by-field only — never wholesale-assign the versioned `{version,
 * value}` wrappers.
 *
 * Replicated exactly from the TS reference:
 * - flat fields (`active`, `thinking`, `activeAt`, `model`,
 *   `modelReasoningEffort`, `effort`, `serviceTier`, `permissionMode`,
 *   `collaborationMode`, `copilotAgentMode`, `backgroundTaskCount`) are
 *   last-write-wins when present; a present-`null` `model` /
 *   `modelReasoningEffort` / `effort` / `serviceTier` clears the field;
 * - `updatedAt` is max-monotonic (a rejected stale replay must not rewind it);
 * - versioned sub-patches apply only when strictly newer than the cached
 *   watermark (`todosUpdatedAt` / `teamStateUpdatedAt` treat absent as 0);
 * - **`activeTurnStartedAt` and `scratchlistUpdatedAt` are deliberately NOT
 *   applied** — the TS reference never assigns them (`scratchlistUpdatedAt`
 *   is a bare refetch trigger; `activeTurnStartedAt` only arrives with full
 *   session payloads). They still participate in the render-irrelevance
 *   check, matching `Object.entries` semantics.
 */
fun applySessionDetailPatch(session: Session, patch: SessionPatch): Session? {
    if (isRenderIrrelevantSessionPatch(session, patch)) {
        return null
    }
    var next = session
    var changed = false

    fun set(value: Session) {
        next = value
        changed = true
    }

    patch.active?.let { if (next.active != it) set(next.copy(active = it)) }
    patch.thinking?.let { if (next.thinking != it) set(next.copy(thinking = it)) }
    patch.activeAt?.let { if (next.activeAt != it) set(next.copy(activeAt = it)) }
    // Monotonic with hub applySessionPatch: a rejected stale
    // metadata/agentState replay must not rewind updatedAt.
    patch.lastUserMessageAt?.let {
        val at = max(next.lastUserMessageAt ?: 0, it)
        if (next.lastUserMessageAt != at) set(next.copy(lastUserMessageAt = at))
    }
    patch.contentRevision?.let { set(next.copy(contentRevision = max(next.contentRevision ?: 0, it))) }
    patch.readState?.let { set(next.copy(readState = SessionReadState.merge(next.readState, it))) }
    patch.updatedAt?.let {
        val nextUpdatedAt = max(next.updatedAt, it)
        if (next.updatedAt != nextUpdatedAt) set(next.copy(updatedAt = nextUpdatedAt))
    }
    val model = patch.model
    if (model is OptionalField.Present && next.model != model.value) {
        set(next.copy(model = model.value))
    }
    val modelReasoningEffort = patch.modelReasoningEffort
    if (modelReasoningEffort is OptionalField.Present && next.modelReasoningEffort != modelReasoningEffort.value) {
        set(next.copy(modelReasoningEffort = modelReasoningEffort.value))
    }
    val effort = patch.effort
    if (effort is OptionalField.Present && next.effort != effort.value) {
        set(next.copy(effort = effort.value))
    }
    val serviceTier = patch.serviceTier
    if (serviceTier is OptionalField.Present && next.serviceTier != serviceTier.value) {
        set(next.copy(serviceTier = serviceTier.value))
    }
    patch.permissionMode?.let { if (next.permissionMode != it) set(next.copy(permissionMode = it)) }
    patch.collaborationMode?.let { if (next.collaborationMode != it) set(next.copy(collaborationMode = it)) }
    patch.copilotAgentMode?.let { if (next.copilotAgentMode != it) set(next.copy(copilotAgentMode = it)) }
    patch.backgroundTaskCount?.let { if (next.backgroundTaskCount != it) set(next.copy(backgroundTaskCount = it)) }
    // Version gates: dual SSE can deliver duplicates out of order. Only mark
    // changed when a strictly newer version lands — otherwise keep the
    // previous object identity (no redundant render).
    patch.todos?.let {
        if (isNewerVersionedPatch(it.version, next.todosUpdatedAt ?: 0)) {
            set(next.copy(todos = it.value, todosUpdatedAt = it.version))
        }
    }
    patch.teamState?.let {
        if (isNewerVersionedPatch(it.version, next.teamStateUpdatedAt ?: 0)) {
            set(next.copy(teamState = it.value, teamStateUpdatedAt = it.version))
        }
    }
    patch.metadata?.let {
        if (isNewerVersionedPatch(it.version, next.metadataVersion)) {
            set(next.copy(metadata = it.value, metadataVersion = it.version))
        }
    }
    patch.agentState?.let {
        if (isNewerVersionedPatch(it.version, next.agentStateVersion)) {
            set(next.copy(agentState = it.value, agentStateVersion = it.version))
        }
    }
    return if (changed) next else null
}
