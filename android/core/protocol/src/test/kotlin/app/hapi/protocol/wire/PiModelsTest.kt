package app.hapi.protocol.wire

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PiModelsTest {
    @Test
    fun `decodes provider qualified catalog and nullable capability map`() {
        val catalog = HapiJson.decodeFromString(PiModelsResponse.serializer(), """
            {"success":true,"currentModelId":"flash","currentProvider":"mistral","availableModels":[
              {"provider":"mistral","modelId":"flash","name":"Flash","reasoning":true,
               "thinkingLevelMap":{"off":"none","minimal":null,"low":"low","high":"high","max":"max"}},
              {"provider":"other","modelId":"flash"}]}
        """.trimIndent())
        val model = catalog.availableModels!![0]
        assertEquals("mistral", model.provider)
        assertNull(model.thinkingLevelMap!!["minimal"])
        assertEquals("low", model.thinkingLevelMap!!["low"])
        assertEquals("other", catalog.availableModels!![1].provider)
        assertEquals("mistral", catalog.currentProvider)
    }

    @Test
    fun `decodes current provider model from metadata`() {
        val metadata = HapiJson.decodeFromString(SessionMetadata.serializer(),
            """{"path":"/x","host":"h","piSelectedModel":{"provider":"mistral","modelId":"flash"}}""")
        assertEquals("mistral", metadata.piSelectedModel?.provider)
        assertEquals("flash", metadata.piSelectedModel?.modelId)
    }
}
