package app.hapi.companion.feature.chat

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PiSessionGateTest {
    @Test fun `overlapping Pi delivery attempts are serialized`() {
        val gate = PiSessionGate()
        assertTrue(gate.beginConfiguration(reconcile = true, requireVerified = true))
        gate.finishConfiguration(unknown = false, reconciled = true)
        assertTrue(gate.beginDelivery(requireVerified = true))
        assertFalse(gate.beginDelivery(requireVerified = true))
        gate.endDelivery()
        assertTrue(gate.beginDelivery(requireVerified = true))
        gate.endDelivery()
    }

    @Test fun `non Pi delivery and configuration retain existing concurrency`() {
        val gate = PiSessionGate()
        assertTrue(gate.beginDelivery(requireVerified = false))
        assertTrue(gate.beginDelivery(requireVerified = false))
        assertTrue(gate.beginConfiguration(reconcile = false, requireVerified = false))
        gate.finishConfiguration(unknown = false)
        gate.endDelivery()
        gate.endDelivery()
    }
}
