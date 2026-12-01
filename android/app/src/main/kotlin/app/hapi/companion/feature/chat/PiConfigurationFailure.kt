package app.hapi.companion.feature.chat

import app.hapi.data.api.ApiError
import app.hapi.data.api.MutationAuthUnavailableException
import java.io.IOException
import kotlinx.serialization.SerializationException

/**
 * User-facing failure taxonomy for Pi configuration.
 *
 * The transaction must never pass an upstream body, filesystem path or other
 * unbounded exception text to the UI. Callers classify the failure here and
 * localize a bounded recovery message from the category; raw details remain
 * available only to diagnostics that never render them.
 */
enum class PiConfigurationFailure {
    Authentication,
    Connection,
    CatalogUnavailable,
    UnsupportedSelection,
    ActiveInference,
    ConflictingDelivery,
    DefinitiveRejection,
    PartialApplication,
    UnknownOutcome,
    RuntimeUnavailable,
    BackendIncompatibility,
    StorageUnavailable,
    StaleConfiguration,
    Interrupted,
}

internal fun classifyPiConfigurationFailure(error: Throwable): PiConfigurationFailure {
    val api = generateSequence(error) { it.cause }.filterIsInstance<ApiError>().firstOrNull()
    if (api != null) {
        return when (api.status) {
            401, 403 -> PiConfigurationFailure.Authentication
            404 -> PiConfigurationFailure.RuntimeUnavailable
            408, 425, 429 -> PiConfigurationFailure.Connection
            409 -> when (api.code) {
                "session_inactive" -> PiConfigurationFailure.RuntimeUnavailable
                // Definite pre-dispatch Runner refusal (streaming/pending work).
                "session_busy" -> PiConfigurationFailure.ActiveInference
                else -> PiConfigurationFailure.BackendIncompatibility
            }
            400, 422 -> PiConfigurationFailure.DefinitiveRejection
            in 500..599 -> PiConfigurationFailure.BackendIncompatibility
            else -> PiConfigurationFailure.DefinitiveRejection
        }
    }
    return when (error) {
        is MutationAuthUnavailableException -> PiConfigurationFailure.Authentication
        is IOException -> PiConfigurationFailure.Connection
        is SerializationException -> PiConfigurationFailure.BackendIncompatibility
        is SecurityException -> PiConfigurationFailure.Authentication
        else -> PiConfigurationFailure.BackendIncompatibility
    }
}

/** Bounded, non-rendered fallback for logs/tests; UI code maps the category. */
internal fun PiConfigurationFailure.safeReason(): String = when (this) {
    PiConfigurationFailure.Authentication -> "Pi configuration authentication failed"
    PiConfigurationFailure.Connection -> "Pi configuration connection failed"
    PiConfigurationFailure.CatalogUnavailable -> "Pi model catalog unavailable"
    PiConfigurationFailure.UnsupportedSelection -> "Model or effort is unavailable"
    PiConfigurationFailure.ActiveInference -> "Pi is generating"
    PiConfigurationFailure.ConflictingDelivery -> "Queued work conflicts with configuration"
    PiConfigurationFailure.DefinitiveRejection -> "Configuration was rejected"
    PiConfigurationFailure.PartialApplication -> "Configuration was partially applied"
    PiConfigurationFailure.UnknownOutcome -> "Configuration outcome is unknown"
    PiConfigurationFailure.RuntimeUnavailable -> "Pi runtime is unavailable"
    PiConfigurationFailure.BackendIncompatibility -> "Pi backend contract is unavailable"
    PiConfigurationFailure.StorageUnavailable -> "Configuration recovery state is unavailable"
    PiConfigurationFailure.StaleConfiguration -> "Configuration changed"
    PiConfigurationFailure.Interrupted -> "Configuration was interrupted"
}
