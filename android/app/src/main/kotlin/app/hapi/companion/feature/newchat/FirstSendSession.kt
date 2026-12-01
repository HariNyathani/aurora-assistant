package app.hapi.companion.feature.newchat

import android.content.Context
import android.net.Uri
import android.util.Base64
import app.hapi.companion.feature.chat.attachments.AttachmentPolicy
import app.hapi.companion.feature.chat.attachments.AttachmentPreparer
import app.hapi.companion.feature.chat.attachments.PrepareResult
import app.hapi.data.api.HapiApi
import app.hapi.protocol.wire.AttachmentMetadata

/** Attachment could not be read/prepared; the message must not be sent. */
class FirstSendAttachmentUnavailable(val filename: String, cause: Throwable? = null) :
    Exception("Attachment is unavailable: $filename", cause)

/**
 * The session-scoped Pi operations the first send needs, expressed with the
 * existing configuration gateway so the shared transaction can verify and
 * correct the pair.
 */
interface FirstSendSession {
    fun gateway(sessionId: String): app.hapi.companion.feature.chat.PiConfigurationGateway
    suspend fun send(sessionId: String, request: app.hapi.protocol.wire.SendMessageRequest)
}

/** Production gateway over the existing REST endpoints (no new contract). */
class HapiFirstSendSession(private val api: HapiApi) : FirstSendSession {
    override fun gateway(sessionId: String): app.hapi.companion.feature.chat.PiConfigurationGateway =
        SessionGateway(api, sessionId)

    override suspend fun send(sessionId: String, request: app.hapi.protocol.wire.SendMessageRequest) {
        api.sendMessage(sessionId, request)
    }

    private class SessionGateway(
        private val api: HapiApi,
        private val sessionId: String,
    ) : app.hapi.companion.feature.chat.PiConfigurationGateway {
        /** For a just-spawned runtime, native state is the only truthful baseline. */
        override suspend fun readActual(): app.hapi.companion.feature.chat.PiConfigurationActual =
            readEffective()

        override suspend fun readEffective(): app.hapi.companion.feature.chat.PiConfigurationActual {
            val state = api.getSessionPiState(sessionId)
            check(state.success) { state.error ?: "Pi state is unavailable" }
            val model = state.model
            check(model != null && model.provider.isNotBlank() && model.modelId.isNotBlank()) {
                "Pi did not report a provider-qualified model"
            }
            val effort = state.thinkingLevel
            check(!effort.isNullOrBlank()) { "Pi did not report an effective effort" }
            return app.hapi.companion.feature.chat.PiConfigurationActual(
                model = model,
                effort = effort,
                active = true,
                thinking = state.isStreaming == true,
            )
        }

        override suspend fun readCatalog(): List<app.hapi.protocol.wire.PiModelSummary> {
            val response = api.getSessionPiModels(sessionId)
            check(response.success) { response.error ?: "Pi catalog is unavailable" }
            return response.availableModels.orEmpty()
        }

        override suspend fun setModel(model: app.hapi.protocol.wire.PiSelectedModel) {
            api.setModel(sessionId, model.provider, model.modelId)
        }

        override suspend fun setEffort(effort: String) {
            api.setEffort(sessionId, effort)
        }
    }
}

/**
 * Uploads one persisted local reference through the existing picker
 * preparation + upload endpoint. The bytes are re-read from the granted URI;
 * nothing is uploaded before the session exists.
 */
class AndroidFirstSendUploader(
    context: Context,
    private val api: HapiApi,
) {
    private val preparer = AttachmentPreparer(context.applicationContext)

    suspend fun upload(sessionId: String, reference: LocalDraftAttachment): AttachmentMetadata {
        val prepared = when (val result = preparer.prepare(Uri.parse(reference.uri))) {
            is PrepareResult.Ready -> result.attachment
            is PrepareResult.TooLarge -> throw FirstSendAttachmentUnavailable(result.filename)
            is PrepareResult.Unreadable -> throw FirstSendAttachmentUnavailable(result.filename)
        }
        val response = api.uploadFile(
            sessionId = sessionId,
            filename = prepared.filename,
            contentBase64 = Base64.encodeToString(prepared.bytes, Base64.NO_WRAP),
            mimeType = prepared.mimeType,
        )
        val path = response.path
        if (!response.success || path.isNullOrBlank()) {
            throw FirstSendAttachmentUnavailable(prepared.filename)
        }
        return AttachmentMetadata(
            id = reference.id,
            filename = prepared.filename,
            mimeType = prepared.mimeType,
            size = prepared.sizeBytes,
            path = path,
            previewUrl = prepared.previewBytes?.let { AttachmentPolicy.dataUrl("image/jpeg", it) },
        )
    }
}
