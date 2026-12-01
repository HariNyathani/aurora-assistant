package app.hapi.companion.fcm

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.hapi.data.push.PushPayload
import app.hapi.data.push.PushType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushNotificationsTest {

    private fun readyPayload() = PushPayload(
        type = PushType.READY,
        rawType = "ready",
        sessionId = "s1",
        sessionName = "Session",
        url = null,
        title = "Session",
        body = "Turn complete",
        requestId = null,
        severity = null,
        contractVersion = null,
        notifySummary = null,
        tag = null,
    )

    @Test fun readyNotificationHasNoReplyInputAndKeepsTapToOpen() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)

        PushNotifications.show(context, readyPayload())

        val posted = shadowOf(manager).allNotifications.single()
        // R01: no action may carry reply text back to a hub.
        assertTrue(posted.actions.orEmpty().none { action -> !action.remoteInputs.isNullOrEmpty() })
        assertTrue(posted.actions.orEmpty().none { action ->
            action.title.toString().contains("reply", ignoreCase = true)
        })
        // Tap-to-open and the ordinary Dismiss affordance remain.
        assertNotNull(posted.contentIntent)
        assertTrue(posted.actions.orEmpty().any { action -> action.title.toString() == "Dismiss" })
    }

    @Test fun actionResultsNeverOfferARetryReply() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)

        PushNotifications.showActionResult(
            context = context,
            tag = "ready-s1",
            sessionId = "s1",
            channelId = "hapi_default",
            title = "Session",
            text = "Reply paused.",
            autoExpire = false,
        )

        val posted = shadowOf(manager).allNotifications.single()
        assertTrue(posted.actions.orEmpty().isEmpty())
        assertFalse(posted.actions.orEmpty().any { it.title.toString().contains("retry", ignoreCase = true) })
    }
}
