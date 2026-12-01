package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.PiSelectedModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PiDeliveryAdmissionTest {
    private val hub = "https://hub.example"
    private val session = "session-1"

    private fun unresolved() = PiUnresolvedMutation(
        stage = PiMutationStage.Effort,
        requested = PiSelectedModel("p", "m"),
        requestedEffort = "high",
        baselineModel = PiSelectedModel("p", "m"),
        baselineEffort = "off",
        recordedAtMs = 1,
    )

    @Test fun `pending configuration blocks chat and worker permits`() = runTest {
        val admission = PiDeliveryAdmission.inMemory()
        val gate = admission.gate(hub, session)
        gate.markVerified()
        assertTrue(gate.beginConfiguration(reconcile = false, requireVerified = true))

        assertFalse(admission.canAttemptDelivery(hub, session))
        assertNull(admission.tryAcquireChatDelivery(hub, session))
        assertIs<PiAdmissionDecision.ConfigurationPending>(
            admission.tryAcquireWorkerDelivery(hub, session),
        )

        gate.finishConfiguration(unknown = false, reconciled = true)
        assertTrue(admission.canAttemptDelivery(hub, session))
        val permit = admission.tryAcquireChatDelivery(hub, session)
        assertNotNull(permit)
        permit.release()
    }

    @Test fun `durable unresolved record blocks after process recreation`() = runTest {
        val store = InMemoryPiConfigurationRecoveryStore()
        store.save(session, unresolved())
        val otherStore = InMemoryPiConfigurationRecoveryStore()
        // A fresh admission models process death: only the journal survives.
        val admission = PiDeliveryAdmission { hubUrl -> if (hubUrl == hub) store else otherStore }

        assertIs<PiAdmissionDecision.Unresolved>(
            admission.tryAcquireWorkerDelivery(hub, session),
        )
        assertNull(admission.tryAcquireChatDelivery(hub, session))
        assertFalse(admission.canAttemptDelivery(hub, session))

        // A different hub/session is independent.
        val other = admission.tryAcquireWorkerDelivery("https://other.example", session)
        assertIs<PiAdmissionDecision.Admitted>(other)
        other.permit.release()
    }

    @Test fun `clearing the journal restores worker admission`() = runTest {
        val store = InMemoryPiConfigurationRecoveryStore()
        store.save(session, unresolved())
        val admission = PiDeliveryAdmission { store }
        assertIs<PiAdmissionDecision.Unresolved>(admission.tryAcquireWorkerDelivery(hub, session))

        store.clear(session)
        admission.clearUnresolved(hub, session)
        admission.markVerified(hub, session)
        val admitted = admission.tryAcquireWorkerDelivery(hub, session)
        assertIs<PiAdmissionDecision.Admitted>(admitted)
        admitted.permit.release()
    }

    @Test fun `worker permit excludes a concurrent configuration until release`() = runTest {
        val admission = PiDeliveryAdmission.inMemory()
        val admitted = admission.tryAcquireWorkerDelivery(hub, session)
        assertIs<PiAdmissionDecision.Admitted>(admitted)
        val gate = admission.gate(hub, session)
        gate.markVerified()
        assertFalse(gate.beginConfiguration(reconcile = false, requireVerified = true))
        admitted.permit.release()
        assertTrue(gate.beginConfiguration(reconcile = false, requireVerified = true))
        gate.finishConfiguration(unknown = false, reconciled = true)
    }

    @Test fun `permit release does not leak a delivery count`() = runTest {
        val admission = PiDeliveryAdmission.inMemory()
        repeat(3) {
            val permit = admission.tryAcquireChatDelivery(hub, session)
            assertNotNull(permit)
            permit.release()
        }
        val gate = admission.gate(hub, session)
        gate.markVerified()
        assertTrue(gate.beginConfiguration(reconcile = false, requireVerified = true))
        gate.finishConfiguration(unknown = false, reconciled = true)
    }
}
