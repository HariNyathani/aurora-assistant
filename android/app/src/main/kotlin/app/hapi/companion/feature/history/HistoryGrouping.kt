package app.hapi.companion.feature.history

import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.protocol.wire.SessionSummary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Chronological buckets in the drawer (ChatGPT-style, derived locally). */
enum class HistoryPeriod { Today, Yesterday, PreviousSevenDays, Earlier }

/**
 * Conversation activity used for drawer ordering and buckets.
 *
 * Verified against the hub projection (`shared/src/sessionSummary.ts`): the
 * default HAPI order is `lastUserMessageAt` (original timestamp of the latest
 * user message), falling back to `createdAt` before the first prompt. That is
 * user-input activity, unlike `updatedAt` (metadata/rename churn) or
 * `activeAt` (liveness keepalives), so a rename cannot move an old chat into
 * Today.
 */
fun historyActivityAt(summary: SessionSummary): Long =
    summary.lastUserMessageAt ?: summary.createdAt ?: 0L

fun historyPeriodOf(activityMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): HistoryPeriod {
    val activity = Instant.ofEpochMilli(activityMs).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when {
        activity == today -> HistoryPeriod.Today
        activity == today.minusDays(1) -> HistoryPeriod.Yesterday
        activity.isAfter(today.minusDays(7)) -> HistoryPeriod.PreviousSevenDays
        else -> HistoryPeriod.Earlier
    }
}

/**
 * Buckets rows by user-input activity, newest first inside each bucket.
 * Rows are de-duplicated by the caller (the existing sidebar projection).
 */
fun groupHistoryRows(
    rows: List<SessionRowUi>,
    nowMs: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): List<Pair<HistoryPeriod, List<SessionRowUi>>> {
    val ordered = rows.sortedWith(
        compareByDescending<SessionRowUi> { historyActivityAt(it.summary) }
            .thenBy { it.id },
    )
    val buckets = ordered.groupBy { historyPeriodOf(historyActivityAt(it.summary), nowMs, zone) }
    return HistoryPeriod.entries.mapNotNull { period ->
        buckets[period]?.let { period to it }
    }
}

/** Real HAPI archive marker (hub-owned `metadata.lifecycleState`), not liveness. */
fun SessionSummary.isArchivedConversation(): Boolean =
    metadata?.lifecycleState == "archived"

/**
 * The drawer's visible conversation set.
 *
 * HAPI's data model marks EVERY stopped wrapper `lifecycleState: "archived"`
 * (the CLI's cleanup writes it on normal exit, Ctrl-C, kill, crash and hub
 * restart — `archiveReason` distinguishes them). So "archived" cannot mean
 * "the user tidied this away": an ordinary conversation whose native process
 * stopped is archived by construction. The primary view therefore mirrors the
 * web sidebar and shows the whole conversation corpus; the drawer's Archived
 * toggle stays a stopped-only lens over that same corpus. No stored state is
 * modified — this is presentation only.
 */
fun visibleHistoryRows(rows: List<SessionRowUi>, showArchivedOnly: Boolean): List<SessionRowUi> =
    if (showArchivedOnly) {
        rows.filter { it.summary.isArchivedConversation() }
    } else {
        rows
    }
