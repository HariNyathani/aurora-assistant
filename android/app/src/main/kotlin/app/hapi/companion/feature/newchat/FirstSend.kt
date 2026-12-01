package app.hapi.companion.feature.newchat

import app.hapi.protocol.wire.PiSelectedModel
import kotlinx.serialization.Serializable

/**
 * Durable state of one local first-send attempt (Milestone 2B). Every stage is
 * persisted before the operation it describes, so process death can never
 * turn an ambiguous spawn or send into a silent retry.
 */
@Serializable
enum class FirstSendStage {
    /** Journal written, spawn not necessarily sent yet. */
    Preparing,

    /** The spawn may have reached the hub; never re-spawn automatically. */
    SpawnUnknown,

    /** The hub definitely refused the spawn (nothing was created). */
    SpawnFailed,

    /** A session exists; verification/upload/send has not completed. */
    Spawned,

    /** The effective pair could not be verified/applied; nothing was sent. */
    ConfigFailed,

    /** An attachment could not be uploaded; nothing was sent. */
    AttachmentsFailed,

    /** The message POST is about to be / is being transmitted. */
    Sending,

    /** The message POST may have been transmitted; never re-send automatically. */
    SendUnknown,

    /** The hub definitely rejected the message; nothing was accepted. */
    SendFailed,

    /** The hub accepted the message; the handoff is complete. */
    Delivered,
}

/**
 * One first-send attempt. It carries no authentication material — the hub is
 * identified by URL, the message by its stable local id.
 */
@Serializable
data class FirstSendRecord(
    val hubUrl: String,
    val localId: String,
    val machineId: String,
    val workspace: String,
    val agent: String,
    val model: PiSelectedModel,
    val effort: String?,
    val text: String,
    val attachments: List<LocalDraftAttachment>,
    val stage: FirstSendStage,
    val sessionId: String? = null,
    /** Bounded local reason; never an upstream body. */
    val reason: String? = null,
    val observedModel: PiSelectedModel? = null,
    val observedEffort: String? = null,
    val createdAt: Long = 0,
) {
    /** A session exists, so a retry continues instead of spawning again. */
    val hasSession: Boolean get() = !sessionId.isNullOrBlank()

    fun messageEquals(text: String, attachments: List<LocalDraftAttachment>): Boolean =
        this.text == text && this.attachments == attachments
}

/**
 * Per-hub durable first-send journal. Publication failure must be visible:
 * a caller may not start a spawn it cannot record.
 */
interface FirstSendStore {
    suspend fun load(hubUrl: String): FirstSendRecord?
    suspend fun save(record: FirstSendRecord): Boolean
    suspend fun clear(hubUrl: String)
}

/** Test/in-memory implementation. */
class InMemoryFirstSendStore : FirstSendStore {
    private val records = mutableMapOf<String, FirstSendRecord>()
    var failSave: Boolean = false

    override suspend fun load(hubUrl: String): FirstSendRecord? = records[hubUrl]

    override suspend fun save(record: FirstSendRecord): Boolean {
        if (failSave) return false
        records[record.hubUrl] = record
        return true
    }

    override suspend fun clear(hubUrl: String) {
        records.remove(hubUrl)
    }
}
