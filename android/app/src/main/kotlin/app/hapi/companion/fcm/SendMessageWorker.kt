package app.hapi.companion.fcm

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Legacy background inline reply worker. Milestone 2C disables background
 * replies, so any work item left over from an earlier build resolves as a
 * failure without reading its input or contacting any hub. Kept registered so
 * an already-enqueued job can terminate instead of waiting on a missing
 * worker class.
 */
class SendMessageWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = Result.failure()
}
