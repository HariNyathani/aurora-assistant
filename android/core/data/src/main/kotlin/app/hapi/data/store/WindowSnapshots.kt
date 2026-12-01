package app.hapi.data.store

import app.hapi.protocol.window.MessageStatus
import app.hapi.protocol.window.PersistedMessageWindow
import app.hapi.protocol.wire.HapiJson
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Per-session message-window snapshots on disk: one JSON file per session in
 * [dir], written atomically (unique temp file + fsync + rename — the same
 * guarantee `android.util.AtomicFile` provides, hand-rolled here so plain JVM
 * unit tests can exercise it), pruned LRU to [maxSessions] files.
 *
 * Mirrors the web's `sessionStorage` persistence of
 * `PersistedMessageWindowState` (key `hapi:message-window:v2:`): messages +
 * cursors + epoch for instant cold-start rendering; `hydrate` in
 * `MessageWindowLogic` restores interrupted send states and flags stale
 * snapshots for a latest reset.
 *
 * Publication contract (R12): every result is checked. A failed write keeps
 * the previous file intact and reports `false`; a snapshot containing a
 * `Sending`/`Indeterminate` row is never pruned as an LRU victim, because that
 * row is the only remaining copy of an unresolved message.
 */
class WindowSnapshots(
    private val dir: File,
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS,
    private val json: Json = HapiJson,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Serializes publication for this directory (unique temp names still allow overlap). */
    private val saveMutex = Mutex()

    suspend fun save(sessionId: String, snapshot: PersistedMessageWindow): Boolean = withContext(io) {
        saveMutex.withLock {
            val target = fileFor(sessionId)
            dir.mkdirs()
            var temp: File? = null
            try {
                val bytes = json.encodeToString(PersistedMessageWindow.serializer(), snapshot).toByteArray()
                temp = Files.createTempFile(dir.toPath(), target.name, TEMP_SUFFIX).toFile()
                FileOutputStream(temp).use { stream ->
                    stream.write(bytes)
                    stream.fd.sync()
                }
                replace(temp, target)
                temp = null
                prune()
                true
            } catch (_: Exception) {
                // Keep the last good target: never delete it before the new
                // file is in place.
                temp?.delete()
                false
            }
        }
    }

    suspend fun load(sessionId: String): PersistedMessageWindow? = withContext(io) {
        val file = fileFor(sessionId)
        if (!file.isFile) return@withContext null
        try {
            val snapshot = json.decodeFromString(PersistedMessageWindow.serializer(), file.readText())
            // Touch for LRU recency: reading a snapshot marks the session live.
            file.setLastModified(System.currentTimeMillis())
            snapshot
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    suspend fun delete(sessionId: String): Boolean = withContext(io) {
        val file = fileFor(sessionId)
        !file.exists() || file.delete()
    }

    private fun replace(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /**
     * Drop the least-recently-written files beyond [maxSessions]. Files whose
     * snapshot still holds a `Sending`/`Indeterminate` row are retained even
     * past the cap: the row is unresolved message content, not a cache entry.
     */
    private fun prune() {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(SUFFIX) } ?: return
        if (files.size <= maxSessions) return
        var remaining = files.size
        for (candidate in files.sortedBy { it.lastModified() }) { // oldest first
            if (remaining <= maxSessions) break
            if (holdsUnresolved(candidate)) continue
            if (candidate.delete()) remaining -= 1
        }
    }

    private fun holdsUnresolved(file: File): Boolean = try {
        json.decodeFromString(PersistedMessageWindow.serializer(), file.readText()).messages.any {
            it.status == MessageStatus.Sending || it.status == MessageStatus.Indeterminate
        }
    } catch (_: Exception) {
        // Unreadable snapshots are not valuable; allow eviction.
        false
    }

    /** Session ids are arbitrary strings — file names come from a digest. */
    private fun fileFor(sessionId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(sessionId.toByteArray())
        val name = digest.joinToString("") { "%02x".format(it) }.take(32)
        return File(dir, name + SUFFIX)
    }

    private companion object {
        const val DEFAULT_MAX_SESSIONS = 10
        const val SUFFIX = ".window.json"
        const val TEMP_SUFFIX = ".tmp"
    }
}
