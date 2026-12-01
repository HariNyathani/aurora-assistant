package app.hapi.companion.feature.chat

import app.hapi.data.api.ChatSessionApi
import app.hapi.data.store.SessionDetailStore
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Bound to one hub's API/store and one immutable session id. */
internal class SessionPiConfigurationGateway(
    private val sessionId: String,
    private val api: ChatSessionApi,
    private val store: SessionDetailStore,
    private val timeoutMillis: Long = 15_000,
    /**
     * Read-only machine catalog (`GET /api/machines/:id/pi-models`) used as a
     * browsing fallback when the session-scoped catalog is unavailable — an
     * inactive session's native runtime is gone, so the session RPC cannot
     * answer. The machine probe spawns nothing and performs no inference.
     */
    private val machineCatalog: (suspend (String) -> List<PiModelSummary>)? = null,
    /** Resolves the machine to probe: the session's machine, else the active one. */
    private val machineId: suspend () -> String? = { null },
) : PiConfigurationGateway {
    // Only this operation's timeout becomes an ambiguous I/O failure; a parent
    // timeout/cancellation must propagate so the holder records an unknown outcome.
    private data class Value<T>(val value: T)
    private suspend fun <T> bounded(block: suspend () -> T): T =
        (withTimeoutOrNull(timeoutMillis) { Value(block()) }
            ?: throw IOException("Configuration request timed out; outcome may be unknown")).value

    override suspend fun readActual(): PiConfigurationActual = bounded {
        val detail = store.loadSessionDetail(sessionId)
        check(detail.id == sessionId && detail.metadata?.flavor == "pi") { "Pi session is unavailable" }
        val selected = detail.metadata?.piSelectedModel
        check(selected == null || detail.model == null || selected.modelId == detail.model) {
            "Pi model identity is not yet consistent"
        }
        PiConfigurationActual(selected, detail.effort, detail.active, detail.thinking)
    }

    /**
     * Native `get_state`, not the Hub cache. Returns the effective pair only:
     * a missing provider/model/effort is a confirmation failure, never a
     * default substituted by this client.
     */
    override suspend fun readEffective(): PiConfigurationActual = bounded {
        val state = api.getSessionPiState(sessionId)
        check(state.success) { state.error ?: "Pi state is unavailable" }
        val model = state.model
        check(model != null && model.provider.isNotBlank() && model.modelId.isNotBlank()) {
            "Pi did not report a provider-qualified model"
        }
        val effort = state.thinkingLevel
        check(!effort.isNullOrBlank()) { "Pi did not report an effective effort" }
        PiConfigurationActual(
            model = model,
            effort = effort,
            active = true,
            thinking = state.isStreaming == true,
        )
    }

    override suspend fun readCatalog(): List<PiModelSummary> = bounded {
        val sessionCatalog = try {
            val result = api.getSessionPiModels(sessionId)
            check(result.success) { result.error ?: "Pi catalog unavailable" }
            result.availableModels ?: error(result.error ?: "Pi catalog unavailable")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        sessionCatalog ?: machineCatalogFallback()
            ?: error("Pi catalog unavailable")
    }

    /**
     * The machine catalog is a browsing/capability source only: applying a
     * configuration still requires the live native runtime, which the
     * transaction verifies before mutating. An empty or failed fallback is
     * discarded so the original session-catalog error surfaces.
     */
    private suspend fun machineCatalogFallback(): List<PiModelSummary>? {
        val catalog = machineCatalog ?: return null
        val id = try {
            machineId()
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            catalog(id).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun setModel(model: PiSelectedModel) = bounded {
        api.setModel(sessionId, model.provider, model.modelId)
    }

    override suspend fun setEffort(effort: String) = bounded {
        api.setEffort(sessionId, effort)
    }
}
