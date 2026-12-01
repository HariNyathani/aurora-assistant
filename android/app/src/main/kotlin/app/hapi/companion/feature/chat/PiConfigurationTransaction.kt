package app.hapi.companion.feature.chat

import app.hapi.data.api.ApiError
import app.hapi.data.api.MutationAuthUnavailableException
import app.hapi.protocol.wire.PiModelSummary
import app.hapi.protocol.wire.PiSelectedModel
import kotlinx.coroutines.CancellationException

/** Server-confirmed state; nulls must never be substituted with workspace defaults. */
data class PiConfigurationActual(
    val model: PiSelectedModel?,
    val effort: String?,
    val active: Boolean,
    val thinking: Boolean,
)

interface PiConfigurationGateway {
    /** Hub projection used for the baseline and admission checks. */
    suspend fun readActual(): PiConfigurationActual

    /**
     * Pi's authoritative `get_state` pair (provider, model, effective effort).
     * A read failure is a confirmation failure, never a fallback to [readActual].
     */
    suspend fun readEffective(): PiConfigurationActual

    suspend fun readCatalog(): List<PiModelSummary>
    suspend fun setModel(model: PiSelectedModel)
    suspend fun setEffort(effort: String)
}

/** Which native operation may still be in flight when an outcome is unresolved. */
enum class PiMutationStage { None, Model, Effort }

/**
 * Durable intent recorded before a mutation is dispatched. It intentionally
 * carries no authentication material: only the requested pair and stage.
 */
data class PiMutationIntent(
    val stage: PiMutationStage,
    val model: PiSelectedModel,
    val effort: String?,
    val baseline: PiConfigurationActual,
)

/**
 * Durable journal owned by the session/recovery layer. `record` must complete
 * before the mutation is dispatched; `clear` only after a confirmed outcome.
 * [None] keeps unit tests and callers without persistence working.
 */
interface PiConfigurationJournal {
    suspend fun record(intent: PiMutationIntent)
    suspend fun clear()

    object None : PiConfigurationJournal {
        override suspend fun record(intent: PiMutationIntent) = Unit
        override suspend fun clear() = Unit
    }
}

sealed interface PiConfigurationResult {
    data class Applied(val actual: PiConfigurationActual) : PiConfigurationResult

    /** Definitively rejected before any native mutation was dispatched. */
    data class Rejected(
        val reason: String,
        val failure: PiConfigurationFailure = PiConfigurationFailure.DefinitiveRejection,
    ) : PiConfigurationResult

    /** Confirmed partial application: [actual] is Pi's effective pair. */
    data class Partial(
        val actual: PiConfigurationActual,
        val reason: String,
        val failure: PiConfigurationFailure = PiConfigurationFailure.PartialApplication,
    ) : PiConfigurationResult

    /**
     * The mutation may have been dispatched and is not confirmed. [observed] is
     * the last authoritative pair *before* the ambiguous operation — it is not
     * evidence that the operation settled. Delivery and further mutations stay
     * blocked until durable recovery establishes settlement.
     */
    data class Unknown(
        val reason: String,
        val observed: PiConfigurationActual? = null,
        val stage: PiMutationStage = PiMutationStage.None,
        val dispatched: Boolean = false,
        val failure: PiConfigurationFailure = PiConfigurationFailure.UnknownOutcome,
    ) : PiConfigurationResult
}

/** Rechecked immediately before each native mutation. */
fun interface PiConfigurationMutationGate {
    suspend fun allow(stage: PiMutationStage): Boolean
}

