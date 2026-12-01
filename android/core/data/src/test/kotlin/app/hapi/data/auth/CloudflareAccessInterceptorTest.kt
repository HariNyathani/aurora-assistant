package app.hapi.data.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import app.hapi.protocol.wire.HapiJson
import kotlin.test.assertTrue
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class CloudflareAccessInterceptorTest {

    private val credentials = CloudflareAccessCredentials(
        clientId = "client-id",
        clientSecret = "client-secret",
    )

    @Test
    fun `adds access headers only to the configured hub origin`() {
        val hub = MockWebServer()
        val unrelated = MockWebServer()
        hub.start()
        unrelated.start()
        try {
            hub.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            unrelated.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val client = OkHttpClient.Builder()
                .addInterceptor(CloudflareAccessInterceptor(hub.url("/"), credentials))
                .followRedirects(false)
                .build()

            client.newCall(Request.Builder().url(hub.url("/health")).build())
                .execute()
                .use { response -> assertEquals(200, response.code) }

            val hubRequest = hub.takeRequest()
            assertEquals("client-id", hubRequest.getHeader(CloudflareAccessInterceptor.HEADER_CLIENT_ID))
            assertEquals("client-secret", hubRequest.getHeader(CloudflareAccessInterceptor.HEADER_CLIENT_SECRET))

            client.newCall(Request.Builder().url(unrelated.url("/health")).build())
                .execute()
                .use { response -> assertEquals(200, response.code) }

            val unrelatedRequest = unrelated.takeRequest()
            assertNull(unrelatedRequest.getHeader(CloudflareAccessInterceptor.HEADER_CLIENT_ID))
            assertNull(unrelatedRequest.getHeader(CloudflareAccessInterceptor.HEADER_CLIENT_SECRET))
        } finally {
            hub.shutdown()
            unrelated.shutdown()
        }
    }

    @Test
    fun `does not follow an access redirect to another origin`() {
        val hub = MockWebServer()
        val login = MockWebServer()
        hub.start()
        login.start()
        try {
            hub.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", login.url("/cdn-cgi/access/login").toString()),
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(CloudflareAccessInterceptor(hub.url("/"), credentials))
                .followRedirects(false)
                .build()

            client.newCall(Request.Builder().url(hub.url("/health")).build())
                .execute()
                .use { response -> assertEquals(302, response.code) }

            assertEquals(0, login.requestCount)
        } finally {
            hub.shutdown()
            login.shutdown()
        }
    }


    @Test
    fun `cloudflare fields round trip through encrypted credential JSON`() {
        val stored = HubCredentials(
            hubUrl = "https://pi.example.com",
            accessToken = "hub-token",
            cfAccessClientId = "client-id",
            cfAccessClientSecret = "client-secret",
        )
        val decoded = HapiJson.decodeFromString<HubCredentials>(HapiJson.encodeToString(stored))
        assertEquals("client-id", decoded.cfAccessClientId)
        assertEquals("client-secret", decoded.cfAccessClientSecret)
        assertEquals(credentials, decoded.cloudflareAccess)
        assertTrue(!decoded.toString().contains("client-secret"))
    }

    @Test
    fun `credential toString never contains the secrets`() {
        val rendered = credentials.toString()
        assertTrue(!rendered.contains("client-id"))
        assertTrue(!rendered.contains("client-secret"))
        assertTrue(rendered.contains("redacted"))
    }
}
