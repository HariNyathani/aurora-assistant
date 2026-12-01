package app.hapi.companion.di

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hapi.companion.feature.newchat.LocalChatDraft
import app.hapi.companion.feature.newchat.LocalChatDraftStore
import app.hapi.protocol.wire.HapiJson
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * Local New Chat drafts over the existing drafts DataStore (never the hub
 * roster). Keys are scoped by hub so a hub switch cannot overwrite another
 * hub's draft. Corrupt entries degrade to "no draft", never crash startup.
 */
class DataStoreLocalChatDrafts(
    private val dataStore: DataStore<Preferences>,
) : LocalChatDraftStore {

    private fun key(hubUrl: String): Preferences.Key<String> =
        stringPreferencesKey("localNewChat:$hubUrl")

    override suspend fun load(hubUrl: String): LocalChatDraft? {
        val raw = dataStore.data
            .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
            .first()[key(hubUrl)]
        if (raw.isNullOrEmpty()) return null
        return try {
            HapiJson.decodeFromString(LocalChatDraft.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(draft: LocalChatDraft): Boolean = try {
        dataStore.edit {
            it[key(draft.hubUrl)] = HapiJson.encodeToString(LocalChatDraft.serializer(), draft)
        }
        true
    } catch (_: Exception) {
        false
    }

    override suspend fun clear(hubUrl: String) {
        dataStore.edit { it.remove(key(hubUrl)) }
    }
}
