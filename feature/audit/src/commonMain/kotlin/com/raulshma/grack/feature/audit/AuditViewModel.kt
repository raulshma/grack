package com.raulshma.grack.feature.audit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.AuditExportFilter
import com.raulshma.grack.core.database.AuditExportResult
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditChainVerification
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.AuditOutcome
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
import com.raulshma.grack.core.model.currentTimeEpochMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AuditFilterChip(
    val label: String,
    val category: AuditCategory?,
    val triggerSource: TriggerSource? = null,
) {
    ALL("All", null),
    SSH("SSH", AuditCategory.SSH),
    CONTAINER("Containers", AuditCategory.CONTAINER),
    SERVICE("Services", AuditCategory.SERVICE),
    PROCESS("Processes", AuditCategory.PROCESS),
    SCHEDULED("Scheduled", null, TriggerSource.SCHEDULED),
    SYSTEM("System", AuditCategory.SYSTEM),
    CONFIG("Config", AuditCategory.CONFIG),
    POWER("Power", AuditCategory.POWER),
}

/**
 * Session-UI time scope for the timeline. Not persisted across processes beyond the usual
 * saveable restoration of the audit screen; [ANY] is the default and applies no cutoff.
 */
enum class AuditDateRange(
    val label: String,
    /** How far back from "now" the range reaches; null applies no cutoff. */
    val durationMs: Long?,
) {
    ANY("Any time", null),
    LAST_HOUR("Last hour", 60L * 60 * 1000),
    LAST_24_HOURS("Last 24 hours", 24L * 60 * 60 * 1000),
    LAST_7_DAYS("Last 7 days", 7L * 24 * 60 * 60 * 1000),
    LAST_30_DAYS("Last 30 days", 30L * 24 * 60 * 60 * 1000),
}

/** Which slice of the audit ledger an export covers; the scope is always stated in the UI. */
enum class AuditExportScope {
    /** The unchanged full-ledger contract: every event, no filters applied. */
    FULL_LEDGER,

    /** The currently displayed view: search + category + date range, combined with AND. */
    CURRENT_VIEW,
}

/** Narrow the timeline to one real outcome. Export scope mirrors this pill exactly. */
enum class AuditOutcomeFilter(val label: String, val outcome: AuditOutcome?) {
    ALL("All outcomes", null),
    SUCCESS("Success", AuditOutcome.SUCCESS),
    FAILED("Failed", AuditOutcome.FAILED),
    BLOCKED("Blocked", AuditOutcome.BLOCKED),
    CANCELLED("Cancelled", AuditOutcome.CANCELLED),
    TIMEOUT("Timeout", AuditOutcome.TIMEOUT),
}

/** Presentation-only timeline order; chain verification and exports stay chronological. */
enum class AuditSortOrder(val label: String) {
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
}

enum class AuditVerificationStatus {
    PENDING,
    VERIFIED,
    FAILED,
}

data class AuditVerificationState(
    val status: AuditVerificationStatus = AuditVerificationStatus.PENDING,
    val result: AuditChainVerification? = null,
    val failureMessage: String? = null,
    /** Distinguishes repeated checks with the same outcome for live-region announcements. */
    val revision: Int = 0,
) {
    val completionAnnouncement: String?
        get() = when (status) {
            AuditVerificationStatus.PENDING -> null
            AuditVerificationStatus.VERIFIED -> if (result?.isValid == true) {
                val count = result.totalEntries
                val entryLabel = if (count == 1) "event" else "events"
                val verb = if (count == 1) "is" else "are"
                "Audit chain verified. $count SHA-256 chained $entryLabel $verb intact."
            } else {
                // A restored/preview state must never leave the live region silent.
                "Audit chain integrity has not been verified yet. Check the ledger before relying on it."
            }
            AuditVerificationStatus.FAILED -> buildString {
                append("Audit chain verification failed. ")
                append(
                    result?.brokenEntryId?.let { "Hash mismatch at entry $it." }
                        ?: failureMessage
                        ?: "The ledger could not be validated.",
                )
            }
        }
}

