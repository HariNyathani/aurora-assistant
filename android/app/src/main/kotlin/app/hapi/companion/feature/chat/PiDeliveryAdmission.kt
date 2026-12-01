package app.hapi.companion.feature.chat

import java.util.concurrent.ConcurrentHashMap

/** Result of asking the shared admission authority for a delivery permit. */
sealed interface PiAdmissionDecision {
    data class Admitted(val permit: PiDeliveryPermit) : PiAdmissionDecision
    data object ConfigurationPending : PiAdmissionDecision
    data object Unresolved : PiAdmissionDecision
}

/** Held across the native verification + message POST; release in `finally`. */
class PiDeliveryPermit internal constructor(private val gate: PiSessionGate) {
    fun release() = gate.endDelivery()
}

/**
 * Process-wide, per-hub/per-session delivery admission shared by chat holders
 * and app-owned notification workers. It is a local coordination authority,
 * not a server lock: another device or server-owned scheduled work is outside
 * its control.
 *
 * The durable F1 recovery journal is the source of unresolved mutations when
 * no ViewModel holder is alive. The in-memory gate remains authoritative for a
 * configuration operation currently in flight in this process.
 */
class PiDeliveryAdmission(
    private val recoveryStoreForHub: (String) -> PiConfigurationRecoveryStore,
) {
    private val gates = ConcurrentHashMap<String, PiSessionGate>()
    private val unresolved = ConcurrentHashMap<String, PiUnresolvedMutation>()

    private fun key(hubUrl: String, sessionId: String): String = "$hubUrl\u0000$sessionId"

    fun recoveryStore(hubUrl: String): PiConfigurationRecoveryStore = recoveryStoreForHub(hubUrl)

    internal fun gate(hubUrl: String, sessionId: String): PiSessionGate =
        gates.getOrPut(key(hubUrl, sessionId)) { PiSessionGate() }

    /** True when a local configuration operation currently excludes delivery. */
    fun canAttemptDelivery(hubUrl: String, sessionId: String): Boolean {
        val state = gate(hubUrl, sessionId).state.value
        return !state.configuring && !state.unknown
    }

    /** Loads the F1 durable journal; a record always makes the gate unresolved. */
    suspend fun loadUnresolved(hubUrl: String, sessionId: String): PiUnresolvedMutation? {
        val loaded = try {
            recoveryStoreForHub(hubUrl).load(sessionId)
        } catch (_: Exception) {
            // Unreadable recovery state is unresolved, never "nothing pending".
            gate(hubUrl, sessionId).markUnknown()
            return UNREADABLE
        }
        val k = key(hubUrl, sessionId)
        if (loaded == null) {
            unresolved.remove(k)
        } else {
            unresolved[k] = loaded
            gate(hubUrl, sessionId).markUnknown()
        }
        return loaded
    }

    fun currentUnresolved(hubUrl: String, sessionId: String): PiUnresolvedMutation? =
        unresolved[key(hubUrl, sessionId)]

    fun recordUnresolved(hubUrl: String, sessionId: String, record: PiUnresolvedMutation) {
        unresolved[key(hubUrl, sessionId)] = record
        gate(hubUrl, sessionId).markUnknown()
    }

    fun clearUnresolved(hubUrl: String, sessionId: String) {
        unresolved.remove(key(hubUrl, sessionId))
    }

    fun markVerified(hubUrl: String, sessionId: String) {
        gate(hubUrl, sessionId).markVerified()
    }

    fun invalidate(hubUrl: String, sessionId: String) {
        gate(hubUrl, sessionId).invalidate()
    }

    /**
     * Chat delivery: requires no pending/unresolved operation, but does not
     * require a prior verification — the holder verifies native state under
     * this permit before POSTing the message.
     */
    suspend fun tryAcquireChatDelivery(hubUrl: String, sessionId: String): PiDeliveryPermit? =
        acquire(hubUrl, sessionId, requireVerified = false)

    /**
     * Notification delivery: same exclusion; no native verification is
     * attempted because the worker has no ViewModel/readiness loop. A fresh
     * process with no journal and no local configuration in flight is
     * admissible.
     */
    suspend fun tryAcquireWorkerDelivery(hubUrl: String, sessionId: String): PiAdmissionDecision {
        if (loadUnresolved(hubUrl, sessionId) != null) return PiAdmissionDecision.Unresolved
        return when (val permit = acquire(hubUrl, sessionId, requireVerified = false)) {
            null -> PiAdmissionDecision.ConfigurationPending
            else -> PiAdmissionDecision.Admitted(permit)
        }
    }

    private suspend fun acquire(hubUrl: String, sessionId: String, requireVerified: Boolean): PiDeliveryPermit? {
        if (loadUnresolved(hubUrl, sessionId) != null) return null
        val gate = gate(hubUrl, sessionId)
        return if (gate.beginDelivery(requireVerified, allowUnverified = true)) {
            PiDeliveryPermit(gate)
        } else {
            null
        }
    }

    companion object {
        private val UNREADABLE = PiUnresolvedMutation(
            stage = PiMutationStage.None,
            requested = app.hapi.protocol.wire.PiSelectedModel("", ""),
            requestedEffort = null,
            baselineModel = null,
            baselineEffort = null,
            recordedAtMs = 0,
        )

        /** Process-local test/reference admission with in-memory journals. */
        fun inMemory(): PiDeliveryAdmission {
            val stores = ConcurrentHashMap<String, PiConfigurationRecoveryStore>()
            return PiDeliveryAdmission { hubUrl ->
                stores.getOrPut(hubUrl) { InMemoryPiConfigurationRecoveryStore() }
            }
        }
    }
}
