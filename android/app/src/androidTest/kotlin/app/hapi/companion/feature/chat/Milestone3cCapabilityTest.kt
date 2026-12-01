package app.hapi.companion.feature.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.feature.chat.blocks.ToolCallBody
import app.hapi.companion.ui.markdown.LocalMarkdownLinkHandler
import app.hapi.companion.ui.markdown.Markdown
import app.hapi.companion.ui.markdown.MarkdownLinkHandler
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.chat.ChatAttachment
import app.hapi.protocol.chat.ToolCallBlock
import app.hapi.protocol.chat.UserTextBlock
import app.hapi.protocol.chat.normalizeDecryptedMessage
import app.hapi.protocol.chat.reduceChatBlocks
import app.hapi.protocol.markdown.HrefDecision
import app.hapi.protocol.wire.DecryptedMessage
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Milestone 3C capability evidence — synthetic content only, no hub/Runner and
 * no provider request. Every surface here is the existing renderer
 * (`Markdown`, `ChatBlockCard`, `UserTextBlockView`, tool cards, link policy);
 * nothing in this class is a new rendering framework.
 */
class Milestone3cCapabilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // ---------------------------------------------------------- rich prose --

    @Test
    fun richMarkdownRendersSupportedElementsInBothThemes() {
        val dark = mutableStateOf(false)
        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                            .testTag("rich-response"),
                    ) {
                        Markdown(RICH_MARKDOWN)
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Rich response fixture").assertExists()
        compose.onAllNodesWithText("bold text", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("italic text", substring = true).assertCountEquals(1)
        compose.onNodeWithText("First ordered item", substring = true).assertExists()
        compose.onNodeWithText("Another item", substring = true).assertExists()
        compose.onNodeWithText("A blockquote with a cited sentence.", substring = true).assertExists()
        compose.onNodeWithText("kotlin").assertExists()
        compose.onNodeWithText("fun cursor(at: Long, seq: Long): Pair<Long, Long> = at to seq").assertExists()
        // Fenced code copy + mermaid source copy (both existing actions).
        compose.onAllNodesWithContentDescription("Copy full content").assertCountEquals(2)
        compose.onNodeWithText("Requests", substring = true).assertExists()
        compose.onNodeWithText("stable", substring = true).assertExists()
        compose.onAllNodesWithText("a^2 + b^2 = c^2", substring = true).assertCountEquals(1)
        // Display math and Mermaid expose their source for accessibility; the
        // offline KaTeX/mermaid WebViews draw the visual (next test).
        compose.onNodeWithContentDescription(DISPLAY_MATH_LATEX).assertExists()
        compose.onNodeWithContentDescription(MERMAID_SOURCE).assertExists()
        screen("01-rich-response-light.png")

        compose.runOnIdle { dark.value = true }
        Thread.sleep(2_500)
        compose.waitForIdle()
        screen("02-rich-response-dark.png")
    }

    @Test
    fun mathAndMermaidRenderOfflineWithoutNetwork() {
        compose.setContent {
            HapiTheme(dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                    ) {
                        Markdown(
                            "## Display math\n\n" +
                                "\$\$\n$DISPLAY_MATH_LATEX\n\$\$\n\n" +
                                "## Mermaid\n\n```mermaid\n$MERMAID_SOURCE\n```",
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(DISPLAY_MATH_LATEX).assertExists()
        compose.onNodeWithContentDescription(MERMAID_SOURCE).assertExists()
        // WebView drawing is asynchronous; give it a moment for the screenshot.
        Thread.sleep(2_000)
        compose.waitForIdle()
        screen("03-math-mermaid.png")
    }

    @Test
    fun streamingMarkdownRepairsIncompleteEmphasisAndFence() {
        val text = mutableStateOf("## Streaming check\n\nThe answer is still **arriving")
        compose.setContent {
            HapiTheme(dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(16.dp)) { Markdown(text.value) }
                }
            }
        }
        compose.waitForIdle()
        // Incomplete emphasis stays literal until the closing run arrives.
        compose.onAllNodesWithText("**arriving", substring = true).assertCountEquals(1)
        screen("04-streaming-incomplete.png")

        compose.runOnIdle {
            text.value = "## Streaming check\n\nThe answer is **arriving now**.\n\n```kotlin\nval ready = true\n```"
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("**", substring = true).assertCountEquals(0)
        compose.onNodeWithText("arriving now", substring = true).assertExists()
        compose.onNodeWithText("kotlin").assertExists()
        compose.onNodeWithText("val ready = true").assertExists()
        screen("05-streaming-complete.png")
    }

    // ------------------------------------------- research + attachments --

    @Test
    fun researchTranscriptCarriesToolActivityResultsAndSafeCitations() {
        val dark = mutableStateOf(false)
        val urls = CopyOnWriteArrayList<String>()
        val handler = object : MarkdownLinkHandler {
            override fun onFilePath(path: String, line: Int?) = Unit
            override fun onUrl(url: String, decision: HrefDecision) {
                urls += "$url|${decision::class.simpleName}"
            }
        }
        val reduced = reduceChatBlocks(
            researchMessages(previewDataUrl()).mapNotNull(::normalizeDecryptedMessage),
            agentState = null,
        )
        val tools = reduced.blocks.filterIsInstance<ToolCallBlock>()
        assertEquals(3, tools.size)

        // Transport → reducer kept the search result text and its real-form URLs.
        val search = tools.first { it.tool.name == "web_search" }
        assertTrue(
            "search result lost its source URL",
            search.tool.result.toString().contains("https://example.org/report"),
        )
        assertEquals("completed", search.tool.state)
        assertEquals("running", tools.first { it.tool.name == "fetch_content" }.tool.state)
        assertTrue(tools.any { it.tool.name == "source_check" })

        compose.setContent {
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalMarkdownLinkHandler provides handler) {
                        Column(
                            Modifier
                                .verticalScroll(rememberScrollState())
                                .padding(12.dp)
                                .testTag("research-transcript"),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            reduced.blocks.forEach { block ->
                                val tag = if (block is ToolCallBlock) "tool-${block.tool.name}" else "block-${block.kind}"
                                Box(Modifier.testTag(tag)) { ChatBlockCard(block, basePath = null) }
                            }
                            // The inspector body is the expanded view a tapped
                            // tool card opens in the app.
                            Box(Modifier.testTag("inspector")) { ToolCallBody(search.tool, basePath = null) }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("synthetic-screenshot.png")
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("synthetic-notes.pdf", substring = true).assertExists()
        compose.onNodeWithTag("reasoning-toggle").performClick()
        compose.onNodeWithText("I need current sources.", substring = true).assertExists()
        compose.onNodeWithTag("tool-web_search").assertExists()
        compose.onNodeWithTag("tool-fetch_content").assertExists()
        compose.onNodeWithTag("tool-source_check").assertExists()
        // The search title, the source-check claim and the fetch host use the
        // existing web card presentation; the expanded inspector input also
        // carries the query.
        compose.onAllNodesWithText("synthetic coastal erosion study", substring = true).assertCountEquals(2)
        compose.onNodeWithText("example.org").assertExists()
        compose.onNodeWithText("The synthetic figure is 42.").assertExists()
        // Exactly one running indicator: the in-flight fetch tool.
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(1)
        screen("06-research-tool-activity.png")

        // The tool result body is rendered from the stored result (URL intact).
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("https://example.org/report", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Allowed citation opens through the existing policy handler.
        compose.onNodeWithText("Example Research Report").performScrollTo().performClick()
        assertEquals(listOf("https://example.org/report|Allowed"), urls.toList())

        // A deny-listed scheme renders inert: tapping never reaches the handler.
        compose.onNodeWithText("Unsafe link").performClick()
        assertEquals(1, urls.size)
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        screen("07-research-dark.png")
    }

    @Test
    fun userAttachmentPreviewAndMissingPreviewFallback() {
        compose.setContent {
            HapiTheme(dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.padding(12.dp)) {
                        ChatBlockCard(
                            UserTextBlock(
                                id = "u1",
                                localId = null,
                                createdAt = 0,
                                invokedAt = null,
                                text = "Analyse the attached screenshot and notes.",
                                attachments = listOf(
                                    ChatAttachment(
                                        id = "a1", filename = "synthetic-screenshot.png", mimeType = "image/png",
                                        size = 1024.0, path = "/uploads/synthetic-screenshot.png",
                                        previewUrl = previewDataUrl(),
                                    ),
                                    ChatAttachment(
                                        id = "a2", filename = "synthetic-notes.pdf", mimeType = "application/pdf",
                                        size = 2048.0, path = "/uploads/synthetic-notes.pdf",
                                    ),
                                    // Expired/undecodable reference: chip fallback, no crash.
                                    ChatAttachment(
                                        id = "a3", filename = "expired-image.png", mimeType = "image/png",
                                        size = 512.0, path = "/uploads/expired-image.png",
                                        previewUrl = "data:image/png;base64,not-a-bitmap",
                                    ),
                                ),
                                status = null,
                                originalText = null,
                                meta = null,
                            ),
                            basePath = null,
                        )
                    }
                }
            }
        }
        // The image previews settle asynchronously; the chip fallback replaces
        // the loading placeholder once the undecodable preview resolves.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("synthetic-screenshot.png")
                .fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("synthetic-notes.pdf", substring = true)
                    .fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("expired-image.png", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("synthetic-screenshot.png").assertExists()
        compose.onNodeWithText("synthetic-notes.pdf", substring = true).assertExists()
        compose.onNodeWithText("expired-image.png", substring = true).assertExists()
        screen("08-attachments.png")
    }

    // ------------------------------------------------------------ helpers --

    private fun screen(name: String) {
        Thread.sleep(600)
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dir = requireNotNull(instrumentation.targetContext.getExternalFilesDir("milestone3c"))
        File(dir, name).outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** A real PNG data URL, generated in-test (no external asset). */
    private fun previewDataUrl(): String {
        val bitmap = Bitmap.createBitmap(360, 200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.rgb(38, 70, 83))
            drawRect(24f, 24f, 336f, 176f, Paint().apply { color = Color.rgb(224, 251, 252) })
            drawText(
                "synthetic screenshot",
                44f,
                110f,
                Paint().apply {
                    color = Color.rgb(38, 70, 83)
                    textSize = 28f
                    isAntiAlias = true
                },
            )
        }
        val bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        return "data:image/png;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}

private const val DISPLAY_MATH_LATEX = "\\int_0^1 x^2\\,dx = \\frac{1}{3}"

private const val MERMAID_SOURCE = "graph LR\n  Query --> Sources\n  Sources --> Answer"

private val RICH_MARKDOWN = """
# Rich response fixture

A paragraph with **bold text**, *italic text*, `inline code`, and a [primary source](https://example.org/report).

## Findings

1. First ordered item
2. Second ordered item with **emphasis**

- Another item
- Unordered item
  - Nested item

> A blockquote with a cited sentence.

```kotlin
fun cursor(at: Long, seq: Long): Pair<Long, Long> = at to seq
```

| Metric | Before | After |
|---|---|---|
| Requests | 2 | 1 |
| Ordering | reversed | stable |

Inline math like \(a^2 + b^2 = c^2\) stays readable, and display math renders below.

$$
$DISPLAY_MATH_LATEX
$$

```mermaid
$MERMAID_SOURCE
```

Long response content: this paragraph stands in for a multi-minute answer so the
renderer is exercised with a document longer than one viewport. It keeps the same
styles, wrapping and spacing used above, without any new formatting rule.
""".trimIndent()

// -------------------------------------------------- synthetic research --

private val SEARCH_RESULT_TEXT = """
A synthetic summary for this deterministic fixture.

---

**Sources:**

1. Example Research Report
   https://example.org/report

2. Primary Dataset
   https://example.org/dataset
""".trimIndent()

private val SOURCE_CHECK_TEXT = """
# Source check: synthetic claim

**Status:** supported (confidence 0.82)
**Rationale:** Two independent synthetic sources agree.

## Sources
1. [primary] Example Research Report
   https://example.org/report
   - passage-1: The synthetic figure is 42.
""".trimIndent()

private val RESEARCH_ANSWER = """
## Summary

The synthetic figure is **42**, drawn from the two synthetic sources below.

**Sources**

[Example Research Report](https://example.org/report)

[Primary Dataset](https://example.org/dataset)

[Unsafe link](javascript:alert(1))
""".trimIndent()

private fun agentDataMessage(id: String, seq: Long, data: JsonObject): DecryptedMessage = DecryptedMessage(
    id = id,
    seq = seq,
    createdAt = 1_000L + seq * 1_000,
    content = buildJsonObject {
        put("role", "agent")
        putJsonObject("content") {
            put("type", "codex")
            put("data", data)
        }
    },
)

private fun toolCall(callId: String, name: String, status: String, input: JsonObject) = buildJsonObject {
    put("type", "tool-call")
    put("callId", callId)
    put("name", name)
    put("status", status)
    put("input", input)
}

private fun toolResult(callId: String, output: String) = buildJsonObject {
    put("type", "tool-call-result")
    put("callId", callId)
    put("is_error", false)
    put("output", output)
}

/** Pi-shaped wire messages (`role: agent` + `codex` data), real-form URLs only. */
private fun researchMessages(previewUrl: String): List<DecryptedMessage> {
    val messages = mutableListOf<DecryptedMessage>()
    messages += DecryptedMessage(
        id = "m-user",
        seq = 1,
        createdAt = 1_000,
        content = buildJsonObject {
            put("role", "user")
            putJsonObject("content") {
                put("type", "text")
                put("text", "Research the synthetic topic and use the attachment.")
                putJsonArray("attachments") {
                    add(buildJsonObject {
                        put("id", "a1")
                        put("filename", "synthetic-screenshot.png")
                        put("mimeType", "image/png")
                        put("size", 1024)
                        put("path", "/uploads/synthetic-screenshot.png")
                        put("previewUrl", previewUrl)
                    })
                    add(buildJsonObject {
                        put("id", "a2")
                        put("filename", "synthetic-notes.pdf")
                        put("mimeType", "application/pdf")
                        put("size", 2048)
                        put("path", "/uploads/synthetic-notes.pdf")
                    })
                }
            }
        },
    )
    messages += agentDataMessage(
        "m-reasoning", 2,
        buildJsonObject {
            put("type", "reasoning")
            put("message", "I need current sources.")
        },
    )
    messages += agentDataMessage(
        "m-search", 3,
        toolCall(
            "call-search", "web_search", "completed",
            buildJsonObject { put("query", "synthetic coastal erosion study") },
        ),
    )
    messages += agentDataMessage("m-search-result", 4, toolResult("call-search", SEARCH_RESULT_TEXT))
    messages += agentDataMessage(
        "m-fetch", 5,
        toolCall(
            "call-fetch", "fetch_content", "running",
            buildJsonObject { put("url", "https://example.org/report") },
        ),
    )
    messages += agentDataMessage(
        "m-check", 6,
        toolCall(
            "call-check", "source_check", "completed",
            buildJsonObject { put("claim", "The synthetic figure is 42.") },
        ),
    )
    messages += agentDataMessage("m-check-result", 7, toolResult("call-check", SOURCE_CHECK_TEXT))
    messages += agentDataMessage(
        "m-answer", 8,
        buildJsonObject {
            put("type", "message")
            put("message", RESEARCH_ANSWER)
        },
    )
    return messages
}
