package com.raulshma.grack.feature.audit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raulshma.grack.core.database.GlassrackRepository
import com.raulshma.grack.core.model.AuditCategory
import com.raulshma.grack.core.model.AuditChainVerification
import com.raulshma.grack.core.model.AuditEntry
import com.raulshma.grack.core.model.TriggerSource
import com.raulshma.grack.core.model.UserPreferences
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
            AuditVerificationStatus.VERIFIED -> result?.takeIf { it.isValid }?.let {
                val entryLabel = if (it.totalEntries == 1) "event" else "events"
                val verb = if (it.totalEntries == 1) "is" else "are"
                "Audit chain verified. ${it.totalEntries} SHA-256 chained $entryLabel $verb intact."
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

internal object AuditExportContract {
    const val FILE_NAME = "grack-audit-full-ledger"

    val formats = listOf("json", "csv", "md")

    fun displayName(format: String): String = when (format) {
        "json" -> "JSON"
        "csv" -> "CSV"
        "md" -> "Markdown"
        else -> format.uppercase()
    }

    fun menuLabel(format: String): String = "Export full ledger as ${displayName(format)}"

    fun successMessage(format: String): String =
        "Exported the full audit ledger as ${displayName(format)}. Search and filters were not applied."
}

data class AuditUiState(
    val entries: List<AuditEntry> = emptyList(),
    val totalEntryCount: Int = 0,
    val retentionDays: Int = 90,
    val searchQuery: String = "",
    val selectedFilter: AuditFilterChip = AuditFilterChip.ALL,
    val verification: AuditVerificationState = AuditVerificationState(),
    val isPruning: Boolean = false,
    val inspectedEntry: AuditEntry? = null,
    val feedback: AuditActionFeedback? = null,
)

internal fun filterAuditEntries(
    entries: List<AuditEntry>,
    filter: AuditFilterChip,
    query: String,
): List<AuditEntry> {
    val q = query.trim().lowercase()
    return entries.filter { entry ->
        val filterMatch = when {
            filter.category != null -> entry.category == filter.category
            filter.triggerSource != null -> entry.triggerSource == filter.triggerSource
            else -> true
        }
        val textMatch = q.isEmpty() ||
            entry.actionTitle.lowercase().contains(q) ||
            entry.serverNameSnapshot.lowercase().contains(q) ||
            entry.commandSanitized.lowercase().contains(q) ||
            entry.category.name.lowercase().contains(q) ||
            entry.triggerSource.name.lowercase().contains(q)
        filterMatch && textMatch
    }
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
    private val _verification = MutableStateFlow(AuditVerificationState())
    private val _pruning = MutableStateFlow(false)
    private val _inspected = MutableStateFlow<AuditEntry?>(null)
    private val _feedback = MutableStateFlow<AuditActionFeedback?>(null)

    val uiState: StateFlow<AuditUiState> = combine(
        repository.auditEntries,
        repository.preferences,
        _search,
        _filter,
        _verification,
        _pruning,
        _inspected,
        _feedback,
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        val all = arr[0] as List<AuditEntry>
        val prefs = arr[1] as UserPreferences
        val query = arr[2] as String
        val filter = arr[3] as AuditFilterChip
        val ver = arr[4] as AuditVerificationState
        val pruning = arr[5] as Boolean
        val inspected = arr[6] as AuditEntry?
        val fb = arr[7] as AuditActionFeedback?

        AuditUiState(
            entries = filterAuditEntries(all, filter, query),
            totalEntryCount = all.size,
            retentionDays = prefs.auditRetentionDays,
            searchQuery = query,
            selectedFilter = filter,
            verification = ver,
            isPruning = pruning,
            inspectedEntry = inspected,
            feedback = fb,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AuditUiState())

    init {
        viewModelScope.launch { verifyChainNow() }
    }

    fun setSearch(q: String) { _search.value = q }
    fun setFilter(f: AuditFilterChip) { _filter.value = f }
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
                _feedback.value = AuditActionFeedback(
                    message = "The audit chain failed verification. Review the mismatched entry, then re-verify.",
                    severity = AuditFeedbackSeverity.FAILURE,
                    retryAction = AuditRetryAction.VERIFY_CHAIN,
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
            _feedback.value = AuditActionFeedback(
                message = message,
                severity = AuditFeedbackSeverity.FAILURE,
                retryAction = AuditRetryAction.VERIFY_CHAIN,
            )
            _verification.value = _verification.value.copy(
                status = AuditVerificationStatus.FAILED,
                result = null,
                failureMessage = message,
                revision = _verification.value.revision + 1,
            )
        }
    }

    fun reportExportSuccess(format: String) {
        _feedback.value = AuditActionFeedback(
            message = AuditExportContract.successMessage(format),
            severity = AuditFeedbackSeverity.SUCCESS,
        )
    }

    fun reportExportFailure() {
        _feedback.value = AuditActionFeedback(
            message = "Could not export the full audit ledger. Check that the destination is writable, then try again.",
            severity = AuditFeedbackSeverity.FAILURE,
            retryAction = AuditRetryAction.EXPORT,
        )
    }

    /** Always delegates to the repository's unfiltered, chronological full-ledger exporters. */
    suspend fun buildExportContent(format: String): String = when (format) {
        "json" -> repository.exportAuditAsJson()
        "csv" -> repository.exportAuditAsCsv()
        else -> repository.exportAuditAsMarkdown()
    }
}
