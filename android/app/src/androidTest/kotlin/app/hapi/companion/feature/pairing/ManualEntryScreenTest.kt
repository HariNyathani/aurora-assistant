package app.hapi.companion.feature.pairing

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.StateRestorationTester
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.hapi.companion.ui.theme.HapiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** R04: reusable pairing secrets never enter saved instance state. */
@OptIn(ExperimentalTestApi::class)
class ManualEntryScreenTest {

    private fun androidx.compose.ui.test.ComposeUiTest.editableText(tag: String): String =
        onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun hubUrlSurvivesRecreationButAccessTokenAndCfSecretDoNot() = runComposeUiTest {
        val restoration = StateRestorationTester(this)
        restoration.setContent {
            HapiTheme {
                ManualEntryScreen(
                    state = PairingUiState.Idle,
                    onPair = { _, _, _, _ -> },
                    onBack = {},
                    onDismissError = {},
                )
            }
        }
        onNodeWithTag("pairing-hub-url").performTextInput("https://hub.example")
        onNodeWithTag("pairing-token").performTextInput("hapi-access-token-SYNTHETIC")
        onNodeWithTag("pairing-cf-secret").performTextInput("cf-client-secret-SYNTHETIC")
        // Masked in the semantics tree (and on screen): bullets, not the token.
        val maskedToken = editableText("pairing-token")
        assertTrue(maskedToken.isNotEmpty())
        assertTrue(maskedToken.all { it == '\u2022' })
        assertTrue(!maskedToken.contains("hapi-access-token"))

        restoration.emulateSaveAndRestore()

        // Non-secret navigation context is restored for usability…
        assertEquals("https://hub.example", editableText("pairing-hub-url"))
        // …reusable credentials are not.
        assertEquals("", editableText("pairing-token"))
        assertEquals("", editableText("pairing-cf-secret"))
    }
}
