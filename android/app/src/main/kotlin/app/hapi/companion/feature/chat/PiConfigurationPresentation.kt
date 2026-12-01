package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel

/**
 * Delivery is blocked by an operation that can still change the runtime
 * (pending/unresolved), not by missing verification: the send path verifies
 * native state on demand and catalog browsing is independent.
 */
internal fun piDeliveryBlocked(state: PiConfigurationUiState): Boolean =
    state.pending || state.outcomeUnknown

internal fun piModelName(identity: PiSelectedModel, models: List<PiModelSummary>): String =
    models.firstOrNull { it.provider == identity.provider && it.modelId == identity.modelId }
        ?.name?.takeIf { it.isNotBlank() } ?: identity.modelId

/** Friendly label plus provider, for the Configure row when identity matters. */
internal fun piModelQualifiedLabel(identity: PiSelectedModel, models: List<PiModelSummary>): String =
    "${piModelName(identity, models)} · ${identity.provider}"

/**
 * Compact capsule label: brand and qualifier without version numerals —
 * "DeepSeek V4.1 Flash 1017" becomes "DeepSeek Flash". The first word is
 * always kept ("GPT-6.2 Sol" stays "GPT-6.2 Sol"), and a label another
 * catalog entry also produces gains the provider in parentheses. Only the
 * composer capsule is compacted; Configure and the accessibility description
 * keep the complete identity.
 */
internal fun piCompactModelLabel(identity: PiSelectedModel, models: List<PiModelSummary>): String {
    val fullName = piModelName(identity, models)
    val compact = fullName.trim().split(Regex("\\s+")).let { words ->
        if (words.isEmpty()) {
            fullName
        } else {
            buildList {
                words.forEachIndexed { index, word ->
                    val hasDigit = word.any { it.isDigit() }
                    if (index == 0 || !hasDigit) add(word)
                }
            }.take(3).joinToString(" ").ifBlank { fullName }
        }
    }
    val ambiguous = models.any { model ->
        (model.provider != identity.provider || model.modelId != identity.modelId) &&
            compactLabelOf(model.name ?: model.modelId) == compact
    }
    return if (ambiguous) "$compact (${identity.provider})" else compact
}

private fun compactLabelOf(rawName: String): String =
    rawName.trim().split(Regex("\\s+")).let { words ->
        if (words.isEmpty()) {
            rawName
        } else {
            buildList {
                words.forEachIndexed { index, word ->
                    val hasDigit = word.any { it.isDigit() }
                    if (index == 0 || !hasDigit) add(word)
                }
            }.take(3).joinToString(" ").ifBlank { rawName }
        }
    }

/**
 * A friendly name is ambiguous when the catalog contains another provider's
 * model with the same displayed label (or the same fallback identifier).
 */
internal fun piModelNameAmbiguous(identity: PiSelectedModel, models: List<PiModelSummary>): Boolean {
    val label = piModelName(identity, models)
    return models.count { model ->
        (model.name?.takeIf { it.isNotBlank() } ?: model.modelId) == label
    } > 1
}

/** Compact capsule, adding the provider only when the visible name is ambiguous. */
internal fun piCapsuleLabelFor(identity: PiSelectedModel, effort: String?, models: List<PiModelSummary>): String {
    val name = if (piModelNameAmbiguous(identity, models)) {
        "${piModelName(identity, models)} (${identity.provider})"
    } else {
        piModelName(identity, models)
    }
    return effort?.let { "$name · ${piEffortName(it)}" } ?: name
}

internal fun piEffortName(value: String): String = value.replaceFirstChar { it.titlecase() }

internal fun piCapsuleLabel(state: PiConfigurationUiState, verify: String = "Verify configuration", verifying: String = "Verifying…"): String {
    val parts = piCapsuleParts(state, verify, verifying)
    return parts.effort?.let { "${parts.model} · $it" } ?: parts.model
}

/** Split form for the two-tone capsule (model name + a compact effort chip). */
internal data class PiCapsuleParts(val model: String, val effort: String?)

internal fun piCapsuleParts(
    state: PiConfigurationUiState,
    verify: String = "Verify configuration",
    verifying: String = "Verifying…",
): PiCapsuleParts {
    if (state.outcomeUnknown) return PiCapsuleParts(verify, null)
    if (state.requiresReconciliation || state.actual?.model == null) {
        return PiCapsuleParts(if (state.pending) verifying else verify, null)
    }
    val actual = state.actual
    val capability = state.actualCapability
    val effort = if (capability is PiCapability.Reasoning &&
        actual.effort != null && actual.effort in capability.efforts
    ) {
        actual.effort
    } else {
        null
    }
    val identity = actual.model
    val name = piCompactModelLabel(identity, state.catalog)
    return PiCapsuleParts(name, effort?.let(::piEffortName))
}

internal fun searchPiModels(models: List<PiModelSummary>, query: String): List<PiModelSummary> {
    val needle = query.trim()
    return models.filter { model ->
        needle.isEmpty() || model.provider.contains(needle, ignoreCase = true) ||
            model.modelId.contains(needle, ignoreCase = true) ||
            "${model.provider}/${model.modelId}".contains(needle, ignoreCase = true) ||
            model.name?.contains(needle, ignoreCase = true) == true
    }.sortedWith(compareBy<PiModelSummary, String>(String.CASE_INSENSITIVE_ORDER) { it.provider }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name ?: it.modelId })
}
