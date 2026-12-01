package app.hapi.companion.di

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hapi.companion.feature.newchat.FirstSendRecord
import app.hapi.companion.feature.newchat.FirstSendStage
import app.hapi.protocol.wire.PiSelectedModel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class DataStoreFirstSendJournalTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `first-send journal round-trips per hub and clears`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "drafts.preferences_pb")
            }
            val journal = DataStoreFirstSendJournal(dataStore)
            assertNull(journal.load("https://a.example"))
            val record = FirstSendRecord(
                hubUrl = "https://a.example",
                localId = "local-1",
                machineId = "m1",
                workspace = "/workspace",
                agent = "pi",
                model = PiSelectedModel("mistral", "flash"),
                effort = "high",
                text = "hello",
                attachments = emptyList(),
                stage = FirstSendStage.Spawned,
                sessionId = "session-1",
            )
            assertTrue(journal.save(record))
            assertEquals(record, journal.load("https://a.example"))
            assertNull(journal.load("https://b.example"))
            journal.clear("https://a.example")
            assertNull(journal.load("https://a.example"))
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test fun `corrupt journal degrades to no record`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "drafts.preferences_pb")
            }
            dataStore.edit {
                it[stringPreferencesKey("firstSend:https://a.example")] = "{broken"
            }
            assertNull(DataStoreFirstSendJournal(dataStore).load("https://a.example"))
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }
}
