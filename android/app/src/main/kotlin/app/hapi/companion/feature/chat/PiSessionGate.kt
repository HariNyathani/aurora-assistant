package app.hapi.companion.feature.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PiGateState(val configuring: Boolean = false, val unknown: Boolean = false, val verified: Boolean = false)

/** Shared among holders of the same per-hub store and session; not a server lock. */
internal class PiSessionGate {
    private var deliveries = 0
    private val mutableState = MutableStateFlow(PiGateState())
    val state: StateFlow<PiGateState> = mutableState.asStateFlow()

    @Synchronized fun beginDelivery(requireVerified: Boolean, allowUnverified: Boolean = false): Boolean {
        // Pi delivery (requireVerified or the chat/worker allowUnverified path)
        // is serialized with configuration; known non-Pi delivery preserves
        // its existing concurrency.
        val excludeConfiguration = requireVerified || allowUnverified
        if (excludeConfiguration) {
            if (deliveries != 0 || mutableState.value.configuring || mutableState.value.unknown) return false
        }
        if (requireVerified && !allowUnverified && !mutableState.value.verified) return false
        deliveries++
        return true
    }
    @Synchronized fun endDelivery() { check(deliveries > 0); deliveries-- }
    @Synchronized fun beginConfiguration(reconcile: Boolean, requireVerified: Boolean): Boolean {
        if ((requireVerified && deliveries != 0) || mutableState.value.configuring ||
            (!reconcile && (mutableState.value.unknown || (requireVerified && !mutableState.value.verified)))) return false
        mutableState.value = mutableState.value.copy(configuring = true)
        return true
    }
    /** Recovery/init discovered a durable unresolved mutation. */
    @Synchronized fun markUnknown() {
        mutableState.value = mutableState.value.copy(unknown = true, verified = false)
    }
    /** Native runtime verification succeeded. */
    @Synchronized fun markVerified() {
        mutableState.value = mutableState.value.copy(unknown = false, verified = true)
    }
    /** A resumed/recreated runtime invalidates the previous verification. */
    @Synchronized fun invalidate() {
        mutableState.value = mutableState.value.copy(verified = false)
    }
    @Synchronized fun finishConfiguration(unknown: Boolean, reconciled: Boolean = false) {
        val verified = !unknown && (reconciled || mutableState.value.verified)
        mutableState.value = PiGateState(configuring = false, unknown = unknown, verified = verified)
    }
}
