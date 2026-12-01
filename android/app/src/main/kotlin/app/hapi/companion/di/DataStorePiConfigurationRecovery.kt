package app.hapi.companion.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.hapi.companion.feature.chat.PiConfigurationRecoveryStore
import app.hapi.companion.feature.chat.PiMutationStage
import app.hapi.companion.feature.chat.PiUnresolvedMutation
import app.hapi.protocol.wire.HapiJson
import app.hapi.protocol.wire.PiSelectedModel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Process-wide journal for unresolved Pi configuration mutations. */
internal val Context.piConfigurationRecoveryDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "pi_config_recovery")

/**
 * [PiConfigurationRecoveryStore] over Preferences, keys scoped
 * `piUnresolved:<hub>:<session>`. The encoded record contains the requested
 * pair, stage and baseline only — never a token, JWT or Access secret.
 */
class DataStorePiConfigurationRecoveryStore(
    private val dataStore: DataStore<Preferences>,
    private val hubKey: String,
) : PiConfigurationRecoveryStore {

    private fun key(sessionId: String): Preferences.Key<String> =
        stringPreferencesKey("piUnresolved:$hubKey:$sessionId")

    override suspend fun load(sessionId: String): PiUnresolvedMutation? {
        val text = dataStore.data.first()[key(sessionId)] ?: return null
        return try {
            decode(text)
        } catch (_: Exception) {
            // A corrupt record is still an unresolved mutation; callers must
            // fail closed rather than assume there was none.
            PiUnresolvedMutation(
                stage = PiMutationStage.None,
                requested = PiSelectedModel("", ""),
                requestedEffort = null,
                baselineModel = null,
                baselineEffort = null,
                recordedAtMs = 0,
            )
        }
    }

    override suspend fun save(sessionId: String, record: PiUnresolvedMutation) {
        dataStore.edit { prefs -> prefs[key(sessionId)] = encode(record) }
    }

    override suspend fun clear(sessionId: String) {
        dataStore.edit { prefs -> prefs.remove(key(sessionId)) }
    }

    private fun encode(record: PiUnresolvedMutation): String = buildJsonObject {
        put("stage", record.stage.name)
        put("provider", record.requested.provider)
        put("modelId", record.requested.modelId)
        put("effort", record.requestedEffort)
        put("baselineProvider", record.baselineModel?.provider)
        put("baselineModelId", record.baselineModel?.modelId)
        put("baselineEffort", record.baselineEffort)
        put("recordedAtMs", record.recordedAtMs)
    }.toString()

    private fun decode(text: String): PiUnresolvedMutation {
        val obj = HapiJson.parseToJsonElement(text).jsonObject
        fun string(name: String): String? = obj[name]?.jsonPrimitive?.contentOrNull
        val stage = string("stage")?.let { runCatching { PiMutationStage.valueOf(it) }.getOrNull() }
            ?: PiMutationStage.None
        val provider = string("provider").orEmpty()
        val modelId = string("modelId").orEmpty()
        val baselineProvider = string("baselineProvider")
        val baselineModelId = string("baselineModelId")
        return PiUnresolvedMutation(
            stage = stage,
            requested = PiSelectedModel(provider, modelId),
            requestedEffort = string("effort"),
            baselineModel = if (baselineProvider != null && baselineModelId != null) {
                PiSelectedModel(baselineProvider, baselineModelId)
            } else {
                null
            },
            baselineEffort = string("baselineEffort"),
            recordedAtMs = string("recordedAtMs")?.toLongOrNull() ?: 0,
        )
    }
}
