package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel

/**
 * One capability interpretation shared by the picker, transaction, recovery
 * and composer presentation.
 *
 * The catalog distinguishes three genuinely different states. A missing value
 * is never evidence of "unsupported":
 *  - explicit `reasoning = false` → known non-reasoning;
 *  - a map with at least one non-null provider mapping → configurable, with
 *    exactly those keys as selectable levels;
 *  - missing/empty/all-null metadata → unknown/incomplete, not "off".
 */
sealed interface PiCapability {
    /** The model is known not to reason; residual effort metadata is irrelevant. */
    data object NonReasoning : PiCapability

    /** Configurable reasoning with the catalog's supported levels, canonical order. */
    data class Reasoning(val efforts: List<String>) : PiCapability

    /** Capability metadata is absent or incomplete; never fabricate levels. */
    data object Unknown : PiCapability
}

/** Pi's native order; catalog-only future levels append after it alphabetically. */
private val PI_LEVEL_ORDER = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")

fun PiModelSummary.piCapability(): PiCapability {
    if (reasoning == false) return PiCapability.NonReasoning
    val supported = thinkingLevelMap
        ?.filterValues { it != null }
        ?.keys
        ?.toSet()
        .orEmpty()
    if (supported.isEmpty()) return PiCapability.Unknown
    val ordered = PI_LEVEL_ORDER.filter { it in supported } +
        supported.filterNot { it in PI_LEVEL_ORDER }.sorted()
    return PiCapability.Reasoning(ordered)
}

/** Null is the only draft value for non-reasoning/unknown models. */
fun PiCapability.acceptsEffort(effort: String?): Boolean = when (this) {
    PiCapability.NonReasoning, PiCapability.Unknown -> effort == null
    is PiCapability.Reasoning -> effort != null && effort in efforts
}

fun PiCapability.normalizeEffort(effort: String?): String? = when (this) {
    PiCapability.NonReasoning, PiCapability.Unknown -> null
    is PiCapability.Reasoning -> effort?.takeIf { it in efforts }
}

/** Capability for a provider-qualified identity; null when the catalog has no entry. */
fun capabilityFor(models: List<PiModelSummary>, identity: PiSelectedModel?): PiCapability? {
    if (identity == null) return null
    return models.firstOrNull { it.provider == identity.provider && it.modelId == identity.modelId }?.piCapability()
}
