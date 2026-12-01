package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PiConfigurationUiStateTest {
    private val reasoning = PiModelSummary("p", "reasoning", reasoning = true,
        thinkingLevelMap = mapOf("off" to "none", "low" to "low", "medium" to null, "high" to "high", "max" to "max"))
    private val plain = PiModelSummary("p", "plain", reasoning = false, thinkingLevelMap = mapOf("high" to "high"))
    private val unknown = PiModelSummary("p", "unknown", reasoning = true, thinkingLevelMap = mapOf("off" to null))
    private val catalog = listOf(reasoning, plain, unknown)

    private fun state(model: PiModelSummary, effort: String?): PiConfigurationUiState {
        val actual = PiConfigurationActual(PiSelectedModel(model.provider, model.modelId), effort, true, false)
        return PiConfigurationUiState(actual = actual, catalog = catalog,
            draft = PiConfigurationDraft(actual, actual.model!!, effort), requiresReconciliation = false)
    }

    @Test fun `supported efforts follow the shared capability table`() {
        assertEquals(listOf("off", "low", "high", "max"), state(reasoning, "high").supportedEfforts)
        assertEquals(emptyList(), state(plain, "high").supportedEfforts)
        assertEquals(emptyList(), state(unknown, "off").supportedEfforts)
    }

    @Test fun `non-reasoning residual effort is normalized for no-change Done`() {
        val s = state(plain, "high")
        assertEquals(PiCapability.NonReasoning, s.draftCapability)
        assertTrue(s.draftIsEffective)
        assertNull(PiCapability.NonReasoning.normalizeEffort("high"))
    }

    @Test fun `unknown capability is not treated as unsupported`() {
        assertEquals(PiCapability.Unknown, state(unknown, "off").draftCapability)
        assertTrue(state(unknown, "off").draftIsEffective)
    }

    @Test fun `unsupported draft effort is not effective`() {
        val s = state(reasoning, "medium")
        assertFalse(s.draftIsEffective)
    }
}
