package app.hapi.companion.feature.newchat

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.feature.chat.PiConfigurationActual
import app.hapi.companion.feature.chat.PiConfigurationDraft
import app.hapi.companion.feature.chat.PiConfigurationSheet
import app.hapi.companion.feature.chat.PiConfigurationUiState
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import java.io.File
import org.junit.Rule
import org.junit.Test

/** Emulator evidence only: values are simulated and no hub is contacted. */
class NewChatScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun captureLocalHomeAndConfigureLightAndDark() {
        val model = PiSelectedModel("mistral", "deepseek-v4-1-flash-1017")
        val other = PiSelectedModel("other", "deepseek-v4-1-flash-1017")
        val catalog = listOf(
            PiModelSummary("mistral", model.modelId, "DeepSeek Flash", reasoning = true,
                thinkingLevelMap = linkedMapOf("off" to "none", "low" to "low", "medium" to null, "high" to "high", "max" to "max")),
            PiModelSummary("other", other.modelId, "DeepSeek Flash", reasoning = true,
                thinkingLevelMap = linkedMapOf("off" to "none", "high" to "high")),
            PiModelSummary("plain", "text-only", "Plain", reasoning = false),
        )
        val actual = PiConfigurationActual(model, "high", active = true, thinking = false)
        val config = mutableStateOf(
            PiConfigurationUiState(actual = actual, catalog = catalog, requiresReconciliation = false),
        )
        val state = mutableStateOf(
            NewChatUiState(
                text = "",
                defaults = NewChatDefaults("m1", "devbox", "/home/demo/aurora-workspace", "pi"),
                defaultsSettled = true,
                config = config.value,
            ),
        )
        val dark = mutableStateOf(true)
        val open = mutableStateOf(false)
        compose.setContent {
            DisposableEffect(dark.value) {
                val transparent = android.graphics.Color.TRANSPARENT
                compose.activity.enableEdgeToEdge(
                    statusBarStyle = if (dark.value) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                    navigationBarStyle = if (dark.value) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent),
                )
                onDispose {}
            }
            HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    NewChatContent(
                        state = state.value,
                        onOpenConversations = {},
                        onNewChat = {},
                        onAdvancedSetup = {},
                        onTextChange = {},
                        onAddAttachment = {},
                        onRemoveAttachment = {},
                        onOpenConfiguration = {
                            config.value = config.value.copy(
                                draft = PiConfigurationDraft(actual, actual.model ?: model, actual.effort),
                            )
                            state.value = state.value.copy(config = config.value, configureOpen = true)
                            open.value = true
                        },
                        configureSheet = {
                            if (open.value) {
                                PiConfigurationSheet(
                                    state = config.value,
                                    onDismiss = { open.value = false },
                                    onOpenDraft = {},
                                    onSelectModel = { selected ->
                                        config.value = config.value.copy(
                                            draft = config.value.draft?.copy(model = selected, effort = null),
                                        )
                                        state.value = state.value.copy(config = config.value)
                                    },
                                    onSelectEffort = { effort ->
                                        config.value = config.value.copy(draft = config.value.draft?.copy(effort = effort))
                                        state.value = state.value.copy(config = config.value)
                                    },
                                    onApply = { open.value = false },
                                    onVerify = {},
                                    onRetryCatalog = {},
                                    onNewConversation = null,
                                    onStop = {},
                                )
                            }
                        },
                    )
                }
            }
        }
        fun screenshot(name: String) {
            compose.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val dir = requireNotNull(instrumentation.targetContext.getExternalFilesDir("milestone2a"))
            File(dir, name).outputStream().use {
                instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }

        compose.waitForIdle()
        compose.runOnIdle { dark.value = false }
        screenshot("01-new-chat-light.png")
        compose.runOnIdle { dark.value = true }
        screenshot("02-new-chat-dark.png")

        compose.runOnIdle {
            config.value = config.value.copy(
                draft = PiConfigurationDraft(actual, actual.model ?: model, actual.effort),
            )
            state.value = state.value.copy(config = config.value, configureOpen = true)
            open.value = true
        }
        compose.waitForIdle()
        Thread.sleep(1200) // dialog window + sheet animation
        compose.runOnIdle { dark.value = false }
        Thread.sleep(600)
        screenshot("03-configure-light.png")
        compose.runOnIdle { dark.value = true }
        Thread.sleep(600)
        screenshot("04-configure-dark.png")
    }
}
