package app.hapi.companion.feature.newchat

import app.hapi.protocol.wire.PiSelectedModel
import kotlinx.serialization.Serializable

/**
 * A picked file kept as a local reference until a session exists. The URI is
 * persisted with a read grant; Milestone 2B resolves its bytes at first send.
 * No upload happens for a draft that has no session.
 */
@Serializable
data class LocalDraftAttachment(
    val id: String,
    val uri: String,
    val filename: String,
    val mimeType: String,
    val sizeBytes: Long,
)

/**
 * The one local New Chat draft for a hub. Nothing here creates a HAPI session:
 * [hubUrl] is the intended hub, [machineId] the saved runner, [workspace] the
 * launch directory and [model]/[effort] the local (unapplied) Pi selection.
 */
@Serializable
data class LocalChatDraft(
    val hubUrl: String,
    val text: String = "",
    val attachments: List<LocalDraftAttachment> = emptyList(),
    val model: PiSelectedModel? = null,
    val effort: String? = null,
    val machineId: String? = null,
    val workspace: String? = null,
    val agent: String = DEFAULT_AGENT,
) {
    /** True when there is nothing worth restoring for the user. */
    val isEmpty: Boolean get() = text.isBlank() && attachments.isEmpty()

    companion object {
        const val DEFAULT_AGENT = "pi"
    }
}

/** Durable, per-hub local drafts. Never a transcript or a delivery outbox. */
interface LocalChatDraftStore {
    suspend fun load(hubUrl: String): LocalChatDraft?

    /** @return whether the draft was durably published (R12). */
    suspend fun save(draft: LocalChatDraft): Boolean
    suspend fun clear(hubUrl: String)
}

/** Test/in-memory implementation. */
class InMemoryLocalChatDraftStore : LocalChatDraftStore {
    private val records = mutableMapOf<String, LocalChatDraft>()

    override suspend fun load(hubUrl: String): LocalChatDraft? = records[hubUrl]

    override suspend fun save(draft: LocalChatDraft): Boolean {
        records[draft.hubUrl] = draft
        return true
    }

    override suspend fun clear(hubUrl: String) {
        records.remove(hubUrl)
    }
}
