package app.hapi.protocol.wire

import kotlinx.serialization.Serializable

/** Provider and model identity reported by the Pi runtime. */
@Serializable
data class PiSelectedModel(val provider: String, val modelId: String)

/** Pi catalog entry. Missing capability metadata means unknown, not unsupported. */
@Serializable
data class PiModelSummary(
    val provider: String,
    val modelId: String,
    val name: String? = null,
    val contextWindow: Long? = null,
    val reasoning: Boolean? = null,
    val thinkingLevelMap: Map<String, String?>? = null,
)

/** Authoritative native `get_state` snapshot for one active Pi session. */
@Serializable
data class PiStateResponse(
    val success: Boolean,
    val model: PiSelectedModel? = null,
    val thinkingLevel: String? = null,
    val isStreaming: Boolean? = null,
    val error: String? = null,
)

@Serializable
data class PiModelsResponse(
    val success: Boolean,
    val availableModels: List<PiModelSummary>? = null,
    val currentModelId: String? = null,
    /** Provider of the authoritative current model, when the probe reports it. */
    val currentProvider: String? = null,
    val error: String? = null,
)