enum class AuditFeedbackSeverity { SUCCESS, FAILURE }

enum class AuditRetryAction { VERIFY_CHAIN, PRUNE, EXPORT }

data class AuditActionFeedback(
    val message: String,
    val severity: AuditFeedbackSeverity,
    val retryAction: AuditRetryAction? = null,
)

/** The only formats the exporter actually writes; unknown values fall back to Markdown. */
enum class AuditExportFormat(val extension: String, val label: String) {
    JSON("json", "JSON"),
    CSV("csv", "CSV"),
    MARKDOWN("md", "Markdown"),
}

internal fun normalizeAuditFormat(raw: String): AuditExportFormat = when (raw.trim().lowercase()) {
    "json" -> AuditExportFormat.JSON
    "csv" -> AuditExportFormat.CSV
    else -> AuditExportFormat.MARKDOWN
}

internal object AuditExportContract {
    const val FILE_NAME = "grack-audit-full-ledger"

    /** Filename marker so a scope-limited export is never mistaken for the full ledger. */
    const val FILTERED_FILE_NAME = "grack-audit-filtered-ledger"

    val formats = AuditExportFormat.entries.map { it.extension }

    fun displayName(format: String): String = normalizeAuditFormat(format).label

    fun menuLabel(format: String): String = "Export full ledger as ${displayName(format)}"

    fun filteredMenuLabel(format: String): String = "Export current view as ${displayName(format)}"

    fun successMessage(format: String): String =
        "Exported the full audit ledger as ${displayName(format)}. Search and filters were not applied."

    fun filteredSuccessMessage(format: String, eventCount: Int): String {
        val entryLabel = if (eventCount == 1) "event" else "events"
        return "Exported $eventCount filtered audit $entryLabel as ${displayName(format)}. " +
            "Search, category, outcome, and date range were applied."
    }

    fun emptyViewMessage(): String =
        "Nothing to export: the current audit view has no events, so no file was written."
}

/** One atomic filter change: a deep link or "Clear Filters" must reset every dimension. */
data class AuditFilterPreset(
    val query: String,
    val filter: AuditFilterChip,
    val range: AuditDateRange,
    val outcome: AuditOutcomeFilter,
)

fun clearedAuditFilters(): AuditFilterPreset = AuditFilterPreset(
    query = "",
    filter = AuditFilterChip.ALL,
    range = AuditDateRange.ANY,
    outcome = AuditOutcomeFilter.ALL,
)

fun deepLinkAuditFilters(query: String): AuditFilterPreset = clearedAuditFilters().copy(query = query)

/** An inspected row pruned from the ledger must not stay open as a stale detail sheet. */
internal fun retainInspectedEntry(inspected: AuditEntry?, entries: List<AuditEntry>): AuditEntry? =
    inspected?.takeIf { row -> entries.any { it.id == row.id } }

/**
 * A follow-up check must not replace the retry for the operation that actually failed: if
 * pruning failed and the re-verification also failed, the feedback still retries the prune.
 */
internal fun mergeActionFeedback(
    current: AuditActionFeedback?,
    incoming: AuditActionFeedback,
): AuditActionFeedback {
    val keepPrune = current?.severity == AuditFeedbackSeverity.FAILURE &&
        current.retryAction == AuditRetryAction.PRUNE &&
        incoming.severity == AuditFeedbackSeverity.FAILURE &&
        incoming.retryAction != AuditRetryAction.PRUNE
    val merged = if (keepPrune) incoming.copy(retryAction = AuditRetryAction.PRUNE) else incoming
    // A later failed check must not erase the fact that a prune actually removed entries.
    return if (current?.severity == AuditFeedbackSeverity.SUCCESS &&
        incoming.severity == AuditFeedbackSeverity.FAILURE
    ) {
        merged.copy(message = "${merged.message} ${current.message}")
    } else {
        merged
    }
}

