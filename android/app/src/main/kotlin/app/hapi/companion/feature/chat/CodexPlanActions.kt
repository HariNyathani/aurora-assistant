package app.hapi.companion.feature.chat

import androidx.annotation.StringRes
import app.hapi.companion.R
import app.hapi.data.api.ApiError

/**
 * Bounded plan-action failure. Upstream bodies are never retained or
 * rendered (R03); only the status/code distinction is kept.
 */
enum class CodexPlanFailure {
    /** Not an active shared Codex session, or a generic 4xx rejection. */
    Unavailable,

    /** The hub's plan proposal no longer matches the native one. */
    StalePlan,

    /** The action may have been applied; the outcome is not confirmed. */
    Indeterminate,

    /** The action failed definitively. */
    Failed,
    ;

    @get:StringRes
    val messageRes: Int
        get() = when (this) {
            Unavailable -> R.string.chat_plan_error_unavailable
            StalePlan -> R.string.chat_plan_error_stale
            Indeterminate -> R.string.chat_plan_error_indeterminate
            Failed -> R.string.chat_plan_error_failed
        }

    companion object {
        /** Classification reads only status/code, never the response body. */
        fun from(error: Throwable): CodexPlanFailure {
            val api = generateSequence(error) { it.cause }.filterIsInstance<ApiError>().firstOrNull()
                ?: return Failed
            return when {
                api.code == "stale_plan" -> StalePlan
                api.code == "indeterminate" || api.status == 503 -> Indeterminate
                api.code == "unavailable" || api.status == 409 -> Unavailable
                api.status in 400..499 -> Unavailable
                else -> Failed
            }
        }
    }
}

data class CodexPlanActionState(
    val available: Boolean,
    val pending: Boolean,
    val canAct: Boolean,
    val error: CodexPlanFailure?,
) {
    val isVisible: Boolean get() = available || pending || error != null
}

/** Screen-owned plan menus, independent of tool permissions and row recycling. */
data class CodexPlanActions(
    val proposalId: String? = null,
    val pendingPlanId: String? = null,
    val disabled: Boolean = false,
    val errors: Map<String, CodexPlanFailure> = emptyMap(),
) {
    fun forPlan(planId: String): CodexPlanActionState = CodexPlanActionState(
        available = proposalId == planId,
        pending = pendingPlanId == planId,
        canAct = proposalId == planId && pendingPlanId == null && !disabled,
        error = errors[planId],
    )
}
