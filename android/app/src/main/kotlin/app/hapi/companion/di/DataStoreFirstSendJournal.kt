package app.hapi.companion.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hapi.companion.feature.newchat.FirstSendRecord
import app.hapi.companion.feature.newchat.FirstSendStore
import app.hapi.protocol.wire.HapiJson
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * Per-hub durable first-send journal over the existing drafts DataStore.
 * [save] reports publication failure so the caller never starts a spawn it
 * cannot recover (R12).
 */
class DataStoreFirstSendJournal(
    private val dataStore: DataStore<Preferences>,
) : FirstSendStore {

    private fun key(hubUrl: String): Preferences.Key<String> =
        stringPreferencesKey("firstSend:$hubUrl")

    override suspend fun load(hubUrl: String): FirstSendRecord? {
        val raw = dataStore.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .first()[key(hubUrl)]
        if (raw.isNullOrEmpty()) return null
        return try {
            HapiJson.decodeFromString(FirstSendRecord.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(record: FirstSendRecord): Boolean = try {
        dataStore.edit {
            it[key(record.hubUrl)] = HapiJson.encodeToString(FirstSendRecord.serializer(), record)
        }
        true
    } catch (_: IOException) {
        false
    } catch (_: Exception) {
        false
    }

    override suspend fun clear(hubUrl: String) {
        dataStore.edit { it.remove(key(hubUrl)) }
    }
}
