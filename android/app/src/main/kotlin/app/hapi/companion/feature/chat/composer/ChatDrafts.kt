package app.hapi.companion.feature.chat.composer

/**
 * Per-session composer draft persistence (B-M3a). Production backing is a
 * Preferences DataStore ([app.hapi.companion.di.DataStoreChatDrafts], keys
 * scoped by hub); tests use an in-memory map.
 */
interface ChatDrafts {
    /** The saved draft, or null when none. */
    suspend fun load(sessionId: String): String?

    /** Persist [text]; blank clears the key. */
    suspend fun save(sessionId: String, text: String)

    suspend fun clear(sessionId: String)

    /**
     * Clear only when the stored draft is still [expected]. A send stages its
     * snapshot before this runs; text typed after the send began must not be
     * discarded (R12). Defaults to a non-atomic compare+clear for fakes;
     * production overrides it inside one DataStore transaction.
     */
    suspend fun clearIfUnchanged(sessionId: String, expected: String): Boolean {
        if (load(sessionId) != expected.takeIf { it.isNotBlank() }) return false
        clear(sessionId)
        return true
    }

    /** Resume/reopen returned a different id: carry the draft across. */
    suspend fun move(fromSessionId: String, toSessionId: String)

    /** Append once, atomically persisting both the draft and the handoff receipt. */
    suspend fun appendSharedText(sessionId: String, requestId: String, currentText: String, text: String): String
}

fun appendSharedText(current: String, shared: String): String = when {
    shared.isBlank() -> current
    current.isBlank() -> shared
    else -> "${current.trimEnd()}\n$shared"
}
