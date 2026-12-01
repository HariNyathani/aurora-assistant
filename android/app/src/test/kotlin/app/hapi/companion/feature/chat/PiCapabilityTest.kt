package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiModelSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PiCapabilityTest {
    private val base = PiModelSummary("p", "m")

    @Test fun `explicit non-reasoning wins over residual effort metadata`() {
        val model = base.copy(reasoning = false, thinkingLevelMap = mapOf("low" to "low", "high" to "high"))
        assertEquals(PiCapability.NonReasoning, model.piCapability())
        assertTrue(PiCapability.NonReasoning.acceptsEffort(null))
        assertFalse(PiCapability.NonReasoning.acceptsEffort("high"))
        assertEquals(null, PiCapability.NonReasoning.normalizeEffort("high"))
    }

    @Test fun `missing reasoning metadata is unknown not unsupported`() {
        assertEquals(PiCapability.Unknown, base.piCapability())
        assertEquals(PiCapability.Unknown, base.copy(reasoning = null, thinkingLevelMap = null).piCapability())
    }

    @Test fun `reasoning true with missing empty or all-null maps is unknown`() {
        assertEquals(PiCapability.Unknown, base.copy(reasoning = true).piCapability())
        assertEquals(PiCapability.Unknown, base.copy(reasoning = true, thinkingLevelMap = emptyMap()).piCapability())
        assertEquals(PiCapability.Unknown, base.copy(
            reasoning = true,
            thinkingLevelMap = mapOf("off" to null, "high" to null),
        ).piCapability())
    }

    @Test fun `mixed maps expose only non-null levels in native order`() {
        val model = base.copy(
            reasoning = true,
            thinkingLevelMap = mapOf(
                "max" to "max", "xhigh" to null, "high" to "high", "medium" to null,
                "low" to "low", "minimal" to null, "off" to "none",
            ),
        )
        assertEquals(PiCapability.Reasoning(listOf("off", "low", "high", "max")), model.piCapability())
    }

    @Test fun `levels present without a reasoning flag still count as configurable`() {
        val model = base.copy(reasoning = null, thinkingLevelMap = mapOf("off" to "none", "high" to "high"))
        assertEquals(PiCapability.Reasoning(listOf("off", "high")), model.piCapability())
    }

    @Test fun `future catalog levels append after the native order`() {
        val model = base.copy(reasoning = true, thinkingLevelMap = mapOf("zeta" to "z", "low" to "low", "alpha" to "a"))
        assertEquals(PiCapability.Reasoning(listOf("low", "alpha", "zeta")), model.piCapability())
    }

    @Test fun `deepseek expected levels are not hardcoded for other models`() {
        val deepseek = base.copy(
            provider = "mistral", modelId = "deepseek-v4-1-flash-1017", reasoning = true,
            thinkingLevelMap = mapOf(
                "off" to "none", "minimal" to null, "low" to "low", "medium" to null,
                "high" to "high", "xhigh" to null, "max" to "max",
            ),
        )
        val other = base.copy(reasoning = true, thinkingLevelMap = mapOf("off" to "none"))
        assertEquals(listOf("off", "low", "high", "max"), (deepseek.piCapability() as PiCapability.Reasoning).efforts)
        assertEquals(listOf("off"), (other.piCapability() as PiCapability.Reasoning).efforts)
    }

    @Test fun `unknown capability refuses effort but allows a normalized model change`() {
        val unknown = PiCapability.Unknown
        assertTrue(unknown.acceptsEffort(null))
        assertFalse(unknown.acceptsEffort("high"))
        assertEquals(null, unknown.normalizeEffort("high"))
    }
}
