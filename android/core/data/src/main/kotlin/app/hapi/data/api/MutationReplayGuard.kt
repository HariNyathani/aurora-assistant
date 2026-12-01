package app.hapi.data.api

import java.io.IOException
import java.net.ProtocolException
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Per-call state for a configuration mutation that must reach the hub at most
 * once. OkHttp retries a body-bearing POST after connection loss (repeatable
 * bodies) and after `503`/`408` follow-ups (`Retry-After: 0`); a replayed
 * configuration POST can re-apply a model default or overwrite a newer change.
 *
 * The request carries one of these as a tag; [MutationReplayInterceptor] sees
 * every network attempt and blocks every retry, including the authenticator's
 * `401` follow-up. A mutation is one application transmission: an `401` after
 * it was sent may come from an intermediary that already forwarded it, so
 * retrying it could apply the change twice. [MutationAuthPreflightInterceptor]
 * refreshes the token before the single transmission instead. Ordinary reads
 * are not tagged and keep their silent re-auth retry.
 */
internal class MutationReplayGuard {
    var attempts: Int = 0
    var prior: MutationPriorResponse? = null
}

/** What the hub last told us, replayed to the caller instead of re-sending. */
internal data class MutationPriorResponse(
    val status: Int,
    val message: String,
    val body: String?,
    val contentType: String?,
)

/** Thrown by [MutationReplayInterceptor]; [HapiApi] turns it into [ApiError]. */
class MutationReplayBlockedException internal constructor(
    internal val prior: MutationPriorResponse?,
) : ProtocolException(
    "Configuration request was not replayed after an ambiguous response" +
        (prior?.status?.let { " (HTTP $it)" } ?: ""),
)

/**
 * No valid token could be obtained *before* the tagged mutation was sent, so
 * the write definitely did not reach the hub. It is a pre-dispatch failure,
 * not an ambiguous outcome.
 */
class MutationAuthUnavailableException() : IOException(
    "Authentication could not be refreshed before sending the configuration change",
)

/**
 * Application interceptor: refresh the JWT before a tagged mutation is
 * transmitted, so the single allowed attempt carries a fresh token instead of
 * relying on a retry. It runs before [AuthInterceptor], which then keeps the
 * header this interceptor set. A refresh failure throws
 * [MutationAuthUnavailableException] with nothing sent; ordinary reads skip
 * this path and keep the authenticator's `401` retry.
 */
internal class MutationAuthPreflightInterceptor(
    private val refresh: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.tag(MutationReplayGuard::class.java) == null) return chain.proceed(request)
        val jwt = refresh() ?: throw MutationAuthUnavailableException()
        return chain.proceed(
            request.newBuilder().header("Authorization", "Bearer $jwt").build()
        )
    }
}

/**
 * Network interceptor: exactly one application transmission per tagged
 * mutation. Every OkHttp follow-up (auth retry, redirect, retryable status)
 * replays the first response instead of sending the mutation again.
 *
 * It is deliberately a *network* interceptor because those retries pass
 * through [okhttp3.internal.http.RetryAndFollowUpInterceptor] below
 * application interceptors.
 */
internal class MutationReplayInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val guard = request.tag(MutationReplayGuard::class.java) ?: return chain.proceed(request)
        val (attempt, prior) = synchronized(guard) {
            guard.attempts += 1
            guard.attempts to guard.prior
        }
        if (attempt > 1) throw MutationReplayBlockedException(prior)
        val response = chain.proceed(request)
        synchronized(guard) {
            guard.prior = response.snapshot()
        }
        return response
    }

    private fun Response.snapshot(): MutationPriorResponse = MutationPriorResponse(
        status = code,
        message = message,
        body = peekBody(MAX_CAPTURE_BYTES).string(),
        contentType = header("Content-Type"),
    )

    private companion object {
        /** Error envelopes are small; bound the capture to avoid buffering successes. */
        const val MAX_CAPTURE_BYTES = 64L * 1024
    }
}
