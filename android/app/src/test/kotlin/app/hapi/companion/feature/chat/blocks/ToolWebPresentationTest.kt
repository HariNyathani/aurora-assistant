package app.hapi.companion.feature.chat.blocks

import app.hapi.protocol.chat.ChatToolCall
import app.hapi.protocol.chat.ToolState
import app.hapi.companion.feature.chat.toolSummaryPresentation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Pi web-access tools are registered by lowercase id and return Markdown.
 * They reuse the existing web card/result presentations (Milestone 3C); the
 * recorded tool name stays untouched for the message and grouping.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToolWebPresentationTest {

    private val res = RuntimeEnvironment.getApplication().resources

    private fun tool(
        name: String,
        input: JsonObject? = null,
        state: String = ToolState.COMPLETED,
    ): ChatToolCall = ChatToolCall(
        id = "call-1",
        name = name,
        state = state,
        input = input,
        createdAt = 0,
        description = null,
    )

    @Test
    fun `aliases resolve to the existing web presentation names`() {
        assertEquals("WebSearch", toolPresentationName("web_search"))
        assertEquals("WebFetch", toolPresentationName("fetch_content"))
        assertEquals("SourceCheck", toolPresentationName("source_check"))
        assertEquals("GetSearchContent", toolPresentationName("get_search_content"))
        assertEquals("WebSearch", toolPresentationName("functions.web_search"))
        // Unrelated tools keep their recorded identity.
        assertEquals("Bash", toolPresentationName("Bash"))
        assertEquals("custom_tool", toolPresentationName("custom_tool"))
    }

    @Test
    fun `web tools render their Markdown source lists through the shared pipeline`() {
        for (name in listOf("web_search", "fetch_content", "source_check", "get_search_content")) {
            assertEquals(name, ToolResultStyle.Markdown, toolResultStyle(tool(name)))
        }
        // A failed result keeps the terminal/error rendering.
        assertEquals(ToolResultStyle.Terminal, toolResultStyle(tool("web_search", state = ToolState.ERROR)))
    }

    @Test
    fun `multi-query web search shows the first query as its title`() {
        val presentation = toolSummaryPresentation(
            tool(name = "web_search", input = buildJsonObject {
                put("queries", buildJsonArray { add(JsonPrimitive("synthetic coastal erosion")); add(JsonPrimitive("second angle")) })
            }),
            basePath = null,
            res = res,
        )
        assertEquals("synthetic coastal erosion", presentation.title)
        assertNull(presentation.subtitle)
    }

    @Test
    fun `fetch content falls back to the first url in a list`() {
        val presentation = toolSummaryPresentation(
            tool(name = "fetch_content", input = buildJsonObject {
                put("urls", buildJsonArray { add(JsonPrimitive("https://example.org/report")) })
            }),
            basePath = null,
            res = res,
        )
        assertEquals("example.org", presentation.title)
        assertEquals("https://example.org/report", presentation.subtitle)
    }

    @Test
    fun `source tools present the claim and the stored response id`() {
        val check = toolSummaryPresentation(
            tool(name = "source_check", input = buildJsonObject { put("claim", "The synthetic figure is 42.") }),
            basePath = null,
            res = res,
        )
        assertEquals("The synthetic figure is 42.", check.title)
        assertNull(check.subtitle)

        val stored = toolSummaryPresentation(
            tool(name = "get_search_content", input = buildJsonObject { put("responseId", "search-abc123") }),
            basePath = null,
            res = res,
        )
        assertEquals(res.getString(app.hapi.companion.R.string.tool_get_search_content), stored.title)
        assertEquals("search-abc123", stored.subtitle)
    }

    @Test
    fun `localized fallback titles use the existing strings`() {
        val search = toolSummaryPresentation(tool("web_search"), basePath = null, res = res)
        assertEquals(res.getString(app.hapi.companion.R.string.tool_web_search), search.title)
        val check = toolSummaryPresentation(tool("source_check"), basePath = null, res = res)
        assertEquals(res.getString(app.hapi.companion.R.string.tool_source_check), check.title)
    }
}
