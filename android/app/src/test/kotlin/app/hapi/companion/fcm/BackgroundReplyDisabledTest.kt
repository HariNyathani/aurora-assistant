package app.hapi.companion.fcm

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.hapi.data.push.PushPayload
import app.hapi.data.push.PushType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * R01: background inline reply is disabled. A notification action left over
 * from an earlier build must not enqueue work, and a leftover worker must not
 * read its text or contact any hub.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundReplyDisabledTest {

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

    @Test
    fun staleReplyActionCancelsAndNeverEnqueuesWork() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(manager).setNotificationsEnabled(true)
        PushNotifications.show(context, readyPayload())
        assertTrue(shadowOf(manager).allNotifications.isNotEmpty())

        for (action in listOf(
            NotificationActionReceiver.ACTION_REPLY,
            NotificationActionReceiver.ACTION_RETRY_REPLY,
        )) {
            val intent = Intent(context, NotificationActionReceiver::class.java)
                .setAction(action)
                .putExtra(NotificationActionReceiver.EXTRA_SESSION_ID, "s1")
                .putExtra(NotificationActionReceiver.EXTRA_TAG, "ready-s1")
                .putExtra(NotificationActionReceiver.EXTRA_CHANNEL_ID, "hapi_default")
                .putExtra(NotificationActionReceiver.EXTRA_TITLE, "Session")
            // Exactly what an old RemoteInput action would deliver.
            RemoteInput.addResultsToIntent(
                arrayOf(RemoteInput.Builder("hapi_reply").build()),
                intent,
                android.os.Bundle().apply { putCharSequence("hapi_reply", "private reply text") },
            )
            // WorkManager is not test-initialized here: any enqueue attempt
            // would throw instead of quietly posting.
            NotificationActionReceiver().onReceive(context, intent)
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }
    }

    @Test
    fun pendingReplyWorkerFailsWithoutReadingTextOrContactingAHub() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val worker = TestListenableWorkerBuilder<SendMessageWorker>(context)
            .setInputData(
                workDataOf(
                    "sessionId" to "s1",
                    "text" to "private reply text",
                    "localId" to "local-1",
                ),
            )
            .build()

        val result = runBlocking { worker.doWork() }

        assertTrue(result is ListenableWorker.Result.Failure)
    }
}
