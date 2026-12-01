package app.hapi.companion.feature.chat

import androidx.annotation.StringRes
import app.hapi.companion.R

/** Localized, bounded recovery text. Raw server/exception text is never used. */
@StringRes
internal fun piFailureMessageRes(failure: PiConfigurationFailure): Int = when (failure) {
    PiConfigurationFailure.Authentication -> R.string.pi_error_authentication
    PiConfigurationFailure.Connection -> R.string.pi_error_connection
    PiConfigurationFailure.CatalogUnavailable -> R.string.pi_error_catalog
    PiConfigurationFailure.UnsupportedSelection -> R.string.pi_error_unsupported
    PiConfigurationFailure.ActiveInference -> R.string.pi_error_active
    PiConfigurationFailure.ConflictingDelivery -> R.string.pi_error_conflict
    PiConfigurationFailure.DefinitiveRejection -> R.string.pi_error_rejected
    PiConfigurationFailure.PartialApplication -> R.string.pi_partial_unconfirmed
    PiConfigurationFailure.UnknownOutcome -> R.string.pi_error_unknown
    PiConfigurationFailure.RuntimeUnavailable -> R.string.pi_error_runtime
    PiConfigurationFailure.BackendIncompatibility -> R.string.pi_error_backend
    PiConfigurationFailure.StorageUnavailable -> R.string.pi_error_storage
    PiConfigurationFailure.StaleConfiguration -> R.string.pi_error_stale
    PiConfigurationFailure.Interrupted -> R.string.pi_error_interrupted
}

@StringRes
internal fun piPartialMessageRes(failure: PiConfigurationFailure): Int = when (failure) {
    PiConfigurationFailure.ConflictingDelivery -> R.string.pi_partial_effort_conflict
    PiConfigurationFailure.StorageUnavailable -> R.string.pi_partial_effort_storage
    PiConfigurationFailure.UnsupportedSelection -> R.string.pi_partial_effort_not_applied
    else -> R.string.pi_partial_unconfirmed
}

@StringRes
internal fun piUnknownStageMessageRes(stage: PiMutationStage): Int? = when (stage) {
    PiMutationStage.Model -> R.string.pi_unknown_model_stage
    PiMutationStage.Effort -> R.string.pi_unknown_effort_stage
    PiMutationStage.None -> null
}
