package app.hapi.companion.feature.chat

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import java.io.File
import org.junit.Rule
import org.junit.Test

/** Emulator evidence only: all conversation and catalog values are simulated. */
class PiConfigurationScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun captureSimulatedConversationAndConfiguration() {
        val selected = PiSelectedModel("mistral", "deepseek-v4-1-flash-1017")
        val duplicate = PiSelectedModel("other", "deepseek-v4-1-flash-1017")
        val seven = PiSelectedModel("seven", "level-model")
        val actual = PiConfigurationActual(selected, "high", active = true, thinking = false)
        val sevenActual = PiConfigurationActual(seven, "off", active = true, thinking = false)
        val catalog = listOf(
            PiModelSummary("mistral", selected.modelId, "DeepSeek Flash", reasoning = true,
                thinkingLevelMap = linkedMapOf("off" to "none", "low" to "low", "medium" to null, "high" to "high", "max" to "max")),
            PiModelSummary("other", selected.modelId, "DeepSeek Flash", reasoning = false),
            PiModelSummary("seven", "level-model", "Seven Levels", reasoning = true,
                thinkingLevelMap = linkedMapOf(
                    "off" to "none", "minimal" to "minimal", "low" to "low", "medium" to "medium",
                    "high" to "high", "xhigh" to "xhigh", "max" to "max",
                )),
            PiModelSummary("anthropic", "claude-sonnet-example", "Claude Sonnet Example", reasoning = true,
                thinkingLevelMap = mapOf("high" to "high")),
        )
        val state = mutableStateOf(PiConfigurationUiState(actual = actual, catalog = catalog, requiresReconciliation = false))
        val open = mutableStateOf(false)
        val dark = mutableStateOf(true)
        val scaled = mutableStateOf(false)
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, if (scaled.value) 2f else 1f),
            ) {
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
                        Column(Modifier.fillMaxSize().padding(12.dp)) {
                            Text("Simulated Pi conversation")
                            Spacer(Modifier.height(36.dp))
                            Text("You: Help me plan the next steps.")
                            Spacer(Modifier.height(24.dp))
                            Text("Assistant: Here is a concise plan. This conversation is simulated for UI verification.")
                            Spacer(Modifier.weight(1f))
                            PiConfigurationRecovery(state.value, {}, {}, {})
                            ChatComposer(
                                state = ComposerUiState("Draft message", false, false),
                                onTextChange = { _, _, _ -> }, onSend = {}, onSendSteer = {}, onAbort = {},
                                deliveryBlocked = piDeliveryBlocked(state.value),
                                deliveryBlockedReason = if (piDeliveryBlocked(state.value)) {
                                    "Configuration is changing"
                                } else {
                                    null
                                },
                                onAddAttachment = {},
                                configurationCapsule = {
                                    PiConfigurationCapsule(state.value, onClick = {
                                        state.value = state.value.copy(
                                            draft = PiConfigurationDraft(
                                                state.value.actual ?: actual,
                                                state.value.actual?.model ?: selected,
                                                state.value.actual?.effort ?: "high",
                                            ),
                                        )
                                        open.value = true
                                    })
                                },
                            )
                            if (open.value) {
                                PiConfigurationSheet(
                                    state = state.value,
                                    onDismiss = { open.value = false },
                                    onOpenDraft = {},
                                    onSelectModel = {
                                        state.value = state.value.copy(
                                            draft = state.value.draft!!.copy(model = it, effort = null),
                                        )
                                    },
                                    onSelectEffort = {
                                        state.value = state.value.copy(draft = state.value.draft!!.copy(effort = it))
                                    },
                                    onApply = {},
                                    onVerify = {},
                                    onRetryCatalog = {},
                                    onNewConversation = null,
                                    onStop = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        fun screenshot(name: String) {
            compose.waitForIdle()
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val dir = requireNotNull(instrumentation.targetContext.getExternalFilesDir("phase6b4"))
            File(dir, name).outputStream().use {
                instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        fun closeSheet() {
            compose.onNodeWithTag("pi-config-dismiss").performClick()
            compose.waitForIdle()
            Thread.sleep(1200) // Dialog window teardown on the emulator.
        }

        screenshot("01-simulated-conversation-dark.png")
        compose.onNodeWithTag("pi-config-capsule").performClick()
        screenshot("02-configure-dark.png")
        compose.runOnIdle { dark.value = false }
        screenshot("03-configure-light.png")
        compose.runOnIdle { dark.value = true }
        compose.onNodeWithTag("pi-config-model").performClick()
        compose.onNodeWithTag("pi-model-search").performTextInput("deepseek")
        screenshot("04-provider-qualified-models.png")
        compose.onNodeWithTag("pi-model-other/deepseek-v4-1-flash-1017").performClick()
        screenshot("05-configure-provider-identity.png")
        closeSheet()

        // Seven levels at 200% font scale; the picker must scroll to Done's page.
        compose.runOnIdle {
            state.value = state.value.copy(
                actual = sevenActual,
                draft = PiConfigurationDraft(sevenActual, seven, "xhigh"),
                pending = false,
                outcomeUnknown = false,
                requiresReconciliation = false,
                result = null,
            )
            scaled.value = true
            open.value = true
        }
        compose.onNodeWithTag("pi-config-effort").performScrollTo().performClick()
        screenshot("06-effort-seven-levels-scaled.png")
        compose.onNodeWithTag("pi-effort-max").performScrollTo()
        screenshot("07-effort-scrolled-to-max.png")
        compose.onNodeWithTag("pi-picker-back").performClick()
        closeSheet()
        compose.runOnIdle { scaled.value = false }

        // Recovery state (inactivity alone still needs explicit confirmation).
        compose.runOnIdle {
            state.value = state.value.copy(
                actual = sevenActual.copy(active = false),
                pending = false,
                outcomeUnknown = true,
                requiresReconciliation = true,
                result = PiConfigurationResult.Unknown(
                    PiConfigurationFailure.UnknownOutcome.safeReason(),
                    observed = sevenActual,
                    stage = PiMutationStage.Effort,
                    dispatched = true,
                    failure = PiConfigurationFailure.UnknownOutcome,
                ),
            )
        }
        screenshot("08-configuration-recovery.png")

        // Local blocked-delivery feedback with a preserved draft.
        compose.runOnIdle { state.value = state.value.copy(pending = true, outcomeUnknown = false) }
        screenshot("09-blocked-delivery.png")

        // Stop remains reachable while configuration is pending and a turn runs.
        compose.runOnIdle {
            state.value = state.value.copy(
                actual = sevenActual.copy(thinking = true),
                pending = true,
                requiresReconciliation = true,
                outcomeUnknown = false,
            )
            open.value = true
        }
        screenshot("10-stop-during-pending-configuration.png")
    }
}
