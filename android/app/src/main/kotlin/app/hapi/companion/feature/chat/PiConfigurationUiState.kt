package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel

data class PiConfigurationDraft(
    val baseline: PiConfigurationActual,
    val model: PiSelectedModel,
    val effort: String?,
)

data class PiConfigurationUiState(
    val actual: PiConfigurationActual? = null,
    val draft: PiConfigurationDraft? = null,
    val catalog: List<PiModelSummary> = emptyList(),
    val catalogLoading: Boolean = false,
    val catalogFailure: PiConfigurationFailure? = null,
    val pending: Boolean = false,
    val stale: Boolean = false,
    val result: PiConfigurationResult? = null,
    val outcomeUnknown: Boolean = false,
    val requiresReconciliation: Boolean = true,
) {
    /** Draft capability, or null while the catalog has no matching entry. */
    val draftCapability: PiCapability?
        get() = capabilityFor(catalog, draft?.model)

    val supportedEfforts: List<String>
        get() = (draftCapability as? PiCapability.Reasoning)?.efforts.orEmpty()

    /** Current effective model capability, or null while the catalog lacks it. */
    val actualCapability: PiCapability?
        get() = capabilityFor(catalog, actual?.model)

    /** True when the draft is exactly the effective pair and nothing would mutate. */
    val draftIsEffective: Boolean
        get() {
            val draft = draft ?: return false
            val actual = actual ?: return false
            if (draft.model != actual.model) return false
            return when (val capability = capabilityFor(catalog, draft.model) ?: return false) {
                // Residual effort is irrelevant for a known non-reasoning or
                // unknown-capability model; only the model identity matters.
                PiCapability.NonReasoning, PiCapability.Unknown -> true
                is PiCapability.Reasoning -> draft.effort == actual.effort &&
                    draft.effort != null && draft.effort in capability.efforts
            }
        }
}