/** Single invocation; caller must serialize this with message submission and other config changes. */
class PiConfigurationTransaction(
    private val gateway: PiConfigurationGateway,
    private val journal: PiConfigurationJournal = PiConfigurationJournal.None,
    private val mutationGate: PiConfigurationMutationGate? = null,
) {
    suspend fun apply(
        baseline: PiConfigurationActual,
        requestedModel: PiSelectedModel,
        requestedEffort: String?,
    ): PiConfigurationResult {
        var observed: PiConfigurationActual? = null
        var stage = PiMutationStage.None
        var dispatched = false
        var modelConfirmed = false

        fun unknown(
            reason: String,
            failure: PiConfigurationFailure = PiConfigurationFailure.UnknownOutcome,
        ): PiConfigurationResult.Unknown =
            PiConfigurationResult.Unknown(reason, observed, stage, dispatched, failure)

        /**
         * Clears the durable intent. A failed clear leaves the record behind,
         * so the caller must report an unresolved state instead of success.
         */
        suspend fun clearJournal(): Boolean = try {
            journal.clear()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

        /** Durable clear failed: the settled native pair is not durably settled. */
        fun unresolvedAfterClearFailure(actual: PiConfigurationActual?): PiConfigurationResult.Unknown =
            PiConfigurationResult.Unknown(
                PiConfigurationFailure.StorageUnavailable.safeReason(),
                observed = actual,
                stage = stage,
                dispatched = dispatched,
                failure = PiConfigurationFailure.StorageUnavailable,
            )

        /**
         * Definite pre-dispatch rejections never reached the handler. All
         * other failures keep the journal recorded and stay unresolved.
         */
        suspend fun dispatchFailure(error: Exception): PiConfigurationResult {
            val failure = classifyPiConfigurationFailure(error)
            if (!isPreDispatchRejection(error)) {
                return unknown(failure.safeReason(), failure)
            }
            if (!clearJournal()) return unresolvedAfterClearFailure(observed)
            return when {
                stage == PiMutationStage.Effort && modelConfirmed && observed != null ->
                    PiConfigurationResult.Partial(observed!!, failure.safeReason(), failure)
                else -> PiConfigurationResult.Rejected(failure.safeReason(), failure)
            }
        }

        try {
            val actual = gateway.readActual()
            observed = actual
            if (!actual.active) {
                return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.RuntimeUnavailable.safeReason(),
                    PiConfigurationFailure.RuntimeUnavailable,
                )
            }
            if (actual.thinking) {
                return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.ActiveInference.safeReason(),
                    PiConfigurationFailure.ActiveInference,
                )
            }
            if (actual.model == null || actual.model != baseline.model || actual.effort != baseline.effort) {
                return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.StaleConfiguration.safeReason(),
                    PiConfigurationFailure.StaleConfiguration,
                )
            }
            // Native truth before the first dispatch. A cached Hub field is not
            // independently verified state, so an unreadable or divergent pair
            // must not be mutated against.
            val native = try {
                gateway.readEffective()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return unknown(
                    PiConfigurationFailure.UnknownOutcome.safeReason(),
                    classifyPiConfigurationFailure(error),
                )
            }
            observed = native
            if (native.model != baseline.model ||
                (baseline.effort != null && native.effort != null && native.effort != baseline.effort)) {
                return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.StaleConfiguration.safeReason(),
                    PiConfigurationFailure.StaleConfiguration,
                )
            }

            val needsModel = native.model != requestedModel
            val needsEffort = requestedEffort != null && native.effort != requestedEffort
            // A no-op needs no catalog at all: the runtime pair is the truth
            // and nothing is going to mutate. Capability metadata is required
            // only to validate an actual change.
            if (!needsModel && !needsEffort) {
                if (!clearJournal()) return unresolvedAfterClearFailure(native)
                return PiConfigurationResult.Applied(native)
            }
            val catalog = try {
                gateway.readCatalog()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failure = when (classifyPiConfigurationFailure(error)) {
                    PiConfigurationFailure.Authentication,
                    PiConfigurationFailure.Connection,
                    -> classifyPiConfigurationFailure(error)
                    else -> PiConfigurationFailure.CatalogUnavailable
                }
                return PiConfigurationResult.Rejected(failure.safeReason(), failure)
            }
            val capability = capabilityFor(catalog, requestedModel)
                ?: return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.UnsupportedSelection.safeReason(),
                    PiConfigurationFailure.UnsupportedSelection,
                )
            if (!capability.acceptsEffort(requestedEffort)) {
                return PiConfigurationResult.Rejected(
                    PiConfigurationFailure.UnsupportedSelection.safeReason(),
                    PiConfigurationFailure.UnsupportedSelection,
                )
            }

            if (needsModel) {
                stage = PiMutationStage.Model
                if (mutationGate?.allow(stage) == false) {
                    return PiConfigurationResult.Rejected(
                        PiConfigurationFailure.ConflictingDelivery.safeReason(),
                        PiConfigurationFailure.ConflictingDelivery,
                    )
                }
                // Persist intent before the POST: process death after this point
                // must never silently clear the uncertainty.
                if (!record(PiMutationIntent(stage, requestedModel, requestedEffort, baseline))) {
                    return PiConfigurationResult.Rejected(
                        PiConfigurationFailure.StorageUnavailable.safeReason(),
                        PiConfigurationFailure.StorageUnavailable,
                    )
                }
                dispatched = true
                try {
                    gateway.setModel(requestedModel)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    return dispatchFailure(error)
                }
                val afterModel = try {
                    gateway.readEffective()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    return unknown(
                        PiConfigurationFailure.UnknownOutcome.safeReason(),
                        classifyPiConfigurationFailure(error),
                    )
                }
                observed = afterModel
                if (afterModel.model != requestedModel) {
                    if (!clearJournal()) return unresolvedAfterClearFailure(afterModel)
                    return PiConfigurationResult.Partial(
                        afterModel,
                        PiConfigurationFailure.PartialApplication.safeReason(),
                        PiConfigurationFailure.PartialApplication,
                    )
                }
                // The model mutation is acknowledged and confirmed: settle its
                // durable intent now. An effort that is never dispatched (queue
                // conflict, refresh failure, storage failure) must not leave a
                // model-stage record that blocks later delivery (R23).
                if (!clearJournal()) return unresolvedAfterClearFailure(afterModel)
                modelConfirmed = true
            }

            if (requestedEffort != null && observed?.effort != requestedEffort) {
                stage = PiMutationStage.Effort
                if (mutationGate?.allow(stage) == false) {
                    return if (modelConfirmed && observed != null) {
                        PiConfigurationResult.Partial(
                            observed,
                            PiConfigurationFailure.ConflictingDelivery.safeReason(),
                            PiConfigurationFailure.ConflictingDelivery,
                        )
                    } else {
                        PiConfigurationResult.Rejected(
                            PiConfigurationFailure.ConflictingDelivery.safeReason(),
                            PiConfigurationFailure.ConflictingDelivery,
                        )
                    }
                }
                if (!record(PiMutationIntent(stage, requestedModel, requestedEffort, baseline))) {
                    // No effort intent was durably recorded; the confirmed
                    // model stage was already settled above.
                    if (!clearJournal()) return unresolvedAfterClearFailure(observed)
                    return if (modelConfirmed) {
                        PiConfigurationResult.Partial(
                            requireNotNull(observed),
                            PiConfigurationFailure.StorageUnavailable.safeReason(),
                            PiConfigurationFailure.StorageUnavailable,
                        )
                    } else {
                        PiConfigurationResult.Rejected(
                            PiConfigurationFailure.StorageUnavailable.safeReason(),
                            PiConfigurationFailure.StorageUnavailable,
                        )
                    }
                }
                dispatched = true
                try {
                    gateway.setEffort(requestedEffort)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    return dispatchFailure(error)
                }
                val afterEffort = try {
                    gateway.readEffective()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    return unknown(
                        PiConfigurationFailure.UnknownOutcome.safeReason(),
                        classifyPiConfigurationFailure(error),
                    )
                }
                observed = afterEffort
                // One verdict for the whole pair: another client can change
                // provider/model at the requested effort before this readback,
                // and an effort-only check would report Applied for a pair the
                // user never selected (R08).
                val modelStillMatches = afterEffort.model == requestedModel
                if (!modelStillMatches || afterEffort.effort != requestedEffort) {
                    if (!clearJournal()) return unresolvedAfterClearFailure(afterEffort)
                    return PiConfigurationResult.Partial(
                        afterEffort,
                        if (!modelStillMatches) {
                            PiConfigurationFailure.StaleConfiguration.safeReason()
                        } else {
                            PiConfigurationFailure.UnsupportedSelection.safeReason()
                        },
                        if (!modelStillMatches) {
                            PiConfigurationFailure.StaleConfiguration
                        } else {
                            PiConfigurationFailure.UnsupportedSelection
                        },
                    )
                }
            }

            if (!clearJournal()) return unresolvedAfterClearFailure(observed ?: native)
            return PiConfigurationResult.Applied(observed ?: native)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A failure before any journaled dispatch is a read/validation
            // failure, not a mutation with unknown effect.
            val failure = classifyPiConfigurationFailure(error)
            return if (!dispatched) {
                PiConfigurationResult.Rejected(failure.safeReason(), failure)
            } else {
                unknown(failure.safeReason(), failure)
            }
        }
    }

    private suspend fun record(intent: PiMutationIntent): Boolean = try {
        journal.record(intent)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private fun isPreDispatchRejection(error: Exception): Boolean =
        // No token could be refreshed before the single transmission.
        error is MutationAuthUnavailableException ||
            error is ApiError && (
                error.status in PRE_DISPATCH_STATUSES
                // Route guards that run before `applySessionConfig`.
                || (error.status == 409 && error.code == "session_inactive")
                // The Runner refused a changed write before dispatching it.
                || (error.status == 409 && error.code == "session_busy")
            )

    private companion object {
        /**
         * Body/flavor validation and session lookup (400/404) run before
         * `applySessionConfig`. 401/403 are deliberately excluded: the write is
         * transmitted once after a proactive refresh, so an auth status can be
         * produced by an intermediary after the request was forwarded and must
         * stay ambiguous. Other 409s are post-dispatch RPC failures.
         */
        val PRE_DISPATCH_STATUSES = setOf(400, 404)
    }
}