/**
 * The header count is a slice of the ledger whenever any filter is active. Saying so in the
 * pill stops a filtered view from being read as the whole ledger ("3 entries" vs "3 of 40").
 */
internal fun auditResultSummary(visible: Int, total: Int, filtersActive: Boolean): String {
    val base = if (visible == total) {
        "$total ${if (total == 1) "entry" else "entries"}"
    } else {
        "$visible of $total entries"
    }
    return if (filtersActive) "$base · filtered" else base
}

/** One definition of "filtered" for the header pill, the empty state and export scope. */
internal fun hasAuditFilters(
    query: String,
    filter: AuditFilterChip,
    range: AuditDateRange,
    outcome: AuditOutcomeFilter,
): Boolean = query.isNotBlank() || filter != AuditFilterChip.ALL ||
    range != AuditDateRange.ANY || outcome != AuditOutcomeFilter.ALL

internal fun AuditUiState.hasActiveFilters(): Boolean =
    hasAuditFilters(searchQuery, selectedFilter, selectedRange, selectedOutcome)

/** The empty state names every dimension that could be hiding real entries. */
internal fun auditEmptyStateDescription(hasEntries: Boolean): String = if (hasEntries) {
    "No logged events match your current search, category, outcome, or date-range filter."
} else {
    "Executed commands, container actions, and host key verifications are cryptographically logged here."
}

/** Rows and filter pills use the same outcome words, so a filter never renames a result. */
/** A ledger row with a blank title must still have a readable, honest label. */
internal fun auditEntryTitleForDisplay(title: String): String =
    title.takeIf(String::isNotBlank) ?: "(untitled event)"

/** One short label for a row's screen-reader announcement, matching the visible pill. */
internal fun auditOutcomeAnnouncement(outcome: AuditOutcome): String = "Outcome: ${auditOutcomeLabel(outcome)}"

internal fun auditOutcomeLabel(outcome: AuditOutcome): String = when (outcome) {
    AuditOutcome.SUCCESS -> "Success"
    AuditOutcome.FAILED -> "Failed"
    AuditOutcome.BLOCKED -> "Blocked"
    AuditOutcome.CANCELLED -> "Cancelled"
    AuditOutcome.TIMEOUT -> "Timeout"
}

data class AuditUiState(
    val entries: List<AuditEntry> = emptyList(),
    val totalEntryCount: Int = 0,
    /** Honest, filter-aware count for the persistent header pill. */
    val resultSummary: String = "0 entries",
    val retentionDays: Int = 90,
    val searchQuery: String = "",
    val selectedFilter: AuditFilterChip = AuditFilterChip.ALL,
    val selectedRange: AuditDateRange = AuditDateRange.ANY,
    val selectedOutcome: AuditOutcomeFilter = AuditOutcomeFilter.ALL,
    val sortOrder: AuditSortOrder = AuditSortOrder.NEWEST_FIRST,
    val verification: AuditVerificationState = AuditVerificationState(),
    val isPruning: Boolean = false,
    val inspectedEntry: AuditEntry? = null,
    val feedback: AuditActionFeedback? = null,
)

/**
 * Display filtering and scope-limited exporting share [AuditExportFilter.matches], so the
 * exported "current view" is by construction exactly what the admin sees on screen.
 */
/** One normalization for display filtering and scoped export, including pasted queries. */
internal fun normalizeAuditQuery(raw: String): String = raw.trim().lowercase()

internal fun filterAuditEntries(
    entries: List<AuditEntry>,
    filter: AuditFilterChip,
    query: String,
    range: AuditDateRange,
    outcome: AuditOutcomeFilter = AuditOutcomeFilter.ALL,
    nowEpochMs: Long = currentTimeEpochMs(),
): List<AuditEntry> {
    val scope = AuditExportFilter(
        searchQuery = normalizeAuditQuery(query),
        category = filter.category,
        triggerSource = filter.triggerSource,
        outcome = outcome.outcome,
        notBeforeEpochMs = range.durationMs?.let { nowEpochMs - it },
        rangeLabel = range.label,
    )
    return entries.filter { scope.matches(it) }
}

