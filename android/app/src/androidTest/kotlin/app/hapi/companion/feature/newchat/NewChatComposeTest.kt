package app.hapi.companion.feature.newchat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationGateway
import app.hapi.companion.feature.newsession.NewSessionForm
import app.hapi.companion.feature.newsession.NewSessionPrefs
import app.hapi.companion.feature.newsession.NewSessionPrefsData
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.store.MachineListStore
import app.hapi.protocol.wire.AttachmentMetadata
import app.hapi.protocol.wire.Machine
import app.hapi.protocol.wire.MachineMetadata
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiModelsResponse
import app.hapi.protocol.wire.PiSelectedModel
import app.hapi.protocol.wire.SendMessageRequest
import app.hapi.protocol.wire.SpawnResponse
import app.hapi.protocol.wire.SyncEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

private class TestDrafts : LocalChatDraftStore {
    private val records = mutableMapOf<String, LocalChatDraft>()
    override suspend fun load(hubUrl: String): LocalChatDraft? = records[hubUrl]
    override suspend fun save(draft: LocalChatDraft): Boolean {
        records[draft.hubUrl] = draft
        return true
    }
    override suspend fun clear(hubUrl: String) { records.remove(hubUrl) }
}

private class TestMachines : MachineListStore {
    override val machines: StateFlow<List<Machine>> = MutableStateFlow(listOf(Machine(
        id = "m1", namespace = "default", seq = 1, createdAt = 1, updatedAt = 1,
        active = true, activeAt = 1,
        metadata = MachineMetadata(
            host = "devbox", platform = "linux", happyCliVersion = "1.0.0",
            workspaceRoots = listOf("/home/demo/aurora-workspace"),
        ),
        metadataVersion = 1, runnerState = null, runnerStateVersion = 1,
    )))
    override suspend fun refresh() {}
    override fun scheduleRefresh() {}
    override fun applyMachineEvent(event: SyncEvent.MachineUpdated) {}
}

private class UiFirstSendSession : FirstSendSession {
    var effective = PiConfigurationActual(PiSelectedModel("mistral", "other"), "off", active = true, thinking = false)
    val sends = mutableListOf<SendMessageRequest>()

    override fun gateway(sessionId: String): PiConfigurationGateway = object : PiConfigurationGateway {
        override suspend fun readActual(): PiConfigurationActual = effective
        override suspend fun readEffective(): PiConfigurationActual = effective
        override suspend fun readCatalog(): List<PiModelSummary> =
            listOf(PiModelSummary("mistral", "flash", reasoning = true, thinkingLevelMap = mapOf("off" to "none", "high" to "high")))
        override suspend fun setModel(model: PiSelectedModel) {
            effective = effective.copy(model = model, effort = "off")
        }
        override suspend fun setEffort(effort: String) {
            effective = effective.copy(effort = effort)
        }
    }

    override suspend fun send(sessionId: String, request: SendMessageRequest) {
        sends += request
    }
}

private class TestPrefs : NewSessionPrefs {
    override suspend fun readPrefs(): NewSessionPrefsData = NewSessionPrefsData(lastMachineId = "m1")
    override suspend fun writePrefs(data: NewSessionPrefsData) {}
    override suspend fun readDraft(): NewSessionForm? = null
    override suspend fun writeDraft(draft: NewSessionForm) {}
    override suspend fun clearDraft() {}
}

