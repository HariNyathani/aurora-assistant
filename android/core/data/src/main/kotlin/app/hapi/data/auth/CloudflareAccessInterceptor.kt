package app.hapi.data.auth

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Adds Cloudflare Access service-token headers to requests for exactly one hub
 * origin. Requests to every other scheme/host/port pass through untouched.
 *
 * The clients that install this interceptor also disable redirect following:
 * an Access login redirect must surface as a clear error, never be followed to
 * another origin with the service token still attached.
 *
 * Secrets are never logged and [CloudflareAccessCredentials.toString] redacts
 * both values.
 */
class CloudflareAccessInterceptor(
    private val hubOrigin: HttpUrl,
    private val credentials: CloudflareAccessCredentials,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!sameOrigin(request.url, hubOrigin)) return chain.proceed(request)
        return chain.proceed(
            request.newBuilder()
                .header(HEADER_CLIENT_ID, credentials.clientId)
                .header(HEADER_CLIENT_SECRET, credentials.clientSecret)
                .build(),
        )
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    companion object {
        const val HEADER_CLIENT_ID: String = "CF-Access-Client-Id"
        const val HEADER_CLIENT_SECRET: String = "CF-Access-Client-Secret"
    }
}