/**
 * Sorts by the real timestamp rather than trusting a flow's arrival order, so the same
 * order is shown whether the source emits newest-first or oldest-first. Ties keep the
 * source order; repository state is never mutated.
 */
internal fun sortAuditEntries(
    entries: List<AuditEntry>,
    order: AuditSortOrder,
): List<AuditEntry> = when (order) {
    // Two entries in the same millisecond must keep one order regardless of which source
    // emitted them first; the id is a stable, immutable tiebreak.
    AuditSortOrder.NEWEST_FIRST -> entries.sortedWith(
        compareByDescending<AuditEntry> { it.timestampEpochMs }.thenBy { it.id },
    )
    AuditSortOrder.OLDEST_FIRST -> entries.sortedWith(
        compareBy<AuditEntry> { it.timestampEpochMs }.thenBy { it.id },
    )
}

private fun AuditVerificationState.pending(): AuditVerificationState = copy(
    status = AuditVerificationStatus.PENDING,
    result = null,
    failureMessage = null,
)

class AuditViewModel(
    private val repository: GlassrackRepository,
) : ViewModel() {

    private val _search = MutableStateFlow("")
    private val _filter = MutableStateFlow(AuditFilterChip.ALL)
    private val _range = MutableStateFlow(AuditDateRange.ANY)
    private val _outcome = MutableStateFlow(AuditOutcomeFilter.ALL)
    private val _sortOrder = MutableStateFlow(AuditSortOrder.NEWEST_FIRST)
    private val _verification = MutableStateFlow(AuditVerificationState())
    private val _pruning = MutableStateFlow(false)
    private val _inspected = MutableStateFlow<AuditEntry?>(null)
    private val _feedback = MutableStateFlow<AuditActionFeedback?>(null)
    /**
     * The clock reading captured when the filter set last changed. It is an explicit combine
     * input, not a side effect of reduction, and the view-scoped export reuses it so the
     * exported slice matches the one the operator saw.
     */
    private val _displayEpochMs = MutableStateFlow(currentTimeEpochMs())

    val uiState: StateFlow<AuditUiState> = combine(
        repository.auditEntries,
        repository.preferences,
        _search,
        _filter,
        _range,
        _outcome,
        _sortOrder,
        _verification,
        _pruning,
        _inspected,
        _feedback,
        _displayEpochMs,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val all = arr[0] as List<AuditEntry>
        val prefs = arr[1] as UserPreferences
        val query = arr[2] as String
        val filter = arr[3] as AuditFilterChip
        val range = arr[4] as AuditDateRange
        val outcome = arr[5] as AuditOutcomeFilter
        val sortOrder = arr[6] as AuditSortOrder
        val ver = arr[7] as AuditVerificationState
        val pruning = arr[8] as Boolean
        val inspected = arr[9] as AuditEntry?
        val fb = arr[10] as AuditActionFeedback?
        val nowEpochMs = arr[11] as Long

        val visible = sortAuditEntries(
            filterAuditEntries(all, filter, query, range, outcome, nowEpochMs),
            sortOrder,
        )
        val filtersActive = hasAuditFilters(query, filter, range, outcome)
        AuditUiState(
            entries = visible,
            totalEntryCount = all.size,
            resultSummary = auditResultSummary(visible.size, all.size, filtersActive),
            retentionDays = prefs.auditRetentionDays,
            searchQuery = query,
            selectedFilter = filter,
            selectedRange = range,
            selectedOutcome = outcome,
            sortOrder = sortOrder,
            verification = ver,
            isPruning = pruning,
            inspectedEntry = retainInspectedEntry(inspected, all),
            feedback = fb,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AuditUiState())

    init {
        viewModelScope.launch { verifyChainNow() }
    }

    private fun pinDisplayClock() { _displayEpochMs.value = currentTimeEpochMs() }

    fun setSearch(q: String) { _search.value = q; pinDisplayClock() }
    fun setFilter(f: AuditFilterChip) { _filter.value = f; pinDisplayClock() }
    fun setRange(r: AuditDateRange) { _range.value = r; pinDisplayClock() }
    fun setOutcome(f: AuditOutcomeFilter) { _outcome.value = f; pinDisplayClock() }

    /** Applies all four dimensions together so no stale filter survives a preset change. */
    fun applyFilterPreset(preset: AuditFilterPreset) {
        _search.value = preset.query
        _filter.value = preset.filter
        _range.value = preset.range
        _outcome.value = preset.outcome
        pinDisplayClock()
    }
    fun setSortOrder(order: AuditSortOrder) { _sortOrder.value = order }
    fun inspectEntry(entry: AuditEntry?) { _inspected.value = entry }
    fun clearFeedback() { _feedback.value = null }

    fun verifyChain() {
        if (_verification.value.status == AuditVerificationStatus.PENDING || _pruning.value) return
        _feedback.value = null
        // Reserve the action synchronously so rapid taps cannot start overlapping checks.
        _verification.value = _verification.value.pending()
        viewModelScope.launch { verifyChainNow() }
    }

    fun pruneOldEntries() {
        if (_verification.value.status == AuditVerificationStatus.PENDING || _pruning.value) return
        _feedback.value = null
        _verification.value = _verification.value.pending()
        _pruning.value = true
        viewModelScope.launch {
            try {
                val days = repository.preferences.first().auditRetentionDays
                val removed = repository.pruneAuditLogs(days)
                _feedback.value = if (removed > 0) {
                    val entryLabel = if (removed == 1) "entry" else "entries"
                    AuditActionFeedback(
                        message = "Pruned $removed audit $entryLabel older than $days days.",
                        severity = AuditFeedbackSeverity.SUCCESS,
                    )
                } else {
                    AuditActionFeedback(
                        message = "No audit entries older than $days days were found.",
                        severity = AuditFeedbackSeverity.SUCCESS,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _feedback.value = AuditActionFeedback(
                    message = "Could not finish pruning expired audit entries. Try again.",
                    severity = AuditFeedbackSeverity.FAILURE,
                    retryAction = AuditRetryAction.PRUNE,
                )
            } finally {
                _pruning.value = false
            }
            // Pruning re-anchors retained hashes in the repository. Never retain a stale
            // verification result across the mutation, including a partially failed prune.
            verifyChainNow()
        }
    }

    private suspend fun verifyChainNow() {
        try {
            val result = repository.verifyAuditChain()
            _verification.value = if (result.isValid) {
                _verification.value.copy(
                    status = AuditVerificationStatus.VERIFIED,
                    result = result,
                    failureMessage = null,
                    revision = _verification.value.revision + 1,
                )
            } else {
                _feedback.value = mergeActionFeedback(
                    _feedback.value,
                    AuditActionFeedback(
                        message = "The audit chain failed verification. Review the mismatched entry, then re-verify.",
                        severity = AuditFeedbackSeverity.FAILURE,
                        retryAction = AuditRetryAction.VERIFY_CHAIN,
                    ),
                )
                _verification.value.copy(
                    status = AuditVerificationStatus.FAILED,
                    result = result,
                    failureMessage = null,
                    revision = _verification.value.revision + 1,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            val message = "The audit chain could not be checked. Try again."
            _feedback.value = mergeActionFeedback(
                _feedback.value,
                AuditActionFeedback(
                    message = message,
                    severity = AuditFeedbackSeverity.FAILURE,
                    retryAction = AuditRetryAction.VERIFY_CHAIN,
                ),
            )
            _verification.value = _verification.value.copy(
                status = AuditVerificationStatus.FAILED,
                result = null,
                failureMessage = message,
                revision = _verification.value.revision + 1,
            )
        }
    }

    fun reportExportSuccess(format: String) = reportExportSuccess(format, AuditExportScope.FULL_LEDGER, null)

    fun reportExportSuccess(format: String, scope: AuditExportScope, eventCount: Int?) {
        _feedback.value = AuditActionFeedback(
            message = when (scope) {
                AuditExportScope.FULL_LEDGER -> AuditExportContract.successMessage(format)
                AuditExportScope.CURRENT_VIEW -> if (eventCount == null) {
                    "Exported ${AuditExportContract.displayName(format)}. Search, category, outcome, and " +
                        "date range were applied; the exact event count was not available."
                } else {
                    AuditExportContract.filteredSuccessMessage(format, eventCount)
                }
            },
            severity = AuditFeedbackSeverity.SUCCESS,
        )
    }

    /** An empty scope-limited export is refused before any file is written. */
    fun reportEmptyFilteredExport() {
        _feedback.value = AuditActionFeedback(
            message = AuditExportContract.emptyViewMessage(),
            severity = AuditFeedbackSeverity.FAILURE,
        )
    }

    fun reportExportFailure() = reportExportFailure(AuditExportScope.FULL_LEDGER)

    fun reportExportFailure(scope: AuditExportScope) {
        val scopeHint = when (scope) {
            AuditExportScope.FULL_LEDGER -> "the audit ledger"
            AuditExportScope.CURRENT_VIEW -> "the current audit view"
        }
        _feedback.value = AuditActionFeedback(
            message = "Could not export $scopeHint. Check that the destination is writable, then try again.",
            severity = AuditFeedbackSeverity.FAILURE,
            retryAction = AuditRetryAction.EXPORT,
        )
    }

    /** Full-ledger scope delegates to the repository's unfiltered, chronological exporters. */
    suspend fun buildExportContent(format: String): String = buildExport(format, AuditExportScope.FULL_LEDGER).content

    /**
     * Builds the export payload for [scope] together with the exact counts its headers state,
     * so export feedback can report what the written file actually holds rather than a UI
     * snapshot that may have drifted between the menu tap and the write. The CURRENT_VIEW
     * scope re-applies the active search, category, and date range at export time and refuses
     * an empty result by throwing [com.raulshma.grack.core.database.EmptyAuditExportException]
     * before any file is written; chain verification is unaffected by display filters either
     * way. FULL_LEDGER results carry zero counts — its feedback message states no count.
     */
    suspend fun buildExport(format: String, scope: AuditExportScope): AuditExportResult {
        val normalized = normalizeAuditFormat(format)
        if (scope == AuditExportScope.FULL_LEDGER) {
            val content = when (normalized) {
                AuditExportFormat.JSON -> repository.exportAuditAsJson()
                AuditExportFormat.CSV -> repository.exportAuditAsCsv()
                AuditExportFormat.MARKDOWN -> repository.exportAuditAsMarkdown()
            }
            return AuditExportResult(content, inScopeEventCount = 0, scannedEventCount = 0)
        }
        val filter = currentExportFilter(_displayEpochMs.value)
        return when (normalized) {
            AuditExportFormat.JSON -> repository.exportAuditAsJson(filter)
            AuditExportFormat.CSV -> repository.exportAuditAsCsv(filter)
            AuditExportFormat.MARKDOWN -> repository.exportAuditAsMarkdown(filter)
        }
    }

    /** Mirrors [filterAuditEntries] so the exported scope matches the displayed timeline. */
    private fun currentExportFilter(nowEpochMs: Long): AuditExportFilter {
        val range = _range.value
        return AuditExportFilter(
            searchQuery = normalizeAuditQuery(_search.value),
            category = _filter.value.category,
            triggerSource = _filter.value.triggerSource,
            outcome = _outcome.value.outcome,
            notBeforeEpochMs = range.durationMs?.let { nowEpochMs - it },
            rangeLabel = range.label,
        )
    }
}