/** Local New Chat interaction; no hub is contacted beyond the read-only catalog fake. */
class NewChatComposeTest {
    @get:Rule val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val catalog = PiModelsResponse(
        success = true,
        availableModels = listOf(
            PiModelSummary("mistral", "flash", "DeepSeek Flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high")),
            PiModelSummary("other", "flash", "DeepSeek Flash", reasoning = true,
                thinkingLevelMap = mapOf("off" to "none", "high" to "high", "low" to "low")),
        ),
    )

    private fun viewModel(session: UiFirstSendSession = UiFirstSendSession()): NewChatViewModel = NewChatViewModel(
        hubUrl = "https://hub.test",
        machineCatalog = { catalog },
        machineStore = TestMachines(),
        prefs = TestPrefs(),
        drafts = TestDrafts(),
        spawn = { _, _ -> SpawnResponse(type = "success", sessionId = "session-1") },
        firstSendSession = session,
        firstSendUpload = { _, reference ->
            AttachmentMetadata(
                id = reference.id, filename = reference.filename, mimeType = reference.mimeType,
                size = reference.sizeBytes, path = "/uploads/${reference.id}", previewUrl = null,
            )
        },
        firstSendStore = InMemoryFirstSendStore(),
        scope = scope,
    )

    @After fun tearDown() {
        scope.cancel()
    }

    @Test fun localHomeShowsWelcomeComposerAndCapsule() {
        val viewModel = viewModel()
        compose.setContent { HapiTheme { NewChatScreen(viewModel, onOpenConversations = {}, onAdvancedSetup = {}, onConversationCreated = {}) } }
        compose.waitUntil(5_000) { viewModel.uiState.value.config.actual?.model != null }
        compose.onNodeWithTag("new-chat-welcome").assertIsDisplayed()
        compose.onNodeWithTag("chat-composer-input").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-capsule").assertIsDisplayed()
        compose.onNodeWithTag("new-chat-conversations").assertIsDisplayed()
        compose.onNodeWithTag("new-chat-new").assertIsDisplayed()
    }

    @Test fun typingUpdatesTheLocalDraftAndNewChatAsksBeforeDiscarding() {
        val viewModel = viewModel()
        compose.setContent { HapiTheme { NewChatScreen(viewModel, onOpenConversations = {}, onAdvancedSetup = {}, onConversationCreated = {}) } }
        compose.waitForIdle()
        compose.onNodeWithTag("chat-composer-input").performTextInput("local only")
        compose.waitForIdle()
        assertEquals("local only", viewModel.uiState.value.text)

        compose.onNodeWithTag("new-chat-new").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("new-chat-discard").assertIsDisplayed()
        compose.onNodeWithTag("new-chat-discard-confirm").performClick()
        compose.waitForIdle()
        assertEquals("", viewModel.uiState.value.text)
    }

    @Test fun firstSendCreatesOnceAndOpensTheConversation() {
        val session = UiFirstSendSession()
        val viewModel = viewModel(session)
        var created: String? = null
        compose.setContent {
            HapiTheme {
                NewChatScreen(
                    viewModel,
                    onOpenConversations = {},
                    onAdvancedSetup = {},
                    onConversationCreated = { created = it },
                )
            }
        }
        compose.waitUntil(5_000) { viewModel.uiState.value.config.actual?.model != null }
        compose.onNodeWithTag("chat-composer-input").performTextInput("hello from the home screen")
        compose.onNodeWithTag("composer-primary").performClick()
        compose.waitUntil(10_000) { created != null }
        assertEquals("session-1", created)
        assertEquals(1, session.sends.size)
        assertEquals("hello from the home screen", session.sends.single().text)
    }

    @Test fun configureCommitsTheLocalSelectionWithoutLeavingTheScreen() {
        val viewModel = viewModel()
        compose.setContent { HapiTheme { NewChatScreen(viewModel, onOpenConversations = {}, onAdvancedSetup = {}, onConversationCreated = {}) } }
        compose.waitUntil(5_000) { viewModel.uiState.value.config.actual?.model != null }
        assertEquals(PiSelectedModel("mistral", "flash"), viewModel.uiState.value.config.actual?.model)

        compose.onNodeWithTag("pi-config-capsule").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pi-config-model").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pi-model-other/flash").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pi-config-done").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(PiSelectedModel("other", "flash"), viewModel.uiState.value.config.actual?.model)
    }
}
