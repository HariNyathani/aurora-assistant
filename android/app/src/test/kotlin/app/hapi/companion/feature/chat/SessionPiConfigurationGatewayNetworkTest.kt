package app.hapi.companion.feature.chat

import app.hapi.data.HubSession
import app.hapi.data.auth.AuthEvents
import app.hapi.data.auth.CredentialStore
import app.hapi.data.auth.HubCredentials
import app.hapi.data.auth.InMemoryCredentialStore
import app.hapi.data.store.SessionStore
import app.hapi.protocol.wire.PiSelectedModel
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class SessionPiConfigurationGatewayNetworkTest {
    @Test fun `gateway uses the real authenticated hub session and session store`() = runBlocking {
        val server = MockWebServer()
        server.start()
        // The data module's internal HttpUrl constructor is its established
        // loopback-test seam. Public production construction still requires HTTPS.
        val constructor = HubSession::class.java.getConstructor(
            HttpUrl::class.java, CredentialStore::class.java, AuthEvents::class.java,
            File::class.java, java.lang.Long.TYPE,
        )
        val hubUrl = server.url("/").toString().removeSuffix("/")
        fun enc(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray())
        val jwt = "${enc("{}")}.${enc("{\"uid\":1,\"ns\":\"default\",\"exp\":4102444800}")}.signature"
        val credentials = InMemoryCredentialStore().apply {
            set(HubCredentials(hubUrl = hubUrl, accessToken = "test-token", jwt = jwt,
                cfAccessClientId = "test-access-id", cfAccessClientSecret = "test-access-secret"))
        }
        val hub = constructor.newInstance(server.url("/"), credentials, null, null, 0L)
        try {
            fun enqueue(body: String) = server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
            enqueue("""{"session":{"id":"s1","namespace":"default","seq":1,"createdAt":1,"updatedAt":1,"active":true,"metadata":{"path":"/workspace","host":"host","flavor":"pi","piSelectedModel":{"provider":"mistral","modelId":"flash"}},"metadataVersion":1,"agentStateVersion":1,"thinking":false,"thinkingAt":0,"model":"flash","effort":"off"}}""")
            enqueue("""{"success":true,"availableModels":[{"provider":"mistral","modelId":"flash","reasoning":true,"thinkingLevelMap":{"off":"none"}}]}""")
            enqueue("""{"success":true,"model":{"provider":"mistral","modelId":"flash"},"thinkingLevel":"off","isStreaming":false}""")
            enqueue("""{"ok":true}""")
            enqueue("""{"ok":true}""")
            val gateway = SessionPiConfigurationGateway("s1", hub.api, SessionStore(hub.api, this))
            assertEquals(PiSelectedModel("mistral", "flash"), gateway.readActual().model)
            assertEquals("mistral", gateway.readCatalog().single().provider)
            val effective = gateway.readEffective()
            assertEquals(PiSelectedModel("mistral", "flash"), effective.model)
            assertEquals("off", effective.effort)
            gateway.setModel(PiSelectedModel("mistral", "flash"))
            gateway.setEffort("high")
            val requests = (1..5).map { assertNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
            assertEquals(listOf("/api/sessions/s1", "/api/sessions/s1/pi-models", "/api/sessions/s1/pi-state", "/api/sessions/s1/model", "/api/sessions/s1/effort"), requests.map { it.path })
            requests.forEach {
                assertEquals("Bearer $jwt", it.getHeader("Authorization"))
                assertEquals("test-access-id", it.getHeader("CF-Access-Client-Id"))
                assertEquals("test-access-secret", it.getHeader("CF-Access-Client-Secret"))
            }
            assertEquals("""{"model":{"provider":"mistral","modelId":"flash"}}""", requests[3].body.readUtf8())
            assertEquals("""{"effort":"high"}""", requests[4].body.readUtf8())
        } finally {
            hub.close()
            server.shutdown()
        }
    }
}
