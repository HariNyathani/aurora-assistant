package app.hapi.companion.feature.chat.composer

import app.hapi.companion.feature.chat.ComposerUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PiComposerGateTest {
    @Test fun `blocked Pi send remains disabled while draft is preserved`() {
        val draft = ComposerUiState("keep me", isSending = false, canSteer = false)
        val gate = composerSendGate(draft, emptyList(), deliveryBlocked = true)
        assertEquals(ComposerPrimaryAction.Send, gate.action)
        assertFalse(gate.canSubmit)
        assertEquals("keep me", draft.text)
    }
    @Test fun `stop remains available with a blocked draft during generation`() {
        val draft = ComposerUiState("keep me", isSending = false, canSteer = true)
        val gate = composerSendGate(draft, emptyList(), deliveryBlocked = true)
        assertEquals(ComposerPrimaryAction.Stop, gate.action)
        assertFalse(gate.canSubmit)
        assertTrue(composerSendGate(draft, emptyList()).canSubmit)
    }
}
