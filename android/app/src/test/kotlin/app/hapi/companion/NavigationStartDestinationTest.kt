package app.hapi.companion

import app.hapi.companion.di.LaunchRequestTracker
import app.hapi.companion.di.isLauncherAction
import app.hapi.companion.di.shouldRequestLauncherReset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavigationStartDestinationTest {
    @Test
    fun `paired app lands on New Chat, unpaired app on pairing`() {
        assertEquals(Routes.NEW_CHAT, defaultStartDestination("https://hub.example"))
        assertEquals(Routes.PAIRING, defaultStartDestination(null))
    }

    @Test
    fun `launcher requests are consumed once and reset with the process`() {
        val tracker = LaunchRequestTracker()
        assertFalse(tracker.consume(), "no request yet")
        tracker.request()
        assertTrue(tracker.consume(), "first launcher request must navigate")
        assertFalse(tracker.consume(), "same request must not replay on recomposition")
        tracker.request()
        assertTrue(tracker.consume(), "a later launcher tap must navigate again")

        // Process death creates a fresh tracker; a stale saved watermark used
        // to suppress the first request after restart.
        val restarted = LaunchRequestTracker()
        restarted.request()
        assertTrue(restarted.consume())
    }

    @Test
    fun `launcher create requests reset except for configuration recreation`() {
        assertTrue(shouldRequestLauncherReset("android.intent.action.MAIN", false))
        assertFalse(shouldRequestLauncherReset("android.intent.action.MAIN", true))
        assertFalse(shouldRequestLauncherReset("android.intent.action.SEND", false))
        assertFalse(shouldRequestLauncherReset(null, false))
    }

    @Test
    fun `only ACTION_MAIN is a launcher action`() {
        assertTrue(isLauncherAction("android.intent.action.MAIN"))
        assertFalse(isLauncherAction("app.hapi.companion.OPEN_SESSION"))
        assertFalse(isLauncherAction("android.intent.action.SEND"))
        assertFalse(isLauncherAction("android.intent.action.VIEW"))
        assertFalse(isLauncherAction(null))
    }
}
