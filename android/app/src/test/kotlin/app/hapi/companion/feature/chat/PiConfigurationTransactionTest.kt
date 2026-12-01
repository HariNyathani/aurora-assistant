package app.hapi.companion.feature.chat

import app.hapi.data.api.ApiError
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class PiConfigurationTransactionTest {
    private val old = PiSelectedModel("a", "old")
    private val target = PiSelectedModel("b", "new")
    private val models = listOf(
        PiModelSummary("a", "old", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
        PiModelSummary("b", "new", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high", "medium" to "medium")),
        PiModelSummary("b", "plain", reasoning = false),
        PiModelSummary("b", "mystery", reasoning = true, thinkingLevelMap = mapOf("off" to null, "high" to null)),
    )
    private val plain = PiSelectedModel("b", "plain")
    private val mystery = PiSelectedModel("b", "mystery")

    private inner class Gateway : PiConfigurationGateway {
        /** Hub projection; intentionally left stale after mutations. */
        var hub = PiConfigurationActual(old, "off", active = true, thinking = false)

        /** Pi's authoritative state. */
        var effective = hub
        val operations = mutableListOf<String>()
        var effectiveReads = 0
        var failEffectiveAt: Set<Int> = emptySet()
        var failModel: Exception? = null
        var failEffort: Exception? = null
        var setModelLeavesEffort = false
        var clampEffortTo: String? = null
        var modelProviderAfter: String? = null
        var foreignModelAfterEffort: PiSelectedModel? = null
        var lateModel: PiSelectedModel? = null

        override suspend fun readActual(): PiConfigurationActual = hub

        override suspend fun readEffective(): PiConfigurationActual {
            effectiveReads += 1
            if (effectiveReads in failEffectiveAt) error("native state offline")
            return effective
        }

        override suspend fun readCatalog(): List<PiModelSummary> = models

        override suspend fun setModel(model: PiSelectedModel) {
            operations += "model"
            failModel?.let {
                // The request may complete after the caller gives up.
                lateModel?.let { late -> effective = effective.copy(model = late, effort = "off") }
                throw it
            }
            val provider = modelProviderAfter ?: model.provider
            effective = effective.copy(
                model = PiSelectedModel(provider, model.modelId),
                effort = if (setModelLeavesEffort) effective.effort else "off",
            )
        }

        override suspend fun setEffort(effort: String) {
            operations += "effort"
            failEffort?.let { throw it }
            val model = foreignModelAfterEffort ?: effective.model
            effective = effective.copy(model = model, effort = clampEffortTo ?: effort)
        }
    }

    private class Journal : PiConfigurationJournal {
        val records = mutableListOf<PiMutationIntent>()
        var recordCount = 0
        var clears = 0
        var failRecord = false
        var failClear = false

        override suspend fun record(intent: PiMutationIntent) {
            if (failRecord) error("journal unavailable")
            recordCount += 1
            records += intent
        }

        override suspend fun clear() {
            clears += 1
            if (failClear) error("journal unavailable")
            records.clear()
        }
    }

    @Test fun `model and effort are sequential and verified against native state`() = runBlocking {
        val api = Gateway()
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(listOf("model", "effort"), api.operations)
        assertEquals(target, result.actual.model)
        assertEquals("high", result.actual.effort)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `model change re-applies the requested effort even when the old cache equals it`() = runBlocking {
        val api = Gateway().apply {
            hub = hub.copy(effort = "high")
            effective = hub
        }
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(listOf("model", "effort"), api.operations)
        assertEquals("high", result.actual.effort)
    }

    @Test fun `model-only change reports the native default instead of the old cached effort`() = runBlocking {
        val api = Gateway().apply {
            hub = hub.copy(effort = "high")
            effective = hub
        }
        val result = PiConfigurationTransaction(api).apply(api.hub, plain, null)
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(listOf("model"), api.operations)
        assertEquals("off", result.actual.effort)
    }

    @Test fun `known non-reasoning model accepts null effort and rejects a level`() = runBlocking {
        val api = Gateway()
        val applied = PiConfigurationTransaction(api).apply(api.hub, plain, null)
        assertIs<PiConfigurationResult.Applied>(applied)
        assertEquals(listOf("model"), api.operations)

        val other = Gateway()
        val rejected = PiConfigurationTransaction(other).apply(other.hub, plain, "high")
        assertIs<PiConfigurationResult.Rejected>(rejected)
        assertEquals(emptyList(), other.operations)
    }

    @Test fun `unknown reasoning capability accepts a model-only change but refuses effort`() = runBlocking {
        val api = Gateway()
        val applied = PiConfigurationTransaction(api).apply(api.hub, mystery, null)
        assertIs<PiConfigurationResult.Applied>(applied)
        assertEquals(listOf("model"), api.operations)
        assertEquals("off", applied.actual.effort)

        val other = Gateway()
        val rejected = PiConfigurationTransaction(other).apply(other.hub, mystery, "high")
        assertIs<PiConfigurationResult.Rejected>(rejected)
        assertEquals(emptyList(), other.operations)
    }

    @Test fun `reasoning model validates the requested level against the catalog`() = runBlocking {
        val api = Gateway()
        val rejected = PiConfigurationTransaction(api).apply(api.hub, target, "minimal")
        assertIs<PiConfigurationResult.Rejected>(rejected)
        assertEquals(emptyList(), api.operations)

        val supported = Gateway()
        assertIs<PiConfigurationResult.Applied>(PiConfigurationTransaction(supported).apply(supported.hub, target, "high"))
        Unit
    }

    @Test fun `native clamp is a confirmed partial result with the effective effort`() = runBlocking {
        val api = Gateway().apply { clampEffortTo = "medium" }
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals("medium", result.actual.effort)
        assertEquals(listOf("model", "effort"), api.operations)
    }

    @Test fun `natively coerced provider is reported as partial not the requested pair`() = runBlocking {
        val api = Gateway().apply { modelProviderAfter = "different-provider" }
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals(PiSelectedModel("different-provider", "new"), result.actual.model)
    }

    @Test fun `unreadable native state before mutation blocks without dispatching`() = runBlocking {
        val api = Gateway().apply { failEffectiveAt = setOf(1) }
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(emptyList(), api.operations)
        assertEquals(api.hub, result.observed)
    }

    @Test fun `unreadable native state after mutation is unknown and keeps the journal`() = runBlocking {
        val api = Gateway().apply { failEffectiveAt = setOf(2) }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(PiMutationStage.Model, result.stage)
        assertEquals(listOf("model"), api.operations)
        assertEquals(1, journal.records.size)
        assertEquals(0, journal.clears)
    }

    @Test fun `lost acknowledgement with a readable old pair is unknown not partial`() = runBlocking {
        val api = Gateway().apply { failModel = IOException("connection lost") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(api.hub, result.observed)
        assertEquals(PiMutationStage.Model, result.stage)
        assertEquals(listOf("model"), api.operations)
        assertEquals(1, journal.records.size)
        assertEquals(0, journal.clears)
    }

    @Test fun `late mutation completion after timeout cannot turn the result into applied`() = runBlocking {
        val api = Gateway().apply {
            failModel = IOException("timeout")
            lateModel = target
        }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        // The fake completed the native mutation after the call returned.
        assertEquals(target, api.effective.model)
        assertEquals(PiMutationStage.Model, result.stage)
        assertEquals(1, journal.records.size)
        assertEquals(0, journal.clears)
    }

    @Test fun `unknown effort after an acknowledged model change keeps the model observed`() = runBlocking {
        val api = Gateway().apply { failEffort = IOException("timeout") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(PiMutationStage.Effort, result.stage)
        assertEquals(target, result.observed?.model)
        assertEquals("off", result.observed?.effort)
        assertEquals(listOf("model", "effort"), api.operations)
        // The model stage was settled; only the unexplained effort intent remains.
        assertEquals(1, journal.records.size)
        assertEquals(PiMutationStage.Effort, journal.records.single().stage)
        assertEquals(1, journal.clears)
    }

    @Test fun `definitive pre-dispatch model rejection clears the journal`() = runBlocking {
        val api = Gateway().apply { failModel = ApiError(400, body = """{"error":"invalid"}""") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(1, journal.recordCount)
        assertEquals(1, journal.clears)
    }

    @Test fun `coded inactive-session 409 is a definitive pre-dispatch rejection`() = runBlocking {
        val api = Gateway().apply {
            failModel = ApiError(409, code = "session_inactive", body = """{"error":"Session is inactive","code":"session_inactive"}""")
        }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(1, journal.recordCount)
        assertEquals(1, journal.clears)
    }

    @Test fun `uncoded 409 remains an unknown mutation outcome`() = runBlocking {
        val api = Gateway().apply { failModel = ApiError(409, body = """{"error":"apply failed"}""") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(1, journal.records.size)
        assertEquals(0, journal.clears)
    }

    @Test fun `definitive effort rejection after a confirmed model is partial`() = runBlocking {
        val api = Gateway().apply { failEffort = ApiError(404, body = """{"error":"gone"}""") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals(target, result.actual.model)
        assertEquals("off", result.actual.effort)
        assertEquals(2, journal.clears)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `effort-only change confirms the native model and effort`() = runBlocking {
        val api = Gateway().apply {
            hub = hub.copy(model = target)
            effective = hub
        }
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(listOf("effort"), api.operations)
        assertEquals(target, result.actual.model)
        assertEquals("high", result.actual.effort)
    }

    @Test fun `no-change Done reads native state but never mutates`() = runBlocking {
        val api = Gateway().apply {
            hub = hub.copy(effort = "high")
            effective = hub
        }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, old, "high")
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(emptyList(), api.operations)
        assertEquals(1, api.effectiveReads)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `old cached effort is not trusted after a model reset`() = runBlocking {
        val api = Gateway().apply {
            hub = hub.copy(effort = "high")
            effective = hub
            setModelLeavesEffort = false
        }
        // Native post-model state is off; the transaction must issue effort.
        val result = PiConfigurationTransaction(api).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Applied>(result)
        assertEquals(listOf("model", "effort"), api.operations)
    }

    @Test fun `journalled intent never includes credentials`() = runBlocking {
        val api = Gateway().apply { failModel = IOException("timeout") }
        val journal = Journal()
        PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        val intent = journal.records.single()
        assertEquals(PiMutationStage.Model, intent.stage)
        assertEquals(target, intent.model)
        assertEquals("high", intent.effort)
    }

    @Test fun `parent cancellation propagates and retains the unresolved intent`() = runBlocking {
        val api = Gateway().apply { failModel = CancellationException("holder cancelled") }
        val journal = Journal()
        assertFailsWith<CancellationException> {
            PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        }
        assertEquals(1, journal.records.size)
        assertEquals(0, journal.clears)
    }

    @Test fun `journal failure before dispatch prevents the mutation`() = runBlocking {
        val api = Gateway()
        val journal = Journal().apply { failRecord = true }
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(emptyList(), api.operations)
    }

    @Test fun `active generation prevents mutation`() = runBlocking {
        val api = Gateway().apply { hub = hub.copy(thinking = true); effective = hub }
        assertIs<PiConfigurationResult.Rejected>(PiConfigurationTransaction(api).apply(api.hub, target, "high"))
        assertEquals(emptyList(), api.operations)
    }

    @Test fun `stale baseline is rejected before dispatch`() = runBlocking {
        val api = Gateway()
        val baseline = api.hub
        api.hub = api.hub.copy(effort = "high")
        api.effective = api.hub
        assertIs<PiConfigurationResult.Rejected>(PiConfigurationTransaction(api).apply(baseline, target, "high"))
        assertEquals(emptyList(), api.operations)
    }

    @Test fun `auth failure on a transmitted write stays unknown and never exposes the body`() = runBlocking {
        val sentinel = "Bearer sk-live-TOPSECRET"
        val api = Gateway().apply { failModel = ApiError(401, body = """{"error":"$sentinel"}""") }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        // The write was transmitted once after a proactive refresh; an auth
        // status could have been produced after a proxy already forwarded it.
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(PiConfigurationFailure.Authentication, result.failure)
        assertTrue(!result.reason.contains(sentinel))
        assertEquals(1, journal.records.size)
        assertEquals(PiMutationStage.Model, journal.records.single().stage)
    }

    @Test fun `missing pre-transmission auth is a definite rejection`() = runBlocking {
        val api = Gateway().apply { failModel = app.hapi.data.api.MutationAuthUnavailableException() }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(PiConfigurationFailure.Authentication, result.failure)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `session busy is a definite pre-dispatch rejection`() = runBlocking {
        val api = Gateway().apply {
            failModel = ApiError(409, code = "session_busy", body = """{"error":"busy","code":"session_busy"}""")
        }
        val journal = Journal()
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(PiConfigurationFailure.ActiveInference, result.failure)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `foreign model at the requested effort is partial not applied`() = runBlocking {
        val api = Gateway().apply {
            hub = PiConfigurationActual(target, "off", active = true, thinking = false)
            effective = hub
            foreignModelAfterEffort = PiSelectedModel("c", "new")
        }
        val journal = Journal()
        // Model already matches, so only the effort leg runs; a second client
        // switches provider/model for the same bare id before the readback.
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals(PiSelectedModel("c", "new"), result.actual.model)
        assertEquals("high", result.actual.effort)
        assertEquals(PiConfigurationFailure.StaleConfiguration, result.failure)
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `effort refused at the gate settles the model stage without an intent`() = runBlocking {
        val api = Gateway()
        val journal = Journal()
        val result = PiConfigurationTransaction(
            api,
            journal,
            mutationGate = { stage -> stage != PiMutationStage.Effort },
        ).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals(listOf("model"), api.operations)
        assertEquals(target, result.actual.model)
        assertEquals("off", result.actual.effort)
        // A confirmed model change with an undispatched effort must not leave a
        // model-stage journal record that blocks delivery (R23).
        assertTrue(journal.records.isEmpty())
    }

    @Test fun `durable clear failure keeps a confirmed pair unresolved`() = runBlocking {
        val api = Gateway()
        val journal = Journal().apply { failClear = true }
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(result)
        assertEquals(PiConfigurationFailure.StorageUnavailable, result.failure)
        assertEquals(PiMutationStage.Model, result.stage)
        assertEquals(1, journal.records.size)
        // The effort leg was never dispatched: the model stage is confirmed but
        // its durable record could not be dropped.
        assertEquals(listOf("model"), api.operations)
    }

    @Test fun `html path and long bodies are absent from bounded partial errors`() = runBlocking {
        val sentinel = "AKIA-SENTINEL <html> /home/demo/private/key " + "z".repeat(30_000)
        val api = Gateway().apply {
            failEffort = ApiError(400, body = "{\"error\":\"$sentinel\"}")
        }
        val result = PiConfigurationTransaction(api, Journal()).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Partial>(result)
        assertEquals(PiConfigurationFailure.DefinitiveRejection, result.failure)
        assertTrue(result.reason.length < 120)
        assertTrue(!result.reason.contains("AKIA"))
        assertTrue(!result.reason.contains("<html>"))
        assertTrue(!result.reason.contains("/home/demo"))
    }

    @Test fun `backend and connection failures retain only safe recovery categories`() = runBlocking {
        val backend = Gateway().apply {
            failModel = ApiError(503, body = """{"error":"<html>token sk-live-X /private/path</html>"}""")
        }
        val unknown = PiConfigurationTransaction(backend, Journal()).apply(backend.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(unknown)
        assertEquals(PiConfigurationFailure.BackendIncompatibility, unknown.failure)
        assertTrue(!unknown.reason.contains("sk-live"))
        assertTrue(!unknown.reason.contains("<html>"))

        val offline = Gateway().apply { failModel = IOException("connect failed /home/demo/secret") }
        val connection = PiConfigurationTransaction(offline, Journal()).apply(offline.hub, target, "high")
        assertIs<PiConfigurationResult.Unknown>(connection)
        assertEquals(PiConfigurationFailure.Connection, connection.failure)
        assertTrue(!connection.reason.contains("/home/demo"))
    }

    @Test fun `storage failure before dispatch is a safe definitive rejection`() = runBlocking {
        val api = Gateway()
        val journal = Journal().apply { failRecord = true }
        val result = PiConfigurationTransaction(api, journal).apply(api.hub, target, "high")
        assertIs<PiConfigurationResult.Rejected>(result)
        assertEquals(PiConfigurationFailure.StorageUnavailable, result.failure)
        assertEquals(emptyList(), api.operations)
    }
}
