package app.hapi.companion.feature.chat

import app.hapi.companion.R
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PiConfigurationPresentationTest {
    private val flash = PiModelSummary("mistral", "deepseek-v4-1-flash-1017", "DeepSeek Flash", reasoning = true,
        thinkingLevelMap = mapOf("off" to "none", "low" to "low", "medium" to null, "high" to "high", "max" to "max"))
    private val duplicate = PiModelSummary("other", flash.modelId, "Different name", reasoning = false)
    private val actual = PiConfigurationActual(PiSelectedModel(flash.provider, flash.modelId), "high", true, false)

    @Test fun `capsule only presents confirmed values and capabilities`() {
        val state = PiConfigurationUiState(actual = actual, catalog = listOf(flash), requiresReconciliation = false)
        assertEquals("DeepSeek Flash · High", piCapsuleLabel(state))
        assertEquals("Verify configuration", piCapsuleLabel(state.copy(outcomeUnknown = true)))
        assertEquals("Verifying…", piCapsuleLabel(state.copy(requiresReconciliation = true, pending = true)))
        assertEquals("Different name", piCapsuleLabel(state.copy(actual = actual.copy(model = PiSelectedModel("other", flash.modelId)), catalog = listOf(duplicate))))
    }

    @Test fun `search matches name provider and full identifier without merging providers`() {
        val list = listOf(flash, duplicate)
        assertEquals(2, searchPiModels(list, "deepseek-v4-1").size)
        assertEquals(listOf(flash), searchPiModels(list, "MISTRAL"))
        assertEquals(listOf(flash), searchPiModels(list, "mistral/deepseek-v4-1-flash-1017"))
        assertEquals(listOf(duplicate), searchPiModels(list, "different"))
        assertTrue(searchPiModels(list, "missing").isEmpty())
    }

    @Test fun `delivery block differentiates pending unknown and catalog errors`() {
        val ready = PiConfigurationUiState(actual = actual, catalog = listOf(flash), requiresReconciliation = false)
        assertFalse(piDeliveryBlocked(ready))
        assertTrue(piDeliveryBlocked(ready.copy(pending = true)))
        assertTrue(piDeliveryBlocked(ready.copy(outcomeUnknown = true)))
        // Unverified/catalog state no longer disables ordinary delivery; the
        // send path verifies on demand.
        assertFalse(piDeliveryBlocked(ready.copy(requiresReconciliation = true, catalogFailure = PiConfigurationFailure.BackendIncompatibility)))
        assertFalse(piDeliveryBlocked(ready.copy(catalogFailure = PiConfigurationFailure.BackendIncompatibility)))
    }

    @Test fun `provider is visible when model names collide`() {
        val sameName = PiModelSummary("other", "other-id", "DeepSeek Flash", reasoning = false)
        val state = PiConfigurationUiState(
            actual = actual,
            catalog = listOf(flash, sameName),
            requiresReconciliation = false,
        )
        assertEquals("DeepSeek Flash (mistral) · High", piCapsuleLabel(state))
        assertEquals("DeepSeek Flash · other", piModelQualifiedLabel(PiSelectedModel("other", "other-id"), listOf(flash, sameName)))
        assertTrue(piModelNameAmbiguous(actual.model!!, listOf(flash, sameName)))
    }

    @Test fun `every failure category has bounded localized recovery text`() {
        val resources = PiConfigurationFailure.entries.map(::piFailureMessageRes)
        assertEquals(PiConfigurationFailure.entries.size, resources.distinct().size)
        val partial = PiConfigurationFailure.entries.map(::piPartialMessageRes)
        assertTrue(partial.isNotEmpty())
        assertEquals(R.string.pi_unknown_model_stage, piUnknownStageMessageRes(PiMutationStage.Model))
        assertEquals(R.string.pi_unknown_effort_stage, piUnknownStageMessageRes(PiMutationStage.Effort))
        assertEquals(null, piUnknownStageMessageRes(PiMutationStage.None))
    }
}
