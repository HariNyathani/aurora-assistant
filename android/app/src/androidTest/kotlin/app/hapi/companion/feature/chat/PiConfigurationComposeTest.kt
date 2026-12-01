package app.hapi.companion.feature.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PiConfigurationComposeTest {
    @get:Rule val compose = createComposeRule()
    private val model = PiSelectedModel("mistral", "deepseek-v4-1-flash-1017")
    private val other = PiSelectedModel("other", "deepseek-v4-1-flash-1017")
    private val catalog = listOf(
        PiModelSummary(model.provider, model.modelId, "DeepSeek Flash", reasoning = true,
            thinkingLevelMap = linkedMapOf("off" to "none", "low" to "low", "medium" to null, "high" to "high", "max" to "max")),
        PiModelSummary(other.provider, other.modelId, "Other Flash", reasoning = false),
    )
    private val actual = PiConfigurationActual(model, "high", active = true, thinking = false)

    @Test fun configureSearchSelectCancelDoesNotApply() {
        val state = mutableStateOf(PiConfigurationUiState(actual = actual, catalog = catalog, requiresReconciliation = false))
        val open = mutableStateOf(false)
        var applyCount = 0
        compose.setContent {
            HapiTheme {
                Surface {
                    Column {
                        PiConfigurationCapsule(state.value, onClick = {
                            state.value = state.value.copy(draft = PiConfigurationDraft(actual, model, "high")); open.value = true
                        })
                        if (open.value) PiConfigurationSheet(state.value, onDismiss = { open.value = false; state.value = state.value.copy(draft = null) },
                            onOpenDraft = {}, onSelectModel = { state.value = state.value.copy(draft = state.value.draft!!.copy(model = it, effort = null)) },
                            onSelectEffort = { state.value = state.value.copy(draft = state.value.draft!!.copy(effort = it)) },
                            onApply = { applyCount++ }, onVerify = {}, onRetryCatalog = {}, onNewConversation = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("pi-config-capsule").assertIsDisplayed().performClick()
        compose.onNodeWithText("Configure").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-effort").performClick()
        compose.onNodeWithTag("pi-effort-off").assertIsDisplayed()
        compose.onNodeWithTag("pi-effort-low").assertIsDisplayed()
        compose.onNodeWithTag("pi-effort-high").assertIsDisplayed()
        compose.onNodeWithTag("pi-effort-max").assertIsDisplayed()
        compose.onNodeWithTag("pi-effort-medium").assertDoesNotExist()
        compose.onNodeWithTag("pi-effort-low").performClick()
        compose.onNodeWithTag("pi-config-model").performClick()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("input keyevent KEYCODE_BACK").close()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("pi-config-effort").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("pi-config-effort").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-model").performClick()
        compose.onNodeWithTag("pi-model-search").performTextInput("other")
        compose.onNodeWithTag("pi-model-other/deepseek-v4-1-flash-1017").performClick()
        compose.onNodeWithText("Effort is not configurable for this model.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, applyCount)
        compose.onNodeWithTag("pi-config-capsule").assertTextContains("DeepSeek Flash", substring = true)
    }

    @Test fun nonPiComposerHasNoPiCapsule() {
        compose.setContent {
            HapiTheme {
                ChatComposer(state = ComposerUiState("hello", false, false), onTextChange = { _, _, _ -> },
                    onSend = {}, onSendSteer = {}, onAbort = {})
            }
        }
        compose.onNodeWithTag("pi-config-capsule").assertDoesNotExist()
        compose.onNodeWithTag("chat-composer-input").assertTextContains("hello")
    }

    @Test fun partialSuccessShowsActualAndStaleReload() {
        val partial = PiConfigurationResult.Partial(actual, "Effort could not be applied")
        val state = PiConfigurationUiState(actual = actual, catalog = catalog, draft = PiConfigurationDraft(actual, model, "low"),
            requiresReconciliation = false, stale = true, result = partial)
        var reloads = 0
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                PiConfigurationSheet(state, onDismiss = {}, onOpenDraft = { reloads++ }, onSelectModel = {},
                    onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {}, onNewConversation = {})
            }
        }
        compose.onNodeWithTag("pi-partial-actual").assertTextContains("DeepSeek Flash · mistral · High", substring = true)
        compose.onNodeWithTag("pi-config-done").assertIsNotEnabled()
        compose.onNodeWithText("Reload settings").performClick()
        assertEquals(1, reloads)
    }

    @Test fun sheetSupportsLargeTextAndNarrowContainerInBothThemes() {
        val state = PiConfigurationUiState(actual = actual, catalog = catalog,
            draft = PiConfigurationDraft(actual, model, "high"), requiresReconciliation = false)
        val dark = mutableStateOf(true)
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f),
            ) {
                HapiTheme(darkTheme = dark.value, dynamicColor = false) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.width(androidx.compose.ui.unit.Dp(320f))) {
                        PiConfigurationSheet(state, onDismiss = {}, onOpenDraft = {}, onSelectModel = {},
                            onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {}, onNewConversation = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("pi-config-model").assertIsDisplayed()
        compose.onNodeWithTag("pi-config-done").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithTag("pi-config-done").performScrollTo().assertIsDisplayed()
    }

    @Test fun pendingDoneAndRecoveryPreserveDraftAndPermitVerify() {
        val state = mutableStateOf(PiConfigurationUiState(actual = actual, catalog = catalog,
            draft = PiConfigurationDraft(actual, model, "high"), requiresReconciliation = false))
        val open = mutableStateOf(true)
        var applies = 0
        var verifies = 0
        compose.setContent {
            HapiTheme {
                Surface {
                    Column {
                        PiConfigurationRecovery(state.value, onVerify = { verifies++ }, onRetryCatalog = {}, onNewConversation = {})
                        ChatComposer(state = ComposerUiState("keep this", false, false), onTextChange = { _, _, _ -> },
                            onSend = {}, onSendSteer = {}, onAbort = {}, deliveryBlocked = piDeliveryBlocked(state.value))
                        if (open.value) PiConfigurationSheet(state.value, onDismiss = { open.value = false }, onOpenDraft = {},
                            onSelectModel = {}, onSelectEffort = {}, onApply = { applies++; state.value = state.value.copy(pending = true) },
                            onVerify = { verifies++ }, onRetryCatalog = {}, onNewConversation = {})
                    }
                }
            }
        }
        compose.onNodeWithTag("pi-config-done").performClick()
        compose.onNodeWithTag("pi-config-done").assertIsNotEnabled()
        assertEquals(1, applies)
        compose.runOnIdle { open.value = false; state.value = state.value.copy(pending = false, outcomeUnknown = true, requiresReconciliation = true) }
        compose.onNodeWithTag("pi-config-recovery").assertIsDisplayed()
        compose.onNodeWithTag("chat-composer-input").assertTextContains("keep this")
        compose.onNodeWithTag("pi-verify").performClick()
        assertEquals(1, verifies)
        assertTrue(state.value.outcomeUnknown)
    }

    @Test fun unresolvedWriteOffersAFreshConversationInsteadOfInactivityClearance() {
        val state = mutableStateOf(PiConfigurationUiState(
            actual = PiConfigurationActual(PiSelectedModel("mistral", "flash"), "off", active = false, thinking = false),
            catalog = catalog,
            outcomeUnknown = true,
            stale = true,
            result = PiConfigurationResult.Unknown("unknown", failure = PiConfigurationFailure.UnknownOutcome),
        ))
        var starts = 0
        compose.setContent {
            HapiTheme {
                Surface { PiConfigurationRecovery(state.value, onVerify = {}, onRetryCatalog = {}, onNewConversation = { starts++ }) }
            }
        }
        compose.onNodeWithTag("pi-config-recovery").assertIsDisplayed()
        // Cached inactivity no longer offers a one-tap clearance.
        compose.onNodeWithTag("pi-confirm-stopped").assertDoesNotExist()
        compose.onNodeWithTag("pi-new-conversation").performClick()
        assertEquals(1, starts)
    }

    @Test fun sevenLevelEffortPickerScrollsAtLargeText() {
        val seven = listOf("off", "minimal", "low", "medium", "high", "xhigh", "max")
        val sevenModel = PiModelSummary("seven", "level-model", "Seven Levels", reasoning = true,
            thinkingLevelMap = seven.associateWith { it })
        val identity = PiSelectedModel("seven", "level-model")
        val state = PiConfigurationUiState(
            actual = PiConfigurationActual(identity, "off", true, false),
            catalog = listOf(sevenModel),
            draft = PiConfigurationDraft(PiConfigurationActual(identity, "off", true, false), identity, "xhigh"),
            requiresReconciliation = false,
        )
        compose.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, 2f),
            ) {
                HapiTheme(darkTheme = true, dynamicColor = false) {
                    PiConfigurationSheet(state, onDismiss = {}, onOpenDraft = {}, onSelectModel = {},
                        onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {}, onNewConversation = {})
                }
            }
        }
        compose.onNodeWithTag("pi-config-effort").performScrollTo().performClick()
        seven.forEach { level ->
            compose.onNodeWithTag("pi-effort-$level").performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithTag("pi-effort-xhigh").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("pi-effort-max").performScrollTo().performClick()
        // The test fixture does not own the draft state; returning to Configure
        // proves the picker did not truncate the seventh row.
        compose.onNodeWithTag("pi-config-effort").assertIsDisplayed()
    }

    @Test fun duplicateProviderNamesAreDistinguishedInPickerAndConfigure() {
        val first = PiSelectedModel("alpha", "shared-model")
        val second = PiSelectedModel("beta", "shared-model")
        val duplicateCatalog = listOf(
            PiModelSummary("alpha", "shared-model", "Shared Name", reasoning = false),
            PiModelSummary("beta", "shared-model", "Shared Name", reasoning = false),
        )
        val actual = PiConfigurationActual(first, null, true, false)
        val state = mutableStateOf(PiConfigurationUiState(
            actual = actual,
            catalog = duplicateCatalog,
            draft = PiConfigurationDraft(actual, first, null),
            requiresReconciliation = false,
        ))
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                if (state.value.draft != null) {
                    PiConfigurationSheet(state.value, onDismiss = {}, onOpenDraft = {},
                        onSelectModel = { state.value = state.value.copy(draft = state.value.draft!!.copy(model = it)) },
                        onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {},
                        onNewConversation = {})
                }
            }
        }
        compose.onNodeWithTag("pi-config-model").performClick()
        compose.onNodeWithText("alpha · shared-model").assertIsDisplayed()
        compose.onNodeWithText("beta · shared-model").assertIsDisplayed()
        compose.onNodeWithTag("pi-model-beta/shared-model").assertIsNotSelected().performClick()
        compose.onNodeWithTag("pi-config-model").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.ContentDescription,
            listOf("Model: Shared Name · beta/shared-model"),
        ))
    }

    @Test fun pendingConfigurationOffersAccessibleStopAndSafeDismiss() {
        val thinking = actual.copy(thinking = true)
        val state = PiConfigurationUiState(
            actual = thinking,
            catalog = catalog,
            draft = PiConfigurationDraft(thinking, model, "high"),
            pending = true,
            requiresReconciliation = false,
        )
        var stops = 0
        var dismissals = 0
        compose.setContent {
            HapiTheme(darkTheme = true, dynamicColor = false) {
                PiConfigurationSheet(state, onDismiss = { dismissals++ }, onOpenDraft = {}, onSelectModel = {},
                    onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {}, onNewConversation = null,
                    onStop = { stops++ })
            }
        }
        compose.onNodeWithTag("pi-config-stop").assertIsDisplayed().performClick()
        compose.onNodeWithTag("pi-config-dismiss").assertIsDisplayed().assertTextContains("Close").performClick()
        assertEquals(1, stops)
        assertEquals(1, dismissals)
        compose.onNodeWithTag("pi-config-done").assertIsNotEnabled()
    }

    @Test fun blockedSendExposesReasonAndKeepsDraft() {
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                ChatComposer(
                    state = ComposerUiState("keep this draft", false, false),
                    onTextChange = { _, _, _ -> }, onSend = {}, onSendSteer = {}, onAbort = {},
                    deliveryBlocked = true,
                    deliveryBlockedReason = "Configuration is changing",
                )
            }
        }
        compose.onNodeWithTag("composer-primary").assertIsNotEnabled()
        compose.onNodeWithTag("composer-primary").assert(SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
            "Configuration is changing",
        ))
        compose.onNodeWithTag("chat-composer-input").assertTextContains("keep this draft")
    }


    @Test fun rejectedErrorBodyIsNeverRendered() {
        val sentinel = "Bearer sk-live-SENTINEL /home/demo/private <html><script>alert(1)</script>"
        val state = PiConfigurationUiState(
            actual = actual,
            catalog = catalog,
            draft = PiConfigurationDraft(actual, model, "high"),
            result = PiConfigurationResult.Rejected(sentinel, PiConfigurationFailure.Authentication),
            requiresReconciliation = false,
        )
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                PiConfigurationSheet(state, onDismiss = {}, onOpenDraft = {}, onSelectModel = {},
                    onSelectEffort = {}, onApply = {}, onVerify = {}, onRetryCatalog = {}, onNewConversation = {})
            }
        }
        compose.onNodeWithText("Sign in again, then verify configuration.").assertIsDisplayed()
        compose.onNodeWithText(sentinel, substring = true).assertDoesNotExist()
        compose.onNodeWithText("sk-live", substring = true).assertDoesNotExist()
        compose.onNodeWithText("<html>", substring = true).assertDoesNotExist()
    }
}
