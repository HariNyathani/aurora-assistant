package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiSelectedModel

/**
 * A configuration mutation that was dispatched (or whose dispatch may have
 * happened) without a confirmed outcome. Persisted before dispatch so process
 * death cannot silently clear the uncertainty.
 *
 * Deliberately contains no authentication material — only the requested pair,
 * the last confirmed baseline and the operation stage.
 */
data class PiUnresolvedMutation(
    val stage: PiMutationStage,
    val requested: PiSelectedModel,
    val requestedEffort: String?,
    val baselineModel: PiSelectedModel?,
    val baselineEffort: String?,
    val recordedAtMs: Long,
)

/** Durable per-hub, per-session journal for unresolved Pi mutations. */
interface PiConfigurationRecoveryStore {
    suspend fun load(sessionId: String): PiUnresolvedMutation?
    suspend fun save(sessionId: String, record: PiUnresolvedMutation)
    suspend fun clear(sessionId: String)
}

/** Test/reference implementation; production uses the Preferences DataStore. */
class InMemoryPiConfigurationRecoveryStore : PiConfigurationRecoveryStore {
    private val records = mutableMapOf<String, PiUnresolvedMutation>()

    override suspend fun load(sessionId: String): PiUnresolvedMutation? = records[sessionId]

    override suspend fun save(sessionId: String, record: PiUnresolvedMutation) {
        records[sessionId] = record
    }

    override suspend fun clear(sessionId: String) {
        records.remove(sessionId)
    }
}
