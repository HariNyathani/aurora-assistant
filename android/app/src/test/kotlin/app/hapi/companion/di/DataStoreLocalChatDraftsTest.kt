package app.hapi.companion.di

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import app.hapi.companion.feature.newchat.LocalChatDraft
import app.hapi.companion.feature.newchat.LocalDraftAttachment
import app.hapi.protocol.wire.PiSelectedModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DataStoreLocalChatDraftsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `draft round-trips per hub including text attachments and model`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "drafts.preferences_pb")
            }
            val store = DataStoreLocalChatDrafts(dataStore)
            assertNull(store.load("https://a.example"))

            val draft = LocalChatDraft(
                hubUrl = "https://a.example",
                text = "local draft",
                attachments = listOf(
                    LocalDraftAttachment("a1", "content://doc/1", "one.txt", "text/plain", 7),
                ),
                model = PiSelectedModel("mistral", "flash"),
                effort = "high",
                machineId = "m1",
                workspace = "/home/demo/aurora-workspace",
            )
            store.save(draft)
            assertEquals(draft, store.load("https://a.example"))
            // A second hub never sees or overwrites the first hub's draft.
            assertNull(store.load("https://b.example"))
            store.save(LocalChatDraft(hubUrl = "https://b.example", text = "other hub"))
            assertEquals(draft, store.load("https://a.example"))

            store.clear("https://a.example")
            assertNull(store.load("https://a.example"))
            assertEquals("other hub", store.load("https://b.example")?.text)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test fun `corrupt draft degrades to no draft instead of crashing`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "drafts.preferences_pb")
            }
            dataStore.edit {
                it[androidx.datastore.preferences.core.stringPreferencesKey("localNewChat:https://a.example")] = "{not json"
            }
            assertNull(DataStoreLocalChatDrafts(dataStore).load("https://a.example"))
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }
}
