package app.hapi.companion.di

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hapi.companion.feature.chat.PiMutationStage
import app.hapi.companion.feature.chat.PiUnresolvedMutation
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

class DataStorePiConfigurationRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `unresolved intent survives store recreation and is scoped by hub`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "pi-recovery.preferences_pb")
            }
            val intent = PiUnresolvedMutation(
                stage = PiMutationStage.Effort,
                requested = PiSelectedModel("provider-b", "model-b"),
                requestedEffort = "high",
                baselineModel = PiSelectedModel("provider-a", "model-a"),
                baselineEffort = "off",
                recordedAtMs = 123,
            )
            DataStorePiConfigurationRecoveryStore(store, "https://a.example").save("session", intent)

            // A new instance models process/holder recreation.
            val restored = DataStorePiConfigurationRecoveryStore(store, "https://a.example").load("session")
            assertEquals(intent, restored)

            val otherHub = DataStorePiConfigurationRecoveryStore(store, "https://b.example")
            assertNull(otherHub.load("session"))

            DataStorePiConfigurationRecoveryStore(store, "https://a.example").clear("session")
            assertNull(DataStorePiConfigurationRecoveryStore(store, "https://a.example").load("session"))
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test fun `corrupt journal fails closed as unresolved`() = runTest {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) {
                File(tmp.root, "pi-recovery-corrupt.preferences_pb")
            }
            val writable = DataStorePiConfigurationRecoveryStore(store, "https://a.example")
            writable.save("session", PiUnresolvedMutation(
                stage = PiMutationStage.Model,
                requested = PiSelectedModel("p", "m"),
                requestedEffort = null,
                baselineModel = null,
                baselineEffort = null,
                recordedAtMs = 0,
            ))
            // Overwrite the same key with malformed JSON.
            store.updateData { prefs ->
                prefs.toMutablePreferences().apply {
                    this[stringPreferencesKey("piUnresolved:https://a.example:session")] = "{not json"
                }
            }
            val restored = writable.load("session")
            assertEquals(PiMutationStage.None, restored?.stage)
            assertEquals(PiSelectedModel("", ""), restored?.requested)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }
}
